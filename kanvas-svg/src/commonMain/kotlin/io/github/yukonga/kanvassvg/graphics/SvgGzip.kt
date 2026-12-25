package io.github.yukonga.kanvassvg.graphics

internal fun svgXmlBytes(input: ByteArray, maxBytes: Int, chargeXmlBytes: ((Int) -> Unit)? = null): ByteArray {
    if (input.size < 2 || input.byteAt(0) != 0x1f || input.byteAt(1) != 0x8b) {
        chargeXmlBytes?.invoke(input.size)
        return input
    }
    require(maxBytes > 0)

    var output = ByteArray(minOf(maxBytes, 8_192))
    var written = 0
    var offset = 0
    var memberCount = 0
    do {
        require(++memberCount <= 256 && input.size - offset >= 18) { "Invalid SVGZ member" }
        val header = offset
        require(input.byteAt(header) == 0x1f && input.byteAt(header + 1) == 0x8b && input.byteAt(header + 2) == 8)
        val flags = input.byteAt(header + 3)
        require(flags and 0xe0 == 0)
        offset += 10
        val payloadLimit = input.size - 8
        if (flags and 4 != 0) {
            require(payloadLimit - offset >= 2)
            val extraLength = input.byteAt(offset) or (input.byteAt(offset + 1) shl 8)
            offset += 2
            require(extraLength <= payloadLimit - offset)
            offset += extraLength
        }
        if (flags and 8 != 0) offset = input.afterGzipString(offset, payloadLimit)
        if (flags and 16 != 0) offset = input.afterGzipString(offset, payloadLimit)
        if (flags and 2 != 0) {
            require(payloadLimit - offset >= 2)
            var crc = -1
            for (index in header until offset) crc = svgCrc32Step(crc, input.byteAt(index))
            val checksum = input.byteAt(offset) or (input.byteAt(offset + 1) shl 8)
            require(crc.inv() and 0xffff == checksum)
            offset += 2
        }
        val memberStart = written
        var crc = -1
        val trailer = try {
            inflateDeflate(input, offset, payloadLimit, maxBytes - written) { value ->
                if (written == output.size) output = output.copyOf(minOf(maxBytes.toLong(), output.size * 2L).toInt())
                output[written++] = value.toByte()
                crc = svgCrc32Step(crc, value)
            }
        } finally {
            chargeXmlBytes?.invoke(written - memberStart)
        }
        require(input.gzipInt(trailer) == crc.inv() && input.gzipInt(trailer + 4) == written - memberStart) {
            "Invalid SVGZ checksum or size"
        }
        offset = trailer + 8
    } while (offset < input.size)
    return if (output.size == written) output else output.copyOf(written)
}

private fun ByteArray.afterGzipString(start: Int, limit: Int): Int {
    for (index in start until limit) if (this[index] == 0.toByte()) return index + 1
    throw IllegalArgumentException("Unterminated SVGZ header field")
}

private fun ByteArray.byteAt(index: Int): Int = this[index].toInt() and 255

private fun ByteArray.gzipInt(index: Int): Int = byteAt(index) or (byteAt(index + 1) shl 8) or
    (byteAt(index + 2) shl 16) or (byteAt(index + 3) shl 24)
