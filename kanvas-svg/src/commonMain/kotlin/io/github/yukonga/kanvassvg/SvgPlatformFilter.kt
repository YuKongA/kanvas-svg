package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Bitmap
import io.github.yukonga.kanvassvg.graphics.BlendMode
import io.github.yukonga.kanvassvg.graphics.Canvas
import io.github.yukonga.kanvassvg.graphics.Color
import io.github.yukonga.kanvassvg.graphics.Matrix
import io.github.yukonga.kanvassvg.graphics.Rect
import io.github.yukonga.kanvassvg.graphics.RectF
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal const val PLATFORM_FILTER_SOURCE_GRAPHIC = -1
internal const val PLATFORM_FILTER_SOURCE_ALPHA = -2

internal const val PLATFORM_LIGHT_DISTANT = 0
internal const val PLATFORM_LIGHT_POINT = 1
internal const val PLATFORM_LIGHT_SPOT = 2

internal const val PLATFORM_CONVOLVE_MAX_ORDER = 5
internal const val PLATFORM_TRANSFER_LUT_SIZE = 512

internal enum class PlatformFilterEdgeMode { NONE, DUPLICATE, WRAP }

internal sealed interface PlatformTransferFunc {
    class Linear(val slope: Float, val intercept: Float) : PlatformTransferFunc
    class Gamma(val amplitude: Float, val exponent: Float, val offset: Float) : PlatformTransferFunc
    class Table(val values: FloatArray, val discrete: Boolean) : PlatformTransferFunc
}

internal sealed interface PlatformFilterOp {
    val region: Rect

    class Flood(
        override val region: Rect,
        val colorArgb: Int,
        val srgb: Boolean,
    ) : PlatformFilterOp

    class Offset(
        val input: Int,
        override val region: Rect,
        val dx: Float,
        val dy: Float,
    ) : PlatformFilterOp

    class GaussianBlur(
        val input: Int,
        override val region: Rect,
        val sigmaX: Float,
        val sigmaY: Float,
        val edgeMode: PlatformFilterEdgeMode,
        val srgb: Boolean,
    ) : PlatformFilterOp

    class DropShadow(
        val input: Int,
        override val region: Rect,
        val dx: Float,
        val dy: Float,
        val sigmaX: Float,
        val sigmaY: Float,
        val colorArgb: Int,
        val srgb: Boolean,
    ) : PlatformFilterOp

    class ColorMatrix(
        val input: Int,
        override val region: Rect,
        val matrix: FloatArray,
        val srgb: Boolean,
    ) : PlatformFilterOp

    class ComponentTransfer(
        val input: Int,
        override val region: Rect,
        val red: ByteArray?,
        val green: ByteArray?,
        val blue: ByteArray?,
        val alpha: ByteArray?,
        val redFunc: PlatformTransferFunc?,
        val greenFunc: PlatformTransferFunc?,
        val blueFunc: PlatformTransferFunc?,
        val alphaFunc: PlatformTransferFunc?,
        val srgb: Boolean,
    ) : PlatformFilterOp

    class Blend(
        val first: Int,
        val second: Int,
        override val region: Rect,
        val mode: BlendMode,
        val srgb: Boolean,
    ) : PlatformFilterOp

    class Composite(
        val first: Int,
        val second: Int,
        override val region: Rect,
        val operator: String,
        val k1: Float,
        val k2: Float,
        val k3: Float,
        val k4: Float,
        val srgb: Boolean,
    ) : PlatformFilterOp

    class Merge(
        val inputs: IntArray,
        override val region: Rect,
        val srgb: Boolean,
    ) : PlatformFilterOp

    class Morphology(
        val input: Int,
        override val region: Rect,
        val radiusX: Int,
        val radiusY: Int,
        val dilate: Boolean,
        val srgb: Boolean,
    ) : PlatformFilterOp

    class Turbulence(
        override val region: Rect,
        val scaleX: Float,
        val scaleY: Float,
        val originX: Float,
        val originY: Float,
        val periodX: Int,
        val periodY: Int,
        val wrapX: Int,
        val wrapY: Int,
        val octaves: Int,
        val fractal: Boolean,
        val seed: Long,
        val srgb: Boolean,
    ) : PlatformFilterOp

    class DisplacementMap(
        val input: Int,
        val map: Int,
        override val region: Rect,
        val scaleX: Float,
        val scaleY: Float,
        val xChannel: Int,
        val yChannel: Int,
        val srgb: Boolean,
    ) : PlatformFilterOp

    class ConvolveMatrix(
        val input: Int,
        override val region: Rect,
        val inputBounds: Rect,
        val orderX: Int,
        val orderY: Int,
        val weights: FloatArray,
        val targetX: Int,
        val targetY: Int,
        val bias: Float,
        val dx: Float,
        val dy: Float,
        val edgeMode: PlatformFilterEdgeMode,
        val preserveAlpha: Boolean,
        val srgb: Boolean,
    ) : PlatformFilterOp

    class Lighting(
        val input: Int,
        override val region: Rect,
        val inputBounds: Rect,
        val specular: Boolean,
        val lightType: Int,
        val intensity: Float,
        val exponent: Float,
        val surfaceScale: Float,
        val lightColorR: Float,
        val lightColorG: Float,
        val lightColorB: Float,
        val dx: Float,
        val dy: Float,
        val surfaceScaleX: Float,
        val surfaceScaleY: Float,
        val originX: Float,
        val originY: Float,
        val lightX: Float,
        val lightY: Float,
        val lightZ: Float,
        val axisX: Float,
        val axisY: Float,
        val axisZ: Float,
        val spotCutoff: Float,
        val spotExponent: Float,
        val srgb: Boolean,
    ) : PlatformFilterOp

    class Tile(
        val input: Int,
        val tileRect: Rect,
        override val region: Rect,
    ) : PlatformFilterOp
}

internal class PlatformSvgFilterGraph(
    val width: Int,
    val height: Int,
    val ops: List<PlatformFilterOp>,
    val outputIndex: Int,
    val estimatedWork: Long,
)

internal fun cssFilterMatrix20(function: CssFilter.Adjustment): FloatArray {
    val d = cssAdjustmentMatrixDouble(function)
    return FloatArray(20) { d[it].toFloat() }
}

/**
 * Evaluates a [PlatformTransferFunc] at `c` in `[0, 1]` and packs a 512×4 opaque ARGB LUT bitmap
 * (rows 0..3 = R, G, B, A; 16-bit quantized value in `(R=hi, G=lo)`, `A=255`).
 */
internal fun buildComponentTransferLutPixels(
    red: PlatformTransferFunc?,
    green: PlatformTransferFunc?,
    blue: PlatformTransferFunc?,
    alpha: PlatformTransferFunc?,
): IntArray {
    val size = PLATFORM_TRANSFER_LUT_SIZE
    val pixels = IntArray(size * 4)
    val funcs = arrayOf(red, green, blue, alpha)
    for (ch in 0 until 4) {
        val fn = funcs[ch]
        val row = ch * size
        for (i in 0 until size) {
            val c = i.toDouble() / (size - 1)
            val v = evaluateTransferFunc(fn, c).coerceIn(0.0, 1.0)
            val q = (v * 65535.0).roundToInt()
            pixels[row + i] = 0xff000000.toInt() or ((q ushr 8) shl 16) or ((q and 0xff) shl 8)
        }
    }
    return pixels
}

private fun evaluateTransferFunc(func: PlatformTransferFunc?, c: Double): Double = when (func) {
    null -> c
    is PlatformTransferFunc.Linear -> func.slope.toDouble() * c + func.intercept.toDouble()
    is PlatformTransferFunc.Gamma -> if (func.amplitude == 0f) func.offset.toDouble()
    else func.amplitude.toDouble() * c.pow(func.exponent.toDouble()) + func.offset.toDouble()
    is PlatformTransferFunc.Table -> {
        val values = func.values
        if (func.discrete) {
            values[(c * values.size).toInt().coerceAtMost(values.lastIndex)].toDouble()
        } else {
            val pos = c * values.lastIndex
            val idx = pos.toInt().coerceAtMost(values.lastIndex - 1)
            values[idx] + (values[idx + 1].toDouble() - values[idx]) * (pos - idx)
        }
    }
}

internal fun compilePlatformSvgFilter(
    filter: SvgNode,
    surfaceWidth: Int,
    surfaceHeight: Int,
    unitX: Double,
    unitY: Double,
    originX: Double,
    originY: Double,
    relativeWidth: Float,
    relativeHeight: Float,
    surfaceScaleX: Double = unitX,
    surfaceScaleY: Double = unitY,
    zScale: Double = 1.0,
    viewport: SvgViewport? = null,
    styleOf: (SvgNode) -> SvgStyle,
    colorFor: (SvgStyle, String) -> Int?,
): PlatformSvgFilterGraph? {
    if (surfaceWidth <= 0 || surfaceHeight <= 0) return null
    val surfaceArea = surfaceWidth.toLong() * surfaceHeight
    if (surfaceArea > MAX_FILTER_PIXELS) return null
    if (!unitX.isFinite() || !unitY.isFinite() || unitX < 0.0 || unitY < 0.0 || !originX.isFinite() || !originY.isFinite()) {
        return null
    }

    val surfaceRect = Rect(0, 0, surfaceWidth, surfaceHeight)
    val ops = ArrayList<PlatformFilterOp>()
    val names = HashMap<String, Int>()
    val opRegions = ArrayList<Rect>()
    var estimatedWork = surfaceArea

    fun resolveInput(raw: String?, implicit: Int): Int? = when (val name = raw?.trim()) {
        null, "" -> implicit
        "SourceGraphic" -> PLATFORM_FILTER_SOURCE_GRAPHIC
        "SourceAlpha" -> PLATFORM_FILTER_SOURCE_ALPHA
        "BackgroundImage", "BackgroundAlpha", "FillPaint", "StrokePaint" -> null
        else -> names[name] ?: implicit
    }

    fun inputRegion(ref: Int): Rect = if (ref < 0) surfaceRect else opRegions[ref]

    fun unionRect(a: Rect, b: Rect): Rect = when {
        a.right <= a.left || a.bottom <= a.top -> b
        b.right <= b.left || b.bottom <= b.top -> a
        else -> Rect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))
    }

    fun primitiveRegion(node: SvgNode, base: Rect, style: SvgStyle): Rect {
        val x = node["x"]
        val y = node["y"]
        val width = node["width"]
        val height = node["height"]
        if (x == null && y == null && width == null && height == null) return base
        val fontSize = svgLength(style["font-size"], 16f, 16f)
        val left = if (x == null) base.left.toDouble() else originX + svgLength(x, relativeWidth, fontSize = fontSize, viewport = viewport) * unitX
        val top = if (y == null) base.top.toDouble() else originY + svgLength(y, relativeHeight, fontSize = fontSize, viewport = viewport) * unitY
        val w = if (width == null) (base.right - base.left).toDouble() else svgLength(width, relativeWidth, fontSize = fontSize, viewport = viewport) * unitX
        val h = if (height == null) (base.bottom - base.top).toDouble() else svgLength(height, relativeHeight, fontSize = fontSize, viewport = viewport) * unitY
        if (w <= 0.0 || h <= 0.0) return Rect(0, 0, 0, 0)
        return Rect(
            floor(left).toInt().coerceIn(0, surfaceWidth),
            floor(top).toInt().coerceIn(0, surfaceHeight),
            ceil(left + w).toInt().coerceIn(0, surfaceWidth),
            ceil(top + h).toInt().coerceIn(0, surfaceHeight),
        )
    }

    var implicitInput = PLATFORM_FILTER_SOURCE_GRAPHIC
    for (node in filter.children) {
        if (!isFilterPrimitiveName(node.name)) continue
        if (ops.size >= MAX_FILTER_STEPS) return null
        val style = styleOf(node)
        val srgb = style["color-interpolation-filters"].equals("sRGB", ignoreCase = true)

        val op: PlatformFilterOp = when (node.name) {
            "feFlood" -> {
                val region = primitiveRegion(node, surfaceRect, style)
                val color = colorFor(style, "flood-color") ?: Color.BLACK
                val alpha = svgOpacityValue(style["flood-opacity"])
                val argb = Color.argb(
                    (Color.alpha(color) * alpha).roundToInt().coerceIn(0, 255),
                    Color.red(color), Color.green(color), Color.blue(color),
                )
                PlatformFilterOp.Flood(region, argb, srgb)
            }
            "feOffset" -> {
                val input = resolveInput(node["in"], implicitInput) ?: return null
                val region = primitiveRegion(node, inputRegion(input), style)
                val dx = (svgFilterNumber(node, "dx") * unitX).toFloat()
                val dy = (svgFilterNumber(node, "dy") * unitY).toFloat()
                if (!dx.isFinite() || !dy.isFinite()) return null
                PlatformFilterOp.Offset(input, region, dx, dy)
            }
            "feGaussianBlur" -> {
                val input = resolveInput(node["in"], implicitInput) ?: return null
                val inRegion = inputRegion(input)
                val region = primitiveRegion(node, inRegion, style)
                val (rawX, rawY) = try { svgFilterPair(node, "stdDeviation", 0.0) } catch (_: IllegalArgumentException) { return null }
                if (rawX < 0.0 || rawY < 0.0) return null
                val sx = (rawX * unitX).toFloat()
                val sy = (rawY * unitY).toFloat()
                if (!sx.isFinite() || !sy.isFinite() || sx > MAX_PLATFORM_BLUR_SIGMA || sy > MAX_PLATFORM_BLUR_SIGMA) return null
                val edge = when (node["edgeMode"]) {
                    null, "none" -> PlatformFilterEdgeMode.NONE
                    "duplicate" -> PlatformFilterEdgeMode.DUPLICATE
                    "wrap" -> PlatformFilterEdgeMode.WRAP
                    else -> return null
                }
                // Filter Effects 1 extends edgeMode="duplicate" from the input subregion, whereas
                // Skia/Android CLAMP tile modes clamp to the output crop rect.
                if (edge == PlatformFilterEdgeMode.DUPLICATE && inRegion != region) return null
                estimatedWork += surfaceArea * 4L
                PlatformFilterOp.GaussianBlur(input, region, sx, sy, edge, srgb)
            }
            "feDropShadow" -> {
                val input = resolveInput(node["in"], implicitInput) ?: return null
                val region = primitiveRegion(node, inputRegion(input), style)
                val dx = (try { svgFilterNumber(node, "dx", 2.0) } catch (_: IllegalArgumentException) { return null } * unitX).toFloat()
                val dy = (try { svgFilterNumber(node, "dy", 2.0) } catch (_: IllegalArgumentException) { return null } * unitY).toFloat()
                val (rawX, rawY) = try { svgFilterPair(node, "stdDeviation", 2.0) } catch (_: IllegalArgumentException) { return null }
                if (rawX < 0.0 || rawY < 0.0) return null
                val sx = (rawX * unitX).toFloat()
                val sy = (rawY * unitY).toFloat()
                if (!dx.isFinite() || !dy.isFinite() || !sx.isFinite() || !sy.isFinite() ||
                    sx > MAX_PLATFORM_BLUR_SIGMA || sy > MAX_PLATFORM_BLUR_SIGMA
                ) return null
                val color = colorFor(style, "flood-color") ?: Color.BLACK
                val alpha = svgOpacityValue(style["flood-opacity"])
                val argb = Color.argb(
                    (Color.alpha(color) * alpha).roundToInt().coerceIn(0, 255),
                    Color.red(color), Color.green(color), Color.blue(color),
                )
                estimatedWork += surfaceArea * 5L
                PlatformFilterOp.DropShadow(input, region, dx, dy, sx, sy, argb, srgb)
            }
            "feColorMatrix" -> {
                val input = resolveInput(node["in"], implicitInput) ?: return null
                val region = primitiveRegion(node, inputRegion(input), style)
                val values = try {
                    svgColorMatrixValues(node)
                } catch (_: IllegalArgumentException) {
                    return null
                }
                val floats = if (values == null) {
                    floatArrayOf(
                        1f, 0f, 0f, 0f, 0f,
                        0f, 1f, 0f, 0f, 0f,
                        0f, 0f, 1f, 0f, 0f,
                        0f, 0f, 0f, 1f, 0f,
                    )
                } else {
                    FloatArray(20) { values[it].toFloat() }
                }
                PlatformFilterOp.ColorMatrix(input, region, floats, srgb)
            }
            "feComponentTransfer" -> {
                val input = resolveInput(node["in"], implicitInput) ?: return null
                val region = primitiveRegion(node, inputRegion(input), style)
                val red = try { svgTransferTable(node, "feFuncR") } catch (_: IllegalArgumentException) { return null }
                val green = try { svgTransferTable(node, "feFuncG") } catch (_: IllegalArgumentException) { return null }
                val blue = try { svgTransferTable(node, "feFuncB") } catch (_: IllegalArgumentException) { return null }
                val alpha = try { svgTransferTable(node, "feFuncA") } catch (_: IllegalArgumentException) { return null }
                val redFunc = try { svgTransferFuncSpec(node, "feFuncR") } catch (_: IllegalArgumentException) { return null }
                val greenFunc = try { svgTransferFuncSpec(node, "feFuncG") } catch (_: IllegalArgumentException) { return null }
                val blueFunc = try { svgTransferFuncSpec(node, "feFuncB") } catch (_: IllegalArgumentException) { return null }
                val alphaFunc = try { svgTransferFuncSpec(node, "feFuncA") } catch (_: IllegalArgumentException) { return null }
                PlatformFilterOp.ComponentTransfer(
                    input, region, red, green, blue, alpha,
                    redFunc, greenFunc, blueFunc, alphaFunc, srgb,
                )
            }
            "feBlend" -> {
                val first = resolveInput(node["in"], implicitInput) ?: return null
                val second = resolveInput(node["in2"], implicitInput) ?: return null
                val region = primitiveRegion(node, unionRect(inputRegion(first), inputRegion(second)), style)
                val mode = svgFilterBlendMode(node["mode"] ?: "normal") ?: return null
                PlatformFilterOp.Blend(first, second, region, mode, srgb)
            }
            "feComposite" -> {
                val first = resolveInput(node["in"], implicitInput) ?: return null
                val second = resolveInput(node["in2"], implicitInput) ?: return null
                val region = primitiveRegion(node, unionRect(inputRegion(first), inputRegion(second)), style)
                val opName = node["operator"] ?: "over"
                if (opName !in setOf("over", "in", "out", "atop", "xor", "lighter", "arithmetic")) return null
                val k1 = try { svgFilterNumber(node, "k1").toFloat() } catch (_: IllegalArgumentException) { return null }
                val k2 = try { svgFilterNumber(node, "k2").toFloat() } catch (_: IllegalArgumentException) { return null }
                val k3 = try { svgFilterNumber(node, "k3").toFloat() } catch (_: IllegalArgumentException) { return null }
                val k4 = try { svgFilterNumber(node, "k4").toFloat() } catch (_: IllegalArgumentException) { return null }
                PlatformFilterOp.Composite(first, second, region, opName, k1, k2, k3, k4, srgb)
            }
            "feMerge" -> {
                val layers = node.children.filter { it.name == "feMergeNode" }
                if (layers.isEmpty() || layers.size > 128) return null
                val inputs = IntArray(layers.size) { index ->
                    resolveInput(layers[index]["in"], implicitInput) ?: return null
                }
                var base = Rect(0, 0, 0, 0)
                for (input in inputs) base = unionRect(base, inputRegion(input))
                val region = primitiveRegion(node, base, style)
                estimatedWork += surfaceArea * layers.size.toLong()
                PlatformFilterOp.Merge(inputs, region, srgb)
            }
            "feMorphology" -> {
                val input = resolveInput(node["in"], implicitInput) ?: return null
                val region = primitiveRegion(node, inputRegion(input), style)
                val (rx, ry) = try { svgFilterPair(node, "radius", 0.0) } catch (_: IllegalArgumentException) { return null }
                if (rx < 0.0 || ry < 0.0) return null
                val dilate = when (node["operator"]) {
                    null, "erode" -> false
                    "dilate" -> true
                    else -> return null
                }
                val px = floor(rx * unitX).toInt().coerceAtMost(surfaceWidth)
                val py = floor(ry * unitY).toInt().coerceAtMost(surfaceHeight)
                if (px > MAX_PLATFORM_BLUR_SIGMA.toInt() || py > MAX_PLATFORM_BLUR_SIGMA.toInt()) return null
                estimatedWork += surfaceArea * 4L
                PlatformFilterOp.Morphology(input, region, px, py, dilate, srgb)
            }
            "feTurbulence" -> {
                val region = primitiveRegion(node, surfaceRect, style)
                val (freqX, freqY) = try { svgFilterPair(node, "baseFrequency", 0.0) } catch (_: IllegalArgumentException) { return null }
                if (freqX < 0.0 || freqY < 0.0) return null
                val octaveNum = try { svgFilterNumber(node, "numOctaves", 1.0) } catch (_: IllegalArgumentException) { return null }
                if (octaveNum < 0.0 || octaveNum != floor(octaveNum)) return null
                val octaves = octaveNum.toInt().coerceAtMost(16)
                val fractal = when (node["type"]) {
                    "fractalNoise" -> true
                    null, "turbulence" -> false
                    else -> return null
                }
                if (octaves == 0 || (freqX == 0.0 && freqY == 0.0) || unitX == 0.0 || unitY == 0.0) {
                    val solidArgb = if (octaves > 0 && fractal) {
                        val c = if (srgb) 128 else (svgLinearToSrgbChannel(0.5) * 255.0).roundToInt()
                        Color.argb(128, c, c, c)
                    } else 0
                    PlatformFilterOp.Flood(region, solidArgb, srgb = true)
                } else {
                    val stitch = when (node["stitchTiles"]) {
                        "stitch" -> true
                        null, "noStitch" -> false
                        else -> return null
                    }
                    val xAxis = try {
                        svgNoiseAxisSpec(freqX / unitX, region.left, region.right - region.left, originX, stitch)
                    } catch (_: IllegalArgumentException) {
                        return null
                    }
                    val yAxis = try {
                        svgNoiseAxisSpec(freqY / unitY, region.top, region.bottom - region.top, originY, stitch)
                    } catch (_: IllegalArgumentException) {
                        return null
                    }
                    val maxPeriod = 1L shl 20
                    if (xAxis.period > maxPeriod || yAxis.period > maxPeriod ||
                        abs(xAxis.wrap) > maxPeriod || abs(yAxis.wrap) > maxPeriod
                    ) return null
                    val seed = try { svgFilterNumber(node, "seed").toLong() } catch (_: IllegalArgumentException) { return null }
                    estimatedWork += surfaceArea * octaves.toLong() * 8L
                    PlatformFilterOp.Turbulence(
                        region = region,
                        scaleX = xAxis.scale.toFloat(),
                        scaleY = yAxis.scale.toFloat(),
                        originX = originX.toFloat(),
                        originY = originY.toFloat(),
                        periodX = xAxis.period.toInt(),
                        periodY = yAxis.period.toInt(),
                        wrapX = xAxis.wrap.toInt(),
                        wrapY = yAxis.wrap.toInt(),
                        octaves = octaves,
                        fractal = fractal,
                        seed = seed,
                        srgb = srgb,
                    )
                }
            }
            "feDisplacementMap" -> {
                val input = resolveInput(node["in"], implicitInput) ?: return null
                val map = resolveInput(node["in2"], implicitInput) ?: return null
                val region = primitiveRegion(node, unionRect(inputRegion(input), inputRegion(map)), style)
                val scale = try { svgFilterNumber(node, "scale") } catch (_: IllegalArgumentException) { return null }
                val xChannel = svgDisplacementChannel(node["xChannelSelector"]) ?: return null
                val yChannel = svgDisplacementChannel(node["yChannelSelector"]) ?: return null
                val sx = (scale * unitX).toFloat()
                val sy = (scale * unitY).toFloat()
                if (!sx.isFinite() || !sy.isFinite()) return null
                estimatedWork += surfaceArea * 4L
                PlatformFilterOp.DisplacementMap(input, map, region, sx, sy, xChannel, yChannel, srgb)
            }
            "feConvolveMatrix" -> {
                val input = resolveInput(node["in"], implicitInput) ?: return null
                val inBounds = inputRegion(input)
                val region = primitiveRegion(node, inBounds, style)
                val (ox, oy) = try { svgFilterPair(node, "order", 3.0) } catch (_: IllegalArgumentException) { return null }
                val orderX = ox.toInt()
                val orderY = oy.toInt()
                if (orderX !in 1..PLATFORM_CONVOLVE_MAX_ORDER || orderY !in 1..PLATFORM_CONVOLVE_MAX_ORDER ||
                    ox != orderX.toDouble() || oy != orderY.toDouble()
                ) return null
                val kernel = svgNumbers(node["kernelMatrix"])
                if (kernel.size != orderX * orderY) return null
                val tx = try { svgFilterNumber(node, "targetX", (orderX / 2).toDouble()) } catch (_: IllegalArgumentException) { return null }
                val ty = try { svgFilterNumber(node, "targetY", (orderY / 2).toDouble()) } catch (_: IllegalArgumentException) { return null }
                if (tx != floor(tx) || tx < 0 || tx >= orderX || ty != floor(ty) || ty < 0 || ty >= orderY) return null
                val rawDiv = try { svgFilterNumber(node, "divisor", 0.0) } catch (_: IllegalArgumentException) { return null }
                val divisor = rawDiv.takeUnless { it == 0.0 }
                    ?: kernel.sumOf(Float::toDouble).takeUnless { it == 0.0 }
                    ?: 1.0
                val bias = try { svgFilterNumber(node, "bias").toFloat() } catch (_: IllegalArgumentException) { return null }
                val edge = when (node["edgeMode"]) {
                    null, "duplicate" -> PlatformFilterEdgeMode.DUPLICATE
                    "none" -> PlatformFilterEdgeMode.NONE
                    "wrap" -> PlatformFilterEdgeMode.WRAP
                    else -> return null
                }
                val preserveAlpha = node["preserveAlpha"] == "true"
                val (dx, dy) = if (node["kernelUnitLength"] == null) 1f to 1f else {
                    val (ux, uy) = try { svgFilterPair(node, "kernelUnitLength", 1.0) } catch (_: IllegalArgumentException) { return null }
                    if (ux > 0.0 && uy > 0.0) (ux * unitX).toFloat() to (uy * unitY).toFloat() else 1f to 1f
                }
                if (!dx.isFinite() || !dy.isFinite() || !bias.isFinite()) return null
                val weights = FloatArray(PLATFORM_CONVOLVE_MAX_ORDER * PLATFORM_CONVOLVE_MAX_ORDER)
                for (y in 0 until orderY) {
                    for (x in 0 until orderX) {
                        weights[y * PLATFORM_CONVOLVE_MAX_ORDER + x] =
                            (kernel[kernel.lastIndex - y * orderX - x] / divisor).toFloat()
                    }
                }
                estimatedWork += surfaceArea * (orderX * orderY).toLong()
                PlatformFilterOp.ConvolveMatrix(
                    input = input,
                    region = region,
                    inputBounds = inBounds,
                    orderX = orderX,
                    orderY = orderY,
                    weights = weights,
                    targetX = tx.toInt(),
                    targetY = ty.toInt(),
                    bias = bias,
                    dx = dx,
                    dy = dy,
                    edgeMode = edge,
                    preserveAlpha = preserveAlpha,
                    srgb = srgb,
                )
            }
            "feDiffuseLighting", "feSpecularLighting" -> {
                val input = resolveInput(node["in"], implicitInput) ?: return null
                val inBounds = inputRegion(input)
                val region = primitiveRegion(node, inBounds, style)
                val light = node.children.firstOrNull {
                    it.name == "feDistantLight" || it.name == "fePointLight" || it.name == "feSpotLight"
                } ?: return null
                if (unitX == 0.0 || unitY == 0.0 || surfaceScaleX == 0.0 || surfaceScaleY == 0.0) return null
                val specular = node.name == "feSpecularLighting"
                val intensity = try {
                    svgFilterNumber(node, if (specular) "specularConstant" else "diffuseConstant", 1.0)
                } catch (_: IllegalArgumentException) {
                    return null
                }
                val exponent = if (specular) {
                    try { svgFilterNumber(node, "specularExponent", 1.0) } catch (_: IllegalArgumentException) { return null }
                } else 1.0
                if (intensity < 0.0 || exponent < 1.0 || !exponent.isFinite()) return null
                val height = try { svgFilterNumber(node, "surfaceScale", 1.0) } catch (_: IllegalArgumentException) { return null }
                val lightColorArgb = colorFor(style, "lighting-color") ?: -1
                val rawR = Color.red(lightColorArgb) / 255.0
                val rawG = Color.green(lightColorArgb) / 255.0
                val rawB = Color.blue(lightColorArgb) / 255.0
                val lr = if (srgb) rawR else svgSrgbToLinearChannel(rawR)
                val lg = if (srgb) rawG else svgSrgbToLinearChannel(rawG)
                val lb = if (srgb) rawB else svgSrgbToLinearChannel(rawB)
                val (dx, dy) = if (node["kernelUnitLength"] == null) 1.0 to 1.0 else {
                    val (ux, uy) = try { svgFilterPair(node, "kernelUnitLength", 1.0) } catch (_: IllegalArgumentException) { return null }
                    if (ux > 0.0 && uy > 0.0) ux * unitX to uy * unitY else 1.0 to 1.0
                }
                val coordScaleX = unitX / surfaceScaleX
                val coordScaleY = unitY / surfaceScaleY
                val lightType: Int
                val lightX: Double
                val lightY: Double
                val lightZ: Double
                var axisX = 0.0
                var axisY = 0.0
                var axisZ = 0.0
                var spotCutoff = 0.0
                var spotExponent = 1.0
                when (light.name) {
                    "feDistantLight" -> {
                        lightType = PLATFORM_LIGHT_DISTANT
                        val az = (try { svgFilterNumber(light, "azimuth") } catch (_: IllegalArgumentException) { return null }) % 360.0 * PI / 180.0
                        val el = (try { svgFilterNumber(light, "elevation") } catch (_: IllegalArgumentException) { return null }) % 360.0 * PI / 180.0
                        lightX = cos(az) * cos(el)
                        lightY = sin(az) * cos(el)
                        lightZ = sin(el)
                    }
                    "fePointLight" -> {
                        lightType = PLATFORM_LIGHT_POINT
                        lightX = try { svgFilterNumber(light, "x") } catch (_: IllegalArgumentException) { return null } * coordScaleX
                        lightY = try { svgFilterNumber(light, "y") } catch (_: IllegalArgumentException) { return null } * coordScaleY
                        lightZ = try { svgFilterNumber(light, "z") } catch (_: IllegalArgumentException) { return null } * zScale
                    }
                    else -> {
                        lightType = PLATFORM_LIGHT_SPOT
                        lightX = try { svgFilterNumber(light, "x") } catch (_: IllegalArgumentException) { return null } * coordScaleX
                        lightY = try { svgFilterNumber(light, "y") } catch (_: IllegalArgumentException) { return null } * coordScaleY
                        lightZ = try { svgFilterNumber(light, "z") } catch (_: IllegalArgumentException) { return null } * zScale
                        val rawAx = try { svgFilterNumber(light, "pointsAtX") } catch (_: IllegalArgumentException) { return null } * coordScaleX - lightX
                        val rawAy = try { svgFilterNumber(light, "pointsAtY") } catch (_: IllegalArgumentException) { return null } * coordScaleY - lightY
                        val rawAz = try { svgFilterNumber(light, "pointsAtZ") } catch (_: IllegalArgumentException) { return null } * zScale - lightZ
                        val axLen = sqrt(rawAx * rawAx + rawAy * rawAy + rawAz * rawAz)
                        if (axLen > 0.0) {
                            axisX = rawAx / axLen
                            axisY = rawAy / axLen
                            axisZ = rawAz / axLen
                        }
                        spotCutoff = if (light["limitingConeAngle"] == null) 0.0 else {
                            val cone = (try { svgFilterNumber(light, "limitingConeAngle") } catch (_: IllegalArgumentException) { return null }) % 360.0 * PI / 180.0
                            max(0.0, cos(cone))
                        }
                        spotExponent = try { svgFilterNumber(light, "specularExponent", 1.0) } catch (_: IllegalArgumentException) { return null }
                    }
                }
                estimatedWork += surfaceArea * 12L
                PlatformFilterOp.Lighting(
                    input = input,
                    region = region,
                    inputBounds = inBounds,
                    specular = specular,
                    lightType = lightType,
                    intensity = intensity.toFloat(),
                    exponent = exponent.toFloat(),
                    surfaceScale = height.toFloat(),
                    lightColorR = lr.toFloat(),
                    lightColorG = lg.toFloat(),
                    lightColorB = lb.toFloat(),
                    dx = dx.toFloat(),
                    dy = dy.toFloat(),
                    surfaceScaleX = surfaceScaleX.toFloat(),
                    surfaceScaleY = surfaceScaleY.toFloat(),
                    originX = originX.toFloat(),
                    originY = originY.toFloat(),
                    lightX = lightX.toFloat(),
                    lightY = lightY.toFloat(),
                    lightZ = lightZ.toFloat(),
                    axisX = axisX.toFloat(),
                    axisY = axisY.toFloat(),
                    axisZ = axisZ.toFloat(),
                    spotCutoff = spotCutoff.toFloat(),
                    spotExponent = spotExponent.toFloat(),
                    srgb = srgb,
                )
            }
            "feTile" -> {
                val input = resolveInput(node["in"], implicitInput) ?: return null
                val tileRect = inputRegion(input)
                if (tileRect.right <= tileRect.left || tileRect.bottom <= tileRect.top) return null
                val region = primitiveRegion(node, surfaceRect, style)
                PlatformFilterOp.Tile(input, tileRect, region)
            }
            // Fall back to CPU reference for feImage (arbitrary external bitmap or SVG fragment reference).
            else -> return null
        }

        if (op.region.right <= op.region.left || op.region.bottom <= op.region.top) return null
        val index = ops.size
        ops.add(op)
        opRegions.add(op.region)
        implicitInput = index
        node["result"]?.trim()?.takeIf(String::isNotEmpty)?.let { names[it] = index }
        estimatedWork += surfaceArea
    }

    if (ops.isEmpty()) return null
    return PlatformSvgFilterGraph(surfaceWidth, surfaceHeight, ops, ops.lastIndex, estimatedWork)
}

private fun svgOpacityValue(value: String?): Float =
    value?.trim()?.toFloatOrNull()?.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: 1f

private fun svgDisplacementChannel(value: String?): Int? = when (value) {
    "R" -> 0
    "G" -> 1
    "B" -> 2
    null, "A" -> 3
    else -> null
}

private fun svgFilterBlendMode(mode: String): BlendMode? = when (mode) {
    "normal" -> BlendMode.SRC_OVER
    "multiply" -> BlendMode.MULTIPLY
    "screen" -> BlendMode.SCREEN
    "overlay" -> BlendMode.OVERLAY
    "darken" -> BlendMode.DARKEN
    "lighten" -> BlendMode.LIGHTEN
    "color-dodge" -> BlendMode.COLOR_DODGE
    "color-burn" -> BlendMode.COLOR_BURN
    "hard-light" -> BlendMode.HARD_LIGHT
    "soft-light" -> BlendMode.SOFT_LIGHT
    "difference" -> BlendMode.DIFFERENCE
    "exclusion" -> BlendMode.EXCLUSION
    "hue" -> BlendMode.HUE
    "saturation" -> BlendMode.SATURATION
    "color" -> BlendMode.COLOR
    "luminosity" -> BlendMode.LUMINOSITY
    else -> null
}

/** Accelerates CSS filter function lists on an offscreen [Bitmap]; returns null to fall back to CPU [SvgFilter]. */
internal expect fun tryPlatformCssFilter(
    functions: List<CssFilter.Function>,
    source: Bitmap,
    unitX: Float,
    unitY: Float,
    budget: SvgFilterBudget,
): Bitmap?

/** Accelerates an SVG filter graph on an offscreen [Bitmap]; returns null to fall back to CPU [SvgFilter]. */
internal expect fun tryPlatformSvgFilter(
    graph: PlatformSvgFilterGraph,
    source: Bitmap,
    budget: SvgFilterBudget,
): Bitmap?

/**
 * Draws [drawSource] with CSS filter [functions] directly on a hardware-accelerated [Canvas]
 * without allocating an intermediate offscreen [Bitmap]. Returns false to fall back.
 */
internal expect fun tryDrawWithPlatformCssFilter(
    canvas: Canvas,
    region: RectF,
    functions: List<CssFilter.Function>,
    alpha: Float,
    blend: BlendMode?,
    budget: SvgFilterBudget,
    drawSource: (Canvas, Matrix?) -> Unit,
): Boolean

/**
 * Draws [drawSource] with an SVG filter [graph] directly on a hardware-accelerated [Canvas]
 * without allocating an intermediate offscreen [Bitmap]. Returns false to fall back.
 */
internal expect fun tryDrawWithPlatformSvgFilter(
    canvas: Canvas,
    region: RectF,
    graph: PlatformSvgFilterGraph,
    scaleX: Float,
    scaleY: Float,
    alpha: Float,
    blend: BlendMode?,
    budget: SvgFilterBudget,
    drawSource: (Canvas, Matrix?) -> Unit,
): Boolean
