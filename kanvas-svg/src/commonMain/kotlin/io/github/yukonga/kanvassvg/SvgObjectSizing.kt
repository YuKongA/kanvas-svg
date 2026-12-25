package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.RectF

internal enum class CssObjectFit {
    Fill, Contain, Cover, None, ScaleDown;

    companion object {
        fun parse(value: String?) = when (value?.lowercase()) {
            "fill" -> Fill
            "contain" -> Contain
            "cover" -> Cover
            "none" -> None
            "scale-down" -> ScaleDown
            else -> null
        }
    }
}

internal fun cssObjectPosition(value: String): MaskPosition? = maskPosition(maskTokens(value), cssUnits = true)

/** Natural sizes are independent of the viewport eventually given to the image. */
internal class EmbeddedImageSize(val width: Float?, val height: Float?, ratio: Float?) {
    val ratio = ratio?.takeIf { it > 0f && it.isFinite() }

    // CSS Images 3 §4.3.1: the natural dimensions are used only in the absence of a specified size.
    fun resolve(specifiedWidth: Float?, specifiedHeight: Float?, defaultWidth: Float, defaultHeight: Float): SvgViewport {
        val hasSpecifiedSize = specifiedWidth != null || specifiedHeight != null
        val w = if (hasSpecifiedSize) specifiedWidth else width
        val h = if (hasSpecifiedSize) specifiedHeight else height
        return when {
            w != null -> SvgViewport(w, h ?: ratio?.let { w / it } ?: height ?: defaultHeight)
            h != null -> SvgViewport(ratio?.let { h * it } ?: width ?: defaultWidth, h)
            else -> constrain(defaultWidth, defaultHeight, cover = false)
        }
    }

    fun constrain(width: Float, height: Float, cover: Boolean): SvgViewport {
        val ratio = ratio ?: return SvgViewport(width, height)
        return if ((width.toDouble() > height.toDouble() * ratio) == cover) SvgViewport(width, width / ratio)
        else SvgViewport(height * ratio, height)
    }

    // CSS Images 3 §4.5–4.6: position against the difference between the box and object sizes.
    fun objectRect(box: RectF, fit: CssObjectFit, position: String?, font: Float, viewport: SvgViewport): RectF {
        val width = box.width()
        val height = box.height()
        val size = when (fit) {
            CssObjectFit.Fill -> null
            CssObjectFit.Contain -> constrain(width, height, cover = false)
            CssObjectFit.Cover -> constrain(width, height, cover = true)
            CssObjectFit.None -> resolve(null, null, width, height)
            CssObjectFit.ScaleDown -> {
                val natural = resolve(null, null, width, height)
                val contained = constrain(width, height, cover = false)
                if (natural.width <= contained.width && natural.height <= contained.height) natural else contained
            }
        }
        val freeX = width - (size?.width ?: width)
        val freeY = height - (size?.height ?: height)
        val alignment = position?.takeUnless { it == "50% 50%" }?.let(::cssObjectPosition)
        val dx = alignment?.left(freeX, font, viewport) ?: freeX * 0.5f
        val dy = alignment?.top(freeY, font, viewport) ?: freeY * 0.5f
        if (dx == 0f && dy == 0f && freeX == 0f && freeY == 0f) return box
        val left = box.left + dx
        val top = box.top + dy
        return RectF(left, top, left + (size?.width ?: width), top + (size?.height ?: height))
    }

    fun svgImageRect(box: RectF, aspect: SvgAspectRatio): RectF {
        if (ratio == null || aspect.align == SvgViewportAlignment.None || box.isEmpty) return box
        val size = constrain(box.width(), box.height(), cover = aspect.slice)
        val left = box.left + (box.width() - size.width) * aspect.align.x
        val top = box.top + (box.height() - size.height) * aspect.align.y
        return RectF(left, top, left + size.width, top + size.height)
    }
}
