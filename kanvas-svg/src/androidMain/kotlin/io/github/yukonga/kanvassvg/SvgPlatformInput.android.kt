package io.github.yukonga.kanvassvg

import android.util.Xml
import java.io.IOException
import java.util.Locale
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

internal actual fun <T> readSvgXml(
    bytes: ByteArray, input: SvgInput, maxBytes: Int,
    chargeExpandedBytes: ((Int) -> Unit)?,
    read: (parser: SvgXmlReader, declaredIdAttributes: Map<String, String>) -> T,
): T = try {
    val expanded = if (svgXmlMayHaveInternalSubset(bytes)) {
        expandSvgXmlEntities(decodeSvgXml(bytes), input, maxBytes)
    } else null
    if (expanded != null) chargeExpandedBytes?.invoke(expanded.utf8Size)
    val parser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        setInput((expanded?.text?.encodeToByteArray() ?: bytes).inputStream(), if (expanded == null) null else "UTF-8")
    }
    read(AndroidSvgXmlReader(parser), expanded?.declaredIdAttributes.orEmpty())
} catch (error: XmlPullParserException) {
    throw IllegalArgumentException("Invalid SVG XML", error)
} catch (error: IOException) {
    throw IllegalArgumentException("Invalid SVG XML", error)
}

private class AndroidSvgXmlReader(private val parser: XmlPullParser) : SvgXmlReader {
    override val depth get() = parser.depth
    override val name get() = parser.name
    override val prefix get() = parser.prefix.orEmpty()
    override val namespace get() = parser.namespace
    override val text get() = parser.text
    override val attributeCount get() = parser.attributeCount

    override fun attributeName(index: Int): String = parser.getAttributeName(index)
    override fun attributePrefix(index: Int): String = parser.getAttributePrefix(index).orEmpty()
    override fun attributeNamespace(index: Int): String = parser.getAttributeNamespace(index)
    override fun attributeValue(index: Int): String = parser.getAttributeValue(index)

    override fun next(): SvgXmlToken = when (parser.nextToken()) {
        XmlPullParser.START_TAG -> SvgXmlToken.Start
        XmlPullParser.END_TAG -> SvgXmlToken.End
        XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.IGNORABLE_WHITESPACE -> SvgXmlToken.Text
        XmlPullParser.ENTITY_REF -> {
            require(parser.text != null) { "Unknown SVG XML entity" }
            SvgXmlToken.Text
        }
        XmlPullParser.DOCDECL -> SvgXmlToken.Doctype
        XmlPullParser.PROCESSING_INSTRUCTION -> SvgXmlToken.Instruction
        XmlPullParser.END_DOCUMENT -> SvgXmlToken.Done
        else -> SvgXmlToken.Other
    }
}

internal actual fun svgSystemLanguageTag(): String = Locale.getDefault().toLanguageTag()
