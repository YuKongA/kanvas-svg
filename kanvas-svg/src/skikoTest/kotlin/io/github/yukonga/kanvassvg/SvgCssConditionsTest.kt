package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SvgCssConditionsTest {
    @Test
    fun callerViewportControlsLayoutIndependentlyOfRasterSize() = svgRasterTest {
        val document = """<svg xmlns="http://www.w3.org/2000/svg" width="100%" height="100%">
            <style>@media (min-width: 32px) { rect { fill: blue } }</style>
            <rect width="50%" height="100%" fill="red"/>
        </svg>""".encodeToByteArray()
        for ((width, color) in listOf(24 to Color.Red, 40 to Color.Blue)) {
            val result = assertNotNull(renderSvgImage(
                document,
                SvgParseOptions { maxBytes = 4096 },
                SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = 12; viewport = SvgSize(width, 16) },
            ))
            assertEquals(width, result.width)
            assertEquals(16, result.height)
            assertEquals(12, result.bitmap.width)
            val pixels = result.bitmap.toPixelMap()
            assertEquals(color, pixels[4, 2])
            assertEquals(Color.Transparent, pixels[8, 2])
        }
        assertFailsWith<IllegalArgumentException> {
            renderSvgImage(
                document,
                SvgParseOptions { maxBytes = 4096 },
                SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = 12; viewport = SvgSize(0, 16) },
            )
        }
        assertNull(renderSvgImage(
            document,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = 12; viewport = SvgSize(24, 65) },
        ))
    }
    @Test
    fun colorSchemeWorksWithStyleMediaFragmentsAndResolvedImages() = svgRasterTest {
        val document = svg("""
            <style media="print, only SCREEN and (prefers-color-scheme: dark)">
                rect:target { fill: lime }
            </style>
            <style>@media (prefers-color-scheme: light) { rect:target { fill: blue } }</style>
            <rect id="front" width="8" height="8"/>
            <image href="tile.svg" x="8" width="16" height="8"/>
        """)
        val tile = SvgImageResource(SVG_MIME_TYPE, svg("""
            <style>@media (prefers-color-scheme: dark) { rect { fill: red } }</style>
            <rect width="16" height="8"/>
        """, width = 16))
        val light = assertNotNull(renderSvgImage(
            document,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 100; maxRasterSide = 24; fragment = "front" },
        ))
        val dark = assertNotNull(renderSvgImage(
            document,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 100
                maxRasterSide = 24
                darkMode = true
                fragment = "front"
                imageResolver = SvgImageResolver { if (it == "tile.svg") tile else null }
            },
        ))
        assertEquals(Color.Blue, light.bitmap.toPixelMap()[4, 4])
        val pixels = dark.bitmap.toPixelMap()
        assertEquals(Color.Green, pixels[4, 4])
        assertEquals(Color.Red, pixels[16, 4])
    }

    @Test
    fun screenRangesUseCssDimensionsBeforeRasterScalingAndViewBoxTransforms() = svgRasterTest {
        val pixels = render("""
            <style media="(min-width: 6em) and (max-height: 48px)">
                @media only screen and (orientation: landscape) and (48px &lt; width &lt;= 1in) {
                    .a { fill: lime }
                }
                @media (height >= 3rem) and ((80px > height >= 48px) or (width = 12px)) {
                    .b { fill: red }
                }
                @media (width) and (color) and (aspect-ratio: 2/1) and (resolution: 96dpi) {
                    .c { fill: blue }
                }
                @media print, (width &lt; 96px), (48px > height), (orientation: portrait) {
                    rect { fill: black !important }
                }
            </style>
            <rect class="a" width="4" height="6"/>
            <rect class="b" x="4" width="4" height="6"/>
            <rect class="c" x="8" width="4" height="6"/>
        """, width = 96, height = 48, extra = "viewBox='0 0 12 6'")
        assertEquals(Color.Green, pixels[4, 6])
        assertEquals(Color.Red, pixels[12, 6])
        assertEquals(Color.Blue, pixels[20, 6])
    }

    @Test
    fun schemeCanSizeTheDocumentWithoutGuessingAnUnknownViewport() = svgRasterTest {
        val bytes = svg("""
            <style>
                @media (prefers-color-scheme: dark) { svg { width: 8px } }
                @media not (width > 0px) { svg { width: 16px } }
                @media screen and (orientation: portrait) { rect { fill: lime } }
            </style>
            <rect width="8" height="8"/>
        """)
        val raster = assertNotNull(renderSvgImage(
            bytes,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 100; maxRasterSide = 8; darkMode = true },
        ))
        assertEquals(8, raster.width)
        assertEquals(Color.Green, raster.bitmap.toPixelMap()[4, 4])
    }

    @Test
    fun supportsChecksTheActualDeclarationAndSelectorGrammarInSourceOrder() = svgRasterTest {
        val pixels = render("""
            <style>
                @supports (fill: lime) and selector(g:has(> rect)) {
                    @media not print { g:has(> rect) { fill: lime } }
                }
                @supports (font-tech(unknown) or (stroke-linecap: round)) and (display: grid) {
                    .b { fill: blue }
                }
                @supports (fill: bad-color) or (unknown: 0) or selector(:is(rect, :unsupported)) {
                    rect { fill: red !important }
                }
                @supports selector(:has(:not(:has(rect)))) { rect { fill: red !important } }
                @media screen { @supports (--paint: red) { .c { fill: black } } }
                .c { fill: red }
            </style>
            <g><rect width="8" height="8"/><rect class="b" x="8" width="8" height="8"/>
                <rect class="c" x="16" width="8" height="8"/></g>
        """)
        assertEquals(Color.Green, pixels[4, 4])
        assertEquals(Color.Blue, pixels[12, 4])
        assertEquals(Color.Red, pixels[20, 4])
    }

    @Test
    fun invalidAndOverNestedConditionsCannotLeakDeclarationsOrSwallowFollowingRules() = svgRasterTest {
        val nested = "(".repeat(60) + "width" + ")".repeat(60)
        val pixels = render("""
            <style>
                @media not (unknown-feature) { rect { fill: red !important } }
                @media (width) or (height) and (color) { rect { fill: red !important } }
                @media $nested { rect { fill: red !important } }
                @supports not (fill: lime) { @media screen { rect { fill: red !important } } }
                @media (height > width), not screen and (width > 10px) { rect { fill: red !important } }
                @media (width: 24px) or (unknown-feature) { rect { fill: blue } }
            </style>
            <rect width="24" height="8"/>
        """)
        assertEquals(Color.Blue, pixels[4, 4])
    }

    @Test
    fun hasMatchesRelativeChainsAndUsesTheMostSpecificBranch() = svgRasterTest {
        val pixels = render("""
            <style>
                g:has(> rect + rect, #absent) { fill: lime }
                g.group.group { fill: red }
                rect:has(+ g > .flag) { fill: blue }
                rect:has(~ g .flag):not(:has(+ g)) { fill: red }
                g:has(> .flag, .flag) > .sample { fill: lime }
                g:has(.flag, :unsupported), rect:has(~ g:has(.flag)) { fill: black !important }
            </style>
            <g class="group"><rect width="4" height="8"/><rect x="4" width="4" height="8"/></g>
            <rect x="8" width="4" height="8"/><rect x="12" width="4" height="8"/>
            <g><rect class="flag" x="16" width="4" height="8"/></g>
            <g><rect class="sample" x="20" width="4" height="8"/><g><rect class="flag"/></g></g>
        """)
        assertEquals(Color.Green, pixels[2, 4])
        assertEquals(Color.Red, pixels[10, 4])
        assertEquals(Color.Blue, pixels[14, 4])
        assertEquals(Color.Green, pixels[22, 4])
    }

    @Test
    fun hasRespectsUseBoundariesAndEachHostsLanguage() = svgRasterTest {
        val pixels = render("""
            <style>
                #pair:has(+ .outside) { fill: red }
                #pair:has(> rect:lang(ja)) { fill: lime }
            </style>
            <defs><g id="pair"><rect width="8" height="8"/></g><g class="outside"/></defs>
            <use href="#pair" lang="ja"/>
            <use href="#pair" x="8" lang="en" fill="blue"/>
            <use href="#pair" x="16" lang="ja"/>
        """)
        assertEquals(Color.Green, pixels[4, 4])
        assertEquals(Color.Blue, pixels[12, 4])
        assertEquals(Color.Green, pixels[20, 4])
    }

    private fun render(body: String, width: Int = 24, height: Int = 8, extra: String = "") =
        assertNotNull(renderSvgImage(
            svg(body, width, height, extra),
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 100; maxRasterSide = 24 },
        )).bitmap.toPixelMap()

    private fun svg(body: String, width: Int = 24, height: Int = 8, extra: String = "") =
        "<svg xmlns='http://www.w3.org/2000/svg' width='$width' height='$height' $extra>$body</svg>".encodeToByteArray()
}
