package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Matrix
import io.github.yukonga.kanvassvg.graphics.RectF

internal fun elementTransform(
    node: SvgNode,
    style: SvgStyle,
    viewport: SvgViewport,
    bounds: (Boolean) -> RectF?,
): Matrix? {
    val value = (style["transform"] ?: node["transform"])?.takeUnless { it.equals("none", true) } ?: return null
    if (isSvgTransformReference(value)) return null
    return styleTransform(value, style, viewport) {
        when (style["transform-box"]?.lowercase()) {
            "fill-box", "content-box" -> bounds(false)
            "stroke-box", "border-box" -> bounds(true)
            else -> viewport.transformReferenceBox()
        }
    }
}

internal fun svgPaintServerTransform(value: String?, style: SvgStyle, units: SvgViewport): Matrix? {
    if (value == null || value.equals("none", true)) return Matrix()
    if (isSvgTransformReference(value)) return null
    // CSS Transforms §5: the gradientUnits/patternUnits coordinate system defines the reference box.
    val transform = styleTransform(value, style, units) { units.transformReferenceBox() }
    return transform.takeIf { it.invert(Matrix()) }
}

private fun SvgViewport.transformReferenceBox() = RectF(left, top, left + width, top + height)

private inline fun styleTransform(value: String, style: SvgStyle, viewport: SvgViewport, crossinline box: () -> RectF?): Matrix {
    val origin = style["transform-origin"]?.let(::svgTransformOrigin)
    val reference by lazy { box() }
    val font = svgLength(style["font-size"], 16f, 16f)
    val depth = origin?.z?.let { svgLength(it, 0f, fontSize = font, viewport = viewport) } ?: 0f
    val matrix = svgTransform(value, font, depth, viewport) { vertical ->
        val box = reference
        (if (vertical) box?.height() else box?.width()) ?: 0f
    }
    if (origin == null) return matrix
    val box = reference ?: return matrix
    val x = box.left + svgLength(origin.x, box.width(), fontSize = font, viewport = viewport)
    val y = box.top + svgLength(origin.y, box.height(), fontSize = font, viewport = viewport)
    matrix.preTranslate(-x, -y)
    matrix.postTranslate(x, y)
    return matrix
}

private val originWhitespace = Regex("[ \\t\\r\\n\\u000c]+")

internal class SvgTransformOrigin(val x: String, val y: String, val z: String?)

internal fun svgTransformOrigin(value: String): SvgTransformOrigin? {
    val tokens = value.lowercase().trim().split(originWhitespace, limit = 4)
    if (tokens.size > 3) return null
    val first = tokens[0]
    val second = tokens.getOrNull(1) ?: "center"
    val z = tokens.getOrNull(2)
    if (z != null && (z.endsWith('%') || svgLength(z, 0f, Float.NaN).isNaN())) return null
    val swap = first == "top" || first == "bottom" || second == "left" || second == "right"
    val x = originCoordinate(if (swap) second else first, "left", "right") ?: return null
    val y = originCoordinate(if (swap) first else second, "top", "bottom") ?: return null
    return SvgTransformOrigin(x, y, z)
}

private fun originCoordinate(token: String, start: String, end: String): String? = when (token) {
    start -> "0%"
    "center" -> "50%"
    end -> "100%"
    else -> token.takeIf { !svgLength(it, 1f, Float.NaN).isNaN() }
}
