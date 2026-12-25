package io.github.yukonga.kanvassvg.graphics

private const val MAX_PNG_SIDE = 32_768
private const val MAX_PNG_PIXELS = 128_000_000L
private const val PNG_SIGNATURE_FIRST = 0x89504e47u
private const val PNG_SIGNATURE_LAST = 0x0d0a1a0a
private const val IHDR = 0x49484452
private const val PLTE = 0x504c5445
private const val TRNS = 0x74524e53
private const val IDAT = 0x49444154
private const val IEND = 0x49454e44
private const val SRGB = 0x73524742
private const val GAMA = 0x67414d41
private const val CHRM = 0x6348524d
private const val ICCP = 0x69434350
private const val CICP = 0x63494350
private const val SRGB_CICP = 0x010d0001
private val SRGB_CHROMATICITIES = intArrayOf(31_270, 32_900, 64_000, 33_000, 30_000, 60_000, 15_000, 6_000)

internal fun sampleLargePng(
    bytes: ByteArray,
    sourceWidth: Int,
    sourceHeight: Int,
    sample: Int,
    chargePixels: (Int, Int) -> Unit,
    chargeInflatedBytes: (Int) -> Unit,
    transform: ((Int) -> Int)? = null,
): Bitmap? {
    // The source limits bound traversal and cap each scanline at 256 KiB.
    if (sample <= 0 || sourceWidth !in 1..MAX_PNG_SIDE || sourceHeight !in 1..MAX_PNG_SIDE ||
        sourceWidth.toLong() * sourceHeight > MAX_PNG_PIXELS
    ) return null

    val png = try {
        parsePng(bytes, sourceWidth, sourceHeight)
    } catch (_: IllegalArgumentException) {
        return null
    }
    val width = sampleCount(sourceWidth, 0, sample)
    val height = sampleCount(sourceHeight, 0, sample)
    val passes = pngPasses(sourceWidth, sourceHeight, width, sample, png)
    // Each source pixel accounts for at most eight bytes, plus one filter byte per scanline.
    val inflatedBytes = passes.sumOf { (it.rowBytes + 1) * it.height }
    chargeInflatedBytes(inflatedBytes)
    chargePixels(width, height)
    if (transform != null) chargePixels(width, height)

    val compressed = png.compressedBytes(bytes)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    var complete = false
    try {
        val rows = PngRows(png, passes, sample, bitmap, transform)
        inflatePng(compressed, inflatedBytes, rows::accept)
        complete = rows.finished
        return if (complete) bitmap else null
    } catch (_: InvalidPngZlib) {
        return null
    } catch (_: InvalidPngRow) {
        return null
    } finally {
        if (!complete) bitmap.recycle()
    }
}

private enum class PngColor(val channels: Int) {
    GRAY(1), RGB(3), INDEXED(1), GRAY_ALPHA(2), RGBA(4),
}

private class PngData(
    val color: PngColor,
    val depth: Int,
    val interlaced: Boolean,
    val palette: IntArray?,
    val transparent: IntArray?,
    private val idatStart: Int,
    private val idatEnd: Int,
    private val idatBytes: Int,
) {
    fun compressedBytes(source: ByteArray): ByteArray {
        // IDATs are consecutive. Walk their boundaries again to avoid retaining per-chunk state.
        val compressed = ByteArray(idatBytes)
        var chunk = idatStart
        var destination = 0
        while (chunk < idatEnd) {
            val length = source.pngInt(chunk)
            val start = chunk + 8
            source.copyInto(compressed, destination, start, start + length)
            destination += length
            chunk = start + length + 4
        }
        return compressed
    }
}

private fun parsePng(bytes: ByteArray, sourceWidth: Int, sourceHeight: Int): PngData {
    require(bytes.size >= 33 && bytes.pngInt(0).toUInt() == PNG_SIGNATURE_FIRST && bytes.pngInt(4) == PNG_SIGNATURE_LAST)
    require(bytes.pngInt(8) == 13 && bytes.pngInt(12) == IHDR && hasPngCrc(bytes, 12, 29))
    require(bytes.pngInt(16) == sourceWidth && bytes.pngInt(20) == sourceHeight)
    val depth = bytes.pngByte(24)
    val color = when (bytes.pngByte(25)) {
        0 -> PngColor.GRAY
        2 -> PngColor.RGB
        3 -> PngColor.INDEXED
        4 -> PngColor.GRAY_ALPHA
        6 -> PngColor.RGBA
        else -> throw IllegalArgumentException("Unknown PNG color type")
    }
    require(when (color) {
        PngColor.GRAY -> depth == 1 || depth == 2 || depth == 4 || depth == 8 || depth == 16
        PngColor.INDEXED -> depth == 1 || depth == 2 || depth == 4 || depth == 8
        PngColor.RGB, PngColor.GRAY_ALPHA, PngColor.RGBA -> depth == 8 || depth == 16
    })
    val interlace = bytes.pngByte(28)
    require(bytes.pngByte(26) == 0 && bytes.pngByte(27) == 0 && interlace in 0..1)

    var hasPalette = false
    var hasTransparency = false
    var declaredSrgb = false
    var customGammaOrChromaticities = false
    var palette: IntArray? = null
    var transparent: IntArray? = null
    var idatStart = -1
    var idatEnd = -1
    var idatBytes = 0
    var ended = false
    var chunk = 33
    while (chunk < bytes.size) {
        require(bytes.size - chunk >= 12)
        val length = bytes.pngInt(chunk)
        require(length in 0..(bytes.size - chunk - 12))
        val type = chunk + 4
        val start = chunk + 8
        val end = start + length
        val next = end + 4
        for (index in type until start) {
            val letter = bytes.pngByte(index) or 0x20
            require(letter in 'a'.code..'z'.code)
        }
        require(hasPngCrc(bytes, type, end))
        when (bytes.pngInt(type)) {
            PLTE -> {
                require(!hasPalette && !hasTransparency && idatStart < 0)
                require(color != PngColor.GRAY && color != PngColor.GRAY_ALPHA)
                require(length in 3..768 && length % 3 == 0)
                if (color == PngColor.INDEXED) {
                    val entries = length / 3
                    require(entries <= (1 shl depth))
                    palette = IntArray(entries) { index ->
                        val entry = start + index * 3
                        Color.argb(255, bytes.pngByte(entry), bytes.pngByte(entry + 1), bytes.pngByte(entry + 2))
                    }
                }
                hasPalette = true
            }
            TRNS -> {
                require(!hasTransparency && idatStart < 0)
                when (color) {
                    PngColor.INDEXED -> {
                        val entries = requireNotNull(palette)
                        require(length <= entries.size)
                        for (index in 0 until length) {
                            entries[index] = (entries[index] and 0x00ffffff) or (bytes.pngByte(start + index) shl 24)
                        }
                    }
                    PngColor.GRAY, PngColor.RGB -> {
                        require(length == color.channels * 2)
                        val mask = (1 shl depth) - 1
                        transparent = IntArray(color.channels) { bytes.pngShort(start + 2 * it) and mask }
                    }
                    PngColor.GRAY_ALPHA, PngColor.RGBA -> throw IllegalArgumentException("PNG already has alpha samples")
                }
                hasTransparency = true
            }
            SRGB -> {
                require(length == 1 && bytes.pngByte(start) in 0..3)
                declaredSrgb = true
            }
            GAMA -> {
                require(length == 4)
                if (bytes.pngInt(start) != 45_455) customGammaOrChromaticities = true
            }
            CHRM -> {
                require(length == SRGB_CHROMATICITIES.size * 4)
                if (SRGB_CHROMATICITIES.indices.any { bytes.pngInt(start + it * 4) != SRGB_CHROMATICITIES[it] }) {
                    customGammaOrChromaticities = true
                }
            }
            ICCP -> throw IllegalArgumentException("PNG color profile requires native decoding")
            CICP -> {
                require(length == 4 && bytes.pngInt(start) == SRGB_CICP)
                declaredSrgb = true
            }
            IDAT -> {
                require(idatEnd < 0 || idatEnd == chunk)
                if (idatStart < 0) idatStart = chunk
                idatEnd = next
                idatBytes += length
            }
            IEND -> {
                require(length == 0 && next == bytes.size)
                ended = true
                break
            }
            else -> require((bytes.pngByte(type) and 0x20) != 0) // Unknown critical chunk.
        }
        chunk = next
    }
    require(ended && idatBytes > 0 && (color != PngColor.INDEXED || palette != null))
    // Explicit sRGB signaling overrides legacy gamma and chromaticities.
    require(declaredSrgb || !customGammaOrChromaticities)
    return PngData(color, depth, interlace == 1, palette, transparent, idatStart, idatEnd, idatBytes)
}

private class PngPassPattern(val x: Int, val y: Int, val dx: Int, val dy: Int)

private val PNG_PLAIN = listOf(PngPassPattern(0, 0, 1, 1))
private val PNG_ADAM7 = listOf(
    PngPassPattern(0, 0, 8, 8),
    PngPassPattern(4, 0, 8, 8),
    PngPassPattern(0, 4, 4, 8),
    PngPassPattern(2, 0, 4, 4),
    PngPassPattern(0, 2, 2, 4),
    PngPassPattern(1, 0, 2, 2),
    PngPassPattern(0, 1, 1, 2),
)

private class PngPass(
    val pattern: PngPassPattern,
    val width: Int,
    val height: Int,
    val rowBytes: Int,
    val firstColumn: Int,
    val columnStep: Int,
)

private fun pngPasses(sourceWidth: Int, sourceHeight: Int, width: Int, sample: Int, png: PngData): List<PngPass> {
    val patterns = if (png.interlaced) PNG_ADAM7 else PNG_PLAIN
    return patterns.mapNotNull { pattern ->
        val columns = sampleCount(sourceWidth, pattern.x, pattern.dx)
        val rows = sampleCount(sourceHeight, pattern.y, pattern.dy)
        if (columns == 0 || rows == 0) return@mapNotNull null
        val rowBytes = (columns * png.depth * png.color.channels + 7) / 8
        // Adam7 x steps are powers of two. The common divisor fixes how often the two grids meet.
        val columnStep = pattern.dx / minOf(pattern.dx, sample and -sample)
        val firstColumn = (0 until minOf(width, columnStep)).firstOrNull { column ->
            (column * sample) % pattern.dx == pattern.x
        } ?: -1
        PngPass(pattern, columns, rows, rowBytes, firstColumn, columnStep)
    }
}

private fun sampleCount(size: Int, start: Int, step: Int): Int =
    if (start < size) (size - 1 - start) / step + 1 else 0

private class InvalidPngRow : IllegalArgumentException()

private class PngRows(
    private val png: PngData,
    private val passes: List<PngPass>,
    private val sample: Int,
    private val bitmap: Bitmap,
    private val transform: ((Int) -> Int)?,
) {
    private val bytesPerPixel = (png.color.channels * png.depth + 7) / 8
    private val maxSample = (1 shl png.depth) - 1
    private val partialPalette = png.palette?.takeIf { it.size <= maxSample }
    private var previous = ByteArray(passes.maxOf { it.rowBytes })
    private var current = ByteArray(previous.size)
    private val output = IntArray(bitmap.width)
    private var passIndex = 0
    private var pass = passes.getOrNull(0)
    private var row = 0
    private var offset = -1
    private var filter = 0

    val finished: Boolean get() = pass == null

    fun accept(value: Int) {
        val currentPass = pass ?: throw InvalidPngRow()
        if (offset < 0) {
            if (value !in 0..4) throw InvalidPngRow()
            filter = value
        } else {
            current[offset] = value.toByte()
        }
        offset++
        if (offset != currentPass.rowBytes) return

        if (currentPass.firstColumn >= 0 || partialPalette != null) {
            unfilter(currentPass.rowBytes)
            writeRow(currentPass)
        }
        val next = previous
        previous = current
        current = next
        offset = -1
        row++
        if (row == currentPass.height) {
            row = 0
            passIndex++
            pass = passes.getOrNull(passIndex)?.also { previous.fill(0, 0, it.rowBytes) }
        }
    }

    private fun unfilter(size: Int) {
        when (filter) {
            0 -> Unit
            1 -> for (index in bytesPerPixel until size) {
                current[index] = (current[index] + current[index - bytesPerPixel]).toByte()
            }
            2 -> for (index in 0 until size) {
                current[index] = (current[index] + previous[index]).toByte()
            }
            3 -> {
                for (index in 0 until bytesPerPixel) {
                    current[index] = (current[index] + previous.pngByte(index) / 2).toByte()
                }
                for (index in bytesPerPixel until size) {
                    val average = (current.pngByte(index - bytesPerPixel) + previous.pngByte(index)) / 2
                    current[index] = (current[index] + average).toByte()
                }
            }
            4 -> {
                for (index in 0 until bytesPerPixel) {
                    current[index] = (current[index] + previous[index]).toByte()
                }
                for (index in bytesPerPixel until size) {
                    val predictor = paeth(current.pngByte(index - bytesPerPixel), previous.pngByte(index), previous.pngByte(index - bytesPerPixel))
                    current[index] = (current[index] + predictor).toByte()
                }
            }
        }
    }

    private fun writeRow(pass: PngPass) {
        if (partialPalette != null) {
            for (index in 0 until pass.width) {
                if (component(index) >= partialPalette.size) throw InvalidPngRow()
            }
        }
        val sourceY = pass.pattern.y + row * pass.pattern.dy
        if (pass.firstColumn < 0 || sourceY % sample != 0) return
        val targetY = sourceY / sample
        if (pass.firstColumn != 0 || pass.columnStep != 1) {
            // Other Adam7 passes may already have populated the remaining columns.
            bitmap.getPixels(output, 0, output.size, 0, targetY, output.size, 1)
        }
        for (column in pass.firstColumn until output.size step pass.columnStep) {
            val passX = (column * sample - pass.pattern.x) / pass.pattern.dx
            val argb = pixel(passX * png.color.channels)
            output[column] = transform?.invoke(argb) ?: argb
        }
        bitmap.setPixels(output, 0, output.size, 0, targetY, output.size, 1)
    }

    private fun pixel(index: Int): Int = when (png.color) {
        PngColor.INDEXED -> checkNotNull(png.palette)[component(index)]
        PngColor.GRAY -> {
            val sample = component(index)
            val gray = toByteSample(sample)
            Color.argb(if (sample == png.transparent?.get(0)) 0 else 255, gray, gray, gray)
        }
        PngColor.GRAY_ALPHA -> {
            val gray = toByteSample(component(index))
            Color.argb(toByteSample(component(index + 1)), gray, gray, gray)
        }
        PngColor.RGB -> {
            val red = component(index)
            val green = component(index + 1)
            val blue = component(index + 2)
            val key = png.transparent
            val alpha = if (key != null && red == key[0] && green == key[1] && blue == key[2]) 0 else 255
            Color.argb(alpha, toByteSample(red), toByteSample(green), toByteSample(blue))
        }
        PngColor.RGBA -> Color.argb(
            toByteSample(component(index + 3)), toByteSample(component(index)),
            toByteSample(component(index + 1)), toByteSample(component(index + 2)),
        )
    }

    private fun component(index: Int): Int = when (png.depth) {
        8 -> current.pngByte(index)
        16 -> current.pngShort(index * 2)
        else -> {
            val bit = index * png.depth
            (current.pngByte(bit / 8) ushr (8 - png.depth - bit % 8)) and maxSample
        }
    }

    private fun toByteSample(value: Int): Int = when (png.depth) {
        8 -> value
        16 -> (value + 128) / 257
        else -> value * 255 / maxSample
    }
}

private fun paeth(left: Int, above: Int, upperLeft: Int): Int {
    val leftDistance = kotlin.math.abs(above - upperLeft)
    val aboveDistance = kotlin.math.abs(left - upperLeft)
    val upperLeftDistance = kotlin.math.abs(left + above - 2 * upperLeft)
    return when {
        leftDistance <= aboveDistance && leftDistance <= upperLeftDistance -> left
        aboveDistance <= upperLeftDistance -> above
        else -> upperLeft
    }
}

private fun hasPngCrc(bytes: ByteArray, type: Int, end: Int): Boolean {
    var crc = -1
    for (index in type until end) crc = svgCrc32Step(crc, bytes.pngByte(index))
    return crc.inv() == bytes.pngInt(end)
}

private fun ByteArray.pngByte(offset: Int): Int = this[offset].toInt() and 0xff

private fun ByteArray.pngShort(offset: Int): Int = (pngByte(offset) shl 8) or pngByte(offset + 1)

private fun ByteArray.pngInt(offset: Int): Int = (pngShort(offset) shl 16) or pngShort(offset + 2)
