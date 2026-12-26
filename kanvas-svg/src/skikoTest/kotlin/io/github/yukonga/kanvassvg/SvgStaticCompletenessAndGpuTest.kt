package io.github.yukonga.kanvassvg

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import io.github.yukonga.kanvassvg.graphics.Bitmap
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SvgStaticCompletenessAndGpuTest {

    @Test
    fun fontWidthAliasesFontStretchAndVariantPositionEastAsianResolveFeatures() {
        assertEquals(mapOf("subs" to 1), svgPositionFeatures("sub"))
        assertEquals(mapOf("sups" to 1), svgPositionFeatures("SUPER"))
        assertEquals(emptyMap(), svgPositionFeatures("normal"))
        assertNull(svgPositionFeatures("sub super"))

        assertEquals(
            mapOf("jp04" to 1, "fwid" to 1, "ruby" to 1),
            svgEastAsianFeatures("jis04 full-width ruby"),
        )
        assertEquals(mapOf("smpl" to 1, "pwid" to 1), svgEastAsianFeatures("simplified proportional-width"))
        assertNull(svgEastAsianFeatures("jis78 jis04"))
        assertNull(svgEastAsianFeatures("full-width proportional-width"))

        val combined = assertNotNull(svgFontVariantComponents("small-caps tabular-nums super jis90 ruby"))
        assertEquals("small-caps", combined.caps)
        assertEquals("tabular-nums", combined.numeric)
        assertEquals("super", combined.position)
        assertEquals("jis90 ruby", combined.eastAsian)
        assertEquals("normal", combined.ligatures)

        val noneVariant = assertNotNull(svgFontVariantComponents("none"))
        assertEquals("none", noneVariant.ligatures)
        assertEquals("normal", noneVariant.position)
        assertEquals("normal", noneVariant.eastAsian)

        val parsed = assertNotNull(
            parseSvgInput(
                """
                <svg xmlns="http://www.w3.org/2000/svg" width="16" height="16">
                  <style>
                    #a { font-stretch: condensed; font-width: expanded; font-variant-position: sub; font-variant-east-asian: traditional full-width; }
                    #b { font-width: 75%; font-stretch: 125%; font-variant: super jis78 ruby; }
                    #c { font-width: ultra-condensed; font-variant-position: super; font-variant-east-asian: ruby; font: 16px sans-serif; }
                  </style>
                  <text id="a">A</text>
                  <text id="b">B</text>
                  <text id="c">C</text>
                </svg>
                """.trimIndent().encodeToByteArray(),
                8192,
                SvgInput.Static,
            ),
        )
        val styles = SvgStyles(parsed.root)
        val styleA = styles.resolve(parsed.ids.getValue("a"))
        assertEquals("expanded", styleA["font-stretch"])
        assertEquals(mapOf("subs" to 1, "trad" to 1, "fwid" to 1), SvgFontFeatures(styleA, false).resolve(false))

        val styleB = styles.resolve(parsed.ids.getValue("b"))
        assertEquals("125%", styleB["font-stretch"])
        assertEquals(mapOf("sups" to 1, "jp78" to 1, "ruby" to 1), SvgFontFeatures(styleB, false).resolve(false))

        val styleC = styles.resolve(parsed.ids.getValue("c"))
        assertEquals("normal", styleC["font-stretch"])
        assertEquals(emptyMap(), SvgFontFeatures(styleC, false).resolve(false))
    }

    @Test
    fun textRenderingOptimizeSpeedDisablesTextAntiAliasing() = svgRasterTest {
        val pixels = assertNotNull(
            renderSvgImage(
                """
                <svg xmlns="http://www.w3.org/2000/svg" width="64" height="64">
                  <text x="4" y="26" font-family="sans-serif" font-size="24" fill="black" text-rendering="auto">O</text>
                  <text x="4" y="56" font-family="sans-serif" font-size="24" fill="black" text-rendering="optimizeSpeed">O</text>
                </svg>
                """.trimIndent().encodeToByteArray(),
                renderOptions = SvgRenderOptions { maxRasterScale = 1f },
            ),
        ).bitmap.toPixelMap()

        var autoPartialAlpha = 0
        var speedPartialAlpha = 0
        var speedOpaquePixels = 0
        for (y in 0 until 32) {
            for (x in 0 until 32) {
                val a = (pixels[x, y].toArgb() ushr 24) and 0xff
                if (a in 1..254) autoPartialAlpha++
            }
        }
        for (y in 32 until 64) {
            for (x in 0 until 32) {
                val a = (pixels[x, y].toArgb() ushr 24) and 0xff
                if (a in 1..254) speedPartialAlpha++
                if (a == 255) speedOpaquePixels++
            }
        }
        assertTrue(autoPartialAlpha > 0, "auto text-rendering should antialias glyph edges")
        assertTrue(speedOpaquePixels > 0, "optimizeSpeed text should still render visible glyphs")
        assertEquals(0, speedPartialAlpha, "optimizeSpeed text-rendering should disable text anti-aliasing")
    }

    @Test
    fun expandedRequiredFeaturesAndEventAttributePolicyWorkAsSpecified() = svgRasterTest {
        val svg11 = "http://www.w3.org/TR/SVG11/feature#"
        val tiny = "http://www.w3.org/Graphics/SVG/feature/1.2/#"
        val svgWithEventsAndFeatures = """
            <svg xmlns="http://www.w3.org/2000/svg" width="16" height="8" onload="init()">
              <switch>
                <rect width="8" height="8" fill="lime" onclick="noop()"
                      requiredFeatures="${svg11}CoreAttribute ${svg11}ContainerAttribute ${svg11}GraphicsAttribute ${svg11}Hyperlinking ${svg11}SVG-static"/>
                <rect width="8" height="8" fill="red"/>
              </switch>
              <switch>
                <rect x="8" width="8" height="8" fill="blue" onmouseover="hover()"
                      requiredFeatures="${tiny}CoreAttribute ${tiny}Text ${tiny}PaintAttribute ${tiny}GraphicsAttribute ${tiny}Hyperlinking ${tiny}XlinkAttribute ${tiny}ViewportAttribute"/>
                <rect x="8" width="8" height="8" fill="red"/>
              </switch>
            </svg>
        """.trimIndent().encodeToByteArray()

        val staticRaster = assertNotNull(
            renderSvgImage(svgWithEventsAndFeatures, renderOptions = SvgRenderOptions { maxRasterScale = 1f }),
        ).bitmap.toPixelMap()
        assertEquals(Color.Green, staticRaster[4, 4])
        assertEquals(Color.Blue, staticRaster[12, 4])

        val readmeEvent = """<svg xmlns="http://www.w3.org/2000/svg" width="8" height="8"><rect width="8" height="8" onclick="evil()"/></svg>""".encodeToByteArray()
        val readmeFailure = assertIs<SvgResult.Failure>(
            parseSvgDocumentResult(readmeEvent, SvgParseOptions { input = SvgInput.Readme }),
        )
        assertEquals(SvgFailureReason.InvalidInput, readmeFailure.reason)
    }

    @Test
    fun documentMetadataTypedOverridesAndLinkRegionsWorkTogether() = svgRasterTest {
        val bytes = """
            <svg xmlns="http://www.w3.org/2000/svg" version="1.1" width="1in" height="0.5in" viewBox="0 0 100 50" xml:base="https://example.com/docs/">
              <title>  Sample Title  </title>
              <desc>Sample Description</desc>
              <defs>
                <view id="v1" viewBox="50 0 50 50"/>
                <view id="v2" viewBox="0 0 50 50"/>
                <clipPath id="cp"><a href="ignored-clip.html"><rect width="10" height="10"/></a></clipPath>
              </defs>
              <style>
                #box { fill: red; }
                #box:target { fill: lime; }
              </style>
              <a href="first.html"><rect id="box" x="0" y="0" width="50" height="50"/></a>
              <a href="overlap.html" transform="translate(20, 10)"><rect x="0" y="0" width="30" height="30" fill="blue"/></a>
              <a href="disabled.html" pointer-events="none"><rect x="60" y="0" width="20" height="20" fill="yellow"/></a>
              <a href="hidden.html" visibility="hidden"><rect x="60" y="25" width="20" height="20" fill="cyan"/></a>
            </svg>
        """.trimIndent().encodeToByteArray()

        val document = assertNotNull(parseSvgDocument(bytes))
        assertEquals("Sample Title", document.title)
        assertEquals("Sample Description", document.description)
        assertEquals("1.1", document.svgVersion)
        assertEquals(setOf("v1", "v2"), document.viewIds)

        // Default 96 DPI -> 1in x 0.5in = 96 x 48.
        val dpi96 = assertNotNull(document.render(SvgRenderOptions { maxRasterScale = 1f }))
        assertEquals(96, dpi96.width)
        assertEquals(48, dpi96.height)

        // Custom 192 DPI -> 1in x 0.5in = 192 x 96.
        val dpi192 = assertNotNull(document.render(SvgRenderOptions { renderDpi = 192f; maxRasterScale = 1f }))
        assertEquals(192, dpi192.width)
        assertEquals(96, dpi192.height)

        // Typed targetId + viewBox + preserveAspectRatio overrides work independently of fragment.
        val overridden = assertNotNull(
            document.render(
                SvgRenderOptions {
                    viewport = SvgSize(100, 50)
                    maxRasterScale = 2f
                    targetId = "box"
                    viewBox = SvgRect(0f, 0f, 100f, 50f)
                    preserveAspectRatio = "none"
                },
            ),
        )
        assertEquals(Color.Green, overridden.bitmap.toPixelMap()[10, 10])
        assertEquals(2, overridden.linkRegions.size)
        assertEquals("first.html", overridden.hitTest(5f, 5f)?.href)
        assertEquals("https://example.com/docs/", overridden.hitTest(5f, 5f)?.baseUri)
        // Topmost overlapping <a> wins.
        assertEquals("overlap.html", overridden.hitTest(25f, 20f)?.href)
        // pointer-events: none and visibility: hidden are excluded.
        assertNull(overridden.hitTest(70f, 10f))
        assertNull(overridden.hitTest(70f, 35f))

        // Invalid render options fail cleanly with InvalidOptions.
        assertFailsWith<IllegalArgumentException> { SvgRenderOptions { renderDpi = 0f } }
        assertEquals(
            SvgFailureReason.InvalidOptions,
            assertIs<SvgResult.Failure>(document.renderResult(SvgRenderOptions { preserveAspectRatio = "bogus" })).reason,
        )
        assertEquals(
            SvgFailureReason.InvalidOptions,
            assertIs<SvgResult.Failure>(document.renderResult(SvgRenderOptions { viewBox = SvgRect(0f, 0f, -10f, 10f) })).reason,
        )
    }

    @Test
    fun directComposeCanvasDrawingPreservesOuterTransformAndCollectsLinkRegions() = svgRasterTest {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="40" height="40" viewBox="0 0 40 40">
              <defs>
                <filter id="shift" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="40" color-interpolation-filters="sRGB">
                  <feOffset dx="10" dy="0"/>
                </filter>
              </defs>
              <a href="#go">
                <rect x="2" y="2" width="16" height="16" fill="#ff0000"/>
              </a>
              <rect x="2" y="22" width="10" height="10" fill="#00ff00" filter="url(#shift)"/>
              <rect x="24" y="2" width="12" height="12" fill="#0000ff" filter="invert()"/>
            </svg>
        """.trimIndent().encodeToByteArray()

        val document = assertNotNull(parseSvgDocument(svg))
        val target = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        val composeCanvas = target.newCanvas().asComposeCanvas()
        composeCanvas.save()
        // Outer Compose transform: offset by (10, 20) — direct drawing must never clobber it!
        composeCanvas.translate(10f, 20f)
        val links = assertIs<SvgResult.Success<List<SvgLinkRegion>>>(
            document.drawResult(composeCanvas, Size(80f, 80f)),
        ).value
        composeCanvas.restore()

        val pixels = target.asImageBitmap().toPixelMap()
        // Outside the (10, 20) -> (90, 100) target area remains transparent.
        assertEquals(0, pixels[5, 5].toArgb())
        // Red rect at (2..18, 2..18) scaled 2x -> (4..36, 4..36) + offset (10, 20) -> (14..46, 24..56).
        assertEquals(0xffff0000.toInt(), pixels[20, 30].toArgb())
        // Green rect shifted by +10 user units (20px) -> x = 10 + (12*2) = 34..54, y = 20 + (22*2) = 64..84.
        assertEquals(0xff00ff00.toInt(), pixels[44, 74].toArgb())
        assertEquals(0, pixels[18, 74].toArgb())
        // Blue rect inverted -> yellow (#ffff00) at x = 10 + 48..72, y = 20 + 4..28.
        assertEquals(0xffffff00.toInt(), pixels[66, 30].toArgb())

        // Link region is in the caller's 0..80 coordinate space.
        assertEquals(1, links.size)
        val link = links.single()
        assertEquals("#go", link.href)
        assertTrue(link.contains(20f, 20f))
        assertFalse(link.contains(50f, 50f))

        // Direct GPU filter strictly clips to the declared filter region (x="0" width="16").
        val clippedDoc = assertNotNull(
            parseSvgDocument(
                """
                <svg xmlns="http://www.w3.org/2000/svg" width="40" height="20">
                  <defs>
                    <filter id="clipShift" filterUnits="userSpaceOnUse" x="0" y="0" width="16" height="20" color-interpolation-filters="sRGB">
                      <feOffset dx="10" dy="0"/>
                    </filter>
                  </defs>
                  <rect x="0" y="0" width="12" height="20" fill="#ff0000" filter="url(#clipShift)"/>
                </svg>
                """.trimIndent().encodeToByteArray(),
            ),
        )
        val clippedTarget = Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888)
        assertIs<SvgResult.Success<List<SvgLinkRegion>>>(
            clippedDoc.drawResult(clippedTarget.newCanvas().asComposeCanvas(), Size(40f, 20f)),
        )
        val clippedPixels = clippedTarget.asImageBitmap().toPixelMap()
        assertEquals(0xffff0000.toInt(), clippedPixels[13, 10].toArgb())
        assertEquals(0, clippedPixels[19, 10].toArgb(), "direct GPU filter must clip to declared filter region")
    }

    @Test
    fun acceleratedAndSoftwareFiltersMaintainParity() = svgRasterTest {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="96" height="64">
              <defs>
                <filter id="srgbMix" color-interpolation-filters="sRGB" x="0" y="0" width="100%" height="100%">
                  <feColorMatrix type="saturate" values="0.4" result="sat"/>
                  <feOffset in="sat" dx="2" dy="1" result="off"/>
                  <feMerge>
                    <feMergeNode in="off"/>
                    <feMergeNode in="SourceGraphic"/>
                  </feMerge>
                </filter>
                <filter id="linearMatrix" color-interpolation-filters="linearRGB" x="0" y="0" width="100%" height="100%">
                  <feColorMatrix type="matrix" values="0.5 0 0 0 0  0 0.8 0 0 0  0 0 0.25 0 0  0 0 0 1 0"/>
                </filter>
                <filter id="linearArith" color-interpolation-filters="linearRGB" x="0" y="0" width="100%" height="100%">
                  <feFlood flood-color="#4080c0" result="fl"/>
                  <feComposite in="SourceGraphic" in2="fl" operator="arithmetic" k1="0" k2="0.5" k3="0.5" k4="0"/>
                </filter>
                <filter id="morph" x="-20%" y="-20%" width="140%" height="140%">
                  <feMorphology operator="dilate" radius="2"/>
                </filter>
              </defs>
              <rect x="4" y="4" width="20" height="20" fill="#ff4020" filter="url(#srgbMix)"/>
              <rect x="32" y="4" width="20" height="20" fill="#c08040" filter="url(#linearMatrix)"/>
              <rect x="64" y="4" width="20" height="20" fill="#c04020" filter="url(#linearArith)"/>
              <rect x="8" y="36" width="12" height="12" fill="#20a040" filter="url(#morph)"/>
              <rect x="36" y="36" width="16" height="16" fill="#ff0000" filter="brightness(80%) contrast(120%) drop-shadow(4px 2px 1px #0000ff)"/>
            </svg>
        """.trimIndent().encodeToByteArray()

        val document = assertNotNull(parseSvgDocument(svg))
        val accelerated = assertNotNull(
            document.render(SvgRenderOptions { maxRasterScale = 1f; softwareFiltering = false }),
        ).bitmap.toPixelMap()
        val software = assertNotNull(
            document.render(SvgRenderOptions { maxRasterScale = 1f; softwareFiltering = true }),
        ).bitmap.toPixelMap()

        var maxChannelDiff = 0
        for (y in 0 until 64) {
            for (x in 0 until 96) {
                val a = accelerated[x, y].toArgb()
                val s = software[x, y].toArgb()
                for (shift in listOf(24, 16, 8, 0)) {
                    val diff = abs(((a ushr shift) and 0xff) - ((s ushr shift) and 0xff))
                    if (diff > maxChannelDiff) maxChannelDiff = diff
                }
            }
        }
        // Skia Gaussian blur vs 3-pass box blur and float vs 16-bit fixed-point differ at most slightly on blur tails;
        // interior solid channels should stay tightly aligned.
        assertTrue(maxChannelDiff <= 12, "Max channel diff across accelerated vs software filters was $maxChannelDiff")

        // Verify exact solid interior parity on linearRGB SkSL colorMatrix and linearRGB SkSL arithmetic composite.
        for ((x, y) in listOf(42 to 14, 74 to 14, 14 to 42)) {
            val a = accelerated[x, y].toArgb()
            val s = software[x, y].toArgb()
            for (shift in listOf(24, 16, 8, 0)) {
                val diff = abs(((a ushr shift) and 0xff) - ((s ushr shift) and 0xff))
                assertTrue(diff <= 1, "Interior pixel ($x,$y) channel shift $shift diff=$diff (accel=${a.toUInt().toString(16)}, sw=${s.toUInt().toString(16)})")
            }
        }
    }
}
