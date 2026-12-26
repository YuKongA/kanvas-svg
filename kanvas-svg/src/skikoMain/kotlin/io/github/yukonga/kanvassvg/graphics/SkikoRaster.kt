package io.github.yukonga.kanvassvg.graphics

import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.skiaCanvas
import org.jetbrains.skia.Bitmap as SkBitmap
import org.jetbrains.skia.Canvas as SkCanvas
import org.jetbrains.skia.Codec
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint as SkPaint
import org.jetbrains.skia.Rect as SkRect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.impl.use
import kotlin.math.ceil
import kotlin.math.floor

internal actual class Bitmap(internal val native: SkBitmap) {
    private var canvases: MutableList<SkCanvas>? = null
    private var pixelWriter: PixelWriter? = null

    actual val width: Int get() = native.width
    actual val height: Int get() = native.height

    internal fun newCanvas(): SkCanvas {
        val owned = canvases ?: ArrayList<SkCanvas>(1).also { canvases = it }
        return SkCanvas(native).also(owned::add)
    }

    // Filter and mask buffers expose straight-alpha ARGB, independent of Skia's native pixel layout.
    actual fun getPixels(pixels: IntArray, offset: Int, stride: Int, x: Int, y: Int, width: Int, height: Int) {
        if (width == 0 || height == 0) return
        val info = straightAlphaInfo(width, height)
        val bytes = checkNotNull(native.readPixels(info, info.minRowBytes, x, y)) { "Could not read SVG bitmap pixels" }
        var source = 0
        for (row in 0 until height) {
            val start = offset + row * stride
            for (index in start until start + width) {
                val blue = bytes[source++].toInt() and 0xff
                val green = bytes[source++].toInt() and 0xff
                val red = bytes[source++].toInt() and 0xff
                val alpha = bytes[source++].toInt() and 0xff
                pixels[index] = Color.argb(alpha, red, green, blue)
            }
        }
    }

    actual fun setPixels(pixels: IntArray, offset: Int, stride: Int, x: Int, y: Int, width: Int, height: Int) {
        if (width == 0 || height == 0) return
        val writer = pixelWriter ?: PixelWriter(newCanvas()).also { pixelWriter = it }
        writer.write(pixels, offset, stride, x, y, width, height)
    }

    actual fun createCompatibleBitmap(): Bitmap = createBitmap(width, height, Config.ARGB_8888)

    private fun releaseCanvases() {
        pixelWriter?.source?.close()
        pixelWriter = null
        canvases?.forEach(SkCanvas::close)
        canvases = null
    }

    actual fun recycle() {
        if (native.isClosed) return
        releaseCanvases()
        native.close()
    }

    actual fun asImageBitmap(): ImageBitmap = freeze().asComposeImageBitmap()

    // The renderer samples offscreen bitmaps only after drawing finishes. Immutable pixels
    // let Skia share them with images and shaders instead of making another raster copy.
    internal fun freeze(): SkBitmap {
        releaseCanvases()
        return native.setImmutable()
    }

    actual enum class Config { ARGB_8888 }

    actual companion object {
        actual fun createBitmap(width: Int, height: Int, config: Config): Bitmap {
            val info = when (config) {
                Config.ARGB_8888 -> rasterInfo(width, height)
            }
            return Bitmap(checkNotNull(allocateBitmap(info, zeroPixels = true)) { "Could not allocate SVG bitmap" })
        }
    }

    private class PixelWriter(private val canvas: SkCanvas) {
        val source = SkBitmap()
        private var info = ImageInfo.DEFAULT
        private var bytes = ByteArray(0)

        fun write(pixels: IntArray, offset: Int, stride: Int, x: Int, y: Int, width: Int, height: Int) {
            if (info.width != width || info.height != height) {
                info = straightAlphaInfo(width, height)
                bytes = ByteArray(info.computeMinByteSize())
            }
            var destination = 0
            for (row in 0 until height) {
                val start = offset + row * stride
                for (index in start until start + width) {
                    val color = pixels[index]
                    bytes[destination++] = Color.blue(color).toByte()
                    bytes[destination++] = Color.green(color).toByte()
                    bytes[destination++] = Color.red(color).toByte()
                    bytes[destination++] = Color.alpha(color).toByte()
                }
            }
            check(source.installPixels(info, bytes, info.minRowBytes) && canvas.writePixels(source, x, y)) {
                "Could not write SVG bitmap pixels"
            }
        }
    }
}

internal actual class Canvas private constructor(
    internal val native: SkCanvas,
    private val ownsBitmap: Boolean,
    private val canvasWidth: Int,
    private val canvasHeight: Int,
) {
    private val baseMatrix: Matrix33 = if (ownsBitmap) Matrix33.IDENTITY else native.localToDeviceAsMatrix33
    private val baseInverse: Matrix33 = if (ownsBitmap) Matrix33.IDENTITY else {
        val inverse = Matrix()
        if (Matrix(baseMatrix).invert(inverse)) inverse.native else Matrix33.IDENTITY
    }

    actual constructor(bitmap: Bitmap) : this(bitmap.newCanvas(), true, bitmap.width, bitmap.height)

    actual constructor(composeCanvas: ComposeCanvas, width: Int, height: Int) : this(
        composeCanvas.skiaCanvas,
        ownsBitmap = false,
        canvasWidth = width,
        canvasHeight = height,
    )

    internal constructor(skCanvas: SkCanvas, width: Int, height: Int) : this(
        skCanvas,
        ownsBitmap = false,
        canvasWidth = width,
        canvasHeight = height,
    )

    actual val width: Int get() = canvasWidth
    actual val height: Int get() = canvasHeight
    actual val isHardwareAccelerated: Boolean get() = !ownsBitmap
    actual val saveCount: Int get() = native.saveCount
    actual val clipBounds: Rect get() = native.localClipBounds.let {
        Rect(floor(it.left).toInt(), floor(it.top).toInt(), ceil(it.right).toInt(), ceil(it.bottom).toInt())
    }

    actual fun save(): Int = native.save()
    actual fun saveLayer(bounds: RectF?, paint: Paint?): Int = native.saveLayer(bounds?.native, paint?.native)
    actual fun saveLayerAlpha(bounds: RectF?, alpha: Int): Int = SkPaint().use {
        it.alpha = alpha
        native.saveLayer(bounds?.native, it)
    }

    actual fun restoreToCount(count: Int) { native.restoreToCount(count) }

    actual fun clipRect(rect: Rect) = clipRect(rect.left.toFloat(), rect.top.toFloat(), rect.right.toFloat(), rect.bottom.toFloat())

    actual fun clipRect(rect: RectF) { native.clipRect(rect.native, antiAlias = true) }

    actual fun clipRect(left: Float, top: Float, right: Float, bottom: Float) {
        native.clipRect(left, top, right, bottom, antiAlias = false)
    }

    actual fun clipPath(path: Path): Boolean {
        native.clipPath(path.native, antiAlias = true)
        return !native.localClipBounds.isEmpty
    }

    actual fun translate(dx: Float, dy: Float) { native.translate(dx, dy) }
    actual fun scale(sx: Float, sy: Float) { native.scale(sx, sy) }
    actual fun rotate(degrees: Float) { native.rotate(degrees) }
    actual fun concat(matrix: Matrix) { native.concat(matrix.native) }

    actual fun getMatrix(matrix: Matrix) {
        val current = native.localToDeviceAsMatrix33
        matrix.native = if (ownsBitmap) current else baseInverse.makeConcat(current)
    }

    actual fun setMatrix(matrix: Matrix?) {
        if (ownsBitmap) {
            if (matrix == null) native.resetMatrix()
            else native.setMatrix(matrix.native)
        } else {
            native.setMatrix(if (matrix == null) baseMatrix else baseMatrix.makeConcat(matrix.native))
        }
    }

    actual fun drawPath(path: Path, paint: Paint) { native.drawPath(path.native, paint.native) }

    actual fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
        native.drawRect(SkRect(left, top, right, bottom), paint.native)
    }

    actual fun drawMutableBitmap(bitmap: Bitmap, paint: Paint) {
        val bounds = SkRect(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
        Image.makeFromBitmap(bitmap.native).use { image ->
            native.drawImageRect(image, bounds, bounds, paint.sampling, paint.native, strict = true)
        }
    }

    actual fun drawBitmap(bitmap: Bitmap, x: Float, y: Float, paint: Paint) {
        val width = bitmap.width.toFloat()
        val height = bitmap.height.toFloat()
        drawBitmap(bitmap, null, SkRect(x, y, x + width, y + height), paint)
    }

    actual fun drawBitmap(bitmap: Bitmap, source: Rect?, destination: RectF, paint: Paint) =
        drawBitmap(bitmap, source, destination.native, paint)

    private fun drawBitmap(bitmap: Bitmap, source: Rect?, destination: SkRect, paint: Paint) {
        val src = if (source == null) SkRect(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat()) else
            SkRect(source.left.toFloat(), source.top.toFloat(), source.right.toFloat(), source.bottom.toFloat())
        Image.makeFromBitmap(bitmap.freeze()).use { image ->
            native.drawImageRect(image, src, destination, paint.sampling, paint.native, strict = true)
        }
    }
}

internal actual fun decodeSvgRaster(
    bytes: ByteArray,
    mime: String,
    rasterSide: Int,
    chargePixels: (Int, Int) -> Unit,
    chargeInflatedBytes: (Int) -> Unit,
    transform: ((Int) -> Int)?,
): DecodedSvgRaster? {
    if (mime == "image/avif") return decodeSvgAvif(bytes, rasterSide, chargePixels, transform)
    val expected = when (mime) {
        "image/png" -> EncodedImageFormat.PNG
        "image/jpeg" -> EncodedImageFormat.JPEG
        "image/gif" -> EncodedImageFormat.GIF
        "image/webp" -> EncodedImageFormat.WEBP
        else -> return null
    }
    return Data.makeFromBytes(bytes).use { data ->
        val codec = try {
            Codec.makeFromData(data)
        } catch (_: IllegalArgumentException) {
            return null
        }
        codec.use {
            if (codec.encodedImageFormat != expected) return null
            val size = codec.size
            if (size.x <= 0 || size.y <= 0) return null
            var sample = 1
            val longestSide = maxOf(size.x, size.y)
            while (sampledSize(longestSide, sample) > rasterSide) sample *= 2
            val width = sampledSize(size.x, sample)
            val height = sampledSize(size.y, sample)
            if (expected == EncodedImageFormat.PNG && sample > 1 && size.x.toLong() * size.y > 16_777_216L) {
                val sampled = sampleLargePng(bytes, size.x, size.y, sample, chargePixels, chargeInflatedBytes, transform)
                if (sampled != null) return DecodedSvgRaster(sampled, size.x, size.y)
            }
            val decodeSample = when (expected) {
                EncodedImageFormat.JPEG -> minOf(sample, 8)
                EncodedImageFormat.WEBP -> sample
                // SkCodec does not expose scanline sampling for these formats through Skiko.
                else -> 1
            }
            val decodeWidth = sampledSize(size.x, decodeSample)
            val decodeHeight = sampledSize(size.y, decodeSample)
            val needsScaling = decodeWidth != width || decodeHeight != height
            if (decodeWidth.toLong() * decodeHeight > Int.MAX_VALUE / 4) return null
            chargePixels(width, height)
            if (needsScaling) chargePixels(decodeWidth, decodeHeight)
            val straightAlpha = transform != null
            val decoded = decodeBitmap(codec, decodeWidth, decodeHeight, straightAlpha) ?: return null
            val bitmap = if (needsScaling) decoded.use { resizeBitmap(it, width, height, straightAlpha) }
                else Bitmap(decoded.setImmutable())
            if (bitmap == null) return null
            val output = if (transform == null) bitmap else convertSvgRasterColors(bitmap, chargePixels, transform)
            DecodedSvgRaster(output, size.x, size.y)
        }
    }
}

private fun sampledSize(size: Int, sample: Int): Int = ((size.toLong() - 1) / sample + 1).toInt()

private fun straightAlphaInfo(width: Int, height: Int): ImageInfo =
    ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL, ColorSpace.sRGB)

private fun rasterInfo(width: Int, height: Int, alpha: ColorAlphaType = ColorAlphaType.PREMUL): ImageInfo =
    ImageInfo(width, height, ColorType.RGBA_8888, alpha, ColorSpace.sRGB)

private fun allocateBitmap(info: ImageInfo, zeroPixels: Boolean): SkBitmap? {
    val bitmap = SkBitmap()
    if (bitmap.allocPixelsFlags(info, zeroPixels)) return bitmap
    bitmap.close()
    return null
}

private fun decodeBitmap(codec: Codec, width: Int, height: Int, straightAlpha: Boolean): SkBitmap? {
    val alpha = when {
        codec.imageInfo.isOpaque -> ColorAlphaType.OPAQUE
        straightAlpha -> ColorAlphaType.UNPREMUL
        else -> ColorAlphaType.PREMUL
    }
    val bitmap = allocateBitmap(rasterInfo(width, height, alpha), zeroPixels = false) ?: return null
    var complete = false
    try {
        codec.readPixels(bitmap)
        complete = true
        return bitmap
    } catch (_: RuntimeException) {
        // Codec reports malformed input, unsupported conversions and invalid scales as runtime exceptions.
        return null
    } finally {
        if (!complete) bitmap.close()
    }
}

private fun resizeBitmap(source: SkBitmap, width: Int, height: Int, straightAlpha: Boolean): Bitmap? {
    val alpha = if (straightAlpha) ColorAlphaType.UNPREMUL else ColorAlphaType.PREMUL
    val bitmap = allocateBitmap(rasterInfo(width, height, alpha), zeroPixels = false) ?: return null
    var complete = false
    try {
        val sourcePixels = source.peekPixels() ?: return null
        val scaled = sourcePixels.use { src ->
            val destinationPixels = bitmap.peekPixels() ?: return null
            destinationPixels.use { dst -> src.scalePixels(dst, SamplingMode.LINEAR) }
        }
        if (!scaled) return null
        complete = true
        return Bitmap(bitmap.setImmutable())
    } finally {
        if (!complete) bitmap.close()
    }
}
