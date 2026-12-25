package io.github.yukonga.kanvassvg.graphics

import org.jetbrains.skia.BlendMode as SkBlendMode
import org.jetbrains.skia.Color4f
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Gradient
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint as SkPaint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.PathEffect as SkPathEffect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Shader as SkShader

internal actual class Paint private constructor(
    private val paint: SkPaint,
    internal val sampling: SamplingMode,
) {
    actual constructor(flags: Int) : this(
        SkPaint().apply { isAntiAlias = flags and ANTI_ALIAS_FLAG != 0 },
        when {
            flags and HIGH_QUALITY_BITMAP_FLAG != 0 -> SamplingMode.CATMULL_ROM
            flags and FILTER_BITMAP_FLAG != 0 -> SamplingMode.LINEAR
            else -> SamplingMode.DEFAULT
        },
    )

    private var appliedShader: SkShader? = null
    internal val native: SkPaint
        get() {
            val current = shader?.native
            if (appliedShader !== current) {
                paint.shader = current
                appliedShader = current
            }
            return paint
        }

    actual var alpha: Int
        get() = paint.alpha
        set(value) { paint.alpha = value }
    actual var color: Int
        get() = paint.color
        set(value) { paint.color = value }
    actual var style: Style
        get() = Style.valueOf(paint.mode.name)
        set(value) { paint.mode = PaintMode.valueOf(value.name) }
    actual var strokeWidth: Float
        get() = paint.strokeWidth
        set(value) { paint.strokeWidth = value }
    actual var strokeCap: Cap
        get() = Cap.valueOf(paint.strokeCap.name)
        set(value) { paint.strokeCap = PaintStrokeCap.valueOf(value.name) }
    actual var strokeJoin: Join
        get() = Join.valueOf(paint.strokeJoin.name)
        set(value) { paint.strokeJoin = PaintStrokeJoin.valueOf(value.name) }
    actual var strokeMiter: Float
        get() = paint.strokeMiter
        set(value) { paint.strokeMiter = value }
    actual var shader: Shader? = null
    actual var pathEffect: PathEffect? = null
        set(value) {
            field = value
            paint.pathEffect = value?.native
        }
    actual var blendMode: BlendMode? = null
        set(value) {
            field = value
            paint.blendMode = value?.skia ?: SkBlendMode.SRC_OVER
        }

    actual enum class Style { FILL, STROKE }
    actual enum class Cap { BUTT, ROUND, SQUARE }
    actual enum class Join { MITER, ROUND, BEVEL }

    actual companion object {
        actual const val ANTI_ALIAS_FLAG: Int = 1
        actual const val FILTER_BITMAP_FLAG: Int = 2
        actual const val HIGH_QUALITY_BITMAP_FLAG: Int = 4
    }
}

internal actual class Shader(private val base: SkShader) {
    private var localMatrix: Matrix33? = null
    private var transformed: SkShader? = null

    internal val native: SkShader
        get() {
            val matrix = localMatrix ?: return base
            return transformed ?: base.makeWithLocalMatrix(matrix).also { transformed = it }
        }

    actual fun getLocalMatrix(matrix: Matrix): Boolean {
        val local = localMatrix ?: return false
        matrix.native = local
        return true
    }

    actual fun setLocalMatrix(matrix: Matrix?) {
        val local = matrix?.native?.takeUnless { it.mat.contentEquals(Matrix33.IDENTITY.mat) }
        if (localMatrix?.mat.contentEquals(local?.mat)) return
        localMatrix = local
        transformed?.close()
        transformed = null
    }

    actual enum class TileMode { CLAMP, REPEAT, MIRROR }
}

internal actual class PathEffect(internal val native: SkPathEffect)

private val BlendMode.skia: SkBlendMode get() = SkBlendMode.valueOf(name)

private val Shader.TileMode.skia: FilterTileMode get() = FilterTileMode.valueOf(name)

internal actual fun BitmapShader(bitmap: Bitmap, tileX: Shader.TileMode, tileY: Shader.TileMode): Shader =
    Shader(bitmap.freeze().makeShader(tileX.skia, tileY.skia, SamplingMode.LINEAR))

internal actual fun ComposeShader(destination: Shader, source: Shader, mode: BlendMode): Shader =
    Shader(SkShader.makeBlend(mode.skia, destination.native, source.native))

internal actual fun DashPathEffect(intervals: FloatArray, phase: Float): PathEffect =
    PathEffect(SkPathEffect.makeDash(intervals, phase))

internal actual fun LinearGradient(
    x0: Float, y0: Float, x1: Float, y1: Float, colors: IntArray, positions: FloatArray?, tileMode: Shader.TileMode,
): Shader = Shader(SkShader.makeLinearGradient(x0, y0, x1, y1, gradient(colors, positions, tileMode)))

internal actual fun LinearGradient(
    x0: Float, y0: Float, x1: Float, y1: Float, color0: Int, color1: Int, tileMode: Shader.TileMode,
): Shader {
    if (color0 == color1) return Shader(SkShader.makeColor(color0))
    return LinearGradient(x0, y0, x1, y1, intArrayOf(color0, color1), null, tileMode)
}

internal actual fun RadialGradient(
    x: Float, y: Float, radius: Float, colors: IntArray, positions: FloatArray?, tileMode: Shader.TileMode,
): Shader = Shader(SkShader.makeRadialGradient(x, y, radius, gradient(colors, positions, tileMode)))

internal actual fun RadialGradient(
    startX: Float, startY: Float, startRadius: Float, endX: Float, endY: Float, endRadius: Float,
    colors: IntArray, positions: FloatArray?, tileMode: Shader.TileMode, tangentOutside: Int,
): Shader {
    val cone = Shader(SkShader.makeTwoPointConicalGradient(
        startX, startY, startRadius, endX, endY, endRadius, gradient(colors, positions, tileMode),
    ))
    return withTangentOutside(cone, startX, startY, endX, endY, endRadius, tangentOutside)
}

private fun gradient(colors: IntArray, positions: FloatArray?, tileMode: Shader.TileMode): Gradient =
    Gradient(Gradient.Colors(Array(colors.size) { Color4f(colors[it]) }, positions, tileMode.skia))
