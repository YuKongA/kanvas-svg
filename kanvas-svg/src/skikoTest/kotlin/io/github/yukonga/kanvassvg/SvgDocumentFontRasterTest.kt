package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SvgDocumentFontRasterTest {
    @Test
    fun sizeRestrictedFacesMatchComputedAbsoluteFontSize() = svgRasterTest {
        val bytes = """
            <svg width="32" height="20">
                <defs>
                    <font horiz-adv-x="10"><font-face font-family="SizeFace" units-per-em="10" font-size="6pt, 12px"/>
                        <glyph unicode="X" d="M0 0H10V10H0Z"/>
                    </font>
                    <font horiz-adv-x="10"><font-face font-family="SizeFace" units-per-em="10" font-size="16px"/>
                        <glyph unicode="X" d="M0 0H10V2H0Z"/>
                    </font>
                </defs>
                <text y="17" font-family="SizeFace" font-size="8" fill="red">X</text>
                <text x="12" y="17" font-family="SizeFace" font-size="16" fill="blue">X</text>
            </svg>
        """.trimIndent().encodeToByteArray()
        val pixels = assertNotNull(renderSvgImage(
            bytes,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 32 },
        )).bitmap.toPixelMap()
        assertEquals(Color.Red, pixels[4, 10])
        assertEquals(Color.Transparent, pixels[16, 10])
        assertEquals(Color.Blue, pixels[16, 15])
    }

    @Test
    fun kernsDocumentGlyphsAndFallsBackByCharacter() = svgRasterTest {
        val source = """
            <svg xmlns="http://www.w3.org/2000/svg" width="64" height="24">
                <defs>
                    <font horiz-adv-x="10">
                        <font-face font-family="Fixture" units-per-em="10"/>
                        <glyph unicode="fi" horiz-adv-x="5" d="M0 0H4V4H0Z"/>
                        <glyph unicode="f" d="M0 0H4V8H0Z"/>
                        <glyph unicode="A" glyph-name="capitalA" d="M0 0H4V4H0Z"/>
                        <glyph unicode="V" d="M0 0H4V4H0Z"/>
                        <glyph unicode=" " horiz-adv-x="3"/>
                        <missing-glyph d="M0 0H4V2H0Z"/>
                        <hkern g1="capitalA" u2="U+005?" k="2"/>
                    </font>
                    <font horiz-adv-x="10">
                        <font-face font-family="Backup" units-per-em="10"/>
                        <glyph unicode="F" d="M0 0H4V6H0Z"/>
                    </font>
                </defs>
                <text x="4" y="12" font-size="10" font-family="Fixture, Backup" fill="red">A<tspan>V</tspan> F?fi</text>
                <text x="4" y="22" font-size="10" font-family="Fixture" kerning="0">AV</text>
            </svg>
        """.trimIndent().encodeToByteArray()
        val pixels = assertNotNull(renderSvgImage(
            source,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = 64 },
        )).bitmap.toPixelMap()
        assertEquals(Color.Red, pixels[5, 10])
        assertEquals(Color.Red, pixels[13, 10])
        assertEquals(Color.Transparent, pixels[16, 10])
        assertEquals(Color.Red, pixels[26, 7])
        assertEquals(Color.Red, pixels[36, 11])
        assertEquals(Color.Transparent, pixels[36, 9])
        assertEquals(Color.Red, pixels[46, 10])
        assertEquals(Color.Transparent, pixels[46, 6])
        assertEquals(Color.Black, pixels[15, 20])
        assertEquals(Color.Transparent, pixels[13, 20])
    }

    @Test
    fun unicodeRangeCoversEveryCharacterInDocumentFontLigatures() = svgRasterTest {
        val source = """
            <svg xmlns="http://www.w3.org/2000/svg" width="24" height="28">
                <defs>
                    <font horiz-adv-x="8">
                        <font-face font-family="Fixture" units-per-em="10" unicode-range="U+41, U+1F600"/>
                        <glyph unicode="A&#x1F98A;" d="M0 0H8V8H0Z"/>
                        <glyph unicode="A&#x1F600;" d="M0 0H8V8H0Z"/>
                        <glyph unicode="A" d="M0 0H4V4H0Z"/>
                    </font>
                    <font horiz-adv-x="8">
                        <font-face font-family="Backup" units-per-em="10"/>
                        <glyph unicode="&#x1F98A;" d="M0 0H4V6H0Z"/>
                    </font>
                </defs>
                <text x="3" y="12" font-size="10" font-family="Fixture, Backup" fill="red">A&#x1F98A;</text>
                <text x="3" y="24" font-size="10" font-family="Fixture, Backup" fill="blue">A&#x1F600;</text>
            </svg>
        """.trimIndent().encodeToByteArray()
        val pixels = assertNotNull(renderSvgImage(
            source,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 28; maxRasterSide = 28 },
        )).bitmap.toPixelMap()
        assertEquals(Color.Red, pixels[4, 10])
        assertEquals(Color.Transparent, pixels[4, 6])
        assertEquals(Color.Red, pixels[12, 8])
        assertEquals(Color.Blue, pixels[9, 18])
    }

    @Test
    fun alternateGlyphItemsResolveAsAUnitAndRespectGlyphReferenceOffsets() = svgRasterTest {
        val source = """
            <svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="64" height="24">
                <defs>
                    <font horiz-adv-x="8" fill="lime">
                        <font-face font-family="Fixture" units-per-em="10"/>
                        <glyph id="outline" glyph-name="alternate" d="M0 0H4V4H0Z"/>
                        <glyph id="graphics"><rect width="4" height="4"/></glyph>
                        <glyph unicode="X" d="M0 0H2V2H0Z"/>
                    </font>
                    <altGlyphDef id="choice">
                        <altGlyphItem><glyphRef xlink:href="#outline"/><glyphRef xlink:href="#unavailable"/></altGlyphItem>
                        <altGlyphItem>
                            <glyphRef xlink:href="#graphics"/>
                            <glyphRef xlink:href="#outline" dx="2" dy="1"/>
                        </altGlyphItem>
                    </altGlyphDef>
                </defs>
                <text x="4 50" y="15" font-size="10" font-family="Fixture" fill="red"><altGlyph xlink:href="#choice">XX</altGlyph>X</text>
                <text x="30" y="15" font-size="10" font-family="Fixture"><altGlyph xlink:href="#unavailable">X</altGlyph></text>
                <text x="40" y="15" font-size="10" font-family="Fixture"><altGlyph glyphRef="alternate" format="svg">X</altGlyph></text>
            </svg>
        """.trimIndent().encodeToByteArray()
        val pixels = assertNotNull(renderSvgImage(
            source,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = 64 },
        )).bitmap.toPixelMap()
        assertEquals(Color.Green, pixels[5, 13])
        assertEquals(Color.Transparent, pixels[5, 17])
        assertEquals(Color.Red, pixels[15, 12])
        assertEquals(Color.Transparent, pixels[15, 14])
        assertEquals(Color.Red, pixels[23, 14])
        assertEquals(Color.Transparent, pixels[50, 13])
        assertEquals(Color.Black, pixels[31, 14])
        assertEquals(Color.Transparent, pixels[31, 12])
        assertEquals(Color.Black, pixels[41, 12])
    }

    @Test
    fun verticalDocumentGlyphUsesItsOwnOriginAdvanceAndKerning() = svgRasterTest {
        val source = """
            <svg xmlns="http://www.w3.org/2000/svg" width="40" height="32">
                <defs>
                    <font horiz-adv-x="10" vert-adv-y="12" vert-origin-x="2" vert-origin-y="8">
                        <font-face font-family="Fixture" units-per-em="10"/>
                        <glyph unicode="A" orientation="h" d="M0 0H10V10H0Z"/>
                        <glyph unicode="A" orientation="v" d="M0 0H4V4H0Z"/>
                        <glyph unicode="B" vert-origin-x="1" d="M0 0H4V4H0Z"/>
                        <vkern u1="A" u2="B" k="3"/>
                    </font>
                </defs>
                <text x="20" y="4" writing-mode="tb" glyph-orientation-vertical="0" font-family="Fixture" font-size="10">AB</text>
            </svg>
        """.trimIndent().encodeToByteArray()
        val pixels = assertNotNull(renderSvgImage(
            source,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 40; maxRasterSide = 40 },
        )).bitmap.toPixelMap()
        assertEquals(Color.Black, pixels[18, 9])
        assertEquals(Color.Transparent, pixels[22, 9])
        assertEquals(Color.Black, pixels[19, 18])
        assertEquals(Color.Transparent, pixels[18, 18])
        assertEquals(Color.Transparent, pixels[19, 22])
    }

    @Test
    fun selectsContextualGlyphsAndKernsInVisualRightToLeftOrder() = svgRasterTest {
        val source = """
            <svg xmlns="http://www.w3.org/2000/svg" width="48" height="24">
                <defs>
                    <font horiz-adv-x="10">
                        <font-face font-family="Fixture" units-per-em="10"/>
                        <glyph unicode="ب" arabic-form="initial" glyph-name="beh" d="M0 0H4V8H0Z"/>
                        <glyph unicode="ا" arabic-form="terminal" glyph-name="alef" d="M0 0H4V4H0Z"/>
                        <missing-glyph d="M0 0H4V2H0Z"/>
                        <glyph unicode="A" lang="fr" d="M0 0H4V8H0Z"/>
                        <glyph unicode="A" d="M0 0H4V4H0Z"/>
                        <hkern g1="alef" g2="beh" k="2"/>
                    </font>
                </defs>
                <text x="30" y="16" direction="rtl" font-size="10" font-family="Fixture" fill="red">با</text>
                <g xml:lang="fr-CA">
                    <text x="34" y="16" font-size="10" font-family="Fixture">A</text>
                    <text x="42" y="16" xml:lang="en" font-size="10" font-family="Fixture">A</text>
                </g>
            </svg>
        """.trimIndent().encodeToByteArray()
        val pixels = assertNotNull(renderSvgImage(
            source,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 48; maxRasterSide = 48 },
        )).bitmap.toPixelMap()
        assertEquals(Color.Red, pixels[13, 13])
        assertEquals(Color.Transparent, pixels[13, 10])
        assertEquals(Color.Red, pixels[21, 10])
        assertEquals(Color.Transparent, pixels[19, 10])
        assertEquals(Color.Black, pixels[35, 10])
        assertEquals(Color.Transparent, pixels[43, 10])
        assertEquals(Color.Black, pixels[43, 14])
    }

    @Test
    fun nonjoiningArabicGlyphUsesItsIsolatedForm() = svgRasterTest {
        val source = """
            <svg xmlns="http://www.w3.org/2000/svg" width="24" height="16">
                <defs>
                    <font horiz-adv-x="6">
                        <font-face font-family="Fixture" units-per-em="10"/>
                        <glyph unicode="ء" arabic-form="terminal" d="M0 0H4V8H0Z"/>
                        <glyph unicode="ء" arabic-form="isolated" d="M0 0H4V4H0Z"/>
                    </font>
                </defs>
                <text x="20" y="12" direction="rtl" font-family="Fixture" font-size="10">ءء</text>
            </svg>
        """.trimIndent().encodeToByteArray()
        val pixels = assertNotNull(renderSvgImage(
            source,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 24; maxRasterSide = 24 },
        )).bitmap.toPixelMap()
        assertEquals(Color.Black, pixels[9, 10])
        assertEquals(Color.Black, pixels[15, 10])
        assertEquals(Color.Transparent, pixels[9, 6])
        assertEquals(Color.Transparent, pixels[15, 6])
    }

    @Test
    fun resolvesDocumentFontReferencesFromFontFacesAndCss() = svgRasterTest {
        val externalFont = """
            <svg xmlns="http://www.w3.org/2000/svg">
                <font id="fixture" horiz-adv-x="10">
                    <font-face units-per-em="10"/>
                    <glyph unicode="A" d="M0 0H4V4H0Z"/>
                </font>
            </svg>
        """.trimIndent().encodeToByteArray()
        val source = """
            <svg xmlns="http://www.w3.org/2000/svg" width="40" height="20">
                <font-face font-family="Xml Alias"><font-face-src>
                    <font-face-uri href="skip.xml#fixture"><font-face-format string="'truetype'"/></font-face-uri>
                    <font-face-uri href="font.svg#fixture"><font-face-format string="'woff', 'svg'"/></font-face-uri>
                </font-face-src></font-face>
                <style>@font-face { font-family: 'Css Alias'; src: url('skip.css#fixture') format('woff'), url('font.svg#fixture') format('woff', 'svg') }</style>
                <switch>
                    <text requiredFeatures="http://www.w3.org/Graphics/SVG/feature/1.2/#Font" requiredFonts="'Xml Alias'"
                          x="5" y="15" font-family="'Xml Alias'" font-size="10" fill="red">A</text>
                    <rect width="15" height="20" fill="yellow"/>
                </switch>
                <text x="25" y="15" font-family="'Css Alias'" font-size="10" fill="blue">A</text>
            </svg>
        """.trimIndent().encodeToByteArray()
        val calls = mutableListOf<String>()
        val pixels = assertNotNull(renderSvgImage(
            source,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 40
                maxRasterSide = 40
                imageResolver = SvgImageResolver {
                    calls.add(it)
                    if (it == "font.svg") SvgImageResource(SVG_MIME_TYPE, externalFont) else null
                }
            },
        )).bitmap.toPixelMap()
        assertEquals(listOf("font.svg"), calls)
        assertEquals(Color.Red, pixels[6, 12])
        assertEquals(Color.Blue, pixels[26, 12])
    }
}
