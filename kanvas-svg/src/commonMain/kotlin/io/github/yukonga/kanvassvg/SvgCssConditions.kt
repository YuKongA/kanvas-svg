package io.github.yukonga.kanvassvg

internal fun matchesCssMedia(source: String, viewport: SvgViewport?, darkMode: Boolean): Boolean {
    if (source.isBlank()) return true
    val list = CssCursor(source)
    val conditions = CssConditions { function, value ->
        if (function != null) Truth.Unknown else mediaFeature(value.lowercase(), viewport, darkMode)
    }
    while (!list.ended) {
        val query = list.until(",").trim()
        if (query.isNotEmpty() && conditions.mediaQuery(query)) return true
        list.take()
    }
    return false
}

internal fun matchesCssSupports(source: String, supports: (String?, String) -> Boolean): Boolean =
    CssConditions { function, value -> truth(supports(function, value)) }.condition(source) == Truth.Yes

// Unknown features (including dimensions during intrinsic sizing) stay unknown under negation.
// A null result denotes invalid syntax, which invalidates the entire condition.
private enum class Truth {
    No, Unknown, Yes;

    operator fun not(): Truth = when (this) {
        No -> Yes
        Unknown -> Unknown
        Yes -> No
    }
}

private fun truth(value: Boolean) = if (value) Truth.Yes else Truth.No

private class CssConditions(private val feature: (String?, String) -> Truth) {
    fun mediaQuery(source: String): Boolean {
        val cursor = CssCursor(source)
        val modifier = cursor.name()?.lowercase() ?: return condition(source) == Truth.Yes
        val negate = modifier == "not"
        val type = if (negate || modifier == "only") {
            if (!cursor.skipSpace()) return false
            if (negate && cursor.peek() == '(') return condition(source) == Truth.Yes
            cursor.name()?.lowercase() ?: return false
        } else modifier
        if (type == "and" || type == "or" || type == "only" || type == "not") return false
        var result = truth(type == "all" || type == "screen")
        if (!cursor.ended) {
            if (!cursor.skipSpace() || !cursor.name().equals("and", true) || !cursor.skipSpace()) return false
            val rest = condition(source.substring(cursor.position), allowOr = false) ?: return false
            result = minOf(result, rest)
        }
        return (if (negate) !result else result) == Truth.Yes
    }

    fun condition(source: String, depth: Int = 0, allowOr: Boolean = true): Truth? {
        if (depth >= 24) return null
        val cursor = CssCursor(source)
        var function = cursor.name()?.lowercase()
        val negate = function == "not"
        if (negate) {
            if (!cursor.skipSpace()) return null
            function = cursor.name()?.lowercase()
        }
        var result = term(cursor, function, depth) ?: return null
        var operator: String? = null
        while (!cursor.ended) {
            if (negate) return null
            cursor.skipSpace()
            val next = cursor.name()?.lowercase() ?: return null
            if (next != "and" && (next != "or" || !allowOr)) return null
            if (operator != null && operator != next || !cursor.skipSpace()) return null
            operator = next
            val right = term(cursor, cursor.name()?.lowercase(), depth) ?: return null
            result = if (next == "and") minOf(result, right) else maxOf(result, right)
        }
        return if (negate) !result else result
    }

    private fun term(cursor: CssCursor, function: String?, depth: Int): Truth? {
        if (cursor.take() != '(') return null
        val body = cursor.until(")").trim()
        if (cursor.take() != ')') return null
        if (function != null) return feature(function, body)
        if (body.isEmpty()) return null
        val inner = CssCursor(body)
        val head = inner.name()
        if (body.startsWith('(') || head.equals("not", true)) return condition(body, depth + 1)
        if (inner.peek() == '(') {
            // A function may start a nested condition or be a length on the left of a range.
            inner.until("<>=")
            if (inner.ended) return condition(body, depth + 1)
        }
        return feature(null, body)
    }
}

private fun mediaFeature(source: String, viewport: SvgViewport?, darkMode: Boolean): Truth {
    val cursor = CssCursor(source)
    val left = cursor.until(":<>=").trimEnd()
    if (cursor.ended) return when (left) {
        "prefers-color-scheme", "color-gamut", "dynamic-range" -> Truth.Yes
        "scripting", "hover", "any-hover", "pointer", "any-pointer", "update",
        "prefers-reduced-motion", "prefers-contrast", "forced-colors" -> Truth.No
        "orientation" -> if (viewport == null) Truth.Unknown else Truth.Yes
        else -> mediaNumber(left, viewport)?.let { truth(it != 0.0) } ?: Truth.Unknown
    }
    if (cursor.peek() == ':') {
        cursor.take()
        val value = source.substring(cursor.position).trimStart()
        return when (left) {
            "prefers-color-scheme" -> when (value) {
                "light" -> truth(!darkMode)
                "dark" -> truth(darkMode)
                else -> Truth.Unknown
            }
            "orientation" -> {
                if (viewport == null) return Truth.Unknown
                when (value) {
                    "portrait" -> truth(viewport.cssHeight >= viewport.cssWidth)
                    "landscape" -> truth(viewport.cssHeight < viewport.cssWidth)
                    else -> Truth.Unknown
                }
            }
            "scripting" -> when (value) {
                "none" -> Truth.Yes
                "initial-only", "enabled" -> Truth.No
                else -> Truth.Unknown
            }
            "hover", "any-hover" -> when (value) {
                "none" -> Truth.Yes
                "hover" -> Truth.No
                else -> Truth.Unknown
            }
            "pointer", "any-pointer" -> when (value) {
                "none" -> Truth.Yes
                "coarse", "fine" -> Truth.No
                else -> Truth.Unknown
            }
            "update" -> when (value) {
                "none" -> Truth.Yes
                "slow", "fast" -> Truth.No
                else -> Truth.Unknown
            }
            "color-gamut" -> when (value) {
                "srgb" -> Truth.Yes
                "p3", "rec2020" -> Truth.No
                else -> Truth.Unknown
            }
            "dynamic-range" -> when (value) {
                "standard" -> Truth.Yes
                "high" -> Truth.No
                else -> Truth.Unknown
            }
            "prefers-reduced-motion" -> when (value) {
                "no-preference" -> Truth.Yes
                "reduce" -> Truth.No
                else -> Truth.Unknown
            }
            "prefers-contrast" -> when (value) {
                "no-preference" -> Truth.Yes
                "more", "less", "custom" -> Truth.No
                else -> Truth.Unknown
            }
            "forced-colors" -> when (value) {
                "none" -> Truth.Yes
                "active" -> Truth.No
                else -> Truth.Unknown
            }
            else -> when {
                left.startsWith("min-") -> compareMedia(left.drop(4), ">=", value, viewport)
                left.startsWith("max-") -> compareMedia(left.drop(4), "<=", value, viewport)
                else -> compareMedia(left, "=", value, viewport)
            }
        }
    }
    val first = comparison(cursor) ?: return Truth.Unknown
    val middle = cursor.until("<>=").trim()
    if (cursor.ended) {
        return if (mediaNumber(left, viewport) != null) compareMedia(left, first, middle, viewport)
        else compareMedia(middle, first, left, viewport, reverse = true)
    }
    val second = comparison(cursor) ?: return Truth.Unknown
    if (first[0] == '=' || first[0] != second[0]) return Truth.Unknown
    val right = source.substring(cursor.position).trimStart()
    val lower = compareMedia(middle, first, left, viewport, reverse = true)
    val upper = compareMedia(middle, second, right, viewport)
    if (lower == Truth.Unknown || upper == Truth.Unknown) return Truth.Unknown
    return minOf(lower, upper)
}

private fun comparison(cursor: CssCursor): String? {
    val op = cursor.take() ?: return null
    if (op == '=') return "="
    if (op != '<' && op != '>') return null
    if (cursor.peek() != '=') return op.toString()
    cursor.take()
    return "$op="
}

private fun mediaNumber(name: String, viewport: SvgViewport?): Double? = when (name) {
    "width" -> viewport?.cssWidth?.toDouble()
    "height" -> viewport?.cssHeight?.toDouble()
    "aspect-ratio" -> viewport?.let { it.cssWidth.toDouble() / it.cssHeight }
    "color" -> 8.0
    "color-index", "monochrome" -> 0.0
    "resolution" -> 1.0
    else -> null
}

private fun compareMedia(name: String, op: String, raw: String, viewport: SvgViewport?, reverse: Boolean = false): Truth {
    val actual = mediaNumber(name, viewport) ?: return Truth.Unknown
    val expected = when (name) {
        "width", "height" -> {
            if ('%' in raw || !validGeometryLength(raw, nonNegative = false, cssUnits = true)) return Truth.Unknown
            svgLength(raw, 0f, Float.NaN, viewport = viewport).toDouble()
        }
        "aspect-ratio" -> {
            val width = raw.substringBefore('/').trimEnd().toDoubleOrNull() ?: return Truth.Unknown
            val height = raw.substringAfter('/', "1").trimStart().toDoubleOrNull() ?: return Truth.Unknown
            if (width < 0.0 || height <= 0.0) return Truth.Unknown
            width / height
        }
        "resolution" -> when {
            raw.endsWith("dppx") -> raw.dropLast(4).toDoubleOrNull()
            raw.endsWith("dpi") -> raw.dropLast(3).toDoubleOrNull()?.div(96.0)
            raw.endsWith("dpcm") -> raw.dropLast(4).toDoubleOrNull()?.times(2.54)?.div(96.0)
            raw.endsWith('x') -> raw.dropLast(1).toDoubleOrNull()
            else -> null
        }
        else -> raw.toIntOrNull()?.toDouble()
    } ?: return Truth.Unknown
    if (!expected.isFinite()) return Truth.Unknown
    val a = if (reverse) expected else actual
    val b = if (reverse) actual else expected
    return truth(when (op) {
        "<" -> a < b
        "<=" -> a <= b
        ">" -> a > b
        ">=" -> a >= b
        else -> a == b
    })
}
