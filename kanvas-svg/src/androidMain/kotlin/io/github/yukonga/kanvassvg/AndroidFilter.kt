package io.github.yukonga.kanvassvg

import android.annotation.TargetApi
import android.graphics.Bitmap as AndroidBitmap
import android.graphics.BitmapShader as AndroidBitmapShader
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
import io.github.yukonga.kanvassvg.graphics.Color
import io.github.yukonga.kanvassvg.graphics.Matrix
import io.github.yukonga.kanvassvg.graphics.Rect
import io.github.yukonga.kanvassvg.graphics.RectF
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

// Amortize HardwareRenderer/ImageReader synchronization only on non-trivial offscreen surfaces.
private const val ANDROID_OFFSCREEN_GPU_MIN_PIXELS = 4_096L
private const val ANDROID_MORPHOLOGY_MAX_RADIUS = 32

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

        val hasAgsl = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        var sourceAlpha: RenderEffect? = null
        val results = arrayOfNulls<RenderEffect>(graph.ops.size)
        // Zero-input procedural shaders (feTurbulence, feFlood) can also feed feDisplacementMap directly on AGSL.
        val proceduralShaders = arrayOfNulls<AndroidShader>(graph.ops.size)

        fun inputEffect(ref: Int): RenderEffect? = when (ref) {
            PLATFORM_FILTER_SOURCE_GRAPHIC -> null
            PLATFORM_FILTER_SOURCE_ALPHA -> sourceAlpha ?: RenderEffect.createColorFilterEffect(
                ColorMatrixColorFilter(sourceAlphaMatrix),
            ).also { sourceAlpha = it }
            else -> results[ref]
        }

        fun nonNullEffect(ref: Int): RenderEffect =
            inputEffect(ref) ?: RenderEffect.createOffsetEffect(0f, 0f)

        fun toLinear(input: RenderEffect?): RenderEffect? =
            if (!hasAgsl) null else AndroidAgslShaders.srgbToLinearEffect(input)

        fun toSrgb(input: RenderEffect): RenderEffect? =
            if (!hasAgsl) null else AndroidAgslShaders.linearToSrgbEffect(input)

        for ((index, op) in graph.ops.withIndex()) {
            val built: RenderEffect = when (op) {
                is PlatformFilterOp.Flood -> {
                    val shader = android.graphics.LinearGradient(
                        0f, 0f, 1f, 0f, op.colorArgb, op.colorArgb, AndroidShader.TileMode.CLAMP,
                    )
                    proceduralShaders[index] = shader
                    RenderEffect.createShaderEffect(shader)
                }
                is PlatformFilterOp.Offset -> {
                    val input = inputEffect(op.input)
                    if (input == null) RenderEffect.createOffsetEffect(op.dx, op.dy)
                    else RenderEffect.createOffsetEffect(op.dx, op.dy, input)
                }
                is PlatformFilterOp.GaussianBlur -> {
                    if (op.edgeMode == PlatformFilterEdgeMode.WRAP) return null
                    val tile = if (op.edgeMode == PlatformFilterEdgeMode.DUPLICATE) {
                        AndroidShader.TileMode.CLAMP
                    } else {
                        AndroidShader.TileMode.DECAL
                    }
                    if (op.sigmaX <= 0f && op.sigmaY <= 0f) {
                        nonNullEffect(op.input)
                    } else if (op.srgb) {
                        blurEffect(op.sigmaX, op.sigmaY, tile, inputEffect(op.input))
                    } else {
                        val linIn = toLinear(inputEffect(op.input)) ?: return null
                        val blurred = blurEffect(op.sigmaX, op.sigmaY, tile, linIn)
                        toSrgb(blurred) ?: return null
                    }
                }
                is PlatformFilterOp.DropShadow -> {
                    if (op.srgb) {
                        dropShadowEffect(op.dx, op.dy, op.sigmaX, op.sigmaY, op.colorArgb, inputEffect(op.input))
                    } else {
                        val linIn = toLinear(inputEffect(op.input)) ?: return null
                        val fa = Color.alpha(op.colorArgb)
                        val linR = (svgSrgbToLinearChannel(Color.red(op.colorArgb) / 255.0) * 255.0).roundToInt().coerceIn(0, 255)
                        val linG = (svgSrgbToLinearChannel(Color.green(op.colorArgb) / 255.0) * 255.0).roundToInt().coerceIn(0, 255)
                        val linB = (svgSrgbToLinearChannel(Color.blue(op.colorArgb) / 255.0) * 255.0).roundToInt().coerceIn(0, 255)
                        val linFlood = Color.argb(fa, linR, linG, linB)
                        val shadowed = dropShadowEffect(op.dx, op.dy, op.sigmaX, op.sigmaY, linFlood, linIn)
                        toSrgb(shadowed) ?: return null
                    }
                }
                is PlatformFilterOp.ColorMatrix -> {
                    if (op.srgb) {
                        val cf = ColorMatrixColorFilter(op.matrix.toAndroidColorMatrix())
                        val input = inputEffect(op.input)
                        if (input == null) RenderEffect.createColorFilterEffect(cf)
                        else RenderEffect.createColorFilterEffect(cf, input)
                    } else if (hasAgsl) {
                        AndroidAgslShaders.linearColorMatrixEffect(op.matrix, inputEffect(op.input)) ?: return null
                    } else {
                        return null
                    }
                }
                is PlatformFilterOp.ComponentTransfer -> {
                    if (op.red == null && op.green == null && op.blue == null && op.alpha == null) {
                        nonNullEffect(op.input)
                    } else if (hasAgsl) {
                        AndroidAgslShaders.componentTransferEffect(op, inputEffect(op.input)) ?: return null
                    } else {
                        return null
                    }
                }
                is PlatformFilterOp.Blend -> {
                    val mode = AndroidBlendMode.valueOf(op.mode.name)
                    if (op.srgb) {
                        RenderEffect.createBlendModeEffect(nonNullEffect(op.second), nonNullEffect(op.first), mode)
                    } else {
                        val linFirst = toLinear(inputEffect(op.first)) ?: return null
                        val linSecond = toLinear(inputEffect(op.second)) ?: return null
                        val blended = RenderEffect.createBlendModeEffect(linSecond, linFirst, mode)
                        toSrgb(blended) ?: return null
                    }
                }
                is PlatformFilterOp.Composite -> {
                    if (op.operator == "arithmetic") return null
                    val mode = when (op.operator) {
                        "over" -> AndroidBlendMode.SRC_OVER
                        "in" -> AndroidBlendMode.SRC_IN
                        "out" -> AndroidBlendMode.SRC_OUT
                        "atop" -> AndroidBlendMode.SRC_ATOP
                        "xor" -> AndroidBlendMode.XOR
                        "lighter" -> AndroidBlendMode.PLUS
                        else -> return null
                    }
                    if (op.srgb) {
                        RenderEffect.createBlendModeEffect(nonNullEffect(op.second), nonNullEffect(op.first), mode)
                    } else {
                        val linFirst = toLinear(inputEffect(op.first)) ?: return null
                        val linSecond = toLinear(inputEffect(op.second)) ?: return null
                        val composited = RenderEffect.createBlendModeEffect(linSecond, linFirst, mode)
                        toSrgb(composited) ?: return null
                    }
                }
                is PlatformFilterOp.Merge -> {
                    if (op.inputs.isEmpty()) return null
                    if (op.srgb) {
                        var merged = nonNullEffect(op.inputs[0])
                        for (i in 1 until op.inputs.size) {
                            merged = RenderEffect.createBlendModeEffect(merged, nonNullEffect(op.inputs[i]), AndroidBlendMode.SRC_OVER)
                        }
                        merged
                    } else {
                        var merged = toLinear(inputEffect(op.inputs[0])) ?: return null
                        for (i in 1 until op.inputs.size) {
                            val layer = toLinear(inputEffect(op.inputs[i])) ?: return null
                            merged = RenderEffect.createBlendModeEffect(merged, layer, AndroidBlendMode.SRC_OVER)
                        }
                        toSrgb(merged) ?: return null
                    }
                }
                is PlatformFilterOp.Morphology -> {
                    if (op.radiusX <= 0 && op.radiusY <= 0) {
                        nonNullEffect(op.input)
                    } else if (hasAgsl && op.radiusX <= ANDROID_MORPHOLOGY_MAX_RADIUS && op.radiusY <= ANDROID_MORPHOLOGY_MAX_RADIUS) {
                        AndroidAgslShaders.morphologyEffect(op, graph.width, graph.height, inputEffect(op.input)) ?: return null
                    } else {
                        return null
                    }
                }
                is PlatformFilterOp.Turbulence -> {
                    if (!hasAgsl) return null
                    val shader = AndroidAgslShaders.turbulenceShader(op) ?: return null
                    proceduralShaders[index] = shader
                    RenderEffect.createShaderEffect(shader)
                }
                is PlatformFilterOp.DisplacementMap -> {
                    if (!hasAgsl) return null
                    val mapShader = if (op.map >= 0) proceduralShaders[op.map] else null
                    if (mapShader == null) return null
                    AndroidAgslShaders.displacementMapEffect(op, mapShader, inputEffect(op.input)) ?: return null
                }
                is PlatformFilterOp.ConvolveMatrix -> {
                    if (!hasAgsl) return null
                    AndroidAgslShaders.convolveMatrixEffect(op, inputEffect(op.input)) ?: return null
                }
                is PlatformFilterOp.Lighting -> {
                    if (!hasAgsl) return null
                    AndroidAgslShaders.lightingEffect(op, inputEffect(op.input)) ?: return null
                }
                is PlatformFilterOp.Tile -> {
                    if (!hasAgsl) return null
                    AndroidAgslShaders.tileEffect(op, inputEffect(op.input)) ?: return null
                }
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
    private fun makeLutShader(pixels: IntArray, width: Int, height: Int): AndroidBitmapShader {
        val bmp = AndroidBitmap.createBitmap(pixels, width, height, AndroidBitmap.Config.ARGB_8888)
        return AndroidBitmapShader(bmp, AndroidShader.TileMode.CLAMP, AndroidShader.TileMode.CLAMP).apply {
            filterMode = AndroidBitmapShader.FILTER_MODE_NEAREST
        }
    }

    private fun chain(shader: RuntimeShader, input: RenderEffect?): RenderEffect {
        val effect = RenderEffect.createRuntimeShaderEffect(shader, "src")
        return if (input == null) effect else RenderEffect.createChainEffect(effect, input)
    }

    fun srgbToLinearEffect(input: RenderEffect?): RenderEffect? = try {
        chain(RuntimeShader(SvgFilterShaders.SRGB_TO_LINEAR), input)
    } catch (_: Throwable) {
        null
    }

    fun linearToSrgbEffect(input: RenderEffect): RenderEffect? = try {
        chain(RuntimeShader(SvgFilterShaders.LINEAR_TO_SRGB), input)
    } catch (_: Throwable) {
        null
    }

    fun linearColorMatrixEffect(matrix: FloatArray, input: RenderEffect?): RenderEffect? = try {
        val shader = RuntimeShader(SvgFilterShaders.LINEAR_COLOR_MATRIX).apply {
            setFloatUniform("row0", matrix[0], matrix[1], matrix[2], matrix[3])
            setFloatUniform("row1", matrix[5], matrix[6], matrix[7], matrix[8])
            setFloatUniform("row2", matrix[10], matrix[11], matrix[12], matrix[13])
            setFloatUniform("row3", matrix[15], matrix[16], matrix[17], matrix[18])
            setFloatUniform("bias", matrix[4], matrix[9], matrix[14], matrix[19])
        }
        chain(shader, input)
    } catch (_: Throwable) {
        null
    }

    fun componentTransferEffect(op: PlatformFilterOp.ComponentTransfer, input: RenderEffect?): RenderEffect? = try {
        val lutPixels = buildComponentTransferLutPixels(op.redFunc, op.greenFunc, op.blueFunc, op.alphaFunc)
        val shader = RuntimeShader(SvgFilterShaders.COMPONENT_TRANSFER_LUT).apply {
            setInputShader("lut", makeLutShader(lutPixels, PLATFORM_TRANSFER_LUT_SIZE, 4))
            setFloatUniform("linearSpace", if (op.srgb) 0f else 1f)
            setFloatUniform("lutMax", (PLATFORM_TRANSFER_LUT_SIZE - 1).toFloat())
        }
        chain(shader, input)
    } catch (_: Throwable) {
        null
    }

    fun turbulenceShader(op: PlatformFilterOp.Turbulence): RuntimeShader? = try {
        val lutPixels = buildSvgNoiseLutPixels(op.seed)
        RuntimeShader(SvgFilterShaders.TURBULENCE).apply {
            setInputShader("lut", makeLutShader(lutPixels, 256, 9))
            setFloatUniform("coordOffset", 0f, 0f)
            setFloatUniform("coordScale", 1f, 1f)
            setFloatUniform("noiseScale", op.scaleX, op.scaleY)
            setFloatUniform("origin", op.originX, op.originY)
            setFloatUniform("period", op.periodX.toFloat(), op.periodY.toFloat())
            setFloatUniform("wrap", op.wrapX.toFloat(), op.wrapY.toFloat())
            setFloatUniform(
                "flags",
                op.octaves.toFloat(),
                if (op.fractal) 1f else 0f,
                if (op.srgb) 0f else 1f,
                0f,
            )
        }
    } catch (_: Throwable) {
        null
    }

    fun displacementMapEffect(
        op: PlatformFilterOp.DisplacementMap,
        mapShader: AndroidShader,
        input: RenderEffect?,
    ): RenderEffect? = try {
        val shader = RuntimeShader(SvgFilterShaders.DISPLACEMENT_MAP).apply {
            setInputShader("map", mapShader)
            setFloatUniform("dispScale", op.scaleX, op.scaleY)
            setFloatUniform("flags", op.xChannel.toFloat(), op.yChannel.toFloat(), if (op.srgb) 0f else 1f, 0f)
        }
        chain(shader, input)
    } catch (_: Throwable) {
        null
    }

    fun convolveMatrixEffect(op: PlatformFilterOp.ConvolveMatrix, input: RenderEffect?): RenderEffect? = try {
        val edgeIdx = when (op.edgeMode) {
            PlatformFilterEdgeMode.NONE -> 0f
            PlatformFilterEdgeMode.DUPLICATE -> 1f
            PlatformFilterEdgeMode.WRAP -> 2f
        }
        val w = op.weights
        val shader = RuntimeShader(SvgFilterShaders.CONVOLVE_MATRIX).apply {
            setFloatUniform(
                "bounds",
                op.inputBounds.left.toFloat(),
                op.inputBounds.top.toFloat(),
                op.inputBounds.right.toFloat(),
                op.inputBounds.bottom.toFloat(),
            )
            setFloatUniform("params", op.orderX.toFloat(), op.orderY.toFloat(), op.targetX.toFloat(), op.targetY.toFloat())
            setFloatUniform("stepAndEdge", op.dx, op.dy, edgeIdx, op.bias)
            setFloatUniform("flags", if (op.preserveAlpha) 1f else 0f, if (op.srgb) 0f else 1f, 1f, 1f)
            setFloatUniform("row0", w[0], w[1], w[2], w[3])
            setFloatUniform("row1", w[5], w[6], w[7], w[8])
            setFloatUniform("row2", w[10], w[11], w[12], w[13])
            setFloatUniform("row3", w[15], w[16], w[17], w[18])
            setFloatUniform("row4", w[20], w[21], w[22], w[23])
            setFloatUniform("col4", w[4], w[9], w[14], w[19])
            setFloatUniform("w44", w[24])
        }
        chain(shader, input)
    } catch (_: Throwable) {
        null
    }

    fun lightingEffect(op: PlatformFilterOp.Lighting, input: RenderEffect?): RenderEffect? = try {
        val shader = RuntimeShader(SvgFilterShaders.LIGHTING).apply {
            setFloatUniform(
                "boundsPx",
                op.inputBounds.left.toFloat(),
                op.inputBounds.top.toFloat(),
                op.inputBounds.right.toFloat(),
                op.inputBounds.bottom.toFloat(),
            )
            setFloatUniform("coordOffset", 0f, 0f)
            setFloatUniform("coordScale", 1f, 1f)
            setFloatUniform("invCoordScale", 1f, 1f)
            setFloatUniform(
                "modeParams",
                if (op.specular) 1f else 0f,
                op.lightType.toFloat(),
                if (op.srgb) 0f else 1f,
                op.surfaceScale,
            )
            setFloatUniform("lightParams", op.intensity, op.exponent, op.spotCutoff, op.spotExponent)
            setFloatUniform("lightColor", op.lightColorR, op.lightColorG, op.lightColorB, 1f)
            setFloatUniform("stepAndSurf", op.dx, op.dy, op.surfaceScaleX, op.surfaceScaleY)
            setFloatUniform("originAndUnused", op.originX, op.originY, 0f, 0f)
            setFloatUniform("lightPos", op.lightX, op.lightY, op.lightZ, 0f)
            setFloatUniform("spotAxis", op.axisX, op.axisY, op.axisZ, 0f)
        }
        chain(shader, input)
    } catch (_: Throwable) {
        null
    }

    fun tileEffect(op: PlatformFilterOp.Tile, input: RenderEffect?): RenderEffect? = try {
        val shader = RuntimeShader(SvgFilterShaders.TILE).apply {
            setFloatUniform(
                "tileRect",
                op.tileRect.left.toFloat(),
                op.tileRect.top.toFloat(),
                (op.tileRect.right - op.tileRect.left).toFloat(),
                (op.tileRect.bottom - op.tileRect.top).toFloat(),
            )
        }
        chain(shader, input)
    } catch (_: Throwable) {
        null
    }

    fun morphologyEffect(
        op: PlatformFilterOp.Morphology,
        width: Int,
        height: Int,
        input: RenderEffect?,
    ): RenderEffect? = try {
        val dilateFlag = if (op.dilate) 1f else 0f
        var current = input
        if (op.radiusX > 0) {
            val hShader = RuntimeShader(SvgFilterShaders.MORPHOLOGY_1D).apply {
                setFloatUniform("bounds", 0f, 0f, width.toFloat(), height.toFloat())
                setFloatUniform("params", 1f, 0f, op.radiusX.toFloat(), dilateFlag)
            }
            current = chain(hShader, current)
        }
        if (op.radiusY > 0) {
            val vShader = RuntimeShader(SvgFilterShaders.MORPHOLOGY_1D).apply {
                setFloatUniform("bounds", 0f, 0f, width.toFloat(), height.toFloat())
                setFloatUniform("params", 0f, 1f, op.radiusY.toFloat(), dilateFlag)
            }
            current = chain(vShader, current)
        }
        current
    } catch (_: Throwable) {
        null
    }
}
