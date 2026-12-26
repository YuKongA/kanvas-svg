package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Matrix
import io.github.yukonga.kanvassvg.graphics.Path
import io.github.yukonga.kanvassvg.graphics.RectF
import kotlin.math.abs
import kotlin.math.hypot

internal fun validCssClipPath(value: String): Boolean = when {
    value.equals("none", true) -> true
    value.startsWith("url(", true) -> svgUrlHref(value) != null
    else -> SvgClipShape.parse(value)?.valid() == true
}

private enum class ClipBox { Fill, Stroke, View }

private fun clipBox(name: String): ClipBox? = when (name) {
    "fill-box", "padding-box", "content-box" -> ClipBox.Fill
    "stroke-box", "border-box", "margin-box" -> ClipBox.Stroke
    "view-box" -> ClipBox.View
    else -> null
}

internal class SvgClipShape private constructor(
    private val box: ClipBox,
    private val name: String,
    private val arguments: String,
) {
    // Account for large paths reused by many elements in addition to the ordinary per-node charge.
    val work: Int get() = arguments.length / 256

    fun valid(): Boolean = ClipShapeReader().read(name, arguments)

    fun outline(viewport: SvgViewport, fontSize: Float, style: SvgStyle, bounds: (stroked: Boolean) -> RectF?): Path {
        val reference = when (box) {
            ClipBox.Fill -> bounds(false)
            ClipBox.Stroke -> bounds(true) ?: bounds(false)
            ClipBox.View -> RectF(viewport.left, viewport.top, viewport.left + viewport.width, viewport.top + viewport.height)
        } ?: return Path()
        if (!reference.width().isFinite() || !reference.height().isFinite()) return Path()
        val reader = ClipShapeReader(reference, viewport, fontSize, style)
        if (!reader.read(name, arguments)) return Path()
        return reader.path ?: Path()
    }

    companion object {
        fun parse(value: String?): SvgClipShape? {
            if (value == null || value.equals("none", true) || value.startsWith("url(", true) || value.length > 65_536) return null
            val cursor = CssCursor(value)
            var name = cursor.name()?.lowercase() ?: return null
            var box = clipBox(name)
            if (box != null) {
                cursor.skipSpace()
                if (cursor.ended) return SvgClipShape(box, "inset", "0")
                name = cursor.name()?.lowercase() ?: return null
            }
            if (cursor.take() != '(') return null
            val arguments = cursor.until(")")
            if (cursor.take() != ')') return null
            cursor.skipSpace()
            if (box == null && !cursor.ended) box = clipBox(cursor.name()?.lowercase() ?: return null) ?: return null
            if (!cursor.ended) return null
            // The default border-box maps to the stroke bounding box for SVG graphics.
            return SvgClipShape(box ?: ClipBox.Stroke, name, arguments)
        }
    }
}

// Declaration validation and drawing read the same grammar. Only drawing needs a reference box and native path.
private class ClipShapeReader(
    reference: RectF? = null,
    private val viewport: SvgViewport? = null,
    private val fontSize: Float = 16f,
    private val style: SvgStyle? = null,
) {
    private val left = reference?.left ?: 0f
    private val top = reference?.top ?: 0f
    private val width = reference?.width() ?: 0f
    private val height = reference?.height() ?: 0f
    var path: Path? = null
        private set

    fun read(name: String, arguments: String): Boolean {
        val cursor = CssCursor(arguments)
        cursor.skipSpace()
        if (name == "path" || name == "polygon") {
            var rule = Path.FillType.WINDING
            if (cursor.peek()?.lowercaseChar() == 'e' || cursor.peek()?.lowercaseChar() == 'n') {
                rule = when (cursor.name()?.lowercase()) {
                    "nonzero" -> Path.FillType.WINDING
                    "evenodd" -> Path.FillType.EVEN_ODD
                    else -> return false
                }
                cursor.skipSpace()
                if (cursor.take() != ',') return false
                cursor.skipSpace()
            }
            val valid = if (name == "path") pathData(cursor) else polygon(cursor)
            path?.fillType = rule
            return valid
        }
        val tokens = ClipTokens(arguments, cursor)
        if (name == "shape") return shape(tokens)
        val words = ArrayList<String>()
        if (!tokens.read(words, limit = 14) || !tokens.ended) return false
        return when (name) {
            "circle", "ellipse" -> oval(words, circle = name == "circle")
            "inset", "rect", "xywh" -> rectangle(name, words)
            else -> false
        }
    }

    private fun length(token: String, extent: Float, nonNegative: Boolean = false): Float? {
        if (viewport == null) return if (validGeometryLength(token, nonNegative, cssUnits = true)) 0f else null
        val value = svgLength(token, extent, Float.NaN, fontSize, viewport)
        if (!value.isFinite()) return null
        return if (nonNegative) value.coerceAtLeast(0f) else value
    }

    private fun oval(words: List<String>, circle: Boolean): Boolean {
        val at = words.indexOf("at")
        val count = if (at < 0) words.size else at
        if (count != 0 && count != (if (circle) 1 else 2)) return false
        var x = width * 0.5f
        var y = height * 0.5f
        if (at >= 0) {
            val position = position(words, at + 1) ?: return false
            x = position.first
            y = position.second
        }
        fun radius(token: String, horizontal: Boolean): Float? {
            val far = token == "farthest-side" || token == "farthest-corner"
            fun edge(offset: Float, size: Float): Float =
                if (far) maxOf(abs(offset), abs(size - offset)) else minOf(abs(offset), abs(size - offset))
            return when (token) {
                "closest-corner", "farthest-corner" -> hypot(edge(x, width), edge(y, height))
                "closest-side", "farthest-side" -> when {
                    circle && far -> maxOf(edge(x, width), edge(y, height))
                    circle -> minOf(edge(x, width), edge(y, height))
                    horizontal -> edge(x, width)
                    else -> edge(y, height)
                }
                else -> length(token, when {
                    circle -> normalizedDiagonal()
                    horizontal -> width
                    else -> height
                }, nonNegative = true)
            }
        }
        val rx = radius(if (count == 0) "closest-side" else words[0], true) ?: return false
        val ry = if (circle) rx else radius(if (count == 0) "closest-side" else words[1], false) ?: return false
        if (viewport == null || rx == 0f || ry == 0f) return true
        val cx = left + x
        val cy = top + y
        if (!(2f * rx).isFinite() || !(2f * ry).isFinite() || !(abs(cx) + rx).isFinite() || !(abs(cy) + ry).isFinite()) return false
        path = Path().apply { addOval(cx - rx, cy - ry, cx + rx, cy + ry, Path.Direction.CW) }
        return true
    }

    private fun position(
        words: List<String>, start: Int, end: Int = words.size, writingMode: ClipWritingMode? = null,
    ): Pair<Float, Float>? {
        val count = end - start
        if (count !in 1..4) return null
        if (count == 3) {
            // CSS Values 4 §4.2: 3-value <position> pairs one keyword with an offset and a second bare keyword.
            val split = if (isPositionKeyword(words[start + 1], writingMode)) 1 else 2
            val firstWord = words[start]
            val secondWord = words[start + split]
            if (!isPositionKeyword(firstWord, writingMode) || !isPositionKeyword(secondWord, writingMode)) return null
            if (writingMode != null && !compatiblePositionKeywords(firstWord, secondWord, 4)) return null
            val first = writingMode?.physicalSide(firstWord, blockAxis = true) ?: firstWord
            val second = writingMode?.physicalSide(secondWord, blockAxis = false) ?: secondWord
            val swap = first == "top" || first == "bottom" || second == "left" || second == "right"
            val horizontal = if (swap) second else first
            val vertical = if (swap) first else second
            if (horizontal != "left" && horizontal != "right" && horizontal != "center") return null
            if (vertical != "top" && vertical != "bottom" && vertical != "center") return null
            val firstOffset = if (split == 2) words[start + 1] else null
            val secondOffset = if (split == 1) words[start + 2] else null
            val dxToken = if (swap) secondOffset else firstOffset
            val dyToken = if (swap) firstOffset else secondOffset
            val x = when (horizontal) {
                "center" -> if (dxToken != null) return null else width * 0.5f
                "right" -> width - (dxToken?.let { length(it, width) ?: return null } ?: 0f)
                else -> dxToken?.let { length(it, width) ?: return null } ?: 0f
            }
            val y = when (vertical) {
                "center" -> if (dyToken != null) return null else height * 0.5f
                "bottom" -> height - (dyToken?.let { length(it, height) ?: return null } ?: 0f)
                else -> dyToken?.let { length(it, height) ?: return null } ?: 0f
            }
            return x to y
        }
        val firstWord = words[start]
        val secondWord = when (count) {
            1 -> "center"
            2 -> words[start + 1]
            else -> words[start + 2]
        }
        if (writingMode != null && !compatiblePositionKeywords(firstWord, secondWord, count)) return null
        val first = writingMode?.physicalSide(firstWord, blockAxis = true) ?: firstWord
        val second = writingMode?.physicalSide(secondWord, blockAxis = false) ?: secondWord
        val swap = first == "top" || first == "bottom" || second == "left" || second == "right"
        val horizontal = if (swap) second else first
        val vertical = if (swap) first else second
        if (count == 4) {
            if (horizontal != "left" && horizontal != "right" || vertical != "top" && vertical != "bottom") return null
            val dx = length(words[start + if (swap) 3 else 1], width) ?: return null
            val dy = length(words[start + if (swap) 1 else 3], height) ?: return null
            return (if (horizontal == "right") width - dx else dx) to (if (vertical == "bottom") height - dy else dy)
        }
        // Two values can be reordered only when both are keywords.
        fun coordinate(token: String, near: String, far: String, extent: Float): Float? = when (token) {
            near -> 0f
            far -> extent
            "center" -> extent * 0.5f
            else -> if (swap) null else length(token, extent)
        }
        val x = coordinate(horizontal, "left", "right", width) ?: return null
        val y = coordinate(vertical, "top", "bottom", height) ?: return null
        return x to y
    }

    private fun isPositionKeyword(token: String, writingMode: ClipWritingMode?): Boolean = when (token) {
        "left", "right", "top", "bottom", "center" -> true
        else -> writingMode != null && token in logicalPositionKeywords
    }

    private fun rectangle(name: String, words: List<String>): Boolean {
        val round = words.indexOf("round").let { if (it < 0) words.size else it }
        val l: Float
        val t: Float
        val r: Float
        val b: Float
        when (name) {
            "inset" -> {
                if (round !in 1..4) return false
                t = length(words[0], height) ?: return false
                r = width - (length(words[if (round == 1) 0 else 1], width) ?: return false)
                b = height - (length(words[if (round < 3) 0 else 2], height) ?: return false)
                l = length(words[if (round == 3) 1 else round - 1], width) ?: return false
            }
            "rect" -> {
                if (round != 4) return false
                fun edge(index: Int, extent: Float, far: Boolean): Float? = when (val word = words[index]) {
                    "auto" -> if (far) extent else 0f
                    else -> length(word, extent)
                }
                t = edge(0, height, far = false) ?: return false
                l = edge(3, width, far = false) ?: return false
                r = maxOf(edge(1, width, far = true) ?: return false, l)
                b = maxOf(edge(2, height, far = true) ?: return false, t)
            }
            else -> { // xywh()
                if (round != 4) return false
                l = length(words[0], width) ?: return false
                t = length(words[1], height) ?: return false
                r = l + (length(words[2], width, nonNegative = true) ?: return false)
                b = t + (length(words[3], height, nonNegative = true) ?: return false)
            }
        }
        val x1 = left + l
        val y1 = top + t
        val x2 = left + r
        val y2 = top + b
        if (!(x2 - x1).isFinite() || !(y2 - y1).isFinite()) return false
        val draw = viewport != null && x1 < x2 && y1 < y2
        if (round == words.size) {
            if (draw) path = Path().apply { addRect(x1, y1, x2, y2, Path.Direction.CW) }
            return true
        }
        val slash = words.indexOf("/")
        val horizontalEnd = if (slash < 0) words.size else slash
        val verticalStart = if (slash < 0) round + 1 else slash + 1
        val rx = radii(words, round + 1, horizontalEnd, width) ?: return false
        val ry = radii(words, verticalStart, words.size, height) ?: return false
        if (draw) path = roundedRectangle(x1, y1, x2, y2, rx, ry)
        return true
    }

    private fun radii(words: List<String>, start: Int, end: Int, extent: Float): FloatArray? {
        val count = end - start
        if (count !in 1..4) return null
        val radii = FloatArray(4)
        for (i in 0 until count) radii[i] = length(words[start + i], extent, nonNegative = true) ?: return null
        if (count == 1) radii[1] = radii[0]
        if (count <= 2) radii[2] = radii[0]
        if (count <= 3) radii[3] = radii[1]
        return radii
    }

    private fun normalizedDiagonal(): Float = (hypot(width.toDouble(), height.toDouble()) / kotlin.math.sqrt(2.0)).toFloat()

    private fun shape(tokens: ClipTokens): Boolean {
        val outline = if (viewport == null) null else Path()
        val commands = ShapeCommands(outline)
        return try {
            if (!commands.read(tokens)) return false
            path = outline
            true
        } catch (_: IllegalArgumentException) {
            // Relative coordinates, reflected control points, and corrected radii can overflow at used-value time.
            false
        }
    }

    private inner class ShapeCommands(private val outline: Path?) {
        private val words = ArrayList<String>()
        private val writingMode = ClipWritingMode(style)
        private var current = SvgPoint.Origin
        private var subpathStart = SvgPoint.Origin
        private var lastControl: SvgPoint? = null
        private var lastCurveWasCubic = false
        private var closed = false

        fun read(tokens: ClipTokens): Boolean {
            if (!tokens.read(words, limit = 6) || !tokens.comma()) return false
            val from = when (words.firstOrNull()) {
                "evenodd" -> {
                    outline?.fillType = Path.FillType.EVEN_ODD
                    1
                }
                "nonzero" -> 1
                else -> 0
            }
            if (words.getOrNull(from) != "from") return false
            move(absolutePosition(from + 1, words.size) ?: return false)
            var count = 0
            do {
                words.clear()
                if (++count > 4096 || !tokens.read(words, limit = 16) || !command()) return false
            } while (tokens.comma())
            return true
        }

        private fun command(): Boolean {
            val name = words.firstOrNull() ?: return false
            if (name == "close") {
                if (words.size != 1) return false
                outline?.close()
                current = subpathStart
                closed = true
                lastControl = null
                return true
            }
            val relative = when (words.getOrNull(1)) {
                "to" -> false
                "by" -> true
                else -> return false
            }
            val endOfPosition = when (name) {
                "arc" -> words.indexOfFirst { it in arcOptions }.let { if (it < 0) words.size else it }
                "curve", "smooth" -> words.indexOf("with").let { if (it < 0) words.size else it }
                else -> words.size
            }
            val end = when (name) {
                "hline", "vline" -> axisEnd(horizontal = name == "hline", relative = relative)
                else -> if (relative) {
                    coordinatePair(2, endOfPosition, current)
                } else {
                    absolutePosition(2, endOfPosition)
                }
            } ?: return false
            when (name) {
                "curve", "smooth" -> if (!curve(end, endOfPosition, relative, smooth = name == "smooth")) return false
                "arc" -> {
                    if (!arc(end, endOfPosition)) return false
                    lastControl = null
                }
                "move" -> {
                    move(end)
                    lastControl = null
                }
                "line", "hline", "vline" -> {
                    line(end)
                    lastControl = null
                }
                else -> return false
            }
            current = end
            return true
        }

        private fun absolutePosition(start: Int, end: Int): SvgPoint? {
            val (x, y) = position(words, start, end, writingMode) ?: return null
            return point(left + x, top + y)
        }

        private fun coordinatePair(start: Int, end: Int, origin: SvgPoint): SvgPoint? {
            if (end - start != 2) return null
            val x = length(words[start], width) ?: return null
            val y = length(words[start + 1], height) ?: return null
            return point(origin.x + x, origin.y + y)
        }

        private fun point(x: Float, y: Float): SvgPoint = if (outline == null) SvgPoint.Origin else SvgPoint(x, y)

        private fun axisEnd(horizontal: Boolean, relative: Boolean): SvgPoint? {
            if (words.size != 3) return null
            val extent = if (horizontal) width else height
            val word = words[2]
            if (word in flowPositionKeywords) return null
            val offset = (if (relative) length(word, extent) else when (writingMode.physicalSide(word, blockAxis = false)) {
                "left" -> if (horizontal) 0f else null
                "right" -> if (horizontal) extent else null
                "top" -> if (horizontal) null else 0f
                "bottom" -> if (horizontal) null else extent
                "center" -> extent * 0.5f
                else -> length(word, extent)
            }) ?: return null
            return if (horizontal) point((if (relative) current.x else left) + offset, current.y)
            else point(current.x, (if (relative) current.y else top) + offset)
        }

        private fun control(start: Int, end: Int, relative: Boolean, destination: SvgPoint): SvgPoint? {
            val from = end - 2
            if (from >= start && words[from] == "from") {
                val origin = when (words[from + 1]) {
                    "start" -> current
                    "end" -> destination
                    "origin" -> point(left, top)
                    else -> return null
                }
                return coordinatePair(start, from, origin)
            }
            return if (relative) coordinatePair(start, end, current) else absolutePosition(start, end)
        }

        private fun curve(end: SvgPoint, with: Int, relative: Boolean, smooth: Boolean): Boolean {
            val slash = words.indexOf("/")
            if (slash >= 0 && (smooth || slash <= with)) return false
            val explicit = if (with < words.size) {
                control(with + 1, if (slash < 0) words.size else slash, relative, end) ?: return false
            } else null
            if (!smooth && explicit == null) return false
            val cubic = slash >= 0 || (smooth && explicit != null)
            val first = if (smooth) {
                val previous = lastControl
                if (previous != null && lastCurveWasCubic == cubic) current.reflect(previous) else current
            } else explicit ?: return false
            val second = if (slash >= 0) control(slash + 1, words.size, relative, end) ?: return false
            else if (cubic) explicit else null
            beginSegment()
            if (second == null) outline?.quadTo(first.x, first.y, end.x, end.y)
            else outline?.cubicTo(first.x, first.y, second.x, second.y, end.x, end.y)
            lastControl = second ?: first
            lastCurveWasCubic = cubic
            return true
        }

        private fun arc(end: SvgPoint, start: Int): Boolean {
            var index = start
            var radius: SvgPoint? = null
            var clockwise: Boolean? = null
            var large: Boolean? = null
            var rotation: Float? = null
            while (index < words.size) {
                when (val option = words[index++]) {
                    "of" -> {
                        if (radius != null) return false
                        val first = words.getOrNull(index++) ?: return false
                        val second = words.getOrNull(index)?.takeUnless { it in arcOptions }
                        radius = if (second == null) {
                            val value = length(first, normalizedDiagonal()) ?: return false
                            point(value, value)
                        } else {
                            index++
                            point(length(first, width) ?: return false, length(second, height) ?: return false)
                        }
                    }
                    "cw", "ccw" -> {
                        if (clockwise != null) return false
                        clockwise = option == "cw"
                    }
                    "large", "small" -> {
                        if (large != null) return false
                        large = option == "large"
                    }
                    "rotate" -> {
                        if (rotation != null) return false
                        rotation = clipAngle(words.getOrNull(index++) ?: return false) ?: return false
                    }
                    else -> return false
                }
            }
            if (radius == null) return false
            if (outline == null || (current.x == end.x && current.y == end.y)) return true
            if (radius.x == 0f || radius.y == 0f) {
                line(end)
            } else {
                beginSegment()
                SvgArc(
                    current, end, abs(radius.x.toDouble()), abs(radius.y.toDouble()), rotation ?: 0f,
                    largeArc = large == true, sweep = clockwise == true,
                ).appendTo(outline, current, end)
            }
            return true
        }

        private fun move(end: SvgPoint) {
            outline?.moveTo(end.x, end.y)
            current = end
            subpathStart = end
            closed = false
        }

        private fun line(end: SvgPoint) {
            beginSegment()
            outline?.lineTo(end.x, end.y)
        }

        private fun beginSegment() {
            if (!closed) return
            outline?.moveTo(current.x, current.y)
            closed = false
        }
    }

    private fun polygon(cursor: CssCursor): Boolean {
        val outline = if (viewport == null) null else Path()
        var points = 0
        while (true) {
            if (++points > 4096) return false
            val x = left + (length(cursor.until(" \t\r\n\u000c,"), width) ?: return false)
            if (!cursor.skipSpace()) return false
            val y = top + (length(cursor.until(" \t\r\n\u000c,"), height) ?: return false)
            if (!x.isFinite() || !y.isFinite()) return false
            if (points == 1) outline?.moveTo(x, y) else outline?.lineTo(x, y)
            cursor.skipSpace()
            if (cursor.ended) break
            if (cursor.take() != ',') return false
            cursor.skipSpace()
        }
        outline?.close()
        path = outline
        return true
    }

    private fun pathData(cursor: CssCursor): Boolean {
        val quote = cursor.take() ?: return false
        if (quote != '\'' && quote != '"') return false
        val data = cursor.string(quote) ?: return false
        cursor.skipSpace()
        if (!cursor.ended) return false
        if (viewport == null) return validClipPathData(data)
        val outline = try {
            svgInlineTextPath(data)?.path ?: return true
        } catch (_: IllegalArgumentException) {
            // Relative coordinates can overflow even when the operands are finite.
            return false
        }
        if (left != 0f || top != 0f) outline.transform(Matrix().apply { setTranslate(left, top) })
        path = outline
        return true
    }
}

private val clipCssNumber = Regex("[+-]?(?:[0-9]*\\.[0-9]+|[0-9]+)(?:[eE][+-]?[0-9]+)?")

private class ClipTokens(private val source: String, private val cursor: CssCursor) {
    val ended: Boolean get() = cursor.ended

    fun comma(): Boolean = cursor.peek() == ',' && cursor.take() == ','

    fun read(words: MutableList<String>, limit: Int): Boolean {
        cursor.skipSpace()
        while (!cursor.ended && cursor.peek() != ',') {
            if (words.size == limit) return false
            words.add(token()?.lowercase() ?: return false)
            cursor.skipSpace()
        }
        return true
    }

    private fun token(): String? {
        when (cursor.peek() ?: return null) {
            '/' -> {
                cursor.take()
                return "/"
            }
            in '0'..'9', '.', '+', '-' -> {
                val number = clipCssNumber.matchAt(source, cursor.position)?.value
                if (number != null) {
                    cursor.takeLiteral(number)
                    val unit = if (cursor.peek() == '%') cursor.take().toString() else cursor.ident()
                    return if (unit == null) number else number + unit
                }
            }
            else -> Unit
        }
        val name = cursor.ident() ?: return null
        if (cursor.peek() != '(') return name
        cursor.take()
        val body = cursor.until(")")
        return if (cursor.take() == ')') "$name($body)" else null
    }
}

private val arcOptions = setOf("of", "cw", "ccw", "large", "small", "rotate")

private fun clipAngle(word: String): Float? = when {
    word.endsWith(')') -> cssAngleMath(word)?.rem(360.0)?.toFloat()
    word.endsWith("deg") || word.endsWith("grad") || word.endsWith("rad") || word.endsWith("turn") ->
        svgAngleDegrees(word)?.toFloat()
    else -> null
}

private val flowPositionKeywords = setOf("start", "end", "block-start", "block-end", "inline-start", "inline-end")

private fun compatiblePositionKeywords(first: String, second: String, count: Int): Boolean {
    if (count == 1) return first != "start" && first != "end"
    if (first == "center" || second == "center") return true
    fun family(word: String): Int = when (word) {
        "start", "end" -> 1
        in flowPositionKeywords -> 2
        else -> 3
    }
    return family(first) == family(second)
}

private class ClipWritingMode(style: SvgStyle?) {
    private val mode = style?.get("writing-mode")
    private val rtl = style?.isRightToLeftText() == true
    private val blockStart = when (mode) {
        "vertical-rl", "sideways-rl", "tb", "tb-rl" -> "right"
        "vertical-lr", "sideways-lr" -> "left"
        else -> "top"
    }
    private val inlineStart = when {
        blockStart == "top" -> if (rtl) "right" else "left"
        rtl != (mode == "sideways-lr") -> "bottom"
        else -> "top"
    }

    fun physicalSide(word: String, blockAxis: Boolean): String {
        fun opposite(side: String) = when (side) {
            "left" -> "right"
            "right" -> "left"
            "top" -> "bottom"
            else -> "top"
        }
        val xStart = if (blockStart == "top") inlineStart else blockStart
        val yStart = if (blockStart == "top") blockStart else inlineStart
        return when (word) {
            "start" -> if (blockAxis) blockStart else inlineStart
            "end" -> opposite(if (blockAxis) blockStart else inlineStart)
            "block-start" -> blockStart
            "block-end" -> opposite(blockStart)
            "inline-start" -> inlineStart
            "inline-end" -> opposite(inlineStart)
            "x-start" -> xStart
            "x-end" -> opposite(xStart)
            "y-start" -> yStart
            "y-end" -> opposite(yStart)
            else -> word
        }
    }
}

private fun roundedRectangle(l: Float, t: Float, r: Float, b: Float, x: FloatArray, y: FloatArray): Path {
    // CSS scales all eight radii together when adjacent corners would overlap.
    val horizontal = maxOf(x[0].toDouble() + x[1], x[2].toDouble() + x[3])
    val vertical = maxOf(y[0].toDouble() + y[3], y[1].toDouble() + y[2])
    val scale = minOf(1.0, (r - l) / horizontal, (b - t) / vertical).toFloat()
    for (i in 0..3) {
        if (x[i] == 0f || y[i] == 0f) {
            x[i] = 0f
            y[i] = 0f
        } else {
            x[i] *= scale
            y[i] *= scale
        }
    }
    return Path().apply {
        moveTo(l + x[0], t)
        lineTo(r - x[1], t)
        if (x[1] > 0f) arcTo(r - 2f * x[1], t, r, t + 2f * y[1], -90f, 90f, false)
        lineTo(r, b - y[2])
        if (x[2] > 0f) arcTo(r - 2f * x[2], b - 2f * y[2], r, b, 0f, 90f, false)
        lineTo(l + x[3], b)
        if (x[3] > 0f) arcTo(l, b - 2f * y[3], l + 2f * x[3], b, 90f, 90f, false)
        lineTo(l, t + y[0])
        if (x[0] > 0f) arcTo(l, t, l + 2f * x[0], t + 2f * y[0], 180f, 90f, false)
        close()
    }
}

private val clipNumber = Regex("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?")

// SVG d renders the completed prefix of a malformed path. CSS path() must reject the entire declaration.
private fun validClipPathData(data: String): Boolean {
    var index = 0
    fun space() {
        while (index < data.length && data[index] in " \t\r\n") index++
    }
    space()
    if (data.getOrNull(index) != 'M' && data.getOrNull(index) != 'm') return false
    var command = ' '
    var segments = 0
    while (index < data.length) {
        if (++segments > 4096) return false
        val explicit = data[index] in "MmLlHhVvCcSsQqTtAaZz"
        if (explicit) command = data[index++].uppercaseChar()
        val count = when (command) {
            'H', 'V' -> 1
            'M', 'L', 'T' -> 2
            'S', 'Q' -> 4
            'C' -> 6
            'A' -> 7
            'Z' -> if (explicit) 0 else return false
            else -> return false
        }
        for (i in 0 until count) {
            space()
            if ((i > 0 || !explicit) && data.getOrNull(index) == ',') {
                index++
                space()
            }
            if (index == data.length) return false
            if (command == 'A' && (i == 3 || i == 4)) {
                if (data.getOrNull(index) != '0' && data.getOrNull(index) != '1') return false
                index++
            } else {
                val number = clipNumber.matchAt(data, index) ?: return false
                if (number.value.toFloatOrNull()?.isFinite() != true) return false
                index = number.range.last + 1
            }
        }
        space()
    }
    return true
}

private val logicalPositionKeywords = setOf(
    "x-start", "x-end", "y-start", "y-end", "block-start", "block-end", "inline-start", "inline-end", "start", "end",
)
