package io.github.yukonga.kanvassvg.graphics

internal class InvalidPngZlib(message: String) : IllegalArgumentException(message)

private val CRC32_TABLE = IntArray(256) { value ->
    var crc = value
    repeat(8) {
        crc = (crc ushr 1) xor (if ((crc and 1) == 0) 0 else 0xedb88320.toInt())
    }
    crc
}

internal fun svgCrc32Step(crc: Int, byte: Int): Int = (crc ushr 8) xor CRC32_TABLE[(crc xor byte) and 255]

internal fun inflatePng(input: ByteArray, maxOutput: Int, emit: DeflateByteSink) =
    inflateZlib(input, 0, input.size, maxOutput, allowTrailingBytes = true, emit = emit)

internal fun inflateZlib(
    input: ByteArray, start: Int, limit: Int, maxOutput: Int, allowTrailingBytes: Boolean = false, emit: DeflateByteSink,
) {
    requirePngZlib(start >= 0 && limit <= input.size && start <= limit - 8, "Truncated zlib stream")
    val method = input[start].toInt() and 255
    val flags = input[start + 1].toInt() and 255
    val windowBits = (method ushr 4) + 8
    requirePngZlib(method and 15 == 8 && windowBits <= 15, "Invalid PNG zlib compression method or window")
    requirePngZlib(((method shl 8) or flags) % 31 == 0, "Invalid PNG zlib header check")
    requirePngZlib(flags and 32 == 0, "PNG zlib stream declares a preset dictionary")
    var adlerLow = 1
    var adlerHigh = 0
    var written = 0
    val trailer = inflateDeflate(input, start + 2, limit - 4, maxOutput, windowBits) { value ->
        adlerLow += value
        if (adlerLow >= 65_521) adlerLow -= 65_521
        adlerHigh += adlerLow
        if (adlerHigh >= 65_521) adlerHigh -= 65_521
        written++
        emit.accept(value)
    }
    requirePngZlib(written == maxOutput, "PNG zlib output is shorter than the expected size")
    // PNG permits unused bytes after the zlib stream in the final IDAT chunk.
    requirePngZlib(allowTrailingBytes || trailer == limit - 4, "Unexpected data after the zlib stream")
    val expectedHigh = ((input[trailer].toInt() and 255) shl 8) or (input[trailer + 1].toInt() and 255)
    val expectedLow = ((input[trailer + 2].toInt() and 255) shl 8) or (input[trailer + 3].toInt() and 255)
    requirePngZlib(adlerHigh == expectedHigh && adlerLow == expectedLow, "Invalid PNG zlib Adler-32 checksum")
}

internal fun inflateDeflate(
    input: ByteArray, start: Int, limit: Int, maxOutput: Int, windowBits: Int = 15, emit: DeflateByteSink,
): Int {
    requirePngZlib(start in 0..limit && limit <= input.size && maxOutput >= 0, "Invalid DEFLATE bounds")
    return DeflateInflater(input, start, limit, maxOutput, windowBits, emit).inflate()
}

internal fun interface DeflateByteSink {
    fun accept(value: Int)
}

private class DeflateInflater(
    private val input: ByteArray,
    start: Int,
    limit: Int,
    private val maxOutput: Int,
    windowBits: Int,
    private val sink: DeflateByteSink,
) {
    private val bits = DeflateBits(input, start, limit)
    private val history = ByteArray(minOf(1 shl windowBits, maxOutput))
    private var historyOffset = 0
    private var written = 0

    fun inflate(): Int {
        var dynamicCodes: DynamicDeflateCodes? = null
        do {
            val isFinal = bits.read(1) == 1
            when (bits.read(2)) {
                0 -> inflateStored()
                1 -> inflateCompressed(FixedDeflateCodes.literals, FixedDeflateCodes.distances)
                2 -> {
                    val codes = dynamicCodes ?: DynamicDeflateCodes().also { dynamicCodes = it }
                    codes.read(bits)
                    inflateCompressed(codes.literals, codes.distances)
                }
                else -> throw InvalidPngZlib("Reserved DEFLATE block type")
            }
        } while (!isFinal)

        return bits.alignToByte()
    }

    private fun inflateStored() {
        bits.alignToByte()
        val header = bits.takeBytes(4)
        val length = byteAt(header) or (byteAt(header + 1) shl 8)
        val complement = byteAt(header + 2) or (byteAt(header + 3) shl 8)
        requirePngZlib(length xor complement == 0xffff, "Invalid DEFLATE stored block length")
        requireOutputSpace(length)
        val start = bits.takeBytes(length)
        for (offset in start until start + length) writeByte(byteAt(offset))
    }

    private fun inflateCompressed(literals: DeflateHuffman, distances: DeflateHuffman) {
        while (true) {
            when (val symbol = literals.read(bits)) {
                in 0..255 -> {
                    requireOutputSpace(1)
                    writeByte(symbol)
                }
                256 -> return
                in 257..285 -> {
                    val index = symbol - 257
                    val length = lengthBases[index] + bits.read(lengthExtraBits[index])
                    requirePngZlib(symbol != 284 || length <= 257, "Invalid DEFLATE match length")
                    requireOutputSpace(length)
                    val distance = readDistance(distances)
                    requirePngZlib(distance <= written && distance <= history.size, "Invalid DEFLATE match distance")
                    copyMatch(length, distance)
                }
                else -> throw InvalidPngZlib("Reserved DEFLATE literal/length symbol")
            }
        }
    }

    private fun readDistance(distances: DeflateHuffman): Int {
        val symbol = distances.read(bits)
        requirePngZlib(symbol < 30, "Reserved DEFLATE distance symbol")
        if (symbol < 4) return symbol + 1

        // Each pair of symbols starts a range with one more bit than the previous pair.
        val extraBits = (symbol ushr 1) - 1
        val base = ((2 + (symbol and 1)) shl extraBits) + 1
        return base + bits.read(extraBits)
    }

    private fun copyMatch(length: Int, distance: Int) {
        var source = historyOffset - distance
        if (source < 0) source += history.size
        repeat(length) {
            // Read before writing so overlapping matches can refer to bytes they just emitted.
            writeByte(history[source].toInt() and 0xff)
            if (++source == history.size) source = 0
        }
    }

    private fun requireOutputSpace(count: Int) {
        requirePngZlib(count <= maxOutput - written, "DEFLATE output exceeds the expected size")
    }

    private fun writeByte(value: Int) {
        history[historyOffset] = value.toByte()
        if (++historyOffset == history.size) historyOffset = 0
        written++
        sink.accept(value)
    }

    private fun byteAt(index: Int): Int = input[index].toInt() and 0xff
}

private class DeflateBits(private val input: ByteArray, start: Int, private val limit: Int) {
    private var offset = start
    private var buffer = 0
    private var available = 0

    fun ensure(count: Int): Boolean {
        while (available < count && offset < limit) {
            buffer = buffer or ((input[offset++].toInt() and 0xff) shl available)
            available += 8
        }
        return available >= count
    }

    fun peek(count: Int): Int = buffer and ((1 shl count) - 1)

    fun drop(count: Int) {
        buffer = buffer ushr count
        available -= count
    }

    fun read(count: Int): Int {
        requirePngZlib(ensure(count), "Truncated DEFLATE data")
        val value = peek(count)
        drop(count)
        return value
    }

    fun alignToByte(): Int {
        offset -= available / 8
        buffer = 0
        available = 0
        return offset
    }

    fun takeBytes(count: Int): Int {
        requirePngZlib(count <= limit - offset, "Truncated DEFLATE stored block")
        val start = offset
        offset += count
        return start
    }
}

private class DeflateHuffman(symbolCapacity: Int, private val lookupBits: Int) {
    private val symbols = IntArray(symbolCapacity)
    private val lookup = IntArray(1 shl lookupBits)
    private val counts = IntArray(16)
    private val firstCodes = IntArray(16)
    private val ends = IntArray(16)
    private var maxLength = 0

    fun rebuild(
        lengths: IntArray,
        start: Int = 0,
        count: Int = lengths.size,
        allowSingle: Boolean = false,
        allowEmpty: Boolean = false,
    ) {
        counts.fill(0)
        for (index in start until start + count) {
            val length = lengths[index]
            if (length != 0) counts[length]++
        }

        var firstCode = 0
        var total = 0
        maxLength = 0
        for (length in 1..15) {
            firstCode = (firstCode + counts[length - 1]) shl 1
            firstCodes[length] = firstCode
            ends[length] = total
            total += counts[length]
            if (counts[length] != 0) maxLength = length
            requirePngZlib(firstCode + counts[length] <= (1 shl length), "Oversubscribed DEFLATE Huffman tree")
        }
        val complete = firstCode + counts[15] == (1 shl 15)
        requirePngZlib(
            complete || (allowSingle && maxLength == 1) || (allowEmpty && maxLength == 0),
            "Incomplete DEFLATE Huffman tree",
        )

        // Canonical codes order symbols by code length, then by symbol value.
        for (symbol in 0 until count) {
            val length = lengths[start + symbol]
            if (length != 0) symbols[ends[length]++] = symbol
        }
        lookup.fill(0)
        for (length in 1..minOf(lookupBits, maxLength)) {
            val first = ends[length - 1]
            for (index in first until ends[length]) {
                var code = firstCodes[length] + index - first
                var prefix = 0
                repeat(length) {
                    prefix = (prefix shl 1) or (code and 1)
                    code = code ushr 1
                }
                // Bits are read least-significant first, with Huffman codes packed MSB first.
                val entry = (symbols[index] shl 4) or length
                for (slot in prefix until lookup.size step (1 shl length)) lookup[slot] = entry
            }
        }
    }

    fun read(bits: DeflateBits): Int {
        if (bits.ensure(lookupBits)) {
            val entry = lookup[bits.peek(lookupBits)]
            if (entry != 0) {
                bits.drop(entry and 0x0f)
                return entry ushr 4
            }
        }

        var code = 0
        for (length in 1..maxLength) {
            code = (code shl 1) or bits.read(1)
            val index = code - firstCodes[length]
            if (index >= 0 && index < counts[length]) return symbols[ends[length - 1] + index]
        }
        throw InvalidPngZlib("Invalid DEFLATE Huffman code")
    }
}

private object FixedDeflateCodes {
    val literals = DeflateHuffman(288, lookupBits = 9).apply {
        rebuild(IntArray(288) { symbol ->
            when (symbol) {
                in 0..143 -> 8
                in 144..255 -> 9
                in 256..279 -> 7
                else -> 8
            }
        })
    }
    val distances = DeflateHuffman(32, lookupBits = 5).apply { rebuild(IntArray(32) { 5 }) }
}

private class DynamicDeflateCodes {
    val literals = DeflateHuffman(286, lookupBits = 9)
    val distances = DeflateHuffman(32, lookupBits = 5)
    private val codeLengths = DeflateHuffman(19, lookupBits = 7)
    private val alphabet = IntArray(19)
    private val lengths = IntArray(286 + 32)

    fun read(bits: DeflateBits) {
        val literalCount = bits.read(5) + 257
        val distanceCount = bits.read(5) + 1
        val alphabetCount = bits.read(4) + 4
        requirePngZlib(literalCount <= 286, "Invalid DEFLATE literal/length alphabet size")
        alphabet.fill(0)
        for (index in 0 until alphabetCount) alphabet[codeLengthOrder[index]] = bits.read(3)
        codeLengths.rebuild(alphabet)

        var index = 0
        val count = literalCount + distanceCount
        while (index < count) {
            val symbol = codeLengths.read(bits)
            if (symbol < 16) {
                lengths[index++] = symbol
                continue
            }
            val repeatCount = when (symbol) {
                16 -> {
                    requirePngZlib(index != 0, "DEFLATE repeat has no previous code length")
                    bits.read(2) + 3
                }
                17 -> bits.read(3) + 3
                else -> bits.read(7) + 11
            }
            requirePngZlib(repeatCount <= count - index, "DEFLATE repeat exceeds the alphabet size")
            val length = if (symbol == 16) lengths[index - 1] else 0
            lengths.fill(length, index, index + repeatCount)
            index += repeatCount
        }

        requirePngZlib(lengths[256] != 0, "Missing DEFLATE end-of-block symbol")
        literals.rebuild(lengths, count = literalCount, allowSingle = true)
        distances.rebuild(lengths, literalCount, distanceCount, allowSingle = true, allowEmpty = true)
    }
}

private fun requirePngZlib(condition: Boolean, message: String) {
    if (!condition) throw InvalidPngZlib(message)
}

private val codeLengthOrder = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)
private val lengthBases = intArrayOf(
    3, 4, 5, 6, 7, 8, 9, 10,
    11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258,
)
private val lengthExtraBits = intArrayOf(
    0, 0, 0, 0, 0, 0, 0, 0,
    1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0,
)
