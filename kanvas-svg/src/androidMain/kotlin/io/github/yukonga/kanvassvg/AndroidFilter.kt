package io.github.yukonga.kanvassvg

import android.annotation.TargetApi
import android.graphics.Bitmap as AndroidBitmap
import android.graphics.BlendMode as AndroidBlendMode
import android.graphics.BlendModeColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.HardwareRenderer
import android.graphics.Paint as AndroidPaint
import android.graphics.PixelFormat
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader as AndroidShader
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.Build
import io.github.yukonga.kanvassvg.graphics.Bitmap
import io.github.yukonga.kanvassvg.graphics.BlendMode
import io.github.yukonga.kanvassvg.graphics.Canvas
import io.github.yukonga.kanvassvg.graphics.Matrix
import io.github.yukonga.kanvassvg.graphics.Rect
import io.github.yukonga.kanvassvg.graphics.RectF
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

// Amortize HardwareRenderer/ImageReader synchronization only on non-trivial offscreen surfaces.
private const val ANDROID_OFFSCREEN_GPU_MIN_PIXELS = 4_096L

internal actual fun tryPlatformCssFilter(
    functions: List<CssFilter.Function>,
    source: Bitmap,
    unitX: Float,
    unitY: Float,
    budget: SvgFilterBudget,
): Bitmap? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || functions.isEmpty()) return null
    val area = source.width.toLong() * source.height
    if (area < ANDROID_OFFSCREEN_GPU_MIN_PIXELS || area > MAX_FILTER_PIXELS) return null
    if (!unitX.isFinite() || !unitY.isFinite() || unitX < 0f || unitY < 0f) return null
    val effect = AndroidRenderEffectBuilder.buildCssEffect(functions, unitX, unitY) ?: return null
    val work = area * functions.size.toLong()
    budget.check(work)
    val result = AndroidRenderEffectBuilder.applyOffscreen(source, effect) ?: return null
    budget.charge(work)
    return result
}

internal actual fun tryPlatformSvgFilter(
    graph: PlatformSvgFilterGraph,
    source: Bitmap,
    budget: SvgFilterBudget,
): Bitmap? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    if (graph.width != source.width || graph.height != source.height) return null
    val area = source.width.toLong() * source.height
    if (area < ANDROID_OFFSCREEN_GPU_MIN_PIXELS || area > MAX_FILTER_PIXELS) return null
    val effect = AndroidRenderEffectBuilder.buildSvgEffect(graph) ?: return null
    budget.check(graph.estimatedWork)
    val result = AndroidRenderEffectBuilder.applyOffscreen(source, effect) ?: return null
    budget.charge(graph.estimatedWork)
    return result
}

internal actual fun tryDrawWithPlatformCssFilter(
    canvas: Canvas,
    region: RectF,
    functions: List<CssFilter.Function>,
    alpha: Float,
    blend: BlendMode?,
    budget: SvgFilterBudget,
    drawSource: (Canvas, Matrix?) -> Unit,
): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !canvas.isHardwareAccelerated || functions.isEmpty()) {
        return false
    }
    val matrix = Matrix().also(canvas::getMatrix)
    // RenderEffect executes in RenderNode device coordinates; require axis-aligned positive scale so
    // directional filters (offset, drop-shadow, anisotropic blur) stay aligned with SVG user space.
    if (!isAxisAlignedPositiveScale(matrix)) return false
    val axes = floatArrayOf(1f, 0f, 0f, 1f)
    matrix.mapVectors(axes)
    val scaleX = hypot(axes[0], axes[1])
    val scaleY = hypot(axes[2], axes[3])
    if (!scaleX.isFinite() || !scaleY.isFinite() || scaleX <= 0f || scaleY <= 0f) return false

    val deviceBounds = RectF(region).apply(matrix::mapRect)
    val left = floor(deviceBounds.left).toInt()
    val top = floor(deviceBounds.top).toInt()
    val width = (ceil(deviceBounds.right).toInt() - left).coerceAtLeast(0)
    val height = (ceil(deviceBounds.bottom).toInt() - top).coerceAtLeast(0)
    if (width <= 0 || height <= 0 || width.toLong() * height > MAX_FILTER_PIXELS) return false

    val effect = AndroidRenderEffectBuilder.buildCssEffect(functions, scaleX, scaleY) ?: return false
    budget.charge(width.toLong() * height * functions.size.toLong())
    return AndroidRenderEffectBuilder.drawDirectOnHardwareCanvas(
        canvas = canvas,
        deviceLeft = left,
        deviceTop = top,
        deviceWidth = width,
        deviceHeight = height,
        userToDevice = matrix,
        effect = effect,
        alpha = alpha,
        blend = blend,
        drawSource = drawSource,
    )
}

internal actual fun tryDrawWithPlatformSvgFilter(
    canvas: Canvas,
    region: RectF,
    graph: PlatformSvgFilterGraph,
    scaleX: Float,
    scaleY: Float,
    alpha: Float,
    blend: BlendMode?,
    budget: SvgFilterBudget,
    drawSource: (Canvas, Matrix?) -> Unit,
): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !canvas.isHardwareAccelerated) return false
    val fullSurface = Rect(0, 0, graph.width, graph.height)
    if (graph.ops.any { it.region != fullSurface }) return false
    val matrix = Matrix().also(canvas::getMatrix)
    if (!isAxisAlignedPositiveScale(matrix)) return false
    val deviceBounds = RectF(region).apply(matrix::mapRect)
    val left = floor(deviceBounds.left).toInt()
    val top = floor(deviceBounds.top).toInt()
    val width = (ceil(deviceBounds.right).toInt() - left).coerceAtLeast(0)
    val height = (ceil(deviceBounds.bottom).toInt() - top).coerceAtLeast(0)
    if (width <= 0 || height <= 0 || width.toLong() * height > MAX_FILTER_PIXELS) return false
    val effect = AndroidRenderEffectBuilder.buildSvgEffect(graph) ?: return false
    budget.charge(graph.estimatedWork)
    return AndroidRenderEffectBuilder.drawDirectOnHardwareCanvas(
        canvas = canvas,
        deviceLeft = left,
        deviceTop = top,
        deviceWidth = width,
        deviceHeight = height,
        userToDevice = matrix,
        effect = effect,
        alpha = alpha,
        blend = blend,
        drawSource = drawSource,
    )
}

private fun isAxisAlignedPositiveScale(matrix: Matrix): Boolean {
    val m = FloatArray(9)
    matrix.getValues(m)
    return m[0] > 0f && m[4] > 0f && m[1] == 0f && m[3] == 0f && m[6] == 0f && m[7] == 0f && m[8] == 1f
}

@TargetApi(Build.VERSION_CODES.S)
private object AndroidRenderEffectBuilder {
    private val sourceAlphaMatrix = ColorMatrix(
        floatArrayOf(
            0f, 0f, 0f, 0f, 0f,
            0f, 0f, 0f, 0f, 0f,
            0f, 0f, 0f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        ),
    )

    fun buildCssEffect(functions: List<CssFilter.Function>, unitX: Float, unitY: Float): RenderEffect? {
        var current: RenderEffect? = null
        for (function in functions) {
            current = when (function) {
                is CssFilter.Blur -> {
                    val sx = function.sigma * unitX
                    val sy = function.sigma * unitY
                    if (sx > MAX_PLATFORM_BLUR_SIGMA || sy > MAX_PLATFORM_BLUR_SIGMA) return null
                    if (sx <= 0f && sy <= 0f) current
                    else blurEffect(sx, sy, AndroidShader.TileMode.DECAL, current)
                }
                is CssFilter.Shadow -> {
                    val sx = function.sigma * unitX
                    val sy = function.sigma * unitY
                    if (sx > MAX_PLATFORM_BLUR_SIGMA || sy > MAX_PLATFORM_BLUR_SIGMA) return null
                    dropShadowEffect(
                        dx = function.dx * unitX,
                        dy = function.dy * unitY,
                        sx = sx,
                        sy = sy,
                        colorArgb = function.color,
                        input = current,
                    )
                }
                is CssFilter.Adjustment -> {
                    val m = cssFilterMatrix20(function).toAndroidColorMatrix()
                    val cf = ColorMatrixColorFilter(m)
                    if (current == null) RenderEffect.createColorFilterEffect(cf)
                    else RenderEffect.createColorFilterEffect(cf, current)
                }
            }
        }
        return current
    }

    fun buildSvgEffect(graph: PlatformSvgFilterGraph): RenderEffect? {
        // RenderEffect does not support arbitrary per-primitive crop subregions cleanly; require full-surface ops.
        val fullSurface = Rect(0, 0, graph.width, graph.height)
        if (graph.ops.any { it.region != fullSurface }) return null

        var sourceAlpha: RenderEffect? = null
        val results = arrayOfNulls<RenderEffect>(graph.ops.size)

        fun inputEffect(ref: Int): RenderEffect? = when (ref) {
            PLATFORM_FILTER_SOURCE_GRAPHIC -> null
            PLATFORM_FILTER_SOURCE_ALPHA -> sourceAlpha ?: RenderEffect.createColorFilterEffect(
                ColorMatrixColorFilter(sourceAlphaMatrix),
            ).also { sourceAlpha = it }
            else -> results[ref]
        }

        fun nonNullEffect(ref: Int): RenderEffect =
            inputEffect(ref) ?: RenderEffect.createOffsetEffect(0f, 0f)

        for ((index, op) in graph.ops.withIndex()) {
            val built: RenderEffect = when (op) {
                is PlatformFilterOp.Flood -> {
                    val shader = android.graphics.LinearGradient(
                        0f, 0f, 1f, 0f, op.colorArgb, op.colorArgb, AndroidShader.TileMode.CLAMP,
                    )
                    RenderEffect.createShaderEffect(shader)
                }
                is PlatformFilterOp.Offset -> {
                    val input = inputEffect(op.input)
                    if (input == null) RenderEffect.createOffsetEffect(op.dx, op.dy)
                    else RenderEffect.createOffsetEffect(op.dx, op.dy, input)
                }
                is PlatformFilterOp.GaussianBlur -> {
                    if (!op.srgb || op.edgeMode == PlatformFilterEdgeMode.WRAP) return null
                    val tile = if (op.edgeMode == PlatformFilterEdgeMode.DUPLICATE) {
                        AndroidShader.TileMode.CLAMP
                    } else {
                        AndroidShader.TileMode.DECAL
                    }
                    if (op.sigmaX <= 0f && op.sigmaY <= 0f) nonNullEffect(op.input)
                    else blurEffect(op.sigmaX, op.sigmaY, tile, inputEffect(op.input))
                }
                is PlatformFilterOp.DropShadow -> {
                    if (!op.srgb) return null
                    dropShadowEffect(op.dx, op.dy, op.sigmaX, op.sigmaY, op.colorArgb, inputEffect(op.input))
                }
                is PlatformFilterOp.ColorMatrix -> {
                    if (op.srgb) {
                        val cf = ColorMatrixColorFilter(op.matrix.toAndroidColorMatrix())
                        val input = inputEffect(op.input)
                        if (input == null) RenderEffect.createColorFilterEffect(cf)
                        else RenderEffect.createColorFilterEffect(cf, input)
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        AndroidAgslShaders.linearColorMatrixEffect(op.matrix, inputEffect(op.input)) ?: return null
                    } else {
                        return null
                    }
                }
                is PlatformFilterOp.Blend -> {
                    if (!op.srgb) return null
                    RenderEffect.createBlendModeEffect(
                        nonNullEffect(op.second),
                        nonNullEffect(op.first),
                        AndroidBlendMode.valueOf(op.mode.name),
                    )
                }
                is PlatformFilterOp.Composite -> {
                    if (!op.srgb || op.operator == "arithmetic") return null
                    val mode = when (op.operator) {
                        "over" -> AndroidBlendMode.SRC_OVER
                        "in" -> AndroidBlendMode.SRC_IN
                        "out" -> AndroidBlendMode.SRC_OUT
                        "atop" -> AndroidBlendMode.SRC_ATOP
                        "xor" -> AndroidBlendMode.XOR
                        "lighter" -> AndroidBlendMode.PLUS
                        else -> return null
                    }
                    RenderEffect.createBlendModeEffect(nonNullEffect(op.second), nonNullEffect(op.first), mode)
                }
                is PlatformFilterOp.Merge -> {
                    if (!op.srgb || op.inputs.isEmpty()) return null
                    var merged = nonNullEffect(op.inputs[0])
                    for (i in 1 until op.inputs.size) {
                        merged = RenderEffect.createBlendModeEffect(merged, nonNullEffect(op.inputs[i]), AndroidBlendMode.SRC_OVER)
                    }
                    merged
                }
                is PlatformFilterOp.ComponentTransfer, is PlatformFilterOp.Morphology -> return null
            }
            results[index] = built
        }
        return results[graph.outputIndex]
    }

    fun drawDirectOnHardwareCanvas(
        canvas: Canvas,
        deviceLeft: Int,
        deviceTop: Int,
        deviceWidth: Int,
        deviceHeight: Int,
        userToDevice: Matrix,
        effect: RenderEffect,
        alpha: Float,
        blend: BlendMode?,
        drawSource: (Canvas, Matrix?) -> Unit,
    ): Boolean {
        val node = RenderNode("KanvasSvgFilter").apply {
            setPosition(0, 0, deviceWidth, deviceHeight)
            setClipToBounds(true)
            this.alpha = alpha.coerceIn(0f, 1f)
            setRenderEffect(effect)
        }
        val deviceToParent = Matrix().apply { setTranslate(deviceLeft.toFloat(), deviceTop.toFloat()) }
        val recording = node.beginRecording(deviceWidth, deviceHeight)
        try {
            val wrapped = Canvas(androidx.compose.ui.graphics.Canvas(recording), deviceWidth, deviceHeight)
            wrapped.translate(-deviceLeft.toFloat(), -deviceTop.toFloat())
            wrapped.concat(userToDevice)
            drawSource(wrapped, deviceToParent)
        } finally {
            node.endRecording()
        }
        val save = canvas.save()
        try {
            canvas.setMatrix(null)
            canvas.translate(deviceLeft.toFloat(), deviceTop.toFloat())
            if (blend != null && blend != BlendMode.SRC_OVER) {
                val paint = AndroidPaint().apply { blendMode = AndroidBlendMode.valueOf(blend.name) }
                val layer = canvas.native.saveLayer(0f, 0f, deviceWidth.toFloat(), deviceHeight.toFloat(), paint)
                try {
                    canvas.native.drawRenderNode(node)
                } finally {
                    canvas.native.restoreToCount(layer)
                }
            } else {
                canvas.native.drawRenderNode(node)
            }
        } finally {
            canvas.restoreToCount(save)
        }
        return true
    }

    fun applyOffscreen(source: Bitmap, effect: RenderEffect): Bitmap? {
        val width = source.width
        val height = source.height
        val usage = HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT
        val reader = try {
            ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 1, usage)
        } catch (_: Throwable) {
            return null
        }
        val renderer = HardwareRenderer()
        try {
            val node = RenderNode("KanvasSvgOffscreenFilter").apply {
                setPosition(0, 0, width, height)
                setClipToBounds(true)
                setRenderEffect(effect)
            }
            val recording = node.beginRecording(width, height)
            try {
                recording.drawBitmap(source.native, 0f, 0f, null)
            } finally {
                node.endRecording()
            }
            renderer.setSurface(reader.surface)
            renderer.setContentRoot(node)
            val syncResult = renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            if (syncResult != HardwareRenderer.SYNC_OK && syncResult != HardwareRenderer.SYNC_REDRAW_REQUESTED) {
                return null
            }
            val image = reader.acquireNextImage() ?: return null
            try {
                val hardwareBuffer = image.hardwareBuffer ?: return null
                try {
                    val hardwareBitmap = AndroidBitmap.wrapHardwareBuffer(hardwareBuffer, null) ?: return null
                    try {
                        val copy = hardwareBitmap.copy(AndroidBitmap.Config.ARGB_8888, true) ?: return null
                        copy.density = source.native.density
                        return Bitmap(copy)
                    } finally {
                        hardwareBitmap.recycle()
                    }
                } finally {
                    hardwareBuffer.close()
                }
            } finally {
                image.close()
            }
        } catch (_: Throwable) {
            return null
        } finally {
            renderer.destroy()
            reader.close()
        }
    }

    private fun blurEffect(sx: Float, sy: Float, tile: AndroidShader.TileMode, input: RenderEffect?): RenderEffect =
        if (input == null) RenderEffect.createBlurEffect(sx, sy, tile)
        else RenderEffect.createBlurEffect(sx, sy, input, tile)

    private fun dropShadowEffect(
        dx: Float,
        dy: Float,
        sx: Float,
        sy: Float,
        colorArgb: Int,
        input: RenderEffect?,
    ): RenderEffect {
        val tint = BlendModeColorFilter(colorArgb, AndroidBlendMode.SRC_IN)
        var shadow: RenderEffect = if (input == null) {
            RenderEffect.createColorFilterEffect(tint)
        } else {
            RenderEffect.createColorFilterEffect(tint, input)
        }
        if (sx > 0f || sy > 0f) {
            shadow = RenderEffect.createBlurEffect(sx, sy, shadow, AndroidShader.TileMode.DECAL)
        }
        if (dx != 0f || dy != 0f) {
            shadow = RenderEffect.createOffsetEffect(dx, dy, shadow)
        }
        val foreground = input ?: RenderEffect.createOffsetEffect(0f, 0f)
        return RenderEffect.createBlendModeEffect(shadow, foreground, AndroidBlendMode.SRC_OVER)
    }

    private fun FloatArray.toAndroidColorMatrix(): ColorMatrix {
        val scaled = copyOf()
        scaled[4] *= 255f
        scaled[9] *= 255f
        scaled[14] *= 255f
        scaled[19] *= 255f
        return ColorMatrix(scaled)
    }
}

@TargetApi(Build.VERSION_CODES.TIRAMISU)
private object AndroidAgslShaders {
    private const val LINEAR_COLOR_MATRIX_AGSL = """
        uniform shader input;
        uniform float4 row0;
        uniform float4 row1;
        uniform float4 row2;
        uniform float4 row3;
        uniform float4 bias;

        float srgbToLinear(float c) {
            return c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4);
        }
        float linearToSrgb(float c) {
            return c <= 0.0031308 ? c * 12.92 : 1.055 * pow(c, 1.0 / 2.4) - 0.055;
        }
        half4 main(float2 coord) {
            float4 p = float4(input.eval(coord));
            float a = clamp(p.a, 0.0, 1.0);
            float3 s = a > 0.0 ? clamp(p.rgb / a, 0.0, 1.0) : float3(0.0);
            float4 lin = float4(srgbToLinear(s.r), srgbToLinear(s.g), srgbToLinear(s.b), a);
            float4 outLin = clamp(float4(
                dot(row0, lin) + bias.r,
                dot(row1, lin) + bias.g,
                dot(row2, lin) + bias.b,
                dot(row3, lin) + bias.a
            ), 0.0, 1.0);
            float3 outSrgb = float3(
                linearToSrgb(outLin.r),
                linearToSrgb(outLin.g),
                linearToSrgb(outLin.b)
            );
            return half4(outSrgb * outLin.a, outLin.a);
        }
    """

    fun linearColorMatrixEffect(matrix: FloatArray, input: RenderEffect?): RenderEffect? = try {
        val shader = RuntimeShader(LINEAR_COLOR_MATRIX_AGSL).apply {
            setFloatUniform("row0", matrix[0], matrix[1], matrix[2], matrix[3])
            setFloatUniform("row1", matrix[5], matrix[6], matrix[7], matrix[8])
            setFloatUniform("row2", matrix[10], matrix[11], matrix[12], matrix[13])
            setFloatUniform("row3", matrix[15], matrix[16], matrix[17], matrix[18])
            setFloatUniform("bias", matrix[4], matrix[9], matrix[14], matrix[19])
        }
        val effect = RenderEffect.createRuntimeShaderEffect(shader, "input")
        if (input == null) effect else RenderEffect.createChainEffect(effect, input)
    } catch (_: Throwable) {
        null
    }
}
