package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SvgUseShadowTest {
    @Test
    fun selectorsInUseInstancesMatchWithinTheClonedTree() = svgRasterTest {
        // Adapted from the three svg/struct/reftests/use-inheritance*.svg WPT references.
        for (selector in listOf("%s", ":nth-child(n of %s)", ":nth-last-child(n of %s)")) {
            val host = selector.replace("%s", "use rect")
            val definition = selector.replace("%s", ".container rect")
            val pixels = render("""
                <style>
                    $host { stroke: red }
                    $definition { fill: red; stroke: red }
                    rect { stroke-width: 40px; stroke: green }
                    rect:root { opacity: 0 }
                </style>
                <defs>
                    <g class="container">
                        <rect id="r" x="20" y="20" width="60" height="60" style="fill-opacity:1"/>
                    </g>
                </defs>
                <use href="#r" style="fill: green; fill-opacity:0"/>
            """, width = 100, height = 100)
            assertEquals(0xff008000.toInt(), pixels[5, 50].toArgb(), "$selector stroke")
            assertEquals(0xff008000.toInt(), pixels[50, 50].toArgb(), "$selector fill")
        }
    }

    @Test
    fun nestedUseStartsItsOwnScopeAndKeepsSiblingSelectorsInsideEachTree() = svgRasterTest {
        val pixels = render("""
            <style>
                .outer .tile > rect:nth-child(2 of .outer rect) { fill: red }
                .tile > rect:nth-last-child(1 of .tile > rect) { fill: lime }
                .previous + #chip, .previous ~ #chip { stroke: black; stroke-width: 2 }
                #chip:only-child { fill-opacity: 1 }
                .tile > use { fill: blue; fill-opacity: 0 }
                use rect { opacity: 0 }
            </style>
            <g class="outer">
                <g id="tile" class="tile">
                    <rect class="previous" width="4" height="4"/>
                    <rect id="chip" x="8" width="4" height="4"/>
                    <use href="#chip" x="8"/>
                </g>
            </g>
            <use href="#tile" y="7" fill="yellow"/>
        """)
        assertEquals(0xffff0000.toInt(), pixels[10, 2].toArgb())
        assertEquals(0xff00ff00.toInt(), pixels[10, 9].toArgb())
        assertEquals(0xffffff00.toInt(), pixels[2, 9].toArgb())
        assertEquals(0xff000000.toInt(), pixels[7, 9].toArgb())
        assertEquals(0xff0000ff.toInt(), pixels[18, 9].toArgb())
        assertEquals(0, pixels[15, 9].toArgb())
    }

    @Test
    fun filteredSiblingSelectorsUseEachHostsInheritedLanguage() = svgRasterTest {
        val pixels = render("""
            <style>
                #pair > rect:nth-child(2 of :lang(ja)) { fill: lime }
                #pair > rect:lang(fr) { fill: red }
            </style>
            <defs lang="fr">
                <g id="pair"><rect width="4" height="4"/><rect x="6" width="4" height="4"/></g>
            </defs>
            <use href="#pair" lang="ja" fill="blue"/>
            <use href="#pair" lang="en" fill="blue" x="12"/>
            <use href="#pair" lang="ja" fill="blue" x="24"/>
        """)
        assertEquals(0xff0000ff.toInt(), pixels[2, 2].toArgb())
        assertEquals(0xff00ff00.toInt(), pixels[8, 2].toArgb())
        assertEquals(0xff0000ff.toInt(), pixels[20, 2].toArgb())
        assertEquals(0xff00ff00.toInt(), pixels[32, 2].toArgb())
    }

    @Test
    fun useGeometryMatchesItsStyleInDrawingBoundsClipsAndViewportSizing() = svgRasterTest {
        val pixels = render("""
            <style>
                .definition > #target { width: 16px }
                .definition > #tile { font-size: 8px }
            </style>
            <defs>
                <g class="definition">
                    <rect id="target" width="8" height="8"/>
                    <svg id="tile" width="2em" height="1em"><rect width="100%" height="100%"/></svg>
                </g>
                <clipPath id="half" clipPathUnits="objectBoundingBox"><rect width=".5" height="1"/></clipPath>
                <clipPath id="instance"><use href="#target" x="12"/></clipPath>
            </defs>
            <use href="#target" clip-path="url(#half)" fill="lime"/>
            <rect width="24" height="8" clip-path="url(#instance)" fill="lime"/>
            <use href="#tile" x="24" font-size="4" fill="lime"/>
        """)
        assertEquals(0xff00ff00.toInt(), pixels[2, 2].toArgb())
        assertEquals(0, pixels[5, 2].toArgb())
        assertEquals(0xff00ff00.toInt(), pixels[19, 2].toArgb())
        assertEquals(0, pixels[21, 2].toArgb())
        assertEquals(0xff00ff00.toInt(), pixels[30, 2].toArgb())
        assertEquals(0, pixels[33, 2].toArgb())
    }

    @Test
    fun useTranslationMovesItsUserSpaceEffectsWithTheContents() = svgRasterTest {
        // SVG 2 §5.5.2: append use x/y to the transform, including when resolving effects.
        val pixels = render("""
            <defs>
                <rect id="tile" x="1" y="2" width="6" height="4"/>
                <clipPath id="local"><rect x="2" y="3" width="3" height="2"/></clipPath>
                <clipPath id="instance"><use href="#tile" x="8" clip-path="url(#local)"/></clipPath>
                <filter id="f" filterUnits="userSpaceOnUse" x="2" y="3" width="3" height="2">
                    <feFlood flood-color="blue"/>
                </filter>
            </defs>
            <use href="#tile" x="5" y="1" transform="scale(2)" clip-path="url(#local)" fill="lime"/>
            <use href="#tile" x="25" y="4" filter="url(#f)"/>
            <rect width="14" height="6" clip-path="url(#instance)" fill="red"/>
        """)
        assertEquals(0xff00ff00.toInt(), pixels[15, 9].toArgb())
        assertEquals(0, pixels[13, 9].toArgb())
        assertEquals(0, pixels[20, 9].toArgb())
        assertEquals(0xff0000ff.toInt(), pixels[28, 8].toArgb())
        assertEquals(0, pixels[26, 8].toArgb())
        assertEquals(0xffff0000.toInt(), pixels[11, 4].toArgb())
        assertEquals(0, pixels[9, 4].toArgb())
    }

    @Test
    fun useKeepsTheSourceSvgViewportPositionAndDisplaysItsSymbolRoot() = svgRasterTest {
        // SVG 2 §5.4.2 and §5.5.2: use overrides size, but keeps the cloned svg's x/y.
        val pixels = render("""
            <defs>
                <svg id="tile" x="3" y="2" width="4" height="4" viewBox="0 0 2 2" preserveAspectRatio="none">
                    <rect width="2" height="2" fill="lime"/>
                </svg>
                <symbol id="symbol" style="display:none !important" viewBox="0 0 4 4">
                    <rect width="4" height="4" fill="blue"/>
                </symbol>
            </defs>
            <use href="#tile" x="10" y="4" width="6"/>
            <use href="#symbol" x="24" y="4" width="4" height="4"/>
        """)
        assertEquals(0, pixels[11, 7].toArgb())
        assertEquals(0xff00ff00.toInt(), pixels[18, 7].toArgb())
        assertEquals(0, pixels[18, 4].toArgb())
        assertEquals(0, pixels[19, 7].toArgb())
        assertEquals(0xff0000ff.toInt(), pixels[25, 5].toArgb())
    }

    @Test
    fun symbolReferenceTranslatesContentAndViewportTogether() = svgRasterTest {
        for ((attributes, x, y) in listOf(
            Triple("", 14, 8), Triple("refX='0'", 10, 8), Triple("refY='0'", 14, 5),
            Triple("refX='bad' refY='0'", 14, 5), Triple("refX='0' refY='0'", 10, 5),
        )) {
            val actual = render("""
                <defs><symbol id="s" style="x:2px; y:1px" viewBox="-2 -1 4 3" $attributes>
                    <rect x="-5" y="-4" width="10" height="10" fill="lime"/>
                </symbol></defs>
                <use href="#s" x="12" y="7" width="8" height="8"/>
            """)
            val expected = render("""<rect x="$x" y="$y" width="8" height="8" fill="lime"/>""")
            for (py in 0 until 16) for (px in 0 until 40) assertEquals(expected[px, py], actual[px, py], "$attributes at ($px,$py)")
        }
    }

    @Test
    fun symbolReferenceAlsoMovesTheObjectBoundingBoxClip() = svgRasterTest {
        val actual = render("""
            <defs>
                <symbol id="s" viewBox="-2 0 4 3" refX="0"><rect x="-2" width="4" height="3" fill="lime"/></symbol>
                <clipPath id="half" clipPathUnits="objectBoundingBox"><rect x=".5" width=".5" height="1"/></clipPath>
            </defs>
            <use href="#s" x="12" y="3" width="8" height="6" clip-path="url(#half)"/>
        """)
        val expected = render("""<rect x="12" y="3" width="4" height="6" fill="lime"/>""")
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "($x,$y)")
    }

    @Test
    fun markerAndSymbolReferenceKeywordsUseTheirOwnViewport() = svgRasterTest {
        for ((x, y, offsets) in listOf(
            Triple("left", "top", 0 to 0), Triple("center", "center", 4 to 2), Triple("right", "bottom", 8 to 4),
        )) {
            val (dx, dy) = offsets
            val actual = render("""
                <defs>
                    <symbol id="s" viewBox="0 0 8 4" refX="$x" refY="$y"><rect width="8" height="4" fill="lime"/></symbol>
                    <marker id="m" viewBox="0 0 8 4" markerWidth="8" markerHeight="4" markerUnits="userSpaceOnUse"
                            refX="$x" refY="$y"><rect width="8" height="4" fill="lime"/></marker>
                    <marker id="p" viewBox="0 0 8 4" markerWidth="8" markerHeight="4" markerUnits="userSpaceOnUse"
                            refX="${dx * 100 / 8}%" refY="${dy * 100 / 4}%"><rect width="8" height="4" fill="lime"/></marker>
                </defs>
                <use href="#s" x="12" y="8" width="8" height="4"/>
                <path d="M21 8H32" marker-end="url(#m)"/>
                <path d="M21 13H32" marker-end="url(#p)"/>
            """)
            val expected = render("""
                <rect x="${12 - dx}" y="${8 - dy}" width="8" height="4" fill="lime"/>
                <rect x="${32 - dx}" y="${8 - dy}" width="8" height="4" fill="lime"/>
                <rect x="${32 - dx}" y="${13 - dy}" width="8" height="4" fill="lime"/>
            """)
            for (py in 0 until 16) for (px in 0 until 40) assertEquals(expected[px, py], actual[px, py], "$x $y at ($px,$py)")
        }
    }

    private fun render(body: String, width: Int = 40, height: Int = 16): PixelMap = assertNotNull(renderSvgImage(
        "<svg xmlns='http://www.w3.org/2000/svg' width='$width' height='$height'>$body</svg>".encodeToByteArray(),
        SvgParseOptions { maxBytes = 4096 },
        SvgRenderOptions { maxLayoutSide = 100; maxRasterSide = width },
    )).bitmap.toPixelMap()
}
