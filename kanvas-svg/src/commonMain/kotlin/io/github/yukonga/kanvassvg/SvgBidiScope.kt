package io.github.yukonga.kanvassvg

internal class SvgBidiScope private constructor(
    val parent: SvgBidiScope?,
    val open: String,
    val close: String,
    val overrideDirection: Boolean? = null,
) {
    val depth: Int = (parent?.depth ?: 0) + 1

    companion object {
        fun resolve(style: SvgStyle, parent: SvgBidiScope?, block: Boolean): SvgBidiScope? {
            val rtl = style.isRightToLeftText()
            return when (style["unicode-bidi"]) {
                "embed" -> if (block) parent else SvgBidiScope(parent, if (rtl) "\u202B" else "\u202A", "\u202C")
                "isolate" -> if (block) parent else SvgBidiScope(parent, if (rtl) "\u2067" else "\u2066", "\u2069")
                "bidi-override" -> SvgBidiScope(parent, if (rtl) "\u202E" else "\u202D", "\u202C", rtl)
                "isolate-override" -> if (block) {
                    SvgBidiScope(parent, if (rtl) "\u202E" else "\u202D", "\u202C", rtl)
                } else {
                    SvgBidiScope(parent, if (rtl) "\u2068\u202E" else "\u2068\u202D", "\u202C\u2069", rtl)
                }
                "plaintext" -> if (block) parent else SvgBidiScope(parent, "\u2068", "\u2069")
                else -> parent
            }
        }
    }
}

/** A bidi-only string. Its synthetic controls never enter shaping, wrapping or SVG position lists. */
internal class SvgBidiInput(val text: String, private val offsets: IntArray) {
    fun offset(index: Int): Int = offsets[index]

    fun firstAtOrAfter(offset: Int, from: Int): Int {
        var low = from
        var high = offsets.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (offsets[middle] < offset) low = middle + 1 else high = middle
        }
        return low
    }
}

internal fun svgBidiInput(
    source: CharSequence, first: Int, after: Int, offsetAt: (Int) -> Int, scopeAt: (Int) -> SvgBidiScope?,
): SvgBidiInput? {
    if ((first until after).none { scopeAt(it) != null }) return null
    val input = StringBuilder(offsetAt(after) - offsetAt(first))
    val offsets = IntArray(after - first)
    var current: SvgBidiScope? = null
    for (index in first until after) {
        val scope = scopeAt(index)
        if (scope !== current) {
            input.switchBidiScope(current, scope)
            current = scope
        }
        offsets[index - first] = input.length
        input.append(source, offsetAt(index), offsetAt(index + 1))
    }
    input.switchBidiScope(current, null)
    return SvgBidiInput(input.toString(), offsets)
}

internal inline fun <T> svgBidiVisualOrder(
    logical: List<T>, levelOf: (T) -> Int, boundaryBefore: (T) -> Int,
): List<T> {
    if (logical.size < 2) return logical
    var highest = 0
    var lowestOdd = Int.MAX_VALUE
    for (piece in logical) {
        val level = levelOf(piece)
        highest = maxOf(highest, level)
        if (level and 1 != 0) lowestOdd = minOf(lowestOdd, level)
    }
    if (lowestOdd == Int.MAX_VALUE) return logical

    val visual = logical.toMutableList()
    for (level in highest downTo lowestOdd) {
        var index = 0
        while (index < visual.size) {
            if (levelOf(visual[index]) < level) {
                index++
                continue
            }
            val start = index++
            // Earlier reversals only crossed boundaries at higher levels, so their positions can stay fixed.
            while (index < visual.size && levelOf(visual[index]) >= level && boundaryBefore(logical[index]) >= level) index++
            if (index - start > 1) visual.subList(start, index).reverse()
        }
    }
    return visual
}

internal inline fun <T> svgBidiLineVisualOrder(
    logical: List<T>, alignmentEnd: Int, rtl: Boolean, offsetOf: (T) -> Int,
    levelOf: (T) -> Int, boundaryBefore: (T) -> Int,
): List<T> {
    if (alignmentEnd == logical.size) return svgBidiVisualOrder(logical, levelOf, boundaryBefore)
    val trailing = offsetOf(logical[alignmentEnd])
    val paragraphLevel = if (rtl) 1 else 0
    // UAX #9 L1 resets trailing whitespace to the paragraph level at each line break.
    return svgBidiVisualOrder(logical,
        { if (offsetOf(it) < trailing) levelOf(it) else paragraphLevel },
        { if (offsetOf(it) < trailing) boundaryBefore(it) else Int.MAX_VALUE },
    )
}

private fun StringBuilder.switchBidiScope(from: SvgBidiScope?, to: SvgBidiScope?) {
    if (from === to) return
    when {
        from != null && from.depth >= (to?.depth ?: 0) -> {
            append(from.close)
            switchBidiScope(from.parent, to)
        }
        to != null -> {
            switchBidiScope(from, to.parent)
            append(to.open)
        }
    }
}
