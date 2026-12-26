package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Bitmap
import io.github.yukonga.kanvassvg.graphics.Canvas
import io.github.yukonga.kanvassvg.graphics.Color
import io.github.yukonga.kanvassvg.graphics.LinearGradient
import io.github.yukonga.kanvassvg.graphics.Matrix
import io.github.yukonga.kanvassvg.graphics.Paint
import io.github.yukonga.kanvassvg.graphics.RadialGradient
import io.github.yukonga.kanvassvg.graphics.RectF
import io.github.yukonga.kanvassvg.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun interface MaskGradient {
    fun draw(canvas: Canvas, rect: RectF, viewport: SvgViewport, font: Float, style: SvgStyle, allocate: (Int, Int) -> Bitmap)
}

private class MaskStop(val color: String, val offset: String?)
private class GradientAxis(val x: Float, val y: Float, val dx: Float, val dy: Float, val radial: Boolean)
private typealias MaskAxis = (RectF, Float, SvgViewport) -> GradientAxis

internal fun maskGradient(value: String): MaskGradient? {
    val open = value.indexOf('(')
    if (open < 0 || !value.endsWith(')')) return null
    val name = value.substring(0, open).lowercase()
    val parts = maskList(value.substring(open + 1, value.lastIndex)) ?: return null
    if (name == "conic-gradient" || name == "repeating-conic-gradient") {
        return conicGradient(parts, repeating = name == "repeating-conic-gradient")
    }
    val radial = when (name) {
        "linear-gradient", "repeating-linear-gradient" -> false
        "radial-gradient", "repeating-radial-gradient" -> true
        else -> return null
    }
    val head = maskTokens(parts.first())
    if (head.isEmpty()) return null
    val hasPrelude = svgColor(head.first()) == null
    val interpolation = if (hasPrelude) head.indexOf("in") else -1
    val colorSpace = if (interpolation >= 0) head.getOrNull(interpolation + 1) ?: return null else "srgb"
    if (colorSpace != "srgb" && colorSpace != "srgb-linear") return null
    val prelude = when {
        interpolation >= 0 -> head.take(interpolation) + head.drop(interpolation + 2)
        hasPrelude -> head
        else -> emptyList()
    }
    val axis = (if (radial) radialAxis(prelude) else linearAxis(prelude)) ?: return null
    val stops = ArrayList<MaskStop>()
    for (i in (if (hasPrelude) 1 else 0) until parts.size) {
        val tokens = maskTokens(parts[i])
        if (tokens.size !in 1..3 || svgColor(tokens[0]) == null) return null
        if (tokens.size == 1) stops.add(MaskStop(tokens[0], null))
        for (j in 1 until tokens.size) {
            if (!validGeometryLength(tokens[j], nonNegative = false)) return null
            stops.add(MaskStop(tokens[0], tokens[j]))
        }
    }
    if (stops.size < 2) return null
    val spread = if (name.startsWith("repeating-")) Shader.TileMode.REPEAT else Shader.TileMode.CLAMP
    return MaskGradient { canvas, rect, viewport, font, style, _ ->
        val line = axis(rect, font, viewport)
        val current = maskCurrentColor(style)
        val colors = IntArray(stops.size) { requireNotNull(svgColor(stops[it].color, current, style.darkMode)) }
        val length = if (line.radial) line.dx else hypot(line.dx, line.dy)
        val offsets = FloatArray(stops.size)
        var previous = 0
        // Clamp decreasing stops and distribute runs of unspecified stops between their neighbors.
        for (i in stops.indices) {
            val token = stops[i].offset
            if (token == null && i != 0 && i != stops.lastIndex) continue
            val position = svgLength(token, length, if (i == 0) 0f else length, font, viewport)
            offsets[i] = if (i == 0) position else maxOf(position, offsets[previous])
            for (j in previous + 1 until i) {
                offsets[j] = offsets[previous] + (offsets[i] - offsets[previous]) * (j - previous) / (i - previous)
            }
            previous = i
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = line.shader(colors, offsets, length, spread, colorSpace == "srgb-linear")
        canvas.drawRect(rect.left, rect.top, rect.right, rect.bottom, paint)
    }
}

private class ConicStop(val color: String?, val offset: Double?)

private val conicRectangularSpaces = setOf("srgb", "srgb-linear", "oklab")
private val conicPolarSpaces = setOf("hsl", "hwb", "oklch")
private val conicHueMethods = setOf("shorter", "longer", "increasing", "decreasing")
private const val fullTurn = 2 * PI

private fun conicAngle(token: String, percentage: Boolean): Double? {
    if (token.endsWith(')')) return cssDimensionMath(token) { value, unit -> angleTurns(value, unit, percentage) }
    val unit = when {
        token.endsWith("turn") -> "turn"
        token.endsWith("grad") -> "grad"
        token.endsWith("rad") -> "rad"
        token.endsWith("deg") -> "deg"
        token.endsWith('%') -> "%"
        else -> return cssNumericValue(token)?.takeIf { it == 0.0 }
    }
    val value = cssNumericValue(token.dropLast(unit.length)) ?: return null
    return angleTurns(value, unit, percentage)
}

private fun angleTurns(value: Double, unit: String, percentage: Boolean): Double? = when (unit) {
    "turn" -> value
    "grad" -> value / 400.0
    "rad" -> value / fullTurn
    "deg" -> value / 360.0
    "%" -> if (percentage) value / 100.0 else null
    else -> null
}

private fun conicGradient(parts: List<String>, repeating: Boolean): MaskGradient? {
    val head = maskTokens(parts.first())
    val first = head.firstOrNull() ?: return null
    val hasPrelude = svgColor(first) == null
    var rotation = 0.0
    var center: MaskPosition? = null
    var colorSpace = "srgb"
    var hueMethod: String? = null
    if (hasPrelude) {
        val interpolation = head.indexOf("in")
        var end = interpolation
        if (interpolation >= 0) {
            colorSpace = head.getOrNull(++end) ?: return null
            when (colorSpace) {
                in conicRectangularSpaces -> end++
                in conicPolarSpaces -> {
                    end++
                    if (head.getOrNull(end) in conicHueMethods) {
                        hueMethod = head[end++]
                        if (head.getOrNull(end++) != "hue") return null
                    }
                }
                else -> return null
            }
            // The geometry and interpolation clauses may be in either order, each as a unit.
            if (interpolation != 0 && end != head.size) return null
        }
        val geometry = when (interpolation) {
            -1 -> head
            0 -> head.subList(end, head.size)
            else -> head.subList(0, interpolation)
        }
        var index = 0
        if (geometry.firstOrNull() == "from") {
            rotation = conicAngle(geometry.getOrNull(1) ?: return null, percentage = false)?.mod(1.0) ?: return null
            index = 2
        }
        if (index < geometry.size) {
            if (geometry[index++] != "at") return null
            center = maskPosition(geometry.subList(index, geometry.size), cssUnits = true) ?: return null
        }
    }

    val stops = ArrayList<ConicStop>()
    for (index in (if (hasPrelude) 1 else 0) until parts.size) {
        val tokens = maskTokens(parts[index])
        val token = tokens.firstOrNull() ?: return null
        if (svgColor(token) == null) {
            if (tokens.size != 1 || stops.lastOrNull()?.color == null || index == parts.lastIndex) return null
            stops.add(ConicStop(null, conicAngle(token, percentage = true) ?: return null))
        } else {
            if (tokens.size > 3) return null
            if (tokens.size == 1) stops.add(ConicStop(token, null))
            for (i in 1 until tokens.size) {
                stops.add(ConicStop(token, conicAngle(tokens[i], percentage = true) ?: return null))
            }
        }
    }
    if (stops.isEmpty()) return null
    if (stops.size == 1) {
        val color = requireNotNull(stops.first().color)
        return MaskGradient { canvas, rect, _, _, style, _ ->
            drawGradientColor(canvas, rect, requireNotNull(svgColor(color, maskCurrentColor(style), style.darkMode)))
        }
    }
    if (stops.any { it.color != null && it.color.substringBefore('(') in modernConicColors } && "in" !in head) colorSpace = "oklab"

    val positions = DoubleArray(stops.size)
    var previous = 0
    // CSS Images §3.5.3 applies the same ordering to color stops and transition hints.
    for (i in stops.indices) {
        val raw = stops[i].offset ?: when (i) {
            0 -> 0.0
            stops.lastIndex -> 1.0
            else -> continue
        }
        val start = positions[previous]
        val end = if (i == 0) raw else maxOf(raw, start)
        for (j in previous + 1 until i) {
            val fraction = (j - previous).toDouble() / (i - previous)
            positions[j] = start * (1 - fraction) + end * fraction
        }
        positions[i] = end
        previous = i
    }
    val stopColors = ArrayList<String>()
    val offsets = DoubleArray(stops.count { it.color != null })
    val powers = DoubleArray(offsets.size) { 1.0 }
    for (i in stops.indices) {
        val color = stops[i].color
        if (color == null) {
            val start = positions[i - 1]
            val end = positions[i + 1]
            if (end > start) {
                val hint = stopFraction(positions[i], start, end)
                powers[stopColors.size] = when (hint) {
                    0.0 -> 0.0
                    1.0 -> Double.POSITIVE_INFINITY
                    else -> ln(0.5) / ln(hint)
                }
            }
        } else {
            offsets[stopColors.size] = positions[i]
            stopColors.add(color)
        }
    }
    return MaskGradient { canvas, rect, viewport, font, style, allocate ->
        val x = rect.left + (center?.left(rect.width(), font, viewport) ?: rect.width() / 2f)
        val y = rect.top + (center?.top(rect.height(), font, viewport) ?: rect.height() / 2f)
        val current = maskCurrentColor(style)
        val colors = IntArray(stopColors.size) { requireNotNull(svgColor(stopColors[it], current, style.darkMode)) }
        val ramp = ConicRamp(colors, offsets, powers, colorSpace, hueMethod, rotation, repeating)
        drawConicRamp(canvas, rect, x, y, ramp, allocate)
    }
}

private val modernConicColors = setOf("color", "color-mix", "lab", "lch", "oklab", "oklch")

private fun maskCurrentColor(style: SvgStyle): Int = svgColor(style["color"], darkMode = style.darkMode) ?: Color.BLACK

private fun drawGradientColor(canvas: Canvas, rect: RectF, color: Int) {
    canvas.drawRect(rect.left, rect.top, rect.right, rect.bottom, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
}

private class ConicRamp(
    private val colors: IntArray, private val offsets: DoubleArray, private val powers: DoubleArray,
    private val space: String, private val hue: String?, private val rotation: Double, private val repeating: Boolean,
) {
    private val span = offsets.last() - offsets.first()
    private val precomputed: Array<MixChannels>? =
        if (space == "srgb") null else Array(colors.size) { precomputeMixChannels(colors[it], space) }

    fun solidColor(maxCircumference: Double): Int? {
        if (hue != "longer" && colors.all { it == colors[0] }) return colors[0]
        if (!repeating || span * maxCircumference >= 1.0) return null
        // An unresolved period uses its premultiplied sRGBA average (CSS Images §3.4).
        var alpha = 0.0
        var red = 0.0
        var green = 0.0
        var blue = 0.0
        for (i in colors.indices) {
            val left = if (i == 0) 0.0 else intervalWeight(i)
            val right = if (i == colors.lastIndex) 0.0 else intervalWeight(i + 1)
            val weight = (left + right) * Color.alpha(colors[i])
            alpha += weight
            red += weight * Color.red(colors[i])
            green += weight * Color.green(colors[i])
            blue += weight * Color.blue(colors[i])
        }
        return if (alpha == 0.0) Color.TRANSPARENT else Color.argb(
            alpha.roundToInt(), (red / alpha).roundToInt(), (green / alpha).roundToInt(), (blue / alpha).roundToInt(),
        )
    }

    private fun intervalWeight(i: Int): Double =
        if (span == 0.0) 0.5 / colors.lastIndex else 0.5 * ((offsets[i] - offsets[i - 1]) / span)

    fun color(x: Double, y: Double): Int {
        val angle = if (x == 0.0 && y == 0.0) 0.0 else atan2(x, -y) / fullTurn
        if (!angle.isFinite()) return Color.TRANSPARENT
        val turn = (angle - rotation).mod(1.0)
        val position = if (repeating && span.isFinite()) offsets.first() + (turn - offsets.first()).mod(span) else turn
        if (position < offsets.first()) return colors.first()
        if (position >= offsets.last()) return colors.last()
        // The last of coincident stops starts the interval on the clockwise side of the edge.
        var low = 0
        var high = offsets.lastIndex
        while (high - low > 1) {
            val middle = (low + high) ushr 1
            if (offsets[middle] > position) high = middle else low = middle
        }
        val first = colors[low]
        val second = colors[high]
        if (first == second && hue != "longer") return first
        val start = offsets[low]
        val end = offsets[high]
        if (position == start) return first
        val progress = stopFraction(position, start, end)
        val power = powers[high]
        val amount = if (power == 1.0) progress else progress.pow(power)
        return if (space == "srgb") mixMaskSrgb(first, second, amount)
        else requireNotNull(
            svgMixPrecomputed(
                space, hue, Color.alpha(first), Color.alpha(second),
                requireNotNull(precomputed)[low], precomputed[high], 1 - amount, amount,
            ),
        )
    }
}

private fun stopFraction(position: Double, start: Double, end: Double): Double =
    if ((end - start).isFinite()) (position - start) / (end - start)
    else (position * 0.5 - start * 0.5) / (end * 0.5 - start * 0.5)

private fun mixMaskSrgb(first: Int, second: Int, amount: Double): Int {
    val left = (1 - amount) * Color.alpha(first)
    val right = amount * Color.alpha(second)
    val alpha = left + right
    if (alpha == 0.0) return Color.TRANSPARENT
    fun channel(a: Int, b: Int): Int = ((left * a + right * b) / alpha).roundToInt()
    return Color.argb(alpha.roundToInt(), channel(Color.red(first), Color.red(second)),
        channel(Color.green(first), Color.green(second)), channel(Color.blue(first), Color.blue(second)))
}

private fun drawConicRamp(
    canvas: Canvas, rect: RectF, x: Float, y: Float, ramp: ConicRamp, allocate: (Int, Int) -> Bitmap,
) {
    val matrix = Matrix().also(canvas::getMatrix)
    val inverse = Matrix()
    if (!matrix.invert(inverse)) return
    val bounds = RectF(rect).also(matrix::mapRect)
    val clip = RectF(canvas.clipBounds).also(matrix::mapRect)
    if (!bounds.intersect(clip) || !bounds.intersect(0f, 0f, canvas.width.toFloat(), canvas.height.toFloat())) return
    val left = floor(bounds.left).toInt()
    val top = floor(bounds.top).toInt()
    val width = ceil(bounds.right).toInt() - left
    val height = ceil(bounds.bottom).toInt() - top
    if (width <= 0 || height <= 0) return
    val values = FloatArray(9).also(matrix::getValues)
    val circumference = if (values[6] == 0f && values[7] == 0f && values[8] == 1f) {
        val radius = hypot(maxOf(abs(rect.left.toDouble() - x), abs(rect.right.toDouble() - x)),
            maxOf(abs(rect.top.toDouble() - y), abs(rect.bottom.toDouble() - y)))
        // The Frobenius norm bounds the maximum stretching of an angular period on screen.
        val scale = hypot(hypot(values[0].toDouble(), values[1].toDouble()), hypot(values[3].toDouble(), values[4].toDouble()))
        fullTurn * radius * scale
    } else Double.POSITIVE_INFINITY
    ramp.solidColor(circumference)?.let {
        drawGradientColor(canvas, rect, it)
        return
    }
    val bitmap = allocate(width, height)
    try {
        // Sample in device space and map back to the tile so transformed directions stay correct.
        val stripHeight = minOf(64, height)
        val points = FloatArray(width * 2)
        val pixels = IntArray(width * stripHeight)
        var yRow = 0
        while (yRow < height) {
            val rows = minOf(stripHeight, height - yRow)
            for (r in 0 until rows) {
                val row = yRow + r
                for (col in 0 until width) {
                    points[2 * col] = left + col + 0.5f
                    points[2 * col + 1] = top + row + 0.5f
                }
                inverse.mapPoints(points)
                val rowOffset = r * width
                for (col in 0 until width) {
                    pixels[rowOffset + col] = ramp.color(points[2 * col].toDouble() - x, points[2 * col + 1].toDouble() - y)
                }
            }
            bitmap.setPixels(pixels, 0, width, 0, yRow, width, rows)
            yRow += rows
        }
        val save = canvas.save()
        try {
            canvas.clipRect(rect)
            canvas.setMatrix(null)
            canvas.drawBitmap(bitmap, left.toFloat(), top.toFloat(), Paint())
        } finally {
            canvas.restoreToCount(save)
        }
    } finally {
        bitmap.recycle()
    }
}

private fun GradientAxis.shader(
    colors: IntArray, offsets: FloatArray, length: Float, spread: Shader.TileMode, linearRgb: Boolean,
): Shader {
    var rampColors = colors
    var rampOffsets = offsets
    if (radial && rampOffsets.first() < 0f) {
        if (spread == Shader.TileMode.REPEAT) {
            val span = rampOffsets.last() - rampOffsets.first()
            if (span > 0f && span.isFinite()) {
                val shift = (kotlin.math.ceil((-rampOffsets.first() / span).toDouble()) * span).toFloat()
                if (shift.isFinite()) {
                    rampOffsets = FloatArray(rampOffsets.size) { rampOffsets[it] + shift }
                }
            }
        } else {
            if (rampOffsets.last() <= 0f) return solidGradient(rampColors.last())
            val firstPositive = rampOffsets.indexOfFirst { it > 0f }
            if (firstPositive > 0) {
                val prev = firstPositive - 1
                val prevPos = rampOffsets[prev]
                val nextPos = rampOffsets[firstPositive]
                val zeroColor = if (prevPos == 0f) rampColors[prev] else {
                    val t = (-prevPos / (nextPos - prevPos)).toDouble().coerceIn(0.0, 1.0)
                    interpolateStopColor(rampColors[prev], rampColors[firstPositive], t, linearRgb)
                }
                val kept = rampColors.size - firstPositive + 1
                rampColors = IntArray(kept) { if (it == 0) zeroColor else rampColors[firstPositive + it - 1] }
                rampOffsets = FloatArray(kept) { if (it == 0) 0f else rampOffsets[firstPositive + it - 1] }
            }
        }
    }
    // Preserve a hard transition such as black 50%, transparent 50% on a non-repeating gradient.
    val start = when {
        spread == Shader.TileMode.REPEAT -> if (radial) maxOf(0f, rampOffsets.first()) else rampOffsets.first()
        radial -> 0f
        else -> minOf(0f, rampOffsets.first())
    }
    val end = if (spread == Shader.TileMode.CLAMP) maxOf(length, rampOffsets.last()) else rampOffsets.last()
    if (end <= start || length <= 0f || !length.isFinite() || !(end - start).isFinite()) return solidGradient(rampColors.last())
    val normalized = FloatArray(rampOffsets.size) { ((rampOffsets[it] - start) / (end - start)).coerceIn(0f, 1f) }
    if (!radial) {
        val from = start / length
        val to = end / length
        val create = { ink: IntArray, positions: FloatArray ->
            LinearGradient(x + dx * from, y + dy * from, x + dx * to, y + dy * to, ink, positions, spread)
        }
        return if (linearRgb) linearRgbShader(rampColors, normalized, create) else create(rampColors, normalized)
    }
    if (dy <= 0f || !dy.isFinite()) return solidGradient(rampColors.last())
    val create = { ink: IntArray, positions: FloatArray ->
        if (start == 0f) RadialGradient(0f, 0f, end, ink, positions, spread)
        else RadialGradient(0f, 0f, start, 0f, 0f, end, ink, positions, spread)
    }
    val shader = if (linearRgb) linearRgbShader(rampColors, normalized, create) else create(rampColors, normalized)
    shader.setLocalMatrix(Matrix().apply {
        preTranslate(x, y)
        preScale(1f, dy / dx)
    })
    return shader
}

private fun interpolateStopColor(first: Int, second: Int, t: Double, linearRgb: Boolean): Int {
    val a0 = Color.alpha(first) / 255.0
    val a1 = Color.alpha(second) / 255.0
    val a = a0 + (a1 - a0) * t
    if (a <= 0.0) return Color.TRANSPARENT
    fun decode(channel: Int): Double {
        val v = channel / 255.0
        return if (!linearRgb) v else if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }
    fun encode(value: Double): Int {
        val v = if (!linearRgb) value else if (value <= 0.0031308) value * 12.92 else 1.055 * value.pow(1.0 / 2.4) - 0.055
        return (v.coerceIn(0.0, 1.0) * 255.0).roundToInt()
    }
    val r = (decode(Color.red(first)) * a0 + (decode(Color.red(second)) * a1 - decode(Color.red(first)) * a0) * t) / a
    val g = (decode(Color.green(first)) * a0 + (decode(Color.green(second)) * a1 - decode(Color.green(first)) * a0) * t) / a
    val b = (decode(Color.blue(first)) * a0 + (decode(Color.blue(second)) * a1 - decode(Color.blue(first)) * a0) * t) / a
    return Color.argb((a.coerceIn(0.0, 1.0) * 255.0).roundToInt(), encode(r), encode(g), encode(b))
}

private fun linearAxis(words: List<String>): MaskAxis? {
    var horizontal = 0f
    var vertical = 0f
    val angle = when {
        words.isEmpty() -> PI
        words.size == 1 -> (svgAngleDegrees(words[0]) ?: return null) * PI / 180.0
        words[0] == "to" && words.size <= 3 -> {
            for (i in 1 until words.size) when (words[i]) {
                "left", "right" -> {
                    if (horizontal != 0f) return null
                    horizontal = if (words[i] == "left") -1f else 1f
                }
                "top", "bottom" -> {
                    if (vertical != 0f) return null
                    vertical = if (words[i] == "top") -1f else 1f
                }
                else -> return null
            }
            null
        }
        else -> return null
    }
    return { rect, _, _ ->
        val w = rect.width()
        val h = rect.height()
        // Corner directions are perpendicular to the other diagonal.
        val x = if (angle != null) sin(angle).toFloat() else horizontal * h
        val y = if (angle != null) -cos(angle).toFloat() else vertical * w
        val scale = (abs(x) * w + abs(y) * h) / (x * x + y * y)
        val dx = x * scale
        val dy = y * scale
        GradientAxis(rect.left + (w - dx) * 0.5f, rect.top + (h - dy) * 0.5f, dx, dy, false)
    }
}

private fun radialAxis(words: List<String>): MaskAxis? {
    val at = words.indexOf("at")
    val center = if (at < 0) null else maskPosition(words.subList(at + 1, words.size)) ?: return null
    val shape = if (at < 0) words else words.subList(0, at)
    var circle: Boolean? = null
    var extent: String? = null
    val sizes = ArrayList<String>(2)
    for (word in shape) when (word) {
        "circle", "ellipse" -> {
            if (circle != null) return null
            circle = word == "circle"
        }
        "closest-side", "closest-corner", "farthest-side", "farthest-corner" -> {
            if (extent != null || sizes.isNotEmpty()) return null
            extent = word
        }
        else -> {
            if (extent != null || sizes.size == 2 || !validGeometryLength(word, nonNegative = true)) return null
            sizes.add(word)
        }
    }
    if (sizes.size == 1 && (circle == false || sizes[0].endsWith('%')) || sizes.size == 2 && circle == true) return null
    val closest = extent?.startsWith("closest") == true
    val corner = extent?.endsWith("corner") != false
    return { rect, font, viewport ->
        val w = rect.width()
        val h = rect.height()
        val x = center?.left(w, font, viewport) ?: w / 2f
        val y = center?.top(h, font, viewport) ?: h / 2f
        fun side(a: Float, b: Float) = if (closest) minOf(abs(a), abs(b)) else maxOf(abs(a), abs(b))
        var rx = side(x, w - x)
        var ry = side(y, h - y)
        when {
            sizes.isNotEmpty() -> {
                rx = svgLength(sizes[0], w, fontSize = font, viewport = viewport)
                ry = if (sizes.size == 1) rx else svgLength(sizes[1], h, fontSize = font, viewport = viewport)
            }
            circle == true -> {
                rx = if (corner) hypot(rx, ry) else side(rx, ry)
                ry = rx
            }
            corner -> {
                rx *= 1.41421356f
                ry *= 1.41421356f
            }
        }
        GradientAxis(rect.left + x, rect.top + y, rx, ry, true)
    }
}
