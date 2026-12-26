package io.github.yukonga.kanvassvg

private class FontVariantFeature(val group: Int, val tag: String, val value: Int = 1, val additionalTag: String? = null)

private val ligatureFeatures = mapOf(
    "common-ligatures" to FontVariantFeature(0, "liga", additionalTag = "clig"),
    "no-common-ligatures" to FontVariantFeature(0, "liga", 0, "clig"),
    "discretionary-ligatures" to FontVariantFeature(1, "dlig"),
    "no-discretionary-ligatures" to FontVariantFeature(1, "dlig", 0),
    "historical-ligatures" to FontVariantFeature(2, "hlig"),
    "no-historical-ligatures" to FontVariantFeature(2, "hlig", 0),
    "contextual" to FontVariantFeature(3, "calt"),
    "no-contextual" to FontVariantFeature(3, "calt", 0),
)
private val noLigatures = mapOf("liga" to 0, "clig" to 0, "dlig" to 0, "hlig" to 0, "calt" to 0)
private val numericFeatures = mapOf(
    "lining-nums" to FontVariantFeature(0, "lnum"),
    "oldstyle-nums" to FontVariantFeature(0, "onum"),
    "proportional-nums" to FontVariantFeature(1, "pnum"),
    "tabular-nums" to FontVariantFeature(1, "tnum"),
    "diagonal-fractions" to FontVariantFeature(2, "frac"),
    "stacked-fractions" to FontVariantFeature(2, "afrc"),
    "ordinal" to FontVariantFeature(3, "ordn"),
    "slashed-zero" to FontVariantFeature(4, "zero"),
)

private val capsFeatures = mapOf(
    "normal" to emptyMap(),
    "small-caps" to mapOf("smcp" to 1),
    "all-small-caps" to mapOf("c2sc" to 1, "smcp" to 1),
    "petite-caps" to mapOf("pcap" to 1),
    "all-petite-caps" to mapOf("c2pc" to 1, "pcap" to 1),
    "unicase" to mapOf("unic" to 1),
    "titling-caps" to mapOf("titl" to 1),
)
private val positionFeatures = mapOf(
    "normal" to emptyMap(),
    "sub" to mapOf("subs" to 1),
    "super" to mapOf("sups" to 1),
)
private val eastAsianFeatures = mapOf(
    "jis78" to FontVariantFeature(0, "jp78"),
    "jis83" to FontVariantFeature(0, "jp83"),
    "jis90" to FontVariantFeature(0, "jp90"),
    "jis04" to FontVariantFeature(0, "jp04"),
    "simplified" to FontVariantFeature(0, "smpl"),
    "traditional" to FontVariantFeature(0, "trad"),
    "full-width" to FontVariantFeature(1, "fwid"),
    "proportional-width" to FontVariantFeature(1, "pwid"),
    "ruby" to FontVariantFeature(2, "ruby"),
)

internal fun svgCapsFeatures(value: String): Map<String, Int>? = capsFeatures[value.trim().lowercase()]

internal fun svgPositionFeatures(value: String): Map<String, Int>? = positionFeatures[value.trim().lowercase()]

internal fun svgEastAsianFeatures(value: String): Map<String, Int>? = variantFeatures(value, eastAsianFeatures)

internal fun svgLigatureFeatures(value: String): Map<String, Int>? =
    if (value.equals("none", ignoreCase = true)) noLigatures else variantFeatures(value, ligatureFeatures)

internal fun svgNumericFeatures(value: String): Map<String, Int>? = variantFeatures(value, numericFeatures)

internal data class SvgFontVariantComponents(
    val ligatures: String,
    val numeric: String,
    val caps: String,
    val position: String = "normal",
    val eastAsian: String = "normal",
)

internal fun svgFontVariantComponents(value: String): SvgFontVariantComponents? {
    if (value.equals("none", ignoreCase = true)) return SvgFontVariantComponents("none", "normal", "normal")
    if (value.equals("normal", ignoreCase = true)) return SvgFontVariantComponents("normal", "normal", "normal")
    val cursor = CssCursor(value)
    val ligatures = StringBuilder()
    val numeric = StringBuilder()
    val eastAsian = StringBuilder()
    var caps: String? = null
    var position: String? = null
    do {
        val keyword = cursor.name()?.lowercase() ?: return null
        when (keyword) {
            in ligatureFeatures -> {
                if (ligatures.isNotEmpty()) ligatures.append(' ')
                ligatures.append(keyword)
            }
            in numericFeatures -> {
                if (numeric.isNotEmpty()) numeric.append(' ')
                numeric.append(keyword)
            }
            in eastAsianFeatures -> {
                if (eastAsian.isNotEmpty()) eastAsian.append(' ')
                eastAsian.append(keyword)
            }
            "small-caps", "all-small-caps", "petite-caps", "all-petite-caps", "unicase", "titling-caps" -> {
                if (caps != null) return null
                caps = keyword
            }
            "sub", "super" -> {
                if (position != null) return null
                position = keyword
            }
            else -> return null
        }
        cursor.skipSpace()
    } while (!cursor.ended)
    val ligatureValue = ligatures.toString().ifEmpty { "normal" }
    val numericValue = numeric.toString().ifEmpty { "normal" }
    val eastAsianValue = eastAsian.toString().ifEmpty { "normal" }
    if (svgLigatureFeatures(ligatureValue) == null || svgNumericFeatures(numericValue) == null ||
        svgEastAsianFeatures(eastAsianValue) == null
    ) return null
    return SvgFontVariantComponents(ligatureValue, numericValue, caps ?: "normal", position ?: "normal", eastAsianValue)
}

private fun variantFeatures(value: String, features: Map<String, FontVariantFeature>): Map<String, Int>? {
    if (value.equals("normal", ignoreCase = true)) return emptyMap()
    val cursor = CssCursor(value)
    val result = LinkedHashMap<String, Int>()
    var groups = 0
    do {
        val keyword = cursor.name()?.lowercase() ?: return null
        val feature = features[keyword] ?: return null
        val group = 1 shl feature.group
        if (groups and group != 0) return null
        groups = groups or group
        result[feature.tag] = feature.value
        feature.additionalTag?.let { result[it] = feature.value }
        cursor.skipSpace()
    } while (!cursor.ended)
    return result
}

private val featureInteger = Regex("[+-]?[0-9]+")

internal fun svgOpenTypeFeatures(value: String): Map<String, Int>? = parseOpenTypeSettings(value) { argument ->
    when (argument.lowercase()) {
        "", "on" -> 1
        "off" -> 0
        else -> if (featureInteger.matches(argument)) {
            val number = argument.toDouble()
            number.takeIf { it >= 0.0 }?.toInt()
        } else svgNumberMath(argument)?.let { kotlin.math.floor(it + 0.5).toInt().coerceAtLeast(0) }
    }
}

internal fun svgFontVariations(value: String): Map<String, Float>? = parseOpenTypeSettings(value) { argument ->
    (cssNumericValue(argument) ?: svgNumberMath(argument))
        ?.coerceIn(-Float.MAX_VALUE.toDouble(), Float.MAX_VALUE.toDouble())?.toFloat()
}

private inline fun <T : Any> parseOpenTypeSettings(value: String, argument: (String) -> T?): Map<String, T>? {
    if (value.equals("normal", ignoreCase = true)) return emptyMap()
    val cursor = CssCursor(value)
    val result = LinkedHashMap<String, T>()
    do {
        cursor.skipSpace()
        val quote = cursor.take()?.takeIf { it == '\'' || it == '"' } ?: return null
        val tag = cursor.string(quote) ?: return null
        if (tag.length != 4 || tag.any { it !in ' '..'~' }) return null
        result[tag] = argument(cursor.until(",").trim()) ?: return null
        if (cursor.ended) return result
        cursor.take()
    } while (true)
}

internal data class SvgFontFeatures(
    private val ligatures: Map<String, Int>,
    private val numeric: Map<String, Int>,
    private val caps: Map<String, Int>,
    private val position: Map<String, Int>,
    private val eastAsian: Map<String, Int>,
    private val overrides: Map<String, Int>,
    private val kerning: Boolean?,
) {
    constructor(style: SvgStyle, explicitKerning: Boolean) : this(
        style["font-variant-ligatures"]?.let(::svgLigatureFeatures).orEmpty(),
        style["font-variant-numeric"]?.let(::svgNumericFeatures).orEmpty(),
        style["font-variant-caps"]?.let(::svgCapsFeatures).orEmpty(),
        style["font-variant-position"]?.let(::svgPositionFeatures).orEmpty(),
        style["font-variant-east-asian"]?.let(::svgEastAsianFeatures).orEmpty(),
        style["font-feature-settings"]?.let(::svgOpenTypeFeatures).orEmpty(),
        when {
            explicitKerning -> false
            style["font-kerning"] == "normal" -> true
            else -> null
        },
    )

    fun resolve(disableLigatures: Boolean): Map<String, Int> {
        if (!disableLigatures && kerning == null && ligatures.isEmpty() && numeric.isEmpty() &&
            caps.isEmpty() && position.isEmpty() && eastAsian.isEmpty()
        ) return overrides
        return buildMap {
            putAll(ligatures)
            putAll(numeric)
            putAll(caps)
            putAll(position)
            putAll(eastAsian)
            kerning?.let { put("kern", if (it) 1 else 0) }
            if (disableLigatures) {
                put("liga", 0)
                put("clig", 0)
                put("dlig", 0)
                put("hlig", 0)
            }
            putAll(overrides)
        }
    }
}
