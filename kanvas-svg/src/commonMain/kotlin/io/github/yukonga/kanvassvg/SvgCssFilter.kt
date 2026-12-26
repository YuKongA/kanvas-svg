package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Color
import io.github.yukonga.kanvassvg.graphics.RectF

internal sealed interface CssFilter {
    class Reference(val value: String) : CssFilter

    sealed interface Function : CssFilter
    class Blur(val sigma: Float) : Function
    class Shadow(val dx: Float, val dy: Float, val sigma: Float, val color: Int) : Function
    class Adjustment(val kind: Kind, val amount: Double) : Function

    enum class Kind { Brightness, Contrast, Grayscale, HueRotate, Invert, Opacity, Saturate, Sepia }
}

private val validationViewport = SvgViewport(100f, 100f)
private val filterNumber = Regex("[+-]?(?:[0-9]*\\.[0-9]+|[0-9]+)(?:[eE][+-]?[0-9]+)?")

// Parse the entire declaration before resolving any URL. A bad argument invalidates the whole list.
internal fun cssFilters(
    value: String, style: SvgStyle? = null, viewport: SvgViewport = validationViewport,
): List<CssFilter>? {
    if (value.equals("none", ignoreCase = true)) return emptyList()
    val cursor = CssCursor(value)
    cursor.skipSpace()
    if (cursor.ended) return null
    val filters = ArrayList<CssFilter>()
    var count = 0
    while (!cursor.ended) {
        if (++count > MAX_FILTER_STEPS) return null
        val name = cursor.name()?.lowercase() ?: return null
        if (cursor.take() != '(') return null
        val args = cursor.until(")").trim()
        if (cursor.take() != ')') return null
        cursor.skipSpace()
        when (name) {
            "url" -> {
                val url = "url($args)"
                if (svgUrlHref(url) == null) return null
                filters.add(CssFilter.Reference(url))
            }
            "blur" -> {
                val sigma = if (args.isEmpty()) 0f else filterLength(args, style, viewport, nonNegative = true) ?: return null
                if (sigma > 0f) filters.add(CssFilter.Blur(sigma))
            }
            "drop-shadow" -> {
                val shadow = filterShadow(args, style, viewport) ?: return null
                if (Color.alpha(shadow.color) != 0) filters.add(shadow)
            }
            else -> {
                val kind = when (name) {
                    "brightness" -> CssFilter.Kind.Brightness
                    "contrast" -> CssFilter.Kind.Contrast
                    "grayscale" -> CssFilter.Kind.Grayscale
                    "hue-rotate" -> CssFilter.Kind.HueRotate
                    "invert" -> CssFilter.Kind.Invert
                    "opacity" -> CssFilter.Kind.Opacity
                    "saturate" -> CssFilter.Kind.Saturate
                    "sepia" -> CssFilter.Kind.Sepia
                    else -> return null
                }
                val amount = when {
                    kind == CssFilter.Kind.HueRotate -> filterAngle(args) ?: return null
                    args.isEmpty() -> 1.0
                    else -> filterAmount(args) ?: return null
                }
                val adjusted = when (kind) {
                    CssFilter.Kind.Brightness, CssFilter.Kind.Contrast, CssFilter.Kind.Saturate -> amount.takeUnless { it == 1.0 }
                    CssFilter.Kind.Opacity -> amount.takeIf { it < 1.0 }
                    CssFilter.Kind.HueRotate -> amount.takeUnless { it == 0.0 }
                    CssFilter.Kind.Grayscale, CssFilter.Kind.Invert, CssFilter.Kind.Sepia -> amount.coerceAtMost(1.0).takeIf { it > 0.0 }
                }
                if (adjusted != null) filters.add(CssFilter.Adjustment(kind, adjusted))
            }
        }
    }
    return filters
}

private fun filterAngle(value: String): Double? = when {
    value.isEmpty() -> 0.0
    value.endsWith(')') -> cssAngleMath(value)?.rem(360.0)
    filterNumber.matches(value) -> value.toDoubleOrNull()?.takeIf { it == 0.0 }
    else -> svgAngleDegrees(value.lowercase())
}

private fun filterAmount(value: String): Double? {
    if (value.endsWith(')')) return filterCalculation(value, angle = false)?.coerceAtLeast(0.0)
    val raw = value.removeSuffix("%")
    if (!filterNumber.matches(raw)) return null
    val amount = raw.toDoubleOrNull()?.takeIf { it in 0.0..Float.MAX_VALUE.toDouble() } ?: return null
    return if (value.endsWith('%')) amount / 100.0 else amount
}

private val filterQuantity = Regex("(${filterNumber.pattern})([a-zA-Z%]*)")

// The shared math parser distinguishes dimensions from scalar factors. For angles use degrees
// as its base unit, keeping full turns until after arithmetic (e.g. calc(1turn / 2)).
internal fun cssAngleMath(value: String): Double? = filterCalculation(value, angle = true)

private fun filterCalculation(value: String, angle: Boolean): Double? {
    if (value.length > 8192) return null
    val converted = if (angle) StringBuilder(value.length) else null
    var start = 0
    for (match in filterQuantity.findAll(value)) {
        val unit = match.groupValues[2]
        if (unit.isEmpty()) continue
        if (converted == null) {
            if (unit != "%") return null
            continue
        }
        val scale = when (unit.lowercase()) {
            "deg" -> 1.0
            "grad" -> 0.9
            "turn" -> 360.0
            "rad" -> 180.0 / kotlin.math.PI
            else -> return null
        }
        val raw = match.groupValues[1].toDoubleOrNull() ?: return null
        converted.append(value, start, match.range.first).append(raw * scale).append("px")
        start = match.range.last + 1
    }
    val source = converted?.append(value, start, value.length)?.toString() ?: value
    return svgLengthMath(source, 1f, 16f, requireLength = angle)?.takeIf { it.toFloat().isFinite() }
}

private fun filterLength(value: String, style: SvgStyle?, viewport: SvgViewport, nonNegative: Boolean): Float? {
    if ('%' in value || !validGeometryLength(value, nonNegative, cssUnits = true)) return null
    val fontSize = style?.get("font-size")?.toFloatOrNull() ?: 16f
    val length = svgLength(value, 0f, Float.NaN, fontSize, viewport).takeIf(Float::isFinite) ?: return null
    return if (nonNegative) length.coerceAtLeast(0f) else length
}

private fun filterShadow(args: String, style: SvgStyle?, viewport: SvgViewport): CssFilter.Shadow? {
    val cursor = CssCursor(args)
    val darkMode = style?.darkMode == true
    val current = svgColor(style?.get("color"), darkMode = darkMode) ?: Color.BLACK
    var color: Int? = null
    val lengths = FloatArray(3)
    var count = 0
    while (!cursor.ended) {
        val token = cursor.until(" \t\n\r\u000C")
        cursor.skipSpace()
        val length = filterLength(token, style, viewport, nonNegative = count == 2)
        if (length != null) {
            if (count == lengths.size) return null
            lengths[count++] = length
        } else {
            // Color may precede or follow the complete run of lengths.
            if (color != null || count != 0 && !cursor.ended) return null
            color = svgColor(token, current, darkMode = darkMode) ?: return null
        }
    }
    if (count < 2) return null
    return CssFilter.Shadow(lengths[0], lengths[1], lengths[2], color ?: current)
}

// Each function sees all earlier output, including earlier shadows. Gaussian support is three sigmas.
internal fun expandFilterRegion(region: RectF, function: CssFilter.Function) {
    if (region.isEmpty) return
    when (function) {
        is CssFilter.Adjustment -> return
        is CssFilter.Blur -> region.inset(-3f * function.sigma, -3f * function.sigma)
        is CssFilter.Shadow -> {
            val shadow = RectF(region)
            shadow.offset(function.dx, function.dy)
            shadow.inset(-3f * function.sigma, -3f * function.sigma)
            region.union(shadow)
        }
    }
}
