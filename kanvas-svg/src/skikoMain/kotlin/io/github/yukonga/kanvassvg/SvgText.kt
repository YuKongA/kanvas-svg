package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Path
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMetrics
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.PathMeasure
import org.jetbrains.skia.Point
import org.jetbrains.skia.impl.use
import org.jetbrains.skia.shaper.IcuBidiRunIterator
import org.jetbrains.skia.shaper.Shaper

internal actual fun svgText(
    node: SvgNode,
    style: SvgStyle,
    viewport: SvgViewport,
    styles: SvgStyles,
    fontTarget: SvgFontTargetLookup,
    textForId: (SvgNode) -> String?,
    forClip: Boolean,
    inlineLayout: SvgInlineLayout?,
    pathForId: (SvgNode) -> SvgTextPath?,
): List<SvgTextRun> = SkikoTextLayout(viewport, styles, fontTarget, textForId, forClip, inlineLayout, pathForId).layout(node, style)

private const val MAX_TEXT_SOURCE_UNITS = 65_536
private const val MAX_TEXT_PATH_STEPS = 16_384

private class SkikoTextLayout(
    private val viewport: SvgViewport,
    private val styles: SvgStyles,
    private val fontTarget: SvgFontTargetLookup,
    private val textForId: (SvgNode) -> String?,
    private val forClip: Boolean,
    private val inlineLayout: SvgInlineLayout?,
    pathForId: (SvgNode) -> SvgTextPath?,
) {
    private val text = StringBuilder()
    private val characters = ArrayList<TextCharacter>()
    private val ligatureBoundaries by lazy {
        svgFontLigatureBoundaries(characters.size) { index ->
            val character = characters[index]
            character.dx != 0f || character.dy != 0f || character.rotate != characters[index - 1].rotate
        }
    }
    private val adjustments = ArrayList<TextAdjustment>()
    private val fragments = ArrayList<TextFragment>()
    private lateinit var rootScope: TextScope
    private var hasBidiScopes = false
    private val fonts = HashMap<SkikoTextFont, Font>()
    private var nativeFontProbes: MutableMap<Pair<SkikoTextFont, SvgFontFamily>, Font?>? = null
    private val centralBaselines = HashMap<Font, Float>()

    private fun centralBaseline(font: Font, metrics: FontMetrics? = null): Float = centralBaselines.getOrPut(font) {
        font.typographicCentralBaseline() ?: (metrics ?: font.metrics).let { -(it.ascent + it.descent) * 0.5f }
    }

    private fun baselineOffset(value: String, font: Font, metrics: FontMetrics): Float =
        if (value == "central") centralBaseline(font, metrics) else baselineOffset(value, metrics)

    private var fragmentScope: TextScope? = null
    private val curves = SvgTextPathCache(pathForId) { reference ->
        TextCurve(reference) { require(++pathSteps <= MAX_TEXT_PATH_STEPS) { "SVG text path work exceeds its limit" } }
    }
    private val glyphRuns = ArrayList<SkikoGlyphRun>()
    private val colorFonts = HashMap<Int, Boolean>()
    private var pendingSpace: TextScope? = null
    private var pendingSegmentBreak = false
    private var pendingLineAdvance: Float? = null
    private var forcedBreaks = 0
    private var textArea: SvgTextArea? = null
    private var wrapWidth: Float? = null
    private var wrapLineAdvance = 0f
    private var wrapAscent = 0f
    private var sidewaysAngle = 0f
    private var lineAdvanceSign = 1f
    private val sideways get() = sidewaysAngle != 0f
    private val inlineExtent get() = if (sideways) viewport.height else viewport.width
    private var sourceUnits = 0
    private var pathSteps = 0

    fun layout(node: SvgNode, style: SvgStyle): List<SvgTextRun> {
        val area = if (node.name == "textArea") SvgTextArea(style, viewport) else null
        if (area?.isEmpty == true) return emptyList()
        textArea = area
        sidewaysAngle = if (area == null) style.sidewaysTextAngle() else 0f
        lineAdvanceSign = if (sideways && style["writing-mode"] == "vertical-lr") -1f else 1f
        wrapWidth = area?.width ?: style.textWrapWidth(inlineExtent, viewport)
        try {
            collect(node, style, null)
            if (characters.isEmpty()) return emptyList()
            applySvgFirstLetter(node, styles, text, characters, { it.offset }, { it.lineAdvance != null }, { it.scope }, { it.style },
                { parent, pseudo -> textScope(pseudo, SkikoTextFont(pseudo), parent.positions, parent.adjustment, parent.onPath, parent) },
                { character, scope -> character.scope = scope },
            )
            val content = text.toString()
            val pieces = ArrayList<TextPiece>()
            val chunks = ArrayList<TextChunk>()
            Shaper.makeShapeDontWrapOrReorder().use { shaper ->
                var first = 0
                while (first < characters.size) {
                    val origin = characters[first]
                    var end = first + 1
                    while (end < characters.size && !characters[end].startsChunkAfter(origin)) end++
                    val from = pieces.size
                    val paragraphRtl = shapeChunk(shaper, content, first, end, pieces)
                    chunks.add(TextChunk(from, pieces.size, origin, paragraphRtl))
                    first = end
                }
            }
            for (adjustment in adjustments) adjustment.apply(pieces)
            val width = wrapWidth?.takeIf(Float::isFinite)
            val inlineFlow = inlineLayout?.lineSpace?.let { lineSpace ->
                SvgInlineLineFlow(lineSpace, wrapLineAdvance) { start, end ->
                    var ascent = wrapAscent
                    var descent = wrapLineAdvance - wrapAscent
                    for (index in start until end) {
                        val scope = pieces[index].character.scope
                        val height = scope.style.textLineAdvance(scope.font.size)
                        if (height == 0f) continue
                        val before = lineAscent(scope, height, false)
                        ascent = maxOf(ascent, before)
                        descent = maxOf(descent, height - before)
                    }
                    ascent to descent
                }
            }
            val lines = if (width == null) chunks else buildList {
                val breakClass = svgTextBreakClassifier(text)
                for (chunkIndex in chunks.indices) {
                    val chunk = chunks[chunkIndex]
                    if (chunk.origin.scope.onPath != null) {
                        add(chunk)
                        continue
                    }
                    val indent = if (area == null && chunkIndex == 0) svgLength(style["text-indent"], width, viewport = viewport) else 0f
                    inlineFlow?.startChunk(chunk.origin.lineAdvance ?: 0f)
                    wrapSvgText(chunk.first, chunk.after, width,
                        { pieces[it].character.space },
                        { breakClass(pieces[it].character.offset) }, { pieces[it].advance },
                        styleAt = { pieces[it].character.scope.style },
                        allowsSpaceBreak = { index ->
                            val character = pieces[index].character
                            character.scope.style.allowsSoftTextWrap() && allowsSvgBreakAtPieceBoundary(text, character.offset + 1)
                        },
                        allowsBoundaryBreak = { index ->
                            val next = pieces[index].character
                            allowsSvgBreakAtPieceBoundary(text, next.offset) &&
                                pieces[index - 1].character.scope.style.allowsSoftTextWrapWith(next.scope.style)
                        },
                        looseHyphenBreak = { before, after, treatAsIdeographic ->
                            svgAllowsLooseHyphenBreak(text, pieces[before].character.offset, pieces[after].character.offset, treatAsIdeographic)
                        },
                        gapAfter = { pieces[it].gapAfter },
                        tinyTextArea = area != null,
                        firstLineIndent = indent,
                        inlineFlow = inlineFlow,
                    ) { start, stop, alignmentEnd ->
                        if (alignmentEnd > start) {
                            val last = pieces[alignmentEnd - 1]
                            last.spacing -= last.gapAfter
                        }
                        // Only soft-wrapped lines hang all their trailing preserved space.
                        val conditionalHang = stop == chunk.after && alignmentEnd < stop &&
                            (chunkIndex == chunks.lastIndex || chunks[chunkIndex + 1].origin.lineAdvance != null)
                        val lineIndent = if (start == chunk.first) indent else 0f
                        val position = inlineFlow?.position
                        add(TextChunk(start, stop, chunk.origin, chunk.paragraphRtl, wrapped = start != chunk.first, alignmentEnd = alignmentEnd,
                            trailingSpaceLimit = ((position?.width ?: width) - lineIndent).takeIf { conditionalHang }, indent = lineIndent,
                            inlinePosition = position,
                        ))
                    }
                }
            }
            val overflow = if (area == null) style["text-overflow"] else null
            val clipWidth = wrapWidth?.takeIf { overflow == "clip" || overflow == "ellipsis" }
            val inlineClip = draw(pieces, lines, clipWidth, overflow == "ellipsis")
            return buildList {
                // Shaping establishes visual positions, but paint and opacity groups follow document order.
                for (fragment in fragments) {
                    val from = size
                    fragment.appendRuns(this)
                    if (!fragment.onPath) (area ?: inlineClip)?.attach(this, from)
                }
            }
        } finally {
            for (fragment in fragments) fragment.close()
            for (run in glyphRuns) run.font.close()
            for (font in fonts.values) font.close()
            nativeFontProbes?.values?.forEach { it?.close() }
            curves.forEachCurve(TextCurve::close)
        }
    }

    private fun collect(node: SvgNode, style: SvgStyle, parent: TextScope?) {
        if (style["display"] == "none" || parent != null && !styles.passesFontConditions(node, fontTarget)) return
        val area = textArea
        if (area != null && node.name == "textPath") return
        val font = SkikoTextFont(style)
        val positioned = wrapWidth == null || node.name == "textPath" || parent?.onPath != null
        val textLength = if (positioned) svgGeometrySize(node["textLength"], inlineExtent, Float.NaN, font.size, viewport) else Float.NaN
        val positions = if (area == null) SvgTextPositions(node, viewport, font.size, parent?.positions, positioned).let {
            if (it.isEmpty) it.parent else it
        } else null
        val initialBreaks = forcedBreaks
        val adjustment = if (textLength.isNaN()) null else {
            TextAdjustment(textLength, node["lengthAdjust"] == "spacingAndGlyphs", parent?.adjustment)
        }
        val onPath = if (node.name == "textPath") {
            if (parent?.onPath != null) return
            val curve = curves.resolve(node) ?: return
            if (curve.length <= 0f) return
            val offset = svgTextPathOffset(node["startOffset"], curve.length, curve.declaredLength, font.size, viewport)
            if (!offset.isFinite()) return
            TextOnPath(curve, offset, node["side"] == "right", node["method"] == "stretch", node["spacing"] == "auto")
        } else parent?.onPath
        val scope = textScope(style, font, positions, adjustment ?: parent?.adjustment, onPath, parent)
        if (parent == null) {
            rootScope = scope
            if (area == null && wrapWidth != null) {
                wrapLineAdvance = style.textLineAdvance(font.size)
                wrapAscent = lineAscent(scope, wrapLineAdvance, sideways && scope.upright)
            }
        }
        if (area != null && node.name == "switch") {
            node.textAreaSwitchChild { styles.passesFontConditions(it, fontTarget) }?.let { collect(it, styles.resolve(it, style), scope) }
            return
        }
        val alternate = if (node.name == "altGlyph") styles.documentFonts.alternates(node, style, fontTarget) else null
        val alternateStart = characters.size
        if (node.name == "tref") {
            textForId(node)?.let { collectText(it, scope) }
        } else {
            for (index in node.children.indices) {
                val child = node.children[index]
                when (child.name) {
                    "#text" -> {
                        val betweenTrefs = node.children.getOrNull(index - 1)?.name == "tref" &&
                            node.children.getOrNull(index + 1)?.name == "tref"
                        collectText(child.text, scope, ignoreIndentation = !betweenTrefs)
                    }
                    "tbreak" -> if (area != null && styles.passesFontConditions(child, fontTarget)) {
                        val breakStyle = styles.resolve(child, style)
                        if (breakStyle["display"] != "none") breakLine(scope, breakStyle)
                    }
                    "switch" -> if (area != null) collect(child, styles.resolve(child, style), scope)
                    "tspan", "textPath", "tref", "altGlyph", "a" -> collect(child, inlineLayout?.styles?.get(child) ?: styles.resolve(child, style), scope)
                }
            }
        }
        if (alternate != null) {
            val start = (alternateStart until characters.size).firstOrNull { characters[it].scope === scope }
            if (start != null) {
                characters[start].alternate = alternate
                characters[start].alternateEnd = characters.size
                for (index in start + 1 until characters.size) characters[index].alternateContinuation = true
            }
        }
        if (adjustment != null) {
            adjustment.enabled = forcedBreaks == initialBreaks
            if (adjustment.enabled) adjustments.add(adjustment)
        }
    }

    private fun textScope(
        style: SvgStyle, font: SkikoTextFont, positions: SvgTextPositions?, adjustment: TextAdjustment?,
        onPath: TextOnPath?, parent: TextScope?,
    ): TextScope {
        val nativeFont = fonts.getOrPut(font) { font.makeFont(styles.fonts) }
        val metrics = nativeFont.metrics
        val documentFonts = styles.documentFonts.choices(style, fontTarget)
        val primary = documentFonts?.primary
        val dominant = when (val value = style["dominant-baseline"]) {
            null, "auto", "use-script", "no-change", "reset-size" -> parent?.dominant ?: style.defaultTextBaseline(onPath != null)
            else -> value
        }
        val alignment = when (val value = style["alignment-baseline"]) {
            null, "auto", "baseline" -> dominant
            else -> value
        }
        val shift = style.textBaselineShift(font.size, parent?.font?.size ?: font.size)
        fun offset(value: String) = primary?.baseline(value, font.size) ?: baselineOffset(value, nativeFont, metrics)
        val baseline = (if (parent == null) offset(alignment) else {
            val previous = if (dominant != parent.dominant) parent.dominant else alignment
            val previousOffset = parent.documentFonts?.primary?.baseline(previous, parent.font.size)
                ?: baselineOffset(previous, parent.nativeFont, parent.metrics)
            parent.baseline + (offset(alignment) - previousOffset)
        }) - shift
        val opacityGroups = parent?.opacityGroups.orEmpty()
        val alpha = if (forClip || parent == null) 1f else svgLength(style["opacity"], 1f, 1f).coerceIn(0f, 1f)
        val bidiScope = SvgBidiScope.resolve(style, parent?.bidiScope, block = parent == null)
        hasBidiScopes = hasBidiScopes || bidiScope != null
        return TextScope(
            style, font, nativeFont, metrics, documentFonts,
            positions,
            adjustment,
            onPath,
            style.preservesTextSpaces(),
            dominant, baseline,
            if (sideways && onPath == null && dominant == "alphabetic" && style.usesCentralSidewaysPosition()) {
                offset("central")
            } else 0f,
            if (onPath == null && style.usesMixedVerticalOrientation() && style["dominant-baseline"] == "auto" &&
                style["alignment-baseline"] in listOf(null, "auto", "baseline") && dominant == "alphabetic"
            ) offset("central") else 0f,
            if (alpha < 1f) {
                opacityGroups + SvgTextOpacityGroup(alpha, style["color-interpolation"].equals("linearRGB", ignoreCase = true))
            } else opacityGroups,
            if (forClip) null else skikoTextDecorations(style, metrics, baseline, parent?.decorations),
            style["visibility"] != "hidden" && style["visibility"] != "collapse",
            bidiScope,
        )
    }

    private fun lineAscent(scope: TextScope, height: Float, uprightGlyph: Boolean): Float {
        val center = if (uprightGlyph) 0f else {
            val centerOffset = scope.documentFonts?.primary?.baseline("central", scope.font.size) ?: centralBaseline(scope.nativeFont, scope.metrics)
            centerOffset - scope.mixedSidewaysBaseline
        }
        // In vertical-lr the next column is on the ascent side of the rotated glyphs.
        return height * 0.5f + (center - scope.baseline) * lineAdvanceSign
    }

    private fun collectText(rawValue: String, scope: TextScope, ignoreIndentation: Boolean = true) {
        require(rawValue.length <= MAX_TEXT_SOURCE_UNITS - sourceUnits) { "SVG text source exceeds its limit" }
        sourceUnits += rawValue.length
        val hasCssCollapse = scope.style.hasWhiteSpaceCollapseDeclaration()
        if (ignoreIndentation && !scope.preserveSpace && !hasCssCollapse && isSvgTextIndentation(rawValue)) return
        val afterBoundary = text.isEmpty() || !text.last().isLetterOrDigit() || pendingSpace != null || pendingLineAdvance != null
        val value = svgTextTransform(rawValue, scope.style, afterBoundary)
        val discard = scope.style["white-space-collapse"] == "discard"
        val preserveBreaks = scope.onPath == null && scope.style.preservesTextBreaks()
        var index = 0
        while (index < value.length) {
            val start = index++
            val char = value[start]
            if (char == '\r' && value.getOrNull(index) == '\n') index++
            when (char) {
                '\u2028', '\u2029' -> if (scope.onPath == null) breakLine(scope)
                '\r', '\n' -> if (discard) Unit else if (preserveBreaks) {
                    breakLine(scope)
                } else if (scope.preserveSpace) appendSpace(scope)
                else if (hasCssCollapse && pendingLineAdvance == null && text.isNotEmpty() && text.last() != ' ') {
                    if (!pendingSegmentBreak) pendingSpace = scope
                    pendingSegmentBreak = true
                }
                ' ' -> if (discard) Unit else if (scope.preserveSpace) {
                    appendSpace(scope)
                } else if (pendingLineAdvance == null && text.isNotEmpty() && pendingSpace == null && text.last() != ' ') {
                    pendingSpace = scope
                }
                '\t' -> if (discard) Unit else if (scope.preserveSpace) {
                    repeat(svgTabSpaceCount(scope.style)) { appendSpace(scope) }
                } else if (pendingLineAdvance == null && text.isNotEmpty() && pendingSpace == null && text.last() != ' ') {
                    pendingSpace = scope
                }
                else -> {
                    flushSpace(value, start)
                    appendCharacter(scope, false)
                    if (char in '\uD800'..'\uDBFF' && index < value.length && value[index] in '\uDC00'..'\uDFFF') index++
                    text.append(value, start, index)
                }
            }
        }
    }

    private fun breakLine(scope: TextScope, style: SvgStyle = scope.style) {
        pendingSpace = null
        pendingSegmentBreak = false
        val area = textArea
        pendingLineAdvance = if (area == null) {
            (pendingLineAdvance ?: 0f) + if (wrapWidth != null) wrapLineAdvance else style.textLineAdvance(scope.font.size)
        } else {
            area.breakLine(text.length, style, scope.font.size)
            0f
        }
        forcedBreaks++
    }

    private fun appendSpace(scope: TextScope) {
        flushSpace()
        appendCharacter(scope, true)
        text.append(' ')
    }

    private fun flushSpace(next: String? = null, offset: Int = 0) {
        val scope = pendingSpace ?: return
        val segmentBreak = pendingSegmentBreak
        pendingSpace = null
        pendingSegmentBreak = false
        if (segmentBreak && next != null && svgJoinsCollapsedSegmentBreak(text, next, offset, scope.style.language)) return
        appendCharacter(scope, true)
        text.append(' ')
    }

    private fun appendCharacter(scope: TextScope, space: Boolean) {
        require(characters.size < MAX_TEXT_CHARACTERS) { "SVG text exceeds its character limit" }
        var x = Float.NaN
        var y = Float.NaN
        var dx = Float.NaN
        var dy = Float.NaN
        var rotate = Float.NaN
        var positions = scope.positions
        while (positions != null) {
            val index = positions.index++
            if (x.isNaN()) x = positions.x.getOrElse(index) { Float.NaN }
            if (y.isNaN()) y = positions.y.getOrElse(index) { Float.NaN }
            if (dx.isNaN()) dx = positions.dx.getOrElse(index) { Float.NaN }
            if (dy.isNaN()) dy = positions.dy.getOrElse(index) { Float.NaN }
            if (rotate.isNaN() && positions.rotate.isNotEmpty()) rotate = positions.rotate[index.coerceAtMost(positions.rotate.lastIndex)]
            positions = positions.parent
        }
        if (wrapWidth != null && scope.onPath == null) {
            if (characters.isNotEmpty()) {
                x = Float.NaN
                y = Float.NaN
            }
            dx = 0f
            dy = 0f
            rotate = 0f
        }
        if (sideways) {
            val sign = sidewaysAngle / 90f
            val blockPosition = -x * sign
            val blockOffset = -dx * sign
            x = y * sign
            dx = dy * sign
            y = blockPosition
            dy = blockOffset
        }
        characters.add(TextCharacter(
            text.length, scope, x, if (scope.onPath == null) y else Float.NaN,
            if (dx.isNaN()) 0f else dx, if (dy.isNaN()) 0f else dy,
            if (rotate.isNaN()) 0f else rotate % 360f, space, pendingLineAdvance,
        ))
        pendingLineAdvance = null
    }

    // Wrapped text lays out one paragraph even when the first glyph comes from a styled span.
    private fun paragraphScope(scope: TextScope): TextScope =
        if (wrapWidth != null && scope.onPath == null) rootScope else scope

    private fun shapeChunk(shaper: Shaper, content: String, first: Int, end: Int, pieces: MutableList<TextPiece>): Boolean? {
        val origin = characters[first]
        val chunkEnd = offsetAt(end)
        val flow = paragraphScope(origin.scope)
        val uprightRun = sideways && flow.upright
        val bidiStyle = if (origin.scope.onPath == null) rootScope.style else flow.style
        val level = if (!uprightRun && bidiStyle.isRightToLeftText()) 1 else 0
        val plaintext = !uprightRun && rootScope.style["unicode-bidi"] == "plaintext"
        val chunk = content.substring(origin.offset, chunkEnd)
        val input = if (hasBidiScopes && !uprightRun) {
            svgBidiInput(content, first, end, ::offsetAt) { characters[it].scope.bidiScope }
        } else null
        if (uprightRun || input == null && (level == 0 || plaintext) && chunk.all { it in ' '..'~' }) {
            shapeDirectional(shaper, chunk, first, end, first, end, 0, pieces)
            return if (plaintext) false else null
        }
        val bidiText = input?.text ?: chunk
        val paragraphRtl = if (plaintext) plaintextParagraphRtl(bidiText) else null
        val bidiLevel = when (paragraphRtl) {
            true -> 1
            false -> 0
            null -> level
        }
        IcuBidiRunIterator(bidiText, bidiLevel).use { bidi ->
            var start = first
            var boundary = Int.MAX_VALUE
            while (start < end && bidi.hasNext()) {
                val run = bidi.next()
                val after = if (input == null) characterAt(origin.offset + run.end, start, end)
                else first + input.firstAtOrAfter(run.end, start - first)
                if (after == start) {
                    boundary = minOf(boundary, run.level)
                } else {
                    val firstPiece = pieces.size
                    shapeDirectional(shaper, chunk, start, after, first, end, run.level, pieces)
                    if (pieces.size > firstPiece) {
                        pieces[firstPiece].bidiBoundaryBefore = boundary
                        boundary = Int.MAX_VALUE
                    }
                }
                start = after
            }
        }
        return paragraphRtl
    }

    private fun plaintextParagraphRtl(text: String): Boolean {
        // Skiko takes only an explicit level. FSI applies P2/P3 to the text inside it;
        // the initial neutral inherits the resulting isolate level.
        val probe = buildString(text.length + 2) {
            append("\u2068\uFFFC")
            var isolates = 0
            for (char in text) {
                when (char) {
                    '\u2066', '\u2067', '\u2068' -> isolates++
                    '\u2069' -> if (isolates == 0) continue else isolates--
                }
                append(char)
            }
        }
        IcuBidiRunIterator(probe, 0).use { bidi ->
            while (bidi.hasNext()) {
                val run = bidi.next()
                if (run.end > 1) return run.level and 1 != 0
            }
        }
        return false
    }

    private fun nativeFallbackFont(scope: TextScope, family: SvgFontFamily): Font? {
        val probes = nativeFontProbes ?: HashMap<Pair<SkikoTextFont, SvgFontFamily>, Font?>().also { nativeFontProbes = it }
        val key = scope.font to family
        if (!probes.containsKey(key)) probes[key] = scope.font.makeFont(family, styles.fonts)
        return probes[key]
    }

    private fun fontMatch(index: Int, end: Int): SvgFontMatch? {
        val character = characters[index]
        val scope = character.scope
        val choices = scope.documentFonts ?: return null
        val limit = offsetAt(minOf(end, ligatureBoundaries[index]))
        return choices.match(text, character.offset, limit, sideways, scope.style.language) { family, codePoint ->
            val length = if (codePoint > 0xffff) 2 else 1
            nativeFallbackFont(scope, family)?.getStringGlyphs(text.substring(character.offset, character.offset + length))?.firstOrNull()
                ?.let { it != 0.toShort() } == true
        }
    }

    private fun shapeDirectional(
        shaper: Shaper, content: String, first: Int, end: Int, chunkStart: Int, chunkEnd: Int,
        level: Int, pieces: MutableList<TextPiece>,
    ) {
        var start = first
        var scopeEnd = first
        while (start < end) {
            val character = characters[start]
            if (character.alternateContinuation) {
                start++
                continue
            }
            val scope = character.scope
            val font = scope.font
            if (start >= scopeEnd) {
                scopeEnd = start + 1
                while (scopeEnd < end && characters[scopeEnd].scope === scope) scopeEnd++
            }
            var disableLigatures = font.letterSpacing != 0f
            var split = character.rotate != 0f || scope.onPath != null || font.letterSpacing != 0f ||
                font.wordSpacing != 0f || (font.kerning ?: 0f) != 0f || scope.adjustment?.needsGlyphSpacing == true ||
                wrapWidth != null || sideways && (scope.upright || scope.mixed || scope.inverted)
            val upright = sideways && (scope.upright || scope.mixed && isMixedVerticalUpright(text, character.offset))
            val alternate = character.alternate
            var after = scopeEnd
            var nativeFont = scope.nativeFont
            val documentRun = if (alternate != null) {
                after = character.alternateEnd
                SvgFontRun.place(alternate, font.size, upright, svgFontKerningEnabled(scope.style), font.sizeAdjust)
            } else if (scope.documentFonts != null) {
                val match = fontMatch(start, after)
                when (match) {
                    is SvgFontMatch.Document -> {
                        after = characterAt(match.end, start + 1, after)
                        SvgFontRun.place(match.glyph, font.size, upright, font.sizeAdjust)
                    }
                    is SvgFontMatch.Native, null -> {
                        if (match is SvgFontMatch.Native) nativeFont = checkNotNull(nativeFallbackFont(scope, match.family))
                        var next = start + 1
                        while (next < after && fontMatch(next, after) === match) next++
                        after = next
                        null
                    }
                }
            } else null
            if (documentRun == null) {
                for (index in start + 1 until after) {
                    val next = characters[index]
                    val positioned = next.dx != 0f || next.dy != 0f || next.rotate != character.rotate
                    split = split || positioned
                    disableLigatures = disableLigatures || positioned
                }
            }
            val fragment = if (fragmentScope === scope) fragments.last() else {
                fragmentScope = scope
                TextFragment(scope.style, scope.opacityGroups, scope.baseline, scope.decorations, scope.onPath != null).also(fragments::add)
            }
            if (documentRun != null) {
                addPiece(start, after, null, 0, 0, 0f, documentRun.advance, level, chunkStart, chunkEnd, fragment, pieces, documentRun)
                start = after
                continue
            }
            val chunkOffset = characters[chunkStart].offset
            val span = content.substring(character.offset - chunkOffset, offsetAt(after) - chunkOffset)
            val shapedFrom = glyphRuns.size
            shaper.shapeSvgSpan(span, nativeFont, level, font.features.resolve(disableLigatures), glyphRuns, scope.style.language)
            if (shapedFrom < glyphRuns.size) {
                val offsets = skikoTextOffsets(span, glyphRuns.last().end)
                fun absolute(index: Int): Int = character.offset + (offsets?.get(index) ?: index)
                for (index in shapedFrom until glyphRuns.size) {
                    val run = glyphRuns[index]
                    val runStart = characterAt(absolute(run.begin), start, after)
                    val runEnd = characterAt(absolute(run.end), runStart, after)
                    if (!split || run.glyphs.size < 2) {
                        addPiece(runStart, runEnd, run, 0, run.glyphs.size, 0f, run.advance, level, chunkStart, chunkEnd, fragment, pieces)
                        continue
                    }
                    val before = pieces.size
                    val rtl = level and 1 != 0
                    var glyph = 0
                    var left = 0f
                    while (glyph < run.glyphs.size) {
                        val cluster = run.clusters[glyph]
                        var next = glyph + 1
                        while (next < run.glyphs.size && run.clusters[next] == cluster) next++
                        val clusterStart = characterAt(absolute(cluster), runStart, runEnd)
                        val clusterEnd = when {
                            !rtl && next < run.glyphs.size -> characterAt(absolute(run.clusters[next]), clusterStart, runEnd)
                            rtl && glyph > 0 -> characterAt(absolute(run.clusters[glyph - 1]), clusterStart, runEnd)
                            else -> runEnd
                        }
                        val right = if (next == run.glyphs.size) run.advance else {
                            val nextCluster = run.clusters[next]
                            var boundary = run.positions[next]?.x ?: left
                            var index = next + 1
                            while (index < run.glyphs.size && run.clusters[index] == nextCluster) {
                                boundary = minOf(boundary, run.positions[index]?.x ?: boundary)
                                index++
                            }
                            boundary.coerceIn(left, maxOf(left, run.advance))
                        }
                        addPiece(clusterStart, clusterEnd, run, glyph, next, left, right - left, level, chunkStart, chunkEnd, fragment, pieces)
                        left = right
                        glyph = next
                    }
                    if (rtl) pieces.subList(before, pieces.size).reverse()
                }
            }
            start = after
        }
    }

    private fun addPiece(
        first: Int, end: Int, run: SkikoGlyphRun?, glyphStart: Int, glyphEnd: Int, left: Float, width: Float,
        level: Int, chunkStart: Int, chunkEnd: Int, fragment: TextFragment, pieces: MutableList<TextPiece>,
        documentRun: SvgFontRun? = null,
    ) {
        val character = characters[first]
        val font = character.scope.font
        val gapAfter = if (end < chunkEnd) font.letterSpacing + (font.kerning ?: 0f) else 0f
        var spacing = gapAfter
        if (font.wordSpacing != 0f && width > 0f && isSvgWordSeparator(text, character.offset)) spacing += font.wordSpacing
        val piece = TextPiece(character, fragment, run, glyphStart, glyphEnd, left, width, level, first != chunkStart,
            spacing, gapAfter, documentRun)
        val scope = character.scope
        piece.upright = sideways && (scope.upright || scope.mixed && isMixedVerticalUpright(text, character.offset))
        if (piece.upright && documentRun == null) piece.width = scope.usedSize
        val previous = pieces.lastOrNull()
        val previousFont = previous?.documentRun
        if (first > chunkStart && documentRun != null && previous != null && previousFont != null &&
            previous.level == level && svgFontKernStylesMatch(previous.character.scope.style, scope.style)
        ) {
            val kern = previousFont.kerning(documentRun, piece.rtl)
            previous.spacing += kern
            previous.gapAfter += kern
        }
        var adjustment = character.scope.adjustment
        while (adjustment != null) {
            adjustment.first = minOf(adjustment.first, pieces.size)
            adjustment.after = pieces.size + 1
            adjustment = adjustment.parent
        }
        pieces.add(piece)
    }

    private fun characterAt(offset: Int, first: Int, end: Int): Int {
        var low = first
        var high = end
        while (low < high) {
            val middle = (low + high) ushr 1
            if (characters[middle].offset < offset) low = middle + 1 else high = middle
        }
        return low
    }

    private fun offsetAt(index: Int): Int = if (index < characters.size) characters[index].offset else text.length

    private fun areaBaselines(area: SvgTextArea, pieces: List<TextPiece>, lines: List<TextChunk>): FloatArray = area.baselines(
        lines.size,
        { line -> lines.getOrNull(line + 1)?.let { if (it.wrapped) -1 else it.origin.offset } ?: text.length },
        { line ->
            val chunk = lines[line]
            var height = 0f
            for (index in chunk.first until chunk.alignmentEnd) {
                val scope = pieces[index].character.scope
                height = maxOf(height, scope.style.textAreaLineIncrement(scope.font.size))
            }
            if (chunk.first < chunk.alignmentEnd) height else chunk.origin.scope.run { style.textAreaLineIncrement(font.size) }
        },
        { line, height ->
            val chunk = lines[line]
            val scope = if (chunk.first < chunk.after) pieces[chunk.first].character.scope else chunk.origin.scope
            val documentFont = scope.documentFonts?.primary
            val ascent = documentFont?.let { -it.ascent } ?: scope.metrics.ascent
            val descent = documentFont?.descent ?: scope.metrics.descent
            svgTextAreaAscent(height, ascent, descent) - scope.baseline
        },
    )

    private fun draw(pieces: List<TextPiece>, chunks: List<TextChunk>, clipWidth: Float?, ellipsize: Boolean): SvgTextInlineClip? {
        var x = 0f
        var lineStart = 0f
        var y = rootScope.blockPositionOffset
        var previousPath: TextOnPath? = null
        val sidewaysRotation = if (sideways) Matrix33.makeRotate(sidewaysAngle) else null
        var previousDescent = wrapLineAdvance - wrapAscent
        var inlineClip: SvgTextInlineClip? = null
        var markerFragment: TextFragment? = null
        var markerRun: SkikoGlyphRun? = null
        val area = textArea
        val baselines = area?.let { areaBaselines(it, pieces, chunks) }
        for (lineIndex in chunks.indices) {
            val chunk = chunks[lineIndex]
            val origin = chunk.origin
            val onPath = origin.scope.onPath
            if (onPath !== previousPath) {
                if (onPath == null) {
                    previousPath?.let { it.curve.endPoint(it.reversed, it.offset) }?.let {
                        if (sideways) {
                            val sign = sidewaysAngle / 90f
                            x = it.y * sign
                            y = -it.x * sign + origin.scope.blockPositionOffset
                        } else {
                            x = it.x
                            y = it.y
                        }
                    }
                } else {
                    x = onPath.offset
                    y = 0f
                }
                previousPath = onPath
            }
            val inlinePosition = chunk.inlinePosition
            if (inlinePosition != null) {
                x = inlinePosition.x
                y = inlinePosition.baseline
                previousDescent = inlinePosition.bottom - y
            } else if (baselines != null) {
                y = baselines[lineIndex]
                if (!y.isFinite()) break
            } else {
                var ascent = wrapAscent
                var descent = wrapLineAdvance - wrapAscent
                if (wrapWidth != null && onPath == null) {
                    for (index in chunk.first until chunk.alignmentEnd) {
                        val scope = pieces[index].character.scope
                        val height = scope.style.textLineAdvance(scope.font.size)
                        if (height == 0f) continue
                        val before = lineAscent(scope, height, sideways && pieces[index].upright)
                        ascent = maxOf(ascent, before)
                        descent = maxOf(descent, height - before)
                    }
                }
                if (chunk.wrapped) {
                    x = lineStart
                    y += (previousDescent + ascent) * lineAdvanceSign
                } else {
                    origin.lineAdvance?.let { advance ->
                        x = lineStart
                        if (chunk.first != 0) {
                            val distance = if (wrapWidth != null && onPath == null) {
                                advance - wrapLineAdvance + previousDescent + ascent
                            } else advance
                            y += distance * lineAdvanceSign
                        }
                    }
                    if (chunk.first == 0 && origin.x.isFinite()) lineStart = origin.x
                    if (origin.x.isFinite()) x = origin.x
                    if (origin.y.isFinite()) y = origin.y + origin.scope.blockPositionOffset
                    if (chunk.first == 0) {
                        y += (origin.lineAdvance ?: 0f) * lineAdvanceSign
                        if (inlineLayout != null) y += ascent
                    }
                    val firstPiece = pieces.getOrNull(chunk.first)?.takeIf { it.character === origin }
                    x += firstPiece?.chunkDx ?: origin.dx
                    y += origin.dy
                }
                previousDescent = descent
            }
            val flow = paragraphScope(origin.scope)
            // Bidi reorders glyphs within a vertical column without reversing its anchor.
            val baseRtl = flow.style.isRightToLeftText() && !(sideways && flow.upright)
            val rtl = baseRtl && (!sideways || onPath != null)
            if (!chunk.wrapped && chunk.first < chunk.after) {
                val shift = pieces[chunk.first].chunkShift
                x += if (rtl) -shift else shift
            }
            val width = svgTextLineWidth(chunk.first, chunk.alignmentEnd, chunk.after, chunk.trailingSpaceLimit) { pieces[it].advance }
            inlineLayout?.measureLine?.invoke(width, y + previousDescent)
            val advanceEnd = x + if (rtl) -(width + chunk.indent) else width + chunk.indent
            val textAnchor = flow.style["text-anchor"]
            if (clipWidth != null && inlineClip == null && onPath == null) {
                inlineClip = SvgTextInlineClip(x, clipWidth, textAnchor, rtl, sidewaysAngle)
            }
            val loopStart = onPath?.let { svgTextLoopStart(it.offset, it.curve.length, textAnchor, rtl) } ?: 0.0
            if (area != null) {
                if (width > area.width) continue
                x = area.lineLeft(width)
            } else x += svgInlineLineOffset(if (onPath == null) wrapWidth else null, width, textAnchor, flow.style, rtl, chunk.indent)
            val paragraphRtl = chunk.paragraphRtl ?: baseRtl
            val visual = chunk.visualPieces(pieces, paragraphRtl)
            val hanging = if (paragraphRtl && chunk.alignmentEnd < chunk.after) {
                svgTextAdvance(chunk.first, chunk.after) { pieces[it].advance } - width
            } else 0f
            var marker: Float? = null
            var markerWidth = 0f
            val clip = inlineClip
            if (ellipsize && onPath == null && clip != null && visual.isNotEmpty() && clip.overflows(x, width, rtl)) {
                val scope = rootScope
                val run = markerRun ?: run {
                    val first = glyphRuns.size
                    Shaper.makeShapeDontWrapOrReorder().use {
                        it.shapeSvgSpan("…", scope.nativeFont, 0, scope.font.features.resolve(false), glyphRuns, scope.style.language)
                    }
                    glyphRuns.getOrNull(first).also { markerRun = it }
                }
                val glyphWidth = run?.advance ?: 0f
                val upright = sideways && scope.upright
                markerWidth = if (upright) scope.usedSize else glyphWidth
                marker = clip.ellipsisPosition(x - hanging, markerWidth, rtl, visual.size, { index ->
                    val character = visual[index].character
                    character.space && !character.scope.preserveSpace
                }) { visual[it].advance }
                if (marker != null && scope.visible && run != null) {
                    val baseline = y + scope.baseline + scope.mixedSidewaysBaseline
                    val transform = if (upright) {
                        val center = centralBaseline(scope.nativeFont, scope.metrics)
                        Matrix33.makeTranslate(-baseline - glyphWidth * .5f, marker + markerWidth * .5f + center)
                    } else {
                        val placement = Matrix33.makeTranslate(marker, baseline)
                        sidewaysRotation?.makeConcat(placement) ?: placement
                    }
                    val fragment = markerFragment ?: TextFragment(scope.style, scope.opacityGroups, scope.baseline, scope.decorations, false).also {
                        markerFragment = it
                        fragments.add(it)
                    }
                    fragment.addGlyphs(run, 0, run.glyphs.size, 0f, transform, colorFonts, forClip)
                    if (scope.decorations != null) {
                        val decorationTransform = if (upright) {
                            checkNotNull(sidewaysRotation).makeConcat(Matrix33.makeTranslate(marker, baseline))
                        } else transform
                        fragment.decorate(0f, markerWidth, marker, y, 1f, decorationTransform, sideways)
                    }
                }
            }
            x -= hanging
            var previousCenter = Float.NaN
            for (piece in visual) {
                val character = piece.character
                val scope = character.scope
                if (piece.rtl) x += piece.spacing
                if (piece.relative) {
                    x += piece.dx
                    y += character.dy
                }
                val baseline = y + scope.baseline + if (piece.upright) 0f else scope.mixedSidewaysBaseline
                val midpoint = piece.width * 0.5f
                if (onPath != null && onPath.autoSpacing && !onPath.stretch && piece.adjustedBy == null) {
                    if (previousCenter.isFinite()) x += onPath.curve.spacing(previousCenter, x + midpoint, onPath.reversed, loopStart)
                    previousCenter = x + midpoint
                } else previousCenter = Float.NaN
                require(x.isFinite() && baseline.isFinite() && piece.scale.isFinite()) { "Invalid SVG text position" }
                val retained = marker == null || if (rtl) x >= marker + markerWidth else x + piece.width <= marker
                if (retained && scope.visible && (piece.documentRun?.size ?: scope.usedSize) > 0f && piece.scale > 0f) {
                    val tangent = onPath?.curve?.matrixAt(x + midpoint, onPath.reversed, loopStart)
                    if (onPath == null || tangent != null) {
                        val uprightGlyph = piece.upright
                        val documentRun = piece.documentRun
                        val center = if (uprightGlyph && documentRun == null) centralBaseline(checkNotNull(piece.run).font) else 0f
                        var transform = when {
                            uprightGlyph && documentRun != null -> Matrix33.makeTranslate(-baseline, x)
                            uprightGlyph -> Matrix33.makeTranslate(-baseline - piece.glyphWidth * 0.5f, x + midpoint + center * piece.scale)
                            else -> Matrix33.makeTranslate(if (tangent == null) x else -midpoint, baseline)
                        }
                        if (character.rotate != 0f) transform = transform.makeConcat(Matrix33.makeRotate(character.rotate))
                        if (piece.scale != 1f) {
                            transform = if (uprightGlyph) transform.makePreScale(1f, piece.scale) else transform.makePreScale(piece.scale, 1f)
                        }
                        val warp = if (onPath?.stretch == true) {
                            val origin = x + midpoint
                            ({ point: Point -> onPath.curve.warpPoint(origin + point.x, point.y, onPath.reversed) })
                        } else null
                        var local = transform
                        if (tangent != null) transform = tangent.makeConcat(transform)
                        else if (!uprightGlyph && sidewaysRotation != null) transform = sidewaysRotation.makeConcat(transform)
                        val decorationBase = transform
                        if (sideways && scope.inverted) {
                            val pivotX = if (uprightGlyph) piece.glyphWidth * 0.5f else midpoint / piece.scale
                            val pivotY = if (uprightGlyph) -center else (scope.metrics.ascent + scope.metrics.descent) * 0.5f
                            val inversion = Matrix33.makeTranslate(2f * pivotX, 2f * pivotY)
                                .makeConcat(Matrix33.makeRotate(180f))
                            transform = transform.makeConcat(inversion)
                            if (warp != null) local = local.makeConcat(inversion)
                        }
                        val fragment = piece.fragment
                        if (documentRun != null) fragment.addDocumentGlyphs(documentRun, transform, local, warp)
                        else fragment.addGlyphs(checkNotNull(piece.run), piece.glyphStart, piece.glyphEnd, piece.left, transform, colorFonts, forClip, local, warp)
                        val left = if (piece.rtl) -piece.spacing else 0f
                        val right = piece.width + if (piece.rtl) 0f else piece.spacing
                        if (right > left) {
                            val decorationTransform = if (uprightGlyph && scope.decorations != null) {
                                checkNotNull(sidewaysRotation).makeConcat(Matrix33.makeTranslate(x, baseline)).makePreScale(piece.scale, 1f)
                            } else decorationBase
                            fragment.decorate(left, right, x, y, piece.scale, decorationTransform, sideways || tangent != null || character.rotate != 0f)
                        }
                    }
                }
                x += piece.width
                if (!piece.rtl) x += piece.spacing
            }
            x = advanceEnd
        }
        return inlineClip
    }
}

private class TextScope(
    val style: SvgStyle,
    val font: SkikoTextFont,
    val nativeFont: Font,
    val metrics: FontMetrics,
    val documentFonts: SvgFontChoices?,
    val positions: SvgTextPositions?,
    val adjustment: TextAdjustment?,
    val onPath: TextOnPath?,
    val preserveSpace: Boolean,
    val dominant: String,
    val baseline: Float,
    val blockPositionOffset: Float,
    val mixedSidewaysBaseline: Float,
    val opacityGroups: List<SvgTextOpacityGroup>,
    val decorations: TextDecorations?,
    val visible: Boolean,
    val bidiScope: SvgBidiScope?,
) {
    val usedSize = nativeFont.size
    val inverted = (style.legacyVerticalGlyphAngle() ?: 0) >= 180
    val upright = onPath == null && style.usesUprightVerticalOrientation()
    val mixed = onPath == null && style.usesMixedVerticalOrientation()
}

private class TextCharacter(
    val offset: Int, var scope: TextScope, val x: Float, val y: Float,
    val dx: Float, val dy: Float, val rotate: Float, val space: Boolean,
    val lineAdvance: Float?,
) {
    var alternate: List<SvgFontReference>? = null
    var alternateEnd = 0
    var alternateContinuation = false

    fun startsChunkAfter(first: TextCharacter): Boolean = !alternateContinuation &&
        (lineAdvance != null || !x.isNaN() || !y.isNaN() || scope.onPath !== first.scope.onPath)
}

private class TextAdjustment(private val length: Float, private val stretch: Boolean, val parent: TextAdjustment?) {
    var enabled = true
    val needsGlyphSpacing: Boolean get() = enabled && !stretch || parent?.needsGlyphSpacing == true
    var first = Int.MAX_VALUE
    var after = 0

    private fun canAddGap(previous: TextPiece, next: TextPiece): Boolean =
        (next.relative || next.character.x.isNaN() && next.character.y.isFinite() &&
            next.character.lineAdvance == null && previous.character.scope.onPath === next.character.scope.onPath) &&
        (previous.adjustedBy == null || previous.adjustedBy !== next.adjustedBy)

    fun apply(pieces: List<TextPiece>) {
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

private class TextOnPath(val curve: TextCurve, val offset: Float, val reversed: Boolean, val stretch: Boolean, val autoSpacing: Boolean)

private class TextCurve(reference: SvgTextPath, private val step: () -> Unit) {
    private val path = reference.path
    val declaredLength = reference.declaredLength
    private val measure = PathMeasure(path.native)
    private var contourStart = 0f
    val length: Float
    private val singleClosedContour = reference.singleClosedSubpath

    init {
        var total = 0f
        do {
            step()
            total += measure.length
        } while (measure.nextContour())
        require(total.isFinite()) { "Invalid SVG text path length" }
        length = total
        measure.setPath(path.native, false)
    }

    fun matrixAt(distance: Float, reversed: Boolean, loopStart: Double): Matrix33? {
        val position = if (singleClosedContour) {
            svgTextLoopPosition(distance, loopStart, length, reversed) ?: return null
        } else {
            if (distance < 0f || distance > length) return null
            if (reversed) length - distance else distance
        }
        if (!seek(position, reversed)) return null
        val matrix = measure.getMatrix(position - contourStart, true, true) ?: return null
        return if (reversed) matrix.makeConcat(Matrix33.makeScale(-1f, -1f)) else matrix
    }

    fun spacing(from: Float, to: Float, reversed: Boolean, loopStart: Double): Float {
        if (to <= from) return 0f
        fun position(distance: Float): Float? = if (singleClosedContour) {
            svgTextLoopPosition(distance, loopStart, length, reversed)
        } else if (distance in 0f..length) {
            if (reversed) length - distance else distance
        } else null
        val start = position(from) ?: return 0f
        val end = position(to) ?: return 0f
        if (!seek(start, reversed)) return 0f
        val localEnd = end - contourStart
        if (localEnd !in 0f..measure.length) return 0f
        val a = measure.getPosition(start - contourStart) ?: return 0f
        val b = measure.getPosition(localEnd) ?: return 0f
        return svgTextCurveSpacing(to - from, b.x - a.x, b.y - a.y)
    }

    fun endPoint(reversed: Boolean, offset: Float): Point? {
        val distance = if (singleClosedContour) svgTextLoopDistance(offset, length, reversed)
        else if (reversed) 0f else length
        return if (seek(distance, reversed)) measure.getPosition(distance - contourStart) else null
    }

    fun warpPoint(distance: Float, normal: Float, reversed: Boolean): Point {
        step()
        val along = if (singleClosedContour) distance else distance.coerceIn(0f, length)
        val position = if (singleClosedContour) svgTextLoopDistance(along, length, reversed)
        else if (reversed) length - along else along
        check(seek(position, reversed))
        val local = position - contourStart
        val point = checkNotNull(measure.getPosition(local))
        val tangent = checkNotNull(measure.getTangent(local))
        val direction = if (reversed) -1f else 1f
        val extension = if (singleClosedContour) 0f else distance - along
        return Point(point.x + direction * (extension * tangent.x - normal * tangent.y),
            point.y + direction * (extension * tangent.y + normal * tangent.x))
    }

    fun close() = measure.close()

    private fun seek(distance: Float, reversed: Boolean): Boolean {
        if (distance < 0f || distance > length) return false
        if (distance < contourStart || !reversed && contourStart > 0f && distance == contourStart) {
            step()
            measure.setPath(path.native, false)
            contourStart = 0f
        }
        while (measure.length <= 0f || distance > contourStart + measure.length ||
            reversed && distance < length && distance == contourStart + measure.length
        ) {
            val previous = measure.length
            step()
            if (!measure.nextContour()) return false
            contourStart += previous
        }
        return true
    }
}

private fun Font.typographicCentralBaseline(): Float? = typeface?.use { face ->
    val units = face.unitsPerEm
    if (units <= 0) return@use null
    face.getTableData("OS/2")?.use tableData@{ table ->
        val bytes = table.bytes
        if (bytes.size < 72) return@tableData null
        fun signedShort(offset: Int) =
            ((bytes[offset].toInt() shl 8) or (bytes[offset + 1].toInt() and 0xff))
        val ascent = signedShort(68)
        val descent = signedShort(70)
        svgTypographicCenter(ascent, descent, units, size)
    }
}

private fun baselineOffset(value: String, metrics: FontMetrics): Float = when (value) {
    "middle" -> kotlin.math.abs(metrics.xHeight) * 0.5f
    "hanging" -> -metrics.ascent * 0.8f
    "mathematical" -> -metrics.ascent * 0.5f
    "text-top", "text-before-edge", "before-edge" -> -metrics.ascent
    "ideographic", "text-bottom", "text-after-edge", "after-edge" -> -metrics.descent
    else -> 0f
}

private class TextPiece(
    val character: TextCharacter,
    val fragment: TextFragment,
    val run: SkikoGlyphRun?,
    val glyphStart: Int,
    val glyphEnd: Int,
    val left: Float,
    var width: Float,
    val level: Int,
    val relative: Boolean,
    var spacing: Float,
    var gapAfter: Float,
    val documentRun: SvgFontRun?,
) {
    val glyphWidth = width
    var upright = false
    var scale = 1f
    var dx = if (relative) character.dx else 0f
    var chunkDx = if (relative) 0f else character.dx
    val continuesInlinePosition: Boolean get() = character.x.isNaN() && character.y.isFinite() && character.lineAdvance == null
    var adjustedBy: TextAdjustment? = null
    var chunkShift = 0f
    var bidiBoundaryBefore = Int.MAX_VALUE
    val rtl: Boolean get() = level and 1 != 0
    val advance: Float get() = width + spacing + dx
}

private class TextChunk(
    val first: Int, val after: Int, val origin: TextCharacter, val paragraphRtl: Boolean?, val wrapped: Boolean = false,
    val alignmentEnd: Int = after,
    val trailingSpaceLimit: Float? = null, val indent: Float = 0f, val inlinePosition: SvgInlineLinePosition? = null,
) {
    fun visualPieces(pieces: List<TextPiece>, rtl: Boolean): List<TextPiece> = svgBidiLineVisualOrder(
        pieces.subList(first, after), alignmentEnd - first, rtl, { it.character.offset }, TextPiece::level, TextPiece::bidiBoundaryBefore,
    )
}
