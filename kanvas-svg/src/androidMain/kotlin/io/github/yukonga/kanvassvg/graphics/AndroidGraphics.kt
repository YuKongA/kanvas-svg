package io.github.yukonga.kanvassvg.graphics

import android.annotation.TargetApi
import android.graphics.Bitmap as AndroidBitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader as AndroidBitmapShader
import android.graphics.BlendMode as AndroidBlendMode
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.ComposeShader as AndroidComposeShader
import android.graphics.DashPathEffect as AndroidDashPathEffect
import android.graphics.LinearGradient as AndroidLinearGradient
import android.graphics.Matrix as AndroidMatrix
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.PathEffect as AndroidPathEffect
import android.graphics.RadialGradient as AndroidRadialGradient
import android.graphics.Rect as AndroidRect
import android.graphics.RectF as AndroidRectF
import android.graphics.Shader as AndroidShader
import android.os.Build
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal actual class Bitmap(internal val native: AndroidBitmap) {
    actual val width: Int get() = native.width
    actual val height: Int get() = native.height

    actual fun getPixels(pixels: IntArray, offset: Int, stride: Int, x: Int, y: Int, width: Int, height: Int) {
        native.getPixels(pixels, offset, stride, x, y, width, height)
    }

    actual fun setPixels(pixels: IntArray, offset: Int, stride: Int, x: Int, y: Int, width: Int, height: Int) {
        native.setPixels(pixels, offset, stride, x, y, width, height)
    }

    actual fun createCompatibleBitmap(): Bitmap = createBitmap(width, height, Config.ARGB_8888).apply {
        native.density = this@Bitmap.native.density
    }

    actual fun recycle() = native.recycle()
    actual fun asImageBitmap(): ImageBitmap = native.asImageBitmap()

    actual enum class Config { ARGB_8888 }

    actual companion object {
        actual fun createBitmap(width: Int, height: Int, config: Config): Bitmap = Bitmap(
            AndroidBitmap.createBitmap(width, height, when (config) {
                Config.ARGB_8888 -> AndroidBitmap.Config.ARGB_8888
            }),
        )
    }
}

internal actual class Canvas private constructor(
    internal val native: AndroidCanvas,
    private val ownsCanvas: Boolean,
    private val canvasWidth: Int,
    private val canvasHeight: Int,
) {
    private val baseSaveCount: Int = native.saveCount
    private val currentMatrix: AndroidMatrix = AndroidMatrix()
    private val matrixStack: ArrayList<AndroidMatrix> = ArrayList(8)

    actual constructor(bitmap: Bitmap) : this(AndroidCanvas(bitmap.native), true, bitmap.width, bitmap.height)

    actual constructor(composeCanvas: ComposeCanvas, width: Int, height: Int) : this(
        composeCanvas.nativeCanvas,
        ownsCanvas = false,
        canvasWidth = width,
        canvasHeight = height,
    )

    actual val width: Int get() = canvasWidth
    actual val height: Int get() = canvasHeight
    actual val isHardwareAccelerated: Boolean get() = native.isHardwareAccelerated
    actual val saveCount: Int get() = native.saveCount
    actual val clipBounds: Rect get() = native.clipBounds.let { Rect(it.left, it.top, it.right, it.bottom) }

    actual fun save(): Int {
        matrixStack.add(AndroidMatrix(currentMatrix))
        return native.save()
    }

    actual fun saveLayer(bounds: RectF?, paint: Paint?): Int {
        matrixStack.add(AndroidMatrix(currentMatrix))
        return native.saveLayer(bounds?.native, paint?.native)
    }

    actual fun saveLayerAlpha(bounds: RectF?, alpha: Int): Int {
        matrixStack.add(AndroidMatrix(currentMatrix))
        return native.saveLayerAlpha(bounds?.native, alpha)
    }

    actual fun restoreToCount(count: Int) {
        native.restoreToCount(count)
        val targetDepth = (native.saveCount - baseSaveCount).coerceAtLeast(0)
        if (targetDepth < matrixStack.size) {
            currentMatrix.set(matrixStack[targetDepth])
            while (matrixStack.size > targetDepth) {
                matrixStack.removeAt(matrixStack.lastIndex)
            }
        }
    }

    actual fun clipRect(rect: Rect) {
        native.clipRect(rect.left, rect.top, rect.right, rect.bottom)
    }

    actual fun clipRect(rect: RectF) {
        native.clipRect(rect.native)
    }

    actual fun clipRect(left: Float, top: Float, right: Float, bottom: Float) {
        native.clipRect(left, top, right, bottom)
    }

    actual fun clipPath(path: Path): Boolean = native.clipPath(path.native)

    actual fun translate(dx: Float, dy: Float) {
        currentMatrix.preTranslate(dx, dy)
        native.translate(dx, dy)
    }

    actual fun scale(sx: Float, sy: Float) {
        currentMatrix.preScale(sx, sy)
        native.scale(sx, sy)
    }

    actual fun rotate(degrees: Float) {
        currentMatrix.preRotate(degrees)
        native.rotate(degrees)
    }

    actual fun concat(matrix: Matrix) {
        currentMatrix.preConcat(matrix.native)
        native.concat(matrix.native)
    }

    actual fun getMatrix(matrix: Matrix) {
        matrix.native.set(currentMatrix)
    }

    actual fun setMatrix(matrix: Matrix?) {
        if (ownsCanvas) {
            if (matrix == null) currentMatrix.reset() else currentMatrix.set(matrix.native)
            native.setMatrix(matrix?.native)
        } else {
            // Preserve the caller's Compose outer transform by concatenating the relative delta.
            val inverse = AndroidMatrix()
            if (currentMatrix.invert(inverse)) {
                if (matrix != null) inverse.preConcat(matrix.native)
                native.concat(inverse)
                if (matrix == null) currentMatrix.reset() else currentMatrix.set(matrix.native)
            }
        }
    }

    @Suppress("DEPRECATION")
    actual fun drawPath(path: Path, paint: Paint) {
        val resolved = nativePaint(paint) {
            val outline = if (paint.style == Paint.Style.FILL) path.native else {
                AndroidPath().also { paint.native.getFillPath(path.native, it) }
            }
            AndroidRectF().also { outline.computeBounds(it, true) }
        } ?: return
        native.drawPath(path.native, resolved)
    }

    @Suppress("DEPRECATION")
    actual fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
        val resolved = nativePaint(paint) {
            if (paint.style == Paint.Style.FILL) AndroidRectF(left, top, right, bottom) else {
                val stroke = AndroidPath().apply { addRect(left, top, right, bottom, AndroidPath.Direction.CW) }
                val outline = AndroidPath().also { paint.native.getFillPath(stroke, it) }
                AndroidRectF().also { outline.computeBounds(it, true) }
            }
        } ?: return
        native.drawRect(left, top, right, bottom, resolved)
    }

    internal inline fun nativePaint(paint: Paint, bounds: () -> AndroidRectF): AndroidPaint? {
        val shader = paint.shader
        if (shader == null || shader.native != null) return paint.native
        return rasterPaint(paint.native, shader, bounds())
    }

    private fun rasterPaint(paint: AndroidPaint, shader: Shader, bounds: AndroidRectF): AndroidPaint? {
        val localToDevice = AndroidMatrix(currentMatrix)
        localToDevice.mapRect(bounds)
        bounds.inset(-1f, -1f) // Include the antialiased edge of the draw.
        val clip = AndroidRectF(native.clipBounds)
        localToDevice.mapRect(clip)
        if (!bounds.intersect(clip) || !bounds.intersect(0f, 0f, width.toFloat(), height.toFloat())) return null
        val region = AndroidRect().also(bounds::roundOut)
        return AndroidPaint(paint).apply { this.shader = shader.resolve(localToDevice, region) }
    }

    actual fun drawMutableBitmap(bitmap: Bitmap, paint: Paint) = drawBitmap(bitmap, 0f, 0f, paint)

    actual fun drawBitmap(bitmap: Bitmap, x: Float, y: Float, paint: Paint) =
        native.drawBitmap(bitmap.native, x, y, paint.native)

    actual fun drawBitmap(bitmap: Bitmap, source: Rect?, destination: RectF, paint: Paint) = native.drawBitmap(
        bitmap.native, source?.let { AndroidRect(it.left, it.top, it.right, it.bottom) }, destination.native, paint.native,
    )
}

internal actual class Paint(internal val native: AndroidPaint) {
    actual constructor(flags: Int) : this(AndroidPaint(flags).also {
        // Android Q and later enable bitmap filtering even when the constructor flag is absent.
        if (flags and FILTER_BITMAP_FLAG == 0) it.isFilterBitmap = false
    })

    actual var alpha: Int
        get() = native.alpha
        set(value) { native.alpha = value }
    actual var color: Int
        get() = native.color
        set(value) { native.color = value }
    actual var style: Style
        get() = Style.valueOf(native.style.name)
        set(value) { native.style = AndroidPaint.Style.valueOf(value.name) }
    actual var strokeWidth: Float
        get() = native.strokeWidth
        set(value) { native.strokeWidth = value }
    actual var strokeCap: Cap
        get() = Cap.valueOf(native.strokeCap.name)
        set(value) { native.strokeCap = AndroidPaint.Cap.valueOf(value.name) }
    actual var strokeJoin: Join
        get() = Join.valueOf(native.strokeJoin.name)
        set(value) { native.strokeJoin = AndroidPaint.Join.valueOf(value.name) }
    actual var strokeMiter: Float
        get() = native.strokeMiter
        set(value) { native.strokeMiter = value }
    actual var shader: Shader? = native.shader?.let(::Shader)
        set(value) {
            field = value
            native.shader = value?.native
        }
    actual var pathEffect: PathEffect? = native.pathEffect?.let(::PathEffect)
        set(value) {
            field = value
            native.pathEffect = value?.native
        }
    actual var blendMode: BlendMode?
        get() = native.blendMode?.let { BlendMode.valueOf(it.name) }
        set(value) { native.blendMode = value?.android }

    actual enum class Style { FILL, STROKE }
    actual enum class Cap { BUTT, ROUND, SQUARE }
    actual enum class Join { MITER, ROUND, BEVEL }

    actual companion object {
        actual const val ANTI_ALIAS_FLAG: Int = AndroidPaint.ANTI_ALIAS_FLAG
        actual const val FILTER_BITMAP_FLAG: Int = AndroidPaint.FILTER_BITMAP_FLAG
        actual const val HIGH_QUALITY_BITMAP_FLAG: Int = AndroidPaint.FILTER_BITMAP_FLAG
    }
}

internal actual class Path(internal val native: AndroidPath) {
    actual constructor() : this(AndroidPath())

    actual val isEmpty: Boolean get() = native.isEmpty
    actual var fillType: FillType
        get() = FillType.valueOf(native.fillType.name)
        set(value) { native.fillType = AndroidPath.FillType.valueOf(value.name) }

    actual fun moveTo(x: Float, y: Float) = native.moveTo(x, y)
    actual fun lineTo(x: Float, y: Float) = native.lineTo(x, y)
    actual fun quadTo(x1: Float, y1: Float, x2: Float, y2: Float) = native.quadTo(x1, y1, x2, y2)
    actual fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) = native.cubicTo(x1, y1, x2, y2, x3, y3)
    actual fun arcTo(left: Float, top: Float, right: Float, bottom: Float, start: Float, sweep: Float, forceMoveTo: Boolean) =
        native.arcTo(left, top, right, bottom, start, sweep, forceMoveTo)

    actual fun addRect(left: Float, top: Float, right: Float, bottom: Float, direction: Direction) =
        native.addRect(left, top, right, bottom, AndroidPath.Direction.valueOf(direction.name))

    actual fun addOval(left: Float, top: Float, right: Float, bottom: Float, direction: Direction) =
        native.addOval(left, top, right, bottom, AndroidPath.Direction.valueOf(direction.name))

    actual fun addPath(path: Path, matrix: Matrix) = native.addPath(path.native, matrix.native)
    actual fun close() = native.close()
    actual fun reset() = native.reset()

    @Suppress("DEPRECATION") // This overload is available on all supported releases.
    actual fun computeBounds(bounds: RectF, exact: Boolean) = native.computeBounds(bounds.native, exact)
    actual fun measuredLength(): Double {
        val measure = android.graphics.PathMeasure(native, false)
        var length = 0.0
        do { length += measure.length } while (measure.nextContour())
        return length
    }

    @Suppress("DEPRECATION")
    actual fun computeStrokeBounds(paint: Paint, bounds: RectF) {
        val outline = AndroidPath()
        paint.native.getFillPath(native, outline)
        outline.computeBounds(bounds.native, true)
    }

    actual fun transform(matrix: Matrix) = native.transform(matrix.native)
    actual fun transform(matrix: Matrix, destination: Path) = native.transform(matrix.native, destination.native)
    actual fun op(other: Path, op: Op): Boolean = native.op(other.native, AndroidPath.Op.valueOf(op.name))

    actual enum class Direction { CW }
    actual enum class FillType { WINDING, EVEN_ODD }
    actual enum class Op { INTERSECT, UNION, DIFFERENCE }
}

internal actual class Matrix(internal val native: AndroidMatrix) {
    actual constructor() : this(AndroidMatrix())
    actual constructor(other: Matrix) : this(AndroidMatrix(other.native))

    actual fun setScale(sx: Float, sy: Float) = native.setScale(sx, sy)
    actual fun setTranslate(dx: Float, dy: Float) = native.setTranslate(dx, dy)
    actual fun setValues(values: FloatArray) = native.setValues(values)
    actual fun getValues(values: FloatArray) = native.getValues(values)
    actual fun preConcat(other: Matrix) { native.preConcat(other.native) }
    actual fun postConcat(other: Matrix) { native.postConcat(other.native) }
    actual fun preTranslate(dx: Float, dy: Float) { native.preTranslate(dx, dy) }
    actual fun postTranslate(dx: Float, dy: Float) { native.postTranslate(dx, dy) }
    actual fun preScale(sx: Float, sy: Float) { native.preScale(sx, sy) }
    actual fun preRotate(degrees: Float) { native.preRotate(degrees) }
    actual fun preRotate(degrees: Float, px: Float, py: Float) { native.preRotate(degrees, px, py) }
    actual fun preSkew(sx: Float, sy: Float) { native.preSkew(sx, sy) }
    actual fun mapPoints(points: FloatArray) = native.mapPoints(points)
    actual fun mapVectors(vectors: FloatArray) = native.mapVectors(vectors)
    actual fun mapRect(rect: RectF) { native.mapRect(rect.native) }
    actual fun invert(inverse: Matrix): Boolean = native.invert(inverse.native)
}

internal actual class RectF(internal val native: AndroidRectF) {
    actual constructor() : this(AndroidRectF())
    actual constructor(left: Float, top: Float, right: Float, bottom: Float) : this(AndroidRectF(left, top, right, bottom))
    actual constructor(other: RectF) : this(AndroidRectF(other.native))
    actual constructor(other: Rect) : this(other.left.toFloat(), other.top.toFloat(), other.right.toFloat(), other.bottom.toFloat())

    actual var left: Float
        get() = native.left
        set(value) { native.left = value }
    actual var top: Float
        get() = native.top
        set(value) { native.top = value }
    actual var right: Float
        get() = native.right
        set(value) { native.right = value }
    actual var bottom: Float
        get() = native.bottom
        set(value) { native.bottom = value }
    actual val isEmpty: Boolean get() = native.isEmpty

    actual fun width(): Float = native.width()
    actual fun height(): Float = native.height()
    actual fun set(left: Float, top: Float, right: Float, bottom: Float) = native.set(left, top, right, bottom)
    actual fun setEmpty() = native.setEmpty()
    actual fun offset(dx: Float, dy: Float) = native.offset(dx, dy)
    actual fun inset(dx: Float, dy: Float) = native.inset(dx, dy)
    actual fun union(other: RectF) = native.union(other.native)
    actual fun intersect(other: RectF): Boolean = native.intersect(other.native)
    actual fun intersect(left: Float, top: Float, right: Float, bottom: Float): Boolean = native.intersect(left, top, right, bottom)

    override fun equals(other: Any?): Boolean = other is RectF && native == other.native
    override fun hashCode(): Int = native.hashCode()
}

internal actual class Shader(
    internal val native: AndroidShader?,
    private val rasterize: ((AndroidMatrix, AndroidRect, AndroidMatrix?) -> AndroidShader)? = null,
) {
    private var localMatrix: Matrix? = null

    actual fun getLocalMatrix(matrix: Matrix): Boolean {
        native?.let { return it.getLocalMatrix(matrix.native) }
        val local = localMatrix ?: return false
        matrix.native.set(local.native)
        return true
    }

    actual fun setLocalMatrix(matrix: Matrix?) {
        if (native != null) native.setLocalMatrix(matrix?.native)
        else localMatrix = matrix?.takeUnless { it.native.isIdentity }?.let(::Matrix)
    }

    internal fun resolve(canvasToDevice: AndroidMatrix, region: AndroidRect, inherited: AndroidMatrix? = null): AndroidShader {
        native?.let { return it }
        val local = localMatrix?.native
        val transform = when {
            inherited == null -> local
            local == null -> inherited
            else -> AndroidMatrix().apply { setConcat(inherited, local) }
        }
        return requireNotNull(rasterize)(canvasToDevice, region, transform)
    }

    actual enum class TileMode { CLAMP, REPEAT, MIRROR }
}

internal actual class PathEffect(internal val native: AndroidPathEffect)

private val Shader.TileMode.android: AndroidShader.TileMode get() = AndroidShader.TileMode.valueOf(name)
private val BlendMode.android: AndroidBlendMode get() = AndroidBlendMode.valueOf(name)

internal actual fun BitmapShader(bitmap: Bitmap, tileX: Shader.TileMode, tileY: Shader.TileMode): Shader =
    Shader(AndroidBitmapShader(bitmap.native, tileX.android, tileY.android))

internal actual fun ComposeShader(destination: Shader, source: Shader, mode: BlendMode): Shader {
    val nativeMode = mode.android
    if (destination.native != null && source.native != null) {
        return Shader(AndroidComposeShader(destination.native, source.native, nativeMode))
    }
    // Both layers describe the same gradient geometry and use the same backend.
    check(destination.native == null && source.native == null)
    return Shader(null) { canvasToDevice, region, transform ->
        AndroidComposeShader(destination.resolve(canvasToDevice, region, transform),
            source.resolve(canvasToDevice, region, transform), nativeMode)
    }
}

internal actual fun DashPathEffect(intervals: FloatArray, phase: Float): PathEffect =
    PathEffect(AndroidDashPathEffect(intervals, phase))

internal actual fun LinearGradient(
    x0: Float, y0: Float, x1: Float, y1: Float, colors: IntArray, positions: FloatArray?, tileMode: Shader.TileMode,
): Shader = Shader(AndroidLinearGradient(x0, y0, x1, y1, colors, positions, tileMode.android))

internal actual fun LinearGradient(
    x0: Float, y0: Float, x1: Float, y1: Float, color0: Int, color1: Int, tileMode: Shader.TileMode,
): Shader = Shader(AndroidLinearGradient(x0, y0, x1, y1, color0, color1, tileMode.android))

internal actual fun RadialGradient(
    x: Float, y: Float, radius: Float, colors: IntArray, positions: FloatArray?, tileMode: Shader.TileMode,
): Shader = Shader(AndroidRadialGradient(x, y, radius, colors, positions, tileMode.android))

internal actual fun RadialGradient(
    startX: Float, startY: Float, startRadius: Float, endX: Float, endY: Float, endRadius: Float,
    colors: IntArray, positions: FloatArray?, tileMode: Shader.TileMode, tangentOutside: Int,
): Shader {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val cone = Shader(RadialGradientApi31.create(startX, startY, startRadius, endX, endY, endRadius, colors, positions, tileMode.android))
        return withTangentOutside(cone, startX, startY, endX, endY, endRadius, tangentOutside)
    }
    val gradient = ConicalGradient(startX, startY, startRadius, endX, endY, endRadius, colors, positions, tileMode, tangentOutside)
    return Shader(null, gradient::rasterize)
}

@TargetApi(Build.VERSION_CODES.S)
private object RadialGradientApi31 {
    fun create(
        startX: Float, startY: Float, startRadius: Float, endX: Float, endY: Float, endRadius: Float,
        colors: IntArray, positions: FloatArray?, tileMode: AndroidShader.TileMode,
    ) = AndroidRadialGradient(
        startX, startY, startRadius, endX, endY, endRadius,
        LongArray(colors.size) { AndroidColor.pack(colors[it]) }, positions, tileMode,
    )
}

private class ConicalGradient(
    private val startX: Float, private val startY: Float, startRadius: Float,
    endX: Float, endY: Float, endRadius: Float,
    private val colors: IntArray, positions: FloatArray?, private val tileMode: Shader.TileMode,
    private val tangentOutside: Int,
) {
    private val radius = startRadius.toDouble()
    private val dx = endX.toDouble() - startX
    private val dy = endY.toDouble() - startY
    private val dr = endRadius.toDouble() - startRadius
    private val concentric = dx == 0.0 && dy == 0.0
    private val quadratic = dx * dx + dy * dy - dr * dr
    private val rootSign = if ((quadratic < 0) == (dr < 0)) 1.0 else -1.0
    private val stops = FloatArray(colors.size) { index ->
        positions?.get(index)?.coerceIn(0f, 1f) ?: index.toFloat() / colors.lastIndex
    }

    fun rasterize(canvasToDevice: AndroidMatrix, region: AndroidRect, transform: AndroidMatrix?): AndroidShader {
        val deviceToCanvas = AndroidMatrix()
        if (!canvasToDevice.invert(deviceToCanvas)) return solid(AndroidColor.TRANSPARENT)
        val deviceToGradient = if (transform == null) deviceToCanvas else {
            val inverse = AndroidMatrix()
            if (!transform.invert(inverse)) return solid(AndroidColor.TRANSPARENT)
            inverse.apply { preConcat(deviceToCanvas) }
        }
        // Sample only the device pixels touched by this draw. Sampling in device space also
        // preserves the gradient under SVG transforms without an intermediate texture scale.
        val width = region.width()
        val height = region.height()
        val bitmap = AndroidBitmap.createBitmap(width, height, AndroidBitmap.Config.ARGB_8888)
        val points = FloatArray(width * 2)
        val scanline = IntArray(width)
        for (y in 0 until height) {
            val deviceY = region.top + y + 0.5f
            for (x in 0 until width) {
                points[x * 2] = region.left + x + 0.5f
                points[x * 2 + 1] = deviceY
            }
            deviceToGradient.mapPoints(points)
            for (x in 0 until width) scanline[x] = sample(points[x * 2] - startX, points[x * 2 + 1] - startY)
            bitmap.setPixels(scanline, 0, width, 0, y, width, 1)
        }
        deviceToCanvas.preTranslate(region.left.toFloat(), region.top.toFloat())
        val clamp = AndroidShader.TileMode.CLAMP
        return AndroidBitmapShader(bitmap, clamp, clamp).apply { setLocalMatrix(deviceToCanvas) }
    }

    private fun sample(x: Float, y: Float): Int {
        val px = x.toDouble()
        val py = y.toDouble()
        val distanceSquared = px * px + py * py
        val t = if (concentric) (sqrt(distanceSquared) - radius) / dr else {
            // Solve |point - (start + t * deltaCenter)|² = (startRadius + t * deltaRadius)².
            val projection = px * dx + py * dy + radius * dr
            val constant = distanceSquared - radius * radius
            if (quadratic == 0.0) constant / (2 * projection) else {
                val signedRoot = rootSign * sqrt(projection * projection - quadratic * constant)
                if (projection * rootSign < 0) constant / (projection - signedRoot)
                else (projection + signedRoot) / quadratic
            }
        }
        if (!t.isFinite() || !concentric && radius + dr * t < 0.0) return tangentOutside
        val position = when (tileMode) {
            Shader.TileMode.CLAMP -> t
            Shader.TileMode.REPEAT -> t - floor(t)
            Shader.TileMode.MIRROR -> {
                val cycle = t - 2 * floor(t * 0.5)
                if (cycle > 1.0) 2 - cycle else cycle
            }
        }
        return colorAt(position)
    }

    private fun colorAt(position: Double): Int {
        if (position < stops.first()) return colors.first()
        if (position >= stops.last()) return colors.last()
        var first = 0
        var after = stops.lastIndex
        while (after - first > 1) {
            val middle = (first + after) ushr 1
            if (position < stops[middle]) after = middle else first = middle
        }
        val weight = (position - stops[first]) / (stops[after] - stops[first])
        val start = colors[first]
        val end = colors[after]
        return AndroidColor.argb(
            interpolate(start ushr 24, end ushr 24, weight),
            interpolate(AndroidColor.red(start), AndroidColor.red(end), weight),
            interpolate(AndroidColor.green(start), AndroidColor.green(end), weight),
            interpolate(AndroidColor.blue(start), AndroidColor.blue(end), weight),
        )
    }

    private fun interpolate(start: Int, end: Int, t: Double): Int = (start + (end - start) * t).roundToInt()

    private fun solid(color: Int): AndroidShader =
        AndroidLinearGradient(0f, 0f, 1f, 0f, color, color, AndroidShader.TileMode.CLAMP)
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
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outMimeType != mime || bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    val longestSide = maxOf(bounds.outWidth, bounds.outHeight)
    while ((longestSide - 1) / sample >= rasterSide) sample *= 2
    if (mime == "image/png" && sample > 1 && bounds.outWidth.toLong() * bounds.outHeight > 16_777_216L) {
        val inflatedBytes = pngInflatedBytes(bytes, bounds.outWidth, bounds.outHeight) ?: return null
        chargeInflatedBytes(inflatedBytes)
    }
    chargePixels(ceil(bounds.outWidth.toDouble() / sample).toInt(), ceil(bounds.outHeight.toDouble() / sample).toInt())
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = AndroidBitmap.Config.ARGB_8888
        if (transform != null) {
            inPremultiplied = false
            inScaled = false
        }
    }) ?: return null
    val raw = Bitmap(decoded)
    val bitmap = if (transform == null) raw else convertSvgRasterColors(raw, chargePixels, transform)
    return DecodedSvgRaster(bitmap, bounds.outWidth, bounds.outHeight)
}

private const val MAX_PNG_SIDE = 32_768
private const val MAX_PNG_PIXELS = 128_000_000L
private val adam7OriginX = intArrayOf(0, 4, 0, 2, 0, 1, 0)
private val adam7OriginY = intArrayOf(0, 0, 4, 0, 2, 0, 1)
private val adam7StepX = intArrayOf(8, 8, 4, 4, 2, 2, 1)
private val adam7StepY = intArrayOf(8, 8, 8, 4, 4, 2, 2)

private fun pngInflatedBytes(bytes: ByteArray, width: Int, height: Int): Int? {
    if (width !in 1..MAX_PNG_SIDE || height !in 1..MAX_PNG_SIDE || width.toLong() * height > MAX_PNG_PIXELS) return null
    if (bytes.size < 29) return null
    val depth = bytes[24].toInt() and 0xff
    val channels = when (bytes[25].toInt() and 0xff) {
        0, 3 -> 1
        2 -> 3
        4 -> 2
        6 -> 4
        else -> return null
    }
    if (depth !in setOf(1, 2, 4, 8, 16)) return null
    val interlace = bytes[28].toInt() and 0xff
    if (interlace != 0 && interlace != 1) return null
    val interlaced = interlace == 1
    var total = 0L
    if (!interlaced) {
        val rowBytes = (width.toLong() * channels * depth + 7L) / 8L
        total = (rowBytes + 1L) * height
    } else {
        for (pass in 0 until 7) {
            if (width <= adam7OriginX[pass] || height <= adam7OriginY[pass]) continue
            val passWidth = (width - adam7OriginX[pass] + adam7StepX[pass] - 1) / adam7StepX[pass]
            val passHeight = (height - adam7OriginY[pass] + adam7StepY[pass] - 1) / adam7StepY[pass]
            val rowBytes = (passWidth.toLong() * channels * depth + 7L) / 8L
            total += (rowBytes + 1L) * passHeight
        }
    }
    return if (total in 1..Int.MAX_VALUE) total.toInt() else null
}
