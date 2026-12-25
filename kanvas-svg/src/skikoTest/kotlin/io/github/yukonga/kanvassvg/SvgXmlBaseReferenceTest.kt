package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SvgXmlBaseReferenceTest {
    @Test
    fun relativeUseAndPaintFollowTheirDeclarationAcrossDocuments() = svgRasterTest {
        val source = svg("""
            <use xml:base="icons/" href="./pack.svg#tile" fill="url(../swatches.svg#ink)"/>
            <use xml:base="icons/pack.svg" href="#tile" x="16" style="fill: red"/>
        """, base = "pkg/")
        val files = mapOf(
            "pkg/icons/pack.svg" to svg("""
                <linearGradient id="ink"><stop stop-color="blue"/></linearGradient>
                <g id="tile">
                    <use xml:base="../detail/" href="glyph.svg#shape"/>
                    <rect x="8" width="8" height="8" fill="url(#ink)"/>
                </g>
            """),
            "pkg/detail/glyph.svg" to svg("""<rect id="shape" width="8" height="8" style="fill: inherit"/>"""),
            "pkg/swatches.svg" to svg("""<linearGradient id="ink"><stop stop-color="lime"/></linearGradient>"""),
        )
        val calls = mutableListOf<String>()
        val pixels = assertNotNull(renderSvgImage(
            source,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 32
                imageResolver = SvgImageResolver {
                    calls.add(it)
                    files[it]?.let { bytes -> SvgImageResource(SVG_MIME_TYPE, bytes) }
                }
            },
        )).bitmap.toPixelMap()
        assertEquals(setOf("pkg/icons/pack.svg", "pkg/detail/glyph.svg", "pkg/swatches.svg"), calls.toSet())
        assertEquals(3, calls.size)
        assertEquals(Color.Green, pixels[4, 4])
        assertEquals(Color.Blue, pixels[12, 4])
        assertEquals(Color.Red, pixels[20, 4])
        assertEquals(Color.Blue, pixels[28, 4])
    }

    @Test
    fun stylesheetsResolveUrlValuesAtTheirOwnBases() = svgRasterTest {
        val source = """
            <?xml-stylesheet type="text/css" href="css/theme.css"?>
            <svg width="32" height="8">
                <style xml:base="inline/">.embedded { fill: url(colors.svg#ink) }</style>
                <linearGradient id="local"><stop stop-color="blue"/></linearGradient>
                <g xml:base="elsewhere/">
                    <rect class="external" width="8" height="8"/>
                    <rect class="embedded" x="8" width="8" height="8"/>
                    <rect class="local" x="16" width="8" height="8"/>
                </g>
            </svg>
        """.trimIndent().encodeToByteArray()
        val calls = mutableListOf<String>()
        val pixels = assertNotNull(renderSvgImage(
            source,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 32
                imageResolver = SvgImageResolver { href ->
                    calls.add(href)
                    val color = when (href) {
                        "css/colors.svg?variant=1" -> "red"
                        "inline/colors.svg" -> "lime"
                        else -> return@SvgImageResolver null
                    }
                    SvgImageResource(SVG_MIME_TYPE, svg("""<linearGradient id="ink"><stop stop-color="$color"/></linearGradient>"""))
                }
                styleSheetLoader = SvgStyleSheetLoader {
                    if (it == "css/theme.css") ".external { fill: url(colors.svg?variant=1#ink) } .local { fill: url(#local) }" else null
                }
            },
        )).bitmap.toPixelMap()
        assertEquals(listOf("css/colors.svg?variant=1", "inline/colors.svg"), calls)
        assertEquals(Color.Red, pixels[4, 4])
        assertEquals(Color.Green, pixels[12, 4])
        assertEquals(Color.Blue, pixels[20, 4])
    }

    @Test
    fun relativeQueriesAndAuthorityReferencesKeepTheXmlBaseScheme() = svgRasterTest {
        val source = svg("""
            <use href="?v=2#shape"/>
            <use x="8" href="//images.test/archive/../shape.svg#shape"/>
        """, base = "https://assets.test/sprites/base.svg?v=1")
        val calls = mutableListOf<String>()
        val pixels = assertNotNull(renderSvgImage(
            source,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 32
                imageResolver = SvgImageResolver {
                    calls.add(it)
                    val color = if (it.startsWith("https://assets.test/")) "red" else "lime"
                    SvgImageResource(SVG_MIME_TYPE, svg("""<rect id="shape" width="8" height="8" fill="$color"/>"""))
                }
            },
        )).bitmap.toPixelMap()
        assertEquals(listOf("https://assets.test/sprites/base.svg?v=2", "https://images.test/shape.svg"), calls)
        assertEquals(Color.Red, pixels[4, 4])
        assertEquals(Color.Green, pixels[12, 4])
    }

    @Test
    fun textReferencesUseTheReferencingTextElementsBase() = svgRasterTest {
        val definitions = """<defs><path id="curve" d="M1 7H14"/><text id="letter">M</text></defs>"""
        val local = svg("""
            $definitions
            <text font-size="7"><textPath href="#curve">M</textPath></text>
            <text x="16" y="7" font-size="7"><tref href="#letter"/></text>
        """)
        val remote = svg("""
            <text font-size="7"><textPath xml:base="../paths/" href="defs.svg#curve">M</textPath></text>
            <text x="16" y="7" font-size="7"><tref xml:base="../paths/defs.svg" href="#letter"/></text>
        """, base = "icons/")
        val calls = mutableListOf<String>()
        val expected = assertNotNull(renderSvgImage(
            local, SvgParseOptions { maxBytes = 4096 }, SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 32 },
        )).bitmap.toPixelMap()
        val actual = assertNotNull(renderSvgImage(
            remote,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 32
                imageResolver = SvgImageResolver {
                    calls.add(it)
                    if (it == "paths/defs.svg") SvgImageResource(SVG_MIME_TYPE, svg(definitions)) else null
                }
            },
        )).bitmap.toPixelMap()
        assertEquals(listOf("paths/defs.svg"), calls)
        assertTrue((0 until 8).any { y -> (0 until 16).any { x -> actual[x, y].alpha > 0f } })
        assertTrue((0 until 8).any { y -> (16 until 32).any { x -> actual[x, y].alpha > 0f } })
        for (y in 0 until 8) for (x in 0 until 32) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun canonicalDocumentIdentityStopsCyclesAndSharesResolverResults() = svgRasterTest {
        val source = svg("""<use href="bundle/a.svg#tile"/>""")
        val files = mapOf(
            "bundle/a.svg" to svg("""
                <g id="tile"><use href="./b.svg#tile"/><use x="8" href="./local/../a.svg#glyph"/></g>
                <defs><rect id="glyph" width="8" height="8" fill="red"/></defs>
            """),
            "bundle/b.svg" to svg("""
                <g id="tile"><rect width="8" height="8" fill="lime"/><use href="./elsewhere/../a.svg#tile"/></g>
            """),
        )
        val calls = mutableListOf<String>()
        val pixels = assertNotNull(renderSvgImage(
            source,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 32
                imageResolver = SvgImageResolver {
                    calls.add(it)
                    files[it]?.let { bytes -> SvgImageResource(SVG_MIME_TYPE, bytes) }
                }
            },
        )).bitmap.toPixelMap()
        assertEquals(listOf("bundle/a.svg", "bundle/b.svg"), calls)
        assertEquals(Color.Green, pixels[4, 4])
        assertEquals(Color.Red, pixels[12, 4])
    }

    @Test
    fun externalUseChainsShareTheDocumentDepthLimit() = svgRasterTest {
        val source = svg("""<use href="chain/0.svg#shape"/>""")
        val calls = mutableListOf<String>()
        val image = renderSvgImage(
            source,
            SvgParseOptions { maxBytes = 16_384 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 32
                imageResolver = SvgImageResolver { href ->
                    calls.add(href)
                    val number = href.removePrefix("chain/").substringBefore('.').toInt()
                    val next = if (number < SVG_MAX_REFERENCE_DEPTH) {
                        """<use id="shape" href="${number + 1}.svg#shape"/>"""
                    } else """<rect id="shape" width="8" height="8" fill="lime"/>"""
                    SvgImageResource(SVG_MIME_TYPE, svg(next))
                }
            },
        )
        assertNull(image)
        assertEquals("chain/0.svg", calls.first())
        assertTrue(calls.size in 2..SVG_MAX_REFERENCE_DEPTH)
    }

    @Test
    fun dataDefinitionsCannotFetchFromAnXmlBaseOrBecomeUseInstances() = svgRasterTest {
        val dataBase = "data:image/svg+xml,%3Csvg%3E%3Crect%20id=%22shape%22%20width=%228%22%20height=%228%22%20fill=%22red%22/%3E%3C/svg%3E"
        val paint = "data:image/svg+xml,%3Csvg%20xml:base=%22assets/%22%3E%3ClinearGradient%20id=%22ink%22%20href=%22palette.svg%23ink%22/%3E%3C/svg%3E#ink"
        val source = svg("""
            <use xml:base="$dataBase" href="#shape"/>
            <rect x="8" width="8" height="8" fill="url($paint)"/>
            <rect x="16" width="8" height="8" fill="lime"/>
        """)
        val calls = mutableListOf<String>()
        val pixels = assertNotNull(renderSvgImage(
            source,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 32
                imageResolver = SvgImageResolver {
                    calls.add(it)
                    SvgImageResource(SVG_MIME_TYPE, svg("""<linearGradient id="ink"><stop stop-color="red"/></linearGradient>"""))
                }
            },
        )).bitmap.toPixelMap()
        assertEquals(emptyList(), calls)
        assertEquals(Color.Transparent, pixels[4, 4])
        assertEquals(Color.Transparent, pixels[12, 4])
        assertEquals(Color.Green, pixels[20, 4])
    }

    @Test
    fun vectorImagesCannotUseExternalResourcesPreviouslyApprovedForDefinitions() = svgRasterTest {
        val source = svg("""
            <use href="icons/tile.svg#shape"/>
            <image x="8" width="8" height="8" href="icons/tile.svg"/>
        """)
        val tile = """<svg width="8" height="8"><use id="shape" href="nested.svg#shape"/></svg>""".encodeToByteArray()
        val calls = mutableListOf<String>()
        val pixels = assertNotNull(renderSvgImage(
            source,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 32
                imageResolver = SvgImageResolver {
                    calls.add(it)
                    when (it) {
                        "icons/tile.svg" -> SvgImageResource(SVG_MIME_TYPE, tile)
                        "icons/nested.svg" -> SvgImageResource(SVG_MIME_TYPE, svg("""<rect id="shape" width="8" height="8" fill="lime"/>"""))
                        else -> null
                    }
                }
            },
        )).bitmap.toPixelMap()
        assertEquals(listOf("icons/tile.svg", "icons/nested.svg"), calls)
        assertEquals(Color.Green, pixels[4, 4])
        assertEquals(Color.Transparent, pixels[12, 4])
    }

    @Test
    fun secondaryResourcesShareTheEncodedByteBudget() = svgRasterTest {
        val host = svg("""
            <use href="icons/tile.svg#shape"/>
            <rect x="8" width="8" height="8" fill="blue"/>
        """)
        val tile = svg("""<!--${"x".repeat(160)}--><use id="shape" href="nested.svg#shape"/>""")
        val nested = svg("""<rect id="shape" width="8" height="8" fill="lime"/>""")
        val calls = mutableListOf<String>()
        val pixels = assertNotNull(renderSvgImage(
            host,
            SvgParseOptions { maxBytes = tile.size + nested.size - 1 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 32
                imageResolver = SvgImageResolver {
                    calls.add(it)
                    when (it) {
                        "icons/tile.svg" -> SvgImageResource(SVG_MIME_TYPE, tile)
                        "icons/nested.svg" -> SvgImageResource(SVG_MIME_TYPE, nested)
                        else -> null
                    }
                }
            },
        )).bitmap.toPixelMap()
        assertEquals(listOf("icons/tile.svg", "icons/nested.svg"), calls)
        assertEquals(Color.Transparent, pixels[4, 4])
        assertEquals(Color.Blue, pixels[12, 4])
    }

    @Test
    fun invalidSvgzStillConsumesTheXmlBytesItInflated() = svgRasterTest {
        val host = svg("""
            <use href="invalid.svgz#shape"/>
            <use x="8" href="valid.svgz#shape"/>
            <rect x="16" width="8" height="8" fill="blue"/>
        """)
        val valid = decodeSvgData(
            "H4sIAAAAAAAAA7MpLktXKM9MKcmwVTI2UlLISM1MzyixVbJQsrNR1NU1GOFAV9fOpig1uUQhM8VWqTgjsSBVCRZaFsiBpZCWmZNjq5STmZuqpG9now8MVTsAMZqEMVsBAAA=",
            base64 = true,
        )
        val invalid = valid.copyOf().also { bytes ->
            val checksum = bytes.size - 8
            bytes[checksum] = (bytes[checksum].toInt() xor 1).toByte()
        }
        val pixels = assertNotNull(renderSvgImage(
            host,
            SvgParseOptions { maxBytes = 480 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 32
                imageResolver = SvgImageResolver {
                    when (it) {
                        "invalid.svgz" -> SvgImageResource(SVG_MIME_TYPE, invalid)
                        "valid.svgz" -> SvgImageResource(SVG_MIME_TYPE, valid)
                        else -> null
                    }
                }
            },
        )).bitmap.toPixelMap()
        assertEquals(Color.Transparent, pixels[4, 4])
        assertEquals(Color.Transparent, pixels[12, 4])
        assertEquals(Color.Blue, pixels[20, 4])
    }

    @Test
    fun readmeReferencesRemainLocalWhenXmlBaseIsPresent() = svgRasterTest {
        val local = svg("""
            <defs><rect id="shape" width="8" height="8" fill="lime"/></defs>
            <use href="#shape"/>
        """, base = "elsewhere.svg")
        val parseOptions = SvgParseOptions { input = SvgInput.Readme; maxBytes = 4096 }
        val renderOptions = SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 32 }
        val pixels = assertNotNull(renderSvgImage(local, parseOptions, renderOptions)).bitmap.toPixelMap()
        assertEquals(Color.Green, pixels[4, 4])
        assertNull(renderSvgImage(svg("""<use href="elsewhere.svg#shape"/>"""), parseOptions, renderOptions))
    }

    private fun svg(body: String, base: String? = null): ByteArray {
        val attribute = if (base == null) "" else " xml:base=\"$base\""
        return """<svg xmlns="http://www.w3.org/2000/svg" width="32" height="8"$attribute>$body</svg>""".encodeToByteArray()
    }
}
