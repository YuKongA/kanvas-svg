package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.RectF
import kotlin.math.floor
import kotlin.math.roundToInt

private val maskModes = setOf("match-source", "alpha", "luminance")
private val maskOperations = setOf("add", "subtract", "intersect", "exclude")
private val maskBoxes = setOf("border-box", "padding-box", "content-box", "fill-box", "stroke-box", "view-box")
private val maskRepeats = setOf("repeat", "no-repeat", "space", "round")
private val maskSides = setOf("left", "right", "top", "bottom", "center")

internal fun compositeMask(operation: String, source: Int, destination: Int): Int {
    val product = source * destination
    val result = when (operation) {
        "subtract" -> source * 255 - product
        "intersect" -> product
        "exclude" -> (source + destination) * 255 - 2 * product
        else -> (source + destination) * 255 - product
    }
    return (result + 127) / 255
}

// Splitting at top-level commas keeps data URLs, colors and CSS math intact.
internal fun maskList(value: String): List<String>? {
    val cursor = CssCursor(value)
    val parts = ArrayList<String>()
    do {
        val part = cursor.until(",").trim()
        if (part.isEmpty() || parts.size >= 256) return null
        parts.add(part)
    } while (cursor.take() != null)
    return parts
}

internal fun maskTokens(value: String): List<String> {
    val cursor = CssCursor(value)
    val tokens = ArrayList<String>()
    while (!cursor.ended) {
        cursor.skipSpace()
        if (cursor.ended) break
        if (tokens.size == 16) return emptyList()
        if (cursor.peek() == '/') {
            cursor.take()
            tokens.add("/")
        } else {
            val token = cursor.until(" \t\r\n\u000c/")
            tokens.add(if (token.startsWith("url(", true)) token else token.lowercase())
        }
    }
    return tokens
}

private fun maskImage(value: String): Boolean = when {
    value.equals("none", true) -> true
    value.startsWith("url(", true) -> svgUrlHref(value) != null ||
        value.endsWith(')') && value.substring(4, value.lastIndex).trim() in emptyMaskUrls
    else -> maskGradient(value) != null
}

// An empty URL is a valid image declaration with a failed (transparent) resource.
private val emptyMaskUrls = setOf("", "''", "\"\"")

private fun maskDimension(value: String): Boolean = value == "auto" || validGeometryLength(value, nonNegative = true)

internal fun validSvgMaskValue(property: String, value: String): Boolean = maskList(value)?.all { part ->
    when (property) {
        "mask-image" -> maskImage(part)
        "mask-mode" -> part.lowercase() in maskModes
        "mask-composite" -> part.lowercase() in maskOperations
        "mask-origin" -> part.lowercase() in maskBoxes
        "mask-clip" -> part.equals("no-clip", true) || part.lowercase() in maskBoxes
        "mask-position" -> maskPosition(maskTokens(part)) != null
        "mask-size" -> part.equals("contain", true) || part.equals("cover", true) ||
            maskTokens(part).let { it.size in 1..2 && it.all(::maskDimension) }
        "mask-repeat" -> part.equals("repeat-x", true) || part.equals("repeat-y", true) ||
            maskTokens(part).let { it.size in 1..2 && it.all(maskRepeats::contains) }
        else -> false
    }
} == true

internal fun svgMaskShorthand(value: String): List<Map<String, String>>? = maskList(value)?.map { part ->
    val words = maskTokens(part)
    if (words.isEmpty()) return null
    val values = HashMap<String, String>()
    var previous: String? = null
    var index = 0
    while (index < words.size) {
        val start = index
        val word = words[index++]
        val property = when (word) {
            in maskModes -> "mask-mode"
            in maskOperations -> "mask-composite"
            "no-clip" -> "mask-clip"
            in maskBoxes -> if ("mask-origin" in values) "mask-clip" else "mask-origin"
            "repeat-x", "repeat-y" -> "mask-repeat"
            in maskRepeats -> {
                if (index < words.size && words[index] in maskRepeats) index++
                "mask-repeat"
            }
            "/" -> {
                if (previous != "mask-position") return null
                val size = words.getOrNull(index++) ?: return null
                if (size != "contain" && size != "cover") {
                    if (!maskDimension(size)) return null
                    if (index < words.size && maskDimension(words[index])) index++
                }
                "mask-size"
            }
            else -> if (maskImage(word)) "mask-image" else {
                while (index < words.size && (words[index] in maskSides || validGeometryLength(words[index], false))) index++
                if (maskPosition(words.subList(start, index)) == null) return null
                "mask-position"
            }
        }
        if (property in values) return null
        previous = property
        val first = if (word == "/") start + 1 else start
        values[property] = if (index == first + 1) words[first] else words.subList(first, index).joinToString(" ")
    }
    if ("mask-clip" !in values) values["mask-origin"]?.let { values["mask-clip"] = it }
    values
}

internal class MaskPosition(private val x: String, private val y: String, private val right: Boolean, private val bottom: Boolean) {
    fun left(space: Float, font: Float, viewport: SvgViewport): Float = offset(x, right, space, font, viewport)
    fun top(space: Float, font: Float, viewport: SvgViewport): Float = offset(y, bottom, space, font, viewport)

    private fun offset(value: String, end: Boolean, space: Float, font: Float, viewport: SvgViewport): Float {
        val length = svgLength(value, space, fontSize = font, viewport = viewport)
        return if (end) space - length else length
    }
}

internal fun maskPosition(words: List<String>, cssUnits: Boolean = false): MaskPosition? {
    if (words.size !in 1..4) return null
    fun horizontal(word: String) = word == "left" || word == "right"
    fun vertical(word: String) = word == "top" || word == "bottom"
    fun coordinate(word: String): String? = when (word) {
        "left", "top" -> "0%"
        "right", "bottom" -> "100%"
        "center" -> "50%"
        else -> word.takeIf { validGeometryLength(it, nonNegative = false, cssUnits = cssUnits) }
    }
    if (words.size <= 2) {
        val a = words[0]
        val b = words.getOrNull(1) ?: "center"
        val swap = vertical(a) || horizontal(b)
        if (swap && (a !in maskSides || b !in maskSides)) return null
        val x = if (swap) b else a
        val y = if (swap) a else b
        if (vertical(x) || horizontal(y)) return null
        return MaskPosition(coordinate(x) ?: return null, coordinate(y) ?: return null, false, false)
    }
    // Three/four component positions pair an edge with an optional inset.
    val split = if (words[1] in maskSides) 1 else 2
    val first = words[0]
    val second = words[split]
    if (first !in maskSides || second !in maskSides || words.size > split + 2) return null
    val swap = vertical(first) || horizontal(second)
    val x = if (swap) second else first
    val y = if (swap) first else second
    if (vertical(x) || horizontal(y)) return null
    val a = if (split == 2) words[1] else null
    val b = words.getOrNull(split + 1)
    fun inset(edge: String, value: String?): String? = when {
        value == null -> if (edge == "center") "50%" else "0%"
        edge == "center" -> null
        else -> value.takeIf { validGeometryLength(it, nonNegative = false, cssUnits = cssUnits) }
    }
    return MaskPosition(inset(x, if (swap) b else a) ?: return null, inset(y, if (swap) a else b) ?: return null,
        x == "right", y == "bottom")
}

internal class SvgMaskLayer(
    val image: String,
    val mode: String,
    val composite: String,
    val position: String,
    val size: String,
    val repeat: String,
    val origin: String,
    val clip: String,
)

internal fun svgMaskLayers(style: SvgStyle): List<SvgMaskLayer>? {
    val value = style["mask-image"] ?: return null
    if (value.equals("none", true)) return null
    val images = maskList(value) ?: return null
    // CSS Masking 1 §7.3: if every mask-image layer is none, no masking is applied.
    if (images.all { it.equals("none", true) }) return null
    fun values(name: String) = requireNotNull(maskList(requireNotNull(style[name]).lowercase()))
    val modes = values("mask-mode")
    val operations = values("mask-composite")
    val positions = values("mask-position")
    val sizes = values("mask-size")
    val repeats = values("mask-repeat")
    val origins = values("mask-origin")
    val clips = values("mask-clip")
    return images.mapIndexed { index, image ->
        fun List<String>.atLayer() = this[index % size]
        SvgMaskLayer(image, modes.atLayer(), operations.atLayer(), positions.atLayer(), sizes.atLayer(),
            repeats.atLayer(), origins.atLayer(), clips.atLayer())
    }
}

internal val maskBorderDefaults = mapOf(
    "mask-border-source" to "none", "mask-border-mode" to "alpha", "mask-border-slice" to "0",
    "mask-border-width" to "auto", "mask-border-outset" to "0", "mask-border-repeat" to "stretch",
)

private val borderMaskModes = setOf("alpha", "luminance")
private val borderMaskRepeats = setOf("stretch", "repeat", "round", "space")

private fun nonNegativeNumber(value: String): Boolean =
    if (value.endsWith(')')) cssNumberMath(value) != null else cssNumericValue(value)?.let { it >= 0.0 } == true

private fun borderSliceValue(value: String, extent: Double): Double? = when {
    value.endsWith(')') -> cssNumberMath(value) ?: cssDimensionMath(value) { number, unit ->
        if (unit == "%") number / 100 * extent else null
    }
    value.endsWith('%') -> cssNumericValue(value.dropLast(1))?.let { it / 100 * extent }
    else -> cssNumericValue(value)
}

private fun borderSliceOffset(value: String): Boolean =
    borderSliceValue(value, 100.0)?.let { value.endsWith(')') || it >= 0 } == true

private fun borderWidth(value: String): Boolean = value == "auto" || nonNegativeNumber(value) ||
    validGeometryLength(value, nonNegative = true, cssUnits = true)

private fun borderOutset(value: String): Boolean = nonNegativeNumber(value) ||
    '%' !in value && validGeometryLength(value, nonNegative = true, cssUnits = true)

private fun borderSlice(words: List<String>): Boolean {
    val size = words.size - if (words.lastOrNull() == "fill") 1 else 0
    return size in 1..4 && words.take(size).all(::borderSliceOffset)
}

internal fun validSvgMaskBorderValue(property: String, value: String): Boolean {
    val words = maskTokens(value)
    return when (property) {
        "mask-border-source" -> words.singleOrNull()?.let(::maskImage) == true
        "mask-border-mode" -> words.singleOrNull() in borderMaskModes
        "mask-border-slice" -> borderSlice(words)
        "mask-border-width" -> words.size in 1..4 && words.all(::borderWidth)
        "mask-border-outset" -> words.size in 1..4 && words.all(::borderOutset)
        "mask-border-repeat" -> words.size in 1..2 && words.all(borderMaskRepeats::contains)
        else -> false
    }
}

internal fun svgMaskBorderShorthand(value: String): Map<String, String>? {
    val words = maskTokens(value)
    if (words.isEmpty()) return null
    val components = HashMap<String, String>()
    var index = 0
    while (index < words.size) {
        val begin = index
        val word = words[index++]
        val property = when (word) {
            in borderMaskModes -> "mask-border-mode"
            in borderMaskRepeats -> {
                if (words.getOrNull(index) in borderMaskRepeats) index++
                "mask-border-repeat"
            }
            else -> when {
                maskImage(word) -> "mask-border-source"
                borderSliceOffset(word) -> {
                    while (words.getOrNull(index)?.let(::borderSliceOffset) == true) index++
                    if (words.getOrNull(index) == "fill") index++
                    val slice = words.subList(begin, index)
                    if (!borderSlice(slice) || components.put("mask-border-slice", slice.joinToString(" ")) != null) return null
                    if (words.getOrNull(index) != "/") continue
                    index++
                    val width = index
                    while (words.getOrNull(index)?.let(::borderWidth) == true) index++
                    if (index - width > 4) return null
                    if (index > width) components["mask-border-width"] = words.subList(width, index).joinToString(" ")
                    if (words.getOrNull(index) == "/") {
                        val outset = ++index
                        while (words.getOrNull(index)?.let(::borderOutset) == true) index++
                        if (index - outset !in 1..4) return null
                        components["mask-border-outset"] = words.subList(outset, index).joinToString(" ")
                    } else if (index == width) return null
                    continue
                }
                else -> return null
            }
        }
        if (components.put(property, words.subList(begin, index).joinToString(" ")) != null) return null
    }
    return components
}

internal fun svgMaskBorder(style: SvgStyle): SvgMaskBorder? {
    val source = style["mask-border-source"] ?: return null
    if (source.equals("none", true)) return null
    fun words(property: String) = maskTokens(requireNotNull(style[property]))
    return SvgMaskBorder(source, requireNotNull(style["mask-border-mode"]).lowercase(), words("mask-border-slice"),
        words("mask-border-width"), words("mask-border-outset"), words("mask-border-repeat"))
}

internal class MaskBorderPatch(val clip: RectF, val source: RectF?, val tile: MaskTile?)

internal class SvgMaskBorder(
    val source: String, val mode: String, private val slice: List<String>, private val width: List<String>,
    private val outset: List<String>, private val repeat: List<String>,
) {
    fun area(bounds: RectF, font: Float, viewport: SvgViewport): RectF {
        // SVG graphics elements lack CSS border widths. Numeric multipliers therefore resolve to zero.
        fun extent(side: Int): Float {
            val value = borderSide(outset, side)
            return if (nonNegativeNumber(value)) 0f else svgGeometrySize(value, 0f, 0f, font, viewport)
        }
        return RectF(bounds.left - extent(3), bounds.top - extent(0), bounds.right + extent(1), bounds.bottom + extent(2))
    }

    fun patches(
        area: RectF, imageWidth: Float, imageHeight: Float, naturalWidth: Boolean, naturalHeight: Boolean,
        font: Float, viewport: SvgViewport,
    ): List<MaskBorderPatch> {
        if (area.isEmpty || !area.width().isFinite() || !area.height().isFinite() ||
            imageWidth <= 0f || imageHeight <= 0f || !imageWidth.isFinite() || !imageHeight.isFinite()) return emptyList()
        val fill = slice.last() == "fill"
        val sliceValues = if (fill) slice.subList(0, slice.lastIndex) else slice
        val imageSides = FloatArray(4) { side ->
            val extent = if (side % 2 == 0) imageHeight else imageWidth
            val token = borderSide(sliceValues, side)
            val offset = borderSliceValue(token, extent.toDouble()) ?: 0.0
            offset.coerceIn(0.0, extent.toDouble()).toFloat()
        }
        val sides = DoubleArray(4) { side ->
            val vertical = side % 2 == 0
            val extent = if (vertical) area.height() else area.width()
            val value = borderSide(width, side)
            when {
                value == "auto" -> if (if (vertical) naturalHeight else naturalWidth) imageSides[side].toDouble() else 0.0
                nonNegativeNumber(value) -> 0.0
                else -> svgGeometrySize(value, extent, 0f, font, viewport).toDouble()
            }
        }
        val reduction = minOf(1.0, area.width() / (sides[1] + sides[3]), area.height() / (sides[0] + sides[2]))
        val left = (area.left + sides[3] * reduction).toFloat()
        val top = (area.top + sides[0] * reduction).toFloat()
        val x = floatArrayOf(area.left, left, maxOf(left, (area.right - sides[1] * reduction).toFloat()), area.right)
        val y = floatArrayOf(area.top, top, maxOf(top, (area.bottom - sides[2] * reduction).toFloat()), area.bottom)
        val sourceX = floatArrayOf(0f, imageSides[3], imageWidth - imageSides[1], imageWidth)
        val sourceY = floatArrayOf(0f, imageSides[0], imageHeight - imageSides[2], imageHeight)
        fun scale(side: Int): Float = (sides[side] * reduction / imageSides[side]).toFloat()
        fun centerScale(first: Int, second: Int): Float = scale(first).takeIf { it > 0f && it.isFinite() }
            ?: scale(second).takeIf { it > 0f && it.isFinite() } ?: 1f
        val horizontalRepeat = repeat[0]
        val verticalRepeat = repeat.getOrElse(1) { horizontalRepeat }
        val patches = ArrayList<MaskBorderPatch>(9)
        for (row in 0..2) for (column in 0..2) {
            val clip = RectF(x[column], y[row], x[column + 1], y[row + 1])
            if (clip.isEmpty) continue
            if (row == 1 && column == 1 && !fill) {
                // CSS Masking §8.3 treats the discarded center as opaque white.
                patches.add(MaskBorderPatch(clip, null, null))
                continue
            }
            val source = RectF(sourceX[column], sourceY[row], sourceX[column + 1], sourceY[row + 1])
            if (source.isEmpty) continue
            val width = if (column != 1 || horizontalRepeat == "stretch") clip.width() else source.width() * when (row) {
                0 -> scale(0)
                1 -> centerScale(0, 2)
                else -> scale(2)
            }
            val height = if (row != 1 || verticalRepeat == "stretch") clip.height() else source.height() * when (column) {
                0 -> scale(3)
                1 -> centerScale(3, 1)
                else -> scale(1)
            }
            val horizontal = borderTileAxis(if (column == 1) horizontalRepeat else "stretch", clip.width(), width) ?: continue
            val vertical = borderTileAxis(if (row == 1) verticalRepeat else "stretch", clip.height(), height) ?: continue
            val tileLeft = clip.left + horizontal.start
            val tileTop = clip.top + vertical.start
            val tile = RectF(tileLeft, tileTop, tileLeft + horizontal.size, tileTop + vertical.size)
            if (!tile.isEmpty && tile.width().isFinite() && tile.height().isFinite() &&
                (1f / tile.width()).isFinite() && (1f / tile.height()).isFinite()) {
                patches.add(MaskBorderPatch(clip, source, MaskTile(tile, horizontal.step, vertical.step)))
            }
        }
        return patches
    }
}

private fun borderSide(values: List<String>, side: Int): String =
    values.getOrElse(side) { values.getOrElse(side % 2) { values[0] } }

private class BorderTileAxis(val start: Float, val size: Float, val step: Float)

private fun borderTileAxis(repeat: String, extent: Float, size: Float): BorderTileAxis? {
    if (size <= 0f || !size.isFinite()) return null
    return when (repeat) {
        "stretch" -> BorderTileAxis(0f, extent, 0f)
        "repeat" -> BorderTileAxis((extent - size) * 0.5f, size, size)
        "round" -> {
            val length = (extent / maxOf(1.0, floor(extent.toDouble() / size + 0.5))).toFloat()
            BorderTileAxis(0f, length, length)
        }
        "space" -> {
            val count = floor(extent.toDouble() / size)
            if (count < 1) return null
            val gap = ((extent - count * size) / (count + 1)).toFloat()
            BorderTileAxis(gap, size, size + gap)
        }
        else -> null
    }
}

internal class MaskTile(val rect: RectF, val stepX: Float, val stepY: Float)

internal fun maskTile(
    positionValue: String, sizeValue: String, repeatValue: String,
    area: RectF, font: Float, viewport: SvgViewport, ratio: Float?,
    resolveSize: (Float?, Float?) -> SvgViewport,
): MaskTile? {
    if (area.isEmpty) return null
    val size = maskTokens(sizeValue)
    fun dimension(index: Int, extent: Float): Float? = size.getOrNull(index)?.takeUnless { it == "auto" }?.let {
        svgGeometrySize(it, extent, 0f, font, viewport)
    }
    val autoX = size[0] == "auto"
    val autoY = size.getOrNull(1) == "auto" || size.size == 1 && size[0] != "contain" && size[0] != "cover"
    val dimensions = when (sizeValue) {
        "contain", "cover" -> when {
            ratio == null -> SvgViewport(area.width(), area.height())
            (area.width() / area.height() > ratio) == (sizeValue == "cover") -> SvgViewport(area.width(), area.width() / ratio)
            else -> SvgViewport(area.height() * ratio, area.height())
        }
        else -> resolveSize(dimension(0, area.width()), dimension(1, area.height()))
    }
    var width = dimensions.width
    var height = dimensions.height
    if (width <= 0f || height <= 0f || !width.isFinite() || !height.isFinite()) return null
    val repeat = maskTokens(repeatValue)
    val repeatX = when (repeat[0]) {
        "repeat-x" -> "repeat"
        "repeat-y" -> "no-repeat"
        else -> repeat[0]
    }
    val repeatY = when (repeat[0]) {
        "repeat-y" -> "repeat"
        "repeat-x" -> "no-repeat"
        else -> repeat.getOrElse(1) { repeat[0] }
    }
    if (repeatX == "round") {
        width = area.width() / (area.width() / width).roundToInt().coerceAtLeast(1)
        if (repeatY != "round" && autoY && ratio != null) height = width / ratio
    }
    if (repeatY == "round") {
        height = area.height() / (area.height() / height).roundToInt().coerceAtLeast(1)
        if (repeatX != "round" && autoX && ratio != null) width = height * ratio
    }
    fun step(repeat: String, extent: Float, length: Float): Float = when (repeat) {
        "no-repeat" -> 0f
        "space" -> {
            val count = floor(extent / length)
            if (count < 2f) 0f else (extent - length) / (count - 1f)
        }
        else -> length
    }
    val position = maskPosition(maskTokens(positionValue)) ?: return null
    val stepX = step(repeatX, area.width(), width)
    val stepY = step(repeatY, area.height(), height)
    val x = if (repeatX == "space" && stepX > 0f) area.left else area.left + position.left(area.width() - width, font, viewport)
    val y = if (repeatY == "space" && stepY > 0f) area.top else area.top + position.top(area.height() - height, font, viewport)
    val rect = RectF(x, y, x + width, y + height)
    if (rect.isEmpty || !rect.width().isFinite() || !rect.height().isFinite() ||
        !(1f / rect.width()).isFinite() || !(1f / rect.height()).isFinite()) return null
    return MaskTile(rect, stepX, stepY)
}
