package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

// CSS Color 4 conversion matrices, using CIE XYZ (D65) as the connection space.
// https://drafts.csswg.org/css-color-4/#color-conversion-code
private val linearSrgbToXyz = doubleArrayOf(
    506752.0 / 1228815, 87881.0 / 245763, 12673.0 / 70218,
    87098.0 / 409605, 175762.0 / 245763, 12673.0 / 175545,
    7918.0 / 409605, 87881.0 / 737289, 1001167.0 / 1053270,
)
private val xyzToLinearSrgb = doubleArrayOf(
    12831.0 / 3959, -329.0 / 214, -1974.0 / 3959,
    -851781.0 / 878810, 1648619.0 / 878810, 36519.0 / 878810,
    705.0 / 12673, -2585.0 / 12673, 705.0 / 667,
)
private val p3ToXyz = doubleArrayOf(
    608311.0 / 1250200, 189793.0 / 714400, 198249.0 / 1000160,
    35783.0 / 156275, 247089.0 / 357200, 198249.0 / 2500400,
    0.0, 32229.0 / 714400, 5220557.0 / 5000800,
)
private val xyzToP3 = doubleArrayOf(
    446124.0 / 178915, -333277.0 / 357830, -72051.0 / 178915,
    -14852.0 / 17905, 63121.0 / 35810, 423.0 / 17905,
    11844.0 / 330415, -50337.0 / 660830, 316169.0 / 330415,
)
private val a98ToXyz = doubleArrayOf(
    573536.0 / 994567, 263643.0 / 1420810, 187206.0 / 994567,
    591459.0 / 1989134, 6239551.0 / 9945670, 374412.0 / 4972835,
    53769.0 / 1989134, 351524.0 / 4972835, 4929758.0 / 4972835,
)
private val xyzToA98 = doubleArrayOf(
    1829569.0 / 896150, -506331.0 / 896150, -308931.0 / 896150,
    -851781.0 / 878810, 1648619.0 / 878810, 36519.0 / 878810,
    16779.0 / 1248040, -147721.0 / 1248040, 1266979.0 / 1248040,
)
private val proPhotoToXyzD50 = doubleArrayOf(
    0.7977666449006423, 0.13518129740053308, 0.0313477341283922,
    0.2880748288194013, 0.7118352342418730, 0.00008993693872564,
    0.0, 0.0, 0.8251046025104602,
)
private val xyzD50ToProPhoto = doubleArrayOf(
    1.3457868816471583, -0.25557208737979464, -0.05110186497554526,
    -0.5446307051249019, 1.5082477428451468, 0.02052744743642139,
    0.0, 0.0, 1.2119675456389452,
)
private val rec2020ToXyz = doubleArrayOf(
    63426534.0 / 99577255, 20160776.0 / 139408157, 47086771.0 / 278816314,
    26158966.0 / 99577255, 472592308.0 / 697040785, 8267143.0 / 139408157,
    0.0, 19567812.0 / 697040785, 295819943.0 / 278816314,
)
private val xyzToRec2020 = doubleArrayOf(
    30757411.0 / 17917100, -6372589.0 / 17917100, -4539589.0 / 17917100,
    -19765991.0 / 29648200, 47925759.0 / 29648200, 467509.0 / 29648200,
    792561.0 / 44930125, -1921689.0 / 44930125, 42328811.0 / 44930125,
)
private val xyzD50ToD65 = doubleArrayOf(
    0.955473421488075, -0.02309845494876471, 0.06325924320057072,
    -0.0283697093338637, 1.0099953980813041, 0.021041441191917323,
    0.012314014864481998, -0.020507649298898964, 1.330365926242124,
)
private val xyzD65ToD50 = doubleArrayOf(
    1.0479298208405488, 0.022946793341019088, -0.05019222954313557,
    0.029627815688159344, 0.990434484573249, -0.01707382502938514,
    -0.009243058152591178, 0.015055144896577895, 0.7518742899580008,
)
private val xyzToLms = doubleArrayOf(
    0.8190224379967030, 0.3619062600528904, -0.1288737815209879,
    0.0329836539323885, 0.9292868615863434, 0.0361446663506424,
    0.0481771893596242, 0.2642395317527308, 0.6335478284694309,
)
private val lmsToXyz = doubleArrayOf(
    1.2268798758459243, -0.5578149944602171, 0.2813910456659647,
    -0.0405757452148008, 1.1122868032803170, -0.0717110580655164,
    -0.0763729366746601, -0.4214933324022432, 1.5869240198367816,
)
private val lmsCubeRootToOklab = doubleArrayOf(
    0.2104542683093140, 0.7936177747023054, -0.0040720430116193,
    1.9779985324311684, -2.4285922420485799, 0.4505937096174110,
    0.0259040424655478, 0.7827717124575296, -0.8086757549230774,
)

private val d50WhiteX = 0.3457 / 0.3585
private val d50WhiteZ = (1.0 - 0.3457 - 0.3585) / 0.3585

internal fun svgPredefinedColor(space: String, first: Double, second: Double, third: Double, alpha: Double): Int? {
    val color = ColorVector(first, second, third)
    val xyz = when (space) {
        "srgb" -> return color.toArgb(alpha)
        "srgb-linear" -> return color.map(::encodeSrgb).toArgb(alpha)
        "display-p3" -> color.map(::decodeSrgb).transform(p3ToXyz)
        "display-p3-linear" -> color.transform(p3ToXyz)
        "a98-rgb" -> color.map { transfer(it, 563.0 / 256) }.transform(a98ToXyz)
        "prophoto-rgb" -> color.map { if (abs(it) <= 1.0 / 32) it / 16 else transfer(it, 1.8) }
            .transform(proPhotoToXyzD50).transform(xyzD50ToD65)
        "rec2020" -> color.map(::decodeRec2020).transform(rec2020ToXyz)
        "xyz", "xyz-d65" -> color
        "xyz-d50" -> color.transform(xyzD50ToD65)
        else -> return null
    }
    return xyz.toSrgb(alpha)
}

internal fun svgLabColor(lightness: Double, first: Double, second: Double, alpha: Double, oklab: Boolean, polar: Boolean): Int? {
    val a: Double
    val b: Double
    if (polar) {
        val angle = second * (PI / 180.0)
        val chroma = first.coerceAtLeast(0.0)
        a = chroma * cos(angle)
        b = chroma * sin(angle)
    } else {
        a = first
        b = second
    }
    if (oklab) {
        val l = lightness.coerceIn(0.0, 1.0)
        return ColorVector(
            cube(l + 0.3963377773761749 * a + 0.2158037573099136 * b),
            cube(l - 0.1055613458156586 * a - 0.0638541728258133 * b),
            cube(l - 0.0894841775298119 * a - 1.2914855480194092 * b),
        ).transform(lmsToXyz).toSrgb(alpha)
    }
    val l = lightness.coerceIn(0.0, 100.0)
    val f = (l + 16.0) / 116.0
    fun cie(value: Double): Double = if (value > 6.0 / 29) cube(value) else (116 * value - 16) * (27.0 / 24389)
    return ColorVector(
        cie(f + a / 500) * d50WhiteX, cie(f), cie(f - b / 200) * d50WhiteZ,
    ).transform(xyzD50ToD65).toSrgb(alpha)
}

private class ColorVector(val x: Double, val y: Double, val z: Double) {
    fun transform(matrix: DoubleArray): ColorVector = ColorVector(
        matrix[0] * x + matrix[1] * y + matrix[2] * z,
        matrix[3] * x + matrix[4] * y + matrix[5] * z,
        matrix[6] * x + matrix[7] * y + matrix[8] * z,
    )

    inline fun map(convert: (Double) -> Double): ColorVector = ColorVector(convert(x), convert(y), convert(z))

    fun toSrgb(alpha: Double): Int? = transform(xyzToLinearSrgb).map(::encodeSrgb).toArgb(alpha)

    fun toArgb(alpha: Double): Int? {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return null
        return Color.argb(cssByte(alpha), cssByte(x), cssByte(y), cssByte(z))
    }
}

// Polar spaces carry a missing hue for achromatic colors. The other endpoint supplies it.
internal class MixChannels(val a: Double, val b: Double, val c: Double)

internal fun precomputeMixChannels(color: Int, space: String): MixChannels = mixChannels(color, space)

private fun mixChannels(color: Int, space: String): MixChannels {
    val r = Color.red(color) / 255.0
    val g = Color.green(color) / 255.0
    val b = Color.blue(color) / 255.0
    if (space == "srgb") return MixChannels(r, g, b)
    if (space == "hsl" || space == "hwb") {
        val high = maxOf(r, g, b)
        val low = minOf(r, g, b)
        val delta = high - low
        val hue = when {
            delta == 0.0 -> Double.NaN
            high == r -> (g - b) / delta
            high == g -> (b - r) / delta + 2
            else -> (r - g) / delta + 4
        } * 60
        if (space == "hwb") return MixChannels(low, 1 - high, hue.mod(360.0))
        val light = (high + low) * 0.5
        val saturation = if (delta == 0.0) 0.0 else delta / (1 - abs(2 * light - 1))
        return MixChannels(saturation, light, hue.mod(360.0))
    }
    val linear = ColorVector(decodeSrgb(r), decodeSrgb(g), decodeSrgb(b))
    if (space == "srgb-linear") return MixChannels(linear.x, linear.y, linear.z)
    val xyz = linear.transform(linearSrgbToXyz)
    return when (space) {
        "xyz", "xyz-d65" -> MixChannels(xyz.x, xyz.y, xyz.z)
        "xyz-d50" -> xyz.transform(xyzD65ToD50).let { MixChannels(it.x, it.y, it.z) }
        "display-p3" -> xyz.transform(xyzToP3).map(::encodeSrgb).let { MixChannels(it.x, it.y, it.z) }
        "display-p3-linear" -> xyz.transform(xyzToP3).let { MixChannels(it.x, it.y, it.z) }
        "a98-rgb" -> xyz.transform(xyzToA98).map { transfer(it, 256.0 / 563) }.let { MixChannels(it.x, it.y, it.z) }
        "prophoto-rgb" -> xyz.transform(xyzD65ToD50).transform(xyzD50ToProPhoto)
            .map { if (abs(it) < 1.0 / 512) it * 16 else transfer(it, 1.0 / 1.8) }
            .let { MixChannels(it.x, it.y, it.z) }
        "rec2020" -> xyz.transform(xyzToRec2020).map(::encodeRec2020).let { MixChannels(it.x, it.y, it.z) }
        "lab", "lch" -> {
            val d50 = xyz.transform(xyzD65ToD50)
            fun f(t: Double): Double = if (t > 216.0 / 24389) cbrt(t) else (24389.0 / 27 * t + 16) / 116
            val fx = f(d50.x / d50WhiteX)
            val fy = f(d50.y)
            val fz = f(d50.z / d50WhiteZ)
            val l = 116 * fy - 16
            val ca = 500 * (fx - fy)
            val cb = 200 * (fy - fz)
            if (space == "lab") MixChannels(l, ca, cb)
            else MixChannels(l, hypot(ca, cb), if (r == g && g == b) Double.NaN else (atan2(cb, ca) * 180 / PI).mod(360.0))
        }
        else -> {
            val oklab = xyz.transform(xyzToLms).map(::cbrt).transform(lmsCubeRootToOklab)
            if (space == "oklab") MixChannels(oklab.x, oklab.y, oklab.z)
            else MixChannels(
                oklab.x,
                hypot(oklab.y, oklab.z),
                if (r == g && g == b) Double.NaN else (atan2(oklab.z, oklab.y) * 180 / PI).mod(360.0),
            )
        }
    }
}

private val rectangularMixSpaces = setOf(
    "srgb", "srgb-linear", "display-p3", "display-p3-linear", "a98-rgb", "prophoto-rgb", "rec2020",
    "xyz", "xyz-d50", "xyz-d65", "lab", "oklab",
)
private val polarMixSpaces = setOf("hsl", "hwb", "lch", "oklch")

internal fun svgMixColors(
    space: String, hueMethod: String?, first: Int, second: Int, firstWeight: Double, secondWeight: Double,
): Int? {
    val polar = space in polarMixSpaces
    if (!polar && (hueMethod != null || space !in rectangularMixSpaces)) return null
    val total = firstWeight + secondWeight
    if (total <= 0.0) return null
    val firstAlpha = Color.alpha(first)
    val secondAlpha = Color.alpha(second)
    if (firstWeight * firstAlpha + secondWeight * secondAlpha == 0.0) return Color.TRANSPARENT
    return svgMixPrecomputed(
        space, hueMethod, firstAlpha, secondAlpha,
        mixChannels(first, space), mixChannels(second, space),
        firstWeight, secondWeight,
    )
}

internal fun svgMixPrecomputed(
    space: String,
    hueMethod: String?,
    firstAlpha: Int,
    secondAlpha: Int,
    start: MixChannels,
    end: MixChannels,
    firstWeight: Double,
    secondWeight: Double,
): Int? {
    val polar = space in polarMixSpaces
    if (!polar && (hueMethod != null || space !in rectangularMixSpaces)) return null
    val total = firstWeight + secondWeight
    if (total <= 0.0) return null
    val left = firstWeight * firstAlpha
    val right = secondWeight * secondAlpha
    if (left + right == 0.0) return Color.TRANSPARENT
    val alpha = (left + right) / (255.0 * maxOf(1.0, total))
    fun mix(a: Double, b: Double) = (a * left + b * right) / (left + right)
    val a = mix(start.a, end.a)
    val b = mix(start.b, end.b)
    val c = if (!polar) mix(start.c, end.c) else {
        val from = if (start.c.isNaN()) end.c.takeUnless(Double::isNaN) ?: 0.0 else start.c
        val delta = if (end.c.isNaN()) 0.0 else end.c - from
        val arc = when (hueMethod) {
            "increasing" -> delta.mod(360.0)
            "decreasing" -> -(-delta).mod(360.0)
            "longer" -> if (delta in -180.0..0.0 && delta > -180) delta + 360 else if (delta > 0 && delta < 180) delta - 360 else delta
            else -> if (delta > 180) delta - 360 else if (delta < -180) delta + 360 else delta
        }
        (from + arc * secondWeight / total).mod(360.0)
    }
    return when (space) {
        "oklab", "oklch" -> svgLabColor(a, b, c, alpha, oklab = true, polar = polar)
        "lab", "lch" -> svgLabColor(a, b, c, alpha, oklab = false, polar = polar)
        "hsl" -> {
            val chroma = (1.0 - abs(2 * b - 1)) * a
            cssHueColor(c, chroma, b - chroma / 2, alpha)
        }
        "hwb" -> {
            val sum = a + b
            if (sum >= 1.0) {
                val gray = cssByte(a / sum)
                Color.argb(cssByte(alpha), gray, gray, gray)
            } else cssHueColor(c, 1.0 - sum, a, alpha)
        }
        else -> svgPredefinedColor(space, a, b, c, alpha)
    }
}

internal fun cssByte(value: Double): Int = (value.coerceIn(0.0, 1.0) * 255).roundToInt()
private fun cube(value: Double): Double = value * value * value
private fun transfer(value: Double, power: Double): Double = if (value < 0) -(-value).pow(power) else value.pow(power)
private const val REC2020_ALPHA = 1.09929682680944
private const val REC2020_BETA = 0.018053968510807

private fun decodeRec2020(value: Double): Double {
    val magnitude = abs(value)
    val linear = if (magnitude < REC2020_BETA * 4.5) magnitude / 4.5
    else ((magnitude + REC2020_ALPHA - 1.0) / REC2020_ALPHA).pow(1.0 / 0.45)
    return if (value < 0) -linear else linear
}

private fun encodeRec2020(value: Double): Double {
    val magnitude = abs(value)
    val encoded = if (magnitude < REC2020_BETA) magnitude * 4.5
    else REC2020_ALPHA * magnitude.pow(0.45) - (REC2020_ALPHA - 1.0)
    return if (value < 0) -encoded else encoded
}

private fun decodeSrgb(value: Double): Double =
    if (abs(value) <= 0.04045) value / 12.92 else transfer((value + if (value < 0) -0.055 else 0.055) / 1.055, 2.4)
private fun encodeSrgb(value: Double): Double =
    if (abs(value) <= 0.0031308) value * 12.92 else 1.055 * transfer(value, 1.0 / 2.4) - if (value < 0) -0.055 else 0.055
