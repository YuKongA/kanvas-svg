package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SvgCssClipShapeTest {
    @Test
    fun circleUsesNormalizedDiagonalAndEdgeOffsetsFromTheElement() = svgRasterTest {
        val pixels = render("""
            <style>rect { clip-path: circle(25% at bottom 10px right 16px) }</style>
            <rect x="8" y="8" width="48" height="20"/>
        """)
        // Center (40, 18), radius sqrt((48² + 20²) / 2) / 4.
        assertEquals(black, pixels[47, 18].toArgb())
        assertEquals(0, pixels[50, 18].toArgb())
        assertEquals(0, pixels[26, 18].toArgb())
    }

    @Test
    fun ellipseResolvesSideKeywordsAndCssMathOnSeparateAxes() = svgRasterTest {
        val pixels = render("""
            <rect x="8" y="8" width="48" height="24" font-size="8"
                  style="--y: calc(25% + .25em); clip-path: ellipse(closest-side var(--y) at 25% center)"/>
        """)
        assertEquals(black, pixels[30, 20].toArgb())
        assertEquals(0, pixels[34, 20].toArgb())
        assertEquals(black, pixels[20, 26].toArgb())
        assertEquals(0, pixels[20, 29].toArgb())
    }

    @Test
    fun insetExpandsShorthandAndConstrainsOverlappingRadiiTogether() = svgRasterTest {
        val corners = rect("inset(0 round 24px 0 0 / 12px 0 0)")
        assertEquals(0, corners[10, 10].toArgb())
        assertEquals(black, corners[26, 10].toArgb())
        assertEquals(black, corners[53, 10].toArgb())
        assertEquals(black, corners[10, 29].toArgb())

        // Insetting leaves 24px horizontally. Both radii shrink by half to 12px and 6px.
        val scaled = rect("inset(0 25% round 24px/12px)")
        assertEquals(0, scaled[21, 9].toArgb())
        assertEquals(black, scaled[21, 13].toArgb())
        assertEquals(0, scaled[16, 20].toArgb())
        assertEquals(0, rect("inset(60% 0)")[32, 20].toArgb())
    }

    @Test
    fun rectAndXywhUseEdgeCoordinatesAndSizesRespectively() = svgRasterTest {
        val edges = rect("rect(auto 62.5% 75% 12.5%) fill-box")
        assertEquals(black, edges[16, 9].toArgb())
        assertEquals(black, edges[36, 24].toArgb())
        assertEquals(0, edges[12, 18].toArgb())
        assertEquals(0, edges[40, 18].toArgb())
        assertEquals(0, edges[20, 28].toArgb())
        assertEquals(black, rect("rect(auto auto auto auto)")[54, 30].toArgb())

        val sized = rect("fill-box xywh(-25% 25% 62.5% 50%)")
        assertEquals(black, sized[9, 16].toArgb())
        assertEquals(black, sized[24, 24].toArgb())
        assertEquals(0, sized[28, 18].toArgb())
        assertEquals(0, sized[18, 12].toArgb())
        assertEquals(0, sized[18, 28].toArgb())
    }

    @Test
    fun rectAndXywhResolveRadiiAgainstTheReferenceBoxBeforeScaling() = svgRasterTest {
        for (clip in listOf(
            "rect(auto 75% auto 25% round 50% / 40%)",
            "xywh(25% 0 50% 100% round 50% / 40%)",
        )) {
            // The 24px-wide clip scales the radius pair (24px, 9.6px) to (12px, 4.8px).
            val pixels = rect(clip)
            assertEquals(0, pixels[21, 8].toArgb(), clip)
            assertEquals(black, pixels[23, 10].toArgb(), clip)
            assertEquals(black, pixels[22, 20].toArgb(), clip)
        }
    }

    @Test
    fun degenerateRectAndXywhStillOverrideAnEarlierDeclaration() = svgRasterTest {
        for (clip in listOf(
            "rect(75% 25% 25% 75% round 2px)",
            "xywh(0 0 0 100%)",
            "xywh(0 0 calc(25% - 30px) 100%)",
        )) {
            val pixels = render("""
                <rect width="64" height="40" clip-path="inset(0)" style="clip-path: $clip"/>
            """)
            assertEquals(0, pixels[8, 20].toArgb(), clip)
            assertEquals(0, pixels[50, 20].toArgb(), clip)
        }
    }

    @Test
    fun shapeResolvesPositionsRelativeCoordinatesAndCssMath() = svgRasterTest {
        val pixels = render("""
            <rect x="8" y="8" width="48" height="24" font-size="8"
                  style="--right: calc(25% + 1em); clip-path: shape(from left top,
                      hline to var(--right), vline by calc(10vh + 50%),
                      hline by calc(-25% - 1em), close) fill-box"/>
        """)
        assertEquals(black, pixels[26, 22].toArgb())
        assertEquals(0, pixels[30, 20].toArgb())
        assertEquals(0, pixels[16, 26].toArgb())
    }

    @Test
    fun shapeResolvesLogicalPositionsAgainstTheElementWritingMode() = svgRasterTest {
        val rtl = render("""
            <rect x="8" y="8" width="48" height="24" direction="rtl"
                  clip-path="shape(from x-start top, hline to center, vline to y-end, hline to x-start, close)"/>
        """)
        assertEquals(black, rtl[48, 20].toArgb())
        assertEquals(0, rtl[16, 20].toArgb())

        val vertical = render("""
            <rect x="8" y="8" width="48" height="24" writing-mode="vertical-rl"
                  clip-path="shape(from block-start inline-start, line to block-end 50% inline-start 25%,
                                   line to block-end 50% inline-end 25%, line to block-start inline-end, close)"/>
        """)
        assertEquals(black, vertical[48, 12].toArgb())
        assertEquals(black, vertical[38, 20].toArgb())
        assertEquals(0, vertical[26, 20].toArgb())
    }

    @Test
    fun shapeFillRuleAppliesToOpenAndClosedSubpaths() = svgRasterTest {
        val commands = "from left top, hline to right, vline to bottom, hline to left, close, " +
            "move by 25%25%, hline by 50%, vline by 50%, line by -50% 0"
        val evenOdd = rect("shape(evenodd $commands)")
        assertEquals(black, evenOdd[50, 20].toArgb())
        assertEquals(0, evenOdd[30, 20].toArgb())
        assertEquals(black, rect("shape(nonzero $commands)")[30, 20].toArgb())
        assertEquals(black, rect("shape($commands)")[30, 20].toArgb())
    }

    @Test
    fun shapeReflectsQuadraticAndCubicControlPointsAndHonorsTheirOrigins() = svgRasterTest {
        for (curve in listOf("curve to center 12px with 12px -4px", "curve by 24px 0 with 12px -16px")) {
            val quadratic = rect("shape(from left 12px, $curve, " +
                "smooth to right 12px, vline to bottom, hline to left, close)")
            assertEquals(black, quadratic[19, 14].toArgb(), curve)
            assertEquals(0, quadratic[44, 26].toArgb(), curve)
            assertEquals(black, quadratic[44, 30].toArgb(), curve)
        }

        val cubic = rect("shape(from left bottom, " +
            "curve to 24px 12px with 8px -24px from start / -8px -12px from end, " +
            "smooth by 24px 0 with 40px 24px from origin, vline to bottom, hline to left, close)")
        assertEquals(black, cubic[20, 16].toArgb())
        assertEquals(0, cubic[43, 27].toArgb())
        assertEquals(black, cubic[43, 30].toArgb())
    }

    @Test
    fun shapeArcUsesAxisBasedOrNormalizedRadiiAndSvgArcRules() = svgRasterTest {
        val circular = rect("shape(from 8px center, arc to 40px center of 50%, close)")
        assertEquals(black, circular[32, 27].toArgb())
        assertEquals(0, circular[32, 17].toArgb())
        assertEquals(0, circular[32, 30].toArgb())

        val rotated = rect("shape(from 12px center, arc by 24px 0 rotate calc(0.5turn - 90deg) " +
            "cw large of 20px -14px, close)")
        assertEquals(black, rotated[23, 10].toArgb())
        assertEquals(0, rotated[16, 10].toArgb())
        assertEquals(0, rotated[32, 22].toArgb())

        val scaled = rect("shape(from left center, arc to right center of 25% 25% cw, close)")
        assertEquals(black, scaled[32, 10].toArgb())
        assertEquals(0, scaled[32, 24].toArgb())

        val degenerate = rect("shape(from left top, arc to right top of 0 10px, " +
            "arc to right top of 50% large cw, line to right bottom, line to left bottom, close)")
        assertEquals(black, degenerate[50, 12].toArgb())
    }

    @Test
    fun polygonAndPathUseTheirOwnFillRulesAndReferenceOrigin() = svgRasterTest {
        val polygon = "0 0,100% 0,100% 100%,0 100%,0 0,25% 25%,75% 25%,75% 75%,25% 75%,25% 25%,0 0"
        val data = "'M0,0h48v24H0Z m12 6h24v12H12'"
        for ((name, body) in listOf("polygon" to polygon, "path" to data)) {
            val evenOdd = rect("$name(evenodd, $body) fill-box")
            assertEquals(black, evenOdd[51, 20].toArgb(), name)
            assertEquals(0, evenOdd[30, 20].toArgb(), name)
            val winding = rect("fill-box $name(nonzero, $body)")
            assertEquals(black, winding[30, 20].toArgb(), name)
        }
    }

    @Test
    fun strokeAndFillBoxesAffectBothStandaloneAndCombinedClips() = svgRasterTest {
        fun stroke(clip: String) = render("""
            <rect x="12" y="10" width="32" height="20" stroke="black" stroke-width="8" clip-path="$clip"/>
        """)
        for (name in listOf("fill-box", "padding-box", "content-box")) {
            assertEquals(0, stroke(name)[9, 20].toArgb(), name)
            assertEquals(0, stroke("inset(0 0 0 25%) $name")[18, 20].toArgb(), name)
        }
        for (name in listOf("border-box", "stroke-box", "margin-box")) {
            assertEquals(black, stroke(name)[9, 20].toArgb(), name)
            assertEquals(black, stroke("$name inset(0 0 0 25%)")[18, 20].toArgb(), name)
        }
        assertEquals(black, stroke("inset(0)")[9, 20].toArgb())
    }

    @Test
    fun groupStrokeBoxIncludesInstancedStrokesWithoutMiterPadding() = svgRasterTest {
        val pixels = render("""
            <defs><rect id="box" width="32" height="20" stroke="black" stroke-width="8"/></defs>
            <g clip-path="inset(0 0 0 25%) stroke-box"><use x="12" y="10" href="#box"/></g>
        """)
        assertEquals(0, pixels[15, 20].toArgb())
        assertEquals(black, pixels[19, 20].toArgb())
    }

    @Test
    fun viewBoxUsesItsUserSpaceOriginAndSize() = svgRasterTest {
        val pixels = render("""
            <rect x="16" y="8" width="48" height="40" clip-path="view-box inset(0 50% 0 0)"/>
        """, viewBox = "16 8 64 40")
        assertEquals(black, pixels[28, 36].toArgb())
        assertEquals(0, pixels[36, 20].toArgb())
    }

    @Test
    fun basicShapesIntersectOnClipPathAndItsChildBeforeObjectBoxTransform() = svgRasterTest {
        val pixels = render("""
            <defs>
                <clipPath id="Cut" clipPathUnits="objectBoundingBox" clip-path="inset(25% 25% 0 0)">
                    <rect width="1" height="1" clip-path="inset(0 50% 0 0)"/>
                </clipPath>
            </defs>
            <g transform="translate(8 4)">
                <rect x="4" y="4" width="40" height="24" clip-path="url('#Cut')"/>
            </g>
        """)
        assertEquals(0, pixels[18, 10].toArgb())
        assertEquals(black, pixels[18, 18].toArgb())
        assertEquals(black, pixels[30, 18].toArgb())
        assertEquals(0, pixels[36, 18].toArgb())
    }

    @Test
    fun malformedBasicShapesLeaveEarlierDeclarationsInTheCascade() = svgRasterTest {
        for (invalid in listOf(
            "circle(-1px)", "circle(12)", "circle(1e999px)", "circle(2px at left right)", "circle(at)", "ellipse(10px, 20px)",
            "inset(0 round / 2px)", "inset(0 round -1px)", "inset(0 0 0 0 0)", "inset(0) fill-box stroke-box",
            "polygon(evenodd 0 0, 20% 0, 0 100%)", "polygon(0 0, 1% 2%,)", "polygon(0 0 100% 0 0 100%)",
            "path('M0 0H40V20H0Z L1')", "path('M0 0 A2 2 0 2 0 8 8')", "path(bad, 'M0 0H48V24Z')", "path('')",
            "rect(0 auto auto)", "rect(0, auto, auto, 0)", "rect(0 auto auto 0 round auto)",
            "xywh(0 0 -1px 100%)", "xywh(0 0 100% auto)", "xywh(0 0 100% 100% round 1px /)",
            "shape(from 0 0)", "shape(from 0 0, close,)", "shape(evenodd, from 0 0, close)",
            "shape(from left bottom, hline by right)", "shape(from left top, line by left top)",
            "shape(from left top, curve to right bottom with left top from end)",
            "shape(from left top, smooth to right bottom with 10px 10px / 20px 20px)",
            "shape(from left top, arc to right bottom cw)",
            "shape(from left top, arc to right bottom of 10px cw ccw)",
            "shape(from left top, arc to right bottom of 10px rotate 0)",
            "shape(from left top, arc to right bottom of 10px rotate calc(1px + 2px))",
        )) {
            val pixels = render("""
                <rect width="64" height="40" clip-path="inset(0 50% 0 0)" style="clip-path: $invalid"/>
            """)
            assertEquals(black, pixels[8, 20].toArgb(), invalid)
            assertEquals(0, pixels[50, 20].toArgb(), invalid)
        }
    }

    private val black = 0xff000000.toInt()

    private fun rect(clip: String) = render("""
        <rect x="8" y="8" width="48" height="24" clip-path="$clip"/>
    """)

    private fun render(body: String, viewBox: String = "0 0 64 40"): PixelMap = assertNotNull(renderSvgImage(
        "<svg xmlns='http://www.w3.org/2000/svg' width='64' height='40' viewBox='$viewBox'>$body</svg>".encodeToByteArray(),
        SvgParseOptions { maxBytes = 4096 },
        SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = 64 },
    )).bitmap.toPixelMap()
}
