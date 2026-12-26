package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Canvas
import io.github.yukonga.kanvassvg.graphics.Matrix
import io.github.yukonga.kanvassvg.graphics.Paint
import io.github.yukonga.kanvassvg.graphics.Path
import io.github.yukonga.kanvassvg.graphics.RectF
import org.jetbrains.skia.FontMetrics
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint as SkPaint
import org.jetbrains.skia.Path as SkPath
import org.jetbrains.skia.PathBuilder
import org.jetbrains.skia.PathVerb
import org.jetbrains.skia.Point
import org.jetbrains.skia.TextBlob
import org.jetbrains.skia.impl.use

internal class TextFragment(
    private val style: SvgStyle,
    private val opacityGroups: List<SvgTextOpacityGroup>,
    private val baseline: Float,
    decorations: TextDecorations?,
    val onPath: Boolean,
) {
    private var outline: PathBuilder? = null
    private var glyphRuns: MutableList<SvgTextRun>? = null
    private var colored: MutableList<PlacedTextBlob>? = null
    private var positioned: MutableList<PlacedTextBlob>? = null
    private var colorBounds: RectF? = null
    private var positionBounds: RectF? = null
    private val underline = decorations?.underline?.let { DecorationPath(it, opacityGroups) }
    private val overline = decorations?.overline?.let { DecorationPath(it, opacityGroups) }
    private val strike = decorations?.strike?.let { DecorationPath(it, opacityGroups) }

    fun addGlyphs(
        run: SkikoGlyphRun, start: Int, end: Int, origin: Float, transform: Matrix33,
        colorFonts: MutableMap<Int, Boolean>, forClip: Boolean,
        local: Matrix33 = transform, warp: ((Point) -> Point)? = null,
    ) {
        val color = !forClip && run.isColor(colorFonts)
        var bitmapGlyphs: MutableList<Int>? = null
        if (!color) {
            for (index in start until end) {
                val point = run.positions[index] ?: continue
                val glyph = run.font.getPath(run.glyphs[index])
                if (glyph != null) {
                    glyph.use {
                        if (!it.isEmpty) {
                            val x = point.x - origin
                            val y = point.y
                            val base = if (warp == null) transform else local
                            val placement = if (x == 0f && y == 0f) base else base.makeConcat(Matrix33.makeTranslate(x, y))
                            addOutline(it, placement, warp)
                        }
                    }
                } else if (!forClip) {
                    val bitmaps = bitmapGlyphs ?: ArrayList<Int>().also { bitmapGlyphs = it }
                    bitmaps.add(index)
                }
            }
        }
        val glyphCount = if (color) end - start else bitmapGlyphs?.size ?: 0
        if (glyphCount == 0) return
        val glyphs = ShortArray(glyphCount) { run.glyphs[bitmapGlyphs?.get(it) ?: (start + it)] }
        val bounds = run.font.getBounds(glyphs)
        if (bounds.all { it.isEmpty }) return
        val positions = Array(glyphCount) {
            val point = run.positions[bitmapGlyphs?.get(it) ?: (start + it)] ?: Point.ZERO
            Point(point.x - origin, point.y)
        }
        val blob = TextBlob.makeFromPos(glyphs, positions, run.font) ?: return
        val draws = if (color) colored ?: ArrayList<PlacedTextBlob>().also { colored = it }
        else positioned ?: ArrayList<PlacedTextBlob>().also { positioned = it }
        draws.add(PlacedTextBlob(blob, transform))
        val matrix = Matrix(transform)
        val mapped = RectF()
        val output = if (color) colorBounds ?: RectF().also { colorBounds = it }
        else positionBounds ?: RectF().also { positionBounds = it }
        for (index in bounds.indices) {
            val bound = bounds[index]
            if (bound.isEmpty) continue
            val point = positions[index]
            mapped.set(bound.left + point.x, bound.top + point.y, bound.right + point.x, bound.bottom + point.y)
            matrix.mapRect(mapped)
            output.union(mapped)
        }
    }

    fun addDocumentGlyphs(run: SvgFontRun, transform: Matrix33, local: Matrix33, warp: ((Point) -> Point)?) {
        for (placement in run.placements) {
            if (placement.scale == 0f) continue
            val glyph = placement.glyph
            val fromFont = Matrix33.makeTranslate(placement.x, placement.y).makePreScale(placement.scale, -placement.scale)
            val glyphPath = glyph.outline?.native
            if (glyphPath != null && !glyphPath.isEmpty) {
                val base = if (warp == null) transform else local
                addOutline(glyphPath, base.makeConcat(fromFont), warp)
            }
            if (glyph.hasChildren) {
                val runs = glyphRuns ?: ArrayList<SvgTextRun>().also { glyphRuns = it }
                appendGlyphs(runs)
                runs.add(SvgFontGraphicsRun(SvgFontGraphics(glyph, Matrix(transform.makeConcat(fromFont))), style, opacityGroups))
            }
        }
    }

    private fun addOutline(glyph: SkPath, placement: Matrix33, warp: ((Point) -> Point)?) {
        val path = outline ?: PathBuilder().also { outline = it }
        if (warp == null) {
            path.addPath(glyph, placement)
            return
        }
        val matrix = Matrix(placement)
        val coordinates = FloatArray(2)
        fun map(point: Point): Point {
            coordinates[0] = point.x
            coordinates[1] = point.y
            matrix.mapPoints(coordinates)
            return warp(Point(coordinates[0], coordinates[1]))
        }
        glyph.iterator().use { segments ->
            var contourStart: Point? = null
            var current: Point? = null
            fun appendLine(a: Point, b: Point) {
                val c = map(Point((2 * a.x + b.x) / 3, (2 * a.y + b.y) / 3))
                val d = map(Point((a.x + 2 * b.x) / 3, (a.y + 2 * b.y) / 3))
                val endPoint = map(b)
                path.cubicTo(c.x, c.y, d.x, d.y, endPoint.x, endPoint.y)
            }
            while (segments.hasNext()) {
                val segment = segments.next() ?: continue
                when (segment.verb) {
                    PathVerb.MOVE -> {
                        val p0 = checkNotNull(segment.p0)
                        contourStart = p0
                        current = p0
                        map(p0).let { p -> path.moveTo(p.x, p.y) }
                    }
                    PathVerb.LINE -> {
                        val a = checkNotNull(segment.p0)
                        val b = checkNotNull(segment.p1)
                        appendLine(a, b)
                        current = b
                    }
                    PathVerb.QUAD, PathVerb.CONIC -> {
                        val control = map(checkNotNull(segment.p1))
                        val end = checkNotNull(segment.p2)
                        val endPoint = map(end)
                        if (segment.verb == PathVerb.CONIC) path.conicTo(control.x, control.y, endPoint.x, endPoint.y, segment.conicWeight)
                        else path.quadTo(control.x, control.y, endPoint.x, endPoint.y)
                        current = end
                    }
                    PathVerb.CUBIC -> {
                        val a = map(checkNotNull(segment.p1))
                        val b = map(checkNotNull(segment.p2))
                        val end = checkNotNull(segment.p3)
                        val c = map(end)
                        path.cubicTo(a.x, a.y, b.x, b.y, c.x, c.y)
                        current = end
                    }
                    PathVerb.CLOSE -> {
                        val a = current
                        val b = contourStart
                        if (a != null && b != null && (a.x != b.x || a.y != b.y)) appendLine(a, b)
                        path.closePath()
                        current = b
                    }
                    PathVerb.DONE -> break
                }
            }
        }
    }

    fun decorate(left: Float, right: Float, x: Float, y: Float, scale: Float, transform: Matrix33, rotated: Boolean) {
        underline?.add(left, right, x, y, scale, baseline, transform, rotated)
        overline?.add(left, right, x, y, scale, baseline, transform, rotated)
        strike?.add(left, right, x, y, scale, baseline, transform, rotated)
    }

    fun appendRuns(destination: MutableList<SvgTextRun>) {
        underline?.appendRun(destination)
        overline?.appendRun(destination)
        glyphRuns?.let(destination::addAll)
        glyphRuns = null
        appendGlyphs(destination)
        strike?.appendRun(destination)
    }

    private fun appendGlyphs(destination: MutableList<SvgTextRun>) {
        if (outline == null && colored == null && positioned == null) return
        destination.add(SkikoTextRun(
            Path(outline?.detach()), style, opacityGroups,
            colorBounds, positionBounds, colored.orEmpty(), positioned.orEmpty(),
        ))
        outline?.close()
        outline = null
        colorBounds = null
        positionBounds = null
        colored = null
        positioned = null
    }

    fun close() {
        outline?.close()
        outline = null
        colored?.forEach { it.blob.close() }
        colored = null
        positioned?.forEach { it.blob.close() }
        positioned = null
        glyphRuns?.forEach(SvgTextRun::close)
        glyphRuns = null
        underline?.close()
        overline?.close()
        strike?.close()
    }
}

private class PlacedTextBlob(val blob: TextBlob, val matrix: Matrix33) {
    fun draw(canvas: Canvas, paint: SkPaint) {
        val native = canvas.native
        val save = native.save()
        try {
            native.concat(matrix)
            native.drawTextBlob(blob, 0f, 0f, paint)
        } finally {
            native.restoreToCount(save)
        }
    }
}

private class SkikoTextRun(
    override val path: Path,
    override val style: SvgStyle,
    override val opacityGroups: List<SvgTextOpacityGroup>,
    override val colorGlyphBounds: RectF? = null,
    override val positionedGlyphBounds: RectF? = null,
    private val colored: List<PlacedTextBlob> = emptyList(),
    private val positioned: List<PlacedTextBlob> = emptyList(),
) : SvgTextRun {
    private var closed = false

    override fun close() {
        if (closed) return
        closed = true
        for (placed in colored) placed.blob.close()
        for (placed in positioned) placed.blob.close()
    }

    override fun drawColorGlyphs(canvas: Canvas, alpha: Int) {
        if (colored.isEmpty() || alpha == 0) return
        SkPaint().use { paint ->
            paint.isAntiAlias = !style["text-rendering"].equals("optimizeSpeed", ignoreCase = true)
            paint.alpha = alpha
            for (draw in colored) draw.draw(canvas, paint)
        }
    }

    override fun drawPositionedGlyphs(canvas: Canvas, paint: Paint) {
        if (positioned.isEmpty()) return
        val shader = paint.shader
        if (shader == null) {
            val native = paint.native
            for (draw in positioned) draw.draw(canvas, native)
            return
        }
        val original = Matrix().takeIf(shader::getLocalMatrix)
        val transform = Matrix()
        val inverse = Matrix()
        try {
            for (draw in positioned) {
                // A bitmap glyph is drawn under a placement matrix; SVG paint remains in user space.
                transform.native = draw.matrix
                if (transform.invert(inverse)) {
                    if (original != null) inverse.preConcat(original)
                    shader.setLocalMatrix(inverse)
                } else {
                    shader.setLocalMatrix(original)
                }
                draw.draw(canvas, paint.native)
            }
        } finally {
            shader.setLocalMatrix(original)
        }
    }
}

internal fun skikoTextDecorations(
    style: SvgStyle, metrics: FontMetrics, baseline: Float, parent: TextDecorations?,
): TextDecorations? {
    val value = style["text-decoration"]
    if (value == null || value == "none") return parent
    val lines = value.split(' ')
    val height = metrics.descent - metrics.ascent
    val fontSize = svgLength(style["font-size"], 16f, 16f)
    val defaultThickness = metrics.underlineThickness ?: height / 16f
    val thickness = svgTextDecorationThickness(style, fontSize, defaultThickness)
    val strikeThickness = svgTextDecorationThickness(style, fontSize, metrics.strikeoutThickness ?: defaultThickness)
    val underlineTop = svgTextUnderlinePosition(style, fontSize, metrics.underlinePosition ?: defaultThickness)
    val underline = if ("underline" in lines) {
        TextDecoration(style, SvgTextDecorationLine.Underline, underlineTop, thickness, baseline)
    } else parent?.underline
    val overline = if ("overline" in lines) {
        TextDecoration(style, SvgTextDecorationLine.Overline, metrics.ascent, thickness, baseline)
    } else parent?.overline
    val strike = if ("line-through" in lines) {
        TextDecoration(style, SvgTextDecorationLine.StrikeThrough, metrics.strikeoutPosition ?: -height / 3f,
            strikeThickness, baseline)
    } else parent?.strike
    return TextDecorations(underline, overline, strike)
}

private class DecorationPath(private val decoration: TextDecoration, private val groups: List<SvgTextOpacityGroup>) {
    private var outline: Path? = null
    private val segment = RectF()
    private var segmentOffset = 0.0
    private var rotatedPath: Path? = null

    fun add(left: Float, right: Float, x: Float, y: Float, scale: Float, baseline: Float, transform: Matrix33, rotated: Boolean) {
        val thickness = decoration.thickness
        if (thickness <= 0f) return
        val start = x + left
        if (rotated) {
            val shape = rotatedPath ?: Path().also { rotatedPath = it }
            shape.reset()
            val top = decoration.top + decoration.baseline - baseline
            decoration.append(shape, left / scale, top, right / scale, decoration.patternOffset(start, y), scale)
            if (!shape.isEmpty) path().addPath(shape, Matrix(transform))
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

    fun appendRun(destination: MutableList<SvgTextRun>) {
        flush()
        val path = outline ?: return
        if (path.isEmpty) return
        destination.add(SkikoTextRun(path, decoration.style, groups))
        outline = null
    }

    fun close() {
        outline?.native?.close()
        rotatedPath?.native?.close()
        rotatedPath = null
    }

    private fun path(): Path = outline ?: Path().also { outline = it }

    private fun flush() {
        if (segment.isEmpty) return
        decoration.append(path(), segment.left, segment.top, segment.right, segmentOffset)
        segment.setEmpty()
    }
}
