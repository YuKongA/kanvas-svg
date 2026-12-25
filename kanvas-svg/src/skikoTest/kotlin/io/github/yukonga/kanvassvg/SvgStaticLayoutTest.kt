package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SvgStaticLayoutTest {
    private fun pixels(body: String) = assertNotNull(renderSvgImage(
        """<svg xmlns="http://www.w3.org/2000/svg" width="40" height="16">$body</svg>""".encodeToByteArray(),
        SvgParseOptions { maxBytes = 4096 },
        SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = 40 },
    )).bitmap.toPixelMap()

    @Test
    fun colorMixInterpolatesPremultipliedColorsAndNormalizesWeights() = svgRasterTest {
        val image = pixels("""
            <g color="red">
                <rect width="8" height="16" fill="color-mix(in srgb, currentColor 75%, blue)"/>
                <rect x="8" width="8" height="16" fill="color-mix(in srgb-linear, black, white)"/>
                <rect x="16" width="8" height="16" fill="color-mix(in srgb, 25% lime, transparent 25%)"/>
                <rect x="24" width="8" height="16" fill="color-mix(in hsl longer hue, red, blue)"/>
                <rect x="32" width="8" height="16" fill="blue" style="fill:color-mix(in srgb, lime 0%, red 0%)"/>
            </g>
        """)
        assertEquals(0xffbf0040.toInt(), image[4, 8].toArgb())
        assertEquals(0xffbcbcbc.toInt(), image[12, 8].toArgb())
        assertEquals(0x4000ff00, image[20, 8].toArgb())
        assertEquals(Color.Green, image[28, 8])
        assertEquals(Color.Blue, image[36, 8])
    }

    @Test
    fun projectedTransformsComposeBeforeFlatteningOntoTheSvgPlane() = svgRasterTest {
        val image = pixels("""
            <rect width="4" height="4" fill="red" style="transform:translate(2px,2px) perspective(20px) translateZ(10px)"/>
            <rect width="8" height="8" fill="blue" style="transform:translate3d(15px,2px,0) rotateY(60deg) rotate3d(0,1,0,-60deg)"/>
            <rect width="8" height="8" fill="lime" style="transform:matrix3d(1,0,0,0,0,1,0,0,0,0,1,0,28,2,0,1) rotateX(60deg)"/>
        """)
        assertEquals(Color.Red, image[8, 8])
        assertEquals(Color.Transparent, image[11, 8])
        assertEquals(Color.Blue, image[21, 8])
        assertEquals(Color.Green, image[32, 4])
        assertEquals(Color.Transparent, image[32, 8])
    }

    @Test
    fun constrainedTransformsBypassAncestorsButKeepTheRootViewBoxAndLayer() = svgRasterTest {
        val image = pixels("""
            <svg x="20" width="12" height="16" viewBox="0 0 12 16" overflow="visible">
                <g transform="translate(2 0) scale(2)" opacity=".5">
                    <rect x="2" y="2" width="4" height="4" fill="red" transform="ref(svg)"/>
                    <rect width="4" height="4" fill="lime" transform="ref(svg, 10 8)"/>
                </g>
                <g transform="scale(0)">
                    <rect width="4" height="4" fill="blue" transform="ref ( svg 16 , 4 )"/>
                </g>
                <rect width="4" height="4" fill="yellow" transform="translate(7 2)"/>
            </svg>
        """)
        assertEquals(0x80ff0000.toInt(), image[3, 3].toArgb())
        assertEquals(0x8000ff00.toInt(), image[11, 9].toArgb())
        assertEquals(Color.Blue, image[17, 5])
        assertEquals(Color.Yellow, image[28, 3])
        assertEquals(Color.Transparent, image[24, 7])

        val root = assertNotNull(renderSvgImage(
            """
                <svg xmlns="http://www.w3.org/2000/svg" width="40" height="16" viewBox="4 8 20 8">
                    <g transform="translate(9 1)"><rect width="4" height="4" fill="red" transform="ref(svg, 6, 10)"/></g>
                </svg>
            """.trimIndent().encodeToByteArray(),
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = 40 },
        )).bitmap.toPixelMap()
        assertEquals(Color.Red, root[5, 5])
        assertEquals(Color.Transparent, root[3, 5])
        assertEquals(Color.Transparent, root[12, 5])
    }

    @Test
    fun constrainedTransformsRejectIncompleteOrCombinedReferences() = svgRasterTest {
        for (value in listOf("ref(svg, 1)", "ref(svg, 1-2)", "ref(svg, 1px, 2)", "ref(svg) translate(2)")) {
            val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="40" height="16"><rect width="4" height="4" transform="$value"/></svg>"""
            assertNull(renderSvgImage(
                svg.encodeToByteArray(),
                SvgParseOptions { maxBytes = 4096 },
                SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = 40 },
            ), value)
        }
    }

    @Test
    fun relativeBearingUsesPreviousCurveTangentAndLeavesAbsoluteCoordinatesAlone() = svgRasterTest {
        val actual = pixels("""<path d="M2 2 Q10 2 10 6 b0 h6 B0 h12 V2Z" fill="red"/>""")
        val expected = pixels("""<path d="M2 2 Q10 2 10 6 L10 12 L22 12 V2Z" fill="red"/>""")
        assertEquals(Color.Red, expected[15, 10])
        for (y in 0 until 16) for (x in 0 until 40) assertEquals(expected[x, y], actual[x, y], "($x,$y)")
    }

    @Test
    fun siblingStackLevelsDoNotChangeSelectorOrder() = svgRasterTest {
        val image = pixels("""
            <style>rect:first-of-type { z-index: 2; fill: red } rect:last-child { z-index: -1 }</style>
            <rect width="8" height="16"/>
            <rect width="24" height="16" fill="blue"/>
            <rect x="16" width="8" height="16" fill="lime"/>
            <rect width="40" height="16" fill="yellow"/>
        """)
        assertEquals(Color.Red, image[4, 8])
        assertEquals(Color.Blue, image[12, 8])
        assertEquals(Color.Green, image[20, 8])
        assertEquals(Color.Yellow, image[32, 8])
    }

    @Test
    fun singularTransformsInsideFiltersDoNotCrashOrAbortSiblings() = svgRasterTest {
        val image = pixels("""
            <defs>
                <filter id="blur"><feGaussianBlur stdDeviation="1"/></filter>
                <filter id="bg"><feImage result="a"/><feComposite in="BackgroundImage" in2="SourceGraphic" operator="over"/></filter>
            </defs>
            <g enable-background="new">
                <g transform="scale(0)">
                    <g filter="url(#blur)"><rect width="6" height="6" fill="red" transform="ref(svg)"/></g>
                    <rect width="6" height="6" fill="red" filter="url(#bg)"/>
                </g>
                <rect x="20" y="2" width="12" height="12" fill="lime"/>
            </g>
        """)
        assertEquals(Color.Green, image[26, 8])
    }

    @Test
    fun bearingRotationRotatesVerticalAxisOrthogonally() = svgRasterTest {
        val image = pixels("""
            <path d="M12 2 B90 h6 v6 h-6 Z" fill="red"/>
            <path d="M26 2 B45 h8 v8 h-8 Z" fill="blue"/>
        """)
        assertEquals(Color.Red, image[9, 5])
        assertEquals(Color.Transparent, image[15, 5])
        assertEquals(Color.Blue, image[26, 8])
    }

    @Test
    fun groupTransformBoxStrokeBoxUsesStrokeBounds() = svgRasterTest {
        val image = pixels("""
            <g style="transform-box: stroke-box; transform-origin: 0 0; transform: scale(2)">
                <rect x="10" y="4" width="6" height="4" fill="lime" stroke="lime" stroke-width="4" stroke-linejoin="arcs"/>
            </g>
        """)
        assertEquals(Color.Green, image[10, 4])
        assertEquals(Color.Transparent, image[4, 4])
    }

    @Test
    fun rec2020UsesItuBt2020PiecewiseTransferFunction() = svgRasterTest {
        val image = pixels("""<rect width="16" height="16" fill="color(rec2020 0.5 0.5 0.5)"/>""")
        val rgb = image[8, 8].toArgb()
        val red = (rgb ushr 16) and 0xff
        val green = (rgb ushr 8) and 0xff
        val blue = rgb and 0xff
        assertEquals(red, green)
        assertEquals(green, blue)
        assertEquals(139, red)
    }

    @Test
    fun radialGradientWithZeroRadiusPaintsLastStopColor() = svgRasterTest {
        val image = pixels("""
            <defs>
                <radialGradient id="zero" r="0">
                    <stop offset="0" stop-color="red"/>
                    <stop offset="1" stop-color="lime"/>
                </radialGradient>
                <radialGradient id="same" gradientUnits="userSpaceOnUse" cx="28" cy="8" r="4" fr="4">
                    <stop offset="0" stop-color="red"/>
                    <stop offset="1" stop-color="lime"/>
                </radialGradient>
            </defs>
            <rect width="16" height="16" fill="url(#zero)"/>
            <rect x="20" width="16" height="16" fill="url(#same)"/>
        """)
        assertEquals(Color.Green, image[8, 8])
        assertEquals(Color.Transparent, image[28, 8])
    }

    @Test
    fun largeRasterSideDoesNotOverflowPixelBudget() = svgRasterTest {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="16" height="16">
                <defs><filter id="b"><feGaussianBlur stdDeviation="0"/></filter></defs>
                <rect width="16" height="16" fill="lime" filter="url(#b)"/>
            </svg>
        """.trimIndent().encodeToByteArray()
        val rendered = assertNotNull(renderSvgImage(
            svg,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = Int.MAX_VALUE },
        ))
        assertEquals(Color.Green, rendered.bitmap.toPixelMap()[8, 8])
    }

    @Test
    fun missingViewBoxSingleDimensionUsesDefault300x150Fallback() = svgRasterTest {
        val wide = assertNotNull(renderSvgImage(
            """<svg xmlns="http://www.w3.org/2000/svg" width="200"><rect width="200" height="150" fill="lime"/></svg>""".encodeToByteArray(),
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 400; maxRasterSide = 200 },
        ))
        assertEquals(200, wide.width)
        assertEquals(150, wide.height)

        val tall = assertNotNull(renderSvgImage(
            """<svg xmlns="http://www.w3.org/2000/svg" height="100"><rect width="300" height="100" fill="lime"/></svg>""".encodeToByteArray(),
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 400; maxRasterSide = 300 },
        ))
        assertEquals(300, tall.width)
        assertEquals(100, tall.height)
    }

    @Test
    fun remResolvesAgainstRootFontSizeInsteadOfCurrentFontSize() = svgRasterTest {
        val image = assertNotNull(renderSvgImage(
            """
                <svg xmlns="http://www.w3.org/2000/svg" width="40" height="16" font-size="10">
                    <g font-size="20">
                        <rect width="1.5rem" height="16" fill="lime"/>
                    </g>
                </svg>
            """.trimIndent().encodeToByteArray(),
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = 40 },
        )).bitmap.toPixelMap()
        assertEquals(Color.Green, image[12, 8])
        assertEquals(Color.Transparent, image[20, 8])
    }

    @Test
    fun clipPathIgnoresOwnDisplayNoneAndAppliesObjectBoundingBoxBeforeNestedClip() = svgRasterTest {
        val image = pixels("""
            <defs>
                <clipPath id="outer"><rect x="10" y="0" width="10" height="16"/></clipPath>
                <clipPath id="hidden" display="none"><rect x="0" y="0" width="8" height="16"/></clipPath>
                <clipPath id="nested" clipPathUnits="objectBoundingBox" clip-path="url(#outer)">
                    <rect x="0" y="0" width="1" height="1"/>
                </clipPath>
            </defs>
            <rect width="16" height="16" fill="lime" clip-path="url(#hidden)"/>
            <rect x="8" width="16" height="16" fill="blue" clip-path="url(#nested)"/>
        """)
        assertEquals(Color.Green, image[4, 8])
        assertEquals(Color.Transparent, image[9, 8])
        assertEquals(Color.Blue, image[14, 8])
        assertEquals(Color.Transparent, image[22, 8])
    }

    @Test
    fun markerRefKeywordsUseViewBoxOriginAndNegativeMarkerSizeFallsBackToThree() = svgRasterTest {
        val image = pixels("""
            <defs>
                <marker id="dot" viewBox="-10 -10 20 20" refX="center" refY="center"
                        markerUnits="userSpaceOnUse" markerWidth="-4" markerHeight="-4">
                    <rect x="-10" y="-10" width="20" height="20" fill="lime"/>
                </marker>
            </defs>
            <path d="M10 8 H20" stroke="none" marker-start="url(#dot)"/>
        """)
        assertEquals(Color.Green, image[10, 8])
        assertEquals(Color.Transparent, image[6, 8])
    }

    @Test
    fun spotLightNegativeExponentAndZeroDivisorConvolveDoNotCrash() = svgRasterTest {
        val image = pixels("""
            <defs>
                <filter id="spot">
                    <feSpecularLighting specularExponent="100" lighting-color="white">
                        <feSpotLight x="0" y="0" z="5" pointsAtX="20" pointsAtY="8" pointsAtZ="0" specularExponent="-10000"/>
                    </feSpecularLighting>
                </filter>
                <filter id="conv">
                    <feConvolveMatrix order="1" kernelMatrix="1" divisor="0"/>
                </filter>
            </defs>
            <rect width="16" height="16" fill="red" filter="url(#spot)"/>
            <rect x="20" width="16" height="16" fill="lime" filter="url(#conv)"/>
        """)
        assertEquals(Color.Green, image[28, 8])
    }
}
