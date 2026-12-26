package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Bitmap
import io.github.yukonga.kanvassvg.graphics.BlendMode
import io.github.yukonga.kanvassvg.graphics.Canvas
import io.github.yukonga.kanvassvg.graphics.Color
import io.github.yukonga.kanvassvg.graphics.Matrix
import io.github.yukonga.kanvassvg.graphics.Rect
import io.github.yukonga.kanvassvg.graphics.RectF
import org.jetbrains.skia.BlendMode as SkBlendMode
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorFilter
import org.jetbrains.skia.ColorMatrix
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.IRect
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint as SkPaint
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Shader as SkShader
import org.jetbrains.skia.impl.Managed
import org.jetbrains.skia.impl.use
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

private val sourceAlphaColorMatrix = ColorMatrix(
    0f, 0f, 0f, 0f, 0f,
    0f, 0f, 0f, 0f, 0f,
    0f, 0f, 0f, 0f, 0f,
    0f, 0f, 0f, 1f, 0f,
)

private fun compileSksl(source: String): RuntimeEffect? = try {
    RuntimeEffect.makeForShader(source)
} catch (_: RuntimeException) {
    null
}

private val srgbToLinearEffect: RuntimeEffect? by lazy { compileSksl(SvgFilterShaders.SRGB_TO_LINEAR) }
private val linearToSrgbEffect: RuntimeEffect? by lazy { compileSksl(SvgFilterShaders.LINEAR_TO_SRGB) }
private val linearColorMatrixEffect: RuntimeEffect? by lazy { compileSksl(SvgFilterShaders.LINEAR_COLOR_MATRIX) }
private val linearArithmeticEffect: RuntimeEffect? by lazy { compileSksl(SvgFilterShaders.LINEAR_ARITHMETIC) }
private val linearCompositeEffect: RuntimeEffect? by lazy { compileSksl(SvgFilterShaders.LINEAR_COMPOSITE) }
private val linearDropShadowEffect: RuntimeEffect? by lazy { compileSksl(SvgFilterShaders.LINEAR_DROP_SHADOW) }
private val componentTransferLutEffect: RuntimeEffect? by lazy { compileSksl(SvgFilterShaders.COMPONENT_TRANSFER_LUT) }
private val turbulenceEffect: RuntimeEffect? by lazy { compileSksl(SvgFilterShaders.TURBULENCE) }
private val displacementMapEffect: RuntimeEffect? by lazy { compileSksl(SvgFilterShaders.DISPLACEMENT_MAP) }
private val convolveMatrixEffect: RuntimeEffect? by lazy { compileSksl(SvgFilterShaders.CONVOLVE_MATRIX) }
private val lightingEffect: RuntimeEffect? by lazy { compileSksl(SvgFilterShaders.LIGHTING) }
private val tileEffect: RuntimeEffect? by lazy { compileSksl(SvgFilterShaders.TILE) }

internal var platformSvgFilterExecutions: Int = 0
    private set

internal fun verifyAllSkslShadersCompile(): List<String> {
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
            RuntimeEffect.makeForShader(source).close()
        } catch (error: RuntimeException) {
            errors.add("$name: ${error.message}")
        }
    }
    return errors
}

internal actual fun tryPlatformCssFilter(
    functions: List<CssFilter.Function>,
    source: Bitmap,
    unitX: Float,
    unitY: Float,
    budget: SvgFilterBudget,
): Bitmap? {
    if (functions.isEmpty()) return source
    val area = source.width.toLong() * source.height
    if (area > MAX_FILTER_PIXELS || !unitX.isFinite() || !unitY.isFinite() || unitX < 0f || unitY < 0f) return null
    val crop = IRect.makeWH(source.width, source.height)
    val owned = ArrayList<Managed>()
    return try {
        val filter = buildCssImageFilter(functions, unitX, unitY, crop, owned) ?: return null
        budget.charge(area * functions.size.toLong())
        applySkiaImageFilter(source, filter)
    } finally {
        for (i in owned.lastIndex downTo 0) owned[i].close()
    }
}

internal actual fun tryPlatformSvgFilter(
    graph: PlatformSvgFilterGraph,
    source: Bitmap,
    budget: SvgFilterBudget,
): Bitmap? {
    if (graph.width != source.width || graph.height != source.height) return null
    val owned = ArrayList<Managed>()
    return try {
        val filter = buildSvgImageFilter(graph, owned) ?: return null
        budget.charge(graph.estimatedWork)
        applySkiaImageFilter(source, filter).also { platformSvgFilterExecutions++ }
    } finally {
        for (i in owned.lastIndex downTo 0) owned[i].close()
    }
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
    if (!canvas.isHardwareAccelerated || functions.isEmpty()) return false
    val matrix = Matrix().also(canvas::getMatrix)
    val axes = floatArrayOf(1f, 0f, 0f, 1f)
    matrix.mapVectors(axes)
    val scaleX = hypot(axes[0], axes[1])
    val scaleY = hypot(axes[2], axes[3])
    if (!scaleX.isFinite() || !scaleY.isFinite() || scaleX <= 0f || scaleY <= 0f) return false
    for (function in functions) {
        val sigma = when (function) {
            is CssFilter.Blur -> function.sigma
            is CssFilter.Shadow -> function.sigma
            is CssFilter.Adjustment -> 0f
        }
        if (sigma * scaleX > MAX_PLATFORM_BLUR_SIGMA || sigma * scaleY > MAX_PLATFORM_BLUR_SIGMA) return false
    }
    val deviceBounds = RectF(region).apply(matrix::mapRect)
    val width = (ceil(deviceBounds.right).toLong() - floor(deviceBounds.left).toLong()).coerceAtLeast(1L)
    val height = (ceil(deviceBounds.bottom).toLong() - floor(deviceBounds.top).toLong()).coerceAtLeast(1L)
    val area = width * height
    if (area > MAX_FILTER_PIXELS) return false
    val owned = ArrayList<Managed>()
    return try {
        // SkCanvas saveLayer evaluates ImageFilter parameters in local user space on the GPU.
        val filter = buildCssImageFilter(functions, 1f, 1f, crop = null, owned) ?: return false
        budget.charge(area * functions.size.toLong())
        drawOnSkiaLayer(canvas, region, filter, alpha, blend, drawSource)
        true
    } finally {
        for (i in owned.lastIndex downTo 0) owned[i].close()
    }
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
    if (!canvas.isHardwareAccelerated || scaleX <= 0f || scaleY <= 0f) return false
    // Direct GPU saveLayer applies filters in user space without cropping subregions to device-origin rects.
    val fullSurface = Rect(0, 0, graph.width, graph.height)
    if (graph.ops.any { it.region != fullSurface }) return false
    val owned = ArrayList<Managed>()
    return try {
        val filter = buildSvgImageFilter(
            graph = graph,
            owned = owned,
            useCropRects = false,
            coordOffsetX = region.left,
            coordOffsetY = region.top,
            coordScaleX = scaleX,
            coordScaleY = scaleY,
        ) ?: return false
        budget.charge(graph.estimatedWork)
        drawOnSkiaLayer(canvas, region, filter, alpha, blend, drawSource)
        platformSvgFilterExecutions++
        true
    } finally {
        for (i in owned.lastIndex downTo 0) owned[i].close()
    }
}

private fun drawOnSkiaLayer(
    canvas: Canvas,
    region: RectF,
    filter: ImageFilter,
    alpha: Float,
    blend: BlendMode?,
    drawSource: (Canvas, Matrix?) -> Unit,
) {
    val clipSave = canvas.save()
    try {
        // Strictly enforce the declared filter region clip (saveLayer bounds alone are advisory in Skia).
        canvas.clipRect(region)
        SkPaint().use { paint ->
            paint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
            paint.blendMode = blend?.skiaBlendMode() ?: SkBlendMode.SRC_OVER
            paint.imageFilter = filter
            val layerSave = canvas.native.saveLayer(region.native, paint)
            try {
                drawSource(canvas, null)
            } finally {
                canvas.native.restoreToCount(layerSave)
            }
        }
    } finally {
        canvas.restoreToCount(clipSave)
    }
}

private fun applySkiaImageFilter(source: Bitmap, filter: ImageFilter): Bitmap {
    val result = source.createCompatibleBitmap()
    var complete = false
    try {
        Image.makeFromBitmap(source.native).use { image ->
            SkPaint().use { paint ->
                paint.imageFilter = filter
                val target = result.newCanvas()
                target.drawImage(image, 0f, 0f, paint)
            }
        }
        complete = true
        return result
    } finally {
        if (!complete) result.recycle()
    }
}

private fun makeLutShader(pixels: IntArray, width: Int, height: Int, owned: MutableList<Managed>): SkShader {
    val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE, ColorSpace.sRGB)
    val bytes = ByteArray(width * height * 4)
    var dst = 0
    for (argb in pixels) {
        bytes[dst++] = (argb and 0xff).toByte()
        bytes[dst++] = ((argb ushr 8) and 0xff).toByte()
        bytes[dst++] = ((argb ushr 16) and 0xff).toByte()
        bytes[dst++] = 0xff.toByte()
    }
    val image = Image.makeRaster(info, bytes, info.minRowBytes).also(owned::add)
    return image.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.DEFAULT).also(owned::add)
}

private fun buildCssImageFilter(
    functions: List<CssFilter.Function>,
    unitX: Float,
    unitY: Float,
    crop: IRect?,
    owned: MutableList<Managed>,
): ImageFilter? {
    var current: ImageFilter? = null
    for (function in functions) {
        current = when (function) {
            is CssFilter.Blur -> {
                val sx = function.sigma * unitX
                val sy = function.sigma * unitY
                if (sx > MAX_PLATFORM_BLUR_SIGMA || sy > MAX_PLATFORM_BLUR_SIGMA) return null
                if (sx <= 0f && sy <= 0f) current
                else ImageFilter.makeBlur(sx, sy, FilterTileMode.DECAL, current, crop).also(owned::add)
            }
            is CssFilter.Shadow -> {
                val dx = function.dx * unitX
                val dy = function.dy * unitY
                val sx = function.sigma * unitX
                val sy = function.sigma * unitY
                if (sx > MAX_PLATFORM_BLUR_SIGMA || sy > MAX_PLATFORM_BLUR_SIGMA) return null
                ImageFilter.makeDropShadow(dx, dy, sx, sy, function.color, current, crop).also(owned::add)
            }
            is CssFilter.Adjustment -> {
                val matrix = ColorMatrix(cssFilterMatrix20(function))
                val cf = ColorFilter.makeMatrix(matrix).also(owned::add)
                ImageFilter.makeColorFilter(cf, current, crop).also(owned::add)
            }
        }
    }
    return current
}

private fun buildSvgImageFilter(
    graph: PlatformSvgFilterGraph,
    owned: MutableList<Managed>,
    useCropRects: Boolean = true,
    coordOffsetX: Float = 0f,
    coordOffsetY: Float = 0f,
    coordScaleX: Float = 1f,
    coordScaleY: Float = 1f,
): ImageFilter? {
    val invScaleX = 1f / coordScaleX
    val invScaleY = 1f / coordScaleY
    val fullSurface = Rect(0, 0, graph.width, graph.height)
    var sourceAlphaFilter: ImageFilter? = null
    val results = arrayOfNulls<ImageFilter>(graph.ops.size)

    fun inputFilter(ref: Int): ImageFilter? = when (ref) {
        PLATFORM_FILTER_SOURCE_GRAPHIC -> null
        PLATFORM_FILTER_SOURCE_ALPHA -> sourceAlphaFilter ?: run {
            val cf = ColorFilter.makeMatrix(sourceAlphaColorMatrix).also(owned::add)
            ImageFilter.makeColorFilter(cf, null, null).also(owned::add).also { sourceAlphaFilter = it }
        }
        else -> results[ref]
    }

    fun cropFor(rect: Rect): IRect? = if (!useCropRects) null else IRect.makeLTRB(rect.left, rect.top, rect.right, rect.bottom)

    fun applyCrop(filter: ImageFilter, rect: Rect): ImageFilter {
        if (!useCropRects || rect == fullSurface) return filter
        return ImageFilter.makeOffset(0f, 0f, filter, cropFor(rect)).also(owned::add)
    }

    fun wrapSrgbToLinear(input: ImageFilter?): ImageFilter? {
        val effect = srgbToLinearEffect ?: return null
        val builder = RuntimeShaderBuilder(effect).also(owned::add)
        return ImageFilter.makeRuntimeShader(builder, "src", input).also(owned::add)
    }

    fun wrapLinearToSrgb(input: ImageFilter, rect: Rect): ImageFilter? {
        val effect = linearToSrgbEffect ?: return null
        val builder = RuntimeShaderBuilder(effect).also(owned::add)
        val out = ImageFilter.makeRuntimeShader(builder, "src", input).also(owned::add)
        return applyCrop(out, rect)
    }

    fun buildLinearComposite(first: ImageFilter?, second: ImageFilter?, modeIndex: Float, rect: Rect): ImageFilter? {
        val effect = linearCompositeEffect ?: return null
        val builder = RuntimeShaderBuilder(effect).also(owned::add)
        builder.uniform("mode", modeIndex)
        val out = ImageFilter.makeRuntimeShader(
            builder,
            arrayOf("first", "second"),
            arrayOf(first, second),
        ).also(owned::add)
        return applyCrop(out, rect)
    }

    for ((index, op) in graph.ops.withIndex()) {
        val crop = cropFor(op.region)
        val built: ImageFilter = when (op) {
            is PlatformFilterOp.Flood -> {
                val shader = SkShader.makeColor(op.colorArgb).also(owned::add)
                ImageFilter.makeShader(shader, dither = false, crop = crop).also(owned::add)
            }
            is PlatformFilterOp.Offset -> {
                ImageFilter.makeOffset(op.dx * invScaleX, op.dy * invScaleY, inputFilter(op.input), crop).also(owned::add)
            }
            is PlatformFilterOp.GaussianBlur -> {
                if (op.edgeMode == PlatformFilterEdgeMode.WRAP) return null
                val tile = if (op.edgeMode == PlatformFilterEdgeMode.DUPLICATE) FilterTileMode.CLAMP else FilterTileMode.DECAL
                val sx = op.sigmaX * invScaleX
                val sy = op.sigmaY * invScaleY
                if (sx <= 0f && sy <= 0f) {
                    ImageFilter.makeOffset(0f, 0f, inputFilter(op.input), crop).also(owned::add)
                } else if (op.srgb) {
                    ImageFilter.makeBlur(sx, sy, tile, inputFilter(op.input), crop).also(owned::add)
                } else {
                    val linIn = wrapSrgbToLinear(inputFilter(op.input)) ?: return null
                    val blurred = ImageFilter.makeBlur(sx, sy, tile, linIn, crop).also(owned::add)
                    wrapLinearToSrgb(blurred, op.region) ?: return null
                }
            }
            is PlatformFilterOp.DropShadow -> {
                val dx = op.dx * invScaleX
                val dy = op.dy * invScaleY
                val sx = op.sigmaX * invScaleX
                val sy = op.sigmaY * invScaleY
                if (op.srgb) {
                    ImageFilter.makeDropShadow(dx, dy, sx, sy, op.colorArgb, inputFilter(op.input), crop).also(owned::add)
                } else {
                    val effect = linearDropShadowEffect ?: return null
                    val src = inputFilter(op.input)
                    // Alpha is linear: blur and offset the alpha mask directly, then composite in 32-bit float linearRGB.
                    val alphaCf = ColorFilter.makeMatrix(sourceAlphaColorMatrix).also(owned::add)
                    var shadowMask: ImageFilter = ImageFilter.makeColorFilter(alphaCf, src, null).also(owned::add)
                    if (sx > 0f || sy > 0f) {
                        shadowMask = ImageFilter.makeBlur(sx, sy, FilterTileMode.DECAL, shadowMask, null).also(owned::add)
                    }
                    if (dx != 0f || dy != 0f) {
                        shadowMask = ImageFilter.makeOffset(dx, dy, shadowMask, null).also(owned::add)
                    }
                    val fa = Color.alpha(op.colorArgb) / 255.0
                    val fr = svgSrgbToLinearChannel(Color.red(op.colorArgb) / 255.0) * fa
                    val fg = svgSrgbToLinearChannel(Color.green(op.colorArgb) / 255.0) * fa
                    val fb = svgSrgbToLinearChannel(Color.blue(op.colorArgb) / 255.0) * fa
                    val builder = RuntimeShaderBuilder(effect).also(owned::add)
                    builder.uniform("floodLinear", fr.toFloat(), fg.toFloat(), fb.toFloat(), fa.toFloat())
                    val out = ImageFilter.makeRuntimeShader(
                        builder,
                        arrayOf("src", "shadowMask"),
                        arrayOf(src, shadowMask),
                    ).also(owned::add)
                    applyCrop(out, op.region)
                }
            }
            is PlatformFilterOp.ColorMatrix -> {
                if (op.srgb) {
                    val cf = ColorFilter.makeMatrix(ColorMatrix(op.matrix)).also(owned::add)
                    ImageFilter.makeColorFilter(cf, inputFilter(op.input), crop).also(owned::add)
                } else {
                    val effect = linearColorMatrixEffect ?: return null
                    val builder = RuntimeShaderBuilder(effect).also(owned::add)
                    val m = op.matrix
                    builder.uniform("row0", m[0], m[1], m[2], m[3])
                    builder.uniform("row1", m[5], m[6], m[7], m[8])
                    builder.uniform("row2", m[10], m[11], m[12], m[13])
                    builder.uniform("row3", m[15], m[16], m[17], m[18])
                    builder.uniform("bias", m[4], m[9], m[14], m[19])
                    val out = ImageFilter.makeRuntimeShader(builder, "src", inputFilter(op.input)).also(owned::add)
                    applyCrop(out, op.region)
                }
            }
            is PlatformFilterOp.ComponentTransfer -> {
                if (op.red == null && op.green == null && op.blue == null && op.alpha == null) {
                    ImageFilter.makeOffset(0f, 0f, inputFilter(op.input), crop).also(owned::add)
                } else if (op.srgb) {
                    val cf = ColorFilter.makeTableARGB(op.alpha, op.red, op.green, op.blue).also(owned::add)
                    ImageFilter.makeColorFilter(cf, inputFilter(op.input), crop).also(owned::add)
                } else {
                    val effect = componentTransferLutEffect ?: return null
                    val lutPixels = buildComponentTransferLutPixels(op.redFunc, op.greenFunc, op.blueFunc, op.alphaFunc)
                    val lutShader = makeLutShader(lutPixels, PLATFORM_TRANSFER_LUT_SIZE, 4, owned)
                    val builder = RuntimeShaderBuilder(effect).also(owned::add)
                    builder.child("lut", lutShader)
                    builder.uniform("linearSpace", 1f)
                    builder.uniform("lutMax", (PLATFORM_TRANSFER_LUT_SIZE - 1).toFloat())
                    val out = ImageFilter.makeRuntimeShader(builder, "src", inputFilter(op.input)).also(owned::add)
                    applyCrop(out, op.region)
                }
            }
            is PlatformFilterOp.Blend -> {
                if (op.srgb) {
                    ImageFilter.makeBlend(op.mode.skiaBlendMode(), inputFilter(op.second), inputFilter(op.first), crop).also(owned::add)
                } else if (op.mode == BlendMode.SRC_OVER) {
                    buildLinearComposite(inputFilter(op.first), inputFilter(op.second), 0f, op.region) ?: return null
                } else {
                    val linFirst = wrapSrgbToLinear(inputFilter(op.first)) ?: return null
                    val linSecond = wrapSrgbToLinear(inputFilter(op.second)) ?: return null
                    val blended = ImageFilter.makeBlend(op.mode.skiaBlendMode(), linSecond, linFirst, crop).also(owned::add)
                    wrapLinearToSrgb(blended, op.region) ?: return null
                }
            }
            is PlatformFilterOp.Composite -> {
                if (op.operator == "arithmetic") {
                    if (op.srgb) {
                        ImageFilter.makeArithmetic(
                            op.k1, op.k2, op.k3, op.k4, false,
                            inputFilter(op.second), inputFilter(op.first), crop,
                        ).also(owned::add)
                    } else {
                        val effect = linearArithmeticEffect ?: return null
                        val builder = RuntimeShaderBuilder(effect).also(owned::add)
                        builder.uniform("k", op.k1, op.k2, op.k3, op.k4)
                        val out = ImageFilter.makeRuntimeShader(
                            builder,
                            arrayOf("first", "second"),
                            arrayOf(inputFilter(op.first), inputFilter(op.second)),
                        ).also(owned::add)
                        applyCrop(out, op.region)
                    }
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
                            "over" -> SkBlendMode.SRC_OVER
                            "in" -> SkBlendMode.SRC_IN
                            "out" -> SkBlendMode.SRC_OUT
                            "atop" -> SkBlendMode.SRC_ATOP
                            "xor" -> SkBlendMode.XOR
                            "lighter" -> SkBlendMode.PLUS
                            else -> return null
                        }
                        ImageFilter.makeBlend(mode, inputFilter(op.second), inputFilter(op.first), crop).also(owned::add)
                    } else {
                        buildLinearComposite(inputFilter(op.first), inputFilter(op.second), linearMode, op.region) ?: return null
                    }
                }
            }
            is PlatformFilterOp.Merge -> {
                if (op.srgb) {
                    val filters = Array(op.inputs.size) { i -> inputFilter(op.inputs[i]) }
                    ImageFilter.makeMerge(filters, crop).also(owned::add)
                } else if (op.inputs.size == 1) {
                    ImageFilter.makeOffset(0f, 0f, inputFilter(op.inputs[0]), crop).also(owned::add)
                } else {
                    var acc = inputFilter(op.inputs[0])
                    for (i in 1 until op.inputs.size) {
                        acc = buildLinearComposite(inputFilter(op.inputs[i]), acc, 0f, op.region) ?: return null
                    }
                    acc ?: return null
                }
            }
            is PlatformFilterOp.Morphology -> {
                // Min/max is monotonic across sRGB transfer curves, so sRGB and linearRGB are identical.
                val rx = op.radiusX * invScaleX
                val ry = op.radiusY * invScaleY
                if (rx <= 0f && ry <= 0f) {
                    ImageFilter.makeOffset(0f, 0f, inputFilter(op.input), crop).also(owned::add)
                } else if (op.dilate) {
                    ImageFilter.makeDilate(rx, ry, inputFilter(op.input), crop).also(owned::add)
                } else {
                    ImageFilter.makeErode(rx, ry, inputFilter(op.input), crop).also(owned::add)
                }
            }
            is PlatformFilterOp.Turbulence -> {
                val effect = turbulenceEffect ?: return null
                val lutPixels = buildSvgNoiseLutPixels(op.seed)
                val lutShader = makeLutShader(lutPixels, 256, 9, owned)
                val builder = RuntimeShaderBuilder(effect).also(owned::add)
                builder.child("lut", lutShader)
                builder.uniform("coordOffset", coordOffsetX, coordOffsetY)
                builder.uniform("coordScale", coordScaleX, coordScaleY)
                builder.uniform("noiseScale", op.scaleX, op.scaleY)
                builder.uniform("origin", op.originX, op.originY)
                builder.uniform("period", op.periodX.toFloat(), op.periodY.toFloat())
                builder.uniform("wrap", op.wrapX.toFloat(), op.wrapY.toFloat())
                builder.uniform(
                    "flags",
                    op.octaves.toFloat(),
                    if (op.fractal) 1f else 0f,
                    if (op.srgb) 0f else 1f,
                    0f,
                )
                val shader = builder.makeShader().also(owned::add)
                ImageFilter.makeShader(shader, dither = false, crop = crop).also(owned::add)
            }
            is PlatformFilterOp.DisplacementMap -> {
                val effect = displacementMapEffect ?: return null
                val builder = RuntimeShaderBuilder(effect).also(owned::add)
                builder.uniform("dispScale", op.scaleX * invScaleX, op.scaleY * invScaleY)
                builder.uniform(
                    "flags",
                    op.xChannel.toFloat(),
                    op.yChannel.toFloat(),
                    if (op.srgb) 0f else 1f,
                    0f,
                )
                val out = ImageFilter.makeRuntimeShader(
                    builder,
                    arrayOf("src", "map"),
                    arrayOf(inputFilter(op.input), inputFilter(op.map)),
                ).also(owned::add)
                applyCrop(out, op.region)
            }
            is PlatformFilterOp.ConvolveMatrix -> {
                val effect = convolveMatrixEffect ?: return null
                val builder = RuntimeShaderBuilder(effect).also(owned::add)
                val bLeft = coordOffsetX + op.inputBounds.left * invScaleX
                val bTop = coordOffsetY + op.inputBounds.top * invScaleY
                val bRight = coordOffsetX + op.inputBounds.right * invScaleX
                val bBottom = coordOffsetY + op.inputBounds.bottom * invScaleY
                val edgeIdx = when (op.edgeMode) {
                    PlatformFilterEdgeMode.NONE -> 0f
                    PlatformFilterEdgeMode.DUPLICATE -> 1f
                    PlatformFilterEdgeMode.WRAP -> 2f
                }
                val w = op.weights
                builder.uniform("bounds", bLeft, bTop, bRight, bBottom)
                builder.uniform("params", op.orderX.toFloat(), op.orderY.toFloat(), op.targetX.toFloat(), op.targetY.toFloat())
                builder.uniform("stepAndEdge", op.dx * invScaleX, op.dy * invScaleY, edgeIdx, op.bias)
                builder.uniform("flags", if (op.preserveAlpha) 1f else 0f, if (op.srgb) 0f else 1f, invScaleX, invScaleY)
                builder.uniform("row0", w[0], w[1], w[2], w[3])
                builder.uniform("row1", w[5], w[6], w[7], w[8])
                builder.uniform("row2", w[10], w[11], w[12], w[13])
                builder.uniform("row3", w[15], w[16], w[17], w[18])
                builder.uniform("row4", w[20], w[21], w[22], w[23])
                builder.uniform("col4", w[4], w[9], w[14], w[19])
                builder.uniform("w44", w[24])
                val out = ImageFilter.makeRuntimeShader(builder, "src", inputFilter(op.input)).also(owned::add)
                applyCrop(out, op.region)
            }
            is PlatformFilterOp.Lighting -> {
                val effect = lightingEffect ?: return null
                val builder = RuntimeShaderBuilder(effect).also(owned::add)
                builder.uniform(
                    "boundsPx",
                    op.inputBounds.left.toFloat(),
                    op.inputBounds.top.toFloat(),
                    op.inputBounds.right.toFloat(),
                    op.inputBounds.bottom.toFloat(),
                )
                builder.uniform("coordOffset", coordOffsetX, coordOffsetY)
                builder.uniform("coordScale", coordScaleX, coordScaleY)
                builder.uniform("invCoordScale", invScaleX, invScaleY)
                builder.uniform(
                    "modeParams",
                    if (op.specular) 1f else 0f,
                    op.lightType.toFloat(),
                    if (op.srgb) 0f else 1f,
                    op.surfaceScale,
                )
                builder.uniform("lightParams", op.intensity, op.exponent, op.spotCutoff, op.spotExponent)
                builder.uniform("lightColor", op.lightColorR, op.lightColorG, op.lightColorB, 1f)
                builder.uniform("stepAndSurf", op.dx, op.dy, op.surfaceScaleX, op.surfaceScaleY)
                builder.uniform("originAndUnused", op.originX, op.originY, 0f, 0f)
                builder.uniform("lightPos", op.lightX, op.lightY, op.lightZ, 0f)
                builder.uniform("spotAxis", op.axisX, op.axisY, op.axisZ, 0f)
                val out = ImageFilter.makeRuntimeShader(builder, "src", inputFilter(op.input)).also(owned::add)
                applyCrop(out, op.region)
            }
            is PlatformFilterOp.Tile -> {
                val effect = tileEffect ?: return null
                val builder = RuntimeShaderBuilder(effect).also(owned::add)
                val tx = coordOffsetX + op.tileRect.left * invScaleX
                val ty = coordOffsetY + op.tileRect.top * invScaleY
                val tw = (op.tileRect.right - op.tileRect.left) * invScaleX
                val th = (op.tileRect.bottom - op.tileRect.top) * invScaleY
                builder.uniform("tileRect", tx, ty, tw, th)
                val out = ImageFilter.makeRuntimeShader(builder, "src", inputFilter(op.input)).also(owned::add)
                applyCrop(out, op.region)
            }
        }
        results[index] = built
    }
    return results[graph.outputIndex]
}

private fun BlendMode.skiaBlendMode(): SkBlendMode = SkBlendMode.valueOf(name)
