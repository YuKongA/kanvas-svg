package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SvgLinearCompositingTest {
    @Test
    fun compositesPaintAndGroupOpacityInTheSelectedColorSpace() = svgRasterTest {
        val pixels = render("""
            <rect width="40" height="16" fill="black"/>
            <g color-interpolation="linearRGB">
                <rect width="8" height="16" fill="white" fill-opacity=".5"/>
                <rect x="8" width="8" height="16" fill="white" fill-opacity=".5" color-interpolation="sRGB"/>
                <g opacity=".5" transform="translate(16 0)">
                    <rect width="6" height="16" fill="white"/>
                    <rect x="2" width="6" height="16" fill="white"/>
                </g>
                <rect x="26" y="3" width="8" height="10" fill="white" stroke="black" stroke-width="4" stroke-opacity=".5"/>
            </g>
        """)
        val halfLinear = Color(0xffbcbcbc)
        // 0.5 linear encodes to sRGB byte 188. Group opacity is applied once over overlapping children.
        assertEquals(halfLinear, pixels[4, 8])
        assertEquals(Color(0xff808080), pixels[12, 8])
        assertEquals(halfLinear, pixels[20, 8])
        assertEquals(halfLinear, pixels[17, 8])
        assertEquals(Color(0xffbbbbbb), pixels[27, 8])
        assertEquals(Color.White, pixels[30, 8])
    }

    @Test
    fun usesTheCompositingColorSpaceAfterClippingAndInsideIsolatedGroups() = svgRasterTest {
        val pixels = render("""
            <defs><clipPath id="half"><rect width="4" height="8"/></clipPath></defs>
            <rect width="40" height="16" fill="#808080"/>
            <rect width="8" height="8" fill="#808080" color-interpolation="linearRGB"
                  style="mix-blend-mode: screen" clip-path="url(#half)"/>
            <rect x="8" width="8" height="8" fill="#808080" style="mix-blend-mode: screen"/>
            <g transform="translate(16 0)" style="isolation: isolate">
                <rect width="8" height="8" fill="black"/>
                <rect width="4" height="8" fill="white" opacity=".5" color-interpolation="linearRGB"/>
            </g>
        """)
        // Screen applies 1 - (1 - c)^2 with c decoded only for linearRGB.
        assertEquals(Color(0xffa7a7a7), pixels[2, 4])
        assertEquals(Color(0xff808080), pixels[5, 4])
        assertEquals(Color(0xffc0c0c0), pixels[12, 4])
        assertEquals(Color(0xffbcbcbc), pixels[18, 4])
        assertEquals(Color.Black, pixels[22, 4])
    }

    @Test
    fun embeddedSvgCompositesAgainstItsOwnBackdrop() = svgRasterTest {
        val image = SvgImageResource(SVG_MIME_TYPE, """
            <svg xmlns="http://www.w3.org/2000/svg" width="8" height="8" color-interpolation="linearRGB">
                <rect width="8" height="8" fill="black"/>
                <rect width="4" height="8" fill="white" fill-opacity=".5"/>
            </svg>
        """.trimIndent().encodeToByteArray())
        val pixels = render("""
            <rect width="40" height="16" fill="red"/>
            <image href="image.svg" x="8" y="4" width="8" height="8"/>
        """) { image }
        assertEquals(Color.Red, pixels[7, 8])
        assertEquals(Color(0xffbcbcbc), pixels[10, 8])
        assertEquals(Color.Black, pixels[14, 8])
        assertEquals(Color.Red, pixels[17, 8])
    }

    private fun render(body: String, resolver: SvgImageResolver? = null) = assertNotNull(renderSvgImage(
        """<svg xmlns="http://www.w3.org/2000/svg" width="40" height="16">$body</svg>""".encodeToByteArray(),
        SvgParseOptions { maxBytes = 16_384 },
        SvgRenderOptions {
            maxLayoutSide = 40
            maxRasterSide = 40
            imageResolver = resolver
        },
    )).bitmap.toPixelMap()
}
