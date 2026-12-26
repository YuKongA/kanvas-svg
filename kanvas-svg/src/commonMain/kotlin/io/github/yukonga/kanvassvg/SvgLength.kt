package io.github.yukonga.kanvassvg

import kotlin.math.E
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.truncate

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

internal val geometryValidationViewport = SvgViewport(100f, 100f)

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
    "rex", "rch" -> number * (viewport?.rootFontSize ?: fontSize) * 0.5f
    "cap" -> number * fontSize * 0.7f
    "rcap" -> number * (viewport?.rootFontSize ?: fontSize) * 0.7f
    "ic" -> number * fontSize
    "ric" -> number * (viewport?.rootFontSize ?: fontSize)
    "lh" -> number * fontSize * 1.2f
    "rlh" -> number * (viewport?.rootFontSize ?: fontSize) * 1.2f
    // The raster has no expanding browser chrome, so small, large and dynamic sizes coincide.
    "vw", "svw", "lvw", "dvw", "vi", "svi", "lvi", "dvi" -> number / 100f * (viewport?.cssWidth ?: Float.NaN)
    "vh", "svh", "lvh", "dvh", "vb", "svb", "lvb", "dvb" -> number / 100f * (viewport?.cssHeight ?: Float.NaN)
    "vmin", "svmin", "lvmin", "dvmin" -> number / 100f * (viewport?.let { minOf(it.cssWidth, it.cssHeight) } ?: Float.NaN)
    "vmax", "svmax", "lvmax", "dvmax" -> number / 100f * (viewport?.let { maxOf(it.cssWidth, it.cssHeight) } ?: Float.NaN)
    "in" -> number * (viewport?.dpi ?: 96f)
    "cm" -> number * ((viewport?.dpi ?: 96f) / 2.54f)
    "mm" -> number * ((viewport?.dpi ?: 96f) / 25.4f)
    "q" -> number * ((viewport?.dpi ?: 96f) / 101.6f)
    "pt" -> number * ((viewport?.dpi ?: 96f) / 72f)
    "pc" -> number * ((viewport?.dpi ?: 96f) / 6f)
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

internal fun cssAngleMathDegrees(source: String): Double? =
    parseCssMath(source, angleMode = true) { number, unit ->
        val value = cssNumericValue(number) ?: return@parseCssMath null
        when (unit.lowercase()) {
            "" -> value
            "deg" -> value
            "rad" -> value * 180.0 / PI
            "grad" -> value * 0.9
            "turn" -> value * 360.0
            else -> null
        }
    }?.takeIf { it.lengthPower == 1 || (it.lengthPower == 0 && it.value == 0.0) }?.value?.takeIf(Double::isFinite)

internal fun cssNumberMath(source: String): Double? = cssTypedMath(source, 0) { _, _ -> null }

private fun cssTypedMath(source: String, power: Int, resolve: (Double, String) -> Double?): Double? =
    parseCssMath(source) { number, unit ->
        val value = cssNumericValue(number) ?: return@parseCssMath null
        if (unit.isEmpty()) value else resolve(value, unit)
    }?.takeIf { it.lengthPower == power }?.value?.takeIf(Double::isFinite)

private fun parseCssMath(
    source: String,
    angleMode: Boolean = false,
    resolve: (String, String) -> Double?,
): CssMathParser.Quantity? =
    if (source.length > 8_192) null else CssMathParser(source, angleMode, resolve).parse()

private val trigAngleResolve: (String, String) -> Double? = { number, unit ->
    val value = cssNumericValue(number)
    if (value == null) null else when (unit.lowercase()) {
        "" -> value
        "deg" -> value
        "rad" -> value * 180.0 / PI
        "grad" -> value * 0.9
        "turn" -> value * 360.0
        else -> null
    }
}

private class CssMathParser(
    private val source: String,
    private val angleMode: Boolean,
    private val resolve: (String, String) -> Double?,
    private var cursor: Int = 0,
) {
    // Unitless literals are scalars. A nonempty unit contributes one dimension to the expression.
    data class Quantity(val value: Double, val lengthPower: Int)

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
        if (char in 'A'..'Z' || char in 'a'..'z' || char == '-' && source.getOrNull(cursor + 1)?.isLetter() == true) {
            val saved = cursor
            val fn = function(depth)
            if (fn != null) return fn
            cursor = saved
            return mathConstant()
        }
        val match = lengthPattern.matchAt(source, cursor) ?: return null
        val number = match.groupValues[1]
        if (number.endsWith('.')) return null
        val unit = match.groupValues[2]
        val value = resolve(number, unit) ?: return null
        cursor = match.range.last + 1
        return Quantity(value, if (unit.isEmpty()) 0 else 1)
    }

    private fun mathConstant(): Quantity? {
        val start = cursor
        if (source.getOrNull(cursor) == '-') cursor++
        val wordStart = cursor
        while (source.getOrNull(cursor)?.let { it in 'a'..'z' || it in 'A'..'Z' } == true) cursor++
        if (cursor == wordStart) {
            cursor = start
            return null
        }
        val token = source.substring(start, cursor).lowercase()
        val value = when (token) {
            "pi" -> PI
            "e" -> E
            "infinity" -> Double.POSITIVE_INFINITY
            "-infinity" -> Double.NEGATIVE_INFINITY
            "nan" -> Double.NaN
            else -> {
                cursor = start
                return null
            }
        }
        return Quantity(value, 0)
    }

    private fun function(depth: Int): Quantity? {
        val start = cursor
        while (source.getOrNull(cursor)?.let { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' } == true) cursor++
        if (source.getOrNull(cursor) != '(') {
            cursor = start
            return null
        }
        val name = source.substring(start, cursor).lowercase()
        cursor++
        val result = when (name) {
            "calc" -> sum(depth + 1)
            "min", "max" -> extrema(depth + 1, name == "min")
            "clamp" -> clamp(depth + 1)
            "abs" -> sum(depth + 1)?.let { Quantity(abs(it.value), it.lengthPower) }
            "sign" -> sum(depth + 1)?.let { Quantity(sign(it.value), 0) }
            "round" -> roundFn(depth + 1)
            "mod", "rem" -> moduloFn(depth + 1, isMod = name == "mod")
            "pow" -> binaryScalar(depth + 1) { a, b -> a.pow(b) }
            "sqrt" -> unaryScalar(depth + 1, ::sqrt)
            "exp" -> unaryScalar(depth + 1, ::exp)
            "log" -> logFn(depth + 1)
            "hypot" -> hypotFn(depth + 1)
            "sin", "cos", "tan" -> trigFn(depth + 1, name)
            "asin", "acos", "atan" -> inverseTrigFn(depth + 1, name)
            "atan2" -> atan2Fn(depth + 1)
            else -> return null
        }
        return result?.takeIf { consume(')') }
    }

    private fun unaryScalar(depth: Int, op: (Double) -> Double): Quantity? {
        val arg = sum(depth) ?: return null
        if (arg.lengthPower != 0) return null
        return Quantity(op(arg.value), 0)
    }

    private fun binaryScalar(depth: Int, op: (Double, Double) -> Double): Quantity? {
        val a = sum(depth) ?: return null
        if (!consume(',')) return null
        val b = sum(depth) ?: return null
        if (a.lengthPower != 0 || b.lengthPower != 0) return null
        return Quantity(op(a.value, b.value), 0)
    }

    private fun logFn(depth: Int): Quantity? {
        val value = sum(depth) ?: return null
        if (value.lengthPower != 0) return null
        val base = if (consume(',')) {
            val b = sum(depth) ?: return null
            if (b.lengthPower != 0) return null
            b.value
        } else E
        return Quantity(ln(value.value) / ln(base), 0)
    }

    private fun hypotFn(depth: Int): Quantity? {
        val first = sum(depth) ?: return null
        var acc = abs(first.value)
        while (consume(',')) {
            val next = sum(depth) ?: return null
            if (next.lengthPower != first.lengthPower) return null
            acc = hypot(acc, next.value)
        }
        return Quantity(acc, first.lengthPower)
    }

    private fun roundFn(depth: Int): Quantity? {
        val saved = cursor
        cursor = skipSpace(cursor)
        val wordStart = cursor
        while (source.getOrNull(cursor)?.let { it in 'a'..'z' || it in 'A'..'Z' || it == '-' } == true) cursor++
        val maybeStrategy = source.substring(wordStart, cursor).lowercase()
        val strategy = if (maybeStrategy in roundStrategies && consume(',')) {
            maybeStrategy
        } else {
            cursor = saved
            "nearest"
        }
        val a = sum(depth) ?: return null
        val b = if (consume(',')) sum(depth) ?: return null else Quantity(1.0, a.lengthPower)
        if (a.lengthPower != b.lengthPower) return null
        val step = abs(b.value)
        if (step == 0.0 || !step.isFinite()) return Quantity(Double.NaN, a.lengthPower)
        val ratio = a.value / step
        val rounded = when (strategy) {
            "up" -> ceil(ratio) * step
            "down" -> floor(ratio) * step
            "to-zero" -> truncate(ratio) * step
            else -> {
                val lower = floor(ratio)
                val upper = ceil(ratio)
                (if (ratio - lower < upper - ratio) lower else upper) * step
            }
        }
        return Quantity(rounded, a.lengthPower)
    }

    private fun moduloFn(depth: Int, isMod: Boolean): Quantity? {
        val a = sum(depth) ?: return null
        if (!consume(',')) return null
        val b = sum(depth) ?: return null
        if (a.lengthPower != b.lengthPower) return null
        if (b.value == 0.0 || !a.value.isFinite()) return Quantity(Double.NaN, a.lengthPower)
        val result = if (isMod) a.value - floor(a.value / b.value) * b.value else a.value % b.value
        return Quantity(result, a.lengthPower)
    }

    private fun trigFn(depth: Int, name: String): Quantity? {
        // Accept dimensionless radians or explicit angle units (deg/rad/grad/turn) inside trig functions.
        val radians = parseTrigAngleRadians(depth) ?: return null
        val value = when (name) {
            "sin" -> sin(radians)
            "cos" -> cos(radians)
            else -> tan(radians)
        }
        return Quantity(value, 0)
    }

    private fun parseTrigAngleRadians(depth: Int): Double? {
        val quantity = if (angleMode) {
            sum(depth) ?: return null
        } else {
            val nested = CssMathParser(source, angleMode = true, resolve = trigAngleResolve, cursor = cursor)
            val result = nested.sum(depth) ?: return null
            cursor = nested.cursor
            result
        }
        return when (quantity.lengthPower) {
            1 -> quantity.value * PI / 180.0
            0 -> quantity.value
            else -> null
        }
    }

    private fun inverseTrigFn(depth: Int, name: String): Quantity? {
        val arg = sum(depth) ?: return null
        if (arg.lengthPower != 0) return null
        val radians = when (name) {
            "asin" -> asin(arg.value)
            "acos" -> acos(arg.value)
            else -> atan(arg.value)
        }
        return if (angleMode) Quantity(radians * 180.0 / PI, 1) else Quantity(radians, 0)
    }

    private fun atan2Fn(depth: Int): Quantity? {
        val y = sum(depth) ?: return null
        if (!consume(',')) return null
        val x = sum(depth) ?: return null
        if (y.lengthPower != x.lengthPower) return null
        val radians = atan2(y.value, x.value)
        return if (angleMode) Quantity(radians * 180.0 / PI, 1) else Quantity(radians, 0)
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

private val roundStrategies = setOf("nearest", "up", "down", "to-zero")
