package io.github.yukonga.kanvassvg.graphics

import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Path as SkPath
import org.jetbrains.skia.PathBuilder
import org.jetbrains.skia.PathDirection
import org.jetbrains.skia.PathFillMode
import org.jetbrains.skia.PathOp
import org.jetbrains.skia.Rect as SkRect
import org.jetbrains.skia.impl.use

internal actual class Path(native: SkPath?) {
    actual constructor() : this(null)

    private var snapshot: SkPath? = native
    private var builder: PathBuilder? = null

    internal val native: SkPath
        get() {
            snapshot?.let { return it }
            val path = builder?.use { it.detach() } ?: SkPath()
            builder = null
            snapshot = path
            return path
        }

    private fun edit(): PathBuilder {
        val edited = builder ?: (snapshot?.let(::PathBuilder) ?: PathBuilder()).also { builder = it }
        snapshot?.close()
        snapshot = null
        return edited
    }

    private fun replace(path: SkPath) {
        snapshot?.close()
        builder?.close()
        snapshot = path
        builder = null
    }

    actual val isEmpty: Boolean get() = native.isEmpty
    actual var fillType: FillType
        get() = FillType.valueOf(native.fillMode.name)
        set(value) {
            val fill = PathFillMode.valueOf(value.name)
            val path = snapshot
            if (path == null) edit().setFillType(fill)
            else path.fillMode = fill
        }

    actual fun moveTo(x: Float, y: Float) { edit().moveTo(x, y) }
    actual fun lineTo(x: Float, y: Float) { edit().lineTo(x, y) }
    actual fun quadTo(x1: Float, y1: Float, x2: Float, y2: Float) { edit().quadTo(x1, y1, x2, y2) }
    actual fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
        edit().cubicTo(x1, y1, x2, y2, x3, y3)
    }

    actual fun arcTo(left: Float, top: Float, right: Float, bottom: Float, start: Float, sweep: Float, forceMoveTo: Boolean) {
        edit().arcTo(left, top, right, bottom, start, sweep, forceMoveTo)
    }

    actual fun addRect(left: Float, top: Float, right: Float, bottom: Float, direction: Direction) {
        edit().addRect(left, top, right, bottom, direction.skia)
    }

    actual fun addOval(left: Float, top: Float, right: Float, bottom: Float, direction: Direction) {
        edit().addOval(left, top, right, bottom, direction.skia)
    }

    actual fun addPath(path: Path, matrix: Matrix) {
        val source = path.native
        if (path === this) replace(PathBuilder(source).use { it.addPath(source, matrix.native).detach() })
        else edit().addPath(source, matrix.native)
    }

    actual fun close() { edit().closePath() }
    actual fun reset() { edit().reset() }

    actual fun measuredLength(): Double {
        val measure = org.jetbrains.skia.PathMeasure(native)
        try {
            var length = 0.0
            do { length += measure.length } while (measure.nextContour())
            return length
        } finally {
            measure.close()
        }
    }

    actual fun computeStrokeBounds(paint: Paint, bounds: RectF) {
        val outline = org.jetbrains.skia.PathUtils.fillPathWithPaint(native, paint.native)
        try {
            val rect = outline.computeTightBounds()
            bounds.set(rect.left, rect.top, rect.right, rect.bottom)
        } finally {
            outline.close()
        }
    }

    actual fun computeBounds(bounds: RectF, exact: Boolean) {
        val path = native
        if (path.pointsCount <= 1) {
            bounds.setEmpty()
        } else {
            val rect = if (exact) path.computeTightBounds() else path.bounds
            bounds.set(rect.left, rect.top, rect.right, rect.bottom)
        }
    }

    actual fun transform(matrix: Matrix) { edit().transform(matrix.native) }

    actual fun transform(matrix: Matrix, destination: Path) {
        if (destination === this) transform(matrix)
        else destination.replace(PathBuilder(native).use { it.transform(matrix.native).detach() })
    }

    actual fun op(other: Path, op: Op): Boolean {
        val result = SkPath.makeCombining(native, other.native, PathOp.valueOf(op.name)) ?: return false
        replace(result)
        return true
    }

    actual enum class Direction { CW }
    actual enum class FillType { WINDING, EVEN_ODD }
    actual enum class Op { INTERSECT, UNION, DIFFERENCE }
}

private val Path.Direction.skia: PathDirection get() = when (this) {
    Path.Direction.CW -> PathDirection.CLOCKWISE
}

internal actual class Matrix(internal var native: Matrix33) {
    actual constructor() : this(Matrix33.IDENTITY)
    actual constructor(other: Matrix) : this(other.native)

    actual fun setScale(sx: Float, sy: Float) { native = Matrix33.makeScale(sx, sy) }
    actual fun setTranslate(dx: Float, dy: Float) { native = Matrix33.makeTranslate(dx, dy) }

    actual fun setValues(values: FloatArray) {
        native = Matrix33(
            values[0], values[1], values[2],
            values[3], values[4], values[5],
            values[6], values[7], values[8],
        )
    }

    actual fun getValues(values: FloatArray) { native.mat.copyInto(values) }

    // Android pre-concatenation multiplies on the right of the current matrix.
    actual fun preConcat(other: Matrix) { native = native.makeConcat(other.native) }
    actual fun postConcat(other: Matrix) { native = other.native.makeConcat(native) }
    actual fun preTranslate(dx: Float, dy: Float) { native = native.makeConcat(Matrix33.makeTranslate(dx, dy)) }
    actual fun postTranslate(dx: Float, dy: Float) { native = Matrix33.makeTranslate(dx, dy).makeConcat(native) }
    actual fun preScale(sx: Float, sy: Float) { native = native.makePreScale(sx, sy) }
    actual fun preRotate(degrees: Float) { native = native.makeConcat(Matrix33.makeRotate(degrees)) }
    actual fun preRotate(degrees: Float, px: Float, py: Float) {
        native = native.makeConcat(Matrix33.makeRotate(degrees, px, py))
    }

    actual fun preSkew(sx: Float, sy: Float) { native = native.makeConcat(Matrix33.makeSkew(sx, sy)) }

    actual fun mapPoints(points: FloatArray) = mapPairs(points, vectors = false)
    actual fun mapVectors(vectors: FloatArray) = mapPairs(vectors, vectors = true)

    private fun mapPairs(points: FloatArray, vectors: Boolean) {
        val m = native.mat
        val perspective = m[6] != 0f || m[7] != 0f || m[8] != 1f
        val tx = if (vectors && !perspective) 0f else m[2]
        val ty = if (vectors && !perspective) 0f else m[5]
        val originX = if (vectors && perspective && m[8] != 0f) tx / m[8] else 0f
        val originY = if (vectors && perspective && m[8] != 0f) ty / m[8] else 0f
        for (index in points.indices step 2) {
            val x = points[index]
            val y = points[index + 1]
            val w = m[6] * x + m[7] * y + m[8]
            val scale = if (!perspective) 1f else if (w != 0f) 1f / w else 0f
            points[index] = (m[0] * x + m[1] * y + tx) * scale - originX
            points[index + 1] = (m[3] * x + m[4] * y + ty) * scale - originY
        }
    }

    actual fun mapRect(rect: RectF) {
        val m = native.mat
        val left = rect.left
        val top = rect.top
        val right = rect.right
        val bottom = rect.bottom
        if (m[6] == 0f && m[7] == 0f && m[8] == 1f) {
            val minX = minOf(m[0] * left, m[0] * right) + minOf(m[1] * top, m[1] * bottom) + m[2]
            val maxX = maxOf(m[0] * left, m[0] * right) + maxOf(m[1] * top, m[1] * bottom) + m[2]
            val minY = minOf(m[3] * left, m[3] * right) + minOf(m[4] * top, m[4] * bottom) + m[5]
            val maxY = maxOf(m[3] * left, m[3] * right) + maxOf(m[4] * top, m[4] * bottom) + m[5]
            rect.set(minX, minY, maxX, maxY)
        } else {
            val points = floatArrayOf(left, top, right, top, right, bottom, left, bottom)
            mapPoints(points)
            rect.set(
                minOf(minOf(points[0], points[2]), minOf(points[4], points[6])),
                minOf(minOf(points[1], points[3]), minOf(points[5], points[7])),
                maxOf(maxOf(points[0], points[2]), maxOf(points[4], points[6])),
                maxOf(maxOf(points[1], points[3]), maxOf(points[5], points[7])),
            )
        }
    }

    actual fun invert(inverse: Matrix): Boolean {
        val m = native.mat
        val a = m[0].toDouble()
        val b = m[1].toDouble()
        val c = m[2].toDouble()
        val d = m[3].toDouble()
        val e = m[4].toDouble()
        val f = m[5].toDouble()
        val g = m[6].toDouble()
        val h = m[7].toDouble()
        val i = m[8].toDouble()
        val p = e * i - f * h
        val q = f * g - d * i
        val r = d * h - e * g
        val determinant = a * p + b * q + c * r
        if (determinant == 0.0 || !determinant.isFinite()) return false
        val scale = 1.0 / determinant
        val result = Matrix33(
            (p * scale).toFloat(), ((c * h - b * i) * scale).toFloat(), ((b * f - c * e) * scale).toFloat(),
            (q * scale).toFloat(), ((a * i - c * g) * scale).toFloat(), ((c * d - a * f) * scale).toFloat(),
            (r * scale).toFloat(), ((b * g - a * h) * scale).toFloat(), ((a * e - b * d) * scale).toFloat(),
        )
        if (!result.mat.all(Float::isFinite)) return false
        inverse.native = result
        return true
    }
}

internal actual data class RectF actual constructor(
    actual var left: Float,
    actual var top: Float,
    actual var right: Float,
    actual var bottom: Float,
) {
    actual constructor() : this(0f, 0f, 0f, 0f)
    actual constructor(other: RectF) : this(other.left, other.top, other.right, other.bottom)
    actual constructor(other: Rect) : this(other.left.toFloat(), other.top.toFloat(), other.right.toFloat(), other.bottom.toFloat())
    internal constructor(native: SkRect) : this(native.left, native.top, native.right, native.bottom)

    internal val native: SkRect get() = SkRect(left, top, right, bottom)
    actual val isEmpty: Boolean get() = left >= right || top >= bottom

    actual fun width(): Float = right - left
    actual fun height(): Float = bottom - top

    actual fun set(left: Float, top: Float, right: Float, bottom: Float) {
        this.left = left
        this.top = top
        this.right = right
        this.bottom = bottom
    }

    actual fun setEmpty() = set(0f, 0f, 0f, 0f)
    actual fun offset(dx: Float, dy: Float) = set(left + dx, top + dy, right + dx, bottom + dy)
    actual fun inset(dx: Float, dy: Float) = set(left + dx, top + dy, right - dx, bottom - dy)

    actual fun union(other: RectF) {
        if (other.isEmpty) return
        if (isEmpty) set(other.left, other.top, other.right, other.bottom)
        else set(minOf(left, other.left), minOf(top, other.top), maxOf(right, other.right), maxOf(bottom, other.bottom))
    }

    actual fun intersect(other: RectF): Boolean = intersect(other.left, other.top, other.right, other.bottom)

    actual fun intersect(left: Float, top: Float, right: Float, bottom: Float): Boolean {
        if (this.left >= right || this.right <= left || this.top >= bottom || this.bottom <= top) return false
        set(maxOf(this.left, left), maxOf(this.top, top), minOf(this.right, right), minOf(this.bottom, bottom))
        return true
    }
}
