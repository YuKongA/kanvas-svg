package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestResult

internal expect fun svgRasterTest(block: () -> Unit): TestResult

class SvgImageRasterTest {
    @Test
    fun hrefUsesTheExpandedNameAndPrefersTheUnqualifiedAttribute() = svgRasterTest {
        // SVG 2 §16.1.6: only the effective href participates in reference resolution.
        val bytes = """<svg xmlns="http://www.w3.org/2000/svg" xmlns:l="http://www.w3.org/1999/xlink" width="20" height="4">
            <defs><rect id="tile" width="4" height="4" fill="lime"/></defs>
            <use id="first" l:href="#first" href="#tile"/>
            <use id="second" href="#tile" l:href="#second" x="4"/>
            <use xml:href="#tile" x="8"/>
            <use l:href="#tile" x="12"/>
            <rect x="16" width="4" height="4" fill="red" l:fill="blue"/>
        </svg>""".encodeToByteArray()
        for (input in SvgInput.entries) {
            val pixels = assertNotNull(renderSvgImage(
                bytes,
                SvgParseOptions { this.input = input; maxBytes = 4096 },
                SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 20 },
            )).bitmap.toPixelMap()
            assertEquals(Color.Green, pixels[1, 2])
            assertEquals(Color.Green, pixels[5, 2])
            assertEquals(Color.Transparent, pixels[9, 2])
            assertEquals(Color.Green, pixels[13, 2])
            assertEquals(Color.Red, pixels[17, 2])
        }
    }

    @Test
    fun mapsViewBoxAndNamespaceReferencesThroughTheCssCascade() = svgRasterTest {
        val raster = assertNotNull(renderSvgImage(
            """<!DOCTYPE s:svg>
                <s:svg xmlns:s="http://www.w3.org/2000/svg" xmlns:ref="http://www.w3.org/1999/xlink"
                       width="48" viewBox="0 0 24 12">
                    <s:style>use.accent { fill: #008000 !important; }</s:style>
                    <s:defs><s:rect id="tile" width="8" height="8"/></s:defs>
                    <s:use ref:href="#tile" class="accent" fill="red" x="4" y="2"/>
                </s:svg>""".encodeToByteArray(),
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = 24 },
        ))
        assertEquals(48, raster.width)
        assertEquals(24, raster.height)
        assertEquals(24, raster.bitmap.width)
        assertEquals(12, raster.bitmap.height)
        val pixels = raster.bitmap.toPixelMap()
        assertEquals(0xff008000.toInt(), pixels[6, 4].toArgb())
        assertEquals(0, pixels[13, 4].toArgb())
    }

    @Test
    fun compositesFiltersMasksAndPaintServersAndDecodesEmbeddedPng() = svgRasterTest {
        val png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGP4z8AAAAMBAQDJ/pLvAAAAAElFTkSuQmCC"
        val result = render("""
            <defs>
                <linearGradient id="ink"><stop stop-color="blue"/><stop offset="1" stop-color="blue"/></linearGradient>
                <pattern id="tile" patternUnits="userSpaceOnUse" width="4" height="4">
                    <rect width="2" height="4" fill="url(#ink)"/>
                </pattern>
                <filter id="shift" filterUnits="userSpaceOnUse" x="0" y="0" width="24" height="16">
                    <feOffset dx="4"/>
                </filter>
                <mask id="window" maskUnits="userSpaceOnUse" x="0" y="0" width="24" height="16">
                    <rect x="10" width="5" height="16" fill="white"/>
                </mask>
            </defs>
            <g opacity="0.5" filter="url(#shift)" mask="url(#window)">
                <rect x="4" y="2" width="16" height="8" fill="lime"/>
            </g>
            <rect x="24" width="8" height="8" fill="url(#tile)"/>
            <image x="34" y="2" width="4" height="4" href="data:image/png;base64,$png"/>
        """)
        val pixels = result.bitmap.toPixelMap()
        assertEquals(0, pixels[9, 5].toArgb())
        val masked = pixels[12, 5].toArgb()
        assertTrue(masked ushr 24 in 127..128)
        assertEquals(0x00ff00, masked and 0xffffff)
        assertEquals(0xff0000ff.toInt(), pixels[24, 5].toArgb())
        assertEquals(0, pixels[27, 5].toArgb())
        assertEquals(0xffff0000.toInt(), pixels[35, 3].toArgb())
    }

    @Test
    fun viewportFillCoversLetterboxingAndCompositesWithChildren() = svgRasterTest {
        // Based on the W3C SVG Tiny 1.2 painting example 11_03.svg.
        val actual = render(
            """<rect width="10" height="4" fill="red"/>""",
            """viewBox="0 0 20 4" color="lime" viewport-fill="currentColor" viewport-fill-opacity=".5" opacity=".5"""",
        ).bitmap.toPixelMap()
        val expected = render("""
            <g opacity=".5">
                <rect width="40" height="16" fill="lime" fill-opacity=".5"/>
                <rect y="4" width="20" height="8" fill="red"/>
            </g>
        """).bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "($x,$y)")
    }

    @Test
    fun viewportFillUsesEachNestedSvgAndImageViewport() = svgRasterTest {
        val png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGP4z8AAAAMBAQDJ/pLvAAAAAElFTkSuQmCC"
        val actual = render("""
            <style>.filled { viewport-fill: inherit; viewport-fill-opacity: inherit }</style>
            <g viewport-fill="red" viewport-fill-opacity=".5">
                <svg x="2" y="2" width="7" height="6"/>
                <svg x="12" y="2" width="7" height="6" class="filled" opacity=".5"/>
                <svg x="20" y="2" width="3" height="6" class="filled" style="viewport-fill-opacity:-1"/>
                <image x="24" y="2" width="12" height="8" viewport-fill="blue" href="data:image/png;base64,$png"/>
            </g>
        """).bitmap.toPixelMap()
        val expected = render("""
            <g opacity=".5"><rect x="12" y="2" width="7" height="6" fill="red" fill-opacity=".5"/></g>
            <rect x="24" y="2" width="12" height="8" fill="blue"/>
            <rect x="26" y="2" width="8" height="8" fill="red"/>
        """).bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "($x,$y)")
    }

    @Test
    fun geometryLengthMathResolvesAgainstItsOwnAxisAndFont() = svgRasterTest {
        // Adapted from WPT svg/geometry/reftests/rect-004.svg.
        val actual = render("""
            <style>
                rect { x: calc(1em + 5%); width: clamp(none, calc((2 + 2) * 5%), 12px); width: calc(1px + 2); }
                rect { x: calc(2px+20px); }
            </style>
            <rect font-size="4" y="calc(max(8px, 50%) - 1em)" height="min(6px, 50%)"/>
        """).bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) {
            val expected = if (x in 6 until 14 && y in 4 until 10) 1f else 0f
            assertEquals(expected, actual[x, y].alpha, "($x,$y)")
        }
    }

    @Test
    fun cssVariablesResolvePresentationGeometryThroughTheCascade() = svgRasterTest {
        // Adapted from WPT svg/styling/css-var-on-length-attributes-{01,03}.svg.
        val pixels = render("""
            <style>
                :root { --Length: 4px; --size: var(--Length); --height: 4px; }
                #override { --Length: 8px; }
                .override { --Length: 2px; --ink: blue !important; }
            </style>
            <g style="--Length: 6px; --ink: lime">
                <rect width="var(--size)" height="var(--height)" fill="var(--ink)"/>
                <rect id="override" class="override" x="6" style="--ink: red; width: VAR(--Length)"
                      height="var(--height)" fill="var(--ink)"/>
                <rect x="16" width="var(--length,4px)" height="var(--missing,var(--height,8px))" fill="var(--ink)"/>
                <rect x="22" width="calc(var(--Length) + 1px)" height="var(--height)" fill="var(--ink)"/>
            </g>
        """).bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) {
            val expected = when {
                y >= 4 -> 0
                x in 6 until 14 -> 0xff0000ff.toInt()
                x in 0 until 4 || x in 16 until 20 || x in 22 until 29 -> 0xff00ff00.toInt()
                else -> 0
            }
            assertEquals(expected, pixels[x, y].toArgb(), "($x,$y)")
        }
    }

    @Test
    fun cssVariablesUseFallbacksAndInvalidateCascadedValues() = svgRasterTest {
        val pixels = render("""
            <g fill="lime" style="--seed: lime; --length: 4px; --number: 4">
                <rect width="4" height="4" style="--a: var(--seed, var(--b)); --b: var(--c); --c: var(--a, red);
                      fill: var(--c, blue)"/>
                <rect x="5" width="4" height="4" style="fill: red; fill: var(--undefined)"/>
                <rect x="10" width="4" height="4" style="fill: red; fill: var(malformed)"/>
                <rect x="15" width="4" height="4" style="--seed: var(--undefined, initial); fill: var(--seed, blue)"/>
                <rect x="20" width="4" height="4" style="fill: var(--length, red)"/>
                <rect x="25" width="4" height="4" style="width: var(--undefined)"/>
                <rect x="30" width="4" height="4" style="width: var(--number)px"/>
                <rect x="35" width="4" height="4" style="--empty: ; fill: red; fill: var(--empty, red)"/>
                <rect y="5" width="var(--missing, var(--also-missing, 4))" height="4" fill="red"/>
                <rect x="5" y="5" width="var(--missing, var(--also-missing, 4px))" height="4"/>
                <rect x="10" y="5" width="calc(var(--number) + 1)" height="4" fill="red"/>
            </g>
        """).bitmap.toPixelMap()
        assertEquals(0xff0000ff.toInt(), pixels[1, 1].toArgb())
        assertEquals(0xff00ff00.toInt(), pixels[6, 1].toArgb())
        assertEquals(0xffff0000.toInt(), pixels[11, 1].toArgb())
        assertEquals(0xff0000ff.toInt(), pixels[16, 1].toArgb())
        assertEquals(0xff00ff00.toInt(), pixels[21, 1].toArgb())
        assertEquals(0, pixels[26, 1].toArgb())
        assertEquals(0, pixels[31, 1].toArgb())
        assertEquals(0xff00ff00.toInt(), pixels[36, 1].toArgb())
        assertEquals(0, pixels[1, 6].toArgb())
        assertEquals(0xff00ff00.toInt(), pixels[6, 6].toArgb())
        assertEquals(0, pixels[11, 6].toArgb())
    }

    @Test
    fun cssVariablesLimitExpandedValues() = svgRasterTest {
        val declarations = buildString {
            append("--v0: red;")
            for (index in 1..16) append("--v$index: var(--v${index - 1})var(--v${index - 1});")
        }
        val pixels = render("""
            <rect style="$declarations" width="4" height="4" fill="var(--v16, lime)"/>
        """).bitmap.toPixelMap()
        assertEquals(0xff00ff00.toInt(), pixels[1, 1].toArgb())
    }

    @Test
    fun negativeRootViewBoxDimensionsAreIgnoredInStaticMode() = svgRasterTest {
        for (box in listOf("0 0 -4 4", "0 0 4 -4")) {
            val bytes = """<svg xmlns="http://www.w3.org/2000/svg" width="16" height="8" viewBox="$box">
                <rect x="2" y="2" width="4" height="4" fill="lime"/>
            </svg>""".encodeToByteArray()
            val raster = assertNotNull(renderSvgImage(
                bytes,
                SvgParseOptions { maxBytes = 4096 },
                SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 16 },
            ), box)
            assertEquals(16, raster.width, box)
            assertEquals(8, raster.height, box)
            val pixels = raster.bitmap.toPixelMap()
            assertEquals(Color.Green, pixels[3, 3], box)
            assertEquals(Color.Transparent, pixels[8, 3], box)
            assertNull(renderSvgImage(
                bytes,
                SvgParseOptions { input = SvgInput.Readme; maxBytes = 4096 },
                SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 16 },
            ), box)
        }
    }

    @Test
    fun malformedViewBoxIsIgnoredOnRootAndNestedViewports() = svgRasterTest {
        // SVG 2 §4.2 and §8.6: invalid XML attributes use their initial value.
        for (box in listOf("0-1 4 4", "0 0 4 4,", "0 0 junk 4", "0,,0 4 4", "0 0 4", "0 0 4 4 4")) {
            val pixels = render("""
                <rect x="2" y="2" width="4" height="4" fill="lime"/>
                <svg x="12" width="8" height="8" viewBox="$box">
                    <rect x="2" y="2" width="4" height="4" fill="blue"/>
                </svg>
            """, "viewBox='$box'").bitmap.toPixelMap()
            assertEquals(Color.Green, pixels[3, 3], box)
            assertEquals(Color.Transparent, pixels[8, 3], box)
            assertEquals(Color.Blue, pixels[15, 3], box)
            assertEquals(Color.Transparent, pixels[18, 3], box)
        }
    }

    @Test
    fun preserveAspectRatioUsesTheWholeAttributeOrItsDefault() = svgRasterTest {
        // SVG 2 §8.2 and §8.7: a centered 16 px square leaves 12 px on either side.
        fun pixels(aspect: String) = render("<rect y='-2' width='4' height='4' fill='lime'/>",
            "viewBox='0,-2 4, 4' preserveAspectRatio='$aspect'").bitmap.toPixelMap()
        for (value in listOf("xMinBogusYMin", "xMinYMin slice extra", "none garbage", "xMinYMin,slice", "defer xMinYMin")) {
            val actual = pixels(value)
            assertEquals(Color.Transparent, actual[5, 8], value)
            assertEquals(Color.Green, actual[20, 8], value)
            assertEquals(Color.Transparent, actual[35, 8], value)
        }
        val aligned = pixels("xMaxYMin meet")
        assertEquals(Color.Transparent, aligned[20, 8])
        assertEquals(Color.Green, aligned[35, 8])
        assertEquals(Color.Green, pixels("none slice")[5, 8])
    }

    @Test
    fun zeroViewBoxDisablesRenderingWithoutRejectingTheDocument() = svgRasterTest {
        // Adapted from WPT svg/coordinate-systems/viewBox-zero-disables-rendering-*.svg.
        for (box in listOf("0 0 0 4", "0 0 4 0", "0 0 0 0")) {
            val pixels = render("<rect width='40' height='16'/>", "viewBox='$box'").bitmap.toPixelMap()
            assertEquals(0f, pixels[1, 1].alpha)
            assertEquals(0f, pixels[20, 8].alpha)
        }

        val pixels = render("""
            <defs>
                <filter id="red" filterUnits="userSpaceOnUse" width="40" height="16"><feFlood flood-color="red"/></filter>
                <symbol id="s" viewBox="0 0 0 4"><rect width="4" height="4"/></symbol>
                <marker id="m" viewBox="0 0 4 0" markerUnits="userSpaceOnUse"><rect width="4" height="4"/></marker>
                <pattern id="base" viewBox="0 0 0 4" patternUnits="userSpaceOnUse" width="4" height="4"><rect width="4" height="4"/></pattern>
                <pattern id="p" href="#base"/>
            </defs>
            <svg width="4" height="4" viewBox="0 0 4 0" filter="url(#red)"><rect width="4" height="4"/></svg>
            <use href="#s" x="6" width="4" height="4"/>
            <path d="M12 0h4" fill="none" marker-start="url(#m)"/>
            <rect x="18" width="4" height="4" fill="url(#p) red"/>
            <image x="24" width="4" height="4" href="data:image/svg+xml,%3Csvg viewBox='0 0 0 4'%3E%3Crect width='4' height='4'/%3E%3C/svg%3E"/>
            <rect x="30" width="4" height="4" fill="lime"/>
        """).bitmap.toPixelMap()
        for (x in 0 until 30) for (y in 0 until 16) assertEquals(0f, pixels[x, y].alpha, "($x,$y)")
        assertEquals(0xff00ff00.toInt(), pixels[31, 1].toArgb())

        val bytes = "<svg width='4' height='4' viewBox='0 0 4 4'><rect width='4' height='4'/><view id='disabled' viewBox='0 0 0 4'/></svg>".encodeToByteArray()
        val selected = assertNotNull(renderSvgImage(
            bytes,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 4; fragment = "disabled" },
        )).bitmap.toPixelMap()
        assertEquals(0f, selected[1, 1].alpha)
    }

    @Test
    fun embeddedSvgDataUrlUsesItsSelectedView() = svgRasterTest {
        // Adapted from WPT svg/embedded/image-embedding-svg-viewref-with-viewbox.svg.
        val pixels = render("""
            <rect x="6" y="2" width="20" height="10" fill="red"/>
            <image x="6" y="2" width="20" height="10" preserveAspectRatio="none"
                   href="data:image/svg+xml,
                         %3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 100 100'%3E
                           %3Cview id='window' viewBox='40 30 20 10' preserveAspectRatio='none'/%3E
                           %3Crect x='40' y='30' width='20' height='10' fill='%23008000'/%3E
                         %3C/svg%3E#%77indow"/>
        """).bitmap.toPixelMap()
        assertEquals(0xff008000.toInt(), pixels[6, 2].toArgb())
        assertEquals(0xff008000.toInt(), pixels[25, 11].toArgb())
        assertEquals(0, pixels[26, 11].toArgb())
    }

    @Test
    fun embeddedSvgAutoSizeUsesIntrinsicDimensionsAndBounds() = svgRasterTest {
        // Adapted from WPT svg/embedded/image-embedding-svg-with-auto-height.svg.
        val graphic = "%3Crect width='100%25' height='100%25' fill='lime'/%3E%3C/svg%3E"
        val svg = "data:image/svg+xml,%3Csvg style='width:6px; height:3px'%3E$graphic"
        val viewBox = "data:image/svg+xml,%3Csvg viewBox='0 0 6 3'%3E$graphic"
        val pixels = render("""
            <clipPath id="right" clipPathUnits="objectBoundingBox"><rect x=".5" width=".5" height="1"/></clipPath>
            <image href="$svg" x="2" y="1" height="4" clip-path="url(#right)"/>
            <image href="$viewBox" x="12" y="1" width="25%"/>
            <image href="$svg" x="24" y="1"/>
            <image href="$svg" x="32" y="1" width="0"/>
        """).bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) {
            val filled = x in 6 until 10 && y in 1 until 5 || x in 12 until 22 && y in 1 until 6 || x in 24 until 30 && y in 1 until 4
            assertEquals(if (filled) 0xff00ff00.toInt() else 0, pixels[x, y].toArgb(), "($x,$y)")
        }
    }

    @Test
    fun embeddedRasterAutoSizeUsesOriginalDimensionsAfterSampling() = svgRasterTest {
        val png = "iVBORw0KGgoAAAANSUhEUgAAAAkAAAADCAIAAADOaLIhAAAAEElEQVR4nGNg+M+AE5EpBwBqIhrmJp9HhgAAAABJRU5ErkJggg=="
        val input = "<svg width='12' height='12'><image href='data:image/png;base64,$png'/></svg>".encodeToByteArray()
        val pixels = assertNotNull(renderSvgImage(
            input,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 8 },
        )).bitmap.toPixelMap()
        for (y in 0 until 8) for (x in 0 until 8) {
            assertEquals(if (x < 6 && y < 2) 0xff00ff00.toInt() else 0, pixels[x, y].toArgb(), "($x,$y)")
        }
    }

    @Test
    fun viewportUnitsUseTheInitialViewportRatherThanTheNearestViewBox() = svgRasterTest {
        val actual = render("""
            <svg x="2" y="1" width="10" height="6" viewBox="0 0 10 6">
                <rect width="calc(10vw + 10%)" height="min(25svh, 80%)" fill="lime"/>
            </svg>
        """, "viewBox='0 0 20 8'").bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(if (x in 4 until 14 && y in 2 until 10) 0xff00ff00.toInt() else 0, actual[x, y].toArgb(), "($x,$y)")
        }
    }

    @Test
    fun embeddedSvgViewportUnitsUseTheImageViewport() = svgRasterTest {
        // Adapted from WPT svg/embedded/image-embedding-svg-with-viewport-units*.svg.
        val attr = "%3Crect width='50vw' height='50vh' fill='lime'/%3E"
        val css = "%3Crect style='width:50dvw;height:50lvh' fill='lime'/%3E"
        val pixels = render("""
            <image x="1" y="2" width="14" height="8" href="data:image/svg+xml,%3Csvg%3E$attr%3C/svg%3E"/>
            <image x="20" y="2" width="12" height="10" href="data:image/svg+xml,%3Csvg%3E$css%3C/svg%3E"/>
        """).bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) {
            val filled = x in 1 until 8 && y in 2 until 6 || x in 20 until 26 && y in 2 until 7
            assertEquals(if (filled) 0xff00ff00.toInt() else 0, pixels[x, y].toArgb(), "($x,$y)")
        }
    }

    @Test
    fun shapeRadiiAndSizesSeparateInvalidDeclarationsFromClampedMath() = svgRasterTest {
        val actual = render("""
            <style>
                ellipse { rx: -40%; }
                .square { width: 4px; height: 4px; width: -2px; }
            </style>
            <ellipse cx="5" cy="5" rx="50%" ry="-1" style="rx:10%;"/>
            <ellipse cx="15" cy="5" rx="calc(-1px)" ry="4"/>
            <ellipse cx="23" cy="5" rx="auto" ry="25%"/>
            <rect class="square" x="30" y="3" rx="-1" ry="2"/>
            <rect x="34" y="3" width="-4" height="4"/>
            <circle cx="36" cy="12" r="-5"/>
        """).bitmap.toPixelMap()
        val expected = render("""
            <ellipse cx="5" cy="5" rx="4" ry="4"/>
            <ellipse cx="23" cy="5" rx="4" ry="4"/>
            <rect x="30" y="3" width="4" height="4" rx="2" ry="2"/>
        """).bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "($x,$y)")
    }

    @Test
    fun conditionalProcessingFiltersGraphicsAndSpansButKeepsResourceDefinitions() = svgRasterTest {
        val language = svgSystemLanguageTag()
        val actual = render("""
            <defs>
                <linearGradient id="ink" systemLanguage="x-kanvas-test"><stop stop-color="lime"/></linearGradient>
                <clipPath id="clip" requiredExtensions="">
                    <rect width="5" height="5"/>
                    <rect x="5" width="5" height="5" requiredExtensions=""/>
                </clipPath>
            </defs>
            <rect width="10" height="5" fill="url(#ink) red" clip-path="url(#clip)"/>
            <rect x="10" width="5" height="5" fill="red" requiredExtensions=""/>
            <switch>
                <rect x="15" width="5" height="5" fill="red" requiredExtensions=""/>
                <rect x="15" width="5" height="5" fill="lime" systemLanguage="x-kanvas-test, $language"/>
                <rect x="15" width="5" height="5" fill="red"/>
            </switch>
            <text x="20" y="12" font-size="8"><tspan systemLanguage="">X</tspan>A</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <rect width="5" height="5" fill="lime"/>
            <rect x="15" width="5" height="5" fill="lime"/>
            <text x="20" y="12" font-size="8">A</text>
        """).bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "($x,$y)")
    }

    @Test
    fun conditionalProcessingRequiresEveryFeatureAndMediaType() = svgRasterTest {
        val svg11 = "http://www.w3.org/TR/SVG11/feature#"
        val actual = render("""
            <switch>
                <rect width="8" height="5" fill="red" requiredFeatures="${svg11}Shape ${svg11}SVGDOM"/>
                <rect width="8" height="5" fill="red" requiredFormats="image/png video/mp4"/>
                <rect width="8" height="5" fill="lime" requiredFeatures="${svg11}Shape&#9;${svg11}BasicText"
                      requiredFormats="image/png&#10;IMAGE/JPEG image/svg+xml"/>
                <rect width="8" height="5" fill="red"/>
            </switch>
            <g requiredFeatures="unknown"><rect x="8" width="8" height="5" fill="red"/></g>
            <rect x="16" width="8" height="5" fill="red" requiredFeatures=""/>
            <rect x="24" width="8" height="5" fill="red" requiredFormats=""/>
            <rect x="32" width="8" height="5" fill="red" requiredFormats="image/png,image/jpeg"/>
            <rect y="5" width="8" height="5" fill="red" requiredFonts="'kanvas-no-such-family-53e1'"/>
            <rect x="8" y="5" width="8" height="5" fill="red" requiredFonts="sans-serif"/>
            <rect x="16" y="5" width="8" height="5" fill="red" requiredFonts=""/>
            <text x="16" y="13" font-size="8"><tspan requiredFormats="video/mp4">X</tspan>A</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <rect width="8" height="5" fill="lime"/>
            <text x="16" y="13" font-size="8">A</text>
        """).bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "($x,$y)")
    }

    @Test
    fun legacySystemColorsReachPaintAndGradientStops() = svgRasterTest {
        val pixels = render("""
            <defs><linearGradient id="selection"><stop stop-color="HiGhLiGhT"/></linearGradient></defs>
            <rect width="8" height="8" fill="Window"/>
            <rect x="8" width="8" height="8" fill="url(#selection)"/>
            <g color="ButtonText"><rect x="16" width="8" height="8" fill="currentColor"/></g>
        """).bitmap.toPixelMap()
        assertEquals(Color.White, pixels[4, 4])
        assertEquals(Color(0xff0078d7), pixels[12, 4])
        assertEquals(Color.Black, pixels[20, 4])
    }

    @Test
    fun modernColorSpacesReachFillAndStrokeWithAlpha() = svgRasterTest {
        val pixels = render("""
            <style>
                .one { fill: color(srgb none 100% 0 / 50%); fill: color(unknown 1 0 0); }
                .two { fill: hwb(45 40% 80%); fill: hwb(45,40%,80%); }
            </style>
            <rect class="one" width="4" height="4"/>
            <rect class="two" x="5" width="4" height="4"/>
            <rect x="10" width="4" height="4" fill="lab(100% 0 0)"/>
            <rect x="16" y="2" width="4" height="4" fill="none" stroke-width="2" stroke="oklch(60% 25% 170deg)"/>
        """).bitmap.toPixelMap()
        assertEquals(0x8000ff00.toInt(), pixels[1, 1].toArgb())
        assertEquals(0xff555555.toInt(), pixels[6, 1].toArgb())
        assertEquals(0xffffffff.toInt(), pixels[11, 1].toArgb())
        assertEquals(0xff339377.toInt(), pixels[18, 2].toArgb())
        assertEquals(0f, pixels[18, 4].alpha)
    }

    @Test
    fun paintsTextRunsOnTheReferencedPath() = svgRasterTest {
        val result = render("""
            <defs><path id="track" d="M0 13 H40"/></defs>
            <text font-size="10" fill="red"><textPath href="#track" startOffset="50%">Å<tspan fill="blue">B</tspan></textPath></text>
        """)
        val pixels = result.bitmap.toPixelMap()
        assertTrue((19..37).any { x -> (2..14).any { y ->
            val argb = pixels[x, y].toArgb()
            argb ushr 24 > 128 && argb and 0xff0000 == 0xff0000
        } })
        assertTrue((22..39).any { x -> (2..14).any { y ->
            val argb = pixels[x, y].toArgb()
            argb ushr 24 > 128 && argb and 0xff == 0xff
        } })
        assertEquals(0, pixels[2, 10].toArgb())
    }

    @Test
    fun rejectsMalformedXmlAndOverBudgetInputBeforeRendering() = svgRasterTest {
        val valid = "<svg width='20' height='10'/>".encodeToByteArray()
        assertNull(renderSvgImage(
            valid,
            SvgParseOptions { maxBytes = valid.size - 1 },
            SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 32 },
        ))
        assertNull(renderSvgImage(
            valid,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 19; maxRasterSide = 32 },
        ))
        assertFailsWith<IllegalArgumentException> {
            renderSvgImage(
                valid,
                SvgParseOptions { maxBytes = 4096 },
                SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 0 },
            )
        }
        for (input in SvgInput.entries) {
            for (xml in listOf(
                "<svg><g></svg>", "<svg xmlns='urn:other'/>",
                "<svg/>trailing XML text",
                "<!-- before --><!DOCTYPE svg [<!ENTITY x '&x;'>]><svg><title>&x;</title></svg>",
            )) assertNull(renderSvgImage(
                xml.encodeToByteArray(),
                SvgParseOptions { this.input = input; maxBytes = 4096 },
                SvgRenderOptions { maxLayoutSide = 512; maxRasterSide = 32 },
            ), xml)
            val invalidUtf8 = "<svg><desc>".encodeToByteArray() + byteArrayOf(0xc3.toByte()) +
                "</desc></svg>".encodeToByteArray()
            assertNull(renderSvgImage(
                invalidUtf8,
                SvgParseOptions { this.input = input; maxBytes = 4096 },
                SvgRenderOptions { maxLayoutSide = 512; maxRasterSide = 32 },
            ))
        }
        val cycle = "<svg xmlns:x='http://www.w3.org/1999/xlink'><g id='a'><use x:href='#a'/></g></svg>"
        assertNull(renderSvgImage(
            cycle.encodeToByteArray(),
            SvgParseOptions { input = SvgInput.Readme; maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 512; maxRasterSide = 32 },
        ))
    }

    @Test
    fun readsUtf16SvgWithABom() = svgRasterTest {
        val xml = "<?xml version='1.0' encoding='UTF-16'?><svg width='2' height='3'><rect width='2' height='3'/></svg>"
        val bytes = ByteArray(2 + xml.length * 2)
        bytes[0] = 0xff.toByte()
        bytes[1] = 0xfe.toByte()
        for ((index, char) in xml.withIndex()) bytes[2 + index * 2] = char.code.toByte()
        val result = assertNotNull(renderSvgImage(
            bytes,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 32 },
        ))
        assertEquals(2, result.width)
        assertEquals(3, result.height)
        assertEquals(0xff000000.toInt(), result.bitmap.toPixelMap()[1, 1].toArgb())
    }

    @Test
    fun paintOrderPlacesMarkersAndPreservesValidInheritedOrder() = svgRasterTest {
        val pixels = render("""
            <defs>
                <marker id="tip" markerUnits="userSpaceOnUse" markerWidth="6" markerHeight="6" refX="3" refY="3">
                    <rect width="6" height="6" fill="red"/>
                </marker>
            </defs>
            <g fill="none" stroke="blue" stroke-width="4" marker-end="url(#tip)">
                <path d="M2 3 H20"/>
                <path d="M2 8 H20" paint-order="markers"/>
                <g paint-order="markers stroke">
                    <path d="M2 13 H20" style="paint-order: stroke stroke"/>
                </g>
            </g>
            <rect x="28" y="4" width="8" height="8" fill="red" stroke="blue" stroke-width="4" paint-order="stroke"/>
        """).bitmap.toPixelMap()
        assertEquals(0xffff0000.toInt(), pixels[19, 3].toArgb())
        assertEquals(0xff0000ff.toInt(), pixels[19, 8].toArgb())
        assertEquals(0xff0000ff.toInt(), pixels[19, 13].toArgb())
        assertEquals(0xffff0000.toInt(), pixels[21, 13].toArgb())
        assertEquals(0xffff0000.toInt(), pixels[29, 7].toArgb())
        assertEquals(0xff0000ff.toInt(), pixels[27, 7].toArgb())
    }

    @Test
    fun blendModesUseTheNearestIsolatedBackdrop() = svgRasterTest {
        val pixels = render("""
            <rect width="40" height="16" fill="#ffff00"/>
            <rect width="8" height="10" fill="#ff00ff" style="mix-blend-mode: multiply"/>
            <g isolation="isolate">
                <rect x="10" width="8" height="10" fill="#ff00ff" mix-blend-mode="multiply"/>
            </g>
            <g isolation="isolate">
                <rect x="20" width="8" height="10" fill="blue"/>
                <rect x="20" width="8" height="10" fill="red" mix-blend-mode="screen"/>
            </g>
        """).bitmap.toPixelMap()
        assertEquals(0xffff0000.toInt(), pixels[4, 4].toArgb())
        assertEquals(0xffff00ff.toInt(), pixels[14, 4].toArgb())
        assertEquals(0xffff00ff.toInt(), pixels[24, 4].toArgb())
        assertEquals(0xffffff00.toInt(), pixels[34, 4].toArgb())
    }

    @Test
    fun mixBlendModeRejectsInternalPorterDuffOperators() = svgRasterTest {
        val pixels = render("""
            <style>.ink { mix-blend-mode: multiply }</style>
            <rect width="16" height="8" fill="yellow"/>
            <rect class="ink" width="8" height="8" fill="magenta" style="mix-blend-mode: src"/>
            <rect class="ink" x="8" width="8" height="8" fill="magenta" style="mix-blend-mode: src-over"/>
        """).bitmap.toPixelMap()
        assertEquals(Color.Red, pixels[4, 4])
        assertEquals(Color.Red, pixels[12, 4])
    }

    @Test
    fun paintOrderOnUseControlsOverlappingFillStrokeAndMarkers() = svgRasterTest {
        // Adapted from WPT svg/painting/paint-order-001.svg.
        val blue = 0xff0000ff.toInt()
        val cases = listOf(
            null to blue, "normal" to blue, "fill stroke markers" to blue,
            "fill" to blue, "stroke" to blue, "markers" to 0xff008000.toInt(),
            "fill stroke" to blue, "stroke markers" to 0xffff0000.toInt(), "markers fill" to 0xff008000.toInt(),
        )
        for ((order, expected) in cases) {
            val pixels = render("""
                <defs>
                    <rect id="tip" width="4" height="4" fill="blue" stroke="none"/>
                    <marker id="mark" markerUnits="userSpaceOnUse" markerWidth="4" markerHeight="4" refX="2" refY="2">
                        <use href="#tip"/>
                    </marker>
                    <path id="outline" d="M10 2 H26 V14 H10 Z"/>
                </defs>
                <use href="#outline" fill="red" stroke="green" stroke-width="4" style="marker:url(#mark)"
                     ${if (order == null) "" else "paint-order='$order'"}/>
            """).bitmap.toPixelMap()
            assertEquals(expected, pixels[11, 3].toArgb(), order)
        }
    }

    @Test
    fun contextPaintUsesLocalColorAndReferencingGradientCoordinates() = svgRasterTest {
        val pixels = render("""
            <defs>
                <linearGradient id="ink">
                    <stop offset="50%" stop-color="red"/><stop offset="50%" stop-color="blue"/>
                </linearGradient>
                <g id="pair">
                    <rect width="6" height="6" fill="context-fill"/>
                    <rect width="6" height="6" fill="context-fill" transform="translate(6)"/>
                </g>
                <marker id="tip" markerUnits="userSpaceOnUse" markerWidth="4" markerHeight="4" refY="2">
                    <rect width="4" height="4" fill="context-stroke" color="blue"/>
                </marker>
            </defs>
            <use href="#pair" x="4" y="2" fill="url(#ink)"/>
            <path d="M20 5 H30" stroke="currentColor" color="lime" marker-end="url(#tip)"/>
            <rect x="20" y="10" width="5" height="5" fill="context-fill"/>
        """).bitmap.toPixelMap()
        assertEquals(0xffff0000.toInt(), pixels[7, 4].toArgb())
        assertEquals(0xff0000ff.toInt(), pixels[13, 4].toArgb())
        assertEquals(0xff0000ff.toInt(), pixels[32, 5].toArgb())
        assertEquals(0, pixels[22, 12].toArgb())
    }

    @Test
    fun localReferencesDecodeOnceAndTrimQuotedPaintUrls() = svgRasterTest {
        val pixels = render("""
            <defs>
                <rect id="a b+字" width="4" height="4" fill="lime"/>
                <rect id="a%20b" width="4" height="4" fill="blue"/>
                <linearGradient id="paint name"><stop stop-color="lime"/></linearGradient>
            </defs>
            <use href=" #a%20b+%E5%AD%97 "/>
            <use x="5" href="#a%2520b"/>
            <rect x="10" width="4" height="4" fill="url(' #paint%20name ') red"/>
            <rect x="15" width="4" height="4" fill="url(' # missing ') lime"/>
        """).bitmap.toPixelMap()
        assertEquals(Color.Green, pixels[1, 1])
        assertEquals(Color.Blue, pixels[6, 1])
        assertEquals(Color.Green, pixels[11, 1])
        assertEquals(Color.Green, pixels[16, 1])

        val cycle = """<svg width="40" height="16"><use href="#a%20b"/>
            <defs><g id="a b"><use href="#a%20b"/></g></defs></svg>""".encodeToByteArray()
        assertNull(renderSvgImage(
            cycle,
            SvgParseOptions { input = SvgInput.Readme; maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = 40 },
        ))
    }

    @Test
    fun svgFragmentsSelectViewsAndStyleTargets() = svgRasterTest {
        val bytes = """<svg width="40" height="16" viewBox="0 0 40 16">
            <style>:target { fill: lime }</style>
            <view id="right" viewBox="20 0 20 16" preserveAspectRatio="none"/>
            <rect width="20" height="16" fill="red"/>
            <rect id="blue" x="20" width="20" height="16" fill="blue"/>
        </svg>""".encodeToByteArray()
        fun pixel(fragment: String, x: Int) = assertNotNull(renderSvgImage(
            bytes,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = 40; this.fragment = fragment },
        )).bitmap.toPixelMap()[x, 8].toArgb()
        assertEquals(0xff0000ff.toInt(), pixel("#right", 5))
        assertEquals(0xff0000ff.toInt(), pixel("#xpointer(id('right'))", 5))
        assertEquals(0xff0000ff.toInt(), pixel("svgView(viewBox(0,0,20,16);preserveAspectRatio(none);transform(translate(-20)))", 5))
        assertEquals(0xff00ff00.toInt(), pixel("#bl%75e", 25))
        assertNull(renderSvgImage(
            bytes,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = 40; fragment = "svgView(viewBox(0,0,20,16);viewBox(0,0,20,16))" },
        ))
        assertNull(renderSvgImage(
            bytes,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = 40; fragment = "#missing" },
        ))
    }

    @Test
    fun fragmentViewsApplyToTheDocumentRootAndUseTheActiveAspectRatio() = svgRasterTest {
        // SVG 2 §8.12 and §16.3.2: the active view supplies the ratio and overrides the root viewBox.
        val bytes = """<svg xmlns="http://www.w3.org/2000/svg" width="16" viewBox="0 0 16 8">
            <style>:target { fill: lime }</style>
            <rect width="8" height="8" fill="red"/>
            <rect x="8" width="8" height="8" fill="blue"/>
            <svg width="4" height="4">
                <view id="zoom" viewBox="8 0 8 8"/>
                <view id="negative" viewBox="0 0 -4 4"/>
                <view id="malformed" viewBox="broken"/>
                <rect id="ink" width="2" height="2"/>
            </svg>
        </svg>""".encodeToByteArray()
        fun raster(fragment: String) = renderSvgImage(
            bytes,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 16; this.fragment = fragment },
        )
        val zoom = assertNotNull(raster("#zoom"))
        assertEquals(16, zoom.height)
        assertEquals(Color.Blue, zoom.bitmap.toPixelMap()[12, 12])
        for (fragment in listOf("#negative", "#malformed", "svgView(viewBox(0,0,-4,4))")) {
            val fallback = assertNotNull(raster(fragment), fragment)
            assertEquals(8, fallback.height, fragment)
            assertEquals(Color.Blue, fallback.bitmap.toPixelMap()[12, 4], fragment)
        }
        val target = assertNotNull(raster("#ink")).bitmap.toPixelMap()
        assertEquals(Color.Green, target[1, 1])
        assertEquals(Color.Red, target[6, 4])
        assertEquals(Color.Blue, target[12, 4])
        assertNull(raster("svgView(viewBox(0,0,broken,4))"))
    }

    @Test
    fun pathLengthCalibratesDashIntervalsAndPhase() = svgRasterTest {
        val pixels = render("""
            <g stroke="blue" stroke-width="2" stroke-dasharray="2 2">
                <path d="M2 3 H38" pathLength="12"/>
                <path d="M2 8 H38" pathLength="12" stroke-dashoffset="2"/>
                <path d="M2 13 H38" pathLength="0"/>
            </g>
        """).bitmap.toPixelMap()
        val blue = 0xff0000ff.toInt()
        assertEquals(blue, pixels[6, 3].toArgb())
        assertEquals(0, pixels[10, 3].toArgb())
        assertEquals(0, pixels[6, 8].toArgb())
        assertEquals(blue, pixels[10, 8].toArgb())
        assertEquals(blue, pixels[34, 13].toArgb())

        for (offset in listOf(0, 2, -1, 4)) {
            val zeroLength = render("""
                <path d="M2 8H38" pathLength="0" stroke="blue" stroke-width="2"
                      stroke-dasharray="2 2" stroke-dashoffset="$offset"/>
            """).bitmap.toPixelMap()
            for (x in 2 until 38) assertEquals(blue, zeroLength[x, 8].toArgb(), "offset $offset at $x")
        }

        val viewportDiagonal = kotlin.math.sqrt((40.0 * 40.0 + 16.0 * 16.0) / 2.0)
        fun mixedDash(dash: String, offset: String, length: String, groupStyle: String = "") = render("""
            <g style="$groupStyle"><path d="M2 8H38" stroke="blue" stroke-width="2" stroke-dasharray="$dash"
                  stroke-dashoffset="$offset" $length/></g>
        """).bitmap.toPixelMap()
        val reference = mixedDash("${viewportDiagonal * .2} 6", "${viewportDiagonal * .1}", "")
        val calibrated = mixedDash("10% 3", "5%", "pathLength='18'")
        assertTrue((2 until 38).any { reference[it, 8].toArgb() == blue })
        assertTrue((2 until 38).any { reference[it, 8].toArgb() == 0 })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(reference[x, y], calibrated[x, y])

        val styled = mixedDash("10% 3", "5%", "pathLength='36' style='path-length: 18px'")
        val reset = mixedDash("${viewportDiagonal * .2} 6", "${viewportDiagonal * .1}", "pathLength='18' style='path-length: none'")
        val invalidPercent = mixedDash("10% 3", "5%", "pathLength='18' style='path-length: 25%'")
        val invalidNegative = mixedDash("10% 3", "5%", "pathLength='18' style='path-length: -4px'")
        val unitless = mixedDash("10% 3", "5%", "pathLength='18' style='path-length: 36'")
        val zero = mixedDash("2 2", "2", "pathLength='18' style='path-length: 0'")
        val parentOnly = mixedDash("${viewportDiagonal * .2} 6", "${viewportDiagonal * .1}", "", "path-length: 18px")
        val relative = mixedDash("10% 3", "5%", "style='font-size: 9px; path-length: 2em'")
        val inherited = mixedDash("10% 3", "5%", "style='font-size: 3px; path-length: inherit'", "font-size: 9px; path-length: 2em")
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(reference[x, y], styled[x, y])
            assertEquals(reference[x, y], reset[x, y])
            assertEquals(reference[x, y], invalidPercent[x, y])
            assertEquals(reference[x, y], invalidNegative[x, y])
            assertEquals(reference[x, y], unitless[x, y])
            assertEquals(if (x in 2 until 38 && y in 7..8) blue else 0, zero[x, y].toArgb())
            assertEquals(reference[x, y], parentOnly[x, y])
            assertEquals(reference[x, y], relative[x, y])
            assertEquals(reference[x, y], inherited[x, y])
        }
    }

    @Test
    fun useInstancesResolveExplicitPathLengthInheritanceIndependently() = svgRasterTest {
        val actual = render("""
            <defs><path id="track" d="M2 0H38" style="path-length: inherit"/></defs>
            <g stroke="blue" stroke-width="2" stroke-dasharray="2 2">
                <use href="#track" y="4" style="path-length: 18px"/>
                <use href="#track" y="12" style="path-length: 36px"/>
            </g>
        """).bitmap.toPixelMap()
        val expected = render("""
            <g stroke="blue" stroke-width="2">
                <path d="M2 4H38" stroke-dasharray="4 4"/>
                <path d="M2 12H38" stroke-dasharray="2 2"/>
            </g>
        """).bitmap.toPixelMap()
        assertTrue(expected[5, 4].alpha > 0f)
        assertEquals(0f, expected[5, 12].alpha)
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun rectanglePathLengthMatchesGeometricDashIntervals() = svgRasterTest {
        // Adapted from WPT svg/shapes/pathlength-001.svg.
        fun pixels(dash: String, length: String) = render("""
            <rect x="3" y="3" width="10" height="10" fill="none" stroke="red" stroke-width="2"
                  stroke-dasharray="$dash" $length/>
        """).bitmap.toPixelMap()
        val expected = pixels("2.5", "")
        val actual = pixels(".25", "pathLength='4'")
        assertTrue(expected[4, 3].alpha > 0f)
        assertEquals(0f, expected[7, 3].alpha)
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun rotatedUseChildSharesTheContextGradientWithItsSibling() = svgRasterTest {
        // Adapted from WPT svg/painting/paint-context-007.svg.
        fun pixels(body: String) = render(body, "viewBox='0 0 400 160'").bitmap.toPixelMap()
        val actual = pixels("""
            <defs>
                <linearGradient id="gradient"><stop stop-color="red"/><stop offset="1" stop-color="blue"/></linearGradient>
                <g id="shapes">
                    <rect x="30" y="50" width="240" height="60" fill="context-fill"/>
                    <path d="M150 -100 l-60 240 h120 Z" fill="context-fill" transform="rotate(90 150 80)"/>
                </g>
            </defs>
            <use href="#shapes" fill="url(#gradient)"/>
        """)
        val expected = pixels("""
            <linearGradient id="gradient" gradientUnits="userSpaceOnUse" x1="30" x2="330">
                <stop stop-color="red"/><stop offset="1" stop-color="blue"/>
            </linearGradient>
            <rect x="30" y="50" width="240" height="60" fill="url(#gradient)"/>
            <path d="M90 20 L330 80 L90 140 Z" fill="url(#gradient)"/>
        """)
        for (y in 0 until actual.height) for (x in 0 until actual.width) {
            assertEquals(expected[x, y], actual[x, y], "at ($x, $y)")
        }
    }

    @Test
    fun nonstartingPunctuationStaysWithThePrecedingIdeograph() {
        val punctuationMarks = listOf(
            "…", "︕", "〜", "〻", "〼", "︙", "\u05C6", "\u061B", "\u061F", "\u07F9", "\u1809", "\u1945",
            "\u2763", "\u2CF9", "\u2E54", "\uA60E", "\uA877", "\uFE56", "\uD805\uDDC4", "\uD807\uDC71",
        )
        for (punctuation in punctuationMarks + (('\u2024'..'\u2025') + ('\uFE10'..'\uFE14') + '\uFE16').map(Char::toString)) {
            val content = "漢${punctuation}字"
            val lines = buildList {
                wrapSvgText(0, content.length, 1f, { false }, svgTextBreakClassifier(content),
                    { if (content[it].isLowSurrogate()) 0f else 1f }, overflowWrap = "anywhere",
                ) { first, after, _ -> add(content.substring(first, after)) }
            }
            assertEquals(listOf("漢$punctuation", "字"), lines)
        }
    }

    @Test
    fun nestedMarkerUsesTheOriginalPathGradientCoordinates() = svgRasterTest {
        // Adapted from WPT svg/painting/paint-context-006.svg.
        val gradient = """<stop stop-color="red"/><stop offset="1" stop-color="blue"/>"""
        val actual = render("""
            <defs>
                <linearGradient id="fill">$gradient</linearGradient>
                <marker id="inner" markerWidth="4" markerHeight="2">
                    <rect width="4" height="2" fill="context-fill"/>
                </marker>
                <marker id="outer" refX="4" refY="10" markerWidth="4" markerHeight="10" orient="0.25turn">
                    <g fill="context-fill">
                        <rect y="2" width="4" height="8"/>
                        <path d="M0 2V0" marker-end="url(#inner)"/>
                    </g>
                </marker>
            </defs>
            <path d="M10 5H30V14H10Z" fill="url(#fill)" marker-start="url(#outer)"/>
        """).bitmap.toPixelMap()
        val expected = render("""
            <linearGradient id="fill" gradientUnits="userSpaceOnUse" x1="10" x2="30">$gradient</linearGradient>
            <path d="M10 1H20V5H30V14H10Z" fill="url(#fill)"/>
        """).bitmap.toPixelMap()
        for (y in 0 until actual.height) for (x in 0 until actual.width) {
            assertEquals(expected[x, y], actual[x, y], "at ($x, $y)")
        }
    }

    @Test
    fun contextPaintResolvesCurrentColorOnThePaintedElement() = svgRasterTest {
        // Adapted from WPT svg/painting/paint-context-003.svg.
        val actual = render("""
            <defs><g id="tile" color="green"><rect width="8" height="8" fill="context-fill" stroke="context-stroke"/></g></defs>
            <g color="red" stroke-width="2">
                <use x="3" y="3" href="#tile" fill="currentcolor" stroke="none"/>
                <use x="16" y="3" href="#tile" fill="none" stroke="currentcolor"/>
            </g>
        """).bitmap.toPixelMap()
        val expected = render("""
            <rect x="3" y="3" width="8" height="8" fill="green"/>
            <rect x="16" y="3" width="8" height="8" fill="none" stroke="green" stroke-width="2"/>
        """).bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun markerOrientationAcceptsAngleUnits() = svgRasterTest {
        fun pixels(angle: String) = render("""
            <defs><marker id="tip" markerUnits="userSpaceOnUse" markerWidth="8" markerHeight="3" orient="$angle">
                <rect width="8" height="3" fill="context-stroke"/>
            </marker></defs>
            <path d="M2 4H15" stroke="red" marker-end="url(#tip)"/>
        """).bitmap.toPixelMap()
        val expected = pixels("90deg")
        assertEquals(Color.Red.toArgb(), expected[13, 9].toArgb())
        for (angle in listOf("90", "0.25turn", "100grad", "${kotlin.math.PI / 2}rad")) {
            val actual = pixels(angle)
            for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], angle)
        }
    }

    @Test
    fun markerShorthandAppliesOnlyAsCss() = svgRasterTest {
        // WPT svg/painting/marker-004.svg: only the longhands are presentation attributes.
        val pixels = render("""
            <defs><marker id="tip" markerUnits="userSpaceOnUse" markerWidth="4" markerHeight="4" refX="2" refY="2">
                <rect width="4" height="4" fill="red"/>
            </marker></defs>
            <style>.marked { marker:url(#tip) }</style>
            <g marker="url(#tip)" fill="none" stroke="blue">
                <path d="M6 3H18 H30"/>
                <path d="M6 8H18 H30" class="marked"/>
                <path d="M6 13H18 H30" style="marker:url(#tip); marker-mid:none"/>
            </g>
        """).bitmap.toPixelMap()
        for (x in listOf(6, 18, 30)) {
            assertEquals(0f, pixels[x, 1].alpha, "presentation shorthand at $x")
            assertEquals(Color.Red, pixels[x, 7], "stylesheet shorthand at $x")
            assertEquals(if (x == 18) 0f else 1f, pixels[x, 11].alpha, "inline shorthand at $x")
        }
    }

    @Test
    fun strokeWidthMarkerUsesNonScalingStrokeSpace() = svgRasterTest {
        // Adapted from WPT svg/painting/marker-units-strokewidth-non-scaling-stroke-bounds.svg.
        val body = """
            <defs><marker id="tip" markerWidth="20" markerHeight="20">
                <rect width="20" height="20" fill="green"/>
            </marker></defs>
            <rect width="12" height="12" fill="red"/>
            <line x1="-60" y1="-60" x2="-70" y2="-60" vector-effect="non-scaling-stroke"
                  stroke="red" stroke-width="1" marker-start="url(#tip)" transform="scale(.1)"/>
            <g opacity=".5">
            <line x1="8" y1="30" x2="64" y2="30" transform="scale(.5)" vector-effect="non-scaling-stroke"
                  stroke="blue" stroke-width="2"/>
            </g>
        """
        for (rasterSide in listOf(40, 80)) {
            val actual = render(body, rasterSide = rasterSide).bitmap.toPixelMap()
            val expected = render("""
                <rect width="14" height="14" fill="green"/>
                <line x1="4" y1="15" x2="32" y2="15" stroke="blue" stroke-width="2" opacity=".5"/>
            """, rasterSide = rasterSide).bitmap.toPixelMap()
            assertEquals(rasterSide, actual.width)
            for (y in 0 until actual.height) for (x in 0 until actual.width) {
                assertEquals(expected[x, y], actual[x, y], "$rasterSide at ($x,$y)")
            }
        }
    }

    @Test
    fun malformedPointPairKeepsTheCompletedPolygonOrPolyline() = svgRasterTest {
        val paint = "fill='lime' stroke='blue' stroke-width='2'"
        for (element in listOf("polygon", "polyline")) {
            val close = if (element == "polygon") " Z" else ""
            val expected = render("<path d='M3 3 L12 3 L12 12$close' $paint/>").bitmap.toPixelMap()
            for (suffix in listOf("9", "9,", "9,invalid 30,14")) {
                val actual = render("<$element points='3,3 12,3 12,12 $suffix' $paint/>").bitmap.toPixelMap()
                for (y in 0 until 16) for (x in 0 until 40) {
                    assertEquals(expected[x, y], actual[x, y], "$element, $suffix, ($x,$y)")
                }
            }
            val noPair = render("<$element points='3' $paint/><rect x='20' width='8' height='8' fill='red'/>")
                .bitmap.toPixelMap()
            assertEquals(Color.Transparent, noPair[3, 3])
            assertEquals(Color.Red, noPair[23, 4])
        }
    }

    @Test
    fun calibratedCircleMatchesTheDashPhaseOfTwoArcs() = svgRasterTest {
        // Adapted from WPT svg/shapes/pathlength-002.svg.
        fun pixels(shape: String) = render("""
            <g fill="none" stroke="red" stroke-width="2" stroke-dasharray="1" pathLength="4">$shape</g>
        """).bitmap.toPixelMap()
        val circle = pixels("""<circle cx="12" cy="8" r="6" pathLength="4"/>""")
        val arcs = pixels("""<path d="M18 8A6 6 0 0 1 6 8A6 6 0 0 1 18 8Z" pathLength="4"/>""")
        for ((x, y) in listOf(16 to 12, 7 to 12, 7 to 3, 16 to 3)) {
            assertEquals(arcs[x, y].alpha, circle[x, y].alpha, .15f, "($x,$y)")
        }
        assertTrue(circle[16, 12].alpha > .8f)
        assertEquals(0f, circle[7, 12].alpha)
    }

    @Test
    fun ovalDashCalibrationStartsAtTheRightmostPoint() = svgRasterTest {
        val pixels = render("""
            <g fill="none" stroke="blue" stroke-width="2" stroke-dasharray="1 3">
                <circle cx="9" cy="8" r="5" pathLength="4"/>
                <ellipse cx="27" cy="8" rx="6" ry="4" pathLength="4"/>
            </g>
        """).bitmap.toPixelMap()
        assertTrue(pixels[12, 11].alpha > .8f)
        assertTrue(pixels[31, 10].alpha > .8f)
        assertEquals(0f, pixels[12, 4].alpha)
        assertEquals(0f, pixels[31, 5].alpha)
        assertEquals(0f, pixels[4, 8].alpha)
        assertEquals(0f, pixels[21, 8].alpha)
    }

    @Test
    fun textPathCalibratesAbsoluteButNotPercentageOffsets() = svgRasterTest {
        fun pixels(offset: String, authorLength: String = "10", stylesheet: String = "") = render("""
            $stylesheet
            <defs><path id="track" d="M0 13 H40" pathLength="$authorLength"/></defs>
            <text font-size="10"><textPath href="#track" startOffset="$offset">A</textPath></text>
        """).bitmap.toPixelMap()
        val percent = pixels("50%")
        assertTrue((20..29).any { x -> (3..13).any { y -> percent[x, y].toArgb() != 0 } })
        for ((offset, length) in listOf("5" to "10", "calc(25% + 2.5px)" to "10", "12.5vw" to "10",
            "calc(50% + 0px)" to "0", "min(50%, 10px)" to "0")) {
            val actual = pixels(offset, length)
            for (x in 0 until 40) for (y in 0 until 16) assertEquals(percent[x, y], actual[x, y], "$offset at ($x,$y)")
        }
        val styled = pixels("5", "40", "<style>#track { path-length: 10px }</style>")
        for (x in 0 until 40) for (y in 0 until 16) assertEquals(percent[x, y], styled[x, y])
    }

    @Test
    fun nestedTextLengthKeepsItsOwnGlyphScale() = svgRasterTest {
        fun pixels(length: Int) = render("""
            <text x="2" y="12" font-size="8" textLength="$length" lengthAdjust="spacingAndGlyphs">H<tspan textLength="6" lengthAdjust="spacingAndGlyphs">H</tspan>H</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="2" y="12" font-size="8" textLength="9" lengthAdjust="spacingAndGlyphs">H</text>
            <text x="11" y="12" font-size="8" textLength="6" lengthAdjust="spacingAndGlyphs">H</text>
            <text x="17" y="12" font-size="8" textLength="9" lengthAdjust="spacingAndGlyphs">H</text>
        """).bitmap.toPixelMap()
        val actual = pixels(24)
        val shorter = pixels(4)
        val innerOnly = render("""
            <text x="2" y="12" font-size="8" textLength="6" lengthAdjust="spacingAndGlyphs">H</text>
        """).bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y], actual[x, y])
            assertEquals(innerOnly[x, y], shorter[x, y])
        }
    }

    @Test
    fun largeNestedTextLengthDoesNotHideTheAdjustableAdvance() = svgRasterTest {
        val actual = render("""
            <rect x="2" y="2" width="4" height="4" fill="lime"/>
            <text x="2" y="12" font-size="8" textLength="4" lengthAdjust="spacingAndGlyphs">H<tspan x="100" textLength="1000000000" lengthAdjust="spacingAndGlyphs">H</tspan></text>
        """).bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(if (x in 2..5 && y in 2..5) 0xff00ff00.toInt() else 0, actual[x, y].toArgb())
        }
    }

    @Test
    fun outerTextLengthSpacingKeepsTheInnerGlyphScale() = svgRasterTest {
        val actual = render("""
            <text x="2" y="12" font-size="8" font-family="monospace" textLength="30">H<tspan textLength="12" lengthAdjust="spacingAndGlyphs">HH</tspan>H</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="17" y="12" font-size="8" font-family="monospace" text-anchor="middle" textLength="12" lengthAdjust="spacingAndGlyphs">HH</text>
            <text x="2" y="12" font-size="8" font-family="monospace">H</text>
            <text x="32" y="12" font-size="8" font-family="monospace" text-anchor="end">H</text>
        """).bitmap.toPixelMap()
        assertTrue((11..22).any { x -> (4..12).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "at ($x,$y)")
        }
    }

    @Test
    fun nestedTextLengthKeepsTheSpacingBetweenInnerGlyphs() = svgRasterTest {
        val actual = render("""
            <text x="2" y="12" font-size="8" textLength="30" lengthAdjust="spacingAndGlyphs">H<tspan textLength="12">HH</tspan>H</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="2" y="12" font-size="8" textLength="9" lengthAdjust="spacingAndGlyphs">H</text>
            <text x="11" y="12" font-size="8" textLength="12">HH</text>
            <text x="23" y="12" font-size="8" textLength="9" lengthAdjust="spacingAndGlyphs">H</text>
        """).bitmap.toPixelMap()
        assertTrue((11..22).any { x -> (4..12).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "at ($x,$y)")
        }
    }

    @Test
    fun reversedTextPathCalibratesOffsetFromTheOriginalEnd() = svgRasterTest {
        fun pixels(path: String, offset: String, side: String) = render("""
            <defs><path id="track" d="$path" pathLength="10"/></defs>
            <text font-size="12"><textPath font-size="8" href="#track" startOffset="$offset" side="$side">H</textPath></text>
        """).bitmap.toPixelMap()
        val expected = pixels("M40 4H0", "25%", "left")
        assertTrue((22..29).any { x -> (4..13).any { y -> expected[x, y].alpha > 0f } })
        for (offset in listOf("2.5", "25%", "0.3125em")) {
            val actual = pixels("M0 4H40", offset, "right")
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(expected[x, y], actual[x, y], "$offset at ($x,$y)")
            }
        }
    }

    @Test
    fun reverseSideStartOffsetMatchesAnExplicitlyReversedPathAcrossSpans() = svgRasterTest {
        // Adapted from WPT svg/text/textpath-side-right-startoffset.svg.
        fun pixels(path: String, side: String) = render("""
            <defs><path id="track" d="$path"/></defs>
            <text font-size="5"><textPath href="#track" side="$side" startOffset="8">
                <tspan fill="blue">HH</tspan><tspan fill="orange">HH</tspan>
            </textPath></text>
        """).bitmap.toPixelMap()
        val actual = pixels("M2 5H38", "right")
        val expected = pixels("M38 5H2", "left")
        val ink = (0 until 16).flatMap { y -> (0 until 40).map { x -> expected[x, y] } }
        assertTrue(ink.any { it.alpha > 0f && it.blue > it.red })
        assertTrue(ink.any { it.alpha > 0f && it.red > it.blue })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y], actual[x, y], "at ($x, $y)")
        }
    }

    @Test
    fun transformOriginsUseFillAndViewportReferenceBoxes() = svgRasterTest {
        val pixels = render("""
            <rect x="6" y="2" width="6" height="4" fill="red" transform="scale(2)"
                  style="transform-box: fill-box; transform-origin: right bottom"/>
            <svg x="20" width="20" height="16" viewBox="10 0 20 16">
                <rect x="18" y="8" width="4" height="4" fill="blue" transform="scale(2)"
                      transform-origin="50% 50%"/>
            </svg>
        """).bitmap.toPixelMap()
        assertEquals(0xffff0000.toInt(), pixels[2, 3].toArgb())
        assertEquals(0, pixels[13, 3].toArgb())
        assertEquals(0xff0000ff.toInt(), pixels[27, 10].toArgb())
        assertEquals(0, pixels[25, 10].toArgb())
    }

    @Test
    fun strokeBoxUsesTheActualStrokeOutline() = svgRasterTest {
        val pixels = render("""
            <rect x="10" y="8" width="10" height="6" fill="red" stroke="blue" stroke-width="4"
                  transform="scale(2)" transform-origin="right bottom" transform-box="stroke-box"/>
        """).bitmap.toPixelMap()
        assertEquals(0xff0000ff.toInt(), pixels[20, 8].toArgb())
        assertEquals(0, pixels[23, 8].toArgb())
    }

    @Test
    fun cssTransformsResolveAngleUnitsAndBoxRelativeTranslations() = svgRasterTest {
        val pixels = render("""
            <rect width="8" height="4" fill="blue" style="transform-box: fill-box;
                  transform: translateX(100%) translateY(12px) rotate(-.25turn) scaleX(.5)"/>
        """).bitmap.toPixelMap()
        assertEquals(0xff0000ff.toInt(), pixels[10, 9].toArgb())
        assertEquals(0, pixels[6, 9].toArgb())
        assertEquals(0, pixels[10, 13].toArgb())
    }

    @Test
    fun inlineTextPathOverridesHrefAndItsDeclaredLength() = svgRasterTest {
        fun pixels(content: String) = render("""
            <defs><path id="track" d="M0 13 H40" pathLength="10"/></defs>
            <text font-size="10">$content</text>
        """).bitmap.toPixelMap()
        val expected = pixels("""<textPath href="#track" startOffset="5">A</textPath>""")
        val actual = pixels("""<textPath href="#track" path="M0 13 H40" startOffset="20">A</textPath>""")
        assertTrue((20..29).any { x -> (3..13).any { y -> actual[x, y].toArgb() != 0 } })
        for (x in 0 until 40) for (y in 0 until 16) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun inlineTextPathFallsBackOnlyWithoutAValidSegment() = svgRasterTest {
        // Adapted from WPT svg/text/reftests/textpath-path-attr-{empty,invalid-path,whitespace}-fallback.svg.
        fun pixels(path: String) = render("""
            <path id="curve" d="M2 12H40" fill="none"/>
            <text font-size="8"><textPath href="#curve" $path>Text</textPath></text>
        """).bitmap.toPixelMap()
        val fallback = pixels("")
        val inline = pixels("path='M12 8H40'")
        val remainsInline = pixels("path='M12 8H40 invalid'")
        val zeroLength = pixels("path='M12 8H12'")
        val invalid = listOf("", "   ", "invalid", "M12 8 L").map { pixels("path='$it'") }
        assertTrue((2 until 12).any { x -> (5 until 13).any { y -> fallback[x, y].alpha > .5f } })
        assertTrue((12 until 25).any { x -> (0 until 8).any { y -> inline[x, y].alpha > .5f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            for (actual in invalid) assertEquals(fallback[x, y], actual[x, y])
            assertEquals(inline[x, y], remainsInline[x, y])
            assertEquals(0f, zeroLength[x, y].alpha)
        }
    }

    @Test
    fun verticalTextPathUsesVerticalCoordinatesAlongThePath() = svgRasterTest {
        fun pixels(attributes: String) = render("""
            <text font-size="6" $attributes><textPath path="M0 11H40">HH</textPath></text>
        """).bitmap.toPixelMap()
        val expected = pixels("x='5 23' dx='0 2' dy='0 -2'")
        val actual = pixels("writing-mode='vertical-rl' text-orientation='sideways' dominant-baseline='alphabetic' x='35 38' y='5 23' dy='0 2' dx='0 2'")
        assertTrue((25..29).any { x -> (5..11).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun inlineAreaPreservesLengthAdjustmentsInsideTextPath() = svgRasterTest {
        fun pixels(area: String, pathAttributes: String, content: String) = render("""
            <text font-size="6" $area><textPath path="M0 11H40" $pathAttributes>$content</textPath></text>
        """).bitmap.toPixelMap()
        val adjustment = "textLength='30' lengthAdjust='spacingAndGlyphs'"
        val expected = pixels("", adjustment, "H H")
        val pathLength = pixels("inline-size='5'", adjustment, "H H")
        val spanLength = pixels("inline-size='5'", "", "<tspan $adjustment>H H</tspan>")
        assertTrue((22..28).any { x -> (5..11).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y], pathLength[x, y])
            assertEquals(expected[x, y], spanLength[x, y])
        }
    }

    @Test
    fun inlineTextPathUsesItsAncestorTransformExactlyOnce() = svgRasterTest {
        // Adapted from WPT svg/text/textpath-path-attr-ancestor-transform.svg.
        val track = "M1 7 H24"
        fun pixels(path: String) = render("""
            <defs><path id="track" d="$track"/></defs>
            <g transform="translate(7 2) rotate(10)">
                <text font-size="7"><textPath $path>ABC</textPath></text>
            </g>
        """).bitmap.toPixelMap()
        val expected = pixels("href='#track'")
        val actual = pixels("path='$track'")
        assertTrue((8..22).any { x -> (3..12).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun textPathUsesTheCenterOfADegenerateFillBoxBeforeOrAfterItsTarget() = svgRasterTest {
        // Adapted from WPT svg/text/reftests/text-path-transformed-fill-box{,-path-after-text}.html.
        val text = """<text font-size="6" fill="blue"><textPath href="#track">XX</textPath></text>"""
        fun pixels(track: String, transform: String, pathFirst: Boolean) = render(buildString {
            if (!pathFirst) append(text)
            append("""<path id="track" d="$track" fill="none" stroke="black" $transform/>""")
            if (pathFirst) append(text)
        }).bitmap.toPixelMap()
        for ((track, center) in listOf("M6 10H33" to "19.5 10", "M20 2V14" to "20 8")) {
            for (pathFirst in listOf(true, false)) {
                val expected = pixels(track, "transform='rotate(20 $center)'", pathFirst)
                val actual = pixels(track,
                    "style='transform:rotate(20deg);transform-box:fill-box;transform-origin:center'", pathFirst,
                )
                assertTrue((0 until 40).any { x -> (0 until 16).any { y ->
                    expected[x, y].blue > .5f && expected[x, y].alpha > .5f
                } }, track)
                for (y in 0 until 16) for (x in 0 until 40) {
                    assertEquals(expected[x, y], actual[x, y], "$track pathFirst=$pathFirst ($x,$y)")
                }
            }
        }
    }

    @Test
    fun scalingTheReferencedPathMovesTextWithoutScalingGlyphs() = svgRasterTest {
        // WPT svg/text/reftests/text-path-transformed.html and its reference, with the SVGs extracted from HTML.
        fun pixels(path: String) = assertNotNull(renderSvgImage(
            """
            <svg width="200" height="200" viewBox="0 0 200 200" xmlns="http://www.w3.org/2000/svg"
                 xmlns:xlink="http://www.w3.org/1999/xlink">
                $path
                <text x="0" y="0"><textPath xlink:href="#guide" font-size="40">XXXX</textPath></text>
            </svg>
        """.encodeToByteArray(),
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 200; maxRasterSide = 200 },
        )).bitmap.toPixelMap()
        val actual = pixels("""<path id="guide" d="M 0 50 H 200" stroke="black" transform="scale(2)"/>""")
        val expected = pixels("""<path id="guide" d="M 0 100 H 200" stroke="black" stroke-width="2"/>""")
        assertTrue((65..95).any { y -> (0 until 200).any { x -> expected[x, y].alpha > .5f } })
        for (y in 0 until 200) for (x in 0 until 200) {
            assertEquals(expected[x, y], actual[x, y], "($x,$y)")
        }
    }

    @Test
    fun inlineTextAcrossSubpathsMatchesReferencedGeometry() = svgRasterTest {
        // Adapted from WPT svg/text/textpath-path-attr-multiple-subpaths.svg.
        val track = "M1 6 H13 M20 14 H39"
        fun pixels(pathAttribute: String) = render("""
            <defs><path id="track" d="$track"/></defs>
            <text font-size="8"><textPath $pathAttribute>AAAAAA</textPath></text>
        """).bitmap.toPixelMap()
        val expected = pixels("href='#track'")
        val actual = pixels("path='$track'")
        assertTrue((1..12).any { x -> (0..5).any { y -> actual[x, y].alpha > 0f } })
        assertTrue((20..38).any { x -> (8..13).any { y -> actual[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun paintServersInheritEmptyTransformsAndFallBackForSingularTransforms() = svgRasterTest {
        val pixels = render("""
            <defs>
                <linearGradient id="base" gradientTransform="translate(1,0)">
                    <stop offset="25%" stop-color="lime"/><stop offset="25%" stop-color="red"/>
                </linearGradient>
                <linearGradient id="empty" href="#base" gradientTransform="  "/>
                <linearGradient id="identity" href="#base" gradientTransform="none"/>
                <linearGradient id="singular" href="#base" gradientTransform="scale(0,1)"/>
                <radialGradient id="radial" gradientTransform="matrix(1 1 1 1 0 0)">
                    <stop stop-color="red"/>
                </radialGradient>
                <pattern id="tile" width="8" height="8" patternUnits="userSpaceOnUse" patternTransform="scale(2)">
                    <rect width="8" height="8" fill="red"/><rect width="4" height="8" fill="lime"/>
                </pattern>
                <pattern id="inherited" href="#tile" patternTransform=""/>
                <pattern id="collapsed" href="#tile" patternTransform="scale(1,0)"/>
            </defs>
            <rect width="8" height="8" fill="url(#empty)"/>
            <rect x="8" width="8" height="8" fill="url(#identity)"/>
            <rect x="16" width="8" height="8" fill="url(#singular) blue"/>
            <rect x="24" width="8" height="8" fill="url(#radial) blue"/>
            <rect x="32" width="8" height="8" fill="url(#singular) none"/>
            <rect y="8" width="8" height="8" fill="url(#inherited)"/>
            <rect x="8" y="8" width="8" height="8" fill="url(#collapsed) blue"/>
        """).bitmap.toPixelMap()
        assertEquals(Color.Green, pixels[6, 4])
        assertEquals(Color.Red, pixels[14, 4])
        assertEquals(Color.Blue, pixels[22, 4])
        assertEquals(Color.Blue, pixels[30, 4])
        assertEquals(0f, pixels[38, 4].alpha)
        assertEquals(Color.Green, pixels[6, 12])
        assertEquals(Color.Blue, pixels[14, 12])
    }

    @Test
    fun gradientTransformsCascadeOverAttributesAndTemplateDefaults() = svgRasterTest {
        // CSS Transforms §5, §6.1 and SVG 2 §14.1.1: a template contributes its attribute,
        // while its own stylesheet still applies when that template is directly referenced.
        val pixels = render("""
            <style>
                #base { transform: none }
                #percent { transform: translateX(50%) }
                #flip { transform: scaleX(-1); transform-origin: center }
            </style>
            <defs>
                <linearGradient id="base" gradientTransform="translate(.25 0)">
                    <stop offset=".25" stop-color="lime"/><stop offset=".25" stop-color="blue"/>
                </linearGradient>
                <linearGradient id="copy" href="#base"/>
                <linearGradient id="reset" href="#base" style="transform: initial"/>
                <linearGradient id="percent" href="#base" gradientTransform="translate(-.25 0)" style="transform: unknown(4)"/>
                <linearGradient id="flip" href="#base"/>
            </defs>
            <rect width="8" height="8" fill="url(#base)"/>
            <rect x="8" width="8" height="8" fill="url(#copy)"/>
            <rect x="16" width="8" height="8" fill="url(#reset)"/>
            <rect x="24" width="8" height="8" fill="url(#percent)"/>
            <rect y="8" width="8" height="8" fill="url(#flip)"/>
        """).bitmap.toPixelMap()
        assertEquals(Color.Blue, pixels[3, 4])
        assertEquals(Color.Green, pixels[11, 4])
        assertEquals(Color.Blue, pixels[13, 4])
        assertEquals(Color.Blue, pixels[19, 4])
        assertEquals(Color.Green, pixels[29, 4])
        assertEquals(Color.Blue, pixels[31, 4])
        assertEquals(Color.Blue, pixels[5, 12])
        assertEquals(Color.Green, pixels[6, 12])
    }

    @Test
    fun patternTransformPercentagesUseTheSelectedPatternUnits() = svgRasterTest {
        // Four units in a 16-unit object box; ten units in the 40-unit user-space viewport.
        val pixels = render("""
            <style>pattern { transform: translateX(25%) }</style>
            <defs>
                <pattern id="object" width=".5" height="1" patternTransform="translate(0)" patternContentUnits="objectBoundingBox">
                    <rect width=".125" height="1" fill="lime"/>
                </pattern>
                <pattern id="user" width="8" height="8" patternTransform="translate(4)" patternUnits="userSpaceOnUse">
                    <rect width="2" height="8" fill="blue"/>
                </pattern>
            </defs>
            <rect x="3" width="16" height="8" fill="url(#object)"/>
            <rect y="8" width="24" height="8" fill="url(#user)"/>
        """).bitmap.toPixelMap()
        assertEquals(Color.Transparent, pixels[4, 4])
        assertEquals(Color.Green, pixels[8, 4])
        assertEquals(Color.Blue, pixels[2, 12])
        assertEquals(Color.Transparent, pixels[4, 12])
        assertEquals(Color.Blue, pixels[10, 12])
    }

    @Test
    fun paintTemplatesRecomputeInheritedStylesInsideTheirOwnShadowTree() = svgRasterTest {
        // SVG 2 §14.1.1: selected template children inherit from the host and keep their own sibling order.
        val pixels = render("""
            <style>
                #gradientSource > stop { stop-color: red }
                .end:nth-child(2) { stop-color: blue }
                #patternSource > rect { fill: red }
                .nested > rect { fill: yellow }
            </style>
            <defs>
                <linearGradient id="gradientSource" color="red">
                    <stop offset=" 50% " stop-color="currentColor"/><stop class="end" offset="50%"/>
                </linearGradient>
                <radialGradient id="gradientLink" href="#gradientSource"/>
                <linearGradient id="gradientHost" href="#gradientLink" color="lime"><title>Host</title></linearGradient>
                <linearGradient id="ownGradient" href="#gradientSource"><style>unused { fill: red }</style></linearGradient>
                <pattern id="patternSource" patternUnits="userSpaceOnUse" width="8" height="8" color="red">
                    <rect width="4" height="8" fill="currentColor"/>
                    <g class="nested"><rect x="4" width="4" height="8"/></g>
                </pattern>
                <pattern id="patternHost" href="#patternSource" color="lime"><desc>Host</desc></pattern>
                <pattern id="ownPattern" href="#patternSource"><g display="none"/></pattern>
            </defs>
            <rect width="8" height="8" fill="url(#gradientSource)"/>
            <rect x="8" width="8" height="8" color="yellow" fill="url(#gradientHost)"/>
            <rect x="16" width="8" height="8" fill="url(#ownGradient) orange"/>
            <rect x="24" width="8" height="8" color="blue" fill="url(#patternHost)"/>
            <rect x="32" width="8" height="8" fill="url(#ownPattern) orange"/>
        """).bitmap.toPixelMap()
        assertEquals(Color.Red, pixels[2, 4])
        assertEquals(Color.Green, pixels[10, 4])
        assertEquals(Color.Blue, pixels[14, 4])
        assertEquals(Color.Transparent, pixels[18, 4])
        assertEquals(Color.Green, pixels[26, 4])
        assertEquals(Color.Yellow, pixels[30, 4])
        assertEquals(Color.Transparent, pixels[34, 4])
    }

    @Test
    fun patternTransformUsesBoundingBoxUnitsBeforePositioningTiles() = svgRasterTest {
        // A .25 translation moves a 16-unit bounding box's tile by four user units, not .25.
        val pixels = render("""
            <defs>
                <pattern id="scaled" width=".5" height="1" patternTransform="translate(.25 0)" patternContentUnits="objectBoundingBox">
                    <rect width=".125" height="1" fill="lime"/>
                </pattern>
                <pattern id="mixed" width=".5" height="1" patternTransform="translate(.25 0)">
                    <rect width="2" height="8" fill="blue"/>
                </pattern>
                <pattern id="disabled" width="0" height="8" patternUnits="userSpaceOnUse">
                    <rect width="8" height="8" fill="red"/>
                </pattern>
            </defs>
            <rect x="3" width="16" height="8" fill="url(#scaled)"/>
            <rect x="3" y="8" width="16" height="8" fill="url(#mixed)"/>
            <rect x="24" width="8" height="8" fill="url(#disabled) orange"/>
            <rect x="32" width="8" height="8" fill="url(#missing) lime"/>
        """).bitmap.toPixelMap()
        for ((y, color) in listOf(4 to Color.Green, 12 to Color.Blue)) {
            assertEquals(Color.Transparent, pixels[4, y])
            assertEquals(color, pixels[8, y])
            assertEquals(Color.Transparent, pixels[10, y])
            assertEquals(color, pixels[16, y])
        }
        assertEquals(Color.Transparent, pixels[28, 4])
        assertEquals(Color.Green, pixels[36, 4])
    }

    @Test
    fun radialGradientInheritsItsStartingRadius() = svgRasterTest {
        val pixels = render("""
            <defs>
                <radialGradient id="base" gradientUnits="userSpaceOnUse" cx="10" cy="8" r="10" fr="4">
                    <stop offset="50%" stop-color="red"/><stop offset="50%" stop-color="blue"/>
                </radialGradient>
                <radialGradient id="ink" href="#base"/>
            </defs>
            <rect width="22" height="16" fill="url(#ink)"/>
        """).bitmap.toPixelMap()
        assertEquals(0xffff0000.toInt(), pixels[16, 8].toArgb())
        assertEquals(0xff0000ff.toInt(), pixels[18, 8].toArgb())
    }

    @Test
    fun rightSideReversesContourOrderAndGlyphDirection() = svgRasterTest {
        fun pixels(path: String, side: String) = render("""
            <text font-size="8"><textPath path="$path" side="$side" startOffset="2">AAA</textPath></text>
        """).bitmap.toPixelMap()
        val expected = pixels("M38 6 H29 M17 6 H1", "left")
        val reversed = pixels("M1 6 H17 M29 6 H38", "right")
        assertTrue((30..37).any { x -> (6..14).any { y -> reversed[x, y].toArgb() != 0 } })
        assertTrue((1..17).any { x -> (6..14).any { y -> reversed[x, y].toArgb() != 0 } })
        for (x in 0 until 40) for (y in 0 until 16) assertEquals(expected[x, y], reversed[x, y])
    }

    @Test
    fun zeroLengthSubpathDoesNotChangeTextPlacementAtAJoin() = svgRasterTest {
        for ((side, baseline) in listOf("left" to 12, "right" to 4)) {
            fun pixels(extra: String) = render("""
                <text font-size="8"><textPath path="M2 ${baseline}H10 $extra M30 ${baseline}H38"
                    side="$side" startOffset="4" textLength="8" lengthAdjust="spacingAndGlyphs">H</textPath></text>
            """).bitmap.toPixelMap()
            val expected = pixels("")
            val actual = pixels("M20 8H20Z")
            assertTrue((0 until expected.height).any { y -> (0 until expected.width).any { x -> expected[x, y].alpha > 0f } })
            for (y in 0 until expected.height) for (x in 0 until expected.width) {
                assertEquals(expected[x, y], actual[x, y], "$side at ($x, $y)")
            }
        }
    }

    @Test
    fun reversedTextPathKeepsTheFirstTraversedContourAtAnExactJoin() = svgRasterTest {
        fun pixels(path: String, side: String) = render("""
            <text font-size="8"><textPath path="$path" side="$side" startOffset="4"
                  textLength="8" lengthAdjust="spacingAndGlyphs">H</textPath></text>
        """).bitmap.toPixelMap()
        val expected = pixels("M38 6 H30 M17 6 H1", "left")
        val actual = pixels("M1 6 H17 M30 6 H38", "right")
        assertTrue((26..34).any { x -> (6..14).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun preservedNewlinesResetTheAnchorAndAdvanceEmptyLines() = svgRasterTest {
        val actual = render("""
            <text x="12" y="5" font-size="6" text-anchor="middle"
                  style="white-space: pre-line; line-height: 5px">A   A  &#13;&#10;&#10;  B</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="12" y="5" font-size="6" text-anchor="middle">A A<tspan x="12" y="15">B</tspan></text>
        """).bitmap.toPixelMap()
        assertTrue((8..15).any { x -> (10..14).any { y -> actual[x, y].toArgb() != 0 } })
        for (x in 0 until 40) for (y in 0 until 16) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun unknownChildrenAreExcludedFromTextAndPositionLists() = svgRasterTest {
        // Adapted from WPT svg/text/text-unknown-element-not-rendered.svg.
        fun pixels(content: String) = render("""
            <text x="2 9 16 23" y="11" font-size="8" fill="green">$content</text>
        """).bitmap.toPixelMap()
        val expected = pixels("ABCD")
        assertTrue((23 until 32).any { x -> (3..11).any { y -> expected[x, y].alpha > 0f } })
        val actual = pixels("AB<unknown fill='red'>XX</unknown>CD")
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun paintServersInTextSupplyTemplateAttributesButNotChildren() = svgRasterTest {
        val pixels = render("""
            <defs>
                <linearGradient id="fromStops" href="#innerGradient"/>
                <linearGradient id="fromGeometry" href="#innerGradient">
                    <stop stop-color="blue"/><stop offset="1" stop-color="red"/>
                </linearGradient>
                <pattern id="fromTile" href="#innerPattern"/>
                <pattern id="fromSize" href="#innerPattern"><rect width="2" height="3" fill="blue"/></pattern>
            </defs>
            <text><tspan>
                <linearGradient id="innerGradient" x1="100%" x2="0%"><stop stop-color="red"/></linearGradient>
                <pattern id="innerPattern" patternUnits="userSpaceOnUse" width="4" height="3">
                    <rect width="4" height="3" fill="red"/>
                </pattern>
                <filter id="innerFilter"><feFlood flood-color="blue"/></filter>
            </tspan></text>
            <rect width="40" height="16" fill="green"/>
            <rect width="8" height="8" fill="url(#fromStops) red"/>
            <rect x="8" width="8" height="8" fill="url(#fromTile) green"/>
            <rect x="16" width="8" height="8" fill="url(#innerGradient) blue"/>
            <rect x="24" width="8" height="8" fill="url(#innerPattern) blue"/>
            <rect x="32" width="8" height="8" fill="red" filter="url(#innerFilter)"/>
            <rect y="8" width="16" height="8" fill="url(#fromGeometry)"/>
            <rect x="16" y="8" width="16" height="8" fill="url(#fromSize)"/>
        """).bitmap.toPixelMap()
        val green = 0xff008000.toInt()
        val blue = 0xff0000ff.toInt()
        assertEquals(green, pixels[4, 4].toArgb())
        assertEquals(green, pixels[12, 4].toArgb())
        assertEquals(blue, pixels[20, 4].toArgb())
        assertEquals(blue, pixels[28, 4].toArgb())
        assertEquals(blue, pixels[36, 4].toArgb())
        assertTrue(pixels[1, 12].red > .8f && pixels[14, 12].blue > .8f)
        assertEquals(blue, pixels[16, 12].toArgb())
        assertEquals(green, pixels[18, 12].toArgb())
    }

    @Test
    fun invalidTextPositionListsFallBackToTheWholeAncestorList() = svgRasterTest {
        fun pixels(attributes: String) = render("""
            <text x="2 14 27" y="11" dx="0 .5 -1" dy="0 1 -1" rotate="0 5 0"
                  font-size="6" textLength="20" lengthAdjust="spacingAndGlyphs"><tspan $attributes>HIH</tspan></text>
        """).bitmap.toPixelMap()
        val expected = pixels("")
        assertTrue((26..32).any { x -> (6..11).any { y -> expected[x, y].alpha > .25f } })
        for (attributes in listOf(
            "x='30 bogus'", "y='14,,6'", "dx='1e1 nope'", "dy='3,'", "rotate='15 90px'", "rotate=',45'",
            "x='calc(2px + 3px) min(5px,, 6px)'", "y='max(14px, 6px'", "rotate='calc(5 + 10)'",
        )) {
            val actual = pixels(attributes)
            for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "$attributes ($x,$y)")
        }
    }

    @Test
    fun textPositionListsAcceptUnitsExponentsAndMixedSeparators() = svgRasterTest {
        fun pixels(positions: String, rotations: String) = render("""
            <text x="$positions" y="11" rotate="$rotations" font-size="6">HIH</text>
        """).bitmap.toPixelMap()
        val actual = pixels("5e0 , 30%&#9;+3.5em", "0, 20e0&#10;-1e1")
        val math = pixels("calc(2px + 3px), min(30%, 14px)&#9;clamp(0px, calc(3em + 3px), 30px)", "0 20 -10")
        val expected = pixels("5 12 21", "0 20 -10")
        assertTrue((20..25).any { x -> (5..11).any { y -> expected[x, y].alpha > .25f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y], actual[x, y], "literal at ($x,$y)")
            assertEquals(expected[x, y], math[x, y], "math at ($x,$y)")
        }
    }

    @Test
    fun inlineSizeWrappingUsesNaturalAdvancesDespiteTextLength() = svgRasterTest {
        fun pixels(length: String, inlineSize: String = "6") = render("""
            <text x="2" y="5" font-size="6" inline-size="$inlineSize" style="line-height: 5px"
                  $length>A <tspan $length>B</tspan> C</text>
        """).bitmap.toPixelMap()
        val expected = pixels("")
        val length = "textLength='20' lengthAdjust='spacingAndGlyphs'"
        val actual = pixels(length)
        val negative = pixels("textLength='-10'")
        assertTrue((0 until 10).any { x -> (10 until 16).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y], actual[x, y])
            assertEquals(expected[x, y], negative[x, y])
        }
        val unwrapped = pixels(length, "auto")
        val zeroWidth = pixels(length, "0")
        val natural = pixels("", "auto")
        assertTrue((0 until 40).any { x -> (0 until 6).any { y -> unwrapped[x, y] != natural[x, y] } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(unwrapped[x, y], zeroWidth[x, y])
    }

    @Test
    fun textLengthsResolveInsideAnIndependentSvgViewBox() = svgRasterTest {
        fun pixels(width: String, length: String) = render("""
            <svg width="40" height="16" viewBox="0 0 80 32">
                <text x="2" y="10" font-size="10" inline-size="$width" style="line-height: 10px">A B C</text>
                <text x="35" y="30" font-size="12" textLength="$length" lengthAdjust="spacingAndGlyphs">ABC</text>
            </svg>
        """).bitmap.toPixelMap()
        val expected = pixels("10", "24")
        val viewportUnits = pixels("25vw", "60vw")
        val mixedUnits = pixels("calc(25vw + 0px)", "calc(50vw + 4px)")
        val unwrapped = pixels("0", "24")
        assertTrue((0..6).any { x -> (11..14).any { y -> expected[x, y].alpha > 0f && unwrapped[x, y].alpha == 0f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y], viewportUnits[x, y], "viewport units at ($x,$y)")
            assertEquals(expected[x, y], mixedUnits[x, y], "mixed units at ($x,$y)")
        }
    }

    @Test
    fun wrappedTextUsesOnlyTheInitialAbsolutePosition() = svgRasterTest {
        fun pixels(coordinates: String, child: String) = render("""
            <text $coordinates font-size="6" inline-size="5" style="line-height: 5px">A <tspan $child>B</tspan> C</text>
        """).bitmap.toPixelMap()
        val expected = pixels("x='2' y='5'", "")
        val actual = pixels("x='2 20 30' y='5 2 3' dx='9 12' dy='4 3' rotate='25 30'", "x='32' y='4' rotate='invalid'")
        assertTrue((2..8).any { x -> (10..14).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun nowrapKeepsTheInlineAreaWithoutUsingSvgGlyphPositionLists() = svgRasterTest {
        fun pixels(attributes: String) = render("""
            <text font-size="6" inline-size="5" style="white-space: nowrap" $attributes>A B C</text>
        """).bitmap.toPixelMap()
        val expected = pixels("x='2' y='5'")
        val actual = pixels("x='2 20' y='5 12' dx='8' rotate='45' textLength='30' lengthAdjust='spacingAndGlyphs'")
        assertTrue((9..20).any { x -> (0..5).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun preInAnInlineAreaPreservesHardBreaksWithoutSoftWrapping() = svgRasterTest {
        val actual = render("""
            <text x="3 20" y="5 14" dx="8" rotate="45" font-size="6" inline-size="4"
                  style="white-space: pre; line-height: 6px">A B&#10;C</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="3" y="5" font-size="6">A B<tspan x="3" y="11">C</tspan></text>
        """).bitmap.toPixelMap()
        assertTrue((9..13).any { x -> (0..5).any { y -> expected[x, y].alpha > 0f } })
        assertTrue((3..8).any { x -> (7..11).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun forcedBreakDisablesOnlyTheEnclosingTextLength() = svgRasterTest {
        fun pixels(length: String, child: String) = render("""
            <text x="2" y="5" font-size="6" style="white-space: pre; line-height: 6px"
                  $length>A&#10;<tspan $child>BC</tspan></text>
        """).bitmap.toPixelMap()
        val child = "textLength='18' lengthAdjust='spacingAndGlyphs'"
        val expected = pixels("", child)
        val actual = pixels("textLength='30' lengthAdjust='spacingAndGlyphs'", child)
        val natural = pixels("", "")
        var childStretched = false
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y], actual[x, y])
            if (y >= 6 && actual[x, y] != natural[x, y]) childStretched = true
        }
        assertTrue(childStretched)
    }

    @Test
    fun inlineSizeWrapsCollapsedWordsAtTheTextAnchor() = svgRasterTest {
        val wrapping = render("""
            <text x="12" y="5" font-size="6" text-anchor="middle"
                  style="inline-size: 12.5%; inline-size: -9px; inline-size: invalid; line-height: 5px">A  B C</text>
        """).bitmap.toPixelMap()
        val positioned = render("""
            <text x="12" y="5" font-size="6" text-anchor="middle">A<tspan x="12" y="10">B</tspan><tspan x="12" y="15">C</tspan></text>
        """).bitmap.toPixelMap()
        val nowrap = render("""
            <text x="12" y="5" font-size="6" text-anchor="middle" inline-size="5"
                  style="white-space: nowrap">A  &#10; B&#13;&#10;C</text>
        """).bitmap.toPixelMap()
        val singleLine = render("""
            <text x="12" y="5" font-size="6" text-anchor="middle">A B C</text>
        """).bitmap.toPixelMap()
        assertTrue((8..15).any { x -> (10..14).any { y -> wrapping[x, y].toArgb() != 0 } })
        for (x in 0 until 40) for (y in 0 until 16) {
            assertEquals(positioned[x, y], wrapping[x, y])
            assertEquals(singleLine[x, y], nowrap[x, y])
        }
    }

    @Test
    fun percentInlineSizeAlignsEveryLineAtTheSelectedTextAnchor() = svgRasterTest {
        // Adapted from WPT svg/text/text-inline-size-101.svg.
        for (anchor in listOf("start", "middle", "end")) {
            val actual = render("""
                <text x="20" y="5" font-size="6" text-anchor="$anchor" inline-size="12.5%"
                      style="line-height: 5px">A B C</text>
            """).bitmap.toPixelMap()
            val expected = render("""
                <text x="20" y="5" font-size="6" text-anchor="$anchor">A<tspan x="20" y="10">B</tspan><tspan x="20" y="15">C</tspan></text>
            """).bitmap.toPixelMap()
            assertTrue((15..24).any { x -> (10..14).any { y -> expected[x, y].alpha > 0f } })
            for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], anchor)
        }
    }

    @Test
    fun inheritedEmInlineSizeUsesTheDeclaringFontSize() = svgRasterTest {
        val actual = render("""
            <g font-size="20" style="inline-size: .5em">
                <text x="2" y="5" font-size="6" style="inline-size: inherit; line-height: 5px; word-break: break-all">ABC</text>
            </g>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="2" y="5" font-size="6">AB<tspan x="2" y="10">C</tspan></text>
        """).bitmap.toPixelMap()
        for (x in 0 until 40) for (y in 0 until 16) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun filterPaintInputsCoverTheFilterRegionAndHonorPaintOpacity() = svgRasterTest {
        val pixels = render("""
            <defs>
                <filter id="fill" filterUnits="userSpaceOnUse" x="0" y="0" width="12" height="16">
                    <feOffset in="FillPaint"/>
                </filter>
                <filter id="stroke" filterUnits="userSpaceOnUse" x="20" y="0" width="12" height="16">
                    <feOffset in="StrokePaint"/>
                </filter>
            </defs>
            <rect x="3" y="3" width="2" height="2" fill="red" filter="url(#fill)"/>
            <rect x="23" y="3" width="2" height="2" stroke="blue" stroke-opacity="0.5" filter="url(#stroke)"/>
        """).bitmap.toPixelMap()
        assertEquals(0xffff0000.toInt(), pixels[9, 10].toArgb())
        assertEquals(0x800000ff.toInt(), pixels[29, 10].toArgb())
        assertEquals(0, pixels[16, 10].toArgb())
    }

    @Test
    fun absentFillOrStrokePaintLeavesOtherFilterInputsVisible() = svgRasterTest {
        for ((input, paint) in listOf("FillPaint" to "fill='none' stroke='red'", "StrokePaint" to "stroke='none' fill='red'")) {
            val pixels = render("""
                <filter id="paint" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                    <feFlood x="2" y="2" width="5" height="5" flood-color="blue" result="base"/>
                    <feOffset in="$input" dx="5" result="paint"/>
                    <feMerge><feMergeNode in="base"/><feMergeNode in="paint"/></feMerge>
                </filter>
                <rect x="2" y="2" width="10" height="8" $paint filter="url(#paint)"/>
            """).bitmap.toPixelMap()
            assertEquals(0xff0000ff.toInt(), pixels[4, 4].toArgb(), input)
            assertEquals(0, pixels[15, 4].toArgb(), input)
        }
    }

    @Test
    fun filterPaintInputsResolveUseContextPaint() = svgRasterTest {
        val pixels = render("""
            <defs>
                <filter id="fill" filterUnits="userSpaceOnUse" x="0" y="0" width="8" height="12">
                    <feOffset in="FillPaint"/>
                </filter>
                <filter id="stroke" filterUnits="userSpaceOnUse" x="0" y="0" width="8" height="12">
                    <feOffset in="StrokePaint"/>
                </filter>
                <rect id="filled" width="3" height="3" fill="context-fill" filter="url(#fill)"/>
                <rect id="stroked" width="3" height="3" stroke="context-stroke" filter="url(#stroke)"/>
            </defs>
            <use href="#filled" x="5" fill="red" stroke="blue"/>
            <use href="#stroked" x="20" fill="red" stroke="blue"/>
        """).bitmap.toPixelMap()
        assertEquals(0xffff0000.toInt(), pixels[10, 8].toArgb())
        assertEquals(0xff0000ff.toInt(), pixels[25, 8].toArgb())
        assertEquals(0, pixels[15, 8].toArgb())
    }

    @Test
    fun filterTemplatesInheritRasterResolutionUntilLocallyOverridden() = svgRasterTest {
        fun pixels(resolution: String) = render("""
            <filter id="base" filterUnits="userSpaceOnUse" x="0" y="0" width="8" height="8" filterRes="1">
                <feFlood x="0" y="0" width="4" height="4" flood-color="lime"/>
            </filter>
            <filter id="derived" href="#base" $resolution/>
            <rect width="8" height="8" filter="url(#derived)"/>
        """).bitmap.toPixelMap()
        val inherited = pixels("")
        val overridden = pixels("filterRes='8'")
        assertEquals(0xff00ff00.toInt(), inherited[6, 6].toArgb())
        assertEquals(0, overridden[6, 6].toArgb())
        assertEquals(0xff00ff00.toInt(), overridden[2, 2].toArgb())
    }

    @Test
    fun svg11FilterResolutionControlsSamplingOnEachAxis() = svgRasterTest {
        fun pixels(resolution: String) = render("""
            <filter id="resolution" filterUnits="userSpaceOnUse" x="0" y="0" width="8" height="8" $resolution>
                <feFlood x="0" y="0" width="4" height="4" flood-color="lime"/>
            </filter>
            <rect width="8" height="8" filter="url(#resolution)"/>
            <rect x="20" width="4" height="4" fill="blue"/>
        """).bitmap.toPixelMap()
        assertEquals(0, pixels("")[6, 1].toArgb())
        val rectangular = pixels("filterRes='1 2'")
        assertEquals(0xff00ff00.toInt(), rectangular[6, 1].toArgb())
        assertEquals(0, rectangular[6, 6].toArgb())
        assertEquals(0xff00ff00.toInt(), pixels("filterRes='1'")[6, 6].toArgb())
        assertEquals(rectangular[6, 6], pixels("filterRes='1.9 2.9'")[6, 6])
        for (resolution in listOf("1 0", "-1", "1 -2", "1 2 3", "invalid")) {
            val invalid = pixels("filterRes='$resolution'")
            assertEquals(0, invalid[1, 1].toArgb(), resolution)
            assertEquals(0xff0000ff.toInt(), invalid[21, 1].toArgb(), resolution)
        }
    }

    @Test
    fun filterPaintPatternsKeepTheirUserSpacePhase() = svgRasterTest {
        val pattern = """
            <pattern id="ink" patternUnits="userSpaceOnUse" width="4" height="4">
                <rect width="2" height="4" fill="lime"/>
            </pattern>
        """
        val expected = render("""
            $pattern
            <rect x="3" y="2" width="16" height="12" fill="url(#ink)"/>
        """).bitmap.toPixelMap()
        for ((input, property) in listOf("FillPaint" to "fill", "StrokePaint" to "stroke")) {
            val actual = render("""
                $pattern
                <filter id="paint" filterUnits="userSpaceOnUse" x="3" y="2" width="16" height="12">
                    <feOffset in="$input" color-interpolation-filters="sRGB"/>
                </filter>
                <rect x="7" y="5" width="6" height="4" $property="url(#ink)" filter="url(#paint)"/>
            """).bitmap.toPixelMap()
            assertEquals(0xff00ff00.toInt(), actual[4, 8].toArgb(), input)
            assertEquals(0, actual[6, 8].toArgb(), input)
            for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], input)
        }
    }

    @Test
    fun filterPaintPatternsResolveAgainstSourceObjectBounds() = svgRasterTest {
        val expected = render("""
            <pattern id="ink" patternUnits="userSpaceOnUse" width="4" height="4">
                <rect width="2" height="4" fill="lime"/>
            </pattern>
            <rect x="3" y="2" width="16" height="12" fill="url(#ink)"/>
        """).bitmap.toPixelMap()
        for ((input, property) in listOf("FillPaint" to "fill", "StrokePaint" to "stroke")) {
            val actual = render("""
                <pattern id="ink" patternContentUnits="objectBoundingBox" width=".5" height=".5">
                    <rect width=".25" height=".5" fill="lime"/>
                </pattern>
                <filter id="paint" filterUnits="userSpaceOnUse" x="3" y="2" width="16" height="12">
                    <feOffset in="$input" color-interpolation-filters="sRGB"/>
                </filter>
                <rect x="8" y="4" width="8" height="8" $property="url(#ink)" filter="url(#paint)"/>
            """).bitmap.toPixelMap()
            for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "$input at ($x,$y)")
        }
    }

    @Test
    fun tileRepeatsTheOffsetPrimitiveRegionIncludingTransparentPixels() = svgRasterTest {
        // Adapted from the W3C SVG 1.1 test filters-tile-01-b.svg.
        val actual = render("""
            <defs>
                <filter id="tiles" filterUnits="userSpaceOnUse" primitiveUnits="userSpaceOnUse"
                        x="2" y="2" width="30" height="12">
                    <feFlood x="2" y="2" width="7" height="3" flood-color="lime"/>
                    <feOffset x="2" y="2" width="6" height="4" dx="1" dy="1"/>
                    <feTile/>
                </filter>
            </defs>
            <g filter="url(#tiles)"/>
        """).bitmap.toPixelMap()
        val expected = render(buildString {
            for (y in 3..11 step 4) for (x in 3..27 step 6) {
                append("""<rect x="$x" y="$y" width="5" height="3" fill="lime"/>""")
            }
        }).bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "($x,$y)")
    }

    @Test
    fun compositeOperatorsRespectInputOrderAndTransparentPixels() = svgRasterTest {
        // Adapted from W3C SVG 1.1 filters-composite-02-b.svg and filters-composite-03-f.svg.
        val cases = mapOf(
            "over" to listOf(Color.Red, Color.Red, Color.Blue),
            "in" to listOf(Color.Transparent, Color.Red, Color.Transparent),
            "out" to listOf(Color.Red, Color.Transparent, Color.Transparent),
            "atop" to listOf(Color.Transparent, Color.Red, Color.Blue),
            "lighter" to listOf(Color.Red, Color.Magenta, Color.Blue),
            "xor" to listOf(Color.Red, Color.Transparent, Color.Blue),
            "arithmetic" to listOf(Color.Red, Color.Transparent, Color.Transparent),
        )
        for ((operator, expected) in cases) {
            val coefficients = if (operator == "arithmetic") "k2='1' k3='-1'" else ""
            val actual = render("""
                <defs><filter id="composite" filterUnits="userSpaceOnUse" x="0" y="0" width="20" height="10"
                              color-interpolation-filters="sRGB">
                    <feFlood x="2" y="2" width="8" height="6" flood-color="red" result="a"/>
                    <feFlood x="6" y="2" width="8" height="6" flood-color="blue" result="b"/>
                    <feComposite in="a" in2="b" operator="$operator" $coefficients/>
                </filter></defs>
                <g filter="url(#composite)"/>
            """).bitmap.toPixelMap()
            for (y in 0 until 16) for (x in 0 until 40) {
                val color = if (y in 2 until 8 && x in 2 until 14) expected[(x - 2) / 4] else Color.Transparent
                assertEquals(color.toArgb(), actual[x, y].toArgb(), "$operator ($x,$y)")
            }
        }
    }

    @Test
    fun arithmeticCompositeWeightsPremultipliedInputs() = svgRasterTest {
        // Adapted from W3C SVG 1.1 filters-composite-04-f.svg.
        val pixels = render("""
            <defs><filter id="dissolve" filterUnits="userSpaceOnUse" x="0" y="0" width="20" height="10"
                          color-interpolation-filters="sRGB">
                <feFlood x="2" y="2" width="8" height="6" flood-color="red" result="a"/>
                <feFlood x="6" y="2" width="8" height="6" flood-color="blue" result="b"/>
                <feComposite in="a" in2="b" operator="arithmetic" k2=".75" k3=".25"/>
            </filter></defs>
            <g filter="url(#dissolve)"/>
        """).bitmap.toPixelMap()
        val red = pixels[4, 4]
        val mix = pixels[8, 4]
        val blue = pixels[12, 4]
        val tolerance = 1f / 255f
        assertEquals(.75f, red.alpha, tolerance)
        assertEquals(1f, red.red, tolerance)
        assertEquals(1f, mix.alpha, tolerance)
        assertEquals(.75f, mix.red, tolerance)
        assertEquals(.25f, mix.blue, tolerance)
        assertEquals(.25f, blue.alpha, tolerance)
        assertEquals(1f, blue.blue, tolerance)
        assertEquals(0, pixels[16, 4].toArgb())

        // Signed terms must cancel before the result is clamped.
        val signed = render("""
            <filter id="signed" color-interpolation-filters="sRGB">
                <feComposite operator="arithmetic" in="FillPaint" in2="FillPaint" k2="2" k3="-1.5"/>
            </filter>
            <rect x="2" y="2" width="8" height="6" fill="lime" filter="url(#signed)"/>
        """).bitmap.toPixelMap()[4, 4]
        assertEquals(.5f, signed.alpha, tolerance)
        assertEquals(1f, signed.green, tolerance)
        assertEquals(0f, signed.red, tolerance)
        assertEquals(0f, signed.blue, tolerance)

        val lighter = render("""
            <filter id="plus" color-interpolation-filters="sRGB">
                <feFlood flood-color="red" flood-opacity=".25" result="red"/>
                <feFlood flood-color="blue" flood-opacity=".25" result="blue"/>
                <feComposite operator="lighter" in="red" in2="blue"/>
            </filter>
            <rect x="2" y="2" width="8" height="6" filter="url(#plus)"/>
        """).bitmap.toPixelMap()[4, 4]
        assertEquals(.5f, lighter.alpha, tolerance)
        assertEquals(.5f, lighter.red, tolerance)
        assertEquals(0f, lighter.green, tolerance)
        assertEquals(.5f, lighter.blue, tolerance)
    }

    @Test
    fun filterResultNamesResolveToTheNearestPrecedingPrimitive() = svgRasterTest {
        fun renderGraph(offsetRegion: String, offset: Int = 6) = render("""
            <filter id="graph" filterUnits="userSpaceOnUse" x="0" y="0" width="20" height="12"
                    color-interpolation-filters="sRGB">
                <feFlood x="2" y="2" width="4" height="4" flood-color="red" result="paint"/>
                <feOffset in="paint" dx="0" result="first"/>
                <feFlood x="2" y="2" width="4" height="4" flood-color="blue" result="paint"/>
                <feOffset in="paint" dx="$offset" $offsetRegion/>
                <feMerge><feMergeNode in="first"/><feMergeNode/></feMerge>
            </filter>
            <g filter="url(#graph)"/>
        """).bitmap.toPixelMap()
        val pixels = renderGraph("x='0' y='0' width='20' height='12'")
        val defaultRegion = renderGraph("")
        val partial = renderGraph("", offset = 2)
        for (y in 0 until 16) for (x in 0 until 40) {
            val expected = when {
                y in 2 until 6 && x in 2 until 6 -> Color.Red
                y in 2 until 6 && x in 8 until 12 -> Color.Blue
                else -> Color.Transparent
            }
            assertEquals(expected.toArgb(), pixels[x, y].toArgb(), "($x,$y)")
            val clipped = if (expected == Color.Blue) Color.Transparent else expected
            assertEquals(clipped.toArgb(), defaultRegion[x, y].toArgb(), "default region ($x,$y)")
            val partialColor = if (x in 4 until 6 && y in 2 until 6) Color.Blue else clipped
            assertEquals(partialColor.toArgb(), partial[x, y].toArgb(), "partial overlap ($x,$y)")
        }
    }

    @Test
    fun builtInFilterInputsCanOffsetBeyondTheSourceBounds() = svgRasterTest {
        for ((input, color) in listOf("SourceGraphic" to Color.Red, "SourceAlpha" to Color.Black)) {
            for ((dx, dy) in listOf(6 to 2, -3 to -3)) {
                val pixels = render("""
                    <filter id="offset" filterUnits="userSpaceOnUse" x="0" y="0" width="20" height="12">
                        <feOffset in="$input" dx="$dx" dy="$dy"/>
                    </filter>
                    <rect x="2" y="2" width="4" height="4" fill="red" filter="url(#offset)"/>
                """).bitmap.toPixelMap()
                for (y in 0 until 16) for (x in 0 until 40) {
                    val expected = if (x - dx in 2 until 6 && y - dy in 2 until 6) color else Color.Transparent
                    assertEquals(expected.toArgb(), pixels[x, y].toArgb(), "$input offset ($dx,$dy) at ($x,$y)")
                }
            }
        }
    }

    @Test
    fun zeroGaussianBlurPreservesReferencedFillAndStroke() = svgRasterTest {
        // Adapted from W3C SVG 1.1 filters-gauss-03-f.svg.
        fun pixels(left: String) = render("""
            <defs>
                <rect id="tile" width="10" height="10"/>
                <filter id="identity" x="$left" y="-17%" width="153%" height="157%">
                    <feGaussianBlur stdDeviation="0"/>
                </filter>
            </defs>
            <g transform="translate(19 3)">
                <use href="#tile" fill="red"/>
                <use href="#tile" fill="lime" stroke="lime" stroke-width="2" filter="url(#identity)"/>
            </g>
        """).bitmap.toPixelMap()
        for ((left, clipX) in listOf("-13%" to 18, "30%" to 22)) {
            val actual = pixels(left)
            for (y in 0 until 16) for (x in 0 until 40) {
                val expected = when {
                    x in clipX..29 && y in 2..13 -> 0xff00ff00.toInt()
                    x in 19..28 && y in 3..12 -> 0xffff0000.toInt()
                    else -> 0
                }
                assertEquals(expected, actual[x, y].toArgb(), "$left at ($x,$y)")
            }
        }
    }

    @Test
    fun filterOffsetScalesWithObjectBoundsAndClipsToTheInputSubregion() = svgRasterTest {
        // Geometry adapted from W3C SVG 1.1 filters-offset-02-b.svg.
        for ((dx, dy, flood) in listOf(Triple(2, 3, true), Triple(2, 3, false), Triple(-2, 0, false))) {
            val input = if (flood) """<feFlood width="100%" height="100%" flood-color="lime"/>""" else ""
            val actual = render("""
                <filter id="offset" x="-100%" y="0" width="300%" height="200%" primitiveUnits="objectBoundingBox">
                    $input<feOffset dx="${dx / 10f}" dy="${dy / 10f}"/>
                </filter>
                <rect x="12" y="2" width="10" height="10" fill="lime" filter="url(#offset)"/>
            """).bitmap.toPixelMap()
            for (y in 0 until 16) for (x in 0 until 40) {
                val shifted = x - dx in 12 until 22 && y - dy in 2 until 12
                val insideInputRegion = !flood || x in 2 until 12 && y in 2 until 12
                val shiftedFlood = x - dx in 2 until 12 && y - dy in 2 until 12
                val visible = if (flood) shiftedFlood && insideInputRegion else shifted
                assertEquals(if (visible) 0xff00ff00.toInt() else 0, actual[x, y].toArgb(), "($dx,$dy), flood=$flood at ($x,$y)")
            }
        }
    }

    @Test
    fun negativeRadialGradientFocalRadiusMatchesTheDefault() = svgRasterTest {
        // Adapted from WPT svg/pservers/radialgradient-basic-003.svg.
        fun pixels(focalRadius: String) = render("""
            <defs><radialGradient id="ink" gradientUnits="userSpaceOnUse" cx="8" cy="8" r="8" $focalRadius>
                <stop offset="0" stop-color="red"/><stop offset="1" stop-color="blue"/>
            </radialGradient></defs>
            <rect width="16" height="16" fill="url(#ink)"/>
        """).bitmap.toPixelMap()
        val expected = pixels("")
        val actual = pixels("fr='-4'")
        assertTrue(expected[8, 8].red > .8f)
        assertTrue(expected[0, 0].blue > .8f)
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun radialGradientFocalCircleMatchesRemappedStops() = svgRasterTest {
        // Adapted from WPT svg/pservers/radialgradient-basic-002.svg.
        for (geometry in listOf("gradientUnits='userSpaceOnUse' cx='8' cy='8' r='8'" to "4", "r='.5'" to ".25")) {
            val (attributes, radius) = geometry
            fun pixels(focal: String, first: String, middle: String) = render("""
                <defs><radialGradient id="ink" $attributes $focal>
                    <stop offset="$first" stop-color="blue"/><stop offset="$middle" stop-color="cyan"/>
                    <stop offset="1" stop-color="yellow"/>
                </radialGradient></defs>
                <rect width="16" height="16" fill="url(#ink)"/>
            """).bitmap.toPixelMap()
            val actual = pixels("fr='$radius'", "0", ".5")
            val expected = pixels("", ".5", ".75")
            assertEquals(Color.Blue.toArgb(), actual[8, 8].toArgb())
            for (y in 0 until 16) for (x in 0 until 16) {
                val reference = expected[x, y]
                val pixel = actual[x, y]
                assertEquals(reference.red, pixel.red, .01f)
                assertEquals(reference.green, pixel.green, .01f)
                assertEquals(reference.blue, pixel.blue, .01f)
                assertEquals(reference.alpha, pixel.alpha, .01f)
            }
        }
    }

    @Test
    fun coincidentRadialGradientCirclesLeaveTheBackgroundUntouched() = svgRasterTest {
        for (spread in listOf("pad", "repeat", "reflect")) {
            val pixels = render("""
                <radialGradient id="ink" gradientUnits="userSpaceOnUse" cx="8" cy="8" r="4" fr="4" spreadMethod="$spread">
                    <stop stop-color="red"/><stop offset="1" stop-color="blue"/>
                </radialGradient>
                <rect width="16" height="16" fill="lime"/>
                <rect width="16" height="16" fill="url(#ink) orange"/>
            """).bitmap.toPixelMap()
            assertEquals(Color.Green, pixels[8, 8], spread)
            assertEquals(Color.Green, pixels[1, 1], spread)
        }
    }

    @Test
    fun exteriorRadialGradientFocusLeavesTheAreaOutsideTheConeUnpainted() = svgRasterTest {
        // SVG 2 §14.2.3.2: the end circle is inside the cone; points beyond the apex are outside it.
        for (focalRadius in listOf(0, 1)) {
            val pixels = render("""
                <radialGradient id="ink" gradientUnits="userSpaceOnUse" cx="10" cy="8" r="6" fx="24" fr="$focalRadius">
                    <stop stop-color="red" stop-opacity=".5"/><stop offset="1" stop-color="blue"/>
                </radialGradient>
                <rect width="36" height="16" fill="url(#ink) lime"/>
            """).bitmap.toPixelMap()
            assertTrue(pixels[10, 8].alpha > .5f, "fr=$focalRadius")
            assertEquals(Color.Transparent, pixels[32, 8], "fr=$focalRadius")
        }
    }

    @Test
    fun tangentRadialRepeatAveragesTheRampOnlyBeyondTheTangent() = svgRasterTest {
        // SVG 2 §14.2.3.2: integrate the stop ramp, including the flat tails and the jump at 50%.
        fun pixels(interpolation: String, spread: String = "repeat", transform: String = "") = render("""
            <radialGradient id="ink" gradientUnits="userSpaceOnUse" cx="10" cy="8" r="6" fx="16"
                color-interpolation="$interpolation" spreadMethod="$spread" gradientTransform="$transform">
                <stop offset=".25" stop-color="red"/><stop offset=".5" stop-color="lime"/>
                <stop offset=".5" stop-color="blue"/><stop offset=".75" stop-color="white"/>
            </radialGradient>
            <rect width="40" height="16" fill="url(#ink)"/>
        """).bitmap.toPixelMap()
        val srgb = pixels("sRGB")
        assertEquals(0xffbf8080.toInt(), srgb[24, 4].toArgb())
        assertEquals(srgb[24, 4], srgb[32, 12])
        val inside = srgb[9, 8]
        assertTrue(inside.red in 0.17f..0.19f && inside.green in 0.17f..0.19f && inside.blue == 1f, "$inside")
        assertEquals(0xffe1bcbc.toInt(), pixels("linearRGB")[24, 4].toArgb())
        val reflectedGeometry = pixels("sRGB", transform = "translate(32) scale(-1 1)")
        assertEquals(srgb[24, 4], reflectedGeometry[7, 4])
        assertEquals(inside, reflectedGeometry[22, 8])
        assertEquals(Color.White, pixels("sRGB", spread = "pad")[24, 4])
    }

    @Test
    fun tangentRadialRepeatIntegratesOpacityIndependentlyOfColor() = svgRasterTest {
        val pixels = render("""
            <radialGradient id="ink" gradientUnits="userSpaceOnUse" cx="10" cy="8" r="6" fx="16" spreadMethod="repeat">
                <stop stop-color="red" stop-opacity=".25"/><stop offset="1" stop-color="blue" stop-opacity=".75"/>
            </radialGradient>
            <rect width="40" height="16" fill="url(#ink)"/>
        """).bitmap.toPixelMap()
        val outside = pixels[24, 8]
        // ARGB_8888 stores premultiplied pixels; reconstructing a channel can round it back by one byte.
        assertEquals(.5f, outside.alpha, 1f / 255f)
        assertEquals(.5f, outside.red, 2f / 255f)
        assertEquals(0f, outside.green)
        assertEquals(.5f, outside.blue, 2f / 255f)
    }

    @Test
    fun filterPaintGradientsUseTheOriginalGeometryBounds() = svgRasterTest {
        val stops = """<stop offset="0" stop-color="red"/><stop offset="1" stop-color="blue"/>"""
        val reference = render("""
            <linearGradient id="ink" gradientUnits="userSpaceOnUse" x1="4" x2="8" y1="0" y2="0">$stops</linearGradient>
            <rect width="12" height="16" fill="url(#ink)"/>
        """).bitmap.toPixelMap()
        for ((input, property) in listOf("FillPaint" to "fill", "StrokePaint" to "stroke")) {
            val actual = render("""
                <linearGradient id="ink">$stops</linearGradient>
                <filter id="paint" filterUnits="userSpaceOnUse" x="0" y="0" width="12" height="16">
                    <feOffset in="$input" color-interpolation-filters="sRGB"/>
                </filter>
                <rect x="4" y="5" width="4" height="4" $property="url(#ink)" filter="url(#paint)"/>
            """).bitmap.toPixelMap()
            for (x in 0 until 40) for (y in 0 until 16) assertEquals(reference[x, y], actual[x, y], "$input at ($x, $y)")
        }
    }

    @Test
    fun textLengthSpansAbsoluteYChunksAndLeavesAbsoluteXFixed() = svgRasterTest {
        fun pixels(coordinates: String, length: String) = render("""
            <text $coordinates font-size="6" $length>AA</text>
        """).bitmap.toPixelMap()
        val contiguous = pixels("x='2' y='12'", "textLength='26'")
        val repeatedY = pixels("x='2' y='12 12'", "textLength='26'")
        val repeatedYWithDx = pixels("x='2' y='12 12' dx='0 3'", "textLength='26'")
        val explicitX = pixels("x='2 12' y='12 12'", "textLength='26'")
        val naturalX = pixels("x='2 12' y='12 12'", "")
        val rtl = pixels("x='38' y='12 12' direction='rtl'", "textLength='26'")
        assertTrue((12..19).any { x -> (6..12).any { y -> rtl[x, y].toArgb() != 0 } })
        assertTrue((20..28).any { x -> (6..12).any { y -> repeatedY[x, y].toArgb() != 0 } })
        for (x in 0 until 40) for (y in 0 until 16) {
            assertEquals(contiguous[x, y], repeatedY[x, y])
            assertEquals(repeatedY[x, y], repeatedYWithDx[x, y])
            assertEquals(naturalX[x, y], explicitX[x, y])
        }
    }

    @Test
    fun fontSizeAdjustChangesGlyphMetricsWithoutChangingEmPositions() = svgRasterTest {
        fun pixels(style: String) = render("""
            <g style="$style">
                <text x="2" y="13" dx="1em" font-size="8" font-family="sans-serif">H</text>
            </g>
        """).bitmap.toPixelMap()
        val adjusted = pixels("font-size-adjust: cap-height 1; font-size-adjust: cap-height -1")
        val unadjusted = pixels("font-size-adjust: none")
        val hidden = pixels("font-size-adjust: 0")
        assertTrue((10 until 20).any { x -> adjusted[x, 5].alpha > .3f })
        assertTrue((10 until 20).all { x -> unadjusted[x, 5].alpha == 0f })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(0f, hidden[x, y].alpha)
            if (x < 10) assertEquals(0f, adjusted[x, y].alpha)
        }
    }

    @Test
    fun percentageBaselineShiftUsesExplicitTextLineHeight() = svgRasterTest {
        for ((position, shift) in listOf(12 to 50, 3 to -25)) {
            val actual = render("""
                <text x="2" y="$position" font-size="6" style="line-height: 12px"><tspan style="baseline-shift: $shift%; baseline-shift: invalid">H</tspan></text>
            """).bitmap.toPixelMap()
            val expected = render("""
                <text x="2" y="6" font-size="6">H</text>
            """).bitmap.toPixelMap()
            assertTrue((2..8).any { x -> (0..6).any { y -> expected[x, y].alpha > 0f } })
            for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "$shift% at ($x,$y)")
        }
    }

    @Test
    fun verticalAlignShorthandUsesLocalLineHeightAndCascadesWithLonghands() = svgRasterTest {
        fun pixels(body: String) = render(body).bitmap.toPixelMap()
        val actual = pixels("""
            <style>#aligned { vertical-align: 25% central !important; vertical-align: middle central !important }</style>
            <text id="aligned" x="2" y="8" font-size="6" style="line-height: 8px; baseline-shift: -8px">H</text>
            <text x="12" y="12" font-size="6" style="line-height: 20px">
                <tspan vertical-align=" 50% " style="line-height: 8px">H</tspan>
            </text>
            <text x="22" y="12" font-size="6">
                <tspan style="vertical-align: 2px"><tspan style="vertical-align: inherit">H</tspan></tspan>
            </text>
            <text x="32" y="8" font-size="6" style="baseline-shift: -10px; vertical-align: baseline">H</text>
        """)
        val expected = pixels("""
            <text x="2" y="6" font-size="6" dominant-baseline="central">H</text>
            <text x="12 22 32" y="8" font-size="6">HHH</text>
        """)
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "($x,$y)")
    }

    @Test
    fun inlineBidiOverrideDoesNotReverseTheRestOfTheTextChunk() = svgRasterTest {
        val actual = render("""
            <text x="2" y="12" font-family="monospace" font-size="8">A<tspan fill="red" direction="rtl"
                  style="unicode-bidi: bidi-override">B<tspan fill="blue">C</tspan></tspan>D</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="2" y="12" font-family="monospace" font-size="8">A<tspan fill="blue">C</tspan><tspan fill="red">B</tspan>D</text>
        """).bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "($x,$y)")
    }

    @Test
    fun inlineBidiModesMatchExplicitUnicodeBoundaries() = svgRasterTest {
        val modes = mapOf(
            "embed" to ("&#x202B;" to "&#x202C;"),
            "isolate" to ("&#x2067;" to "&#x2069;"),
            "isolate-override" to ("&#x2068;&#x202E;" to "&#x202C;&#x2069;"),
            "plaintext" to ("&#x2068;" to "&#x2069;"),
        )
        fun pixels(body: String) = render("""
            <text x="2" y="12" font-family="monospace" font-size="7">A $body ! D</text>
        """).bitmap.toPixelMap()
        for ((mode, boundaries) in modes) {
            val (start, end) = boundaries
            val actual = pixels("<tspan fill='red' direction='rtl' unicode-bidi='$mode'>ב B!</tspan>")
            val expected = pixels("<tspan fill='red'>${start}ב B!$end</tspan>")
            for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "$mode at ($x,$y)")
        }
    }

    @Test
    fun inlineBidiIsolatesKeepTheirOrderWhenAdjacent() = svgRasterTest {
        val actual = render("""
            <text x="20" y="12" text-anchor="middle" font-size="8"><tspan fill="red" direction="rtl" unicode-bidi="isolate">אב</tspan><tspan
                  fill="blue" direction="rtl" unicode-bidi="isolate">גד</tspan></text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="20" y="12" text-anchor="middle" font-size="8"><tspan fill="red">&#x2067;אב&#x2069;</tspan><tspan
                  fill="blue">&#x2067;גד&#x2069;</tspan></text>
        """).bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "($x,$y)")
    }

    @Test
    fun mixedDirectionOpacityStaysWithReorderedGlyphs() = svgRasterTest {
        // Adapted from WPT svg/text/tspan-opacity-mixed-direction.svg.
        val actual = render("""
            <text x="2" y="12" font-size="10"><tspan opacity=".5">a&#x5d1;</tspan>&#x5d2;b</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="2" y="12" font-size="10" style="unicode-bidi: BIDI-OVERRIDE; unicode-bidi: invalid"><tspan opacity=".5">a</tspan>&#x5d2;<tspan opacity=".5">&#x5d1;</tspan>b</text>
        """).bitmap.toPixelMap()
        assertTrue((0 until 40).any { x -> (0 until 16).any { y -> expected[x, y].alpha > .5f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y].alpha, actual[x, y].alpha, 8f / 255f, "at ($x,$y)")
        }
    }

    @Test
    fun automaticMixedVerticalBaselineCentersRotatedLatinGlyph() = svgRasterTest {
        val actual = render("""
            <text x="20" y="1" font-size="6" writing-mode="vertical-rl">ＡB</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="20" y="1" font-size="6" writing-mode="vertical-rl" text-orientation="upright">Ａ</text>
            <text font-size="6" transform="translate(20 7) rotate(90)" dominant-baseline="central">B</text>
        """).bitmap.toPixelMap()
        assertTrue((15..25).any { x -> (7..15).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "at ($x,$y)")
        }
    }

    @Test
    fun filteredSiblingSelectorsCountMatchesAndUseFilterSpecificity() = svgRasterTest {
        val pixels = render("""
            <style>
                rect:nth-child(2 of .mark, #absent) { fill: lime }
                rect:nth-last-child(1 of .mark, #absent) { fill: blue }
                rect.mark.mark { fill: red }
                rect:nth-child(1 of .mark, :unsupported) { fill: yellow }
            </style>
            <rect class="mark" width="6" height="6"/>
            <circle cx="10" cy="3" r="3"/>
            <rect class="mark" x="16" width="6" height="6"/>
            <rect class="mark" x="24" width="6" height="6"/>
            <rect x="32" width="6" height="6"/>
        """).bitmap.toPixelMap()
        for ((x, color) in listOf(2 to Color.Red, 10 to Color.Black, 18 to Color.Green, 26 to Color.Blue, 34 to Color.Black)) {
            assertEquals(color.toArgb(), pixels[x, 3].toArgb(), "at x=$x")
        }
    }

    @Test
    fun rootMatchesAllThreeChildPositionSelectors() = svgRasterTest {
        val pixels = render("""
            <style>
                svg:first-child > .first { fill: red }
                svg:last-child > .last { fill: lime }
                svg:only-child > .only { fill: blue }
            </style>
            <rect class="first" width="6" height="6"/>
            <rect class="last" x="8" width="6" height="6"/>
            <rect class="only" x="16" width="6" height="6"/>
        """).bitmap.toPixelMap()
        assertEquals(Color.Red.toArgb(), pixels[2, 2].toArgb())
        assertEquals(Color.Green.toArgb(), pixels[10, 2].toArgb())
        assertEquals(Color.Blue.toArgb(), pixels[18, 2].toArgb())
    }

    @Test
    fun typedSiblingSelectorsCountOnlyMatchingElementTypes() = svgRasterTest {
        val pixels = render("""
            <style>
                rect:first-of-type { fill: red }
                rect:nth-of-type(2) { fill: lime }
                rect:nth-last-of-type(1) { fill: blue }
                circle:only-of-type { fill: yellow }
                path:last-of-type:nth-last-child(1) { fill: magenta }
            </style>
            <circle cx="10" cy="3" r="3"/>
            <rect width="6" height="6"/>
            <rect x="16" width="6" height="6"/>
            <rect x="24" width="6" height="6"/>
            <path d="M32 0h6v6h-6z"/>
        """).bitmap.toPixelMap()
        for ((x, color) in listOf(2 to Color.Red, 10 to Color.Yellow, 18 to Color.Green, 26 to Color.Blue, 34 to Color.Magenta)) {
            assertEquals(color.toArgb(), pixels[x, 3].toArgb(), "at x=$x")
        }
    }

    @Test
    fun selectorAlternativesUseHighestOrZeroSpecificity() = svgRasterTest {
        val pixels = render("""
            <style>
                rect:is(#absent, :unsupported, g > .match) { fill: lime }
                .match, .override { fill: red }
                rect:where(#first, #second, :unsupported) { fill: blue }
            </style>
            <g><rect class="match" width="6" height="6"/></g>
            <rect id="first" class="override" x="8" width="6" height="6"/>
            <rect id="second" x="16" width="6" height="6"/>
            <rect x="24" width="6" height="6"/>
        """).bitmap.toPixelMap()
        for ((x, color) in listOf(2 to Color.Green, 10 to Color.Red, 18 to Color.Blue, 26 to Color.Black)) {
            assertEquals(color.toArgb(), pixels[x, 2].toArgb(), "at x=$x")
        }
    }

    @Test
    fun languageSelectorColorsOnlyTheTaggedTextSpan() = svgRasterTest {
        // Static final state of WPT svg/text/lang-attribute-dynamic.svg.
        fun pixels(stylesheet: String, fill: String) = render("""
            $stylesheet
            <text font-size="4">
                <tspan x="2" y="5" lang="ja" $fill>Quick</tspan>
                <tspan x="2" y="10">Brown</tspan>
                <tspan x="2" y="15">Fox</tspan>
            </text>
        """).bitmap.toPixelMap()
        val actual = pixels("<style>tspan:lang(ja) { fill: lime }</style>", "")
        val expected = pixels("", "fill='lime'")
        assertTrue((2..20).any { x -> (1..5).any { y -> expected[x, y].green > .5f && expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "at ($x,$y)")
    }

    @Test
    fun languageSelectorsMatchInheritedRangesAndRespectLanguageReset() = svgRasterTest {
        val pixels = render("""
            <style>
                rect:lang(zh) { fill: red }
                rect:lang('zh?', ja, 'ZH-*-tw') { fill: lime }
                rect:lang('') { fill: blue }
                .wild:lang('*') { fill: lime }
                .wild:lang('Ko') { fill: red }
            </style>
            <g lang="zh-Hant-TW">
                <rect width="6" height="6"/>
                <rect x="8" width="6" height="6" lang="zh-CN"/>
                <rect x="16" width="6" height="6" xml:lang=""/>
                <rect x="24" width="6" height="6" lang="zh-CN" xml:lang="ja-JP"/>
            </g>
            <rect x="32" width="6" height="6"/>
            <rect class="wild" y="8" width="6" height="6" lang="und"/>
            <rect class="wild" x="8" y="8" width="6" height="6" lang="Ko"/>
            <rect class="wild" x="16" y="8" width="6" height="6" lang="ko"/>
            <rect class="wild" x="24" y="8" width="6" height="6"/>
        """).bitmap.toPixelMap()
        for ((x, color) in listOf(2 to Color.Green, 10 to Color.Red, 18 to Color.Blue, 26 to Color.Green, 34 to Color.Blue)) {
            assertEquals(color.toArgb(), pixels[x, 2].toArgb(), "at x=$x")
        }
        for ((x, color) in listOf(2 to Color.Green, 10 to Color.Black, 18 to Color.Green, 26 to Color.Blue)) {
            assertEquals(color.toArgb(), pixels[x, 10].toArgb(), "at x=$x")
        }
    }

    @Test
    fun scaledCentralBaselineKeepsTheUnderlineAtTheSamePosition() = svgRasterTest {
        // Adapted from WPT svg/text/dominant-baseline-central-large-font-size.svg.
        val actual = render("""
            <svg viewBox="0 0 400 160" width="40" height="16">
                <text x="20" y="75" font-size="80" font-family="monospace" text-rendering="geometricPrecision"
                      dominant-baseline="central" text-decoration="underline">H</text>
            </svg>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="2" y="7.5" font-size="8" font-family="monospace" text-rendering="geometricPrecision"
                  dominant-baseline="central" text-decoration="underline">H</text>
        """).bitmap.toPixelMap()
        assertTrue((2..7).any { x -> (10..14).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "at ($x,$y)")
        }
    }

    @Test
    fun explicitSpanAlignmentMatchesTheCorrespondingParentBaseline() = svgRasterTest {
        val actual = render("""
            <text x="4" y="8" font-size="8"><tspan alignment-baseline="central">H</tspan></text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="4" y="8" font-size="8">H</text>
        """).bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "at ($x, $y)")
    }

    @Test
    fun invalidAlignmentBaselineKeepsThePreviousDeclaration() = svgRasterTest {
        val actual = render("""
            <text x="4" y="8" font-size="8" style="alignment-baseline: central; alignment-baseline: invalid">H</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="4" y="8" font-size="8" dominant-baseline="central">H</text>
        """).bitmap.toPixelMap()
        assertTrue((4..12).any { x -> (8..15).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun verticalSidewaysTextHonorsAutomaticAndExplicitDominantBaselines() = svgRasterTest {
        for ((baseline, referenceBaseline) in listOf("alphabetic" to "alphabetic", "auto" to "central", "central" to "central")) {
            val actual = render("""
                <text x="25" y="3" font-size="10" writing-mode="vertical-rl" text-orientation="sideways"
                      style="dominant-baseline: $baseline; dominant-baseline: invalid">HI</text>
            """).bitmap.toPixelMap()
            val expected = render("""
                <text x="0" y="0" font-size="10" transform="translate(25 3) rotate(90)"
                      dominant-baseline="$referenceBaseline">HI</text>
            """).bitmap.toPixelMap()
            assertTrue((20..33).any { x -> (3..14).any { y -> expected[x, y].alpha > 0f } }, baseline)
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "$baseline at ($x,$y)")
            }
        }
    }

    @Test
    fun sidewaysVerticalTextKeepsMixedSizesOnTheAlphabeticBaseline() = svgRasterTest {
        for (mode in listOf("vertical-rl", "vertical-lr", "tb-rl")) {
            val setup = "writing-mode='$mode' text-orientation='sideways'"
            val length = "textLength='6' lengthAdjust='spacingAndGlyphs'"
            val text = """H<tspan font-size="12" $length>B</tspan>"""
            val actual = render("""<text x="26" y="2" font-size="6" $setup>$text</text>""").bitmap.toPixelMap()
            val reference = render("""
                <text x="26" y="2" font-size="6" $setup dominant-baseline="alphabetic" alignment-baseline="central">$text</text>
            """).bitmap.toPixelMap()
            val positioned = render("""
                <text x="26" y="2" font-size="6" $setup>H<tspan x="12" y="8" font-size="12" $length>B</tspan></text>
            """).bitmap.toPixelMap()
            val positionedReference = render("""
                <text x="26" y="2" font-size="6" $setup>H</text>
                <text x="12" y="8" font-size="12" $setup $length>B</text>
            """).bitmap.toPixelMap()
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(reference[x, y], actual[x, y], "$mode, shared baseline at ($x,$y)")
                assertEquals(positionedReference[x, y], positioned[x, y], "$mode, new origin at ($x,$y)")
            }
        }
    }

    @Test
    fun verticalBaselineShiftMovesUprightGlyphsAcrossTheColumn() = svgRasterTest {
        // Adapted from W3C SVG 1.1 text-align-03-f.svg.
        for ((shift, x) in listOf("7" to 27, "-70%" to 13, "baseline" to 20)) {
            val actual = render("""
                <text x="20" y="8" font-size="8" text-anchor="middle" writing-mode="tb"
                      glyph-orientation-vertical="0" style="line-height:10px"><tspan baseline-shift="$shift">H</tspan></text>
            """).bitmap.toPixelMap()
            val expected = render("""
                <text x="$x" y="8" font-size="8" text-anchor="middle" writing-mode="vertical-rl"
                      text-orientation="upright">H</text>
            """).bitmap.toPixelMap()
            assertTrue((x - 4..x + 4).any { px -> (0 until 16).any { y -> expected[px, y].alpha > .5f } }, shift)
            for (y in 0 until 16) for (px in 0 until 40) {
                assertEquals(expected[px, y].alpha, actual[px, y].alpha, .025f, "$shift ($px,$y)")
            }
        }
    }

    @Test
    fun verticalPreLineResetsEveryColumnToTheTextAnchor() = svgRasterTest {
        // Adapted from WPT svg/text/text-multiline-002.svg.
        val modes = listOf("tb-rl", "vertical-rl", "vertical-lr", "sideways-rl", "sideways-lr")
        for (mode in modes) for (anchor in listOf("start", "middle", "end")) {
            val angle = if (mode == "sideways-lr") -90 else 90
            val secondBaseline = if (mode == "vertical-lr") -7.5f else 7.5f
            val baseline = if (mode.startsWith("sideways")) "alphabetic" else "central"
            val actual = render("""
                <g font-size="8" style="line-height: 1.25; writing-mode: $mode">
                    <text x="25" y="8" font-size="6"
                          style="white-space: pre-line; text-anchor: $anchor; text-anchor: invalid">H&#10;HH</text>
                </g>
            """).bitmap.toPixelMap()
            // Adapted from WPT svg/text/text-inline-size-002.svg.
            val wrapped = render("""
                <g font-size="8" style="line-height: 1.25; writing-mode: $mode">
                    <text x="25" y="8" font-size="6" style="inline-size: 10px; text-anchor: $anchor">H HH</text>
                </g>
            """).bitmap.toPixelMap()
            val expected = render("""
                <g transform="translate(25 8) rotate($angle)" font-size="6" text-anchor="$anchor" dominant-baseline="$baseline">
                    <text x="0" y="0">H</text><text x="0" y="$secondBaseline">HH</text>
                </g>
            """).bitmap.toPixelMap()
            val secondColumn = if (mode in listOf("vertical-lr", "sideways-lr")) 29..39 else 13..23
            assertTrue(secondColumn.any { x -> (0 until 16).any { y -> expected[x, y].alpha > 0f } }, "$mode $anchor")
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "$mode $anchor at ($x,$y)")
                assertEquals(expected[x, y].alpha, wrapped[x, y].alpha, .025f, "wrapped $mode $anchor at ($x,$y)")
            }
        }
    }

    @Test
    fun repeatedBaselineKeepsTextLengthAdjustmentAcrossGlyphs() = svgRasterTest {
        // Adapted from WPT svg/text/textLength-list-y-spacing{,AndGlyphs}.svg.
        fun pixels(y: String, adjustment: String) = render("""
            <text x="2" y="$y" font-size="6" $adjustment>HHHHHH</text>
        """).bitmap.toPixelMap()
        for (mode in listOf("spacing", "spacingAndGlyphs")) {
            val adjustment = "textLength='36' lengthAdjust='$mode'"
            val expected = pixels("12", adjustment)
            val actual = pixels("12 12 12 12 12 12", adjustment)
            val natural = pixels("12", "")
            assertTrue((31..37).any { x -> (6..12).any { y -> expected[x, y].alpha > 0f && natural[x, y].alpha == 0f } }, mode)
            for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], mode)
        }
    }

    @Test
    fun carriageReturnLineFeedPreservesOneSpaceOnTextPath() = svgRasterTest {
        fun pixels(separator: String) = render("""
            <text font-size="8" style="white-space: pre"><textPath path="M2 12H40">H${separator}H</textPath></text>
        """).bitmap.toPixelMap()
        val actual = pixels("&#13;&#10;")
        val expected = pixels("&#10;")
        val twoSpaces = pixels("  ")
        assertTrue((0 until 16).any { y -> (0 until 40).any { x -> expected[x, y] != twoSpaces[x, y] } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun verticalBaselineListPreservesTextLengthAdjustment() = svgRasterTest {
        for (mode in listOf("spacing", "spacingAndGlyphs")) {
            val actual = render("""
                <text x="20 20 20" y="1" font-size="4" writing-mode="vertical-rl" text-orientation="sideways"
                      textLength="13" lengthAdjust="$mode">HHH</text>
            """).bitmap.toPixelMap()
            val expected = render("""
                <text font-size="4" transform="translate(20 1) rotate(90)" dominant-baseline="central"
                      textLength="13" lengthAdjust="$mode">HHH</text>
            """).bitmap.toPixelMap()
            assertTrue((16..24).any { x -> (11..14).any { y -> expected[x, y].alpha > 0f } }, mode)
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "$mode at ($x,$y)")
            }
        }
    }

    @Test
    fun fontShorthandSetsWrappedTextMetricsAndResetsInheritedWeight() = svgRasterTest {
        val expected = render("""
            <text x="2" y="6" font-size="6" font-style="italic" font-family="monospace">H</text>
            <text x="2" y="14" font-size="6" font-style="italic" font-family="monospace">H</text>
        """).bitmap.toPixelMap()
        for (attributes in listOf(
            "font=\"italic 6px/8px monospace\"",
            "style=\"font: italic 6px / 8px monospace; font: 14px serif,\"",
            "style=\"font: italic 6px/8px monospace; font: inherit serif\"",
            "style=\"font: italic 6px/8px monospace; font: italic initial serif\"",
            "style=\"font: italic 6px/8px monospace; font-style: invalid\"",
            "font=\"italic 6px/8px 'Missing, Font', m\\6f nospace\"",
            "style=\"font: italic 6px/8px monospace; font-family: serif,\"",
            "style=\"font: italic 6px/8px serif; font-family: 'Missing, Font', m\\6f nospace\"",
        )) {
            val actual = render("""
                <g font-weight="bold"><text x="2" y="6" inline-size="5" $attributes>H H</text></g>
            """).bitmap.toPixelMap()
            assertTrue((2..8).any { x -> (9..14).any { y -> expected[x, y].alpha > 0f } }, attributes)
            for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "$attributes at ($x,$y)")
        }
        val inherited = render("""
            <g style="font: italic 6px/8px monospace">
                <text x="2" y="6" inline-size="5" style="font: bold 10px serif; font: inherit">H H</text>
            </g>
        """).bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], inherited[x, y], "inherit at ($x,$y)")
    }

    @Test
    fun explicitObliqueAngleShearsGlyphsAroundTheirBaseline() = svgRasterTest {
        for ((angle, value) in listOf(-45 to "-0.125turn", 0 to "0deg", 45 to "50grad")) {
            val actual = render("""
                <text x="16" y="12" font-size="10" font-family="monospace"
                      style="font-style: oblique $value; font-style: oblique 405deg">H</text>
            """).bitmap.toPixelMap()
            val shorthand = render("""
                <text x="16" y="12" style="font: oblique $value 10px/12px monospace">H</text>
            """).bitmap.toPixelMap()
            val expected = render("""
                <text font-size="10" font-family="monospace" transform="translate(16 12) skewX(${-angle})">H</text>
            """).bitmap.toPixelMap()
            assertTrue((7..30).any { x -> (3..12).any { y -> expected[x, y].alpha > 0f } })
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "$angle at ($x,$y)")
                assertEquals(actual[x, y], shorthand[x, y], "shorthand $angle at ($x,$y)")
            }
        }
    }

    @Test
    fun stretchedTextPathBendsOutlinesOnlyOnCurvedGeometry() = svgRasterTest {
        fun pixels(path: String, method: String) = render("""
            <text font-size="12"><textPath path="$path" startOffset="4" method="$method">H</textPath></text>
        """).bitmap.toPixelMap()
        val straight = pixels("M2 13H38", "align")
        val stretchedStraight = pixels("M2 13H38", "stretch")
        val curved = pixels("M2 13Q19 0 38 13", "align")
        val stretchedCurved = pixels("M2 13Q19 0 38 13", "stretch")
        var changes = 0
        var ink = 0
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(straight[x, y].alpha, stretchedStraight[x, y].alpha, .025f)
            if (curved[x, y] != stretchedCurved[x, y]) changes++
            if (stretchedCurved[x, y].alpha > 0f) ink++
        }
        assertTrue(changes > 0 && ink > 0)
    }

    @Test
    fun stretchedTextPathPreservesLegacyVerticalGlyphInversion() = svgRasterTest {
        fun pixels(method: String, angle: Int) = render("""
            <text font-size="10" writing-mode="tb-rl" glyph-orientation-vertical="${angle}deg">
                <textPath path="M2 8H38" startOffset="12" method="$method">F</textPath>
            </text>
        """).bitmap.toPixelMap()
        val aligned = pixels("align", 270)
        val stretched = pixels("stretch", 270)
        val ordinary = pixels("align", 90)
        assertTrue((0 until 16).any { y -> (0 until 40).any { x -> aligned[x, y].alpha > 0f } })
        assertTrue((0 until 16).any { y -> (0 until 40).any { x -> aligned[x, y] != ordinary[x, y] } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(aligned[x, y].alpha, stretched[x, y].alpha, .025f, "at ($x, $y)")
        }
    }

    @Test
    fun openTextPathIncludesBothEndpointMidpointsInEitherDirection() = svgRasterTest {
        fun hasInk(side: String, baseline: Int, offset: Float): Boolean {
            val pixels = render("""
                <text font-size="8"><textPath path="M10 ${baseline}H34" side="$side" startOffset="$offset"
                    textLength="6" lengthAdjust="spacingAndGlyphs">H</textPath></text>
            """).bitmap.toPixelMap()
            return (0 until pixels.height).any { y -> (0 until pixels.width).any { x -> pixels[x, y].alpha > 0f } }
        }
        for ((side, baseline) in listOf("left" to 12, "right" to 4)) {
            assertTrue(hasInk(side, baseline, -3f), "$side start")
            assertTrue(hasInk(side, baseline, 21f), "$side end")
            assertTrue(!hasInk(side, baseline, -3.125f), "$side before start")
            assertTrue(!hasInk(side, baseline, -3.0000002f), "$side just before start")
            assertTrue(!hasInk(side, baseline, 21.125f), "$side after end")
        }
    }

    @Test
    fun openTextPathRetainsOnlyGlyphsWhoseMidpointsAreOnThePath() = svgRasterTest {
        fun pixels(offset: String, text: String, length: Int) = render("""
            <text font-size="8" font-family="monospace"><textPath path="M10 12H34" startOffset="$offset" textLength="$length"
                  lengthAdjust="spacingAndGlyphs">$text</textPath></text>
        """).bitmap.toPixelMap()
        val actual = pixels("-25%", "HHH", 18)
        val expected = pixels("0", "HH", 12)
        val pastEnd = pixels("125%", "HH", 12)
        assertTrue((10..21).any { x -> (4..12).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y], actual[x, y], "at ($x, $y)")
            assertEquals(0f, pastEnd[x, y].alpha)
        }
    }

    @Test
    fun explicitObliqueAngleRotatesWithTheTextPathTangent() = svgRasterTest {
        val actual = render("""
            <text font-size="8" font-family="monospace" font-style="oblique 30deg">
                <textPath path="M18 3V16">H</textPath>
            </text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text font-size="8" font-family="monospace" transform="translate(18 3) rotate(90) skewX(-30)">H</text>
        """).bitmap.toPixelMap()
        assertTrue((18..26).any { x -> (3..12).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "at ($x,$y)")
        }
    }

    @Test
    fun fontShorthandPreservesFractionalNumericWeight() = svgRasterTest {
        fun pixels(attributes: String) = render("""
            <text x="2" y="12" $attributes>HH</text>
        """).bitmap.toPixelMap()
        val actual = pixels("style='font: 699.75 10px monospace'")
        val expected = pixels("font-size='10' font-family='monospace' font-weight='700'")
        val normal = pixels("font-size='10' font-family='monospace' font-weight='400'")
        assertTrue((2..20).any { x -> (4..12).any { y -> expected[x, y] != normal[x, y] } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun indentedPositionedSpansKeepEndAlignment() = svgRasterTest {
        val actual = render("""
            <text font-size="6" text-anchor="end">
                <tspan x="20" y="7">H</tspan>
                <tspan x="20" y="14">H</tspan>
            </text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text font-size="6" text-anchor="end"><tspan x="20" y="7">H</tspan><tspan x="20" y="14">H</tspan></text>
        """).bitmap.toPixelMap()
        assertTrue((15..19).any { x -> (2..7).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun spanBreakSpacesContributesToEndAlignedLineWidth() = svgRasterTest {
        val actual = render("""
            <text x="20" y="7" font-size="6" text-anchor="end" inline-size="5" style="line-height: 7px">H<tspan style="white-space: break-spaces"> </tspan>H</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="20" y="7" font-size="6" text-anchor="end">H<tspan style="white-space: break-spaces">&#32;</tspan></text>
            <text x="20" y="14" font-size="6" text-anchor="end">H</text>
        """).bitmap.toPixelMap()
        assertTrue((12..19).any { x -> (8..14).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "at ($x,$y)")
        }
    }

    @Test
    fun wrappedSpaceUsesTheInlineSpanWhitespaceMode() {
        for ((mode, expected) in listOf("collapse" to (1 to 1), "preserve" to (2 to 1), "break-spaces" to (2 to 2))) {
            val span = SvgStyle(mapOf("white-space-collapse" to mode), null)
            val lines = buildList {
                wrapSvgText(0, 3, 2f, { it == 1 }, { SvgTextBreakClass.Other }, { 1f },
                    styleAt = { if (it == 1) span else null },
                ) { first, after, alignmentEnd -> add(Triple(first, after, alignmentEnd)) }
            }
            assertEquals(listOf(Triple(0, expected.first, expected.second), Triple(2, 3, 3)), lines, mode)
        }
    }

    @Test
    fun textLengthScalesGlyphsAcrossAbsoluteXChunks() = svgRasterTest {
        // Adapted from WPT svg/text/textLength-list-x-spacingAndGlyphs.svg.
        val positions = (2..35 step 3).toList()
        val actual = render("""
            <text x="${positions.joinToString(" ")}" y="12" font-size="8" textLength="18" lengthAdjust="spacingAndGlyphs">HHHHHHHHHHHH</text>
        """).bitmap.toPixelMap()
        val expected = render(positions.joinToString("") { x ->
            """<text x="$x" y="12" font-size="8" textLength="1.5" lengthAdjust="spacingAndGlyphs">H</text>"""
        }).bitmap.toPixelMap()
        assertTrue((26..32).any { x -> (6..12).any { y -> actual[x, y].toArgb() != 0 } })
        for (x in 0 until 40) for (y in 0 until 16) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun uprightVerticalTextLengthScalesGlyphsAndKeepsAbsoluteY() = svgRasterTest {
        val actual = render("""
            <text x="20" y="1 8" font-size="4" writing-mode="vertical-rl" text-orientation="upright"
                  textLength="14" lengthAdjust="spacingAndGlyphs">AA</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <g font-size="4" writing-mode="vertical-rl" text-orientation="upright">
                <text x="20" y="1" textLength="7" lengthAdjust="spacingAndGlyphs">A</text>
                <text x="20" y="8" textLength="7" lengthAdjust="spacingAndGlyphs">A</text>
            </g>
        """).bitmap.toPixelMap()
        assertTrue((17..22).any { x -> (10..14).any { y -> actual[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun zeroTextLengthCollapsesStretchedSpanWithoutAdvancingFollowingText() = svgRasterTest {
        val actual = render("""
            <text x="4" y="12" font-size="8"><tspan fill="red" textLength="0"
                lengthAdjust="spacingAndGlyphs">AB</tspan>C</text>
        """).bitmap.toPixelMap()
        val expected = render("""<text x="4" y="12" font-size="8">C</text>""").bitmap.toPixelMap()
        assertTrue((4..12).any { x -> (4..12).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun zeroTextLengthWithSpacingPreservesGlyphsAndPlacesTheNextSpan() = svgRasterTest {
        val actual = render("""
            <text x="16" y="12" font-size="8"><tspan fill="red" textLength="0"
                lengthAdjust="spacing">AB</tspan><tspan fill="blue">C</tspan></text>
        """).bitmap.toPixelMap()
        val expected = render("""<text x="16" y="12" font-size="8" fill="blue">C</text>""").bitmap.toPixelMap()
        assertTrue((8 until 16).any { x -> (4..12).any { y -> actual[x, y].red > .9f && actual[x, y].alpha > .5f } })
        for (y in 0 until 16) for (x in 16 until 40) {
            assertEquals(expected[x, y].blue * expected[x, y].alpha, actual[x, y].blue * actual[x, y].alpha, 1f / 255f)
        }
    }

    @Test
    fun explicitCssNormalOverridesPreservedXmlSpaces() = svgRasterTest {
        fun pixels(css: String, content: String) = render("""
            <style>.normal { white-space: normal }</style>
            <g class="$css" xml:space="preserve"><text x="2" y="12" font-size="8">$content</text></g>
        """).bitmap.toPixelMap()
        val expected = pixels("normal", "A B")
        val actual = pixels("normal", "A   B")
        val preserved = pixels("", "A   B")
        val lineBreak = pixels("normal", "A&#10;B")
        var differs = false
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y], actual[x, y])
            assertEquals(expected[x, y], lineBreak[x, y])
            differs = differs || actual[x, y] != preserved[x, y]
        }
        assertTrue(differs)
    }

    @Test
    fun textLengthScalesDxWithoutScalingAbsoluteY() = svgRasterTest {
        fun pixels(position: String) = render("""
            <text x="2" y='$position' dx="0 4" font-size="6" textLength="24"
                  font-kerning="none" lengthAdjust="spacingAndGlyphs">AA</text>
        """).bitmap.toPixelMap()
        val natural = pixels("6 6")
        val absoluteY = pixels("6 10")
        assertTrue((18..25).any { x -> (7..10).any { y -> absoluteY[x, y].alpha > 0f } })
        for (x in 0 until 40) for (y in 0 until 12) {
            val comparisonY = if (x >= 16) y + 4 else y
            assertEquals(natural[x, y].alpha, absoluteY[x, comparisonY].alpha, 8f / 255f, "Pixel ($x, $y)")
        }
    }

    @Test
    fun verticalTextLengthScalesOnlyTheInlineRelativeOffset() = svgRasterTest {
        val actual = render("""
            <text x="25" y="1" dx="0 -3" dy="0 2" writing-mode="vertical-rl" text-orientation="sideways"
                  font-size="6" textLength="12" lengthAdjust="spacingAndGlyphs">HH</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text dx="0 2" dy="0 3" transform="translate(25 1) rotate(90)" dominant-baseline="central"
                  font-size="6" textLength="12" lengthAdjust="spacingAndGlyphs">HH</text>
        """).bitmap.toPixelMap()
        assertTrue((18..28).any { x -> (8..14).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "at ($x,$y)")
        }
    }

    @Test
    fun breakSpacesCarriesPreservedSpacesAcrossWrappedLines() = svgRasterTest {
        fun pixels(whitespace: String) = render("""
            <text x="2" y="4" font-size="6" inline-size="5"
                  style="white-space: $whitespace; line-height: 4px">A    B</text>
        """).bitmap.toPixelMap()
        val preserved = pixels("break-spaces")
        val collapsed = pixels("normal")
        assertTrue((2..10).any { x -> (9..12).any { y -> preserved[x, y].toArgb() != 0 } })
        for (x in 0 until 40) for (y in 9 until 16) assertEquals(0, collapsed[x, y].toArgb())
    }

    @Test
    fun oversizedLeadingBreakSpacesEachOccupyTheirOwnLine() {
        val content = "  A"
        val style = SvgStyle(mapOf("white-space-collapse" to "break-spaces"), null)
        val lines = buildList {
            wrapSvgText(0, content.length, 1f, { content[it] == ' ' },
                { svgTextBreakClass(content, it) }, { if (content[it] == ' ') 2f else 1f },
                styleAt = { style },
            ) { first, after, alignmentEnd ->
                assertEquals(after, alignmentEnd)
                add(content.substring(first, after))
            }
        }
        assertEquals(listOf(" ", " ", "A"), lines)
    }

    @Test
    fun preWrapBreaksAfterASequenceOfPreservedSpaces() = svgRasterTest {
        val actual = render("""
            <text x="12" y="5" font-size="6" text-anchor="middle" inline-size="5"
                  style="white-space: PRE-WRAP; white-space: invalid; line-height: 5px">A    B</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="12" y="5" font-size="6" text-anchor="middle">A<tspan x="12" y="10">B</tspan></text>
        """).bitmap.toPixelMap()
        for (x in 0 until 40) for (y in 0 until 16) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun preWrapOnlyHangsTheOverflowingSpaceAtForcedAndFinalLineEnds() = svgRasterTest {
        // Adapted from WPT css/css-text/white-space/pre-wrap-019.html.
        for (width in listOf(10, 28)) {
            val actual = render("""
                <text x="30" y="5" font-family="monospace" font-size="6" text-anchor="end" inline-size="$width"
                      style="white-space:pre-wrap;line-height:5px;word-spacing:5px">X    X  &#10;X  </text>
            """).bitmap.toPixelMap()
            val reference = if (width == 10) """
                <text x="20" y="10">X</text><text x="20" y="15">X</text>
            """ else """
                <text x="30" y="10" text-anchor="end" style="white-space:pre">X&#32;&#32;</text>
                <text x="30" y="15" text-anchor="end" style="white-space:pre">X&#32;&#32;</text>
            """
            val expected = render("""
                <g font-family="monospace" font-size="6" word-spacing="5px">
                    <text x="30" y="5" text-anchor="end">X</text>
                    $reference
                </g>
            """).bitmap.toPixelMap()
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "width=$width ($x,$y)")
            }
        }
    }

    @Test
    fun rtlPreWrapHangsSpacesWithoutMovingTheVisibleText() = svgRasterTest {
        for ((first, second) in listOf("אב" to "גד", "AB" to "CD")) {
            for (anchor in listOf("start", "middle", "end")) {
                for ((width, separator, expectedTrailing) in listOf(
                    Triple(1, "", ""), Triple(1, "&#10;", ""), Triple(80, "&#10;", "    "),
                )) {
                    val actual = render("""
                        <text x="20" y="5" font-size="6" direction="rtl" text-anchor="$anchor" inline-size="$width"
                              style="white-space:pre-wrap;line-height:5px">$first    $separator$second    </text>
                    """).bitmap.toPixelMap()
                    val expected = render("""
                        <g font-size="6" direction="rtl" text-anchor="$anchor" style="white-space:pre">
                            <text x="20" y="5">$first$expectedTrailing</text>
                            <text x="20" y="10">$second$expectedTrailing</text>
                        </g>
                    """).bitmap.toPixelMap()
                    for (y in 0 until 16) for (x in 0 until 40) {
                        assertEquals(expected[x, y].alpha, actual[x, y].alpha, 8f / 255f, "$first $anchor width=$width ($x,$y)")
                    }
                }
            }
        }
    }

    @Test
    fun bidiPlaintextUsesEachParagraphsDirectionWithoutChangingTheAnchor() = svgRasterTest {
        val paragraphs = listOf(
            "<tspan style='unicode-bidi:isolate;direction:ltr'>A</tspan>ב" to "rtl",
            "AB" to "ltr", "12" to "ltr",
        )
        for (direction in listOf("ltr", "rtl")) {
            val anchor = if (direction == "rtl") "end" else "start"
            val actual = render("""
                <text x="12" y="5" font-family="monospace" font-size="6" direction="$direction" text-anchor="$anchor"
                      inline-size="12" style="unicode-bidi:plaintext;white-space:pre-wrap;line-height:5px;word-spacing:16px">${paragraphs.joinToString("&#10;") { "${it.first} " }}</text>
            """).bitmap.toPixelMap()
            val reference = paragraphs.mapIndexed { index, (text, bidi) ->
                val lineAnchor = if (bidi == "rtl") "end" else "start"
                """<text x="12" y="${5 + index * 5}" direction="$bidi" text-anchor="$lineAnchor" inline-size="12">$text </text>"""
            }.joinToString("")
            val expected = render("""
                <g font-family="monospace" font-size="6" style="white-space:pre-wrap;word-spacing:16px">$reference</g>
            """).bitmap.toPixelMap()
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(expected[x, y], actual[x, y], "$direction ($x,$y)")
            }
        }
    }

    @Test
    fun trailingSpacesDoNotTriggerAnEarlierWordBreak() = svgRasterTest {
        // Adapted from WPT css/css-text/white-space/pre-wrap-011.html.
        val expected = render("""
            <text x="2" y="5" font-size="6" font-family="monospace">XX<tspan x="2" y="13">XX</tspan></text>
        """).bitmap.toPixelMap()
        for ((mode, separator) in listOf("normal" to "", "pre-wrap" to "", "pre-wrap" to "&#10;")) {
            val actual = render("""
                <text x="2" y="5" font-size="6" font-family="monospace" inline-size="12"
                      style="white-space:$mode;word-break:break-all;line-height:8px;word-spacing:16px">XX  ${separator}XX  </text>
            """).bitmap.toPixelMap()
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "$mode separator='$separator' ($x,$y)")
            }
        }
    }

    @Test
    fun mixedScriptTextWrapsAtIdeographsAndKeepsAlphabeticRunsTogether() {
        val content = "中éБ文"
        fun lines(wordBreak: String?) = buildList {
            wrapSvgText(0, content.length, 1f, { false },
                { svgTextBreakClass(content, it) }, { 1f }, wordBreak = wordBreak,
            ) { first, after, _ -> add(content.substring(first, after)) }
        }
        assertEquals(listOf("中", "éБ", "文"), lines(null))
        assertEquals(listOf(content), lines("keep-all"))
    }

    @Test
    fun emDashesAllowBreaksOnBothSidesAndStayTogether() {
        val content = "A——B"
        fun lines(overflowWrap: String?) = buildList {
            wrapSvgText(0, content.length, 1f, { false },
                { svgTextBreakClass(content, it) }, { 1f }, overflowWrap = overflowWrap,
            ) { first, after, _ -> add(content.substring(first, after)) }
        }
        assertEquals(listOf("A", "——", "B"), lines(null))
        assertEquals(listOf("A", "——", "B"), lines("anywhere"))
    }

    @Test
    fun supplementaryVariationSelectorStaysWithTheIdeograph() {
        val content = "中\uDB40\uDD00文"
        val offsets = intArrayOf(0, 1, 3, 4)
        val lines = buildList {
            wrapSvgText(0, 3, 1f, { false }, { svgTextBreakClass(content, offsets[it]) },
                { if (it == 1) 0f else 1f },
            ) { first, after, _ -> add(content.substring(offsets[first], offsets[after])) }
        }
        assertEquals(listOf("中\uDB40\uDD00", "文"), lines)
    }

    @Test
    fun emojiSkinToneStaysWithTheBaseDuringEmergencyWrapping() {
        val content = "👍🏽B"
        val offsets = intArrayOf(0, 2, 4, 5)
        val lines = buildList {
            wrapSvgText(0, offsets.lastIndex, 1f, { false }, { svgTextBreakClass(content, offsets[it]) },
                { if (it == 0) 2f else if (it == 1) 0f else 1f }, overflowWrap = "anywhere",
            ) { first, after, _ -> add(content.substring(offsets[first], offsets[after])) }
        }
        assertEquals(listOf("👍🏽", "B"), lines)
    }

    @Test
    fun emojiTagsStayWithTheBaseDuringEmergencyWrapping() {
        val flag = "🏴\uDB40\uDC67\uDB40\uDC62\uDB40\uDC65\uDB40\uDC6E\uDB40\uDC67\uDB40\uDC7F"
        val content = "${flag}B"
        val offsets = IntArray(flag.length / 2 + 2) { minOf(it * 2, content.length) }
        val lines = buildList {
            wrapSvgText(0, offsets.lastIndex, 1f, { false }, { svgTextBreakClass(content, offsets[it]) },
                { if (it == 0) 2f else if (it == offsets.lastIndex - 1) 1f else 0f }, overflowWrap = "anywhere",
            ) { first, after, _ -> add(content.substring(offsets[first], offsets[after])) }
        }
        assertEquals(listOf(flag, "B"), lines)
    }

    @Test
    fun regionalIndicatorPairsWrapWithOrWithoutFontClustering() {
        val content = "🇨🇳🇯🇵"
        val classify = svgTextBreakClassifier(content)
        for (clusterSize in listOf(2, 4)) for (wordBreak in listOf(null, "keep-all")) {
            val lines = buildList {
                wrapSvgText(0, content.length / clusterSize, 2f, { false },
                    { classify(it * clusterSize) }, { clusterSize / 2f }, wordBreak = wordBreak,
                ) { first, after, _ -> add(content.substring(first * clusterSize, after * clusterSize)) }
            }
            assertEquals(listOf("🇨🇳", "🇯🇵"), lines)
        }
    }

    @Test
    fun regionalIndicatorClustersKeepAnEarlierFittingBreak() {
        val content = "🇨🇳🇯🇵🇫🇷"
        val classify = svgTextBreakClassifier(content)
        for (clusterSize in listOf(2, 4)) for (width in listOf(1f, 3f)) {
            val lines = buildList {
                wrapSvgText(0, content.length / clusterSize, width, { false },
                    { classify(it * clusterSize) }, { clusterSize / 2f },
                ) { first, after, _ -> add(content.substring(first * clusterSize, after * clusterSize)) }
            }
            assertEquals(listOf("🇨🇳", "🇯🇵", "🇫🇷"), lines, "cluster size $clusterSize, width $width")
        }
    }

    @Test
    fun regionalIndicatorPairingRestartsAfterSpace() {
        val content = "🇨🇳🇦 🇯🇵"
        val offsets = listOf(0, 2, 4, 6, 7, 9, 11)
        val classify = svgTextBreakClassifier(content)
        val lines = buildList {
            wrapSvgText(0, offsets.lastIndex, 2f, { content[offsets[it]] == ' ' },
                { classify(offsets[it]) }, { 1f },
            ) { first, after, _ -> add(content.substring(offsets[first], offsets[after])) }
        }
        assertEquals(listOf("🇨🇳", "🇦", "🇯🇵"), lines)
    }

    @Test
    fun decomposedLettersKeepTheirMarksWhenWrapping() {
        for (cluster in listOf("e\u0301", "A\u20DD", "क\u093E", "A\u200C")) {
            val content = "${cluster}B"
            for ((wordBreak, overflowWrap) in listOf("break-all" to null, null to "anywhere", null to null)) {
                val lines = buildList {
                    wrapSvgText(0, content.length, 1f, { false },
                        { svgTextBreakClass(content, it) }, { if (it == 1) 0f else 1f }, wordBreak, overflowWrap,
                    ) { first, after, _ -> add(content.substring(first, after)) }
                }
                val expected = if (wordBreak == null && overflowWrap == null) listOf(content) else listOf(cluster, "B")
                assertEquals(expected, lines)
            }
        }
    }

    @Test
    fun ideographsWrapWithoutSpacesAndKeepClosingPunctuation() {
        val content = "中𠀀。文"
        val offsets = intArrayOf(0, 1, 3, 4)
        val lines = buildList {
            wrapSvgText(0, offsets.size, 1f, { false },
                { svgTextBreakClass(content, offsets[it]) }, { 1f },
            ) { first, after, _ -> add(first until after) }
        }
        assertEquals(listOf(0..0, 1..2, 3..3), lines)
        val bracketed = "中（文）字"
        val bracketedLines = buildList {
            wrapSvgText(0, bracketed.length, 1f, { false },
                { svgTextBreakClass(bracketed, it) }, { 1f },
            ) { first, after, _ -> add(bracketed.substring(first, after)) }
        }
        assertEquals(listOf("中", "（文）", "字"), bracketedLines)
        val ideographicNumbers = "二〇六〆"
        val numberLines = buildList {
            wrapSvgText(0, ideographicNumbers.length, 1f, { false },
                { svgTextBreakClass(ideographicNumbers, it) }, { 1f },
            ) { first, after, _ -> add(ideographicNumbers.substring(first, after)) }
        }
        assertEquals(listOf("二", "〇", "六", "〆"), numberLines)
    }

    @Test
    fun verticalWrapRestoresNormalSpacingAfterATallColumn() = svgRasterTest {
        fun pixels(separator: String) = render("""
            <text x="30" y="2" font-size="6" writing-mode="vertical-rl" text-orientation="upright"
                  inline-size="7" style="line-height: 6px; white-space: pre-line"><tspan
                  style="line-height: 14px">A</tspan>${separator}B${separator}C</text>
        """).bitmap.toPixelMap()
        val soft = pixels(" ")
        val forced = pixels("&#10;")
        val blank = pixels("&#10;&#10;")
        val blankReference = render("""
            <text x="30" y="2" font-size="6" writing-mode="vertical-rl" text-orientation="upright">A<tspan
                  x="14" y="2">B</tspan><tspan x="2" y="2">C</tspan></text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="30" y="2" font-size="6" writing-mode="vertical-rl" text-orientation="upright">A<tspan
                  x="20" y="2">B</tspan><tspan x="14" y="2">C</tspan></text>
        """).bitmap.toPixelMap()
        assertTrue((11..16).any { x -> (2..8).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y].alpha, soft[x, y].alpha, .025f)
            assertEquals(expected[x, y].alpha, forced[x, y].alpha, .025f)
            assertEquals(blankReference[x, y].alpha, blank[x, y].alpha, .025f)
        }
    }

    @Test
    fun horizontalForcedBreaksUseAdjacentLineHeights() = svgRasterTest {
        for ((separator, lineHeight, baseline) in listOf(Triple("&#10;", 4, 10), Triple("&#10;&#10;", 4, 14), Triple("&#10;&#10;", 0, 8))) {
            val actual = render("""
                <text x="3" y="4" font-size="6" inline-size="20" style="white-space: pre; line-height: ${lineHeight}px"><tspan
                    style="line-height: 8px">A</tspan>${separator}B</text>
            """).bitmap.toPixelMap()
            val expected = render("""
                <text x="3" y="4" font-size="6">A<tspan x="3" y="$baseline">B</tspan></text>
            """).bitmap.toPixelMap()
            assertTrue((3..8).any { x -> (baseline - 3 until baseline).any { y -> expected[x, y].alpha > 0f } })
            for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
        }
    }

    @Test
    fun verticalWrapReservesSpaceOnTheShiftedSideOfTheColumn() = svgRasterTest {
        for ((mode, start, end) in listOf(Triple("vertical-lr", 8, 27), Triple("vertical-rl", 27, 8))) {
            for (orientation in listOf("upright", "sideways", "mixed")) {
                val setup = "x='$start' y='2' font-size='6' writing-mode='$mode' text-orientation='$orientation'"
                for (shift in listOf(3, -3)) {
                    val middle = if (shift > 0) 16 else 19
                    val expected = render("""
                        <text $setup>A<tspan x="$middle" y="2" baseline-shift="$shift">B</tspan><tspan x="$end" y="2">C</tspan></text>
                    """).bitmap.toPixelMap()
                    assertTrue((13..24).any { x -> (2..9).any { y -> expected[x, y].alpha > 0f } })
                    for (separator in listOf(" ", "&#10;")) {
                        val actual = render("""
                            <text $setup inline-size="6" style="line-height:8px;white-space:pre-line">A${separator}<tspan
                                baseline-shift="$shift">B</tspan>${separator}C</text>
                        """).bitmap.toPixelMap()
                        for (y in 0 until 16) for (x in 0 until 40) {
                            assertEquals(expected[x, y], actual[x, y], "$mode $orientation $shift '$separator' ($x,$y)")
                        }
                    }
                }
            }
        }
    }

    @Test
    fun mixedVerticalSizesKeepTheCentralBaselineOnTheColumnGrid() = svgRasterTest {
        for ((mode, next) in listOf("vertical-lr" to 28, "vertical-rl" to 8)) {
            val setup = "x='18' y='2' font-size='6' writing-mode='$mode' text-orientation='mixed'"
            val actual = render("""
                <text $setup inline-size="6" style="line-height:10px">A <tspan font-size="12">B</tspan></text>
            """).bitmap.toPixelMap()
            val expected = render("""
                <text $setup>A<tspan x="$next" y="2" font-size="12">B</tspan></text>
            """).bitmap.toPixelMap()
            for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "$mode ($x,$y)")
        }
    }

    @Test
    fun verticalWrapIncludesInlineLineHeight() = svgRasterTest {
        val directions = listOf("vertical-rl" to 11, "vertical-lr" to 29)
        for ((mode, nextX) in directions) for (orientation in listOf("upright", "sideways")) {
            val actual = render("""
                <text x="38" y="14" font-size="6" writing-mode="$mode" text-orientation="$orientation" dominant-baseline="alphabetic"
                      inline-size="7" style="line-height: 6px"><tspan x="20 35" y="2 14" dx="7" dy="5"
                      rotate="90" style="line-height: 9px">A B</tspan></text>
            """).bitmap.toPixelMap()
            val expected = render("""
                <text x="20 $nextX" y="2 2" font-size="6" writing-mode="$mode" text-orientation="$orientation" dominant-baseline="alphabetic">AB</text>
            """).bitmap.toPixelMap()
            assertTrue((nextX - 3..nextX + 3).any { x -> (2..8).any { y -> expected[x, y].alpha > 0f } })
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "$mode $orientation at ($x,$y)")
            }
        }
    }

    @Test
    fun legacyHorizontalRtlWritingModesAnchorFromTheRight() = svgRasterTest {
        fun pixels(style: String) = render("""
            <text x="24" y="12" font-size="8" style="$style">ABC</text>
        """).bitmap.toPixelMap()
        val expected = pixels("direction: rtl")
        assertTrue((8..23).any { x -> (4..11).any { y -> expected[x, y].alpha > 0f } })
        for (mode in listOf("rl-tb", "rl")) {
            val actual = pixels("writing-mode: $mode")
            for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], mode)
        }
    }

    @Test
    fun textAfterAClosedPathResumesAtItsOffset() = svgRasterTest {
        val expected = render("""<text x="9" y="11" font-size="6">H</text>""").bitmap.toPixelMap()
        assertTrue((9..14).any { x -> (5..10).any { y -> expected[x, y].alpha > 0f } })
        for ((side, offset) in listOf("left" to 5, "right" to -5, "left" to 69)) {
            val actual = render("""
                <text font-size="6"><textPath path="M4 11H28V3H4Z" side="$side" startOffset="$offset"
                      fill="none">H</textPath>H</text>
            """).bitmap.toPixelMap()
            for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "$side $offset")
        }
    }

    @Test
    fun circleTextPathMatchesEquivalentArcsAcrossTheSeam() = svgRasterTest {
        // Adapted from WPT svg/text/textpath-shape-001.svg.
        fun pixels(shape: String) = render("""
            <defs>$shape</defs>
            <text font-size="4"><textPath href="#track" startOffset="95%">HHHH</textPath></text>
        """).bitmap.toPixelMap()
        val actual = pixels("""<circle id="track" cx="19" cy="8" r="5"/>""")
        val expected = pixels("""<path id="track" d="M24 8A5 5 0 0 1 14 8A5 5 0 0 1 24 8Z"/>""")
        assertTrue((19..29).any { x -> (9..15).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun closedPathGlyphsCrossTheSeamAndStopAfterOneCircuit() = svgRasterTest {
        for (anchor in listOf("start", "middle", "end")) {
            fun pixels(offset: Int, extra: String = "") = render("""
                <text font-size="6" text-anchor="$anchor"><textPath path="M4 11H28V3H4Z"
                      startOffset="$offset">H$extra</textPath></text>
            """).bitmap.toPixelMap()
            val expected = pixels(2)
            val wrapped = pixels(66)
            val beyondCircuit = pixels(2, "<tspan x='135' fill='red'>H</tspan>")
            assertTrue((0 until 40).any { x -> (0 until 16).any { y -> expected[x, y].alpha > 0f } })
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(expected[x, y], wrapped[x, y], anchor)
                assertEquals(expected[x, y], beyondCircuit[x, y], anchor)
            }
        }
    }

    @Test
    fun onlyASingleClosedContourWrapsGlyphDistances() = svgRasterTest {
        fun pixels(path: String, offset: Int, side: String = "left", reference: Boolean = false): PixelMap {
            val definition = if (reference) """<defs><path id="track" d="$path"/></defs>""" else ""
            val source = if (reference) "href='#track'" else "path='$path'"
            return render("""
                $definition
                <text font-size="6"><textPath $source startOffset="$offset" side="$side">H</textPath></text>
            """).bitmap.toPixelMap()
        }
        val loop = "M4 11H28V3H4Z"
        val reversed = pixels(loop, 12, "right")
        val reversedAfterOneLap = pixels(loop, 76, "right")
        val open = pixels("M4 11H28V3H4V11", 70)
        val multiple = pixels("$loop M30 10H36", 76)
        val emptySecondSubpath = pixels("$loop M30 10H30Z", 76, "right")
        val repeatedClose = pixels("${loop}Z", 76, "right")
        val omittedArc = pixels("$loop A2 2 0 0 1 4 11", 76, "right")
        val referencedLoop = pixels(loop, 76, "right", reference = true)
        val referencedEmptySubpath = pixels("$loop M30 10H30Z", 76, "right", reference = true)
        assertTrue((0 until 40).any { x -> (0 until 16).any { y -> reversed[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(reversed[x, y], reversedAfterOneLap[x, y])
            assertEquals(0f, open[x, y].alpha)
            assertEquals(0f, multiple[x, y].alpha)
            assertEquals(0f, emptySecondSubpath[x, y].alpha)
            assertEquals(0f, repeatedClose[x, y].alpha)
            assertEquals(reversed[x, y], omittedArc[x, y])
            assertEquals(reversed[x, y], referencedLoop[x, y])
            assertEquals(0f, referencedEmptySubpath[x, y].alpha)
        }
    }

    @Test
    fun reversedLoopUsesItsOutgoingTangentAtTheSeam() = svgRasterTest {
        fun pixels(path: String, offset: Int, side: String) = render("""
            <text font-size="6"><textPath path="$path" startOffset="$offset" side="$side"
                  textLength="2" lengthAdjust="spacingAndGlyphs">H</textPath></text>
        """).bitmap.toPixelMap()
        val expected = pixels("M4 13V3", 1, "left")
        assertTrue((0 until 40).any { x -> (0 until 16).any { y -> expected[x, y].alpha > 0f } })
        for (offset in listOf(-65, -1, 63, 127)) {
            val actual = pixels("M4 11H28V3H4Z", offset, "right")
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(expected[x, y], actual[x, y], "offset=$offset at ($x, $y)")
            }
        }
    }

    @Test
    fun invalidTextPathSideUsesTheDefaultDirection() = svgRasterTest {
        // Adapted from WPT svg/text/textpath-side-004.svg.
        fun pixels(side: String) = render("""
            <defs><path id="curve" d="M4 12Q20 4 36 12"/></defs>
            <text font-size="6"><textPath href="#curve" $side>ABCD</textPath></text>
        """).bitmap.toPixelMap()
        val expected = pixels("side='left'")
        assertTrue((4..18).any { x -> (3..12).any { y -> expected[x, y].alpha > 0f } })
        for (side in listOf("", "side=''", "side='invalid'")) {
            val actual = pixels(side)
            for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], side)
        }
    }

    @Test
    fun textOverflowClipsToTheInlineArea() = svgRasterTest {
        for (mode in listOf("horizontal-tb", "vertical-rl", "sideways-lr")) {
            val horizontal = mode == "horizontal-tb"
            val yOrigin = if (mode == "sideways-lr") 12 else 6
            val start = if (horizontal) 12 else 6
            fun pixels(overflow: String) = render("""
                <text x="12" y="$yOrigin" font-size="6" writing-mode="$mode" text-orientation="sideways"
                      inline-size="6" style="white-space: nowrap" $overflow>HHHH</text>
            """).bitmap.toPixelMap()
            val expected = pixels("")
            val actual = pixels("text-overflow='clip'")
            var foundOverflow = false
            for (y in 0 until 16) for (x in 0 until 40) {
                val position = if (horizontal) x else y
                if (position in start until start + 6) assertEquals(expected[x, y], actual[x, y], mode)
                else {
                    foundOverflow = foundOverflow || expected[x, y].alpha > 0f
                    assertEquals(0f, actual[x, y].alpha, mode)
                }
            }
            assertTrue(foundOverflow, mode)
        }
    }

    @Test
    fun textOverflowEllipsisReplacesOnlyWholeClustersThatDoNotFit() = svgRasterTest {
        fun pixels(width: Int, overflow: String, content: String) = render("""
            <text x="4" y="10" font-size="6" fill="red" inline-size="$width" text-overflow="$overflow"
                  style="white-space: nowrap">$content</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <g font-size="6"><text x="4" y="10" fill="blue">H</text><text x="8" y="10" fill="red">…</text></g>
        """).bitmap.toPixelMap()
        val actual = pixels(10, "ellipsis", "<tspan fill='blue'>HHHHH</tspan>")
        val clipped = pixels(2, "clip", "HHHHH")
        val tooNarrow = pixels(2, "ellipsis", "HHHHH")
        assertTrue((10..14).any { x -> (6..10).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "fitted at ($x,$y)")
            if (expected[x, y].alpha > .025f && actual[x, y].alpha > .025f) {
                assertEquals(expected[x, y].red, actual[x, y].red, .01f, "red at ($x,$y)")
                assertEquals(expected[x, y].blue, actual[x, y].blue, .01f, "blue at ($x,$y)")
            }
            assertEquals(clipped[x, y], tooNarrow[x, y], "narrow at ($x,$y)")
        }
    }

    @Test
    fun textOverflowEllipsisSkipsTrailingCollapsibleSpace() = svgRasterTest {
        val expected = render("""
            <g font-size="6"><text x="4" y="10">H</text><text x="8" y="10">…</text></g>
        """).bitmap.toPixelMap()
        val actual = render("""
            <text x="4" y="10" font-size="6" inline-size="12"
                  style="white-space: nowrap; text-overflow: ellipsis">H HHHH</text>
        """).bitmap.toPixelMap()
        assertTrue((10..13).any { x -> (7..10).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "($x,$y)")
        }
    }

    @Test
    fun textOverflowEllipsisCarriesTheBlockUnderline() = svgRasterTest {
        val expected = render("""
            <g font-size="6"><text x="4" y="10" text-decoration="underline">H</text>
                <text x="8" y="10" text-decoration="underline">…</text></g>
        """).bitmap.toPixelMap()
        val actual = render("""
            <text x="4" y="10" font-size="6" inline-size="10" text-decoration="underline"
                  style="white-space: nowrap; text-overflow: ellipsis">HHHHH</text>
        """).bitmap.toPixelMap()
        assertTrue((10..13).any { x -> (10..13).any { y -> expected[x, y].alpha > .025f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "($x,$y)")
        }
    }

    @Test
    fun inlineWhiteSpaceControlsSoftWrapOpportunities() = svgRasterTest {
        fun pixels(whitespace: String, content: String) = render("""
            <text x="3" y="5" font-size="6" inline-size="7"
                  style="white-space: $whitespace; line-height: 5px">$content</text>
        """).bitmap.toPixelMap()
        val nowrapSpan = pixels("normal", "A <tspan style='white-space: nowrap'>B C</tspan> D")
        val wrapSpan = pixels("nowrap", "<tspan style='white-space: normal'>A B C</tspan>")
        fun reference(middle: String, last: String) = render("""
            <text x="3" y="5" font-size="6">A<tspan x="3" y="10">$middle</tspan><tspan x="3" y="15">$last</tspan></text>
        """).bitmap.toPixelMap()
        val nowrapReference = reference("B C", "D")
        val wrapReference = reference("B", "C")
        assertTrue((8..16).any { x -> (6..10).any { y -> nowrapReference[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(nowrapReference[x, y], nowrapSpan[x, y], "nowrap span ($x,$y)")
            assertEquals(wrapReference[x, y], wrapSpan[x, y], "wrapping span ($x,$y)")
        }
    }

    @Test
    fun whiteSpaceShorthandKeywordsMatchLegacyModes() = svgRasterTest {
        fun pixels(mode: String) = render("""
            <text x="3" y="5" font-size="6" inline-size="10"
                  style="line-height:5px;white-space:$mode">A  B&#10;C</text>
        """).bitmap.toPixelMap()
        for ((mode, equivalent) in listOf(
            "collapse wrap" to "normal", "nowrap collapse" to "nowrap", "preserve nowrap" to "pre",
            "wrap PRESERVE" to "pre-wrap", "preserve-breaks" to "pre-line", "break-spaces wrap" to "break-spaces",
        )) {
            val actual = pixels(mode)
            val expected = pixels(equivalent)
            for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "$mode ($x,$y)")
        }
    }

    @Test
    fun whiteSpaceLonghandsCascadeAndInheritIndependently() = svgRasterTest {
        // Adapted from WPT css/css-text/parsing/white-space-shorthand-longhands.html.
        val content = "A  B&#10;C"
        fun pixels(css: String, value: String, parent: String = "", attrs: String = "") = render("""
            <g style="$parent"><text x="2" y="5" font-size="6" inline-size="8" $attrs
                style="line-height:5px;$css">$value</text></g>
        """).bitmap.toPixelMap()
        fun compare(css: String, reference: String, value: String = content, expectedText: String = value,
                    parent: String = "", attrs: String = "") {
            val actual = pixels(css, value, parent, attrs)
            val expected = pixels("white-space:$reference", expectedText)
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(expected[x, y], actual[x, y], "$css $parent $attrs ($x,$y)")
            }
        }
        compare("text-wrap-mode:nowrap;white-space:pre-wrap", "pre-wrap")
        compare("white-space:pre-wrap;text-wrap-mode:nowrap", "pre")
        compare("white-space-collapse:preserve !important;white-space:normal", "pre-wrap")
        compare("", "pre-wrap", parent = "white-space:pre;text-wrap-mode:wrap")
        compare("text-wrap-mode:wrap", "pre-wrap", attrs = "white-space='pre'")
        compare("white-space:pre;white-space:preserve collapse", "pre")
        compare("white-space:preserve-breaks nowrap", "pre", expectedText = "A B&#10;C")
        compare("white-space:nowrap preserve-spaces", "pre", "A&#9;&#10;B", "A&#9; B")
        compare("white-space:nowrap break-spaces", "pre")
        compare("white-space-collapse:discard", "pre", expectedText = "ABC")
    }

    @Test
    fun collapsedSegmentBreakUsesTheSurroundingText() = svgRasterTest {
        fun pixels(language: String, content: String, whitespace: String) = render("""
            <text x="2" y="8" font-size="8" xml:lang="$language" style="white-space:$whitespace">$content</text>
        """).bitmap.toPixelMap()
        for ((language, source, expected) in listOf(
            Triple("en", "A<tspan>&#10; </tspan>&#x200B;B", "A&#x200B;B"),
            Triple("en", "A&#x200B;<tspan> &#10;</tspan>B", "A&#x200B;B"),
            Triple("en", "A<tspan>&#10;</tspan>B", "A<tspan> </tspan>B"),
            Triple("ja", "日<tspan> &#10;  </tspan>本", "日本"),
            Triple("zh-Hant", "漢&#10;A", "漢 A"),
            Triple("ko", "한&#10;글", "한 글"),
        )) {
            val actual = pixels(language, source, "normal")
            val reference = pixels(language, expected, "normal")
            for (y in 0 until 16) for (x in 0 until 40) assertEquals(reference[x, y], actual[x, y], "$language ($x,$y)")
        }
        val spaces = pixels("ja", "日&#10;本", "preserve-spaces")
        val reference = pixels("ja", "日 本", "preserve-spaces")
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(reference[x, y], spaces[x, y], "preserved ($x,$y)")
    }

    @Test
    fun inlineWordBreakingPropertiesEnableWrapping() = svgRasterTest {
        val expected = render("""
            <text x="3" y="5" font-size="6">A<tspan x="3" y="10">B</tspan><tspan x="3" y="15">C</tspan></text>
        """).bitmap.toPixelMap()
        val unwrapped = render("""
            <text x="3" y="5" font-size="6">ABC</text>
        """).bitmap.toPixelMap()
        for ((declaration, resetValue) in listOf(
            "word-break: break-all" to "normal", "overflow-wrap: anywhere" to "normal", "line-break: ANYWHERE" to "auto",
        )) {
            val actual = render("""
                <text x="3" y="5" font-size="6" inline-size="5" style="line-height: 5px"><tspan
                      style="$declaration">ABC</tspan></text>
            """).bitmap.toPixelMap()
            for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], declaration)
            val reset = render("""
                <text x="3" y="5" font-size="6" inline-size="5" style="line-height: 5px; $declaration"><tspan
                      style="${declaration.substringBefore(':')}: $resetValue">ABC</tspan></text>
            """).bitmap.toPixelMap()
            for (y in 0 until 16) for (x in 0 until 40) assertEquals(unwrapped[x, y], reset[x, y], declaration)
        }
    }

    @Test
    fun lineBreakAnywhereOverridesPunctuationRulesButHonorsNowrap() = svgRasterTest {
        // Adapted from WPT css/css-text/line-break/line-break-anywhere-001.html.
        fun pixels(content: String, mode: String = "") = render("""
            <g style="line-break:anywhere;word-break:keep-all">
                <text x="3" y="5" font-size="6" font-family="monospace" style="line-height:6px;$mode">$content</text>
            </g>
        """).bitmap.toPixelMap()
        val wrapped = pixels("H<tspan x='3' y='11'>)</tspan>")
        val unwrapped = pixels("H)")
        for ((style, expected) in listOf(
            "inline-size:5px;line-break:invalid" to wrapped,
            "inline-size:5px;white-space:nowrap" to unwrapped,
            "inline-size:5px;line-break:auto" to unwrapped,
            "inline-size:5px;line-break:auto;overflow-wrap:anywhere" to unwrapped,
        )) {
            val actual = pixels("H)", style)
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "$style ($x,$y)")
            }
        }
    }

    @Test
    fun lineBreakAnywherePreservesCombiningClustersAndHandlesSpaceModes() {
        for ((content, collapse, expected) in listOf(
            Triple("A\u0301)B", "collapse", listOf("A\u0301", ")", "B")),
            Triple("A\u00A0B", "collapse", listOf("A", "\u00A0", "B")),
            Triple("A\u2060B", "collapse", listOf("A\u2060", "B")),
            Triple("A B", "collapse", listOf("A", "B")),
            Triple("A B", "preserve", listOf("A ", "B")),
            Triple("A B", "break-spaces", listOf("A", " ", "B")),
        )) {
            val style = SvgStyle(mapOf("line-break" to "anywhere", "white-space-collapse" to collapse), null)
            val lines = buildList {
                wrapSvgText(0, content.length, 1f, { content[it] == ' ' }, svgTextBreakClassifier(content),
                    { if (content[it] == '\u0301' || content[it] == '\u2060') 0f else 1f }, styleAt = { style },
                ) { first, after, _ -> add(content.substring(first, after)) }
            }
            assertEquals(expected, lines, "$collapse: $content")
        }
    }

    @Test
    fun joinedEmojiStayOnOneLineWhenTheShaperReturnsSeparatePieces() {
        for ((parts, endOfFirstLine) in listOf(
            listOf("👩", "🏽", "\u200D", "🔧", "A") to 4,
            listOf("👩", "\u200D", "🔧", "\u200D", "🔥", "A") to 5,
            listOf("❤", "\uFE0F", "\u200D", "🔥", "B") to 4,
            listOf("A", "\u200D", "🔥") to 2,
            listOf("A", "\u200D", "B") to 2,
        )) {
            val content = parts.joinToString("")
            val offsets = parts.runningFold(0) { offset, part -> offset + part.length }
            val classify = svgTextBreakClassifier(content)
            val style = SvgStyle(mapOf("line-break" to "anywhere"), null)
            val expected = listOf(content.substring(0, offsets[endOfFirstLine]), content.substring(offsets[endOfFirstLine]))
            val lines = buildList {
                wrapSvgText(0, parts.size, 1f, { false }, { classify(offsets[it]) }, { index ->
                    when (parts[index]) {
                        "🏽", "\uFE0F", "\u200D" -> 0f
                        else -> 1f
                    }
                }, allowsBoundaryBreak = { allowsSvgBreakAtPieceBoundary(content, offsets[it]) }, styleAt = { style },
                ) { first, after, _ -> add(content.substring(offsets[first], offsets[after])) }
            }
            assertEquals(expected, lines, content)
        }
    }

    @Test
    fun lineBreakAnywherePreservesJoinedEmojiAcrossStyledSpans() = svgRasterTest {
        val joined = """<tspan fill="red">👩</tspan><tspan fill="green">&#x200D;</tspan><tspan fill="blue">🔧</tspan>"""
        for ((mode, second) in listOf("horizontal-tb" to "x='16' y='13'", "vertical-rl" to "x='8' y='5'")) {
            val setup = "x='16' y='5' font-size='6' writing-mode='$mode' text-orientation='upright'"
            val actual = render("""
                <text $setup inline-size="4" style="line-break:anywhere;line-height:8px">${joined}H</text>
            """).bitmap.toPixelMap()
            val expected = render("""
                <text $setup>$joined<tspan $second>H</tspan></text>
            """).bitmap.toPixelMap()
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "$mode ($x,$y)")
            }
        }
    }

    @Test
    fun inlineNowrapBlocksBreakAllInsideTheSpan() = svgRasterTest {
        val actual = render("""
            <text x="3" y="5" font-size="6" inline-size="5" style="word-break: break-all; line-height: 5px">A<tspan
                style="white-space: nowrap">BC</tspan>D</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="3" y="5" font-size="6">A<tspan x="3" y="10">BC</tspan><tspan x="3" y="15">D</tspan></text>
        """).bitmap.toPixelMap()
        assertTrue((7..12).any { x -> (6..10).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "($x,$y)")
    }

    @Test
    fun textOverflowEllipsisFollowsTheInlineDirection() = svgRasterTest {
        val rtl = render("""
            <text x="20" y="10" font-size="6" direction="rtl" inline-size="10"
                  style="white-space: nowrap; text-overflow: ellipsis">HHHHH</text>
        """).bitmap.toPixelMap()
        val rtlReference = render("""
            <g font-size="6"><text x="16" y="10">H</text><text x="16" y="10" text-anchor="end">…</text></g>
        """).bitmap.toPixelMap()
        val vertical = render("""
            <text x="20" y="4" font-size="6" writing-mode="vertical-rl" text-orientation="sideways"
                  inline-size="10" style="white-space: nowrap; text-overflow: ellipsis">HHHHH</text>
        """).bitmap.toPixelMap()
        val verticalReference = render("""
            <g font-size="6" writing-mode="vertical-rl" text-orientation="sideways">
                <text x="20" y="4">H</text><text x="20" y="8">…</text>
            </g>
        """).bitmap.toPixelMap()
        assertTrue((10..15).any { x -> (7..10).any { y -> rtlReference[x, y].alpha > 0f } })
        assertTrue((19..24).any { x -> (8..13).any { y -> verticalReference[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(rtlReference[x, y].alpha, rtl[x, y].alpha, .025f, "rtl ($x,$y)")
            assertEquals(verticalReference[x, y].alpha, vertical[x, y].alpha, .025f, "vertical ($x,$y)")
        }
    }

    @Test
    fun textOverflowUsesTheAnchoredInlineAreaInsideClipPaths() = svgRasterTest {
        for ((anchor, direction, start) in listOf(Triple("middle", "ltr", 17), Triple("start", "rtl", 14))) {
            fun text(overflow: String) = """
                <text x="20" y="10" font-size="6" direction="$direction" text-anchor="$anchor" inline-size="6"
                      style="white-space: nowrap; $overflow">HHHH</text>
            """
            val expected = render(text("")).bitmap.toPixelMap()
            val actual = render("""
                <defs><clipPath id="ink">${text("text-overflow: clip")}</clipPath></defs>
                <rect width="40" height="16" clip-path="url(#ink)"/>
            """).bitmap.toPixelMap()
            assertTrue((start until start + 6).any { x -> (4..10).any { y -> expected[x, y].alpha > 0f } })
            for (y in 0 until 16) for (x in 0 until 40) {
                if (x in start until start + 6) assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f)
                else assertEquals(0f, actual[x, y].alpha)
            }
        }
    }

    @Test
    fun textOverflowClipsOnlyTextInTheInlineArea() = svgRasterTest {
        fun pixels(area: String, overflow: String) = render("""
            <text x="4" y="8" font-size="6" $area style="white-space: nowrap; $overflow"><tspan
                opacity=".5">HHHH</tspan><textPath path="M24 12H40" x="0">HH</textPath></text>
        """).bitmap.toPixelMap()
        val declaration = "text-overflow: clip"
        val preformatted = pixels("", "")
        val preformattedClipped = pixels("", declaration)
        val area = "inline-size='6'"
        val mixed = pixels(area, "")
        val mixedClipped = pixels(area, declaration)
        assertTrue((10..19).any { x -> (2..8).any { y -> mixed[x, y].alpha > 0f } })
        assertTrue((24..34).any { x -> (7..12).any { y -> mixed[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(preformatted[x, y], preformattedClipped[x, y])
            if (x in 10 until 24) assertEquals(0f, mixedClipped[x, y].alpha)
            else assertEquals(mixed[x, y], mixedClipped[x, y])
        }
    }

    @Test
    fun useViewportUsesXmlDimensionsAndTheReferencedFontSize() = svgRasterTest {
        val actual = render("""
            <style>#tile { font-size: 4px; width: 20px; height: 20px; }</style>
            <defs><svg id="tile" width="2em" height="1em"><rect width="100%" height="100%" fill="lime"/></svg></defs>
            <use href="#tile"/>
            <use href="#tile" x="10" height="8" style="height: 12px"/>
            <use href="#tile" x="20" width="4" style="height: 6px; width: 5px"/>
            <svg x="26" width="8" height="6" style="width: 12px; height: 12px"><rect width="100%" height="100%" fill="lime"/></svg>
        """).bitmap.toPixelMap()
        val expected = render("""
            <rect width="8" height="4" fill="lime"/>
            <rect x="10" width="8" height="8" fill="lime"/>
            <rect x="20" width="4" height="4" fill="lime"/>
            <rect x="26" width="8" height="6" fill="lime"/>
        """).bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "($x,$y)")
    }

    @Test
    fun wrappedParagraphKeepsItsDirectionAndAnchorAcrossStyledSpans() = svgRasterTest {
        for (separator in listOf(" ", "&#10;")) {
            fun pixels(attributes: String) = render("""
                <text x="26" y="6" font-size="6" direction="rtl" text-anchor="start" inline-size="12"
                      style="white-space:pre-line;line-height:7px"><tspan fill="red" $attributes>بB</tspan>${separator}<tspan
                      fill="blue" $attributes>مC</tspan></text>
            """).bitmap.toPixelMap()
            val expected = pixels("")
            val actual = pixels("direction='ltr' text-anchor='end'")
            assertTrue((14..25).any { x -> (7..15).any { y -> expected[x, y].alpha > 0f } })
            for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "$separator at ($x,$y)")
        }
    }

    @Test
    fun arabicWrappedLinesRespectAllTextAnchors() = svgRasterTest {
        // Adapted from WPT svg/text/text-inline-size-003.svg.
        for (anchor in listOf("start", "middle", "end")) {
            val actual = render("""
                <text x="20" y="5" font-size="6" direction="rtl" text-anchor="$anchor"
                      inline-size="5" style="line-height: 5px">ب م ن</text>
            """).bitmap.toPixelMap()
            // Adapted from WPT svg/text/text-multiline-003.svg.
            val explicit = render("""
                <g font-size="6" style="direction:rtl;line-height:1.25">
                    <text x="20" y="5" text-anchor="$anchor" style="white-space:pre-line">بم&#10;ن</text>
                </g>
            """).bitmap.toPixelMap()
            val explicitReference = render("""
                <g font-size="6" direction="rtl" text-anchor="$anchor">
                    <text x="20" y="5">بم</text><text x="20" y="12.5">ن</text>
                </g>
            """).bitmap.toPixelMap()
            val expected = render("""
                <g font-size="6" direction="rtl" text-anchor="$anchor">
                    <text x="20" y="5">ب</text><text x="20" y="10">م</text><text x="20" y="15">ن</text>
                </g>
            """).bitmap.toPixelMap()
            assertTrue((14..26).any { x -> (7..12).any { y -> expected[x, y].alpha > 0f } })
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(expected[x, y].alpha, actual[x, y].alpha, .15f, "$anchor at ($x,$y)")
                assertEquals(explicitReference[x, y].alpha, explicit[x, y].alpha, .15f, "$anchor pre-line at ($x,$y)")
            }
        }
    }

    @Test
    fun legacyRtlWrapResetsEachLineToTheRightAnchor() = svgRasterTest {
        val actual = render("""
            <text x="24" y="5" font-size="6" writing-mode="rl-tb" inline-size="5" style="line-height: 5px">A B C</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="24" y="5" font-size="6" direction="rtl">A<tspan x="24" y="10">B</tspan><tspan x="24" y="15">C</tspan></text>
        """).bitmap.toPixelMap()
        assertTrue((18..23).any { x -> (10..14).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun largeUprightSpanWithZeroLineHeightKeepsNormalColumnSpacing() = svgRasterTest {
        fun pixels(lineHeight: String) = render("""
            <text x="20" y="1" font-size="6" writing-mode="vertical-rl" text-orientation="upright"
                  inline-size="8" style="line-height: 6px">A <tspan font-size="12" style="$lineHeight">B</tspan></text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="20" y="1" font-size="6" writing-mode="vertical-rl" text-orientation="upright">A<tspan
                  x="14" y="1" font-size="12">B</tspan></text>
        """).bitmap.toPixelMap()
        val actual = pixels("line-height: 0")
        val expanded = pixels("line-height: 12px")
        assertTrue((10..16).any { x -> (4..12).any { y -> actual[x, y] != expanded[x, y] } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f)
    }

    @Test
    fun sidewaysRtlKeepsTheVerticalAnchorsWhileReorderingGlyphs() = svgRasterTest {
        for (anchor in listOf("start", "middle", "end")) {
            val actual = render("""
                <text x="26" y="8" font-size="6" writing-mode="vertical-rl" text-orientation="sideways" direction="rtl"
                      dominant-baseline="alphabetic" text-anchor="$anchor" inline-size="6" style="line-height: 8px">ب ن</text>
            """).bitmap.toPixelMap()
            val horizontalAnchor = when (anchor) {
                "start" -> "end"
                "end" -> "start"
                else -> "middle"
            }
            val expected = render("""
                <g transform="rotate(90)" direction="rtl" text-anchor="$horizontalAnchor" font-size="6">
                    <text x="8" y="-26">ب</text><text x="8" y="-18">ن</text>
                </g>
            """).bitmap.toPixelMap()
            assertTrue((14..22).any { x -> (0 until 16).any { y -> expected[x, y].alpha > 0f } })
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(expected[x, y].alpha, actual[x, y].alpha, .15f, "$anchor at ($x,$y)")
            }
        }
    }

    @Test
    fun preformattedVerticalRtlUsesTheSameColumnAnchorsAsWrappedText() = svgRasterTest {
        for (anchor in listOf("start", "middle", "end")) {
            fun pixels(size: String) = render("""
                <text x="26" y="8" font-size="6" writing-mode="vertical-rl" text-orientation="sideways" direction="rtl"
                      dominant-baseline="alphabetic" text-anchor="$anchor" $size>بABن</text>
            """).bitmap.toPixelMap()
            val wrapped = pixels("inline-size='40'")
            val preformatted = pixels("")
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(wrapped[x, y].alpha, preformatted[x, y].alpha, .15f, "$anchor ($x,$y)")
            }
        }
    }

    @Test
    fun textIndentChangesTheFirstLineFitAndAnchorInBothDirections() = svgRasterTest {
        for (rtl in listOf(false, true)) for (anchor in listOf("start", "middle", "end")) {
            val dir = if (rtl) "rtl" else "ltr"
            val offset = when (anchor) {
                "start" -> 6
                "middle" -> 3
                else -> 0
            } * if (rtl) -1 else 1
            val actual = render("""
                <g style="text-indent: 50%; font: 6px monospace; line-height: 8px; direction: $dir; text-anchor: $anchor">
                    <text x="20" y="6" inline-size="12">A B C</text>
                </g>
            """).bitmap.toPixelMap()
            val expected = render("""
                <g font-family="monospace" font-size="6" direction="$dir" text-anchor="$anchor">
                    <text x="${20 + offset}" y="6">A</text><text x="20" y="14">B C</text>
                </g>
            """).bitmap.toPixelMap()
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "$dir $anchor ($x,$y)")
            }
        }
    }

    @Test
    fun negativeTextIndentFitsMoreTextOnTheFirstLine() = svgRasterTest {
        val actual = render("""
            <text x="8" y="6" font-family="monospace" font-size="6" inline-size="5"
                  style="text-indent: -6px; line-height: 8px">A B C</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <g font-family="monospace" font-size="6">
                <text x="2" y="6">A B</text><text x="8" y="14">C</text>
            </g>
        """).bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "($x,$y)")
    }

    @Test
    fun sidewaysWritingModesWrapIntoColumns() = svgRasterTest {
        for (mode in listOf("sideways-rl", "sideways-lr", "vertical-rl", "vertical-lr", "tb-rl")) {
            val clockwise = mode != "sideways-lr"
            val x = if (mode.endsWith("-lr")) 15 else 25
            val y = if (clockwise) 3 else 13
            val sign = if (clockwise) 1 else -1
            val lineAdvance = if (mode == "vertical-lr") -8 else 8
            val orientation = if (mode == "tb-rl") "glyph-orientation-vertical: 100grad" else "text-orientation: sideways"
            val actual = render("""
                <text x="$x" y="$y" font-size="6" inline-size="31.25%"
                      style="writing-mode: ${mode.uppercase()}; writing-mode: invalid; $orientation; text-orientation: invalid; line-height: 8px">A B</text>
            """).bitmap.toPixelMap()
            val baseline = if (mode.startsWith("sideways-")) "alphabetic" else "central"
            val expected = render("""
                <g transform="rotate(${90 * sign})">
                    <text x="${y * sign}" y="${-x * sign}" font-size="6" dominant-baseline="$baseline">A</text>
                    <text x="${y * sign}" y="${-x * sign + lineAdvance}" font-size="6" dominant-baseline="$baseline">B</text>
                </g>
            """).bitmap.toPixelMap()
            assertTrue((0 until 40).any { px -> (0 until 16).any { py -> actual[px, py].alpha > 0f } })
            for (px in 0 until 40) for (py in 0 until 16) {
                assertEquals(expected[px, py].alpha, actual[px, py].alpha, absoluteTolerance = 8f / 255f, message = "$mode at ($px, $py)")
            }
        }
    }

    @Test
    fun verticalUprightGlyphsAdvanceWithoutRotating() = svgRasterTest {
        fun pixels(orientation: String) = render("""
            <text x="20" y="1" font-size="6" writing-mode="vertical-rl" style="$orientation">AB</text>
        """).bitmap.toPixelMap()
        val actual = pixels("text-orientation: upright; direction: rtl")
        val legacy = listOf("0", "20deg", "-20deg", "360deg").map { pixels("glyph-orientation-vertical: $it") }
        val expected = render("""
            <text x="20" y="4" font-size="6" text-anchor="middle" dominant-baseline="central">A</text>
            <text x="20" y="10" font-size="6" text-anchor="middle" dominant-baseline="central">B</text>
        """).bitmap.toPixelMap()
        for (x in 0 until 40) for (y in 0 until 16) {
            assertEquals(expected[x, y], actual[x, y])
            for (rotation in legacy) assertEquals(expected[x, y], rotation[x, y])
        }
    }

    @Test
    fun legacyVerticalAnglesInvertUprightAndSidewaysGlyphs() = svgRasterTest {
        fun pixels(angle: Int) = render("""
            <text x="20" y="2" font-size="10" writing-mode="tb-rl"
                  glyph-orientation-vertical="${angle}deg">F</text>
        """).bitmap.toPixelMap()
        for ((angle, equivalent) in listOf(180 to -180, 270 to -90)) {
            val ordinary = pixels(angle - 180)
            val inverted = pixels(angle)
            val wrapped = pixels(equivalent)
            var changed = false
            var hasInk = false
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(inverted[x, y], wrapped[x, y])
                changed = changed || ordinary[x, y] != inverted[x, y]
                hasInk = hasInk || inverted[x, y].alpha > 0f
            }
            assertTrue(changed && hasInk, "angle=$angle")
        }
    }

    @Test
    fun mixedVerticalOrientationUsesUnicodeFallbacks() {
        assertTrue(isMixedVerticalUpright("A😀", 1))
        assertTrue(isMixedVerticalUpright("。", 0))
        assertEquals(false, isMixedVerticalUpright("（", 0))
        assertEquals(false, isMixedVerticalUpright("A", 0))
    }

    @Test
    fun mixedVerticalTextCombinesUprightAndSidewaysGlyphs() = svgRasterTest {
        val actual = render("""
            <text x="20" y="1" font-size="6" writing-mode="vertical-rl" style="text-orientation: upright">Ａ<tspan style="text-orientation: sideways">B</tspan></text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="20" y="1" font-size="6" writing-mode="vertical-rl" style="text-orientation: upright">Ａ</text>
            <text x="20" y="7" font-size="6" writing-mode="vertical-rl" style="text-orientation: sideways" dominant-baseline="alphabetic">B</text>
        """).bitmap.toPixelMap()
        assertTrue((0 until 40).any { x -> (7 until 16).any { y -> actual[x, y].alpha > 0f } })
        for (x in 0 until 40) for (y in 0 until 16) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun wordSpacingDistinguishesWordSeparatorsFromOtherSpaces() = svgRasterTest {
        for ((separator, advance) in listOf("&#32;" to 5, "&#160;" to 5, "&#x2009;" to 0, "&#x200B;" to 0)) {
            val actual = render("""
                <text x="2" y="12" font-size="8" font-family="monospace" word-spacing="5px">H${separator}H</text>
            """).bitmap.toPixelMap()
            val expected = render("""
                <text x="2" y="12" font-size="8" font-family="monospace">H$separator<tspan dx="$advance">H</tspan></text>
            """).bitmap.toPixelMap()
            assertTrue((7..23).any { x -> (4..12).any { y -> expected[x, y].alpha > 0f } }, separator)
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "$separator at ($x,$y)")
            }
        }
    }

    @Test
    fun fontKerningNoneOverridesLegacyKerning() = svgRasterTest {
        fun pixels(kerning: String) = render("""
            <text x="2" y="12" font-size="8" font-family="monospace" $kerning>HH</text>
        """).bitmap.toPixelMap()
        val expected = pixels("kerning='0'")
        val actual = pixels("kerning='5' style='font-kerning: NONE; font-kerning: invalid'")
        val legacy = pixels("kerning='5'")
        val reset = pixels("kerning='5' style='font-kerning: none; font: 8px monospace'")
        val cascaded = pixels("style='kerning: 5px; kerning: invalid'")
        assertTrue((2..24).any { x -> (4..12).any { y -> expected[x, y] != legacy[x, y] } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(legacy[x, y], reset[x, y])
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(legacy[x, y], cascaded[x, y])
    }

    @Test
    fun invalidSpacingDeclarationsKeepThePreviousValues() = svgRasterTest {
        fun pixels(spacing: String) = render("""
            <text x="2" y="12" font-size="8" font-family="monospace" $spacing>HH HH</text>
        """).bitmap.toPixelMap()
        val expected = pixels("letter-spacing='-1px' word-spacing='5px'")
        val actual = pixels("style='letter-spacing: -1px; word-spacing: 5px; letter-spacing: invalid; word-spacing: invalid'")
        val natural = pixels("")
        assertTrue((2..35).any { x -> (4..12).any { y -> expected[x, y] != natural[x, y] } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun uprightUnderlineFollowsTheVerticalColumn() = svgRasterTest {
        val actual = render("""
            <text x="20" y="1" font-size="6" writing-mode="vertical-rl" text-decoration="none"
                  style="text-orientation: upright; white-space: pre; text-decoration-line: underline; text-decoration-line: none overline">&#32;&#32;</text>
        """).bitmap.toPixelMap()
        assertTrue((17..19).any { x -> (2..11).all { y -> actual[x, y].alpha > 0f } })
        for (x in 21 until 40) for (y in 0 until 16) assertEquals(0f, actual[x, y].alpha)
    }

    @Test
    fun invertedSidewaysGlyphsKeepUnderlineOnTheSameSide() = svgRasterTest {
        fun pixels(angle: Int) = render("""
            <text x="20" y="1" font-size="10" writing-mode="tb-rl" text-decoration="underline"
                  glyph-orientation-vertical="${angle}deg" style="white-space: pre">&#32;&#32;</text>
        """).bitmap.toPixelMap()
        val expected = pixels(90)
        val actual = pixels(270)
        assertTrue((0 until 40).any { x -> (0 until 16).any { y -> expected[x, y].alpha > 0f } })
        for (x in 0 until 40) for (y in 0 until 16) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun sidewaysTextLengthPercentUsesViewportHeight() = svgRasterTest {
        for (mode in listOf("sideways-rl", "sideways-lr")) {
            fun pixels(length: String) = render("""
                <text x="20" y="8" font-size="6" writing-mode="$mode"
                      textLength="$length" lengthAdjust="spacingAndGlyphs" text-anchor="middle">AB</text>
            """).bitmap.toPixelMap()
            val actual = pixels("50%")
            val expected = pixels("8")
            val widthBased = pixels("20")
            assertTrue((0 until 40).any { x -> (0 until 16).any { y -> actual[x, y] != widthBased[x, y] } })
            for (x in 0 until 40) for (y in 0 until 16) assertEquals(expected[x, y], actual[x, y])
        }
    }

    @Test
    fun sidewaysTextContinuesAtThePhysicalPathEndpoint() = svgRasterTest {
        for (mode in listOf("sideways-rl", "sideways-lr")) {
            fun pixels(position: String) = render("""
                <text font-size="6" style="writing-mode: $mode"><textPath path="M2 8 H20">A</textPath><tspan $position>B</tspan></text>
            """).bitmap.toPixelMap()
            val actual = pixels("")
            val expected = pixels("x='20' y='8'")
            assertTrue((17..24).any { x -> (2..13).any { y -> actual[x, y].alpha > 0f } })
            for (x in 0 until 40) for (y in 0 until 16) assertEquals(expected[x, y], actual[x, y])
        }
    }

    @Test
    fun leadingZeroWidthSpacesDoNotCreateAnEmptyWrappedLine() {
        val content = "\u200B\u200BA\u200BB"
        for (overflowWrap in listOf(null, "anywhere")) {
            val lines = buildList {
                wrapSvgText(0, content.length, 1f, { false },
                    { svgTextBreakClass(content, it) }, { if (content[it] == '\u200B') 0f else 2f },
                    overflowWrap = overflowWrap,
                ) { first, after, _ -> add(content.substring(first, after).replace("\u200B", "")) }
            }
            assertEquals(listOf("A", "B"), lines)
        }
    }

    @Test
    fun zeroWidthSpaceOwnsBreakAfterACombiningMark() {
        val content = "A\u200B\u0301B"
        for (allowed in listOf(1, 2)) {
            val lines = buildList {
                wrapSvgText(0, content.length, 1f, { false }, svgTextBreakClassifier(content),
                    { if (it == 0 || it == 3) 1f else 0f }, allowsSpaceBreak = { it == allowed },
                ) { first, after, _ -> add(content.substring(first, after)) }
            }
            assertEquals(if (allowed == 1) listOf("A\u200B\u0301", "B") else listOf(content), lines)
        }
    }

    @Test
    fun zeroWidthSpaceWrapsBetweenLatinWords() = svgRasterTest {
        val actual = render("""
            <text x="2" y="5" font-size="6" inline-size="7"
                  style="line-height: 6px">A&#x200B;B</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="2" y="5" font-size="6">A<tspan x="2" y="11">B</tspan></text>
        """).bitmap.toPixelMap()
        for (x in 0 until 40) for (y in 0 until 16) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun circledBlackSquareNumbersWrapAsAlphabeticCharacters() {
        for (symbol in listOf('\u3248', '\u324F')) {
            for (expected in listOf(listOf("甲", "$symbol", "乙"), listOf("A${symbol}B"))) {
                val content = expected.joinToString("")
                val lines = buildList {
                    wrapSvgText(0, content.length, 1f, { false }, svgTextBreakClassifier(content), { 1f }) {
                        first, end, _ -> add(content.substring(first, end))
                    }
                }
                assertEquals(expected, lines, content)
            }
        }
    }

    @Test
    fun eastAsianSymbolsAllowOrdinaryWrapping() {
        val symbols = listOf(
            '〃', '〒', '〡', '〰', '〸', '〿', '㈠', '㊀', '㋿', '㍑', '\uFE30', '\uFE45', '\uFE4F',
            '\u2E80', '\u2EF3', '\u2F00', '\u2FFF', '\u31C0', '\u31EF',
        )
        for (symbol in symbols) for (wordBreak in listOf("normal", "keep-all")) {
            val content = "甲${symbol}乙"
            val lines = buildList {
                wrapSvgText(0, content.length, 1f, { false }, svgTextBreakClassifier(content), { 1f },
                    wordBreak = wordBreak,
                ) { first, end, _ -> add(content.substring(first, end)) }
            }
            val expected = if (wordBreak == "normal") listOf("甲", symbol.toString(), "乙") else listOf(content)
            assertEquals(expected, lines, "$wordBreak: $content")
        }
    }

    @Test
    fun verticalKanaRepeatMarkHalvesStayTogether() {
        val content = "カ\u3033\u3035キ"
        val lines = buildList {
            wrapSvgText(0, content.length, 1f, { false }, svgTextBreakClassifier(content), { 1f }) {
                first, end, _ -> add(content.substring(first, end))
            }
        }
        assertEquals(listOf("カ", "\u3033\u3035", "キ"), lines)
    }

    @Test
    fun kanaMarksAndPunctuationStayWithThePrecedingKana() {
        for (mark in listOf('\u3099', '\u309A', '\u309B', '\u309C', '\uFF9E', '\uFF9F', '゠', '・')) {
            val content = "カ${mark}キ"
            val lines = buildList {
                wrapSvgText(0, content.length, 1f, { false }, svgTextBreakClassifier(content),
                    { if (it == 1 && mark in '\u3099'..'\u309A') 0f else 1f },
                ) { first, end, _ -> add(content.substring(first, end)) }
            }
            assertEquals(listOf("カ$mark", "キ"), lines)
        }
    }

    @Test
    fun kanaWrapWithoutStartingALineWithSmallKanaOrAProlongedSoundMark() {
        for (expected in listOf(listOf("あ", "キャー", "ト"), listOf("ｱ", "ｷﾞｬｰ", "ﾄ"))) {
            val content = expected.joinToString("")
            val lines = buildList {
                wrapSvgText(0, content.length, 1f, { false },
                    { svgTextBreakClass(content, it) }, { 1f },
                ) { first, after, _ -> add(content.substring(first, after)) }
            }
            assertEquals(expected, lines)
        }
    }

    @Test
    fun lineBreakStrictnessTailorsSmallKanaAndIterationMarks() {
        // Adapted from WPT css/css-text/line-break/line-break-loose-011.xht and line-break-loose-014.xht.
        for (mark in listOf("ぁ", "ヮ", "ー", "ｬ", "ｰ", "ㇰ", "\uD82C\uDD32", "々", "ヽ")) {
            val content = "ア${mark}ア"
            for (mode in listOf("auto", "normal", "strict", "loose")) {
                val expected = if (mode == "loose") listOf("ア", mark, "ア") else listOf("ア$mark", "ア")
                assertEquals(expected, linesAtStrictness(content, mode, "ja"), "$mode: $content")
            }
        }
    }

    @Test
    fun lineBreakStrictnessAppliesToVerticalText() = svgRasterTest {
        fun pixels(text: String) = render("""
            <g xml:lang="ja" font-size="6" style="writing-mode:vertical-rl;text-orientation:upright;line-height:8px">
                $text
            </g>
        """).bitmap.toPixelMap()
        val expected = pixels("""<text x="30 22 14" y="2 2 2">アぁア</text>""")
        val actual = pixels("""<text x="30" y="2" inline-size="8" style="line-break:LOOSE">アぁア</text>""")
        assertTrue((18..25).any { x -> (0 until 8).any { y -> expected[x, y].alpha > .25f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "($x,$y)")
        }
    }

    @Test
    fun lineBreakStrictnessTailorsWaveDashByLanguage() {
        // Adapted from WPT css/css-text/line-break/line-break-normal-013.xht.
        for (language in listOf("ja-JP", "zh-Hant", "en", null)) for (mode in listOf("normal", "loose", "strict")) {
            val canBreak = mode != "strict" && language in listOf("ja-JP", "zh-Hant")
            for (mark in listOf("〜", "゠")) {
                val expected = if (canBreak) listOf("漢", mark, "字") else listOf("漢$mark", "字")
                assertEquals(expected, linesAtStrictness("漢${mark}字", mode, language), "$language $mode: $mark")
            }
        }
    }

    @Test
    fun lineBreakStrictnessTailorsCenteredPunctuationAndEllipsisPairs() {
        // Adapted from the WPT loose line-break cases for centered punctuation and inseparable pairs.
        for (mode in listOf("loose", "normal", "strict")) {
            // writing-system-line-break-002.html uses Japanese punctuation in a non-Japanese language tag.
            for ((language, cjk) in listOf(
                "ja" to true, "zh-Hans" to true, "en-hRkT" to true, "ko-Hani" to true, "zh-yue-Hant-HK" to true,
                "en" to false, "ja-Latn" to false, "zh-Latn" to false, "en-x-Jpan" to false, "zh-419" to true,
                "ja-1901" to true, "x-Jpan" to false,
            )) {
                val canBreak = mode == "loose" && cjk
                for (mark in listOf("・", "･", "！", "⁇", "；")) {
                    val expected = if (canBreak) listOf("漢", mark, "字") else listOf("漢$mark", "字")
                    assertEquals(expected, linesAtStrictness("漢${mark}字", mode, language), "$mode $language: $mark")
                }
            }
            for (mark in listOf("‥", "…", "⋯", "︙")) {
                val expected = if (mode == "loose") listOf("漢$mark", mark, "字") else listOf("漢$mark$mark", "字")
                assertEquals(expected, linesAtStrictness("漢$mark${mark}字", mode, "ja"), "$mode: $mark")
            }
        }
    }

    @Test
    fun inheritedXmlScriptControlsPunctuationWrapping() = svgRasterTest {
        // Adapted from WPT css/css-text/writing-system/writing-system-line-break-002.html.
        fun pixels(language: String, layout: String, content: String = "ア<tspan>？</tspan>") = render("""
            <g xml:lang="$language" style="line-break:loose;writing-mode:vertical-rl;text-orientation:upright;line-height:8px">
                <text x="30" y="2" font-size="6" $layout>$content</text>
            </g>
        """).bitmap.toPixelMap()
        val wrap = pixels("en-Hrkt", "", "ア<tspan x='22' y='2'>？</tspan>")
        val noWrap = pixels("ja-Latn", "")
        assertTrue((18..25).any { x -> (0 until 16).any { y -> wrap[x, y].alpha > 0f } })
        for ((language, expected) in listOf("en-Hrkt" to wrap, "ja-Latn" to noWrap)) {
            val actual = pixels(language, "inline-size='8'")
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(expected[x, y].alpha, actual[x, y].alpha, .025f, "$language ($x,$y)")
            }
        }
    }

    @Test
    fun lineBreakStrictnessTailorsEastAsianPrefixesAndSuffixes() {
        // Adapted from WPT line-break-loose-017a.xht, line-break-loose-017b.xht and line-break-loose-018.xht.
        for (mode in listOf("loose", "normal", "strict")) for (language in listOf("zh-Hans", "ja", "en", null)) {
            val separatesAffixes = mode == "loose" && language in listOf("zh-Hans", "ja")
            for (prefix in "¤±€№﹩＄￡￥￦") {
                val expected = if (separatesAffixes) listOf("漢", "$prefix", "字") else listOf("漢", "${prefix}字")
                assertEquals(expected, linesAtStrictness("漢${prefix}字", mode, language), "$mode $language: $prefix")
            }
            for (suffix in "°‰′″‵℃℉﹪％￠") {
                val expected = if (separatesAffixes) listOf("漢", "$suffix", "字") else listOf("漢$suffix", "字")
                assertEquals(expected, linesAtStrictness("漢${suffix}字", mode, language), "$mode $language: $suffix")
            }
        }
    }

    @Test
    fun lineBreakStrictnessTailorsHyphensAfterIdeographicCharacters() {
        // Adapted from WPT line-break-loose-hyphens-001.html through -003.html.
        for (hyphen in listOf('‐', '–')) for (mode in listOf("loose", "normal", "strict")) {
            for ((preceding, wordBreak, canSeparate) in listOf(
                Triple("文", "normal", true), Triple("𠀀", "normal", true), Triple("Ａ", "normal", true),
                Triple("a", "normal", false), Triple("a", "break-all", true), Triple("가", "normal", false),
            )) {
                val content = "$preceding$hyphen"
                val expected = if (mode == "loose" && canSeparate) listOf(preceding, "$hyphen") else listOf(content)
                assertEquals(expected, linesAtStrictness(content, mode, null, wordBreak), "$mode $wordBreak: $content")
            }
            val glued = "文‑"
            assertEquals(listOf(glued), linesAtStrictness(glued, mode, null), mode)
        }
    }

    @Test
    fun looseHyphenBreakMovesTheGlyphToTheNextVerticalColumn() = svgRasterTest {
        fun pixels(content: String, attributes: String = "") = render("""
            <text x="30" y="2" font-size="6" $attributes
                  writing-mode="vertical-rl" text-orientation="upright" line-height="8px">$content</text>
        """).bitmap.toPixelMap()
        for (hyphen in listOf('‐', '–')) {
            val content = "文<tspan fill='red'>$hyphen</tspan>"
            val loose = pixels(content, "inline-size='8' style='line-break:loose'")
            val strict = pixels(content, "inline-size='8' style='line-break:strict'")
            fun redColumns(pixel: (Int, Int) -> Color) = (0 until 40).filter { x ->
                (0 until 16).any { y -> pixel(x, y).let { it.red > .75f && it.alpha > 0f } }
            }
            val looseColumns = redColumns { x, y -> loose[x, y] }
            val strictColumns = redColumns { x, y -> strict[x, y] }
            assertTrue(looseColumns.isNotEmpty() && looseColumns.all { it in 18..25 }, "loose $hyphen: $looseColumns")
            assertTrue(strictColumns.isNotEmpty() && strictColumns.all { it in 26..33 }, "strict $hyphen: $strictColumns")
        }
    }

    private fun linesAtStrictness(content: String, mode: String, language: String?, wordBreak: String = "normal"): List<String> = buildList {
        val style = SvgStyle(mapOf("line-break" to mode, "word-break" to wordBreak), null, language)
        wrapSvgText(0, content.length, 1f, { false }, svgTextBreakClassifier(content),
            { if (content[it].isLowSurrogate()) 0f else 1f }, styleAt = { style },
            looseHyphenBreak = { before, after, treatAsIdeographic ->
                svgAllowsLooseHyphenBreak(content, before, after, treatAsIdeographic)
            },
        ) { first, after, _ -> add(content.substring(first, after)) }
    }

    @Test
    fun decomposedHangulWrapsAtShapedSyllableBoundaries() {
        val content = "한글문자"
        val offsets = intArrayOf(0, 3, 6, 9, content.length)
        val lines = buildList {
            wrapSvgText(0, offsets.lastIndex, 2f, { false },
                { svgTextBreakClass(content, offsets[it]) }, { 1f },
            ) { first, after, _ -> add(content.substring(offsets[first], offsets[after])) }
        }
        assertEquals(listOf("한글", "문자"), lines)
    }

    @Test
    fun hangulSyllablesWrapWithoutSpaces() {
        val content = "한글문자"
        val lines = buildList {
            wrapSvgText(0, content.length, 2f, { false },
                { svgTextBreakClass(content, it) }, { 1f },
            ) { first, after, _ -> add(content.substring(first, after)) }
        }
        assertEquals(listOf("한글", "문자"), lines)
    }

    @Test
    fun keepAllRetainsEastAsianWordsAcrossInlineSizeOverflow() {
        val content = "한국 日本\u200B中文"
        val lines = buildList {
            wrapSvgText(0, content.length, 1f, { content[it] == ' ' },
                { svgTextBreakClass(content, it) }, { if (content[it] == '\u200B') 0f else 1f },
                wordBreak = "keep-all",
            ) { first, after, _ -> add(content.substring(first, after).trimEnd('\u200B')) }
        }
        assertEquals(listOf("한국", "日本", "中文"), lines)
    }

    @Test
    fun overflowWrapPrefersAnExistingSpaceBeforeBreakingAWord() = svgRasterTest {
        val declarations = listOf(
            "overflow-wrap: ANYWHERE; word-wrap: invalid",
            "overflow-wrap: break-word",
            "overflow-wrap: normal; word-wrap: break-word",
            "word-break: break-word; word-break: invalid",
        )
        for (style in declarations) {
            val actual = render("""
                <text x="2" y="5" font-size="6" inline-size="9" style="$style; line-height: 5px">A BCD</text>
            """).bitmap.toPixelMap()
            val expected = render("""
                <text x="2" y="5" font-size="6">A<tspan x="2" y="10">BC</tspan><tspan x="2" y="15">D</tspan></text>
            """).bitmap.toPixelMap()
            for (x in 0 until 40) for (y in 0 until 16) assertEquals(expected[x, y], actual[x, y])
        }
    }

    @Test
    fun overflowWrapBacktracksBeforeANonbreakingGroup() {
        for ((text, expected) in listOf(
            "AB\u00A0C" to listOf("A", "B\u00A0C"),
            "甲乙\u202F丙" to listOf("甲", "乙\u202F丙"),
            "A1\u202F2" to listOf("A", "1\u202F2"),
        )) {
            val lines = buildList {
                wrapSvgText(0, text.length, 2f, { false }, svgTextBreakClassifier(text),
                    { 1f }, overflowWrap = "anywhere",
                ) { first, after, _ -> add(text.substring(first, after)) }
            }
            assertEquals(expected, lines, text)
        }
    }

    @Test
    fun breakAllWrapsLatinLettersWithoutSpaces() = svgRasterTest {
        val actual = render("""
            <text x="2" y="5" font-size="6" inline-size="5"
                  style="word-break: break-all; line-height: 6px">AB</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="2" y="5" font-size="6">A<tspan x="2" y="11">B</tspan></text>
        """).bitmap.toPixelMap()
        for (x in 0 until 40) for (y in 0 until 16) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun breakAllKeepsAsciiBracketsWithTheirContents() {
        val text = "A(B)C"
        val lines = buildList {
            wrapSvgText(0, text.length, 1f, { false }, { svgTextBreakClass(text, it) },
                { 1f }, wordBreak = "break-all",
            ) { first, after, _ -> add(text.substring(first, after)) }
        }
        assertEquals(listOf("A", "(B)", "C"), lines)
    }

    @Test
    fun normalWrapBreaksBetweenCjkAndAsciiWordsOrNumbers() {
        for (token in listOf("AB", "12")) {
            val text = "中${token}文"
            val lines = buildList {
                wrapSvgText(0, text.length, 1f, { false }, { svgTextBreakClass(text, it) },
                    { 1f },
                ) { first, after, _ -> add(text.substring(first, after)) }
            }
            assertEquals(listOf("中", token, "文"), lines)
        }
    }

    @Test
    fun fullwidthLettersAndDigitsWrapLikeCjkCharacters() {
        val text = "中Ａ９ｚ文"
        val lines = buildList {
            wrapSvgText(0, text.length, 2f, { false }, { svgTextBreakClass(text, it) },
                { 1f },
            ) { first, after, _ -> add(text.substring(first, after)) }
        }
        assertEquals(listOf("中Ａ", "９ｚ", "文"), lines)
    }

    @Test
    fun ideographicSpaceAllowsABreakAndRemainsInTheLine() {
        val text = "中\u3000文"
        val lines = buildList {
            wrapSvgText(0, text.length, 2f, { false }, { svgTextBreakClass(text, it) },
                { 1f },
            ) { first, after, _ -> add(text.substring(first, after)) }
        }
        assertEquals(listOf("中\u3000", "文"), lines)
    }

    @Test
    fun narrowLinesKeepNonbreakingClustersTogether() {
        for (separator in listOf('\u00A0', '\u180E', '\u2007', '\u200D', '\u2011', '\u202F', '\u2060', '\uFEFF')) {
            val text = "A${separator}BC"
            for ((wordBreak, overflowWrap) in listOf("break-all" to null, null to "anywhere")) {
                val lines = buildList {
                    wrapSvgText(0, text.length, 1f, { false }, { svgTextBreakClass(text, it) },
                        { 1f }, wordBreak = wordBreak, overflowWrap = overflowWrap,
                    ) { first, after, _ -> add(text.substring(first, after)) }
                }
                assertEquals(listOf("A${separator}B", "C"), lines)
            }
        }
    }

    @Test
    fun spanningDiacriticsKeepBothBaseLettersOnTheSameLine() = svgRasterTest {
        for (rule in listOf("word-break:break-all", "overflow-wrap:anywhere")) {
            val actual = render("""
                <text x="2" y="5" font-family="monospace" font-size="6" inline-size="8"
                      style="line-height:8px;$rule"><tspan fill="#f00">Z</tspan><tspan fill="#0f0">A&#x361;&#x301;</tspan><tspan fill="#00f">B</tspan></text>
            """).bitmap.toPixelMap()
            fun hasInk(rows: IntRange, channel: (Color) -> Float) = rows.any { y ->
                (0 until 40).any { x -> actual[x, y].let { it.alpha > .25f && channel(it) > .75f } }
            }
            assertTrue(hasInk(0..5) { it.red }, "$rule leading letter")
            assertTrue(!hasInk(0..5) { maxOf(it.green, it.blue) }, "$rule split marked letters")
            assertTrue(hasInk(8..13) { it.green }, "$rule first marked letter")
            assertTrue(hasInk(8..13) { it.blue }, "$rule second marked letter")
        }
    }

    @Test
    fun spanningMarksForbidTheNextBreakWithOrWithoutShaperClustering() {
        for (mark in listOf("\u035C", "\u1AEB", "\u1DCD", "\u1DFC", "\uFE20", "\uFE2E", "\uD804\uDC7F", "\uD81B\uDFE4")) {
            val content = "ZA${mark}B"
            for (clustered in listOf(true, false)) {
                val offsets = if (clustered) listOf(0, 1, 2 + mark.length, content.length)
                    else listOf(0, 1, 2, 2 + mark.length, content.length)
                val classify = svgTextBreakClassifier(content)
                val lines = buildList {
                    wrapSvgText(0, offsets.lastIndex, 2f, { false }, { classify(offsets[it]) },
                        { if (offsets[it] == 2) 0f else 1f }, overflowWrap = "anywhere",
                        allowsBoundaryBreak = { allowsSvgBreakAtPieceBoundary(content, offsets[it]) },
                    ) { first, after, _ -> add(content.substring(offsets[first], offsets[after])) }
                }
                assertEquals(listOf("Z", "A${mark}B"), lines, "clustered=$clustered, mark=$mark")
            }
        }
    }

    @Test
    fun preservedNewlineResolvesUnitlessLineHeightAgainstSpanFontSize() = svgRasterTest {
        val actual = render("""
            <text x="2" y="5" font-size="12" style="white-space: pre"><tspan font-size="6" style="line-height: 1">A&#10;B</tspan></text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="2" y="5" font-size="6">A<tspan x="2" y="11">B</tspan></text>
        """).bitmap.toPixelMap()
        for (x in 0 until 40) for (y in 0 until 16) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun inheritedPercentageLineHeightUsesTheDeclaringFontSize() = svgRasterTest {
        val actual = render("""
            <text x="2" y="5" font-size="12" style="white-space: pre; line-height: 50%"><tspan font-size="6">A&#10;B</tspan></text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="2" y="5" font-size="6">A<tspan x="2" y="11">B</tspan></text>
        """).bitmap.toPixelMap()
        for (x in 0 until 40) for (y in 0 until 16) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun computedLineHeightControlsHorizontalAndVerticalLineAdvancement() = svgRasterTest {
        for (mode in listOf("horizontal-tb", "vertical-lr")) {
            val vertical = mode == "vertical-lr"
            val position = if (vertical) "x='12' y='1'" else "x='2' y='5'"
            for ((declarations, advance) in listOf(
                "line-height: calc(3 / 2)" to 9,
                "line-height: min(50%, .75em)" to 6,
                "line-height: 8px; line-height: calc(1 + 1px)" to 8,
                "line-height: 8px; line-height: max(-2, -1)" to 0,
            )) {
                val actual = render("""
                    <text $position font-size="12" style="writing-mode:$mode; text-orientation:upright; white-space:pre; $declarations"><tspan font-size="6">A&#10;B</tspan></text>
                """).bitmap.toPixelMap()
                val xPositions = if (vertical) "12 ${12 + advance}" else "2 2"
                val yPositions = if (vertical) "1 1" else "5 ${5 + advance}"
                val expected = render("""
                    <text x="$xPositions" y="$yPositions" font-size="6" style="writing-mode:$mode; text-orientation:upright">AB</text>
                """).bitmap.toPixelMap()
                for (y in 0 until 16) for (x in 0 until 40) {
                    assertEquals(expected[x, y], actual[x, y], "$mode, $declarations, ($x,$y)")
                }
            }
        }
    }

    @Test
    fun unicodeHyphenAllowsWrappingBetweenNumbers() {
        val content = "1‐2"
        val lines = buildList {
            wrapSvgText(0, content.length, 2f, { false }, svgTextBreakClassifier(content), { 1f }) {
                first, after, _ -> add(content.substring(first, after))
            }
        }
        assertEquals(listOf("1‐", "2"), lines)
    }

    @Test
    fun hebrewMaqafAllowsBreakingBetweenHebrewLetters() {
        for (hyphen in listOf('־', '-', '\u2010')) for ((content, expected) in listOf(
            "א${hyphen}ב" to listOf("א$hyphen", "ב"),
            "א\u05B7${hyphen}ב" to listOf("א\u05B7$hyphen", "ב"),
            "א${hyphen}B" to listOf("א${hyphen}B"),
            "א\u05B7${hyphen}B" to listOf("א\u05B7${hyphen}B"),
            "${hyphen}אב" to listOf("${hyphen}אב"),
        )) {
            val lines = buildList {
                wrapSvgText(0, content.length, 2f, { false }, svgTextBreakClassifier(content),
                    { if (content[it] == '\u05B7') 0f else 1f },
                ) { first, after, _ -> add(content.substring(first, after)) }
            }
            assertEquals(expected, lines, content)
        }
    }

    @Test
    fun armenianAndTibetanMarksRespectTheirBreakClasses() {
        for ((content, expected) in listOf(
            "ա֊բ" to listOf("ա֊", "բ"),
            "ཀ་ཁ" to listOf("ཀ་", "ཁ"),
            "ཀ༈ཁ" to listOf("ཀ༈ཁ"),
            "ཀ༌ཁ" to listOf("ཀ༌ཁ"),
            "ཀ༒ཁ" to listOf("ཀ༒ཁ"),
            "ཀ།ཁ" to listOf("ཀ།", "ཁ"),
            "ཀ༑ཁ" to listOf("ཀ༑", "ཁ"),
            "ཀ༔ཁ" to listOf("ཀ༔", "ཁ"),
        )) {
            val lines = buildList {
                wrapSvgText(0, content.length, 1f, { false }, svgTextBreakClassifier(content),
                    { 1f }, overflowWrap = "anywhere",
                ) { first, after, _ -> add(content.substring(first, after)) }
            }
            assertEquals(expected, lines, content)
        }
    }

    @Test
    fun tangutAllowsOrdinaryWrappingAndKeepsIterationMarksAttached() {
        val tangut = "\uD81C\uDC00"
        val iteration = "\uD81B\uDFE0"
        val khitan = "\uD822\uDF00"
        val filler = "\uD81B\uDFE4"
        for ((expected, overflowWrap) in listOf(
            listOf(tangut, tangut) to null,
            listOf(tangut + iteration, tangut) to null,
            listOf(khitan + khitan) to null,
            listOf(khitan + filler + khitan) to "anywhere",
        )) {
            val content = expected.joinToString("")
            val lines = buildList {
                wrapSvgText(0, content.length, 1f, { false }, svgTextBreakClassifier(content),
                    { if (content[it].isLowSurrogate()) 0f else 1f }, overflowWrap = overflowWrap,
                ) { first, after, _ -> add(content.substring(first, after)) }
            }
            assertEquals(expected, lines, content)
        }
    }

    @Test
    fun nushuWrapsBetweenCharactersUnlessKeepAllIsSet() {
        val first = "\uD82C\uDD70"
        val second = "\uD82C\uDEFB"
        val content = first + second
        for (wordBreak in listOf("normal", "keep-all")) {
            val lines = buildList {
                wrapSvgText(0, content.length, 1f, { false }, svgTextBreakClassifier(content),
                    { if (content[it].isLowSurrogate()) 0f else 1f }, wordBreak = wordBreak,
                ) { start, after, _ -> add(content.substring(start, after)) }
            }
            assertEquals(if (wordBreak == "normal") listOf(first, second) else listOf(content), lines)
        }
    }

    @Test
    fun supplementaryKanaWrapWithoutStartingALineWithSmallKana() {
        val regular = "\uD82C\uDC00"
        val small = "\uD82C\uDD32"
        val content = regular + small + regular
        val lines = buildList {
            wrapSvgText(0, content.length, 1f, { false }, svgTextBreakClassifier(content),
                { if (content[it].isLowSurrogate()) 0f else 1f },
            ) { first, after, _ -> add(content.substring(first, after)) }
        }
        assertEquals(listOf(regular + small, regular), lines)
    }

    @Test
    fun supplementaryIdeographicMarksStayWithTheirBase() {
        for (mark in listOf("\uD81B\uDFE2", "\uD81B\uDFE3", "\uD81B\uDFF0", "\uD81B\uDFF2")) {
            val content = "漢${mark}字"
            val lines = buildList {
                wrapSvgText(0, content.length, 1f, { false }, svgTextBreakClassifier(content),
                    { if (content[it].isLowSurrogate()) 0f else 1f }, overflowWrap = "anywhere",
                ) { first, after, _ -> add(content.substring(first, after)) }
            }
            assertEquals(listOf("漢$mark", "字"), lines, content)
        }
    }

    @Test
    fun yangqinRhythmSignsWrapLikeIdeographs() {
        val sign = "\uD81B\uDFF4"
        val content = "漢${sign}字"
        val lines = buildList {
            wrapSvgText(0, content.length, 1f, { false }, svgTextBreakClassifier(content),
                { if (content[it].isLowSurrogate()) 0f else 1f },
            ) { first, after, _ -> add(content.substring(first, after)) }
        }
        assertEquals(listOf("漢", sign, "字"), lines)
    }

    @Test
    fun cssBoxDecorationsDoNotAffectSvgTextOrSpans() = svgRasterTest {
        // Adapted from WPT svg/text/no-background.svg and no-margin-border-padding.svg.
        val actual = render("""
            <text x="2" y="11" font-size="8" style="background:red;border:2px solid red;padding:3px">
                A<tspan style="background:blue;border:2px solid blue;padding:3px;margin-right:5px">B</tspan>C
            </text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="2" y="11" font-size="8">A<tspan>B</tspan>C</text>
        """).bitmap.toPixelMap()
        assertTrue((2..20).any { x -> (3..11).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until actual.height) for (x in 0 until actual.width) {
            assertEquals(expected[x, y], actual[x, y], "at ($x, $y)")
        }
    }

    @Test
    fun cjkExtensionJWrapsNormallyBetweenIdeographs() {
        val first = "\uD888\uDFB0"
        val last = "\uD88D\uDC79"
        val content = first + last
        for (wordBreak in listOf("normal", "keep-all")) {
            val lines = buildList {
                wrapSvgText(0, content.length, 1f, { false }, svgTextBreakClassifier(content),
                    { if (content[it].isLowSurrogate()) 0f else 1f }, wordBreak = wordBreak,
                ) { start, end, _ -> add(content.substring(start, end)) }
            }
            assertEquals(if (wordBreak == "normal") listOf(first, last) else listOf(content), lines, wordBreak)
        }
    }

    @Test
    fun supplementaryCharactersStayIntactDuringWrapping() {
        for (content in listOf("𠀀𠀁", "😀😁")) {
            val lines = buildList {
                wrapSvgText(0, content.length, 0.5f, { false }, svgTextBreakClassifier(content),
                    { if (content[it].isLowSurrogate()) 0f else 1f }, overflowWrap = "anywhere",
                ) { first, after, _ -> add(content.substring(first, after)) }
            }
            assertEquals(listOf(content.substring(0, 2), content.substring(2)), lines)
        }
    }

    @Test
    fun normalWrappingBreaksBetweenEmoticonsAndKeepsSkinToneModifiers() {
        val content = "😀🙋🏽😁"
        for (wordBreak in listOf("normal", "keep-all")) {
            val lines = buildList {
                wrapSvgText(0, content.length, 1f, { false }, svgTextBreakClassifier(content),
                    { if (it == 0 || it == 2 || it == 6) 1f else 0f }, wordBreak = wordBreak,
                ) { first, after, _ -> add(content.substring(first, after)) }
            }
            assertEquals(listOf("😀", "🙋🏽", "😁"), lines, wordBreak)
        }
    }

    @Test
    fun keepAllPreservesHanRunsOnBothSidesOfAnEmoticon() {
        val content = "漢字😀漢字"
        val lines = buildList {
            wrapSvgText(0, content.length, 1f, { false }, svgTextBreakClassifier(content),
                { if (content[it].isLowSurrogate()) 0f else 1f }, wordBreak = "keep-all",
            ) { first, after, _ -> add(content.substring(first, after)) }
        }
        assertEquals(listOf("漢字", "😀", "漢字"), lines)
    }

    @Test
    fun pairedPunctuationStaysWithAdjacentText() {
        for ((content, expected) in listOf(
            "ｱ｢ｲ" to listOf("ｱ", "｢ｲ"),
            "甲⟦乙" to listOf("甲", "⟦乙"),
            "甲⟧乙" to listOf("甲⟧", "乙"),
            "甲⟨乙" to listOf("甲", "⟨乙"),
            "甲⟩乙" to listOf("甲⟩", "乙"),
            "甲⟪乙" to listOf("甲", "⟪乙"),
            "甲⟫乙" to listOf("甲⟫", "乙"),
            "甲⟬乙" to listOf("甲", "⟬乙"),
            "甲⟭乙" to listOf("甲⟭", "乙"),
            "甲⟮乙" to listOf("甲", "⟮乙"),
            "甲⟯乙" to listOf("甲⟯", "乙"),
            "甲\uFE35乙" to listOf("甲", "\uFE35乙"),
            "甲\uFE36乙" to listOf("甲\uFE36", "乙"),
            "甲\uFE43乙" to listOf("甲", "\uFE43乙"),
            "甲\uFE44乙" to listOf("甲\uFE44", "乙"),
            "甲\u301D乙" to listOf("甲", "\u301D乙"),
            "甲\u301E乙" to listOf("甲\u301E", "乙"),
            "甲\u301F乙" to listOf("甲\u301F", "乙"),
            "甲\uFE17乙" to listOf("甲", "\uFE17乙"),
            "甲\uFE18乙" to listOf("甲\uFE18", "乙"),
            "甲\uFE47乙" to listOf("甲", "\uFE47乙"),
            "甲\uFE48乙" to listOf("甲\uFE48", "乙"),
            "ｱ｣ｲ" to listOf("ｱ｣", "ｲ"),
            "ｱ｡ｲ" to listOf("ｱ｡", "ｲ"),
            "ｱ､ｲ" to listOf("ｱ､", "ｲ"),
            "ｱ･ｲ" to listOf("ｱ･", "ｲ"),
        )) {
            val lines = buildList {
                wrapSvgText(0, content.length, 1f, { false },
                    { svgTextBreakClass(content, it) }, { 1f }, overflowWrap = "anywhere",
                ) { first, after, _ -> add(content.substring(first, after)) }
            }
            assertEquals(expected, lines, content)
        }
    }

    @Test
    fun visibleHyphensStayAtTheEndOfWrappedLines() = svgRasterTest {
        val content = "A-B"
        val lines = buildList {
            wrapSvgText(0, content.length, 1f, { false },
                { svgTextBreakClass(content, it) }, { 1f }, overflowWrap = "anywhere",
            ) { first, after, _ -> add(content.substring(first, after)) }
        }
        assertEquals(listOf("A-", "B"), lines)
        for (hyphen in listOf('-', '\u2010', '\u2012', '\u2013', '\u2027')) {
            val actual = render("""
                <text x="2" y="5" font-size="6" inline-size="7" style="line-height: 6px">A${hyphen}B</text>
            """).bitmap.toPixelMap()
            val expected = render("""
                <text x="2" y="5" font-size="6">A$hyphen<tspan x="2" y="11">B</tspan></text>
            """).bitmap.toPixelMap()
            for (x in 0 until 40) for (y in 0 until 16) assertEquals(expected[x, y], actual[x, y])
        }
        val negative = render("""
            <text x="2" y="5" font-size="6" inline-size="2" style="line-height: 6px">-7</text>
        """).bitmap.toPixelMap()
        val unwrapped = render("""<text x="2" y="5" font-size="6">-7</text>""").bitmap.toPixelMap()
        for (x in 0 until 40) for (y in 0 until 16) assertEquals(unwrapped[x, y], negative[x, y])
    }

    @Test
    fun unicodeLineAndParagraphSeparatorsForceNewLines() = svgRasterTest {
        val expected = render("""
            <text x="2" y="5" font-size="6">A<tspan x="2" y="10">B</tspan><tspan x="2" y="15">C</tspan></text>
        """).bitmap.toPixelMap()
        for (mode in listOf("normal", "nowrap", "pre", "pre-wrap", "pre-line", "break-spaces")) {
            val actual = render("""
                <text x="2" y="5" font-size="6" style="line-height: 5px; white-space: $mode">A&#x2028;B&#x2029;C</text>
            """).bitmap.toPixelMap()
            for (x in 0 until 40) for (y in 0 until 16) assertEquals(expected[x, y], actual[x, y], "$mode ($x,$y)")
        }
    }

    @Test
    fun leadingPreservedNewlineAdvancesFromTheInitialPosition() = svgRasterTest {
        val actual = render("""
            <text x="2" y="5" font-size="6" style="white-space: pre; line-height: 5px">&#10;A</text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="2" y="10" font-size="6">A</text>
        """).bitmap.toPixelMap()
        for (x in 0 until 40) for (y in 0 until 16) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun firstLetterStylesNestedTextWithoutConsumingPositions() = svgRasterTest {
        // Adapted from WPT svg/text/reftests/first-letter.svg.
        val actual = render("""
            <style>
                #body > text.lead::first-letter { fill: blue; font-size: 1.25em; }
                text:first-letter { fill: green !important; }
            </style>
            <g id="body">
                <text class="lead" x="1 8 15" y="12" font-size="8" fill="red">
                    <tspan display="none">X</tspan><tspan>A&#x301;BB</tspan>
                </text>
            </g>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="1 8 15" y="12" font-size="8" fill="red"><tspan fill="green" font-size="10">A&#x301;</tspan>BB</text>
        """).bitmap.toPixelMap()
        assertTrue((0 until 8).any { x -> (0 until 16).any { y -> actual[x, y].green > .4f && actual[x, y].alpha > .5f } })
        assertTrue((15 until 30).any { x -> (0 until 16).any { y -> actual[x, y].red > .9f && actual[x, y].alpha > .5f } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "($x,$y)")
    }

    @Test
    fun firstLetterIncludesPunctuationAndStopsAtAnEmptyFirstLine() = svgRasterTest {
        fun pixels(text: String) = render(text).bitmap.toPixelMap()
        val style = "<style>text::first-letter { fill: green } text::first-letter + text { fill: blue }</style>"
        val actual = pixels("""
            $style
            <text x="1" y="6" font-size="6">“ A”B</text>
            <text x="1" y="7" style="white-space: pre; line-height: 7px" font-size="6">&#10;C</text>
        """)
        val expected = pixels("""
            <text x="1" y="6" font-size="6"><tspan fill="green">“ A”</tspan>B</text>
            <text x="1" y="14" font-size="6">C</text>
        """)
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "($x,$y)")
    }

    @Test
    fun automaticWrapIncludesInlineLineHeight() = svgRasterTest {
        val actual = render("""
            <text font-size="6" inline-size="5" style="line-height: 1"><tspan x="2" y="5" style="line-height: 1.5">A B</tspan></text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="2" y="5" font-size="6">A<tspan x="2" y="14">B</tspan></text>
        """).bitmap.toPixelMap()
        for (x in 0 until 40) for (y in 0 until 16) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun wrapsWithoutChargingTheLineForItsTrailingLetterSpacing() = svgRasterTest {
        for (mode in listOf("horizontal-tb", "vertical-rl", "vertical-lr")) {
            val horizontal = mode == "horizontal-tb"
            for ((spacing, width) in if (horizontal) listOf(3 to 10, -1 to 6) else listOf(3 to 14, -1 to 12)) {
                fun pixels(content: String, length: String = "") = render("""
                    <text x="20" y="7" font-size="5" font-family="monospace" text-anchor="middle"
                          writing-mode="$mode" text-orientation="upright" inline-size="$width" $length
                          style="white-space: pre-wrap; word-break: break-all; line-height: 7px; letter-spacing: ${spacing}px">$content</text>
                """).bitmap.toPixelMap()
                val actual = pixels("ABCD", "textLength='30' lengthAdjust='spacingAndGlyphs'")
                val expected = pixels("AB&#10;CD")
                assertTrue((0 until 40).any { x -> (0 until 16).any { y -> expected[x, y].alpha > .5f } })
                for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "$mode, $spacing ($x,$y)")
            }
        }
    }

    @Test
    fun wrappedKerningOnlySeparatesGlyphsOnTheSameLine() = svgRasterTest {
        for (mode in listOf("horizontal-tb", "vertical-rl", "vertical-lr")) {
            val pairWidth = if (mode == "horizontal-tb") 6 else 10
            for (kerning in listOf(3, -2)) {
                val width = pairWidth + kerning + 1
                fun pixels(content: String, breaks: String) = render("""
                    <text x="20" y="7" font-size="5" font-family="monospace" text-anchor="middle"
                          writing-mode="$mode" text-orientation="upright" inline-size="$width"
                          style="white-space:pre-line;line-height:7px;letter-spacing:1px;kerning:${kerning}px;$breaks">$content</text>
                """).bitmap.toPixelMap()
                val expected = pixels("AB&#10;CD", "")
                for (breaks in listOf("word-break:break-all", "overflow-wrap:anywhere", "line-break:anywhere")) {
                    val actual = pixels("ABCD", breaks)
                    for (y in 0 until 16) for (x in 0 until 40) {
                        assertEquals(expected[x, y], actual[x, y], "$mode $kerning $breaks ($x,$y)")
                    }
                }
            }
        }
    }

    @Test
    fun fixedLineHeightKeepsCentrallyAlignedMixedSizesOnTheLineGrid() = svgRasterTest {
        val actual = render("""
            <text x="2" y="5" font-size="6" dominant-baseline="central" inline-size="5"
                  style="line-height: 7px">A <tspan font-size="12">B</tspan></text>
        """).bitmap.toPixelMap()
        val expected = render("""
            <text x="2" y="5" font-size="6" dominant-baseline="central">A<tspan x="2" y="12" font-size="12">B</tspan></text>
        """).bitmap.toPixelMap()
        assertTrue((2..10).any { x -> (10..15).any { y -> expected[x, y].alpha > .5f } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "($x,$y)")
    }

    @Test
    fun zeroHeightLargeInlineDoesNotExpandWrappedBaselineSpacing() = svgRasterTest {
        // Adapted from WPT svg/text/text-inline-size-006.svg.
        val expected = render("""
            <text x="2" y="5" font-size="6">A<tspan x="2" y="12.5" font-size="12">B</tspan></text>
        """).bitmap.toPixelMap()
        fun wrapped(lineHeight: String) = render("""
            <g style="line-height: 1.25" font-size="8">
                <text x="2" y="5" font-size="6" inline-size="6">A <tspan style="font-size: 2em; $lineHeight">B</tspan></text>
            </g>
        """).bitmap.toPixelMap()
        val actual = wrapped("line-height: 0")
        val expanded = wrapped("")
        assertTrue((0 until 10).any { x -> (9 until 16).any { y -> actual[x, y] != expanded[x, y] } })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun objectBoundingBoxOffsetUsesEachAxisOfTheSourceBounds() = svgRasterTest {
        // Adapted from W3C SVG 1.1 filters-offset-02-b.
        fun pixels(subregion: String) = render("""
            <filter id="offset" x="-100%" y="0%" width="200%" height="200%" primitiveUnits="objectBoundingBox">
                <feFlood x="0%" y="0%" width="100%" height="100%" flood-color="lime"/>
                <feOffset $subregion dx="-.5" dy=".5"/>
            </filter>
            <rect x="14" y="2" width="12" height="8" filter="url(#offset)"/>
        """).bitmap.toPixelMap()
        val cases = listOf(
            "x='-100%' y='0%' width='200%' height='200%'" to "<rect x='8' y='6' width='12' height='8' fill='lime'/>",
            "" to "<rect x='14' y='6' width='6' height='4' fill='lime'/>",
        )
        for ((subregion, reference) in cases) {
            val expected = render(reference).bitmap.toPixelMap()
            val actual = pixels(subregion)
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(expected[x, y], actual[x, y], "subregion=$subregion pixel=($x,$y)")
            }
        }
    }

    @Test
    fun filterRegionsUseXmlGeometryAndDefaultMissingCoordinates() = svgRasterTest {
        val actual = render("""
            <style>filter, feFlood { x: 0; y: 0; width: 1px; height: 1px; }</style>
            <filter id="region" x="50%"><feFlood flood-color="lime"/></filter>
            <rect x="10" y="4" width="10" height="10" filter="url(#region)"/>
        """).bitmap.toPixelMap()
        val expected = render("""<rect x="15" y="3" width="12" height="12" fill="lime"/>""").bitmap.toPixelMap()
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(expected[x, y], actual[x, y], "pixel=($x,$y)")
        }
    }

    @Test
    fun zeroFilterRegionSizeSuppressesOnlyTheFilteredElement() = svgRasterTest {
        for (dimension in listOf("width", "height")) {
            val pixels = render("""
                <filter id="empty" $dimension="0"><feFlood flood-color="lime"/></filter>
                <rect x="4" y="3" width="10" height="9" fill="red" filter="url(#empty)"/>
                <rect x="24" y="3" width="10" height="9" fill="blue"/>
            """).bitmap.toPixelMap()
            assertEquals(0, pixels[8, 7].toArgb(), dimension)
            assertEquals(0xff0000ff.toInt(), pixels[28, 7].toArgb(), dimension)
        }
    }

    @Test
    fun turbulenceClampsOctavesAndTruncatesSeeds() = svgRasterTest {
        fun pixels(octaves: Int, seed: String = "4") = render("""
            <filter id="noise" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                <feTurbulence type="fractalNoise" baseFrequency=".2" seed="$seed" numOctaves="$octaves"/>
            </filter>
            <rect width="40" height="16" filter="url(#noise)"/>
        """).bitmap.toPixelMap()
        val expected = pixels(16)
        val actual = pixels(32)
        assertTrue(expected[8, 8].alpha > 0f)
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
        for ((integer, fraction, different) in listOf(Triple("4", "4.9", "5"), Triple("-4", "-4.9", "-5"), Triple("0", "-.8", "-1"))) {
            val integral = pixels(2, integer)
            val fractional = pixels(2, fraction)
            val otherSeed = pixels(2, different)
            var differs = false
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(integral[x, y], fractional[x, y])
                differs = differs || integral[x, y] != otherSeed[x, y]
            }
            assertTrue(differs)
        }
        // SVG 1.1 filters-turb-02-f pairs fractional and negative seeds with
        // the positive seed that initializes the same noise lattice.
        for ((seed, normalized) in listOf("-.2" to "1", "-.5" to "1", "-.8" to "1", "0" to "1",
            ".2" to "1", ".5" to "1", "1.5" to "1", "-1" to "2", "-1.5" to "2", "-2" to "3", "-2.6" to "3")) {
            val original = pixels(1, seed)
            val reference = pixels(1, normalized)
            for (y in 0 until 16) for (x in 0 until 40) assertEquals(reference[x, y], original[x, y], "seed=$seed at ($x,$y)")
        }
    }

    @Test
    fun stitchedTurbulenceRoundsPositiveSubcycleFrequencyUp() = svgRasterTest {
        fun pixels(frequency: String) = render("""
            <filter id="noise" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                <feTurbulence type="fractalNoise" baseFrequency="$frequency 0" stitchTiles="stitch" seed="4"/>
            </filter>
            <rect width="40" height="16" filter="url(#noise)"/>
        """).bitmap.toPixelMap()
        val expected = pixels(".025")
        val actual = pixels(".001")
        assertTrue((1 until 40).any { x -> expected[x, 8] != expected[0, 8] })
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y])
    }

    @Test
    fun zeroTurbulenceFrequencyProducesConstantNoise() = svgRasterTest {
        fun pixels(type: String, stitch: String) = render("""
            <filter id="noise" filterUnits="userSpaceOnUse" x="2" y="2" width="12" height="8"
                    color-interpolation-filters="sRGB">
                <feTurbulence type="$type" baseFrequency="0 0" seed="7" numOctaves="3" stitchTiles="$stitch"/>
            </filter>
            <g filter="url(#noise)"/>
        """).bitmap.toPixelMap()
        for (stitch in listOf("stitch", "noStitch")) {
            val fractal = pixels("fractalNoise", stitch)
            val turbulence = pixels("turbulence", stitch)
            for (y in 0 until 16) for (x in 0 until 40) {
                assertEquals(0, turbulence[x, y].toArgb(), "$stitch ($x,$y)")
                if (x in 2 until 14 && y in 2 until 10) {
                    val pixel = fractal[x, y]
                    assertEquals(.5f, pixel.alpha, .01f)
                    assertEquals(.5f, pixel.red, .01f)
                    assertEquals(.5f, pixel.green, .01f)
                    assertEquals(.5f, pixel.blue, .01f)
                } else assertEquals(0, fractal[x, y].toArgb(), "$stitch ($x,$y)")
            }
        }
    }

    @Test
    fun fractionalConvolutionOrderTruncatesEachAxis() = svgRasterTest {
        val pixels = render("""
            <filter id="convolve" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                <feConvolveMatrix order="3.9 1.9" kernelMatrix="0 0 1"/>
            </filter>
            <rect x="2" y="3" width="4" height="6" fill="red" filter="url(#convolve)"/>
        """).bitmap.toPixelMap()
        assertEquals(0xffff0000.toInt(), pixels[6, 5].toArgb())
        assertEquals(0, pixels[2, 5].toArgb())
    }

    @Test
    fun zeroConvolutionDivisorUsesKernelSumOrOne() = svgRasterTest {
        for ((kernel, expected) in listOf("0 0 .5" to 0xffff0000.toInt(), "-.5 0 .5" to 0x80ff0000.toInt())) {
            val pixels = render("""
                <filter id="convolve" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                    <feConvolveMatrix order="3 1" kernelMatrix="$kernel" divisor="0"/>
                </filter>
                <rect x="2" y="3" width="4" height="6" fill="red" filter="url(#convolve)"/>
            """).bitmap.toPixelMap()
            assertEquals(expected, pixels[6, 5].toArgb(), kernel)
            assertEquals(0, pixels[7, 5].toArgb(), kernel)
        }
    }

    @Test
    fun mismatchedConvolutionKernelLeavesInputForTheNextPrimitive() = svgRasterTest {
        for (kernel in listOf("", "1 2", "1 2 3 4")) {
            val pixels = render("""
                <filter id="convolve" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                    <feConvolveMatrix order="3 1" kernelMatrix="$kernel"/>
                    <feOffset dx="6"/>
                </filter>
                <rect x="2" y="3" width="4" height="6" fill="red" filter="url(#convolve)"/>
            """).bitmap.toPixelMap()
            assertEquals(0xffff0000.toInt(), pixels[9, 5].toArgb(), kernel)
            assertEquals(0, pixels[3, 5].toArgb(), kernel)
        }
    }

    @Test
    fun invalidColorMatrixValueCountsLeaveInputForTheNextPrimitive() = svgRasterTest {
        for ((type, values) in listOf("matrix" to "1 0", "saturate" to "0 1", "hueRotate" to "90 0")) {
            val pixels = render("""
                <filter id="color" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                    <feColorMatrix type="$type" values="$values"/>
                    <feOffset dx="6"/>
                </filter>
                <rect x="2" y="3" width="4" height="6" fill="red" filter="url(#color)"/>
            """).bitmap.toPixelMap()
            assertEquals(0xffff0000.toInt(), pixels[9, 5].toArgb(), type)
            assertEquals(0, pixels[3, 5].toArgb(), type)
        }
    }

    @Test
    fun emptyComponentTablesPreserveOnlyTheirOwnChannels() = svgRasterTest {
        for (type in listOf("table", "discrete")) {
            val pixels = render("""
                <filter id="transfer" color-interpolation-filters="sRGB">
                    <feComponentTransfer>
                        <feFuncR type="linear" slope="0"/>
                        <feFuncG type="linear" slope="0"/>
                        <feFuncR type="$type" tableValues=""/>
                        <feFuncG type="$type" tableValues="1"/>
                        <feFuncA type="$type"/>
                    </feComponentTransfer>
                </filter>
                <rect x="2" y="3" width="10" height="8" fill="red" fill-opacity=".5" filter="url(#transfer)"/>
            """).bitmap.toPixelMap()
            assertEquals(0x80ffff00.toInt(), pixels[6, 6].toArgb(), type)
            assertEquals(0, pixels[18, 6].toArgb(), type)
        }
    }

    @Test
    fun componentTransferCanGenerateColorFromTransparentInput() = svgRasterTest {
        val pixels = render("""
            <filter id="transfer" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                <feComponentTransfer x="8" y="3" width="10" height="8" color-interpolation-filters="sRGB">
                    <feFuncR type="linear" slope="0" intercept="1"/>
                    <feFuncA type="linear" slope="0" intercept=".5"/>
                </feComponentTransfer>
            </filter>
            <rect x="2" y="2" width="4" height="4" fill-opacity="0" filter="url(#transfer)"/>
        """).bitmap.toPixelMap()
        assertEquals(0x80ff0000.toInt(), pixels[10, 5].toArgb())
        assertEquals(0, pixels[7, 5].toArgb())
        assertEquals(0, pixels[18, 5].toArgb())
    }

    @Test
    fun extendedSeparableFilterBlendModesUseSourceAndBackdropInOrder() = svgRasterTest {
        val cases = listOf("overlay" to 96, "hard-light" to 161, "color-dodge" to 255,
            "color-burn" to 1, "soft-light" to 96, "difference" to 128, "exclusion" to 160)
        for ((mode, expected) in cases) {
            val pixels = render("""
                <filter id="blend" color-interpolation-filters="sRGB">
                    <feFlood flood-color="#404040" result="backdrop"/>
                    <feBlend in="SourceGraphic" in2="backdrop" mode="$mode"/>
                </filter>
                <rect x="4" y="3" width="16" height="10" fill="#c0c0c0" filter="url(#blend)"/>
            """).bitmap.toPixelMap()
            val argb = pixels[10, 8].toArgb()
            assertEquals(255, argb ushr 24, mode)
            for (shift in listOf(0, 8, 16)) {
                assertTrue(((argb ushr shift) and 255) in (expected - 2)..(expected + 2), "$mode: $argb")
            }
        }
    }

    @Test
    fun nonseparableFilterBlendModesPreserveTheSelectedColorComponents() = svgRasterTest {
        for ((mode, rgb) in listOf("hue" to 0x5e0000, "saturation" to 0x0000ff,
            "color" to 0x5e0000, "luminosity" to 0x3636ff)) {
            val pixels = render("""
                <filter id="blend" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16" color-interpolation-filters="sRGB">
                    <feFlood flood-color="blue" result="backdrop"/>
                    <feBlend in="SourceGraphic" in2="backdrop" mode="$mode"/>
                </filter>
                <rect x="4" y="3" width="16" height="10" fill="red" filter="url(#blend)"/>
            """).bitmap.toPixelMap()
            assertEquals(0xff000000.toInt() or rgb, pixels[10, 8].toArgb(), mode)
            assertEquals(0xff0000ff.toInt(), pixels[1, 8].toArgb(), mode)
        }
    }

    @Test
    fun filterTemplatesSupplyPrimitivesOnlyWhenLocalPrimitivesAreAbsent() = svgRasterTest {
        fun pixels(local: String) = render("""
            <filter id="base" filterUnits="userSpaceOnUse" x="4" y="2" width="12" height="10">
                <feFlood flood-color="lime"/>
            </filter>
            <filter id="intermediate" href="#base"><desc>Template</desc></filter>
            <filter id="derived" href="#intermediate" x="20"><title>Derived</title>$local</filter>
            <rect x="2" y="3" width="4" height="4" filter="url(#derived)"/>
        """).bitmap.toPixelMap()
        val pixels = pixels("")
        assertEquals(0xff00ff00.toInt(), pixels[20, 5].toArgb())
        assertEquals(0xff00ff00.toInt(), pixels[31, 5].toArgb())
        assertEquals(0, pixels[19, 5].toArgb())
        assertEquals(0, pixels[32, 5].toArgb())
        val overridden = pixels("<feFlood flood-color='blue'/>")
        assertEquals(0xff0000ff.toInt(), overridden[20, 5].toArgb())
        assertEquals(0xff0000ff.toInt(), overridden[31, 5].toArgb())
        assertEquals(0, overridden[32, 5].toArgb())
    }

    @Test
    fun nonseparableFilterBlendsHandleGrayAndTranslucentSources() = svgRasterTest {
        fun pixel(mode: String, fill: String, opacity: String) = render("""
            <filter id="blend" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16" color-interpolation-filters="sRGB">
                <feFlood flood-color="blue" result="backdrop"/>
                <feBlend in="SourceGraphic" in2="backdrop" mode="$mode"/>
            </filter>
            <rect x="4" y="3" width="16" height="10" fill="$fill" fill-opacity="$opacity" filter="url(#blend)"/>
        """).bitmap.toPixelMap()[10, 8].toArgb()

        assertEquals(0xff1c1c1c.toInt(), pixel("saturation", "gray", "1"))
        assertEquals(0xff2f007f.toInt(), pixel("color", "red", ".5"))
    }

    @Test
    fun standardInputExtendsMixedPrimitiveToTheFilterRegion() = svgRasterTest {
        fun pixels(input: String) = render("""
            <filter id="mix" filterUnits="userSpaceOnUse" x="4" y="2" width="24" height="12">
                <feFlood x="8" y="4" width="4" height="4" result="small"/>
                <feComposite in="small" in2="$input" operator="arithmetic" k4="1"/>
            </filter>
            <rect x="8" y="4" width="4" height="4" filter="url(#mix)"/>
        """).bitmap.toPixelMap()
        val standard = pixels("SourceAlpha")
        val intermediate = pixels("small")
        assertEquals(0xffffffff.toInt(), standard[24, 10].toArgb())
        assertEquals(0, standard[28, 10].toArgb())
        assertEquals(0, intermediate[24, 10].toArgb())
        assertEquals(0xffffffff.toInt(), intermediate[9, 5].toArgb())
    }

    @Test
    fun convolutionEdgeModesSampleTransparentClampedAndWrappedPixels() = svgRasterTest {
        // Adapted from W3C SVG 1.1 filters-conv-05-f.
        for ((mode, edge) in listOf("none" to 0, "duplicate" to 0xffff0000.toInt(), "wrap" to 0xff0000ff.toInt())) {
            val pixels = render("""
                <filter id="edge" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                    <feConvolveMatrix order="3 1" kernelMatrix="0 0 1" edgeMode="$mode"/>
                </filter>
                <g filter="url(#edge)">
                    <rect width="4" height="16" fill="red"/>
                    <rect x="36" width="4" height="16" fill="blue"/>
                </g>
            """).bitmap.toPixelMap()
            assertEquals(edge, pixels[0, 8].toArgb(), mode)
            assertEquals(0xffff0000.toInt(), pixels[1, 8].toArgb(), mode)
        }
    }

    @Test
    fun isolatedBackgroundCanBeShiftedBlurredAndMergedWithSource() = svgRasterTest {
        // Adapted from W3C SVG 1.1 filters-background-01-f.
        val pixels = render("""
            <filter id="backdrop" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                <feOffset in="BackgroundImage" dx="12"/>
                <feGaussianBlur stdDeviation="1" result="blur"/>
                <feMerge><feMergeNode in="blur"/><feMergeNode in="SourceGraphic"/></feMerge>
            </filter>
            <rect x="2" y="1" width="6" height="4" fill="blue"/>
            <g enable-background="new">
                <rect x="2" y="8" width="6" height="6" fill="fuchsia"/>
                <rect x="17" y="8" width="5" height="6" fill="lime" filter="url(#backdrop)"/>
            </g>
        """).bitmap.toPixelMap()
        assertEquals(0, pixels[16, 2].toArgb())
        assertEquals(0xff00ff00.toInt(), pixels[18, 10].toArgb())
        val halo = pixels[13, 10]
        assertTrue(halo.alpha in .15f.. .45f && halo.red > .95f && halo.blue > .95f)
    }

    @Test
    fun rootBackgroundInputsSampleEarlierPaintInFilterSpace() = svgRasterTest {
        fun pixels(background: String) = render("""
            <defs>
                <filter id="background" filterUnits="userSpaceOnUse" x="-2" y="0" width="30" height="16">
                    <feOffset in="BackgroundImage" dx="6" result="color"/>
                    <feOffset in="BackgroundAlpha" dx="16" result="alpha"/>
                    <feMerge><feMergeNode in="color"/><feMergeNode in="alpha"/></feMerge>
                </filter>
            </defs>
            <rect x="2" y="1" width="3" height="3" fill="red"/>
            <rect x="2" y="9" width="3" height="3" fill="blue" fill-opacity=".5"/>
            <rect x="8" y="1" width="2" height="2" transform="translate(2)" filter="url(#background)"/>
        """, "enable-background='$background'").bitmap.toPixelMap()
        val actual = pixels("new")
        assertEquals(0xffff0000.toInt(), actual[9, 2].toArgb())
        assertEquals(0x80000000.toInt(), actual[19, 10].toArgb())
        assertEquals(0, pixels("accumulate")[9, 2].toArgb())
    }

    @Test
    fun referencedFilterReadsBackdropInTranslatedUseSpace() = svgRasterTest {
        fun pixels(resolution: String) = render("""
            <defs>
                <filter id="backdrop" filterUnits="userSpaceOnUse" x="-10" y="0" width="40" height="16" $resolution>
                    <feOffset in="BackgroundImage" dx="12"/>
                </filter>
                <rect id="source" width="4" height="4" fill="blue" filter="url(#backdrop)"/>
            </defs>
            <rect x="2" y="4" width="4" height="4" fill="red"/>
            <use href="#source" x="10"/>
        """, "enable-background='new'").bitmap.toPixelMap()
        val pixels = pixels("")
        assertEquals(0xffff0000.toInt(), pixels[4, 5].toArgb())
        assertEquals(0xffff0000.toInt(), pixels[16, 5].toArgb())
        assertEquals(0, pixels[13, 5].toArgb())
        assertEquals(0, pixels[18, 5].toArgb())
        val reduced = pixels("filterRes='20 8'")
        assertEquals(0xffff0000.toInt(), reduced[16, 5].toArgb())
        assertEquals(0, reduced[11, 5].toArgb())
        assertEquals(0, reduced[21, 5].toArgb())
    }

    @Test
    fun backgroundAlphaAlonePreservesOpacityAndDiscardsColor() = svgRasterTest {
        val pixels = render("""
            <filter id="alpha" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                <feOffset in="BackgroundAlpha" dx="12"/>
            </filter>
            <g enable-background="new">
                <rect x="2" y="3" width="4" height="4" fill="lime" fill-opacity=".5"/>
                <rect width="40" height="16" filter="url(#alpha)"/>
            </g>
        """).bitmap.toPixelMap()
        assertEquals(0x8000ff00.toInt(), pixels[3, 4].toArgb())
        assertEquals(0x80000000.toInt(), pixels[15, 4].toArgb())
        assertEquals(0, pixels[18, 4].toArgb())
    }

    @Test
    fun rotatedBackgroundCaptureExcludesPixelsOutsideTheRectangle() = svgRasterTest {
        fun pixels(outside: String) = render("""
            <filter id="offset" filterUnits="userSpaceOnUse" x="-10" y="-10" width="40" height="30">
                <feOffset in="BackgroundImage" dx="12"/>
            </filter>
            <g transform="translate(10 1) rotate(45)" enable-background="new 0 0 8 8">
                $outside
                <rect x="1" y="1" width="3" height="3" fill="blue"/>
                <rect width="8" height="8" filter="url(#offset)"/>
            </g>
        """).bitmap.toPixelMap()
        val expected = pixels("")
        val actual = pixels("<rect x='-3' y='2' width='2' height='3' fill='red'/>")
        assertTrue(actual[6, 2].alpha > 0f)
        assertTrue((13 until 24).any { x -> (9 until 16).any { y -> expected[x, y].alpha > 0f } })
        for (y in 0 until 16) for (x in 13 until 40) assertEquals(expected[x, y], actual[x, y], "pixel=($x,$y)")
    }

    @Test
    fun backgroundSeesEarlierPaintInsideAnOpacityGroup() = svgRasterTest {
        val pixels = render("""
            <filter id="offset" filterUnits="userSpaceOnUse" x="-4" y="0" width="40" height="16">
                <feOffset in="BackgroundImage" dx="10"/>
            </filter>
            <rect x="4" y="1" width="4" height="3" fill="red"/>
            <g opacity=".5" transform="translate(3)">
                <rect x="1" y="6" width="4" height="3" fill="blue"/>
                <rect x="2" y="1" width="2" height="2" filter="url(#offset)"/>
            </g>
        """, "enable-background='new'").bitmap.toPixelMap()
        assertEquals(0x80ff0000.toInt(), pixels[15, 2].toArgb())
        assertEquals(0x800000ff.toInt(), pixels[15, 7].toArgb())
        assertEquals(0x800000ff.toInt(), pixels[5, 7].toArgb())
    }

    @Test
    fun childFilterReadsBackgroundThroughFilteredOrMaskedAncestors() = svgRasterTest {
        for (effect in listOf("filter='url(#outer)'", "mask='url(#mask)'")) {
            val pixels = render("""
                <filter id="outer" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16"><feOffset/></filter>
                <filter id="inner" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                    <feOffset in="BackgroundImage" dx="10"/>
                </filter>
                <mask id="mask" maskUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                    <rect width="40" height="16" fill="white"/>
                </mask>
                <rect x="4" y="1" width="4" height="3" fill="red"/>
                <g $effect>
                    <rect x="4" y="6" width="4" height="3" fill="blue"/>
                    <rect x="25" y="1" width="2" height="2" filter="url(#inner)"/>
                </g>
            """, "enable-background='new'").bitmap.toPixelMap()
            assertEquals(0xffff0000.toInt(), pixels[15, 2].toArgb(), effect)
            assertEquals(0xff0000ff.toInt(), pixels[15, 7].toArgb(), effect)
        }
    }

    @Test
    fun emptyBackgroundCaptureStillDrawsGroupArtwork() = svgRasterTest {
        for (capture in listOf("new 2 2 0 8", "new 2 2 8 0")) {
            val pixels = render("""
                <filter id="backdrop" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                    <feOffset in="BackgroundImage" dx="12"/>
                </filter>
                <g enable-background="$capture">
                    <rect x="2" y="2" width="8" height="8" fill="red"/>
                    <rect width="40" height="16" filter="url(#backdrop)"/>
                </g>
            """).bitmap.toPixelMap()
            assertEquals(0xffff0000.toInt(), pixels[5, 5].toArgb(), capture)
            assertEquals(0, pixels[17, 5].toArgb(), capture)
        }
    }

    @Test
    fun nestedBackgroundScopeClipsCaptureWithoutClippingArtwork() = svgRasterTest {
        val pixels = render("""
            <filter id="offset" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                <feOffset in="BackgroundImage" dx="10"/>
            </filter>
            <rect x="2" y="1" width="4" height="3" fill="red"/>
            <g style="enable-background: NEW&#9;0 4 10 4; enable-background: new invalid">
                <rect x="2" y="4" width="4" height="4" fill="blue"/>
                <rect x="2" y="10" width="4" height="2" fill="lime"/>
                <rect x="25" y="1" width="2" height="2" filter="url(#offset)"/>
            </g>
        """, "enable-background='new'").bitmap.toPixelMap()
        assertEquals(0xffff0000.toInt(), pixels[3, 2].toArgb())
        assertEquals(0xff00ff00.toInt(), pixels[3, 10].toArgb())
        assertEquals(0xff0000ff.toInt(), pixels[13, 6].toArgb())
        assertEquals(0, pixels[13, 2].toArgb())
        assertEquals(0, pixels[13, 10].toArgb())
    }

    @Test
    fun outlineClipKeepsBackdropOffsetIntoTheClippedGroup() = svgRasterTest {
        val pixels = render("""
            <clipPath id="right"><rect x="10" y="0" width="10" height="16"/></clipPath>
            <filter id="offset" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                <feOffset in="BackgroundImage" dx="10"/>
            </filter>
            <g clip-path="url(#right)">
                <rect x="2" y="1" width="4" height="4" fill="red"/>
                <rect width="40" height="16" filter="url(#offset)"/>
            </g>
        """, "enable-background='new'").bitmap.toPixelMap()
        assertEquals(0xffff0000.toInt(), pixels[13, 3].toArgb())
        assertEquals(0, pixels[3, 3].toArgb())
        assertEquals(0, pixels[23, 3].toArgb())
    }

    @Test
    fun backgroundTrackingKeepsClippedGroupBlendAgainstDestination() = svgRasterTest {
        val pixels = render("""
            <clipPath id="clip"><rect x="4" y="0" width="18" height="16"/></clipPath>
            <rect width="12" height="16" fill="red"/>
            <g clip-path="url(#clip)" style="mix-blend-mode: multiply">
                <rect width="30" height="16" fill="blue"/>
            </g>
        """, "enable-background='new'").bitmap.toPixelMap()
        assertEquals(0xffff0000.toInt(), pixels[2, 6].toArgb())
        assertEquals(0xff000000.toInt(), pixels[8, 6].toArgb())
        assertEquals(0xff0000ff.toInt(), pixels[16, 6].toArgb())
        assertEquals(0, pixels[26, 6].toArgb())
    }

    @Test
    fun unresolvedFilterInputsUseTheImplicitSourceOrPreviousResult() = svgRasterTest {
        val pixels = render("""
            <filter id="offsets" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                <feOffset in="future" dx="3"/>
                <feOffset in="missing" dx="4" result="future"/>
            </filter>
            <rect x="1" y="3" width="2" height="4" fill="red" filter="url(#offsets)"/>
        """).bitmap.toPixelMap()
        assertEquals(0xffff0000.toInt(), pixels[8, 4].toArgb())
        assertEquals(0, pixels[1, 4].toArgb())
        assertEquals(0, pixels[5, 4].toArgb())
    }

    @Test
    fun convolutionSamplesOutsideItsOutputSubregion() = svgRasterTest {
        val pixels = render("""
            <filter id="convolution" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                <feConvolveMatrix x="3" y="0" width="2" height="16" order="3 1" kernelMatrix="0 0 1" edgeMode="none"/>
            </filter>
            <rect x="1" y="2" width="2" height="6" fill="red" filter="url(#convolution)"/>
        """).bitmap.toPixelMap()
        assertEquals(0xffff0000.toInt(), pixels[3, 4].toArgb())
        assertEquals(0, pixels[2, 4].toArgb())
        assertEquals(0, pixels[4, 4].toArgb())
    }

    @Test
    fun displacementSamplesOutsideItsOutputSubregion() = svgRasterTest {
        val pixels = render("""
            <filter id="displace" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                <feFlood flood-color="black" result="field"/>
                <feDisplacementMap in="SourceGraphic" in2="field" x="3" y="0" width="3" height="16"
                    scale="4" xChannelSelector="R" yChannelSelector="A"/>
            </filter>
            <rect x="1" y="2" width="2" height="6" fill="red" filter="url(#displace)"/>
        """).bitmap.toPixelMap()
        assertEquals(0xffff0000.toInt(), pixels[3, 4].toArgb())
        assertEquals(0, pixels[2, 4].toArgb())
        assertEquals(0, pixels[5, 4].toArgb())
    }

    @Test
    fun lightingSubregionClipsOutputWithoutChangingNormals() = svgRasterTest {
        fun pixels(subregion: String) = render("""
            <filter id="light" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                <feDiffuseLighting $subregion><feDistantLight azimuth="180" elevation="45"/></feDiffuseLighting>
            </filter>
            <rect x="4" y="0" width="8" height="16" filter="url(#light)"/>
        """).bitmap.toPixelMap()
        val full = pixels("")
        val clipped = pixels("x='4' width='1'")
        assertTrue(full[4, 8] != full[7, 8])
        assertEquals(full[4, 8], clipped[4, 8])
        assertEquals(0f, clipped[5, 8].alpha)
    }

    @Test
    fun gaussianBlurSamplesOutsideItsOutputSubregion() = svgRasterTest {
        fun pixels(subregion: String) = render("""
            <filter id="blur" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                <feGaussianBlur $subregion stdDeviation="1 0"/>
            </filter>
            <rect x="1" y="3" width="3" height="8" fill="red" filter="url(#blur)"/>
        """).bitmap.toPixelMap()
        val full = pixels("")
        val clipped = pixels("x='4' width='2'")
        assertTrue(full[4, 7].alpha > .2f)
        assertEquals(full[4, 7], clipped[4, 7])
        assertEquals(0f, clipped[3, 7].alpha)
    }

    @Test
    fun negativeGaussianDeviationLeavesInputForTheNextPrimitive() = svgRasterTest {
        val pixels = render("""
            <filter id="offset" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                <feGaussianBlur stdDeviation="1 -1"/>
                <feOffset dx="4"/>
            </filter>
            <rect x="2" y="3" width="3" height="6" fill="red" filter="url(#offset)"/>
        """).bitmap.toPixelMap()
        assertEquals(0xffff0000.toInt(), pixels[6, 6].toArgb())
        assertEquals(0, pixels[5, 6].toArgb())
        assertEquals(0, pixels[2, 6].toArgb())
    }

    @Test
    fun gaussianEdgeModesExtendTheInputAndNotTheOutput() = svgRasterTest {
        for (edge in listOf("duplicate", "wrap")) {
            val pixels = render("""
                <filter id="blur" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                    <feFlood x="2" y="2" width="3" height="3" flood-color="red" result="tile"/>
                    <feGaussianBlur in="tile" x="8" y="7" width="2" height="2" stdDeviation="1 3" edgeMode="$edge"/>
                </filter>
                <rect width="1" height="1" filter="url(#blur)"/>
            """).bitmap.toPixelMap()
            assertEquals(0xffff0000.toInt(), pixels[8, 7].toArgb(), edge)
            assertEquals(0, pixels[7, 7].toArgb(), edge)
        }
    }

    @Test
    fun negativeTextLengthKeepsGlyphsAndTheirPositionListEntries() = svgRasterTest {
        fun pixels(spanAttributes: String) = render("""
            <text x="2 14 26" y="12" font-size="8">A<tspan $spanAttributes>X</tspan>B</text>
        """).bitmap.toPixelMap()
        val natural = pixels("")
        val invalid = pixels("textLength='-2' lengthAdjust='spacingAndGlyphs'")
        val zero = pixels("textLength='0' lengthAdjust='spacingAndGlyphs'")
        val clamped = pixels("textLength='calc(-2px)' lengthAdjust='spacingAndGlyphs'")
        assertTrue((14..21).any { x -> (4..12).any { y -> natural[x, y].alpha > 0f && zero[x, y].alpha == 0f } })
        for (y in 0 until 16) for (x in 0 until 40) {
            assertEquals(natural[x, y], invalid[x, y], "literal at ($x,$y)")
            assertEquals(zero[x, y], clamped[x, y], "math at ($x,$y)")
        }
    }

    @Test
    fun typographicSpacesWrapExceptFigureSpace() {
        val breakable = ('\u2000'..'\u2006') + ('\u2008'..'\u200A') + '\u205F'
        for (separator in breakable + '\u2007') {
            val content = "A${separator}B"
            val lines = buildList {
                wrapSvgText(0, content.length, 2f, { false },
                    { svgTextBreakClass(content, it) }, { 1f },
                ) { first, after, _ -> add(content.substring(first, after)) }
            }
            val expected = if (separator == '\u2007') listOf(content) else listOf("A$separator", "B")
            assertEquals(expected, lines, "U+${separator.code.toString(16)}")
        }
    }

    @Test
    fun wrappingKeepsBracketsWithAdjacentTextAcrossSpaces() {
        fun lines(content: String, style: SvgStyle? = null): List<String> = buildList {
            wrapSvgText(0, content.length, 3f, { content[it] == ' ' }, svgTextBreakClassifier(content), { 1f },
                styleAt = { style },
            ) { first, after, _ -> add(content.substring(first, after)) }
        }
        for ((content, expected) in listOf(
            "A ( B" to listOf("A", "( B"),
            "A B )" to listOf("A", "B )"),
            "A B  !" to listOf("A", "B  !"),
            "A （ 字" to listOf("A", "（ 字"),
        )) {
            assertEquals(expected, lines(content), content)
        }
        val anywhere = SvgStyle(mapOf("line-break" to "anywhere"), null)
        assertEquals(listOf("A (", "B"), lines("A ( B", anywhere))
        val breakSpaces = SvgStyle(mapOf("white-space-collapse" to "break-spaces"), null)
        assertEquals(listOf("A ", "( B"), lines("A ( B", breakSpaces))
    }

    @Test
    fun normalWrapKeepsDecimalAndInfixPunctuationTogether() {
        val cases = listOf(
            "12.34" to listOf("12.34"),
            "12,345" to listOf("12,345"),
            "a:b" to listOf("a:b"),
            "中,文" to listOf("中,", "文"),
        )
        for ((content, expected) in cases) {
            val lines = buildList {
                wrapSvgText(0, content.length, 2f, { false },
                    { svgTextBreakClass(content, it) }, { 1f },
                ) { first, after, _ -> add(content.substring(first, after)) }
            }
            assertEquals(expected, lines, content)
        }
        for (separator in listOf('\u066B', '\u066C')) {
            val content = "١٢${separator}٣٤"
            fun lines(overflowWrap: String?) = buildList {
                wrapSvgText(0, content.length, 3f, { false },
                    { svgTextBreakClass(content, it) }, { 1f }, overflowWrap = overflowWrap,
                ) { first, after, _ -> add(content.substring(first, after)) }
            }
            assertEquals(listOf(content), lines(null))
            assertEquals(listOf("١٢$separator", "٣٤"), lines("anywhere"))
        }
    }

    @Test
    fun breakAllKeepsAsciiClosingPunctuationWithPrecedingText() {
        val content = "AB,CD!"
        val lines = mutableListOf<String>()
        wrapSvgText(0, content.length, 1f, { false },
            { svgTextBreakClass(content, it) }, { 1f }, wordBreak = "break-all") { start, end, _ ->
            lines += content.substring(start, end)
        }
        assertEquals(listOf("A", "B,", "C", "D!"), lines)
    }

    @Test
    fun nonpositiveKernelSpacingUsesTheDefaultForConvolutionAndLighting() = svgRasterTest {
        for (primitive in listOf(
            "<feConvolveMatrix order='3 1' kernelMatrix='0 0 1' %s/>",
            "<feDiffuseLighting %s><feDistantLight azimuth='0' elevation='45'/></feDiffuseLighting>",
        )) {
            fun pixels(spacing: String) = render("""
                <filter id="kernel" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                    ${primitive.replace("%s", spacing)}
                </filter>
                <rect x="4" y="3" width="5" height="7" fill="red" filter="url(#kernel)"/>
            """).bitmap.toPixelMap()
            val expected = pixels("")
            for (spacing in listOf("0", "2 -1")) {
                val actual = pixels("kernelUnitLength='$spacing'")
                for (y in 0 until 16) for (x in 0 until 40) {
                    assertEquals(expected[x, y], actual[x, y], "spacing=$spacing pixel=($x,$y)")
                }
            }
        }
    }

    @Test
    fun negativeAndZeroMorphologyRadiiPreserveFilterInput() = svgRasterTest {
        for (radius in listOf("0", "-1 2")) {
            val pixels = render("""
                <filter id="offset" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                    <feMorphology operator="dilate" radius="$radius"/>
                    <feOffset dx="4"/>
                </filter>
                <rect x="2" y="3" width="3" height="6" fill="red" filter="url(#offset)"/>
            """).bitmap.toPixelMap()
            assertEquals(0xffff0000.toInt(), pixels[6, 6].toArgb(), radius)
            assertEquals(0, pixels[5, 6].toArgb(), radius)
            assertEquals(0, pixels[2, 6].toArgb(), radius)
        }
    }

    @Test
    fun dilationSamplesOutsideItsOutputSubregion() = svgRasterTest {
        val pixels = render("""
            <filter id="dilate" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                <feMorphology x="4" width="2" operator="dilate" radius="1 0"/>
            </filter>
            <rect x="1" y="3" width="3" height="8" fill="red" filter="url(#dilate)"/>
        """).bitmap.toPixelMap()
        assertEquals(0xffff0000.toInt(), pixels[4, 7].toArgb())
        assertEquals(0, pixels[3, 7].toArgb())
        assertEquals(0, pixels[5, 7].toArgb())
    }

    @Test
    fun dropShadowCanEnterASubregionFromAnOutsideSource() = svgRasterTest {
        val pixels = render("""
            <filter id="shadow" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                <feDropShadow x="8" width="4" dx="7" dy="0" stdDeviation="0" flood-color="blue"/>
            </filter>
            <rect x="2" y="3" width="2" height="6" fill="red" filter="url(#shadow)"/>
        """).bitmap.toPixelMap()
        assertEquals(0xff0000ff.toInt(), pixels[9, 5].toArgb())
        assertEquals(0, pixels[2, 5].toArgb())
        assertEquals(0, pixels[12, 5].toArgb())
    }

    @Test
    fun nonPositivePrimitiveRegionsLeaveOtherFilterResultsVisible() = svgRasterTest {
        for (region in listOf("width='-2'", "height='0'")) {
            val pixels = render("""
                <filter id="subregion" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                    <feFlood $region flood-color="blue" result="disabled"/>
                    <feMerge><feMergeNode in="SourceGraphic"/><feMergeNode in="disabled"/></feMerge>
                </filter>
                <rect x="2" y="3" width="5" height="5" fill="red" filter="url(#subregion)"/>
            """).bitmap.toPixelMap()
            assertEquals(0xffff0000.toInt(), pixels[4, 5].toArgb(), region)
            assertEquals(0, pixels[10, 5].toArgb(), region)
        }
    }

    @Test
    fun emptyFilterProducesTransparentOutput() = svgRasterTest {
        val pixels = render("""
            <filter id="empty" x="40%" y="40%" width="20%" height="20%"/>
            <rect width="40" height="16" fill="lime"/>
            <rect x="2" y="2" width="12" height="12" fill="red" filter="url(#empty)"/>
            <rect x="22" y="2" width="12" height="12" fill="blue" filter="url(#missing)"/>
        """).bitmap.toPixelMap()
        assertEquals(0xff00ff00.toInt(), pixels[8, 8].toArgb())
        assertEquals(0xff00ff00.toInt(), pixels[3, 3].toArgb())
        assertEquals(0xff0000ff.toInt(), pixels[28, 8].toArgb())
    }

    private fun render(body: String, rootAttributes: String = "", rasterSide: Int = 40): SvgImageRaster = assertNotNull(renderSvgImage(
        "<svg xmlns='http://www.w3.org/2000/svg' width='40' height='16' $rootAttributes>$body</svg>".encodeToByteArray(),
        SvgParseOptions { maxBytes = 4096 },
        SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = rasterSide },
    ))
}
