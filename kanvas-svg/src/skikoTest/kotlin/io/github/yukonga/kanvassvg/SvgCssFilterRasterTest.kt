package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SvgCssFilterRasterTest {
    private fun pixels(body: String): PixelMap = assertNotNull(renderSvgImage(
        "<svg xmlns='http://www.w3.org/2000/svg' width='64' height='32'>$body</svg>".encodeToByteArray(),
        SvgParseOptions { maxBytes = 8192 },
        SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = 64 },
    )).bitmap.toPixelMap()

    @Test
    fun colorFunctionsUseSrgbAndTheirSpecifiedOmittedArguments() = svgRasterTest {
        val image = pixels("""
            <g fill="red" color-interpolation-filters="linearRGB">
                <rect width="8" height="8" filter="blur() brightness() contrast() opacity() saturate() hue-rotate()"/>
                <rect x="8" width="8" height="8" filter="brightness(50%)"/>
                <rect x="16" width="8" height="8" filter="contrast(.5)"/>
                <rect x="24" width="8" height="8" filter="grayscale()"/>
                <rect x="32" width="8" height="8" filter="saturate(0)"/>
                <rect x="40" width="8" height="8" filter="sepia()"/>
                <rect x="48" width="8" height="8" filter="invert()"/>
                <rect x="56" width="8" height="8" filter="opacity(25%)"/>
            </g>
        """)
        val expected = listOf(0xffff0000, 0xff800000, 0xffbf4040, 0xff363636, 0xff363636, 0xff645945, 0xff00ffff, 0x40ff0000)
        expected.forEachIndexed { index, color -> assertEquals(color.toInt(), image[index * 8 + 4, 4].toArgb()) }
    }

    @Test
    fun angleUnitsAmountsAndClampingRespectFunctionOrder() = svgRasterTest {
        val image = pixels("""
            <g fill="red">
                <rect width="8" height="8" filter="hue-rotate(-.5turn)"/>
                <rect x="8" width="8" height="8" filter="HUE-ROTATE(180DEG)"/>
                <rect x="16" width="8" height="8" filter="hue-rotate(600grad)"/>
                <rect x="24" width="8" height="8" filter="hue-rotate(3.14159rad)"/>
                <rect x="32" width="8" height="8" filter="brightness(200%)brightness(.5)"/>
                <rect x="40" width="8" height="8" filter="brightness(.5) brightness(2)"/>
                <rect x="48" width="8" height="8" style="--amount:150%; filter:opacity(2) invert(var(--amount))"/>
                <rect x="56" width="8" height="8" filter="contrast(0) contrast(200%)"/>
            </g>
        """)
        for (x in listOf(4, 12, 20, 28)) assertEquals(0xff006d6d.toInt(), image[x, 4].toArgb())
        assertEquals(0xff800000.toInt(), image[36, 4].toArgb())
        assertEquals(0xffff0000.toInt(), image[44, 4].toArgb())
        assertEquals(0xff00ffff.toInt(), image[52, 4].toArgb())
        assertEquals(0xff808080.toInt(), image[60, 4].toArgb())
    }

    @Test
    fun calculatedValuesKeepAnglesAndLengthsDistinct() = svgRasterTest {
        val image = pixels("""
            <g fill="red">
                <rect width="8" height="8" filter="hue-rotate(calc(1turn / 2))"/>
                <rect x="8" width="8" height="8" filter="brightness(calc(75% - 25%))"/>
                <rect x="16" width="8" height="8" filter="drop-shadow(calc(50vw - 8px) 0 lime)"/>
                <rect x="24" width="8" height="8" style="filter:invert();filter:grayscale(calc(1px))"/>
            </g>
        """)
        assertEquals(0xff006d6d.toInt(), image[4, 4].toArgb())
        assertEquals(0xff800000.toInt(), image[12, 4].toArgb())
        assertEquals(0xff00ff00.toInt(), image[44, 4].toArgb())
        assertEquals(0xff00ffff.toInt(), image[28, 4].toArgb())
    }

    @Test
    fun invalidListsLeaveEarlierDeclarationsInTheCascade() = svgRasterTest {
        val invalid = listOf(
            "blur(2)", "blur(-1px)", "blur(10%)", "blur(1px 2px)", "hue-rotate(20)", "hue-rotate(30%)",
            "grayscale(-1%)", "opacity(1px)", "brightness(2 1)", "brightness(1.)", "unknown()", "sepia(),invert()",
            "drop-shadow(1px)", "drop-shadow(1px red 0)", "drop-shadow(0 1px -1px)", "drop-shadow(0 1px 2px 3px)",
            "drop-shadow(0 1px inset)", "drop-shadow(red 0 1px black)", "url(#a) none", "none blur()",
        )
        val image = pixels(invalid.mapIndexed { i, value ->
            """<rect y="$i" width="8" height="1" fill="red" style="filter:invert();filter:brightness(0) $value"/>"""
        }.joinToString(""))
        invalid.forEachIndexed { i, value -> assertEquals(0xff00ffff.toInt(), image[4, i].toArgb(), value) }
    }

    @Test
    fun shadowsIncludeEarlierShadowsAndStrokeInGroupBounds() = svgRasterTest {
        val image = pixels("""
            <g opacity=".5">
                <line x1="2" y1="6" x2="8" y2="6" stroke="red" stroke-width="4" stroke-linejoin="round"
                      color="lime" font-size="12" filter="drop-shadow(1em 0) drop-shadow(rgb(0 0 255) 0 9pt)"/>
            </g>
        """)
        for ((x, y, color) in listOf(Triple(5, 5, 0xff0000), Triple(17, 5, 0x00ff00),
            Triple(5, 19, 0x0000ff), Triple(17, 19, 0x0000ff))) {
            val pixel = image[x, y].toArgb()
            assertTrue(pixel ushr 24 in 127..128)
            assertEquals(color, pixel and 0xffffff)
        }
        assertEquals(0, image[11, 5].toArgb())
    }

    @Test
    fun blurAndShiftedBlurExtendBeyondTheOriginalPaint() = svgRasterTest {
        val image = pixels("""
            <rect x="8" y="8" width="8" height="8" fill="red" filter="blur(2px)"/>
            <rect x="32" y="8" width="8" height="8" fill="blue" filter="drop-shadow(16px 0 2px red)"/>
        """)
        val outside = image[6, 11].toArgb()
        assertTrue(outside ushr 24 in 10..100)
        assertEquals(0xff0000, outside and 0xffffff)
        assertEquals(outside, image[46, 11].toArgb())
        assertEquals(0xff0000ff.toInt(), image[35, 11].toArgb())
        assertEquals(0, image[1, 11].toArgb())
    }

    @Test
    fun mixedReferencesReceivePriorResultsAndKeepTheirOwnRegions() = svgRasterTest {
        val image = pixels("""
            <defs>
                <filter id="move" filterUnits="userSpaceOnUse" x="0" y="0" width="16" height="12">
                    <feOffset in="SourceGraphic" dx="8"/>
                </filter>
                <filter id="crop" filterUnits="userSpaceOnUse" x="8" y="0" width="12" height="12">
                    <feOffset in="SourceGraphic" dx="0"/>
                </filter>
            </defs>
            <rect width="8" height="8" fill="red"
                  filter="brightness(0) url( '#move' ) invert() drop-shadow(8px 0 blue) url(#crop)"/>
            <rect y="16" width="8" height="8" fill="red" filter="invert() url(#absent) brightness(0)"/>
        """)
        assertEquals(0, image[4, 4].toArgb())
        assertEquals(0xffffffff.toInt(), image[12, 4].toArgb())
        assertEquals(0xff0000ff.toInt(), image[18, 4].toArgb())
        assertEquals(0, image[21, 4].toArgb())
        assertEquals(0xffff0000.toInt(), image[4, 20].toArgb())
    }

    @Test
    fun transparentInputsStayClearAndShadowAlphaMultipliesSourceAlpha() = svgRasterTest {
        val image = pixels("""
            <rect width="8" height="8" fill="red" filter="opacity(0) invert() contrast(.5) drop-shadow(12px 0 lime)"/>
            <rect y="16" width="8" height="8" fill="red" fill-opacity=".5"
                  filter="drop-shadow(12px 0 rgb(0 255 0 / 50%))"/>
        """)
        assertEquals(0, image[4, 4].toArgb())
        assertEquals(0, image[16, 4].toArgb())
        val shadow = image[16, 20].toArgb()
        assertTrue(shadow ushr 24 in 63..65)
        assertEquals(0x00ff00, shadow and 0xffffff)
    }
}
