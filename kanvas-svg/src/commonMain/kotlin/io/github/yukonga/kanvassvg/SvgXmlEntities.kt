package io.github.yukonga.kanvassvg

import kotlin.text.CharacterCodingException

private const val MaxDtdDeclarations = 64
private const val MaxEntityDepth = 16
private const val MaxEntityName = 128
private const val MaxEntityText = 65_536
private const val MaxEntityCache = 1_048_576
private const val Doctype = "<!DOCTYPE"
private const val Entity = "<!ENTITY"
private const val Attlist = "<!ATTLIST"
private const val XmlSpace = " \t\r\n"
private val predefinedEntities = setOf("amp", "apos", "gt", "lt", "quot")

/** On Android, leave ordinary inputs to the native reader, including its encoding detection. */
internal fun svgXmlMayHaveInternalSubset(bytes: ByteArray): Boolean {
    if (svgIsUtf16(bytes)) return true
    var index = if (svgHasUtf8Bom(bytes)) 3 else 0
    fun startsWith(token: String): Boolean = token.indices.all {
        bytes.getOrNull(index + it)?.toInt() == token[it].code
    }
    while (index < bytes.size) {
        val end = when {
            bytes[index].toInt().toChar() in XmlSpace -> {
                index++
                continue
            }
            startsWith("<!--") -> {
                index += 4
                "-->"
            }
            startsWith("<?") -> {
                index += 2
                "?>"
            }
            else -> break
        }
        while (index < bytes.size && !startsWith(end)) index++
        if (index == bytes.size) return false
        index += end.length
    }
    if (!startsWith(Doctype)) return false
    index += Doctype.length
    var quote: Char? = null
    while (index < bytes.size) {
        val char = bytes[index++].toInt().toChar()
        when {
            char == quote -> quote = null
            quote != null -> Unit
            char == '\'' || char == '"' -> quote = char
            char == '[' -> return true
            char == '>' -> return false
        }
    }
    return false
}

internal fun decodeSvgXml(bytes: ByteArray): String = try {
    if (svgIsUtf16(bytes)) {
        require(bytes.size % 2 == 0) { "Incomplete UTF-16 SVG" }
        val lead = svgXmlLead(bytes)
        val littleEndian = lead == 0xfffe || lead == 0x3c00
        val start = if (lead == 0xfffe || lead == 0xfeff) 2 else 0
        buildString((bytes.size - start) / 2) {
            for (index in start until bytes.size step 2) {
                val first = bytes[index].toInt() and 255
                val second = bytes[index + 1].toInt() and 255
                append((if (littleEndian) first or (second shl 8) else (first shl 8) or second).toChar())
            }
        }
    } else {
        bytes.decodeToString(startIndex = if (svgHasUtf8Bom(bytes)) 3 else 0, throwOnInvalidSequence = true)
    }
} catch (error: CharacterCodingException) {
    throw IllegalArgumentException("Invalid SVG XML encoding", error)
}

private fun svgXmlLead(bytes: ByteArray): Int =
    (bytes[0].toInt() and 255) shl 8 or (bytes[1].toInt() and 255)

private fun svgIsUtf16(bytes: ByteArray): Boolean {
    if (bytes.size < 2) return false
    // Do not misclassify UTF-32LE BOM (FF FE 00 00) as UTF-16LE.
    if (bytes.size >= 4 && bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte() &&
        bytes[2] == 0.toByte() && bytes[3] == 0.toByte()
    ) return false
    return when (svgXmlLead(bytes)) {
        0xfffe, 0xfeff, 0x3c00, 0x003c -> true
        else -> false
    }
}

private fun svgHasUtf8Bom(bytes: ByteArray): Boolean = bytes.size >= 3 &&
    bytes[0] == 0xef.toByte() && bytes[1] == 0xbb.toByte() && bytes[2] == 0xbf.toByte()

internal class SvgXmlSource(val text: String, val declaredIdAttributes: Map<String, String>, val utf8Size: Int)

/** Removes the internal subset after expanding bounded internal entities and reading ID declarations. */
internal fun expandSvgXmlEntities(source: String, input: SvgInput, maxBytes: Int): SvgXmlSource? {
    val prolog = SvgEntityCursor(source)
    while (true) {
        prolog.skipSpace()
        when {
            prolog.consume("<!--") -> prolog.skipThrough("-->")
            prolog.consume("<?") -> prolog.skipThrough("?>")
            else -> break
        }
    }
    val doctypeStart = prolog.position
    if (!prolog.consume(Doctype)) return null
    prolog.requireSpace()
    val root = prolog.name()
    prolog.skipSpace()
    when {
        prolog.consume("PUBLIC") -> {
            prolog.requireSpace()
            prolog.quoted()
            prolog.requireSpace()
            prolog.quoted()
        }
        prolog.consume("SYSTEM") -> {
            prolog.requireSpace()
            prolog.quoted()
        }
    }
    prolog.skipSpace()
    if (!prolog.consume("[")) return null
    require(input == SvgInput.Static && (root == "svg" || root.endsWith(":svg"))) {
        "Internal SVG DTD declarations require static input"
    }
    val definitions = HashMap<String, String>()
    val declaredIdAttributes = HashMap<String, String>()
    while (true) {
        prolog.skipSpace()
        when {
            prolog.consume("]") -> break
            prolog.consume("<!--") -> prolog.skipThrough("-->")
            else -> {
                require(definitions.size + declaredIdAttributes.size < MaxDtdDeclarations) { "Too many SVG DTD declarations" }
                when {
                    prolog.consume(Entity) -> {
                        prolog.requireSpace()
                        val name = prolog.name()
                        require(name !in predefinedEntities && name !in definitions) { "Duplicate SVG entity" }
                        prolog.requireSpace()
                        val replacement = prolog.quoted()
                        require(replacement.length <= MaxEntityText && '%' !in replacement) {
                            "Unsupported SVG entity replacement"
                        }
                        definitions[name] = replacement
                    }
                    prolog.consume(Attlist) -> {
                        prolog.requireSpace()
                        val element = prolog.name()
                        prolog.requireSpace()
                        val attribute = prolog.name()
                        prolog.requireSpace()
                        require(prolog.consume("ID")) { "Unsupported SVG DTD attribute type" }
                        prolog.requireSpace()
                        // XML 1.0 §3.3.1: an ID attribute must have a declared default of #REQUIRED or #IMPLIED.
                        require(prolog.consume("#REQUIRED") || prolog.consume("#IMPLIED")) { "Unsupported SVG DTD attribute default" }
                        require(element !in declaredIdAttributes) { "Duplicate SVG ID declaration" }
                        declaredIdAttributes[element] = attribute
                    }
                    else -> throw IllegalArgumentException("Unsupported SVG DTD declaration")
                }
                prolog.skipSpace()
                require(prolog.consume(">")) { "Unclosed SVG DTD declaration" }
            }
        }
    }
    prolog.skipSpace()
    require(prolog.consume(">")) { "Unclosed SVG DOCTYPE" }
    val expanded = SvgEntityExpander(definitions, minOf(maxBytes, MaxEntityCache)).expandDocument(source, doctypeStart, prolog.position, maxBytes)
    val utf8Size = if (expanded.all { it.code < 128 }) expanded.length else expanded.encodeToByteArray().size
    require(utf8Size <= maxBytes) { "Expanded SVG XML exceeds the byte limit" }
    return SvgXmlSource(expanded, declaredIdAttributes, utf8Size)
}

private class SvgEntityExpander(private val definitions: Map<String, String>, private val cacheLimit: Int) {
    private class Replacement(val text: String, val hasMarkup: Boolean, val depth: Int)

    private val resolved = HashMap<String, Replacement>()
    private val active = HashSet<String>()
    private var cacheSize = 0

    private fun resolve(name: String): Replacement {
        resolved[name]?.let {
            require(it.depth <= MaxEntityDepth - active.size) { "SVG XML entity nesting exceeds limits" }
            return it
        }
        val value = requireNotNull(definitions[name]) { "Unknown SVG XML entity" }
        require(active.size < MaxEntityDepth && active.add(name)) { "Recursive SVG XML entity" }
        val output = StringBuilder()
        val depth = expand(output, value, 0, minOf(MaxEntityText, cacheLimit - cacheSize), fragment = true)
        active.remove(name)
        require(output.length <= cacheLimit - cacheSize) { "Expanded SVG entities exceed cache limit" }
        cacheSize += output.length
        val text = output.toString()
        return Replacement(text, '<' in text, depth).also { resolved[name] = it }
    }

    fun expandDocument(source: String, doctypeStart: Int, bodyStart: Int, maxBytes: Int): String = buildString {
        append(source, 0, doctypeStart)
        expand(this, source, bodyStart, maxBytes, fragment = false)
    }

    private fun expand(output: StringBuilder, source: String, start: Int, limit: Int, fragment: Boolean): Int {
        var copied = start
        var index = start
        var insideTag = false
        var closingTag = false
        var quote: Char? = null
        var elementDepth = 0
        var entityDepth = 1

        fun appendRange(text: String, from: Int, to: Int) {
            require(to - from <= limit - output.length) { "Expanded SVG XML exceeds limits" }
            output.append(text, from, to)
        }

        while (index < source.length) {
            val char = source[index]
            if (char == '<' && quote == null) {
                val delimiter = when {
                    source.startsWith("<!--", index) -> "-->"
                    source.startsWith("<![CDATA[", index) -> "]]>"
                    !fragment && source.startsWith("<?", index) -> "?>"
                    else -> null
                }
                if (delimiter != null) {
                    val prefixLength = when (delimiter) {
                        "-->" -> 4
                        "?>" -> 2
                        else -> 9
                    }
                    val end = source.indexOf(delimiter, index + prefixLength)
                    require(end >= 0) { "Unclosed SVG XML section" }
                    index = end + delimiter.length
                    continue
                }
                val next = source.getOrNull(index + 1)
                if (fragment) {
                    require(!insideTag && next != '!' && next != '?') { "Unexpected markup in SVG entity" }
                }
                insideTag = true
                closingTag = next == '/'
            } else if (insideTag && (char == '\'' || char == '"')) {
                if (quote == char) quote = null else if (quote == null) quote = char
            } else if (char == '>' && quote == null) {
                if (fragment && insideTag) {
                    if (closingTag) {
                        require(elementDepth > 0) { "Unbalanced SVG entity fragment" }
                        elementDepth--
                    } else if (source[index - 1] != '/') elementDepth++
                }
                insideTag = false
            } else if (char == '&' && (!insideTag || quote != null)) {
                val end = entityEnd(source, index + 1)
                val name = source.substring(index + 1, end)
                if (!isXmlCharacterReference(name)) {
                    val replacement = resolve(name)
                    entityDepth = maxOf(entityDepth, replacement.depth + 1)
                    appendRange(source, copied, index)
                    val text = replacement.text
                    val delimiter = quote
                    if (delimiter == null) appendRange(text, 0, text.length) else {
                        require(!replacement.hasMarkup) { "SVG entity markup is not allowed in attributes" }
                        val escaped = if (delimiter == '"') "&quot;" else "&apos;"
                        var from = 0
                        var at = text.indexOf(delimiter)
                        while (at >= 0) {
                            appendRange(text, from, at)
                            appendRange(escaped, 0, escaped.length)
                            from = at + 1
                            at = text.indexOf(delimiter, from)
                        }
                        appendRange(text, from, text.length)
                    }
                    copied = end + 1
                }
                index = end
            }
            index++
        }
        require(!fragment || elementDepth == 0 && !insideTag) { "Unbalanced SVG entity fragment" }
        appendRange(source, copied, source.length)
        return entityDepth
    }
}

private fun entityEnd(text: String, start: Int): Int {
    var end = start
    while (end < text.length && end - start <= MaxEntityName && text[end] != ';') end++
    require(end > start && end - start <= MaxEntityName && text.getOrNull(end) == ';') { "Invalid SVG XML entity" }
    return end
}

private fun isXmlCharacterReference(name: String): Boolean = name.startsWith('#') || name in predefinedEntities

private class SvgEntityCursor(private val source: String) {
    var position = 0
        private set

    fun skipSpace() {
        while (position < source.length && source[position] in XmlSpace) position++
    }

    fun requireSpace() {
        val start = position
        skipSpace()
        require(position > start) { "Expected whitespace in SVG DOCTYPE" }
    }

    fun consume(token: String): Boolean {
        if (!source.startsWith(token, position)) return false
        position += token.length
        return true
    }

    fun skipThrough(token: String) {
        val end = source.indexOf(token, position)
        require(end >= 0) { "Unclosed SVG XML prolog" }
        position = end + token.length
    }

    fun name(): String {
        val start = position
        val first = source.getOrNull(position)
        require(first != null && (first.isLetter() || first == '_' || first == ':')) { "Invalid SVG XML name" }
        position++
        while (position < source.length) {
            val char = source[position]
            if (!char.isLetterOrDigit() && char !in "_.:-") break
            position++
        }
        require(position - start <= MaxEntityName) { "SVG XML entity name exceeds limits" }
        return source.substring(start, position)
    }

    fun quoted(): String {
        val quote = source.getOrNull(position)
        require(quote == '\'' || quote == '"') { "Expected internal SVG entity text or DOCTYPE identifier" }
        val end = source.indexOf(quote, position + 1)
        require(end >= 0) { "Unclosed quoted SVG DTD value" }
        val value = source.substring(position + 1, end)
        position = end + 1
        return value
    }
}
