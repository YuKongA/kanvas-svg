package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Canvas
import io.github.yukonga.kanvassvg.graphics.Paint
import io.github.yukonga.kanvassvg.graphics.Path
import io.github.yukonga.kanvassvg.graphics.RectF

internal const val MAX_TEXT_CHARACTERS = 8_192

internal class SvgTextPositions(
    node: SvgNode, viewport: SvgViewport, fontSize: Float, val parent: SvgTextPositions?, positioned: Boolean,
) {
    val x = textPositionList(node["x"], viewport.width, fontSize, viewport)
    val y = textPositionList(node["y"], viewport.height, fontSize, viewport)
    val dx = if (positioned) textPositionList(node["dx"], viewport.width, fontSize, viewport) else emptyTextPositionList
    val dy = if (positioned) textPositionList(node["dy"], viewport.height, fontSize, viewport) else emptyTextPositionList
    val rotate = if (positioned) textPositionList(node["rotate"], 0f, fontSize, viewport, unitless = true) else emptyTextPositionList
    val isEmpty: Boolean get() = x.isEmpty() && y.isEmpty() && dx.isEmpty() && dy.isEmpty() && rotate.isEmpty()
    var index = 0
}

private val emptyTextPositionList = FloatArray(0)

private fun textPositionList(value: String?, relative: Float, fontSize: Float, viewport: SvgViewport, unitless: Boolean = false): FloatArray {
    if (value == null) return emptyTextPositionList
    val source = value.trim(' ', '\t', '\r', '\n')
    if (source.isEmpty()) return emptyTextPositionList
    var positions = FloatArray(4)
    var count = 0
    var start = 0
    while (start < source.length) {
        var end = start
        var depth = 0
        while (end < source.length) {
            val char = source[end]
            if (depth == 0 && (char == ',' || char.isTextPositionSpace())) break
            when (char) {
                '(' -> depth++
                ')' -> if (--depth < 0) return emptyTextPositionList
            }
            end++
        }
        if (depth != 0 || start == end) return emptyTextPositionList
        val token = source.substring(start, end)
        if (token.first().isWhitespace() || token.last().isWhitespace()) return emptyTextPositionList
        if (unitless && token.last() !in '0'..'9' && token.last() != '.') return emptyTextPositionList
        val position = svgLength(token, relative, Float.NaN, fontSize, viewport)
        if (position.isNaN()) return emptyTextPositionList
        require(count < MAX_TEXT_CHARACTERS) { "SVG text position list exceeds its limit" }
        if (count == positions.size) positions = positions.copyOf(count * 2)
        positions[count++] = position

        start = end
        while (start < source.length && source[start].isTextPositionSpace()) start++
        if (source.getOrNull(start) == ',') {
            start++
            while (start < source.length && source[start].isTextPositionSpace()) start++
            if (start == source.length) return emptyTextPositionList
        }
    }
    return if (count == positions.size) positions else positions.copyOf(count)
}

private fun Char.isTextPositionSpace(): Boolean = this == ' ' || this == '\t' || this == '\r' || this == '\n'

internal class SvgTextOpacityGroup(val alpha: Float, val linear: Boolean)

internal interface SvgTextRun {
    val path: Path
    val style: SvgStyle
    val opacityGroups: List<SvgTextOpacityGroup>
    val textClip: SvgTextClip? get() = null
    val fontGraphics: SvgFontGraphics? get() = null
    val colorGlyphBounds: RectF?
    val positionedGlyphBounds: RectF?

    fun drawPositionedGlyphs(canvas: Canvas, paint: Paint)
    fun drawColorGlyphs(canvas: Canvas, alpha: Int)
    fun close() = Unit
}

internal interface SvgTextClip {
    fun apply(canvas: Canvas)
    fun intersect(path: Path, bounds: RectF)

    fun attach(runs: MutableList<SvgTextRun>, from: Int) {
        for (index in from until runs.size) {
            val run = runs[index]
            runs[index] = object : SvgTextRun by run {
                override val textClip = this@SvgTextClip
            }
        }
    }
}

internal class SvgTextInlineClip(anchor: Float, private val width: Float, alignment: String?, rtl: Boolean, angle: Float) : SvgTextClip {
    private val vertical = angle != 0f
    private val start = anchor - when (alignment) {
        "middle" -> width * 0.5f
        "end" -> if (rtl) 0f else width
        else -> if (rtl) width else 0f
    }
    private val low = if (angle < 0f) -(start + width) else start
    private val high = if (angle < 0f) -start else start + width

    fun overflows(lineStart: Float, lineWidth: Float, rtl: Boolean): Boolean =
        if (rtl) lineStart < start else lineStart + lineWidth > start + width

    inline fun ellipsisPosition(
        lineStart: Float, markerWidth: Float, rtl: Boolean, size: Int,
        collapsibleSpace: (Int) -> Boolean, advance: (Int) -> Float,
    ): Float? {
        if (markerWidth <= 0f || markerWidth >= width) return null
        var edge = lineStart
        var position: Float? = null
        val end = start + width
        for (index in 0 until size) {
            val next = edge + advance(index)
            if (next > edge && next <= end && edge >= start && !collapsibleSpace(index)) {
                if (rtl && edge - markerWidth >= start) return edge - markerWidth
                if (!rtl && next + markerWidth <= end) position = next
            }
            edge = next
        }
        return position
    }

    override fun apply(canvas: Canvas) {
        val bounds = canvas.clipBounds
        if (vertical) canvas.clipRect(bounds.left.toFloat(), low, bounds.right.toFloat(), high)
        else canvas.clipRect(low, bounds.top.toFloat(), high, bounds.bottom.toFloat())
    }

    override fun intersect(path: Path, bounds: RectF) {
        if (path.isEmpty) return
        val box = Path()
        if (vertical) box.addRect(bounds.left, low, bounds.right, high, Path.Direction.CW)
        else box.addRect(low, bounds.top, high, bounds.bottom, Path.Direction.CW)
        path.op(box, Path.Op.INTERSECT)
    }
}

internal class SvgTextPath(val path: Path, val declaredLength: Double?, val singleClosedSubpath: Boolean)

internal class SvgTextPathCache<T : Any>(
    private val pathForId: (SvgNode) -> SvgTextPath?,
    private val create: (SvgTextPath) -> T,
) {
    private data class Key(val value: String, val inline: Boolean, val xmlBase: SvgXmlBase? = null)
    private val curves = HashMap<Key, T?>()

    fun resolve(node: SvgNode): T? {
        val data = node["path"]
        if (data != null) {
            val inline = resolve(Key(data, inline = true)) { svgInlineTextPath(data) }
            if (inline != null) return inline
        }
        val href = node["href"] ?: return null
        return resolve(Key(href, inline = false, xmlBase = node.xmlBase)) { pathForId(node) }
    }

    private inline fun resolve(key: Key, path: () -> SvgTextPath?): T? {
        val cached = curves[key]
        if (cached != null || key in curves) return cached
        return path()?.let(create).also { curves[key] = it }
    }

    fun forEachCurve(action: (T) -> Unit) {
        for (curve in curves.values) if (curve != null) action(curve)
    }
}

internal fun svgTextPathOffset(value: String?, measured: Float, declared: Double?, fontSize: Float, viewport: SvgViewport): Float {
    val source = value?.trim() ?: return 0f
    val scale = declared?.let { measured / it } ?: 1.0
    if (source.endsWith(')')) return svgLengthMath(source, measured, fontSize, viewport, scale)?.toFloat() ?: 0f
    val offset = svgLength(source, measured, fontSize = fontSize, viewport = viewport)
    if (offset == 0f || source.endsWith('%')) return offset
    return (offset * scale).toFloat()
}

internal fun SvgStyle.preservesTextBreaks(): Boolean = when (get("white-space-collapse")) {
    "preserve", "preserve-breaks", "break-spaces" -> true
    else -> false
}

internal fun SvgStyle.preservesTextSpaces(): Boolean = when (get("white-space-collapse")) {
    "preserve", "preserve-spaces", "break-spaces" -> true
    "collapse" -> !hasWhiteSpaceCollapseDeclaration() && get("xml:space") == "preserve"
    else -> false
}

private val firstLetterPunctuation by lazy { Regex("\\p{P}") }
private val firstLetterNotSuffix by lazy { Regex("[\\p{Ps}\\p{Pd}]") }
private val firstLetterSpace by lazy { Regex("\\p{Zs}") }
private val firstLetterBase by lazy { Regex("[\\p{L}\\p{N}\\p{S}]") }
private val firstLetterMark by lazy { Regex("\\p{M}") }

internal inline fun <T, S : Any> applySvgFirstLetter(
    node: SvgNode, styles: SvgStyles, text: CharSequence, characters: List<T>,
    offset: (T) -> Int, hasLineBreak: (T) -> Boolean, scope: (T) -> S,
    style: (S) -> SvgStyle, restyle: (S, SvgStyle) -> S, assign: (T, S) -> Unit,
) {
    if (!styles.hasFirstLetterRules) return
    var start = 0
    while (start < characters.size) {
        val character = characters[start]
        if (hasLineBreak(character)) return
        if (!text[offset(character)].isWhitespace()) break
        start++
    }
    if (start == characters.size) return
    val firstStyle = styles.firstLetter(node, style(scope(characters[start]))) ?: return
    var lineEnd = start + 1
    while (lineEnd < characters.size && !hasLineBreak(characters[lineEnd])) lineEnd++
    val line = if (lineEnd == characters.size) text.toString() else text.subSequence(0, offset(characters[lineEnd])).toString()
    val end = svgFirstLetterEnd(line, offset(characters[start])) ?: return
    var original = scope(characters[start])
    var replacement = restyle(original, firstStyle)
    for (index in start until lineEnd) {
        val character = characters[index]
        if (offset(character) >= end) break
        val current = scope(character)
        if (current !== original) {
            original = current
            replacement = styles.firstLetter(node, style(current))?.let { restyle(current, it) } ?: current
        }
        assign(character, replacement)
    }
}

internal fun svgFirstLetterEnd(text: String, offset: Int): Int? {
    fun next(index: Int): Int = index + if (text[index].isHighSurrogate() && text.getOrNull(index + 1)?.isLowSurrogate() == true) 2 else 1
    var end = offset
    if (firstLetterPunctuation.matchesAt(text, end)) {
        do {
            end = next(end)
        } while (end < text.length && (firstLetterPunctuation.matchesAt(text, end) ||
                text[end] != '\u3000' && firstLetterSpace.matchesAt(text, end)))
    }
    if (end == text.length || !firstLetterBase.matchesAt(text, end)) return null
    fun following(index: Int): Char = text.getOrElse(index + 1) { '\u0000' }
    val regionalIndicator = text[end] == '\uD83C' && following(end) in '\uDDE6'..'\uDDFF'
    end = next(end)
    if (regionalIndicator && text.getOrNull(end) == '\uD83C' && following(end) in '\uDDE6'..'\uDDFF') end += 2
    while (end < text.length) {
        end = when {
            firstLetterMark.matchesAt(text, end) -> next(end)
            text[end] == '\uD83C' && following(end) in '\uDFFB'..'\uDFFF' -> end + 2
            text[end] == '\u200D' && firstLetterBase.matchesAt(text, end + 1) -> next(end + 1)
            else -> break
        }
    }
    var cursor = end
    while (cursor < text.length) {
        if (firstLetterPunctuation.matchesAt(text, cursor) && !firstLetterNotSuffix.matchesAt(text, cursor)) {
            cursor = next(cursor)
            end = cursor
        } else if (text[cursor] != '\u3000' && !isSvgWordSeparator(text, cursor) && firstLetterSpace.matchesAt(text, cursor)) {
            cursor = next(cursor)
        } else break
    }
    return end
}

internal fun isSvgTextIndentation(text: String): Boolean =
    text.any { it == '\r' || it == '\n' } && text.all { it == ' ' || it == '\t' || it == '\r' || it == '\n' }

internal fun svgJoinsCollapsedSegmentBreak(before: CharSequence, after: CharSequence, offset: Int, language: String?): Boolean {
    if (before.last() == '\u200B' || after[offset] == '\u200B') return true
    if (!usesChineseOrJapaneseScript(language)) return false
    var left = before.lastIndex
    if (before[left].isLowSurrogate() && left > 0 && before[left - 1].isHighSurrogate()) left--
    return isChineseOrJapaneseLetter(before, left) && isChineseOrJapaneseLetter(after, offset)
}

private fun isChineseOrJapaneseLetter(text: CharSequence, offset: Int): Boolean {
    val char = text[offset]
    // Restrict the context to Han and kana: Hangul, Latin and emoji can be space-separated words.
    if (char in '\u3041'..'\u30FA' || char in '\u31F0'..'\u31FF' || char in '\u3400'..'\u9FFF' ||
        char in '\uF900'..'\uFAFF' || char == '\u3005' || char == '\u3007'
    ) return true
    return char in '\uD840'..'\uD88F' && text.getOrNull(offset + 1)?.isLowSurrogate() == true &&
        isSvgIdeographicLineBreak(text, offset)
}

internal fun isSvgWordSeparator(text: CharSequence, offset: Int): Boolean = when (text[offset]) {
    ' ', '\u00A0', '\u1361' -> true
    '\uD800' -> when (text.getOrNull(offset + 1)) {
        '\uDD00', '\uDD01', '\uDF9F' -> true
        else -> false
    }
    '\uD802' -> text.getOrNull(offset + 1) == '\uDD1F'
    else -> false
}

internal fun SvgStyle.textLineAdvance(fontSize: Float): Float {
    val value = get("line-height")
    val length = value?.toFloatOrNull()?.times(fontSize) ?: svgLength(value, fontSize, fontSize * 1.2f, fontSize)
    return length.takeIf { it.isFinite() && it >= 0f } ?: fontSize * 1.2f
}

internal fun svgTypographicCenter(ascent: Int, descent: Int, unitsPerEm: Int, size: Float): Float? =
    if (ascent <= 0 || descent > 0 || unitsPerEm <= 0) null else (ascent + descent) * 0.5f * size / unitsPerEm

internal fun SvgStyle.textBaselineShift(fontSize: Float, parentFontSize: Float): Float = when (val value = get("baseline-shift")) {
    null, "baseline" -> 0f
    "sub" -> -parentFontSize * 0.2f
    "super" -> parentFontSize * 0.35f
    else -> svgLength(value, if (value.endsWith('%')) textLineAdvance(fontSize) else 0f, fontSize = fontSize)
}

internal fun SvgStyle.isRightToLeftText(): Boolean =
    get("direction") == "rtl" || get("writing-mode") == "rl-tb" || get("writing-mode") == "rl"

internal fun SvgStyle.sidewaysTextAngle(): Float = when (get("writing-mode")) {
    "sideways-rl" -> 90f
    "sideways-lr" -> -90f
    "vertical-rl", "vertical-lr", "tb", "tb-rl" -> when (get("text-orientation")) {
        "sideways", "sideways-right", "upright" -> 90f
        "mixed" -> 90f
        else -> 0f
    }
    else -> 0f
}

internal fun SvgStyle.allowsSoftTextWrap(): Boolean = get("text-wrap-mode") != "nowrap"

internal fun SvgStyle.textWrapWidth(inlineExtent: Float, viewport: SvgViewport): Float? {
    val font = svgLength(get("font-size"), 16f, 16f)
    return svgLength(get("inline-size"), inlineExtent, fontSize = font, viewport = viewport).takeIf { it > 0f }
}

internal enum class SvgTextBreakClass {
    Other, EastAsian, OpeningPunctuation, ClosingPunctuation, NonStarter, InfixPunctuation, ZeroWidthSpace, NoBreak,
    BreakAfter, BreakBoth, Alphanumeric, CombiningMark, RegionalIndicator, Emoticon,
    LooseEastAsian, CjkHyphen, CjkCenteredPunctuation, CjkPrefix, CjkSuffix, Inseparable,
}

private fun Char.isHangulLeadingJamo(): Boolean = this in '\u1100'..'\u115F' || this in '\uA960'..'\uA97C'

internal fun svgTextBreakClassifier(text: CharSequence): (Int) -> SvgTextBreakClass {
    var continuations: BooleanArray? = null
    var index = 0
    var firstIndicator = false
    while (index < text.length) {
        if (isRegionalIndicator(text, index)) {
            if (firstIndicator) {
                val pairs = continuations ?: BooleanArray(text.length).also { continuations = it }
                pairs[index] = true
            }
            firstIndicator = !firstIndicator
            index += 2
        } else {
            firstIndicator = false
            index++
        }
    }
    return { offset ->
        if (continuations?.get(offset) == true) SvgTextBreakClass.CombiningMark else svgTextBreakClass(text, offset)
    }
}

internal fun allowsSvgBreakAtPieceBoundary(text: CharSequence, offset: Int): Boolean =
    !svgTextKeepsZwjTogether(text, offset) && !svgTextHasSpanningMarkBefore(text, offset)

/** A spanning diacritic can be inside the preceding glyph cluster, not a separate piece. */
private fun svgTextHasSpanningMarkBefore(text: CharSequence, offset: Int): Boolean {
    var index = offset
    while (index > 0) {
        val unit = text[--index]
        if (unit < '\u0300') return false
        if (unit.isLowSurrogate() && index > 0 && text[index - 1].isHighSurrogate()) {
            val high = text[--index]
            if (high == '\uD804' && unit == '\uDC7F' || high == '\uD81B' && unit == '\uDFE4') return true
            if (supplementaryBreakClass(text, index) != SvgTextBreakClass.CombiningMark) return false
        } else {
            if (unit.isSvgSpanningMark()) return true
            if (unit.category !in svgCombiningMarkCategories) return false
        }
    }
    return false
}

private fun Char.isSvgSpanningMark(): Boolean =
    this in '\u035C'..'\u0362' || this in "\u1AEB\u1DCD\u1DFC\uFE20\uFE22\uFE24\uFE26\uFE27\uFE29\uFE2B\uFE2D\uFE2E"

private val svgCombiningMarkCategories = setOf(
    CharCategory.NON_SPACING_MARK, CharCategory.ENCLOSING_MARK, CharCategory.COMBINING_SPACING_MARK,
)

private fun isRegionalIndicator(text: CharSequence, offset: Int): Boolean =
    text[offset] == '\uD83C' && text.getOrNull(offset + 1)?.let { it in '\uDDE6'..'\uDDFF' } == true

internal fun svgTextBreakClass(text: CharSequence, offset: Int): SvgTextBreakClass = when {
    text[offset].isLowSurrogate() && offset > 0 && text[offset - 1].isHighSurrogate() -> SvgTextBreakClass.CombiningMark
    text[offset] == '\u200B' -> SvgTextBreakClass.ZeroWidthSpace
    isRegionalIndicator(text, offset) -> SvgTextBreakClass.RegionalIndicator
    text[offset] == '\u2014' -> SvgTextBreakClass.BreakBoth
    text[offset] in "\u058A\u0F0B" -> SvgTextBreakClass.BreakAfter
    text[offset] in "-\u05BE\u2010" -> {
        var base = offset - 1
        while (base >= 0 && text[base].category == CharCategory.NON_SPACING_MARK) base--
        val before = text.getOrNull(base)
        val after = text.getOrNull(offset + 1)
        when {
            text[offset] == '\u2010' && before?.isDigit() == true -> SvgTextBreakClass.BreakAfter
            before == null || !before.isLetter() -> {
                if (text[offset] == '-') SvgTextBreakClass.Other else SvgTextBreakClass.NoBreak
            }
            before in '\u05D0'..'\u05F2' && (after == null || after !in '\u05D0'..'\u05F2') -> SvgTextBreakClass.NoBreak
            else -> SvgTextBreakClass.BreakAfter
        }
    }
    text[offset] in "\u2012\u2013\u2027\u205F\u3000" ||
        text[offset] in '\u2000'..'\u2006' || text[offset] in '\u2008'..'\u200A' -> SvgTextBreakClass.BreakAfter
    text[offset] in "\u00A0\u0F08\u0F0C\u0F12\u180E\u2007\u200D\u2011\u202F\u2060\uFEFF" -> SvgTextBreakClass.NoBreak
    text[offset] == '\u200C' || text[offset] == '\u3035' ||
        text[offset] == '\uDB40' && text.getOrNull(offset + 1)?.let { it in '\uDC20'..'\uDC7F' || it in '\uDD00'..'\uDDEF' } == true ||
        text[offset] == '\uD83C' && text.getOrNull(offset + 1)?.let { it in '\uDFFB'..'\uDFFF' } == true ->
        SvgTextBreakClass.CombiningMark
    text[offset] in '\u1160'..'\u11FF' || text[offset] in '\uD7B0'..'\uD7FF' -> SvgTextBreakClass.NonStarter
    text[offset].isHangulLeadingJamo() && offset > 0 && text[offset - 1].isHangulLeadingJamo() -> SvgTextBreakClass.NonStarter
    text[offset] in "⟦⟨⟪⟬⟮" -> SvgTextBreakClass.OpeningPunctuation
    text[offset] in "⟧⟩⟫⟭⟯" -> SvgTextBreakClass.NonStarter
    text[offset] in '\uFE35'..'\uFE44' -> {
        if (text[offset].code % 2 == 1) SvgTextBreakClass.OpeningPunctuation else SvgTextBreakClass.NonStarter
    }
    text[offset] in "([{（［｛【《〈「『〔〖〘〚｢\u301D\uFE17\uFE47" -> SvgTextBreakClass.OpeningPunctuation
    text[offset] in ",.:;\u066B\u066C" -> SvgTextBreakClass.InfixPunctuation
    text[offset] in "ぁぃぅぇぉっゃゅょゎゕゖァィゥェォッャュョヮヵヶーゝゞヽヾ々〻" ||
        text[offset] in '\u31F0'..'\u31FF' || text[offset] in '\uFF67'..'\uFF70' -> SvgTextBreakClass.LooseEastAsian
    text[offset] in "〜゠" -> SvgTextBreakClass.CjkHyphen
    text[offset] in "・：；･‼⁇⁈⁉！？" -> SvgTextBreakClass.CjkCenteredPunctuation
    // Unicode PR and PO characters of ambiguous, wide or fullwidth East Asian width.
    text[offset] in "¤±€№﹩＄￡￥￦" -> SvgTextBreakClass.CjkPrefix
    text[offset] in "°‰′″‵℃℉﹪％￠" -> SvgTextBreakClass.CjkSuffix
    text[offset] in '\u2024'..'\u2026' || text[offset] in "\u22EF\uFE19" -> SvgTextBreakClass.Inseparable
    text[offset] in ")]}!?/、。，．）］｝】》〉」』〕〗〙〛｡｣､" -> SvgTextBreakClass.ClosingPunctuation
    text[offset] in "\u05C6\u061B\u06D4\u07F9\u0F14\u2CF9\u2CFE\u2E2E\uA60E" ||
        text[offset] in '\u061D'..'\u061F' || text[offset] in '\u0F0D'..'\u0F11' ||
        text[offset] in '\u1802'..'\u1803' || text[offset] in '\u1808'..'\u1809' ||
        text[offset] in '\u1944'..'\u1945' || text[offset] in '\u2762'..'\u2763' ||
        text[offset] in '\u2E53'..'\u2E54' || text[offset] in '\uA876'..'\uA877' || text[offset] in '\uFE56'..'\uFE57' ||
        text[offset] in "\u301E\u301F\u303C" ||
        text[offset] in '\uFE10'..'\uFE16' || text[offset] in "\uFE18\uFE48" ||
        text[offset] in '\u309B'..'\u309C' || text[offset] in '\uFF9E'..'\uFF9F' -> SvgTextBreakClass.NonStarter
    text[offset] in "\u3003\u3004\u3006\u3007\u3012\u3013\u3030" ||
        text[offset] in '\u3020'..'\u3029' || text[offset] in '\u3031'..'\u3034' ||
        text[offset] in '\u3036'..'\u303A' || text[offset] in '\u303D'..'\u303F' ||
        text[offset] in '\uFE30'..'\uFE34' || text[offset] in '\uFE45'..'\uFE46' || text[offset] in '\uFE49'..'\uFE4F' ||
        text[offset] in 'ぁ'..'ゖ' || text[offset] in 'ァ'..'ヺ' || text[offset] in '가'..'힣' ||
        text[offset] in '\u2E80'..'\u2E99' || text[offset] in '\u2E9B'..'\u2EF3' ||
        text[offset] in '\u2F00'..'\u2FD5' || text[offset] in '\u2FF0'..'\u2FFF' ||
        text[offset] in '\u31C0'..'\u31E5' || text[offset] == '\u31EF' ||
        text[offset] in '\u3200'..'\u321E' || text[offset] in '\u3220'..'\u3247' || text[offset] in '\u3250'..'\u33FF' ||
        text[offset].isHangulLeadingJamo() ||
        text[offset] in '０'..'９' || text[offset] in 'Ａ'..'Ｚ' || text[offset] in 'ａ'..'ｚ' ||
        text[offset] in '\uFF66'..'\uFF9D' || text[offset] in '\u3400'..'\u4DBF' ||
        text[offset] in '\u4E00'..'\u9FFF' || text[offset] in '\uF900'..'\uFAFF' -> SvgTextBreakClass.EastAsian
    text[offset].isHighSurrogate() -> supplementaryBreakClass(text, offset)
    text[offset].isLetterOrDigit() || text[offset] in '\u3248'..'\u324F' -> SvgTextBreakClass.Alphanumeric
    text[offset].isSvgSpanningMark() || text[offset].category in svgCombiningMarkCategories -> SvgTextBreakClass.CombiningMark
    else -> SvgTextBreakClass.Other
}

internal fun SvgStyle.legacyVerticalGlyphAngle(): Int? {
    if (get("text-orientation") != "mixed") return null
    when (get("writing-mode")) {
        "vertical-rl", "vertical-lr", "tb", "tb-rl" -> Unit
        else -> return null
    }
    val angle = get("glyph-orientation-vertical")?.let(::svgAngleDegrees) ?: return null
    return ((angle.mod(360.0) + 45.0).toInt() / 90 * 90) % 360
}

internal fun SvgStyle.usesUprightVerticalOrientation(): Boolean = when (get("writing-mode")) {
    "vertical-rl", "vertical-lr", "tb", "tb-rl" -> when (get("text-orientation")) {
        "upright" -> true
        "mixed" -> legacyVerticalGlyphAngle()?.let { it % 180 == 0 } == true
        else -> false
    }
    else -> false
}

internal fun SvgStyle.usesMixedVerticalOrientation(): Boolean = when (get("writing-mode")) {
    "vertical-rl", "vertical-lr", "tb", "tb-rl" ->
        get("text-orientation") == "mixed" && get("glyph-orientation-vertical")?.let(::svgAngleDegrees) == null
    else -> false
}

internal fun SvgStyle.defaultTextBaseline(onPath: Boolean): String =
    if (!onPath && legacyVerticalGlyphAngle()?.let { it % 180 == 90 } == true) "central" else "alphabetic"

/** SVG keeps central coordinates for sideways glyphs while aligning the line on the alphabetic baseline. */
internal fun SvgStyle.usesCentralSidewaysPosition(): Boolean {
    when (get("writing-mode")) {
        "vertical-rl", "vertical-lr", "tb", "tb-rl" -> Unit
        else -> return false
    }
    when (get("text-orientation")) {
        "sideways", "sideways-right" -> Unit
        else -> return false
    }
    when (get("dominant-baseline")) {
        null, "auto", "use-script", "no-change", "reset-size" -> Unit
        else -> return false
    }
    return when (get("alignment-baseline")) {
        null, "auto", "baseline" -> true
        else -> false
    }
}

private fun supplementaryBreakClass(text: CharSequence, offset: Int): SvgTextBreakClass {
    val second = text.getOrNull(offset + 1)
    if (second == null || !second.isLowSurrogate()) return SvgTextBreakClass.Other
    val codePoint = 0x10000 + ((text[offset].code - 0xD800) shl 10) + second.code - 0xDC00
    return when (codePoint) {
        0x10AF6 -> SvgTextBreakClass.Inseparable
        in 0x115C4..0x115C5, 0x11C71 -> SvgTextBreakClass.NonStarter
        in 0x16FE0..0x16FE3, in 0x16FF2..0x16FF3 -> SvgTextBreakClass.NonStarter
        0x1B132, in 0x1B150..0x1B152, 0x1B155, in 0x1B164..0x1B167 -> SvgTextBreakClass.LooseEastAsian
        0x16FE4 -> SvgTextBreakClass.NoBreak
        0x1107F, in 0x16FF0..0x16FF1 -> SvgTextBreakClass.CombiningMark
        in 0x16FF4..0x16FF6, in 0x17000..0x18AFF, in 0x18D00..0x18D1E, in 0x18D80..0x18DF2,
        in 0x1B000..0x1B122, in 0x1B170..0x1B2FB,
        in 0x20000..0x2EE5D, in 0x2F800..0x2FA1F, in 0x30000..0x33479 -> SvgTextBreakClass.EastAsian
        in 0x18B00..0x18CD5, 0x18CFF -> SvgTextBreakClass.Alphanumeric
        in 0x1F600..0x1F64F -> SvgTextBreakClass.Emoticon
        else -> SvgTextBreakClass.Other
    }
}

internal fun svgAllowsLooseHyphenBreak(text: CharSequence, previous: Int, next: Int, treatPreviousAsIdeographic: Boolean): Boolean =
    (text[next] == '\u2010' || text[next] == '\u2013') &&
        (treatPreviousAsIdeographic || isSvgIdeographicLineBreak(text, previous))

private val chineseAndJapaneseScripts = arrayOf("Hant", "Hans", "Hani", "Hanb", "Bopo", "Jpan", "Hrkt", "Hira", "Kana")

private fun usesChineseOrJapaneseScript(language: String?): Boolean {
    if (language == null) return false
    val primaryEnd = language.indexOf('-').let { if (it < 0) language.length else it }
    if (primaryEnd < 2) return false
    var start = primaryEnd + 1
    var extlangs = 0
    while (start < language.length) {
        val end = language.indexOf('-', start).let { if (it < 0) language.length else it }
        val size = end - start
        if (size !in 3..4 || (start until end).any { language[it] !in 'a'..'z' && language[it] !in 'A'..'Z' }) break
        if (size == 4) return chineseAndJapaneseScripts.any { language.regionMatches(start, it, 0, 4, ignoreCase = true) }
        if (primaryEnd !in 2..3 || extlangs == 3) break
        extlangs++
        start = end + 1
    }
    return primaryEnd == 2 &&
        (language.regionMatches(0, "zh", 0, 2, ignoreCase = true) || language.regionMatches(0, "ja", 0, 2, ignoreCase = true))
}

/** Yields lines at spaces and ideographic break opportunities. */
internal inline fun wrapSvgText(
    first: Int, after: Int, width: Float,
    isSpace: (Int) -> Boolean, breakClass: (Int) -> SvgTextBreakClass, advance: (Int) -> Float,
    wordBreak: String? = null,
    overflowWrap: String? = null,
    allowsSpaceBreak: (Int) -> Boolean = { true },
    allowsBoundaryBreak: (Int) -> Boolean = { true },
    styleAt: (Int) -> SvgStyle? = { null },
    looseHyphenBreak: (Int, Int, Boolean) -> Boolean = { _, _, _ -> false },
    gapAfter: (Int) -> Float = { 0f },
    tinyTextArea: Boolean = false,
    firstLineIndent: Float = 0f,
    inlineFlow: SvgInlineLineFlow? = null,
    resolveTab: (Int, Float) -> Unit = { _, _ -> },
    line: (Int, Int, Int) -> Unit,
) {
    if (first == after) {
        while (inlineFlow?.accept(first, after, 0f) == false) continue
        line(first, after, after)
    }
    var start = first
    while (start < after) {
        val indent = if (start == first) firstLineIndent else 0f
        val lineWidth = ((inlineFlow?.width ?: width) - indent).coerceAtLeast(0f)
        var end = start
        var lastSpace = -1
        var spaceRunStart = -1
        var spaceMode: String? = null
        var spaceRunEnd = start
        var spaceRunCanBreak = true
        var ideographicBreak = -1
        var emergencyBreak = -1
        var previousClass = SvgTextBreakClass.Other
        var previousEmoticon = false
        var previousInseparable = false
        var previousIndex = start
        var used = 0f
        while (end < after) {
            val space = isSpace(end)
            resolveTab(end, indent + used)
            val next = advance(end)
            // Tracking and explicit kerning only apply between clusters on the same line.
            val fittedWidth = used + next - gapAfter(end)
            val classified = breakClass(end)
            val emoticon = classified == SvgTextBreakClass.Emoticon
            if (classified == SvgTextBreakClass.CombiningMark) {
                if (fittedWidth > lineWidth) {
                    if (ideographicBreak > start || lastSpace > start || spaceMode == "break-spaces") break
                    if (emergencyBreak > start) {
                        ideographicBreak = emergencyBreak
                        break
                    }
                }
                used += next
                end++
                continue
            }
            val style = styleAt(end)
            val lineBreak = style?.get("line-break")
            val currentClass = when (classified) {
                SvgTextBreakClass.Emoticon -> SvgTextBreakClass.EastAsian
                SvgTextBreakClass.LooseEastAsian -> if (lineBreak == "loose") SvgTextBreakClass.EastAsian else SvgTextBreakClass.NonStarter
                SvgTextBreakClass.Inseparable, SvgTextBreakClass.ClosingPunctuation -> SvgTextBreakClass.NonStarter
                SvgTextBreakClass.CjkHyphen, SvgTextBreakClass.CjkCenteredPunctuation,
                SvgTextBreakClass.CjkPrefix, SvgTextBreakClass.CjkSuffix -> {
                    val tailored = lineBreak == "loose" || lineBreak == "normal" && classified == SvgTextBreakClass.CjkHyphen
                    val useCjkRules = tailored && usesChineseOrJapaneseScript(style.language)
                    when {
                        useCjkRules -> SvgTextBreakClass.EastAsian
                        classified == SvgTextBreakClass.CjkPrefix -> SvgTextBreakClass.OpeningPunctuation
                        else -> SvgTextBreakClass.NonStarter
                    }
                }
                else -> classified
            }
            val collapse = if (space) style?.get("white-space-collapse") else null
            val preservedAreaSpace = tinyTextArea && space && style?.preservesTextSpaces() == true
            val breakSpaces = preservedAreaSpace || collapse == "break-spaces"
            if (space && end >= spaceRunEnd) {
                spaceRunEnd = end + 1
                while (spaceRunEnd < after && isSpace(spaceRunEnd)) spaceRunEnd++
                // Opening and closing punctuation bind across a run of spaces (UAX #14 LB13–14).
                spaceRunCanBreak = previousClass != SvgTextBreakClass.OpeningPunctuation &&
                    (spaceRunEnd == after || breakClass(spaceRunEnd) != SvgTextBreakClass.ClosingPunctuation)
            }
            val spaceBreak = space && (spaceRunCanBreak || breakSpaces || lineBreak == "anywhere") && allowsSpaceBreak(end)
            if (spaceBreak && preservedAreaSpace && end > start && fittedWidth > lineWidth && maxOf(ideographicBreak, lastSpace) <= start) {
                ideographicBreak = end
                break
            }
            val trailingSpace = spaceBreak && !breakSpaces
            val localWordBreak = style?.get("word-break") ?: wordBreak
            val anywhereBreak = lineBreak == "anywhere" && used > 0f &&
                (!space || collapse == "break-spaces") && (lastSpace != end - 1 || spaceMode == "break-spaces")
            if (anywhereBreak || previousClass == SvgTextBreakClass.ZeroWidthSpace && used > 0f ||
                lineBreak == "loose" && end > start && looseHyphenBreak(previousIndex, end,
                    localWordBreak == "break-all" && previousClass == SvgTextBreakClass.Alphanumeric) ||
                lineBreak == "loose" && previousInseparable && classified == SvgTextBreakClass.Inseparable ||
                previousClass == SvgTextBreakClass.RegionalIndicator && currentClass == SvgTextBreakClass.RegionalIndicator ||
                !space && previousClass == SvgTextBreakClass.BreakBoth &&
                    (currentClass == SvgTextBreakClass.Alphanumeric || currentClass == SvgTextBreakClass.EastAsian) ||
                currentClass == SvgTextBreakClass.BreakBoth &&
                    (previousClass == SvgTextBreakClass.Alphanumeric || previousClass == SvgTextBreakClass.EastAsian) ||
                previousClass == SvgTextBreakClass.BreakAfter && !space &&
                (currentClass == SvgTextBreakClass.Other || currentClass == SvgTextBreakClass.EastAsian ||
                    currentClass == SvgTextBreakClass.Alphanumeric) ||
                localWordBreak == "break-all" && end > start && lastSpace != end - 1 && !space &&
                (previousClass == SvgTextBreakClass.Other || previousClass == SvgTextBreakClass.NonStarter ||
                    previousClass == SvgTextBreakClass.Alphanumeric || previousClass == SvgTextBreakClass.InfixPunctuation) &&
                (currentClass == SvgTextBreakClass.Other || currentClass == SvgTextBreakClass.OpeningPunctuation ||
                    currentClass == SvgTextBreakClass.Alphanumeric) ||
                (localWordBreak != "keep-all" || emoticon) &&
                    previousClass == SvgTextBreakClass.InfixPunctuation && currentClass == SvgTextBreakClass.EastAsian ||
                (localWordBreak != "keep-all" || emoticon || previousEmoticon) && !space && (
                    (previousClass == SvgTextBreakClass.EastAsian || previousClass == SvgTextBreakClass.NonStarter) &&
                        (currentClass == SvgTextBreakClass.EastAsian || currentClass == SvgTextBreakClass.OpeningPunctuation ||
                            currentClass == SvgTextBreakClass.Alphanumeric) ||
                    previousClass == SvgTextBreakClass.Alphanumeric && currentClass == SvgTextBreakClass.EastAsian
                )
            ) {
                val allowsBreak = if (!anywhereBreak && previousClass == SvgTextBreakClass.ZeroWidthSpace) allowsSpaceBreak(previousIndex)
                else end > start && allowsBoundaryBreak(end)
                if (allowsBreak) ideographicBreak = end
            }
            if (!trailingSpace && ideographicBreak > lastSpace && ideographicBreak > start && fittedWidth > lineWidth) break
            val localOverflowWrap = style?.get("overflow-wrap") ?: overflowWrap
            val emergencyWrap = tinyTextArea || localOverflowWrap == "anywhere" || localOverflowWrap == "break-word" ||
                localWordBreak == "break-word"
            if (emergencyWrap && used > 0f && (used - gapAfter(end - 1) <= lineWidth || emergencyBreak < 0) &&
                currentClass != SvgTextBreakClass.ZeroWidthSpace &&
                !space && lastSpace != end - 1 && previousClass != SvgTextBreakClass.NoBreak &&
                currentClass != SvgTextBreakClass.NoBreak && currentClass != SvgTextBreakClass.NonStarter &&
                currentClass != SvgTextBreakClass.BreakAfter &&
                currentClass != SvgTextBreakClass.InfixPunctuation &&
                previousClass != SvgTextBreakClass.OpeningPunctuation &&
                !(previousClass == SvgTextBreakClass.BreakBoth && currentClass == SvgTextBreakClass.BreakBoth)
            ) {
                if (end > start && allowsBoundaryBreak(end)) emergencyBreak = end
            }
            if (emergencyBreak > start && lastSpace < start && !space && fittedWidth > lineWidth) {
                ideographicBreak = emergencyBreak
                break
            }
            previousClass = currentClass
            previousEmoticon = emoticon
            previousInseparable = classified == SvgTextBreakClass.Inseparable
            previousIndex = end
            if (lastSpace >= start && (spaceMode == "break-spaces" || !space && lastSpace > start) && fittedWidth > lineWidth) break
            if (spaceBreak) {
                val mode = when {
                    breakSpaces -> "break-spaces"
                    collapse == "preserve" || collapse == "preserve-spaces" -> "preserve"
                    else -> "collapse"
                }
                if (lastSpace != end - 1 || spaceRunStart < 0 || mode != spaceMode) spaceRunStart = end
                spaceMode = mode
                lastSpace = end
            }
            used += next
            end++
        }
        val nextLine: Int
        val lineEnd: Int
        val alignmentEnd: Int
        when {
            end == after -> {
                nextLine = end
                lineEnd = end
                alignmentEnd = if (spaceMode == "preserve" && lastSpace == end - 1) spaceRunStart else end
            }
            ideographicBreak > lastSpace && ideographicBreak > start -> {
                nextLine = ideographicBreak
                lineEnd = ideographicBreak
                alignmentEnd = ideographicBreak
            }
            else -> {
                val carrySpace = tinyTextArea && spaceMode == "break-spaces" && lastSpace > start &&
                    !isSpace(end) && styleAt(lastSpace)?.preservesTextSpaces() == true
                nextLine = if (carrySpace) lastSpace else lastSpace + 1
                alignmentEnd = when (spaceMode) {
                    "break-spaces" -> nextLine
                    "preserve" -> spaceRunStart
                    else -> lastSpace
                }
                lineEnd = if (spaceMode == "preserve") nextLine else alignmentEnd
            }
        }
        if (inlineFlow != null) {
            val occupied = if (alignmentEnd > start) svgTextAdvance(start, alignmentEnd, advance) - gapAfter(alignmentEnd - 1) else 0f
            if (!inlineFlow.accept(start, alignmentEnd, occupied + indent)) continue
        }
        line(start, lineEnd, alignmentEnd)
        start = nextLine
    }
}

internal fun svgTextAnchorOffset(anchor: String?, advance: Float, rtl: Boolean, indent: Float): Float =
    (if (rtl) 0f else indent) - when (anchor) {
        "middle" -> (advance + indent) * 0.5f
        "end" -> if (rtl) 0f else advance + indent
        else -> if (rtl) advance + indent else 0f
    }

// SVG 2 §11.4.2.2: when text-align is explicitly declared on inline-size text, place the wrapping box
// using text-anchor and align each line within that box according to text-align.
internal fun svgInlineLineOffset(
    wrapWidth: Float?,
    lineWidth: Float,
    textAnchor: String?,
    style: SvgStyle,
    rtl: Boolean,
    indent: Float,
): Float {
    if (wrapWidth == null || !style.hasDeclared("text-align")) {
        return svgTextAnchorOffset(textAnchor, lineWidth, rtl, indent)
    }
    val boxLeft = svgTextAnchorOffset(textAnchor, wrapWidth, rtl, 0f)
    return boxLeft + when (style["text-align"]?.lowercase()) {
        "center" -> (wrapWidth - lineWidth) * 0.5f + if (rtl) -indent * 0.5f else indent * 0.5f
        "left" -> if (rtl) 0f else indent
        "right" -> wrapWidth - lineWidth - if (rtl) indent else 0f
        "end" -> if (rtl) 0f else wrapWidth - lineWidth
        else -> if (rtl) wrapWidth - lineWidth - indent else indent
    }
}

internal fun svgTextTransform(text: String, style: SvgStyle, afterWordBoundary: Boolean): String = when (style["text-transform"]) {
    "uppercase" -> text.uppercase()
    "lowercase" -> text.lowercase()
    "capitalize" -> buildString(text.length) {
        var boundary = afterWordBoundary
        for (ch in text) {
            if (ch.isLetterOrDigit()) {
                append(if (boundary) ch.uppercaseChar() else ch)
                boundary = false
            } else {
                append(ch)
                boundary = true
            }
        }
    }
    else -> text
}

// CSS Text 3 §4.1.2 & §4.1.3: preserved U+0009 tabs advance to the next tab stop (multiple of tab-size
// from the start of the line). If the distance is less than 0.5ch, advance to the subsequent tab stop.
internal fun svgTabAdvance(
    lineOffset: Float,
    style: SvgStyle,
    spaceAdvance: Float,
    chAdvance: Float,
    letterSpacing: Float,
    wordSpacing: Float,
    viewport: SvgViewport? = null,
): Float {
    val raw = style["tab-size"]?.trim() ?: "8"
    val number = cssNumericValue(raw)
    val tabWidth = if (number != null) {
        (number * (spaceAdvance + letterSpacing + wordSpacing)).toFloat()
    } else {
        val fontSize = svgLength(style["font-size"], 16f, 16f)
        svgLength(raw, fontSize, 0f, fontSize, viewport)
    }
    if (!tabWidth.isFinite() || tabWidth <= 0f) return 0f
    val position = lineOffset.coerceAtLeast(0f).toDouble()
    val width = tabWidth.toDouble()
    val nextStop = (kotlin.math.floor(position / width) + 1.0) * width
    var shift = (nextStop - position).toFloat()
    val threshold = chAdvance * 0.5f
    if (threshold > 0f && shift < threshold) shift += tabWidth
    return shift.takeIf(Float::isFinite) ?: 0f
}

internal fun svgFontStretchPercent(value: String?): Float = when (value?.lowercase()) {
    "ultra-condensed" -> 50f
    "extra-condensed" -> 62.5f
    "condensed" -> 75f
    "semi-condensed" -> 87.5f
    "semi-expanded" -> 112.5f
    "expanded" -> 125f
    "extra-expanded" -> 150f
    "ultra-expanded" -> 200f
    else -> value?.removeSuffix("%")?.takeIf { value.endsWith('%') }?.toFloatOrNull()?.takeIf { it > 0f } ?: 100f
}

internal interface SvgTextAdjustablePiece {
    var width: Float
    var scale: Float
    var dx: Float
    var chunkDx: Float
    var spacing: Float
    var chunkShift: Float
    var adjustedBy: SvgTextLengthAdjustment?
    val relative: Boolean
    val continuesInlinePosition: Boolean
    val textPathIdentity: Any?
}

internal class SvgTextLengthAdjustment(
    private val length: Float,
    private val stretch: Boolean,
    val parent: SvgTextLengthAdjustment?,
) {
    var enabled = true
    val needsGlyphSpacing: Boolean get() = enabled && !stretch || parent?.needsGlyphSpacing == true
    var first = Int.MAX_VALUE
    var after = 0

    private fun canAddGap(previous: SvgTextAdjustablePiece, next: SvgTextAdjustablePiece): Boolean =
        (next.relative || next.continuesInlinePosition && previous.textPathIdentity === next.textPathIdentity) &&
            (previous.adjustedBy == null || previous.adjustedBy !== next.adjustedBy)

    fun apply(pieces: List<SvgTextAdjustablePiece>) {
        if (first >= after) return
        var natural = pieces[first].width
        var fixed = if (stretch && pieces[first].adjustedBy != null) natural else 0f
        var adjustable = natural - fixed
        var gaps = 0
        for (index in first + 1 until after) {
            val previous = pieces[index - 1]
            val piece = pieces[index]
            val contribution = piece.width + piece.dx + piece.chunkShift + if (piece.continuesInlinePosition) piece.chunkDx else 0f
            if (stretch) {
                val owner = piece.adjustedBy
                if (owner == null) adjustable += contribution else fixed += contribution
                if (owner != null && previous.adjustedBy === owner) fixed += previous.spacing
                else adjustable += previous.spacing
            } else {
                natural += previous.spacing + contribution
                if (canAddGap(previous, piece)) gaps++
            }
        }
        if (stretch && adjustable > 0f) {
            val factor = (length - fixed).coerceAtLeast(0f) / adjustable
            require(factor.isFinite() && factor >= 0f) { "Invalid SVG text stretch" }
            for (index in first until after) {
                val piece = pieces[index]
                if (piece.adjustedBy == null) {
                    piece.scale *= factor
                    piece.width *= factor
                    if (index > first) piece.chunkShift *= factor
                    if (index > first) piece.dx *= factor
                    if (index > first && piece.continuesInlinePosition) piece.chunkDx *= factor
                }
                if (index + 1 < after && (piece.adjustedBy == null || piece.adjustedBy !== pieces[index + 1].adjustedBy)) {
                    piece.spacing *= factor
                }
            }
        } else if (!stretch && gaps > 0) {
            val spacing = (length - natural) / gaps
            for (index in first + 1 until after) {
                val previous = pieces[index - 1]
                val next = pieces[index]
                if (canAddGap(previous, next)) {
                    if (next.relative) previous.spacing += spacing else next.chunkShift += spacing
                }
            }
        }
        for (index in first until after) pieces[index].adjustedBy = this
    }
}

internal inline fun svgTextAdvance(first: Int, after: Int, advance: (Int) -> Float): Float {
    var width = 0f
    for (index in first until after) width += advance(index)
    return width
}

internal inline fun svgTextLineWidth(
    first: Int, alignmentEnd: Int, after: Int, trailingSpaceLimit: Float?, advance: (Int) -> Float,
): Float {
    var width = svgTextAdvance(first, alignmentEnd, advance)
    if (trailingSpaceLimit == null || width >= trailingSpaceLimit) return width
    for (index in alignmentEnd until after) width += advance(index)
    return minOf(width, trailingSpaceLimit)
}

internal expect fun svgText(
    node: SvgNode,
    style: SvgStyle,
    viewport: SvgViewport,
    styles: SvgStyles,
    fontTarget: SvgFontTargetLookup = { _, _, _ -> null },
    textForId: (SvgNode) -> String? = { null },
    forClip: Boolean = false,
    inlineLayout: SvgInlineLayout? = null,
    pathForId: (SvgNode) -> SvgTextPath?,
): List<SvgTextRun>

internal class SvgInlineLayout(
    val styles: Map<SvgNode, SvgStyle>,
    val lineSpace: ((top: Float, height: Float, first: Boolean) -> SvgInlineLineSpace)? = null,
    val measureLine: (width: Float, bottom: Float) -> Unit,
)

internal class SvgInlineLineSpace(val x: Float, val width: Float, val below: Float?)

internal class SvgInlineLinePosition(val x: Float, val width: Float, val baseline: Float, val bottom: Float)

internal class SvgInlineLineFlow(
    private val lineSpace: (Float, Float, Boolean) -> SvgInlineLineSpace,
    private val lineHeight: Float,
    private val metrics: (Int, Int) -> Pair<Float, Float>,
) {
    private var first = true
    private var top = 0f
    private var probeHeight = lineHeight
    private var space: SvgInlineLineSpace? = null
    var position: SvgInlineLinePosition? = null
        private set

    val width get() = space().width

    private fun space(): SvgInlineLineSpace = space ?: lineSpace(top, probeHeight, first).also { space = it }

    fun startChunk(advance: Float) {
        if (advance == 0f) return
        top += if (first) advance else (advance - lineHeight).coerceAtLeast(0f)
        space = null
    }

    fun accept(start: Int, end: Int, occupied: Float): Boolean {
        val (ascent, descent) = metrics(start, end)
        val height = ascent + descent
        val previous = space()
        if (height > probeHeight) {
            probeHeight = height
            space = lineSpace(top, height, first)
            if (space().width < previous.width) return false
        }
        val space = space()
        val below = space.below
        if (occupied > space.width && below != null && below > top) {
            top = below
            probeHeight = lineHeight
            this.space = null
            return false
        }
        position = SvgInlineLinePosition(space.x, space.width, top + ascent, top + height)
        top += height
        first = false
        probeHeight = lineHeight
        this.space = null
        return true
    }
}

internal fun svgTextLoopStart(offset: Float, length: Float, anchor: String?, rtl: Boolean): Double =
    offset.toDouble() - when (anchor) {
        "middle" -> length * 0.5
        "end" -> if (rtl) 0.0 else length.toDouble()
        else -> if (rtl) length.toDouble() else 0.0
    }

// Recover part of the space lost when glyph centers follow a curved baseline. Bound the
// correction at sharp corners, where chord length alone is a poor measure of legibility.
internal fun svgTextCurveSpacing(advance: Float, dx: Float, dy: Float): Float {
    if (advance <= 0f) return 0f
    val chord = kotlin.math.hypot(dx, dy)
    return (advance - chord).coerceIn(0f, advance * 0.25f).takeIf { it > 0.01f } ?: 0f
}

internal fun svgTextLoopPosition(distance: Float, start: Double, length: Float, reversed: Boolean): Float? {
    val progress = distance - start
    if (progress < 0.0 || progress >= length) return null
    return svgTextLoopDistance(distance, length, reversed)
}

internal fun svgTextLoopDistance(distance: Float, length: Float, reversed: Boolean): Float {
    val remainder = (if (reversed) -distance else distance) % length
    return if (remainder < 0f || reversed && remainder == 0f) remainder + length else remainder
}
