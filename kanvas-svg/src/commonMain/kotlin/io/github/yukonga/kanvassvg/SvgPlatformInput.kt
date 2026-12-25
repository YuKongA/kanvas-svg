package io.github.yukonga.kanvassvg

import kotlin.io.encoding.Base64

internal enum class SvgXmlToken { Start, End, Text, Doctype, Instruction, Done, Other }

internal interface SvgXmlReader {
    val depth: Int
    val name: String
    val prefix: String
    val namespace: String
    val text: String?
    val attributeCount: Int

    fun attributeName(index: Int): String
    fun attributePrefix(index: Int): String
    fun attributeNamespace(index: Int): String
    fun attributeValue(index: Int): String
    fun next(): SvgXmlToken
}

/** Opens a pull reader after applying the shared limits for the SVG internal subset. */
internal expect fun <T> readSvgXml(
    bytes: ByteArray, input: SvgInput, maxBytes: Int,
    chargeExpandedBytes: ((Int) -> Unit)? = null,
    read: (parser: SvgXmlReader, declaredIdAttributes: Map<String, String>) -> T,
): T

internal expect fun svgSystemLanguageTag(): String

internal expect fun svgHasFontFamily(family: String): Boolean

private val svgDataBase64 = Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)

internal fun decodeSvgData(body: String, base64: Boolean): ByteArray {
    if (base64) {
        val cleaned = if (body.any { it == ' ' || it == '\t' || it == '\r' || it == '\n' || it == '\u000c' }) {
            body.filterNot { it == ' ' || it == '\t' || it == '\r' || it == '\n' || it == '\u000c' }
        } else body
        return svgDataBase64.decode(cleaned)
    }
    val bytes = body.encodeToByteArray()
    var read = bytes.indexOf('%'.code.toByte())
    if (read < 0) return bytes
    var write = read
    while (read < bytes.size) {
        val byte = bytes[read++]
        if (byte == '%'.code.toByte()) {
            require(read + 1 < bytes.size) { "Incomplete SVG data URL escape" }
            val high = bytes[read++].toInt().toChar().digitToIntOrNull(16)
            val low = bytes[read++].toInt().toChar().digitToIntOrNull(16)
            require(high != null && low != null) { "Invalid SVG data URL escape" }
            bytes[write++] = ((high shl 4) or low).toByte()
        } else {
            bytes[write++] = byte
        }
    }
    return bytes.copyOf(write)
}
