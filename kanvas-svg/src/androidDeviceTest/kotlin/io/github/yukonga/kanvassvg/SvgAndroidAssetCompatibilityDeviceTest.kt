package io.github.yukonga.kanvassvg

import android.graphics.Color
import android.util.Base64
import androidx.compose.ui.graphics.asAndroidBitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SvgAndroidAssetCompatibilityDeviceTest {
    @Test
    fun collapsedTableBorderJunctionPreservesAlpha() {
        val svg = """
            <svg width="32" height="16">
                <foreignObject width="32" height="16">
                    <table xmlns="http://www.w3.org/1999/xhtml" style="width:32px;table-layout:fixed;border-collapse:collapse">
                        <col style="width:16px;border-right:4px solid rgba(255,0,0,.5)"/><col width="16"/>
                        <tr height="8" style="border-bottom:4px solid rgba(255,0,0,.5)"><td/><td/></tr>
                        <tr height="8"><td/><td/></tr>
                    </table>
                </foreignObject>
            </svg>
        """.trimIndent().encodeToByteArray()
        val bitmap = checkNotNull(renderSvgImage(
            svg,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 32 },
        )).bitmap.asAndroidBitmap()
        try {
            assertEquals(0x80ff0000.toInt(), bitmap.getPixel(16, 4))
            assertEquals(0x80ff0000.toInt(), bitmap.getPixel(6, 7))
            assertEquals(0x80ff0000.toInt(), bitmap.getPixel(16, 7))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun foreignObjectTablePlacesSpanningCellsInOrder() {
        val svg = """
            <svg width="24" height="16">
                <foreignObject width="24" height="16">
                    <table xmlns="http://www.w3.org/1999/xhtml" style="width:24px;border-spacing:0;table-layout:fixed">
                        <col width="8"/><col width="8"/><col width="8"/>
                        <tr height="8"><td rowspan="2" style="background-color:red"/>
                            <td colspan="2" style="background-color:lime"/></tr>
                        <tr height="8"><td style="background-color:blue"/><td style="background-color:white"/></tr>
                    </table>
                </foreignObject>
            </svg>
        """.trimIndent().encodeToByteArray()
        val bitmap = checkNotNull(renderSvgImage(
            svg,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 24; maxRasterSide = 24 },
        )).bitmap.asAndroidBitmap()
        try {
            assertEquals(Color.RED, bitmap.getPixel(4, 12))
            assertEquals(Color.GREEN, bitmap.getPixel(16, 4))
            assertEquals(Color.BLUE, bitmap.getPixel(12, 12))
            assertEquals(Color.WHITE, bitmap.getPixel(20, 12))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun cmykJpegUsesItsExplicitSourceProfile() {
        val jpeg = "/9j/7gAOQWRvYmUAZAAAAAAC/9sAQwADAgICAgIDAgICAwMDAwQGBAQEBAQIBgYFBgkICgoJCAkJCgwPDAoLDgsJCQ0RDQ4PEBAREAoMEhMSEBMPEBAQ/9sAQwEDAwMEAwQIBAQIEAsJCxAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ/8AAFAgACAAIBAERAAIRAQMRAQQRAP/EABUAAQEAAAAAAAAAAAAAAAAAAAgJ/8QAFBABAAAAAAAAAAAAAAAAAAAAAP/EABUBAQEAAAAAAAAAAAAAAAAAAAcJ/8QAFBEBAAAAAAAAAAAAAAAAAAAAAP/aAA4EAQACEQMRBAAAPwA6AxVNVN//2Q=="
        val profile = "AAABeAAAAAAEAAAAcHJ0ckNNWUtMYWIgAAAAAAAAAAAAAAAAYWNzcAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAPbWAAEA" +
            "AAAA0y0AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAABQTJCMgAAAJAAAADobUFCIAAA" +
            "AAAEAwAAAAAAIAAAAAAAAAAAAAAARAAAALhjdXJ2AAAAAAAAAABjdXJ2AAAAAAAAAABjdXJ2AAAAAAAAAAACAgICAAAAAAAAAAAA" +
            "AAAAAgAAAAAAgICAgAAAgICAgAAAgICAgAAAgICAgAAAgICAgAAAgICAgAAAgICAgAAAgICAgAAAgICAgAAAgICAgAAAgICAgAAA" +
            "gICAgAAAgICAgAAAgICAgAAAgICAgAAAgICAgGN1cnYAAAAAAAAAAGN1cnYAAAAAAAAAAGN1cnYAAAAAAAAAAGN1cnYAAAAAAAAA" +
            "AA=="
        val svg = """
            <svg width="16" height="8">
                <color-profile name="Proof" rendering-intent="saturation" href="data:application/vnd.iccprofile;base64,$profile"/>
                <image href="data:image/jpeg;base64,$jpeg" width="8" height="8"/>
                <image href="data:image/jpeg;base64,$jpeg" x="8" width="8" height="8" color-profile="Proof"/>
            </svg>
        """.trimIndent().encodeToByteArray()
        val bitmap = checkNotNull(renderSvgImage(
            svg,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 16 },
        )).bitmap.asAndroidBitmap()
        try {
            assertTrue(Color.green(bitmap.getPixel(4, 4)) >= 250)
            val converted = bitmap.getPixel(12, 4)
            assertEquals(255, Color.alpha(converted))
            assertTrue("Converted CMYK color: ${converted.toUInt().toString(16)}",
                maxOf(Color.red(converted), Color.green(converted), Color.blue(converted)) <= 3)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun embeddedFontPaintsInTinyTextAreaAndForeignContentPaintsBesideIt() {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="32" height="24">
                <defs><font horiz-adv-x="1000">
                    <font-face font-family="Square" units-per-em="1000" ascent="800" descent="200"/>
                    <glyph unicode="X" d="M0 0H1000V800H0Z"/>
                </font></defs>
                <textArea width="12" height="24" line-increment="12" font-family="Square" font-size="10" fill="lime">X<tbreak/>X</textArea>
                <foreignObject x="16" width="16" height="24">
                    <div xmlns="http://www.w3.org/1999/xhtml" style="height:24px;background-color:blue"/>
                </foreignObject>
            </svg>
        """.trimIndent().encodeToByteArray()
        val bitmap = checkNotNull(renderSvgImage(
            svg,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 32 },
        )).bitmap.asAndroidBitmap()
        try {
            assertEquals(Color.GREEN, bitmap.getPixel(4, 4))
            assertEquals(Color.GREEN, bitmap.getPixel(4, 16))
            assertEquals(Color.BLUE, bitmap.getPixel(24, 12))
            assertEquals(Color.TRANSPARENT, bitmap.getPixel(13, 12))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun internalEntitiesSupplyLegacyNamespaceAndPaint() {
        val svg = """
            <?xml version="1.0"?>
            <!DOCTYPE svg SYSTEM "https://example.invalid/svg11.dtd" [
                <!ENTITY ns "http://www.w3.org/2000/svg">
                <!ENTITY color "lime">
                <!ENTITY paint "fill: &color;">
            ]>
            <svg xmlns="&ns;" width="8" height="8">
                <rect width="8" height="8" style="&paint;"/>
            </svg>
        """.trimIndent().encodeToByteArray()
        val bitmap = checkNotNull(renderSvgImage(
            svg,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 16; maxRasterSide = 8 },
        )).bitmap.asAndroidBitmap()
        try {
            assertEquals(Color.GREEN, bitmap.getPixel(4, 4))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun internalMarkupEntitiesRenderAsElementsOnAndroid() {
        val svg = """
            <!DOCTYPE svg [
                <!ENTITY color "lime">
                <!ENTITY box "<g><rect width='8' height='8' fill='&color;'/></g>">
            ]>
            <svg width="8" height="8">&box;</svg>
        """.trimIndent().encodeToByteArray()
        val bitmap = checkNotNull(renderSvgImage(
            svg,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 16; maxRasterSide = 8 },
        )).bitmap.asAndroidBitmap()
        try {
            assertEquals(Color.GREEN, bitmap.getPixel(4, 4))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun internalIdDeclarationsIndexForeignText() {
        val svg = """
            <!DOCTYPE svg [<!ATTLIST f:label key ID #REQUIRED>]>
            <svg xmlns:f="urn:foreign">
                <f:label key="label">A<f:part><![CDATA[B]]></f:part>&amp;C</f:label>
                <f:label id="other">Other</f:label>
                <text><tref href="#label"/></text>
            </svg>
        """.trimIndent().encodeToByteArray()
        val document = checkNotNull(parseSvgInput(svg, svg.size, SvgInput.Static))
        assertEquals("AB&C", document.textById("label"))
        assertNull(document.textById("other"))
        assertNull(parseSvgInput(svg, svg.size, SvgInput.Readme))
    }

    @Test
    fun compressedAssetFindsItsStylesheetAndUsesTheSupportedSwitchBranch() {
        val bytes = Base64.decode(
            "H4sIAAAAAAAC/3WPuw7CMAxFfyUyM3ULEkKoSTfYAbFXrZtEhFISQ+jfE14brNa5516X1f3kpoFHR8EQseBxIAlMd8YmBBDGUyfBka6bMXteKlWGmxYp1gcJhnlYIcYYszjPzl7jLM9zTASIaFs2EopFspDVhiUsIaWj5caoUgtPl6v11K6p5qunn7r9FneHTVFg94YmG1+3lnpOJk8NC9tKsP3xTx2qEvWH/AmIzjonIa14sd9xzw/UA5jC024dAQAA",
            Base64.DEFAULT,
        )
        val baseOptions = SvgRenderOptions {
            maxLayoutSide = 32
            maxRasterSide = 16
            styleSheetLoader = SvgStyleSheetLoader { if (it == "legacy.css") "#ink { fill: blue }" else null }
        }
        val overrideOptions = baseOptions.newBuilder().apply {
            additionalCss = "#ink { fill: lime }"
        }.build()
        val document = checkNotNull(parseSvgDocument(bytes, SvgParseOptions { maxBytes = 4096 }))
        val base = checkNotNull(document.render(baseOptions)).bitmap.asAndroidBitmap()
        val override = checkNotNull(document.render(overrideOptions)).bitmap.asAndroidBitmap()
        try {
            assertEquals(Color.BLUE, base.getPixel(8, 4))
            assertEquals(Color.GREEN, override.getPixel(8, 4))
        } finally {
            base.recycle()
            override.recycle()
        }
    }

    @Test
    fun legacyDefaultFontIsInheritedAndAuthorFontTakesPrecedence() {
        // Pin two distinct embedded SVG fonts so OEM system font themes cannot collapse serif/monospace.
        fun text(family: String) = """<svg width="60" height="24">
            <defs>
                <font horiz-adv-x="300">
                    <font-face font-family="TestNarrow" units-per-em="1000"/>
                    <glyph unicode="W" d="M0 0 H200 V700 H0 Z"/>
                </font>
                <font horiz-adv-x="900">
                    <font-face font-family="TestWide" units-per-em="1000"/>
                    <glyph unicode="W" d="M0 0 H800 V700 H0 Z"/>
                </font>
            </defs>
            <g $family><text x="3" y="18" font-size="18">W</text></g>
        </svg>""".encodeToByteArray()
        val parseOptions = SvgParseOptions { maxBytes = 4096 }
        val narrow = SvgRenderOptions { maxLayoutSide = 100; maxRasterSide = 60; defaultFontFamily = "TestNarrow" }
        val wide = SvgRenderOptions { maxLayoutSide = 100; maxRasterSide = 60; defaultFontFamily = "TestWide" }
        val inherited = checkNotNull(renderSvgImage(text(""), parseOptions, narrow)).bitmap.asAndroidBitmap()
        val explicit = checkNotNull(renderSvgImage(text("font-family='TestNarrow'"), parseOptions, wide)).bitmap.asAndroidBitmap()
        val alternate = checkNotNull(renderSvgImage(text(""), parseOptions, wide)).bitmap.asAndroidBitmap()
        try {
            assertTrue(inherited.sameAs(explicit))
            assertFalse(inherited.sameAs(alternate))
        } finally {
            inherited.recycle()
            explicit.recycle()
            alternate.recycle()
        }
    }
}
