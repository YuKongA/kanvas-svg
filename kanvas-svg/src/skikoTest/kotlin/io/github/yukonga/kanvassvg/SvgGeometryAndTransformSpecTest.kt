package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SvgGeometryAndTransformSpecTest {
    @Test
    fun curvedPathObjectBoundingBoxUsesTightCurveBoundsNotControlPoints() = svgRasterTest {
        // Quadratic Bezier from (10, 20) to (30, 20) with control point at (20, -20).
        // Curve apex is at y = 0, so tight y-bounds are [0, 20] (midpoint y = 10).
        // Control-point bounds would be [-20, 20] (midpoint y = 0), shifting the red->blue split.
        val pixels = render("""
            <defs>
                <linearGradient id="g" x1="0" y1="0" x2="0" y2="1">
                    <stop offset="0.5" stop-color="red"/>
                    <stop offset="0.5" stop-color="blue"/>
                </linearGradient>
            </defs>
            <path d="M10 20 Q20 -20 30 20 Z" fill="url(#g)"/>
        """, width = 40, height = 24)
        assertEquals(0xffff0000.toInt(), pixels[20, 4].toArgb(), "above tight midpoint should be red")
        assertEquals(0xff0000ff.toInt(), pixels[20, 15].toArgb(), "below tight midpoint should be blue")
    }

    @Test
    fun individualTransformPropertiesComposeInSpecOrderWithTransform() = svgRasterTest {
        // CSS Transforms Level 2 §2: translate -> rotate -> scale -> transform.
        // Start with 4x4 rect at (0, 0).
        // transform: translateX(4px) -> [4, 8] x [0, 4]
        // scale: 200% 1 -> [8, 16] x [0, 4]
        // rotate: 90deg -> [-4, 0] x [8, 16]
        // translate: 20px 2px -> [16, 20] x [10, 18]
        val pixels = render("""
            <rect width="4" height="4" fill="lime"
                  style="translate: 20px 2px; rotate: 90deg; scale: 200% 1; transform: translateX(4px)"/>
        """, width = 32, height = 24)
        assertEquals(0xff00ff00.toInt(), pixels[18, 14].toArgb(), "inside composed box")
        assertEquals(0, pixels[2, 2].toArgb(), "origin empty")
        assertEquals(0, pixels[12, 14].toArgb(), "left of box empty")
    }

    @Test
    fun omittedTransformOriginUsesElementTransformBoxAndRejectsInvalidOriginSyntax() = svgRasterTest {
        // Omitted transform-origin with transform-box: fill-box scales around (10, 8), keeping top-left at (10, 8).
        val pixels = render("""
            <rect x="10" y="8" width="6" height="4" fill="red"
                  style="transform-box: fill-box; transform: scale(200%)"/>
            <rect x="0" y="0" width="6" height="6" fill="blue"
                  style="transform-origin: 0px 0px; transform-origin: top 10px; transform-origin: 50% 50% 10; transform: translate(calc(2px + 2px), 0px)"/>
        """, width = 32, height = 24)
        assertEquals(0xffff0000.toInt(), pixels[11, 9].toArgb(), "red top-left anchored at (10,8)")
        assertEquals(0xffff0000.toInt(), pixels[20, 14].toArgb(), "red scaled to [10..22, 8..16]")
        assertEquals(0, pixels[9, 9].toArgb(), "left of (10,8) remains empty")
        assertEquals(0xff0000ff.toInt(), pixels[6, 3].toArgb(), "blue translated by calc(2px + 2px)")
        assertEquals(0, pixels[2, 3].toArgb(), "blue moved off [0..4)")
    }

    @Test
    fun clipPathSupportsThreeValuePositionAndIgnoresDisallowedGroupChildren() = svgRasterTest {
        val pixels = render("""
            <defs>
                <clipPath id="badGroup"><g><rect width="20" height="20"/></g></clipPath>
            </defs>
            <rect width="32" height="24" fill="lime" style="clip-path: circle(6px at right 8px top)"/>
            <rect width="20" height="20" fill="red" clip-path="url(#badGroup)"/>
        """, width = 32, height = 24)
        // Circle center at (32 - 8, 0) = (24, 0), radius 6 -> covers (24, 3), misses (10, 3)
        assertEquals(0xff00ff00.toInt(), pixels[24, 3].toArgb(), "inside 3-value position circle")
        assertEquals(0, pixels[10, 3].toArgb(), "outside circle and badGroup clip yields empty")
    }

    @Test
    fun allNoneMaskListDisablesMaskingAndLinearRgbMaskUsesLinearLuminance() = svgRasterTest {
        // Mid-gray #808080 has sRGB luminance ~0.502 (alpha ~128), linearRGB luminance ~0.216 (alpha ~55).
        val pixels = render("""
            <defs>
                <mask id="srgbMask" color-interpolation="sRGB"><rect width="32" height="16" fill="#808080"/></mask>
                <mask id="linMask" color-interpolation="linearRGB"><rect width="32" height="16" fill="#808080"/></mask>
            </defs>
            <rect width="8" height="16" fill="red" style="mask-image: none, none"/>
            <rect x="8" width="8" height="16" fill="blue" mask="url(#srgbMask)"/>
            <rect x="16" width="8" height="16" fill="blue" mask="url(#linMask)"/>
        """, width = 32, height = 16)
        assertEquals(0xffff0000.toInt(), pixels[4, 8].toArgb(), "mask-image: none, none leaves element visible")
        val srgbAlpha = pixels[12, 8].toArgb() ushr 24
        val linAlpha = pixels[20, 8].toArgb() ushr 24
        assertTrue(srgbAlpha in 124..132, "expected sRGB luminance alpha ~128, got $srgbAlpha")
        assertTrue(linAlpha in 50..60, "expected linearRGB luminance alpha ~55, got $linAlpha")
    }

    @Test
    fun effectRegionResolvesFontAndViewportUnitsInUserSpace() = svgRasterTest {
        val pixels = render("""
            <defs>
                <mask id="m" maskUnits="userSpaceOnUse" font-size="8px" x="1em" y="0" width="25vw" height="100vh">
                    <rect width="32" height="16" fill="white"/>
                </mask>
            </defs>
            <rect width="32" height="16" fill="lime" mask="url(#m)"/>
        """, width = 32, height = 16)
        // x = 1em = 8px, width = 25vw of 32 = 8px -> visible in [8, 16)
        assertEquals(0, pixels[4, 8].toArgb())
        assertEquals(0xff00ff00.toInt(), pixels[12, 8].toArgb())
        assertEquals(0, pixels[20, 8].toArgb())
    }

    @Test
    fun solidColorResolvesCurrentColorAgainstSolidColorElement() = svgRasterTest {
        val pixels = render("""
            <defs>
                <solidColor id="sc" color="lime" solid-color="currentColor"/>
            </defs>
            <rect width="10" height="10" color="red" fill="url(#sc)"/>
        """, width = 16, height = 16)
        assertEquals(0xff00ff00.toInt(), pixels[5, 5].toArgb(), "solidColor currentColor uses solidColor's color")
    }

    @Test
    fun tangentRadialGradientReflectUsesAverageColorOutside() = svgRasterTest {
        // Focal point on right circumference (fx = cx + r = 20). Beyond tangent (x > 20), reflect fills with average color.
        val pixels = render("""
            <defs>
                <radialGradient id="rg" gradientUnits="userSpaceOnUse" cx="12" cy="10" r="8" fx="20" fy="10" spreadMethod="reflect">
                    <stop offset="0" stop-color="red"/>
                    <stop offset="1" stop-color="blue"/>
                </radialGradient>
            </defs>
            <rect width="32" height="20" fill="url(#rg)"/>
        """, width = 32, height = 20)
        val outside = pixels[26, 10]
        assertTrue(outside.alpha > 0.95f, "reflect tangent outside should be opaque average, got $outside")
        assertTrue(outside.red in 0.4f..0.6f && outside.blue in 0.4f..0.6f, "expected ~50/50 red+blue average, got $outside")
    }

    @Test
    fun nonScalingStrokeValidatesDeclarationAndScalesPathLengthInHostSpace() = svgRasterTest {
        // Path from x=0 to x=10 scaled by 2x -> host length 20, pathLength=10 -> dasharray 5 should span half (10px host).
        val pixels = render("""
            <path d="M0 8 H10" transform="scale(2 1)" pathLength="10" fill="none" stroke="lime" stroke-width="4"
                  stroke-dasharray="5 5" style="vector-effect: non-scaling-stroke; vector-effect: bogus"/>
        """, width = 24, height = 16)
        assertEquals(0xff00ff00.toInt(), pixels[5, 8].toArgb(), "first half dashed on")
        assertEquals(0, pixels[15, 8].toArgb(), "second half dashed off")
        assertEquals(0, pixels[5, 4].toArgb(), "stroke width stays 4px unscaled")
    }

    @Test
    fun rotateAngleFirstZeroAxisAtan2AndCssOnlyTransformAttrsWork() = svgRasterTest {
        val pixels = render("""
            <rect x="0" y="0" width="12" height="12" fill="lime" style="rotate: 180deg 0 0 1; transform-origin: 6px 6px;"/>
            <rect x="16" y="0" width="12" height="12" fill="blue" scale="5" translate="100px"/>
            <rect x="32" y="0" width="8" height="8" fill="red" style="transform: translate(calc(4px * 1), 0px) rotate(atan2(0, 1));"/>
        """, width = 48, height = 16)
        // Angle-first rotate with z=1 (or 0 in other axis) works; unitless rotate: 0 would be invalid
        assertEquals(0xff00ff00.toInt(), pixels[6, 6].toArgb(), "rotate angle-first 4-token works")
        // scale/translate are CSS-only, NOT SVG presentation attributes, so rect stays unscaled at [16..28, 0..12]
        assertEquals(0xff0000ff.toInt(), pixels[22, 6].toArgb(), "CSS-only scale/translate attrs ignored on SVG elements")
        assertEquals(0, pixels[29, 6].toArgb(), "rect was not scaled by presentation attribute")
        // atan2(0, 1) = 0deg inside transform function parses cleanly despite digit '2'
        assertEquals(0xffff0000.toInt(), pixels[38, 4].toArgb(), "atan2() inside CSS transform parses")
    }

    @Test
    fun clipRectFollowsCssMaskingTopLeftOffsetsAndAuto() = svgRasterTest {
        val pixels = render("""
            <svg x="0" y="0" width="20" height="20" overflow="hidden" clip="rect(2px, 14px, 16px, 4px)">
                <rect width="20" height="20" fill="lime"/>
            </svg>
            <svg x="20" y="0" width="20" height="20" overflow="hidden" style="clip: rect(auto 12px auto 4px)">
                <rect width="20" height="20" fill="blue"/>
            </svg>
            <svg x="40" y="0" width="20" height="20" overflow="hidden" clip="rect(2px, 4px, 16px, 10px)">
                <rect width="20" height="20" fill="red"/>
            </svg>
        """, width = 60, height = 20)
        // First: top=2, right=14, bottom=16, left=4 -> visible in x=[4..13], y=[2..15]
        assertEquals(0, pixels[3, 8].toArgb(), "left of clip")
        assertEquals(0xff00ff00.toInt(), pixels[4, 2].toArgb(), "top-left inside clip")
        assertEquals(0xff00ff00.toInt(), pixels[13, 15].toArgb(), "bottom-right inside clip")
        assertEquals(0, pixels[14, 8].toArgb(), "right of clip (offset from left edge)")
        assertEquals(0, pixels[8, 16].toArgb(), "below clip (offset from top edge)")
        // Second: whitespace-separated with auto top/bottom -> visible in x=[24..31], y=[0..19]
        assertEquals(0xff0000ff.toInt(), pixels[24, 0].toArgb(), "auto top edge is 0")
        assertEquals(0xff0000ff.toInt(), pixels[31, 19].toArgb(), "auto bottom edge is height")
        assertEquals(0, pixels[32, 10].toArgb(), "clipped at right=12")
        // Third: left=10 > right=4 -> empty clip
        assertEquals(0, pixels[46, 10].toArgb(), "inverted clip rect renders empty")
    }

    @Test
    fun clipRectSupportsViewportUnitsRejectsCssUnitlessAndKeepsEmptyBoundsClean() = svgRasterTest {
        val pixels = render("""
            <svg x="0" y="0" width="40" height="20" overflow="hidden" style="clip: rect(0, 50vw, 100vh, 25vw); clip: rect(0, 2, 2, 0)">
                <rect width="40" height="20" fill="lime"/>
            </svg>
        """, width = 40, height = 20)
        // CSS unitless rect(0, 2, 2, 0) is rejected, keeping rect(0, 50vw, 100vh, 25vw) -> x=[10..19], y=[0..19]
        assertEquals(0, pixels[5, 10].toArgb(), "left of 25vw clip")
        assertEquals(0xff00ff00.toInt(), pixels[15, 10].toArgb(), "inside 25vw..50vw clip")
        assertEquals(0, pixels[25, 10].toArgb(), "right of 50vw clip")
    }

    private fun render(body: String, width: Int, height: Int): PixelMap = requireNotNull(renderSvgImage(
        "<svg xmlns='http://www.w3.org/2000/svg' width='$width' height='$height'>$body</svg>".encodeToByteArray(),
        SvgParseOptions { maxBytes = 8192 },
        SvgRenderOptions { maxLayoutSide = width; maxRasterSide = maxOf(width, height) },
    )).bitmap.toPixelMap()
}
