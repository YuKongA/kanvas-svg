package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ParsedSvgDocumentTest {
    @Test
    fun rendersIndependentViewportsAndTargetsFromOneDocument() = svgRasterTest {
        val bytes = """
            <svg width="100%" height="100%">
                <style>@media (min-width: 20px) { rect { fill: blue } } :target { fill: lime }</style>
                <rect id="ink" width="50%" height="100%" fill="red"/>
            </svg>
        """.trimIndent().encodeToByteArray()
        val document = assertNotNull(parseSvgDocument(bytes, SvgParseOptions { maxBytes = bytes.size }))
        bytes.fill(0)

        fun render(width: Int, fragment: String? = null) = document.render(SvgRenderOptions {
            maxLayoutSide = 32
            maxRasterSide = 16
            viewport = SvgSize(width, 8)
            this.fragment = fragment
        })

        val narrow = assertNotNull(render(16))
        assertEquals(16, narrow.width)
        assertEquals(Color.Red, narrow.bitmap.toPixelMap()[4, 2])
        assertNull(render(24, "#missing"))
        val oversizedViewport = document.renderResult(SvgRenderOptions {
            maxLayoutSide = 16
            maxRasterSide = 16
            viewport = SvgSize(24, 8)
        })
        assertEquals(SvgFailureReason.InvalidOptions, assertIs<SvgResult.Failure>(oversizedViewport).reason)
        val wide = assertNotNull(render(24))
        assertEquals(24, wide.width)
        assertEquals(16, wide.bitmap.width)
        assertEquals(Color.Blue, wide.bitmap.toPixelMap()[4, 2])
        assertEquals(Color.Transparent, wide.bitmap.toPixelMap()[12, 2])
        assertEquals(Color.Green, assertNotNull(render(24, "#ink")).bitmap.toPixelMap()[4, 2])
        assertEquals(Color.Red, assertNotNull(render(16)).bitmap.toPixelMap()[4, 2])
    }

    @Test
    fun usesTheResolverAndResourceBudgetOfEachRender() = svgRasterTest {
        val bytes = """<svg width="8" height="8"><use href="tile.svg#tile"/></svg>""".encodeToByteArray()
        assertEquals(
            SvgFailureReason.InputLimitExceeded,
            assertIs<SvgResult.Failure>(parseSvgDocumentResult(bytes, SvgParseOptions { maxBytes = bytes.size - 1 })).reason,
        )
        val document = assertNotNull(parseSvgDocument(bytes, SvgParseOptions { maxBytes = 256 }))
        fun render(fill: String) = document.render(SvgRenderOptions {
            maxLayoutSide = 8
            maxRasterSide = 8
            imageResolver = SvgImageResolver { href ->
                assertEquals("tile.svg", href)
                val pad = " ".repeat(100)
                SvgImageResource(SVG_MIME_TYPE, """
                    <svg><!--$pad--><rect id="tile" width="8" height="8" fill="$fill"/></svg>
                """.trimIndent().encodeToByteArray())
            }
        })
        assertEquals(Color.Red, assertNotNull(render("red")).bitmap.toPixelMap()[4, 4])
        assertEquals(Color.Blue, assertNotNull(render("blue")).bitmap.toPixelMap()[4, 4])
        assertEquals(Color.Transparent, assertNotNull(document.render(SvgRenderOptions {
            maxLayoutSide = 8
            maxRasterSide = 8
        })).bitmap.toPixelMap()[4, 4])
    }

    @Test
    fun exposesIntrinsicGeometryAndSupportsCustomMaxRasterScale() = svgRasterTest {
        val bytes = """
            <svg xmlns="http://www.w3.org/2000/svg" width="24" viewBox="2 4 12 6">
                <rect x="2" y="4" width="12" height="6" fill="lime"/>
            </svg>
        """.trimIndent().encodeToByteArray()
        val document = assertNotNull(parseSvgDocument(bytes))
        assertEquals(24f, document.intrinsicWidth)
        assertEquals(12f, document.intrinsicHeight)
        assertEquals(SvgRect(2f, 4f, 12f, 6f), document.viewBox)

        val oneX = assertNotNull(document.render(SvgRenderOptions {
            maxRasterSide = 128
            maxRasterScale = 1f
        }))
        assertEquals(24, oneX.width)
        assertEquals(12, oneX.height)
        assertEquals(24, oneX.bitmap.width)
        assertEquals(12, oneX.bitmap.height)

        val threeX = assertNotNull(document.render(SvgRenderOptions {
            maxRasterSide = 128
            maxRasterScale = 3f
        }))
        assertEquals(24, threeX.width)
        assertEquals(12, threeX.height)
        assertEquals(72, threeX.bitmap.width)
        assertEquals(36, threeX.bitmap.height)
        assertEquals(Color.Green, threeX.bitmap.toPixelMap()[36, 18])
    }

    @Test
    fun reportsStructuredFailureReasonsAndConfigurableComplexityLimits() = svgRasterTest {
        val invalid = parseSvgDocumentResult("<svg><broken>".encodeToByteArray())
        assertEquals(SvgFailureReason.InvalidInput, assertIs<SvgResult.Failure>(invalid).reason)

        val manyRects = ("<svg width='8' height='8'>" + "<rect width='1' height='1'/>".repeat(10) + "</svg>").encodeToByteArray()
        val tooMany = parseSvgDocumentResult(manyRects, SvgParseOptions { maxElements = 5 })
        assertEquals(SvgFailureReason.ComplexityLimitExceeded, assertIs<SvgResult.Failure>(tooMany).reason)
        assertIs<SvgResult.Success<ParsedSvgDocument>>(parseSvgDocumentResult(manyRects, SvgParseOptions { maxElements = 12 }))

        val largeLayout = renderSvgImageResult(
            "<svg width='100' height='100'><rect width='100' height='100' fill='lime'/></svg>".encodeToByteArray(),
            renderOptions = SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = 64 },
        )
        assertEquals(SvgFailureReason.RenderLimitExceeded, assertIs<SvgResult.Failure>(largeLayout).reason)

        val badFragment = renderSvgImageResult(
            "<svg width='8' height='8'><rect width='8' height='8' fill='lime'/></svg>".encodeToByteArray(),
            renderOptions = SvgRenderOptions { fragment = "svgView(viewBox(broken))" },
        )
        assertEquals(SvgFailureReason.RenderError, assertIs<SvgResult.Failure>(badFragment).reason)

        val readmeOptions = renderSvgImage(
            "<svg width='100%' height='100%'><rect width='100%' height='100%' fill='lime'/></svg>".encodeToByteArray(),
            parseOptions = SvgParseOptions { input = SvgInput.Readme },
            renderOptions = SvgRenderOptions { viewport = SvgSize(16, 8); maxRasterScale = 1f },
        )
        val raster = assertNotNull(readmeOptions)
        assertEquals(16, raster.width)
        assertEquals(8, raster.height)
        assertEquals(Color.Green, raster.bitmap.toPixelMap()[8, 4])
    }

    @Test
    fun buildersValidateArgumentsAndCopyCleanly() {
        assertFailsWith<IllegalArgumentException> { SvgSize(0, 8) }
        assertFailsWith<IllegalArgumentException> { SvgSize(8, -1) }
        assertFailsWith<IllegalArgumentException> { SvgParseOptions { maxBytes = 0 } }
        assertFailsWith<IllegalArgumentException> { SvgParseOptions { maxElements = 0 } }
        assertFailsWith<IllegalArgumentException> { SvgParseOptions { maxDepth = 0 } }
        assertFailsWith<IllegalArgumentException> { SvgRenderOptions { maxLayoutSide = 0 } }
        assertFailsWith<IllegalArgumentException> { SvgRenderOptions { maxRasterSide = 0 } }
        assertFailsWith<IllegalArgumentException> { SvgRenderOptions { maxRasterScale = 0f } }
        assertFailsWith<IllegalArgumentException> { SvgRenderOptions { maxRasterScale = Float.NaN } }

        val baseParse = SvgParseOptions { input = SvgInput.Readme; maxBytes = 1024; maxElements = 64; maxDepth = 8 }
        assertEquals(baseParse, baseParse.newBuilder().build())
        val baseRender = SvgRenderOptions {
            viewport = SvgSize(40, 20)
            maxLayoutSide = 128
            maxRasterSide = 64
            maxRasterScale = 1.5f
            darkMode = true
            fragment = "view"
            defaultFontFamily = "serif"
        }
        assertEquals(baseRender, baseRender.newBuilder().build())
        assertEquals(3f, baseRender.newBuilder().apply { maxRasterScale = 3f }.build().maxRasterScale)
        assertEquals(SvgResult.Success(42), SvgResult.Success(42))
        assertEquals(
            SvgResult.Failure(SvgFailureReason.InvalidInput, "bad"),
            SvgResult.Failure(SvgFailureReason.InvalidInput, "bad"),
        )
    }
}
