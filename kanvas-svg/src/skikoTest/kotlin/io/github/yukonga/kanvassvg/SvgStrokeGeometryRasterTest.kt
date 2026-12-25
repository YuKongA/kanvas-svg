package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SvgStrokeGeometryRasterTest {
    private fun pixels(content: String) = assertNotNull(renderSvgImage(
        """<svg width="96" height="96"><g fill="none" stroke="blue">$content</g></svg>""".encodeToByteArray(),
        SvgParseOptions { maxBytes = 8192 },
        SvgRenderOptions { maxLayoutSide = 96; maxRasterSide = 96 },
    )).bitmap.toPixelMap()

    @Test
    fun acuteCornersClipPerpendicularlyAndRetainStrokeOpacity() = svgRasterTest {
        fun stroke(join: String, extra: String = "", path: String = "M36 84L48 48L60 84") = pixels("""
            <path d="$path" stroke-width="16" stroke-linejoin="$join" stroke-miterlimit="1.5" stroke-opacity=".5" $extra/>
        """)
        val clipped = stroke("miter-clip")
        val straightArcs = stroke("arcs")
        val bevel = stroke("miter")
        val unscaled = stroke("miter-clip", "transform='scale(2 3)' vector-effect='non-scaling-stroke'", "M18 28L24 16L30 28")
        for (map in listOf(clipped, straightArcs, unscaled)) {
            assertEquals(0f, map[48, 34].alpha)
            assertEquals(.5f, map[45, 37].alpha, .01f)
            assertEquals(.5f, map[50, 37].alpha, .01f)
            assertEquals(.5f, map[48, 57].alpha, .01f)
        }
        assertEquals(0f, bevel[48, 37].alpha)
        assertEquals(0f, stroke("miter-clip", "stroke-dasharray='12 44'")[48, 37].alpha)
        assertEquals(.5f, stroke("miter-clip", "stroke-dasharray='52 44'")[48, 37].alpha, .01f)
    }

    @Test
    fun arcsExtendTheOsculatingCirclesUntilTheyMeetOrReachTheLimit() = svgRasterTest {
        fun stroke(first: String, join: String = "arcs", limit: String = "4") = pixels("""
            <path d="$first A16 16 0 0 1 32 80" stroke-width="32" stroke-linejoin="$join" stroke-miterlimit="$limit"/>
        """)
        val line = "M8 64H48"
        val oneArc = stroke(line)
        val twoArcs = stroke("M32 80A16 16 0 0 1 48 64")
        // The outgoing edge follows a circle centered at (32,64) with radius 32.
        assertTrue(oneArc[58, 49].alpha > .95f)
        assertEquals(0f, oneArc[62, 49].alpha)
        assertTrue(stroke(line, "miter-clip")[62, 49].alpha > .95f)
        assertEquals(0f, stroke(line, limit = "1")[58, 49].alpha)
        assertTrue(twoArcs[59, 52].alpha > .95f)
        assertEquals(0f, twoArcs[62, 49].alpha)
    }

    @Test
    fun equivalentBezierEndpointsKeepTheSameJoinInBothDirections() = svgRasterTest {
        for (data in listOf(
            "M8 64H48Q48 80 32 80",
            "M8 64H48C48 74.666667 42.666667 80 32 80",
            "M32 80Q48 80 48 64H8",
        )) {
            val map = pixels("""<path d="$data" stroke-width="32" stroke-linejoin="arcs"/>""")
            assertTrue(map[59, 49].alpha > .95f, data)
            assertEquals(0f, map[63, 49].alpha, data)
        }
    }

    @Test
    fun clippedCornersIncludeTheClosingEdgeOfBasicShapes() = svgRasterTest {
        val map = pixels("""
            <rect x="16" y="16" width="64" height="64" stroke-width="16" stroke-miterlimit="1" stroke-linejoin="miter-clip"/>
        """)
        assertEquals(1f, map[11, 11].alpha)
        assertEquals(0f, map[9, 9].alpha)
        assertEquals(1f, map[84, 84].alpha)
        assertEquals(0f, map[86, 86].alpha)
        assertEquals(0f, map[48, 48].alpha)
        val dashed = pixels("""
            <path d="M16 16H80V80H16Z" stroke-width="16" stroke-miterlimit="1" stroke-linejoin="miter-clip"
                  pathLength="100" stroke-dasharray="100 100"/>
        """)
        assertEquals(1f, dashed[11, 11].alpha)
        assertEquals(0f, dashed[9, 9].alpha)
    }

    @Test
    fun collapsedSubpathsHaveCapsButMoveOnlySubpathsHaveNone() = svgRasterTest {
        val map = pixels("""
            <g stroke-width="12">
                <path stroke-linecap="square" d="M10 12Z M30 12L30 12 M50 12c0 0 0 0 0 0 M70 12 M8 36H40"/>
                <line stroke-linecap="round" x1="60" x2="60" y1="36" y2="36"/>
                <path stroke-linecap="butt" d="M80 36L80 36"/>
                <path stroke-linecap="round" stroke-dasharray="4 8" stroke-dashoffset="6" d="M80 60Z"/>
            </g>
        """)
        for (x in listOf(10, 30, 50)) {
            assertEquals(1f, map[x - 5, 7].alpha)
            assertEquals(0f, map[x + 7, 12].alpha)
        }
        assertEquals(0f, map[70, 12].alpha)
        assertEquals(1f, map[4, 36].alpha)
        assertEquals(1f, map[60, 36].alpha)
        assertEquals(0f, map[65, 41].alpha)
        assertEquals(0f, map[80, 36].alpha)
        assertEquals(0f, map[80, 60].alpha)
    }

    @Test
    fun zeroDashesUseThePathTangentAndRestartForEachContour() = svgRasterTest {
        val map = pixels("""
            <path stroke-width="12" stroke-linecap="square" stroke-dasharray="0 20" d="M20 56L68 8 M20 80H90"/>
            <path stroke-width="8" stroke-linecap="round" stroke-dasharray="0 6" pathLength="0" d="M60 52H92"/>
        """)
        assertEquals(1f, map[26, 56].alpha)
        assertEquals(0f, map[25, 61].alpha)
        assertEquals(1f, map[34, 42].alpha)
        assertEquals(1f, map[20, 80].alpha)
        assertEquals(0f, map[30, 80].alpha)
        assertEquals(1f, map[40, 80].alpha)
        assertEquals(1f, map[60, 52].alpha)
        assertEquals(0f, map[80, 52].alpha)
    }

    @Test
    fun invalidDashDeclarationsPreserveEarlierValues() = svgRasterTest {
        val map = pixels("""
            <g stroke-width="4" stroke-dasharray="6 6" stroke-dashoffset="6">
                <path d="M8 12H88" stroke-dasharray="-1 3" stroke-dashoffset="garbage"/>
                <path d="M8 24H88" style="stroke-dasharray: 2,,3"/>
            </g>
        """)
        for (y in listOf(12, 24)) {
            assertEquals(0f, map[10, y].alpha)
            assertEquals(1f, map[16, y].alpha)
            assertEquals(0f, map[22, y].alpha)
        }
    }

    @Test
    fun dashMathPercentagesAndNegativePhaseCalibrateBeforeRepeating() = svgRasterTest {
        val map = pixels("""
            <g stroke-width="4">
                <path d="M8 12H88" pathLength="40" stroke-dasharray="calc(12.5% - 2px), 5" stroke-dashoffset="-6.25%"/>
                <path d="M8 24H88" stroke-dasharray="20 10" stroke-dashoffset="-12"/>
                <path d="M8 36H88" pathLength="0" stroke-dasharray="0 0 0"/>
                <path d="M8 48H88" pathLength="0" stroke-dasharray="3 4 5" stroke-dashoffset="-2"/>
                <path d="M8 60H88" pathLength="0" stroke-dasharray="3 4 5" stroke-dashoffset="-8"/>
            </g>
        """)
        assertEquals(1f, map[8, 12].alpha)
        assertEquals(0f, map[12, 12].alpha)
        assertEquals(1f, map[22, 12].alpha)
        for (x in 8 until 88) {
            assertEquals(map[x, 24].alpha, map[x, 12].alpha, .01f, "x=$x")
            assertEquals(1f, map[x, 36].alpha)
            assertEquals(1f, map[x, 48].alpha)
            assertEquals(1f, map[x, 60].alpha)
        }
    }
}
