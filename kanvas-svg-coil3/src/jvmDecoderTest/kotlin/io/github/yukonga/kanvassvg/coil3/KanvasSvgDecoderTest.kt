package io.github.yukonga.kanvassvg.coil3

import androidx.compose.ui.graphics.Color
import coil3.BitmapImage
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.request.SuccessResult
import coil3.request.maxBitmapSize
import coil3.size.Dimension
import coil3.size.Scale
import coil3.size.Size
import coil3.toBitmap
import io.github.yukonga.kanvassvg.SvgException
import io.github.yukonga.kanvassvg.SvgFailureReason
import io.github.yukonga.kanvassvg.SvgParseOptions
import io.github.yukonga.kanvassvg.SvgRenderOptions
import io.github.yukonga.kanvassvg.SvgStyleSheetLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KanvasSvgDecoderTest {
    private val svg = """<svg width="40" height="20"><rect width="20" height="20" fill="currentColor"/></svg>"""
    private val factory = KanvasSvgDecoder.Factory()
    private val loader = ImageLoader.Builder(context).components { add(factory) }.build()

    @AfterTest
    fun close() = loader.shutdown()

    private suspend fun decode(
        bytes: ByteArray = svg.encodeToByteArray(),
        decoder: KanvasSvgDecoder.Factory = factory,
        options: Options = Options(context),
        mime: String? = null,
    ) = ImageSource(Buffer().write(bytes), options.fileSystem).use { source ->
        val result = SourceFetchResult(source, mime, DataSource.MEMORY)
        val decoded = decoder.create(result, options, loader)?.decode()
        if (decoded == null) assertTrue(source.source().readByteArray().contentEquals(bytes))
        decoded
    }

    @Test
    fun sizesAndPixels() = runTest {
        for (bitmap in listOf(true, false)) {
            val decoder = KanvasSvgDecoder.Factory(renderToBitmap = bitmap)
            for ((scale, width) in listOf(Scale.FIT to 30, Scale.FILL to 60)) {
                val options = Options(context, Size(30, 30), scale)
                val result = checkNotNull(decode(decoder = decoder, options = options))
                assertEquals(bitmap, result.isSampled)
                assertEquals(bitmap, result.image is BitmapImage)
                assertEquals(width, result.image.width)
                assertEquals(width / 2, result.image.height)
                val pixels = result.image.toBitmap()
                assertEquals(0xff000000.toInt(), pixels.pixel(width / 4, 5))
                assertEquals(0, pixels.pixel(width * 3 / 4, 5))
            }
        }
    }

    @Test
    fun respectsBitmapLimits() = runTest {
        val size = Size(500, Dimension.Undefined)
        assertEquals(80, decode(options = Options(context, size))?.image?.width)
        val extras = ImageRequest.Builder(context).maxBitmapSize(Size(32, 32)).build().extras
        assertEquals(32, decode(options = Options(context, size, extras = extras))?.image?.width)
    }

    @Test
    fun rasterSizingAndPaintingUseOneStylesheetSamplePerDecode() = runTest {
        val bytes = """<svg width="20" height="20"><style>@import 'size.css';</style>
            <rect width="100%" height="100%"/></svg>""".encodeToByteArray()
        var loads = 0
        val render = SvgRenderOptions {
            styleSheetLoader = SvgStyleSheetLoader {
                if (++loads == 1) "rect { fill: red }"
                else "svg { width: 200px; height: 100px } rect { fill: blue }"
            }
        }
        val decoder = KanvasSvgDecoder.Factory(renderOptions = render)
        val extras = ImageRequest.Builder(context).maxBitmapSize(Size(20, 30)).build().extras
        val options = Options(context, Size(20, 20), Scale.FIT, extras = extras)
        val first = checkNotNull(decode(bytes, decoder, options)).image
        assertEquals(20, first.width)
        assertEquals(20, first.height)
        assertEquals(0xffff0000.toInt(), first.toBitmap().pixel(5, 5))
        assertEquals(1, loads)

        val second = checkNotNull(decode(bytes, decoder, options)).image
        assertEquals(20, second.width)
        assertEquals(10, second.height)
        assertEquals(0xff0000ff.toInt(), second.toBitmap().pixel(5, 5))
        assertEquals(2, loads)
    }

    @Test
    fun fractionalLayoutRespectsPerAxisBitmapLimit() = runTest {
        val bytes = """<svg width="10.4" height="20"><rect width="10" height="20"/></svg>""".encodeToByteArray()
        val extras = ImageRequest.Builder(context).maxBitmapSize(Size(20, 100)).build().extras
        val options = Options(context, Size(100, 100), Scale.FILL, extras = extras)
        for (bitmap in listOf(true, false)) {
            val image = checkNotNull(decode(bytes, KanvasSvgDecoder.Factory(bitmap), options)).image
            assertEquals(20, image.width)
            assertEquals(38, image.height)
        }
    }

    @Test
    fun largeLayoutsAndRequestsStayBounded() = runTest {
        val huge = """<svg width="1000000" height="1000000"/>""".encodeToByteArray()
        val error = assertFailsWith<SvgException> { decode(huge) }
        assertEquals(SvgFailureReason.RenderLimitExceeded, error.reason)
        val options = Options(context, Size(Int.MAX_VALUE, Int.MAX_VALUE))
        assertEquals(80, decode(options = options)?.image?.width)
    }

    private fun gzip(value: String) = ByteArrayOutputStream().apply {
        GZIPOutputStream(this).use { it.write(value.encodeToByteArray()) }
    }.toByteArray()

    @Test
    fun detectsAndDelegatesWithoutConsuming() = runTest {
        assertNull(decode("PNG".encodeToByteArray()))
        assertNull(decode("<svgdata/>".encodeToByteArray()))
        assertNull(decode("<html><svg/></html>".encodeToByteArray()))
        assertNull(decode("<?xml version='1.0'?><html><svg/></html>".encodeToByteArray()))
        assertNull(decode("<!-- <svg/> --><html/>".encodeToByteArray()))
        assertNull(decode(gzip("unrelated data")))
        assertEquals(40, decode("\uFEFF<?xml version='1.0'?><!--icon-->$svg".encodeToByteArray())?.image?.width)
        assertEquals(40, decode(gzip(svg))?.image?.width)
        assertEquals(40, decode("  <!--icon-->$svg".encodeToByteArray())?.image?.width)
        assertEquals(40, decode((" ".repeat(1100) + svg).encodeToByteArray(), mime = "IMAGE/SVG+XML; charset=utf-8")?.image?.width)
    }

    @Test
    fun enforcesEncodedAndInflatedLimits() = runTest {
        val bytes = svg.encodeToByteArray()
        val limited = KanvasSvgDecoder.Factory(parseOptions = SvgParseOptions { maxBytes = bytes.size })
        assertEquals(40, decode(bytes, limited)?.image?.width)
        val compressed = gzip(" ".repeat(4096))
        val small = KanvasSvgDecoder.Factory(parseOptions = SvgParseOptions { maxBytes = 128 })
        assertNull(decode(compressed, small))
        val svgz = gzip(svg.replace("</svg>", " ".repeat(4096) + "</svg>"))
        assertTrue(svgz.size < 128)
        val error = assertFailsWith<SvgException> { decode(svgz, small, mime = "image/svg+xml") }
        assertEquals(SvgFailureReason.InputLimitExceeded, error.reason)
    }

    @Test
    fun vectorTargetsAreIndependentAndRedrawAfterSourceClose() = runTest {
        val vector = KanvasSvgDecoder.Factory(renderToBitmap = false)
        val options = Options(context, Size(1, Dimension.Undefined))
        val tiny = checkNotNull(decode(decoder = vector, options = options)).image
        assertEquals(1, tiny.width)
        assertEquals(1, tiny.height)
        val first = checkNotNull(decode(decoder = vector)).image
        val second = checkNotNull(decode(decoder = vector)).image
        assertFalse(first.shareable)
        assertTrue(first !== second)
        repeat(2) { assertEquals(0xff000000.toInt(), first.toBitmap().pixel(5, 5)) }
    }

    @Test
    fun cancelledRequestStopsBeforeParsing() = runTest {
        var stopped = false
        launch {
            cancel()
            try {
                decode()
            } catch (e: CancellationException) {
                stopped = true
                throw e
            }
        }.join()
        assertTrue(stopped)
    }

    @Test
    fun propagatesFailures() = runTest {
        val limited = KanvasSvgDecoder.Factory(parseOptions = SvgParseOptions { maxBytes = 16 })
        val error = assertFailsWith<SvgException> { decode(decoder = limited) }
        assertEquals(SvgFailureReason.InputLimitExceeded, error.reason)
        assertFailsWith<SvgException> { decode("<svg>".encodeToByteArray()) }
    }

    @Test
    fun requestVariablesOverrideDefaultsAndUseStableCacheKeys() = runTest {
        val defaults = SvgRenderOptions { cssVariables = mapOf("--fill" to "red", "--other" to "green") }
        val variables = linkedMapOf("--fill" to "blue", "--alpha" to "1")
        fun request(dark: Boolean) = ImageRequest.Builder(context)
            .data(svg)
            .memoryCacheKey("icon")
            .kanvasSvg(darkMode = dark, cssVariables = variables)
            .build()
        val first = request(false)
        variables.remove("--fill")
        variables["--fill"] = "blue"
        assertEquals(first.memoryCacheKeyExtras, request(false).memoryCacheKeyExtras)
        assertFalse(first.memoryCacheKeyExtras == request(true).memoryCacheKeyExtras)
        variables["--fill"] = "yellow"
        assertFalse(first.memoryCacheKeyExtras == request(false).memoryCacheKeyExtras)
        val render = Options(context, extras = first.extras).svgRenderOptions(defaults)
        assertEquals(mapOf("--fill" to "blue", "--alpha" to "1", "--other" to "green"), render.cssVariables)
        assertFalse(render.darkMode)
    }

    @Test
    fun switchingFactoriesDoesNotReuseTheWrongBitmap() = runTest {
        suspend fun load(decoder: KanvasSvgDecoder.Factory): SuccessResult {
            val request = ImageRequest.Builder(context)
                .data(svg.encodeToByteArray())
                .size(40, 20)
                .memoryCacheKey("shared")
                .kanvasSvg(factory = decoder)
                .build()
            return assertIs<SuccessResult>(loader.execute(request))
        }
        assertIs<BitmapImage>(load(factory).image)
        assertIs<KanvasSvgImage>(load(KanvasSvgDecoder.Factory(renderToBitmap = false)).image)
        val blue = KanvasSvgDecoder.Factory(renderOptions = SvgRenderOptions { currentColor = Color.Blue })
        assertEquals(0xff0000ff.toInt(), load(blue).image.toBitmap().pixel(5, 5))
        assertEquals(DataSource.MEMORY_CACHE, load(factory).dataSource)
        assertEquals(DataSource.MEMORY_CACHE, load(KanvasSvgDecoder.Factory()).dataSource)
        val sameBlue = KanvasSvgDecoder.Factory(renderOptions = SvgRenderOptions { currentColor = Color.Blue })
        assertEquals(DataSource.MEMORY_CACHE, load(sameBlue).dataSource)
    }

    @Test
    fun factoryCacheKeysRespectLimitsStylesAndCallbacks() {
        fun key(options: SvgRenderOptions) = KanvasSvgDecoder.Factory(renderOptions = options).cacheKey
        val first = SvgRenderOptions { cssVariables = mapOf("--a" to "red", "--b" to "blue") }
        val reordered = SvgRenderOptions { cssVariables = mapOf("--b" to "blue", "--a" to "red") }
        assertEquals(key(first), key(reordered))
        assertNotEquals(key(first), key(SvgRenderOptions { cssVariables = mapOf("--a" to "red/--b:blue") }))
        assertNotEquals(key(first), key(first.newBuilder().apply { sampleTimeMillis = 100 }.build()))
        val limited = KanvasSvgDecoder.Factory(parseOptions = SvgParseOptions { maxBytes = 16 })
        assertNotEquals(factory.cacheKey, limited.cacheKey)
        val external = SvgRenderOptions { styleSheetLoader = SvgStyleSheetLoader { null } }
        val withLoader = KanvasSvgDecoder.Factory(renderOptions = external)
        assertNotEquals(withLoader.cacheKey, key(external))
    }

    @Test
    fun requestColorsStaySeparateInMemoryCache() = runTest {
        fun request(color: Color) = ImageRequest.Builder(context)
            .data(svg.encodeToByteArray())
            .size(40, 20)
            .memoryCacheKey("icon")
            .kanvasSvg(currentColor = color)
            .build()
        val red = assertIs<SuccessResult>(loader.execute(request(Color.Red)))
        val blue = assertIs<SuccessResult>(loader.execute(request(Color.Blue)))
        assertFalse(red.memoryCacheKey == blue.memoryCacheKey)
        val cached = assertIs<SuccessResult>(loader.execute(request(Color.Red)))
        assertEquals(DataSource.MEMORY_CACHE, cached.dataSource)
        assertEquals(0xffff0000.toInt(), red.image.toBitmap().pixel(5, 5))
        assertEquals(0xff0000ff.toInt(), blue.image.toBitmap().pixel(5, 5))
    }
}
