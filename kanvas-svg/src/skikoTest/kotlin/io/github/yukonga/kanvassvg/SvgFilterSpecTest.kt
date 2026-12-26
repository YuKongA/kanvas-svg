package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SvgFilterSpecTest {
    @Test
    fun specularLightingAllowsExponentAbove128AndScalesObjectBoundingBoxUniformly() = svgRasterTest {
        val pixels = render("""
            <defs>
                <filter id="highExp" filterUnits="userSpaceOnUse" x="0" y="0" width="20" height="20">
                    <feSpecularLighting surfaceScale="2" specularConstant="1" specularExponent="200" lighting-color="white">
                        <feDistantLight azimuth="0" elevation="90"/>
                    </feSpecularLighting>
                </filter>
                <filter id="obbLight" filterUnits="objectBoundingBox" primitiveUnits="objectBoundingBox" x="0" y="0" width="1" height="1">
                    <feDiffuseLighting surfaceScale="1" diffuseConstant="1" lighting-color="lime">
                        <fePointLight x="0.5" y="0.5" z="0.5"/>
                    </feDiffuseLighting>
                </filter>
            </defs>
            <rect width="12" height="12" fill="black" filter="url(#highExp)"/>
            <rect x="16" y="0" width="20" height="16" fill="black" filter="url(#obbLight)"/>
        """, width = 40, height = 20)
        // Overhead distant light (elevation=90) gives dot=1 -> full white specular even with specularExponent=200.
        assertEquals(0xffffffff.toInt(), pixels[6, 6].toArgb(), "specularExponent > 128 should render")
        // Center of OBB rect (26, 8) directly under point light (0.5, 0.5, 0.5) should be brighter than corner (17, 1).
        val center = pixels[26, 8].green
        val corner = pixels[17, 1].green
        assertTrue(center > corner + 0.1f, "OBB point light center ($center) should be brighter than corner ($corner)")
    }

    @Test
    fun filterPrimitiveSubregionResolvesViewportUnits() = svgRasterTest {
        val pixels = render("""
            <defs>
                <filter id="vwSub" filterUnits="userSpaceOnUse" x="0" y="0" width="40" height="16">
                    <feFlood x="25vw" y="0" width="25vw" height="100vh" flood-color="lime"/>
                </filter>
            </defs>
            <rect width="40" height="16" filter="url(#vwSub)"/>
        """, width = 40, height = 16)
        // 25vw of 40 = 10 -> lime in [10, 20)
        assertEquals(0, pixels[5, 8].toArgb())
        assertEquals(0xff00ff00.toInt(), pixels[15, 8].toArgb())
        assertEquals(0, pixels[25, 8].toArgb())
    }

    @Test
    fun turbulenceZeroOctavesIsTransparentBlackAndNoOpCssFilterIsolatesBlend() = svgRasterTest {
        val pixels = render("""
            <defs>
                <filter id="zeroOct" filterUnits="userSpaceOnUse" x="0" y="0" width="16" height="16">
                    <feTurbulence type="fractalNoise" baseFrequency="0.2" numOctaves="0"/>
                </filter>
            </defs>
            <rect width="16" height="16" fill="red" filter="url(#zeroOct)"/>
            <rect x="20" width="16" height="16" fill="red"/>
            <g style="filter: blur(0px)">
                <rect x="20" width="16" height="16" fill="lime" style="mix-blend-mode: multiply"/>
            </g>
        """, width = 40, height = 16)
        assertEquals(0, pixels[8, 8].toArgb(), "numOctaves=0 fractalNoise is transparent black")
        // Because filter: blur(0px) creates an isolated stacking context, lime with mix-blend-mode: multiply
        // blends against transparent group backdrop (producing lime), NOT against the red rect behind it (which would be black).
        assertEquals(0xff00ff00.toInt(), pixels[28, 8].toArgb(), "blur(0px) isolates mix-blend-mode children")
    }

    @Test
    fun feImagePreservesUserSpaceAspectRatioUnderNonUniformTransform() = svgRasterTest {
        val square = SvgImageResource(
            SVG_MIME_TYPE,
            "<svg xmlns='http://www.w3.org/2000/svg' width='10' height='10'><rect width='10' height='10' fill='lime'/></svg>".encodeToByteArray(),
        )
        val pixels = assertNotNull(renderSvgImage(
            """
            <svg xmlns="http://www.w3.org/2000/svg" width="40" height="20">
                <defs>
                    <filter id="img" filterUnits="userSpaceOnUse" x="0" y="0" width="20" height="20">
                        <feImage href="sq.svg" x="0" y="0" width="20" height="20" preserveAspectRatio="xMidYMid meet"/>
                    </filter>
                </defs>
                <g transform="scale(2 1)">
                    <rect width="20" height="20" filter="url(#img)"/>
                </g>
            </svg>
            """.trimIndent().encodeToByteArray(),
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 40
                maxRasterSide = 40
                imageResolver = SvgImageResolver { if (it == "sq.svg") square else null }
            },
        )).bitmap.toPixelMap()
        // In user space the feImage rect is 20x20 (square), matching the 10x10 square image,
        // so it fills all of [0..20] user space -> [0..40] device space under scale(2, 1)!
        assertEquals(0xff00ff00.toInt(), pixels[2, 10].toArgb(), "left edge filled under scale(2,1)")
        assertEquals(0xff00ff00.toInt(), pixels[37, 10].toArgb(), "right edge filled under scale(2,1)")
    }

    @Test
    fun bandedPixelTransfersAndPrecomputedRampsStayExactAcrossStripBoundaries() = svgRasterTest {
        val pixels = render("""
            <defs>
                <filter id="ds" filterUnits="userSpaceOnUse" x="0" y="0" width="24" height="160">
                    <feDropShadow dx="4" dy="0" stdDeviation="1" flood-color="blue"/>
                </filter>
                <filter id="conv" filterUnits="userSpaceOnUse" x="24" y="0" width="20" height="160" color-interpolation-filters="sRGB">
                    <feConvolveMatrix order="3" kernelMatrix="0 0 0 0 1 0 0 0 0" edgeMode="duplicate"/>
                </filter>
                <mask id="lum" maskUnits="userSpaceOnUse" x="44" y="0" width="20" height="160" mask-type="luminance">
                    <rect x="44" y="0" width="20" height="160" fill="white"/>
                </mask>
            </defs>
            <rect x="2" y="0" width="12" height="160" fill="red" filter="url(#ds)"/>
            <rect x="24" y="0" width="20" height="160" fill="lime" filter="url(#conv)"/>
            <rect x="44" y="0" width="20" height="160" fill="blue" mask="url(#lum)"/>
            <rect x="64" y="0" width="20" height="160" fill="red"/>
            <rect x="64" y="0" width="20" height="160" fill="lime" fill-opacity="0.5" color-interpolation="linearRGB"/>
            <rect x="84" y="0" width="20" height="160" fill="white"
                  style="mask-image: conic-gradient(in oklch, black 0deg, black 360deg)"/>
        """, width = 104, height = 160)
        val rows = intArrayOf(4, 63, 64, 65, 127, 128, 155)
        for (y in rows) {
            assertEquals(0xffff0000.toInt(), pixels[8, y].toArgb(), "feDropShadow foreground at y=$y")
            assertTrue(pixels[16, y].blue > 0.5f, "feDropShadow shifted shadow at y=$y")
            assertEquals(0xff00ff00.toInt(), pixels[34, y].toArgb(), "feConvolveMatrix identity at y=$y")
            assertEquals(0xff0000ff.toInt(), pixels[54, y].toArgb(), "luminance mask at y=$y")
            assertEquals(pixels[74, 4].toArgb(), pixels[74, y].toArgb(), "linearRGB composite strip continuity at y=$y")
            assertEquals(0xffffffff.toInt(), pixels[94, y].toArgb(), "oklch conic mask at y=$y")
        }
    }

    @Test
    fun patternTileCacheEvictionAndExternalLinearColorInterpolationWorkCleanly() = svgRasterTest {
        val patterns = buildString {
            append("<defs>")
            for (i in 0 until 72) {
                val color = if (i % 2 == 0) "#00ff00" else "#0000ff"
                append("<pattern id='p$i' width='4' height='4' patternUnits='userSpaceOnUse'><rect width='4' height='4' fill='$color'/></pattern>")
            }
            append("</defs>")
            for (i in 0 until 72) {
                append("<rect x='${(i % 12) * 4}' y='${(i / 12) * 4}' width='4' height='4' fill='url(#p$i)'/>")
            }
        }
        val pixels = render(patterns, width = 48, height = 24)
        assertEquals(0xff00ff00.toInt(), pixels[2, 2].toArgb(), "first pattern tile")
        assertEquals(0xff0000ff.toInt(), pixels[46, 22].toArgb(), "last pattern tile after eviction")

        val external = SvgImageResource(
            SVG_MIME_TYPE,
            "<svg xmlns='http://www.w3.org/2000/svg'><rect id='box' width='20' height='20' fill='lime' fill-opacity='0.5' color-interpolation='linearRGB'/></svg>".encodeToByteArray(),
        )
        val extPixels = assertNotNull(renderSvgImage(
            """
            <svg xmlns="http://www.w3.org/2000/svg" width="20" height="20">
                <rect width="20" height="20" fill="red"/>
                <g opacity="1">
                    <use href="ext.svg#box"/>
                </g>
            </svg>
            """.trimIndent().encodeToByteArray(),
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 20
                maxRasterSide = 20
                imageResolver = SvgImageResolver { if (it == "ext.svg") external else null }
            },
        )).bitmap.toPixelMap()
        // Linear-light 50% green over red produces brighter channels (~0.735 sRGB) than sRGB 50% (~0.50).
        assertTrue(extPixels[10, 10].red > 0.65f && extPixels[10, 10].green > 0.65f,
            "external <use> linearRGB should composite in linear light: ${extPixels[10, 10]}")
    }

    private fun render(body: String, width: Int, height: Int): PixelMap = requireNotNull(renderSvgImage(
        "<svg xmlns='http://www.w3.org/2000/svg' width='$width' height='$height'>$body</svg>".encodeToByteArray(),
        SvgParseOptions { maxBytes = 16384 },
        SvgRenderOptions { maxLayoutSide = maxOf(width, height); maxRasterSide = maxOf(width, height) },
    )).bitmap.toPixelMap()
}
