package io.github.yukonga.kanvassvg

import androidx.compose.ui.text.intl.Locale
import nl.adaptivity.xmlutil.EventType
import nl.adaptivity.xmlutil.ExperimentalXmlUtilApi
import nl.adaptivity.xmlutil.XmlException
import nl.adaptivity.xmlutil.core.KtXmlReader

@OptIn(ExperimentalXmlUtilApi::class)
internal actual fun <T> readSvgXml(
    bytes: ByteArray, input: SvgInput, maxBytes: Int,
    chargeExpandedBytes: ((Int) -> Unit)?,
    read: (parser: SvgXmlReader, declaredIdAttributes: Map<String, String>) -> T,
): T {
    val source = decodeSvgXml(bytes)
    val expanded = expandSvgXmlEntities(source, input, maxBytes)
    if (expanded != null) chargeExpandedBytes?.invoke(expanded.utf8Size)
    val parser = KtXmlReader(expanded?.text ?: source)
    return try {
        read(SkikoSvgXmlReader(parser), expanded?.declaredIdAttributes.orEmpty())
    } catch (error: XmlException) {
        throw IllegalArgumentException("Invalid SVG XML", error)
    } finally {
        parser.close()
    }
}

@OptIn(ExperimentalXmlUtilApi::class)
private class SkikoSvgXmlReader(private val parser: KtXmlReader) : SvgXmlReader {
    override val depth get() = parser.depth
    override val name get() = parser.localName
    override val prefix get() = parser.prefix
    override val namespace get() = parser.namespaceURI
    override val text get() = if (parser.eventType == EventType.DOCDECL) null else parser.text
    override val attributeCount get() = parser.attributeCount

    override fun attributeName(index: Int): String = parser.getAttributeLocalName(index)
    override fun attributePrefix(index: Int): String = parser.getAttributePrefix(index)
    override fun attributeNamespace(index: Int): String = parser.getAttributeNamespace(index)
    override fun attributeValue(index: Int): String = parser.getAttributeValue(index)

    override fun next(): SvgXmlToken = when (nextEvent()) {
        EventType.START_ELEMENT -> SvgXmlToken.Start
        EventType.END_ELEMENT -> SvgXmlToken.End
        EventType.TEXT, EventType.CDSECT, EventType.IGNORABLE_WHITESPACE -> SvgXmlToken.Text
        EventType.ENTITY_REF -> {
            require(parser.isKnownEntity) { "Unknown SVG XML entity" }
            SvgXmlToken.Text
        }
        EventType.DOCDECL -> SvgXmlToken.Doctype
        EventType.PROCESSING_INSTRUCTION -> SvgXmlToken.Instruction
        EventType.END_DOCUMENT -> SvgXmlToken.Done
        else -> SvgXmlToken.Other
    }

    private fun nextEvent(): EventType = try {
        parser.next()
    } catch (error: IllegalStateException) {
        // xmlutil's input buffer reports unexpected EOF as a state error.
        if (error.message != "Unexpected EOF") throw error
        throw IllegalArgumentException("Invalid SVG XML", error)
    }
}

@Suppress("DEPRECATION") // Rendering is synchronous and has no Compose snapshot observer.
internal actual fun svgSystemLanguageTag(): String = Locale.current.toLanguageTag()
