package io.github.yukonga.kanvassvg

private val sides = listOf("top", "right", "bottom", "left")
private val marginProperties = sides.map { "margin-$it" }
private val paddingProperties = sides.map { "padding-$it" }
private val borderWidthProperties = sides.map { "border-$it-width" }
private val borderStyleProperties = sides.map { "border-$it-style" }
private val borderColorProperties = sides.map { "border-$it-color" }
private val borderRadiusProperties = listOf(
    "border-top-left-radius", "border-top-right-radius", "border-bottom-right-radius", "border-bottom-left-radius",
)
private val outlineProperties = listOf("outline-width", "outline-style", "outline-color")
private val flexProperties = listOf("flex-grow", "flex-shrink", "flex-basis")
private val backgroundProperties = listOf("background-color", "background-image", "background-position", "background-size",
    "background-repeat", "background-origin", "background-clip")
private val xhtmlBackgroundLayerProperties = setOf("mask-image", "mask-position", "mask-size", "mask-repeat", "mask-origin", "mask-clip")
private val xhtmlBackgroundBoxes = setOf("border-box", "padding-box", "content-box")
private val gapProperties = listOf("row-gap", "column-gap")
private val flexFlowProperties = listOf("flex-direction", "flex-wrap")
private val flexDirections = setOf("row", "row-reverse", "column", "column-reverse")
private val flexWrapping = setOf("nowrap", "wrap", "wrap-reverse")
private val flexPositions = setOf("normal", "stretch", "start", "end", "flex-start", "flex-end", "center")
private val flexDistributions = setOf("space-between", "space-around", "space-evenly")
private val gridTemplateProperties = listOf("grid-template-rows", "grid-template-columns", "grid-template-areas")
private val gridAutoProperties = listOf("grid-auto-flow", "grid-auto-rows", "grid-auto-columns")
private val gridRowProperties = listOf("grid-row-start", "grid-row-end")
private val gridColumnProperties = listOf("grid-column-start", "grid-column-end")
private val gridAlignPositions = flexPositions + setOf("self-start", "self-end")
internal const val MAX_XHTML_GRID_TRACKS = 256
private val sideBorderProperties = sides.associate { side ->
    "border-$side" to listOf("border-$side-width", "border-$side-style", "border-$side-color")
}

internal val xhtmlInitialStyles = buildMap {
    put("background-color", "transparent")
    put("background-image", "none")
    put("background-position", "0% 0%")
    put("background-size", "auto")
    put("background-repeat", "repeat")
    put("background-origin", "padding-box")
    put("background-clip", "border-box")
    put("box-sizing", "content-box")
    put("position", "static")
    put("min-width", "0")
    put("min-height", "0")
    put("max-width", "none")
    put("max-height", "none")
    put("flex-direction", "row")
    put("flex-wrap", "nowrap")
    put("flex-grow", "0")
    put("flex-shrink", "1")
    put("flex-basis", "auto")
    put("box-shadow", "none")
    put("outline-width", "medium")
    put("outline-style", "none")
    put("outline-color", "currentColor")
    put("outline-offset", "0")
    for (property in borderRadiusProperties) put(property, "0")
    put("justify-content", "normal")
    put("align-content", "normal")
    put("align-items", "normal")
    put("align-self", "auto")
    put("justify-items", "normal")
    put("justify-self", "auto")
    put("float", "none")
    put("clear", "none")
    put("order", "0")
    for (property in gridTemplateProperties) put(property, "none")
    put("grid-auto-flow", "row")
    for (property in gridAutoProperties.drop(1) + gridRowProperties + gridColumnProperties) put(property, "auto")
    put("row-gap", "normal")
    put("column-gap", "normal")
    put("border-spacing", "0")
    put("border-collapse", "separate")
    put("caption-side", "top")
    put("vertical-align", "auto")
    put("table-layout", "auto")
    for (side in sides) {
        put(side, "auto")
        put("margin-$side", "0")
        put("padding-$side", "0")
        put("border-$side-width", "medium")
        put("border-$side-style", "none")
        put("border-$side-color", "currentColor")
    }
}

internal val xhtmlShorthands = mapOf(
    "background" to backgroundProperties,
    "margin" to marginProperties,
    "padding" to paddingProperties,
    "inset" to sides,
    "gap" to gapProperties,
    "flex" to flexProperties,
    "flex-flow" to flexFlowProperties,
    "border-radius" to borderRadiusProperties,
    "outline" to outlineProperties,
    "grid-template" to gridTemplateProperties,
    "grid" to gridTemplateProperties + gridAutoProperties,
    "grid-row" to gridRowProperties,
    "grid-column" to gridColumnProperties,
    "grid-area" to listOf("grid-row-start", "grid-column-start", "grid-row-end", "grid-column-end"),
    "place-items" to listOf("align-items", "justify-items"),
    "place-self" to listOf("align-self", "justify-self"),
    "place-content" to listOf("align-content", "justify-content"),
    "border" to borderWidthProperties + borderStyleProperties + borderColorProperties,
    "border-width" to borderWidthProperties,
    "border-style" to borderStyleProperties,
    "border-color" to borderColorProperties,
) + sideBorderProperties

internal val xhtmlDefaults = buildMap {
    for (name in listOf(
        "address", "article", "aside", "blockquote", "body", "dd", "details", "dialog", "div", "dl", "dt", "fieldset",
        "figcaption", "figure", "footer", "form", "header", "hgroup", "hr", "html", "li", "main", "menu", "nav",
        "ol", "p", "pre", "section", "summary", "ul",
    )) put(name, "display:block")
    put("body", "display:block;margin:8px")
    put("p", "display:block;margin:1em 0")
    put("blockquote", "display:block;margin:1em 40px")
    put("pre", "display:block;margin:1em 0;font-family:monospace;white-space:pre")
    put("ul", "display:block;margin:1em 0;padding-left:40px")
    put("ol", "display:block;margin:1em 0;padding-left:40px")
    put("dd", "display:block;margin-left:40px")
    put("table", "display:table;border-spacing:2px")
    put("caption", "display:table-caption;text-align:center")
    put("colgroup", "display:table-column-group")
    put("col", "display:table-column")
    put("thead", "display:table-header-group")
    put("tbody", "display:table-row-group")
    put("tfoot", "display:table-footer-group")
    put("tr", "display:table-row")
    put("td", "display:table-cell;padding:1px;alignment-baseline:middle")
    put("th", "display:table-cell;padding:1px;alignment-baseline:middle;font-weight:bold;text-align:center")
    put("h1", "display:block;font-weight:bold;font-size:2em;margin:.67em 0")
    put("h2", "display:block;font-weight:bold;font-size:1.5em;margin:.83em 0")
    put("h3", "display:block;font-weight:bold;font-size:1.17em;margin:1em 0")
    put("h4", "display:block;font-weight:bold;margin:1.33em 0")
    put("h5", "display:block;font-weight:bold;font-size:.83em;margin:1.67em 0")
    put("h6", "display:block;font-weight:bold;font-size:.67em;margin:2.33em 0")
    for (name in listOf("b", "strong")) put(name, "font-weight:bolder")
    for (name in listOf("i", "em", "cite", "var", "address")) {
        put(name, if (name == "address") "display:block;font-style:italic" else "font-style:italic")
    }
    for (name in listOf("code", "kbd", "samp", "tt")) put(name, "font-family:monospace")
    for (name in listOf("del", "s", "strike")) put(name, "text-decoration:line-through")
    for (name in listOf("ins", "u")) put(name, "text-decoration:underline")
    put("small", "font-size:smaller")
    put("sub", "font-size:smaller;baseline-shift:sub")
    put("sup", "font-size:smaller;baseline-shift:super")
    put("mark", "color:black;background-color:yellow")
    for (name in listOf("style", "title", "meta", "base", "param")) put(name, "display:none")
}

private fun isXhtmlColor(value: String): Boolean = svgColor(value) != null
private fun isXhtmlBackgroundImage(value: String): Boolean = value.equals("none", true) || svgUrlHref(value) != null || maskGradient(value) != null
private fun isXhtmlBorderWidth(value: String): Boolean = when (value.lowercase()) {
    "thin", "medium", "thick" -> true
    else -> !value.endsWith('%') && validGeometryLength(value, nonNegative = true, cssUnits = true)
}

// Increasing priority for equal widths in the collapsing border model.
internal enum class XhtmlBorderStyle {
    None, Inset, Groove, Outset, Ridge, Dotted, Dashed, Solid, Double, Hidden;

    val patterned get() = this == Dotted || this == Dashed
    val relief get() = this >= Inset && this <= Ridge
    val visible get() = this != None && this != Hidden
}

internal fun xhtmlBorderStyle(value: String?) = when (value?.lowercase()) {
    "none" -> XhtmlBorderStyle.None
    "inset" -> XhtmlBorderStyle.Inset
    "groove" -> XhtmlBorderStyle.Groove
    "outset" -> XhtmlBorderStyle.Outset
    "ridge" -> XhtmlBorderStyle.Ridge
    "dotted" -> XhtmlBorderStyle.Dotted
    "dashed" -> XhtmlBorderStyle.Dashed
    "solid" -> XhtmlBorderStyle.Solid
    "double" -> XhtmlBorderStyle.Double
    "hidden" -> XhtmlBorderStyle.Hidden
    else -> null
}

internal fun validXhtmlStyleValue(property: String, value: String): Boolean {
    val keyword = value.lowercase()
    return when (property) {
        "background-color", in borderColorProperties -> isXhtmlColor(value)
        "background-image" -> maskList(value)?.all(::isXhtmlBackgroundImage) == true
        "background-origin", "background-clip" -> maskList(keyword)?.all { it in xhtmlBackgroundBoxes } == true
        "background-position", "background-size", "background-repeat" ->
            validSvgMaskValue("mask-${property.removePrefix("background-")}", value)
        "box-sizing" -> keyword == "border-box" || keyword == "content-box"
        "position" -> keyword in setOf("static", "relative", "absolute", "fixed")
        "float" -> keyword == "none" || keyword == "left" || keyword == "right"
        "clear" -> keyword == "none" || keyword == "left" || keyword == "right" || keyword == "both"
        "order" -> value.toIntOrNull() != null
        "grid-template-columns", "grid-template-rows" -> xhtmlGridTemplate(value) != null
        "grid-auto-columns", "grid-auto-rows" -> xhtmlGridTemplate(value, implicit = true) != null
        "grid-template-areas" -> xhtmlGridAreas(value) != null
        "grid-auto-flow" -> maskTokens(value).let { tokens ->
            val axes = tokens.count { it == "row" || it == "column" }
            val dense = tokens.count { it == "dense" }
            tokens.isNotEmpty() && axes <= 1 && dense <= 1 && axes + dense == tokens.size
        }
        in gridRowProperties, in gridColumnProperties -> xhtmlGridLine(value) != null
        "flex-direction" -> keyword in flexDirections
        "flex-wrap" -> keyword in flexWrapping
        "flex-grow", "flex-shrink" -> cssNumericValue(value)?.let { it >= 0.0 && it.toFloat().isFinite() } == true
        "flex-basis" -> keyword == "auto" || keyword == "content" || validGeometryLength(value, nonNegative = true, cssUnits = true)
        in borderRadiusProperties -> validBorderRadiusCorner(value)
        "box-shadow" -> keyword == "none" || xhtmlBoxShadows(value) != null
        "outline-style" -> xhtmlBorderStyle(keyword)?.let { it != XhtmlBorderStyle.Hidden } == true
        "outline-width" -> isXhtmlBorderWidth(value)
        "outline-color" -> keyword == "invert" || isXhtmlColor(value)
        "outline-offset" -> !value.endsWith('%') && validGeometryLength(value, nonNegative = false, cssUnits = true)
        "justify-content" -> keyword in flexPositions || keyword in flexDistributions || keyword == "left" || keyword == "right"
        "align-content" -> keyword in flexPositions || keyword in flexDistributions
        "align-items" -> keyword in gridAlignPositions
        "align-self" -> keyword == "auto" || keyword in gridAlignPositions
        "justify-items" -> keyword in gridAlignPositions || keyword == "left" || keyword == "right"
        "justify-self" -> keyword == "auto" || keyword in gridAlignPositions || keyword == "left" || keyword == "right"
        in gapProperties -> keyword == "normal" || validGeometryLength(value, nonNegative = true, cssUnits = true)
        "border-spacing" -> maskTokens(value).let { tokens ->
            tokens.size in 1..2 && tokens.all { '%' !in it && validGeometryLength(it, nonNegative = true, cssUnits = true) }
        }
        "table-layout" -> keyword == "auto" || keyword == "fixed"
        "border-collapse" -> keyword == "separate" || keyword == "collapse"
        "caption-side" -> keyword == "top" || keyword == "bottom"
        "vertical-align" -> keyword == "auto" || keyword == "top" || keyword == "bottom"
        "text-align" -> keyword in setOf("left", "right", "start", "end", "center", "match-parent")
        in borderStyleProperties -> xhtmlBorderStyle(keyword) != null
        in borderWidthProperties -> isXhtmlBorderWidth(value)
        in paddingProperties, "min-height", "min-width" -> validGeometryLength(value, nonNegative = true, cssUnits = true)
        "max-height", "max-width" -> keyword == "none" || validGeometryLength(value, nonNegative = true, cssUnits = true)
        in marginProperties, in sides -> keyword == "auto" || validGeometryLength(value, nonNegative = false, cssUnits = true)
        else -> false
    }
}

private fun xhtmlBackgroundLayer(tokens: List<String>, allowColor: Boolean): List<String>? {
    if (tokens.isEmpty()) return null
    var color: String? = null
    val layer = tokens.filter { token ->
        if (!isXhtmlColor(token)) true else {
            if (!allowColor || color != null) return null
            color = token
            false
        }
    }
    val values = if (layer.isEmpty()) emptyMap() else svgMaskShorthand(layer.joinToString(" "))?.singleOrNull() ?: return null
    if (values.keys.any { it !in xhtmlBackgroundLayerProperties }) return null
    val origin = values["mask-origin"]
    val clip = values["mask-clip"]
    if (origin != null && origin !in xhtmlBackgroundBoxes || clip != null && clip !in xhtmlBackgroundBoxes) return null
    return listOf(color ?: "transparent", values["mask-image"] ?: "none", values["mask-position"] ?: "0% 0%",
        values["mask-size"] ?: "auto", values["mask-repeat"] ?: "repeat", origin ?: "padding-box", clip ?: "border-box")
}

internal fun expandXhtmlShorthand(name: String, value: String): List<Pair<String, String>>? {
    val properties = xhtmlShorthands.getValue(name)
    if (name == "background") {
        val layers = maskList(value) ?: return null
        val backgrounds = layers.mapIndexed { index, layer ->
            xhtmlBackgroundLayer(maskTokens(layer), index == layers.lastIndex) ?: return null
        }
        return properties.mapIndexed { index, property ->
            property to if (index == 0) backgrounds.last()[0] else backgrounds.joinToString(", ") { it[index] }
        }
    }
    if (name == "grid" || name == "grid-template") return expandGridTemplate(name, value)
    if (name == "grid-row" || name == "grid-column" || name == "grid-area") {
        val parts = gridSlashParts(value)
        if (parts.size > properties.size) return null
        val lines = parts.map { xhtmlGridLine(it) ?: return null }
        fun defaultFrom(index: Int): String = lines.getOrNull(index)?.let { line ->
            parts[index].takeIf { line.name != null && line.number == null && !line.span }
        } ?: "auto"
        return properties.mapIndexed { index, property ->
            val default = if (index == 3 && parts.size > 1) defaultFrom(1) else defaultFrom(0)
            property to (parts.getOrNull(index) ?: default)
        }
    }
    val tokens = maskTokens(value)
    if (tokens.isEmpty()) return null
    if (name == "place-items" || name == "place-self" || name == "place-content") {
        if (tokens.size > 2) return null
        return properties.mapIndexed { index, property ->
            val token = tokens.getOrElse(index) { tokens[0] }
            if (!validXhtmlStyleValue(property, token)) return null
            property to token
        }
    }
    if (name == "gap") {
        if (tokens.size > 2 || tokens.any { !validXhtmlStyleValue("row-gap", it) }) return null
        return listOf("row-gap" to tokens[0], "column-gap" to (tokens.getOrNull(1) ?: tokens[0]))
    }
    if (name == "flex") return expandFlexShorthand(tokens)
    if (name == "border-radius") return expandBorderRadiusShorthand(value)
    if (name == "outline") {
        var width: String? = null
        var style: String? = null
        var color: String? = null
        for (token in tokens) when {
            width == null && isXhtmlBorderWidth(token) -> width = token
            style == null && validXhtmlStyleValue("outline-style", token) -> style = token
            color == null && validXhtmlStyleValue("outline-color", token) -> color = token
            else -> return null
        }
        return listOf(
            "outline-width" to (width ?: "medium"),
            "outline-style" to (style ?: "none"),
            "outline-color" to (color ?: "currentColor"),
        )
    }
    if (name == "flex-flow") {
        var direction: String? = null
        var wrap: String? = null
        for (token in tokens) when (token.lowercase()) {
            in flexDirections if direction == null -> direction = token
            in flexWrapping if wrap == null -> wrap = token
            else -> return null
        }
        return listOf("flex-direction" to (direction ?: "row"), "flex-wrap" to (wrap ?: "nowrap"))
    }
    if (name == "border" || name in sideBorderProperties) {
        var width: String? = null
        var style: String? = null
        var color: String? = null
        for (token in tokens) when {
            width == null && isXhtmlBorderWidth(token) -> width = token
            style == null && validXhtmlStyleValue("border-top-style", token) -> style = token
            color == null && isXhtmlColor(token) -> color = token
            else -> return null
        }
        return properties.map { property ->
            property to when {
                property.endsWith("-width") -> width ?: "medium"
                property.endsWith("-style") -> style ?: "none"
                else -> color ?: "currentColor"
            }
        }
    }
    if (tokens.size > 4 || tokens.any { !validXhtmlStyleValue(properties[0], it) }) return null
    return listOf(
        properties[0] to tokens[0],
        properties[1] to (tokens.getOrNull(1) ?: tokens[0]),
        properties[2] to (tokens.getOrNull(2) ?: tokens[0]),
        properties[3] to (tokens.getOrNull(3) ?: tokens.getOrNull(1) ?: tokens[0]),
    )
}

internal data class XhtmlBoxShadow(
    val inset: Boolean,
    val offsetX: String,
    val offsetY: String,
    val blur: String?,
    val spread: String?,
    val color: String?,
)

internal fun xhtmlBoxShadows(value: String): List<XhtmlBoxShadow>? {
    if (value.trim().equals("none", ignoreCase = true)) return emptyList()
    val layers = maskList(value) ?: return null
    val result = ArrayList<XhtmlBoxShadow>(layers.size)
    for (layer in layers) {
        val tokens = maskTokens(layer)
        if (tokens.isEmpty()) return null
        var inset = false
        var color: String? = null
        val lengths = ArrayList<String>(4)
        var lengthBlockEnded = false
        for (token in tokens) {
            when {
                token.equals("inset", ignoreCase = true) -> {
                    if (inset) return null
                    if (lengths.isNotEmpty()) lengthBlockEnded = true
                    inset = true
                }
                '%' !in token && validGeometryLength(token, nonNegative = lengths.size == 2, cssUnits = true) -> {
                    if (lengthBlockEnded || lengths.size >= 4) return null
                    lengths.add(token)
                }
                color == null && isXhtmlColor(token) -> {
                    if (lengths.isNotEmpty()) lengthBlockEnded = true
                    color = token
                }
                else -> return null
            }
        }
        if (lengths.size < 2) return null
        result.add(XhtmlBoxShadow(inset, lengths[0], lengths[1], lengths.getOrNull(2), lengths.getOrNull(3), color))
    }
    return result
}

private fun validBorderRadiusCorner(value: String): Boolean {
    val tokens = maskTokens(value)
    return tokens.size in 1..2 && tokens.all { validGeometryLength(it, nonNegative = true, cssUnits = true) }
}

private fun expandBorderRadiusShorthand(value: String): List<Pair<String, String>>? {
    val parts = gridSlashParts(value)
    if (parts.size > 2) return null
    fun expand4(raw: String): List<String>? {
        val tokens = maskTokens(raw)
        if (tokens.size !in 1..4 || tokens.any { !validGeometryLength(it, nonNegative = true, cssUnits = true) }) return null
        val a = tokens[0]
        val b = tokens.getOrNull(1) ?: a
        val c = tokens.getOrNull(2) ?: a
        val d = tokens.getOrNull(3) ?: b
        return listOf(a, b, c, d)
    }
    val horizontal = expand4(parts[0]) ?: return null
    val vertical = if (parts.size == 2) expand4(parts[1]) ?: return null else null
    return borderRadiusProperties.mapIndexed { index, property ->
        property to if (vertical == null) horizontal[index] else "${horizontal[index]} ${vertical[index]}"
    }
}

private fun expandFlexShorthand(tokens: List<String>): List<Pair<String, String>>? {
    if (tokens.size == 1) {
        val word = tokens[0].lowercase()
        return when {
            word == "none" -> listOf("flex-grow" to "0", "flex-shrink" to "0", "flex-basis" to "auto")
            word == "auto" -> listOf("flex-grow" to "1", "flex-shrink" to "1", "flex-basis" to "auto")
            word == "initial" -> listOf("flex-grow" to "0", "flex-shrink" to "1", "flex-basis" to "auto")
            cssNumericValue(word)?.let { it >= 0.0 && it.toFloat().isFinite() } == true ->
                listOf("flex-grow" to tokens[0], "flex-shrink" to "1", "flex-basis" to "0%")
            validXhtmlStyleValue("flex-basis", tokens[0]) ->
                listOf("flex-grow" to "1", "flex-shrink" to "1", "flex-basis" to tokens[0])
            else -> null
        }
    }
    if (tokens.size !in 2..3) return null
    var grow: String? = null
    var shrink: String? = null
    var basis: String? = null
    var prevWasGrow = false
    for (token in tokens) {
        val num = cssNumericValue(token)?.takeIf { it >= 0.0 && it.toFloat().isFinite() }
        when {
            num != null && grow == null -> {
                grow = token
                prevWasGrow = true
            }
            num != null && prevWasGrow && shrink == null -> {
                shrink = token
                prevWasGrow = false
            }
            basis == null && validXhtmlStyleValue("flex-basis", token) -> {
                basis = token
                prevWasGrow = false
            }
            else -> return null
        }
    }
    if (grow == null) return null
    return listOf(
        "flex-grow" to grow,
        "flex-shrink" to (shrink ?: "1"),
        "flex-basis" to (basis ?: "0%"),
    )
}

internal data class XhtmlGridTrack(val min: String, val max: String, val flex: Double = 0.0, val fit: String? = null)

internal class XhtmlGridTemplate(val tracks: List<XhtmlGridTrack>, val lines: List<Set<String>>)

internal data class XhtmlGridLine(val number: Int?, val name: String? = null, val span: Boolean = false)

internal class XhtmlGridAreas(val columns: Int, val rows: Int, val names: Map<String, XhtmlGridArea>)

internal data class XhtmlGridArea(val column: Int, val row: Int, var columnEnd: Int, var rowEnd: Int, var cells: Int = 1)

internal val xhtmlAutoTrack = XhtmlGridTrack("auto", "auto")

private fun gridTokens(value: String): List<String>? {
    val cursor = CssCursor(value)
    val result = ArrayList<String>()
    while (!cursor.ended) {
        cursor.skipSpaceAndComments()
        if (cursor.ended) break
        if (result.size >= MAX_XHTML_GRID_TRACKS * 2 + 1) return null
        val start = cursor.position
        when (val char = cursor.peek()) {
            '[' -> {
                cursor.take()
                cursor.until("]")
                if (cursor.take() != ']') return null
            }
            '\'', '"' -> {
                cursor.take()
                if (cursor.string(char) == null) return null
            }
            else -> cursor.until(" \t\r\n\u000c[")
        }
        result.add(value.substring(start, cursor.position))
    }
    return result
}

private fun gridSlashParts(value: String): List<String> {
    val cursor = CssCursor(value)
    val parts = ArrayList<String>(4)
    do {
        parts.add(cursor.until("/").trim())
        if (parts.size > 4) break
    } while (cursor.take() != null)
    return parts
}

private val gridReservedNames = setOf("auto", "span", "default", "initial", "inherit", "unset", "revert", "revert-layer")

private fun gridName(value: String): String? {
    val cursor = CssCursor(value)
    val first = cursor.peek()
    if (first == null || first.isDigit() || first == '-' && (cursor.peek(1)?.isDigit() == true || value == "-")) return null
    return cursor.name()?.takeIf { cursor.ended && it.lowercase() !in gridReservedNames }
}

internal fun xhtmlGridLine(value: String): XhtmlGridLine? {
    if (value.equals("auto", true)) return XhtmlGridLine(null)
    val words = gridTokens(value) ?: return null
    var span = false
    var number: Int? = null
    var name: String? = null
    if (words.isEmpty() || words.size > 3) return null
    for (word in words) {
        val integer = word.toIntOrNull()
        when {
            word.equals("span", true) && !span -> span = true
            integer != null && number == null && integer != 0 -> number = integer
            name == null -> name = gridName(word) ?: return null
            else -> return null
        }
    }
    if (span && (number != null && number < 1 || number == null && name == null)) return null
    return XhtmlGridLine(number, name, span)
}

private val gridIntrinsicSizes = setOf("auto", "min-content", "max-content")

private fun gridTrack(value: String): XhtmlGridTrack? {
    val keyword = value.lowercase()
    fun flex(value: String): Double? = if (value.endsWith("fr")) {
        cssNumericValue(value.dropLast(2))?.takeIf { it >= 0.0 && it.toFloat().isFinite() }
    } else null
    fun fixed(value: String) = validGeometryLength(value, nonNegative = true, cssUnits = true)
    fun inflexible(value: String) = value in gridIntrinsicSizes || fixed(value)
    return when {
        keyword.startsWith("minmax(") && keyword.endsWith(')') -> {
            val args = maskList(keyword.substring(7, keyword.lastIndex)) ?: return null
            if (args.size != 2 || !inflexible(args[0])) return null
            val factor = flex(args[1])
            if (factor == null && !inflexible(args[1])) return null
            XhtmlGridTrack(args[0], args[1], factor ?: 0.0)
        }
        keyword.startsWith("fit-content(") && keyword.endsWith(')') -> {
            val limit = keyword.substring(12, keyword.lastIndex).trim()
            if (!fixed(limit)) return null
            XhtmlGridTrack("auto", "max-content", fit = limit)
        }
        inflexible(keyword) -> XhtmlGridTrack(keyword, keyword)
        else -> flex(keyword)?.let { XhtmlGridTrack("auto", keyword, it) }
    }
}

internal fun xhtmlGridTemplate(value: String, implicit: Boolean = false): XhtmlGridTemplate? {
    if (!implicit && value.equals("none", true)) return XhtmlGridTemplate(emptyList(), listOf(emptySet()))
    val tracks = ArrayList<XhtmlGridTrack>()
    val lines = ArrayList<MutableSet<String>>()
    lines.add(linkedSetOf())
    fun addTokens(source: String, repeats: Boolean): Boolean {
        val tokens = gridTokens(source) ?: return false
        val start = tracks.size
        for (token in tokens) when {
            !implicit && token.startsWith('[') -> {
                val names = gridTokens(token.substring(1, token.lastIndex)) ?: return false
                for (name in names) lines.last().add(gridName(name) ?: return false)
            }
            !implicit && repeats && token.startsWith("repeat(", true) && token.endsWith(')') -> {
                val parts = maskList(token.substring(7, token.lastIndex)) ?: return false
                val count = parts.firstOrNull()?.toIntOrNull() ?: return false
                if (parts.size != 2 || count <= 0) return false
                val first = tracks.size
                if (!addTokens(parts[1], repeats = false)) return false
                val repeated = tracks.size - first
                val copies = minOf(count - 1, (MAX_XHTML_GRID_TRACKS - tracks.size) / repeated)
                repeat(copies) {
                    lines.last().addAll(lines[first])
                    for (i in first until first + repeated) {
                        tracks.add(tracks[i])
                        lines.add(LinkedHashSet(lines[i + 1]))
                    }
                }
            }
            else -> {
                val track = gridTrack(token) ?: return false
                if (tracks.size == MAX_XHTML_GRID_TRACKS) return false
                tracks.add(track)
                lines.add(linkedSetOf())
            }
        }
        return tracks.size > start
    }
    if (!addTokens(value, repeats = true)) return null
    return XhtmlGridTemplate(tracks, lines)
}

internal fun xhtmlGridAreas(value: String): XhtmlGridAreas? {
    if (value.equals("none", true)) return XhtmlGridAreas(0, 0, emptyMap())
    val rows = gridTokens(value) ?: return null
    if (rows.isEmpty() || rows.size > MAX_XHTML_GRID_TRACKS) return null
    val areas = linkedMapOf<String, XhtmlGridArea>()
    var columns = 0
    for ((row, token) in rows.withIndex()) {
        val cursor = CssCursor(token)
        val quote = cursor.take() ?: return null
        if (quote != '\'' && quote != '"') return null
        val text = cursor.string(quote) ?: return null
        val cells = CssCursor(text)
        var column = 0
        while (!cells.ended) {
            cells.skipSpace()
            if (cells.ended) break
            if (column >= MAX_XHTML_GRID_TRACKS) return null
            if (cells.peek() == '.') {
                while (cells.peek() == '.') cells.take()
            } else {
                val name = cells.name() ?: return null
                val area = areas[name]
                if (area == null) areas[name] = XhtmlGridArea(column, row, column + 1, row + 1)
                else {
                    if (column < area.column) return null
                    area.columnEnd = maxOf(area.columnEnd, column + 1)
                    area.rowEnd = row + 1
                    area.cells++
                }
            }
            column++
        }
        if (column == 0 || row > 0 && column != columns) return null
        columns = column
    }
    if (areas.values.any { (it.columnEnd - it.column) * (it.rowEnd - it.row) != it.cells }) return null
    return XhtmlGridAreas(columns, rows.size, areas)
}

private fun expandGridTemplate(name: String, value: String): List<Pair<String, String>>? {
    val parts = gridSlashParts(value)
    val expanded = linkedMapOf<String, String>()
    for (property in xhtmlShorthands.getValue(name)) expanded[property] = xhtmlInitialStyles.getValue(property)
    if (value.equals("none", true)) return expanded.toList()
    if (parts.size !in 1..2 || parts.any { it.isEmpty() }) return null
    val row = parts[0]
    val column = parts.getOrNull(1) ?: "none"
    val rowTokens = gridTokens(row) ?: return null
    val columnTokens = gridTokens(column) ?: return null
    val rowFlow = rowTokens.any { it.equals("auto-flow", true) }
    val columnFlow = columnTokens.any { it.equals("auto-flow", true) }
    if (rowFlow || columnFlow) {
        if (name != "grid" || rowFlow == columnFlow || parts.size != 2) return null
        val tokens = if (rowFlow) rowTokens else columnTokens
        val flow = tokens.takeWhile { it.equals("auto-flow", true) || it.equals("dense", true) }
        if (flow.count { it.equals("auto-flow", true) } != 1 || flow.size > 2) return null
        val axis = if (rowFlow) "row" else "column"
        expanded["grid-auto-flow"] = if (flow.size == 2) "$axis dense" else axis
        expanded["grid-auto-${axis}s"] = tokens.drop(flow.size).joinToString(" ").ifEmpty { "auto" }
        if (rowFlow) expanded["grid-template-columns"] = column else expanded["grid-template-rows"] = row
    } else if (rowTokens.any { it.startsWith('"') || it.startsWith('\'') }) {
        val sizes = ArrayList<String>()
        val areas = ArrayList<String>()
        var index = 0
        while (index < rowTokens.size) {
            val token = rowTokens[index++]
            if (token.startsWith('[')) {
                sizes.add(token)
                continue
            }
            if (!token.startsWith('"') && !token.startsWith('\'')) return null
            areas.add(token)
            val size = rowTokens.getOrNull(index)?.takeIf { gridTrack(it) != null }
            if (size != null) index++
            sizes.add(size ?: "auto")
        }
        if (columnTokens.any { it.startsWith("repeat(", true) }) return null
        expanded["grid-template-areas"] = areas.joinToString(" ")
        expanded["grid-template-rows"] = sizes.joinToString(" ")
        expanded["grid-template-columns"] = column
    } else {
        if (parts.size != 2) return null
        expanded["grid-template-rows"] = row
        expanded["grid-template-columns"] = column
    }
    return expanded.toList().takeIf { values -> values.all { (property, token) -> validXhtmlStyleValue(property, token) } }
}
