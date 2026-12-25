package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Paint
import io.github.yukonga.kanvassvg.graphics.Path
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// Each swept strip, cap and join winds clockwise. Filling the collection once avoids
// seams and double application of stroke opacity, including under a paint server.
internal class StrokeOutline(
    paint: Paint, private val join: String?, private val dash: SvgStrokeDash?, private val tolerance: Double,
) {
    val path = Path()
    private val radius = paint.strokeWidth * 0.5
    private val limit = paint.strokeMiter.toDouble()
    private val cap = paint.strokeCap
    private var work = SVG_MAX_WORK * 8
    val expansionCost: Int get() = (SVG_MAX_WORK * 8 - work) / 128
    private var first: StrokeSample? = null
    private var previous: StrokeSample? = null
    private var atStart = true
    private var dashEndedAtVertex = false
    private var index = 0
    private var remaining = 0.0

    fun begin() {
        first = null
        previous = null
        atStart = true
        dashEndedAtVertex = false
        index = dash?.initialIndex ?: 0
        remaining = dash?.initialRemaining ?: Double.POSITIVE_INFINITY
    }

    fun point(origin: StrokeVector) {
        require(--work >= 0) { "SVG stroke caps exceed limits" }
        if (dash == null || dash.startsWithCap) dot(origin, StrokeVector.Horizontal)
    }

    fun finish(closed: Boolean) {
        val a = first
        val b = previous
        if (closed && a != null && b != null) {
            corner(b, a)
        } else {
            if (a != null) cap(a.point, -a.tangent)
            if (b != null) cap(b.point, b.tangent)
        }
    }

    fun curve(sample: (Double) -> StrokeSample) {
        subdivide(sample, 0.0, 1.0, sample(0.0), sample(1.0), 0)
    }

    private fun subdivide(
        sample: (Double) -> StrokeSample, start: Double, end: Double, a: StrokeSample, b: StrokeSample, depth: Int,
    ) {
        require(--work >= 0) { "SVG stroke curve exceeds limits" }
        val t = (start + end) * 0.5
        val m = sample(t)
        // Test both offsets as well as the centerline. The tangent check catches inflections
        // whose middle lands exactly on the chord, including S-shaped cubics.
        val chord = b.point - a.point
        val deviation = (m.point - a.point.lerp(b.point, 0.5)).length()
        val normalError = (m.tangent - a.tangent.lerp(b.tangent, 0.5)).length() * radius
        if (depth < 16 && (deviation + normalError > tolerance ||
                a.tangent.dot(m.tangent) < 0.98 || b.tangent.dot(m.tangent) < 0.98 ||
                abs(chord.cross(m.tangent)) > tolerance * 4.0)) {
            subdivide(sample, start, t, a, m, depth + 1)
            subdivide(sample, t, end, m, b, depth + 1)
        } else edge(a, b)
    }

    fun edge(a: StrokeSample, b: StrokeSample) {
        val length = (b.point - a.point).length()
        if (length == 0.0) return
        // Defer an end cap at a vertex until we know whether this is the closing edge.
        if (dashEndedAtVertex) {
            previous?.let { cap(it.point, it.tangent) }
            previous = null
            dashEndedAtVertex = false
        }
        var offset = 0.0
        var from = a
        while (offset < length) {
            require(--work >= 0) { "SVG stroke dashing exceeds limits" }
            val endsHere = remaining <= length - offset
            val end = if (endsHere) offset + remaining else length
            val to = if (end >= length) b else if (end == offset) from else a.lerp(b, end / length)
            if (index % 2 == 0) {
                if (end == offset) dot(from.point, from.tangent) else {
                    val prior = previous
                    when {
                        prior != null -> if (prior !== from) corner(prior, from)
                        atStart -> first = from
                        else -> cap(from.point, -from.tangent)
                    }
                    strip(from, to)
                    dashEndedAtVertex = endsHere && end >= length
                    if (endsHere && !dashEndedAtVertex) {
                        cap(to.point, to.tangent)
                        previous = null
                    } else previous = to
                }
            }
            if (end > offset) atStart = false
            if (endsHere && dash != null) {
                index = (index + 1) % dash.intervals.size
                remaining = if (dash.infiniteGap) Double.POSITIVE_INFINITY else dash.intervals[index].toDouble()
            } else remaining -= end - offset
            offset = end
            from = to
        }
    }

    private fun strip(from: StrokeSample, to: StrokeSample) {
        val a = from.point
        val b = to.point
        val u = from.tangent.right() * radius
        val v = to.tangent.right() * radius
        val determinant = u.cross(v)
        if (determinant != 0.0) {
            val chord = b - a
            val s = chord.cross(v) / determinant
            val t = chord.cross(u) / determinant
            if (abs(s) < 1.0 && abs(t) < 1.0) {
                // When the radius exceeds the local radius of curvature the strip folds
                // over itself. Wind both lobes positively so neighbouring strips cannot cancel.
                val crossing = a + u * s
                path.move(crossing)
                path.line(if (determinant > 0.0) a + u else b + v)
                path.line(if (determinant > 0.0) b + v else a + u)
                path.close()
                path.move(crossing)
                path.line(if (determinant > 0.0) a - u else b - v)
                path.line(if (determinant > 0.0) b - v else a - u)
                path.close()
                return
            }
        }
        path.move(a + u)
        path.line(b + v)
        path.line(b - v)
        path.line(a - u)
        path.close()
    }

    private fun dot(center: StrokeVector, tangent: StrokeVector) {
        if (cap == Paint.Cap.SQUARE) {
            val delta = tangent * radius
            square(center - delta, delta * 2.0, delta.right())
        } else if (cap == Paint.Cap.ROUND) circle(center)
    }

    private fun cap(center: StrokeVector, outward: StrokeVector) {
        when (cap) {
            Paint.Cap.ROUND -> circle(center)
            Paint.Cap.SQUARE -> {
                val delta = outward * radius
                square(center, delta, delta.right())
            }
            else -> Unit
        }
    }

    private fun square(p: StrokeVector, delta: StrokeVector, normal: StrokeVector) {
        path.move(p + normal)
        path.line(p + delta + normal)
        path.line(p + delta - normal)
        path.line(p - normal)
        path.close()
    }

    private fun circle(p: StrokeVector) {
        path.addOval((p.x - radius).strokeCoordinate(), (p.y - radius).strokeCoordinate(),
            (p.x + radius).strokeCoordinate(), (p.y + radius).strokeCoordinate(), Path.Direction.CW)
    }

    private fun corner(before: StrokeSample, after: StrokeSample) {
        val incoming = before.tangent
        val outgoing = after.tangent
        val turn = incoming.cross(outgoing)
        if (abs(turn) < 1e-10 && incoming.dot(outgoing) > 0.0) return
        val p = before.point
        if (join == "round") {
            circle(p)
            return
        }
        // Reverse negative turns so all joins have the same winding. Work locally in
        // half stroke widths, with P at the origin and A, B on the outer stroke edges.
        val u = if (turn < 0.0) -outgoing else incoming
        val v = if (turn < 0.0) -incoming else outgoing
        val a = u.right()
        val b = v.right()
        val bisector = (u - v).unit()
        path.move(p)
        path.line(p + a * radius)
        if (join != "bevel") {
            val curved = join == "arcs" && arcs(p, a, b, bisector,
                radius * if (turn < 0.0) -after.curvature() else before.curvature(),
                radius * if (turn < 0.0) -before.curvature() else after.curvature(),
            )
            if (!curved) {
                val projection = a.dot(bisector)
                if (projection * limit >= 1.0) {
                    path.line(p + bisector * (radius / projection))
                } else if (join == "miter-clip" || join == "arcs") {
                    val distance = (limit - projection) / u.dot(bisector)
                    path.line(p + (a + u * distance) * radius)
                    path.line(p + (b - v * distance) * radius)
                }
            }
        }
        path.line(p + b * radius)
        path.close()
    }

    // An offset osculating circle at A satisfies k(|X|² - 1) + 2(A·X - 1) = 0,
    // including the straight-line case k = 0. Eliminating |X|² gives the radical axis.
    private fun arcs(p: StrokeVector, a: StrokeVector, b: StrokeVector, bisector: StrokeVector, ka: Double, kb: Double): Boolean {
        if (ka == 0.0 && kb == 0.0 || ka == -1.0 || kb == -1.0) return false
        val normal = a * kb - b * ka
        val norm = normal.length()
        if (norm == 0.0 || !norm.isFinite()) return false
        val base = normal * ((kb - ka) / (norm * norm))
        val direction = normal.right() * (1.0 / norm)
        val k = if (abs(ka) > abs(kb)) ka else kb
        val edge = if (abs(ka) > abs(kb)) a else b
        val linear = edge.dot(direction)
        val constant = k * (base.dot(base) - 1.0) + 2.0 * (edge.dot(base) - 1.0)
        val discriminant = linear * linear - k * constant
        if (discriminant < 0.0 || !discriminant.isFinite()) return false
        val divisor = -linear - if (linear < 0.0) -sqrt(discriminant) else sqrt(discriminant)
        val tip = if (divisor == 0.0) base else base + direction * (constant / divisor)
        if (tip.dot(bisector) <= 0.0 || !tip.length().isFinite()) return false

        // The arcs miter length follows the circle starting along the bisector and ending
        // at the intersection. Its tangent at the limit is the clipping plane's normal.
        val cross = bisector.cross(tip)
        val angle = 2.0 * atan2(cross, bisector.dot(tip))
        val curvature = 2.0 * cross / tip.dot(tip)
        val clipped = if (abs(angle) < 1e-9) tip.length() > limit else angle / curvature > limit
        val sweep = if (clipped) curvature * limit else 0.0
        val clip = if (clipped) bisector * cos(sweep) - bisector.right() * sin(sweep) else null
        val distance = if (clipped && curvature != 0.0) sin(sweep) / curvature else limit
        var last = a
        fun add(next: StrokeVector) {
            require(--work >= 0) { "SVG arcs join exceeds limits" }
            if (clip == null) path.line(p + next * radius) else {
                val start = last.dot(clip) - distance
                val end = next.dot(clip) - distance
                if ((start > 0.0) != (end > 0.0)) path.line(p + last.lerp(next, start / (start - end)) * radius)
                if (end <= 0.0) path.line(p + next * radius)
            }
            last = next
        }
        arcEdge(a, tip, ka, reverse = false, ::add)
        arcEdge(b, tip, kb, reverse = true, ::add)
        return true
    }

    private inline fun arcEdge(a: StrokeVector, tip: StrokeVector, k: Double, reverse: Boolean, add: (StrokeVector) -> Unit) {
        if (k != 0.0) {
            val r = 1.0 + 1.0 / k
            val angle = atan2(a.cross(tip) / r, 1.0 + (a.dot(tip) - 1.0) / r)
            val count = ceil(abs(angle) * sqrt(abs(r) * radius / (8.0 * tolerance))).toInt().coerceIn(1, 128)
            for (i in 1 until count) {
                val theta = angle * (if (reverse) count - i else i) / count
                val halfSin = sin(theta * 0.5)
                add(a * (1.0 - 2.0 * r * halfSin * halfSin) - a.right() * (sin(theta) * r))
            }
        }
        add(if (reverse) a else tip)
    }
}

private fun Double.strokeCoordinate(): Float {
    val coordinate = toFloat()
    require(coordinate.isFinite()) { "SVG stroke exceeds the coordinate range" }
    return coordinate
}

private fun Path.move(v: StrokeVector) = moveTo(v.x.strokeCoordinate(), v.y.strokeCoordinate())
private fun Path.line(v: StrokeVector) = lineTo(v.x.strokeCoordinate(), v.y.strokeCoordinate())
