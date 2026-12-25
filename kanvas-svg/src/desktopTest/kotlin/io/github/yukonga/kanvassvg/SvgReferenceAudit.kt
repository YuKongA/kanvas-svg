package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import javax.imageio.ImageIO
import kotlin.math.abs

private const val MaxBytes = 2 * 1024 * 1024
private const val MaxSide = 1024
private const val PlanHeader = "source\trelation\treference\tstatus\treference_query\treference_fragment\tfuzzy"

fun main(args: Array<String>) {
    require(args.size in 3..5) { "Expected suite root, comparison plan, report path, optional viewport WxH and browser capture root" }
    val viewport = args.getOrNull(3)?.let { size ->
        val dimensions = size.split('x', limit = 3).map(String::toIntOrNull)
        val width = dimensions.getOrNull(0)
        val height = dimensions.getOrNull(1)
        require(dimensions.size == 2 && width != null && height != null && width in 1..MaxSide && height in 1..MaxSide) {
            "Invalid document viewport: $size"
        }
        SvgSize(width, height)
    }
    val root = File(args[0]).canonicalFile
    require(root.isDirectory) { "Suite root is not a directory: $root" }
    val captures = args.getOrNull(4)?.let { path ->
        File(path).canonicalFile.also { require(it.isDirectory) { "Browser capture root is not a directory: $it" } }
    }
    val plan = File(args[1])
    val output = File(args[2])
    output.parentFile?.mkdirs()
    val counts = sortedMapOf<String, Int>()
    plan.bufferedReader().use { input ->
        require(input.readLine() == PlanHeader) { "Invalid comparison plan header: $plan" }
        output.bufferedWriter().use { report ->
            report.appendLine("$PlanHeader\tresult\tdifferent_pixels\tmax_channel_delta\tnote")
            input.lineSequence().forEachIndexed { index, row ->
                val fields = row.split('\t')
                require(fields.size == 7) { "Expected seven fields at $plan:${index + 2}" }
                val result = compare(root, fields, viewport, captures)
                counts[result.status] = counts.getOrDefault(result.status, 0) + 1
                report.appendLine("$row\t${result.status}\t${result.differentPixels ?: ""}\t${result.maxChannelDelta ?: ""}\t${result.note}")
            }
        }
    }
    println("${counts.values.sum()} comparisons: ${counts.entries.joinToString { "${it.key}=${it.value}" }}")
    println(output.absolutePath)
}

private data class Result(
    val status: String,
    val differentPixels: Int? = null,
    val maxChannelDelta: Int? = null,
    val note: String = "",
)

private fun compare(root: File, fields: List<String>, viewport: SvgSize?, captures: File?): Result {
    val (sourcePath, relation, targetPath, status, query) = fields
    val blank = status == "blank-pair"
    val html = status == "html-reference"
    if (!blank && !html && status != "svg-pair" && status != "png-pair") return Result(status)
    if (query.isNotEmpty()) return Result("reference-query")
    val fuzzy = fields[6].takeIf(String::isNotEmpty)?.split(',')?.map(String::toInt)
    try {
        val source = root.localFile(sourcePath) ?: return Result("missing-source")
        val capture = if ((html || status == "svg-pair") && fields[5].isEmpty()) {
            captures?.localFile("$targetPath.png")
        } else null
        if (html && capture == null) return Result(status)
        val target = if (blank) null else capture ?: root.localFile(targetPath) ?: return Result("missing-reference")
        if (source.length() > MaxBytes || (target?.length() ?: 0) > MaxBytes) return Result("input-limit")
        val expectedPng = if (capture != null || status == "png-pair") {
            ImageIO.read(requireNotNull(target)) ?: return Result("reference-rejected")
        } else null
        val side = if (expectedPng == null) MaxSide else maxOf(expectedPng.width, expectedPng.height)
        if (side > MaxSide) return Result("reference-limit")
        val actual = raster(root, source, side, viewport = viewport) ?: return Result("source-rejected")
        val expectedSvg = if (target != null && expectedPng == null) {
            raster(root, target, side, fields[5], viewport) ?: return Result("reference-rejected")
        } else null
        val expectedWidth = expectedPng?.width ?: expectedSvg?.width ?: actual.width
        val expectedHeight = expectedPng?.height ?: expectedSvg?.height ?: actual.height
        if (actual.width != expectedWidth || actual.height != expectedHeight) {
            return Result("size-difference", note = "${actual.width}x${actual.height} vs ${expectedWidth}x$expectedHeight")
        }
        var different = 0
        var maximum = 0
        for (y in 0 until actual.height) for (x in 0 until actual.width) {
            val a = actual[x, y].toArgb()
            val b = when {
                expectedPng != null -> expectedPng.getRGB(x, y)
                expectedSvg != null -> expectedSvg[x, y].toArgb()
                else -> 0
            }
            val delta = visualDelta(a, b)
            if (delta != 0) different++
            maximum = maxOf(maximum, delta)
        }
        val equal = if (fuzzy == null) different == 0 else {
            val (minChannel, maxChannel, minPixels, maxPixels) = fuzzy
            (different == 0 && minPixels == 0) ||
                (maximum in minChannel..maxChannel && different in minPixels..maxPixels)
        }
        val passed = when (relation) {
            "match" -> equal
            "mismatch" -> !equal
            else -> error("Unknown reference relation: $relation")
        }
        return Result(if (passed) "pixel-pass" else "pixel-difference", different, maximum,
            note = if (capture == null) "" else "browser-png")
    } catch (error: IOException) {
        return Result("read-error", note = error.javaClass.simpleName)
    }
}

private fun File.localFile(path: String): File? {
    val source = resolve(path).canonicalFile
    return source.takeIf { it.toPath().startsWith(toPath()) && it.isFile }
}

private fun raster(root: File, file: File, side: Int, fragment: String = "", viewport: SvgSize? = null): PixelMap? {
    val document = parseSvgDocument(file.readBytes(), SvgParseOptions { maxBytes = MaxBytes }) ?: return null
    return document.render(SvgRenderOptions {
        this.viewport = viewport
        maxLayoutSide = MaxSide
        maxRasterSide = side
        maxRasterScale = 1f
        this.fragment = fragment.takeIf(String::isNotEmpty)
        imageResolver = SvgImageResolver { root.referenceImage(file, it) }
        styleSheetLoader = SvgStyleSheetLoader { href ->
            root.referenceResource(file, href)?.takeIf { it.extension.equals("css", true) }?.readText()
        }
    })?.bitmap?.toPixelMap()
}

private fun File.referenceResource(document: File, href: String): File? {
    val uri = try {
        URI(href)
    } catch (_: URISyntaxException) {
        return null
    }
    if (uri.isAbsolute || uri.rawAuthority != null || uri.rawQuery != null) return null
    val path = uri.path?.takeIf(String::isNotEmpty) ?: return null
    val candidate = if (path.startsWith('/')) resolve(path.trimStart('/')) else document.parentFile.resolve(path)
    val file = candidate.canonicalFile
    return file.takeIf { it.toPath().startsWith(toPath()) && it.isFile && it.length() <= MaxBytes }
}

private fun File.referenceImage(document: File, href: String): SvgImageResource? {
    val file = referenceResource(document, href) ?: return null
    val mime = when (val extension = file.extension.lowercase()) {
        "svg", "svgz" -> SVG_MIME_TYPE
        "jpg", "jpeg" -> "image/jpeg"
        "icc", "icm" -> "application/vnd.iccprofile"
        "woff", "woff2", "ttf", "otf", "sfnt" -> "font/$extension"
        "ttc", "otc" -> "font/collection"
        "png", "gif", "webp", "avif" -> "image/$extension"
        else -> return null
    }
    return SvgImageResource(mime, file.readBytes())
}

private fun visualDelta(a: Int, b: Int): Int {
    val alphaA = a ushr 24
    val alphaB = b ushr 24
    var delta = 0
    for (shift in 0..16 step 8) {
        val channelA = whiteCompositeChannel(a, shift, alphaA)
        val channelB = whiteCompositeChannel(b, shift, alphaB)
        delta = maxOf(delta, abs(channelA - channelB))
    }
    return delta
}

private fun whiteCompositeChannel(argb: Int, shift: Int, alpha: Int): Int =
    (((argb ushr shift and 255) * alpha) + 127) / 255 + 255 - alpha
