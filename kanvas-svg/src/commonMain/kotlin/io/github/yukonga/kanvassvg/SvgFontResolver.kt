package io.github.yukonga.kanvassvg

/** Supplies encoded OpenType or TrueType fonts for SVG font family names. */
public fun interface SvgFontResolver {
    /**
     * Returns the face for [family], CSS [weight] from 1 to 1000, and [italic], or null if unavailable.
     * The decoded family name preserves its case from the SVG. Match family names without regard to case.
     * `requiredFonts` checks the regular face at weight 400. Bound any reads performed by the resolver.
     */
    public fun resolve(family: String, weight: Int, italic: Boolean): ByteArray?
}

private const val SVG_MAX_FONT_LOOKUPS = 256

internal val svgGenericFontFamilies = setOf("serif", "sans-serif", "monospace", "cursive", "fantasy", "system-ui")

internal class SvgFontResources(
    private val fallback: SvgFontResources?,
    private val load: (String, Int, Boolean) -> SvgResolvedFont?,
) {
    constructor(resolver: SvgFontResolver, maxBytes: Int) : this(null, boundedFontLoader(resolver, maxBytes))

    private data class Key(val family: String, val weight: Int, val italic: Boolean)

    private val faces = HashMap<Key, SvgResolvedFont?>()

    fun hasFamily(family: String): Boolean = resolve(family, 400, false) != null || svgHasFontFamily(family)

    fun resolve(family: SvgFontFamily, weight: Int, italic: Boolean): SvgResolvedFont? =
        resolve(family.name, weight, italic, allowGeneric = family.quoted)

    private fun resolve(family: String, weight: Int, italic: Boolean, allowGeneric: Boolean = true): SvgResolvedFont? {
        if (family.isEmpty()) return null
        val name = family.lowercase()
        if (!allowGeneric && name in svgGenericFontFamilies) return null
        val key = Key(name, weight, italic)
        if (key !in faces && faces.size < SVG_MAX_FONT_LOOKUPS) faces[key] = load(family, weight, italic)
        return faces[key] ?: fallback?.resolve(family, weight, italic, allowGeneric)
    }

    fun close() {
        for (face in faces.values) face?.releaseSvgFont()
        faces.clear()
    }
}

private fun boundedFontLoader(resolver: SvgFontResolver, maxBytes: Int): (String, Int, Boolean) -> SvgResolvedFont? {
    var remaining = maxBytes.coerceAtLeast(0)
    return load@{ family, weight, italic ->
        if (remaining <= 0) return@load null
        val bytes = resolver.resolve(family, weight, italic) ?: return@load null
        if (bytes.size !in 1..remaining) return@load null
        remaining -= bytes.size
        svgLoadFont(bytes, weight, italic)
    }
}

internal expect class SvgResolvedFont

internal expect fun svgLoadFont(bytes: ByteArray, weight: Int, italic: Boolean): SvgResolvedFont?
internal expect fun SvgResolvedFont.releaseSvgFont()
