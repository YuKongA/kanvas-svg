package io.github.yukonga.kanvassvg

import org.jetbrains.skia.Data
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontEdging
import org.jetbrains.skia.FontFeature
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontSlant
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.FontVariation
import org.jetbrains.skia.FontWidth
import org.jetbrains.skia.ManagedString
import org.jetbrains.skia.Point
import org.jetbrains.skia.Typeface
import org.jetbrains.skia.impl.use
import org.jetbrains.skia.shaper.FontMgrRunIterator
import org.jetbrains.skia.shaper.HbIcuScriptRunIterator
import org.jetbrains.skia.shaper.RunHandler
import org.jetbrains.skia.shaper.RunInfo
import org.jetbrains.skia.shaper.Shaper
import org.jetbrains.skia.shaper.ShapingOptions
import org.jetbrains.skia.shaper.TrivialBidiRunIterator
import org.jetbrains.skia.shaper.TrivialLanguageRunIterator

private const val MAX_TEXT_FONT_SIZE = 16_384f

private val sansFamilies = arrayOf<String?>("sans-serif", "Arial", "Helvetica", "Roboto")
private val serifFamilies = arrayOf<String?>("serif", "Times New Roman", "Times")
private val monospaceFamilies = arrayOf<String?>("monospace", "Consolas", "Menlo", "Courier New")

internal actual fun svgHasFontFamily(family: String): Boolean =
    FontMgr.default.matchFamilyStyle(family, FontStyle.NORMAL)?.use { it.familyName.equals(family, ignoreCase = true) } == true

internal actual typealias SvgResolvedFont = Typeface

internal actual fun svgLoadFont(bytes: ByteArray, weight: Int, italic: Boolean): SvgResolvedFont? =
    Data.makeFromBytes(bytes).use { FontMgr.default.makeFromData(it) }

internal actual fun SvgResolvedFont.releaseSvgFont() = close()

internal data class SkikoTextFont(
    private val family: String?,
    val size: Float,
    private val weight: Int,
    private val width: Int,
    private val stretchPercent: Float,
    private val slant: FontSlant,
    private val obliqueSkew: Float?,
    private val geometricPrecision: Boolean,
    private val optimizeSpeed: Boolean,
    val sizeAdjust: SvgFontSizeAdjust?,
    val letterSpacing: Float,
    val wordSpacing: Float,
    val kerning: Float?,
    val features: SvgFontFeatures,
    private val variations: Map<String, Float>,
) {
    constructor(
        style: SvgStyle, size: Float = svgLength(style["font-size"], 16f, 16f),
        kerning: Float? = if (style["font-kerning"] == "none") 0f else {
            svgLength(style["kerning"], size, Float.NaN, size).takeUnless(Float::isNaN)
        },
    ) : this(
        family = style["font-family"],
        size = size,
        weight = when (val value = style["font-weight"]) {
            "bold", "bolder" -> 700
            "lighter" -> 300
            else -> value?.toIntOrNull()?.coerceIn(1, 1000) ?: 400
        },
        width = skikoFontWidth(style["font-stretch"]),
        stretchPercent = svgFontStretchPercent(style["font-stretch"]),
        slant = when (style["font-style"]) {
            "italic" -> FontSlant.ITALIC
            "oblique" -> FontSlant.OBLIQUE
            else -> FontSlant.UPRIGHT
        },
        obliqueSkew = style.explicitObliqueSkew(),
        geometricPrecision = style["text-rendering"].equals("geometricPrecision", ignoreCase = true),
        optimizeSpeed = style["text-rendering"].equals("optimizeSpeed", ignoreCase = true),
        sizeAdjust = svgFontSizeAdjust(style["font-size-adjust"]),
        letterSpacing = svgLength(style["letter-spacing"], size, fontSize = size),
        wordSpacing = svgLength(style["word-spacing"], size, fontSize = size),
        kerning = kerning,
        features = SvgFontFeatures(style, explicitKerning = kerning != null),
        variations = style["font-variation-settings"]?.let(::svgFontVariations).orEmpty(),
    )

    fun makeFont(resources: SvgFontResources?): Font {
        require(size in 0f..MAX_TEXT_FONT_SIZE) { "SVG text font size exceeds its limit" }
        val manager = FontMgr.default
        val requested = FontStyle.NORMAL.withWeight(weight).withWidth(width).withSlant(slant)
        for (candidate in family?.let(::svgFontFamilies).orEmpty()) {
            makeFont(candidate, resources)?.let { return it }
        }
        val fallback = manager.matchFamiliesStyle(sansFamilies, requested)
            ?: manager.legacyMakeTypeface("", requested)
            ?: manager.takeIf { it.familiesCount > 0 }?.makeStyleSet(0)?.use { it.matchStyle(requested) }
            ?: throw IllegalArgumentException("No usable font is available for SVG text")
        return fallback.use { makeFont(it) }
    }

    fun makeFont(candidate: SvgFontFamily, resources: SvgFontResources?): Font? {
        val name = candidate.name
        if (name.isEmpty()) return null
        resources?.resolve(candidate, weight, slant != FontSlant.UPRIGHT)?.let { return makeFont(it) }
        val manager = FontMgr.default
        val requested = FontStyle.NORMAL.withWeight(weight).withWidth(width).withSlant(slant)
        val face = if (candidate.quoted) manager.matchFamilyStyle(name, requested) else when (name.lowercase()) {
            "sans-serif", "system-ui" -> manager.matchFamiliesStyle(sansFamilies, requested)
            "serif" -> manager.matchFamiliesStyle(serifFamilies, requested)
            "monospace" -> manager.matchFamiliesStyle(monospaceFamilies, requested)
            else -> manager.matchFamilyStyle(name, requested)
        }
        return face?.use { makeFont(it) }
    }

    private fun makeFont(face: Typeface): Font {
        val axes = face.variationAxes
        if (axes == null || (variations.isEmpty() && weight == 400 && stretchPercent == 100f && slant == FontSlant.UPRIGHT)) {
            return makeFont(face, emptyList())
        }
        val hasItalAxis = axes.any { it.tag == "ital" }
        val coordinates = axes.mapNotNull { axis ->
            val explicit = variations[axis.tag]
            val value = when {
                explicit != null -> explicit
                axis.tag == "wght" && weight != 400 -> weight.toFloat()
                axis.tag == "wdth" && stretchPercent != 100f -> stretchPercent
                axis.tag == "ital" && slant == FontSlant.ITALIC -> 1f
                axis.tag == "slnt" && (slant == FontSlant.OBLIQUE || slant == FontSlant.ITALIC && !hasItalAxis) -> -14f
                else -> null
            }
            value?.let { FontVariation(axis._tag, it.coerceIn(axis.minValue, axis.maxValue)) }
        }
        if (coordinates.isEmpty()) return makeFont(face, emptyList())
        val varied = try {
            face.makeClone(coordinates.toTypedArray())
        } catch (_: IllegalArgumentException) {
            return makeFont(face, emptyList())
        }
        return varied.use { makeFont(it, coordinates) }
    }

    private fun makeFont(face: Typeface, coordinates: List<FontVariation>): Font {
        val adjustedSize = if (sizeAdjust?.ratio != null && size != 0f) {
            Font(face, 1024f).use { probe ->
                probe.isLinearMetrics = true
                val metric = when (sizeAdjust.metric) {
                    SvgFontMetric.ExHeight -> kotlin.math.abs(probe.metrics.xHeight)
                    SvgFontMetric.CapHeight -> kotlin.math.abs(probe.metrics.capHeight)
                    SvgFontMetric.ChWidth -> probe.measureTextWidth("0")
                    SvgFontMetric.IcWidth -> if (probe.getStringGlyphs("水")[0] == 0.toShort()) probe.size else probe.measureTextWidth("水")
                    SvgFontMetric.IcHeight -> probe.size
                }
                sizeAdjust.usedSize(size, metric / probe.size, MAX_TEXT_FONT_SIZE)
            }
        } else size
        return Font(face, adjustedSize).apply {
            edging = if (optimizeSpeed) FontEdging.ALIAS else FontEdging.ANTI_ALIAS
            isSubpixel = !optimizeSpeed
            isLinearMetrics = geometricPrecision
            setBitmapsEmbedded(true)
            val selected = face.fontStyle
            isEmboldened = weight >= 600 && selected.weight.value < 600 && coordinates.none { it.tag == "wght" }
            if (coordinates.none { it.tag == "slnt" || it.tag == "ital" }) {
                if (obliqueSkew != null) skewX = obliqueSkew
                else if (slant != FontSlant.UPRIGHT && selected.slant == FontSlant.UPRIGHT) skewX = -0.25f
            }
        }
    }
}

internal fun skikoFontWidth(value: String?): Int {
    val pct = svgFontStretchPercent(value)
    return when {
        pct <= 56.25f -> FontWidth.ULTRA_CONDENSED
        pct <= 68.75f -> FontWidth.EXTRA_CONDENSED
        pct <= 81.25f -> FontWidth.CONDENSED
        pct <= 93.75f -> FontWidth.SEMI_CONDENSED
        pct <= 106.25f -> FontWidth.NORMAL
        pct <= 118.75f -> FontWidth.SEMI_EXPANDED
        pct <= 137.5f -> FontWidth.EXPANDED
        pct <= 175f -> FontWidth.EXTRA_EXPANDED
        else -> FontWidth.ULTRA_EXPANDED
    }.value
}

internal class SkikoGlyphRun(
    val font: Font,
    val glyphs: ShortArray,
    val positions: Array<Point?>,
    val clusters: IntArray,
    val begin: Int,
    val end: Int,
    val advance: Float,
) {
    private var color: Boolean? = null

    fun isColor(cache: MutableMap<Int, Boolean>): Boolean = color ?: (font.typeface?.use { face ->
        cache.getOrPut(face.uniqueId) {
            face.tableTags.any { it == "CBDT" || it == "sbix" || it == "COLR" || it == "SVG " }
        }
    } == true).also { color = it }
}

/** Keep each directional span intact while HarfBuzz resolves joining, marks and ligatures. */
internal fun Shaper.shapeSvgSpan(
    content: String,
    font: Font,
    level: Int,
    features: Map<String, Int>,
    destination: MutableList<SkikoGlyphRun>,
    language: String?,
) {
    // The native iterator already selects the platform default manager. Passing it explicitly
    // through the Skiko 0.156.1 JVM binding misinterprets its native pointer as a JNI reference.
    val options = if (features.isEmpty()) ShapingOptions.DEFAULT else {
        ShapingOptions.DEFAULT.withFeatures(features.map { (tag, value) -> FontFeature(tag, value) }.toTypedArray())
    }
    val handler = object : RunHandler {
        override fun beginLine() = Unit
        override fun runInfo(info: RunInfo?) = Unit
        override fun commitRunInfo() = Unit
        override fun runOffset(info: RunInfo?): Point = Point.ZERO
        override fun commitLine() = Unit

        override fun commitRun(info: RunInfo?, glyphs: ShortArray?, positions: Array<Point?>?, clusters: IntArray?) {
            if (info == null || glyphs == null || positions == null || clusters == null) return
            require(info.advanceX.isFinite()) { "Invalid SVG text advance" }
            destination.add(SkikoGlyphRun(info.font, glyphs, positions, clusters, info.rangeBegin, info.rangeEnd, info.advanceX))
        }
    }
    ManagedString(content).use { text ->
        FontMgrRunIterator(text, false, font, options).use { fonts ->
            HbIcuScriptRunIterator(text, false).use { scripts ->
                shape(
                    text, fonts, TrivialBidiRunIterator(content, level), scripts,
                    TrivialLanguageRunIterator(content, language?.takeIf(String::isNotEmpty) ?: "und"),
                    options, Float.POSITIVE_INFINITY, handler,
                )
            }
        }
    }
}

/** Skiko 0.156 returns UTF-16 from JVM RunHandler and UTF-8 from Native and Web RunHandler. */
internal fun skikoTextOffsets(text: String, end: Int): IntArray? {
    if (end == text.length || end < 0) return null
    var utf8Length = 0
    var index = 0
    while (index < text.length) {
        val char = text[index++]
        utf8Length += when {
            char.code < 0x80 -> 1
            char.code < 0x800 -> 2
            char in '\uD800'..'\uDBFF' && index < text.length && text[index] in '\uDC00'..'\uDFFF' -> {
                index++
                4
            }
            else -> 3
        }
    }
    if (utf8Length == text.length) return null
    val offsets = IntArray(maxOf(end, utf8Length) + 1)
    var byte = 0
    var unit = 0
    while (unit < text.length) {
        val start = unit
        val char = text[unit++]
        val size = when {
            char.code < 0x80 -> 1
            char.code < 0x800 -> 2
            char in '\uD800'..'\uDBFF' && unit < text.length && text[unit] in '\uDC00'..'\uDFFF' -> {
                unit++
                4
            }
            else -> 3
        }
        repeat(size) { offsets[byte++] = start }
    }
    while (byte < offsets.size) offsets[byte++] = text.length
    return offsets
}
