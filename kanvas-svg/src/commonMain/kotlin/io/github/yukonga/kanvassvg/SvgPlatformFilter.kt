package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Bitmap
import io.github.yukonga.kanvassvg.graphics.BlendMode
import io.github.yukonga.kanvassvg.graphics.Canvas
import io.github.yukonga.kanvassvg.graphics.Color
import io.github.yukonga.kanvassvg.graphics.Matrix
import io.github.yukonga.kanvassvg.graphics.Rect
import io.github.yukonga.kanvassvg.graphics.RectF
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal const val PLATFORM_FILTER_SOURCE_GRAPHIC = -1
internal const val PLATFORM_FILTER_SOURCE_ALPHA = -2

internal enum class PlatformFilterEdgeMode { NONE, DUPLICATE, WRAP }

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
    viewport: SvgViewport?,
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
                val region = primitiveRegion(node, inputRegion(input), style)
                val (rawX, rawY) = svgFilterPair(node, "stdDeviation", 0.0)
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
                estimatedWork += surfaceArea * 4L
                PlatformFilterOp.GaussianBlur(input, region, sx, sy, edge, srgb)
            }
            "feDropShadow" -> {
                val input = resolveInput(node["in"], implicitInput) ?: return null
                val region = primitiveRegion(node, inputRegion(input), style)
                val dx = (svgFilterNumber(node, "dx", 2.0) * unitX).toFloat()
                val dy = (svgFilterNumber(node, "dy", 2.0) * unitY).toFloat()
                val (rawX, rawY) = svgFilterPair(node, "stdDeviation", 2.0)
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
                PlatformFilterOp.ComponentTransfer(input, region, red, green, blue, alpha, srgb)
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
                val k1 = svgFilterNumber(node, "k1").toFloat()
                val k2 = svgFilterNumber(node, "k2").toFloat()
                val k3 = svgFilterNumber(node, "k3").toFloat()
                val k4 = svgFilterNumber(node, "k4").toFloat()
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
                val (rx, ry) = svgFilterPair(node, "radius", 0.0)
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
            // Fall back to CPU reference for feImage, feTurbulence, feTile, feDisplacementMap, feConvolveMatrix, lighting.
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
