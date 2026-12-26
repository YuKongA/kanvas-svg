package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Bitmap
import io.github.yukonga.kanvassvg.graphics.BlendMode
import io.github.yukonga.kanvassvg.graphics.Rect
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// The optional image resolver returns an owned, already placed filter-surface bitmap.
internal fun svgFilter(
    node: SvgNode,
    source: Bitmap,
    unitX: Float,
    unitY: Float,
    styleOf: (SvgNode) -> SvgStyle,
    budget: SvgFilterBudget,
    primitiveOriginX: Float = 0f,
    primitiveOriginY: Float = 0f,
    relativeWidth: Float = if (unitX > 0f) source.width / unitX else 0f,
    relativeHeight: Float = if (unitY > 0f) source.height / unitY else 0f,
    surfaceScaleX: Float = unitX,
    surfaceScaleY: Float = unitY,
    primitiveZScale: Float = 1f,
    viewport: SvgViewport? = null,
    imageFor: ((SvgNode, Rect) -> Bitmap?)? = null,
    paintFor: ((stroke: Boolean) -> Bitmap?)? = null,
    backgroundFor: (() -> Bitmap?)? = null,
    colorFor: (SvgStyle, String) -> Int? = ::svgStyleColor,
    softwareFiltering: Boolean = false,
): Bitmap {
    if (!softwareFiltering) {
        val compiled = compilePlatformSvgFilter(
            filter = node,
            surfaceWidth = source.width,
            surfaceHeight = source.height,
            unitX = unitX.toDouble(),
            unitY = unitY.toDouble(),
            originX = primitiveOriginX.toDouble(),
            originY = primitiveOriginY.toDouble(),
            relativeWidth = relativeWidth,
            relativeHeight = relativeHeight,
            surfaceScaleX = surfaceScaleX.toDouble(),
            surfaceScaleY = surfaceScaleY.toDouble(),
            zScale = primitiveZScale.toDouble(),
            viewport = viewport,
            styleOf = styleOf,
            colorFor = colorFor,
        )
        if (compiled != null) {
            tryPlatformSvgFilter(compiled, source, budget)?.let { return it }
        }
    }
    return FilterGraph(
        source, unitX.toDouble(), unitY.toDouble(), budget,
        primitiveOriginX.toDouble(), primitiveOriginY.toDouble(), relativeWidth, relativeHeight,
        surfaceScaleX.toDouble(), surfaceScaleY.toDouble(), primitiveZScale.toDouble(), viewport,
        imageFor, paintFor, backgroundFor, colorFor,
    ).render(node, styleOf)
}

internal fun svgFilterFunctions(
    functions: List<CssFilter.Function>,
    source: Bitmap,
    unitX: Float,
    unitY: Float,
    budget: SvgFilterBudget,
    softwareFiltering: Boolean = false,
): Bitmap {
    if (!softwareFiltering) {
        tryPlatformCssFilter(functions, source, unitX, unitY, budget)?.let { return it }
    }
    return FilterGraph(source, unitX.toDouble(), unitY.toDouble(), budget).render(functions)
}

internal const val MAX_FILTER_STEPS = 128
private const val MAX_MERGE_INPUTS = 128
internal const val MAX_FILTER_PIXELS = 4_194_304L
internal const val MAX_PLATFORM_BLUR_SIGMA = 256f
private const val MAX_FILTER_SAMPLES = 16_777_216L
private const val MAX_FILTER_WORK = 256_000_000L
private const val CHANNEL_MAX = 65535
private const val RED = 32
private const val GREEN = 16
private const val BLUE = 0
private const val ALPHA = 48
private const val GRAPHIC = 0
private const val SOURCE_ALPHA = 1
private const val BACKGROUND_IMAGE = 2
private const val BACKGROUND_ALPHA = 3
private const val FILL_PAINT = 4
private const val STROKE_PAINT = 5
private const val FIRST_PRIMITIVE = 6

internal class SvgFilterBudget(amount: Long = MAX_FILTER_WORK) {
    private var remaining = amount

    init {
        require(amount >= 0) { "Negative SVG filter work budget" }
    }

    fun check(amount: Long) {
        require(amount >= 0 && amount <= remaining) { "SVG filter work limit exceeded" }
    }

    fun charge(amount: Long) {
        check(amount)
        remaining -= amount
    }
}

private class FilterGraph(
    private val source: Bitmap,
    private val unitX: Double,
    private val unitY: Double,
    private val budget: SvgFilterBudget,
    private val originX: Double = 0.0,
    private val originY: Double = 0.0,
    private val relativeWidth: Float = 0f,
    private val relativeHeight: Float = 0f,
    private val surfaceScaleX: Double = unitX,
    private val surfaceScaleY: Double = unitY,
    private val zScale: Double = 1.0,
    private val viewport: SvgViewport? = null,
    private val imageFor: ((SvgNode, Rect) -> Bitmap?)? = null,
    private val paintFor: ((stroke: Boolean) -> Bitmap?)? = null,
    private val backgroundFor: (() -> Bitmap?)? = null,
    private val colorFor: (SvgStyle, String) -> Int? = ::svgStyleColor,
) {
    private val surface = FilterRect(0, 0, source.width, source.height)
    private var samples = MAX_FILTER_SAMPLES
    private var sourceGraphic: FilterPlane? = null

    private fun checkSurface() {
        require(surface.width.toLong() * surface.height <= MAX_FILTER_PIXELS) { "SVG filter surface is too large" }
        require(unitX.isFinite() && unitY.isFinite() && unitX >= 0 && unitY >= 0)
        require(originX.isFinite() && originY.isFinite())
    }

    // Filter functions always operate in sRGB, regardless of color-interpolation-filters.
    fun render(functions: List<CssFilter.Function>): Bitmap {
        checkSurface()
        var image = FilterPlane(surface, sourceGraphic = true, srgb = true)
        var index = 0
        while (index < functions.size) {
            image = when (val function = functions[index++]) {
                is CssFilter.Blur -> blur(image, true, surface, function.sigma * unitX, function.sigma * unitY, Edge.NONE)
                is CssFilter.Shadow -> dropShadow(
                    image, surface, true, fromArgb(function.color), function.dx * unitX, function.dy * unitY, clipBlur = false,
                ) { input, region ->
                    blur(input, true, region, function.sigma * unitX, function.sigma * unitY, Edge.NONE)
                }
                is CssFilter.Adjustment -> {
                    // Keep intermediate clamping, but avoid another full image for each adjacent matrix.
                    val matrices = arrayListOf(adjustmentMatrix(function))
                    while (index < functions.size) {
                        val next = functions[index] as? CssFilter.Adjustment ?: break
                        matrices.add(adjustmentMatrix(next))
                        index++
                    }
                    val input = materialize(image)
                    raster(surface, srgb = true, workPerPixel = matrices.size) { x, y ->
                        var pixel = input.pixel(x, y)
                        for (i in matrices.indices) pixel = applyMatrix(matrices[i], pixel)
                        pixel
                    }
                }
            }
        }
        return bitmap(image)
    }

    fun render(filter: SvgNode, styleOf: (SvgNode) -> SvgStyle): Bitmap {
        val steps = compile(filter)
        if (steps.isEmpty()) return source.createCompatibleBitmap()
        checkSurface()

        // Resolve names once, then walk backward to avoid computing unused branches.
        val uses = IntArray(steps.size + FIRST_PRIMITIVE)
        uses[uses.lastIndex] = 1
        for (i in steps.indices.reversed()) {
            if (uses[i + FIRST_PRIMITIVE] != 0) {
                for (input in steps[i].inputs) uses[input]++
            }
        }
        val results = arrayOfNulls<FilterPlane>(uses.size)
        results[GRAPHIC] = FilterPlane(surface, sourceGraphic = true, srgb = true)
        if (uses[BACKGROUND_IMAGE] > 0) {
            val background = readOwnedInput(backgroundFor?.invoke())
            results[BACKGROUND_IMAGE] = background
            if (uses[BACKGROUND_ALPHA] > 0) {
                results[BACKGROUND_ALPHA] = if (background.isTransparent) background else raster(surface, srgb = false) { x, y ->
                    background.pixel(x, y) and (0xffffL shl ALPHA)
                }
            }
        }
        for ((index, step) in steps.withIndex()) {
            val result = index + FIRST_PRIMITIVE
            if (uses[result] == 0) continue
            val inputs = step.inputs.map { input ->
                results[input] ?: when (input) {
                    SOURCE_ALPHA -> readBitmap(source, surface, alphaOnly = true).also { results[input] = it }
                    BACKGROUND_ALPHA -> readOwnedInput(backgroundFor?.invoke(), alphaOnly = true).also { results[input] = it }
                    FILL_PAINT, STROKE_PAINT ->
                        readOwnedInput(paintFor?.invoke(input == STROKE_PAINT)).also { results[input] = it }
                    else -> error("Unresolved SVG filter input")
                }
            }
            results[result] = apply(step.node, inputs, styleOf(step.node))
            for (input in step.inputs) {
                if (--uses[input] == 0) results[input] = null
            }
        }
        return bitmap(checkNotNull(results.last()))
    }

    private fun readOwnedInput(bitmap: Bitmap?, alphaOnly: Boolean = false): FilterPlane {
        if (bitmap == null) return FilterPlane(surface)
        try {
            return readBitmap(bitmap, surface, alphaOnly)
        } finally {
            bitmap.recycle()
        }
    }

    private fun compile(filter: SvgNode): List<FilterStep> {
        val steps = ArrayList<FilterStep>()
        val names = HashMap<String, Int>()
        for (node in filter.children) {
            val arity = filterPrimitiveArity(node.name) ?: continue
            require(steps.size < MAX_FILTER_STEPS) { "Too many SVG filter primitives" }
            val index = steps.size + FIRST_PRIMITIVE
            val implicitInput = if (index == FIRST_PRIMITIVE) GRAPHIC else index - 1
            fun input(value: String?): Int = when (val name = value?.trim()) {
                null, "" -> implicitInput
                "SourceGraphic" -> GRAPHIC
                "SourceAlpha" -> SOURCE_ALPHA
                "BackgroundImage" -> BACKGROUND_IMAGE
                "BackgroundAlpha" -> BACKGROUND_ALPHA
                "FillPaint" -> FILL_PAINT
                "StrokePaint" -> STROKE_PAINT
                else -> names[name] ?: implicitInput
            }
            val inputs = if (arity < 0) {
                val layers = node.children.filter { it.name == "feMergeNode" }
                require(layers.size <= MAX_MERGE_INPUTS) { "Too many SVG filter merge inputs" }
                IntArray(layers.size) { input(layers[it]["in"]) }
            } else {
                IntArray(arity) { input(node[if (it == 0) "in" else "in2"]) }
            }
            steps.add(FilterStep(node, inputs))
            node["result"]?.trim()?.takeIf(String::isNotEmpty)?.let { names[it] = index }
        }
        return steps
    }

    private fun apply(node: SvgNode, inputs: List<FilterPlane>, style: SvgStyle): FilterPlane {
        val base = if (inputs.isEmpty() || node.name == "feTile") surface else {
            inputs.fold(FilterRect.EMPTY) { union, input -> union.union(input.extent) }
        }
        val region = region(node, base, style)
        if (region.isEmpty) return FilterPlane(region)
        val srgb = style["color-interpolation-filters"].equals("sRGB", ignoreCase = true)
        fun first() = inputs[0].inRegion(region)
        fun second() = inputs[1].inRegion(region)
        return when (node.name) {
            "feFlood" -> FilterPlane(region, solid = flood(style, srgb), srgb = srgb)
            "feImage" -> image(node, region)
            "feTurbulence" -> turbulence(node, region, srgb)
            "feGaussianBlur" -> blur(node, inputs[0], srgb, region)
            "feOffset" -> offset(inputs[0], region, number(node, "dx") * unitX, number(node, "dy") * unitY)
            "feDropShadow" -> dropShadow(node, inputs[0], region, style, srgb)
            "feMerge" -> merge(inputs, region, srgb)
            "feColorMatrix" -> colorMatrix(node, first(), srgb)
            "feComponentTransfer" -> componentTransfer(node, first(), srgb)
            "feBlend" -> blend(node, first(), second(), srgb)
            "feComposite" -> composite(node, first(), second(), srgb)
            "feMorphology" -> morphology(node, inputs[0], region, srgb)
            "feDisplacementMap" -> displacement(node, inputs[0], inputs[1], region, srgb)
            "feTile" -> tile(inputs[0], region)
            "feConvolveMatrix" -> convolve(node, inputs[0], region, srgb)
            "feDiffuseLighting", "feSpecularLighting" -> lighting(node, inputs[0], region, style, srgb)
            else -> error("Unrecognized SVG filter primitive")
        }
    }

    private fun region(node: SvgNode, base: FilterRect, style: SvgStyle): FilterRect {
        val x = node["x"]
        val y = node["y"]
        val width = node["width"]
        val height = node["height"]
        if (x == null && y == null && width == null && height == null) return base
        val fontSize = svgLength(style["font-size"], 16f, 16f)
        val left = if (x == null) base.left.toDouble() else originX + svgLength(x, relativeWidth, fontSize = fontSize, viewport = viewport) * unitX
        val top = if (y == null) base.top.toDouble() else originY + svgLength(y, relativeHeight, fontSize = fontSize, viewport = viewport) * unitY
        val w = if (width == null) base.width.toDouble() else svgLength(width, relativeWidth, fontSize = fontSize, viewport = viewport) * unitX
        val h = if (height == null) base.height.toDouble() else svgLength(height, relativeHeight, fontSize = fontSize, viewport = viewport) * unitY
        if (w <= 0.0 || h <= 0.0) return FilterRect.EMPTY
        return FilterRect(
            floor(left).toInt().coerceIn(0, surface.right),
            floor(top).toInt().coerceIn(0, surface.bottom),
            ceil(left + w).toInt().coerceIn(0, surface.right),
            ceil(top + h).toInt().coerceIn(0, surface.bottom),
        )
    }

    private fun allocate(count: Int): LongArray {
        samples -= count
        require(samples >= 0) { "SVG filter sample limit exceeded" }
        return LongArray(count)
    }

    private inline fun raster(
        region: FilterRect,
        srgb: Boolean,
        workPerPixel: Int = 1,
        pixel: (Int, Int) -> Long,
    ): FilterPlane {
        budget.charge(region.area.toLong() * workPerPixel)
        val data = allocate(region.area)
        var index = 0
        for (y in region.top until region.bottom) {
            for (x in region.left until region.right) data[index++] = pixel(x, y)
        }
        return FilterPlane(region, data = data, srgb = srgb)
    }

    private fun readBitmap(bitmap: Bitmap, region: FilterRect, alphaOnly: Boolean = false): FilterPlane {
        val srgb = !alphaOnly
        budget.charge(region.area.toLong())
        val data = allocate(region.area)
        if (region.isEmpty) return FilterPlane(region, data = data, srgb = srgb)
        val width = region.width
        val stripHeight = minOf(64, region.height)
        val strip = IntArray(width * stripHeight)
        var index = 0
        var y = region.top
        while (y < region.bottom) {
            val rows = minOf(stripHeight, region.bottom - y)
            bitmap.getPixels(strip, 0, width, region.left, y, width, rows)
            val count = width * rows
            if (alphaOnly) {
                for (i in 0 until count) data[index++] = (strip[i] ushr 24).toLong() * 257 shl ALPHA
            } else {
                for (i in 0 until count) data[index++] = fromArgb(strip[i])
            }
            y += rows
        }
        return FilterPlane(region, data = data, srgb = srgb)
    }

    private fun materialize(input: FilterPlane): FilterPlane {
        if (!input.sourceGraphic) return input
        val graphic = sourceGraphic ?: readBitmap(source, surface).also { sourceGraphic = it }
        return graphic.inRegion(input.visible).inRegion(input.extent)
    }

    private fun bitmap(image: FilterPlane): Bitmap {
        if (image.sourceGraphic && image.visible == surface) return source
        val input = if (image.isTransparent) image else materialize(image)
        val region = input.visible
        if (!input.isTransparent) budget.charge(region.area.toLong())
        val result = source.createCompatibleBitmap()
        if (input.isTransparent) return result
        var complete = false
        try {
            val width = region.width
            val stripHeight = minOf(64, region.height)
            val strip = IntArray(width * stripHeight)
            if (input.data == null) strip.fill(toArgb(input.solid, input.srgb))
            var y = region.top
            while (y < region.bottom) {
                val rows = minOf(stripHeight, region.bottom - y)
                if (input.data != null) {
                    var i = 0
                    for (row in 0 until rows) {
                        val py = y + row
                        for (col in 0 until width) strip[i++] = toArgb(input.pixel(region.left + col, py), input.srgb)
                    }
                }
                result.setPixels(strip, 0, width, region.left, y, width, rows)
                y += rows
            }
            complete = true
        } finally {
            if (!complete) result.recycle()
        }
        return result
    }

    private fun image(node: SvgNode, region: FilterRect): FilterPlane {
        val bitmap = imageFor?.invoke(node, Rect(region.left, region.top, region.right, region.bottom))
            ?: return FilterPlane(region)
        try {
            require(bitmap.width == surface.width && bitmap.height == surface.height)
            if (bitmap === source) return FilterPlane(region, sourceGraphic = true, srgb = true)
            return readBitmap(bitmap, region)
        } finally {
            if (bitmap !== source) bitmap.recycle()
        }
    }

    private fun flood(style: SvgStyle, srgb: Boolean): Long {
        val color = colorFor(style, "flood-color") ?: 0xff000000.toInt()
        val opacity = svgLength(style["flood-opacity"], 1f, 1f).toDouble().coerceIn(0.0, 1.0)
        return scalePixel(convertColor(fromArgb(color), fromSrgb = true, toSrgb = srgb), opacity)
    }

    private fun offset(input: FilterPlane, region: FilterRect, dx: Double, dy: Double): FilterPlane {
        if (dx == 0.0 && dy == 0.0) return input.inRegion(region)
        val visible = input.visible
        if (input.isTransparent || visible.right + dx <= region.left || visible.left + dx >= region.right ||
            visible.bottom + dy <= region.top || visible.top + dy >= region.bottom
        ) {
            return FilterPlane(region, srgb = input.srgb)
        }
        val source = materialize(input)
        // Overlap bounds the offsets by the surface dimensions before narrowing to Int.
        val ix = dx.toInt()
        val iy = dy.toInt()
        if (dx == ix.toDouble() && dy == iy.toDouble()) {
            return raster(region, source.srgb) { x, y -> source.pixel(x - ix, y - iy) }
        }
        return raster(region, source.srgb, workPerPixel = 4) { x, y -> source.sample(x - dx, y - dy) }
    }

    private fun blur(node: SvgNode, input: FilterPlane, srgb: Boolean, region: FilterRect): FilterPlane {
        val (x, y) = pair(node, "stdDeviation", if (node.name == "feDropShadow") 2.0 else 0.0)
        if (x < 0 || y < 0) return input.inRegion(region)
        val sx = x * unitX
        val sy = y * unitY
        if (input.isTransparent || sx == 0.0 && sy == 0.0) return input.inRegion(region)
        return blur(input, srgb, region, sx, sy, edgeMode(node, Edge.NONE))
    }

    private fun blur(
        input: FilterPlane, srgb: Boolean, region: FilterRect, sx: Double, sy: Double, edge: Edge,
    ): FilterPlane {
        if (sx == 0.0 && sy == 0.0) return input.inRegion(region)
        var current = materialize(input)
        if (sx > 0) {
            val horizontalRegion = if (sy > 0) {
                FilterRect(region.left, input.extent.top, region.right, input.extent.bottom)
            } else region
            current = blurAxis(current, horizontalRegion, sx, srgb, horizontal = true, edge)
        }
        if (sy > 0) current = blurAxis(current, region, sy, srgb, horizontal = false, edge)
        return current
    }

    private fun blurAxis(input: FilterPlane, region: FilterRect, sigma: Double, srgb: Boolean, horizontal: Boolean, edge: Edge): FilterPlane {
        val length = if (horizontal) region.width else region.height
        val lines = if (horizontal) region.height else region.width
        val stride = if (horizontal) 1 else region.width
        fun extend(value: Int, start: Int, end: Int): Int = when (edge) {
            Edge.NONE -> value
            Edge.DUPLICATE -> value.coerceIn(start, end - 1)
            Edge.WRAP -> start + (value - start).mod(end - start)
        }
        fun sample(position: Int, line: Int): Long {
            val x = region.left + if (horizontal) position else line
            val y = region.top + if (horizontal) line else position
            return input.pixel(extend(x, input.extent.left, input.extent.right), extend(y, input.extent.top, input.extent.bottom), srgb)
        }
        val data = allocate(region.area)
        if (sigma < 2.0) {
            val radius = ceil(3.0 * sigma).toInt()
            val kernel = DoubleArray(radius * 2 + 1) {
                val distance = (it - radius) / sigma
                exp(-0.5 * distance * distance)
            }
            val sum = kernel.sum()
            for (i in kernel.indices) kernel[i] /= sum
            budget.charge(region.area.toLong() * kernel.size)
            val lineBuf = LongArray(length + 2 * radius)
            for (line in 0 until lines) {
                for (p in lineBuf.indices) lineBuf[p] = sample(p - radius, line)
                val start = if (horizontal) line * region.width else line
                for (p in 0 until length) {
                    var a = 0.0
                    var r = 0.0
                    var g = 0.0
                    var b = 0.0
                    for (i in kernel.indices) {
                        val color = lineBuf[p + i]
                        val weight = kernel[i]
                        a += channel(color, ALPHA) * weight
                        r += channel(color, RED) * weight
                        g += channel(color, GREEN) * weight
                        b += channel(color, BLUE) * weight
                    }
                    data[start + p * stride] = packed(a.roundToInt(), r.roundToInt(), g.roundToInt(), b.roundToInt())
                }
            }
        } else {
            // SVG 1.1's three-box approximation. Keep the off-surface tails until the last pass.
            val d = floor(sigma * 1.8799712059732503 + 0.5).toLong()
            require(d < MAX_FILTER_WORK / 4) { "SVG blur deviation is too large" }
            val size = d.toInt()
            val wide = size % 2 == 0
            val left = intArrayOf(size / 2, (size - 1) / 2, size / 2)
            val lengths = intArrayOf(size, size, if (wide) size + 1 else size)
            val origin = left.sum()
            val padded = length + lengths.sum() - lengths.size
            budget.charge(4L * lines * padded)
            val lineA = allocate(padded)
            val lineB = allocate(padded - size + 1)
            for (line in 0 until lines) {
                for (p in 0 until padded) lineA[p] = sample(p - origin, line)
                box(lineA, lineB, padded, lengths[0], 0, 1)
                box(lineB, lineA, padded - lengths[0] + 1, lengths[1], 0, 1)
                box(lineA, data, length + lengths[2] - 1, lengths[2], if (horizontal) line * region.width else line, stride)
            }
        }
        return FilterPlane(region, data = data, srgb = srgb)
    }

    private fun dropShadow(node: SvgNode, input: FilterPlane, region: FilterRect, style: SvgStyle, srgb: Boolean): FilterPlane {
        val color = flood(style, srgb)
        if (color == 0L || input.isTransparent) return input.inRegion(region)
        val dx = number(node, "dx", 2.0) * unitX
        val dy = number(node, "dy", 2.0) * unitY
        return dropShadow(input, region, srgb, color, dx, dy, clipBlur = true) { first, samples ->
            blur(node, first, srgb, samples)
        }
    }

    private inline fun dropShadow(
        input: FilterPlane, region: FilterRect, srgb: Boolean, color: Long, dx: Double, dy: Double,
        clipBlur: Boolean, blurShadow: (FilterPlane, FilterRect) -> FilterPlane,
    ): FilterPlane {
        // SVG clips each intermediate to the filter region. CSS only clips after the offset.
        val samples = FilterRect(
            floor(region.left - dx).toInt(), floor(region.top - dy).toInt(),
            ceil(region.right - dx).toInt(), ceil(region.bottom - dy).toInt(),
        )
        val shadowSamples = if (clipBlur) samples.intersect(surface) else samples
        if (shadowSamples.isEmpty) return input.inRegion(region)
        val first = materialize(input)
        // Blur and offset operate per channel; sample the blurred shadow at the shifted coordinates directly.
        val blurred = blurShadow(first, shadowSamples)
        val visible = blurred.visible
        if (blurred.isTransparent || visible.right + dx <= region.left || visible.left + dx >= region.right ||
            visible.bottom + dy <= region.top || visible.top + dy >= region.bottom
        ) {
            return first.inRegion(region)
        }
        val ix = dx.toInt()
        val iy = dy.toInt()
        val integral = dx == ix.toDouble() && dy == iy.toDouble()
        return raster(region, srgb, workPerPixel = if (integral) 1 else 4) { x, y ->
            val shifted = if (integral) blurred.pixel(x - ix, y - iy) else blurred.sample(x - dx, y - dy)
            val shadow = scalePixel(color, normalized(shifted, ALPHA))
            over(first.pixel(x, y, srgb), shadow)
        }
    }

    private fun merge(inputs: List<FilterPlane>, region: FilterRect, srgb: Boolean): FilterPlane {
        if (inputs.isEmpty()) return FilterPlane(region)
        if (inputs.size == 1) return inputs[0].inRegion(region)
        val layers = inputs.map { materialize(it.inRegion(region)) }
        budget.charge(region.area.toLong() * (layers.size - 1))
        return raster(region, srgb) { x, y ->
            var color = 0L
            for (layer in layers) color = over(layer.pixel(x, y, srgb), color)
            color
        }
    }

    private fun colorMatrix(node: SvgNode, input: FilterPlane, srgb: Boolean): FilterPlane {
        val matrix = colorCoefficients(node) ?: return input
        val real = materialize(input)
        return raster(input.extent, srgb) { x, y ->
            applyMatrix(matrix, real.pixel(x, y, srgb))
        }
    }

    private fun componentTransfer(node: SvgNode, input: FilterPlane, srgb: Boolean): FilterPlane {
        fun function(name: String) = node.children.lastOrNull { it.name == name }?.let(::transferFunction)
        val red = function("feFuncR")
        val green = function("feFuncG")
        val blue = function("feFuncB")
        val alpha = function("feFuncA")
        if (red == null && green == null && blue == null && alpha == null) return input
        val real = materialize(input)
        return raster(input.extent, srgb) { x, y ->
            val pixel = real.pixel(x, y, srgb)
            val a = normalized(pixel, ALPHA)
            val r = straight(pixel, RED)
            val g = straight(pixel, GREEN)
            val b = straight(pixel, BLUE)
            premultiply(alpha?.invoke(a) ?: a, red?.invoke(r) ?: r, green?.invoke(g) ?: g, blue?.invoke(b) ?: b)
        }
    }

    private fun blend(node: SvgNode, first: FilterPlane, second: FilterPlane, srgb: Boolean): FilterPlane {
        val mode = node["mode"] ?: "normal"
        if (mode == "normal") return over(first, second, srgb)
        val nonseparable = mode in nonseparableFilterBlendModes
        require(nonseparable || mode in separableFilterBlendModes) { "Invalid SVG blend mode" }
        val a = materialize(first)
        val b = materialize(second)
        return raster(first.extent, srgb) { x, y ->
            blendPixels(mode, nonseparable, a.pixel(x, y, srgb), b.pixel(x, y, srgb))
        }
    }

    private fun over(first: FilterPlane, second: FilterPlane, srgb: Boolean): FilterPlane {
        if (first.isTransparent) return second
        if (second.isTransparent) return first
        val a = materialize(first)
        val b = materialize(second)
        return raster(first.extent, srgb) { x, y -> over(a.pixel(x, y, srgb), b.pixel(x, y, srgb)) }
    }

    private fun composite(node: SvgNode, first: FilterPlane, second: FilterPlane, srgb: Boolean): FilterPlane {
        val op = node["operator"] ?: "over"
        if (op == "over") return over(first, second, srgb)
        if (op == "arithmetic") {
            val k1 = number(node, "k1")
            val k2 = number(node, "k2")
            val k3 = number(node, "k3")
            val k4 = number(node, "k4")
            if (k1 == 0.0 && k4 == 0.0) {
                if (k2 == 1.0 && k3 == 0.0) return first
                if (k2 == 0.0 && k3 == 1.0) return second
            }
            val a = materialize(first)
            val b = materialize(second)
            return raster(first.extent, srgb) { x, y ->
                val p = a.pixel(x, y, srgb)
                val q = b.pixel(x, y, srgb)
                packNormalized(arithmetic(p, q, ALPHA, k1, k2, k3, k4), arithmetic(p, q, RED, k1, k2, k3, k4),
                    arithmetic(p, q, GREEN, k1, k2, k3, k4), arithmetic(p, q, BLUE, k1, k2, k3, k4))
            }
        }
        require(op == "in" || op == "out" || op == "atop" || op == "xor" || op == "lighter") { "Invalid SVG composite operator" }
        val a = materialize(first)
        val b = materialize(second)
        return raster(first.extent, srgb) { x, y ->
            val p = a.pixel(x, y, srgb)
            val q = b.pixel(x, y, srgb)
            val pa = normalized(p, ALPHA)
            val qa = normalized(q, ALPHA)
            when (op) {
                "in" -> scalePixel(p, qa)
                "out" -> scalePixel(p, 1 - qa)
                "atop" -> weightedSum(p, qa, q, 1 - pa)
                "xor" -> weightedSum(p, 1 - qa, q, 1 - pa)
                else -> weightedSum(p, 1.0, q, 1.0)
            }
        }
    }

    private fun morphology(node: SvgNode, input: FilterPlane, region: FilterRect, srgb: Boolean): FilterPlane {
        val (rx, ry) = pair(node, "radius", 0.0)
        if (rx < 0.0 || ry < 0.0 || rx == 0.0 && ry == 0.0) return input.inRegion(region)
        val extent = input.extent.union(region)
        val horizontal = floor(rx * unitX).toInt().coerceAtMost(extent.width)
        val vertical = floor(ry * unitY).toInt().coerceAtMost(extent.height)
        if (horizontal == 0 && vertical == 0) return input.inRegion(region)
        val dilate = when (node["operator"]) {
            null, "erode" -> false
            "dilate" -> true
            else -> throw IllegalArgumentException("Invalid SVG morphology operator")
        }
        var real = materialize(input.inRegion(extent))
        if (horizontal > 0) real = morphologyAxis(real, horizontal, srgb, horizontal = true, dilate)
        if (vertical > 0) real = morphologyAxis(real, vertical, srgb, horizontal = false, dilate)
        return real.inRegion(region)
    }

    private fun morphologyAxis(input: FilterPlane, radius: Int, srgb: Boolean, horizontal: Boolean, dilate: Boolean): FilterPlane {
        val region = input.extent
        val length = if (horizontal) region.width else region.height
        val lines = if (horizontal) region.height else region.width
        if (!dilate && 2L * radius >= length) return FilterPlane(region, srgb = srgb)
        budget.charge(8L * region.area)
        val row = allocate(length)
        val data = allocate(region.area)
        val deque = IntArray(length)
        val stride = if (horizontal) 1 else region.width
        val from = if (dilate) 0 else radius
        val until = if (dilate) length else length - radius
        for (line in 0 until lines) {
            val start = if (horizontal) line * region.width else line
            for (p in 0 until length) {
                row[p] = if (horizontal) input.pixel(region.left + p, region.top + line, srgb)
                else input.pixel(region.left + line, region.top + p, srgb)
            }
            for (shift in BLUE..ALPHA step 16) {
                var head = 0
                var tail = 0
                var next = 0
                for (p in from until until) {
                    while (head < tail && deque[head] < p - radius) head++
                    val end = min(length - 1, p + radius)
                    while (next <= end) {
                        val value = channel(row[next], shift)
                        while (head < tail) {
                            val last = channel(row[deque[tail - 1]], shift)
                            if (if (dilate) last > value else last < value) break
                            tail--
                        }
                        deque[tail++] = next++
                    }
                    val index = start + p * stride
                    data[index] = data[index] or (channel(row[deque[head]], shift).toLong() shl shift)
                }
            }
        }
        return FilterPlane(region, data = data, srgb = srgb)
    }

    private fun displacement(node: SvgNode, input: FilterPlane, map: FilterPlane, region: FilterRect, srgb: Boolean): FilterPlane {
        val scale = number(node, "scale")
        if (scale == 0.0) return input.inRegion(region)
        val xChannel = channelSelector(node["xChannelSelector"])
        val yChannel = channelSelector(node["yChannelSelector"])
        val sx = scale * unitX
        val sy = scale * unitY
        val source = materialize(input)
        val field = materialize(map)
        budget.charge(4L * region.area)
        return raster(region, source.srgb) { x, y ->
            val p = field.pixel(x, y, srgb)
            source.sample(x + sx * (straight(p, xChannel) - 0.5), y + sy * (straight(p, yChannel) - 0.5))
        }
    }

    private fun tile(input: FilterPlane, region: FilterRect): FilterPlane {
        val pattern = input.extent
        if (pattern.isEmpty) return FilterPlane(region)
        if (pattern.intersect(region) == region) return input.inRegion(region)
        val source = materialize(input)
        return raster(region, input.srgb) { x, y ->
            source.pixel(pattern.left + (x - pattern.left).mod(pattern.width),
                pattern.top + (y - pattern.top).mod(pattern.height))
        }
    }

    private fun convolve(node: SvgNode, input: FilterPlane, region: FilterRect, srgb: Boolean): FilterPlane {
        val (ox, oy) = pair(node, "order", 3.0)
        val orderX = ox.toInt()
        val orderY = oy.toInt()
        require(orderX > 0 && orderY > 0 && orderX.toLong() * orderY <= 1024) { "Invalid SVG convolution order" }
        val kernel = svgNumbers(node["kernelMatrix"])
        if (kernel.size != orderX * orderY) return input.inRegion(region)
        val targetX = number(node, "targetX", (orderX / 2).toDouble())
        val targetY = number(node, "targetY", (orderY / 2).toDouble())
        require(targetX == floor(targetX) && targetX >= 0 && targetX < orderX)
        require(targetY == floor(targetY) && targetY >= 0 && targetY < orderY)
        val divisor = number(node, "divisor", 0.0).takeUnless { it == 0.0 }
            ?: kernel.sumOf(Float::toDouble).takeUnless { it == 0.0 }
            ?: 1.0
        val bias = number(node, "bias")
        val edge = edgeMode(node, Edge.DUPLICATE)
        val preserveAlpha = node["preserveAlpha"] == "true"
        val (dx, dy) = if (node["kernelUnitLength"] == null) 1.0 to 1.0 else {
            val (x, y) = pair(node, "kernelUnitLength", 1.0)
            if (x > 0 && y > 0) x * unitX to y * unitY else 1.0 to 1.0
        }
        val real = materialize(input)
        val taps = ArrayList<KernelTap>()
        for (y in 0 until orderY) for (x in 0 until orderX) {
            val weight = kernel[kernel.lastIndex - y * orderX - x] / divisor
            if (weight != 0.0) taps.add(KernelTap((x - targetX) * dx, (y - targetY) * dy, weight))
        }
        val integral = taps.all { it.x == floor(it.x) && it.y == floor(it.y) }
        budget.charge(region.area.toLong() * taps.size * if (integral) 1 else 4)
        val source = if (real.srgb == srgb || real.isTransparent || taps.size <= 1) real else convertPlane(real, srgb)
        if (integral) {
            val tapDx = IntArray(taps.size) { taps[it].x.toInt() }
            val tapDy = IntArray(taps.size) { taps[it].y.toInt() }
            val tapWeight = DoubleArray(taps.size) { taps[it].weight }
            val extent = source.extent
            val empty = extent.isEmpty
            return raster(region, srgb) { x, y ->
                var a = 0.0
                var r = 0.0
                var g = 0.0
                var b = 0.0
                if (!empty) {
                    for (i in tapDx.indices) {
                        val sx = extendInt(x + tapDx[i], extent.left, extent.right, edge)
                        val sy = extendInt(y + tapDy[i], extent.top, extent.bottom, edge)
                        val sample = source.pixel(sx, sy, srgb)
                        val weight = tapWeight[i]
                        if (preserveAlpha) {
                            r += straight(sample, RED) * weight
                            g += straight(sample, GREEN) * weight
                            b += straight(sample, BLUE) * weight
                        } else {
                            a += normalized(sample, ALPHA) * weight
                            r += normalized(sample, RED) * weight
                            g += normalized(sample, GREEN) * weight
                            b += normalized(sample, BLUE) * weight
                        }
                    }
                }
                if (preserveAlpha) premultiply(normalized(real.pixel(x, y), ALPHA), r + bias, g + bias, b + bias)
                else {
                    val alpha = (a + bias).coerceIn(0.0, 1.0)
                    packNormalized(alpha, r + bias * alpha, g + bias * alpha, b + bias * alpha)
                }
            }
        }
        return raster(region, srgb) { x, y ->
            var a = 0.0
            var r = 0.0
            var g = 0.0
            var b = 0.0
            for (tap in taps) {
                val sample = source.sample(x + tap.x, y + tap.y, srgb, edge)
                if (preserveAlpha) {
                    r += straight(sample, RED) * tap.weight
                    g += straight(sample, GREEN) * tap.weight
                    b += straight(sample, BLUE) * tap.weight
                } else {
                    a += normalized(sample, ALPHA) * tap.weight
                    r += normalized(sample, RED) * tap.weight
                    g += normalized(sample, GREEN) * tap.weight
                    b += normalized(sample, BLUE) * tap.weight
                }
            }
            if (preserveAlpha) premultiply(normalized(real.pixel(x, y), ALPHA), r + bias, g + bias, b + bias)
            else {
                val alpha = (a + bias).coerceIn(0.0, 1.0)
                packNormalized(alpha, r + bias * alpha, g + bias * alpha, b + bias * alpha)
            }
        }
    }

    private fun turbulence(node: SvgNode, region: FilterRect, srgb: Boolean): FilterPlane {
        val (frequencyX, frequencyY) = pair(node, "baseFrequency", 0.0)
        require(frequencyX >= 0 && frequencyY >= 0) { "Negative SVG turbulence frequency" }
        val octaveNumber = number(node, "numOctaves", 1.0)
        require(octaveNumber >= 0.0 && octaveNumber == floor(octaveNumber)) { "Invalid SVG turbulence octave count" }
        val octaves = octaveNumber.toInt().coerceAtMost(16)
        val fractal = when (node["type"]) {
            "fractalNoise" -> true
            null, "turbulence" -> false
            else -> throw IllegalArgumentException("Invalid SVG turbulence type")
        }
        if (octaves == 0) return FilterPlane(region, solid = 0L, srgb = srgb)
        if ((frequencyX == 0.0 && frequencyY == 0.0) || unitX == 0.0 || unitY == 0.0) {
            return FilterPlane(region, solid = if (fractal) premultiply(0.5, 0.5, 0.5, 0.5) else 0L, srgb = srgb)
        }
        val stitch = when (node["stitchTiles"]) {
            "stitch" -> true
            null, "noStitch" -> false
            else -> throw IllegalArgumentException("Invalid SVG turbulence stitching")
        }
        val xGrid = NoiseAxis(frequencyX / unitX, region.left, region.width, originX, stitch)
        val yGrid = NoiseAxis(frequencyY / unitY, region.top, region.height, originY, stitch)
        budget.charge(region.area.toLong() * octaves * 16)
        val noise = FilterNoise(number(node, "seed").toLong())
        val sums = DoubleArray(4)
        return raster(region, srgb) { x, y ->
            sums.fill(0.0)
            var px = xGrid.coordinate(x)
            var py = yGrid.coordinate(y)
            var periodX = xGrid.period
            var periodY = yGrid.period
            var wrapX = xGrid.wrap
            var wrapY = yGrid.wrap
            var weight = 1.0
            repeat(octaves) {
                noise.accumulate(sums, px, py, periodX, periodY, wrapX, wrapY, weight, fractal)
                px *= 2
                py *= 2
                periodX *= 2
                periodY *= 2
                wrapX *= 2
                wrapY *= 2
                weight *= 0.5
            }
            if (fractal) premultiply(0.5 + 0.5 * sums[3], 0.5 + 0.5 * sums[0], 0.5 + 0.5 * sums[1], 0.5 + 0.5 * sums[2])
            else premultiply(sums[3], sums[0], sums[1], sums[2])
        }
    }

    private fun lighting(node: SvgNode, input: FilterPlane, region: FilterRect, style: SvgStyle, srgb: Boolean): FilterPlane {
        val light = node.children.firstOrNull { it.name == "feDistantLight" || it.name == "fePointLight" || it.name == "feSpotLight" }
            ?: return FilterPlane(region)
        if (unitX == 0.0 || unitY == 0.0 || surfaceScaleX == 0.0 || surfaceScaleY == 0.0) return FilterPlane(region)
        val specular = node.name == "feSpecularLighting"
        val intensity = number(node, if (specular) "specularConstant" else "diffuseConstant", 1.0)
        val exponent = if (specular) number(node, "specularExponent", 1.0) else 1.0
        // Filter Effects 1 §9.15 removed SVG 1.1's upper bound of 128 on specularExponent.
        require(intensity >= 0 && exponent >= 1.0 && exponent.isFinite()) { "Invalid SVG lighting parameters" }
        val height = number(node, "surfaceScale", 1.0)
        val color = convertColor(fromArgb(colorFor(style, "lighting-color") ?: -1), fromSrgb = true, toSrgb = srgb)
        val red = straight(color, RED)
        val green = straight(color, GREEN)
        val blue = straight(color, BLUE)
        val (dx, dy) = if (node["kernelUnitLength"] == null) 1.0 to 1.0 else {
            val (ux, uy) = pair(node, "kernelUnitLength", 1.0)
            if (ux > 0 && uy > 0) ux * unitX to uy * unitY else 1.0 to 1.0
        }
        val real = materialize(input)
        // Convert light coordinates to uniform user space so normals and light vectors share one metric.
        val coordScaleX = unitX / surfaceScaleX
        val coordScaleY = unitY / surfaceScaleY
        val sourceX = number(light, "x") * coordScaleX
        val sourceY = number(light, "y") * coordScaleY
        val sourceZ = number(light, "z") * zScale
        val azimuth = radians(number(light, "azimuth"))
        val elevation = radians(number(light, "elevation"))
        val distant = light.name == "feDistantLight"
        val distantX = cos(azimuth) * cos(elevation)
        val distantY = sin(azimuth) * cos(elevation)
        val distantZ = sin(elevation)
        val spot = light.name == "feSpotLight"
        val axisX = number(light, "pointsAtX") * coordScaleX - sourceX
        val axisY = number(light, "pointsAtY") * coordScaleY - sourceY
        val axisZ = number(light, "pointsAtZ") * zScale - sourceZ
        val axisLength = norm(axisX, axisY, axisZ)
        val cutoff = if (light["limitingConeAngle"] == null) 0.0 else max(0.0, cos(radians(number(light, "limitingConeAngle"))))
        val focus = number(light, "specularExponent", 1.0)
        val integralStep = dx == floor(dx) && dy == floor(dy)
        val idx = dx.toInt()
        val idy = dy.toInt()
        fun alpha(x: Double, y: Double) = normalized(real.sample(x, y), ALPHA)
        budget.charge(20L * region.area)
        return raster(region, srgb) { x, y ->
            val center = normalized(real.pixel(x, y), ALPHA)
            val left = x - dx >= input.extent.left
            val right = x + dx <= input.extent.right - 1
            val top = y - dy >= input.extent.top
            val bottom = y + dy <= input.extent.bottom - 1
            val l: Double
            val r: Double
            val t: Double
            val b: Double
            val tl: Double
            val tr: Double
            val bl: Double
            val br: Double
            if (integralStep) {
                l = if (left) normalized(real.pixel(x - idx, y), ALPHA) else center
                r = if (right) normalized(real.pixel(x + idx, y), ALPHA) else center
                t = if (top) normalized(real.pixel(x, y - idy), ALPHA) else center
                b = if (bottom) normalized(real.pixel(x, y + idy), ALPHA) else center
                tl = if (top && left) normalized(real.pixel(x - idx, y - idy), ALPHA) else if (top) t else l
                tr = if (top && right) normalized(real.pixel(x + idx, y - idy), ALPHA) else if (top) t else r
                bl = if (bottom && left) normalized(real.pixel(x - idx, y + idy), ALPHA) else if (bottom) b else l
                br = if (bottom && right) normalized(real.pixel(x + idx, y + idy), ALPHA) else if (bottom) b else r
            } else {
                l = if (left) alpha(x - dx, y.toDouble()) else center
                r = if (right) alpha(x + dx, y.toDouble()) else center
                t = if (top) alpha(x.toDouble(), y - dy) else center
                b = if (bottom) alpha(x.toDouble(), y + dy) else center
                tl = if (top && left) alpha(x - dx, y - dy) else if (top) t else l
                tr = if (top && right) alpha(x + dx, y - dy) else if (top) t else r
                bl = if (bottom && left) alpha(x - dx, y + dy) else if (bottom) b else l
                br = if (bottom && right) alpha(x + dx, y + dy) else if (bottom) b else r
            }
            val xCount = (if (left) 1 else 0) + (if (right) 1 else 0)
            val yCount = (if (top) 1 else 0) + (if (bottom) 1 else 0)
            val gradientX = 2 * (r - l) + (if (top) tr - tl else 0.0) + (if (bottom) br - bl else 0.0)
            val gradientY = 2 * (b - t) + (if (left) bl - tl else 0.0) + (if (right) br - tr else 0.0)
            val nx = if (xCount == 0) 0.0 else -2 * height * gradientX / ((dx / surfaceScaleX) * xCount * (2 + yCount))
            val ny = if (yCount == 0) 0.0 else -2 * height * gradientY / ((dy / surfaceScaleY) * yCount * (2 + xCount))
            val lx = if (distant) distantX else sourceX - (x + 0.5 - originX) / surfaceScaleX
            val ly = if (distant) distantY else sourceY - (y + 0.5 - originY) / surfaceScaleY
            val lz = if (distant) distantZ else sourceZ - height * center
            val lightLength = if (distant) 1.0 else norm(lx, ly, lz)
            if (lightLength == 0.0) return@raster if (specular) 0L else packed(CHANNEL_MAX, 0, 0, 0)
            val cosine = if (spot && axisLength > 0.0) -(lx * axisX + ly * axisY + lz * axisZ) / (axisLength * lightLength) else 0.0
            val attenuation = when {
                !spot -> 1.0
                cosine <= 0.0 || cosine < cutoff -> 0.0
                else -> cosine.coerceAtMost(1.0).pow(focus)
            }
            val hz = if (specular) lz + lightLength else lz
            val vectorLength = if (specular) norm(lx, ly, hz) else lightLength
            val dot = if (vectorLength == 0.0) 0.0 else ((nx * lx + ny * ly + hz) / (norm(nx, ny, 1.0) * vectorLength)).coerceIn(0.0, 1.0)
            val rawGain = if (intensity == 0.0 || dot == 0.0) 0.0
                else intensity * attenuation * (if (exponent == 1.0) dot else dot.pow(exponent))
            val gain = if (rawGain.isNaN()) 0.0 else rawGain
            val rLight = if (red == 0.0) 0.0 else gain * red
            val gLight = if (green == 0.0) 0.0 else gain * green
            val bLight = if (blue == 0.0) 0.0 else gain * blue
            val a = if (specular) max(rLight, max(gLight, bLight)) else 1.0
            packNormalized(a, rLight, gLight, bLight)
        }
    }

    private fun convertPlane(plane: FilterPlane, srgb: Boolean): FilterPlane {
        if (plane.srgb == srgb || plane.isTransparent) return plane
        if (plane.data == null) {
            return FilterPlane(plane.extent, plane.visible, solid = convertColor(plane.solid, plane.srgb, srgb), srgb = srgb)
        }
        val visible = plane.visible
        budget.charge(visible.area.toLong())
        val converted = allocate(visible.area)
        var index = 0
        for (y in visible.top until visible.bottom) {
            for (x in visible.left until visible.right) {
                converted[index++] = plane.pixel(x, y, srgb)
            }
        }
        return FilterPlane(plane.extent, visible, data = converted, srgb = srgb, storage = visible)
    }
}

private class FilterStep(val node: SvgNode, val inputs: IntArray)

private class KernelTap(val x: Double, val y: Double, val weight: Double)

private const val NOISE_SIDE = 256
private const val NOISE_MASK = NOISE_SIDE - 1
private const val NOISE_RANDOM_MODULUS = 2_147_483_647L

private class NoiseAxis(frequency: Double, start: Int, size: Int, private val origin: Double, stitch: Boolean) {
    val scale: Double
    val period: Long
    val wrap: Long

    init {
        val cycles = size * frequency
        if (stitch && frequency != 0.0) {
            val low = floor(cycles)
            val high = ceil(cycles)
            val adjusted = if (cycles / low < high / cycles) low else high
            scale = adjusted / size
            val edge = (start - origin) * scale
            require(adjusted < (1L shl 45).toDouble() && abs(edge) < (1L shl 45).toDouble()) { "SVG turbulence lattice is too large" }
            period = adjusted.toLong()
            wrap = floor(edge).toLong() + period
        } else {
            scale = frequency
            period = 0
            wrap = 0
        }
    }

    fun coordinate(pixel: Int): Double {
        val p = (pixel + 0.5 - origin) * scale
        return if (period == 0L) p % NOISE_SIDE else p
    }
}

// SVG 1.1 fixes both the seed generator and the ordering of the four gradient tables.
private class FilterNoise(seed: Long) {
    val lattice = IntArray(NOISE_SIDE * 2) { it and NOISE_MASK }
    val gx = Array(4) { DoubleArray(NOISE_SIDE) }
    val gy = Array(4) { DoubleArray(NOISE_SIDE) }

    init {
        val limit = NOISE_RANDOM_MODULUS - 1
        var state = if (seed <= 0) -(seed % limit) + 1 else min(seed, limit)
        fun next(): Int {
            state = state * 16807 % NOISE_RANDOM_MODULUS
            return state.toInt()
        }
        for (channel in gx.indices) for (index in 0 until NOISE_SIDE) {
            var x: Double
            var y: Double
            do {
                x = (next() % (2 * NOISE_SIDE) - NOISE_SIDE).toDouble()
                y = (next() % (2 * NOISE_SIDE) - NOISE_SIDE).toDouble()
            } while (x == 0.0 && y == 0.0)
            val length = sqrt(x * x + y * y)
            gx[channel][index] = x / length
            gy[channel][index] = y / length
        }
        for (i in NOISE_MASK downTo 1) {
            val j = next() and NOISE_MASK
            val p = lattice[i]
            lattice[i] = lattice[j]
            lattice[j] = p
        }
        lattice.copyInto(lattice, NOISE_SIDE, 0, NOISE_SIDE)
    }

    fun accumulate(
        sums: DoubleArray,
        x: Double,
        y: Double,
        periodX: Long,
        periodY: Long,
        wrapX: Long,
        wrapY: Long,
        weight: Double,
        fractal: Boolean,
    ) {
        val floorX = floor(x)
        val floorY = floor(y)
        val cellX = floorX.toLong()
        val cellY = floorY.toLong()
        val rx = x - floorX
        val ry = y - floorY
        val ix0 = lattice[latticeIndex(cellX, periodX, wrapX)]
        val ix1 = lattice[latticeIndex(cellX + 1, periodX, wrapX)]
        val iy0 = latticeIndex(cellY, periodY, wrapY)
        val iy1 = latticeIndex(cellY + 1, periodY, wrapY)
        val tl = lattice[ix0 + iy0]
        val tr = lattice[ix1 + iy0]
        val bl = lattice[ix0 + iy1]
        val br = lattice[ix1 + iy1]
        val sx = rx * rx * (3 - 2 * rx)
        val sy = ry * ry * (3 - 2 * ry)
        for (channel in sums.indices) {
            val dx = gx[channel]
            val dy = gy[channel]
            val a = rx * dx[tl] + ry * dy[tl]
            val b = (rx - 1) * dx[tr] + ry * dy[tr]
            val c = rx * dx[bl] + (ry - 1) * dy[bl]
            val d = (rx - 1) * dx[br] + (ry - 1) * dy[br]
            val top = a + sx * (b - a)
            val bottom = c + sx * (d - c)
            val sample = top + sy * (bottom - top)
            sums[channel] += weight * if (fractal) sample else abs(sample)
        }
    }

    private fun latticeIndex(cell: Long, period: Long, wrap: Long): Int {
        val wrapped = if (period != 0L && cell >= wrap) wrap - period + (cell - wrap) % period else cell
        return wrapped.toInt() and NOISE_MASK
    }
}

private fun radians(angle: Double): Double = angle % 360.0 * PI / 180.0

private fun norm(x: Double, y: Double, z: Double): Double = sqrt(x * x + y * y + z * z)

private data class FilterRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val area: Int get() = width * height
    val isEmpty: Boolean get() = left >= right || top >= bottom

    fun intersect(other: FilterRect): FilterRect =
        FilterRect(max(left, other.left), max(top, other.top), min(right, other.right), min(bottom, other.bottom))

    fun union(other: FilterRect): FilterRect = when {
        isEmpty -> other
        other.isEmpty -> this
        else -> FilterRect(min(left, other.left), min(top, other.top), max(right, other.right), max(bottom, other.bottom))
    }

    companion object {
        val EMPTY = FilterRect(0, 0, 0, 0)
    }
}

private enum class Edge { NONE, DUPLICATE, WRAP }

// Packed 16-bit premultiplied RGBA samples preserve dark linear-light colors across primitives.
private class FilterPlane(
    val extent: FilterRect,
    val visible: FilterRect = extent,
    val data: LongArray? = null,
    val solid: Long = 0L,
    val srgb: Boolean = false,
    val sourceGraphic: Boolean = false,
    private val storage: FilterRect = extent,
) {
    val isTransparent: Boolean get() = !sourceGraphic && (visible.isEmpty || data == null && solid == 0L)

    fun inRegion(region: FilterRect): FilterPlane {
        if (region == extent) return this
        return FilterPlane(region, visible.intersect(region), data, solid, srgb, sourceGraphic, storage)
    }

    fun pixel(x: Int, y: Int, asSrgb: Boolean = srgb): Long {
        if (x < visible.left || x >= visible.right || y < visible.top || y >= visible.bottom) return 0L
        val value = data?.get((y - storage.top) * storage.width + x - storage.left) ?: solid
        return convertColor(value, srgb, asSrgb)
    }

    fun sample(x: Double, y: Double, asSrgb: Boolean = srgb, edge: Edge = Edge.NONE): Long {
        if (extent.isEmpty) return 0L
        val px = edgeCoordinate(x, extent.left, extent.right, edge)
        val py = edgeCoordinate(y, extent.top, extent.bottom, edge)
        if (px < extent.left - 1.0 || px >= extent.right || py < extent.top - 1.0 || py >= extent.bottom) return 0L
        val ix = floor(px).toInt()
        val iy = floor(py).toInt()
        val fx = px - ix
        val fy = py - iy
        val x1 = if (edge == Edge.WRAP && ix + 1 == extent.right) extent.left else ix + 1
        val y1 = if (edge == Edge.WRAP && iy + 1 == extent.bottom) extent.top else iy + 1
        val p = pixel(ix, iy, asSrgb)
        val top = if (fx == 0.0) p else weightedSum(p, 1 - fx, pixel(x1, iy, asSrgb), fx)
        if (fy == 0.0) return top
        val q = pixel(ix, y1, asSrgb)
        val bottom = if (fx == 0.0) q else weightedSum(q, 1 - fx, pixel(x1, y1, asSrgb), fx)
        return weightedSum(top, 1 - fy, bottom, fy)
    }
}

private fun extendInt(value: Int, low: Int, high: Int, edge: Edge): Int = when (edge) {
    Edge.NONE -> value
    Edge.DUPLICATE -> value.coerceIn(low, high - 1)
    Edge.WRAP -> low + (value - low).mod(high - low)
}

private fun edgeCoordinate(value: Double, low: Int, high: Int, edge: Edge): Double = when (edge) {
    Edge.NONE -> value
    Edge.DUPLICATE -> value.coerceIn(low.toDouble(), high - 1.0)
    Edge.WRAP -> {
        val size = high - low
        val fractional = (value - low) % size
        val wrapped = low + if (fractional < 0) fractional + size else fractional
        if (wrapped >= high) low.toDouble() else wrapped
    }
}

private fun edgeMode(node: SvgNode, default: Edge): Edge = when (node["edgeMode"]) {
    null -> default
    "none" -> Edge.NONE
    "duplicate" -> Edge.DUPLICATE
    "wrap" -> Edge.WRAP
    else -> throw IllegalArgumentException("Invalid SVG filter edge mode")
}

private fun number(node: SvgNode, name: String, default: Double = 0.0): Double {
    val value = node[name] ?: return default
    return requireNotNull(value.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it in -Float.MAX_VALUE.toDouble()..Float.MAX_VALUE.toDouble() }) {
        "Invalid SVG filter number: $name"
    }
}

private fun pair(node: SvgNode, name: String, default: Double): Pair<Double, Double> {
    val raw = node[name] ?: return default to default
    val values = svgNumbers(raw)
    require(values.size in 1..2) { "Invalid SVG filter number pair: $name" }
    return values[0].toDouble() to values.getOrElse(1) { values[0] }.toDouble()
}

internal fun SvgNode.isIdentityGaussianFilter(): Boolean {
    if (get("filterRes") != null) return false
    val primitive = children.singleOrNull() ?: return false
    if (primitive.name != "feGaussianBlur" || primitive["in"]?.trim().orEmpty() !in identityGaussianInputs ||
        primitive["x"] != null || primitive["y"] != null || primitive["width"] != null || primitive["height"] != null
    ) return false
    val (x, y) = pair(primitive, "stdDeviation", 0.0)
    return x == 0.0 && y == 0.0
}

/**
 * For a single `feGaussianBlur` over `SourceGraphic` or `SourceAlpha` with `edgeMode="none"` and no explicit
 * `filterRes` or primitive subregion, returns the user-space blur support `(rx, ry)` beyond painted bounds.
 */
internal fun SvgNode.singleGaussianBlurSupport(boundsWidth: Float, boundsHeight: Float): Pair<Float, Float>? {
    if (get("filterRes") != null) return null
    val primitive = children.singleOrNull() ?: return null
    if (primitive.name != "feGaussianBlur") return null
    if (primitive["in"]?.trim().orEmpty() !in gaussianSupportInputs ||
        primitive["x"] != null || primitive["y"] != null || primitive["width"] != null || primitive["height"] != null
    ) return null
    val edge = primitive["edgeMode"]?.trim()?.lowercase()
    if (edge != null && edge != "none") return null
    val (sx, sy) = pair(primitive, "stdDeviation", 0.0)
    if (!sx.isFinite() || !sy.isFinite() || sx < 0.0 || sy < 0.0) return null
    val objectUnits = get("primitiveUnits") == "objectBoundingBox"
    val unitX = if (objectUnits) boundsWidth.toDouble() else 1.0
    val unitY = if (objectUnits) boundsHeight.toDouble() else 1.0
    val rx = (sx * unitX * 3.25).toFloat()
    val ry = (sy * unitY * 3.25).toFloat()
    return if (rx.isFinite() && ry.isFinite()) rx to ry else null
}

private val identityGaussianInputs = setOf("", "SourceGraphic")
private val gaussianSupportInputs = setOf("", "SourceGraphic", "SourceAlpha")

private fun channelSelector(value: String?): Int = when (value) {
    "R" -> RED
    "G" -> GREEN
    "B" -> BLUE
    null, "A" -> ALPHA
    else -> throw IllegalArgumentException("Invalid SVG displacement channel")
}

private fun channel(pixel: Long, shift: Int): Int = (pixel ushr shift).toInt() and CHANNEL_MAX
private fun normalized(pixel: Long, shift: Int): Double = channel(pixel, shift).toDouble() / CHANNEL_MAX

private fun straight(pixel: Long, shift: Int): Double {
    val alpha = channel(pixel, ALPHA)
    if (shift == ALPHA) return alpha.toDouble() / CHANNEL_MAX
    return if (alpha == 0) 0.0 else channel(pixel, shift).toDouble() / alpha
}

private fun packed(a: Int, r: Int, g: Int, b: Int): Long =
    (a.toLong() shl ALPHA) or (r.toLong() shl RED) or (g.toLong() shl GREEN) or b.toLong()

private fun packNormalized(a: Double, r: Double, g: Double, b: Double): Long {
    val alpha = quantize(a)
    return packed(alpha, min(alpha, quantize(r)), min(alpha, quantize(g)), min(alpha, quantize(b)))
}

private fun premultiply(a: Double, r: Double, g: Double, b: Double): Long {
    val alpha = a.coerceIn(0.0, 1.0)
    return packed(quantize(alpha), quantize(alpha * r.coerceIn(0.0, 1.0)),
        quantize(alpha * g.coerceIn(0.0, 1.0)), quantize(alpha * b.coerceIn(0.0, 1.0)))
}

private fun quantize(value: Double): Int = when {
    value.isNaN() || value <= 0.0 -> 0
    value >= 1.0 -> CHANNEL_MAX
    else -> (value * CHANNEL_MAX).roundToInt()
}

private fun fromArgb(color: Int): Long {
    val alpha = (color ushr 24) * 257
    fun component(shift: Int) = ((color ushr shift and 255) * alpha + 127) / 255
    return packed(alpha, component(16), component(8), component(0))
}

private fun toArgb(color: Long, srgb: Boolean): Int {
    val alpha = (channel(color, ALPHA) + 128) / 257
    if (alpha == 0) return 0
    fun component(shift: Int): Int {
        val value = straight(color, shift)
        val encoded = if (srgb) value else colorLookup(value, toSrgb = true)
        return (encoded * 255).roundToInt()
    }
    return (alpha shl 24) or (component(RED) shl 16) or (component(GREEN) shl 8) or component(BLUE)
}

private const val COLOR_LOOKUP_SIZE = 4096
private val linearColors = DoubleArray(COLOR_LOOKUP_SIZE + 1) {
    val s = it.toDouble() / COLOR_LOOKUP_SIZE
    if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
}
private val srgbColors = DoubleArray(COLOR_LOOKUP_SIZE + 1) {
    val l = it.toDouble() / COLOR_LOOKUP_SIZE
    if (l <= 0.0031308) l * 12.92 else 1.055 * l.pow(1.0 / 2.4) - 0.055
}

private fun colorLookup(value: Double, toSrgb: Boolean): Double {
    val table = if (toSrgb) srgbColors else linearColors
    val p = (value * COLOR_LOOKUP_SIZE).coerceIn(0.0, COLOR_LOOKUP_SIZE.toDouble())
    val index = p.toInt().coerceAtMost(COLOR_LOOKUP_SIZE - 1)
    return table[index] + (table[index + 1] - table[index]) * (p - index)
}

private fun convertColor(value: Long, fromSrgb: Boolean, toSrgb: Boolean): Long {
    if (fromSrgb == toSrgb || value and 0xffffffffffffL == 0L) return value
    val a = channel(value, ALPHA)
    fun convert(shift: Int) = (colorLookup(straight(value, shift), toSrgb) * a).roundToInt()
    return packed(a, convert(RED), convert(GREEN), convert(BLUE))
}

private fun scalePixel(pixel: Long, weight: Double): Long {
    if (weight == 0.0 || pixel == 0L) return 0L
    if (weight == 1.0) return pixel
    return packed((channel(pixel, ALPHA) * weight).roundToInt(), (channel(pixel, RED) * weight).roundToInt(),
        (channel(pixel, GREEN) * weight).roundToInt(), (channel(pixel, BLUE) * weight).roundToInt())
}

private fun weightedComponent(p: Long, a: Double, q: Long, b: Double, shift: Int): Int =
    (channel(p, shift) * a + channel(q, shift) * b).roundToInt().coerceAtMost(CHANNEL_MAX)

private fun weightedSum(p: Long, a: Double, q: Long, b: Double): Long = packed(
    weightedComponent(p, a, q, b, ALPHA), weightedComponent(p, a, q, b, RED),
    weightedComponent(p, a, q, b, GREEN), weightedComponent(p, a, q, b, BLUE),
)

private fun over(source: Long, destination: Long): Long = when {
    source == 0L -> destination
    destination == 0L || channel(source, ALPHA) == CHANNEL_MAX -> source
    else -> weightedSum(source, 1.0, destination, 1 - normalized(source, ALPHA))
}

private val separableFilterBlendModes = setOf(
    "multiply", "screen", "darken", "lighten", "overlay", "color-dodge", "color-burn",
    "hard-light", "soft-light", "difference", "exclusion",
)

internal fun filterPrimitiveArity(name: String): Int? = when (name) {
    "feFlood", "feImage", "feTurbulence" -> 0
    "feGaussianBlur", "feOffset", "feDropShadow", "feColorMatrix", "feComponentTransfer",
    "feMorphology", "feTile", "feConvolveMatrix", "feDiffuseLighting", "feSpecularLighting" -> 1
    "feBlend", "feComposite", "feDisplacementMap" -> 2
    "feMerge" -> -1
    else -> null
}

private val nonseparableFilterBlendModes = setOf("hue", "saturation", "color", "luminosity")

// SVG 2 §13.9: element blending and filter blending share the same compositing equations.
internal fun compositeLinearRgb(source: IntArray, backdrop: IntArray, opacity: Float, blend: BlendMode?, count: Int = source.size) {
    val mode = blend?.name?.lowercase()?.replace('_', '-')
    val nonseparable = mode in nonseparableFilterBlendModes
    for (x in 0 until count) {
        val front = source[x]
        val back = backdrop[x]
        if (front ushr 24 == 0) {
            source[x] = back
            continue
        }
        if (mode == null && (front ushr 24 == 255 && opacity == 1f || back ushr 24 == 0 && opacity == 1f)) continue
        val foreground = scalePixel(convertColor(fromArgb(front), fromSrgb = true, toSrgb = false), opacity.toDouble())
        val background = convertColor(fromArgb(back), fromSrgb = true, toSrgb = false)
        val result = if (mode == null) over(foreground, background) else blendPixels(mode, nonseparable, foreground, background)
        source[x] = toArgb(result, srgb = false)
    }
}

private fun blendPixels(mode: String, nonseparable: Boolean, source: Long, backdrop: Long): Long {
    val sa = normalized(source, ALPHA)
    val ba = normalized(backdrop, ALPHA)
    if (nonseparable) return blendColor(mode, source, backdrop, sa, ba)
    return packNormalized(sa + ba - sa * ba,
        blendChannel(mode, source, backdrop, RED, sa, ba),
        blendChannel(mode, source, backdrop, GREEN, sa, ba),
        blendChannel(mode, source, backdrop, BLUE, sa, ba))
}

private fun blendColor(mode: String, source: Long, backdrop: Long, sa: Double, ba: Double): Long {
    if (sa == 0.0) return backdrop
    if (ba == 0.0) return source
    val base = if (mode == "hue" || mode == "color") source else backdrop
    val r = straight(base, RED)
    val g = straight(base, GREEN)
    val b = straight(base, BLUE)
    val low = minOf(r, g, b)
    val high = maxOf(r, g, b)
    val baseLum = .3 * r + .59 * g + .11 * b
    val lumColor = if (mode == "luminosity") source else backdrop
    val lum = .3 * straight(lumColor, RED) + .59 * straight(lumColor, GREEN) + .11 * straight(lumColor, BLUE)
    var scale = 1.0
    if (mode == "hue" || mode == "saturation") {
        val saturationColor = if (mode == "hue") backdrop else source
        val sr = straight(saturationColor, RED)
        val sg = straight(saturationColor, GREEN)
        val sb = straight(saturationColor, BLUE)
        scale = if (high == low) 0.0 else (maxOf(sr, sg, sb) - minOf(sr, sg, sb)) / (high - low)
    }
    val shiftedLow = lum + (low - baseLum) * scale
    val shiftedHigh = lum + (high - baseLum) * scale
    val lowLimit = if (shiftedLow < 0.0) lum / (lum - shiftedLow) else 1.0
    val highLimit = if (shiftedHigh > 1.0) (1.0 - lum) / (shiftedHigh - lum) else 1.0
    scale *= min(lowLimit, highLimit)
    val overlap = sa * ba
    return packNormalized(sa + ba - overlap,
        blendColorChannel(source, backdrop, RED, sa, ba, lum + (r - baseLum) * scale),
        blendColorChannel(source, backdrop, GREEN, sa, ba, lum + (g - baseLum) * scale),
        blendColorChannel(source, backdrop, BLUE, sa, ba, lum + (b - baseLum) * scale))
}

private fun blendColorChannel(source: Long, backdrop: Long, shift: Int, sa: Double, ba: Double, color: Double): Double =
    normalized(source, shift) * (1.0 - ba) + normalized(backdrop, shift) * (1.0 - sa) + sa * ba * color

private fun blendChannel(mode: String, p: Long, q: Long, shift: Int, pa: Double, qa: Double): Double {
    val a = normalized(p, shift)
    val b = normalized(q, shift)
    return when (mode) {
        "multiply" -> (1 - pa) * b + (1 - qa) * a + a * b
        "screen" -> a + b - a * b
        "darken" -> min((1 - pa) * b + a, (1 - qa) * a + b)
        "lighten" -> max((1 - pa) * b + a, (1 - qa) * a + b)
        "difference" -> a + b - 2 * min(a * qa, b * pa)
        "exclusion" -> a + b - 2 * a * b
        else -> {
            if (pa == 0.0 || qa == 0.0) return a + b
            val source = straight(p, shift)
            val backdrop = straight(q, shift)
            val mixed = when (mode) {
                "overlay" -> hardLight(source, backdrop)
                "hard-light" -> hardLight(backdrop, source)
                "color-dodge" -> when {
                    backdrop == 0.0 -> 0.0
                    source == 1.0 -> 1.0
                    else -> min(1.0, backdrop / (1.0 - source))
                }
                "color-burn" -> when {
                    backdrop == 1.0 -> 1.0
                    source == 0.0 -> 0.0
                    else -> 1.0 - min(1.0, (1.0 - backdrop) / source)
                }
                "soft-light" -> if (source <= 0.5) {
                    backdrop - (1.0 - 2.0 * source) * backdrop * (1.0 - backdrop)
                } else {
                    val curve = if (backdrop <= 0.25) ((16.0 * backdrop - 12.0) * backdrop + 4.0) * backdrop
                    else kotlin.math.sqrt(backdrop)
                    backdrop + (2.0 * source - 1.0) * (curve - backdrop)
                }
                else -> error("Unrecognized SVG blend mode")
            }
            (1.0 - pa) * b + (1.0 - qa) * a + pa * qa * mixed
        }
    }
}

private fun hardLight(backdrop: Double, source: Double): Double =
    if (source <= 0.5) 2.0 * source * backdrop else 1.0 - 2.0 * (1.0 - source) * (1.0 - backdrop)

private fun arithmetic(a: Long, b: Long, shift: Int, k1: Double, k2: Double, k3: Double, k4: Double): Double {
    val p = normalized(a, shift)
    val q = normalized(b, shift)
    return k1 * p * q + k2 * p + k3 * q + k4
}

private fun box(source: LongArray, destination: LongArray, length: Int, size: Int, start: Int, stride: Int) {
    var a = 0L
    var r = 0L
    var g = 0L
    var b = 0L
    for (i in 0 until size) {
        val p = source[i]
        a += channel(p, ALPHA)
        r += channel(p, RED)
        g += channel(p, GREEN)
        b += channel(p, BLUE)
    }
    val round = size / 2
    val count = length - size + 1
    for (i in 0 until count) {
        destination[start + i * stride] = packed(((a + round) / size).toInt(), ((r + round) / size).toInt(),
            ((g + round) / size).toInt(), ((b + round) / size).toInt())
        if (i + 1 == count) break
        val incoming = source[i + size]
        val outgoing = source[i]
        a += channel(incoming, ALPHA) - channel(outgoing, ALPHA)
        r += channel(incoming, RED) - channel(outgoing, RED)
        g += channel(incoming, GREEN) - channel(outgoing, GREEN)
        b += channel(incoming, BLUE) - channel(outgoing, BLUE)
    }
}

private val identityCoefficients = doubleArrayOf(
    1.0, 0.0, 0.0, 0.0, 0.0,
    0.0, 1.0, 0.0, 0.0, 0.0,
    0.0, 0.0, 1.0, 0.0, 0.0,
    0.0, 0.0, 0.0, 1.0, 0.0,
)

private fun colorCoefficients(node: SvgNode): DoubleArray? = when (node["type"]) {
    null, "matrix" -> node["values"]?.let {
        val values = svgNumbers(it)
        if (values.size != 20) return@let null
        DoubleArray(20) { i -> values[i].toDouble() }.takeUnless { matrix -> matrix.contentEquals(identityCoefficients) }
    }
    "saturate" -> node["values"]?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() && it != 1.0 }?.let(::saturationMatrix)
    "hueRotate" -> node["values"]?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() && it % 360.0 != 0.0 }?.let(::hueMatrix)
    "luminanceToAlpha" -> doubleArrayOf(
        0.0, 0.0, 0.0, 0.0, 0.0,
        0.0, 0.0, 0.0, 0.0, 0.0,
        0.0, 0.0, 0.0, 0.0, 0.0,
        0.2125, 0.7154, 0.0721, 0.0, 0.0,
    )
    else -> throw IllegalArgumentException("Invalid SVG color matrix type")
}

private fun saturationMatrix(s: Double) = doubleArrayOf(
    0.213 + 0.787 * s, 0.715 - 0.715 * s, 0.072 - 0.072 * s, 0.0, 0.0,
    0.213 - 0.213 * s, 0.715 + 0.285 * s, 0.072 - 0.072 * s, 0.0, 0.0,
    0.213 - 0.213 * s, 0.715 - 0.715 * s, 0.072 + 0.928 * s, 0.0, 0.0,
    0.0, 0.0, 0.0, 1.0, 0.0,
)

private fun hueMatrix(degrees: Double): DoubleArray {
    val angle = radians(degrees)
    val c = cos(angle)
    val s = sin(angle)
    return doubleArrayOf(
        0.213 + 0.787 * c - 0.213 * s, 0.715 - 0.715 * c - 0.715 * s, 0.072 - 0.072 * c + 0.928 * s, 0.0, 0.0,
        0.213 - 0.213 * c + 0.143 * s, 0.715 + 0.285 * c + 0.140 * s, 0.072 - 0.072 * c - 0.283 * s, 0.0, 0.0,
        0.213 - 0.213 * c - 0.787 * s, 0.715 - 0.715 * c + 0.715 * s, 0.072 + 0.928 * c + 0.072 * s, 0.0, 0.0,
        0.0, 0.0, 0.0, 1.0, 0.0,
    )
}

private fun adjustmentMatrix(function: CssFilter.Adjustment): DoubleArray {
    val t = function.amount
    val u = 1.0 - t
    return when (function.kind) {
        CssFilter.Kind.Brightness -> linearMatrix(t, 0.0)
        CssFilter.Kind.Contrast -> linearMatrix(t, 0.5 * u)
        CssFilter.Kind.Invert -> linearMatrix(1.0 - 2.0 * t, t)
        CssFilter.Kind.Opacity -> identityCoefficients.copyOf().apply { this[18] = t }
        CssFilter.Kind.HueRotate -> hueMatrix(t)
        CssFilter.Kind.Saturate -> saturationMatrix(t)
        CssFilter.Kind.Grayscale -> doubleArrayOf(
            u + 0.2126 * t, 0.7152 * t, 0.0722 * t, 0.0, 0.0,
            0.2126 * t, u + 0.7152 * t, 0.0722 * t, 0.0, 0.0,
            0.2126 * t, 0.7152 * t, u + 0.0722 * t, 0.0, 0.0,
            0.0, 0.0, 0.0, 1.0, 0.0,
        )
        CssFilter.Kind.Sepia -> doubleArrayOf(
            u + 0.393 * t, 0.769 * t, 0.189 * t, 0.0, 0.0,
            0.349 * t, u + 0.686 * t, 0.168 * t, 0.0, 0.0,
            0.272 * t, 0.534 * t, u + 0.131 * t, 0.0, 0.0,
            0.0, 0.0, 0.0, 1.0, 0.0,
        )
    }
}

private fun linearMatrix(slope: Double, bias: Double) = doubleArrayOf(
    slope, 0.0, 0.0, 0.0, bias,
    0.0, slope, 0.0, 0.0, bias,
    0.0, 0.0, slope, 0.0, bias,
    0.0, 0.0, 0.0, 1.0, 0.0,
)

private fun applyMatrix(matrix: DoubleArray, pixel: Long): Long {
    val a = normalized(pixel, ALPHA)
    val r = straight(pixel, RED)
    val g = straight(pixel, GREEN)
    val b = straight(pixel, BLUE)
    return premultiply(matrixRow(matrix, 15, r, g, b, a),
        matrixRow(matrix, 0, r, g, b, a), matrixRow(matrix, 5, r, g, b, a), matrixRow(matrix, 10, r, g, b, a))
}

private fun matrixRow(matrix: DoubleArray, i: Int, r: Double, g: Double, b: Double, a: Double): Double =
    matrix[i] * r + matrix[i + 1] * g + matrix[i + 2] * b + matrix[i + 3] * a + matrix[i + 4]

internal fun isFilterPrimitiveName(name: String): Boolean = filterPrimitiveArity(name) != null

internal fun svgFilterNumber(node: SvgNode, name: String, default: Double = 0.0): Double = number(node, name, default)

internal fun svgFilterPair(node: SvgNode, name: String, default: Double): Pair<Double, Double> = pair(node, name, default)

internal fun svgColorMatrixValues(node: SvgNode): DoubleArray? = colorCoefficients(node)

internal fun cssAdjustmentMatrixDouble(function: CssFilter.Adjustment): DoubleArray = adjustmentMatrix(function)

internal fun svgTransferTable(node: SvgNode, childName: String): ByteArray? {
    val func = node.children.lastOrNull { it.name == childName }?.let(::transferFunction) ?: return null
    return ByteArray(256) { index ->
        (func(index / 255.0).coerceIn(0.0, 1.0) * 255.0).roundToInt().toByte()
    }
}

internal fun svgTransferFuncSpec(node: SvgNode, childName: String): PlatformTransferFunc? {
    val child = node.children.lastOrNull { it.name == childName } ?: return null
    return when (child["type"]) {
        null, "identity" -> null
        "linear" -> {
            val slope = number(child, "slope", 1.0)
            val intercept = number(child, "intercept")
            if (slope == 1.0 && intercept == 0.0) null
            else PlatformTransferFunc.Linear(slope.toFloat(), intercept.toFloat())
        }
        "gamma" -> {
            val amplitude = number(child, "amplitude", 1.0)
            val exponent = number(child, "exponent", 1.0)
            val offset = number(child, "offset")
            if (amplitude == 1.0 && exponent == 1.0 && offset == 0.0) null
            else PlatformTransferFunc.Gamma(amplitude.toFloat(), exponent.toFloat(), offset.toFloat())
        }
        "table", "discrete" -> {
            val values = svgNumbers(child["tableValues"])
            when {
                values.isEmpty() -> null
                values.size == 1 -> PlatformTransferFunc.Linear(0f, values[0])
                else -> PlatformTransferFunc.Table(values.toFloatArray(), discrete = child["type"] == "discrete")
            }
        }
        else -> throw IllegalArgumentException("Invalid SVG component transfer type")
    }
}

internal data class SvgNoiseAxisSpec(val scale: Double, val period: Long, val wrap: Long)

internal fun svgNoiseAxisSpec(frequency: Double, start: Int, size: Int, origin: Double, stitch: Boolean): SvgNoiseAxisSpec {
    val axis = NoiseAxis(frequency, start, size, origin, stitch)
    return SvgNoiseAxisSpec(axis.scale, axis.period, axis.wrap)
}

/**
 * Packs the W3C SVG 1.1 Perlin noise permutation table and 16-bit gradients into a 256×9 opaque ARGB LUT:
 * - Row 0: `lattice[x]` in R channel
 * - Row `1 + 2*c`: 16-bit `gx[c][x]` mapped from `[-1, 1]` to `[0, 65535]` across `(R=hi, G=lo)`
 * - Row `2 + 2*c`: 16-bit `gy[c][x]` mapped from `[-1, 1]` to `[0, 65535]` across `(R=hi, G=lo)`
 * Alpha is always `0xFF` so premultiplied sampling preserves exact RGB bytes.
 */
internal fun buildSvgNoiseLutPixels(seed: Long): IntArray {
    val noise = FilterNoise(seed)
    val pixels = IntArray(NOISE_SIDE * 9)
    for (x in 0 until NOISE_SIDE) {
        pixels[x] = 0xff000000.toInt() or (noise.lattice[x] shl 16)
    }
    for (c in 0 until 4) {
        val rowX = (1 + 2 * c) * NOISE_SIDE
        val rowY = (2 + 2 * c) * NOISE_SIDE
        val gx = noise.gx[c]
        val gy = noise.gy[c]
        for (x in 0 until NOISE_SIDE) {
            val qx = (((gx[x] + 1.0) * 0.5).coerceIn(0.0, 1.0) * 65535.0).roundToInt()
            val qy = (((gy[x] + 1.0) * 0.5).coerceIn(0.0, 1.0) * 65535.0).roundToInt()
            pixels[rowX + x] = 0xff000000.toInt() or ((qx ushr 8) shl 16) or ((qx and 0xff) shl 8)
            pixels[rowY + x] = 0xff000000.toInt() or ((qy ushr 8) shl 16) or ((qy and 0xff) shl 8)
        }
    }
    return pixels
}

internal fun svgSrgbToLinearChannel(c: Double): Double =
    if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

internal fun svgLinearToSrgbChannel(c: Double): Double =
    if (c <= 0.0031308) c * 12.92 else 1.055 * c.pow(1.0 / 2.4) - 0.055

private fun transferFunction(node: SvgNode): ((Double) -> Double)? = when (node["type"]) {
    null, "identity" -> null
    "linear" -> {
        val slope = number(node, "slope", 1.0)
        val intercept = number(node, "intercept")
        if (slope == 1.0 && intercept == 0.0) null else ({ c: Double -> slope * c + intercept })
    }
    "gamma" -> {
        val amplitude = number(node, "amplitude", 1.0)
        val exponent = number(node, "exponent", 1.0)
        val offset = number(node, "offset")
        if (amplitude == 1.0 && exponent == 1.0 && offset == 0.0) null
        else ({ c: Double -> if (amplitude == 0.0) offset else amplitude * c.pow(exponent) + offset })
    }
    "table", "discrete" -> {
        val values = svgNumbers(node["tableValues"])
        when {
            values.isEmpty() -> null
            values.size == 1 -> ({ _: Double -> values[0].toDouble() })
            node["type"] == "discrete" -> ({ c: Double -> values[(c * values.size).toInt().coerceAtMost(values.lastIndex)].toDouble() })
            else -> ({ c: Double ->
                val position = c * values.lastIndex
                val i = position.toInt().coerceAtMost(values.lastIndex - 1)
                values[i] + (values[i + 1].toDouble() - values[i]) * (position - i)
            })
        }
    }
    else -> throw IllegalArgumentException("Invalid SVG component transfer type")
}
