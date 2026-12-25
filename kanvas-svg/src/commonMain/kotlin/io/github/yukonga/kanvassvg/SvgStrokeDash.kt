package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Path

// Keep finite phases in author units until after reducing them modulo the entire (even) cycle.
internal class SvgStrokeDash(
    val intervals: FloatArray,
    val phase: Float,
    val initialIndex: Int,
    val initialRemaining: Double,
    val infiniteGap: Boolean,
) {
    val startsWithCap = initialIndex % 2 == 0
    val hasPointDashes = startsWithCap && initialRemaining == 0.0 || intervals.indices.any {
        it % 2 == 0 && intervals[it] == 0f
    }
}

internal fun validStrokeDashArray(value: String) = scanStrokeDash(value.trim()) {
    validGeometryLength(it, nonNegative = true)
}

private inline fun scanStrokeDash(source: String, accept: (String) -> Boolean): Boolean {
    if (source.isEmpty()) return false
    var start = 0
    while (start < source.length) {
        var end = start
        var depth = 0
        while (end < source.length) {
            val c = source[end]
            if (depth == 0 && (c == ',' || c.isWhitespace())) break
            when (c) {
                '(' -> depth++
                ')' -> if (--depth < 0) return false
            }
            end++
        }
        if (depth != 0 || start == end || !accept(source.substring(start, end))) return false
        start = end
        while (start < source.length && source[start].isWhitespace()) start++
        if (source.getOrNull(start) == ',') {
            start++
            while (start < source.length && source[start].isWhitespace()) start++
            if (start == source.length) return false
        }
    }
    return true
}

internal fun svgStrokeDash(
    style: SvgStyle, viewport: SvgViewport, fontSize: Float, path: Path, authorLength: Double?,
): SvgStrokeDash? {
    val source = style["stroke-dasharray"]?.trim() ?: return null
    if (source.equals("none", true)) return null
    val diagonal = viewport.diagonal
    var intervals = FloatArray(4)
    var count = 0
    var cycle = 0.0
    val valid = scanStrokeDash(source) { token ->
        val length = svgGeometrySize(token, diagonal, -1f, fontSize, viewport)
        if (length < 0f) return null
        require(count < SVG_MAX_WORK) { "SVG dash list exceeds limits" }
        if (count == intervals.size) intervals = intervals.copyOf(count * 2)
        intervals[count++] = length
        cycle += length
        true
    }
    if (!valid || cycle == 0.0) return null
    val offset = svgLength(style["stroke-dashoffset"], diagonal, 0f, fontSize, viewport)
    // An infinite offset has no phase within the infinite cycle. Render a continuous stroke
    // as in the SVG pathLength=0 reftest, rather than deriving a gap from a finite ratio.
    if (authorLength == 0.0 && offset != 0f) return null
    if (count % 2 != 0) {
        intervals = intervals.copyOf(count * 2)
        intervals.copyInto(intervals, count, 0, count)
        count *= 2
        cycle *= 2
    } else if (count != intervals.size) intervals = intervals.copyOf(count)

    val phase = offset.toDouble().mod(cycle)
    var index = 0
    var before = 0.0
    while (index < count - 1 && before + intervals[index] < phase) before += intervals[index++]
    val remaining = before + intervals[index] - phase
    val scale = when {
        authorLength == null -> 1.0
        authorLength == 0.0 -> Double.POSITIVE_INFINITY
        else -> path.measuredLength() / authorLength
    }
    if (scale == 0.0 || !scale.isFinite() || cycle * scale > Float.MAX_VALUE) {
        // At an exact boundary a cap can remain at distance zero even when the body is in a gap.
        var body = index
        var cap: Int? = null
        if (remaining == 0.0) {
            do {
                if (body % 2 == 0) cap = body
                body = (body + 1) % count
            } while (intervals[body] == 0f)
        }
        if (body % 2 == 0) return null
        return SvgStrokeDash(intervals, 0f, cap ?: body, if (cap != null) 0.0 else Double.POSITIVE_INFINITY, true)
    }
    if (scale != 1.0) {
        for (i in intervals.indices) intervals[i] = (intervals[i] * scale).toFloat()
        require(intervals.any { it > 0f }) { "SVG dash interval below coordinate resolution" }
    }
    return SvgStrokeDash(intervals, (phase * scale).toFloat(), index, remaining * scale, false)
}
