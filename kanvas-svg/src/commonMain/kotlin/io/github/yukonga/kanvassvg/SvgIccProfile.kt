package io.github.yukonga.kanvassvg

import kotlin.math.pow

internal val svgIccMimeTypes = setOf(
    "application/vnd.iccprofile", "application/iccprofile", "application/x-iccprofile", "application/octet-stream",
)

private const val MAX_ICC_BYTES = 4 * 1024 * 1024
private const val MAX_ICC_TAGS = 256
private const val MAX_CURVE_SAMPLES = 65_536
private const val XYZ_SCALE = 65535.0 / 32768
private const val D50_X = 0.9642
private const val D50_Z = 0.8249

internal enum class SvgIccIntent(val tag: String) {
    Perceptual("A2B0"), Relative("A2B1"), Saturation("A2B2"), Absolute("A2B1");

    companion object {
        fun parse(value: String?): SvgIccIntent = when (value?.lowercase()) {
            "perceptual" -> Perceptual
            "saturation" -> Saturation
            "absolute-colorimetric" -> Absolute
            else -> Relative
        }
    }
}

internal class SvgIccProfile private constructor(
    private val channels: Int,
    val rasterChannels: Int,
    private val transform: (DoubleArray) -> DoubleArray,
    private val pcs: IccPcs,
    private val white: DoubleArray?,
    makeJpegProfile: (() -> ByteArray)? = null,
) : SvgSourceProfile {
    val jpegProfile by lazy { makeJpegProfile?.invoke() }
    val requiresAbsoluteCmykSamples: Boolean get() = rasterChannels == 4 && white != null

    fun rasterTransform(): (Int) -> Int {
        val components = DoubleArray(rasterChannels)
        var previous = -1
        var converted = 0
        return pixel@{ argb ->
            val alpha = argb and 0xff000000.toInt()
            if (alpha == 0) return@pixel argb
            val rgb = argb and 0xffffff
            if (rgb != previous) {
                components[0] = (rgb ushr 16) / 255.0
                if (rasterChannels == 3) {
                    components[1] = (rgb ushr 8 and 255) / 255.0
                    components[2] = (rgb and 255) / 255.0
                }
                converted = (toSrgb(components, rasterChannels) ?: rgb) and 0xffffff
                previous = rgb
            }
            alpha or converted
        }
    }

    fun toSrgb(values: DoubleArray, count: Int): Int? {
        if (count != channels) return null
        for (i in 0 until count) values[i] = values[i].coerceIn(0.0, 1.0)
        val output = transform(values)
        if (!output[0].isFinite() || !output[1].isFinite() || !output[2].isFinite()) return null
        if (pcs == IccPcs.Xyz) return xyzToSrgb(output[0], output[1], output[2])
        if (pcs == IccPcs.Xyz8 || pcs == IccPcs.Xyz16) {
            val scale = if (pcs == IccPcs.Xyz8) 255.0 / 128 else XYZ_SCALE
            return xyzToSrgb(output[0] * scale, output[1] * scale, output[2] * scale)
        }
        val scale = if (pcs == IccPcs.LegacyLab16) 65535.0 / 65280 else 1.0
        val l = (output[0] * scale).coerceIn(0.0, 1.0) * 100
        val a = (output[1] * scale).coerceIn(0.0, 1.0) * 255 - 128
        val b = (output[2] * scale).coerceIn(0.0, 1.0) * 255 - 128
        if (white == null) return svgLabColor(l, a, b, 1.0, oklab = false, polar = false)
        val f = (l.coerceIn(0.0, 100.0) + 16) / 116
        fun cie(t: Double): Double = if (t > 6.0 / 29) t * t * t else (116 * t - 16) * (27.0 / 24389)
        return xyzToSrgb(D50_X * cie(f + a / 500), cie(f), D50_Z * cie(f - b / 200))
    }

    private fun xyzToSrgb(x: Double, y: Double, z: Double): Int? = if (white == null) {
        svgPredefinedColor("xyz-d50", x, y, z, 1.0)
    } else {
        svgPredefinedColor("xyz-d50", x * white[0] / D50_X, y * white[1], z * white[2] / D50_Z, 1.0)
    }

    companion object {
        fun parse(bytes: ByteArray, intent: SvgIccIntent): SvgIccProfile? {
            if (bytes.size !in 132..MAX_ICC_BYTES) return null
            val data = IccData(bytes)
            if (data.u32(0) != bytes.size || !data.matches(36, "acsp")) return null
            val version = data.u8(8)
            if (version != 2 && version != 4) return null
            when (data.signature(12)) {
                "scnr", "mntr", "prtr", "spac" -> Unit
                else -> return null
            }
            val deviceSpace = data.signature(16)
            val rasterChannels = when (deviceSpace) {
                "GRAY" -> 1
                "RGB " -> 3
                "CMYK" -> 4
                else -> 0
            }
            val channels = when (deviceSpace) {
                "GRAY" -> 1
                "XYZ ", "Lab ", "Luv ", "YCbr", "Yxy ", "RGB ", "HSV ", "HLS ", "CMY " -> 3
                "CMYK" -> 4
                else -> {
                    if (!deviceSpace.endsWith("CLR")) return null
                    deviceSpace[0].digitToIntOrNull(16)?.takeIf { it in 2..15 } ?: return null
                }
            }
            val pcs = when (data.signature(20)) {
                "XYZ " -> IccPcs.Xyz
                "Lab " -> IccPcs.Lab
                else -> return null
            }
            val tags = data.tags() ?: return null
            val white = if (intent == SvgIccIntent.Absolute) {
                data.xyz(tags["wtpt"] ?: return null)?.takeIf { xyz -> xyz.all { it > 0.0 } } ?: return null
            } else null
            val lut = tags[intent.tag] ?: tags["A2B0"]
            if (lut != null) {
                val (transform, output) = data.lut(lut, channels, pcs, version, deviceSpace == "XYZ ") ?: return null
                val hasDefault = "A2B0" in tags
                val jpeg = if (deviceSpace == "CMYK" && white == null) ({ data.jpegProfile(lut, hasDefault) }) else null
                return SvgIccProfile(channels, rasterChannels, transform, output, white, jpeg)
            }
            val transform: (DoubleArray) -> DoubleArray = when (deviceSpace) {
                "GRAY" -> {
                    val curve = data.curve(tags["kTRC"] ?: return null)?.apply ?: return null
                    fun(input: DoubleArray): DoubleArray {
                        val gray = curve(input[0])
                        return if (pcs == IccPcs.Xyz) doubleArrayOf(D50_X * gray, gray, D50_Z * gray)
                        else doubleArrayOf(gray, 128.0 / 255, 128.0 / 255)
                    }
                }
                "RGB " -> {
                    if (pcs != IccPcs.Xyz) return null
                    val red = data.xyz(tags["rXYZ"] ?: return null) ?: return null
                    val green = data.xyz(tags["gXYZ"] ?: return null) ?: return null
                    val blue = data.xyz(tags["bXYZ"] ?: return null) ?: return null
                    val matrix = IccMatrix(doubleArrayOf(
                        red[0], green[0], blue[0], red[1], green[1], blue[1], red[2], green[2], blue[2],
                    ))
                    if (!matrix.invertible()) return null
                    val r = data.curve(tags["rTRC"] ?: return null)?.apply ?: return null
                    val g = data.curve(tags["gTRC"] ?: return null)?.apply ?: return null
                    val b = data.curve(tags["bTRC"] ?: return null)?.apply ?: return null
                    fun(input: DoubleArray): DoubleArray {
                        input[0] = r(input[0])
                        input[1] = g(input[1])
                        input[2] = b(input[2])
                        return matrix.apply(input)
                    }
                }
                else -> return null
            }
            return SvgIccProfile(channels, rasterChannels, transform, pcs, white)
        }
    }
}

private val cmykForwardTags = setOf("A2B0", "A2B1", "A2B2")

private enum class IccPcs { Xyz, Xyz8, Xyz16, Lab, LegacyLab16 }

private class IccSlice(val start: Int, val end: Int) {
    val size: Int get() = end - start
}

private class IccCurve(val size: Int, val apply: (Double) -> Double)

private class IccMatrix(private val values: DoubleArray) {
    fun apply(input: DoubleArray): DoubleArray {
        val x = input[0]
        val y = input[1]
        val z = input[2]
        for (i in 0..2) {
            val row = 3 * i
            input[i] = values[row] * x + values[row + 1] * y + values[row + 2] * z + (values.getOrNull(9 + i) ?: 0.0)
        }
        return input
    }

    fun invertible(): Boolean {
        val (a, b, c) = values
        val d = values[3]
        val e = values[4]
        val f = values[5]
        val g = values[6]
        val h = values[7]
        val i = values[8]
        return a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g) != 0.0
    }
}

private class IccData(private val bytes: ByteArray) {
    fun u8(at: Int): Int = bytes[at].toInt() and 255
    fun u16(at: Int): Int = (u8(at) shl 8) or u8(at + 1)
    fun u32(at: Int): Int = (u16(at) shl 16) or u16(at + 2)
    private fun fixed(at: Int): Double = u32(at) / 65536.0
    fun signature(at: Int): String = bytes.decodeToString(at, at + 4)
    fun matches(at: Int, text: String): Boolean = text.indices.all { u8(at + it) == text[it].code }

    fun jpegProfile(selected: IccSlice, hasDefault: Boolean): ByteArray {
        // The JPEG codec chooses its own forward intent. Route each available intent to the
        // validated table selected by SVG so conversion precedes loss of the black channel.
        var replacement: ByteArray? = null
        var needsDefault = !hasDefault
        for (index in 0 until u32(128)) {
            val entry = 132 + index * 12
            if (signature(entry) !in cmykForwardTags) continue
            val matchesTable = u32(entry + 4) == selected.start
            if (matchesTable && !needsDefault) continue
            val output = replacement ?: bytes.copyOf().also { replacement = it }
            if (needsDefault) {
                output[entry + 3] = '0'.code.toByte()
                needsDefault = false
            }
            if (!matchesTable) for (byte in 0..3) {
                val shift = (3 - byte) * 8
                output[entry + 4 + byte] = (selected.start ushr shift).toByte()
                output[entry + 8 + byte] = (selected.size ushr shift).toByte()
            }
        }
        // A modified v4 profile no longer has the original profile ID.
        return replacement?.apply { fill(0, fromIndex = 84, toIndex = 100) } ?: bytes
    }

    fun tags(): Map<String, IccSlice>? {
        val count = u32(128)
        if (count !in 1..MAX_ICC_TAGS) return null
        val start = 132 + count * 12
        if (start > bytes.size) return null
        val tags = HashMap<String, IccSlice>(count)
        for (i in 0 until count) {
            val entry = 132 + i * 12
            val offset = u32(entry + 4)
            val size = u32(entry + 8)
            if (offset !in start..bytes.size || offset % 4 != 0 || size !in 8..bytes.size - offset) return null
            if (tags.put(signature(entry), IccSlice(offset, offset + size)) != null) return null
        }
        var previous = IccSlice(start, start)
        for (entry in tags.values.sortedBy(IccSlice::start)) {
            // Identical tag payloads can share storage. Partial overlaps are invalid.
            if (entry.start < previous.end && (entry.start != previous.start || entry.end != previous.end)) return null
            previous = entry
        }
        return tags
    }

    fun xyz(tag: IccSlice): DoubleArray? {
        if (tag.size != 20 || !matches(tag.start, "XYZ ") || u32(tag.start + 4) != 0) return null
        return DoubleArray(3) { fixed(tag.start + 8 + 4 * it) }
    }

    fun curve(tag: IccSlice): IccCurve? {
        val start = tag.start
        if (tag.size < 12 || u32(start + 4) != 0) return null
        return when (signature(start)) {
            "curv" -> {
                val count = u32(start + 8)
                if (count !in 0..MAX_CURVE_SAMPLES || count > (tag.size - 12) / 2) return null
                when (count) {
                    0 -> IccCurve(12) { it }
                    1 -> {
                        val gamma = u16(start + 12) / 256.0
                        if (gamma <= 0.0) return null
                        IccCurve(14) { it.coerceIn(0.0, 1.0).pow(gamma) }
                    }
                    else -> {
                        val table = start + 12
                        for (i in 1 until count) if (u16(table + 2 * i) < u16(table + 2 * (i - 1))) return null
                        IccCurve(12 + 2 * count) { interpolate(table, count, 2, it) }
                    }
                }
            }
            "para" -> {
                val type = u16(start + 8)
                val count = when (type) {
                    0 -> 1
                    1 -> 3
                    2 -> 4
                    3 -> 5
                    4 -> 7
                    else -> return null
                }
                val size = 12 + 4 * count
                if (tag.size < size || u16(start + 10) != 0) return null
                val p = DoubleArray(count) { fixed(start + 12 + 4 * it) }
                val gamma = p[0]
                if (gamma <= 0.0) return null
                if (type == 0) return IccCurve(size) { it.coerceIn(0.0, 1.0).pow(gamma) }
                val a = p[1]
                val b = p[2]
                if (a <= 0.0) return null
                val breakpoint = if (type < 3) -b / a else p[4]
                if (a * maxOf(0.0, breakpoint) + b < -1.0 / 65536 && breakpoint <= 1.0) return null
                val lowSlope = if (type >= 3) p[3] else 0.0
                if (lowSlope < 0.0) return null
                val lowOffset = when (type) {
                    2 -> p[3]
                    4 -> p[6]
                    else -> 0.0
                }
                val highOffset = when (type) {
                    2 -> p[3]
                    4 -> p[5]
                    else -> 0.0
                }
                IccCurve(size) { value ->
                    val x = value.coerceIn(0.0, 1.0)
                    if (x < breakpoint) lowSlope * x + lowOffset
                    else maxOf(0.0, a * x + b).pow(gamma) + highOffset
                }
            }
            else -> null
        }
    }

    private fun sample(at: Int, width: Int): Double = if (width == 1) u8(at) / 255.0 else u16(at) / 65535.0

    private fun interpolate(start: Int, count: Int, width: Int, value: Double): Double {
        if (!value.isFinite()) return Double.NaN
        val position = value.coerceIn(0.0, 1.0) * (count - 1)
        val index = position.toInt().coerceAtMost(count - 2)
        val from = sample(start + width * index, width)
        return from + (sample(start + width * (index + 1), width) - from) * (position - index)
    }

    fun lut(
        tag: IccSlice, channels: Int, pcs: IccPcs, version: Int, xyzInput: Boolean,
    ): Pair<(DoubleArray) -> DoubleArray, IccPcs>? {
        if (tag.size < 12 || u32(tag.start + 4) != 0 || u8(tag.start + 8) != channels || u8(tag.start + 9) != 3) return null
        return when (signature(tag.start)) {
            "mft1" -> {
                val transform = legacyLut(tag, channels, 1, xyzInput) ?: return null
                transform to if (pcs == IccPcs.Xyz) IccPcs.Xyz8 else pcs
            }
            "mft2" -> {
                val transform = legacyLut(tag, channels, 2, xyzInput) ?: return null
                transform to if (pcs == IccPcs.Xyz) IccPcs.Xyz16 else IccPcs.LegacyLab16
            }
            "mAB " -> {
                if (version != 4) return null
                val transform = aToBLut(tag, channels) ?: return null
                transform to if (pcs == IccPcs.Xyz) IccPcs.Xyz16 else pcs
            }
            else -> null
        }
    }

    private fun legacyLut(tag: IccSlice, channels: Int, width: Int, xyzInput: Boolean): ((DoubleArray) -> DoubleArray)? {
        val header = if (width == 1) 48 else 52
        if (tag.size < header) return null
        val points = u8(tag.start + 10)
        if (points < 2) return null
        val inputs = if (width == 1) 256 else u16(tag.start + 48)
        val outputs = if (width == 1) 256 else u16(tag.start + 50)
        if (inputs !in 2..4096 || outputs !in 2..4096) return null
        val inputStart = tag.start + header
        val gridStart = inputStart + channels * inputs * width
        val grid = IntArray(channels) { points }
        val gridSize = clutSize(grid, width)
        val outputStart = gridStart + gridSize
        if (outputStart > tag.end - 3 * outputs * width) return null
        val strides = clutStrides(grid, width)
        val matrix = if (xyzInput) IccMatrix(DoubleArray(9) { fixed(tag.start + 12 + 4 * it) }) else null
        return { input ->
            matrix?.apply(input)
            for (i in 0 until channels) input[i] = interpolate(inputStart + i * inputs * width, inputs, width, input[i])
            val output = clut(gridStart, grid, strides, width, input)
            for (i in 0..2) output[i] = interpolate(outputStart + i * outputs * width, outputs, width, output[i])
            output
        }
    }

    private fun aToBLut(tag: IccSlice, channels: Int): ((DoubleArray) -> DoubleArray)? {
        if (tag.size < 32) return null
        val offsets = IntArray(5) { u32(tag.start + 12 + 4 * it) }
        if (offsets.any { it != 0 && (it !in 32 until tag.size || it % 4 != 0) }) return null
        val sorted = offsets.filter { it != 0 }.sorted()
        if (sorted.zipWithNext().any { (a, b) -> a == b }) return null
        fun section(index: Int): IccSlice? {
            val offset = offsets[index]
            if (offset == 0) return null
            val end = sorted.getOrNull(sorted.indexOf(offset) + 1) ?: tag.size
            return IccSlice(tag.start + offset, tag.start + end)
        }
        val b = curves(section(0) ?: return null, 3) ?: return null
        val matrixSection = section(1)
        val mSection = section(2)
        val clutSection = section(3)
        val aSection = section(4)
        if ((matrixSection == null) != (mSection == null) || (clutSection == null) != (aSection == null)) return null
        if (clutSection == null && channels != 3) return null
        val matrix = matrixSection?.let {
            if (it.size < 48) return null
            IccMatrix(DoubleArray(12) { i -> fixed(it.start + 4 * i) })
        }
        val m = mSection?.let { curves(it, 3) ?: return null }
        val a = aSection?.let { curves(it, channels) ?: return null }
        val grid = clutSection?.let {
            if (it.size < 20) return null
            IntArray(channels) { i -> u8(it.start + i) }.takeIf { points -> points.all { count -> count >= 2 } } ?: return null
        }
        val width = clutSection?.let {
            val precision = u8(it.start + 16)
            if (precision !in 1..2 || clutSize(requireNotNull(grid), precision) > it.size - 20) return null
            precision
        } ?: 0
        val strides = grid?.let { clutStrides(it, width) }
        return { input ->
            val output = if (a != null && clutSection != null && grid != null && strides != null) {
                for (i in a.indices) input[i] = a[i].apply(input[i])
                clut(clutSection.start + 20, grid, strides, width, input)
            } else input
            if (m != null && matrix != null) {
                for (i in m.indices) output[i] = m[i].apply(output[i])
                matrix.apply(output)
            }
            for (i in b.indices) output[i] = b[i].apply(output[i])
            output
        }
    }

    private fun curves(section: IccSlice, count: Int): List<IccCurve>? {
        val result = ArrayList<IccCurve>(count)
        var position = section.start
        repeat(count) {
            val curve = curve(IccSlice(position, section.end)) ?: return null
            position += (curve.size + 3) and -4
            result.add(curve)
        }
        return result
    }

    private fun clutSize(grid: IntArray, width: Int): Int {
        var size = 3 * width
        for (points in grid) {
            if (size > MAX_ICC_BYTES / points) return MAX_ICC_BYTES + 1
            size *= points
        }
        return size
    }

    private fun clutStrides(grid: IntArray, width: Int): IntArray {
        val strides = IntArray(grid.size)
        var stride = 3 * width
        for (i in grid.indices.reversed()) {
            strides[i] = stride
            stride *= grid[i]
        }
        return strides
    }

    private fun clut(start: Int, grid: IntArray, strides: IntArray, width: Int, input: DoubleArray): DoubleArray {
        var offset = start
        val fractions = DoubleArray(grid.size)
        for (i in grid.indices.reversed()) {
            if (!input[i].isFinite()) return doubleArrayOf(Double.NaN, 0.0, 0.0)
            val position = input[i].coerceIn(0.0, 1.0) * (grid[i] - 1)
            val lower = position.toInt().coerceAtMost(grid[i] - 2)
            offset += lower * strides[i]
            fractions[i] = position - lower
        }
        // Walk the cell's simplex from its lower corner. Sorting by fractional distance
        // needs only one additional vertex per channel, even for multi-ink profiles.
        val output = DoubleArray(3)
        var previous = 1.0
        repeat(grid.size) {
            var axis = 0
            for (i in 1 until fractions.size) if (fractions[i] > fractions[axis]) axis = i
            val fraction = fractions[axis]
            val weight = previous - fraction
            if (weight > 0.0) for (i in output.indices) output[i] += weight * sample(offset + i * width, width)
            previous = fraction
            offset += strides[axis]
            fractions[axis] = -1.0
        }
        if (previous > 0.0) for (i in output.indices) output[i] += previous * sample(offset + i * width, width)
        return output
    }
}
