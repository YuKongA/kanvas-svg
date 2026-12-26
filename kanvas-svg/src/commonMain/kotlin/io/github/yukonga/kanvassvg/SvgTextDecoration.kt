package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Path
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.ceil

internal enum class SvgTextDecorationStyle { Solid, Double, Dotted, Dashed, Wavy }

internal fun svgTextDecorationStyle(value: String?): SvgTextDecorationStyle? = when (value) {
    "solid" -> SvgTextDecorationStyle.Solid
    "double" -> SvgTextDecorationStyle.Double
    "dotted" -> SvgTextDecorationStyle.Dotted
    "dashed" -> SvgTextDecorationStyle.Dashed
    "wavy" -> SvgTextDecorationStyle.Wavy
    else -> null
}

internal fun svgTextDecorationThickness(style: SvgStyle, fontSize: Float, defaultThickness: Float): Float {
    val raw = style["text-decoration-thickness"]?.trim()?.lowercase() ?: return defaultThickness
    return when (raw) {
        "auto", "from-font" -> defaultThickness
        else -> svgLength(raw, fontSize, defaultThickness, fontSize).coerceAtLeast(0f)
    }
}

internal fun svgTextUnderlinePosition(style: SvgStyle, fontSize: Float, defaultPosition: Float): Float {
    val raw = style["text-underline-offset"]?.trim()?.lowercase() ?: return defaultPosition
    if (raw == "auto") return defaultPosition
    return defaultPosition + svgLength(raw, fontSize, 0f, fontSize)
}

internal enum class SvgTextDecorationLine(val doubleOffset: Int) { Underline(0), Overline(-2), StrikeThrough(-1) }

internal class TextDecoration(
    // SVG 2 §11.11 paints the outline with the declaring element's fill and stroke.
    val style: SvgStyle,
    private val line: SvgTextDecorationLine,
    val top: Float,
    val thickness: Float,
    val baseline: Float,
) {
    private val lineStyle = svgTextDecorationStyle(style["text-decoration-style"]) ?: SvgTextDecorationStyle.Solid
    private var patternOrigin = 0f
    private var previousStart = Float.NaN
    private var previousBaseline = Float.NaN
    private var patternWork = SVG_MAX_WORK * 8

    // Keep a pattern aligned across fragments carrying the same decoration on a line.
    fun patternOffset(start: Float, baseline: Float): Double {
        if (baseline != previousBaseline || start < previousStart) patternOrigin = start
        previousStart = start
        previousBaseline = baseline
        return start.toDouble() - patternOrigin
    }

    fun append(path: Path, left: Float, top: Float, right: Float, offset: Double, scale: Float = 1f) {
        if (left >= right || thickness <= 0f) return
        val bottom = top + thickness
        when (lineStyle) {
            SvgTextDecorationStyle.Solid -> path.addRect(left, top, right, bottom, Path.Direction.CW)
            SvgTextDecorationStyle.Double -> {
                val first = top + line.doubleOffset * thickness
                val second = first + 2f * thickness
                path.addRect(left, first, right, first + thickness, Path.Direction.CW)
                path.addRect(left, second, right, second + thickness, Path.Direction.CW)
            }
            SvgTextDecorationStyle.Dotted, SvgTextDecorationStyle.Dashed -> {
                val dot = lineStyle == SvgTextDecorationStyle.Dotted
                val mark = thickness.toDouble() * (if (dot) 1 else 3) / scale
                val period = mark + thickness.toDouble() / scale
                val phase = (offset / scale) % period
                val width = right.toDouble() - left
                val count = patternCount(width, phase, period)
                for (index in 0 until count) {
                    val start = index * period - phase
                    val end = start + mark
                    if (end <= 0.0 || start >= width) continue
                    val x1 = (left + maxOf(0.0, start)).toFloat()
                    val x2 = (left + minOf(width, end)).toFloat()
                    if (x1 >= x2) continue
                    if (dot) {
                        path.addDecorationDot((left + start).toFloat(), top, (left + end).toFloat(), bottom, x1, x2)
                    } else {
                        path.addRect(x1, top, x2, bottom, Path.Direction.CW)
                    }
                }
            }
            SvgTextDecorationStyle.Wavy -> {
                val halfWave = 3.0 * thickness / scale
                val phase = (offset / scale) % (2.0 * halfWave)
                val width = right.toDouble() - left
                val first = if (phase >= halfWave) 1 else 0
                val end = patternCount(width, phase, halfWave)
                val from = ((phase - first * halfWave) / halfWave).toFloat()
                val firstAmplitude = if (first == 0) thickness else -thickness
                path.moveTo(left, top + waveHeight(from) * firstAmplitude)
                for (index in first until end) {
                    val start = index * halfWave - phase
                    val limit = start + halfWave
                    val amplitude = if (index % 2 == 0) thickness else -thickness
                    path.addDecorationWave(left, top, start, halfWave, maxOf(0.0, start), minOf(width, limit), amplitude)
                }
                val last = end - 1
                val to = ((width + phase - last * halfWave) / halfWave).toFloat()
                val lastAmplitude = if (last % 2 == 0) thickness else -thickness
                path.lineTo(right, bottom + waveHeight(to) * lastAmplitude)
                for (index in last downTo first) {
                    val start = index * halfWave - phase
                    val limit = start + halfWave
                    val amplitude = if (index % 2 == 0) thickness else -thickness
                    path.addDecorationWave(left, bottom, start, halfWave, minOf(width, limit), maxOf(0.0, start), amplitude)
                }
                path.close()
            }
        }
    }

    private fun patternCount(width: Double, phase: Double, step: Double): Int {
        val count = ceil((width + phase) / step)
        require(count <= patternWork) { "SVG text decoration work exceeds its limit" }
        patternWork -= count.toInt()
        return count.toInt()
    }
}

internal class TextDecorations(
    val underline: TextDecoration?,
    val overline: TextDecoration?,
    val strike: TextDecoration?,
)

private fun Path.addDecorationDot(left: Float, top: Float, right: Float, bottom: Float, from: Float, to: Float) {
    if (left == from && right == to) {
        addOval(left, top, right, bottom, Path.Direction.CW)
        return
    }
    // Truncate the oval at the fragment boundary while retaining the round sides.
    val diameter = right.toDouble() - left
    fun angle(x: Float): Float = (acos((2.0 * (x.toDouble() - left) / diameter - 1.0).coerceIn(-1.0, 1.0)) * 180.0 / PI).toFloat()
    val start = angle(from)
    val end = angle(to)
    arcTo(left, top, right, bottom, -start, start - end, true)
    arcTo(left, top, right, bottom, end, start - end, false)
    close()
}

private fun waveHeight(fraction: Float): Float = (fraction * fraction * (3f - 2f * fraction) - .5f) * 2f

private fun Path.addDecorationWave(
    left: Float, top: Float, start: Double, halfWave: Double, from: Double, to: Double, amplitude: Float,
) {
    val u = ((from - start) / halfWave).toFloat()
    val v = ((to - start) / halfWave).toFloat()
    val step = (to - from) / 3.0
    val tangent = (v - u) * 4f * amplitude
    val y1 = top + waveHeight(u) * amplitude
    val y2 = top + waveHeight(v) * amplitude
    cubicTo(
        (left + from + step).toFloat(), y1 + u * (1f - u) * tangent,
        (left + to - step).toFloat(), y2 - v * (1f - v) * tangent,
        (left + to).toFloat(), y2,
    )
}
