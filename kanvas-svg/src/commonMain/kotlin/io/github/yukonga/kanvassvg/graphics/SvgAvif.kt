package io.github.yukonga.kanvassvg.graphics

import io.github.yuroyami.imagekodec.ColorTarget
import io.github.yuroyami.imagekodec.ImageDecodeException
import io.github.yuroyami.imagekodec.ImageFormat
import io.github.yuroyami.imagekodec.ImageKodec

internal fun decodeSvgAvif(
    bytes: ByteArray,
    rasterSide: Int,
    chargePixels: (Int, Int) -> Unit,
    transform: ((Int) -> Int)?,
): DecodedSvgRaster? {
    if (ImageKodec.detect(bytes) != ImageFormat.AVIF) return null
    val info = ImageKodec.probeOrNull(bytes) ?: return null
    val sourceWidth = info.displayWidth
    val sourceHeight = info.displayHeight
    if (!info.isDecodable || sourceWidth <= 0 || sourceHeight <= 0 ||
        sourceWidth.toLong() * sourceHeight > Int.MAX_VALUE / 4
    ) return null

    var sample = 1
    val longestSide = maxOf(sourceWidth, sourceHeight)
    while ((longestSide - 1) / sample >= rasterSide) sample *= 2
    val width = (sourceWidth - 1) / sample + 1
    val height = (sourceHeight - 1) / sample + 1
    // A still image can require a full-size decode even when the requested bitmap is smaller.
    chargePixels(sourceWidth, sourceHeight)
    if (sample > 1) chargePixels(width, height)
    chargePixels(width, height)
    val colorTarget = if (transform == null) ColorTarget.Srgb() else ColorTarget.Source
    val decoded = try {
        ImageKodec.decodeDownscaledTo(bytes, width, height, applyOrientation = true, colorTarget = colorTarget)
    } catch (_: ImageDecodeException) {
        return null
    }
    val pixels = decoded.argb
    if (decoded.width != width || decoded.height != height || pixels.size < width * height) return null
    if (transform != null) for (index in pixels.indices) pixels[index] = transform(pixels[index])
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    var complete = false
    try {
        val rows = minOf(height, (16_384 / width).coerceAtLeast(1))
        for (y in 0 until height step rows) {
            bitmap.setPixels(pixels, y * width, width, 0, y, width, minOf(rows, height - y))
        }
        complete = true
        return DecodedSvgRaster(bitmap, sourceWidth, sourceHeight)
    } finally {
        if (!complete) bitmap.recycle()
    }
}
