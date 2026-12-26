package io.github.yukonga.kanvassvg

internal sealed interface SvgSourceProfile {
    data object Srgb : SvgSourceProfile
}

internal class SvgRasterSamples(val bytes: ByteArray, val channels: Int)

// Native decoders may apply embedded color metadata. Remove that metadata before decoding
// an image with an explicit source profile so it is applied to the original samples.
internal fun svgRasterSamples(bytes: ByteArray, mime: String): SvgRasterSamples? {
    if (mime == "image/avif") return avifRasterSamples(bytes)
    var removed = 0
    val channels = scanRasterProfile(bytes, mime) { start, end -> removed += end - start } ?: return null
    if (removed == 0) return SvgRasterSamples(bytes, channels)

    val output = ByteArray(bytes.size - removed)
    var inputOffset = 0
    var outputOffset = 0
    scanRasterProfile(bytes, mime) { start, end ->
        bytes.copyInto(output, outputOffset, inputOffset, start)
        outputOffset += start - inputOffset
        inputOffset = end
    }
    bytes.copyInto(output, outputOffset, inputOffset)
    if (mime == "image/webp") {
        var riffSize = bytes.littleEndian32(4) - removed
        for (index in 4..7) {
            output[index] = riffSize.toByte()
            riffSize = riffSize ushr 8
        }
        if (output.size >= 30 && output.matchesAscii(12, "VP8X")) {
            output[20] = (output.unsigned(20) and 0xdf).toByte() // Reset the ICC profile flag.
        }
    }
    return SvgRasterSamples(output, channels)
}

/** Adds ICC APP2 chunks to a JPEG whose prior profile has already been removed. */
internal fun jpegWithProfile(jpeg: ByteArray, profile: ByteArray): ByteArray? {
    if (profile.isEmpty()) return null
    val signature = "ICC_PROFILE\u0000"
    // A marker's length includes its length field, the signature and the sequence pair.
    val overhead = 4 + signature.length + 2
    val chunkSize = 65_537 - overhead
    val count = (profile.size - 1) / chunkSize + 1
    if (count !in 1..255 || jpeg.size > Int.MAX_VALUE - profile.size - count * overhead) return null
    val output = ByteArray(jpeg.size + profile.size + count * overhead)
    jpeg.copyInto(output, endIndex = 2)
    var offset = 2
    var start = 0
    for (sequence in 1..count) {
        val end = minOf(start + chunkSize, profile.size)
        val length = end - start + overhead - 2
        output[offset++] = 0xff.toByte()
        output[offset++] = 0xe2.toByte()
        output[offset++] = (length ushr 8).toByte()
        output[offset++] = length.toByte()
        for (char in signature) output[offset++] = char.code.toByte()
        output[offset++] = sequence.toByte()
        output[offset++] = count.toByte()
        profile.copyInto(output, offset, start, end)
        offset += end - start
        start = end
    }
    jpeg.copyInto(output, offset, startIndex = 2)
    return output
}

private fun scanRasterProfile(bytes: ByteArray, mime: String, remove: (Int, Int) -> Unit): Int? = when (mime) {
    "image/png" -> scanPngProfile(bytes, remove)
    "image/jpeg" -> scanJpegProfile(bytes, remove)
    "image/gif" -> scanGifProfile(bytes, remove)
    "image/webp" -> scanWebpProfile(bytes, remove)
    else -> null
}

private fun scanPngProfile(bytes: ByteArray, remove: (Int, Int) -> Unit): Int? {
    if (bytes.size < 33 || bytes.bigEndian32(0) != 0x89504e47.toInt() || bytes.bigEndian32(4) != 0x0d0a1a0a ||
        bytes.bigEndian32(8) != 13 || !bytes.matchesAscii(12, "IHDR")
    ) return null
    val channels = when (bytes.unsigned(25)) {
        0, 4 -> 1
        2, 3, 6 -> 3
        else -> return null
    }
    var offset = 33
    while (offset <= bytes.size - 12) {
        val length = bytes.bigEndian32(offset)
        if (length !in 0..(bytes.size - offset - 12)) return null
        val end = offset + 12 + length
        when (bytes.bigEndian32(offset + 4)) {
            0x49444154 -> return channels // IDAT starts the image data, after color metadata.
            0x69434350, 0x67414d41, 0x6348524d, 0x73475242, 0x63494350 -> remove(offset, end) // iCCP, gAMA, cHRM, sRGB, cICP
        }
        offset = end
    }
    return null
}

private fun scanJpegProfile(bytes: ByteArray, remove: (Int, Int) -> Unit): Int? {
    if (bytes.size < 2 || bytes.unsigned(0) != 0xff || bytes.unsigned(1) != 0xd8) return null
    var channels: Int? = null
    var offset = 2
    while (offset < bytes.size && bytes.unsigned(offset) == 0xff) {
        val start = offset++
        while (offset < bytes.size && bytes.unsigned(offset) == 0xff) offset++
        if (offset == bytes.size) return null
        val marker = bytes.unsigned(offset++)
        if (marker == 0xda) return channels // ICC APP2 segments precede the first scan.
        if (marker == 0x01) continue
        if (marker == 0xd9 || offset > bytes.size - 2) return null
        val length = (bytes.unsigned(offset) shl 8) or bytes.unsigned(offset + 1)
        if (length !in 2..(bytes.size - offset)) return null
        val end = offset + length
        when (marker) {
            0xc0, 0xc1, 0xc2, 0xc3, 0xc5, 0xc6, 0xc7, 0xc9, 0xca, 0xcb, 0xcd, 0xce, 0xcf -> {
                if (length < 8) return null
                channels = bytes.unsigned(offset + 7)
            }
            0xe2 -> if (length >= 14 && bytes.matchesAscii(offset + 2, "ICC_PROFILE\u0000")) remove(start, end)
        }
        offset = end
    }
    return null
}

private fun scanGifProfile(bytes: ByteArray, remove: (Int, Int) -> Unit): Int? {
    if (bytes.size < 13 || !bytes.matchesAscii(0, "GIF8")) return null
    val palette = bytes.unsigned(10)
    var offset = 13 + if (palette and 0x80 != 0) 3 * (2 shl (palette and 7)) else 0
    while (offset < bytes.size) {
        val start = offset
        when (bytes.unsigned(offset++)) {
            0x2c -> return 3 // The renderer decodes the first image.
            0x21 -> Unit
            else -> return null
        }
        if (offset > bytes.size - 2) return null
        val label = bytes.unsigned(offset++)
        val profile = label == 0xff && bytes.unsigned(offset) == 11 && bytes.matchesAscii(offset + 1, "ICCRGBG1012")
        while (true) {
            if (offset == bytes.size) return null
            val length = bytes.unsigned(offset++)
            if (length == 0) break
            if (length > bytes.size - offset) return null
            offset += length
        }
        if (profile) remove(start, offset)
    }
    return null
}

private fun scanWebpProfile(bytes: ByteArray, remove: (Int, Int) -> Unit): Int? {
    if (bytes.size < 12 || !bytes.matchesAscii(0, "RIFF") || !bytes.matchesAscii(8, "WEBP")) return null
    val riffSize = bytes.littleEndian32(4)
    if (riffSize !in 4..(bytes.size - 8)) return null
    val limit = riffSize + 8
    var offset = 12
    while (offset <= limit - 8) {
        val length = bytes.littleEndian32(offset + 4)
        if (length !in 0..(limit - offset - 8) || (length and 1 != 0 && length == limit - offset - 8)) return null
        val end = offset + 8 + length + (length and 1)
        if (bytes.matchesAscii(offset, "ICCP")) remove(offset, end)
        offset = end
    }
    return if (offset == limit) 3 else null
}

// ISO BMFF stores explicit byte offsets (iloc/stco), so neutralize embedded colr boxes in-place
// by renaming their 4CC to "free" rather than deleting bytes.
private fun avifRasterSamples(bytes: ByteArray): SvgRasterSamples? {
    if (bytes.size < 12 || !bytes.matchesAscii(4, "ftyp")) return null
    val ftypSize = isobmffBoxSize(bytes, 0, bytes.size) ?: return null
    if (ftypSize < 16) return null
    val majorBrand = bytes.matchesAscii(8, "avif") || bytes.matchesAscii(8, "avis") || bytes.matchesAscii(8, "mif1")
    val hasCompatibleAvif = !majorBrand && bytes.matchesAscii(8, "miaf") && run {
        var offset = 16
        var found = false
        while (offset <= ftypSize - 4) {
            if (bytes.matchesAscii(offset, "avif") || bytes.matchesAscii(offset, "avis")) {
                found = true
                break
            }
            offset += 4
        }
        found
    }
    if (!majorBrand && !hasCompatibleAvif) return null
    var copy: ByteArray? = null
    fun neutralizeColr(start: Int, end: Int, depth: Int) {
        if (depth > 8) return
        var offset = start
        while (offset <= end - 8) {
            val boxSize = isobmffBoxSize(bytes, offset, end) ?: return
            val header = if (bytes.bigEndian32(offset) == 1) 16 else 8
            val boxEnd = offset + boxSize
            when {
                bytes.matchesAscii(offset + 4, "colr") -> {
                    val out = copy ?: bytes.copyOf().also { copy = it }
                    out[offset + 4] = 'f'.code.toByte()
                    out[offset + 5] = 'r'.code.toByte()
                    out[offset + 6] = 'e'.code.toByte()
                    out[offset + 7] = 'e'.code.toByte()
                }
                bytes.matchesAscii(offset + 4, "meta") && boxSize >= header + 4 ->
                    neutralizeColr(offset + header + 4, boxEnd, depth + 1)
                bytes.matchesAscii(offset + 4, "iprp") || bytes.matchesAscii(offset + 4, "ipco") ->
                    neutralizeColr(offset + header, boxEnd, depth + 1)
            }
            offset = boxEnd
        }
    }
    neutralizeColr(ftypSize, bytes.size, 0)
    return SvgRasterSamples(copy ?: bytes, channels = 3)
}

private fun isobmffBoxSize(bytes: ByteArray, offset: Int, limit: Int): Int? {
    if (offset > limit - 8) return null
    val size32 = bytes.bigEndian32(offset).toLong() and 0xffffffffL
    val size = when (size32) {
        0L -> (limit - offset).toLong()
        1L -> {
            if (offset > limit - 16) return null
            val high = bytes.bigEndian32(offset + 8).toLong() and 0xffffffffL
            val low = bytes.bigEndian32(offset + 12).toLong() and 0xffffffffL
            if (high != 0L) return null
            low
        }
        else -> size32
    }
    val minSize = if (size32 == 1L) 16L else 8L
    return if (size in minSize..(limit - offset).toLong()) size.toInt() else null
}

private fun ByteArray.matchesAscii(start: Int, text: String): Boolean =
    start <= size - text.length && text.indices.all { unsigned(start + it) == text[it].code }

private fun ByteArray.unsigned(offset: Int): Int = this[offset].toInt() and 0xff

private fun ByteArray.bigEndian32(offset: Int): Int =
    (unsigned(offset) shl 24) or (unsigned(offset + 1) shl 16) or (unsigned(offset + 2) shl 8) or unsigned(offset + 3)

private fun ByteArray.littleEndian32(offset: Int): Int =
    unsigned(offset) or (unsigned(offset + 1) shl 8) or (unsigned(offset + 2) shl 16) or (unsigned(offset + 3) shl 24)
