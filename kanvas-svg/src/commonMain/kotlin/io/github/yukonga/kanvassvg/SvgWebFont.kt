package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.InvalidPngZlib
import io.github.yukonga.kanvassvg.graphics.inflateZlib

internal val svgWebFontMimeTypes = setOf(
    "font/woff", "font/woff2", "font/ttf", "font/otf", "font/sfnt", "font/collection",
    "application/font-woff", "application/font-sfnt", "application/x-font-ttf", "application/vnd.ms-opentype",
)

internal class SvgWebFontData(val bytes: ByteArray, val nativeSize: Int = bytes.size)

internal fun svgWebFontBytes(bytes: ByteArray, remaining: Int, charge: (Int) -> Unit): SvgWebFontData? {
    if (bytes.size < 12) return null
    return when (bytes.word(0)) {
        0x774f4646 -> decodeWoff(bytes, remaining, charge)?.let { SvgWebFontData(it) }
        0x774f4632 -> {
            val size = woff2NativeSize(bytes, remaining) ?: return null
            charge(size)
            SvgWebFontData(bytes, size)
        }
        0x00010000, 0x4f54544f, 0x74727565, 0x74746366 -> SvgWebFontData(bytes)
        else -> null
    }
}

// The platform font loader owns Brotli decompression and table reconstruction.
// WOFF2 §3.2 makes totalSfntSize advisory, so also bound the table sizes from §4.1.
private fun woff2NativeSize(bytes: ByteArray, remaining: Int): Int? {
    if (bytes.size < 48 || bytes.word(8) != bytes.size || bytes.size > remaining) return null
    val count = bytes.half(12)
    val advertised = bytes.word(16).toUInt().toLong()
    val compressed = bytes.word(20)
    if (count == 0 || advertised > remaining || compressed !in 1..(bytes.size - 48)) return null

    val directoryEnd = bytes.size - compressed
    var offset = 48
    fun readLength(): Long? {
        var length = 0L
        for (index in 0 until 5) {
            if (offset >= directoryEnd) return null
            val value = bytes[offset++].toInt() and 255
            if (index == 0 && value == 128) return null
            length = (length shl 7) or (value and 127).toLong()
            if (length > remaining) return null
            if (value < 128) return length
        }
        return null
    }

    var sfntSize = 12L + 16L * count
    var brotliSize = 0L
    var locaSize = 0L
    var transformedMetrics = false
    repeat(count) {
        if (offset >= directoryEnd) return null
        val flags = bytes[offset++].toInt() and 255
        val tag = when (flags and 63) {
            3 -> 0x686d7478 // hmtx
            10 -> 0x676c7966 // glyf
            11 -> 0x6c6f6361 // loca
            63 -> {
                if (directoryEnd - offset < 4) return null
                bytes.word(offset).also { offset += 4 }
            }
            else -> 0
        }
        val original = readLength() ?: return null
        val version = flags ushr 6
        val glyphTable = tag == 0x676c7966 || tag == 0x6c6f6361
        val transformed = if (glyphTable) version == 0 else version != 0
        val payload = if (transformed) readLength() ?: return null else original
        if (tag == 0x6c6f6361) {
            if (transformed && payload != 0L) return null
            locaSize += original
        }
        if (tag == 0x686d7478 && transformed) transformedMetrics = true
        // A reconstructed glyf can grow through headers, coordinate pairs, and per-glyph padding.
        val reconstructed = if (tag == 0x676c7966 && transformed) maxOf(original, 6 * payload) else original
        sfntSize += (reconstructed + 3) and -4L
        brotliSize += payload
        if (sfntSize > remaining || brotliSize > remaining) return null
    }
    // hmtx can restore two 16-bit fields per glyph. loca has at least two bytes per glyph.
    if (transformedMetrics) sfntSize += 2 * locaSize
    val size = maxOf(bytes.size.toLong(), advertised, sfntSize, brotliSize)
    return size.takeIf { it <= remaining }?.toInt()
}

private data class WoffTable(val tag: Int, val offset: Int, val compressed: Int, val original: Int, val checksum: Int)

private fun decodeWoff(bytes: ByteArray, remaining: Int, charge: (Int) -> Unit): ByteArray? {
    if (bytes.size < 44 || bytes.word(8) != bytes.size || bytes.half(14) != 0) return null
    val flavor = bytes.word(4)
    if (flavor != 0x00010000 && flavor != 0x4f54544f && flavor != 0x74727565) return null
    val count = bytes.half(12)
    val size = bytes.word(16)
    val tableStart = 44 + 20 * count
    if (count !in 1..4095 || tableStart > bytes.size || size !in (12 + 16 * count)..remaining) return null

    val tables = ArrayList<WoffTable>(count)
    var computedSize = 12L + 16L * count
    var previousTag = 0
    for (index in 0 until count) {
        val entry = 44 + 20 * index
        val tag = bytes.word(entry)
        val offset = bytes.word(entry + 4)
        val compressed = bytes.word(entry + 8)
        val original = bytes.word(entry + 12)
        if (tag <= previousTag || offset !in tableStart..bytes.size || offset % 4 != 0 ||
            compressed !in 0..(bytes.size - offset) || original < compressed
        ) return null
        computedSize += (original.toLong() + 3) and -4L
        if (computedSize > size) return null
        tables.add(WoffTable(tag, offset, compressed, original, bytes.word(entry + 16)))
        previousTag = tag
    }
    if (computedSize != size.toLong()) return null
    var previousEnd = tableStart.toLong()
    for (table in tables.sortedBy { it.offset }) {
        if (table.compressed == 0) continue
        if (table.offset < previousEnd) return null
        previousEnd = (table.offset.toLong() + table.compressed + 3) and -4L
    }
    if (previousEnd > bytes.size) return null

    charge(size)
    val result = ByteArray(size)
    val exponent = 31 - count.countLeadingZeroBits()
    val searchRange = 16 shl exponent
    result.putWord(0, flavor)
    result.putHalf(4, count)
    result.putHalf(6, searchRange)
    result.putHalf(8, exponent)
    result.putHalf(10, count * 16 - searchRange)
    var position = 12 + 16 * count
    var adjustment = -1
    for ((index, table) in tables.withIndex()) {
        val end = table.offset + table.compressed
        if (table.compressed == table.original) {
            bytes.copyInto(result, position, table.offset, end)
        } else {
            var written = position
            try {
                inflateZlib(bytes, table.offset, end, table.original) { result[written++] = it.toByte() }
            } catch (_: InvalidPngZlib) {
                return null
            }
        }
        if (table.tag == 0x68656164) { // head
            if (table.original < 12) return null
            adjustment = position + 8
            result.putWord(adjustment, 0)
        }
        val padded = ((table.original.toLong() + 3) and -4L).toInt()
        val checksum = result.checksum(position, position + padded)
        if (checksum != table.checksum) return null
        val entry = 12 + index * 16
        result.putWord(entry, table.tag)
        result.putWord(entry + 4, checksum)
        result.putWord(entry + 8, position)
        result.putWord(entry + 12, table.original)
        position += padded
    }
    if (adjustment < 0) return null
    result.putWord(adjustment, 0xb1b0afba.toInt() - result.checksum(0, size))
    return result
}

private fun ByteArray.checksum(start: Int, end: Int): Int {
    var sum = 0
    for (offset in start until end step 4) sum += word(offset)
    return sum
}

private fun ByteArray.half(offset: Int): Int = ((this[offset].toInt() and 255) shl 8) or (this[offset + 1].toInt() and 255)
private fun ByteArray.word(offset: Int): Int = (half(offset) shl 16) or half(offset + 2)

private fun ByteArray.putHalf(offset: Int, value: Int) {
    this[offset] = (value ushr 8).toByte()
    this[offset + 1] = value.toByte()
}

private fun ByteArray.putWord(offset: Int, value: Int) {
    putHalf(offset, value ushr 16)
    putHalf(offset + 2, value)
}
