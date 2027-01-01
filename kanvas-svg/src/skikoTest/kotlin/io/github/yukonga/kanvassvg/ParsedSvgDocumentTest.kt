package io.github.yukonga.kanvassvg

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.asComposeColorFilter
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.yukonga.kanvassvg.graphics.Bitmap
import org.jetbrains.skia.BlendMode as SkBlendMode
import org.jetbrains.skia.ColorFilter as SkColorFilter
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ParsedSvgDocumentTest {
    @Test
    fun animationDurationUsesTheRequestedViewportAndTarget() = svgRasterTest {
        val doc = parseSvgDocumentResult("""<svg width="40" height="20"><style>
            @keyframes fade { from { opacity: 1 } to { opacity: 0 } }
            @media (min-width: 60px) { rect:target { animation: fade 320ms linear } }
        </style><rect id="swatch" width="40" height="20"/></svg>""").getOrThrow()
        val wide = SvgRenderOptions { viewport = SvgSize(80, 20) }
        assertEquals(0L, doc.animationDurationMillis(wide))
        assertEquals(320L, doc.animationDurationMillis(wide.newBuilder().apply { targetId = "swatch" }.build()))
        assertEquals(0L, doc.animationDurationMillis)
    }

    @Test
    fun preservesFractionalLayoutBeforeRasterScaling() = svgRasterTest {
        val doc = parseSvgDocumentResult("""<svg width="10.4" height="20.6"/>""").getOrThrow()
        assertEquals(Size(10.4f, 20.6f), doc.measurePreciseLayoutSizeResult().getOrThrow())
        assertEquals(Size(10.4f, 20.6f), doc.measurePreciseLayoutSize())
        assertEquals(SvgSize(10, 21), doc.measureLayoutSize())
        assertNull(doc.measurePreciseLayoutSize(SvgRenderOptions { maxLayoutSide = 10 }))
    }

    @Test
    fun rasterScaleUsesUnroundedLayoutAndRespectsBothLimits() = svgRasterTest {
        val doc = parseSvgDocumentResult("""<svg width="10.4" height="20"/>""").getOrThrow()
        val adjusted = doc.renderResult { size ->
            assertEquals(Size(10.4f, 20f), size)
            20f / size.width
        }.getOrThrow()
        assertEquals(20, adjusted.bitmap.width)
        assertEquals(38, adjusted.bitmap.height)
        assertEquals(40, assertNotNull(doc.render { 4f }).bitmap.height)
        val limited = SvgRenderOptions { maxRasterSide = 25 }
        assertEquals(25, assertNotNull(doc.render(limited) { 4f }).bitmap.height)
        for (scale in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(SvgFailureReason.InvalidOptions, doc.renderResult { scale }.failureOrNull()?.reason)
        }
    }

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
            currentColor = Color(0xCC112233)
            displayListCachePolicy = SvgDisplayListCachePolicy.Always
        }
        assertEquals(baseRender, baseRender.newBuilder().build())
        assertEquals(Color(0xCC112233), baseRender.newBuilder().build().currentColor)
        assertEquals(Color.Unspecified, SvgRenderOptions.Default.currentColor)
        assertEquals(
            SvgDisplayListCachePolicy.Disabled,
            baseRender.newBuilder().apply { displayListCachePolicy = SvgDisplayListCachePolicy.Disabled }.build().displayListCachePolicy,
        )
        assertEquals(3f, baseRender.newBuilder().apply { maxRasterScale = 3f }.build().maxRasterScale)
        assertEquals(SvgResult.Success(42), SvgResult.Success(42))
        assertEquals(
            SvgResult.Failure(SvgFailureReason.InvalidInput, "bad"),
            SvgResult.Failure(SvgFailureReason.InvalidInput, "bad"),
        )
    }

    @Test
    fun svgResultHelpersHandleSuccessAndFailureExhaustively() {
        val ok: SvgResult<Int> = SvgResult.Success(21)
        val fail: SvgResult<Int> = SvgResult.Failure(SvgFailureReason.InvalidInput, "malformed")

        assertTrue(ok.isSuccess)
        assertFalse(ok.isFailure)
        assertEquals(21, ok.getOrNull())
        assertNull(ok.failureOrNull())
        assertEquals(21, ok.getOrThrow())
        assertEquals(SvgResult.Success(42), ok.map { it * 2 })
        assertEquals(21, ok.getOrElse { -1 })

        var seenSuccess = 0
        var seenFailure: SvgResult.Failure? = null
        ok.onSuccess { seenSuccess = it }.onFailure { seenFailure = it }
        assertEquals(21, seenSuccess)
        assertNull(seenFailure)

        assertFalse(fail.isSuccess)
        assertTrue(fail.isFailure)
        assertNull(fail.getOrNull())
        assertEquals(SvgFailureReason.InvalidInput, fail.failureOrNull()?.reason)
        val thrown = assertFailsWith<SvgException> { fail.getOrThrow() }
        assertEquals(SvgFailureReason.InvalidInput, thrown.reason)
        assertTrue(thrown.message?.contains("malformed") == true)
        assertEquals(fail, fail.map { it * 2 })
        assertEquals(-1, fail.getOrElse { -1 })

        seenSuccess = 0
        fail.onSuccess { seenSuccess = it }.onFailure { seenFailure = it }
        assertEquals(0, seenSuccess)
        assertEquals(fail.failureOrNull(), seenFailure)
    }

    @Test
    fun elementIdsAndMeasureLayoutSizeMatchRenderedLayout() = svgRasterTest {
        val bytes = """
            <svg xmlns="http://www.w3.org/2000/svg" id="root" width="1in" height="0.5in" viewBox="0 0 100 50">
                <defs><rect id="template" width="10" height="10"/></defs>
                <view id="square" viewBox="0 0 50 50"/>
                <rect id="box" x="10" y="5" width="20" height="10" fill="red"/>
                <rect id="box" x="40" y="5" width="20" height="10" fill="blue"/>
            </svg>
        """.trimIndent().encodeToByteArray()
        val document = assertNotNull(parseSvgDocument(bytes))

        assertEquals(listOf("root", "template", "square", "box"), document.elementIds.toList())
        assertEquals(setOf("square"), document.viewIds)
        assertTrue(document.hasElement("box"))
        assertTrue(document.hasElement("template"))
        assertFalse(document.hasElement("missing"))

        // Default 96 DPI: 1in x 0.5in -> 96 x 48
        assertEquals(SvgSize(96, 48), document.measureLayoutSize())
        // Custom 72 DPI: 1in x 0.5in -> 72 x 36
        val dpi72 = SvgRenderOptions { renderDpi = 72f }
        assertEquals(SvgSize(72, 36), document.measureLayoutSize(dpi72))
        val rendered72 = assertNotNull(document.render(dpi72))
        assertEquals(SvgSize(rendered72.width, rendered72.height), document.measureLayoutSize(dpi72))

        // Additional CSS overrides root dimensions and matches rendered size.
        val cssOpts = SvgRenderOptions { additionalCss = "svg { width: 120px; height: 60px; }" }
        assertEquals(SvgSize(120, 60), document.measureLayoutSize(cssOpts))
        val renderedCss = assertNotNull(document.render(cssOpts))
        assertEquals(SvgSize(renderedCss.width, renderedCss.height), document.measureLayoutSize(cssOpts))

        // Explicit viewport and error cases mirror renderResult.
        assertEquals(SvgSize(40, 20), document.measureLayoutSize(SvgRenderOptions { viewport = SvgSize(40, 20) }))
        assertEquals(
            SvgFailureReason.InvalidOptions,
            document.measureLayoutSizeResult(SvgRenderOptions { maxLayoutSide = 32; viewport = SvgSize(40, 20) }).failureOrNull()?.reason,
        )
        assertEquals(
            SvgFailureReason.RenderLimitExceeded,
            document.measureLayoutSizeResult(SvgRenderOptions { maxLayoutSide = 50 }).failureOrNull()?.reason,
        )
    }

    @Test
    fun measureElementBoundsComputesLayoutCoordinatesAndHandlesNonRenderedNodes() = svgRasterTest {
        val bytes = """
            <svg xmlns="http://www.w3.org/2000/svg" id="root" width="200" height="100" viewBox="0 0 100 50">
                <defs>
                    <rect id="defRect" x="0" y="0" width="10" height="10"/>
                </defs>
                <g id="shifted" transform="translate(10, 5)">
                    <rect id="child" x="5" y="5" width="20" height="10" fill="red"/>
                </g>
                <svg id="nested" x="50" y="10" width="40" height="20" viewBox="0 0 20 10">
                    <rect id="innerRect" x="5" y="2" width="10" height="5" fill="blue"/>
                </svg>
                <use id="used" x="5" y="30" href="#defRect"/>
                <a id="link" href="https://example.com/a">
                    <rect x="0" y="0" width="10" height="5" fill="green"/>
                </a>
                <line id="hline" x1="10" y1="45" x2="30" y2="45" stroke="black"/>
                <rect id="hidden" display="none" x="0" y="0" width="10" height="10"/>
                <switch>
                    <rect id="chosen" x="70" y="35" width="10" height="10" fill="purple"/>
                    <rect id="fallback" x="80" y="35" width="10" height="10" fill="orange"/>
                </switch>
            </svg>
        """.trimIndent().encodeToByteArray()
        val document = assertNotNull(parseSvgDocument(bytes))

        // Root viewBox 100x50 maps to 200x100 layout (2x scale).
        // #child: local (5..25, 5..15) + translate(10,5) -> (15..35, 10..20) * 2 -> (30, 20, 40, 20)
        assertEquals(SvgRect(30f, 20f, 40f, 20f), document.measureElementBounds("child"))
        assertEquals(SvgRect(30f, 20f, 40f, 20f), document.measureElementBounds("shifted"))

        // #innerRect inside nested svg (50..90, 10..30) with viewBox 20x10 (2x inner scale):
        // inner (5..15, 2..7) -> (10..30, 4..14) + (50, 10) = (60..80, 14..24) * 2 -> (120, 28, 40, 20)
        assertEquals(SvgRect(120f, 28f, 40f, 20f), document.measureElementBounds("innerRect"))
        assertEquals(SvgRect(120f, 28f, 40f, 20f), document.measureElementBounds("nested"))

        // #used: <use x="5" y="30" href="#defRect"/> -> (5..15, 30..40) * 2 -> (10, 60, 20, 20)
        assertEquals(SvgRect(10f, 60f, 20f, 20f), document.measureElementBounds("used"))

        // #link bounds match SvgImageRaster.linkRegions bounds identically.
        val rendered = assertNotNull(document.render())
        assertEquals(rendered.linkRegions.single().bounds, document.measureElementBounds("link"))

        // Horizontal line has zero height but valid finite bounds: (10..30, 45..45) * 2 -> (20, 90, 40, 0)
        assertEquals(SvgRect(20f, 90f, 40f, 0f), document.measureElementBounds("hline"))

        // Active switch branch has bounds; inactive branch, <defs>, display="none", and missing ID return Success(null).
        assertEquals(SvgRect(140f, 70f, 20f, 20f), document.measureElementBounds("chosen"))
        assertEquals(SvgResult.Success(null), document.measureElementBoundsResult("fallback"))
        assertEquals(SvgResult.Success(null), document.measureElementBoundsResult("defRect"))
        assertEquals(SvgResult.Success(null), document.measureElementBoundsResult("hidden"))
        assertEquals(SvgResult.Success(null), document.measureElementBoundsResult("nonexistent"))

        // Root <svg> bounds cover the union of rendered children (excluding inactive switch fallback): x=0..160, y=0..90.
        assertEquals(SvgRect(0f, 0f, 160f, 90f), document.measureElementBounds("root"))

        // Invalid options still report Failure rather than Success(null).
        assertEquals(
            SvgFailureReason.InvalidOptions,
            document.measureElementBoundsResult("child", SvgRenderOptions { preserveAspectRatio = "not-a-par" }).failureOrNull()?.reason,
        )
    }

    @Test
    fun displayListCachePolicyClearCacheDrawAndLinkHitTestWorkAsExpected() = svgRasterTest {
        val linkSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="40" height="40">
                <a href="https://example.com/bottom"><rect x="0" y="0" width="30" height="30" fill="red"/></a>
                <a href="https://example.com/top"><rect x="10" y="10" width="20" height="20" fill="blue"/></a>
            </svg>
        """.trimIndent().encodeToByteArray()
        val linkDoc = assertNotNull(parseSvgDocument(linkSvg))
        val target = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)

        // Disabled policy bypasses cache lookup and storage completely.
        val disabledOpts = SvgRenderOptions { displayListCachePolicy = SvgDisplayListCachePolicy.Disabled }
        val disabledLinks1 = assertNotNull(linkDoc.draw(target.newCanvas().asComposeCanvas(), Size(40f, 40f), disabledOpts))
        val disabledLinks2 = assertNotNull(linkDoc.draw(target.newCanvas().asComposeCanvas(), Size(40f, 40f), disabledOpts))
        assertEquals(0, linkDoc.displayListCacheHits)
        assertEquals(disabledLinks1, disabledLinks2)
        assertEquals("https://example.com/top", SvgLinkRegion.hitTest(disabledLinks1, 15f, 15f)?.href)
        assertEquals("https://example.com/bottom", SvgLinkRegion.hitTest(disabledLinks1, 5f, 5f)?.href)
        assertNull(SvgLinkRegion.hitTest(disabledLinks1, 35f, 35f))

        // Auto policy caches, then clearCache() forces a fresh record before caching again.
        assertNotNull(linkDoc.draw(target.newCanvas().asComposeCanvas(), Size(40f, 40f)))
        assertEquals(0, linkDoc.displayListCacheHits)
        assertNotNull(linkDoc.draw(target.newCanvas().asComposeCanvas(), Size(40f, 40f)))
        assertEquals(1, linkDoc.displayListCacheHits)
        linkDoc.clearCache()
        assertNotNull(linkDoc.draw(target.newCanvas().asComposeCanvas(), Size(40f, 40f)))
        assertEquals(1, linkDoc.displayListCacheHits)
        assertNotNull(linkDoc.draw(target.newCanvas().asComposeCanvas(), Size(40f, 40f)))
        assertEquals(2, linkDoc.displayListCacheHits)

        // Always policy caches even when an external imageResolver is invoked, and clearCache() invalidates it.
        val extSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="20" height="20">
                <image href="mem://swatch.svg" width="20" height="20"/>
            </svg>
        """.trimIndent().encodeToByteArray()
        val extDoc = assertNotNull(parseSvgDocument(extSvg))
        var resolveCalls = 0
        var fill = "#ff0000"
        val resolver = SvgImageResolver {
            resolveCalls++
            SvgImageResource(
                mediaType = SVG_MIME_TYPE,
                bytes = "<svg xmlns='http://www.w3.org/2000/svg' width='20' height='20'><rect width='20' height='20' fill='$fill'/></svg>".encodeToByteArray(),
            )
        }
        val alwaysOpts = SvgRenderOptions {
            imageResolver = resolver
            displayListCachePolicy = SvgDisplayListCachePolicy.Always
        }
        val bmp1 = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
        assertNotNull(extDoc.draw(bmp1.newCanvas().asComposeCanvas(), Size(20f, 20f), alwaysOpts))
        assertEquals(1, resolveCalls)
        assertEquals(0xffff0000.toInt(), bmp1.asImageBitmap().toPixelMap()[10, 10].toArgb())

        fill = "#00ff00"
        val bmp2 = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
        assertNotNull(extDoc.draw(bmp2.newCanvas().asComposeCanvas(), Size(20f, 20f), alwaysOpts))
        assertEquals(1, resolveCalls, "Always policy should replay cached display list without re-invoking resolver")
        assertEquals(1, extDoc.displayListCacheHits)
        assertEquals(0xffff0000.toInt(), bmp2.asImageBitmap().toPixelMap()[10, 10].toArgb())

        extDoc.clearCache()
        val bmp3 = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
        assertNotNull(extDoc.draw(bmp3.newCanvas().asComposeCanvas(), Size(20f, 20f), alwaysOpts))
        assertEquals(2, resolveCalls, "clearCache() should force re-recording with updated external resources")
        assertEquals(0xff00ff00.toInt(), bmp3.asImageBitmap().toPixelMap()[10, 10].toArgb())
    }

    @Test
    fun stringOverloadsParseAndEnforceByteLimits() = svgRasterTest {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="16" height="8"><rect width="16" height="8" fill="lime"/></svg>"""
        val doc = assertNotNull(parseSvgDocument(svg))
        assertEquals(16f, doc.intrinsicWidth)
        assertEquals(8f, doc.intrinsicHeight)

        val raster = assertNotNull(renderSvgImage(svg, renderOptions = SvgRenderOptions { maxRasterScale = 1f }))
        assertEquals(16, raster.width)
        assertEquals(8, raster.height)
        assertEquals(Color.Green, raster.bitmap.toPixelMap()[8, 4])

        // Early char-length guard rejects oversized strings without allocating full UTF-8 buffers.
        val tooLong = parseSvgDocumentResult(svg, SvgParseOptions { maxBytes = svg.length - 1 })
        assertEquals(SvgFailureReason.InputLimitExceeded, tooLong.failureOrNull()?.reason)

        // Multibyte UTF-8 characters (3 bytes each) still obey maxBytes even when string.length <= maxBytes.
        val multibyteSvg = """<svg width="8" height="8"><title>中文标题</title><rect width="8" height="8"/></svg>"""
        val utf8Bytes = multibyteSvg.encodeToByteArray().size
        assertTrue(multibyteSvg.length < utf8Bytes)
        val multiFail = renderSvgImageResult(multibyteSvg, SvgParseOptions { maxBytes = multibyteSvg.length })
        assertEquals(SvgFailureReason.InputLimitExceeded, multiFail.failureOrNull()?.reason)
        assertTrue(renderSvgImageResult(multibyteSvg, SvgParseOptions { maxBytes = utf8Bytes }).isSuccess)
    }

    @Test
    fun currentColorInjectsRootColorRespectsCascadeAndWorksInReadmeMode() = svgRasterTest {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="30" height="10">
                <rect x="0" y="0" width="10" height="10" fill="currentColor"/>
                <g color="#ff0000">
                    <rect x="10" y="0" width="10" height="10" fill="currentColor"/>
                </g>
                <rect x="20" y="0" width="10" height="10" fill="currentColor" opacity="1"/>
            </svg>
        """.trimIndent()

        // Default (Color.Unspecified) keeps standard CSS default black.
        val defaultRaster = assertNotNull(renderSvgImage(svg, renderOptions = SvgRenderOptions { maxRasterScale = 1f }))
        assertEquals(0xff000000.toInt(), defaultRaster.bitmap.toPixelMap()[5, 5].toArgb())
        assertEquals(0xffff0000.toInt(), defaultRaster.bitmap.toPixelMap()[15, 5].toArgb())

        // Translucent currentColor applies to inherited currentColor while author color="#ff0000" takes precedence.
        val tintedOpts = SvgRenderOptions {
            maxRasterScale = 1f
            currentColor = Color(0x802060c0)
        }
        val tinted = assertNotNull(renderSvgImage(svg, renderOptions = tintedOpts))
        val tintedPx = tinted.bitmap.toPixelMap()[5, 5].toArgb()
        assertEquals(0x80, (tintedPx ushr 24) and 0xff)
        assertTrue(abs(((tintedPx ushr 16) and 0xff) - 0x20) <= 2)
        assertTrue(abs(((tintedPx ushr 8) and 0xff) - 0x60) <= 2)
        assertTrue(abs((tintedPx and 0xff) - 0xc0) <= 2)
        assertEquals(0xffff0000.toInt(), tinted.bitmap.toPixelMap()[15, 5].toArgb())

        // Color.Transparent is specified and overrides to transparent.
        val transparent = assertNotNull(
            renderSvgImage(svg, renderOptions = SvgRenderOptions { maxRasterScale = 1f; currentColor = Color.Transparent }),
        )
        assertEquals(0, transparent.bitmap.toPixelMap()[5, 5].toArgb())

        // Readme mode also honors typed currentColor (unlike additionalCss which is ignored in Readme mode).
        val readme = assertNotNull(
            renderSvgImage(
                svg,
                parseOptions = SvgParseOptions { input = SvgInput.Readme },
                renderOptions = SvgRenderOptions { maxRasterScale = 1f; currentColor = Color(0xff00aa44) },
            ),
        )
        assertEquals(0xff00aa44.toInt(), readme.bitmap.toPixelMap()[5, 5].toArgb())
        assertEquals(0xffff0000.toInt(), readme.bitmap.toPixelMap()[15, 5].toArgb())

        // Embedded <image> SVG stays isolated and does not inherit outer currentColor (SVG 2 §2.2-2.3).
        val embeddedData = "data:image/svg+xml,%3Csvg%20xmlns%3D'http%3A%2F%2Fwww.w3.org%2F2000%2Fsvg'%20width%3D'10'%20height%3D'10'%3E%3Crect%20width%3D'10'%20height%3D'10'%20fill%3D'currentColor'%2F%3E%3C%2Fsvg%3E"
        val outerWithImage = """
            <svg xmlns="http://www.w3.org/2000/svg" width="20" height="10">
                <rect x="0" y="0" width="10" height="10" fill="currentColor"/>
                <image x="10" y="0" width="10" height="10" href="$embeddedData"/>
            </svg>
        """.trimIndent()
        val isolated = assertNotNull(
            renderSvgImage(outerWithImage, renderOptions = SvgRenderOptions { maxRasterScale = 1f; currentColor = Color(0xff0055ff) }),
        )
        assertEquals(0xff0055ff.toInt(), isolated.bitmap.toPixelMap()[5, 5].toArgb())
        assertEquals(0xff000000.toInt(), isolated.bitmap.toPixelMap()[15, 5].toArgb())

        // Direct draw display-list cache keys on currentColor so switching colors never replays stale cache.
        val doc = assertNotNull(parseSvgDocument(svg))
        val bmpBlue = Bitmap.createBitmap(30, 10, Bitmap.Config.ARGB_8888)
        val bmpGreen = Bitmap.createBitmap(30, 10, Bitmap.Config.ARGB_8888)
        assertNotNull(doc.draw(bmpBlue.newCanvas().asComposeCanvas(), Size(30f, 10f), SvgRenderOptions { currentColor = Color.Blue }))
        assertNotNull(doc.draw(bmpGreen.newCanvas().asComposeCanvas(), Size(30f, 10f), SvgRenderOptions { currentColor = Color.Green }))
        assertEquals(Color.Blue.toArgb(), bmpBlue.asImageBitmap().toPixelMap()[5, 5].toArgb())
        assertEquals(Color.Green.toArgb(), bmpGreen.asImageBitmap().toPixelMap()[5, 5].toArgb())
    }

    @Test
    fun svgPainterExposesIntrinsicSizeLinksGroupAlphaTintAndCacheReuse() = svgRasterTest {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="40" height="20" viewBox="0 0 40 20">
                <a href="https://example.com/icon">
                    <rect x="0" y="0" width="30" height="20" fill="#ff0000"/>
                    <rect x="10" y="0" width="30" height="20" fill="#ff0000"/>
                </a>
            </svg>
        """.trimIndent()
        val doc = assertNotNull(parseSvgDocument(svg))
        val painter = SvgPainter(doc)
        val samePainter = SvgPainter(doc)
        val customPainter = SvgPainter(doc, SvgRenderOptions { viewport = SvgSize(80, 40) })
        val oversizedPainter = SvgPainter(doc, SvgRenderOptions { maxLayoutSide = 10 })

        assertEquals(painter, samePainter)
        assertEquals(painter.hashCode(), samePainter.hashCode())
        assertNotEquals(painter, customPainter)
        assertEquals(Size(40f, 20f), painter.intrinsicSize)
        assertEquals(Size(80f, 40f), customPainter.intrinsicSize)
        assertEquals(Size.Unspecified, oversizedPainter.intrinsicSize)

        fun drawPainter(
            target: SvgPainter,
            width: Int,
            height: Int,
            alpha: Float = 1f,
            colorFilter: ColorFilter? = null,
        ): Bitmap {
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            CanvasDrawScope().draw(
                density = Density(1f),
                layoutDirection = LayoutDirection.Ltr,
                canvas = bmp.newCanvas().asComposeCanvas(),
                size = Size(width.toFloat(), height.toFloat()),
            ) {
                with(target) { draw(size, alpha = alpha, colorFilter = colorFilter) }
            }
            return bmp
        }

        // First draw records display list and updates linkRegions / hitTest.
        val first = drawPainter(painter, 40, 20)
        assertEquals(0xffff0000.toInt(), first.asImageBitmap().toPixelMap()[20, 10].toArgb())
        assertEquals(1, painter.linkRegions.size)
        assertEquals("https://example.com/icon", painter.hitTest(20f, 10f)?.href)
        assertEquals(0, doc.displayListCacheHits)

        // Group alpha=0.5 composites overlapping red rects as ONE group (same alpha on overlapped center and non-overlapped left)
        // AND reuses the cached display list without re-recording.
        val halfAlpha = drawPainter(painter, 40, 20, alpha = 0.5f)
        val halfPixels = halfAlpha.asImageBitmap().toPixelMap()
        val leftAlpha = (halfPixels[5, 10].toArgb() ushr 24) and 0xff
        val overlapAlpha = (halfPixels[20, 10].toArgb() ushr 24) and 0xff
        assertTrue(leftAlpha in 126..130, "Expected ~0.5 group alpha, got $leftAlpha")
        assertEquals(leftAlpha, overlapAlpha, "Overlapping shapes must composite as one group under Painter alpha")
        assertEquals(1, doc.displayListCacheHits)

        // ColorFilter.tint recolors the SVG cleanly while still hitting the cached display list.
        val blueTint = assertNotNull(SkColorFilter.makeBlend(Color.Blue.toArgb(), SkBlendMode.SRC_IN)).asComposeColorFilter()
        val tinted = drawPainter(painter, 40, 20, colorFilter = blueTint)
        assertEquals(Color.Blue.toArgb(), tinted.asImageBitmap().toPixelMap()[20, 10].toArgb())
        assertEquals(2, doc.displayListCacheHits)

        // alpha=0 produces transparent output cleanly.
        val invisible = drawPainter(painter, 40, 20, alpha = 0f)
        assertEquals(0, invisible.asImageBitmap().toPixelMap()[20, 10].toArgb())
    }
}
