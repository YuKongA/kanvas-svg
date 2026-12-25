package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Matrix
import io.github.yukonga.kanvassvg.graphics.Paint
import kotlin.math.hypot

internal class StrokeVector(val x: Double, val y: Double) {
    constructor(point: SvgPoint) : this(point.x.toDouble(), point.y.toDouble())
    operator fun plus(v: StrokeVector) = StrokeVector(x + v.x, y + v.y)
    operator fun minus(v: StrokeVector) = StrokeVector(x - v.x, y - v.y)
    operator fun unaryMinus() = StrokeVector(-x, -y)
    operator fun times(factor: Double) = StrokeVector(x * factor, y * factor)
    fun dot(v: StrokeVector) = x * v.x + y * v.y
    fun cross(v: StrokeVector) = x * v.y - y * v.x
    fun length() = hypot(x, y)
    fun right() = StrokeVector(y, -x)
    fun unit(): StrokeVector {
        val size = length()
        return if (size > 0.0) this * (1.0 / size) else Zero
    }
    fun lerp(to: StrokeVector, t: Double) = StrokeVector(x + (to.x - x) * t, y + (to.y - y) * t)

    companion object {
        val Zero = StrokeVector(0.0, 0.0)
        val Horizontal = StrokeVector(1.0, 0.0)
    }
}

internal class StrokeSample(
    val point: StrokeVector, val velocity: StrokeVector, val acceleration: StrokeVector = StrokeVector.Zero,
) {
    val tangent = velocity.unit()
    fun curvature(): Double {
        val speed = velocity.length()
        return if (speed == 0.0) 0.0 else velocity.cross(acceleration) / (speed * speed * speed)
    }

    fun lerp(to: StrokeSample, t: Double) = StrokeSample(point.lerp(to.point, t), tangent.lerp(to.tangent, t))
}

// Keep the authored command boundaries. Native paths do not expose these after conversion,
// and an internal subdivision of a curve must never become a line join.
internal class SvgStrokePath(private val customJoin: Boolean, private val checkCaps: Boolean = false) {
    private class Contour(val start: SvgPoint) {
        val segments = ArrayList<Segment>()
        var closed = false
    }

    private class Segment(
        val start: SvgPoint, val end: SvgPoint, val first: SvgPoint?, val second: SvgPoint?, val arc: SvgArc?,
    )

    private val contours = ArrayList<Contour>()
    private var current: Contour? = null
    private var collapsed = false
    private var foundPoint = false
    private var commands = 0
    var hasContour = false
        private set
    val requiresReplay: Boolean get() = checkCaps && (foundPoint || collapsed)

    fun move() {
        foundPoint = foundPoint || collapsed
        hasContour = false
        collapsed = false
        current = null
    }

    fun segment(
        start: SvgPoint, end: SvgPoint, first: SvgPoint? = null, second: SvgPoint? = null,
        arc: SvgArc? = null, close: Boolean = false,
    ) {
        val zero = start.samePosition(end) && (first == null || start.samePosition(first)) &&
            (second == null || start.samePosition(second))
        if (checkCaps) {
            collapsed = zero && (!hasContour || collapsed)
        } else {
            require(++commands <= SVG_MAX_WORK * 8) { "SVG stroke geometry exceeds limits" }
            val contour = current ?: Contour(start).also { contours.add(it) }
            if (!zero) contour.segments.add(Segment(start, end, first, second, arc))
            contour.closed = close
            current = contour
        }
        hasContour = true
        if (close) move()
    }

    fun rectangle(left: Float, top: Float, right: Float, bottom: Float, rx: Float, ry: Float) {
        if (rx == 0f || ry == 0f) {
            val a = SvgPoint(left, top)
            val b = SvgPoint(right, top)
            val c = SvgPoint(right, bottom)
            val d = SvgPoint(left, bottom)
            segment(a, b)
            segment(b, c)
            segment(c, d)
            segment(d, a, close = true)
            return
        }
        val a = SvgPoint(left + rx, top)
        val b = SvgPoint(right - rx, top)
        val c = SvgPoint(right, top + ry)
        val d = SvgPoint(right, bottom - ry)
        val e = SvgPoint(right - rx, bottom)
        val f = SvgPoint(left + rx, bottom)
        val g = SvgPoint(left, bottom - ry)
        val h = SvgPoint(left, top + ry)
        segment(a, b)
        curve(b, c, rx, ry)
        segment(c, d)
        curve(d, e, rx, ry)
        segment(e, f)
        curve(f, g, rx, ry)
        segment(g, h)
        curve(h, a, rx, ry, close = true)
    }

    fun oval(cx: Float, cy: Float, rx: Float, ry: Float) {
        val right = SvgPoint(cx + rx, cy)
        val left = SvgPoint(cx - rx, cy)
        curve(right, left, rx, ry)
        curve(left, right, rx, ry, close = true)
    }

    private fun curve(start: SvgPoint, end: SvgPoint, rx: Float, ry: Float, close: Boolean = false) {
        val arc = SvgArc(start, end, rx.toDouble(), ry.toDouble(), 0f, largeArc = false, sweep = true)
        segment(start, end, arc = arc, close = close)
    }

    fun needsOutline(dash: SvgStrokeDash?) = !checkCaps &&
        (customJoin || dash?.hasPointDashes == true || contours.any { it.segments.isEmpty() })

    fun outline(paint: Paint, join: String?, dash: SvgStrokeDash?, transform: Matrix, unscaled: Boolean): StrokeOutline {
        val values = FloatArray(9).also(transform::getValues)
        val scale = if (unscaled) 1.0 else maxOf(hypot(values[0], values[3]), hypot(values[1], values[4])).toDouble()
        val output = StrokeOutline(paint, join, dash, 0.0625 / scale.coerceAtLeast(0.001))
        val host = if (unscaled) values else null
        for (contour in contours) {
            if (contour.segments.isEmpty()) {
                output.point(StrokeVector(contour.start).mapPoint(host))
                continue
            }
            output.begin()
            for (segment in contour.segments) {
                val a = StrokeVector(segment.start).mapPoint(host)
                val b = StrokeVector(segment.end).mapPoint(host)
                val arc = segment.arc
                val first = segment.first
                when {
                    arc != null -> output.curve { t ->
                        val sample = arc.strokeSample(segment.start, segment.end, t)
                        if (host == null) sample else StrokeSample(
                            sample.point.mapPoint(host), sample.velocity.mapVector(host), sample.acceleration.mapVector(host),
                        )
                    }
                    first != null -> {
                        val c = StrokeVector(first).mapPoint(host)
                        val d = segment.second?.let { StrokeVector(it).mapPoint(host) }
                        output.curve { t -> bezier(a, c, d, b, t) }
                    }
                    else -> {
                        val velocity = b - a
                        output.edge(StrokeSample(a, velocity), StrokeSample(b, velocity))
                    }
                }
            }
            output.finish(contour.closed)
        }
        return output
    }
}

private fun SvgPoint.samePosition(other: SvgPoint) = x == other.x && y == other.y

private fun StrokeVector.mapPoint(matrix: FloatArray?) = if (matrix == null) this else StrokeVector(
    matrix[0] * x + matrix[1] * y + matrix[2], matrix[3] * x + matrix[4] * y + matrix[5],
)

private fun StrokeVector.mapVector(matrix: FloatArray) = StrokeVector(
    matrix[0] * x + matrix[1] * y, matrix[3] * x + matrix[4] * y,
)

private fun bezier(a: StrokeVector, c: StrokeVector, d: StrokeVector?, b: StrokeVector, t: Double): StrokeSample {
    val p = a.lerp(c, t)
    val q = c.lerp(d ?: b, t)
    val point: StrokeVector
    val velocity: StrokeVector
    val acceleration: StrokeVector
    if (d == null) {
        point = p.lerp(q, t)
        velocity = (q - p) * 2.0
        acceleration = (b - c - (c - a)) * 2.0
    } else {
        val r = d.lerp(b, t)
        val s = p.lerp(q, t)
        val u = q.lerp(r, t)
        point = s.lerp(u, t)
        velocity = (u - s) * 3.0
        acceleration = (r - q - (q - p)) * 6.0
    }
    if (velocity.x != 0.0 || velocity.y != 0.0) return StrokeSample(point, velocity, acceleration)
    // Repeated endpoint controls borrow the first nonzero derivative for direction.
    val direction = when {
        acceleration.x == 0.0 && acceleration.y == 0.0 -> b - a
        t == 1.0 -> -acceleration
        else -> acceleration
    }
    return StrokeSample(point, direction)
}
