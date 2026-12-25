package io.github.yukonga.kanvassvg

private val lengthPattern = Regex("([+-]?(?:[0-9]*\\.[0-9]+|[0-9]+\\.?)(?:[eE][+-]?[0-9]+)?)([%a-z]*)", RegexOption.IGNORE_CASE)

internal fun svgLength(
    value: String?, relative: Float, default: Float = 0f, fontSize: Float = 16f, viewport: SvgViewport? = null,
): Float {
    val source = value?.trim() ?: return default
    if (source.endsWith(')')) {
        val math = svgLengthMath(source, relative, fontSize, viewport) ?: return default
        return math.toFloat().takeIf(Float::isFinite) ?: default
    }
    val match = lengthPattern.matchEntire(source) ?: return default
    val number = match.groupValues[1].toFloatOrNull() ?: return default
    val result = resolveLength(number, match.groupValues[2], relative, fontSize, viewport) ?: return default
    return result.takeIf(Float::isFinite) ?: default
}

private val geometryValidationViewport = SvgViewport(100f, 100f)

internal fun validGeometryLength(value: String, nonNegative: Boolean, cssUnits: Boolean = false): Boolean {
    val source = value.trim()
    if (source.endsWith(')')) {
        return svgLengthMath(source, 100f, 16f, geometryValidationViewport, requireLength = cssUnits) != null
    }
    val match = lengthPattern.matchEntire(source) ?: return false
    val number = match.groupValues[1].toFloatOrNull() ?: return false
    val unit = match.groupValues[2]
    if (cssUnits && (match.groupValues[1].endsWith('.') || unit.isEmpty() && number != 0f)) return false
    val length = resolveLength(number, unit, 100f, 16f, geometryValidationViewport) ?: return false
    return length.isFinite() && (!nonNegative || length >= 0f)
}

internal fun svgGeometrySize(value: String?, relative: Float, default: Float, fontSize: Float, viewport: SvgViewport?): Float {
    val length = svgLength(value, relative, Float.NaN, fontSize, viewport)
    return when {
        length >= 0f -> length
        length < 0f && value?.trimEnd()?.endsWith(')') == true -> 0f
        else -> default
    }
}

private fun resolveLength(
    number: Float, unit: String, relative: Float, fontSize: Float, viewport: SvgViewport?,
): Float? = when (unit.lowercase()) {
    "", "px" -> number
    "%" -> (number.toDouble() * relative / 100.0).toFloat()
    "em" -> number * fontSize
    "rem" -> number * (viewport?.rootFontSize ?: fontSize)
    "ex", "ch" -> number * fontSize * 0.5f
    // The raster has no expanding browser chrome, so small, large and dynamic sizes coincide.
    "vw", "svw", "lvw", "dvw" -> number / 100f * (viewport?.cssWidth ?: Float.NaN)
    "vh", "svh", "lvh", "dvh" -> number / 100f * (viewport?.cssHeight ?: Float.NaN)
    "vmin", "svmin", "lvmin", "dvmin" -> number / 100f * (viewport?.let { minOf(it.cssWidth, it.cssHeight) } ?: Float.NaN)
    "vmax", "svmax", "lvmax", "dvmax" -> number / 100f * (viewport?.let { maxOf(it.cssWidth, it.cssHeight) } ?: Float.NaN)
    "in" -> number * 96f
    "cm" -> number * (96f / 2.54f)
    "mm" -> number * (96f / 25.4f)
    "q" -> number * (96f / 101.6f)
    "pt" -> number * (96f / 72f)
    "pc" -> number * 16f
    else -> null
}

internal fun svgLengthMath(
    source: String, relative: Float, fontSize: Float, viewport: SvgViewport? = null, pathScale: Double = 1.0,
    requireLength: Boolean = false,
): Double? {
    val result = parseLengthMath(source, relative, fontSize, viewport, pathScale) ?: return null
    if (result.lengthPower == 1) return result.value
    if (requireLength) return null
    return if (result.value == 0.0) result.value else result.value * pathScale
}

internal fun svgNumberMath(source: String): Double? =
    parseLengthMath(source, Float.NaN, Float.NaN, null, 1.0)
        ?.takeIf { it.lengthPower == 0 && it.value.isFinite() }?.value

internal fun svgMathLineHeight(source: String, fontSize: Float, viewport: SvgViewport? = null): String? {
    val result = parseLengthMath(source, fontSize, fontSize, viewport, 1.0) ?: return null
    val value = result.value.toFloat().takeIf(Float::isFinite)?.coerceAtLeast(0f) ?: return null
    return if (result.lengthPower == 0) value.toString() else "${value}px"
}

private fun parseLengthMath(source: String, relative: Float, fontSize: Float, viewport: SvgViewport?, pathScale: Double) =
    parseCssMath(source) { number, unit ->
        val raw = number.toFloatOrNull()?.takeIf(Float::isFinite) ?: return@parseCssMath null
        val value = resolveLength(raw, unit, relative, fontSize, viewport)?.toDouble() ?: return@parseCssMath null
        if (unit.isEmpty() || unit == "%" || value == 0.0) value else value * pathScale
    }

internal fun cssDimensionMath(source: String, resolve: (Double, String) -> Double?): Double? =
    cssTypedMath(source, 1, resolve)

internal fun cssNumberMath(source: String): Double? = cssTypedMath(source, 0) { _, _ -> null }

private fun cssTypedMath(source: String, power: Int, resolve: (Double, String) -> Double?): Double? =
    parseCssMath(source) { number, unit ->
        val value = cssNumericValue(number) ?: return@parseCssMath null
        if (unit.isEmpty()) value else resolve(value, unit)
    }?.takeIf { it.lengthPower == power }?.value?.takeIf(Double::isFinite)

private fun parseCssMath(source: String, resolve: (String, String) -> Double?): CssMathParser.Quantity? =
    if (source.length > 8_192) null else CssMathParser(source, resolve).parse()

private class CssMathParser(private val source: String, private val resolve: (String, String) -> Double?) {
    // Unitless literals are scalars. A nonempty unit contributes one dimension to the expression.
    data class Quantity(val value: Double, val lengthPower: Int)

    private var cursor = 0

    fun parse(): Quantity? {
        val result = function(0) ?: return null
        if (skipSpace(cursor) != source.length || result.lengthPower !in 0..1) return null
        return result
    }

    private fun sum(depth: Int): Quantity? {
        var result = product(depth) ?: return null
        while (true) {
            val operator = skipSpace(cursor)
            val sign = source.getOrNull(operator)
            if (sign != '+' && sign != '-') return result
            if (operator == cursor || !isSpace(operator + 1)) return null
            cursor = operator + 1
            val right = product(depth) ?: return null
            if (result.lengthPower != right.lengthPower) return null
            result = Quantity(if (sign == '+') result.value + right.value else result.value - right.value, result.lengthPower)
        }
    }

    private fun product(depth: Int): Quantity? {
        var result = term(depth) ?: return null
        while (true) {
            val operator = skipSpace(cursor)
            val sign = source.getOrNull(operator)
            if (sign != '*' && sign != '/') return result
            cursor = operator + 1
            val right = term(depth) ?: return null
            result = if (sign == '*') Quantity(result.value * right.value, result.lengthPower + right.lengthPower)
            else Quantity(result.value / right.value, result.lengthPower - right.lengthPower)
        }
    }

    private fun term(depth: Int): Quantity? {
        if (depth >= 24) return null
        cursor = skipSpace(cursor)
        val char = source.getOrNull(cursor) ?: return null
        if (char == '(') {
            cursor++
            return sum(depth + 1)?.takeIf { consume(')') }
        }
        if (char in 'A'..'Z' || char in 'a'..'z') return function(depth)
        val match = lengthPattern.matchAt(source, cursor) ?: return null
        val unit = match.groupValues[2]
        val value = resolve(match.groupValues[1], unit) ?: return null
        cursor = match.range.last + 1
        return Quantity(value, if (unit.isEmpty()) 0 else 1)
    }

    private fun function(depth: Int): Quantity? {
        val start = cursor
        while (source.getOrNull(cursor)?.let { it in 'a'..'z' || it in 'A'..'Z' } == true) cursor++
        if (source.getOrNull(cursor) != '(') return null
        val name = source.substring(start, cursor).lowercase()
        cursor++
        val result = when (name) {
            "calc" -> sum(depth + 1)
            "min", "max" -> extrema(depth + 1, name == "min")
            "clamp" -> clamp(depth + 1)
            else -> return null
        }
        return result?.takeIf { consume(')') }
    }

    private fun extrema(depth: Int, minimum: Boolean): Quantity? {
        val first = sum(depth) ?: return null
        var value = first.value
        while (consume(',')) {
            val next = sum(depth) ?: return null
            if (next.lengthPower != first.lengthPower) return null
            value = if (minimum) minOf(value, next.value) else maxOf(value, next.value)
        }
        return Quantity(value, first.lengthPower)
    }

    private fun clamp(depth: Int): Quantity? {
        val low = if (consumeNone()) null else sum(depth) ?: return null
        if (!consume(',')) return null
        val value = sum(depth) ?: return null
        if (!consume(',')) return null
        val high = if (consumeNone()) null else sum(depth) ?: return null
        if (low != null && low.lengthPower != value.lengthPower || high != null && high.lengthPower != value.lengthPower) return null
        val bounded = if (high == null) value.value else minOf(value.value, high.value)
        return Quantity(if (low == null) bounded else maxOf(low.value, bounded), value.lengthPower)
    }

    private fun consumeNone(): Boolean {
        val start = skipSpace(cursor)
        if (!source.regionMatches(start, "none", 0, 4, ignoreCase = true)) return false
        cursor = start + 4
        return true
    }

    private fun consume(char: Char): Boolean {
        val next = skipSpace(cursor)
        if (source.getOrNull(next) != char) return false
        cursor = next + 1
        return true
    }

    private fun skipSpace(start: Int): Int {
        var next = start
        while (isSpace(next)) next++
        return next
    }

    private fun isSpace(index: Int): Boolean = when (source.getOrNull(index)) {
        ' ', '\t', '\r', '\n', '\u000C' -> true
        else -> false
    }
}
