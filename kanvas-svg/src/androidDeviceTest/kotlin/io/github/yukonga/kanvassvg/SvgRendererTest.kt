package io.github.yukonga.kanvassvg

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.Base64
import androidx.compose.ui.graphics.asAndroidBitmap
import io.github.yukonga.kanvassvg.graphics.Bitmap as FilterBitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SvgRendererTest {
    @Test
    fun viewBoxAlignsSharedGeometryInEachSymbolViewport() = render(
        """
        <defs><symbol id="box" viewBox="0 0 10 10"><rect width="10" height="10" fill="currentColor"/></symbol></defs>
        <use href="#box" x="4" y="3" width="30" height="20" color="blue"/>
        <use href="#box" x="40" y="3" width="20" height="20" color="red"/>
        """,
    ) { bitmap ->
        assertEquals(Color.TRANSPARENT, bitmap.at(7, 12))
        assertEquals(Color.BLUE, bitmap.at(12, 12))
        assertEquals(Color.TRANSPARENT, bitmap.at(31, 12))
        assertEquals(Color.RED, bitmap.at(45, 12))
    }

    @Test
    fun cssSpecificityAndImportanceApplyBeforeInheritedPaint() = render(
        """
        <style>
          .row > rect { fill: green; }
          .row > rect.paint[data-tone='ink'] { fill: currentColor !important; }
          #first { fill: yellow; }
          #first + rect { fill: blue; }
        </style>
        <g class="row" color="rebeccapurple">
          <rect id="first" class="paint" data-tone="ink" width="16" height="16" style="fill: red"/>
          <rect x="20" width="16" height="16" fill="red"/>
        </g>
        """,
    ) { bitmap ->
        assertEquals(0xff663399.toInt(), bitmap.at(8, 8))
        assertEquals(Color.BLUE, bitmap.at(26, 8))
    }

    @Test
    fun aGradientReferenceInheritsTheSourceStops() = render(
        // SVG 1.1 test suite pservers-grad-01-b, reduced to the two paint servers and rectangles.
        """
        <defs xmlns:xlink="http://www.w3.org/1999/xlink">
          <linearGradient id="source"><stop offset="0" stop-color="blue"/><stop offset="1" stop-color="lime"/></linearGradient>
          <linearGradient id="copy" xlink:href="#source"/>
        </defs>
        <rect width="64" height="16" fill="url(#source)"/>
        <rect y="20" width="64" height="16" fill="url(#copy)"/>
        """,
    ) { bitmap ->
        val left = bitmap.at(4, 8)
        val right = bitmap.at(60, 8)
        assertTrue(Color.blue(left) > 200 && Color.green(left) < 55)
        assertTrue(Color.blue(right) < 55 && Color.green(right) > 200)
        assertEquals(left, bitmap.at(4, 28))
        assertEquals(right, bitmap.at(60, 28))
    }

    @Test
    fun coincidentRadialGradientLeavesBothSidesOfTheCircleUnpainted() = render(
        """
        <radialGradient id="ink" gradientUnits="userSpaceOnUse" cx="8" cy="8" r="4" fr="4">
          <stop stop-color="red"/><stop offset="1" stop-color="blue"/>
        </radialGradient>
        <rect width="16" height="16" fill="url(#ink) orange"/>
        """,
    ) { bitmap ->
        assertEquals(Color.TRANSPARENT, bitmap.at(8, 8))
        assertEquals(Color.TRANSPARENT, bitmap.at(1, 1))
    }

    @Test
    fun textPathPositionsGlyphsAtTheReferencedOffset() = render(
        """
        <defs><path id="baseline" d="M 8 28 H 56"/></defs>
        <text font-size="16" fill="blue" font-family="monospace">
          <textPath href="#baseline" startOffset="50%">III</textPath>
        </text>
        """,
    ) { bitmap ->
        fun painted(left: Int, right: Int): Boolean = (left until right).any { x ->
            (12 until 28).any { y -> Color.alpha(bitmap.at(x, y)) > 127 }
        }
        assertTrue(!painted(8, 31))
        assertTrue(painted(32, 55))
    }

    @Test
    fun cssTransformOverridesGradientAndPatternAliases() = render(
        """
        <style>#gradient, #pattern { transform: translateX(25%) }</style>
        <defs>
          <linearGradient id="gradient" gradientTransform="translate(-.25 0)">
            <stop offset=".25" stop-color="lime"/><stop offset=".25" stop-color="blue"/>
          </linearGradient>
          <pattern id="pattern" width=".5" height="1" patternTransform="none" patternContentUnits="objectBoundingBox">
            <rect width=".125" height="1" fill="lime"/>
          </pattern>
        </defs>
        <rect width="16" height="8" fill="url(#gradient)"/>
        <rect x="3" y="8" width="16" height="8" fill="url(#pattern)"/>
        """,
    ) { bitmap ->
        assertEquals(Color.GREEN, bitmap.at(6, 4))
        assertEquals(Color.BLUE, bitmap.at(9, 4))
        assertEquals(Color.TRANSPARENT, bitmap.at(4, 12))
        assertEquals(Color.GREEN, bitmap.at(8, 12))
    }

    @Test
    fun patternGeometryIsRelativeToItsTileOrigin() = render(
        """
        <defs>
          <pattern id="template">
            <rect x="4" y="1" width="7" height="6"/>
          </pattern>
          <pattern id="tiles" href="#template" fill="blue" patternUnits="userSpaceOnUse" x="10" y="3" width="16" height="8"/>
          <pattern id="large" patternUnits="userSpaceOnUse" width="64" height="64">
            <rect width="64" height="64" fill="red"/>
          </pattern>
        </defs>
        <rect width="64" height="40" fill="url(#tiles)"/>
        ${(0..12).joinToString("") { """<rect x="$it" y="30" width="1" height="2" fill="url(#large)"/>""" }}
        """,
    ) { bitmap ->
        assertEquals(Color.TRANSPARENT, bitmap.at(12, 6))
        assertEquals(Color.BLUE, bitmap.at(16, 6))
        assertEquals(Color.BLUE, bitmap.at(32, 14))
        assertEquals(Color.RED, bitmap.at(12, 31))
    }

    @Test
    fun markerEndFollowsTheTangentOfACompactArc() = render(
        """
        <defs>
          <marker id="arrow" markerUnits="userSpaceOnUse" markerWidth="8" markerHeight="8"
                  refX="0" refY="4" orient="auto" viewBox="0 0 8 8">
            <rect width="8" height="8" fill="red"/>
          </marker>
        </defs>
        <path d="M10 20 A10 10 0 0140 20" fill="none" stroke="blue" marker-end="url(#arrow)"/>
        """,
    ) { bitmap ->
        assertEquals(Color.RED, bitmap.at(40, 24))
        assertEquals(Color.TRANSPARENT, bitmap.at(45, 20))
        assertEquals(Color.BLUE, bitmap.at(25, 5))
    }

    @Test
    fun filtersFeedNamedResultsBeforeMaskAndGroupOpacity() = render(
        """
        <defs>
          <filter id="shift" filterUnits="userSpaceOnUse" x="0" y="0" width="64" height="40">
            <feOffset in="SourceAlpha" dx="12" dy="3" x="16" y="7" width="16" height="16" result="shifted"/>
            <feFlood flood-color="blue" result="ink"/>
            <feComposite in="ink" in2="shifted" operator="in"/>
          </filter>
          <filter id="degenerate"><feFlood flood-color="blue"/></filter>
          <mask id="axes" maskContentUnits="objectBoundingBox"><rect width="1" height="1" fill="white"/></mask>
          <mask id="half" maskUnits="userSpaceOnUse" x="0" y="0" width="64" height="40">
            <rect width="23" height="40" fill="white"/>
          </mask>
        </defs>
        <g opacity=".5" mask="url(#half)">
          <rect x="4" y="4" width="16" height="16" filter="url(#shift)" fill="red"/>
        </g>
        <path d="M34 16h24" stroke="red" stroke-width="2" filter="url(#degenerate)"/>
        <g mask="url(#axes)">
          <path d="M36 29h20" stroke="blue" stroke-width="2"/>
          <path d="M44 24v12" stroke="blue" stroke-width="2"/>
        </g>
        """,
    ) { bitmap ->
        assertEquals(Color.TRANSPARENT, bitmap.at(8, 9))
        val pixel = bitmap.at(19, 10)
        assertTrue(Color.alpha(pixel) in 126..129)
        assertEquals(255, Color.blue(pixel))
        assertEquals(Color.TRANSPARENT, bitmap.at(29, 10))
        assertEquals(Color.RED, bitmap.at(40, 16))
        assertEquals(Color.BLUE, bitmap.at(54, 29))
        assertEquals(Color.BLUE, bitmap.at(44, 33))
    }

    @Test
    fun filterWorkLimitAccumulatesAcrossGraphs() {
        val document = parseSvg(
            """<svg><filter id="f"><feFlood flood-color="red"/></filter></svg>""".encodeToByteArray(), SvgInput.Readme,
        )
        val node = checkNotNull(document.ids["f"])
        val styles = SvgStyles(document.root)
        val source = FilterBitmap.createBitmap(8, 8, FilterBitmap.Config.ARGB_8888)
        val budget = SvgFilterBudget(127)
        fun filter() = svgFilter(node, source, 1f, 1f, { styles.resolve(it) }, budget)
        try {
            val first = filter()
            try {
                assertEquals(Color.RED, first.native.getPixel(4, 4))
            } finally {
                first.recycle()
            }
            assertThrows(IllegalArgumentException::class.java) { filter().recycle() }
        } finally {
            source.recycle()
        }
    }

    @Test
    fun translucentChartBarsStayWithinBudgetAndOverlappingPaintsCompositeOnce() = render(
        buildString {
            repeat(36) { bar ->
                append("""<rect x="${bar % 6 * 8}" y="${bar / 6 * 4}" width="5" height="3" fill="blue" opacity=".5"/>""")
            }
            append("""<rect x="10" y="27" width="14" height="10" fill="red" stroke="blue" stroke-width="4" opacity=".5"/>""")
        },
        SvgInput.Readme,
    ) { bitmap ->
        assertEquals(128, Color.alpha(bitmap.at(42, 21)))
        val overlap = bitmap.at(11, 31)
        assertEquals(128, Color.alpha(overlap))
        assertEquals(255, Color.blue(overlap))
    }

    @Test
    fun duplicateIdsResolveToTheFirstElementInDocumentOrder() = render(
        """
        <defs><g xml:id="badge">
          <rect id="badge" fill="blue" width="8" height="8"/>
          <rect x="10" fill="red" width="8" height="8"/>
        </g><rect id="badge" fill="green" width="20" height="8"/></defs>
        <use href="#badge" x="5"/>
        """,
        SvgInput.Readme,
    ) { bitmap ->
        assertEquals(Color.BLUE, bitmap.at(8, 4))
        assertEquals(Color.RED, bitmap.at(18, 4))
    }

    @Test
    fun renderSvgImageRespectsTheRasterSideLimit() {
        val bytes = """<svg width="1460" height="730"><rect width="1460" height="730" fill="blue"/></svg>""".encodeToByteArray()
        val parseOptions = SvgParseOptions { maxBytes = 4096; input = SvgInput.Readme }
        val bitmap = checkNotNull(renderSvgImage(
            bytes,
            parseOptions,
            SvgRenderOptions { maxLayoutSide = 8192; maxRasterSide = 192 },
        )).bitmap.asAndroidBitmap()
        try {
            assertEquals(192, bitmap.width)
            assertEquals(96, bitmap.height)
            assertEquals(Color.BLUE, bitmap.getPixel(96, 48))
        } finally {
            bitmap.recycle()
        }
        assertThrows(IllegalArgumentException::class.java) {
            SvgRenderOptions { maxLayoutSide = 8192; maxRasterSide = 0 }
        }
    }

    @Test
    fun renderSvgImageWrapsTheAndroidRaster() {
        val bytes = "<svg width='24' viewBox='0 0 12 6'><rect width='12' height='6' fill='blue'/></svg>".encodeToByteArray()
        val result = checkNotNull(renderSvgImage(
            bytes,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = 12 },
        ))
        val bitmap = result.bitmap.asAndroidBitmap()
        try {
            assertEquals(24, result.width)
            assertEquals(12, result.height)
            assertEquals(12, bitmap.width)
            assertEquals(6, bitmap.height)
            assertEquals(Color.BLUE, bitmap.getPixel(6, 3))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun anEmbeddedSvgUsesTheImageViewportAndAnIsolatedStyleTree() {
        val icon = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 5 10"><rect width="5" height="10"/></svg>"""
        val encoded = Base64.encodeToString(icon.encodeToByteArray(), Base64.NO_WRAP)
        render(
            """<g fill="red"><image href="data:image/svg+xml;base64,$encoded" x="10" width="20" height="20"/></g>""",
        ) { bitmap ->
            assertEquals(Color.TRANSPARENT, bitmap.at(12, 10))
            assertEquals(Color.BLACK, bitmap.at(20, 10))
            assertEquals(Color.TRANSPARENT, bitmap.at(28, 10))
        }
    }

    @Test
    fun cssEffectsComposeOnAndroid() = render("""
        <rect width="16" height="8" fill="magenta" style="
            filter: invert(1); clip-path: inset(0 4px 0 0);
            mask-image: linear-gradient(white, white), linear-gradient(black, black);
            mask-mode: alpha, alpha; mask-composite: intersect"/>
    """) { bitmap ->
        assertEquals(Color.GREEN, bitmap.at(5, 4))
        assertEquals(Color.TRANSPARENT, bitmap.at(14, 4))
    }

    @Test
    fun nearestImageSamplingKeepsAdjacentColorsSeparateOnAndroid() = render("""
        <image width="8" height="4" image-rendering="pixelated"
            href="data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAIAAAABCAIAAAB7QOjdAAAADUlEQVR4nGP4zwAE/wEHAAH/4iOeWQAAAABJRU5ErkJggg=="/>
    """) { bitmap ->
        assertEquals(Color.RED, bitmap.getPixel(7, 4))
        assertEquals(Color.BLUE, bitmap.getPixel(8, 4))
    }

    @Test
    fun readmeRejectsReferenceCyclesAndGeneralOnlyElements() {
        assertNull(decode("""<g id="cycle"><use href="#cycle"/></g>""", SvgInput.Readme))
        assertNull(decode("""<g id="cycle"><g id="cycle"/><use href="#cycle"/></g>""", SvgInput.Readme))
        assertNull(decode("""<g xml:id="cycle"><use href="#cycle"/></g>""", SvgInput.Readme))
        assertNull(decode("""<style>rect { fill: red; }</style><rect width="4" height="4"/>""", SvgInput.Readme))
        assertNull(decode("""<use href="https://example.org/icon.svg#shape"/>""", SvgInput.Readme))
    }

    @Test
    fun singleIntrinsicDimensionUsesTheViewBoxRatio() {
        val viewBox = "viewBox=\"0 0 40 20\""
        val parseOptions = SvgParseOptions { maxBytes = 4096; input = SvgInput.Readme }
        val renderOptions = SvgRenderOptions { maxLayoutSide = 512; maxRasterSide = 256 }
        fun checkSize(attributes: String, width: Int, height: Int) {
            val svg = """<svg $attributes><rect width="100%" height="100%" fill="blue"/></svg>"""
            val result = checkNotNull(renderSvgImage(svg.encodeToByteArray(), parseOptions, renderOptions))
            val bitmap = result.bitmap.asAndroidBitmap()
            try {
                assertEquals(width, result.width)
                assertEquals(height, result.height)
                assertEquals(Color.BLUE, bitmap.getPixel(0, 0))
            } finally {
                bitmap.recycle()
            }
        }
        checkSize("width=\"80\" $viewBox", 80, 40)
        checkSize("height=\"40\" $viewBox", 80, 40)
        checkSize("width=\"80\"", 80, 150)
        for (malformed in listOf("0 0 40", "0 0 -40 20")) {
            val svg = """<svg width="80" height="40" viewBox="$malformed"><rect width="80" height="40"/></svg>"""
            assertNull(renderSvgImage(svg.encodeToByteArray(), parseOptions, renderOptions))
        }
    }

    @Test
    fun smallTranslucentGroupsDoNotUseFullCanvasLayers() {
        val svg = buildString {
            append("""<svg width="768" height="768">""")
            repeat(24) { index ->
                append("""<g opacity=".5" transform="translate(${index * 16} 20)">
                    <rect x="2" y="2" width="10" height="10" fill="red" stroke="blue" stroke-width="4"/>
                    <circle cx="7" cy="7" r="2" fill="red"/>
                    </g>""")
            }
            append("</svg>")
        }
        val bitmap = checkNotNull(renderSvgImage(
            svg.encodeToByteArray(),
            SvgParseOptions { maxBytes = 65_536; input = SvgInput.Readme },
            SvgRenderOptions { maxLayoutSide = 8192; maxRasterSide = 1536 },
        )).bitmap.asAndroidBitmap()
        try {
            assertEquals(Color.argb(128, 0, 0, 255), bitmap.at(23 * 16 + 1, 26))
            assertEquals(Color.argb(128, 255, 0, 0), bitmap.at(23 * 16 + 7, 27))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun textSpanOpacityCompositesOverlappingChildrenAndKeepsDecorations() = render(
        """
        <text y="23" font-size="20" font-family="monospace">
          <tspan x="2" opacity="0">M</tspan>
          <tspan opacity=".5"><tspan x="17" fill="red">M</tspan><tspan x="17" fill="blue">M</tspan></tspan>
          <tspan x="34" text-decoration="underline">I I</tspan>
        </text>
        """,
        SvgInput.Readme,
    ) { bitmap ->
        fun alphas(xs: IntRange, ys: IntRange) = ys.flatMap { y -> xs.map { x -> Color.alpha(bitmap.at(x, y)) } }
        assertEquals(0, alphas(2..14, 4..25).max())
        assertEquals(128, alphas(17..30, 4..25).max())
        assertTrue(alphas(46..53, 23..26).any { it > 96 })
    }

    @Test
    fun reversedOpenTextPathRejectsGlyphMidpointsBeforeTheStart() {
        for ((offset, visible) in listOf("-3" to true, "-3.0000002" to false)) {
            render("""
                <text font-size="8"><textPath path="M10 12H34" side="right" startOffset="$offset"
                    textLength="6" lengthAdjust="spacingAndGlyphs">H</textPath></text>
            """) { bitmap ->
                val hasInk = (0 until bitmap.height).any { y ->
                    (0 until bitmap.width).any { x -> Color.alpha(bitmap.getPixel(x, y)) > 0 }
                }
                assertEquals("startOffset=$offset", visible, hasInk)
            }
        }
    }

    @Test
    fun zeroLengthSecondSubpathPreventsTextPathWrapping() {
        val loop = "M4 20H28V12H4Z"
        for (reference in listOf(false, true)) {
            for ((path, visible) in listOf(loop to true, "$loop M30 10H30Z" to false)) {
                val definition = if (reference) """<defs><path id="track" d="$path"/></defs>""" else ""
                val source = if (reference) "href='#track'" else "path='$path'"
                render("""
                    $definition
                    <text font-size="6"><textPath $source side="right" startOffset="76">H</textPath></text>
                """) { bitmap ->
                    val hasInk = (0 until bitmap.height).any { y ->
                        (0 until bitmap.width).any { x -> Color.alpha(bitmap.getPixel(x, y)) > 0 }
                    }
                    assertEquals("reference=$reference, path=$path", visible, hasInk)
                }
            }
        }
    }

    @Test
    fun stretchedTextPathBendsTheVectorOutline() {
        fun draw(path: String, method: String, check: (Bitmap) -> Unit) = render(
            """<text font-size="16"><textPath path="$path" startOffset="6" method="$method">H</textPath></text>""",
            assertions = check,
        )
        draw("M2 25H50", "align") { aligned ->
            draw("M2 25H50", "stretch") { stretched ->
                assertTrue((0 until aligned.height).any { y ->
                    (0 until aligned.width).any { x -> Color.alpha(aligned.getPixel(x, y)) > 0 }
                })
                for (y in 0 until aligned.height) for (x in 0 until aligned.width) {
                    val expected = Color.alpha(aligned.getPixel(x, y))
                    val actual = Color.alpha(stretched.getPixel(x, y))
                    assertTrue("Pixel ($x, $y): expected alpha $expected, actual $actual",
                        kotlin.math.abs(expected - actual) <= 8)
                }
            }
        }
        draw("M2 25Q25 1 50 25", "align") { aligned ->
            draw("M2 25Q25 1 50 25", "stretch") { stretched ->
                assertTrue((0 until stretched.height).any { y ->
                    (0 until stretched.width).any { x ->
                        val pixel = stretched.getPixel(x, y)
                        Color.alpha(pixel) > 0 && pixel != aligned.getPixel(x, y)
                    }
                })
            }
        }
    }

    @Test
    fun wordSpacingAppliesOnceToOrdinaryAndNonbreakingSpaces() {
        for (separator in listOf("&#32;", "&#160;")) {
            render("""<text x="2" y="23" font-size="16" font-family="monospace" word-spacing="5px">H${separator}H</text>""") { actual ->
                render("""<text x="2" y="23" font-size="16" font-family="monospace">H$separator<tspan dx="5">H</tspan></text>""") { expected ->
                    assertTrue((22..39).any { x -> (8..23).any { y -> Color.alpha(expected.at(x, y)) > 0 } })
                    for (y in 0 until expected.height) for (x in 0 until expected.width) {
                        val delta = Color.alpha(actual.getPixel(x, y)) - Color.alpha(expected.getPixel(x, y))
                        assertTrue("$separator at ($x,$y): alpha difference $delta", kotlin.math.abs(delta) <= 8)
                    }
                }
            }
        }
    }

    @Test
    fun textLengthKeepsArabicJoiningAndColorEmojiDraws() {
        val arabic = "السلام"
        val font = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, 400, false)
            textSize = 30f
        }
        val natural = font.measureText(arabic)
        fun badge(length: String) = checkNotNull(renderSvgImage(
            """<svg width="180" height="48"><text x="8" y="35" direction="rtl" text-anchor="end" font-size="30" $length>$arabic</text>
                <text x="125" y="35" font-size="28">&#x1F600;</text></svg>""".encodeToByteArray(),
            SvgParseOptions { maxBytes = 4096; input = SvgInput.Readme },
            SvgRenderOptions { maxLayoutSide = 512; maxRasterSide = 512 },
        )).bitmap.asAndroidBitmap()
        val naturalBadge = badge("")
        val spacedBadge = badge("textLength=\"$natural\"")
        try {
            var intersection = 0
            var union = 0
            var colorfulPixels = 0
            for (y in 0 until spacedBadge.height) {
                for (x in 0 until 115 * 2) {
                    val a = Color.alpha(naturalBadge.getPixel(x, y)) >= 128
                    val b = Color.alpha(spacedBadge.getPixel(x, y)) >= 128
                    if (a || b) union++
                    if (a && b) intersection++
                }
                for (x in 125 * 2 until spacedBadge.width) {
                    val color = spacedBadge.getPixel(x, y)
                    if (Color.alpha(color) >= 128 && Color.red(color) > Color.blue(color) + 40) colorfulPixels++
                }
            }
            assertTrue("Arabic glyph coverage $intersection/$union", union > 100 && intersection > union * 0.72f)
            assertTrue("Expected visible color emoji pixels", colorfulPixels > 100)
        } finally {
            naturalBadge.recycle()
            spacedBadge.recycle()
        }
    }

    @Test
    fun contextualGlyphClipUsesTheSameCoverageAsPaintedText() {
        fun raster(body: String) = checkNotNull(renderSvgImage(
            """<svg width="128" height="64">$body</svg>""".encodeToByteArray(),
            SvgParseOptions { maxBytes = 8192; input = SvgInput.Readme },
            SvgRenderOptions { maxLayoutSide = 512; maxRasterSide = 256 },
        )).bitmap.asAndroidBitmap()
        val letters = """x="6" y="43" direction="rtl" text-anchor="end" font-size="30" textLength="80" """
        val reference = raster("""<text $letters>السلام</text>""")
        val clipped = raster(
            """
            <defs>
              <text id="glyphs" $letters fill="none" opacity=".1" text-decoration="underline">السلام</text>
              <clipPath id="left"><rect width="50" height="64"/></clipPath>
              <clipPath id="letters"><use href="#glyphs" clip-path="url(#left)"/></clipPath>
              <clipPath id="shape" clipPathUnits="objectBoundingBox">
                <rect width="128" height="64" transform="scale(.0078125 .015625)" clip-path="url(#letters)"/>
                <rect x="94" y="8" width="10" height="10" transform="scale(.0078125 .015625)"/>
              </clipPath>
            </defs>
            <rect x="114" y="6" width="8" height="8" fill="red"/>
            <g clip-path="url(#shape)">
              <rect width="128" height="64" fill="blue"/>
              <rect width="128" height="64" fill="#008000"/>
            </g>
            """,
        )
        try {
            var intersection = 0
            var union = 0
            for (y in 0 until clipped.height) {
                for (x in 0 until 92 * 2) {
                    val expected = x < 50 * 2 && Color.alpha(reference.getPixel(x, y)) >= 128
                    val actual = Color.alpha(clipped.getPixel(x, y)) >= 128
                    if (expected && actual) intersection++
                    if (expected || actual) union++
                }
            }
            assertTrue("Clipped glyph coverage $intersection/$union", union > 100 && intersection > union * .95f)
            assertEquals(0xff008000.toInt(), clipped.at(99, 13))
            assertEquals(Color.TRANSPARENT, clipped.at(107, 13))
            assertEquals(Color.RED, clipped.at(118, 10))
        } finally {
            clipped.recycle()
            reference.recycle()
        }
    }

    @Test
    fun viewportClipInsetsAndNonScalingStrokeRemainEffectiveUnderTransforms() = render(
        """
        <svg x="4" y="4" width="28" height="16" overflow="hidden" clip="rect(1px, 18px, 14px, 3px)">
          <rect width="28" height="16" fill="red"/>
        </svg>
        <g transform="translate(34 24) scale(4)">
          <path d="M0 0h6" stroke="blue" stroke-width="3" vector-effect="non-scaling-stroke"/>
        </g>
        """,
        SvgInput.Readme,
    ) { bitmap ->
        assertEquals(Color.RED, bitmap.at(8, 6))
        assertEquals(Color.TRANSPARENT, bitmap.at(5, 6))
        assertEquals(Color.TRANSPARENT, bitmap.at(23, 6))
        assertEquals(Color.TRANSPARENT, bitmap.at(8, 18))
        assertEquals(Color.BLUE, bitmap.at(44, 24))
        assertEquals(Color.TRANSPARENT, bitmap.at(44, 27))
    }

    @Test
    fun malformedPathKeepsCompletedSegmentsAndOtherShapes() = render(
        """<path fill="blue" d="M2 2 h12 v12 h-12 Z L30 M40 2 h12 v12 Z"/>
            <rect x="22" y="2" width="12" height="12" fill="red"/>""",
        SvgInput.Readme,
    ) { bitmap ->
        assertEquals(Color.BLUE, bitmap.at(6, 6))
        assertEquals(Color.RED, bitmap.at(25, 6))
        assertEquals(Color.TRANSPARENT, bitmap.at(46, 6))
    }

    @Test
    fun inheritedDashLengthsUseTheDeclaringFontAndViewportPercentages() = render(
        """
        <g font-size="10" stroke="blue" stroke-width="2" stroke-dasharray="1em, 10%">
          <path font-size="20" d="M2 10 H62"/>
        </g>
        """,
        SvgInput.Readme,
    ) { bitmap ->
        assertEquals(Color.BLUE, bitmap.at(8, 10))
        assertEquals(Color.TRANSPARENT, bitmap.at(15, 10))
        assertEquals(Color.BLUE, bitmap.at(20, 10))
    }

    @Test
    fun functionalCssSelectorsMatchSiblingsAndUseArgumentSpecificity() = render(
        """
        <style>
          rect:nth-child(-n + 3):not(:nth-child(even), #untouched) { fill: blue }
          .second, rect:nth-child(2) { fill: green }
          .first { fill: red }
        </style>
        <g><rect class="first" width="8" height="8"/><rect class="second" x="10" width="8" height="8"/>
          <rect x="20" width="8" height="8"/><rect x="30" width="8" height="8"/></g>
        """,
    ) { bitmap ->
        assertEquals(Color.BLUE, bitmap.at(4, 4))
        assertEquals(0xff008000.toInt(), bitmap.at(14, 4))
        assertEquals(Color.BLUE, bitmap.at(24, 4))
        assertEquals(Color.BLACK, bitmap.at(34, 4))
    }

    @Test
    fun linearRgbCompositesAClippedGroupOverItsBackdrop() = render(
        """
        <defs><clipPath id="left"><rect width="4" height="8"/></clipPath></defs>
        <rect width="16" height="8" fill="black"/>
        <g opacity=".5" color-interpolation="linearRGB" clip-path="url(#left)">
          <rect width="6" height="8" fill="white"/>
          <rect x="2" width="6" height="8" fill="white"/>
        </g>
        <rect x="8" width="8" height="8" fill="white" fill-opacity=".5"/>
        """,
    ) { bitmap ->
        assertEquals(0xffbcbcbc.toInt(), bitmap.at(3, 4))
        assertEquals(Color.BLACK, bitmap.at(6, 4))
        assertEquals(0xff808080.toInt(), bitmap.at(12, 4))
    }

    private fun decode(body: String, input: SvgInput = SvgInput.Static): SvgImageRaster? = renderSvgImage(
        """<svg xmlns="http://www.w3.org/2000/svg" width="64" height="40">$body</svg>""".encodeToByteArray(),
        SvgParseOptions {
            this.input = input
            maxBytes = 65_536
        },
        SvgRenderOptions {
            maxLayoutSide = 512
            maxRasterSide = 128
        },
    )

    @Test
    fun inlineSizeWrapsWordsInAnUnstyledRun() {
        render("""
            <text x="2" y="8" font-size="6" style="inline-size: 6px; line-height: calc(1em + 1px)">A B</text>
        """) { actual ->
            render("""
                <text x="2" y="8" font-size="6">A<tspan x="2" y="15">B</tspan></text>
            """) { expected ->
                for (x in 0 until expected.width) for (y in 0 until expected.height) {
                    val expectedAlpha = Color.alpha(expected.getPixel(x, y))
                    val actualAlpha = Color.alpha(actual.getPixel(x, y))
                    assertTrue("Pixel ($x, $y): expected alpha $expectedAlpha, actual $actualAlpha",
                        kotlin.math.abs(expectedAlpha - actualAlpha) <= 8)
                }
            }
        }
    }

    @Test
    fun wrappedTrackingDoesNotConsumeSpaceAtTheEndOfTheLine() {
        for ((spacing, width) in listOf(3 to 14, -1 to 12)) {
            fun draw(content: String, adjustment: String, assertions: (Bitmap) -> Unit) = render("""
                <text x="24" y="12" font-size="5" text-anchor="middle" writing-mode="vertical-rl"
                      text-orientation="upright" inline-size="$width" $adjustment
                      style="white-space: pre-wrap; word-break: break-all; line-height: 9px; letter-spacing: ${spacing}px">$content</text>
            """, assertions = assertions)
            draw("ABCD", "textLength='30' lengthAdjust='spacingAndGlyphs'") { wrapped ->
                draw("AB&#10;CD", "") { expected ->
                    assertTrue((12..17).any { x -> (5..18).any { y -> Color.alpha(expected.at(x, y)) > 128 } })
                    for (y in 0 until expected.height) for (x in 0 until expected.width) {
                        val delta = Color.alpha(wrapped.getPixel(x, y)) - Color.alpha(expected.getPixel(x, y))
                        assertTrue("$spacing, pixel ($x, $y): alpha difference $delta", kotlin.math.abs(delta) <= 8)
                    }
                }
            }
        }
    }

    @Test
    fun uprightTextKeepsWordSpacingAndOnlyAppliesKerningWithinEachColumn() {
        val setup = "x='24' y='12' font-size='5' text-anchor='middle' writing-mode='vertical-rl' text-orientation='upright'"
        fun compare(actual: String, content: String, expected: String, referenceText: String) {
            render("<text $setup $actual>$content</text>") { wrapped ->
                render("<text $setup $expected>$referenceText</text>") { reference ->
                    assertTrue((20..28).any { x -> (4..20).any { y -> Color.alpha(reference.at(x, y)) > 0 } })
                    for (y in 0 until reference.height) for (x in 0 until reference.width) {
                        val delta = Color.alpha(wrapped.getPixel(x, y)) - Color.alpha(reference.getPixel(x, y))
                        assertTrue("$actual ($x,$y): alpha difference $delta", kotlin.math.abs(delta) <= 8)
                    }
                }
            }
        }
        val lines = "style='white-space:pre-line;line-height:9px;word-break:break-all'"
        for (kerning in listOf(3, -2)) {
            val spacing = "letter-spacing='1' kerning='$kerning'"
            compare("$lines $spacing inline-size='${11 + kerning}'", "ABCD", "$lines $spacing", "AB&#10;CD")
        }
        compare("inline-size='15' word-spacing='4' line-height='9px'", "A B", lines, "A&#10;B")
        compare("letter-spacing='3'", "AB", "kerning='3'", "AB")
    }

    @Test
    fun fixedLineHeightKeepsMixedSizesOnTheCentralBaselineGrid() {
        render("""
            <text x="2" y="8" font-size="8" dominant-baseline="central" inline-size="4"
                  style="line-height: 12px">A <tspan font-size="16">B</tspan></text>
        """) { wrapped ->
            render("""
                <text x="2" y="8" font-size="8" dominant-baseline="central">A<tspan x="2" y="20" font-size="16">B</tspan></text>
            """) { expected ->
                assertTrue((2..13).any { x -> (16..24).any { y -> Color.alpha(expected.at(x, y)) > 128 } })
                for (y in 0 until expected.height) for (x in 0 until expected.width) {
                    val delta = Color.alpha(wrapped.getPixel(x, y)) - Color.alpha(expected.getPixel(x, y))
                    assertTrue("Pixel ($x, $y): alpha difference $delta", kotlin.math.abs(delta) <= 8)
                }
            }
        }
    }

    @Test
    fun verticalLrWrapReservesSpaceOnTheShiftedSideOfTheColumn() {
        for (orientation in listOf("upright", "sideways")) {
            val setup = "x='8' y='2' font-size='6' writing-mode='vertical-lr' text-orientation='$orientation'"
            render("""
                <text $setup inline-size="6" style="line-height:8px;white-space:pre-line">A <tspan
                    baseline-shift="3">B</tspan>&#10;C</text>
            """) { wrapped ->
                render("""
                    <text $setup>A<tspan x="16" y="2" baseline-shift="3">B</tspan><tspan x="27" y="2">C</tspan></text>
                """) { expected ->
                    assertTrue((16..23).any { x -> (2..9).any { y -> Color.alpha(expected.at(x, y)) > 0 } })
                    for (y in 0 until expected.height) for (x in 0 until expected.width) {
                        val delta = Color.alpha(wrapped.getPixel(x, y)) - Color.alpha(expected.getPixel(x, y))
                        assertTrue("$orientation, pixel ($x, $y): alpha difference $delta", kotlin.math.abs(delta) <= 8)
                    }
                }
            }
        }
    }

    @Test
    fun verticalInlineSizeMatchesExplicitBreakForAllAnchors() {
        for (mode in listOf("tb-rl", "vertical-rl", "vertical-lr")) for (anchor in listOf("start", "middle", "end")) {
            val secondColumn = if (mode == "vertical-lr") 30..36 else 16..21
            fun draw(style: String, text: String, compare: (Bitmap) -> Unit) = render("""
                <g style="line-height:1.25;writing-mode:$mode" font-size="8">
                    <text x="25" y="8" font-size="6" text-anchor="$anchor" style="$style">$text</text>
                </g>
            """, assertions = compare)
            draw("inline-size:10px", "H HH") { wrapped ->
                draw("white-space:pre-line", "H&#10;HH") { explicit ->
                    assertTrue(secondColumn.any { x -> (0..13).any { y -> Color.alpha(explicit.at(x, y)) > 0 } })
                    for (x in 0 until explicit.width) for (y in 0 until explicit.height) {
                        val expected = Color.alpha(explicit.getPixel(x, y))
                        val actual = Color.alpha(wrapped.getPixel(x, y))
                        assertTrue("$mode $anchor at ($x, $y): expected alpha $expected, actual $actual",
                            kotlin.math.abs(expected - actual) <= 8)
                    }
                }
            }
        }
    }

    @Test
    fun uprightVerticalTextKeepsGlyphsUnrotated() {
        fun compare(text: String, top: Int, centers: String) = render("""
            <text x="20" y="$top" font-size="6" writing-mode="vertical-rl" style="text-orientation: upright">$text</text>
        """) { actual ->
            // Match the single painted outline while positioning each horizontal glyph independently.
            render("""
                <text x="20 20" y="$centers" font-size="6" text-anchor="middle" dominant-baseline="central">$text</text>
            """) { expected ->
                for (x in 0 until expected.width) for (y in 0 until expected.height) {
                    val expectedAlpha = Color.alpha(expected.getPixel(x, y))
                    val actualAlpha = Color.alpha(actual.getPixel(x, y))
                    assertTrue("Pixel ($x, $y): expected alpha $expectedAlpha, actual $actualAlpha",
                        kotlin.math.abs(expectedAlpha - actualAlpha) <= 8)
                }
            }
        }
        compare("A", 1, "4")
        compare("B", 7, "10")
        compare("AB", 1, "4 10")
    }

    @Test
    fun uprightFallbackUsesTheRenderedFontBaseline() {
        val face = Base64.decode("""
            AAEAAAAKAIAAAwAgT1MvMkUORbIAAAEoAAAAYGNtYXAADACBAAABkAAAADRnbHlmJAOi+wAAAcwAAAAaaGVhZGL+Q84AAACs
            AAAANmhoZWEHCgOfAAAA5AAAACRobXR4BGUAAAAAAYgAAAAGbG9jYQANAAAAAAHEAAAABm1heHAABAAGAAABCAAAACBuYW1l
            Dj8kzgAAAegAAADScG9zdAADAAAAAAK8AAAAIAABAAAAAQAA2dvxG18PPPUAAwPoAAAAAAAAAAAAAAAAAAAAAAB9AAADawLu
            AAAAAwACAAAAAAAAAAEAAAMg/zgAAAPoAH0AfQNrAAEAAAAAAAAAAAAAAAAAAAABAAEAAAACAAQAAQAAAAAAAgAAAAAAAAAA
            AAAAAAAAAAAAAwPoAZAABQAEAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAAAPz8/PwAA
            AC4ALgMg/zgAAAMgAMgAAAAAAAAAAAAAAAAAAAAgAAAD6AAAAH0AAAAAAAIAAAADAAAAFAADAAEAAAAUAAQAIAAAAAQABAAB
            AAAALv//AAAALv///9MAAQAAAAAAAAAAAA0AAAABAH0AAANrAu4AAwAAMxEhEX0C7gLu/RIAAAAAAAAGAE4AAwABBAkAAQAW
            AAAAAwABBAkAAgAOABYAAwABBAkAAwAmACQAAwABBAkABAAmACQAAwABBAkABQAWAEoAAwABBAkABgAkAGAASwBhAG4AdgBh
            AHMAIABUAGUAcwB0AFIAZQBnAHUAbABhAHIASwBhAG4AdgBhAHMAIABUAGUAcwB0ACAAUgBlAGcAdQBsAGEAcgBWAGUAcgBz
            AGkAbwBuACAAMQAuADAASwBhAG4AdgBhAHMAVABlAHMAdAAtAFIAZQBnAHUAbABhAHIAAAADAAAAAAAAAAAAAAAAAAAAAAAA
            AAAAAAAAAAAAAAAA
        """, Base64.DEFAULT)
        val altered = face.copyOf().apply {
            // The OS/2 table starts at 296. Change sTypoAscender from 800 to 1056.
            this[296 + 68] = 4
        }
        val text = """
            <svg xmlns="http://www.w3.org/2000/svg" width="24" height="24">
                <text x="12" y="2" font-size="16" font-family="Alias" writing-mode="vertical-rl" text-orientation="upright">H</text>
            </svg>
        """.trimIndent().encodeToByteArray()
        fun draw(bytes: ByteArray) = requireNotNull(renderSvgImage(
            text,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 24
                maxRasterSide = 24
                fontResolver = SvgFontResolver { _, _, _ -> bytes }
            },
        )).bitmap.asAndroidBitmap()
        val original = draw(face)
        val changed = draw(altered)
        assertTrue((0 until 24).any { y -> (0 until 24).any { x -> Color.alpha(original.getPixel(x, y)) > 0 } })
        assertTrue(original.sameAs(changed))
    }

    @Test
    fun filterBackgroundReadsThroughAnOpacityGroup() {
        render("""
            <filter id="offset" filterUnits="userSpaceOnUse" x="0" y="0" width="64" height="40">
                <feOffset in="BackgroundImage" dx="12"/>
            </filter>
            <g enable-background="new">
                <rect x="5" y="4" width="5" height="5" fill="red"/>
                <g opacity=".5" transform="translate(3)">
                    <rect x="2" y="14" width="5" height="5" fill="blue"/>
                    <rect x="30" y="3" width="2" height="2" filter="url(#offset)"/>
                </g>
            </g>
        """) { bitmap ->
            assertEquals(0x80ff0000.toInt(), bitmap.getPixel(38, 12))
            assertEquals(0x800000ff.toInt(), bitmap.getPixel(38, 32))
            assertEquals(0x800000ff.toInt(), bitmap.getPixel(14, 32))
        }
    }

    @Test
    fun filterBackgroundReadsEarlierPaintInsideGlyphClip() {
        val definitions = """
            <defs>
                <clipPath id="letters"><text x="32" y="26" font-size="22" direction="rtl" text-anchor="end" textLength="26" lengthAdjust="spacingAndGlyphs">السلام</text></clipPath>
                <filter id="blue" filterUnits="userSpaceOnUse" x="0" y="0" width="64" height="40">
                    <feOffset in="BackgroundImage" dx="32"/>
                    <feColorMatrix values="0 0 0 0 0  0 0 0 0 0  1 0 0 0 0  0 0 0 1 0"/>
                </filter>
            </defs>
        """
        render("""
            $definitions
            <g enable-background="new"><g clip-path="url(#letters)">
                <rect width="32" height="40" fill="red"/>
                <rect width="64" height="40" filter="url(#blue)"/>
            </g></g>
        """) { actual ->
            render("""$definitions<rect width="64" height="40" fill="blue" clip-path="url(#letters)"/>""") { expected ->
                var interiorPixels = 0
                var matchingInteriorPixels = 0
                for (x in 0 until expected.width) for (y in 0 until expected.height) {
                    if (expected.getPixel(x, y) == Color.BLUE) {
                        interiorPixels++
                        if (actual.getPixel(x, y) == Color.BLUE) matchingInteriorPixels++
                    }
                }
                assertTrue(interiorPixels > 0)
                assertEquals("Blue pixels inside the glyph clip", interiorPixels, matchingInteriorPixels)
            }
        }
    }

    private fun render(body: String, input: SvgInput = SvgInput.Static, assertions: (Bitmap) -> Unit) {
        val bitmap = checkNotNull(decode(body, input)).bitmap.asAndroidBitmap()
        try {
            assertions(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    private fun Bitmap.at(x: Int, y: Int): Int = getPixel(2 * x, 2 * y)
}
