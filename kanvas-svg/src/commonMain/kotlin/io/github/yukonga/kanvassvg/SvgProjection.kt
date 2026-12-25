package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Matrix
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Compose in 3D before projecting the SVG plane. CSS matrix3d() uses column-major order. */
internal class SvgProjection {
    private var product = DoubleArray(16).apply { for (i in 0..3) this[5 * i] = 1.0 }
    private var scratch = DoubleArray(16)
    private val operation = DoubleArray(16)

    private fun multiply() {
        for (column in 0..3) for (row in 0..3) {
            var value = 0.0
            for (k in 0..3) value += product[4 * k + row] * operation[4 * column + k]
            scratch[4 * column + row] = value
        }
        val previous = product
        product = scratch
        scratch = previous
    }

    fun appendPlane(matrix: Matrix, values: FloatArray) {
        matrix.getValues(values)
        operation.fill(0.0)
        operation[0] = values[0].toDouble()
        operation[1] = values[3].toDouble()
        operation[4] = values[1].toDouble()
        operation[5] = values[4].toDouble()
        operation[10] = 1.0
        operation[12] = values[2].toDouble()
        operation[13] = values[5].toDouble()
        operation[15] = 1.0
        multiply()
        matrix.setScale(1f, 1f)
    }

    fun append(name: String, args: FloatArray, size: Int) {
        operation.fill(0.0)
        for (i in 0..3) operation[5 * i] = 1.0
        val first = args[0].toDouble()
        when (name) {
            "matrix3d" -> {
                require(size == 16)
                for (i in operation.indices) operation[i] = args[i].toDouble()
            }
            "translate3d", "scale3d" -> {
                require(size == 3)
                for (i in 0..2) operation[if (name == "translate3d") 12 + i else 5 * i] = args[i].toDouble()
            }
            "translatez", "scalez", "perspective" -> {
                require(size == 1)
                when (name) {
                    "translatez" -> operation[14] = first
                    "scalez" -> operation[10] = first
                    else -> {
                        require(first >= 0.0)
                        operation[11] = -1.0 / first.coerceAtLeast(1.0)
                    }
                }
            }
            "rotatex", "rotatey", "rotatez" -> {
                require(size == 1)
                rotate(if (name == "rotatex") 1.0 else 0.0, if (name == "rotatey") 1.0 else 0.0,
                    if (name == "rotatez") 1.0 else 0.0, first)
            }
            "rotate3d" -> {
                require(size == 4)
                rotate(first, args[1].toDouble(), args[2].toDouble(), args[3].toDouble())
            }
            else -> throw IllegalArgumentException("Unknown SVG transform $name")
        }
        multiply()
    }

    private fun rotate(a: Double, b: Double, c: Double, degrees: Double) {
        val length = sqrt(a * a + b * b + c * c)
        if (length == 0.0) return
        val x = a / length
        val y = b / length
        val z = c / length
        val radians = degrees % 360 * PI / 180
        val s = sin(radians)
        val co = cos(radians)
        val t = 1 - co
        operation[0] = t * x * x + co
        operation[1] = t * x * y + s * z
        operation[2] = t * x * z - s * y
        operation[4] = t * x * y - s * z
        operation[5] = t * y * y + co
        operation[6] = t * y * z + s * x
        operation[8] = t * x * z + s * y
        operation[9] = t * y * z - s * x
        operation[10] = t * z * z + co
    }

    fun project(matrix: Matrix, values: FloatArray, originZ: Float) {
        appendPlane(matrix, values)
        for (row in 0..2) {
            val i = if (row == 2) 3 else row
            values[3 * row] = product[i].toFloat()
            values[3 * row + 1] = product[i + 4].toFloat()
            values[3 * row + 2] = (product[i + 12] - originZ * product[i + 8]).toFloat()
        }
        matrix.setValues(values)
    }
}
