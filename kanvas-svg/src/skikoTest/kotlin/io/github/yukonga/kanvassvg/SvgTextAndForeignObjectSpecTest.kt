package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SvgTextAndForeignObjectSpecTest {
    @Test
    fun inlineSizeHonorsExplicitTextAlignCenterAndEnd() = svgRasterTest {
        val pixels = render("""
            <defs>
                <font horiz-adv-x="500"><font-face font-family="Mono" units-per-em="1000"/>
                    <glyph unicode="A" d="M0 0 H500 V800 H0 Z"/>
                </font>
            </defs>
            <text x="0" y="10" font-family="Mono" font-size="10" fill="red"
                  style="inline-size: 40px; text-align: end">A</text>
            <text x="0" y="22" font-family="Mono" font-size="10" fill="lime"
                  style="inline-size: 40px; text-align: center">A</text>
        """, width = 44, height = 28)
        // "A" advance is 5px inside a 40px wrapping box starting at x=0:
        // end -> [35, 40), center -> [17.5, 22.5)
        assertEquals(0, pixels[4, 6].toArgb(), "end-aligned line leaves start empty")
        assertEquals(0xffff0000.toInt(), pixels[37, 6].toArgb(), "end-aligned line renders at right edge")
        assertEquals(0, pixels[4, 18].toArgb(), "center-aligned line leaves start empty")
        assertEquals(0xff00ff00.toInt(), pixels[20, 18].toArgb(), "center-aligned line renders at middle")
    }

    @Test
    fun textTransformTabSizeAndDecorationThicknessAndOffsetApply() = svgRasterTest {
        val pixels = render("""
            <defs>
                <font horiz-adv-x="500"><font-face font-family="BoxFont" units-per-em="1000"/>
                    <glyph unicode="a" d="M0 0 H500 V300 H0 Z"/>
                    <glyph unicode="A" d="M0 0 H500 V800 H0 Z"/>
                    <glyph unicode=" " horiz-adv-x="250"/>
                </font>
            </defs>
            <text x="2" y="12" font-family="BoxFont" font-size="10" fill="red"
                  style="text-transform: uppercase">a</text>
            <text x="2" y="26" font-family="BoxFont" font-size="10" fill="blue"
                  style="white-space: pre; tab-size: 4">&#9;A</text>
            <text x="2" y="34" font-family="BoxFont" font-size="10" fill="lime"
                  style="text-decoration: underline; text-decoration-thickness: 4px; text-underline-offset: 2px">A</text>
        """, width = 40, height = 44)
        // Uppercase 'A' reaches y = 12 - 8 = 4, whereas lowercase 'a' only reaches y = 12 - 3 = 9.
        assertEquals(0xffff0000.toInt(), pixels[4, 6].toArgb(), "text-transform: uppercase draws tall A")
        // tab-size: 4 -> 4 spaces * 2.5px = 10px, so A starts at x = 12..17
        assertEquals(0, pixels[6, 22].toArgb(), "tab expands past single space")
        assertEquals(0xff0000ff.toInt(), pixels[14, 22].toArgb(), "glyph after 4-space tab")
        // Thick 4px underline shifted down by 2px covers multiple rows below y=34
        val underlineRows = (35..43).count { y -> pixels[4, y].toArgb() == 0xff00ff00.toInt() }
        assertTrue(underlineRows >= 3, "expected 4px thick underline, got $underlineRows rows")
    }

    @Test
    fun cssText3TabStopsDefaultTo8AndAlignColumnsAndLengths() = svgRasterTest {
        val pixels = render("""
            <defs>
                <font horiz-adv-x="500"><font-face font-family="TabFont" units-per-em="1000"/>
                    <glyph unicode="A" d="M0 0 H500 V800 H0 Z"/>
                    <glyph unicode=" " horiz-adv-x="250"/>
                </font>
            </defs>
            <text x="0" y="10" font-family="TabFont" font-size="10" fill="red" style="white-space: pre">&#9;A</text>
            <text x="0" y="20" font-family="TabFont" font-size="10" fill="lime" style="white-space: pre; tab-size: 20px">A&#9;A</text>
            <text x="0" y="30" font-family="TabFont" font-size="10" fill="blue" style="white-space: pre; tab-size: 20px">AA&#9;A</text>
            <text x="0" y="40" font-family="TabFont" font-size="10" fill="red" style="white-space: pre; tab-size: 0">&#9;A</text>
        """, width = 40, height = 44)
        // Default tab-size: 8 -> 8 * 2.5px = 20px -> 'A' in [20, 25)
        assertEquals(0, pixels[10, 6].toArgb(), "default tab-size: 8 skips past 1 space")
        assertEquals(0xffff0000.toInt(), pixels[22, 6].toArgb(), "default tab-size: 8 lands at x=20")
        // Both 'A\tA' (pos=5) and 'AA\tA' (pos=10) with tab-size: 20px align second 'A' to x=[20, 25)
        assertEquals(0, pixels[15, 16].toArgb(), "gap before 20px tab stop on line 2")
        assertEquals(0xff00ff00.toInt(), pixels[22, 16].toArgb(), "A\\tA aligns second A to x=20")
        assertEquals(0, pixels[15, 26].toArgb(), "gap before 20px tab stop on line 3")
        assertEquals(0xff0000ff.toInt(), pixels[22, 26].toArgb(), "AA\\tA aligns second A to x=20")
        // tab-size: 0 -> zero advance -> 'A' in [0, 5)
        assertEquals(0xffff0000.toInt(), pixels[2, 36].toArgb(), "tab-size: 0 leaves A at x=0")
    }

    @Test
    fun tabsWrapDynamicallyInheritComputedFontRelativeSizeAndSurviveTinyTabWidth() = svgRasterTest {
        val pixels = render("""
            <defs>
                <font horiz-adv-x="500"><font-face font-family="WrapTab" units-per-em="1000"/>
                    <glyph unicode="A" d="M0 0 H500 V800 H0 Z"/>
                    <glyph unicode=" " horiz-adv-x="250"/>
                </font>
            </defs>
            <g font-size="20" style="tab-size: 1em">
                <text x="0" y="10" font-family="WrapTab" font-size="10" fill="red" style="white-space: pre">&#9;A</text>
            </g>
            <text x="0" y="20" font-family="WrapTab" font-size="10" fill="lime"
                  style="inline-size: 25px; line-height: 10px; white-space: pre-wrap; tab-size: 20px">AAAA AAA&#9;A</text>
            <text x="0" y="50" font-family="WrapTab" font-size="10" fill="blue"
                  style="white-space: pre; tab-size: 1e-38px">&#9;A</text>
        """, width = 40, height = 56)
        // Inherited tab-size: 1em computed on parent font-size=20 -> 20px, NOT child 10px
        assertEquals(0, pixels[12, 6].toArgb(), "inherited tab-size: 1em is 20px, not 10px")
        assertEquals(0xffff0000.toInt(), pixels[22, 6].toArgb(), "inherited tab-size: 1em lands at x=20")
        // Line 1: "AAAA" (20px), Line 2: "AAA" (15px) + \t (to 20px, +5px) + "A" (5px) = 25px -> fits on line 2 (y=22..30), NO premature wrap to line 3 (y=32..40)!
        assertEquals(0xff00ff00.toInt(), pixels[22, 26].toArgb(), "tab recomputed on wrapped line 2 fits 'A' at x=[20..25)")
        assertEquals(0, pixels[2, 36].toArgb(), "no premature wrap onto line 3")
        // Tiny tab-size: 1e-38px does not overflow Float to Infinity
        assertEquals(0xff0000ff.toInt(), pixels[2, 46].toArgb(), "tiny tab-size renders safely")
    }

    @Test
    fun nestedTextPathIsIgnoredPerSvg2() = svgRasterTest {
        val pixels = render("""
            <defs>
                <path id="p1" d="M0 10 H40"/>
                <path id="p2" d="M0 24 H40"/>
                <font horiz-adv-x="500"><font-face font-family="Mono" units-per-em="1000"/>
                    <glyph unicode="X" d="M0 0 H500 V800 H0 Z"/>
                </font>
            </defs>
            <text font-family="Mono" font-size="10" fill="red">
                <textPath href="#p1">X<textPath href="#p2">X</textPath></textPath>
            </text>
        """, width = 40, height = 30)
        assertEquals(0xffff0000.toInt(), pixels[2, 6].toArgb(), "outer textPath renders")
        assertEquals(0, pixels[2, 20].toArgb(), "nested textPath must not render")
    }

    @Test
    fun foreignObjectFlexShorthandBorderRadiusBoxShadowAndOutlineRender() = svgRasterTest {
        val pixels = render("""
            <foreignObject width="64" height="48">
                <div xmlns="http://www.w3.org/1999/xhtml" style="display: flex; width: 64px; height: 16px;">
                    <div style="flex: 1; background: red; height: 16px;"></div>
                    <div style="flex: 0 0 16px; background: lime; height: 16px;"></div>
                </div>
                <div xmlns="http://www.w3.org/1999/xhtml"
                     style="margin: 8px 0 0 8px; width: 20px; height: 16px; background: blue;
                            border-radius: 6px; box-shadow: 12px 0 0 0 #ff0000; outline: 2px solid #00ff00; outline-offset: 4px;"></div>
            </foreignObject>
        """, width = 64, height = 48)
        // Flex: second item is 16px wide [48..64), first item flex:1 takes [0..48)
        assertEquals(0xffff0000.toInt(), pixels[24, 8].toArgb(), "flex: 1 fills 48px")
        assertEquals(0xff00ff00.toInt(), pixels[56, 8].toArgb(), "flex: 0 0 16px occupies right 16px")
        // Second box sits at [8..28, 24..40] with 6px border-radius and 4px outline offset (clear gap at r in 6..10):
        // Center (18, 32) is blue; (8, 24) has pixel center (8.5, 24.5) at r=7.78 well inside the transparent gap.
        assertEquals(0xff0000ff.toInt(), pixels[18, 32].toArgb(), "rounded box interior is blue")
        assertEquals(0, pixels[8, 24].toArgb(), "rounded corner gap is transparent")
        // Outer outline sits 4..6px outside box: top edge at y=19, x=18 is lime
        assertEquals(0xff00ff00.toInt(), pixels[18, 19].toArgb(), "outline renders outside border-box")
        // Unblurred red box-shadow shifted +12px right: covers x=34, y=32
        assertEquals(0xffff0000.toInt(), pixels[34, 32].toArgb(), "box-shadow renders shifted right")
    }

    @Test
    fun foreignObjectRelativeZIndexAbsoluteVerticalCenterAndTransformContainingBlockWork() = svgRasterTest {
        val pixels = render("""
            <foreignObject width="68" height="32">
                <div xmlns="http://www.w3.org/1999/xhtml" style="position: relative; width: 20px; height: 20px;">
                    <div style="position: relative; z-index: 2; width: 10px; height: 10px; background: lime;"></div>
                    <div style="position: absolute; top: 0; left: 0; z-index: 1; width: 10px; height: 10px; background: red;"></div>
                </div>
                <div xmlns="http://www.w3.org/1999/xhtml" style="margin-left: 24px; margin-top: -20px; width: 20px; height: 20px; transform: translateX(0px);">
                    <div style="position: absolute; top: 0; bottom: 0; left: 0; right: 0; margin: auto; width: 8px; height: 8px; background: blue;"></div>
                </div>
                <div xmlns="http://www.w3.org/1999/xhtml" style="margin-left: 48px; margin-top: -20px; width: 16px; height: 16px; transform: rotate(90deg); background: lime;"></div>
            </foreignObject>
        """, width = 68, height = 32)
        // Relative z-index:2 (lime) paints over absolute z-index:1 (red) at (5, 5)
        assertEquals(0xff00ff00.toInt(), pixels[5, 5].toArgb(), "relative z-index:2 paints in front of z-index:1")
        // Static box with transform establishes containing block for absolute child centered in [24..44, 0..20] -> [30..38, 6..14]
        assertEquals(0xff0000ff.toInt(), pixels[34, 10].toArgb(), "margin: auto centers inside static transformed box")
        assertEquals(0, pixels[26, 2].toArgb(), "outside centered box is transparent")
        // Default transform-box: border-box rotates 16x16 square in place around its own center (56, 8)
        assertEquals(0xff00ff00.toInt(), pixels[56, 8].toArgb(), "XHTML transform-box defaults to border-box")
    }

    private fun render(body: String, width: Int, height: Int): PixelMap = requireNotNull(renderSvgImage(
        "<svg xmlns='http://www.w3.org/2000/svg' width='$width' height='$height'>$body</svg>".encodeToByteArray(),
        SvgParseOptions { maxBytes = 8192 },
        SvgRenderOptions { maxLayoutSide = maxOf(width, height); maxRasterSide = maxOf(width, height) },
    )).bitmap.toPixelMap()
}
