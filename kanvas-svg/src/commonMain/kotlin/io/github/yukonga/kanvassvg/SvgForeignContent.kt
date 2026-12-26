package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.BlendMode
import io.github.yukonga.kanvassvg.graphics.Canvas
import io.github.yukonga.kanvassvg.graphics.Color
import io.github.yukonga.kanvassvg.graphics.LinearGradient
import io.github.yukonga.kanvassvg.graphics.Paint
import io.github.yukonga.kanvassvg.graphics.Path
import io.github.yukonga.kanvassvg.graphics.RectF
import io.github.yukonga.kanvassvg.graphics.Shader
import kotlin.math.abs

internal class SvgForeignImage(val size: SvgViewport, val draw: (RectF) -> Unit)

internal class SvgForeignContent(
    private val canvas: Canvas,
    private val viewport: SvgViewport,
    private val styles: SvgStyles,
    private val charge: (Int) -> Unit,
    private val shapeText: (SvgNode, SvgStyle, SvgInlineLayout) -> List<SvgTextRun>,
    private val drawText: (List<SvgTextRun>) -> Unit,
    private val image: (SvgNode, SvgStyle, Float?, Float?) -> SvgForeignImage?,
    private val background: (RectF, RectF, String, SvgStyle, MaskGradient?, String, String, String) -> Unit,
    private val opacityLayer: (Float, RectF?) -> Int,
) {
    private val paint by lazy { Paint(Paint.ANTI_ALIAS_FLAG) }
    private val gradients by lazy { HashMap<String, MaskGradient?>() }
    private var nextDomOrder = 0

    fun draw(node: SvgNode, style: SvgStyle) {
        val local = Area(0f, 0f, viewport.width, viewport.height)
        val content = Flow(local, local, local, style)
        content.addChildren(node, style)
        for (item in content.finish().items) paint(item)
    }

    private class Area(val x: Float, val y: Float, val width: Float, val height: Float?) {
        fun relativeTo(left: Float, top: Float): Area = Area(x - left, y - top, width, height)
    }

    private class Edges(val top: Float, val right: Float, val bottom: Float, val left: Float) {
        val width get() = left + right
        val height get() = top + bottom
    }

    private sealed interface Item {
        class Text(var x: Float, val y: Float, val runs: List<SvgTextRun>) : Item
        class TableBorders(val grid: CollapsedGrid, val x: FloatArray, val y: FloatArray) : Item
        class Box(
            val node: SvgNode, val style: SvgStyle, var x: Float, var y: Float,
            val width: Float, var height: Float, val border: Edges, val padding: Edges, val picture: SvgForeignImage?,
            val pictureRect: RectF?, val children: List<Item>,
            val position: String, val anchoredX: Boolean, val anchoredY: Boolean,
            val flexLimits: FlexLimits?, val paintBorders: Boolean = true, val captions: TableCaptions? = null,
            val domOrder: Int = 0,
        ) : Item {
            var offsetX = 0f
            var offsetY = 0f
            var contentOffsetY = 0f
            var inline = false
        }
    }

    private class TableCaptions(val top: Float, val bottom: Float, val gridStart: Int, val gridEnd: Int)

    private class FlowResult(val width: Float, val height: Float, val items: List<Item>, val captions: TableCaptions? = null)

    private enum class FloatSide { Left, Right }

    private class FloatingBox(val side: FloatSide, val left: Float, val top: Float, val right: Float, val bottom: Float)

    private class FloatBand(val left: Float, val right: Float, val bottom: Float?) {
        val width get() = (right - left).coerceAtLeast(0f)
    }

    private inner class FloatContext(
        private val x: Float = 0f, private val y: Float = 0f,
        private val boxes: MutableList<FloatingBox> = ArrayList(),
    ) {
        fun relativeTo(left: Float, top: Float) = FloatContext(x + left, y + top, boxes)
        fun lastTop() = boxes.lastOrNull()?.let { it.top - y }
        fun hasBoxes() = boxes.isNotEmpty()

        fun clear(top: Float, side: String?): Float {
            if (side != "left" && side != "right" && side != "both") return top
            var clear = top
            for (box in boxes) {
                charge(1)
                if (side == "both" || side == "left" && box.side == FloatSide.Left || side == "right" && box.side == FloatSide.Right) {
                    clear = maxOf(clear, box.bottom - y)
                }
            }
            return clear
        }

        fun band(area: Area, top: Float, height: Float = 0f): FloatBand {
            val y0 = y + top
            val y1 = y0 + height
            var left = area.x
            var right = area.x + area.width
            var bottom: Float? = null
            for (box in boxes) {
                charge(1)
                if (box.bottom <= y0 || box.bottom <= box.top || (if (height > 0f) box.top >= y1 else box.top > y0)) continue
                when (box.side) {
                    FloatSide.Left -> left = maxOf(left, box.right - x)
                    FloatSide.Right -> right = minOf(right, box.left - x)
                }
                bottom = minOf(bottom ?: Float.POSITIVE_INFINITY, box.bottom - y)
            }
            return FloatBand(left, right, bottom)
        }

        fun add(side: FloatSide, left: Float, top: Float, width: Float, height: Float) {
            boxes.add(FloatingBox(side, x + left, y + top, x + left + width, y + top + height))
        }
    }

    private inner class Flow(
        private val area: Area, private val positioning: Area, private val initialPositioning: Area, private val style: SvgStyle,
        private val intrinsicWidth: Boolean = false,
        private val inheritedFloats: FloatContext? = null,
    ) {
        private val items = ArrayList<Item>()
        private val positioned = ArrayList<Item.Box>()
        private var floats = inheritedFloats
        private var floatItems: MutableList<Item.Box>? = null
        private val inline = ArrayList<SvgNode>()
        private val inlineStyles = HashMap<SvgNode, SvgStyle>()
        private var y = area.y
        private var inlineWidth = 0f
        private var inlineHeight = 0f
        private var contentWidth = 0f
        private var bottomMargin = 0f
        private var textAlignment: Float? = null

        fun addChildren(node: SvgNode, inherited: SvgStyle) {
            for (child in node.children) add(child, inherited)
        }

        fun add(node: SvgNode, inherited: SvgStyle) {
            charge(1 + node.text.length / 16)
            if (node.name == "#text") {
                addText(node, inherited)
                return
            }
            if (node.name == "link" || !node.isXhtml && node.name != "svg") return
            val resolved = styles.resolve(node, inherited)
            val display = resolved["display"].orEmpty().lowercase()
            if (display == "none") return
            if (display == "contents") {
                addChildren(node, resolved)
                return
            }
            val position = resolved.position()
            val replaced = !node.isXhtml || node.name == "img"
            val block = display == "block" || display == "flow-root" || display == "flex" || display == "grid" || display == "table"
            val inlineBox = display == "inline-block" || display == "inline-flex" || display == "inline-grid" || display == "inline-table"
            val decoratedInline = !block && !replaced && !inlineBox && node.name != "br" &&
                display == "inline" && hasInlineBoxDecoration(resolved, area.width)
            val floatSide = when (resolved["float"]?.lowercase()) {
                "left" -> FloatSide.Left
                "right" -> FloatSide.Right
                else -> null
            }
            if (position == "absolute" || position == "fixed") {
                val frame = if (position == "fixed") initialPositioning else positioning
                val margins = margins(resolved, frame.width)
                positioned.add(box(node, resolved, area.x, y + bottomMargin + margins.top, frame, margins,
                    shrink = true, positioning = frame, initialPositioning = initialPositioning))
            } else if (floatSide != null) {
                addFloat(node, resolved, floatSide)
            } else if (block || replaced || inlineBox || decoratedInline) {
                flushText()
                val margins = margins(resolved, area.width)
                if (block) {
                    flushInlineBoxes()
                    addBlock(node, resolved, margins, replaced, display)
                } else {
                    val effectiveMargins = if (decoratedInline) Edges(0f, margins.right, 0f, margins.left) else margins
                    addInlineBox(node, resolved, effectiveMargins, display, decoratedInline)
                }
            } else if (node.name == "br") {
                addText(SvgNode("#text", emptyMap(), emptyList(), "\u200b\n"), resolved, breakLine = true)
            } else {
                addChildren(node, resolved)
            }
        }

        private fun addFloat(node: SvgNode, style: SvgStyle, side: FloatSide) {
            val floats = floats ?: FloatContext().also { floats = it }
            val margins = margins(style, area.width)
            val font = style.fontSize()
            val beforePlacement = y
            fun measure(available: Float, assignedWidth: Float? = null) = box(node, style, area.x, beforePlacement + margins.top, area, margins,
                shrink = true, positioning = positioning, initialPositioning = initialPositioning, intrinsicWidth = true,
                availableWidth = available, assignedWidth = assignedWidth, itemMarginsHandled = true)
            val available = area.width
            val item = if (style.length("width", area.width, font) != null || !node.isXhtml || node.name == "img") measure(available) else {
                val preferred = measure(maxIntrinsicWidth)
                if (preferred.width + margins.width <= available) {
                    if (node.children.isEmpty()) preferred else measure(available, preferred.width)
                } else {
                    val minimum = measure(0f).width
                    measure(available, maxOf(minimum, available - margins.width))
                }
            }
            val outerWidth = item.width + margins.width
            val outerHeight = item.height + margins.height
            val hypotheticalTop = maxOf(area.y, y + bottomMargin, floats.lastTop() ?: area.y)
            var top = floats.clear(hypotheticalTop, style["clear"]?.lowercase())
            var band = floats.band(area, top, outerHeight)
            while (outerWidth + inlineWidth > band.width) {
                val bottom = band.bottom
                if (bottom == null && inlineWidth == 0f) break
                if (bottom == null && inlineWidth > 0f) {
                    flushInlineBoxes()
                    top = maxOf(top, y)
                } else if (bottom != null) top = bottom
                band = floats.band(area, top, outerHeight)
            }
            val left = if (side == FloatSide.Left) band.left else band.right - outerWidth
            item.offsetX += left - area.x
            item.offsetY += top - beforePlacement
            floats.add(side, left, top, outerWidth, outerHeight)
            val items = floatItems ?: ArrayList<Item.Box>().also { floatItems = it }
            items.add(item)
            contentWidth = maxOf(contentWidth, outerWidth)
        }

        private fun addBlock(node: SvgNode, style: SvgStyle, margins: Edges, replaced: Boolean, display: String) {
            val previous = y
            val collapsed = maxOf(0f, bottomMargin, margins.top) + minOf(0f, bottomMargin, margins.top)
            y += collapsed
            val floats = floats?.takeIf { it.hasBoxes() }
            val clear = style["clear"]?.lowercase()
            val cleared = floats?.clear(y, clear) ?: y
            if (cleared > y) y = maxOf(cleared, previous + bottomMargin + margins.top)
            val independent = establishesFloatContext(style, display, replaced)
            val shrink = replaced || display == "table" || intrinsicWidth
            val item = if (floats != null && independent) {
                var band = floats.band(area, y)
                var candidate: Item.Box
                while (true) {
                    candidate = box(node, style, band.left, y, area, margins, shrink = shrink,
                        positioning = positioning, initialPositioning = initialPositioning, intrinsicWidth = intrinsicWidth,
                        availableWidth = band.width)
                    val occupied = floats.band(area, y, candidate.height)
                    if (occupied.bottom == null || occupied.left == band.left && occupied.right == band.right &&
                        candidate.width + margins.width <= occupied.width) break
                    if (occupied.width < band.width && candidate.width + margins.width <= occupied.width) band = occupied
                    else {
                        y = occupied.bottom
                        band = floats.band(area, y)
                    }
                }
                candidate
            } else {
                val shared = if (independent || node.children.isEmpty()) null else this.floats ?: FloatContext().also { this.floats = it }
                box(node, style, area.x, y, area, margins, shrink = shrink, positioning = positioning,
                    initialPositioning = initialPositioning, intrinsicWidth = intrinsicWidth, floats = shared)
            }
            items.add(item)
            y += item.height
            bottomMargin = margins.bottom
            contentWidth = maxOf(contentWidth, item.width + margins.width)
        }

        private fun addInlineBox(node: SvgNode, style: SvgStyle, margins: Edges, display: String, inlineElement: Boolean = false) {
            y += bottomMargin
            bottomMargin = 0f
            val floats = floats?.takeIf { it.hasBoxes() }
            val band = floats?.band(area, y)
            val left = (band?.left ?: area.x) + inlineWidth
            val top = y
            val item = box(node, style, left, y + margins.top, area, margins, shrink = true,
                positioning = positioning, initialPositioning = initialPositioning, intrinsicWidth = intrinsicWidth,
                inlineElement = inlineElement)
            val outerWidth = item.width + margins.width
            if (inlineWidth > 0f && inlineWidth + outerWidth > (band?.width ?: area.width)) flushInlineBoxes()
            var available = floats?.band(area, y, item.height + margins.height)
            while (available != null && available.bottom != null && inlineWidth + outerWidth > available.width) {
                if (inlineWidth > 0f) flushInlineBoxes() else y = available.bottom
                available = floats?.band(area, y, item.height + margins.height)
            }
            val shiftX = (available?.left ?: area.x) + inlineWidth - left
            if (display == "inline-flex" || display == "inline-grid" || display == "inline-table" || available?.bottom != null) {
                item.offsetX += shiftX
                item.offsetY += y - top
            } else {
                item.x += shiftX
                item.y += y - top
            }
            item.inline = true
            items.add(item)
            inlineWidth += outerWidth
            inlineHeight = maxOf(inlineHeight, item.height + margins.height)
        }

        fun addText(node: SvgNode, inherited: SvgStyle, breakLine: Boolean = false) {
            if (inherited === style && !breakLine) {
                inline.add(node)
                return
            }
            val span = SvgNode("tspan", emptyMap(), listOf(node))
            inline.add(span)
            inlineStyles[span] = textStyle(inherited, buildMap {
                put("opacity", inherited["opacity"])
                put("baseline-shift", inherited["baseline-shift"])
                if (breakLine) put("white-space-collapse", "preserve-breaks")
            })
        }

        private fun flushText() {
            if (inline.isEmpty()) return
            if (inlineStyles.isEmpty() && !style.preservesTextSpaces() && !style.preservesTextBreaks() &&
                inline.all { node -> node.text.all(::isCollapsibleSpace) }
            ) {
                inline.clear()
                return
            }
            val rtl = style.isRightToLeftText()
            val floats = floats?.takeIf { it.hasBoxes() }
            val top = y + bottomMargin
            val remaining = maxOf(area.width - inlineWidth, 0.001f)
            val alignment = when (style["text-align"]?.lowercase()) {
                "center" -> 0.5f
                "right" -> 1f
                "end" -> if (rtl) 0f else 1f
                "left" -> 0f
                else -> if (rtl) 1f else 0f
            }
            val anchor = when (alignment) {
                0.5f -> "middle"
                if (rtl) 1f else 0f -> "start"
                else -> "end"
            }
            val textStyle = textStyle(style, buildMap {
                put("inline-size", "${remaining}px")
                put("text-anchor", anchor)
                if (style["overflow"] != "visible") put("text-overflow", style["text-overflow"])
            })
            val root = SvgNode("text", mapOf("x" to (alignment * remaining).toString()), inline)
            var width = 0f
            var height = 0f
            var lines = 0
            val lineSpace = floats?.let { context ->
                { lineTop: Float, lineHeight: Float, first: Boolean ->
                    val band = context.band(area, top + lineTop, lineHeight)
                    val used = if (first && lineTop == 0f) inlineWidth else 0f
                    val available = (band.width - used).coerceAtLeast(0f)
                    SvgInlineLineSpace(band.left - area.x + used + alignment * available, available, band.bottom?.minus(top))
                }
            }
            val layout = SvgInlineLayout(inlineStyles, lineSpace) { lineWidth, bottom ->
                width = maxOf(width, lineWidth)
                height = maxOf(height, bottom)
                lines++
            }
            val runs = shapeText(root, textStyle, layout)
            if (lines > 0) {
                y = top
                bottomMargin = 0f
                items.add(Item.Text(area.x + if (lineSpace == null) inlineWidth else 0f, y, runs))
                textAlignment = alignment
                inlineWidth += width
                inlineHeight = maxOf(inlineHeight, height)
                if (lines > 1) flushInlineBoxes()
            }
            inline.clear()
            inlineStyles.clear()
        }

        private fun flushInlineBoxes() {
            y += inlineHeight
            contentWidth = maxOf(contentWidth, inlineWidth)
            inlineWidth = 0f
            inlineHeight = 0f
        }

        fun finish(shrinkText: Boolean = false): FlowResult {
            flushText()
            flushInlineBoxes()
            val alignment = textAlignment ?: 0f
            if (shrinkText && alignment != 0f) {
                val shift = (minOf(contentWidth, area.width) - area.width) * alignment
                for (item in items) if (item is Item.Text) item.x += shift
            }
            val floatItems = floatItems
            val result = if (floatItems == null) items else ArrayList<Item>(items.size + floatItems.size).apply {
                fun inline(item: Item) = item is Item.Text || item is Item.Box && item.inline
                for (item in items) if (!inline(item)) add(item)
                addAll(floatItems)
                for (item in items) if (inline(item)) add(item)
            }
            addPositioned(result, positioned)
            val end = y + bottomMargin
            val floatBottom = if (inheritedFloats == null) floats?.clear(end, "both") ?: end else end
            return FlowResult(contentWidth, maxOf(0f, floatBottom - area.y), result)
        }
    }

    private fun addPositioned(items: MutableList<Item>, positioned: MutableList<Item.Box>) {
        // Also collect relatively positioned items with explicit z-index so they participate in paint ordering.
        val relative = ArrayList<Item.Box>()
        val iterator = items.iterator()
        while (iterator.hasNext()) {
            val item = iterator.next()
            if (item is Item.Box && item.position == "relative" && item.style["z-index"]?.toIntOrNull() != null) {
                relative.add(item)
                iterator.remove()
            }
        }
        if (positioned.isEmpty() && relative.isEmpty()) return
        val stacked = ArrayList<Item.Box>(positioned.size + relative.size).apply {
            addAll(relative)
            addAll(positioned)
        }
        stacked.sortWith(compareBy<Item.Box> { it.style["z-index"]?.toIntOrNull() ?: 0 }.thenBy { it.domOrder })
        val inFront = stacked.indexOfFirst { (it.style["z-index"]?.toIntOrNull() ?: 0) >= 0 }
        val behind = if (inFront < 0) stacked.size else inFront
        items.addAll(0, stacked.subList(0, behind))
        items.addAll(stacked.subList(behind, stacked.size))
    }

    private class FlexAxis(val horizontal: Boolean, val reverse: Boolean, private val logicalReverse: Boolean) {
        val dimension = if (horizontal) "width" else "height"
        val gap = if (horizontal) "column-gap" else "row-gap"
        val startMargin = if (horizontal) (if (reverse) "margin-right" else "margin-left")
            else if (reverse) "margin-bottom" else "margin-top"
        val endMargin = if (horizontal) (if (reverse) "margin-left" else "margin-right")
            else if (reverse) "margin-top" else "margin-bottom"

        fun size(box: Item.Box) = if (horizontal) box.width else box.height
        fun minimum(box: Item.Box) = box.flexLimits?.let { if (horizontal) it.minWidth else it.minHeight } ?: 0f
        fun maximum(box: Item.Box) = box.flexLimits?.let { if (horizontal) it.maxWidth else it.maxHeight } ?: Float.POSITIVE_INFINITY
        fun margins(edges: Edges) = if (horizontal) edges.width else edges.height
        fun before(edges: Edges) = if (horizontal) (if (reverse) edges.right else edges.left)
            else if (reverse) edges.bottom else edges.top

        fun position(value: String?, free: Float, count: Int = 1): Float = when (value) {
            "flex-end" -> free
            "start" -> if (reverse == logicalReverse) 0f else free
            "end" -> if (reverse == logicalReverse) free else 0f
            "left" -> if (horizontal) { if (reverse) free else 0f } else position("start", free)
            "right" -> if (horizontal) { if (reverse) 0f else free } else position("start", free)
            "center" -> free * 0.5f
            "space-around" -> free.coerceAtLeast(0f) / count * 0.5f
            "space-evenly" -> free.coerceAtLeast(0f) / (count + 1)
            else -> 0f
        }

        fun extraGap(value: String?, free: Float, count: Int): Float = when (value) {
            "space-between" -> if (count > 1) free.coerceAtLeast(0f) / (count - 1) else 0f
            "space-around" -> free.coerceAtLeast(0f) / count
            "space-evenly" -> free.coerceAtLeast(0f) / (count + 1)
            else -> 0f
        }

        fun offset(position: Float, available: Float, size: Float) =
            if (reverse) available - position - size else position
    }

    private class FlexItem(
        val node: SvgNode, val style: SvgStyle, val margins: Edges, var box: Item.Box,
        val text: List<Pair<SvgNode, SvgStyle>>?,
    )

    private class FlexLimits(val minWidth: Float, val maxWidth: Float, val minHeight: Float, val maxHeight: Float)

    private class FlexAdjustment(val item: FlexItem, val weight: Double, val limit: Double)

    private class FlexLine(val first: Int, val end: Int, var mainSize: Float, var crossSize: Float) {
        val count get() = end - first
    }

    private inner class Flex(
        private val area: Area, private val positioning: Area, private val initialPositioning: Area,
        private val style: SvgStyle, private val shrinkWidth: Boolean, private val minWidth: Float,
    ) {
        private val direction = style["flex-direction"]?.lowercase()
        private val wrapping = style["flex-wrap"]?.lowercase()
        private val horizontal = direction == "row" || direction == "row-reverse"
        private val rtl = style["direction"].equals("rtl", true) || style.isRightToLeftText()
        private val main = FlexAxis(horizontal, (direction == "row-reverse" || direction == "column-reverse") xor
            (horizontal && rtl), horizontal && rtl)
        private val cross = FlexAxis(!horizontal, (wrapping == "wrap-reverse") xor (!horizontal && rtl), !horizontal && rtl)
        private val wraps = wrapping != "nowrap"
        private val mainLimit = if (horizontal) area.width else area.height
        private val definiteMain = mainLimit.takeUnless { horizontal && shrinkWidth }
        private val definiteCross = if (horizontal) area.height else area.width.takeUnless { shrinkWidth }
        private val mainGap = style.length(main.gap, definiteMain, style.fontSize())?.coerceAtLeast(0f) ?: 0f
        private val crossGap = style.length(cross.gap, definiteCross, style.fontSize())?.coerceAtLeast(0f) ?: 0f
        private val justify = style["justify-content"]?.lowercase()
        private val alignContent = style["align-content"]?.lowercase()
        private val alignItems = style["align-items"]?.lowercase()
        private val items = ArrayList<FlexItem>()
        private val positioned = ArrayList<Item.Box>()
        private var text: ArrayList<Pair<SvgNode, SvgStyle>>? = null

        private fun add(child: SvgNode, inherited: SvgStyle) {
            charge(1 + child.text.length / 16)
            if (child.name == "#text") {
                val pending = text ?: ArrayList<Pair<SvgNode, SvgStyle>>().also { text = it }
                pending.add(child to inherited)
                return
            }
            if (child.name == "link" || !child.isXhtml && child.name != "svg") return
            val resolved = styles.resolve(child, inherited)
            when (resolved["display"]?.lowercase()) {
                "none" -> return
                "contents" -> {
                    for (grandchild in child.children) add(grandchild, resolved)
                    return
                }
            }
            val position = resolved.position()
            if (position == "absolute" || position == "fixed") {
                val frame = if (position == "fixed") initialPositioning else positioning
                val margins = margins(resolved, frame.width)
                positioned.add(box(child, resolved, area.x, area.y + margins.top, frame, margins,
                    shrink = true, positioning = frame, initialPositioning = initialPositioning))
                return
            }
            flushText()
            addItem(child, resolved, margins(resolved, area.width))
        }

        private fun flushText() {
            val pending = text ?: return
            text = null
            if (pending.all { (node, inherited) -> !inherited.preservesTextSpaces() && !inherited.preservesTextBreaks() &&
                    node.text.all(::isCollapsibleSpace) }) return
            addItem(anonymousLayoutBox, SvgStyle(emptyMap(), style), zeroEdges, pending)
        }

        private fun addItem(node: SvgNode, style: SvgStyle, margins: Edges, text: List<Pair<SvgNode, SvgStyle>>? = null) {
            val crossSize = definiteCross.takeUnless { wraps }?.let { stretchSize(style, margins, it) }
            val basis = resolveFlexBasis(style)
            items.add(FlexItem(node, style, margins, measure(node, style, margins, text, basis, crossSize), text))
        }

        private fun resolveFlexBasis(style: SvgStyle): Float? {
            val raw = style["flex-basis"]?.trim()?.lowercase() ?: return null
            if (raw == "auto" || raw == "content") return null
            val font = style.fontSize()
            val basis = svgLength(raw, definiteMain ?: Float.NaN, Float.NaN, font, viewport).takeIf { it.isFinite() && it >= 0f } ?: return null
            if (style["box-sizing"].equals("border-box", true)) return basis
            val pad = padding(style, area.width, font)
            val border = Edges(
                borderWidth(style, "top", font), borderWidth(style, "right", font),
                borderWidth(style, "bottom", font), borderWidth(style, "left", font),
            )
            return basis + if (horizontal) pad.width + border.width else pad.height + border.height
        }

        private fun measure(
            node: SvgNode, style: SvgStyle, margins: Edges, text: List<Pair<SvgNode, SvgStyle>>?,
            mainSize: Float?, crossSize: Float?,
        ): Item.Box = box(node, style, area.x - margins.left, area.y, area, margins,
            shrink = true, positioning = positioning, initialPositioning = initialPositioning,
            assignedWidth = if (horizontal) mainSize else crossSize, assignedHeight = if (horizontal) crossSize else mainSize,
            flexItem = true, anonymousText = text)

        private fun align(style: SvgStyle) = style["align-self"]?.lowercase()?.takeUnless { it == "auto" } ?: alignItems

        private fun stretchSize(style: SvgStyle, margins: Edges, lineSize: Float?): Float? {
            val align = align(style)
            if (lineSize == null || align != "stretch" && align != "normal") return null
            if (style[cross.startMargin].equals("auto", true) || style[cross.endMargin].equals("auto", true)) return null
            if (style.length(cross.dimension, definiteCross, style.fontSize()) != null) return null
            return (lineSize - cross.margins(margins)).coerceAtLeast(0f)
        }

        private fun lines(): List<FlexLine> {
            val lines = ArrayList<FlexLine>()
            var first = 0
            var mainSize = 0f
            var crossSize = 0f
            for ((index, item) in items.withIndex()) {
                val outerMain = main.size(item.box) + main.margins(item.margins)
                if (wraps && mainLimit != null && index > first && mainSize + mainGap + outerMain > mainLimit) {
                    lines.add(FlexLine(first, index, mainSize, crossSize))
                    first = index
                    mainSize = 0f
                    crossSize = 0f
                }
                mainSize += outerMain + if (index == first) 0f else mainGap
                crossSize = maxOf(crossSize, cross.size(item.box) + cross.margins(item.margins))
            }
            if (items.isNotEmpty()) lines.add(FlexLine(first, items.size, mainSize, crossSize))
            return lines
        }

        private fun flexLine(line: FlexLine, available: Float) {
            val free = available - line.mainSize
            if (free == 0f) return
            val grow = free > 0f
            val property = if (grow) "flex-grow" else "flex-shrink"
            var adjustments: ArrayList<FlexAdjustment>? = null
            var factors = 0.0
            var weights = 0.0
            for (index in line.first until line.end) {
                val item = items[index]
                val size = main.size(item.box)
                val factor = item.style[property]?.toDoubleOrNull() ?: 0.0
                val weight = factor * if (grow) 1.0 else size.toDouble()
                val capacity = if (grow) main.maximum(item.box) - size else size - main.minimum(item.box)
                if (weight == 0.0 || capacity <= 0f) continue
                val eligible = adjustments ?: ArrayList<FlexAdjustment>().also { adjustments = it }
                eligible.add(FlexAdjustment(item, weight, capacity / weight))
                factors += factor
                weights += weight
            }
            val eligible = adjustments ?: return
            // Freeze constrained items in order of how soon they reach their bounds.
            eligible.sortBy { it.limit }
            var remaining = abs(free) * factors.coerceAtMost(1.0)
            var share = remaining / weights
            for (adjustment in eligible) {
                if (share <= adjustment.limit) break
                remaining = (remaining - adjustment.limit * adjustment.weight).coerceAtLeast(0.0)
                weights -= adjustment.weight
                if (weights <= 0.0) break
                share = remaining / weights
            }
            for (adjustment in eligible) {
                val item = adjustment.item
                val size = main.size(item.box)
                val change = minOf(share, adjustment.limit) * adjustment.weight * if (grow) 1.0 else -1.0
                val target = (size + change).toFloat().coerceAtLeast(0f)
                if (target == size) continue
                charge(1)
                val crossSize = if (wraps) null else stretchSize(item.style, item.margins, definiteCross)
                item.box = measure(item.node, item.style, item.margins, item.text, target, crossSize)
                line.mainSize += main.size(item.box) - size
            }
            line.crossSize = 0f
            for (index in line.first until line.end) {
                val item = items[index]
                line.crossSize = maxOf(line.crossSize, cross.size(item.box) + cross.margins(item.margins))
            }
        }

        private fun placeLine(
            line: FlexLine, mainSize: Float, crossSize: Float, crossPosition: Float,
            result: MutableList<Item>, layered: MutableList<Item.Box>,
        ) {
            val free = mainSize - line.mainSize
            var autoMargins = 0
            for (index in line.first until line.end) {
                val style = items[index].style
                if (style[main.startMargin].equals("auto", true)) autoMargins++
                if (style[main.endMargin].equals("auto", true)) autoMargins++
            }
            val autoMargin = if (autoMargins > 0) free.coerceAtLeast(0f) / autoMargins else 0f
            val justifySpace = if (autoMargin > 0f) 0f else free
            val gap = mainGap + main.extraGap(justify, justifySpace, line.count)
            var mainPosition = main.position(justify, justifySpace, line.count)
            for (index in line.first until line.end) {
                val item = items[index]
                val targetCross = stretchSize(item.style, item.margins, line.crossSize)?.coerceIn(cross.minimum(item.box), cross.maximum(item.box))
                val box = if (targetCross != null && targetCross != cross.size(item.box)) {
                    charge(1)
                    measure(item.node, item.style, item.margins, item.text, main.size(item.box), targetCross)
                } else item.box
                val before = item.style[main.startMargin].equals("auto", true)
                val after = item.style[main.endMargin].equals("auto", true)
                val space = line.crossSize - cross.size(box) - cross.margins(item.margins)
                val crossBefore = item.style[cross.startMargin].equals("auto", true)
                val crossAfter = item.style[cross.endMargin].equals("auto", true)
                val crossOffset = when {
                    crossBefore && crossAfter -> space.coerceAtLeast(0f) * 0.5f
                    crossBefore -> space.coerceAtLeast(0f)
                    crossAfter -> 0f
                    else -> cross.position(align(item.style), space)
                }
                val mainOffset = main.offset(mainPosition + main.before(item.margins) + (if (before) autoMargin else 0f),
                    mainSize, main.size(box))
                val crossOffsetFromStart = cross.offset(crossPosition + crossOffset + cross.before(item.margins), crossSize, cross.size(box))
                box.offsetX = if (horizontal) mainOffset else crossOffsetFromStart
                box.offsetY = if (horizontal) crossOffsetFromStart else mainOffset
                require(box.offsetX.isFinite() && box.offsetY.isFinite()) { "Invalid XHTML flex placement" }
                val zIndex = item.style["z-index"]?.toIntOrNull()
                if (zIndex != null && zIndex != 0) layered.add(box) else result.add(box)
                mainPosition += main.size(box) + main.margins(item.margins) + gap +
                    (if (before) autoMargin else 0f) + (if (after) autoMargin else 0f)
            }
        }

        fun finish(node: SvgNode): FlowResult {
            for (child in node.children) add(child, style)
            flushText()
            items.sortBy { it.style["order"]?.toIntOrNull() ?: 0 }
            val lines = lines()
            val intrinsicMain = lines.maxOfOrNull { it.mainSize }?.coerceAtLeast(0f) ?: 0f
            val mainSize = definiteMain ?: if (horizontal) intrinsicMain.coerceIn(minWidth, area.width) else intrinsicMain
            for (line in lines) flexLine(line, mainSize)
            val intrinsicCross = lines.fold(0f) { total, line -> total + line.crossSize } + crossGap * (lines.size - 1).coerceAtLeast(0)
            val crossSize = definiteCross ?: if (horizontal) intrinsicCross else intrinsicCross.coerceIn(minWidth, area.width)
            val result = ArrayList<Item>(items.size + positioned.size)
            val layered = ArrayList<Item.Box>(positioned.size)
            val free = crossSize - intrinsicCross
            val stretch = alignContent == "normal" || alignContent == "stretch"
            val gap = crossGap + if (lines.isEmpty()) 0f else cross.extraGap(alignContent, free, lines.size)
            var position = if (!wraps || lines.isEmpty()) 0f else cross.position(alignContent, free, lines.size)
            for (line in lines) {
                if (!wraps) line.crossSize = crossSize
                else if (stretch && free > 0f) line.crossSize += free / lines.size
                placeLine(line, mainSize, crossSize, position, result, layered)
                position += line.crossSize + gap
            }
            layered.addAll(positioned)
            addPositioned(result, layered)
            return if (horizontal) FlowResult(mainSize, crossSize, result) else FlowResult(crossSize, mainSize, result)
        }
    }

    private class GridRange(var start: Int?, val span: Int) {
        val end get() = start?.plus(span)
    }

    private class GridItem(
        val node: SvgNode, val style: SvgStyle, val column: GridRange, val row: GridRange,
        val text: List<Pair<SvgNode, SvgStyle>>? = null,
    )

    private class GridTrackSize(val definition: XhtmlGridTrack, val min: Float?, val max: Float?, val fit: Float?) {
        var base = min ?: 0f
        var limit = max ?: base
        val flexible get() = definition.max.endsWith("fr")
    }

    private class GridTracks(val starts: FloatArray, val gap: Float, val size: Float) {
        fun width(start: Int, span: Int): Float = (starts[start + span] - gap - starts[start]).coerceAtLeast(0f)
    }

    private inner class GridAxis(private val gridStyle: SvgStyle, private val areas: XhtmlGridAreas, val horizontal: Boolean) {
        private val suffix = if (horizontal) "column" else "row"
        private val template = xhtmlGridTemplate(gridStyle["grid-template-${suffix}s"] ?: "none")
        private val explicit = template?.tracks.orEmpty()
        private val implicit = xhtmlGridTemplate(gridStyle["grid-auto-${suffix}s"] ?: "auto", implicit = true)?.tracks
            ?: listOf(xhtmlAutoTrack)
        private val explicitSize = maxOf(explicit.size, if (horizontal) areas.columns else areas.rows)
        private val lineNames = Array(explicitSize + 1) { template?.lines?.getOrNull(it).orEmpty() }
        private val areaLineNames = HashMap<String, MutableSet<Int>>()
        private val font = gridStyle.fontSize()
        private val rtl = horizontal && gridStyle.isRightToLeftText()
        val alignment = FlexAxis(horizontal, rtl, rtl)
        var first = 0
        var end = explicitSize
        val maxEnd get() = first + MAX_XHTML_GRID_TRACKS

        init {
            for ((name, area) in areas.names) {
                charge(1)
                areaLineNames.getOrPut("$name-start") { HashSet() }.add(if (horizontal) area.column else area.row)
                areaLineNames.getOrPut("$name-end") { HashSet() }.add(if (horizontal) area.columnEnd else area.rowEnd)
            }
        }

        fun startLine(style: SvgStyle) = xhtmlGridLine(style["grid-$suffix-start"] ?: "auto")
        fun endLine(style: SvgStyle) = xhtmlGridLine(style["grid-$suffix-end"] ?: "auto")

        private fun index(line: XhtmlGridLine?, end: Boolean): Int? {
            if (line == null || line.span) return null
            val name = line.name
            val number = line.number?.coerceIn(-MAX_XHTML_GRID_TRACKS, MAX_XHTML_GRID_TRACKS)
            if (name == null) return number?.let { if (it > 0) it - 1 else explicitSize + it + 1 }
            if (number == null) {
                val edge = "$name-${if (end) "end" else "start"}"
                val edgeIndex = lineNames.indices.firstOrNull { edge in lineNames[it] || areaLineNames[edge]?.contains(it) == true }
                if (edgeIndex != null) return edgeIndex
            }
            return namedLine(name, number ?: 1, null)
        }

        private fun namedLine(name: String, number: Int, from: Int?): Int {
            var remaining = abs(number)
            val direction = if (number < 0) -1 else 1
            var index = from?.plus(direction) ?: if (number < 0) explicitSize else 0
            // Outside the explicit grid, every implicit line is assumed to have this name.
            while (index in 0..explicitSize) {
                charge(1)
                if (name in lineNames[index] || areaLineNames[name]?.contains(index) == true) {
                    if (--remaining == 0) return index
                }
                index += direction
            }
            return index + (remaining - 1) * direction
        }

        private fun span(line: XhtmlGridLine?, fallback: Int, at: Int? = null, direction: Int = 1): Int {
            if (line?.span != true) return fallback
            val count = (line.number ?: 1).coerceAtMost(MAX_XHTML_GRID_TRACKS)
            return if (line.name == null) count else if (at == null) 1 else
                abs(namedLine(line.name, count * direction, at) - at).coerceAtMost(MAX_XHTML_GRID_TRACKS)
        }

        fun range(style: SvgStyle): GridRange {
            val before = startLine(style)
            val after = endLine(style)
            val start = index(before, false)
            val end = index(after, true)
            return when {
                start != null && end != null -> GridRange(minOf(start, end), abs(end - start).coerceIn(1, MAX_XHTML_GRID_TRACKS))
                start != null -> GridRange(start, span(after, 1, start))
                end != null -> span(before, 1, end, -1).let { GridRange(end - it, it) }
                else -> GridRange(null, span(before, span(after, 1)))
            }
        }

        fun establishStart(items: List<GridItem>) {
            for (item in items) first = minOf(first, gridRange(item).start ?: 0)
            first = first.coerceAtLeast(-MAX_XHTML_GRID_TRACKS + 1)
            end = minOf(end, maxEnd)
            for (item in items) {
                val range = gridRange(item)
                range.start = range.start?.coerceIn(first, maxEnd - range.span)
            }
        }

        fun gridRange(item: GridItem) = if (horizontal) item.column else item.row

        private fun dimension(value: String, relative: Float?): Float? =
            svgLength(value, relative ?: Float.NaN, Float.NaN, font, viewport).takeIf(Float::isFinite)

        private fun sizes(available: Float?): Array<GridTrackSize> = Array(end - first) { i ->
            val track = i + first
            val definition = explicit.getOrNull(track) ?: if (track in 0 until explicitSize) xhtmlAutoTrack else {
                val index = if (track < 0) (track % implicit.size + implicit.size) % implicit.size else (track - explicitSize) % implicit.size
                implicit[index]
            }
            GridTrackSize(definition, dimension(definition.min, available), dimension(definition.max, available),
                definition.fit?.let { dimension(it, available) })
        }

        private fun grow(sizes: Array<GridTrackSize>, first: Int, end: Int, space: Float, eligibility: (GridTrackSize) -> Boolean,
                         value: (GridTrackSize) -> Float, update: (GridTrackSize, Float) -> Unit, cap: (GridTrackSize) -> Float) {
            var remaining = space
            while (remaining > 0f) {
                charge(end - first)
                var eligible = 0
                for (i in first until end) if (eligibility(sizes[i]) && value(sizes[i]) < cap(sizes[i])) eligible++
                if (eligible == 0) break
                val share = remaining / eligible
                var consumed = 0f
                var constrained = false
                for (i in first until end) {
                    val track = sizes[i]
                    if (!eligibility(track) || value(track) >= cap(track)) continue
                    val growth = minOf(share, cap(track) - value(track))
                    constrained = constrained || growth < share
                    update(track, value(track) + growth)
                    consumed += growth
                }
                if (!constrained || consumed <= 0f) break
                remaining -= consumed
            }
        }

        fun measure(items: List<GridItem>, available: Float?, minSize: Float, maxSize: Float,
                    contribution: (GridItem, Boolean) -> Float): GridTracks {
            val ordered = items.sortedBy { gridRange(it).span }
            val gutter = if (horizontal) "column-gap" else "row-gap"
            val align = gridStyle[if (horizontal) "justify-content" else "align-content"]?.lowercase()
            val subdivisions = (end - first - 1).coerceAtLeast(0)
            fun resolve(relative: Float?, target: Float?, gap: Float): Array<GridTrackSize> {
                val sizes = sizes(relative)
                charge(sizes.size)
                for (item in ordered) {
                    val range = gridRange(item)
                    val start = requireNotNull(range.start) - first
                    val end = start + range.span
                    charge(range.span)
                    val flex = (start until end).any { sizes[it].flexible }
                    val canGrowBase = (start until end).any { sizes[it].min == null && (!flex || sizes[it].flexible) }
                    val canGrowLimit = !flex && (start until end).any { sizes[it].max == null }
                    val gaps = gap * (range.span - 1)
                    if (canGrowBase) {
                        val minimum = contribution(item, false)
                        val capped = (start until end).all { sizes[it].max != null }
                        val maximum = if ((start until end).any { sizes[it].definition.min == "max-content" }) contribution(item, true) else null
                        val desired = maximum ?: minimum
                        val extra = desired - gaps - (start until end).sumOf { sizes[it].base.toDouble() }.toFloat()
                        grow(sizes, start, end, extra, { it.min == null && (!flex || it.flexible) }, { it.base },
                            { track, size -> track.base = size }, { if (capped) it.max ?: Float.POSITIVE_INFINITY else Float.POSITIVE_INFINITY })
                    }
                    for (i in start until end) sizes[i].limit = maxOf(sizes[i].base, sizes[i].limit)
                    if (canGrowLimit) {
                        val desired = if ((start until end).all { sizes[it].max != null || sizes[it].definition.max == "min-content" })
                            contribution(item, false) else contribution(item, true)
                        val extra = desired - gaps - (start until end).sumOf { sizes[it].limit.toDouble() }.toFloat()
                        grow(sizes, start, end, extra, { it.max == null }, { it.limit }, { track, size -> track.limit = size },
                            { maxOf(it.base, it.fit ?: Float.POSITIVE_INFINITY) })
                    }
                }
                val free = target?.minus(sizes.sumOf { it.base.toDouble() }.toFloat() + gap * subdivisions)
                if (free == null) for (track in sizes) track.base = track.limit
                else grow(sizes, 0, sizes.size, free, { !it.flexible }, { it.base }, { track, size -> track.base = size }, { it.limit })
                if (sizes.any { it.flexible && it.definition.flex > 0.0 }) {
                    var fraction = if (target == null) {
                        sizes.maxOf { if (it.flexible) it.base / maxOf(1.0, it.definition.flex) else 0.0 }
                    } else fractionSize(sizes, 0, sizes.size, target - gap * subdivisions)
                    if (target == null) for (item in ordered) {
                        val range = gridRange(item)
                        val start = requireNotNull(range.start) - first
                        val end = start + range.span
                        charge(range.span)
                        if ((start until end).none { sizes[it].flexible && sizes[it].definition.flex > 0.0 }) continue
                        fraction = maxOf(fraction,
                            fractionSize(sizes, start, end, contribution(item, true) - gap * (range.span - 1)))
                    }
                    for (track in sizes) if (track.flexible) track.base = maxOf(track.base, (fraction * track.definition.flex).toFloat())
                }
                return sizes
            }
            var gap = gridStyle.length(gutter, available, font) ?: 0f
            var tracks = resolve(available, available, gap)
            fun occupied() = tracks.sumOf { it.base.toDouble() }.toFloat() + gap * subdivisions
            val size = (available ?: occupied()).coerceIn(minSize, maxSize)
            if (available == null) {
                val resolvedGap = gridStyle.length(gutter, size, font) ?: 0f
                if (gap != resolvedGap || tracks.any { track ->
                        track.min == null && dimension(track.definition.min, size) != null ||
                            track.max == null && dimension(track.definition.max, size) != null ||
                            track.fit == null && track.definition.fit?.let { dimension(it, size) != null } == true
                    } || size != occupied()) {
                    gap = resolvedGap
                    tracks = resolve(size, size, gap)
                }
            }
            val share = size - occupied()
            if (share > 0f && (align == "normal" || align == "stretch")) {
                val automatic = tracks.count { !it.flexible && it.max == null && it.definition.max != "min-content" &&
                    it.definition.max != "max-content" }
                if (automatic > 0) for (track in tracks) if (!track.flexible && track.max == null &&
                    track.definition.max != "min-content" && track.definition.max != "max-content") track.base += share / automatic
            }
            val free = size - occupied()
            val actualGap = gap + if (tracks.isEmpty()) 0f else alignment.extraGap(align, free, tracks.size)
            val starts = FloatArray(tracks.size + 1)
            if (tracks.isNotEmpty()) starts[0] = alignment.position(align, free, tracks.size)
            for (i in tracks.indices) starts[i + 1] = starts[i] + tracks[i].base + actualGap
            return GridTracks(starts, actualGap, size)
        }

        private fun fractionSize(sizes: Array<GridTrackSize>, start: Int, end: Int, space: Float): Double {
            var available = space.toDouble()
            var factor = 0.0
            val flexible = ArrayList<GridTrackSize>()
            for (i in start until end) {
                val track = sizes[i]
                if (track.definition.flex > 0.0) {
                    flexible.add(track)
                    factor += track.definition.flex
                } else available -= track.base
            }
            flexible.sortByDescending { it.base / it.definition.flex }
            for (track in flexible) {
                val result = available / maxOf(1.0, factor)
                if (result * track.definition.flex >= track.base) return result
                available -= track.base
                factor -= track.definition.flex
            }
            return 0.0
        }

        fun boxStart(tracks: GridTracks, start: Int, span: Int): Float {
            val index = start - first
            return alignment.offset(tracks.starts[index], tracks.size, tracks.width(index, span))
        }

        fun absoluteBounds(style: SvgStyle, tracks: GridTracks, paddingStart: Float, paddingEnd: Float): Pair<Float, Float> {
            val before = startLine(style)
            val after = endLine(style)
            var start = index(before, false)
            var end = index(after, true)
            if (start != null && end != null && start > end) {
                val previous = start
                start = end
                end = previous
            }
            if (start != null && end == start) end = null
            if (start == null && end != null && before?.span == true) start = end - span(before, 1, end, -1)
            if (end == null && start != null && after?.span == true) end = start + span(after, 1, start)
            val leading = start?.takeIf { it in first..this.end }?.let {
                tracks.starts[it - first] - if (it == this.end && it != first) tracks.gap else 0f
            } ?: if (rtl) tracks.size - paddingEnd else paddingStart
            val trailing = end?.takeIf { it in first..this.end }?.let {
                tracks.starts[it - first] - if (it == first) 0f else tracks.gap
            } ?: if (rtl) tracks.size - paddingStart else paddingEnd
            return if (rtl) tracks.size - trailing to tracks.size - leading else leading to trailing
        }
    }

    private inner class Grid(
        private val area: Area, private val positioning: Area, private val initialPositioning: Area,
        private val style: SvgStyle, private val shrinkWidth: Boolean, private val minWidth: Float,
        private val minHeight: Float, private val maxHeight: Float, private val padding: Edges,
    ) {
        private val areas = xhtmlGridAreas(style["grid-template-areas"] ?: "none") ?: XhtmlGridAreas(0, 0, emptyMap())
        private val columns = GridAxis(style, areas, horizontal = true)
        private val rows = GridAxis(style, areas, horizontal = false)
        private val flow = maskTokens(style["grid-auto-flow"] ?: "row")
        private val columnFlow = "column" in flow
        private val dense = "dense" in flow
        private val major = if (columnFlow) columns else rows
        private val minor = if (columnFlow) rows else columns
        private val items = ArrayList<GridItem>()
        private val positioned = ArrayList<Pair<SvgNode, SvgStyle>>()
        private var text: ArrayList<Pair<SvgNode, SvgStyle>>? = null

        private fun add(node: SvgNode, inherited: SvgStyle) {
            charge(1 + node.text.length / 16)
            if (node.name == "#text") {
                val pending = text ?: ArrayList<Pair<SvgNode, SvgStyle>>().also { text = it }
                pending.add(node to inherited)
                return
            }
            if (node.name == "link" || !node.isXhtml && node.name != "svg") return
            val resolved = styles.resolve(node, inherited)
            when (resolved["display"]?.lowercase()) {
                "none" -> return
                "contents" -> {
                    for (child in node.children) add(child, resolved)
                    return
                }
            }
            if (resolved.position() == "absolute" || resolved.position() == "fixed") {
                positioned.add(node to resolved)
                return
            }
            flushText()
            items.add(GridItem(node, resolved, columns.range(resolved), rows.range(resolved)))
        }

        private fun flushText() {
            val pending = text ?: return
            text = null
            if (pending.all { (node, inherited) -> !inherited.preservesTextSpaces() && !inherited.preservesTextBreaks() &&
                    node.text.all(::isCollapsibleSpace) }) return
            items.add(GridItem(anonymousLayoutBox, SvgStyle(emptyMap(), style, style.language), GridRange(null, 1), GridRange(null, 1), pending))
        }

        private fun place() {
            major.establishStart(items)
            minor.establishStart(items)
            val occupancy = arrayOfNulls<BooleanArray>(MAX_XHTML_GRID_TRACKS)
            fun free(row: Int, column: Int, height: Int, width: Int): Boolean {
                charge(1)
                if (row + height > major.maxEnd || column + width > minor.maxEnd) return false
                for (r in row until row + height) {
                    val cells = occupancy[r - major.first] ?: continue
                    charge(width)
                    for (c in column until column + width) if (cells[c - minor.first]) return false
                }
                return true
            }
            fun mark(row: Int, column: Int, height: Int, width: Int) {
                charge(height * width)
                major.end = maxOf(major.end, row + height)
                minor.end = maxOf(minor.end, column + width)
                for (r in row until row + height) {
                    val index = r - major.first
                    val cells = occupancy[index] ?: BooleanArray(MAX_XHTML_GRID_TRACKS).also { occupancy[index] = it }
                    cells.fill(true, column - minor.first, column - minor.first + width)
                }
            }
            for (item in items) {
                val rows = major.gridRange(item)
                val columns = minor.gridRange(item)
                val row = rows.start
                val column = columns.start
                if (row != null && column != null) mark(row, column, rows.span, columns.span)
            }
            val rowCursor = IntArray(MAX_XHTML_GRID_TRACKS) { minor.first }
            for (item in items) {
                val rows = major.gridRange(item)
                val columns = minor.gridRange(item)
                val row = rows.start ?: continue
                if (columns.start != null) continue
                val limit = minor.maxEnd - columns.span
                var column = (if (dense) minor.first else rowCursor[row - major.first]).coerceAtMost(limit)
                while (column < limit && !free(row, column, rows.span, columns.span)) column++
                columns.start = column
                mark(row, column, rows.span, columns.span)
                for (r in row until row + rows.span) rowCursor[r - major.first] = maxOf(rowCursor[r - major.first], column + columns.span)
            }
            for (item in items) {
                val range = minor.gridRange(item)
                minor.end = maxOf(minor.end, range.end ?: (minor.first + range.span))
            }
            var cursorRow = major.first
            var cursorColumn = minor.first
            for (item in items) {
                val rows = major.gridRange(item)
                if (rows.start != null) continue
                val columns = minor.gridRange(item)
                val rowLimit = major.maxEnd - rows.span
                val columnLimit = minor.end - columns.span
                var row = if (dense) major.first else cursorRow.coerceAtMost(rowLimit)
                val lockedColumn = columns.start
                var column = if (dense) minor.first else cursorColumn
                if (lockedColumn != null) {
                    if (lockedColumn < column && row < rowLimit) row++
                    column = lockedColumn
                    while (row < rowLimit && !free(row, column, rows.span, columns.span)) row++
                } else {
                    while (column > columnLimit || !free(row, column, rows.span, columns.span)) {
                        if (column < columnLimit) column++ else if (row < rowLimit) {
                            row++
                            column = minor.first
                        } else {
                            column = columnLimit
                            break
                        }
                    }
                }
                rows.start = row
                columns.start = column
                mark(row, column, rows.span, columns.span)
                cursorRow = row
                cursorColumn = column
            }
        }

        private fun alignment(style: SvgStyle, horizontal: Boolean): String? {
            val self = if (horizontal) "justify-self" else "align-self"
            val items = if (horizontal) "justify-items" else "align-items"
            return style[self]?.lowercase()?.takeUnless { it == "auto" } ?: this.style[items]?.lowercase()
        }

        private fun measure(item: GridItem, cell: Area, contentWidth: Float? = null, stretchHeight: Boolean = false,
                            naturalWidth: Boolean = false): Item.Box {
            charge(1)
            val style = item.style
            val font = style.fontSize()
            val margins = margins(style, cell.width)
            val replaced = !item.node.isXhtml || item.node.name == "img"
            fun stretch(axis: FlexAxis, definite: Float?, align: String?): Float? {
                if (definite == null || align != "stretch" && (align != "normal" || replaced)) return null
                if (style.length(axis.dimension, definite, font) != null || style[axis.startMargin] == "auto" ||
                    style[axis.endMargin] == "auto") return null
                return (definite - axis.margins(margins)).coerceAtLeast(0f)
            }
            val width = if (naturalWidth) null else stretch(columns.alignment, cell.width, alignment(style, true))
            val height = if (stretchHeight) stretch(rows.alignment, cell.height, alignment(style, false)) else null
            return box(item.node, style, cell.x, cell.y + margins.top, cell, margins, shrink = true,
                positioning = positioning, initialPositioning = initialPositioning, assignedWidth = width, assignedHeight = height,
                anonymousText = item.text, intrinsicWidth = naturalWidth, availableWidth = contentWidth,
                itemMarginsHandled = true)
        }

        private fun bounds(item: GridItem, columns: GridTracks, rows: GridTracks?): Area {
            val column = requireNotNull(item.column.start)
            val width = columns.width(column - this.columns.first, item.column.span)
            val row = requireNotNull(item.row.start)
            val height = rows?.width(row - this.rows.first, item.row.span)
            return Area(area.x + this.columns.boxStart(columns, column, item.column.span),
                area.y + (rows?.let { this.rows.boxStart(it, row, item.row.span) } ?: 0f), width, height)
        }

        fun finish(node: SvgNode): FlowResult {
            for (child in node.children) add(child, style)
            flushText()
            items.sortBy { it.style["order"]?.toIntOrNull() ?: 0 }
            place()
            val minimumWidths = HashMap<GridItem, Float>()
            val preferredWidths = HashMap<GridItem, Float>()
            val columns = columns.measure(items, area.width.takeUnless { shrinkWidth }, minWidth, area.width) { item, preferred ->
                val cache = if (preferred) preferredWidths else minimumWidths
                cache.getOrPut(item) {
                    val box = measure(item, Area(area.x, area.y, 0f, null),
                        contentWidth = if (preferred) maxIntrinsicWidth else 0f, naturalWidth = true)
                    box.width + margins(item.style, 0f).width
                }
            }
            val heights = HashMap<GridItem, Float>()
            val rows = rows.measure(items, area.height, minHeight, maxHeight) { item, _ ->
                heights.getOrPut(item) {
                    val cell = bounds(item, columns, null)
                    measure(item, cell).height + margins(item.style, cell.width).height
                }
            }
            val children = ArrayList<Item>(items.size + positioned.size)
            val layered = ArrayList<Item.Box>()
            for (item in items) {
                val cell = bounds(item, columns, rows)
                val box = measure(item, cell, stretchHeight = true)
                val style = item.style
                val margins = margins(style, cell.width)
                fun offset(axis: FlexAxis, available: Float, align: String?): Float {
                    val free = available - axis.size(box) - axis.margins(margins)
                    val before = style[axis.startMargin] == "auto"
                    val after = style[axis.endMargin] == "auto"
                    val shift = when {
                        before && after -> free.coerceAtLeast(0f) * 0.5f
                        before -> free.coerceAtLeast(0f)
                        after -> 0f
                        else -> axis.position(when (align) {
                            "self-start" -> if (axis.horizontal && style.isRightToLeftText() != this.style.isRightToLeftText()) "end" else "start"
                            "self-end" -> if (axis.horizontal && style.isRightToLeftText() != this.style.isRightToLeftText()) "start" else "end"
                            else -> align
                        }, free)
                    }
                    val physicalMargin = if (axis.horizontal) margins.left else margins.top
                    return axis.offset(shift + axis.before(margins), available, axis.size(box)) - physicalMargin
                }
                box.offsetX = offset(this.columns.alignment, cell.width, alignment(style, true))
                box.offsetY = offset(this.rows.alignment, requireNotNull(cell.height), alignment(style, false))
                val zIndex = style["z-index"]?.toIntOrNull()
                if (zIndex != null && zIndex != 0) layered.add(box) else children.add(box)
            }
            for ((child, style) in positioned) {
                val fixed = style.position() == "fixed"
                val frame = when {
                    fixed -> initialPositioning
                    this.style.position() == "static" -> positioning
                    else -> {
                        val (left, right) = this.columns.absoluteBounds(style, columns, -padding.left, columns.size + padding.right)
                        val (top, bottom) = this.rows.absoluteBounds(style, rows, -padding.top, rows.size + padding.bottom)
                        Area(area.x + left, area.y + top, (right - left).coerceAtLeast(0f), (bottom - top).coerceAtLeast(0f))
                    }
                }
                val margins = margins(style, frame.width)
                layered.add(box(child, style, area.x, area.y + margins.top, frame, margins, shrink = true,
                    positioning = frame, initialPositioning = initialPositioning))
            }
            addPositioned(children, layered)
            return FlowResult(columns.size, rows.size, children)
        }
    }

    private val maxIntrinsicWidth = 1_000_000f

    private fun establishesFloatContext(style: SvgStyle, display: String, replaced: Boolean): Boolean =
        replaced || display == "flow-root" || display == "table" || display == "inline-table" ||
            display == "flex" || display == "inline-flex" || display == "grid" || display == "inline-grid" || display == "inline-block" ||
            style["overflow"]?.lowercase() in setOf("auto", "scroll", "hidden")

    private class TablePart(val node: SvgNode, val style: SvgStyle)

    private class TableGroup(val part: TablePart?) {
        val rows = ArrayList<TablePart>()
    }

    private class TableColumn(val width: String?, val font: Float, val style: SvgStyle?)
    private class TableColumnGroup(val start: Int, val end: Int, val style: SvgStyle)

    private enum class BorderOrigin { Table, ColumnGroup, Column, RowGroup, Row, Cell, SpanningCell }

    private data class CollapsedEdge(val width: Float, val color: Int, val origin: BorderOrigin, val style: XhtmlBorderStyle) {
        val hidden get() = style == XhtmlBorderStyle.Hidden
        val halfWidth get() = if (hidden) 0f else width * 0.5f

        fun wins(other: CollapsedEdge) = when {
            hidden != other.hidden -> hidden
            width != other.width -> width > other.width
            style != other.style -> style > other.style
            else -> origin > other.origin
        }
    }

    private class BorderSegment(val rect: RectF, val edge: CollapsedEdge, val horizontal: Boolean)

    private inner class CollapsedGrid(private val rtl: Boolean) {
        // Each key addresses a unit segment along a grid line, independent of track widths.
        private val horizontal = LinkedHashMap<Long, CollapsedEdge>()
        private val vertical = LinkedHashMap<Long, CollapsedEdge>()
        private val suppressed = CollapsedEdge(0f, 0, BorderOrigin.SpanningCell, XhtmlBorderStyle.Hidden)

        private fun key(line: Int, segment: Int) = (line.toLong() shl 32) or segment.toLong()

        private fun offer(edges: MutableMap<Long, CollapsedEdge>, line: Int, start: Int, end: Int, edge: CollapsedEdge) {
            charge(end - start)
            for (segment in start until end) {
                val at = key(line, segment)
                val previous = edges[at]
                if (previous == null || edge.wins(previous)) edges[at] = edge
            }
        }

        private fun edge(style: SvgStyle, side: String, origin: BorderOrigin): CollapsedEdge? {
            val line = xhtmlBorderStyle(style["border-$side-style"]) ?: return null
            if (line == XhtmlBorderStyle.Hidden) return CollapsedEdge(0f, 0, origin, line)
            val width = borderWidth(style, side, style.fontSize(), line)
            if (width <= 0f) return null
            val color = svgColor(style["border-$side-color"], svgColor(style["color"], darkMode = style.darkMode) ?: Color.BLACK, style.darkMode) ?: Color.BLACK
            return CollapsedEdge(width, color, origin, line)
        }

        fun add(style: SvgStyle, origin: BorderOrigin, row: Int, column: Int, rows: Int, columns: Int) {
            edge(style, "top", origin)?.let { offer(horizontal, row, column, column + columns, it) }
            edge(style, "bottom", origin)?.let { offer(horizontal, row + rows, column, column + columns, it) }
            edge(style, if (rtl) "right" else "left", origin)?.let { offer(vertical, column, row, row + rows, it) }
            edge(style, if (rtl) "left" else "right", origin)?.let { offer(vertical, column + columns, row, row + rows, it) }
        }

        fun suppressInterior(cell: TableCell) {
            // Row and column borders cannot divide a cell spanning those tracks.
            for (line in cell.row + 1 until cell.row + cell.rowSpan) {
                offer(horizontal, line, cell.column, cell.column + cell.columnSpan, suppressed)
            }
            for (line in cell.column + 1 until cell.column + cell.columnSpan) {
                offer(vertical, line, cell.row, cell.row + cell.rowSpan, suppressed)
            }
        }

        fun insets(row: Int, column: Int, rows: Int, columns: Int): Edges {
            fun half(edges: Map<Long, CollapsedEdge>, line: Int, from: Int, to: Int): Float {
                charge(to - from)
                var width = 0f
                for (segment in from until to) width = maxOf(width, edges[key(line, segment)]?.halfWidth ?: 0f)
                return width
            }
            val inlineStart = half(vertical, column, row, row + rows)
            val inlineEnd = half(vertical, column + columns, row, row + rows)
            return Edges(half(horizontal, row, column, column + columns), if (rtl) inlineStart else inlineEnd,
                half(horizontal, row + rows, column, column + columns), if (rtl) inlineEnd else inlineStart)
        }

        private fun horizontalHalf(row: Int, column: Int): Float = maxOf(
            horizontal[key(row, column)]?.halfWidth ?: 0f,
            if (column == 0) 0f else horizontal[key(row, column - 1)]?.halfWidth ?: 0f,
        )

        private inline fun forEachRun(edges: Map<Long, CollapsedEdge>, draw: (Int, Int, Int, CollapsedEdge) -> Unit) {
            val entries = if (edges.values.any { it.style.patterned }) edges.entries.sortedBy { it.key } else edges.entries
            var runLine = 0
            var runStart = 0
            var runEnd = 0
            var runEdge: CollapsedEdge? = null
            for ((at, edge) in entries) {
                if (edge.hidden) continue
                val line = (at ushr 32).toInt()
                val segment = at.toInt()
                if (edge.style.patterned && edge == runEdge && line == runLine && segment == runEnd) {
                    runEnd++
                } else {
                    runEdge?.let { draw(runLine, runStart, runEnd, it) }
                    runLine = line
                    runStart = segment
                    runEnd = segment + 1
                    runEdge = edge
                }
            }
            runEdge?.let { draw(runLine, runStart, runEnd, it) }
        }

        fun draw(x: FloatArray, y: FloatArray) {
            val segments = ArrayList<BorderSegment>(horizontal.size + vertical.size)
            forEachRun(horizontal) { row, from, to, edge ->
                val a = x[from]
                val b = x[to]
                val half = edge.halfWidth
                segments.add(BorderSegment(RectF(minOf(a, b), y[row] - half, maxOf(a, b), y[row] + half), edge, horizontal = true))
            }
            forEachRun(vertical) { column, from, to, edge ->
                val half = edge.halfWidth
                val start = if (from == 0) horizontalHalf(from, column) else 0f
                val end = if (to == y.lastIndex) horizontalHalf(to, column) else 0f
                segments.add(BorderSegment(RectF(x[column] - half, y[from] - start, x[column] + half, y[to] + end), edge,
                    horizontal = false))
            }
            segments.sortWith(compareBy({ it.edge.width }, { it.edge.style }, { it.edge.origin }))
            if (segments.none { Color.alpha(it.edge.color) != 255 }) {
                for (segment in segments) paintSegment(segment)
                return
            }
            // Lay down the winning border colors first, then composite their alpha onto the table.
            val bounds = RectF()
            for (segment in segments) bounds.union(segment.rect)
            if (bounds.isEmpty) return
            val layer = opacityLayer(1f, bounds)
            val previous = paint.blendMode
            try {
                paint.blendMode = BlendMode.SRC
                for (segment in segments) paintSegment(segment)
            } finally {
                paint.blendMode = previous
                canvas.restoreToCount(layer)
            }
        }
    }

    private fun paintSegment(segment: BorderSegment) {
        val rect = segment.rect
        if (rect.isEmpty) return
        val color = segment.edge.color
        val style = segment.edge.style
        if (style.patterned) paintPatternBorder(rect.left, rect.top, rect.right, rect.bottom, segment.horizontal, style, color)
        else if (style.relief) {
            // In collapsed tables CSS draws inset like ridge and outset like groove,
            // after resolving conflicts using the original style.
            val darkFirst = style == XhtmlBorderStyle.Groove || style == XhtmlBorderStyle.Outset
            val path = Path().apply { addRect(rect.left, rect.top, rect.right, rect.bottom, Path.Direction.CW) }
            paintRelief(path, rect.left, rect.top, if (segment.horizontal) rect.left else rect.right,
                if (segment.horizontal) rect.bottom else rect.top, color, darkFirst)
        } else if (style != XhtmlBorderStyle.Double) paintRect(rect, color)
        else if (segment.horizontal) {
            val band = rect.height() / 3f
            paintRect(rect.left, rect.top, rect.right, rect.top + band, color)
            paintRect(rect.left, rect.bottom - band, rect.right, rect.bottom, color)
        } else {
            val band = rect.width() / 3f
            paintRect(rect.left, rect.top, rect.left + band, rect.bottom, color)
            paintRect(rect.right - band, rect.top, rect.right, rect.bottom, color)
        }
    }

    private fun reliefShade(color: Int, dark: Boolean): Int {
        fun shade(channel: Int): Int = (channel * 2 + if (dark) 1 else 256) / 3
        return Color.argb(Color.alpha(color), shade(Color.red(color)), shade(Color.green(color)), shade(Color.blue(color)))
    }

    private fun paintRelief(path: Path, x0: Float, y0: Float, x1: Float, y1: Float, color: Int, darkFirst: Boolean) {
        val first = reliefShade(color, darkFirst)
        val second = reliefShade(color, !darkFirst)
        paint.color = Color.BLACK
        // Hard stops keep the two shades in one draw, avoiding an alpha seam between them.
        paint.shader = LinearGradient(x0, y0, x1, y1, intArrayOf(first, first, second, second),
            floatArrayOf(0f, 0.5f, 0.5f, 1f), Shader.TileMode.CLAMP)
        try {
            canvas.drawPath(path, paint)
        } finally {
            paint.shader = null
        }
    }

    private fun paintPatternBorder(
        left: Float, top: Float, right: Float, bottom: Float, horizontal: Boolean, style: XhtmlBorderStyle, color: Int,
    ) {
        val width = if (horizontal) bottom - top else right - left
        val length = if (horizontal) right - left else bottom - top
        if (width <= 0f || length <= 0f) return
        val dots = style == XhtmlBorderStyle.Dotted
        val marks = if (dots) (length / width + 1f) / 2f else (length / width + 2f) / 5f
        val count = marks.toInt().coerceAtLeast(1)
        charge(count)
        val path = Path()
        if (dots) {
            val diameter = minOf(length, width)
            val step = if (count == 1) 0f else (length - diameter) / (count - 1)
            val base = if (count == 1) (length - diameter) / 2f else 0f
            val cross = (width - diameter) / 2f
            for (i in 0 until count) {
                val along = base + step * i
                val x = left + if (horizontal) along else cross
                val y = top + if (horizontal) cross else along
                path.addOval(x, y, x + diameter, y + diameter, Path.Direction.CW)
            }
        } else {
            val gap = 2f * width
            val dash = if (count == 1) length else (length - gap * (count - 1)) / count
            for (i in 0 until count) {
                val at = if (i == 0) 0f else i * (dash + gap)
                val end = if (i == count - 1) length else at + dash
                if (horizontal) path.addRect(left + at, top, left + end, bottom, Path.Direction.CW)
                else path.addRect(left, top + at, right, top + end, Path.Direction.CW)
            }
        }
        paint.color = color
        canvas.drawPath(path, paint)
    }

    private class TableCell(
        val node: SvgNode, val style: SvgStyle, val row: Int, val column: Int, val rowSpan: Int, val columnSpan: Int,
    ) {
        lateinit var box: Item.Box
    }

    private inner class Table(
        private val area: Area, private val positioning: Area, private val initialPositioning: Area,
        private val style: SvgStyle, private val autoWidth: Boolean, private val minWidth: Float, private val frame: Edges,
    ) {
        private val collapse = style["border-collapse"].equals("collapse", true)
        private val spacing = if (collapse) emptyList() else maskTokens(style["border-spacing"] ?: "0")
        private val columnGap = spacing(0)
        private val rowGap = spacing(1)
        private val fixed = !autoWidth && style["table-layout"].equals("fixed", true)
        private val rtl = style["direction"] == "rtl"
        private val groups = ArrayList<TableGroup>()
        private val captions = ArrayList<TablePart>()
        private val hints = ArrayList<TableColumn>()
        private val columnGroups = ArrayList<TableColumnGroup>()
        private var collapsed: CollapsedGrid? = null
        private val cells = ArrayList<TableCell>()

        private fun spacing(index: Int) = svgLength(spacing.getOrNull(index) ?: spacing.firstOrNull(), 0f,
            fontSize = style.fontSize(), viewport = viewport).coerceAtLeast(0f)

        private fun forEachPart(node: SvgNode, inherited: SvgStyle, add: (SvgNode, SvgStyle, String?) -> Unit) {
            for (child in node.children) {
                charge(1 + child.text.length / 16)
                if (!child.isXhtml) continue
                val resolved = styles.resolve(child, inherited)
                when (val display = resolved["display"]) {
                    "none" -> Unit
                    "contents" -> forEachPart(child, resolved, add)
                    else -> add(child, resolved, display)
                }
            }
        }

        private fun addColumns(node: SvgNode, style: SvgStyle, group: SvgStyle? = null, implicit: Boolean = false) {
            val count = node.span("span", 1, 1000)
            charge(count)
            val sized = if (style["width"] == "auto" && group != null) group else style
            val column = TableColumn(sized["width"], sized.fontSize(), style.takeUnless { implicit })
            repeat(count) { hints.add(column) }
        }

        private fun collectParts(node: SvgNode) {
            var direct: TableGroup? = null
            var header: TableGroup? = null
            var footer: TableGroup? = null
            forEachPart(node, style) { child, resolved, display ->
                when (display) {
                    "table-caption" -> captions.add(TablePart(child, resolved))
                    "table-column" -> addColumns(child, resolved)
                    "table-column-group" -> {
                        val before = hints.size
                        forEachPart(child, resolved) { column, columnStyle, role ->
                            if (role == "table-column") {
                                addColumns(column, columnStyle, resolved)
                            }
                        }
                        if (before == hints.size) addColumns(child, resolved, implicit = true)
                        if (collapse) columnGroups.add(TableColumnGroup(before, hints.size, resolved))
                    }
                    "table-row" -> {
                        val group = direct ?: TableGroup(null).also {
                            direct = it
                            groups.add(it)
                        }
                        group.rows.add(TablePart(child, resolved))
                    }
                    "table-header-group", "table-row-group", "table-footer-group" -> {
                        direct = null
                        val group = TableGroup(TablePart(child, resolved))
                        forEachPart(child, resolved) { row, rowStyle, role ->
                            if (role == "table-row") group.rows.add(TablePart(row, rowStyle))
                        }
                        when {
                            display == "table-header-group" && header == null -> header = group
                            display == "table-footer-group" && footer == null -> footer = group
                            else -> groups.add(group)
                        }
                    }
                    else -> Unit
                }
            }
            header?.let { groups.add(0, it) }
            footer?.let { groups.add(it) }
        }

        private fun placeCells(): Int {
            var columnCount = hints.size
            var occupiedUntil = IntArray(0)
            var rowIndex = 0
            for (group in groups) {
                for ((index, row) in group.rows.withIndex()) {
                    var column = 0
                    forEachPart(row.node, row.style) { node, style, role ->
                        if (role != "table-cell") return@forEachPart
                        val columns = node.span("colspan", 1, 1000)
                        val remaining = group.rows.size - index
                        val rows = node.span("rowspan", 0, remaining).let { if (it == 0) remaining else it }
                        // Find a contiguous range clear of spans started in earlier rows.
                        var candidateEnd = column
                        var free = 0
                        while (free < columns && candidateEnd < occupiedUntil.size) {
                            charge(1)
                            if (occupiedUntil[candidateEnd] > rowIndex) {
                                column = candidateEnd + 1
                                free = 0
                            } else free++
                            candidateEnd++
                        }
                        val end = column + columns
                        charge(columns)
                        columnCount = maxOf(columnCount, end)
                        if (rows > 1) {
                            if (end > occupiedUntil.size) occupiedUntil = occupiedUntil.copyOf(maxOf(end, occupiedUntil.size * 2))
                            occupiedUntil.fill(rowIndex + rows, column, end)
                        }
                        cells.add(TableCell(node, style, rowIndex, column, rows, columns))
                        column = end
                    }
                    rowIndex++
                }
            }
            return columnCount
        }

        private fun collapseGrid(rowCount: Int, columnCount: Int): CollapsedGrid = CollapsedGrid(rtl).apply {
            for (cell in cells) suppressInterior(cell)
            for (cell in cells) add(cell.style, BorderOrigin.Cell, cell.row, cell.column, cell.rowSpan, cell.columnSpan)
            var rowIndex = 0
            for (group in groups) {
                val span = group.rows.size
                if (span == 0) continue
                for (row in group.rows) add(row.style, BorderOrigin.Row, rowIndex++, 0, 1, columnCount)
                group.part?.let { add(it.style, BorderOrigin.RowGroup, rowIndex - span, 0, span, columnCount) }
            }
            for ((index, hint) in hints.withIndex()) {
                hint.style?.let { add(it, BorderOrigin.Column, 0, index, rowCount, 1) }
            }
            for (group in columnGroups) add(group.style, BorderOrigin.ColumnGroup, 0, group.start, rowCount, group.end - group.start)
            add(style, BorderOrigin.Table, 0, 0, rowCount, columnCount)
        }

        private fun cellBorders(cell: TableCell): Edges? = collapsed?.insets(cell.row, cell.column, cell.rowSpan, cell.columnSpan)

        private fun columnSizes(count: Int, width: Float): FloatArray {
            val minimum = FloatArray(count)
            val preferred = FloatArray(count)
            val specified = BooleanArray(count)
            for ((index, hint) in hints.withIndex()) {
                val value = svgLength(hint.width, width, Float.NaN, hint.font, viewport)
                if (value.isFinite()) {
                    minimum[index] = value.coerceAtLeast(0f)
                    preferred[index] = minimum[index]
                    specified[index] = true
                }
            }
            // Establish the single-column constraints before distributing spanning cells.
            for (spanning in listOf(false, true)) {
                for (cell in cells) {
                    if ((cell.columnSpan > 1) != spanning || fixed && cell.row != 0) continue
                    val first = cell.column
                    val end = first + cell.columnSpan
                    if (fixed && (first until end).all { specified[it] }) continue
                    val cellStyle = cell.style
                    val font = cellStyle.fontSize()
                    val declared = cellStyle.length("width", width, font)
                    val insets = (cellBorders(cell) ?: borders(cellStyle, font)).width + padding(cellStyle, width, font).width
                    val requested = maxOf(declared ?: 0f, cellStyle.length("min-width", width, font) ?: 0f)
                    val min = if (cellStyle["box-sizing"].equals("border-box", true)) maxOf(insets, requested) else requested + insets
                    val natural = if (!fixed && declared == null && cell.node.children.isNotEmpty()) intrinsicWidth(cell, width) else min
                    val innerGaps = columnGap * (cell.columnSpan - 1)
                    growTracks(minimum, first, end, min - innerGaps, specified)
                    for (column in first until end) preferred[column] = maxOf(preferred[column], minimum[column])
                    growTracks(preferred, first, end, natural - innerGaps, specified)
                    if (declared != null && !spanning) specified[first] = true
                }
            }
            if (width >= preferred.sum()) {
                if (count > 0 && !autoWidth) growTracks(preferred, 0, count, width, specified)
                return preferred
            }
            if (!fixed) {
                // Only measure min-content when the preferred tracks need to shrink.
                for (spanning in listOf(false, true)) for (cell in cells) {
                    if ((cell.columnSpan > 1) != spanning || cell.node.children.isEmpty() ||
                        cell.style.length("width", width, cell.style.fontSize()) != null
                    ) continue
                    val needed = intrinsicWidth(cell, 0f) - columnGap * (cell.columnSpan - 1)
                    growTracks(minimum, cell.column, cell.column + cell.columnSpan, needed, specified)
                }
                for (column in preferred.indices) preferred[column] = maxOf(preferred[column], minimum[column])
            }
            val base = minimum.sum()
            if (width <= base) return minimum
            val fraction = (width - base) / (preferred.sum() - base)
            for (column in preferred.indices) preferred[column] = minimum[column] + (preferred[column] - minimum[column]) * fraction
            return preferred
        }

        private fun intrinsicWidth(cell: TableCell, width: Float): Float {
            charge(1)
            return box(cell.node, cell.style, area.x, area.y, Area(area.x, area.y, width, area.height), zeroEdges,
                shrink = true, positioning = positioning, initialPositioning = initialPositioning,
                tableCell = true, intrinsicWidth = true, tableBorders = cellBorders(cell)).width
        }

        private fun growTracks(tracks: FloatArray, first: Int, end: Int, needed: Float, specified: BooleanArray? = null) {
            charge(end - first)
            var current = 0f
            var flexible = 0
            for (index in first until end) {
                current += tracks[index]
                if (specified?.get(index) != true) flexible++
            }
            if (needed <= current) return
            val count = if (flexible == 0) end - first else flexible
            val extra = (needed - current) / count
            for (index in first until end) if (flexible == 0 || specified?.get(index) != true) tracks[index] += extra
        }

        private fun trackOffsets(sizes: FloatArray, gap: Float): FloatArray {
            val offsets = FloatArray(sizes.size + 1)
            if (sizes.isNotEmpty()) offsets[0] = gap
            for (index in sizes.indices) offsets[index + 1] = offsets[index] + sizes[index] + gap
            return offsets
        }

        private fun spanSize(offsets: FloatArray, first: Int, span: Int, gap: Float) =
            (offsets[first + span] - offsets[first] - gap).coerceAtLeast(0f)

        private fun captionBox(part: TablePart, width: Float, top: Float, shrink: Boolean): Item.Box {
            val margins = margins(part.style, width)
            return box(part.node, part.style, 0f, top + margins.top, Area(0f, top, width, area.height), margins,
                shrink = shrink, positioning = positioning, initialPositioning = initialPositioning)
        }

        fun finish(node: SvgNode): FlowResult {
            collectParts(node)
            val rowCount = groups.sumOf { it.rows.size }
            val count = placeCells().coerceAtLeast(if (collapse) 1 else 0)
            val rows = FloatArray(rowCount.coerceAtLeast(if (collapse) 1 else 0))
            if (collapse) collapsed = collapseGrid(rows.size, count)
            val outer = collapsed?.insets(0, 0, rows.size, count) ?: zeroEdges
            val gaps = (if (count == 0) 0f else columnGap * (count + 1)) + outer.width
            var width = if (autoWidth) minWidth else area.width
            if (autoWidth) for (caption in captions) {
                val wrapperWidth = area.width + frame.width
                val captionWidth = captionBox(caption, wrapperWidth, 0f, shrink = true).width + margins(caption.style, wrapperWidth).width
                width = maxOf(width, minOf(captionWidth - frame.width, area.width))
            }
            val columns = columnSizes(count, (area.width - gaps).coerceAtLeast(0f))
            if (count > 0 && width > gaps) growTracks(columns, 0, count, width - gaps)
            val offsets = trackOffsets(columns, columnGap)
            val gridWidth = offsets.last()
            width = maxOf(width, gridWidth + outer.width)
            val gridX = area.x + outer.left
            val items = ArrayList<Item>()
            val wrapperWidth = width + frame.width
            val topHeight = addCaptions(items, wrapperWidth, 0f, bottom = false)
            val firstGridItem = items.size
            val gridY = topHeight + area.y + outer.top
            val gridHeight = area.height?.let { (it - outer.height).coerceAtLeast(0f) }
            val grid = Area(gridX, gridY, gridWidth, gridHeight)
            var rowIndex = 0
            for (group in groups) for (row in group.rows) {
                rows[rowIndex++] = row.style.length("height", gridHeight, row.style.fontSize())?.coerceAtLeast(0f) ?: 0f
            }
            for (cell in cells) {
                val cellWidth = spanSize(offsets, cell.column, cell.columnSpan, columnGap)
                val start = if (rtl) gridWidth - offsets[cell.column] - cellWidth else offsets[cell.column]
                cell.box = box(cell.node, cell.style, gridX + start, gridY, grid, zeroEdges, shrink = false,
                    positioning = positioning, initialPositioning = initialPositioning, assignedWidth = cellWidth,
                    tableCell = true, tableBorders = cellBorders(cell))
                if (cell.rowSpan == 1) rows[cell.row] = maxOf(rows[cell.row], cell.box.height)
            }
            for (cell in cells) if (cell.rowSpan > 1) {
                growTracks(rows, cell.row, cell.row + cell.rowSpan, cell.box.height - rowGap * (cell.rowSpan - 1))
            }
            if (gridHeight != null && rows.isNotEmpty()) growTracks(rows, 0, rows.size, gridHeight - rowGap * (rows.size + 1))
            val rowOffsets = trackOffsets(rows, rowGap)
            rowIndex = 0
            // Row and section backgrounds sit behind cells, including those spanning later rows.
            for (group in groups) {
                val span = group.rows.size
                if (span == 0) continue
                group.part?.let { part ->
                    addBackdrop(items, part, gridX, gridY + rowOffsets[rowIndex], gridWidth - 2 * columnGap,
                        spanSize(rowOffsets, rowIndex, span, rowGap))
                }
                for (row in group.rows) {
                    addBackdrop(items, row, gridX, gridY + rowOffsets[rowIndex], gridWidth - 2 * columnGap, rows[rowIndex])
                    rowIndex++
                }
            }
            for (cell in cells) {
                val box = cell.box
                box.offsetY += rowOffsets[cell.row]
                val height = spanSize(rowOffsets, cell.row, cell.rowSpan, rowGap)
                val extra = (height - box.height).coerceAtLeast(0f)
                box.height += extra
                box.contentOffsetY += extra * cellBlockAlignment(cell.style)
                items.add(box)
            }
            val height = outer.height + maxOf(gridHeight ?: 0f, rowOffsets.last())
            collapsed?.let { borders ->
                for (i in offsets.indices) offsets[i] = gridX + if (rtl) gridWidth - offsets[i] else offsets[i]
                for (i in rowOffsets.indices) rowOffsets[i] += gridY
                items.add(Item.TableBorders(borders, offsets, rowOffsets))
            }
            val lastGridItem = items.size
            val bottomHeight = addCaptions(items, wrapperWidth, topHeight + height + frame.height, bottom = true)
            val captionLayout = if (captions.isEmpty()) null else TableCaptions(topHeight, bottomHeight, firstGridItem, lastGridItem)
            return FlowResult(width, height, items, captionLayout)
        }

        private fun addCaptions(items: MutableList<Item>, width: Float, start: Float, bottom: Boolean): Float {
            var y = start
            for (caption in captions) {
                if (caption.style["caption-side"].equals("bottom", true) != bottom) continue
                val item = captionBox(caption, width, y, shrink = false)
                items.add(item)
                y += item.height + margins(caption.style, width).height
            }
            return y - start
        }

        private fun addBackdrop(items: MutableList<Item>, part: TablePart, x: Float, y: Float, width: Float, height: Float) {
            if (width <= 0f || height <= 0f) return
            if (part.style["background-color"] == "transparent" && part.style["background-image"] == "none") return
            items.add(Item.Box(part.node, part.style, x + columnGap, y, width, height, zeroEdges, zeroEdges,
                null, null, emptyList(), "static", false, false, null))
        }
    }

    private fun SvgNode.span(name: String, min: Int, max: Int): Int =
        this[name]?.toLongOrNull()?.takeIf { it >= min }?.coerceAtMost(max.toLong())?.toInt() ?: 1

    private val zeroEdges = Edges(0f, 0f, 0f, 0f)

    private fun cellBlockAlignment(style: SvgStyle): Float = when (style["vertical-align"]) {
        "bottom" -> 1f
        "top" -> 0f
        else -> if (style["alignment-baseline"] == "middle") 0.5f else 0f
    }

    private fun isCollapsibleSpace(char: Char) = char == ' ' || char == '\t' || char == '\r' || char == '\n'

    private val anonymousLayoutBox by lazy { SvgNode("span", emptyMap(), emptyList(), isXhtml = true) }

    private fun hasInlineBoxDecoration(style: SvgStyle, width: Float): Boolean {
        val currentColor = svgColor(style["color"], darkMode = style.darkMode) ?: Color.BLACK
        val bg = svgColor(style["background-color"], currentColor, style.darkMode)
        if (bg != null && Color.alpha(bg) > 0) return true
        if (style["background-image"]?.equals("none", ignoreCase = true) == false) return true
        val font = style.fontSize()
        val border = borders(style, font)
        if (border.width > 0f || border.height > 0f) return true
        val pad = padding(style, width, font)
        return pad.width > 0f || pad.height > 0f
    }

    private fun box(
        node: SvgNode, style: SvgStyle, flowX: Float, flowY: Float, area: Area, margins: Edges, shrink: Boolean,
        positioning: Area, initialPositioning: Area,
        assignedWidth: Float? = null, assignedHeight: Float? = null, flexItem: Boolean = false,
        anonymousText: List<Pair<SvgNode, SvgStyle>>? = null, tableCell: Boolean = false, intrinsicWidth: Boolean = false,
        tableBorders: Edges? = null, availableWidth: Float? = null, itemMarginsHandled: Boolean = false, floats: FloatContext? = null,
        inlineElement: Boolean = false,
    ): Item.Box {
        val font = style.fontSize()
        fun length(name: String, relative: Float?): Float? = style.length(name, relative, font)
        val display = style["display"]?.lowercase()
        val table = node.isXhtml && (display == "table" || display == "inline-table")
        val grid = node.isXhtml && (display == "grid" || display == "inline-grid")
        val collapse = table && style["border-collapse"].equals("collapse", true)
        val border = tableBorders ?: if (collapse) zeroEdges else borders(style, font)
        val padding = if (collapse) zeroEdges else padding(style, area.width, font)
        val horizontal = border.width + padding.width
        val vertical = border.height + padding.height
        val position = style.position()
        val absolute = position == "absolute" || position == "fixed"
        val left = length("left", area.width)
        val top = length("top", area.height)
        val right = length("right", area.width)
        val bottom = length("bottom", area.height)
        val borderBox = style["box-sizing"].equals("border-box", true)
        val declaredWidth = assignedWidth?.let { (it - horizontal).coerceAtLeast(0f) }
            ?: if (inlineElement) null else length("width", area.width)?.let { (it - if (borderBox) horizontal else 0f).coerceAtLeast(0f) }
            ?: if (absolute && left != null && right != null) (area.width - left - right - margins.width - horizontal).coerceAtLeast(0f) else null
        val declaredHeight = assignedHeight?.let { (it - vertical).coerceAtLeast(0f) }
            ?: if (inlineElement) null else length("height", area.height)?.let { (it - if (borderBox) vertical else 0f).coerceAtLeast(0f) }
            ?: if (absolute && top != null && bottom != null && area.height != null) {
                (area.height - top - bottom - margins.height - vertical).coerceAtLeast(0f)
            } else null
        val picture = if (!node.isXhtml || node.name == "img") image(node, style, declaredWidth, declaredHeight) else null
        val inset = if (absolute) (left ?: 0f) + (right ?: 0f) else 0f
        val available = ((availableWidth ?: area.width) - margins.width - horizontal - inset).coerceAtLeast(0f)
        val minWidth = if (inlineElement) 0f else ((length("min-width", area.width) ?: 0f) - if (borderBox) horizontal else 0f).coerceAtLeast(0f)
        val maxWidth = if (inlineElement) null else length("max-width", area.width)?.let { (it - if (borderBox) horizontal else 0f).coerceAtLeast(0f) }
        val minHeight = if (inlineElement) 0f else ((length("min-height", area.height) ?: 0f) - if (borderBox) vertical else 0f).coerceAtLeast(0f)
        val maxHeight = if (inlineElement) null else length("max-height", area.height)?.let { (it - if (borderBox) vertical else 0f).coerceAtLeast(0f) }
        fun widthOf(value: Float) = maxOf(minWidth, minOf(value, maxWidth ?: value))
        fun heightOf(value: Float) = maxOf(minHeight, minOf(value, maxHeight ?: value))
        val fixedWidth = declaredWidth ?: picture?.size?.width
        val fixedHeight = (declaredHeight ?: picture?.size?.height)?.let(::heightOf)
        val widthLimit = if (tableCell && assignedWidth != null) (assignedWidth - horizontal).coerceAtLeast(0f)
            else widthOf(fixedWidth ?: available)
        val autoLeft = !itemMarginsHandled && !flexItem && !tableCell && style["margin-left"].equals("auto", true)
        val autoRight = !itemMarginsHandled && !flexItem && !tableCell && style["margin-right"].equals("auto", true)
        val extra = (available - widthLimit).coerceAtLeast(0f)
        val marginLeft = margins.left + if (autoLeft && autoRight) extra * 0.5f else if (autoLeft) extra else 0f
        val x = when {
            absolute && left != null -> area.x + left + if (right != null) marginLeft else margins.left
            absolute && right != null -> area.x + area.width - right - widthLimit - horizontal - margins.right
            position == "relative" -> flowX + marginLeft + (left ?: -(right ?: 0f))
            else -> flowX + marginLeft
        }
        val autoTop = !itemMarginsHandled && !flexItem && !tableCell && style["margin-top"].equals("auto", true)
        val autoBottom = !itemMarginsHandled && !flexItem && !tableCell && style["margin-bottom"].equals("auto", true)
        val y = when {
            absolute && top != null && bottom != null && area.height != null && fixedHeight != null && (autoTop || autoBottom) -> {
                val extraY = (area.height - top - bottom - fixedHeight - vertical - margins.height).coerceAtLeast(0f)
                val topAuto = if (autoTop && autoBottom) extraY * 0.5f else if (autoTop) extraY else 0f
                area.y + top + margins.top + topAuto
            }
            absolute && top != null -> area.y + top + margins.top
            absolute && bottom != null && area.height != null && fixedHeight != null ->
                area.y + area.height - bottom - fixedHeight - vertical - margins.bottom
            position == "relative" -> flowY + (top ?: -(bottom ?: 0f))
            else -> flowY
        }
        val contentX = border.left + padding.left
        val contentY = border.top + padding.top
        val alt = if (node.isXhtml && node.name == "img") node["alt"] else null
        val children = if (picture == null && (table || grid || node.children.isNotEmpty() || !alt.isNullOrEmpty() || anonymousText != null)) {
            val content = Area(contentX, contentY, widthLimit, fixedHeight)
            val establishesContainingBlock = position != "static" || (node.isXhtml && style.hasXhtmlTransform())
            val childPositioning = if (establishesContainingBlock) {
                Area(border.left, border.top, widthLimit + padding.width, fixedHeight?.plus(padding.height))
            } else positioning.relativeTo(x, y)
            val initial = if (node.isXhtml && style.hasXhtmlTransform()) childPositioning else initialPositioning.relativeTo(x, y)
            if (table) {
                val frame = Edges(contentY, border.right + padding.right, border.bottom + padding.bottom, contentX)
                Table(content, childPositioning, initial, style, fixedWidth == null, minWidth, frame).finish(node)
            } else if (grid && alt == null && anonymousText == null) {
                Grid(content, childPositioning, initial, style, shrink && fixedWidth == null, minWidth, minHeight,
                    maxOf(minHeight, maxHeight ?: Float.POSITIVE_INFINITY), padding).finish(node)
            } else if (alt == null && anonymousText == null && (display == "flex" || display == "inline-flex")) {
                Flex(content, childPositioning, initial, style, shrink && fixedWidth == null, minWidth).finish(node)
            } else {
                val flow = Flow(content, childPositioning, initial, style, intrinsicWidth, floats?.relativeTo(x, y))
                when {
                    alt != null -> {
                        charge(1 + alt.length / 16)
                        flow.addText(SvgNode("#text", emptyMap(), emptyList(), alt), style)
                    }
                    anonymousText != null -> for ((text, inherited) in anonymousText) {
                        charge(1 + text.text.length / 16)
                        flow.addText(text, inherited)
                    }
                    else -> flow.addChildren(node, style)
                }
                flow.finish(shrinkText = (flexItem || itemMarginsHandled) && fixedWidth == null)
            }
        } else null
        val width = when {
            table && children != null -> children.width
            shrink && fixedWidth == null -> widthOf(children?.width ?: 0f)
            else -> widthLimit
        }
        val contentHeight = heightOf(children?.height ?: 0f)
        val captions = children?.captions
        val height = when {
            table -> maxOf(children?.height ?: 0f, contentHeight) + (captions?.top ?: 0f) + (captions?.bottom ?: 0f)
            tableCell -> maxOf(fixedHeight ?: 0f, contentHeight)
            else -> fixedHeight ?: contentHeight
        }
        val actualX = if (absolute && left == null && right != null) x + widthLimit - width else x
        val actualY = if (absolute && top == null && bottom != null && area.height != null && fixedHeight == null) {
            area.y + area.height - bottom - height - vertical - margins.bottom
        } else y
        require(actualX.isFinite() && actualY.isFinite() && (width + horizontal).isFinite() && (height + vertical).isFinite()) {
            "Invalid XHTML box"
        }
        val pictureRect = picture?.let { RectF(contentX, contentY, contentX + width, contentY + height) }
        val flexLimits = if (flexItem) FlexLimits(
            minWidth + horizontal, maxOf(minWidth, maxWidth ?: Float.POSITIVE_INFINITY) + horizontal,
            minHeight + vertical, maxOf(minHeight, maxHeight ?: Float.POSITIVE_INFINITY) + vertical,
        ) else null
        val result = Item.Box(node, style, actualX, actualY, width + horizontal, height + vertical, border, padding, picture, pictureRect,
            children?.items.orEmpty(), position, left != null || right != null, top != null || bottom != null && area.height != null,
            flexLimits, paintBorders = tableBorders == null, captions = captions, domOrder = ++nextDomOrder)
        if (tableCell) {
            result.contentOffsetY = (height - (children?.height ?: 0f)).coerceAtLeast(0f) * cellBlockAlignment(style)
        }
        if (table && !absolute && autoLeft) {
            val free = (available - width).coerceAtLeast(0f) - extra
            result.offsetX = if (autoRight) free * 0.5f else free
        }
        return result
    }

    private fun paint(
        item: Item, x: Float = 0f, y: Float = 0f,
        positionX: Float = 0f, positionY: Float = 0f,
        fixedPositionX: Float = 0f, fixedPositionY: Float = 0f,
    ) {
        val save = canvas.save()
        try {
            when (item) {
                is Item.Text -> {
                    canvas.translate(item.x, item.y)
                    drawText(item.runs)
                }
                is Item.Box -> paintBox(item, x, y, positionX, positionY, fixedPositionX, fixedPositionY)
                is Item.TableBorders -> item.grid.draw(item.x, item.y)
            }
        } finally {
            canvas.restoreToCount(save)
        }
    }

    private fun paintBox(
        box: Item.Box, x: Float, y: Float,
        positionX: Float, positionY: Float,
        fixedPositionX: Float, fixedPositionY: Float,
    ) {
        val style = box.style
        val alpha = svgLength(style["opacity"], 1f, 1f).coerceIn(0f, 1f)
        if (alpha == 0f) return
        // Flex placement moves the box, but explicit insets still use the original containing block.
        val shiftX = box.offsetX + if (!box.anchoredX) 0f else when (box.position) {
            "fixed" -> fixedPositionX - x
            "absolute" -> positionX - x
            else -> 0f
        }
        val shiftY = box.offsetY + if (!box.anchoredY) 0f else when (box.position) {
            "fixed" -> fixedPositionY - y
            "absolute" -> positionY - y
            else -> 0f
        }
        val childX = x + shiftX
        val childY = y + shiftY
        val hasTransform = box.node.isXhtml && style.hasXhtmlTransform()
        val childPositionX = if (box.position == "static" && !hasTransform) positionX else childX
        val childPositionY = if (box.position == "static" && !hasTransform) positionY else childY
        val childFixedX = if (hasTransform) childX else fixedPositionX
        val childFixedY = if (hasTransform) childY else fixedPositionY
        canvas.translate(box.x + shiftX, box.y + shiftY)
        val captions = box.captions
        val rect = RectF(0f, captions?.top ?: 0f, box.width, box.height - (captions?.bottom ?: 0f))
        if (hasTransform) {
            val transformStyle = SvgStyle(mapOf(
                "transform" to style["transform"],
                "translate" to style["translate"],
                "rotate" to style["rotate"],
                "scale" to style["scale"],
                "transform-origin" to (style["transform-origin"] ?: "50% 50%"),
                "transform-box" to (if (style.hasDeclared("transform-box")) style["transform-box"] else "border-box"),
            ), style)
            elementTransform(box.node, transformStyle, viewport) { rect }?.let(canvas::concat)
        }
        val clipped = box.node.isXhtml && style["overflow"] != "visible"
        val radii = if (box.node.isXhtml && !rect.isEmpty) resolveBorderRadii(style, rect) else null
        val shadows = if (box.node.isXhtml && !rect.isEmpty) style["box-shadow"]?.let(::xhtmlBoxShadows)?.takeIf { it.isNotEmpty() } else null
        val hasOutline = box.node.isXhtml && !rect.isEmpty && xhtmlBorderStyle(style["outline-style"])?.visible == true
        val layer = if (alpha < 1f && box.node.isXhtml) {
            opacityLayer(alpha, rect.takeIf { captions == null && shadows == null && !hasOutline && (clipped || box.children.isEmpty()) })
        } else null
        try {
            val visible = style["visibility"] != "hidden" && style["visibility"] != "collapse"
            if (!rect.isEmpty && visible && box.node.isXhtml) {
                if (shadows != null) paintBoxShadows(rect, radii, shadows, style, inset = false)
                fun boxRect(keyword: String): RectF = when (keyword.lowercase()) {
                    "content-box" -> RectF(box.border.left + box.padding.left, rect.top + box.border.top + box.padding.top,
                        box.width - box.border.right - box.padding.right, rect.bottom - box.border.bottom - box.padding.bottom)
                    "padding-box" -> RectF(box.border.left, rect.top + box.border.top, box.width - box.border.right, rect.bottom - box.border.bottom)
                    else -> rect
                }
                fun boxRadii(keyword: String): BorderRadii? = radii?.let {
                    when (keyword.lowercase()) {
                        "content-box" -> it.inset(box.border.left + box.padding.left, box.border.top + box.padding.top,
                            box.border.right + box.padding.right, box.border.bottom + box.padding.bottom)
                        "padding-box" -> it.inset(box.border.left, box.border.top, box.border.right, box.border.bottom)
                        else -> it
                    }
                }
                val css = style["background-image"] ?: "none"
                val images = if (css.equals("none", true)) emptyList() else maskList(css).orEmpty()
                val clips = maskList(style["background-clip"] ?: "border-box") ?: listOf("border-box")
                val colorClipKey = clips[(images.size - 1).coerceAtLeast(0) % clips.size]
                val colorClip = boxRect(colorClipKey)
                val colorRadii = boxRadii(colorClipKey)
                if (!colorClip.isEmpty) {
                    val bgColor = svgColor(style["background-color"], svgColor(style["color"], darkMode = style.darkMode) ?: Color.BLACK, style.darkMode)
                    if (bgColor != null && Color.alpha(bgColor) != 0) {
                        if (colorRadii == null) paintRect(colorClip, bgColor)
                        else {
                            paint.color = bgColor
                            canvas.drawPath(roundedRectPath(colorClip, colorRadii), paint)
                        }
                    }
                }
                if (images.isNotEmpty()) {
                    charge(1 + css.length / 16)
                    val origins = maskList(style["background-origin"] ?: "padding-box") ?: listOf("padding-box")
                    val positions = maskList(style["background-position"] ?: "0% 0%") ?: listOf("0% 0%")
                    val sizes = maskList(style["background-size"] ?: "auto") ?: listOf("auto")
                    val repeats = maskList(style["background-repeat"] ?: "repeat") ?: listOf("repeat")
                    for (index in images.indices.reversed()) {
                        val image = images[index]
                        if (image.equals("none", true)) continue
                        charge(1)
                        val clipKey = clips[index % clips.size]
                        val clip = boxRect(clipKey)
                        if (clip.isEmpty) continue
                        val clipRadii = boxRadii(clipKey)
                        val bgSave = if (clipRadii != null) canvas.save().also { canvas.clipPath(roundedRectPath(clip, clipRadii)) } else null
                        try {
                            background(clip, boxRect(origins[index % origins.size]), image, style, gradients.getOrPut(image) { maskGradient(image) },
                                positions[index % positions.size], sizes[index % sizes.size].lowercase(), repeats[index % repeats.size])
                        } finally {
                            if (bgSave != null) canvas.restoreToCount(bgSave)
                        }
                    }
                }
                if (shadows != null) {
                    val padRect = boxRect("padding-box")
                    if (!padRect.isEmpty) paintBoxShadows(padRect, boxRadii("padding-box"), shadows, style, inset = true)
                }
                if (box.paintBorders) paintBorder(box, rect.top, rect.bottom, radii)
                paintOutline(rect, radii, style)
            }
            fun paintRange(from: Int, until: Int) {
                for (index in from until until) {
                    paint(box.children[index], childX, childY + box.contentOffsetY, childPositionX, childPositionY, childFixedX, childFixedY)
                }
            }
            fun paintContent(from: Int, until: Int) {
                if (clipped) {
                    val padRect = RectF(box.border.left, rect.top + box.border.top, box.width - box.border.right, rect.bottom - box.border.bottom)
                    val innerRadii = radii?.inset(box.border.left, box.border.top, box.border.right, box.border.bottom)
                    if (innerRadii != null) canvas.clipPath(roundedRectPath(padRect, innerRadii))
                    else canvas.clipRect(padRect.left, padRect.top, padRect.right, padRect.bottom)
                }
                if (visible || !box.node.isXhtml) {
                    val pictureRect = box.pictureRect
                    if (pictureRect != null && !pictureRect.isEmpty) box.picture?.draw?.invoke(pictureRect)
                }
                if (box.contentOffsetY != 0f) canvas.translate(0f, box.contentOffsetY)
                paintRange(from, until)
            }
            if (captions == null) paintContent(0, box.children.size) else {
                paintRange(0, captions.gridStart)
                val save = canvas.save()
                try {
                    paintContent(captions.gridStart, captions.gridEnd)
                } finally {
                    canvas.restoreToCount(save)
                }
                paintRange(captions.gridEnd, box.children.size)
            }
        } finally {
            if (layer != null) canvas.restoreToCount(layer)
        }
    }

    private fun paintBorder(box: Item.Box, top: Float, end: Float, radii: BorderRadii?) {
        val edges = box.border
        if (edges.width == 0f && edges.height == 0f) return
        val width = box.width
        val right = width - edges.right
        val bottom = end - edges.bottom
        val innerTop = top + edges.top
        val currentColor = svgColor(box.style["color"], darkMode = box.style.darkMode) ?: Color.BLACK
        if (radii != null) {
            val outerRect = RectF(0f, top, width, end)
            val innerRect = RectF(edges.left, innerTop, right, bottom)
            val ring = roundedRectPath(outerRect, radii)
            if (!innerRect.isEmpty) {
                val inner = roundedRectPath(innerRect, radii.inset(edges.left, edges.top, edges.right, edges.bottom))
                ring.op(inner, Path.Op.DIFFERENCE)
            }
            val save = canvas.save()
            try {
                if (!canvas.clipPath(ring)) return
                paintBorderSides(box, top, end, edges, width, right, bottom, innerTop, currentColor)
            } finally {
                canvas.restoreToCount(save)
            }
            return
        }
        paintBorderSides(box, top, end, edges, width, right, bottom, innerTop, currentColor)
    }

    private fun paintBorderSides(
        box: Item.Box, top: Float, end: Float, edges: Edges, width: Float, right: Float, bottom: Float, innerTop: Float, currentColor: Int,
    ) {
        fun edge(side: String, x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
            val color = svgColor(box.style["border-$side-color"], currentColor, box.style.darkMode) ?: return
            if (Color.alpha(color) == 0) return
            paint.color = color
            val style = xhtmlBorderStyle(box.style["border-$side-style"])
            if (style?.patterned == true) {
                val clip = Path().apply {
                    moveTo(x0, y0)
                    lineTo(x1, y1)
                    lineTo(x2, y2)
                    lineTo(x3, y3)
                    close()
                }
                val save = canvas.save()
                try {
                    canvas.clipPath(clip)
                    val horizontal = side == "top" || side == "bottom"
                    paintPatternBorder(minOf(x0, x1, x2, x3), minOf(y0, y1, y2, y3), maxOf(x0, x1, x2, x3),
                        maxOf(y0, y1, y2, y3), horizontal, style, color)
                } finally {
                    canvas.restoreToCount(save)
                }
            } else if (style == XhtmlBorderStyle.Double) {
                val dx0 = (x3 - x0) / 3f
                val dy0 = (y3 - y0) / 3f
                val dx1 = (x2 - x1) / 3f
                val dy1 = (y2 - y1) / 3f
                canvas.drawPath(Path().apply {
                    moveTo(x0, y0)
                    lineTo(x1, y1)
                    lineTo(x1 + dx1, y1 + dy1)
                    lineTo(x0 + dx0, y0 + dy0)
                    close()
                    moveTo(x3 - dx0, y3 - dy0)
                    lineTo(x2 - dx1, y2 - dy1)
                    lineTo(x2, y2)
                    lineTo(x3, y3)
                    close()
                }, paint)
            } else {
                val path = Path().apply {
                    moveTo(x0, y0)
                    lineTo(x1, y1)
                    lineTo(x2, y2)
                    lineTo(x3, y3)
                    close()
                }
                if (style?.relief == true) {
                    val facingLight = side == "top" || side == "left"
                    val recessed = style == XhtmlBorderStyle.Inset || style == XhtmlBorderStyle.Groove
                    val darkOutside = facingLight == recessed
                    if (style == XhtmlBorderStyle.Groove || style == XhtmlBorderStyle.Ridge) {
                        val horizontal = side == "top" || side == "bottom"
                        paintRelief(path, x0, y0, if (horizontal) x0 else x3, if (horizontal) y3 else y0, color, darkOutside)
                        return
                    }
                    paint.color = reliefShade(color, darkOutside)
                }
                canvas.drawPath(path, paint)
            }
        }
        if (edges.top > 0f) edge("top", 0f, top, width, top, right, innerTop, edges.left, innerTop)
        if (edges.right > 0f) edge("right", width, top, width, end, right, bottom, right, innerTop)
        if (edges.bottom > 0f) edge("bottom", width, end, 0f, end, edges.left, bottom, right, bottom)
        if (edges.left > 0f) edge("left", 0f, end, 0f, top, edges.left, innerTop, edges.left, bottom)
    }

    private fun paintRect(rect: RectF, color: Int) = paintRect(rect.left, rect.top, rect.right, rect.bottom, color)

    private fun paintRect(left: Float, top: Float, right: Float, bottom: Float, color: Int) {
        paint.color = color
        canvas.drawPath(Path().apply { addRect(left, top, right, bottom, Path.Direction.CW) }, paint)
    }

    private fun margins(style: SvgStyle, width: Float): Edges {
        val font = style.fontSize()
        return Edges(
            style.length("margin-top", width, font) ?: 0f, style.length("margin-right", width, font) ?: 0f,
            style.length("margin-bottom", width, font) ?: 0f, style.length("margin-left", width, font) ?: 0f,
        )
    }

    private fun borders(style: SvgStyle, font: Float) = Edges(
        borderWidth(style, "top", font), borderWidth(style, "right", font),
        borderWidth(style, "bottom", font), borderWidth(style, "left", font),
    )

    private fun padding(style: SvgStyle, width: Float, font: Float) = Edges(
        (style.length("padding-top", width, font) ?: 0f).coerceAtLeast(0f),
        (style.length("padding-right", width, font) ?: 0f).coerceAtLeast(0f),
        (style.length("padding-bottom", width, font) ?: 0f).coerceAtLeast(0f),
        (style.length("padding-left", width, font) ?: 0f).coerceAtLeast(0f),
    )

    private fun borderWidth(style: SvgStyle, side: String, font: Float, line: XhtmlBorderStyle? = xhtmlBorderStyle(style["border-$side-style"])): Float {
        if (line?.visible != true) return 0f
        return when (style["border-$side-width"]?.lowercase()) {
            "thin" -> 1f
            "medium" -> 3f
            "thick" -> 5f
            else -> style.length("border-$side-width", 0f, font) ?: 0f
        }
    }

    private class BorderRadii(
        val tlx: Float, val tly: Float, val trx: Float, val tryy: Float,
        val brx: Float, val bry: Float, val blx: Float, val bly: Float,
    ) {
        val isZero get() = tlx <= 0f && tly <= 0f && trx <= 0f && tryy <= 0f && brx <= 0f && bry <= 0f && blx <= 0f && bly <= 0f

        fun inset(left: Float, top: Float, right: Float, bottom: Float): BorderRadii? = BorderRadii(
            (tlx - left).coerceAtLeast(0f), (tly - top).coerceAtLeast(0f),
            (trx - right).coerceAtLeast(0f), (tryy - top).coerceAtLeast(0f),
            (brx - right).coerceAtLeast(0f), (bry - bottom).coerceAtLeast(0f),
            (blx - left).coerceAtLeast(0f), (bly - bottom).coerceAtLeast(0f),
        ).takeUnless { it.isZero }

        fun expand(delta: Float): BorderRadii? = if (delta == 0f) this else BorderRadii(
            if (tlx > 0f) (tlx + delta).coerceAtLeast(0f) else 0f,
            if (tly > 0f) (tly + delta).coerceAtLeast(0f) else 0f,
            if (trx > 0f) (trx + delta).coerceAtLeast(0f) else 0f,
            if (tryy > 0f) (tryy + delta).coerceAtLeast(0f) else 0f,
            if (brx > 0f) (brx + delta).coerceAtLeast(0f) else 0f,
            if (bry > 0f) (bry + delta).coerceAtLeast(0f) else 0f,
            if (blx > 0f) (blx + delta).coerceAtLeast(0f) else 0f,
            if (bly > 0f) (bly + delta).coerceAtLeast(0f) else 0f,
        ).takeUnless { it.isZero }
    }

    private fun resolveBorderRadii(style: SvgStyle, rect: RectF): BorderRadii? {
        val font = style.fontSize()
        val w = rect.width()
        val h = rect.height()
        fun corner(property: String): Pair<Float, Float> {
            val raw = style[property] ?: return 0f to 0f
            if (raw == "0") return 0f to 0f
            val tokens = maskTokens(raw)
            val rx = svgLength(tokens.getOrNull(0), w, 0f, font, viewport).coerceAtLeast(0f)
            val ry = svgLength(tokens.getOrNull(1) ?: tokens.getOrNull(0), h, 0f, font, viewport).coerceAtLeast(0f)
            return rx to ry
        }
        val (tlx, tly) = corner("border-top-left-radius")
        val (trx, tryy) = corner("border-top-right-radius")
        val (brx, bry) = corner("border-bottom-right-radius")
        val (blx, bly) = corner("border-bottom-left-radius")
        if (tlx <= 0f && tly <= 0f && trx <= 0f && tryy <= 0f && brx <= 0f && bry <= 0f && blx <= 0f && bly <= 0f) return null
        // CSS Backgrounds 3 §5.5: scale down overlapping corner curves proportionally.
        var factor = 1f
        fun clampSum(sum: Float, extent: Float) {
            if (sum > extent && sum > 0f) factor = minOf(factor, extent / sum)
        }
        clampSum(tlx + trx, w)
        clampSum(blx + brx, w)
        clampSum(tly + bly, h)
        clampSum(tryy + bry, h)
        return BorderRadii(
            tlx * factor, tly * factor, trx * factor, tryy * factor,
            brx * factor, bry * factor, blx * factor, bly * factor,
        )
    }

    private fun roundedRectPath(rect: RectF, radii: BorderRadii?): Path {
        val path = Path()
        if (radii == null || radii.isZero || rect.isEmpty) {
            path.addRect(rect.left, rect.top, rect.right, rect.bottom, Path.Direction.CW)
            return path
        }
        val w = rect.width()
        val h = rect.height()
        var factor = 1f
        fun clampSum(sum: Float, side: Float) { if (sum > side && sum > 0f) factor = minOf(factor, side / sum) }
        clampSum(radii.tlx + radii.trx, w)
        clampSum(radii.blx + radii.brx, w)
        clampSum(radii.tly + radii.bly, h)
        clampSum(radii.tryy + radii.bry, h)
        val tlx = radii.tlx * factor
        val tly = radii.tly * factor
        val trx = radii.trx * factor
        val tryy = radii.tryy * factor
        val brx = radii.brx * factor
        val bry = radii.bry * factor
        val blx = radii.blx * factor
        val bly = radii.bly * factor
        val l = rect.left
        val t = rect.top
        val r = rect.right
        val b = rect.bottom
        val k = 0.55228475f // 4 * (sqrt(2) - 1) / 3
        path.moveTo(l + tlx, t)
        path.lineTo(r - trx, t)
        if (trx > 0f || tryy > 0f) {
            path.cubicTo(r - trx * (1f - k), t, r, t + tryy * (1f - k), r, t + tryy)
        }
        path.lineTo(r, b - bry)
        if (brx > 0f || bry > 0f) {
            path.cubicTo(r, b - bry * (1f - k), r - brx * (1f - k), b, r - brx, b)
        }
        path.lineTo(l + blx, b)
        if (blx > 0f || bly > 0f) {
            path.cubicTo(l + blx * (1f - k), b, l, b - bly * (1f - k), l, b - bly)
        }
        path.lineTo(l, t + tly)
        if (tlx > 0f || tly > 0f) {
            path.cubicTo(l, t + tly * (1f - k), l + tlx * (1f - k), t, l + tlx, t)
        }
        path.close()
        return path
    }

    private fun paintBoxShadows(rect: RectF, radii: BorderRadii?, shadows: List<XhtmlBoxShadow>, style: SvgStyle, inset: Boolean) {
        val font = style.fontSize()
        val currentColor = svgColor(style["color"], darkMode = style.darkMode) ?: Color.BLACK
        for (shadow in shadows.asReversed()) {
            if (shadow.inset != inset) continue
            val color = (shadow.color?.let { svgColor(it, currentColor, style.darkMode) } ?: currentColor)
            val baseAlpha = Color.alpha(color)
            if (baseAlpha == 0) continue
            val dx = svgLength(shadow.offsetX, 0f, 0f, font, viewport)
            val dy = svgLength(shadow.offsetY, 0f, 0f, font, viewport)
            val blur = shadow.blur?.let { svgLength(it, 0f, 0f, font, viewport).coerceAtLeast(0f) } ?: 0f
            val spread = shadow.spread?.let { svgLength(it, 0f, 0f, font, viewport) } ?: 0f
            val steps = if (blur <= 0f) 1 else kotlin.math.ceil(blur).toInt().coerceIn(3, 12)
            charge(steps)
            val save = canvas.save()
            try {
                if (inset) {
                    if (!canvas.clipPath(roundedRectPath(rect, radii))) continue
                    val outer = RectF(rect.left - blur - abs(spread) - abs(dx) - 4f, rect.top - blur - abs(spread) - abs(dy) - 4f,
                        rect.right + blur + abs(spread) + abs(dx) + 4f, rect.bottom + blur + abs(spread) + abs(dy) + 4f)
                    for (step in 0 until steps) {
                        val t = if (steps == 1) 0f else (step + 0.5f) / steps
                        val delta = spread + (t - 0.5f) * blur
                        val hole = RectF(rect.left + dx + delta, rect.top + dy + delta, rect.right + dx - delta, rect.bottom + dy - delta)
                        val shell = Path().apply { addRect(outer.left, outer.top, outer.right, outer.bottom, Path.Direction.CW) }
                        if (!hole.isEmpty) shell.op(roundedRectPath(hole, radii?.expand(-delta)), Path.Op.DIFFERENCE)
                        val stepAlpha = (baseAlpha / steps.toFloat()).toInt().coerceIn(1, 255)
                        paint.color = (color and 0x00ffffff) or (stepAlpha shl 24)
                        canvas.drawPath(shell, paint)
                    }
                } else {
                    val clipBox = roundedRectPath(rect, radii)
                    for (step in 0 until steps) {
                        val t = if (steps == 1) 0f else (step + 0.5f) / steps
                        val delta = spread + (t - 0.5f) * blur
                        val shadowRect = RectF(rect.left + dx - delta, rect.top + dy - delta, rect.right + dx + delta, rect.bottom + dy + delta)
                        if (shadowRect.isEmpty) continue
                        val shadowPath = roundedRectPath(shadowRect, radii?.expand(delta))
                        shadowPath.op(clipBox, Path.Op.DIFFERENCE)
                        val stepAlpha = (baseAlpha / steps.toFloat()).toInt().coerceIn(1, 255)
                        paint.color = (color and 0x00ffffff) or (stepAlpha shl 24)
                        canvas.drawPath(shadowPath, paint)
                    }
                }
            } finally {
                canvas.restoreToCount(save)
            }
        }
    }

    private fun paintOutline(rect: RectF, radii: BorderRadii?, style: SvgStyle) {
        val outlineStyle = xhtmlBorderStyle(style["outline-style"]) ?: return
        if (!outlineStyle.visible) return
        val font = style.fontSize()
        val width = when (style["outline-width"]?.lowercase()) {
            "thin" -> 1f
            "medium" -> 3f
            "thick" -> 5f
            else -> style.length("outline-width", 0f, font) ?: 0f
        }
        if (width <= 0f) return
        val currentColor = svgColor(style["color"], darkMode = style.darkMode) ?: Color.BLACK
        val rawColor = style["outline-color"]
        val color = if (rawColor.equals("invert", ignoreCase = true)) currentColor
        else svgColor(rawColor, currentColor, style.darkMode) ?: currentColor
        if (Color.alpha(color) == 0) return
        val offset = style.length("outline-offset", 0f, font) ?: 0f
        val inner = RectF(rect.left - offset, rect.top - offset, rect.right + offset, rect.bottom + offset)
        val outer = RectF(inner.left - width, inner.top - width, inner.right + width, inner.bottom + width)
        if (outer.isEmpty) return
        val ring = roundedRectPath(outer, radii?.expand(offset + width))
        if (!inner.isEmpty) ring.op(roundedRectPath(inner, radii?.expand(offset)), Path.Op.DIFFERENCE)
        paint.color = color
        canvas.drawPath(ring, paint)
    }

    private fun SvgStyle.hasXhtmlTransform(): Boolean =
        this["transform"]?.equals("none", true) == false ||
            this["translate"]?.equals("none", true) == false ||
            this["rotate"]?.equals("none", true) == false ||
            this["scale"]?.equals("none", true) == false

    private fun SvgStyle.position() = this["position"].orEmpty().lowercase()

    private fun SvgStyle.fontSize() = svgLength(this["font-size"], 16f, 16f)

    private fun SvgStyle.length(name: String, relative: Float?, font: Float): Float? =
        svgLength(this[name], relative ?: Float.NaN, Float.NaN, font, viewport).takeIf(Float::isFinite)

    private fun textStyle(source: SvgStyle, overrides: Map<String, String?>): SvgStyle {
        val values = mapOf(
            "fill" to "currentColor", "stroke" to "none", "fill-opacity" to "1", "paint-order" to "normal",
            "writing-mode" to "horizontal-tb",
            "text-decoration" to source["text-decoration"],
            "text-decoration-style" to source["text-decoration-style"],
            "text-decoration-color" to source["text-decoration-color"],
            "text-decoration-thickness" to source["text-decoration-thickness"],
            "text-underline-offset" to source["text-underline-offset"],
            "text-transform" to source["text-transform"],
            "unicode-bidi" to source["unicode-bidi"],
        ) + overrides
        return SvgStyle(values, source, source.language)
    }
}
