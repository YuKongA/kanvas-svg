package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Bitmap
import io.github.yukonga.kanvassvg.graphics.DecodedSvgRaster
import io.github.yuroyami.imagekodec.ImageDecodeException
import io.github.yuroyami.imagekodec.ImageKodec

private const val MaxCmykFramePixels = 4 * 1024 * 1024

/** Applies media-white scaling before CMYK ink is converted to the display gamut. */
internal fun decodeAbsoluteCmykJpeg(
    bytes: ByteArray, profile: SvgIccProfile, rasterSide: Int,
    chargeSource: (Int) -> Boolean, chargePixels: (Int, Int) -> Unit,
): DecodedSvgRaster? {
    val info = ImageKodec.probeOrNull(bytes) ?: return null
    val framePixels = info.width.toLong() * info.height
    if (info.bitDepth != 8 || framePixels !in 1..MaxCmykFramePixels || !chargeSource(framePixels.toInt())) return null
    var reduction = 1
    while (reduction < 8 && sampled(maxOf(info.width, info.height), reduction) > rasterSide) reduction *= 2
    val components = try {
        ImageKodec.decodeJpegComponents(bytes, reduction)
    } catch (_: ImageDecodeException) {
        return null
    }
    if (components.componentCount != 4) return null
    val ycck = components.adobeTransform == 2
    val step = sampled(maxOf(components.width, components.height), rasterSide)
    val width = sampled(components.width, step)
    val height = sampled(components.height, step)
    chargePixels(width, height)
    val samples = components.samples
    val ink = DoubleArray(4)
    val row = IntArray(width)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    var complete = false
    try {
        var previous = 0
        var rgb = 0
        for (y in 0 until height) {
            var offset = y * step * components.width * 4
            for (x in 0 until width) {
                val a = samples[offset].toInt() and 255
                val b = samples[offset + 1].toInt() and 255
                val c = samples[offset + 2].toInt() and 255
                val k = samples[offset + 3].toInt() and 255
                val packed = (a shl 24) or (b shl 16) or (c shl 8) or k
                if (rgb == 0 || packed != previous) {
                    if (ycck) {
                        // In Adobe YCCK the YCbCr channels map to ink, and only K is inverted.
                        val cb = b - 128
                        val cr = c - 128
                        ink[0] = (a + 1.402 * cr) / 255
                        ink[1] = (a - 0.344136 * cb - 0.714136 * cr) / 255
                        ink[2] = (a + 1.772 * cb) / 255
                    } else {
                        ink[0] = (255 - a) / 255.0
                        ink[1] = (255 - b) / 255.0
                        ink[2] = (255 - c) / 255.0
                    }
                    ink[3] = (255 - k) / 255.0
                    rgb = profile.toSrgb(ink, 4) ?: return null
                    previous = packed
                }
                row[x] = rgb
                offset += step * 4
            }
            bitmap.setPixels(row, 0, width, 0, y, width, 1)
        }
        complete = true
        return DecodedSvgRaster(bitmap, info.width, info.height)
    } finally {
        if (!complete) bitmap.recycle()
    }
}

private fun sampled(size: Int, stride: Int) = (size - 1) / stride + 1
