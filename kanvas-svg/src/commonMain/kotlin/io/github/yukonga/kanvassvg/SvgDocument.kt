package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.svgXmlBytes

private const val SVG_NAMESPACE = "http://www.w3.org/2000/svg"
private const val XHTML_NAMESPACE = "http://www.w3.org/1999/xhtml"
private const val XLINK_NAMESPACE = "http://www.w3.org/1999/xlink"
private const val XML_NAMESPACE = "http://www.w3.org/XML/1998/namespace"
internal const val SVG_MAX_REFERENCE_DEPTH = 48
internal const val SVG_MAX_WORK = 16_384

private val readmeElements = setOf(
    "svg", "g", "defs", "title", "desc", "path", "rect", "circle", "ellipse", "line", "polyline", "polygon",
    "text", "tspan", "linearGradient", "radialGradient", "stop", "clipPath", "mask", "metadata", "symbol", "use", "pattern",
    "filter", "feGaussianBlur", "feOffset", "feMerge", "feMergeNode", "feColorMatrix", "feBlend", "feFlood",
    "feComposite", "feDropShadow",
)
private val staticElements = readmeElements + svgFontDefinitionElements + setOf(
    "altGlyph",
    "a", "switch", "style", "image", "foreignObject", "marker", "textPath", "tref", "textArea", "tbreak", "view", "solidColor", "feComponentTransfer",
    "feFuncR", "feFuncG", "feFuncB", "feFuncA", "feConvolveMatrix", "feDiffuseLighting", "feSpecularLighting",
    "feDistantLight", "fePointLight", "feSpotLight", "feDisplacementMap", "feImage", "feMorphology", "feTile", "feTurbulence",
    "color-profile",
)
private val gradientElements = setOf("linearGradient", "radialGradient")
private val readmeHrefElements = gradientElements + setOf("use", "pattern")
private val readmePaint = setOf("fill", "stroke", "clip-path", "mask", "filter", "pattern")
private val conditionalSeparator = Regex("[ \\t\\r\\n]+")
private const val SVG11_FEATURE = "http://www.w3.org/TR/SVG11/feature#"
private val svg11Features = setOf(
    "CoreAttribute", "Structure", "BasicStructure", "ContainerAttribute", "ConditionalProcessing", "Image", "Style",
    "ViewportAttribute", "Shape", "Text", "BasicText", "PaintAttribute", "BasicPaintAttribute", "OpacityAttribute",
    "GraphicsAttribute", "BasicGraphicsAttribute", "Marker", "ColorProfile", "Gradient", "Pattern", "Clip",
    "BasicClip", "Mask", "Filter", "BasicFilter", "Font", "BasicFont", "Hyperlinking", "Extensibility", "View",
    "XlinkAttribute", "SVG-static",
).mapTo(HashSet()) { SVG11_FEATURE + it }
private const val SVG_TINY_FEATURE = "http://www.w3.org/Graphics/SVG/feature/1.2/#"
private val svgTinyFeatures = setOf(
    "CoreAttribute", "Structure", "ConditionalProcessing", "ConditionalProcessingAttribute", "Image", "Shape",
    "Text", "PaintAttribute", "OpacityAttribute", "GraphicsAttribute", "Gradient", "SolidColor", "Hyperlinking",
    "XlinkAttribute", "ViewportAttribute", "TextFlow", "Font",
).mapTo(HashSet()) { SVG_TINY_FEATURE + it }

internal val svgRasterMimeTypes = setOf("image/png", "image/jpeg", "image/gif", "image/webp", "image/avif")
internal const val SVG_MIME_TYPE = "image/svg+xml"
private const val SVG_ID = "[^\\p{C}\\p{Z}\"'<>\\\\()]+"
private val localHref = Regex("#($SVG_ID)")
private val localPaint = Regex(
    "url\\(\\s*(?:(['\"])\\s*#([^\"'<>\\\\()\\p{C}]+?)\\s*\\1|#($SVG_ID))\\s*\\)(?:\\s*([a-z]+|#[0-9a-f]+|(?:rgba?|hsla?)\\([0-9.,%+\\s-]+\\)))?",
    RegexOption.IGNORE_CASE,
)

internal class SvgXmlBase(val value: String, val parent: SvgXmlBase?)

internal class SvgXmlAttribute(val name: String, val namespace: String, val value: String)

internal class SvgNode(
    val name: String,
    val attributes: Map<String, String>,
    val children: List<SvgNode>,
    val text: String = "",
    val inTextSubtree: Boolean = false,
    val xmlBase: SvgXmlBase? = null,
    val isXhtml: Boolean = false,
    val namespace: String = if (isXhtml) XHTML_NAMESPACE else "",
    val originalAttributes: List<SvgXmlAttribute>? = null,
) {
    operator fun get(name: String): String? = attributes[name]

    fun passesRenderingConditions(resources: SvgFontResources? = null, documentHasFont: ((String) -> Boolean)? = null): Boolean {
        this["requiredExtensions"]?.let { extensions ->
            if (extensions.split(conditionalSeparator).any { it != XHTML_NAMESPACE }) return false
        }
        val features = this["requiredFeatures"]
        if (features != null && !features.split(conditionalSeparator).all { it in svg11Features || it in svgTinyFeatures }) return false
        val formats = this["requiredFormats"]
        if (formats != null && !formats.split(conditionalSeparator).all { type ->
            val mime = type.lowercase()
            mime == SVG_MIME_TYPE || mime in svgRasterMimeTypes
        }) return false
        this["requiredFonts"]?.let { value ->
            val fonts = svgFontFamilies(value) ?: return false
            if (!fonts.all {
                    (it.quoted || it.name.lowercase() !in svgGenericFontFamilies) &&
                        (documentHasFont?.invoke(it.name) == true || (resources?.hasFamily(it.name) ?: svgHasFontFamily(it.name)))
                }) return false
        }
        val languages = this["systemLanguage"] ?: return true
        val language = svgSystemLanguageTag()
        return languages.split(',').any { entry ->
            val tag = entry.trim()
            tag.isNotEmpty() && (language.equals(tag, true) || language.startsWith("$tag-", true))
        }
    }
}

internal data class SvgViewport(
    val width: Float, val height: Float, val left: Float = 0f, val top: Float = 0f,
    val cssWidth: Float = width, val cssHeight: Float = height,
    val rootFontSize: Float = 16f,
    val dpi: Float = 96f,
) {
    val diagonal: Float get() = kotlin.math.hypot(width, height) * 0.70710677f

    fun userCoordinates(width: Float, height: Float, left: Float = 0f, top: Float = 0f): SvgViewport =
        if (width == this.width && height == this.height && left == this.left && top == this.top) this
        else SvgViewport(width, height, left, top, cssWidth, cssHeight, rootFontSize, dpi)
}

/** Selects the SVG features accepted by the parser. */
public enum class SvgInput {
    /** Static SVG including stylesheets and supported embedded image data. */
    Static,

    /** Restricted subset used for sanitized README and registry assets. */
    Readme,
}

internal class SvgDocument(
    val root: SvgNode,
    val ids: Map<String, SvgNode>,
    val styleSheetLinks: List<SvgStyleSheetLink> = emptyList(),
    private val referenceText: String = "",
    private val textIds: Map<String, TextSpan> = emptyMap(),
) {
    class TextSpan(val start: Int) {
        var end = start
    }

    fun textById(id: String): String? {
        val span = textIds[id] ?: return null
        require(span.end - span.start <= 65_536) { "SVG referenced text exceeds limits" }
        return referenceText.substring(span.start, span.end)
    }
}

internal class SvgLimitException(val reason: SvgFailureReason, message: String) : IllegalArgumentException(message)

internal fun parseSvgInputResult(bytes: ByteArray, options: SvgParseOptions): SvgResult<SvgDocument> = try {
    if (bytes.size > options.maxBytes) {
        throw SvgLimitException(
            SvgFailureReason.InputLimitExceeded,
            "SVG input (${bytes.size} bytes) exceeds maxBytes (${options.maxBytes})",
        )
    }
    val xml = if (options.input == SvgInput.Static) {
        try {
            svgXmlBytes(bytes, options.maxBytes)
        } catch (error: IllegalArgumentException) {
            val message = error.message
            if (message != null && (message.contains("limit", ignoreCase = true) ||
                message.contains("exceeds the expected size", ignoreCase = true))
            ) {
                throw SvgLimitException(SvgFailureReason.InputLimitExceeded, message)
            }
            throw error
        }
    } else bytes
    SvgResult.Success(parseSvg(xml, options.input, options.maxBytes, options.maxElements, options.maxDepth))
} catch (error: SvgLimitException) {
    SvgResult.Failure(error.reason, error.message)
} catch (error: IllegalArgumentException) {
    val message = error.message
    val reason = when {
        message == null -> SvgFailureReason.InvalidInput
        message.contains("byte limit", ignoreCase = true) ||
            message.contains("Expanded SVG XML exceeds", ignoreCase = true) -> SvgFailureReason.InputLimitExceeded
        message.contains("entity nesting exceeds", ignoreCase = true) ||
            message.contains("entities exceed", ignoreCase = true) -> SvgFailureReason.ComplexityLimitExceeded
        else -> SvgFailureReason.InvalidInput
    }
    SvgResult.Failure(reason, message)
}

internal fun parseSvgInput(bytes: ByteArray, maxBytes: Int, input: SvgInput): SvgDocument? =
    if (maxBytes <= 0) null
    else parseSvgInputResult(bytes, SvgParseOptions { this.input = input; this.maxBytes = maxBytes }).getOrNull()

internal fun parseSvg(
    bytes: ByteArray,
    input: SvgInput,
    maxBytes: Int = bytes.size,
    maxElements: Int = SvgParseOptions.DEFAULT_MAX_ELEMENTS,
    maxDepth: Int = SvgParseOptions.DEFAULT_MAX_DEPTH,
    chargeExpandedBytes: ((Int) -> Unit)? = null,
): SvgDocument = readSvgXml(bytes, input, maxBytes, chargeExpandedBytes) { parser, declaredIdAttributes ->
    parseSvg(parser, input, declaredIdAttributes, maxElements, maxDepth)
}

private fun parseSvg(
    parser: SvgXmlReader,
    input: SvgInput,
    declaredIdAttributes: Map<String, String>,
    maxElements: Int,
    maxDepth: Int,
): SvgDocument {
    val readme = input == SvgInput.Readme
    val allowed = if (readme) readmeElements else staticElements
    val ids = HashMap<String, SvgNode>()
    val references = ArrayList<Triple<SvgNode, String, String>>()
    var count = 0
    val textIds = if (readme) null else HashMap<String, SvgDocument.TextSpan>()
    var referenceText: StringBuilder? = null
    var activeTextSpans = 0

    fun svgNamespace(): Boolean = parser.namespace.isEmpty() || parser.namespace == SVG_NAMESPACE

    fun qualifiedName(prefix: String, localName: String): String =
        if (prefix.isEmpty()) localName else "$prefix:$localName"

    fun xmlTextId(allowSvgId: Boolean = false): String? {
        val declaredAttribute = if (declaredIdAttributes.isEmpty()) null
            else declaredIdAttributes[qualifiedName(parser.prefix, parser.name)]
        for (index in 0 until parser.attributeCount) {
            val name = parser.attributeName(index)
            val namespace = parser.attributeNamespace(index)
            if (name == "id" && (namespace == XML_NAMESPACE || allowSvgId && namespace.isEmpty()) ||
                declaredAttribute != null && declaredAttribute == qualifiedName(parser.attributePrefix(index), name)
            ) {
                val value = parser.attributeValue(index).trim()
                if (value.length in 1..65_536) return value
            }
        }
        return null
    }

    // Keep text ranges in XML document order, including IDs outside the rendering tree.
    fun beginTextSpan(id: String?): SvgDocument.TextSpan? {
        if (textIds == null || id.isNullOrEmpty() || id in textIds) return null
        return SvgDocument.TextSpan(referenceText?.length ?: 0).also {
            textIds[id] = it
            activeTextSpans++
        }
    }

    fun appendReferenceText(content: String) {
        if (activeTextSpans == 0 || content.isEmpty()) return
        (referenceText ?: StringBuilder().also { referenceText = it }).append(content)
    }

    fun endTextSpan(span: SvgDocument.TextSpan?) {
        if (span == null) return
        span.end = referenceText?.length ?: 0
        activeTextSpans--
    }

    fun skipElement() {
        if (++count > maxElements || parser.depth > maxDepth) {
            throw SvgLimitException(SvgFailureReason.ComplexityLimitExceeded, "SVG element count or depth exceeds limits")
        }
        val span = beginTextSpan(xmlTextId(allowSvgId = parser.namespace == SVG_NAMESPACE))
        while (true) {
            when (parser.next()) {
                SvgXmlToken.Start -> skipElement()
                SvgXmlToken.End -> break
                SvgXmlToken.Text -> if (activeTextSpans != 0) appendReferenceText(requireNotNull(parser.text))
                SvgXmlToken.Done, SvgXmlToken.Doctype -> throw IllegalArgumentException("Invalid SVG XML")
                SvgXmlToken.Instruction, SvgXmlToken.Other -> Unit
            }
        }
        endTextSpan(span)
    }

    fun element(inTextSubtree: Boolean = false, parentBase: SvgXmlBase? = null, xhtml: Boolean = false): SvgNode {
        if (++count > maxElements || parser.depth > maxDepth || parser.attributeCount > 64) {
            throw SvgLimitException(SvgFailureReason.ComplexityLimitExceeded, "SVG element count, depth, or attribute count exceeds limits")
        }
        val name = parser.name
        require(xhtml || name in allowed && svgNamespace())
        val foreignContent = xhtml || name == "foreignObject"
        val attributes = LinkedHashMap<String, String>(parser.attributeCount)
        val refs = ArrayList<Pair<String, String>>()
        var readmeHref: String? = null
        var svgId: String? = null
        var preserveOriginalAttributes = false
        for (index in 0 until parser.attributeCount) {
            val attr = parser.attributeName(index)
            val namespace = parser.attributeNamespace(index)
            val rawValue = parser.attributeValue(index)
            val value = if (name == "glyph" && attr == "unicode" ||
                (name == "hkern" || name == "vkern") && (attr == "u1" || attr == "u2")
            ) rawValue else rawValue.trim()
            val embeddedImage = if (xhtml) name == "img" && attr == "src"
                else (name == "image" || name == "feImage") && attr == "href"
            val embedded = !readme && (embeddedImage && value.startsWith("data:image/", ignoreCase = true) ||
                name == "color-profile" && attr == "href" && value.startsWith("data:", ignoreCase = true))
            require(embedded || value.length <= 65_536)
            if (attr.startsWith("on", ignoreCase = true)) {
                require(!readme)
                continue
            }
            if (!readme && (namespace.isNotEmpty() || rawValue != value)) preserveOriginalAttributes = true
            val key = when (namespace) {
                "" -> attr
                XML_NAMESPACE -> "xml:$attr"
                XLINK_NAMESPACE -> if (attr == "href" && !xhtml) attr else continue
                else -> continue
            }
            require(!readme || attr != "style")
            when {
                key == "href" -> {
                    val id = if (readme) {
                        require(name in readmeHrefElements)
                        requireNotNull(svgHref(value))
                    } else null
                    if (namespace == XLINK_NAMESPACE && "href" in attributes) continue
                    readmeHref = id
                }
                readme && value.contains("url(", ignoreCase = true) -> {
                    require(key in readmePaint)
                    val paint = requireNotNull(localPaint.matchEntire(value))
                    require(paint.groups[4] == null || key == "fill" || key == "stroke")
                    refs.add(key to paint.localPaintId())
                }
            }
            attributes[key] = value
            if (key == "id" && !xhtml) svgId = value
        }
        readmeHref?.let { refs.add("href" to it) }
        val children = ArrayList<SvgNode>()
        val xmlBase = if (readme) null else attributes["xml:base"]?.takeIf(String::isNotEmpty)
            ?.let { SvgXmlBase(it, parentBase) } ?: parentBase
        // Selectors use expanded XML names and original values, before SVG aliases and trimming.
        val originalAttributes = if (preserveOriginalAttributes) List(parser.attributeCount) { index ->
            SvgXmlAttribute(parser.attributeName(index), parser.attributeNamespace(index), parser.attributeValue(index))
        } else null
        val node = SvgNode(
            name, attributes, children, inTextSubtree = inTextSubtree, xmlBase = xmlBase, isXhtml = xhtml,
            namespace = parser.namespace, originalAttributes = originalAttributes,
        )
        // Match SVG fragment lookup in document order, even when an export repeats an ID.
        val elementId = attributes["id"] ?: attributes["xml:id"]
        if (!xhtml && elementId != null && elementId !in ids) ids[elementId] = node
        val textSpan = if (readme) null else beginTextSpan(svgId ?: attributes["xml:id"] ?: xmlTextId())
        val text = StringBuilder()
        fun flushText() {
            if (text.isEmpty()) return
            children.add(SvgNode("#text", emptyMap(), emptyList(), text.toString()))
            text.clear()
        }
        while (true) {
            when (parser.next()) {
                SvgXmlToken.Start -> {
                    val styleLink = !readme && parser.namespace == XHTML_NAMESPACE && parser.name == "link"
                    val childIsXhtml = styleLink || foreignContent && parser.namespace == XHTML_NAMESPACE
                    val supported = when {
                        styleLink -> true
                        childIsXhtml -> parser.name !in skippedXhtmlElements
                        foreignContent -> parser.namespace == SVG_NAMESPACE && (parser.name == "svg" || parser.name == "style")
                        else -> svgNamespace() && parser.name in allowed
                    }
                    if (readme || supported) {
                        flushText()
                        val childInText = !foreignContent && (inTextSubtree || name == "text" || name == "textArea")
                        children.add(element(childInText, xmlBase, childIsXhtml))
                    } else {
                        skipElement()
                    }
                }
                SvgXmlToken.End -> break
                SvgXmlToken.Text -> {
                    val content = requireNotNull(parser.text)
                    appendReferenceText(content)
                    if (foreignContent || name in textContainers) {
                        require(text.length + content.length <= 65_536)
                        text.append(content)
                    }
                }
                SvgXmlToken.Doctype, SvgXmlToken.Done -> throw IllegalArgumentException("Invalid SVG XML")
                SvgXmlToken.Instruction -> require(!readme)
                SvgXmlToken.Other -> Unit
            }
        }
        endTextSpan(textSpan)
        flushText()
        for ((attribute, id) in refs) references.add(Triple(node, attribute, id))
        return node
    }

    var root: SvgNode? = null
    var styleSheetLinks: MutableList<SvgStyleSheetLink>? = null
    while (true) {
        when (parser.next()) {
            SvgXmlToken.Start -> {
                require(root == null && parser.name == "svg")
                root = element()
            }
            SvgXmlToken.Done -> break
            SvgXmlToken.Doctype -> require(!readme && root == null && !hasUnquotedBracket(parser.text))
            SvgXmlToken.Instruction -> {
                require(!readme)
                if (root == null && (styleSheetLinks?.size ?: 0) < MAX_SVG_STYLESHEET_LINKS) {
                    parseSvgStyleSheetInstruction(parser.text.orEmpty())?.let { link ->
                        (styleSheetLinks ?: ArrayList<SvgStyleSheetLink>().also { styleSheetLinks = it }).add(link)
                    }
                }
            }
            SvgXmlToken.End, SvgXmlToken.Text, SvgXmlToken.Other -> Unit
        }
    }
    return SvgDocument(
        requireNotNull(root), ids, styleSheetLinks.orEmpty(), referenceText?.toString().orEmpty(), textIds.orEmpty(),
    ).also {
        if (readme) validateReadmeReferences(it, references)
    }
}

private fun hasUnquotedBracket(text: String?): Boolean {
    if (text == null) return false
    var quote: Char? = null
    for (char in text) {
        when {
            char == quote -> quote = null
            quote != null -> Unit
            char == '\'' || char == '"' -> quote = char
            char == '[' -> return true
        }
    }
    return false
}

private val textContainers = setOf("text", "textArea", "tspan", "textPath", "tref", "altGlyph", "a", "style", "title", "desc")
private val skippedXhtmlElements = setOf("script", "iframe", "object", "embed", "template", "head")

private fun validateReadmeReferences(document: SvgDocument, references: List<Triple<SvgNode, String, String>>) {
    val targets = HashMap<SvgNode, MutableList<SvgNode>>()
    for ((source, attribute, id) in references) {
        val target = document.ids[id] ?: continue
        val valid = when (attribute) {
            "clip-path" -> target.name == "clipPath"
            "mask" -> target.name == "mask"
            "href" -> when (source.name) {
                "use" -> true
                "pattern" -> target.name == "pattern"
                else -> target.name in gradientElements
            }
            else -> true
        }
        require(valid)
        targets.getOrPut(source, ::ArrayList).add(target)
    }
    val measured = HashMap<SvgNode, Pair<Int, Int>>()
    fun measure(node: SvgNode, remainingDepth: Int): Pair<Int, Int> {
        require(remainingDepth > 0)
        measured[node]?.let {
            require(it.first in 1..remainingDepth)
            return it
        }
        measured[node] = 0 to 0
        var depth = 1
        var count = 1
        fun add(child: SvgNode) {
            if (child.name == "#text") return
            val (childDepth, childCount) = measure(child, remainingDepth - 1)
            count += childCount
            require(count <= SVG_MAX_WORK)
            depth = maxOf(depth, childDepth + 1)
        }
        node.children.forEach(::add)
        targets[node]?.forEach(::add)
        return (depth to count).also { measured[node] = it }
    }
    measure(document.root, SVG_MAX_REFERENCE_DEPTH)
}

internal class SvgPaintUrl(val href: String, val fallback: String)

internal fun svgUrlHref(value: String?): String? = svgPaintUrl(value)?.takeIf { it.fallback.isEmpty() }?.href

internal fun svgPaintUrl(value: String?): SvgPaintUrl? {
    if (value == null || !value.startsWith("url(", ignoreCase = true)) return null
    val cursor = CssCursor(value.substring(4))
    cursor.skipSpace()
    val href = when (val quote = cursor.peek()) {
        '\'', '"' -> {
            cursor.take()
            cursor.string(quote)?.trim() ?: return null
        }
        else -> cursor.until(")").trimEnd().takeUnless { url ->
            url.any { it.isWhitespace() || it == '\'' || it == '"' || it == '(' }
        } ?: return null
    }
    cursor.skipSpace()
    if (cursor.take() != ')' || href.isEmpty()) return null
    return SvgPaintUrl(href, value.substring(4 + cursor.position).trim())
}

internal fun svgHref(value: String?): String? = value?.trim()?.let {
    localHref.matchEntire(it)?.groupValues?.get(1)?.let(::decodeLocalId)
}

private fun MatchResult.localPaintId(): String = decodeLocalId(groupValues[2].ifEmpty { groupValues[3] })

private fun decodeLocalId(id: String): String {
    if ('%' !in id) return id
    val bytes = id.encodeToByteArray()
    var read = bytes.indexOf('%'.code.toByte())
    var write = read
    while (read < bytes.size) {
        val next = bytes[read++]
        if (next == '%'.code.toByte() && read + 1 < bytes.size) {
            val high = bytes[read].toInt().toChar().digitToIntOrNull(16)
            val low = bytes[read + 1].toInt().toChar().digitToIntOrNull(16)
            if (high != null && low != null) {
                bytes[write++] = ((high shl 4) or low).toByte()
                read += 2
                continue
            }
        }
        bytes[write++] = next
    }
    return bytes.decodeToString(endIndex = write)
}

