package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Matrix
import io.github.yukonga.kanvassvg.graphics.RectF

internal class SvgView(
    val target: SvgNode?,
    val box: RectF?,
    val aspectRatio: SvgAspectRatio?,
    val transform: Matrix? = null,
)

internal fun SvgDocument.resolveView(fragment: String): SvgView {
    val name = decodeSvgData(fragment.removePrefix("#"), base64 = false).decodeToString()
    if (name.startsWith("svgView(")) {
        val attributes = parseViewAttributes(name)
        return SvgView(
            null,
            attributes["viewBox"]?.let { svgViewBox(it, strictSyntax = true) },
            attributes["preserveAspectRatio"]?.let { requireNotNull(SvgAspectRatio.parse(it)) },
            attributes["transform"]?.let(::svgTransform),
        )
    }
    val id = xpointerId.matchEntire(name)?.let { it.groupValues[2].ifEmpty { it.groupValues[3] } } ?: name
    val target = requireNotNull(ids[id]) { "Unknown SVG fragment" }
    // An SVG 2 <view> overrides attributes on the document root, not on its immediate viewport.
    val view = target.takeIf { it.name == "view" }
    return SvgView(
        target,
        view?.get("viewBox")?.let { svgViewBox(it) },
        view?.get("preserveAspectRatio")?.let { SvgAspectRatio.parse(it) ?: SvgAspectRatio.Default },
    )
}

internal enum class SvgViewportAlignment(val keyword: String, val x: Float, val y: Float) {
    None("none", 0f, 0f),
    MinMin("xMinYMin", 0f, 0f), MidMin("xMidYMin", .5f, 0f), MaxMin("xMaxYMin", 1f, 0f),
    MinMid("xMinYMid", 0f, .5f), MidMid("xMidYMid", .5f, .5f), MaxMid("xMaxYMid", 1f, .5f),
    MinMax("xMinYMax", 0f, 1f), MidMax("xMidYMax", .5f, 1f), MaxMax("xMaxYMax", 1f, 1f),
}

internal class SvgAspectRatio private constructor(val align: SvgViewportAlignment, val slice: Boolean, val defer: Boolean) {
    companion object {
        val Default = SvgAspectRatio(SvgViewportAlignment.MidMid, slice = false, defer = false)
        val Stretch = SvgAspectRatio(SvgViewportAlignment.None, slice = false, defer = false)

        fun parse(value: String?, allowDefer: Boolean = false): SvgAspectRatio? {
            val input = CssCursor(value ?: return null)
            input.skipSpace()
            var keyword = input.name() ?: return null
            val defer = allowDefer && keyword == "defer"
            if (defer) {
                input.skipSpace()
                keyword = input.name() ?: return null
            }
            val align = SvgViewportAlignment.entries.firstOrNull { it.keyword == keyword } ?: return null
            input.skipSpace()
            val slice = if (input.ended) false else {
                val mode = input.name()
                if (mode != "meet" && mode != "slice") return null
                input.skipSpace()
                if (!input.ended) return null
                mode == "slice"
            }
            return when {
                !defer && align == SvgViewportAlignment.None -> Stretch
                !defer && !slice && align == SvgViewportAlignment.MidMid -> Default
                else -> SvgAspectRatio(align, slice, defer)
            }
        }
    }
}

private val xpointerId = Regex("""xpointer\(id\((?:(['"])(.*?)\1|([^)'"\s]+))\)\)""")

private fun parseViewAttributes(fragment: String): Map<String, String> {
    require(fragment.endsWith(')')) { "Unclosed SVG view" }
    val attributes = HashMap<String, String>()
    val end = fragment.lastIndex
    var start = "svgView(".length
    require(start < end)
    while (start < end) {
        val open = fragment.indexOf('(', start)
        require(open in start + 1 until end)
        val name = fragment.substring(start, open).trim()
        require(name in viewAttributes && name !in attributes)
        var depth = 1
        var close = open + 1
        while (close < end && depth > 0) {
            when (fragment[close++]) {
                '(' -> depth++
                ')' -> depth--
            }
        }
        require(depth == 0)
        val value = fragment.substring(open + 1, close - 1).trim()
        require(value.isNotEmpty())
        attributes[name] = value
        if (close == end) break
        require(fragment[close] == ';' && close + 1 < end)
        start = close + 1
    }
    return attributes
}

private val viewAttributes = setOf("viewBox", "preserveAspectRatio", "transform", "zoomAndPan", "viewTarget")
