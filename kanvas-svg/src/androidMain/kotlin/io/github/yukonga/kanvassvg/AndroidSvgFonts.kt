package io.github.yukonga.kanvassvg

import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.graphics.fonts.FontStyle
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Locale

internal actual typealias SvgResolvedFont = Typeface

internal actual fun svgLoadFont(bytes: ByteArray, weight: Int, italic: Boolean): SvgResolvedFont? = try {
    val buffer = ByteBuffer.allocateDirect(bytes.size)
    buffer.put(bytes).rewind()
    val family = FontFamily.Builder(Font.Builder(buffer).build()).build()
    val slant = if (italic) FontStyle.FONT_SLANT_ITALIC else FontStyle.FONT_SLANT_UPRIGHT
    Typeface.CustomFallbackBuilder(family).setStyle(FontStyle(weight, slant)).build()
} catch (_: IOException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

// Android owns the native Typeface and its backing buffer through their Java references.
internal actual fun SvgResolvedFont.releaseSvgFont() = Unit

internal fun textTypeface(family: String?, weight: Int, italic: Boolean, resources: SvgFontResources?): Typeface {
    var genericAliasFallback: Typeface? = null
    for (candidate in family?.let(::svgFontFamilies).orEmpty()) {
        textTypeface(candidate, weight, italic, resources)?.let { return it }
        if (!candidate.quoted && genericAliasFallback == null) {
            val lower = candidate.name.lowercase(Locale.ROOT)
            if (lower == "arial" || lower == "helvetica") genericAliasFallback = Typeface.create(Typeface.SANS_SERIF, weight, italic)
        }
    }
    return genericAliasFallback ?: Typeface.create(Typeface.DEFAULT, weight, italic)
}

internal fun textTypeface(candidate: SvgFontFamily, weight: Int, italic: Boolean, resources: SvgFontResources?): Typeface? {
    resources?.resolve(candidate, weight, italic)?.let { return it }
    val name = candidate.name.lowercase(Locale.ROOT)
    val system = if (candidate.quoted) namedTypeface(name) else when (name) {
        "sans-serif", "system-ui" -> Typeface.SANS_SERIF
        "serif" -> Typeface.SERIF
        "monospace" -> Typeface.MONOSPACE
        else -> namedTypeface(name)
    }
    return system?.let { Typeface.create(it, weight, italic) }
}

internal actual fun svgHasFontFamily(family: String): Boolean = namedTypeface(family.lowercase(Locale.ROOT)) != null

private val defaultSansAliasNames = setOf("sans-serif", "roboto")

private fun namedTypeface(name: String): Typeface? {
    val typeface = Typeface.create(name, Typeface.NORMAL)
    if (typeface != Typeface.DEFAULT) return typeface
    return if (name in defaultSansAliasNames) Typeface.SANS_SERIF else null
}
