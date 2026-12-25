package io.github.yukonga.kanvassvg

internal const val MAX_SVG_STYLESHEET_LINKS = 32
private const val MAX_STYLESHEET_BYTES = 1_048_576
private const val MAX_STYLESHEET_LOADS = 64
private const val MAX_STYLESHEET_VISITS = 128
private const val MAX_STYLESHEET_DEPTH = 12
private const val MAX_STYLESHEET_HREF = 4_096
private const val MAX_STYLESHEET_INSTRUCTION = 16_384

internal data class SvgStyleSheetLink(val href: String, val media: String?)

internal class CssLayer(private val depth: Int = 0) {
    private var children: MutableMap<String, CssLayer>? = null
    var order: Int = 0
        private set

    // An empty path creates a new anonymous layer. A named path can reopen an existing layer.
    fun declare(path: List<String>): CssLayer? {
        if (depth + maxOf(1, path.size) > MAX_CSS_LAYER_DEPTH) return null
        if (path.isEmpty()) return child(null)
        var layer = this
        for (name in path) layer = layer.child(name)
        return layer
    }

    private fun child(name: String?): CssLayer {
        val layers = children ?: LinkedHashMap<String, CssLayer>().also { children = it }
        // The anonymous key is unique and outside the CSS identifier domain.
        val key = name ?: "\u0000${layers.size}"
        return layers.getOrPut(key) { CssLayer(depth + 1) }
    }

    fun assignOrder(first: Int): Int {
        var next = first
        // Each parent's direct declarations follow its nested layers in normal cascade order.
        children?.values?.forEach { next = it.assignOrder(next) }
        order = next
        return next + 1
    }
}

private const val MAX_CSS_LAYER_DEPTH = 48

private fun CssCursor.layerName(): List<String>? {
    val path = ArrayList<String>(1)
    do {
        val name = ident() ?: return null
        if (cssWideKeyword(name) != null || path.size == MAX_CSS_LAYER_DEPTH) return null
        path.add(name)
        skipComments()
        if (peek() != '.') return path
        take()
        skipComments()
    } while (true)
}

internal fun parseCssLayerNames(cursor: CssCursor): List<List<String>>? {
    val layers = ArrayList<List<String>>()
    while (true) {
        cursor.skipSpaceAndComments()
        layers.add(cursor.layerName() ?: return null)
        cursor.skipSpaceAndComments()
        if (cursor.ended) return layers
        if (cursor.take() != ',') return null
    }
}

internal fun parseCssLayerBlock(cursor: CssCursor): List<String>? {
    cursor.skipSpaceAndComments()
    if (cursor.ended) return emptyList()
    val path = cursor.layerName() ?: return null
    cursor.skipSpaceAndComments()
    return path.takeIf { cursor.ended }
}

internal class CssImport(
    val href: String,
    val layer: List<String>?,
    val supports: String?,
    val media: String?,
)

internal fun parseCssImport(cursor: CssCursor, source: String): CssImport? {
    cursor.skipSpaceAndComments()
    val href = cursor.stringOrUrl() ?: return null
    cursor.skipSpaceAndComments()
    val layer = when {
        cursor.takeIdent("layer", followedByParen = true) -> {
            cursor.take()
            cursor.skipSpaceAndComments()
            val path = cursor.layerName() ?: return null
            cursor.skipSpaceAndComments()
            if (cursor.take() != ')') return null
            path
        }
        cursor.takeIdent("layer") -> emptyList()
        else -> null
    }
    cursor.skipSpaceAndComments()
    val supports = if (cursor.takeIdent("supports", followedByParen = true)) {
        cursor.take()
        val condition = cursor.until(")").trim()
        if (condition.isEmpty() || cursor.take() != ')') return null
        condition
    } else null
    cursor.skipSpaceAndComments()
    val media = if (cursor.ended) null else source.substring(cursor.position)
    return CssImport(href, layer, supports, media)
}

internal fun parseCssNamespace(cursor: CssCursor): Pair<String, String>? {
    cursor.skipSpaceAndComments()
    val prefix = if (cursor.peek() == '\'' || cursor.peek() == '"') "" else {
        if (cursor.takeIdent("url", followedByParen = true)) {
            cursor.take()
            val value = cursor.url() ?: return null
            cursor.skipSpaceAndComments()
            return if (cursor.ended) "" to value else null
        }
        cursor.ident() ?: return null
    }
    cursor.skipSpaceAndComments()
    val uri = cursor.stringOrUrl() ?: return null
    cursor.skipSpaceAndComments()
    return if (cursor.ended) prefix to uri else null
}

private fun CssCursor.stringOrUrl(): String? = when (val first = peek()) {
    '\'', '"' -> {
        take()
        string(first)
    }
    else -> if (takeIdent("url", followedByParen = true)) {
        take()
        url()
    } else null
}

/** Owns the caller's stylesheet cache for one root render. */
internal class SvgStyleSheets(
    val links: List<SvgStyleSheetLink>,
    private val loader: ((String) -> String?)?,
    additionalCss: String?,
    maxBytes: Int,
) {
    private val byteLimit = maxBytes.coerceIn(0, MAX_STYLESHEET_BYTES)
    private var remainingBytes = byteLimit
    val additionalCss = additionalCss?.let(::accept)
    private val cache = HashMap<String, String?>()

    fun newPass(): Pass? = if (loader == null) null else Pass()

    inner class Pass {
        private val active = HashSet<String>()
        private var remainingVisits = MAX_STYLESHEET_VISITS
        private var remainingWork = byteLimit * 2

        fun read(href: String, base: String?, readRules: (String, String) -> Unit) {
            if (remainingVisits == 0 || remainingWork == 0 || active.size == MAX_STYLESHEET_DEPTH) return
            remainingVisits--
            val resolved = resolveSvgResourceUri(href, base, MAX_STYLESHEET_HREF) ?: return
            if (resolved in active) return
            val css = load(resolved) ?: return
            if (css.length > remainingWork) return
            remainingWork -= css.length
            active.add(resolved)
            try {
                readRules(css, resolved)
            } finally {
                active.remove(resolved)
            }
        }
    }

    private fun load(href: String): String? {
        if (href in cache) return cache[href]
        if (cache.size == MAX_STYLESHEET_LOADS || remainingBytes == 0) return null
        val css = loader?.invoke(href)?.let(::accept)
        cache[href] = css
        return css
    }

    private fun accept(css: String): String? {
        if (css.length > remainingBytes) return null
        var index = 0
        var bytes = 0
        while (index < css.length) {
            val char = css[index++]
            bytes += when {
                char <= '\u007f' -> 1
                char <= '\u07ff' -> 2
                char.isHighSurrogate() && css.getOrNull(index)?.isLowSurrogate() == true -> {
                    index++
                    4
                }
                else -> 3
            }
            if (bytes > remainingBytes) return null
        }
        remainingBytes -= bytes
        return css
    }
}

private const val XML_WHITESPACE = " \t\r\n"
private val styleSheetPseudoAttribute = Regex("""([A-Za-z_:][A-Za-z0-9_.:-]*)[ \t\r\n]*=[ \t\r\n]*(?:"([^"<]*)"|'([^'<]*)')""")

internal fun parseSvgStyleSheetInstruction(source: String): SvgStyleSheetLink? {
    val target = "xml-stylesheet"
    if (source.length > MAX_STYLESHEET_INSTRUCTION || !source.startsWith(target)) return null
    var position = target.length
    val attributes = HashMap<String, String>()
    while (position < source.length) {
        if (source[position] !in XML_WHITESPACE) return null
        do position++ while (position < source.length && source[position] in XML_WHITESPACE)
        if (position == source.length) break
        val attribute = styleSheetPseudoAttribute.matchAt(source, position) ?: return null
        val name = attribute.groupValues[1]
        val raw = (attribute.groups[2] ?: attribute.groups[3])?.value ?: return null
        val value = decodeStyleSheetPseudoAttribute(raw) ?: return null
        if (attributes.put(name, value) != null) return null
        position = attribute.range.last + 1
    }
    if (attributes["alternate"]?.let { it != "no" } == true) return null
    if (attributes["type"]?.let { !it.substringBefore(';').trim().equals("text/css", ignoreCase = true) } == true) return null
    val href = attributes["href"]?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_STYLESHEET_HREF } ?: return null
    return SvgStyleSheetLink(href, attributes["media"]?.takeUnless(String::isBlank))
}

private fun decodeStyleSheetPseudoAttribute(raw: String): String? {
    var start = raw.indexOf('&')
    if (start < 0) return raw
    val result = StringBuilder(raw.length).append(raw, 0, start)
    while (start >= 0) {
        val end = raw.indexOf(';', start + 1)
        if (end < 0) return null
        val codePoint = when (val reference = raw.substring(start + 1, end)) {
            "amp" -> '&'.code
            "apos" -> '\''.code
            "gt" -> '>'.code
            "lt" -> '<'.code
            "quot" -> '"'.code
            else -> {
                if (!reference.startsWith('#')) return null
                val hex = reference.startsWith("#x")
                val digits = reference.substring(if (hex) 2 else 1)
                if (!digits.all { it in '0'..'9' || hex && (it in 'a'..'f' || it in 'A'..'F') }) return null
                digits.toIntOrNull(if (hex) 16 else 10) ?: return null
            }
        }
        when (codePoint) {
            0x09, 0x0a, 0x0d, in 0x20..0xd7ff, in 0xe000..0xfffd -> result.append(codePoint.toChar())
            in 0x10000..0x10ffff -> {
                val offset = codePoint - 0x10000
                result.append((0xd800 + (offset shr 10)).toChar())
                result.append((0xdc00 + (offset and 0x3ff)).toChar())
            }
            else -> return null
        }
        start = raw.indexOf('&', end + 1)
        result.append(raw, end + 1, if (start < 0) raw.length else start)
    }
    return result.toString()
}

private val svgUriScheme = Regex("[A-Za-z][A-Za-z0-9+.-]*:")

private data class SvgResourceUri(val scheme: String, val authority: String, val path: String, val query: String) {
    val opaque: Boolean get() = scheme.isNotEmpty() && authority.isEmpty() && !path.startsWith('/')
}

private fun svgResourceUri(href: String): SvgResourceUri {
    val scheme = svgUriScheme.matchAt(href, 0)?.value.orEmpty()
    val queryStart = href.indexOf('?').takeIf { it >= 0 } ?: href.length
    val pathStart = if (href.startsWith("//", scheme.length)) {
        val slash = href.indexOf('/', scheme.length + 2)
        if (slash < 0) queryStart else minOf(slash, queryStart)
    } else scheme.length
    return SvgResourceUri(scheme, href.substring(scheme.length, pathStart), href.substring(pathStart, queryStart), href.substring(queryStart))
}

internal fun resolveSvgResourceUri(href: String, base: String?, maxLength: Int = 65_536): String? {
    val source = href.substringBefore('#').trim()
    if (source.isEmpty() || source.length > maxLength || source.any { it < ' ' || it == '\u007f' }) return null
    val reference = svgResourceUri(source)
    if (reference.opaque) return source
    val parent = base?.let(::svgResourceUri)
    val resolved = when {
        reference.scheme.isNotEmpty() || parent == null -> reference
        reference.authority.isNotEmpty() -> reference.copy(scheme = parent.scheme)
        parent.opaque -> return null
        reference.path.isEmpty() -> parent.copy(query = reference.query)
        reference.path.startsWith('/') -> parent.copy(path = reference.path, query = reference.query)
        else -> {
            val slash = parent.path.lastIndexOf('/')
            val directory = if (slash < 0 && parent.authority.isNotEmpty()) "/" else parent.path.substring(0, slash + 1)
            parent.copy(path = directory + reference.path, query = reference.query)
        }
    }
    val path = normalizedSvgResourcePath(resolved.path)
    return (resolved.scheme + resolved.authority + path + resolved.query)
        .takeIf { it.isNotEmpty() && it.length <= maxLength }
}

private fun normalizedSvgResourcePath(path: String): String {
    if (!path.startsWith('.') && "/." !in path) return path
    val absolute = path.startsWith('/')
    val parts = path.split('/')
    val segments = ArrayList<String>(parts.size)
    for (index in (if (absolute) 1 else 0)..parts.lastIndex) {
        when (val part = parts[index]) {
            "." -> if (index == parts.lastIndex && segments.isNotEmpty()) segments.add("")
            ".." -> if (segments.isNotEmpty() && segments.last() != "..") {
                segments.removeAt(segments.lastIndex)
                if (index == parts.lastIndex && segments.isNotEmpty()) segments.add("")
            } else if (!absolute) {
                segments.add(part)
                if (index == parts.lastIndex) segments.add("")
            }
            else -> segments.add(part)
        }
    }
    if (!absolute && (segments.isEmpty() || segments.size == 1 && segments[0].isEmpty())) return "./"
    return segments.joinToString("/", prefix = if (absolute) "/" else "")
}
