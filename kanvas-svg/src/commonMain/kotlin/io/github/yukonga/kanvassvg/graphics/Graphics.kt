package io.github.yukonga.kanvassvg.graphics

import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.ImageBitmap

internal expect class Bitmap {
    val width: Int
    val height: Int

    fun getPixels(pixels: IntArray, offset: Int, stride: Int, x: Int, y: Int, width: Int, height: Int)
    fun setPixels(pixels: IntArray, offset: Int, stride: Int, x: Int, y: Int, width: Int, height: Int)
    fun createCompatibleBitmap(): Bitmap
    fun recycle()
    fun asImageBitmap(): ImageBitmap

    enum class Config { ARGB_8888 }

    companion object {
        fun createBitmap(width: Int, height: Int, config: Config): Bitmap
    }
}

internal expect class Canvas {
    constructor(bitmap: Bitmap)
    constructor(composeCanvas: ComposeCanvas, width: Int, height: Int)

    val width: Int
    val height: Int
    val isHardwareAccelerated: Boolean
    val saveCount: Int
    val clipBounds: Rect

    fun save(): Int
    fun saveLayer(bounds: RectF?, paint: Paint?): Int
    fun saveLayerAlpha(bounds: RectF?, alpha: Int): Int
    fun restoreToCount(count: Int)
    fun clipRect(rect: Rect)
    fun clipRect(rect: RectF)
    fun clipRect(left: Float, top: Float, right: Float, bottom: Float)
    fun clipPath(path: Path): Boolean
    fun translate(dx: Float, dy: Float)
    fun scale(sx: Float, sy: Float)
    fun rotate(degrees: Float)
    fun concat(matrix: Matrix)
    fun getMatrix(matrix: Matrix)
    fun setMatrix(matrix: Matrix?)
    fun drawPath(path: Path, paint: Paint)
    fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint)
    fun drawBitmap(bitmap: Bitmap, x: Float, y: Float, paint: Paint)
    fun drawMutableBitmap(bitmap: Bitmap, paint: Paint)
    fun drawBitmap(bitmap: Bitmap, source: Rect?, destination: RectF, paint: Paint)
}

internal expect class Paint(flags: Int = 0) {
    var alpha: Int
    var color: Int
    var style: Style
    var strokeWidth: Float
    var strokeCap: Cap
    var strokeJoin: Join
    var strokeMiter: Float
    var shader: Shader?
    var pathEffect: PathEffect?
    var blendMode: BlendMode?

    enum class Style { FILL, STROKE }
    enum class Cap { BUTT, ROUND, SQUARE }
    enum class Join { MITER, ROUND, BEVEL }

    companion object {
        val ANTI_ALIAS_FLAG: Int
        val FILTER_BITMAP_FLAG: Int
        val HIGH_QUALITY_BITMAP_FLAG: Int
    }
}

internal expect class Path() {
    val isEmpty: Boolean
    var fillType: FillType

    fun moveTo(x: Float, y: Float)
    fun lineTo(x: Float, y: Float)
    fun quadTo(x1: Float, y1: Float, x2: Float, y2: Float)
    fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float)
    fun arcTo(left: Float, top: Float, right: Float, bottom: Float, start: Float, sweep: Float, forceMoveTo: Boolean)
    fun addRect(left: Float, top: Float, right: Float, bottom: Float, direction: Direction)
    fun addOval(left: Float, top: Float, right: Float, bottom: Float, direction: Direction)
    fun addPath(path: Path, matrix: Matrix)
    fun close()
    fun reset()
    fun computeBounds(bounds: RectF, exact: Boolean)
    fun measuredLength(): Double
    fun computeStrokeBounds(paint: Paint, bounds: RectF)
    fun transform(matrix: Matrix)
    fun transform(matrix: Matrix, destination: Path)
    fun op(other: Path, op: Op): Boolean

    enum class Direction { CW }
    enum class FillType { WINDING, EVEN_ODD }
    enum class Op { INTERSECT, UNION, DIFFERENCE }
}

internal expect class Matrix() {
    constructor(other: Matrix)

    fun setScale(sx: Float, sy: Float)
    fun setTranslate(dx: Float, dy: Float)
    fun setValues(values: FloatArray)
    fun getValues(values: FloatArray)
    fun preConcat(other: Matrix)
    fun postConcat(other: Matrix)
    fun preTranslate(dx: Float, dy: Float)
    fun postTranslate(dx: Float, dy: Float)
    fun preScale(sx: Float, sy: Float)
    fun preRotate(degrees: Float)
    fun preRotate(degrees: Float, px: Float, py: Float)
    fun preSkew(sx: Float, sy: Float)
    fun mapPoints(points: FloatArray)
    fun mapVectors(vectors: FloatArray)
    fun mapRect(rect: RectF)
    fun invert(inverse: Matrix): Boolean
}

internal expect class RectF() {
    constructor(left: Float, top: Float, right: Float, bottom: Float)
    constructor(other: RectF)
    constructor(other: Rect)

    var left: Float
    var top: Float
    var right: Float
    var bottom: Float
    val isEmpty: Boolean

    fun width(): Float
    fun height(): Float
    fun set(left: Float, top: Float, right: Float, bottom: Float)
    fun setEmpty()
    fun offset(dx: Float, dy: Float)
    fun inset(dx: Float, dy: Float)
    fun union(other: RectF)
    fun intersect(other: RectF): Boolean
    fun intersect(left: Float, top: Float, right: Float, bottom: Float): Boolean
}

internal data class Rect(val left: Int, val top: Int, val right: Int, val bottom: Int)

internal object Color {
    const val BLACK: Int = -0x1000000
    const val TRANSPARENT: Int = 0

    fun alpha(color: Int): Int = color ushr 24
    fun red(color: Int): Int = (color ushr 16) and 0xff
    fun green(color: Int): Int = (color ushr 8) and 0xff
    fun blue(color: Int): Int = color and 0xff
    fun rgb(red: Int, green: Int, blue: Int): Int = argb(255, red, green, blue)
    fun argb(alpha: Int, red: Int, green: Int, blue: Int): Int =
        (alpha shl 24) or (red shl 16) or (green shl 8) or blue
}

internal enum class BlendMode {
    SRC, SRC_OVER, DST_IN, MULTIPLY, SCREEN, OVERLAY, DARKEN, LIGHTEN, COLOR_DODGE, COLOR_BURN,
    HARD_LIGHT, SOFT_LIGHT, DIFFERENCE, EXCLUSION, HUE, SATURATION, COLOR, LUMINOSITY,
}

internal expect class Shader {
    fun getLocalMatrix(matrix: Matrix): Boolean
    fun setLocalMatrix(matrix: Matrix?)

    enum class TileMode { CLAMP, REPEAT, MIRROR }
}

internal expect class PathEffect

internal expect fun BitmapShader(bitmap: Bitmap, tileX: Shader.TileMode, tileY: Shader.TileMode): Shader
internal expect fun ComposeShader(destination: Shader, source: Shader, mode: BlendMode): Shader
internal expect fun DashPathEffect(intervals: FloatArray, phase: Float): PathEffect
internal expect fun LinearGradient(
    x0: Float, y0: Float, x1: Float, y1: Float, colors: IntArray, positions: FloatArray?, tileMode: Shader.TileMode,
): Shader
internal expect fun LinearGradient(
    x0: Float, y0: Float, x1: Float, y1: Float, color0: Int, color1: Int, tileMode: Shader.TileMode,
): Shader
internal expect fun RadialGradient(
    x: Float, y: Float, radius: Float, colors: IntArray, positions: FloatArray?, tileMode: Shader.TileMode,
): Shader
internal expect fun RadialGradient(
    startX: Float, startY: Float, startRadius: Float, endX: Float, endY: Float, endRadius: Float,
    colors: IntArray, positions: FloatArray?, tileMode: Shader.TileMode, tangentOutside: Int = Color.TRANSPARENT,
): Shader

private val tangentBoundaryStops = floatArrayOf(0.5f, 0.5f)

internal fun withTangentOutside(
    gradient: Shader, x: Float, y: Float, cx: Float, cy: Float, radius: Float, color: Int,
): Shader {
    if (Color.alpha(color) == 0) return gradient
    val dx = ((x.toDouble() - cx) / radius).toFloat()
    val dy = ((y.toDouble() - cy) / radius).toFloat()
    // Local x is the outward normal. A hard stop at x = 0 marks the tangent through the focus.
    val outside = LinearGradient(-1f, 0f, 1f, 0f, intArrayOf(Color.TRANSPARENT, color), tangentBoundaryStops, Shader.TileMode.CLAMP)
    outside.setLocalMatrix(Matrix().apply { setValues(floatArrayOf(dx, -dy, x, dy, dx, y, 0f, 0f, 1f)) })
    return ComposeShader(outside, gradient, BlendMode.SRC_OVER)
}

internal class DecodedSvgRaster(val bitmap: Bitmap, val width: Int, val height: Int)

internal expect fun decodeSvgRaster(
    bytes: ByteArray,
    mime: String,
    rasterSide: Int,
    chargePixels: (Int, Int) -> Unit,
    chargeInflatedBytes: (Int) -> Unit,
    transform: ((Int) -> Int)?,
): DecodedSvgRaster?

// Consume the straight-alpha decode and return a premultiplied bitmap for drawing.
internal fun convertSvgRasterColors(source: Bitmap, chargePixels: (Int, Int) -> Unit, transform: (Int) -> Int): Bitmap {
    try {
        val width = source.width
        val height = source.height
        chargePixels(width, height)
        val rows = minOf(height, (16_384 / width).coerceAtLeast(1))
        val pixels = IntArray(width * rows)
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        var complete = false
        try {
            for (y in 0 until height step rows) {
                val count = minOf(rows, height - y)
                source.getPixels(pixels, 0, width, 0, y, width, count)
                for (index in 0 until width * count) pixels[index] = transform(pixels[index])
                output.setPixels(pixels, 0, width, 0, y, width, count)
            }
            complete = true
            return output
        } finally {
            if (!complete) output.recycle()
        }
    } finally {
        source.recycle()
    }
}
