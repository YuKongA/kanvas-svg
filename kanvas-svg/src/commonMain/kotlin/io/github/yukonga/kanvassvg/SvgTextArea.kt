package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Canvas
import io.github.yukonga.kanvassvg.graphics.Path
import io.github.yukonga.kanvassvg.graphics.RectF

internal class SvgTextArea(style: SvgStyle, viewport: SvgViewport) : SvgTextClip {
    private val fontSize = svgLength(style["font-size"], 16f, 16f)
    private val x = svgLength(style["x"], viewport.width, fontSize = fontSize, viewport = viewport)
    private val y = svgLength(style["y"], viewport.height, fontSize = fontSize, viewport = viewport)
    val width = svgGeometrySize(style["width"], viewport.width, Float.POSITIVE_INFINITY, fontSize, viewport)
    private val height = svgGeometrySize(style["height"], viewport.height, Float.POSITIVE_INFINITY, fontSize, viewport)
    private val right = x + width
    private val bottom = y + height
    private val rtl = style.isRightToLeftText()
    private val textAlign = style["text-align"]
    private val displayAlign = style["display-align"]
    private val breaks = ArrayList<LineBreak>()

    val isEmpty: Boolean get() = width == 0f || height == 0f

    private class LineBreak(val end: Int, val increment: Float?, val emptyHeight: Float)

    fun breakLine(end: Int, style: SvgStyle, fontSize: Float) {
        val increment = style["line-increment"]?.toFloatOrNull()
        breaks.add(LineBreak(end, increment, increment ?: svgTextAreaAutoIncrement(fontSize)))
    }

    fun lineLeft(lineWidth: Float): Float {
        if (!width.isFinite()) return x
        val remaining = width - lineWidth
        return x + when (textAlign) {
            "center" -> remaining * 0.5f
            "end" -> if (rtl) 0f else remaining
            else -> if (rtl) remaining else 0f
        }
    }

    fun baselines(
        lineCount: Int,
        breakOffset: (Int) -> Int,
        lineHeight: (Int) -> Float,
        baselineOffset: (Int, Float) -> Float,
    ): FloatArray {
        val baselines = FloatArray(lineCount) { Float.NaN }
        var usedHeight = 0.0
        var nextBreak = 0
        fun advanceEmptyLines(offset: Int): Boolean {
            while (true) {
                val lineBreak = breaks.getOrNull(nextBreak)?.takeIf { it.end == offset } ?: return true
                val nextHeight = usedHeight + lineBreak.emptyHeight
                if (nextHeight > height) return false
                usedHeight = nextHeight
                nextBreak++
            }
        }
        if (!advanceEmptyLines(0)) return baselines
        var visible = 0
        for (line in 0 until lineCount) {
            val offset = breakOffset(line)
            val lineBreak = breaks.getOrNull(nextBreak)?.takeIf { it.end == offset }
            val lineIncrement = maxOf(lineHeight(line), lineBreak?.increment ?: 0f)
            val nextHeight = usedHeight + lineIncrement
            if (nextHeight > height) break
            baselines[line] = (usedHeight + baselineOffset(line, lineIncrement)).toFloat()
            visible++
            usedHeight = nextHeight
            if (lineBreak != null) {
                nextBreak++
                if (!advanceEmptyLines(offset)) break
            }
        }
        val remaining = if (height.isFinite()) (height - usedHeight).toFloat() else 0f
        val top = y + when (displayAlign) {
            "center" -> remaining * 0.5f
            "after" -> remaining
            else -> 0f
        }
        for (line in 0 until visible) baselines[line] += top
        return baselines
    }

    override fun apply(canvas: Canvas) {
        if (right.isFinite() && bottom.isFinite()) {
            canvas.clipRect(x, y, right, bottom)
        } else {
            val bounds = canvas.clipBounds
            canvas.clipRect(x, y, maxOf(x, minOf(right, bounds.right.toFloat())), maxOf(y, minOf(bottom, bounds.bottom.toFloat())))
        }
    }

    override fun intersect(path: Path, bounds: RectF) {
        if (path.isEmpty) return
        val box = Path()
        val left = maxOf(x, bounds.left)
        val top = maxOf(y, bounds.top)
        val right = minOf(this.right, bounds.right)
        val bottom = minOf(this.bottom, bounds.bottom)
        if (left < right && top < bottom) box.addRect(left, top, right, bottom, Path.Direction.CW)
        path.op(box, Path.Op.INTERSECT)
    }
}

private val textAreaSwitchChildren = setOf("tspan", "a", "switch")

internal inline fun SvgNode.textAreaSwitchChild(passesConditions: (SvgNode) -> Boolean): SvgNode? =
    children.firstOrNull { it.name in textAreaSwitchChildren && passesConditions(it) }

internal fun SvgStyle.textAreaLineIncrement(fontSize: Float): Float =
    get("line-increment")?.toFloatOrNull() ?: svgTextAreaAutoIncrement(fontSize)

private fun svgTextAreaAutoIncrement(fontSize: Float): Float = fontSize * 1.1f

internal fun svgTextAreaAscent(height: Float, ascent: Float, descent: Float): Float {
    val emHeight = descent - ascent
    return if (emHeight > 0f) -ascent / emHeight * height else 0f
}
