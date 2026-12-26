package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SvgCssAndColorSpecTest {
    @Test
    fun lightDarkAndModernSystemColorsRespondToDarkMode() = svgRasterTest {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="32" height="16">
                <rect width="16" height="16" fill="light-dark(red, lime)"/>
                <rect x="16" width="16" height="16" fill="Canvas"/>
            </svg>
        """.trimIndent().encodeToByteArray()
        fun render(dark: Boolean) = assertNotNull(renderSvgImage(
            svg,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 32; darkMode = dark },
        )).bitmap.toPixelMap()
        val light = render(false)
        val dark = render(true)
        assertEquals(0xffff0000.toInt(), light[4, 8].toArgb(), "light-dark selects light color")
        assertEquals(0xffffffff.toInt(), light[24, 8].toArgb(), "Canvas light is white")
        assertEquals(0xff00ff00.toInt(), dark[4, 8].toArgb(), "light-dark selects dark color")
        assertTrue(dark[24, 8].red < 0.2f, "Canvas dark is dark")
    }

    @Test
    fun colorMixSupportsExtendedColorSpacesAndCalcPercentages() = svgRasterTest {
        val pixels = render("""
            <rect width="8" height="16" fill="color-mix(in lab, red calc(25% + 25%), blue)"/>
            <rect x="8" width="8" height="16" fill="color-mix(in display-p3, red 50%, lime)"/>
            <rect x="16" width="8" height="16" fill="color-mix(in xyz-d65, white 50%, black)"/>
            <rect x="24" width="8" height="16" fill="rgb(calc(100 + 155) 0 calc(20 - 20))"/>
        """, width = 32, height = 16)
        assertTrue(pixels[4, 8].red > 0.4f && pixels[4, 8].blue > 0.4f, "lab mix should be purplish")
        assertTrue(pixels[12, 8].red > 0.4f && pixels[12, 8].green > 0.4f, "display-p3 mix should be yellowish")
        assertTrue(pixels[20, 8].red in 0.65f..0.8f, "linear xyz-d65 50% white/black encodes to ~0.73 sRGB")
        assertEquals(0xffff0000.toInt(), pixels[28, 8].toArgb(), "rgb() with calc() channels")
    }

    @Test
    fun cssValues4MathFunctionsAndUnitsEvaluateCorrectly() = svgRasterTest {
        val pixels = render("""
            <rect x="0" y="0" width="calc(abs(-4px) + round(up, 2.1px, 2px))" height="16" fill="red"/>
            <rect x="10" y="0" width="calc(hypot(3px, 4px) + mod(13px, 5px))" height="16" fill="lime"/>
            <rect x="20" y="0" width="calc(10px * sin(90deg))" height="16" fill="blue"/>
            <rect x="30" y="0" width="calc(2px * pow(2, 2))" height="16" fill="yellow"/>
        """, width = 40, height = 16)
        // red: abs(-4) + round(up, 2.1, 2) = 4 + 4 = 8 -> [0, 8)
        assertEquals(0xffff0000.toInt(), pixels[7, 8].toArgb())
        assertEquals(0, pixels[9, 8].toArgb())
        // lime: hypot(3, 4) + mod(13, 5) = 5 + 3 = 8 -> [10, 18)
        assertEquals(0xff00ff00.toInt(), pixels[17, 8].toArgb())
        assertEquals(0, pixels[19, 8].toArgb())
        // blue: 10 * sin(90deg) = 10 -> [20, 30)
        assertEquals(0xff0000ff.toInt(), pixels[29, 8].toArgb())
        // yellow: 2 * pow(2, 2) = 8 -> [30, 38)
        assertEquals(0xffffff00.toInt(), pixels[37, 8].toArgb())
        assertEquals(0, pixels[39, 8].toArgb())
    }

    @Test
    fun cssNestingEmptyMediaStaticFeaturesAndNewSelectorsWork() = svgRasterTest {
        val pixels = render("""
            <style><![CDATA[
                @media { .m { fill: red; } }
                @media (scripting: none) and (hover: none) and (color-gamut: srgb) {
                    g.nest {
                        & > rect.child { fill: lime; }
                        .deep { fill: blue; }
                        @media (prefers-reduced-motion: no-preference) {
                            & > rect.media-nested { fill: yellow; }
                        }
                    }
                }
                #byXmlId { fill: cyan; }
                a:any-link > rect { fill: magenta; }
                rect:dir(rtl) { fill: orange; }
            ]]></style>
            <rect class="m" x="0" width="6" height="16"/>
            <g class="nest">
                <rect class="child" x="6" width="6" height="16"/>
                <g><rect class="deep" x="12" width="6" height="16"/></g>
                <rect class="media-nested" x="18" width="6" height="16"/>
            </g>
            <rect xml:id="byXmlId" x="24" width="6" height="16"/>
            <a href="#byXmlId"><rect x="30" width="6" height="16"/></a>
            <g dir="rtl"><rect x="36" width="6" height="16"/></g>
        """, width = 44, height = 16)
        assertEquals(0xffff0000.toInt(), pixels[3, 8].toArgb(), "empty @media matches")
        assertEquals(0xff00ff00.toInt(), pixels[9, 8].toArgb(), "& > rect nested")
        assertEquals(0xff0000ff.toInt(), pixels[15, 8].toArgb(), "implicit descendant nested")
        assertEquals(0xffffff00.toInt(), pixels[21, 8].toArgb(), "nested @media inside style rule")
        assertEquals(0xff00ffff.toInt(), pixels[27, 8].toArgb(), "xml:id matches #id selector")
        assertEquals(0xffff00ff.toInt(), pixels[33, 8].toArgb(), "a:any-link matches")
        assertEquals(0xffffa500.toInt(), pixels[39, 8].toArgb(), ":dir(rtl) matches")
    }

    @Test
    fun viewportUnitsOnFontAndValidationRejectionAndRevertUaWork() = svgRasterTest {
        val pixels = render("""
            <style>
                .s {
                    stroke-width: 6px;
                    stroke-width: -5px;
                    stroke-width: bogus;
                    display: inline;
                    display: bogus;
                    fill: lime;
                    fill: url(#bad notacolor);
                }
                .inheritCalc {
                    font-size: 25vw;
                    stroke-width: calc(0.5em + 2px);
                }
                .inner { font-size: 2px; }
                .lang-box:lang(/*comment*/en) { fill: blue; }
            </style>
            <rect class="s" x="4" y="4" width="8" height="8" stroke="red"/>
            <g class="inheritCalc">
                <line class="inner" x1="20" y1="8" x2="36" y2="8" stroke="blue"/>
            </g>
            <rect class="lang-box" xml:lang="en-US" x="38" y="4" width="8" height="8"/>
        """, width = 48, height = 16)
        // .s kept valid fill: lime and stroke-width: 6px (invalid declarations discarded)
        assertEquals(0xff00ff00.toInt(), pixels[8, 8].toArgb(), "invalid fill url fallback rejected")
        assertEquals(0xffff0000.toInt(), pixels[2, 8].toArgb(), "invalid stroke-width rejected")
        // inheritCalc: font-size = 25vw of 48 = 12px; stroke-width = calc(0.5em + 2px) = 8px resolved on parent (not 2px child!)
        assertEquals(0xff0000ff.toInt(), pixels[28, 5].toArgb(), "inherited calc(em) resolved on parent font-size")
        assertEquals(0xff0000ff.toInt(), pixels[42, 8].toArgb(), ":lang(/*comment*/en) matched")
    }

    @Test
    fun revertRestoresXhtmlUaDisplayBlockAndRequiredExtensionsWorksOnGroup() = svgRasterTest {
        val pixels = render("""
            <switch>
                <g requiredExtensions="http://www.w3.org/1999/xhtml">
                    <foreignObject width="32" height="16">
                        <div xmlns="http://www.w3.org/1999/xhtml" style="display: none; display: revert; width: 16px; height: 16px; background: lime;"></div>
                    </foreignObject>
                </g>
                <rect width="32" height="16" fill="red"/>
            </switch>
        """, width = 32, height = 16)
        assertEquals(0xff00ff00.toInt(), pixels[8, 8].toArgb(), "display: revert restores block and requiredExtensions passes on <g>")
    }

    @Test
    fun a98RgbRoundTripAndNestedMathAndSelectorLimitsStaySafe() = svgRasterTest {
        val nestedSin = "sin(".repeat(30) + "1" + ")".repeat(30)
        val nestedAmp = "a{" + "& & & &{".repeat(16) + "fill:red;" + "}".repeat(17)
        val pixels = render("""
            <style><![CDATA[$nestedAmp]]></style>
            <rect width="16" height="16" fill="color-mix(in a98-rgb, #3366cc 50%, #3366cc 50%)"/>
            <rect x="16" width="calc($nestedSin * 16px)" height="16" fill="lime"/>
        """, width = 32, height = 16)
        // Exact inverse xyzToA98 matrix preserves identity mix within ±1/255 per channel.
        val p = pixels[8, 8].toArgb()
        assertTrue(kotlin.math.abs(((p ushr 16) and 0xff) - 0x33) <= 1, "a98-rgb red round-trip: ${p.toString(16)}")
        assertTrue(kotlin.math.abs(((p ushr 8) and 0xff) - 0x66) <= 1, "a98-rgb green round-trip: ${p.toString(16)}")
        assertTrue(kotlin.math.abs((p and 0xff) - 0xcc) <= 1, "a98-rgb blue round-trip: ${p.toString(16)}")
        // Depth-30 nested sin() is rejected cleanly without exponential hang or stack overflow.
        assertEquals(0, pixels[24, 8].toArgb(), "overly nested sin() rejected cleanly")
    }

    private fun render(body: String, width: Int, height: Int): PixelMap = requireNotNull(renderSvgImage(
        "<svg xmlns='http://www.w3.org/2000/svg' width='$width' height='$height'>$body</svg>".encodeToByteArray(),
        SvgParseOptions { maxBytes = 8192 },
        SvgRenderOptions { maxLayoutSide = width; maxRasterSide = maxOf(width, height) },
    )).bitmap.toPixelMap()
}
