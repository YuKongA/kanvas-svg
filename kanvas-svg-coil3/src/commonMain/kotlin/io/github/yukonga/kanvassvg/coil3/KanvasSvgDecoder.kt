package io.github.yukonga.kanvassvg.coil3

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import coil3.Bitmap
import coil3.Image
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DecodeResult
import coil3.decode.DecodeUtils
import coil3.decode.Decoder
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.request.maxBitmapSize
import coil3.size.isOriginal
import coil3.util.component1
import coil3.util.component2
import io.github.yukonga.kanvassvg.ParsedSvgDocument
import io.github.yukonga.kanvassvg.SvgException
import io.github.yukonga.kanvassvg.SvgFailureReason
import io.github.yukonga.kanvassvg.SvgParseOptions
import io.github.yukonga.kanvassvg.SvgRenderOptions
import io.github.yukonga.kanvassvg.SvgResult
import io.github.yukonga.kanvassvg.parseSvgDocumentResult
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okio.BufferedSource
import okio.ByteString.Companion.decodeHex
import okio.use
import kotlin.math.roundToInt
import coil3.Canvas as CoilCanvas

/** Decodes a static SVG or SVGZ sample. Register [Factory] with the image loader. */
public class KanvasSvgDecoder private constructor(
    private val source: BufferedSource,
    private val options: Options,
    private val factory: Factory,
    private val probeGzip: Boolean,
) : Decoder {
    public class Factory(
        public val renderToBitmap: Boolean = true,
        public val parseOptions: SvgParseOptions = SvgParseOptions.Default,
        public val renderOptions: SvgRenderOptions = SvgRenderOptions.Default,
    ) : Decoder.Factory {
        internal val cacheKey by lazy { svgFactoryCacheKey() }

        override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
            val source = result.source.source()
            val declared = result.mimeType?.substringBefore(';')?.trim().equals("image/svg+xml", ignoreCase = true)
            val probeGzip = !declared && source.rangeEquals(0, gzipMagic)
            if (!declared && !probeGzip && !source.hasSvgTag(parseOptions.maxBytes)) return null
            return KanvasSvgDecoder(source, options, this, probeGzip)
        }
    }

    override suspend fun decode(): DecodeResult? {
        val context = currentCoroutineContext()
        context.ensureActive()
        // Gzip has no SVG-specific signature. Keep the source intact for subsequent decoders.
        val limit = factory.parseOptions.maxBytes
        if (source.request(limit.toLong() + 1)) {
            if (probeGzip) return null
            throw SvgException(SvgFailureReason.InputLimitExceeded, "SVG input exceeds $limit bytes")
        }
        val bytes = if (probeGzip) source.peek().use { it.readByteArray() } else source.readByteArray()
        context.ensureActive()
        val parsed = parseSvgDocumentResult(bytes, factory.parseOptions)
        if (probeGzip && parsed is SvgResult.Failure &&
            (parsed.reason == SvgFailureReason.InvalidInput || parsed.reason == SvgFailureReason.InputLimitExceeded)
        ) return null
        val document = parsed.getOrThrow()
        context.ensureActive()
        val render = options.svgRenderOptions(factory.renderOptions)
        val image = if (factory.renderToBitmap) {
            document.renderResult(render) { layout ->
                context.ensureActive()
                scaleFor(layout)
            }.getOrThrow().bitmap.coilBitmap().asImage()
        } else {
            val layout = document.measurePreciseLayoutSizeResult(render).getOrThrow()
            context.ensureActive()
            val scale = scaleFor(layout)
            KanvasSvgImage(
                document, render, bytes.size.toLong(),
                (layout.width * scale).roundToInt().coerceAtLeast(1),
                (layout.height * scale).roundToInt().coerceAtLeast(1),
            )
        }
        return DecodeResult(image, isSampled = factory.renderToBitmap)
    }

    @OptIn(coil3.annotation.ExperimentalCoilApi::class)
    private fun scaleFor(layout: Size): Float {
        val width = layout.width
        val height = layout.height
        val (dstWidth, dstHeight) = DecodeUtils.computeDstSize(
            width.roundToInt(), height.roundToInt(), options.size, options.scale, options.maxBitmapSize,
        )
        return DecodeUtils.computeSizeMultiplier(
            width, height,
            if (options.size.isOriginal) width else dstWidth.toFloat(),
            if (options.size.isOriginal) height else dstHeight.toFloat(),
            options.scale, options.maxBitmapSize,
        )
    }
}

private val gzipMagic = "1f8b".decodeHex()
private val xmlStartBytes = setOf('<'.code, ' '.code, '\t'.code, '\n'.code, '\r'.code, 0xef.toByte().toInt())
private val svgRoot = Regex("""<([A-Za-z_][\w.-]*:)?svg[\s/>]""")

private fun BufferedSource.hasSvgTag(limit: Int): Boolean {
    val end = minOf(limit, 1024).toLong()
    if (!request(1) || buffer[0].toInt() !in xmlStartBytes) return false
    request(end)
    val header = peek().use { it.readUtf8(minOf(end, buffer.size)) }.removePrefix("\uFEFF").trimStart()
    var offset = 0
    while (offset < header.length) {
        val terminator = when {
            header.startsWith("<?", offset) -> "?>"
            header.startsWith("<!--", offset) -> "-->"
            header.startsWith("<!DOCTYPE", offset) -> {
                // Internal subsets may contain markup. Only inspect the declared root name.
                return svgRoot.matchesAt("<" + header.substring(offset + 9).trimStart(), 0)
            }
            else -> return svgRoot.matchesAt(header, offset)
        }
        val close = header.indexOf(terminator, offset + 2)
        if (close < 0) return false
        offset = close + terminator.length
        while (offset < header.length && header[offset].isWhitespace()) offset++
    }
    return false
}

/** A decoded vector. Playback state belongs to each Compose target. */
public class KanvasSvgImage internal constructor(
    public val document: ParsedSvgDocument,
    public val options: SvgRenderOptions,
    override val size: Long,
    override val width: Int,
    override val height: Int,
) : Image {
    // Resolve lazy document metrics and request-dependent CSS in Coil's decoder context.
    public val isAnimated: Boolean = document.animationDurationMillis(options) != 0L
    override val shareable: Boolean = false

    override fun draw(canvas: CoilCanvas) {
        // Drawing happens after Coil reports success. Match SvgPainter on draw failures.
        document.draw(canvas.composeCanvas(), Size(width.toFloat(), height.toFloat()), options)
    }
}

internal expect fun ImageBitmap.coilBitmap(): Bitmap
internal expect fun CoilCanvas.composeCanvas(): Canvas
