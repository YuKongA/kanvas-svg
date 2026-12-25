package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SvgMarkerPlacementTest {
    @Test
    fun markerOverflowClipsAtTheMappedViewportExceptForAutoAndVisible() = svgRasterTest {
        // WPT svg/painting/marker-005.svg and marker-006.svg, with a font-relative viewport.
        val modes = listOf(null, "visible", "auto", "scroll", "hidden")
        val pixels = render(buildString {
            for ((index, mode) in modes.withIndex()) {
                val overflow = mode?.let { "overflow='$it'" }.orEmpty()
                append("""
                    <marker id="m$index" $overflow viewBox="20 20 10 10" refX="25" refY="25"
                            font-size="6px" markerWidth="1em" markerHeight="1em">
                        <rect x="20" y="20" width="15" height="15" fill="lime"/>
                    </marker>
                    <path d="M${8 + index * 18} 12h1" stroke-width="2" marker-start="url(#m$index)"/>
                """)
            }
        })
        for ((index, mode) in modes.withIndex()) {
            val x = 8 + index * 18
            assertEquals(lime, pixels[x - 5, 7].toArgb(), "$mode inside")
            val outside = if (mode == "auto" || mode == "visible") lime else 0
            assertEquals(outside, pixels[x + 9, 21].toArgb(), "$mode outside")
            assertEquals(0, pixels[x, 3].toArgb(), "$mode above viewport")
        }
    }

    @Test
    fun automaticDirectionUsesTheNearestNonzeroTangentsAcrossMovesAndCoincidentCurves() = svgRasterTest {
        val pixels = render("""
            <marker id="tip" markerUnits="userSpaceOnUse" markerWidth="8" markerHeight="4" refY="2" orient="auto-start-reverse">
                <rect width="8" height="4" fill="lime"/>
            </marker>
            <g fill="none">
                <path d="M10 10L10 10 M30 6C30 6 30 24 30 24 M50 12Q50 12 50 12" style="marker:url(#tip)"/>
                <path d="M8 32H30h0h0V46 M60 32h10h-10" marker-mid="url(#tip)"/>
            </g>
        """)
        assertEquals(lime, pixels[10, 4].toArgb(), "reversed start")
        assertEquals(lime, pixels[10, 16].toArgb(), "end of first subpath")
        assertEquals(0, pixels[16, 10].toArgb())
        assertEquals(lime, pixels[50, 18].toArgb(), "degenerate quadratic after vertical cubic")
        assertEquals(0, pixels[56, 12].toArgb())
        assertEquals(lime, pixels[36, 32].toArgb(), "incoming tangent")
        assertEquals(lime, pixels[34, 36].toArgb(), "coincident vertex bisector")
        assertEquals(lime, pixels[30, 38].toArgb(), "outgoing tangent")
        assertEquals(lime, pixels[70, 26].toArgb(), "180 degree reversal")
        assertEquals(0, pixels[70, 38].toArgb())
    }

    @Test
    fun closeFollowedByADrawingCommandSharesOneVertexAndMovesRemainDistinct() = svgRasterTest {
        val pixels = render("""
            <marker id="tip" markerUnits="userSpaceOnUse" markerWidth="8" markerHeight="4" refY="2" orient="auto">
                <rect width="8" height="4" fill="lime"/>
            </marker>
            <path d="M12 20h14v12zV36" fill="none" marker-mid="url(#tip)"/>
            <path d="M48 10 M66 10 M84 10" marker-mid="url(#tip)"/>
            <path d="M48 30h0q0 0 0 0Z" marker-end="url(#tip)"/>
        """)
        assertEquals(lime, pixels[6, 22].toArgb(), "between close and vertical line")
        assertEquals(0, pixels[12, 26].toArgb(), "no second marker pointing straight down")
        assertEquals(0, pixels[52, 10].toArgb())
        assertEquals(lime, pixels[70, 10].toArgb(), "middle move")
        assertEquals(0, pixels[88, 10].toArgb())
        assertEquals(lime, pixels[52, 30].toArgb(), "zero-length path points right")
    }

    @Test
    fun automaticDirectionBisectsTheTangentsInNonScalingStrokeSpace() = svgRasterTest {
        val pixels = render("""
            <marker id="stroke" markerWidth="14" markerHeight="4" refY="2" orient="auto">
                <rect width="14" height="4" fill="lime"/>
            </marker>
            <marker id="user" markerUnits="userSpaceOnUse" markerWidth="14" markerHeight="4" refY="2" orient="auto">
                <rect width="14" height="4" fill="lime"/>
            </marker>
            <path d="M2 8H8V20" fill="none" transform="scale(4 1)" vector-effect="non-scaling-stroke" marker-mid="url(#stroke)"/>
            <path d="M2 8H8V20" fill="none" transform="translate(0 24) scale(4 1)" vector-effect="non-scaling-stroke" marker-mid="url(#user)"/>
        """)
        assertEquals(lime, pixels[39, 15].toArgb())
        assertEquals(0, pixels[42, 10].toArgb())
        assertEquals(lime, pixels[42, 34].toArgb())
        assertEquals(0, pixels[39, 39].toArgb())
    }

    @Test
    fun basicShapesUseCornerAndArcVerticesInClockwiseOrder() = svgRasterTest {
        val pixels = render("""
            <marker id="tip" markerUnits="userSpaceOnUse" markerWidth="6" markerHeight="4" refY="2" orient="auto">
                <rect width="6" height="4" fill="lime"/>
            </marker>
            <g style="marker:url(#tip)" fill="none">
                <rect x="8" y="10" width="16" height="16"/>
                <rect x="36" y="10" width="20" height="24" rx="6"/>
                <ellipse cx="76" cy="14" rx="10" ry="6"/>
                <circle cx="76" cy="36" r="6"/>
            </g>
        """)
        for ((x, y) in listOf(
            11 to 6, 27 to 13, 4 to 22,
            45 to 10, 53 to 10, 56 to 19, 36 to 12,
            86 to 17, 73 to 20, 66 to 11, 79 to 8,
            82 to 39, 73 to 42, 70 to 33, 79 to 30,
        )) assertEquals(lime, pixels[x, y].toArgb(), "($x, $y)")
        assertEquals(0, pixels[39, 7].toArgb(), "rounded corner has no square corner marker")
    }

    @Test
    fun nestedMarkerResolvesContextStrokeThroughTheOuterFillInOriginalGradientSpace() = svgRasterTest {
        // Adapted from WPT svg/painting/reftests/paint-context-006.svg.
        val pixels = render("""
            <linearGradient id="paint"><stop offset=".5" stop-color="red"/><stop offset=".5" stop-color="blue"/></linearGradient>
            <marker id="inner" markerWidth="8" markerHeight="20" refY="20">
                <rect width="8" height="20" fill="context-stroke"/>
            </marker>
            <marker id="outer" markerWidth="8" markerHeight="20" viewBox="-4 -20 8 20" orient=".25turn" overflow="visible">
                <rect x="-4" y="-20" width="8" height="20" fill="context-fill"/>
                <path d="M-4 -20h8" fill="none" stroke="context-fill" stroke-opacity="0" marker-start="url(#inner)"/>
            </marker>
            <path d="M10 10H50V30H10Z" fill="url(#paint)" marker-start="url(#outer)"/>
        """)
        assertEquals(0xffff0000.toInt(), pixels[15, 8].toArgb())
        assertEquals(0xff0000ff.toInt(), pixels[35, 8].toArgb())
        assertEquals(0xff0000ff.toInt(), pixels[48, 8].toArgb())
        assertEquals(0, pixels[52, 8].toArgb())
    }

    @Test
    fun scaledMarkerUseSamplesThePatternAtTheContextElementsResolution() = svgRasterTest {
        val pixels = render("""
            <defs>
                <pattern id="stripes" patternUnits="userSpaceOnUse" width="8" height="8">
                    <rect width="4" height="8" fill="red"/><rect x="4" width="4" height="8" fill="blue"/>
                </pattern>
                <rect id="panel" width="80" height="240" fill="context-stroke" stroke="none"/>
                <marker id="tip" orient=".25turn" refX="80" refY="240" markerWidth="8" markerHeight="24" viewBox="0 0 80 240">
                    <use href="#panel" stroke="context-fill"/>
                </marker>
            </defs>
            <path d="M8 16H40V28H8Z" fill="url(#stripes)" marker-start="url(#tip)"/>
        """)
        for (x in listOf(10, 14, 18, 22, 26, 30)) {
            val expected = if (x % 8 < 4) 0xffff0000.toInt() else 0xff0000ff.toInt()
            assertEquals(expected, pixels[x, 12].toArgb(), "marker at $x")
            assertEquals(expected, pixels[x, 20].toArgb(), "original at $x")
        }
    }

    @Test
    fun useContextDoesNotLeakIntoAReferencedPatternOrItsCachedTile() = svgRasterTest {
        val pixels = render("""
            <defs>
                <pattern id="tile" patternUnits="userSpaceOnUse" width="8" height="8">
                    <rect width="4" height="8" fill="context-stroke"/><rect x="4" width="4" height="8" fill="blue"/>
                </pattern>
                <rect id="sample" width="16" height="8" stroke="none" fill="url(#tile)"/>
            </defs>
            <use href="#sample" stroke="lime"/>
            <rect y="16" width="16" height="8" fill="url(#tile)"/>
        """)
        for (y in listOf(4, 20)) {
            assertEquals(0, pixels[2, y].toArgb())
            assertEquals(0xff0000ff.toInt(), pixels[6, y].toArgb())
        }
    }

    private val lime = 0xff00ff00.toInt()

    private fun render(body: String): PixelMap = assertNotNull(renderSvgImage(
        "<svg xmlns='http://www.w3.org/2000/svg' width='96' height='48'>$body</svg>".encodeToByteArray(),
        SvgParseOptions { maxBytes = 4096 },
        SvgRenderOptions { maxLayoutSide = 96; maxRasterSide = 96 },
    )).bitmap.toPixelMap()
}
