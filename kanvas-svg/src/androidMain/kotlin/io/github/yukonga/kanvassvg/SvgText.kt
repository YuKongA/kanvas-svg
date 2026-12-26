package io.github.yukonga.kanvassvg

import android.annotation.TargetApi
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.fonts.Font
import android.graphics.text.MeasuredText
import android.graphics.text.TextRunShaper
import android.icu.lang.UCharacter
import android.icu.lang.UProperty
import android.icu.text.BreakIterator
import android.os.Build
import androidx.compose.ui.graphics.PathSegment
import androidx.compose.ui.graphics.asComposePath
import io.github.yukonga.kanvassvg.graphics.Canvas as SvgCanvas
import io.github.yukonga.kanvassvg.graphics.Matrix as SvgMatrix
import io.github.yukonga.kanvassvg.graphics.Paint as SvgPaint
import io.github.yukonga.kanvassvg.graphics.Path as SvgPath
import io.github.yukonga.kanvassvg.graphics.RectF as SvgRectF
import java.nio.ByteBuffer
import java.text.Bidi
import java.util.Locale

private class AndroidTextRun(
    override val path: SvgPath,
    override val style: SvgStyle,
    override val opacityGroups: List<SvgTextOpacityGroup>,
) : SvgTextRun {
    private var glyphs: MutableList<PlacedGlyphs>? = null
    override var colorGlyphBounds: SvgRectF? = null
        private set
    override var positionedGlyphBounds: SvgRectF? = null
        private set

    fun includeBounds(bounds: RectF, transform: Matrix, colored: Boolean) {
        if (bounds.isEmpty) return
        transform.mapRect(bounds)
        if (colored) {
            colorGlyphBounds?.native?.union(bounds) ?: run { colorGlyphBounds = SvgRectF(RectF(bounds)) }
        } else {
            positionedGlyphBounds?.native?.union(bounds) ?: run { positionedGlyphBounds = SvgRectF(RectF(bounds)) }
        }
    }

    fun addGlyphs(draw: PlacedGlyphs) {
        val draws = glyphs ?: ArrayList<PlacedGlyphs>().also { glyphs = it }
        draws.add(draw)
    }

    override fun drawColorGlyphs(canvas: SvgCanvas, alpha: Int) {
        if (colorGlyphBounds == null || alpha == 0) return
        drawGlyphs(canvas.native, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.alpha = alpha }, colored = true)
    }

    override fun drawPositionedGlyphs(canvas: SvgCanvas, paint: SvgPaint) {
        val bounds = positionedGlyphBounds ?: return
        val nativePaint = canvas.nativePaint(paint) {
            RectF(bounds.native).apply {
                if (paint.style == SvgPaint.Style.STROKE) {
                    val outset = paint.strokeWidth * maxOf(1f, paint.strokeMiter)
                    inset(-outset, -outset)
                }
            }
        } ?: return
        drawGlyphs(canvas.native, Paint(nativePaint), colored = false)
    }

    private fun drawGlyphs(canvas: Canvas, paint: Paint, colored: Boolean) {
        val draws = glyphs ?: return
        val shader = paint.shader
        val shaderMatrix = shader?.let { Matrix().apply { it.getLocalMatrix(this) } }
        val inverse = shader?.let { Matrix() }
        paint.isSubpixelText = true
        try {
            for (draw in draws) {
                if (draw.colored != colored) continue
                if (shader != null && inverse != null) {
                    if (draw.transform.invert(inverse)) {
                        // Keep SVG paint coordinates fixed while positioning the glyph on the canvas.
                        if (shaderMatrix != null) inverse.preConcat(shaderMatrix)
                        shader.setLocalMatrix(inverse)
                    } else {
                        shader.setLocalMatrix(shaderMatrix)
                    }
                }
                val save = canvas.save()
                try {
                    canvas.concat(draw.transform)
                    draw.draw(canvas, paint)
                } finally {
                    canvas.restoreToCount(save)
                }
            }
        } finally {
            shader?.setLocalMatrix(shaderMatrix)
        }
    }
}

private interface PlacedGlyphs {
    val transform: Matrix
    val colored: Boolean

    fun draw(canvas: Canvas, paint: Paint)
}

@TargetApi(Build.VERSION_CODES.S)
private class NativeGlyphs(
    private val ids: IntArray,
    private val positions: FloatArray,
    private val font: Font,
    override val transform: Matrix,
    private val size: Float,
    private val linear: Boolean,
    private val skewX: Float,
    private val scaleX: Float,
    private val fakeBold: Boolean,
    override val colored: Boolean,
) : PlacedGlyphs {
    override fun draw(canvas: Canvas, paint: Paint) {
        paint.textSize = size
        paint.isLinearText = linear
        paint.textSkewX = skewX
        paint.textScaleX = scaleX
        paint.isFakeBoldText = fakeBold
        canvas.drawGlyphs(ids, 0, positions, 0, ids.size, font, paint)
    }
}

@TargetApi(Build.VERSION_CODES.S)
private object TextShapingApi31 {
    fun centralBaseline(paint: Paint): Float? {
        // A space selects the face even when a particular run falls back for some glyphs.
        val shaped = TextRunShaper.shapeTextRun(" ", 0, 1, 0, 1, 0f, 0f, false, paint)
        return if (shaped.glyphCount() == 0) null else shaped.getFont(0).typographicCentralBaseline(paint.textSize)
    }

    fun place(
        piece: TextPiece,
        content: CharArray,
        contextual: Boolean,
        glyphPaint: Lazy<Paint>,
        colorFonts: MutableMap<Font, Boolean>,
        transform: Matrix,
        bounds: RectF,
        uprightCenter: Float?,
    ): Boolean {
        val paint = piece.paint
        val start = piece.character.offset
        val before = if (contextual) piece.contextStart else start
        val after = if (contextual) piece.contextEnd else piece.end
        val shaped = TextRunShaper.shapeTextRun(content, start, piece.end - start, before, after - before, 0f, 0f, piece.rtl, paint)
        val count = shaped.glyphCount()
        if (count == 0) return false
        val centers = if (uprightCenter != null) HashMap<Font, Float>() else null
        fun centerAdjustment(font: Font): Float {
            if (uprightCenter == null || centers == null) return 0f
            return centers.getOrPut(font) {
                (font.typographicCentralBaseline(paint.textSize) ?: uprightCenter) - uprightCenter
            }
        }
        if (!contextual && (0 until count).none { index ->
            val font = shaped.getFont(index)
            colorFonts.getOrPut(font) { isColorFont(font) } || centerAdjustment(font) != 0f
        }) return false

        val run = piece.fragment.glyphs
        val metrics = glyphPaint.value
        metrics.textSize = paint.textSize
        metrics.isLinearText = paint.isLinearText
        metrics.textSkewX = paint.textSkewX
        metrics.textScaleX = paint.textScaleX
        metrics.isFakeBoldText = paint.isFakeBoldText
        var first = 0
        while (first < count) {
            val font = shaped.getFont(first)
            var end = first + 1
            while (end < count && shaped.getFont(end) === font) end++
            val colored = colorFonts.getOrPut(font) { isColorFont(font) }
            val placement = Matrix(transform)
            val adjustment = centerAdjustment(font)
            if (adjustment != 0f) placement.preTranslate(0f, adjustment)
            val ids = IntArray(end - first)
            val positions = FloatArray(ids.size * 2)
            for (index in first until end) {
                val offset = index - first
                ids[offset] = shaped.getGlyphId(index)
                val x = shaped.getGlyphX(index)
                val y = shaped.getGlyphY(index)
                positions[offset * 2] = x
                positions[offset * 2 + 1] = y
                font.getGlyphBounds(ids[offset], metrics, bounds)
                bounds.offset(x, y)
                run.includeBounds(bounds, placement, colored)
            }
            run.addGlyphs(NativeGlyphs(
                ids, positions, font, placement, paint.textSize, paint.isLinearText,
                paint.textSkewX, paint.textScaleX, paint.isFakeBoldText, colored,
            ))
            first = end
        }
        return true
    }
}

private class MeasuredTextRun(content: CharArray, val paint: Paint, val rtl: Boolean) {
    val length = content.size
    val text: MeasuredText = MeasuredText.Builder(content).appendStyleRun(paint, length, rtl).build()
}

private class LegacyGlyphs(
    private val run: MeasuredTextRun,
    private val start: Int,
    private val end: Int,
    override val transform: Matrix,
    override val colored: Boolean,
) : PlacedGlyphs {
    override fun draw(canvas: Canvas, paint: Paint) {
        val font = run.paint
        paint.typeface = font.typeface
        paint.textSize = font.textSize
        paint.textScaleX = font.textScaleX
        paint.textSkewX = font.textSkewX
        paint.isLinearText = font.isLinearText
        paint.textLocales = font.textLocales
        paint.letterSpacing = font.letterSpacing
        paint.wordSpacing = font.wordSpacing
        paint.fontFeatureSettings = font.fontFeatureSettings
        paint.fontVariationSettings = font.fontVariationSettings
        paint.isFakeBoldText = font.isFakeBoldText
        canvas.drawTextRun(run.text, start, end, 0, run.length, 0f, 0f, run.rtl, paint)
    }
}

private class LegacyTextShaping {
    private val contexts = HashMap<Int, MeasuredTextRun>()
    private val ink = Rect()

    fun place(piece: TextPiece, content: CharArray, contextual: Boolean, colored: Boolean, transform: Matrix, bounds: RectF) {
        val character = piece.character
        val paint = piece.paint
        val before = if (contextual) piece.contextStart else character.offset
        val after = if (contextual) piece.contextEnd else piece.end
        val run = if (contextual) {
            contexts.getOrPut(before) { MeasuredTextRun(content.copyOfRange(before, after), paint, piece.rtl) }
        } else MeasuredTextRun(content.copyOfRange(before, after), paint, piece.rtl)
        val start = character.offset - before
        val end = piece.end - before
        run.text.getBounds(start, end, ink)
        if (ink.isEmpty) return
        bounds.set(ink)
        val glyphs = piece.fragment.glyphs
        glyphs.includeBounds(bounds, transform, colored)
        glyphs.addGlyphs(LegacyGlyphs(run, start, end, Matrix(transform), colored))
    }
}

private inline fun Font.forEachTable(visit: (ByteBuffer, Int) -> Unit) {
    // Read the public font buffer's OpenType table directory with bounds checks, including collection faces.
    val data = buffer
    val limit = data.limit()
    if (limit < 12) return
    val header = if (data.getInt(0) == 0x74746366) { // ttcf
        val offsetPos = 12 + ttcIndex * 4
        if (ttcIndex < 0 || offsetPos + 4 > limit) return
        data.getInt(offsetPos)
    } else 0
    if (header < 0 || header + 12 > limit) return
    val tables = data.getShort(header + 4).toInt() and 0xffff
    val maxTables = (limit - (header + 12)) / 16
    val count = minOf(tables, maxTables)
    for (index in 0 until count) visit(data, header + 12 + index * 16)
}

private fun isColorFont(font: Font): Boolean {
    font.forEachTable { data, entry ->
        when (data.getInt(entry)) {
            0x43424454, 0x73626978, 0x434f4c52, 0x53564720 -> return true // CBDT, sbix, COLR, SVG
        }
    }
    return false
}

private fun Font.typographicCentralBaseline(size: Float): Float? {
    var units = 0
    var ascent = 0
    var descent = 0
    forEachTable { data, entry ->
        val tag = data.getInt(entry)
        if (tag != 0x68656164 && tag != 0x4f532f32) return@forEachTable // head, OS/2
        val offset = data.getInt(entry + 8)
        val sizeNeeded = if (tag == 0x68656164) 20 else 72
        if (data.getInt(entry + 12) < sizeNeeded || offset !in 0..(data.limit() - sizeNeeded)) return@forEachTable
        if (tag == 0x68656164) {
            units = data.getShort(offset + 18).toInt() and 0xffff
        } else {
            ascent = data.getShort(offset + 68).toInt()
            descent = data.getShort(offset + 70).toInt()
        }
    }
    return svgTypographicCenter(ascent, descent, units, size)
}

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
): List<SvgTextRun> = SvgTextLayout(viewport, styles, fontTarget, textForId, pathForId, forClip, inlineLayout).layout(node, style)

private const val MAX_TEXT_SOURCE_UNITS = 65_536
private const val MAX_TEXT_PATH_STEPS = 16_384
private const val MAX_TEXT_FONT_SIZE = 16_384f

private class SvgTextLayout(
    private val viewport: SvgViewport,
    private val styles: SvgStyles,
    private val fontTarget: SvgFontTargetLookup,
    private val textForId: (SvgNode) -> String?,
    pathForId: (SvgNode) -> SvgTextPath?,
    private val forClip: Boolean,
    private val inlineLayout: SvgInlineLayout?,
) {
    private val text = StringBuilder()
    private val characters = ArrayList<TextCharacter>()
    private val ligatureBoundaries by lazy {
        svgFontLigatureBoundaries(characters.size) { index ->
            val character = characters[index]
            character.dx != 0f || character.dy != 0f || character.rotate != characters[index - 1].rotate
        }
    }
    private val adjustments = ArrayList<SvgTextLengthAdjustment>()
    private val fragments = ArrayList<TextFragment>()
    private lateinit var rootScope: TextScope
    private var hasBidiScopes = false
    private var hasTabs = false
    private val fonts = HashMap<TextFont, Paint>()
    private val nativeFontProbes by lazy { HashMap<Pair<TextFont, SvgFontFamily>, Paint?>() }
    private val manualTrackingFonts by lazy { HashMap<TextFont, Paint>() }
    private val noLigatureFonts by lazy { HashMap<Paint, Paint>() }
    private val horizontalCenters by lazy { HashMap<Paint, Float>() }
    private val curves = SvgTextPathCache(pathForId) { reference ->
        TextCurve(reference) { require(++pathSteps <= MAX_TEXT_PATH_STEPS) { "SVG text path work exceeds its limit" } }
    }
    private val colorFonts = HashMap<Font, Boolean>()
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
        collect(node, style, null)
        if (characters.isEmpty()) return emptyList()
        applySvgFirstLetter(node, styles, text, characters, { it.offset }, { it.lineAdvance != null }, { it.scope }, { it.style },
            { parent, pseudo -> textScope(pseudo, TextFont(pseudo), parent.positions, parent.adjustment, parent.onPath, parent) },
            { character, scope -> character.scope = scope },
        )
        val units = CharArray(text.length) { text[it] }
        val pieces = ArrayList<TextPiece>()
        val chunks = ArrayList<TextChunk>()
        val breaks = lazy { BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(String(units)) } }
        val advances = lazy { FloatArray(units.size) }
        var first = 0
        while (first < characters.size) {
            val origin = characters[first]
            var end = first + 1
            while (end < characters.size && !characters[end].startsChunkAfter(origin)) end++
            val from = pieces.size
            val paragraphRtl = shapeChunk(units, first, end, breaks, advances, pieces)
            chunks.add(TextChunk(from, pieces.size, origin, paragraphRtl))
            first = end
        }
        val overflow = if (area == null) style["text-overflow"] else null
        val clipWidth = wrapWidth?.takeIf { overflow == "clip" || overflow == "ellipsis" }
        val ellipsize = overflow == "ellipsis"
        val width = wrapWidth?.takeIf(Float::isFinite)
        if (hasTabs) {
            for (chunk in chunks) {
                if (width == null || chunk.origin.scope.onPath != null) resolveTabs(pieces, chunk, 0f)
            }
        }
        for (adjustment in adjustments) adjustment.apply(pieces)
        if (width == null) return draw(units, pieces, chunks, clipWidth, ellipsize)
        val breakClass = svgTextBreakClassifier(text)
        val inlineFlow = inlineLayout?.lineSpace?.let { lineSpace ->
            SvgInlineLineFlow(lineSpace, wrapLineAdvance) { start, end ->
                var ascent = wrapAscent
                var descent = wrapLineAdvance - wrapAscent
                for (index in start until end) {
                    val scope = pieces[index].character.scope
                    val height = scope.style.textLineAdvance(scope.fontSize)
                    if (height == 0f) continue
                    val before = lineAscent(scope, height, false)
                    ascent = maxOf(ascent, before)
                    descent = maxOf(descent, height - before)
                }
                ascent to descent
            }
        }
        val lines = buildList {
            for (chunkIndex in chunks.indices) {
                val chunk = chunks[chunkIndex]
                if (chunk.origin.scope.onPath != null) {
                    add(chunk)
                    continue
                }
                val indent = if (area == null && chunkIndex == 0) svgLength(style["text-indent"], width, viewport = viewport) else 0f
                inlineFlow?.startChunk(chunk.origin.lineAdvance ?: 0f)
                wrapSvgText(chunk.first, chunk.after, width,
                    { units[pieces[it].character.offset] == ' ' },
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
                    resolveTab = { index, lineOffset -> if (hasTabs) resolveTabPiece(pieces[index], lineOffset) },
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
        return draw(units, pieces, lines, clipWidth, ellipsize)
    }

    private fun collect(node: SvgNode, style: SvgStyle, parent: TextScope?) {
        if (style["display"] == "none" || parent != null && !styles.passesFontConditions(node, fontTarget)) return
        val area = textArea
        if (area != null && node.name == "textPath") return
        val font = TextFont(style)
        val positioned = wrapWidth == null || node.name == "textPath" || parent?.onPath != null
        val textLength = if (positioned) svgGeometrySize(node["textLength"], inlineExtent, Float.NaN, font.size, viewport) else Float.NaN
        val positions = if (area == null) SvgTextPositions(node, viewport, font.size, parent?.positions, positioned).let {
            if (it.isEmpty) it.parent else it
        } else null
        val initialBreaks = forcedBreaks
        val adjustment = if (textLength.isNaN()) {
            null
        } else {
            SvgTextLengthAdjustment(textLength, node["lengthAdjust"] == "spacingAndGlyphs", parent?.adjustment)
        }
        val onPath = if (node.name == "textPath") {
            if (parent?.onPath != null) return
            val curve = curves.resolve(node) ?: return
            if (curve.length <= 0f) return
            val offset = svgTextPathOffset(node["startOffset"], curve.length, curve.declaredLength, font.size, viewport)
            if (!offset.isFinite()) return
            TextOnPath(curve, offset, node["side"] == "right", node["method"] == "stretch", node["spacing"] == "auto")
        } else {
            parent?.onPath
        }
        val scope = textScope(style, font, positions, adjustment ?: parent?.adjustment, onPath, parent)
        if (parent == null) {
            rootScope = scope
            if (area == null && wrapWidth != null) {
                wrapLineAdvance = style.textLineAdvance(font.size)
                wrapAscent = lineAscent(scope, wrapLineAdvance, sideways && scope.upright)
            }
        }
        val alternate = if (node.name == "altGlyph") styles.documentFonts.alternates(node, style, fontTarget) else null
        val alternateStart = characters.size
        if (area != null && node.name == "switch") {
            node.textAreaSwitchChild { styles.passesFontConditions(it, fontTarget) }?.let { collect(it, styles.resolve(it, style), scope) }
            return
        }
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
        style: SvgStyle, font: TextFont, positions: SvgTextPositions?, adjustment: SvgTextLengthAdjustment?,
        onPath: TextOnPath?, parent: TextScope?,
    ): TextScope {
        require(font.size in 0f..MAX_TEXT_FONT_SIZE) { "SVG text font size exceeds its limit" }
        val documentFonts = styles.documentFonts.choices(style, fontTarget)
        val primary = documentFonts?.primary
        val manualTracking = font.letterSpacing != 0f
        val paint = if (manualTracking) manualTrackingFonts.getOrPut(font) { font.paint(styles.fonts, manualTracking = true) }
            else fonts.getOrPut(font) { font.paint(styles.fonts) }
        val dominant = when (val value = style["dominant-baseline"]) {
            null, "auto", "use-script", "no-change", "reset-size" -> parent?.dominant ?: style.defaultTextBaseline(onPath != null)
            else -> value
        }
        val alignment = when (val value = style["alignment-baseline"]) {
            null, "auto", "baseline" -> dominant
            else -> value
        }
        val shift = style.textBaselineShift(font.size, parent?.fontSize ?: font.size)
        fun offset(value: String) = primary?.baseline(value, font.size) ?: scopeBaselineOffset(value, paint)
        val baseline = if (parent == null) offset(alignment) else {
            val previous = if (dominant != parent.dominant) parent.dominant else alignment
            val previousOffset = parent.documentFonts?.primary?.baseline(previous, parent.fontSize) ?: scopeBaselineOffset(previous, parent.paint)
            parent.baseline + (offset(alignment) - previousOffset)
        }
        val opacityGroups = parent?.opacityGroups.orEmpty()
        val alpha = if (forClip || parent == null) 1f else svgLength(style["opacity"], 1f, 1f).coerceIn(0f, 1f)
        val shiftedBaseline = baseline - shift
        val bidiScope = SvgBidiScope.resolve(style, parent?.bidiScope, block = parent == null)
        hasBidiScopes = hasBidiScopes || bidiScope != null
        return TextScope(
            style = style,
            font = font,
            paint = paint,
            documentFonts = documentFonts,
            positions = positions,
            adjustment = adjustment,
            onPath = onPath,
            preserveSpace = style.preservesTextSpaces(),
            dominant = dominant,
            baseline = shiftedBaseline,
            blockPositionOffset = if (sideways && onPath == null && dominant == "alphabetic" && style.usesCentralSidewaysPosition()) {
                offset("central")
            } else 0f,
            opacityGroups = if (alpha < 1f) {
                opacityGroups + SvgTextOpacityGroup(alpha, style["color-interpolation"].equals("linearRGB", ignoreCase = true))
            } else opacityGroups,
            decorations = if (forClip) null else textDecorations(style, paint, shiftedBaseline, parent?.decorations),
            kerning = font.kerning ?: 0f,
            letterSpacing = if (manualTracking) font.letterSpacing else 0f,
            visible = style["visibility"] != "hidden" && style["visibility"] != "collapse",
            bidiScope = bidiScope,
        )
    }

    private fun horizontalCenter(paint: Paint): Float = horizontalCenters.getOrPut(paint) {
        val center = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) TextShapingApi31.centralBaseline(paint) else null
        center ?: baselineOffset("central", paint)
    }

    private fun scopeBaselineOffset(value: String, paint: Paint): Float =
        if (!sideways && value == "central") horizontalCenter(paint) else baselineOffset(value, paint)

    private fun lineAscent(scope: TextScope, height: Float, uprightGlyph: Boolean): Float {
        val center = if (uprightGlyph) 0f else {
            val centerOffset = scope.documentFonts?.primary?.baseline("central", scope.fontSize) ?: scopeBaselineOffset("central", scope.paint)
            centerOffset - scope.mixedSidewaysBaseline
        }
        // In vertical-lr the next column is on the ascent side of the rotated glyphs.
        return height * 0.5f + (center - scope.baseline) * lineAdvanceSign
    }

    private fun collectText(rawContent: String, scope: TextScope, ignoreIndentation: Boolean = true) {
        require(rawContent.length <= MAX_TEXT_SOURCE_UNITS - sourceUnits) { "SVG text source exceeds its limit" }
        sourceUnits += rawContent.length
        val hasCssCollapse = scope.style.hasWhiteSpaceCollapseDeclaration()
        if (ignoreIndentation && !scope.preserveSpace && !hasCssCollapse && isSvgTextIndentation(rawContent)) return
        val afterBoundary = text.isEmpty() || !text.last().isLetterOrDigit() || pendingSpace != null || pendingLineAdvance != null
        val content = svgTextTransform(rawContent, scope.style, afterBoundary)
        val discard = scope.style["white-space-collapse"] == "discard"
        val preserveBreaks = scope.onPath == null && scope.style.preservesTextBreaks()
        var index = 0
        while (index < content.length) {
            val start = index
            val codePoint = content.codePointAt(index)
            index += Character.charCount(codePoint)
            if (codePoint == '\r'.code && content.getOrNull(index) == '\n') index++
            when (codePoint) {
                '\u2028'.code, '\u2029'.code -> if (scope.onPath == null) breakLine(scope)
                '\r'.code, '\n'.code -> if (discard) Unit else if (preserveBreaks) {
                    breakLine(scope)
                } else if (scope.preserveSpace) appendSpace(scope)
                else if (hasCssCollapse && pendingLineAdvance == null && text.isNotEmpty() && text.last() != ' ') {
                    if (!pendingSegmentBreak) pendingSpace = scope
                    pendingSegmentBreak = true
                }
                ' '.code -> if (discard) Unit else if (scope.preserveSpace) {
                    appendSpace(scope)
                } else if (pendingLineAdvance == null && text.isNotEmpty() && pendingSpace == null && text.last() != ' ') {
                    pendingSpace = scope
                }
                '\t'.code -> if (discard) Unit else if (scope.preserveSpace) {
                    appendTab(scope)
                } else if (pendingLineAdvance == null && text.isNotEmpty() && pendingSpace == null && text.last() != ' ') {
                    pendingSpace = scope
                }
                else -> {
                    flushSpace(content, start)
                    append(codePoint, scope)
                }
            }
        }
    }

    private fun breakLine(scope: TextScope, style: SvgStyle = scope.style) {
        pendingSpace = null
        pendingSegmentBreak = false
        val area = textArea
        pendingLineAdvance = if (area == null) {
            (pendingLineAdvance ?: 0f) + if (wrapWidth != null) wrapLineAdvance else style.textLineAdvance(scope.fontSize)
        } else {
            area.breakLine(text.length, style, scope.fontSize)
            0f
        }
        forcedBreaks++
    }

    private fun appendSpace(scope: TextScope) {
        flushSpace()
        append(' '.code, scope)
    }

    private fun appendTab(scope: TextScope) {
        flushSpace()
        hasTabs = true
        append(' '.code, scope, tab = true)
    }

    private fun flushSpace(next: String? = null, offset: Int = 0) {
        val scope = pendingSpace ?: return
        val segmentBreak = pendingSegmentBreak
        pendingSpace = null
        pendingSegmentBreak = false
        if (segmentBreak && next != null && svgJoinsCollapsedSegmentBreak(text, next, offset, scope.style.language)) return
        append(' '.code, scope)
    }

    private fun append(codePoint: Int, scope: TextScope, tab: Boolean = false) {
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
            if (rotate.isNaN() && positions.rotate.isNotEmpty()) {
                rotate = positions.rotate[index.coerceAtMost(positions.rotate.lastIndex)]
            }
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
            offset = text.length,
            scope = scope,
            x = x,
            y = if (scope.onPath == null) y else Float.NaN,
            dx = if (dx.isNaN()) 0f else dx,
            dy = if (dy.isNaN()) 0f else dy,
            rotate = if (rotate.isNaN()) 0f else rotate % 360f,
            lineAdvance = pendingLineAdvance,
            tab = tab,
        ))
        pendingLineAdvance = null
        text.appendCodePoint(codePoint)
    }

    // Wrapped text lays out one paragraph even when the first glyph comes from a styled span.
    private fun paragraphScope(scope: TextScope): TextScope =
        if (wrapWidth != null && scope.onPath == null) rootScope else scope

    private fun offsetAt(index: Int): Int = if (index == characters.size) text.length else characters[index].offset

    private fun noLigaturePaint(scope: TextScope, base: Paint): Paint = noLigatureFonts.getOrPut(base) {
        Paint(base).apply {
            val enabledFeatures = scope.font.features.resolve(disableLigatures = true)
            fontFeatureSettings = enabledFeatures.entries.joinToString(", ") { (tag, value) -> "'$tag' $value" }
        }
    }

    private fun nativeFallbackPaint(scope: TextScope, family: SvgFontFamily): Paint? {
        val key = scope.font to family
        if (!nativeFontProbes.containsKey(key)) {
            nativeFontProbes[key] = textTypeface(family, scope.font.weight, scope.font.italic, styles.fonts)?.let { face ->
                scope.font.paint(styles.fonts, manualTracking = scope.letterSpacing != 0f, face = face)
            }
        }
        return nativeFontProbes[key]
    }

    private fun fontMatch(index: Int, end: Int): SvgFontMatch? {
        val character = characters[index]
        val scope = character.scope
        val choices = scope.documentFonts ?: return null
        val limit = offsetAt(minOf(end, ligatureBoundaries[index]))
        return choices.match(text, character.offset, limit, sideways, scope.style.language) { family, codePoint ->
            nativeFallbackPaint(scope, family)?.hasGlyph(String(Character.toChars(codePoint))) == true
        }
    }

    private fun shapeChunk(
        content: CharArray,
        first: Int,
        end: Int,
        breaks: Lazy<BreakIterator>,
        advances: Lazy<FloatArray>,
        pieces: MutableList<TextPiece>,
    ): Boolean? {
        val origin = characters[first]
        val endOffset = if (end == characters.size) content.size else characters[end].offset
        val flow = paragraphScope(origin.scope)
        val uprightRun = sideways && flow.upright
        val bidiStyle = if (origin.scope.onPath == null) rootScope.style else flow.style
        val rtl = !uprightRun && bidiStyle.isRightToLeftText()
        val plaintext = !uprightRun && rootScope.style["unicode-bidi"] == "plaintext"
        val direction = when {
            plaintext -> Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT
            rtl -> Bidi.DIRECTION_RIGHT_TO_LEFT
            else -> Bidi.DIRECTION_LEFT_TO_RIGHT
        }
        val input = if (hasBidiScopes && !uprightRun) {
            svgBidiInput(text, first, end, { if (it == end) endOffset else characters[it].offset }) { characters[it].scope.bidiScope }
        } else null
        val bidi = when {
            input != null -> {
                val bidiText = if (!hasTabs) input.text else buildString(input.text.length) {
                    append(input.text)
                    for (i in first until end) if (characters[i].tab) this[input.offset(i - first)] = '\t'
                }
                Bidi(bidiText, direction)
            }
            !uprightRun && (rtl || Bidi.requiresBidi(content, origin.offset, endOffset)) -> {
                if (!hasTabs) Bidi(content, origin.offset, null, 0, endOffset - origin.offset, direction)
                else {
                    val copy = content.copyOfRange(origin.offset, endOffset)
                    for (i in first until end) if (characters[i].tab) copy[characters[i].offset - origin.offset] = '\t'
                    Bidi(copy, 0, null, 0, copy.size, direction)
                }
            }
            else -> null
        }
        fun levelAt(index: Int): Int = if (bidi == null) {
            if (rtl && !plaintext) 1 else 0
        } else bidi.getLevelAt(input?.offset(index - first) ?: (characters[index].offset - origin.offset))

        var index = first
        var scopeEnd = first
        while (index < end) {
            val start = index
            val firstCharacter = characters[start]
            if (firstCharacter.alternateContinuation) {
                index++
                continue
            }
            val scope = firstCharacter.scope
            val level = levelAt(start)
            val runRtl = level and 1 != 0
            val wordSpacing = scope.font.wordSpacing
            val spacing = scope.onPath != null || scope.letterSpacing != 0f || scope.kerning != 0f || wordSpacing != 0f ||
                scope.adjustment?.needsGlyphSpacing == true
            val splitVertical = sideways && (scope.upright || scope.mixed)
            var split = characters[start].rotate != 0f || spacing || wrapWidth != null || hasTabs || splitVertical || scope.inverted
            if (start >= scopeEnd) {
                scopeEnd = start + 1
                while (scopeEnd < end && characters[scopeEnd].scope === scope && levelAt(scopeEnd) == level) scopeEnd++
            }
            var after = scopeEnd
            val upright = splitVertical && (scope.upright || isMixedVerticalUpright(text, firstCharacter.offset))
            val alternate = firstCharacter.alternate
            var paint = scope.paint
            val documentRun = if (alternate != null) {
                after = firstCharacter.alternateEnd
                SvgFontRun.place(alternate, scope.fontSize, upright, svgFontKerningEnabled(scope.style), scope.font.sizeAdjust)
            } else if (scope.documentFonts != null) {
                val match = fontMatch(start, after)
                when (match) {
                    is SvgFontMatch.Document -> {
                        after = start + 1
                        while (after < scopeEnd && offsetAt(after) < match.end) after++
                        SvgFontRun.place(match.glyph, scope.fontSize, upright, scope.font.sizeAdjust)
                    }
                    is SvgFontMatch.Native, null -> {
                        if (match is SvgFontMatch.Native) paint = checkNotNull(nativeFallbackPaint(scope, match.family))
                        var next = start + 1
                        while (next < after && fontMatch(next, after) === match) next++
                        after = next
                        null
                    }
                }
            } else null
            if (documentRun == null) {
                var disableLigatures = false
                for (position in start + 1 until after) {
                    val character = characters[position]
                    if (character.dx != 0f || character.dy != 0f || character.rotate != firstCharacter.rotate) {
                        split = true
                        disableLigatures = true
                        break
                    }
                }
                if (disableLigatures) paint = noLigaturePaint(scope, paint)
            }
            val contextStart = characters[start].offset
            val contextEnd = offsetAt(after)
            val contextCount = contextEnd - contextStart
            val runAdvances = if (documentRun == null && split && after - start > 1) advances.value else null
            val runWidth = documentRun?.advance ?: paint.getTextRunAdvances(
                content, contextStart, contextCount, contextStart, contextCount, runRtl, runAdvances, contextStart,
            )
            val fragment = fragments.lastOrNull()?.takeIf { it.scope === scope }
                ?: TextFragment(scope).also(fragments::add)
            while (index < after) {
                val character = characters[index]
                var next = after
                var width = runWidth
                if (runAdvances != null) {
                    val perGlyph = spacing || wrapWidth != null || hasTabs || splitVertical || scope.inverted || character.rotate != 0f
                    val clusterEnd = if (perGlyph) breaks.value.following(character.offset) else contextEnd
                    width = runAdvances[character.offset]
                    next = index + 1
                    while (next < after && !character.tab) {
                        val following = characters[next]
                        if (following.tab) break
                        val advance = runAdvances[following.offset]
                        // A zero-advance continuation can belong to the previous shaped glyph, as in lam-alef.
                        if (advance != 0f && (following.offset >= clusterEnd || following.dx != 0f ||
                            following.dy != 0f || following.rotate != character.rotate)
                        ) break
                        width += advance
                        next++
                    }
                }
                require(width.isFinite()) { "Invalid SVG text advance" }
                val pieceEnd = if (next == after) contextEnd else characters[next].offset
                val piece = TextPiece(character, pieceEnd, level.toByte(), width, index != first, fragment, contextStart, contextEnd, documentRun, paint)
                if (input != null && bidi != null && index > first) {
                    val previous = input.offset(index - first - 1) + character.offset - characters[index - 1].offset
                    val offset = input.offset(index - first)
                    for (control in previous until offset) {
                        piece.bidiBoundaryBefore = minOf(piece.bidiBoundaryBefore, bidi.getLevelAt(control))
                    }
                }
                piece.upright = splitVertical && (scope.upright || isMixedVerticalUpright(text, character.offset))
                if (piece.upright && documentRun == null) piece.width = paint.textSize
                if (next < end) {
                    piece.gapAfter = (if (documentRun == null) scope.letterSpacing else scope.font.letterSpacing) + scope.kerning
                    piece.spacing = piece.gapAfter
                }
                if (wordSpacing != 0f && piece.width > 0f && isSvgWordSeparator(text, character.offset)) {
                    piece.spacing += wordSpacing
                }
                var adjustment = scope.adjustment
                while (adjustment != null) {
                    adjustment.first = minOf(adjustment.first, pieces.size)
                    adjustment.after = pieces.size + 1
                    adjustment = adjustment.parent
                }
                val previous = pieces.lastOrNull()
                val previousFont = previous?.documentRun
                if (index > first && documentRun != null && previous != null && previousFont != null &&
                    previous.level == piece.level && svgFontKernStylesMatch(previous.character.scope.style, scope.style)
                ) {
                    val kern = previousFont.kerning(documentRun, piece.rtl)
                    previous.spacing += kern
                    previous.gapAfter += kern
                }
                pieces.add(piece)
                index = next
            }
        }
        return if (plaintext) bidi?.baseIsLeftToRight()?.not() ?: false else null
    }

    private fun resolveTabPiece(piece: TextPiece, lineOffset: Float) {
        if (!piece.character.tab) return
        val scope = piece.character.scope
        val documentCh = if (piece.documentRun != null) {
            scope.documentFonts?.primary?.match("0", 0, 1, false, scope.style.language, emptyList())?.let {
                SvgFontRun.place(it, scope.font.size, false, scope.font.sizeAdjust).advance
            }
        } else null
        val chAdvance = documentCh?.takeIf { it > 0f }
            ?: scope.paint.measureText("0").takeIf { it > 0f }
            ?: (scope.paint.textSize * 0.5f)
        piece.width = svgTabAdvance(
            lineOffset + piece.dx, scope.style, piece.glyphWidth, chAdvance,
            scope.font.letterSpacing, scope.font.wordSpacing, viewport,
        )
        piece.spacing = 0f
        piece.gapAfter = 0f
    }

    private fun resolveTabs(pieces: List<TextPiece>, chunk: TextChunk, indent: Float) {
        var lineOffset = indent
        for (index in chunk.first until chunk.after) {
            val piece = pieces[index]
            resolveTabPiece(piece, lineOffset)
            lineOffset += piece.advance
        }
    }

    private fun areaBaselines(area: SvgTextArea, pieces: List<TextPiece>, lines: List<TextChunk>): FloatArray = area.baselines(
        lines.size,
        { line -> lines.getOrNull(line + 1)?.let { if (it.wrapped) -1 else it.origin.offset } ?: text.length },
        { line ->
            val chunk = lines[line]
            var height = 0f
            for (index in chunk.first until chunk.alignmentEnd) {
                val scope = pieces[index].character.scope
                height = maxOf(height, scope.style.textAreaLineIncrement(scope.fontSize))
            }
            if (chunk.first < chunk.alignmentEnd) height else chunk.origin.scope.run { style.textAreaLineIncrement(fontSize) }
        },
        { line, height ->
            val chunk = lines[line]
            val scope = if (chunk.first < chunk.after) pieces[chunk.first].character.scope else chunk.origin.scope
            val documentFont = scope.documentFonts?.primary
            val ascent = documentFont?.let { -it.ascent } ?: scope.paint.ascent()
            val descent = documentFont?.descent ?: scope.paint.descent()
            svgTextAreaAscent(height, ascent, descent) - scope.baseline
        },
    )

    private fun draw(
        content: CharArray, pieces: List<TextPiece>, chunks: List<TextChunk>, clipWidth: Float?, ellipsize: Boolean,
    ): List<SvgTextRun> {
        val glyphPaint = lazy { Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG) }
        val legacyShaping = lazy(::LegacyTextShaping)
        val modernShaping = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val glyphBounds = RectF()
        val glyph = Path()
        val transform = Matrix()
        val tangent = Matrix()
        val stretchTransform = Matrix()
        val endpoint = FloatArray(2)
        var x = 0f
        var lineStart = 0f
        var y = rootScope.blockPositionOffset
        var previousPath: TextOnPath? = null
        var previousDescent = wrapLineAdvance - wrapAscent
        var inlineClip: SvgTextInlineClip? = null
        var markerFragment: TextFragment? = null
        val area = textArea
        val baselines = area?.let { areaBaselines(it, pieces, chunks) }
        for (lineIndex in chunks.indices) {
            val chunk = chunks[lineIndex]
            val origin = chunk.origin
            val onPath = origin.scope.onPath
            if (onPath !== previousPath) {
                if (onPath == null) {
                    previousPath?.let { previous ->
                        if (previous.curve.endPoint(endpoint, previous.reversed, previous.offset)) {
                            if (sideways) {
                                val sign = sidewaysAngle / 90f
                                x = endpoint[1] * sign
                                y = -endpoint[0] * sign + origin.scope.blockPositionOffset
                            } else {
                                x = endpoint[0]
                                y = endpoint[1]
                            }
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
                        val height = scope.style.textLineAdvance(scope.fontSize)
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
            val textAnchor = flow.style["text-anchor"]
            if (clipWidth != null && inlineClip == null && onPath == null) {
                inlineClip = SvgTextInlineClip(x, clipWidth, textAnchor, rtl, sidewaysAngle)
            }
            val loopStart = onPath?.let { svgTextLoopStart(it.offset, it.curve.length, textAnchor, rtl) } ?: 0.0
            val anchor = svgInlineLineOffset(if (onPath == null) wrapWidth else null, width, textAnchor, flow.style, rtl, chunk.indent)
            val advanceEnd = x + if (rtl) -(width + chunk.indent) else width + chunk.indent
            if (area != null) {
                if (width > area.width) continue
                x = area.lineLeft(width)
            } else x += anchor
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
                val glyphWidth = scope.paint.measureText("…")
                val upright = sideways && scope.upright
                markerWidth = if (upright) scope.paint.textSize else glyphWidth
                marker = clip.ellipsisPosition(x - hanging, markerWidth, rtl, visual.size, { index ->
                    val character = visual[index].character
                    content[character.offset] == ' ' && !character.scope.preserveSpace
                }) { visual[it].advance }
                if (marker != null && scope.visible) {
                    glyph.rewind()
                    scope.paint.getTextPath("…", 0, 1, 0f, 0f, glyph)
                    val baseline = y + scope.baseline + scope.mixedSidewaysBaseline
                    if (upright) {
                        transform.setTranslate(-baseline - glyphWidth * .5f, marker + markerWidth * .5f + horizontalCenter(scope.paint))
                    } else {
                        transform.setTranslate(marker, baseline)
                        if (sideways) transform.postRotate(sidewaysAngle)
                    }
                    val fragment = markerFragment ?: TextFragment(scope).also {
                        markerFragment = it
                        fragments.add(it)
                    }
                    fragment.glyphs.path.native.addPath(glyph, transform)
                    if (scope.decorations != null) {
                        if (upright) {
                            transform.setTranslate(marker, baseline)
                            transform.postRotate(sidewaysAngle)
                        }
                        fragment.decorate(0f, markerWidth, marker, y, 1f, transform, sideways)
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
                if (retained && scope.visible && (piece.documentRun?.size ?: piece.paint.textSize) > 0f && piece.scale > 0f &&
                    (onPath == null || onPath.curve.matrixAt(x + midpoint, tangent, onPath.reversed, loopStart))
                ) {
                    val uprightGlyph = piece.upright
                    val documentRun = piece.documentRun
                    val center = if (uprightGlyph && documentRun == null) horizontalCenter(piece.paint) else 0f
                    transform.setScale(if (uprightGlyph) 1f else piece.scale, if (uprightGlyph) piece.scale else 1f)
                    if (sideways && scope.inverted) {
                        val pivotX = if (uprightGlyph) piece.glyphWidth * 0.5f else midpoint
                        val pivotY = if (uprightGlyph) -center * piece.scale else (scope.paint.ascent() + scope.paint.descent()) * 0.5f
                        transform.postRotate(180f, pivotX, pivotY)
                    }
                    transform.postRotate(character.rotate)
                    if (onPath?.stretch == true) stretchTransform.set(transform)
                    if (uprightGlyph) {
                        if (documentRun == null) {
                            transform.postTranslate(-baseline - piece.glyphWidth * 0.5f, x + midpoint + center * piece.scale)
                        } else transform.postTranslate(-baseline, x)
                    } else if (onPath == null) {
                        transform.postTranslate(x, baseline)
                        if (sideways) transform.postRotate(sidewaysAngle)
                    } else {
                        transform.postTranslate(-midpoint, baseline)
                        transform.postConcat(tangent)
                    }
                    val fragment = piece.fragment
                    if (documentRun != null) {
                        for (placement in documentRun.placements) {
                            if (placement.scale == 0f) continue
                            val outlineTransform = Matrix().apply {
                                setScale(placement.scale, -placement.scale)
                                postTranslate(placement.x, placement.y)
                            }
                            val outline = placement.glyph.outline?.native
                            if (outline != null) {
                                if (onPath?.stretch == true) {
                                    val warped = Matrix(outlineTransform).apply {
                                        postConcat(stretchTransform)
                                        postTranslate(x, baseline)
                                    }
                                    onPath.curve.appendWarpedGlyph(outline, warped, onPath.reversed, fragment.glyphs.path.native)
                                } else {
                                    val placed = Matrix(outlineTransform).apply { postConcat(transform) }
                                    fragment.glyphs.path.native.addPath(outline, placed)
                                }
                            }
                            if (placement.glyph.hasChildren) {
                                outlineTransform.postConcat(transform)
                                fragment.addGraphics(SvgFontGraphics(placement.glyph, SvgMatrix(outlineTransform)))
                            }
                        }
                    } else {
                        val hasNonAscii = piece.hasNonAscii(content)
                        val needsNativeShaping = hasNonAscii || piece.rtl
                        val contextual = piece.hasShapingContext && (piece.rtl || hasNonAscii)
                        val uprightCenter = center.takeIf { uprightGlyph && !forClip && onPath?.stretch != true }
                        val placed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && onPath?.stretch != true &&
                            (needsNativeShaping || uprightCenter != null)
                        ) {
                            TextShapingApi31.place(piece, content, contextual, glyphPaint, colorFonts, transform, glyphBounds, uprightCenter)
                        } else false
                        if (!placed) {
                            glyph.rewind()
                            piece.outline(content, glyph)
                            if (!modernShaping && needsNativeShaping && (contextual || glyph.isEmpty || piece.hasEmoji(content))) {
                                // Old Android exposes the shaped run, but not individual glyphs or their font faces.
                                legacyShaping.value.place(piece, content, contextual, glyph.isEmpty, transform, glyphBounds)
                            } else if (!glyph.isEmpty) {
                                if (onPath?.stretch == true) {
                                    stretchTransform.postTranslate(x, baseline)
                                    onPath.curve.appendWarpedGlyph(glyph, stretchTransform, onPath.reversed, fragment.glyphs.path.native)
                                } else fragment.glyphs.path.native.addPath(glyph, transform)
                            }
                        }
                    }
                    if (scope.decorations != null) {
                        val left = if (piece.rtl) -piece.spacing else 0f
                        val right = piece.width + if (piece.rtl) 0f else piece.spacing
                        if (right > left) {
                            if (uprightGlyph) {
                                transform.setScale(piece.scale, 1f)
                                transform.postTranslate(x, baseline)
                                transform.postRotate(sidewaysAngle)
                            } else if (sideways && scope.inverted) {
                                transform.setScale(piece.scale, 1f)
                                transform.postRotate(character.rotate)
                                transform.postTranslate(x, baseline)
                                transform.postRotate(sidewaysAngle)
                            }
                            fragment.decorate(left, right, x, y, piece.scale, transform, sideways || onPath != null || character.rotate != 0f)
                        }
                    }
                }
                x += piece.width
                if (!piece.rtl) x += piece.spacing
            }
            x = advanceEnd
        }
        return buildList {
            // Bidi controls positions. Paint in document order so each opacity group stays contiguous.
            for (fragment in fragments) {
                val from = size
                fragment.appendRuns(this)
                if (fragment.scope.onPath == null) (area ?: inlineClip)?.attach(this, from)
            }
        }
    }
}

private class TextScope(
    val style: SvgStyle,
    val paint: Paint,
    val font: TextFont,
    val documentFonts: SvgFontChoices?,
    val positions: SvgTextPositions?,
    val adjustment: SvgTextLengthAdjustment?,
    val onPath: TextOnPath?,
    val preserveSpace: Boolean,
    val dominant: String,
    val baseline: Float,
    val blockPositionOffset: Float,
    val opacityGroups: List<SvgTextOpacityGroup>,
    val decorations: TextDecorations?,
    val kerning: Float,
    val letterSpacing: Float,
    val visible: Boolean,
    val bidiScope: SvgBidiScope?,
) {
    val fontSize = font.size
    val inverted = (style.legacyVerticalGlyphAngle() ?: 0) >= 180
    val upright = onPath == null && style.usesUprightVerticalOrientation()
    val mixed = onPath == null && style.usesMixedVerticalOrientation()
    val mixedSidewaysBaseline = if (mixed && style["dominant-baseline"] == "auto" &&
        style["alignment-baseline"] in listOf(null, "auto", "baseline") && dominant == "alphabetic"
    ) baselineOffset("central", paint) else 0f
}

private class TextCharacter(
    val offset: Int,
    var scope: TextScope,
    val x: Float,
    val y: Float,
    val dx: Float,
    val dy: Float,
    val rotate: Float,
    val lineAdvance: Float?,
    val tab: Boolean = false,
) {
    var alternate: List<SvgFontReference>? = null
    var alternateEnd = 0
    var alternateContinuation = false

    fun startsChunkAfter(first: TextCharacter): Boolean = !alternateContinuation &&
        (lineAdvance != null || !x.isNaN() || !y.isNaN() || scope.onPath !== first.scope.onPath)
}

private class TextPiece(
    val character: TextCharacter,
    val end: Int,
    val level: Byte,
    override var width: Float,
    override val relative: Boolean,
    val fragment: TextFragment,
    val contextStart: Int,
    val contextEnd: Int,
    val documentRun: SvgFontRun?,
    val paint: Paint,
) : SvgTextAdjustablePiece {
    val glyphWidth = width
    var upright = false
    override var scale = 1f
    override var dx = if (relative) character.dx else 0f
    override var chunkDx = if (relative) 0f else character.dx
    override val continuesInlinePosition: Boolean get() = character.x.isNaN() && character.y.isFinite() && character.lineAdvance == null
    override val textPathIdentity: Any? get() = character.scope.onPath
    override var spacing = 0f
    var gapAfter = 0f
    override var chunkShift = 0f
    var bidiBoundaryBefore = Int.MAX_VALUE
    override var adjustedBy: SvgTextLengthAdjustment? = null
    val rtl: Boolean get() = level.toInt() and 1 != 0
    val advance: Float get() = width + spacing + dx
    val hasShapingContext: Boolean get() = character.offset != contextStart || end != contextEnd

    fun hasNonAscii(content: CharArray): Boolean {
        for (index in character.offset until end) if (content[index] > '\u007f') return true
        return false
    }

    fun hasEmoji(content: CharArray): Boolean {
        var index = character.offset
        while (index < end) {
            val codePoint = Character.codePointAt(content, index, end)
            if (codePoint == 0xfe0f || codePoint == 0x20e3 || UCharacter.hasBinaryProperty(codePoint, UProperty.EMOJI_PRESENTATION)) return true
            index += Character.charCount(codePoint)
        }
        return false
    }

    fun outline(content: CharArray, path: Path) {
        val scope = character.scope
        val start = character.offset
        val overrideDirection = scope.bidiScope?.overrideDirection
        // Paint infers paragraph direction. Supply a zero-width directional mark for RTL runs.
        when {
            overrideDirection != null -> {
                val control = if (overrideDirection) '\u202E' else '\u202D'
                val overridden = control + String(content, start, end - start) + '\u202C'
                paint.getTextPath(overridden, 0, overridden.length, 0f, 0f, path)
            }
            rtl && !Bidi.requiresBidi(content, start, end) -> {
                val directed = '\u200F' + String(content, start, end - start)
                paint.getTextPath(directed, 0, directed.length, 0f, 0f, path)
            }
            else -> paint.getTextPath(content, start, end - start, 0f, 0f, path)
        }
    }
}

private class TextFragment(val scope: TextScope) {
    var glyphs = AndroidTextRun(SvgPath(Path()), scope.style, scope.opacityGroups)
        private set
    private var glyphRuns: MutableList<SvgTextRun>? = null
    private val underline = scope.decorations?.underline?.let { DecorationPath(it, scope.opacityGroups) }
    private val overline = scope.decorations?.overline?.let { DecorationPath(it, scope.opacityGroups) }
    private val strike = scope.decorations?.strike?.let { DecorationPath(it, scope.opacityGroups) }

    fun decorate(left: Float, right: Float, x: Float, y: Float, scale: Float, transform: Matrix, rotated: Boolean) {
        underline?.add(left, right, x, y, scale, scope.baseline, transform, rotated)
        overline?.add(left, right, x, y, scale, scope.baseline, transform, rotated)
        strike?.add(left, right, x, y, scale, scope.baseline, transform, rotated)
    }

    fun addGraphics(graphics: SvgFontGraphics) {
        val runs = glyphRuns ?: ArrayList<SvgTextRun>().also { glyphRuns = it }
        appendGlyphs(runs)
        runs.add(SvgFontGraphicsRun(graphics, scope.style, scope.opacityGroups))
        glyphs = AndroidTextRun(SvgPath(Path()), scope.style, scope.opacityGroups)
    }

    private fun appendGlyphs(runs: MutableList<SvgTextRun>) {
        if (!glyphs.path.native.isEmpty || glyphs.colorGlyphBounds != null || glyphs.positionedGlyphBounds != null) runs.add(glyphs)
    }

    fun appendRuns(runs: MutableList<SvgTextRun>) {
        underline?.appendRun(runs)
        overline?.appendRun(runs)
        glyphRuns?.let(runs::addAll)
        appendGlyphs(runs)
        strike?.appendRun(runs)
    }
}

private fun textDecorations(style: SvgStyle, paint: Paint, baseline: Float, parent: TextDecorations?): TextDecorations? {
    val value = style["text-decoration"]
    if (value == null || value == "none") return parent
    val lines = value.split(' ')
    val fontSize = svgLength(style["font-size"], 16f, 16f)
    val thickness = svgTextDecorationThickness(style, fontSize, paint.underlineThickness)
    val strikeThickness = svgTextDecorationThickness(style, fontSize, paint.strikeThruThickness)
    val underlineTop = svgTextUnderlinePosition(style, fontSize, paint.underlinePosition)
    val underline = if ("underline" in lines) {
        TextDecoration(style, SvgTextDecorationLine.Underline, underlineTop, thickness, baseline)
    } else parent?.underline
    val overline = if ("overline" in lines) {
        TextDecoration(style, SvgTextDecorationLine.Overline, paint.ascent(), thickness, baseline)
    } else parent?.overline
    val strike = if ("line-through" in lines) {
        TextDecoration(style, SvgTextDecorationLine.StrikeThrough, paint.strikeThruPosition, strikeThickness, baseline)
    } else parent?.strike
    return TextDecorations(underline, overline, strike)
}

private class DecorationPath(private val decoration: TextDecoration, groups: List<SvgTextOpacityGroup>) {
    private val run = AndroidTextRun(SvgPath(Path()), decoration.style, groups)
    private val segment = RectF()
    private var segmentOffset = 0.0
    private var rotatedPath: SvgPath? = null

    fun add(left: Float, right: Float, x: Float, y: Float, scale: Float, baseline: Float, transform: Matrix, rotated: Boolean) {
        val thickness = decoration.thickness
        if (thickness <= 0f) return
        val start = x + left
        if (rotated) {
            val shape = rotatedPath ?: SvgPath(Path()).also { rotatedPath = it }
            shape.native.rewind()
            val top = decoration.top + decoration.baseline - baseline
            decoration.append(shape, left / scale, top, right / scale, decoration.patternOffset(start, y), scale)
            run.path.native.addPath(shape.native, transform)
        } else {
            val top = y + decoration.baseline + decoration.top
            val end = x + right
            if (!segment.isEmpty && top == segment.top && start <= segment.right && end >= segment.left) {
                if (start < segment.left) {
                    segmentOffset = decoration.patternOffset(start, y)
                    segment.left = start
                }
                segment.right = maxOf(segment.right, end)
            } else {
                flush()
                segmentOffset = decoration.patternOffset(start, y)
                segment.set(start, top, end, top + thickness)
            }
        }
    }

    fun appendRun(runs: MutableList<SvgTextRun>) {
        flush()
        if (!run.path.native.isEmpty) runs.add(run)
    }

    private fun flush() {
        if (segment.isEmpty) return
        decoration.append(run.path, segment.left, segment.top, segment.right, segmentOffset)
        segment.setEmpty()
    }
}

private class TextChunk(
    val first: Int, val after: Int, val origin: TextCharacter, val paragraphRtl: Boolean?, val wrapped: Boolean = false,
    val alignmentEnd: Int = after,
    val trailingSpaceLimit: Float? = null, val indent: Float = 0f, val inlinePosition: SvgInlineLinePosition? = null,
) {
    fun visualPieces(pieces: List<TextPiece>, rtl: Boolean): List<TextPiece> = svgBidiLineVisualOrder(
        pieces.subList(first, after), alignmentEnd - first, rtl, { it.character.offset }, { it.level.toInt() }, TextPiece::bidiBoundaryBefore,
    )
}

private class TextOnPath(val curve: TextCurve, val offset: Float, val reversed: Boolean, val stretch: Boolean, val autoSpacing: Boolean)

private class TextCurve(reference: SvgTextPath, private val step: () -> Unit) {
    private val path = reference.path.native
    val declaredLength = reference.declaredLength
    private val measure = PathMeasure(path, false)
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
        measure.setPath(path, false)
    }

    fun matrixAt(distance: Float, matrix: Matrix, reversed: Boolean, loopStart: Double): Boolean {
        val position = if (singleClosedContour) {
            svgTextLoopPosition(distance, loopStart, length, reversed) ?: return false
        } else {
            if (distance < 0f || distance > length) return false
            if (reversed) length - distance else distance
        }
        if (!seek(position, reversed) || !measure.getMatrix(
                position - contourStart, matrix,
                PathMeasure.POSITION_MATRIX_FLAG or PathMeasure.TANGENT_MATRIX_FLAG,
            )) return false
        if (reversed) matrix.preScale(-1f, -1f)
        return true
    }

    private val spacingPoint by lazy { FloatArray(2) }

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
        if (!measure.getPosTan(start - contourStart, spacingPoint, null)) return 0f
        val x = spacingPoint[0]
        val y = spacingPoint[1]
        if (!measure.getPosTan(localEnd, spacingPoint, null)) return 0f
        return svgTextCurveSpacing(to - from, spacingPoint[0] - x, spacingPoint[1] - y)
    }

    fun endPoint(position: FloatArray, reversed: Boolean, offset: Float): Boolean {
        val distance = if (singleClosedContour) svgTextLoopDistance(offset, length, reversed)
        else if (reversed) 0f else length
        return seek(distance, reversed) && measure.getPosTan(distance - contourStart, position, null)
    }

    fun appendWarpedGlyph(glyph: Path, local: Matrix, reversed: Boolean, output: Path) {
        val point = FloatArray(2)
        val position = FloatArray(2)
        val tangent = FloatArray(2)
        fun map(x: Float, y: Float) {
            step()
            point[0] = x
            point[1] = y
            local.mapPoints(point)
            val distance = point[0]
            val along = if (singleClosedContour) distance else distance.coerceIn(0f, length)
            val sample = if (singleClosedContour) svgTextLoopDistance(along, length, reversed)
            else if (reversed) length - along else along
            check(seek(sample, reversed) && measure.getPosTan(sample - contourStart, position, tangent))
            val sign = if (reversed) -1f else 1f
            val extension = if (singleClosedContour) 0f else distance - along
            val normal = point[1]
            point[0] = position[0] + sign * (extension * tangent[0] - normal * tangent[1])
            point[1] = position[1] + sign * (extension * tangent[1] + normal * tangent[0])
        }
        val control = FloatArray(6)
        var startX = 0f
        var startY = 0f
        var endX = 0f
        var endY = 0f
        fun appendLine(x: Float, y: Float) {
            map(endX + (x - endX) / 3, endY + (y - endY) / 3)
            control[0] = point[0]
            control[1] = point[1]
            map(x + (endX - x) / 3, y + (endY - y) / 3)
            control[2] = point[0]
            control[3] = point[1]
            map(x, y)
            output.cubicTo(control[0], control[1], control[2], control[3], point[0], point[1])
            endX = x
            endY = y
        }
        for (segment in glyph.asComposePath()) {
            val points = segment.points
            when (segment.type) {
                PathSegment.Type.Move -> {
                    startX = points[0]
                    startY = points[1]
                    endX = startX
                    endY = startY
                    map(startX, startY)
                    output.moveTo(point[0], point[1])
                }
                PathSegment.Type.Line -> appendLine(points[2], points[3])
                PathSegment.Type.Quadratic, PathSegment.Type.Conic, PathSegment.Type.Cubic -> {
                    for (index in 2 until points.size step 2) {
                        map(points[index], points[index + 1])
                        control[index - 2] = point[0]
                        control[index - 1] = point[1]
                    }
                    when (segment.type) {
                        PathSegment.Type.Cubic -> output.cubicTo(control[0], control[1], control[2], control[3], control[4], control[5])
                        else -> output.quadTo(control[0], control[1], control[2], control[3])
                    }
                    endX = points[points.size - 2]
                    endY = points.last()
                }
                PathSegment.Type.Close -> {
                    if (endX != startX || endY != startY) appendLine(startX, startY)
                    output.close()
                }
                PathSegment.Type.Done -> break
            }
        }
    }

    private fun seek(distance: Float, reversed: Boolean): Boolean {
        if (distance < 0f || distance > length) return false
        if (distance < contourStart || !reversed && contourStart > 0f && distance == contourStart) {
            step()
            measure.setPath(path, false)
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

private data class TextFont(
    val family: String?,
    val size: Float,
    val language: String?,
    val weight: Int,
    val stretchPercent: Float,
    val italic: Boolean,
    val obliqueSkew: Float?,
    val geometricPrecision: Boolean,
    val optimizeSpeed: Boolean,
    val sizeAdjust: SvgFontSizeAdjust?,
    val letterSpacing: Float,
    val wordSpacing: Float,
    val kerning: Float?,
    val features: SvgFontFeatures,
    val variations: Map<String, Float>,
) {
    constructor(
        style: SvgStyle, size: Float = svgLength(style["font-size"], 16f, 16f),
        kerning: Float? = if (style["font-kerning"] == "none") 0f else {
            svgLength(style["kerning"], size, Float.NaN, size).takeUnless(Float::isNaN)
        },
    ) : this(
        family = style["font-family"],
        size = size,
        language = style.language,
        weight = when (val value = style["font-weight"]) {
            "bold", "bolder" -> 700
            "lighter" -> 300
            else -> value?.toIntOrNull()?.coerceIn(1, 1000) ?: 400
        },
        stretchPercent = svgFontStretchPercent(style["font-stretch"]),
        italic = style["font-style"] == "italic" || style["font-style"] == "oblique",
        obliqueSkew = style.explicitObliqueSkew(),
        geometricPrecision = style["text-rendering"].equals("geometricPrecision", ignoreCase = true),
        optimizeSpeed = style["text-rendering"].equals("optimizeSpeed", ignoreCase = true),
        sizeAdjust = svgFontSizeAdjust(style["font-size-adjust"]),
        letterSpacing = svgLength(style["letter-spacing"], size, fontSize = size),
        wordSpacing = svgLength(style["word-spacing"], size, fontSize = size),
        kerning = kerning,
        features = SvgFontFeatures(style, explicitKerning = kerning != null),
        variations = style["font-variation-settings"]?.let(::svgFontVariations).orEmpty(),
    )

    fun paint(
        resources: SvgFontResources?, manualTracking: Boolean = false, face: SvgResolvedFont? = null,
    ): Paint = Paint(if (optimizeSpeed) 0 else Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = face ?: textTypeface(family, weight, italic, resources)
        val mergedVariations = buildMap {
            if (weight != 400) put("wght", weight.toFloat())
            if (italic && obliqueSkew == null) put("ital", 1f)
            if (stretchPercent != 100f) put("wdth", stretchPercent)
            putAll(variations)
        }
        val variationsApplied = mergedVariations.isNotEmpty() && setFontVariationSettings(
            mergedVariations.entries.joinToString(", ") { (tag, value) -> "'$tag' $value" },
        )
        val enabledFeatures = features.resolve(manualTracking || this@TextFont.letterSpacing != 0f)
        if (enabledFeatures.isNotEmpty()) {
            fontFeatureSettings = enabledFeatures.entries.joinToString(", ") { (tag, value) -> "'$tag' $value" }
        }
        textSize = size
        if (stretchPercent != 100f && !variationsApplied && "wdth" !in variations) {
            textScaleX = (stretchPercent / 100f).coerceIn(0.25f, 4f)
        }
        if (weight >= 600 && !typeface.isBold && !variationsApplied && "wght" !in variations) {
            isFakeBoldText = true
        }
        if ("slnt" !in variations && "ital" !in variations) {
            if (obliqueSkew != null) textSkewX = obliqueSkew
            else if (italic && !typeface.isItalic && !variationsApplied) textSkewX = -0.25f
        }
        language?.let { textLocale = Locale.forLanguageTag(it) }
        if (geometricPrecision) isLinearText = true
        if (sizeAdjust?.ratio != null && size != 0f) {
            textSize = 1024f
            val metric = when (sizeAdjust.metric) {
                SvgFontMetric.ExHeight, SvgFontMetric.CapHeight -> {
                    val bounds = Rect()
                    getTextBounds(if (sizeAdjust.metric == SvgFontMetric.ExHeight) "x" else "H", 0, 1, bounds)
                    -bounds.top.toFloat()
                }
                SvgFontMetric.ChWidth -> measureText("0")
                SvgFontMetric.IcWidth -> if (hasGlyph("水")) measureText("水") else textSize
                SvgFontMetric.IcHeight -> textSize
            }
            textSize = sizeAdjust.usedSize(size, metric / textSize, MAX_TEXT_FONT_SIZE)
        }
        require(this@TextFont.letterSpacing.isFinite()) { "Invalid SVG letter spacing" }
    }
}

private fun baselineOffset(baseline: String, paint: Paint): Float = when (baseline) {
    "middle" -> {
        val bounds = Rect()
        paint.getTextBounds("x", 0, 1, bounds)
        -bounds.top * 0.5f
    }
    "central" -> -(paint.ascent() + paint.descent()) * 0.5f
    "hanging" -> -paint.ascent() * 0.8f
    "mathematical" -> -paint.ascent() * 0.5f
    "text-top", "text-before-edge", "before-edge" -> -paint.ascent()
    "ideographic", "text-bottom", "text-after-edge", "after-edge" -> -paint.descent()
    else -> 0f
}
