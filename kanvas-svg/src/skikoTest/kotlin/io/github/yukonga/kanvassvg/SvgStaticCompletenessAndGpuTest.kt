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
        val beforeExecs = platformSvgFilterExecutions
        val accelerated = assertNotNull(
            document.render(SvgRenderOptions { maxRasterScale = 1f; softwareFiltering = false }),
        ).bitmap.toPixelMap()
        val afterExecs = platformSvgFilterExecutions
        assertEquals(4, afterExecs - beforeExecs, "All 4 SVG filters must execute on Skia GPU/SkSL path")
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

    @Test
    fun gpuLinearRgbAndHeavyPrimitivesMaintainParity() = svgRasterTest {
        val shaderErrors = verifyAllSkslShadersCompile()
        assertEquals(emptyList(), shaderErrors, "All SkSL filter shaders must compile cleanly: $shaderErrors")

        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="160" height="96">
              <defs>
                <!-- Default color-interpolation-filters is linearRGB -->
                <filter id="linBlurShadow" x="-20%" y="-20%" width="140%" height="140%">
                  <feDropShadow dx="2" dy="2" stdDeviation="1.5" flood-color="#204080" flood-opacity="0.75"/>
                </filter>
                <filter id="linTransfer" x="0" y="0" width="100%" height="100%">
                  <feComponentTransfer>
                    <feFuncR type="gamma" amplitude="1.0" exponent="0.6" offset="0.05"/>
                    <feFuncG type="linear" slope="0.7" intercept="0.1"/>
                    <feFuncB type="table" tableValues="0.1 0.5 0.9"/>
                  </feComponentTransfer>
                </filter>
                <filter id="linBlendMerge" x="0" y="0" width="100%" height="100%">
                  <feFlood flood-color="#8040c0" flood-opacity="0.7" result="f"/>
                  <feBlend in="SourceGraphic" in2="f" mode="multiply" result="b"/>
                  <feComposite in="b" in2="SourceGraphic" operator="over"/>
                </filter>
                <filter id="turb" x="0" y="0" width="100%" height="100%">
                  <feTurbulence type="fractalNoise" baseFrequency="0.08 0.12" numOctaves="3" seed="7" stitchTiles="stitch"/>
                </filter>
                <filter id="turbAbs" color-interpolation-filters="sRGB" x="0" y="0" width="100%" height="100%">
                  <feTurbulence type="turbulence" baseFrequency="0.1" numOctaves="2" seed="11"/>
                </filter>
                <filter id="disp" x="0" y="0" width="100%" height="100%">
                  <feTurbulence type="turbulence" baseFrequency="0.06" numOctaves="2" seed="3" result="noise"/>
                  <feDisplacementMap in="SourceGraphic" in2="noise" scale="6" xChannelSelector="R" yChannelSelector="G"/>
                </filter>
                <filter id="conv" x="0" y="0" width="100%" height="100%">
                  <feConvolveMatrix order="3" kernelMatrix="0 -1 0 -1 5 -1 0 -1 0" edgeMode="duplicate" preserveAlpha="true"/>
                </filter>
                <filter id="diffLight" x="0" y="0" width="100%" height="100%">
                  <feGaussianBlur in="SourceAlpha" stdDeviation="2" result="blur"/>
                  <feDiffuseLighting in="blur" surfaceScale="4" diffuseConstant="1.2" lighting-color="#ffd090">
                    <feDistantLight azimuth="45" elevation="50"/>
                  </feDiffuseLighting>
                </filter>
                <filter id="specLight" x="0" y="0" width="100%" height="100%">
                  <feGaussianBlur in="SourceAlpha" stdDeviation="2" result="blur"/>
                  <feSpecularLighting in="blur" surfaceScale="5" specularConstant="1.0" specularExponent="16" lighting-color="#ffffff">
                    <fePointLight x="140" y="64" z="30"/>
                  </feSpecularLighting>
                </filter>
                <filter id="tile" filterUnits="userSpaceOnUse" x="0" y="64" width="32" height="32" color-interpolation-filters="sRGB">
                  <feOffset in="SourceGraphic" x="0" y="64" width="8" height="8" result="cell"/>
                  <feTile in="cell"/>
                </filter>
              </defs>
              <rect x="4" y="4" width="24" height="24" fill="#d06030" filter="url(#linBlurShadow)"/>
              <rect x="36" y="4" width="24" height="24" fill="#806040" filter="url(#linTransfer)"/>
              <rect x="68" y="4" width="24" height="24" fill="#c08040" fill-opacity="0.7" filter="url(#linBlendMerge)"/>
              <rect x="100" y="4" width="24" height="24" fill="#000000" filter="url(#turb)"/>
              <rect x="132" y="4" width="24" height="24" fill="#000000" filter="url(#turbAbs)"/>
              <g filter="url(#disp)">
                <rect x="4" y="36" width="12" height="24" fill="#e03030"/>
                <rect x="16" y="36" width="12" height="24" fill="#3060e0"/>
              </g>
              <g filter="url(#conv)">
                <rect x="36" y="36" width="24" height="24" fill="#609040"/>
                <rect x="42" y="42" width="12" height="12" fill="#e0a020"/>
              </g>
              <circle cx="80" cy="48" r="10" fill="#ffffff" filter="url(#diffLight)"/>
              <circle cx="144" cy="48" r="10" fill="#ffffff" filter="url(#specLight)"/>
              <rect x="0" y="64" width="4" height="4" fill="#ff0000" filter="url(#tile)"/>
            </svg>
        """.trimIndent().encodeToByteArray()

        val document = assertNotNull(parseSvgDocument(svg))
        val beforeExecs = platformSvgFilterExecutions
        val accelerated = assertNotNull(
            document.render(SvgRenderOptions { maxRasterScale = 1f; softwareFiltering = false }),
        ).bitmap.toPixelMap()
        val afterExecs = platformSvgFilterExecutions
        assertEquals(
            10,
            afterExecs - beforeExecs,
            "All 10 SVG filters (linearRGB + turbulence/displacement/convolve/lighting/tile) must execute on Skia GPU/SkSL path without CPU fallback",
        )
        val software = assertNotNull(
            document.render(SvgRenderOptions { maxRasterScale = 1f; softwareFiltering = true }),
        ).bitmap.toPixelMap()

        // Verify tight interior parity on linearRGB componentTransfer, blend/merge, turbulence, convolve, and tile.
        for ((label, pt) in listOf(
            "linTransfer" to (48 to 16),
            "linBlendMerge" to (80 to 16),
            "turb" to (112 to 16),
            "turbAbs" to (144 to 16),
            "convCenter" to (48 to 48),
            "tile" to (18 to 82),
        )) {
            val a = accelerated[pt.first, pt.second].toArgb()
            val s = software[pt.first, pt.second].toArgb()
            for (shift in listOf(24, 16, 8, 0)) {
                val diff = abs(((a ushr shift) and 0xff) - ((s ushr shift) and 0xff))
                assertTrue(
                    diff <= 3,
                    "$label at $pt shift=$shift diff=$diff (accel=${a.toUInt().toString(16)}, sw=${s.toUInt().toString(16)})",
                )
            }
        }

        // Verify diffuse and specular lighting regions are visibly lit and track software reference closely.
        var maxLightDiff = 0
        var litDiffusePixels = 0
        var litSpecularPixels = 0
        for (y in 36 until 60) {
            for (x in 68 until 92) {
                val a = accelerated[x, y].toArgb()
                val s = software[x, y].toArgb()
                if (((a ushr 16) and 0xff) > 40) litDiffusePixels++
                for (shift in listOf(24, 16, 8, 0)) {
                    maxLightDiff = maxOf(maxLightDiff, abs(((a ushr shift) and 0xff) - ((s ushr shift) and 0xff)))
                }
            }
            for (x in 132 until 156) {
                val a = accelerated[x, y].toArgb()
                val s = software[x, y].toArgb()
                if (((a ushr 24) and 0xff) > 20) litSpecularPixels++
                for (shift in listOf(24, 16, 8, 0)) {
                    maxLightDiff = maxOf(maxLightDiff, abs(((a ushr shift) and 0xff) - ((s ushr shift) and 0xff)))
                }
            }
        }
        assertTrue(litDiffusePixels > 100, "Expected lit diffuse pixels, got $litDiffusePixels")
        assertTrue(litSpecularPixels > 20, "Expected lit specular pixels, got $litSpecularPixels")
        assertTrue(maxLightDiff <= 24, "Expected lighting GPU/CPU parity within 24/255 (blur kernel difference), got $maxLightDiff")
    }

    @Test
    fun displayListCacheReusesRecordingsSafelyAcrossPanZoomAndOptions() = svgRasterTest {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="40" height="40" viewBox="0 0 40 40">
              <style>
                .bg { fill: #2563eb; }
                @media (prefers-color-scheme: dark) {
                  .bg { fill: #f97316; }
                }
              </style>
              <defs>
                <filter id="turb" x="0" y="0" width="100%" height="100%">
                  <feTurbulence type="fractalNoise" baseFrequency="0.1" numOctaves="2" seed="5"/>
                </filter>
              </defs>
              <a href="#action">
                <rect class="bg" x="2" y="2" width="18" height="18"/>
              </a>
              <rect x="22" y="22" width="14" height="14" filter="url(#turb)"/>
            </svg>
        """.trimIndent().encodeToByteArray()

        val document = assertNotNull(parseSvgDocument(svg))
        val lightOpts = SvgRenderOptions { darkMode = false }
        val darkOpts = SvgRenderOptions { darkMode = true }

        // First draw records into display list (cache miss).
        val firstBitmap = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)
        val firstLinks = assertIs<SvgResult.Success<List<SvgLinkRegion>>>(
            document.drawResult(firstBitmap.newCanvas().asComposeCanvas(), Size(40f, 40f), lightOpts),
        ).value
        assertEquals(0, document.displayListCacheHits)
        assertEquals(1, firstLinks.size)
        assertEquals("#action", firstLinks.single().href)

        // Second draw with same options hits cached SkPicture and reproduces exact pixels & link regions.
        val secondBitmap = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)
        val secondLinks = assertIs<SvgResult.Success<List<SvgLinkRegion>>>(
            document.drawResult(secondBitmap.newCanvas().asComposeCanvas(), Size(40f, 40f), lightOpts),
        ).value
        assertEquals(1, document.displayListCacheHits)
        assertEquals(firstLinks, secondLinks)

        val firstPixels = firstBitmap.asImageBitmap().toPixelMap()
        val secondPixels = secondBitmap.asImageBitmap().toPixelMap()
        for (y in 0 until 40) {
            for (x in 0 until 40) {
                assertEquals(
                    firstPixels[x, y].toArgb(),
                    secondPixels[x, y].toArgb(),
                    "Cached display list replay differed at ($x,$y)",
                )
            }
        }

        // Replay under an outer pan + zoom Compose Canvas transform stays vector-sharp at the transformed position.
        val zoomedBitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        val zoomedCanvas = zoomedBitmap.newCanvas().asComposeCanvas()
        zoomedCanvas.save()
        zoomedCanvas.translate(10f, 15f)
        zoomedCanvas.scale(2f, 2f)
        assertIs<SvgResult.Success<List<SvgLinkRegion>>>(
            document.drawResult(zoomedCanvas, Size(40f, 40f), lightOpts),
        )
        zoomedCanvas.restore()
        assertEquals(2, document.displayListCacheHits)
        val zoomedPixels = zoomedBitmap.asImageBitmap().toPixelMap()
        // Rect (2..20, 2..20) * 2 + (10, 15) -> (14..50, 19..55)
        assertEquals(0xff2563eb.toInt(), zoomedPixels[24, 30].toArgb())
        assertEquals(0, zoomedPixels[6, 6].toArgb())

        // Different render options (darkMode=true) must record independently and never bleed light colors.
        val darkBitmap = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)
        assertIs<SvgResult.Success<List<SvgLinkRegion>>>(
            document.drawResult(darkBitmap.newCanvas().asComposeCanvas(), Size(40f, 40f), darkOpts),
        )
        val darkPixels = darkBitmap.asImageBitmap().toPixelMap()
        assertEquals(0xfff97316.toInt(), darkPixels[10, 10].toArgb())

        // External callbacks: an SVG that invokes imageResolver must NOT serve stale cached pixels when the resolver changes.
        val extSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="20" height="20">
              <image href="mem://swatch.svg" width="20" height="20"/>
            </svg>
        """.trimIndent().encodeToByteArray()
        val extDoc = assertNotNull(parseSvgDocument(extSvg))
        var currentColor = "#ff0000"
        val resolver = SvgImageResolver {
            SvgImageResource(
                bytes = "<svg xmlns='http://www.w3.org/2000/svg' width='20' height='20'><rect width='20' height='20' fill='$currentColor'/></svg>".encodeToByteArray(),
                mediaType = "image/svg+xml",
            )
        }
        val extOptions = SvgRenderOptions { imageResolver = resolver }

        val ext1 = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
        assertIs<SvgResult.Success<List<SvgLinkRegion>>>(
            extDoc.drawResult(ext1.newCanvas().asComposeCanvas(), Size(20f, 20f), extOptions),
        )
        assertEquals(0xffff0000.toInt(), ext1.asImageBitmap().toPixelMap()[10, 10].toArgb())

        currentColor = "#00ff00"
        val ext2 = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
        assertIs<SvgResult.Success<List<SvgLinkRegion>>>(
            extDoc.drawResult(ext2.newCanvas().asComposeCanvas(), Size(20f, 20f), extOptions),
        )
        assertEquals(0, extDoc.displayListCacheHits, "External-callback renders must not cache stale output")
        assertEquals(0xff00ff00.toInt(), ext2.asImageBitmap().toPixelMap()[10, 10].toArgb())
    }
}
