package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SvgInternalEntityTest {
    @Test
    fun expandsNamespacedAttributesAndStylesheetTextInLegacyExports() = svgRasterTest {
        val svg = """
            <?xml version="1.0"?>
            <!DOCTYPE svg PUBLIC "-//W3C//DTD SVG 1.1//EN" "https://example.invalid/svg11.dtd" [
                <!-- Entity names may be referenced by later declarations. -->
                <!ENTITY namespace "http://www.w3.org/2000/svg">
                <!ENTITY green "li&#109;e">
                <!ENTITY paint "fill: &green;">
                <!ENTITY label "it's &quot;green&quot;">
            ]>
            <svg xmlns="&namespace;" width="16" height="8">
                <!-- &ignored; -->
                <style><![CDATA[/* &ignored; */]]> rect[data-label] { &paint; }</style>
                <rect width="8" height="8" fill="red" data-label='&label;'/>
                <rect x="8" width="8" height="8" fill="&green;"/>
            </svg>
        """.trimIndent()
        val encoded = svg.encodeToByteArray()
        val utf16 = ByteArray(2 + svg.length * 2).apply {
            this[0] = 0xff.toByte()
            this[1] = 0xfe.toByte()
            for ((index, char) in svg.withIndex()) {
                this[2 + index * 2] = char.code.toByte()
                this[3 + index * 2] = (char.code ushr 8).toByte()
            }
        }
        for (bytes in listOf(encoded, utf16)) {
            val document = assertNotNull(parseSvgDocument(bytes, SvgParseOptions { maxBytes = 4096 }))
            val pixels = assertNotNull(document.render(SvgRenderOptions { maxLayoutSide = 16; maxRasterSide = 16 })).bitmap.toPixelMap()
            assertEquals(Color.Green, pixels[4, 4])
            assertEquals(Color.Green, pixels[12, 4])
            assertNull(parseSvgDocument(bytes, SvgParseOptions { input = SvgInput.Readme; maxBytes = 4096 }))
        }
    }

    @Test
    fun expandsCompleteSvgFragmentsAndKeepsAttributeQuotesAsText() = svgRasterTest {
        val bytes = """
            <!DOCTYPE svg [
                <!ENTITY label "it's green">
                <!ENTITY shape "<s:rect width='8' height='8' data-label='&label;' fill='red'/>">
                <!ENTITY pair "<s:g>&shape;<s:g transform='translate(8)'>&shape;</s:g></s:g>">
            ]>
            <svg xmlns:s="http://www.w3.org/2000/svg" width="16" height="8">
                <style>rect[data-label="it's green"] { fill: lime }</style>
                &pair;
            </svg>
        """.trimIndent().encodeToByteArray()
        val pixels = assertNotNull(renderSvgImage(
            bytes,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 16; maxRasterSide = 16 },
        )).bitmap.toPixelMap()
        assertEquals(Color.Green, pixels[4, 4])
        assertEquals(Color.Green, pixels[12, 4])
        assertNull(parseSvgDocument(bytes, SvgParseOptions { input = SvgInput.Readme; maxBytes = 4096 }))
    }

    @Test
    fun rejectsEntitiesThatCrossElementBoundariesOrIntroduceProcessingInstructions() {
        for (replacement in listOf("<g>", "</g><g>", "<?xml-stylesheet href='missing.css'?>")) {
            val bytes = """
                <!DOCTYPE svg [<!ENTITY fragment "$replacement">]>
                <svg width="8" height="8"><g>&fragment;</g></svg>
            """.trimIndent().encodeToByteArray()
            assertNull(parseSvgDocument(bytes, SvgParseOptions { maxBytes = 4096 }), replacement)
        }
    }

    @Test
    fun rejectsExternalRecursiveAndOverBudgetEntities() = svgRasterTest {
        val unsafeDeclarations = listOf(
            """<!ENTITY paint SYSTEM "file:///example.svg">""",
            """<!ENTITY % paint "lime">""",
            """<!ENTITY paint "&next;"><!ENTITY next "&paint;">""",
            """<!ENTITY paint "&missing;">""",
            """<!ENTITY paint "<rect/>">""",
        )
        for (declarations in unsafeDeclarations) {
            assertNull(parseSvgDocument(svg(declarations, "&paint;"), SvgParseOptions { maxBytes = 4096 }), declarations)
        }
        val large = svg("""<!ENTITY paint "${"0".repeat(128)}">""", "&paint;".repeat(16))
        assertNotNull(parseSvgDocument(large, SvgParseOptions { maxBytes = 4096 }))
        assertNull(parseSvgDocument(large, SvgParseOptions { maxBytes = large.size }))
    }

    @Test
    fun rendersTextReferencesOutsideTheSvgFragment() = svgRasterTest {
        val source = """
            <!DOCTYPE svg SYSTEM "https://example.invalid/svg11.dtd" [
                <!ATTLIST bar id ID #REQUIRED>
                <!ENTITY end "ld">
            ]>
            <svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="128" height="32">
                <text x="4" y="24" font-size="20" fill="lime">
                    <tref xlink:href="#hello"/>
                    <tref xlink:href="#world"/>
                </text>
                <defs><foreignObject><svg><text id="hello">Hello</text></svg></foreignObject></defs>
                <foo xmlns="http://example.org/foo">
                    <bar id="world">Wo<part><![CDATA[r]]></part>&end;</bar>
                    <svg:rect xmlns:svg="http://www.w3.org/2000/svg" xml:id="hidden" width="128" height="32" fill="red"/>
                </foo>
                <use href="#hidden"/>
                <defs><text id="world">Later duplicate</text></defs>
            </svg>
        """.trimIndent().encodeToByteArray()
        val equivalent = """
            <svg width="128" height="32">
                <text x="4" y="24" font-size="20" fill="lime"><tspan>Hello</tspan> <tspan>World</tspan></text>
            </svg>
        """.trimIndent().encodeToByteArray()
        val expected = assertNotNull(renderSvgImage(
            equivalent,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 128; maxRasterSide = 128 },
        )).bitmap.toPixelMap()
        val actual = assertNotNull(renderSvgImage(
            source,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 128; maxRasterSide = 128 },
        )).bitmap.toPixelMap()
        assertTrue((0 until 32).any { y -> (0 until 128).any { x -> actual[x, y].alpha > 0f } })
        for (y in 0 until 32) for (x in 0 until 128) assertEquals(expected[x, y], actual[x, y])
        assertNull(parseSvgDocument(source, SvgParseOptions { input = SvgInput.Readme; maxBytes = 4096 }))
    }

    @Test
    fun indexesOnlyExplicitQualifiedForeignIds() {
        val source = """
            <!DOCTYPE svg [<!ATTLIST p:label p:key ID #REQUIRED>]>
            <svg xmlns:p="urn:foreign" xmlns:q="urn:foreign">
                <p:label p:key="declared">A<p:part xml:id="nested">B</p:part>C</p:label>
                <p:label q:key="wrongAttribute">Wrong attribute</p:label>
                <q:label p:key="wrongElement">Wrong element</q:label>
                <p:label id="undeclared">Undeclared</p:label>
                <p:label>Missing required ID</p:label>
                <text id="after">After</text>
            </svg>
        """.trimIndent().encodeToByteArray()
        val parsed = assertNotNull(parseSvgInput(source, source.size, SvgInput.Static))
        assertEquals("ABC", parsed.textById("declared"))
        assertEquals("B", parsed.textById("nested"))
        assertEquals("After", parsed.textById("after"))
        assertNull(parsed.textById("wrongAttribute"))
        assertNull(parsed.textById("wrongElement"))
        assertNull(parsed.textById("undeclared"))
    }

    @Test
    fun acceptsRequiredAndImpliedIdDeclarationsAndRejectsOthers() {
        for (defaultDecl in listOf("#REQUIRED", "#IMPLIED")) {
            val idDecl = svg("<!ATTLIST rect id ID $defaultDecl>", "lime")
            assertNotNull(parseSvgDocument(idDecl, SvgParseOptions { maxBytes = 4096 }), defaultDecl)
            assertNull(parseSvgDocument(idDecl, SvgParseOptions { input = SvgInput.Readme; maxBytes = 4096 }), defaultDecl)
        }
        val impliedForeign = """
            <!DOCTYPE svg [<!ATTLIST bar key ID #IMPLIED>]>
            <svg xmlns="http://www.w3.org/2000/svg">
                <foo xmlns="http://example.org/foo"><bar key="ok">Indexed</bar></foo>
            </svg>
        """.trimIndent().encodeToByteArray()
        assertEquals("Indexed", assertNotNull(parseSvgInput(impliedForeign, impliedForeign.size, SvgInput.Static)).textById("ok"))
        for (declaration in listOf(
            "<!ATTLIST rect fill CDATA 'red'>",
            "<!ATTLIST rect id ID 'default'>",
            "<!ATTLIST rect id ID #FIXED 'default'>",
            "<!ATTLIST rect id ID #REQUIRED fill CDATA 'red'>",
        )) {
            assertNull(parseSvgDocument(svg(declaration, "lime"), SvgParseOptions { maxBytes = 4096 }), declaration)
        }
    }

    @Test
    fun externalSvgEntityExpansionChargesCombinedResourceXmlBudget() = svgRasterTest {
        val payload = """
            <!DOCTYPE svg [<!ENTITY pad "${"x".repeat(120)}">]>
            <svg xmlns="http://www.w3.org/2000/svg" width="8" height="8"><desc>&pad;&pad;</desc><rect width="8" height="8" fill="lime"/></svg>
        """.trimIndent().encodeToByteArray()
        val document = """
            <svg xmlns="http://www.w3.org/2000/svg" width="16" height="8">
                <image width="8" height="8" href="one.svg"/>
                <image x="8" width="8" height="8" href="two.svg"/>
            </svg>
        """.trimIndent().encodeToByteArray()
        // Raw bytes of both resources (~500 B) fit in 640 B, but combined expanded XML (~740 B) exceeds 640 B.
        val pixels = assertNotNull(renderSvgImage(
            document,
            SvgParseOptions { maxBytes = 640 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 16
                imageResolver = SvgImageResolver { SvgImageResource(SVG_MIME_TYPE, payload) }
            },
        )).bitmap.toPixelMap()
        assertEquals(Color.Green, pixels[4, 4])
        assertEquals(Color.Transparent, pixels[12, 4])
    }

    private fun svg(declarations: String, value: String): ByteArray = """
        <!DOCTYPE svg [$declarations]>
        <svg width="8" height="8"><rect width="8" height="8" fill="$value"/></svg>
    """.trimIndent().encodeToByteArray()
}
