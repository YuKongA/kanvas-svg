package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Bitmap
import io.github.yukonga.kanvassvg.graphics.BlendMode
import io.github.yukonga.kanvassvg.graphics.Canvas
import io.github.yukonga.kanvassvg.graphics.Matrix
import io.github.yukonga.kanvassvg.graphics.Rect
import io.github.yukonga.kanvassvg.graphics.RectF
import org.jetbrains.skia.BlendMode as SkBlendMode
import org.jetbrains.skia.ColorFilter
import org.jetbrains.skia.ColorMatrix
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.IRect
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.Paint as SkPaint
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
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

// Exact 32-bit float linearRGB feColorMatrix executed in SkSL (GPU on Compose Canvas, SIMD on raster).
private val linearColorMatrixEffect: RuntimeEffect? by lazy {
    try {
        RuntimeEffect.makeForShader(
            """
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
            """.trimIndent(),
        )
    } catch (_: RuntimeException) {
        null
    }
}

// Exact 32-bit float linearRGB feComposite operator="arithmetic" in SkSL.
private val linearArithmeticEffect: RuntimeEffect? by lazy {
    try {
        RuntimeEffect.makeForShader(
            """
            uniform shader first;
            uniform shader second;
            uniform float4 k;

            float srgbToLinear(float c) {
                return c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4);
            }
            float linearToSrgb(float c) {
                return c <= 0.0031308 ? c * 12.92 : 1.055 * pow(c, 1.0 / 2.4) - 0.055;
            }
            float4 toLinearPremul(float4 p) {
                float a = clamp(p.a, 0.0, 1.0);
                if (a <= 0.0) return float4(0.0);
                float3 s = clamp(p.rgb / a, 0.0, 1.0);
                return float4(srgbToLinear(s.r) * a, srgbToLinear(s.g) * a, srgbToLinear(s.b) * a, a);
            }
            half4 main(float2 coord) {
                float4 p = toLinearPremul(float4(first.eval(coord)));
                float4 q = toLinearPremul(float4(second.eval(coord)));
                float4 r = clamp(k.x * p * q + k.y * p + k.z * q + float4(k.w), 0.0, 1.0);
                float a = r.a;
                if (a <= 0.0) return half4(0.0);
                float3 lin = clamp(r.rgb / a, 0.0, 1.0);
                float3 srgb = float3(linearToSrgb(lin.r), linearToSrgb(lin.g), linearToSrgb(lin.b));
                return half4(srgb * a, a);
            }
            """.trimIndent(),
        )
    } catch (_: RuntimeException) {
        null
    }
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
        applySkiaImageFilter(source, filter)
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
            invScaleX = 1f / scaleX,
            invScaleY = 1f / scaleY,
        ) ?: return false
        budget.charge(graph.estimatedWork)
        drawOnSkiaLayer(canvas, region, filter, alpha, blend, drawSource)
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
    invScaleX: Float = 1f,
    invScaleY: Float = 1f,
): ImageFilter? {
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
                // Use Skia exact Gaussian blur for sRGB (none/duplicate); fall back for linearRGB or wrap.
                if (!op.srgb || op.edgeMode == PlatformFilterEdgeMode.WRAP) return null
                val tile = if (op.edgeMode == PlatformFilterEdgeMode.DUPLICATE) FilterTileMode.CLAMP else FilterTileMode.DECAL
                val sx = op.sigmaX * invScaleX
                val sy = op.sigmaY * invScaleY
                if (sx <= 0f && sy <= 0f) {
                    ImageFilter.makeOffset(0f, 0f, inputFilter(op.input), crop).also(owned::add)
                } else {
                    ImageFilter.makeBlur(sx, sy, tile, inputFilter(op.input), crop).also(owned::add)
                }
            }
            is PlatformFilterOp.DropShadow -> {
                if (!op.srgb) return null
                ImageFilter.makeDropShadow(
                    op.dx * invScaleX, op.dy * invScaleY, op.sigmaX * invScaleX, op.sigmaY * invScaleY,
                    op.colorArgb, inputFilter(op.input), crop,
                ).also(owned::add)
            }
            is PlatformFilterOp.ColorMatrix -> {
                if (op.srgb) {
                    val cf = ColorFilter.makeMatrix(ColorMatrix(op.matrix)).also(owned::add)
                    ImageFilter.makeColorFilter(cf, inputFilter(op.input), crop).also(owned::add)
                } else {
                    val effect = linearColorMatrixEffect ?: return null
                    if (useCropRects && (op.region.left != 0 || op.region.top != 0 || op.region.right != graph.width || op.region.bottom != graph.height)) {
                        return null
                    }
                    val builder = RuntimeShaderBuilder(effect).also(owned::add)
                    val m = op.matrix
                    builder.uniform("row0", m[0], m[1], m[2], m[3])
                    builder.uniform("row1", m[5], m[6], m[7], m[8])
                    builder.uniform("row2", m[10], m[11], m[12], m[13])
                    builder.uniform("row3", m[15], m[16], m[17], m[18])
                    builder.uniform("bias", m[4], m[9], m[14], m[19])
                    ImageFilter.makeRuntimeShader(builder, "input", inputFilter(op.input)).also(owned::add)
                }
            }
            is PlatformFilterOp.ComponentTransfer -> {
                if (!op.srgb) return null
                if (op.red == null && op.green == null && op.blue == null && op.alpha == null) {
                    ImageFilter.makeOffset(0f, 0f, inputFilter(op.input), crop).also(owned::add)
                } else {
                    val cf = ColorFilter.makeTableARGB(op.alpha, op.red, op.green, op.blue).also(owned::add)
                    ImageFilter.makeColorFilter(cf, inputFilter(op.input), crop).also(owned::add)
                }
            }
            is PlatformFilterOp.Blend -> {
                if (!op.srgb) return null
                ImageFilter.makeBlend(op.mode.skiaBlendMode(), inputFilter(op.second), inputFilter(op.first), crop).also(owned::add)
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
                        if (useCropRects && (op.region.left != 0 || op.region.top != 0 || op.region.right != graph.width || op.region.bottom != graph.height)) {
                            return null
                        }
                        val builder = RuntimeShaderBuilder(effect).also(owned::add)
                        builder.uniform("k", op.k1, op.k2, op.k3, op.k4)
                        ImageFilter.makeRuntimeShader(
                            builder,
                            arrayOf("first", "second"),
                            arrayOf(inputFilter(op.first), inputFilter(op.second)),
                        ).also(owned::add)
                    }
                } else {
                    if (!op.srgb) return null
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
                }
            }
            is PlatformFilterOp.Merge -> {
                if (!op.srgb) return null
                val filters = Array(op.inputs.size) { i -> inputFilter(op.inputs[i]) }
                ImageFilter.makeMerge(filters, crop).also(owned::add)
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
        }
        results[index] = built
    }
    return results[graph.outputIndex]
}

private fun BlendMode.skiaBlendMode(): SkBlendMode = SkBlendMode.valueOf(name)
