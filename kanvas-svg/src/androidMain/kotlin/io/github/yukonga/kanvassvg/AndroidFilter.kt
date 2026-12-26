package io.github.yukonga.kanvassvg

import android.annotation.TargetApi
import android.graphics.Bitmap as AndroidBitmap
import android.graphics.BitmapShader as AndroidBitmapShader
import android.graphics.BlendMode as AndroidBlendMode
import android.graphics.BlendModeColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ColorSpace as AndroidColorSpace
import android.graphics.HardwareRenderer
import android.graphics.Paint as AndroidPaint
import android.graphics.PixelFormat
import android.graphics.RecordingCanvas
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader as AndroidShader
import android.hardware.HardwareBuffer
import android.media.Image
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
private const val ANDROID_PER_PRIMITIVE_MAX_OPS = 32

internal var androidTier1FilterExecutions: Int = 0
    private set
internal var androidTier2FilterExecutions: Int = 0
    private set

internal fun verifyAllAgslShadersCompile(): List<String> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return emptyList()
    return AndroidAgslShaders.verifyAllCompile()
}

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
    // Tier 1: zero-intermediate single-pass RenderEffect DAG.
    val effect = AndroidRenderEffectBuilder.buildSvgEffect(graph)
    if (effect != null) {
        budget.check(graph.estimatedWork)
        val result = AndroidRenderEffectBuilder.applyOffscreen(source, effect) ?: return null
        budget.charge(graph.estimatedWork)
        androidTier1FilterExecutions++
        return result
    }
    // Tier 2 (API 33+): multi-input & per-primitive subregion AGSL executor over GPU HardwareBuffers.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        AndroidPerPrimitiveGpuExecutor.canExecute(graph)
    ) {
        budget.check(graph.estimatedWork)
        val result = AndroidPerPrimitiveGpuExecutor.applyOffscreen(graph, source) ?: return null
        budget.charge(graph.estimatedWork)
        androidTier2FilterExecutions++
        return result
    }
    return null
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
    val matrix = Matrix().also(canvas::getMatrix)
    if (!isAxisAlignedPositiveScale(matrix)) return false
    val deviceBounds = RectF(region).apply(matrix::mapRect)
    val left = floor(deviceBounds.left).toInt()
    val top = floor(deviceBounds.top).toInt()
    val width = (ceil(deviceBounds.right).toInt() - left).coerceAtLeast(0)
    val height = (ceil(deviceBounds.bottom).toInt() - top).coerceAtLeast(0)
    if (width <= 0 || height <= 0 || width.toLong() * height > MAX_FILTER_PIXELS) return false

    // Tier 1: zero-intermediate single-pass RenderEffect directly on hardware RenderNode.
    val effect = AndroidRenderEffectBuilder.buildSvgEffect(graph)
    if (effect != null) {
        budget.charge(graph.estimatedWork)
        val drawn = AndroidRenderEffectBuilder.drawDirectOnHardwareCanvas(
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
        if (drawn) androidTier1FilterExecutions++
        return drawn
    }

    // Tier 2 (API 33+): multi-input (arithmetic / non-procedural displacement) & subregion AGSL on GPU.
    val area = width.toLong() * height
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        area >= ANDROID_OFFSCREEN_GPU_MIN_PIXELS &&
        width == graph.width && height == graph.height &&
        AndroidPerPrimitiveGpuExecutor.canExecute(graph)
    ) {
        budget.check(graph.estimatedWork)
        val drawn = AndroidPerPrimitiveGpuExecutor.drawDirect(
            canvas = canvas,
            deviceLeft = left,
            deviceTop = top,
            deviceWidth = width,
            deviceHeight = height,
            userToDevice = matrix,
            graph = graph,
            alpha = alpha,
            blend = blend,
            drawSource = drawSource,
        )
        if (drawn) {
            budget.charge(graph.estimatedWork)
            androidTier2FilterExecutions++
            return true
        }
    }
    return false
}

private fun isAxisAlignedPositiveScale(matrix: Matrix): Boolean {
    val m = FloatArray(9)
    matrix.getValues(m)
    return m[0] > 0f && m[4] > 0f && m[1] == 0f && m[3] == 0f && m[6] == 0f && m[7] == 0f && m[8] == 1f
}

private val androidSourceAlphaMatrix = ColorMatrix(
    floatArrayOf(
        0f, 0f, 0f, 0f, 0f,
        0f, 0f, 0f, 0f, 0f,
        0f, 0f, 0f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    ),
)

private fun FloatArray.toAndroidColorMatrix(): ColorMatrix {
    val scaled = copyOf()
    scaled[4] *= 255f
    scaled[9] *= 255f
    scaled[14] *= 255f
    scaled[19] *= 255f
    return ColorMatrix(scaled)
}

@TargetApi(Build.VERSION_CODES.S)
private object AndroidRenderEffectBuilder {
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
        // Single-pass RenderEffect does not support arbitrary per-primitive crop subregions;
        // Tier 2 (AndroidPerPrimitiveGpuExecutor) handles subregions and general two-input AGSL ops.
        val fullSurface = Rect(0, 0, graph.width, graph.height)
        if (graph.ops.any { it.region != fullSurface }) return null

        val hasAgsl = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        var sourceAlpha: RenderEffect? = null
        val results = arrayOfNulls<RenderEffect>(graph.ops.size)
        // Zero-input procedural shaders (feTurbulence, feFlood) can feed two-input AGSL ops directly.
        val proceduralShaders = arrayOfNulls<AndroidShader>(graph.ops.size)

        fun inputEffect(ref: Int): RenderEffect? = when (ref) {
            PLATFORM_FILTER_SOURCE_GRAPHIC -> null
            PLATFORM_FILTER_SOURCE_ALPHA -> sourceAlpha ?: RenderEffect.createColorFilterEffect(
                ColorMatrixColorFilter(androidSourceAlphaMatrix),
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
                    if (op.operator == "arithmetic") {
                        if (!hasAgsl) return null
                        val secondProc = if (op.second >= 0) proceduralShaders[op.second] else null
                        val firstProc = if (op.first >= 0) proceduralShaders[op.first] else null
                        when {
                            secondProc != null -> AndroidAgslShaders.arithmeticEffectWithFixedSecond(
                                op, secondProc, inputEffect(op.first),
                            ) ?: return null
                            firstProc != null -> AndroidAgslShaders.arithmeticEffectWithFixedFirst(
                                op, firstProc, inputEffect(op.second),
                            ) ?: return null
                            else -> return null
                        }
                    } else {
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
        val renderer = HardwareRenderer().apply { isOpaque = false }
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
                    val hardwareBitmap = AndroidBitmap.wrapHardwareBuffer(
                        hardwareBuffer,
                        AndroidColorSpace.get(AndroidColorSpace.Named.SRGB),
                    ) ?: return null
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

    fun blurEffect(sx: Float, sy: Float, tile: AndroidShader.TileMode, input: RenderEffect?): RenderEffect =
        if (input == null) RenderEffect.createBlurEffect(sx, sy, tile)
        else RenderEffect.createBlurEffect(sx, sy, input, tile)

    fun dropShadowEffect(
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
}

/**
 * Tier 2 (API 33+): executes arbitrary multi-input AGSL ops (`feComposite arithmetic`, non-procedural
 * `feDisplacementMap`, 32-bit float `linearRGB` compositing/drop-shadow) and per-primitive subregions
 * over GPU-resident `HardwareBuffer` surfaces via a single shared [HardwareRenderer].
 */
@TargetApi(Build.VERSION_CODES.TIRAMISU)
private object AndroidPerPrimitiveGpuExecutor {
    private val srgbColorSpace = AndroidColorSpace.get(AndroidColorSpace.Named.SRGB)
    private const val GPU_BUFFER_USAGE =
        HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT

    fun canExecute(graph: PlatformSvgFilterGraph): Boolean {
        if (graph.ops.isEmpty() || graph.ops.size > ANDROID_PER_PRIMITIVE_MAX_OPS) return false
        for (op in graph.ops) {
            when (op) {
                is PlatformFilterOp.GaussianBlur -> if (op.edgeMode == PlatformFilterEdgeMode.WRAP) return false
                is PlatformFilterOp.Morphology -> if (op.radiusX > ANDROID_MORPHOLOGY_MAX_RADIUS || op.radiusY > ANDROID_MORPHOLOGY_MAX_RADIUS) return false
                is PlatformFilterOp.Merge -> if (op.inputs.isEmpty()) return false
                else -> {}
            }
        }
        return true
    }

    fun applyOffscreen(graph: PlatformSvgFilterGraph, source: Bitmap): Bitmap? {
        val renderer = HardwareRenderer().apply { isOpaque = false }
        try {
            val sourceSlot = SurfaceSlot(externalBitmap = source.native)
            val output = executeGraph(renderer, graph, sourceSlot) ?: return null
            try {
                val hwBitmap = output.bitmap ?: return null
                val copy = hwBitmap.copy(AndroidBitmap.Config.ARGB_8888, true) ?: return null
                copy.density = source.native.density
                return Bitmap(copy)
            } finally {
                output.close()
            }
        } catch (_: Throwable) {
            return null
        } finally {
            renderer.destroy()
        }
    }

    fun drawDirect(
        canvas: Canvas,
        deviceLeft: Int,
        deviceTop: Int,
        deviceWidth: Int,
        deviceHeight: Int,
        userToDevice: Matrix,
        graph: PlatformSvgFilterGraph,
        alpha: Float,
        blend: BlendMode?,
        drawSource: (Canvas, Matrix?) -> Unit,
    ): Boolean {
        val renderer = HardwareRenderer().apply { isOpaque = false }
        var sourceSurface: GpuSurface? = null
        try {
            // Pre-allocate the source GPU surface before invoking drawSource so we never invoke it twice on fallback.
            val preallocatedSource = createGpuSurface(deviceWidth, deviceHeight) ?: return false
            sourceSurface = preallocatedSource
            val deviceToParent = Matrix().apply { setTranslate(deviceLeft.toFloat(), deviceTop.toFloat()) }
            val sourceNode = RenderNode("KanvasSvgFilterSource").apply {
                setPosition(0, 0, deviceWidth, deviceHeight)
                setClipToBounds(true)
            }
            val recording = sourceNode.beginRecording(deviceWidth, deviceHeight)
            try {
                val wrapped = Canvas(androidx.compose.ui.graphics.Canvas(recording), deviceWidth, deviceHeight)
                wrapped.translate(-deviceLeft.toFloat(), -deviceTop.toFloat())
                wrapped.concat(userToDevice)
                drawSource(wrapped, deviceToParent)
            } finally {
                sourceNode.endRecording()
            }
            renderer.setSurface(preallocatedSource.reader.surface)
            renderer.setContentRoot(sourceNode)
            val sync = renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            if (sync != HardwareRenderer.SYNC_OK && sync != HardwareRenderer.SYNC_REDRAW_REQUESTED) return false
            if (preallocatedSource.acquire() == null) return false

            sourceSurface = null
            val output = executeGraph(renderer, graph, SurfaceSlot(ownedSurface = preallocatedSource)) ?: return false
            try {
                val hwBitmap = output.bitmap ?: return false
                // Copy into a detached immutable GPU HARDWARE bitmap so ImageReader/HardwareBuffer can close safely
                // while Compose's RenderThread and cached RenderNode display lists keep referencing the bitmap.
                val detached = hwBitmap.copy(AndroidBitmap.Config.HARDWARE, false)
                    ?: hwBitmap.copy(AndroidBitmap.Config.ARGB_8888, false)
                    ?: return false
                val save = canvas.save()
                try {
                    canvas.setMatrix(null)
                    val paint = AndroidPaint().apply {
                        this.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
                        if (blend != null && blend != BlendMode.SRC_OVER) {
                            blendMode = AndroidBlendMode.valueOf(blend.name)
                        }
                    }
                    canvas.native.drawBitmap(detached, deviceLeft.toFloat(), deviceTop.toFloat(), paint)
                } finally {
                    canvas.restoreToCount(save)
                }
                return true
            } finally {
                output.close()
            }
        } catch (_: Throwable) {
            return false
        } finally {
            sourceSurface?.close()
            renderer.destroy()
        }
    }

    private fun executeGraph(
        renderer: HardwareRenderer,
        graph: PlatformSvgFilterGraph,
        sourceGraphic: SurfaceSlot,
    ): GpuSurface? {
        val ops = graph.ops
        val width = graph.width
        val height = graph.height
        val fullSurface = Rect(0, 0, width, height)

        // Compute backward liveness so unused branches are skipped and dead GPU buffers close immediately.
        val uses = IntArray(ops.size)
        var usesSourceAlpha = 0
        uses[graph.outputIndex] = 1
        for (i in ops.indices.reversed()) {
            if (uses[i] == 0) continue
            forEachInput(ops[i]) { ref ->
                when {
                    ref >= 0 -> uses[ref]++
                    ref == PLATFORM_FILTER_SOURCE_ALPHA -> usesSourceAlpha++
                }
            }
        }

        val results = arrayOfNulls<GpuSurface>(ops.size)
        var sourceAlphaSurface: GpuSurface? = null

        fun getSourceAlpha(): SurfaceSlot? {
            val existing = sourceAlphaSurface
            if (existing != null) return SurfaceSlot(ownedSurface = existing)
            val created = renderPass(renderer, width, height, clipRegion = null) { rec ->
                val paint = AndroidPaint().apply {
                    colorFilter = ColorMatrixColorFilter(androidSourceAlphaMatrix)
                }
                rec.drawBitmap(sourceGraphic.bitmap, 0f, 0f, paint)
            } ?: return null
            sourceAlphaSurface = created
            return SurfaceSlot(ownedSurface = created)
        }

        fun resolveSlot(ref: Int): SurfaceSlot? = when (ref) {
            PLATFORM_FILTER_SOURCE_GRAPHIC -> sourceGraphic
            PLATFORM_FILTER_SOURCE_ALPHA -> getSourceAlpha()
            else -> results[ref]?.let { SurfaceSlot(ownedSurface = it) }
        }

        var complete = false
        try {
            for ((index, op) in ops.withIndex()) {
                if (uses[index] == 0) continue
                val produced: GpuSurface = when (op) {
                    is PlatformFilterOp.Flood -> renderPass(renderer, width, height, op.region) { rec ->
                        rec.drawColor(op.colorArgb)
                    } ?: return null

                    is PlatformFilterOp.Offset -> {
                        val inp = resolveSlot(op.input) ?: return null
                        val fractional = op.dx != floor(op.dx) || op.dy != floor(op.dy)
                        renderPass(renderer, width, height, op.region) { rec ->
                            val paint = AndroidPaint().apply { isFilterBitmap = fractional }
                            rec.drawBitmap(inp.bitmap, op.dx, op.dy, paint)
                        } ?: return null
                    }

                    is PlatformFilterOp.GaussianBlur -> {
                        val inp = resolveSlot(op.input) ?: return null
                        val tile = if (op.edgeMode == PlatformFilterEdgeMode.DUPLICATE) {
                            AndroidShader.TileMode.CLAMP
                        } else {
                            AndroidShader.TileMode.DECAL
                        }
                        if (op.sigmaX <= 0f && op.sigmaY <= 0f) {
                            renderPass(renderer, width, height, op.region) { rec ->
                                rec.drawBitmap(inp.bitmap, 0f, 0f, null)
                            } ?: return null
                        } else {
                            val blurEff = if (op.srgb) {
                                AndroidRenderEffectBuilder.blurEffect(op.sigmaX, op.sigmaY, tile, null)
                            } else {
                                val linIn = AndroidAgslShaders.srgbToLinearEffect(null) ?: return null
                                val blurred = AndroidRenderEffectBuilder.blurEffect(op.sigmaX, op.sigmaY, tile, linIn)
                                AndroidAgslShaders.linearToSrgbEffect(blurred) ?: return null
                            }
                            renderEffectPass(renderer, width, height, op.region, blurEff) { rec ->
                                rec.drawBitmap(inp.bitmap, 0f, 0f, null)
                            } ?: return null
                        }
                    }

                    is PlatformFilterOp.DropShadow -> {
                        val inp = resolveSlot(op.input) ?: return null
                        if (op.srgb) {
                            val eff = AndroidRenderEffectBuilder.dropShadowEffect(
                                op.dx, op.dy, op.sigmaX, op.sigmaY, op.colorArgb, null,
                            )
                            renderEffectPass(renderer, width, height, op.region, eff) { rec ->
                                rec.drawBitmap(inp.bitmap, 0f, 0f, null)
                            } ?: return null
                        } else {
                            // Exact 32-bit float linearRGB drop-shadow: blur alpha mask, then composite via LINEAR_DROP_SHADOW.
                            var maskEffect: RenderEffect = RenderEffect.createColorFilterEffect(
                                ColorMatrixColorFilter(androidSourceAlphaMatrix),
                            )
                            if (op.sigmaX > 0f || op.sigmaY > 0f) {
                                maskEffect = RenderEffect.createBlurEffect(
                                    op.sigmaX, op.sigmaY, maskEffect, AndroidShader.TileMode.DECAL,
                                )
                            }
                            if (op.dx != 0f || op.dy != 0f) {
                                maskEffect = RenderEffect.createOffsetEffect(op.dx, op.dy, maskEffect)
                            }
                            val shadowMask = renderEffectPass(renderer, width, height, fullSurface, maskEffect) { rec ->
                                rec.drawBitmap(inp.bitmap, 0f, 0f, null)
                            } ?: return null
                            try {
                                val shader = AndroidAgslShaders.linearDropShadowShader(
                                    op.colorArgb, inp.shader(), shadowMask.shader(),
                                ) ?: return null
                                renderShaderPass(renderer, width, height, op.region, shader) ?: return null
                            } finally {
                                shadowMask.close()
                            }
                        }
                    }

                    is PlatformFilterOp.ColorMatrix -> {
                        val inp = resolveSlot(op.input) ?: return null
                        if (op.srgb) {
                            renderPass(renderer, width, height, op.region) { rec ->
                                val paint = AndroidPaint().apply {
                                    colorFilter = ColorMatrixColorFilter(op.matrix.toAndroidColorMatrix())
                                }
                                rec.drawBitmap(inp.bitmap, 0f, 0f, paint)
                            } ?: return null
                        } else {
                            val shader = AndroidAgslShaders.linearColorMatrixShader(op.matrix, inp.shader()) ?: return null
                            renderShaderPass(renderer, width, height, op.region, shader) ?: return null
                        }
                    }

                    is PlatformFilterOp.ComponentTransfer -> {
                        val inp = resolveSlot(op.input) ?: return null
                        if (op.red == null && op.green == null && op.blue == null && op.alpha == null) {
                            renderPass(renderer, width, height, op.region) { rec ->
                                rec.drawBitmap(inp.bitmap, 0f, 0f, null)
                            } ?: return null
                        } else {
                            val shader = AndroidAgslShaders.componentTransferShader(op, inp.shader()) ?: return null
                            renderShaderPass(renderer, width, height, op.region, shader) ?: return null
                        }
                    }

                    is PlatformFilterOp.Blend -> {
                        val first = resolveSlot(op.first) ?: return null
                        val second = resolveSlot(op.second) ?: return null
                        val mode = AndroidBlendMode.valueOf(op.mode.name)
                        if (op.srgb) {
                            renderPass(renderer, width, height, op.region) { rec ->
                                rec.drawBitmap(second.bitmap, 0f, 0f, null)
                                val paint = AndroidPaint().apply { blendMode = mode }
                                rec.drawBitmap(first.bitmap, 0f, 0f, paint)
                            } ?: return null
                        } else if (op.mode == BlendMode.SRC_OVER) {
                            val shader = AndroidAgslShaders.linearCompositeShader(0f, first.shader(), second.shader())
                                ?: return null
                            renderShaderPass(renderer, width, height, op.region, shader) ?: return null
                        } else {
                            val linFirst = renderShaderPass(
                                renderer, width, height, op.region,
                                AndroidAgslShaders.srgbToLinearShader(first.shader()) ?: return null,
                            ) ?: return null
                            val linSecond = try {
                                renderShaderPass(
                                    renderer, width, height, op.region,
                                    AndroidAgslShaders.srgbToLinearShader(second.shader()) ?: run {
                                        linFirst.close()
                                        return null
                                    },
                                ) ?: run {
                                    linFirst.close()
                                    return null
                                }
                            } catch (t: Throwable) {
                                linFirst.close()
                                throw t
                            }
                            val blended = try {
                                renderPass(renderer, width, height, op.region) { rec ->
                                    rec.drawBitmap(linSecond.bitmap!!, 0f, 0f, null)
                                    val paint = AndroidPaint().apply { blendMode = mode }
                                    rec.drawBitmap(linFirst.bitmap!!, 0f, 0f, paint)
                                } ?: return null
                            } finally {
                                linFirst.close()
                                linSecond.close()
                            }
                            try {
                                val toSrgb = AndroidAgslShaders.linearToSrgbShader(blended.shader()) ?: return null
                                renderShaderPass(renderer, width, height, op.region, toSrgb) ?: return null
                            } finally {
                                blended.close()
                            }
                        }
                    }

                    is PlatformFilterOp.Composite -> {
                        val first = resolveSlot(op.first) ?: return null
                        val second = resolveSlot(op.second) ?: return null
                        if (op.operator == "arithmetic") {
                            val shader = AndroidAgslShaders.arithmeticShader(op, first.shader(), second.shader())
                                ?: return null
                            renderShaderPass(renderer, width, height, op.region, shader) ?: return null
                        } else {
                            val linearMode = when (op.operator) {
                                "over" -> 0f
                                "in" -> 1f
                                "out" -> 2f
                                "atop" -> 3f
                                "xor" -> 4f
                                "lighter" -> 5f
                                else -> return null
                            }
                            if (op.srgb) {
                                val mode = when (op.operator) {
                                    "over" -> AndroidBlendMode.SRC_OVER
                                    "in" -> AndroidBlendMode.SRC_IN
                                    "out" -> AndroidBlendMode.SRC_OUT
                                    "atop" -> AndroidBlendMode.SRC_ATOP
                                    "xor" -> AndroidBlendMode.XOR
                                    "lighter" -> AndroidBlendMode.PLUS
                                    else -> return null
                                }
                                renderPass(renderer, width, height, op.region) { rec ->
                                    rec.drawBitmap(second.bitmap, 0f, 0f, null)
                                    val paint = AndroidPaint().apply { blendMode = mode }
                                    rec.drawBitmap(first.bitmap, 0f, 0f, paint)
                                } ?: return null
                            } else {
                                val shader = AndroidAgslShaders.linearCompositeShader(linearMode, first.shader(), second.shader())
                                    ?: return null
                                renderShaderPass(renderer, width, height, op.region, shader) ?: return null
                            }
                        }
                    }

                    is PlatformFilterOp.Merge -> {
                        if (op.srgb) {
                            val slots = ArrayList<SurfaceSlot>(op.inputs.size)
                            for (ref in op.inputs) slots.add(resolveSlot(ref) ?: return null)
                            renderPass(renderer, width, height, op.region) { rec ->
                                for (slot in slots) rec.drawBitmap(slot.bitmap, 0f, 0f, null)
                            } ?: return null
                        } else if (op.inputs.size == 1) {
                            val slot = resolveSlot(op.inputs[0]) ?: return null
                            renderPass(renderer, width, height, op.region) { rec ->
                                rec.drawBitmap(slot.bitmap, 0f, 0f, null)
                            } ?: return null
                        } else {
                            var accSlot = resolveSlot(op.inputs[0]) ?: return null
                            var accOwned: GpuSurface? = null
                            try {
                                for (i in 1 until op.inputs.size) {
                                    val topSlot = resolveSlot(op.inputs[i]) ?: return null
                                    val shader = AndroidAgslShaders.linearCompositeShader(0f, topSlot.shader(), accSlot.shader())
                                        ?: return null
                                    val next = renderShaderPass(renderer, width, height, op.region, shader) ?: return null
                                    accOwned?.close()
                                    accOwned = next
                                    accSlot = SurfaceSlot(ownedSurface = next)
                                }
                                val finalAcc = accOwned ?: return null
                                accOwned = null
                                finalAcc
                            } finally {
                                accOwned?.close()
                            }
                        }
                    }

                    is PlatformFilterOp.Morphology -> {
                        val inp = resolveSlot(op.input) ?: return null
                        if (op.radiusX <= 0 && op.radiusY <= 0) {
                            renderPass(renderer, width, height, op.region) { rec ->
                                rec.drawBitmap(inp.bitmap, 0f, 0f, null)
                            } ?: return null
                        } else if (op.radiusX > 0 && op.radiusY > 0) {
                            val hShader = AndroidAgslShaders.morphology1DShader(
                                stepX = 1f, stepY = 0f, radius = op.radiusX, dilate = op.dilate,
                                width = width, height = height, inputShader = inp.shader(),
                            ) ?: return null
                            val horiz = renderShaderPass(renderer, width, height, fullSurface, hShader) ?: return null
                            try {
                                val vShader = AndroidAgslShaders.morphology1DShader(
                                    stepX = 0f, stepY = 1f, radius = op.radiusY, dilate = op.dilate,
                                    width = width, height = height, inputShader = horiz.shader(),
                                ) ?: return null
                                renderShaderPass(renderer, width, height, op.region, vShader) ?: return null
                            } finally {
                                horiz.close()
                            }
                        } else {
                            val stepX = if (op.radiusX > 0) 1f else 0f
                            val stepY = if (op.radiusY > 0) 1f else 0f
                            val radius = maxOf(op.radiusX, op.radiusY)
                            val shader = AndroidAgslShaders.morphology1DShader(
                                stepX = stepX, stepY = stepY, radius = radius, dilate = op.dilate,
                                width = width, height = height, inputShader = inp.shader(),
                            ) ?: return null
                            renderShaderPass(renderer, width, height, op.region, shader) ?: return null
                        }
                    }

                    is PlatformFilterOp.Turbulence -> {
                        val shader = AndroidAgslShaders.turbulenceShader(op) ?: return null
                        renderShaderPass(renderer, width, height, op.region, shader) ?: return null
                    }

                    is PlatformFilterOp.DisplacementMap -> {
                        val inp = resolveSlot(op.input) ?: return null
                        val map = resolveSlot(op.map) ?: return null
                        val shader = AndroidAgslShaders.displacementMapShader(
                            op, inp.shader(linearFilter = true), map.shader(linearFilter = false),
                        ) ?: return null
                        renderShaderPass(renderer, width, height, op.region, shader) ?: return null
                    }

                    is PlatformFilterOp.ConvolveMatrix -> {
                        val inp = resolveSlot(op.input) ?: return null
                        val linearFilter = op.dx != floor(op.dx) || op.dy != floor(op.dy)
                        val shader = AndroidAgslShaders.convolveMatrixShader(op, inp.shader(linearFilter)) ?: return null
                        renderShaderPass(renderer, width, height, op.region, shader) ?: return null
                    }

                    is PlatformFilterOp.Lighting -> {
                        val inp = resolveSlot(op.input) ?: return null
                        val linearFilter = op.dx != floor(op.dx) || op.dy != floor(op.dy)
                        val shader = AndroidAgslShaders.lightingShader(op, inp.shader(linearFilter)) ?: return null
                        renderShaderPass(renderer, width, height, op.region, shader) ?: return null
                    }

                    is PlatformFilterOp.Tile -> {
                        val inp = resolveSlot(op.input) ?: return null
                        val shader = AndroidAgslShaders.tileShader(op, inp.shader()) ?: return null
                        renderShaderPass(renderer, width, height, op.region, shader) ?: return null
                    }
                }
                results[index] = produced
                forEachInput(op) { ref ->
                    when {
                        ref >= 0 -> if (--uses[ref] == 0) {
                            results[ref]?.close()
                            results[ref] = null
                        }
                        ref == PLATFORM_FILTER_SOURCE_ALPHA -> if (--usesSourceAlpha == 0) {
                            sourceAlphaSurface?.close()
                            sourceAlphaSurface = null
                        }
                    }
                }
            }
            val finalSurface = results[graph.outputIndex] ?: return null
            results[graph.outputIndex] = null
            complete = true
            return finalSurface
        } finally {
            if (!complete) {
                for (i in results.indices) {
                    results[i]?.close()
                    results[i] = null
                }
            }
            sourceAlphaSurface?.close()
            sourceGraphic.ownedSurface?.close()
        }
    }

    private inline fun forEachInput(op: PlatformFilterOp, action: (Int) -> Unit) {
        when (op) {
            is PlatformFilterOp.Flood, is PlatformFilterOp.Turbulence -> {}
            is PlatformFilterOp.Offset -> action(op.input)
            is PlatformFilterOp.GaussianBlur -> action(op.input)
            is PlatformFilterOp.DropShadow -> action(op.input)
            is PlatformFilterOp.ColorMatrix -> action(op.input)
            is PlatformFilterOp.ComponentTransfer -> action(op.input)
            is PlatformFilterOp.Morphology -> action(op.input)
            is PlatformFilterOp.ConvolveMatrix -> action(op.input)
            is PlatformFilterOp.Lighting -> action(op.input)
            is PlatformFilterOp.Tile -> action(op.input)
            is PlatformFilterOp.Blend -> {
                action(op.first)
                action(op.second)
            }
            is PlatformFilterOp.Composite -> {
                action(op.first)
                action(op.second)
            }
            is PlatformFilterOp.DisplacementMap -> {
                action(op.input)
                action(op.map)
            }
            is PlatformFilterOp.Merge -> {
                for (ref in op.inputs) action(ref)
            }
        }
    }

    private fun createGpuSurface(width: Int, height: Int): GpuSurface? = try {
        GpuSurface(ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 1, GPU_BUFFER_USAGE))
    } catch (_: Throwable) {
        null
    }

    private fun renderPass(
        renderer: HardwareRenderer,
        width: Int,
        height: Int,
        clipRegion: Rect?,
        draw: (RecordingCanvas) -> Unit,
    ): GpuSurface? {
        val surface = createGpuSurface(width, height) ?: return null
        var acquired = false
        try {
            val node = RenderNode("KanvasSvgFilterPass").apply {
                setPosition(0, 0, width, height)
                setClipToBounds(true)
            }
            val recording = node.beginRecording(width, height)
            try {
                if (clipRegion != null) {
                    recording.clipRect(clipRegion.left, clipRegion.top, clipRegion.right, clipRegion.bottom)
                }
                draw(recording)
            } finally {
                node.endRecording()
            }
            renderer.setSurface(surface.reader.surface)
            renderer.setContentRoot(node)
            val sync = renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            if (sync != HardwareRenderer.SYNC_OK && sync != HardwareRenderer.SYNC_REDRAW_REQUESTED) return null
            if (surface.acquire() == null) return null
            acquired = true
            return surface
        } catch (_: Throwable) {
            return null
        } finally {
            if (!acquired) surface.close()
        }
    }

    private fun renderEffectPass(
        renderer: HardwareRenderer,
        width: Int,
        height: Int,
        outputClip: Rect,
        effect: RenderEffect,
        draw: (RecordingCanvas) -> Unit,
    ): GpuSurface? {
        val effectNode = RenderNode("KanvasSvgFilterEffectPass").apply {
            setPosition(0, 0, width, height)
            setClipToBounds(true)
            setRenderEffect(effect)
        }
        val inner = effectNode.beginRecording(width, height)
        try {
            draw(inner)
        } finally {
            effectNode.endRecording()
        }
        return renderPass(renderer, width, height, outputClip) { rec ->
            rec.drawRenderNode(effectNode)
        }
    }

    private fun renderShaderPass(
        renderer: HardwareRenderer,
        width: Int,
        height: Int,
        region: Rect,
        shader: AndroidShader,
    ): GpuSurface? = renderPass(renderer, width, height, clipRegion = null) { rec ->
        val paint = AndroidPaint().apply { this.shader = shader }
        rec.drawRect(
            region.left.toFloat(),
            region.top.toFloat(),
            region.right.toFloat(),
            region.bottom.toFloat(),
            paint,
        )
    }

    private class GpuSurface(val reader: ImageReader) {
        var image: Image? = null
        var hardwareBuffer: HardwareBuffer? = null
        var bitmap: AndroidBitmap? = null
        private var nearestShader: AndroidBitmapShader? = null
        private var linearShader: AndroidBitmapShader? = null

        fun acquire(): AndroidBitmap? {
            val img = reader.acquireNextImage() ?: return null
            image = img
            val hb = img.hardwareBuffer ?: return null
            hardwareBuffer = hb
            val bmp = AndroidBitmap.wrapHardwareBuffer(hb, srgbColorSpace) ?: return null
            bitmap = bmp
            return bmp
        }

        fun shader(linearFilter: Boolean = false): AndroidBitmapShader {
            val bmp = checkNotNull(bitmap)
            return if (linearFilter) {
                linearShader ?: AndroidBitmapShader(bmp, AndroidShader.TileMode.DECAL, AndroidShader.TileMode.DECAL).apply {
                    filterMode = AndroidBitmapShader.FILTER_MODE_LINEAR
                }.also { linearShader = it }
            } else {
                nearestShader ?: AndroidBitmapShader(bmp, AndroidShader.TileMode.DECAL, AndroidShader.TileMode.DECAL).apply {
                    filterMode = AndroidBitmapShader.FILTER_MODE_NEAREST
                }.also { nearestShader = it }
            }
        }

        fun close() {
            nearestShader = null
            linearShader = null
            bitmap?.recycle()
            bitmap = null
            hardwareBuffer?.close()
            hardwareBuffer = null
            image?.close()
            image = null
            reader.close()
        }
    }

    private class SurfaceSlot(
        val ownedSurface: GpuSurface? = null,
        private val externalBitmap: AndroidBitmap? = null,
    ) {
        private var externalNearest: AndroidBitmapShader? = null
        private var externalLinear: AndroidBitmapShader? = null

        val bitmap: AndroidBitmap get() = ownedSurface?.bitmap ?: checkNotNull(externalBitmap)

        fun shader(linearFilter: Boolean = false): AndroidBitmapShader {
            if (ownedSurface != null) return ownedSurface.shader(linearFilter)
            val bmp = checkNotNull(externalBitmap)
            return if (linearFilter) {
                externalLinear ?: AndroidBitmapShader(bmp, AndroidShader.TileMode.DECAL, AndroidShader.TileMode.DECAL).apply {
                    filterMode = AndroidBitmapShader.FILTER_MODE_LINEAR
                }.also { externalLinear = it }
            } else {
                externalNearest ?: AndroidBitmapShader(bmp, AndroidShader.TileMode.DECAL, AndroidShader.TileMode.DECAL).apply {
                    filterMode = AndroidBitmapShader.FILTER_MODE_NEAREST
                }.also { externalNearest = it }
            }
        }
    }
}

@TargetApi(Build.VERSION_CODES.TIRAMISU)
private object AndroidAgslShaders {
    fun verifyAllCompile(): List<String> {
        val all = listOf(
            "SRGB_TO_LINEAR" to SvgFilterShaders.SRGB_TO_LINEAR,
            "LINEAR_TO_SRGB" to SvgFilterShaders.LINEAR_TO_SRGB,
            "LINEAR_COLOR_MATRIX" to SvgFilterShaders.LINEAR_COLOR_MATRIX,
            "SRGB_ARITHMETIC" to SvgFilterShaders.SRGB_ARITHMETIC,
            "LINEAR_ARITHMETIC" to SvgFilterShaders.LINEAR_ARITHMETIC,
            "LINEAR_COMPOSITE" to SvgFilterShaders.LINEAR_COMPOSITE,
            "LINEAR_DROP_SHADOW" to SvgFilterShaders.LINEAR_DROP_SHADOW,
            "COMPONENT_TRANSFER_LUT" to SvgFilterShaders.COMPONENT_TRANSFER_LUT,
            "TURBULENCE" to SvgFilterShaders.TURBULENCE,
            "DISPLACEMENT_MAP" to SvgFilterShaders.DISPLACEMENT_MAP,
            "CONVOLVE_MATRIX" to SvgFilterShaders.CONVOLVE_MATRIX,
            "LIGHTING" to SvgFilterShaders.LIGHTING,
            "TILE" to SvgFilterShaders.TILE,
            "MORPHOLOGY_1D" to SvgFilterShaders.MORPHOLOGY_1D,
        )
        val errors = ArrayList<String>()
        for ((name, source) in all) {
            try {
                RuntimeShader(source)
            } catch (error: Throwable) {
                errors.add("$name: ${error.message}")
            }
        }
        return errors
    }

    private fun makeLutShader(pixels: IntArray, width: Int, height: Int): AndroidBitmapShader {
        val bmp = AndroidBitmap.createBitmap(pixels, width, height, AndroidBitmap.Config.ARGB_8888)
        return AndroidBitmapShader(bmp, AndroidShader.TileMode.CLAMP, AndroidShader.TileMode.CLAMP).apply {
            filterMode = AndroidBitmapShader.FILTER_MODE_NEAREST
        }
    }

    private fun chain(shader: RuntimeShader, input: RenderEffect?, uniformName: String = "src"): RenderEffect {
        val effect = RenderEffect.createRuntimeShaderEffect(shader, uniformName)
        return if (input == null) effect else RenderEffect.createChainEffect(effect, input)
    }

    fun srgbToLinearShader(input: AndroidShader): RuntimeShader? = try {
        RuntimeShader(SvgFilterShaders.SRGB_TO_LINEAR).apply { setInputShader("src", input) }
    } catch (_: Throwable) {
        null
    }

    fun linearToSrgbShader(input: AndroidShader): RuntimeShader? = try {
        RuntimeShader(SvgFilterShaders.LINEAR_TO_SRGB).apply { setInputShader("src", input) }
    } catch (_: Throwable) {
        null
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

    fun linearColorMatrixShader(matrix: FloatArray, input: AndroidShader): RuntimeShader? = try {
        buildLinearColorMatrixShader(matrix).apply { setInputShader("src", input) }
    } catch (_: Throwable) {
        null
    }

    fun linearColorMatrixEffect(matrix: FloatArray, input: RenderEffect?): RenderEffect? = try {
        chain(buildLinearColorMatrixShader(matrix), input)
    } catch (_: Throwable) {
        null
    }

    private fun buildLinearColorMatrixShader(matrix: FloatArray): RuntimeShader =
        RuntimeShader(SvgFilterShaders.LINEAR_COLOR_MATRIX).apply {
            setFloatUniform("row0", matrix[0], matrix[1], matrix[2], matrix[3])
            setFloatUniform("row1", matrix[5], matrix[6], matrix[7], matrix[8])
            setFloatUniform("row2", matrix[10], matrix[11], matrix[12], matrix[13])
            setFloatUniform("row3", matrix[15], matrix[16], matrix[17], matrix[18])
            setFloatUniform("bias", matrix[4], matrix[9], matrix[14], matrix[19])
        }

    fun arithmeticShader(op: PlatformFilterOp.Composite, first: AndroidShader, second: AndroidShader): RuntimeShader? = try {
        val source = if (op.srgb) SvgFilterShaders.SRGB_ARITHMETIC else SvgFilterShaders.LINEAR_ARITHMETIC
        RuntimeShader(source).apply {
            setInputShader("first", first)
            setInputShader("second", second)
            setFloatUniform("k", op.k1, op.k2, op.k3, op.k4)
        }
    } catch (_: Throwable) {
        null
    }

    fun arithmeticEffectWithFixedSecond(
        op: PlatformFilterOp.Composite,
        secondShader: AndroidShader,
        firstInput: RenderEffect?,
    ): RenderEffect? = try {
        val source = if (op.srgb) SvgFilterShaders.SRGB_ARITHMETIC else SvgFilterShaders.LINEAR_ARITHMETIC
        val shader = RuntimeShader(source).apply {
            setInputShader("second", secondShader)
            setFloatUniform("k", op.k1, op.k2, op.k3, op.k4)
        }
        chain(shader, firstInput, uniformName = "first")
    } catch (_: Throwable) {
        null
    }

    fun arithmeticEffectWithFixedFirst(
        op: PlatformFilterOp.Composite,
        firstShader: AndroidShader,
        secondInput: RenderEffect?,
    ): RenderEffect? = try {
        val source = if (op.srgb) SvgFilterShaders.SRGB_ARITHMETIC else SvgFilterShaders.LINEAR_ARITHMETIC
        val shader = RuntimeShader(source).apply {
            setInputShader("first", firstShader)
            setFloatUniform("k", op.k1, op.k2, op.k3, op.k4)
        }
        chain(shader, secondInput, uniformName = "second")
    } catch (_: Throwable) {
        null
    }

    fun linearCompositeShader(mode: Float, first: AndroidShader, second: AndroidShader): RuntimeShader? = try {
        RuntimeShader(SvgFilterShaders.LINEAR_COMPOSITE).apply {
            setInputShader("first", first)
            setInputShader("second", second)
            setFloatUniform("mode", mode)
        }
    } catch (_: Throwable) {
        null
    }

    fun linearDropShadowShader(
        colorArgb: Int,
        input: AndroidShader,
        shadowMask: AndroidShader,
    ): RuntimeShader? = try {
        val fa = Color.alpha(colorArgb) / 255.0
        val fr = svgSrgbToLinearChannel(Color.red(colorArgb) / 255.0) * fa
        val fg = svgSrgbToLinearChannel(Color.green(colorArgb) / 255.0) * fa
        val fb = svgSrgbToLinearChannel(Color.blue(colorArgb) / 255.0) * fa
        RuntimeShader(SvgFilterShaders.LINEAR_DROP_SHADOW).apply {
            setInputShader("src", input)
            setInputShader("shadowMask", shadowMask)
            setFloatUniform("floodLinear", fr.toFloat(), fg.toFloat(), fb.toFloat(), fa.toFloat())
        }
    } catch (_: Throwable) {
        null
    }

    fun componentTransferShader(op: PlatformFilterOp.ComponentTransfer, input: AndroidShader): RuntimeShader? = try {
        buildComponentTransferShader(op).apply { setInputShader("src", input) }
    } catch (_: Throwable) {
        null
    }

    fun componentTransferEffect(op: PlatformFilterOp.ComponentTransfer, input: RenderEffect?): RenderEffect? = try {
        chain(buildComponentTransferShader(op), input)
    } catch (_: Throwable) {
        null
    }

    private fun buildComponentTransferShader(op: PlatformFilterOp.ComponentTransfer): RuntimeShader {
        val lutPixels = buildComponentTransferLutPixels(op.redFunc, op.greenFunc, op.blueFunc, op.alphaFunc)
        return RuntimeShader(SvgFilterShaders.COMPONENT_TRANSFER_LUT).apply {
            setInputShader("lut", makeLutShader(lutPixels, PLATFORM_TRANSFER_LUT_SIZE, 4))
            setFloatUniform("linearSpace", if (op.srgb) 0f else 1f)
            setFloatUniform("lutMax", (PLATFORM_TRANSFER_LUT_SIZE - 1).toFloat())
        }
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

    fun displacementMapShader(
        op: PlatformFilterOp.DisplacementMap,
        inputShader: AndroidShader,
        mapShader: AndroidShader,
    ): RuntimeShader? = try {
        RuntimeShader(SvgFilterShaders.DISPLACEMENT_MAP).apply {
            setInputShader("src", inputShader)
            setInputShader("map", mapShader)
            setFloatUniform("dispScale", op.scaleX, op.scaleY)
            setFloatUniform("flags", op.xChannel.toFloat(), op.yChannel.toFloat(), if (op.srgb) 0f else 1f, 0f)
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

    fun convolveMatrixShader(op: PlatformFilterOp.ConvolveMatrix, input: AndroidShader): RuntimeShader? = try {
        buildConvolveMatrixShader(op).apply { setInputShader("src", input) }
    } catch (_: Throwable) {
        null
    }

    fun convolveMatrixEffect(op: PlatformFilterOp.ConvolveMatrix, input: RenderEffect?): RenderEffect? = try {
        chain(buildConvolveMatrixShader(op), input)
    } catch (_: Throwable) {
        null
    }

    private fun buildConvolveMatrixShader(op: PlatformFilterOp.ConvolveMatrix): RuntimeShader {
        val edgeIdx = when (op.edgeMode) {
            PlatformFilterEdgeMode.NONE -> 0f
            PlatformFilterEdgeMode.DUPLICATE -> 1f
            PlatformFilterEdgeMode.WRAP -> 2f
        }
        val w = op.weights
        return RuntimeShader(SvgFilterShaders.CONVOLVE_MATRIX).apply {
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
    }

    fun lightingShader(op: PlatformFilterOp.Lighting, input: AndroidShader): RuntimeShader? = try {
        buildLightingShader(op).apply { setInputShader("src", input) }
    } catch (_: Throwable) {
        null
    }

    fun lightingEffect(op: PlatformFilterOp.Lighting, input: RenderEffect?): RenderEffect? = try {
        chain(buildLightingShader(op), input)
    } catch (_: Throwable) {
        null
    }

    private fun buildLightingShader(op: PlatformFilterOp.Lighting): RuntimeShader =
        RuntimeShader(SvgFilterShaders.LIGHTING).apply {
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

    fun tileShader(op: PlatformFilterOp.Tile, input: AndroidShader): RuntimeShader? = try {
        buildTileShader(op).apply { setInputShader("src", input) }
    } catch (_: Throwable) {
        null
    }

    fun tileEffect(op: PlatformFilterOp.Tile, input: RenderEffect?): RenderEffect? = try {
        chain(buildTileShader(op), input)
    } catch (_: Throwable) {
        null
    }

    private fun buildTileShader(op: PlatformFilterOp.Tile): RuntimeShader =
        RuntimeShader(SvgFilterShaders.TILE).apply {
            setFloatUniform(
                "tileRect",
                op.tileRect.left.toFloat(),
                op.tileRect.top.toFloat(),
                (op.tileRect.right - op.tileRect.left).toFloat(),
                (op.tileRect.bottom - op.tileRect.top).toFloat(),
            )
        }

    fun morphology1DShader(
        stepX: Float,
        stepY: Float,
        radius: Int,
        dilate: Boolean,
        width: Int,
        height: Int,
        inputShader: AndroidShader,
    ): RuntimeShader? = try {
        RuntimeShader(SvgFilterShaders.MORPHOLOGY_1D).apply {
            setInputShader("src", inputShader)
            setFloatUniform("bounds", 0f, 0f, width.toFloat(), height.toFloat())
            setFloatUniform("params", stepX, stepY, radius.toFloat(), if (dilate) 1f else 0f)
        }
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
