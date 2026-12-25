package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SvgLayeredMaskTest {
    private val red = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGP4z8AAAAMBAQDJ/pLvAAAAAElFTkSuQmCC"
    private val windows = """
        <mask id="a" maskUnits="userSpaceOnUse" x="0" y="0" width="16" height="12">
            <rect width="24" height="12" fill="white"/>
        </mask>
        <mask id="b" maskUnits="userSpaceOnUse" x="8" y="0" width="16" height="12">
            <rect width="24" height="12" fill="white"/>
        </mask>
    """

    @Test
    fun compositesIndependentMaskRegionsWithTheFirstLayerOnTop() = svgRasterTest {
        for ((operation, visible) in mapOf("add" to "111", "subtract" to "100", "intersect" to "010", "exclude" to "101")) {
            val pixels = render("""
                $windows
                <rect width="24" height="12" fill="red" mask-image="url('#a'), url(#b)" mask-composite="$operation"/>
            """)
            for ((index, value) in visible.withIndex()) {
                assertEquals(if (value == '1') Color.Red else Color.Transparent, pixels[4 + index * 8, 6], "$operation $index")
            }
        }
    }

    @Test
    fun shorterListsRepeatAndInvalidReferencesContributeTransparentLayers() = svgRasterTest {
        val pixels = render("""
            $windows
            <rect width="24" height="4" fill="red" mask="url(#missing) intersect, url(#b)"/>
            <rect y="4" width="24" height="4" fill="lime" mask-image="url(#a), none, url(#b)" mask-composite="exclude"/>
            <rect y="8" width="24" height="4" fill="blue" mask-image="url(#wrong)"/>
            <defs><rect id="wrong" width="24" height="12"/></defs>
        """)
        assertEquals(Color.Transparent, pixels[12, 2])
        assertEquals(Color.Green, pixels[4, 6])
        assertEquals(Color.Transparent, pixels[12, 6])
        assertEquals(Color.Green, pixels[20, 6])
        assertEquals(Color.Transparent, pixels[12, 10])
    }

    @Test
    fun modeOverridesMaskTypeAndCombinesPartialCoverageBeforeGroupOpacity() = svgRasterTest {
        val pixels = render("""
            <mask id="black" mask-type="alpha" maskContentUnits="objectBoundingBox">
                <rect width="1" height="1" opacity=".5"/>
            </mask>
            <rect width="8" height="12" mask="url(#black) luminance"/>
            <rect x="8" width="8" height="12" mask="url(#black)"/>
            <g opacity=".5" style="mask: url(#black) subtract, url(#black) alpha">
                <rect x="16" width="8" height="12" fill="blue"/>
            </g>
        """)
        assertEquals(Color.Transparent, pixels[4, 6])
        assertTrue(pixels[12, 6].toArgb() ushr 24 in 127..128)
        assertTrue(pixels[20, 6].toArgb() ushr 24 in 31..33)
    }

    @Test
    fun shorthandResetsAllLayersAfterSubstitutionAndInvalidDeclarationsDoNotWin() = svgRasterTest {
        val pixels = render("""
            $windows
            <style>
                .paint { --windows: url(#a), url(#b); mask-composite: intersect; mask: var(--windows);
                         mask: url(#missing) subtract subtract; mask-image: url(#missing), ; }
            </style>
            <rect class="paint" width="24" height="6" fill="red"/>
            <rect width="24" y="6" height="6" fill="blue" style="mask: url(#missing); mask: none"/>
        """)
        assertEquals(Color.Red, pixels[4, 3])
        assertEquals(Color.Red, pixels[20, 3])
        assertEquals(Color.Blue, pixels[12, 9])
    }

    @Test
    fun positionsEmbeddedPngAtAnInsetAndRepeatsOnlyTheSpecifiedAxis() = svgRasterTest {
        val pixels = render("""
            <rect x="4" width="16" height="12" fill="blue"
                style="mask: url('$red') right 2px bottom 2px / 25% 4px no-repeat alpha,
                             url($red) center top / 2px 3px repeat-x luminance"/>
        """)
        assertEquals(Color.Blue, pixels[16, 8])
        assertEquals(Color.Transparent, pixels[19, 8])
        assertEquals(Color.Transparent, pixels[12, 8])
        assertEquals(Color.Transparent, pixels[16, 5])
        assertTrue(pixels[5, 1].toArgb() ushr 24 in 53..55)
        assertTrue(pixels[18, 1].toArgb() ushr 24 in 53..55)
    }

    @Test
    fun spacesTilesAndScalesAnAutoAxisAfterRounding() = svgRasterTest {
        val spaced = render("""
            <rect width="24" height="12" fill="red" mask-image="url($red)" mask-repeat="space no-repeat"
                  mask-position="center" mask-size="9px 4px"/>
        """)
        assertEquals(Color.Red, spaced[3, 6])
        assertEquals(Color.Transparent, spaced[12, 6])
        assertEquals(Color.Red, spaced[20, 6])
        assertEquals(Color.Transparent, spaced[3, 2])
        val rounded = render("""
            <rect width="24" height="12" fill="red" style="mask: url($red) left top / 10px auto round no-repeat"/>
        """)
        assertEquals(Color.Red, rounded[20, 11])
    }

    @Test
    fun shorthandClearsPreviousSizingAndRepeatBeforeApplyingNewLonghands() = svgRasterTest {
        val pixels = render("""
            <rect width="24" height="12" fill="blue" style="mask-size: 2px; mask-repeat: no-repeat;
                  mask-mode: luminance; mask: url($red); mask-position: center; mask-size: contain"/>
        """)
        assertEquals(Color.Blue, pixels[2, 6])
        assertEquals(Color.Blue, pixels[12, 6])
        assertEquals(Color.Blue, pixels[22, 6])
    }

    @Test
    fun gradientLayersApplyToTheirOwnImageTiles() = svgRasterTest {
        val pixels = render("""
            <rect width="24" height="12" fill="red" style="
                mask: linear-gradient(to right, black 0% 50%, transparent 50% 100%) 0 0 / 8px 100% repeat-x intersect,
                      radial-gradient(circle 5px at center, black 0% 90%, transparent 100%)"/>
        """)
        assertEquals(Color.Transparent, pixels[2, 6])
        assertEquals(Color.Red, pixels[10, 6])
        assertEquals(Color.Transparent, pixels[14, 6])
        assertEquals(Color.Transparent, pixels[10, 0])
    }

    @Test
    fun conicMaskRotatesClockwiseAroundTheCenterOfEachTile() = svgRasterTest {
        val pixels = render("""
            <rect width="24" height="12" fill="red" style="mask:
                conic-gradient(from calc(-1.5turn / 2) at 4px 6px in srgb,
                black 0deg calc(50% - 90deg), transparent 100grad 100%)
                left top / 12px 100% repeat-x"/>
        """)
        assertEquals(Color.Red, pixels[9, 9])
        assertEquals(Color.Red, pixels[21, 9])
        assertEquals(Color.Transparent, pixels[9, 2])
        assertEquals(Color.Transparent, pixels[2, 9])
        assertEquals(Color.Transparent, pixels[14, 9])
    }

    @Test
    fun conicDirectionsFollowTheElementTransform() = svgRasterTest {
        val pixels = render("""
            <rect width="10" height="8" fill="red" transform="translate(18 2) rotate(90)"
                  mask-image="conic-gradient(black 0deg 90deg, transparent 90deg)"/>
        """)
        assertEquals(Color.Red, pixels[16, 9])
        assertEquals(Color.Transparent, pixels[11, 9])
        assertEquals(Color.Transparent, pixels[16, 4])
    }

    @Test
    fun repeatingConicMaskUsesTheUnwrappedStopSpanAndPhase() = svgRasterTest {
        val pixels = render("""
            <rect width="24" height="12" fill="red" mask-image=
                "repeating-conic-gradient(black -45deg 0, transparent 0rad 45deg)"/>
        """)
        assertEquals(Color.Transparent, pixels[15, 1])
        assertEquals(Color.Red, pixels[17, 3])
        assertEquals(Color.Transparent, pixels[17, 8])
        assertEquals(Color.Red, pixels[15, 10])
    }

    @Test
    fun conicMaskInterpolatesFromOutOfRangeStopsAndThroughHints() = svgRasterTest {
        val outside = render("""
            <rect width="24" height="12" fill="red" mask-image="conic-gradient(black -.25turn, transparent 125%)"/>
        """)
        assertTrue(outside[17, 5].toArgb() ushr 24 in 171..174)
        assertTrue(outside[6, 5].toArgb() ushr 24 in 81..84)
        val hinted = render("""
            <rect width="24" height="12" fill="red" mask-image="conic-gradient(black, 25%, transparent)"/>
        """)
        assertTrue(hinted[16, 5].toArgb() ushr 24 in 130..134)
        val linearLight = render("""
            <rect width="24" height="12" fill="red" mask-mode="luminance"
                  mask-image="conic-gradient(in srgb-linear, black 0deg, white 180deg, black 1turn)"/>
        """)
        assertTrue(linearLight[17, 5].toArgb() ushr 24 in 180..184)
    }

    @Test
    fun zeroSpanConicRepetitionAveragesStopsAndInvalidAnglesPreserveEarlierDeclarations() = svgRasterTest {
        val average = render("""
            <rect width="24" height="12" fill="red" mask-image="repeating-conic-gradient(black 90deg, transparent 90deg)"/>
        """)
        assertEquals(128, average[1, 1].toArgb() ushr 24)
        assertEquals(128, average[20, 8].toArgb() ushr 24)
        val subpixel = render("""
            <rect width="24" height="12" fill="red" mask-image=
                "repeating-conic-gradient(black 0turn .000005turn, transparent .000005turn .00002turn)"/>
        """)
        assertEquals(64, subpixel[1, 1].toArgb() ushr 24)
        assertEquals(64, subpixel[20, 8].toArgb() ushr 24)
        val invalid = render("""
            <rect width="24" height="12" fill="red" style="mask-image: conic-gradient(transparent);
                mask-image: conic-gradient(from 90, black, black); mask-image: conic-gradient(black 12px, black)"/>
        """)
        assertEquals(Color.Transparent, invalid[12, 6])
    }

    @Test
    fun maskBorderPreservesTheUnfilledCenterAndCombinesWithMaskImage() = svgRasterTest {
        val ring = "mask-border: linear-gradient(transparent, transparent) 25% / 3px"
        val pixels = render("""
            <rect width="24" height="12" fill="red" style="$ring;
                mask-image: linear-gradient(to right, black 50%, transparent 50%)"/>
        """)
        assertEquals(Color.Transparent, pixels[1, 5])
        assertEquals(Color.Transparent, pixels[7, 1])
        assertEquals(Color.Red, pixels[7, 6])
        assertEquals(Color.Transparent, pixels[17, 6])
        val filled = render("""
            <rect width="24" height="12" fill="red"
                  style="$ring; mask-border-slice: 25% fill"/>
        """)
        assertEquals(Color.Transparent, filled[7, 6])
    }

    @Test
    fun maskBorderStretchesEachSourceSliceIntoItsOwnRegion() = svgRasterTest {
        val pixels = render("""
            <rect width="24" height="12" fill="red" style="mask-border:
                linear-gradient(to right, white 25%, transparent 25% 75%, white 75%) calc(50% / 2) / 3px"/>
        """)
        assertEquals(Color.Red, pixels[1, 1])
        assertEquals(Color.Transparent, pixels[12, 1])
        assertEquals(Color.Red, pixels[22, 6])
        assertEquals(Color.Red, pixels[12, 6])
    }

    @Test
    fun maskBorderModeIsIndependentOfMaskMode() = svgRasterTest {
        val pixels = render("""
            <rect width="12" height="12" fill="red" style="mask-border: url($red) 0 fill; mask-mode: luminance"/>
            <rect x="12" width="12" height="12" fill="red" style="mask-border: url($red) 0 fill luminance"/>
        """)
        assertEquals(Color.Red, pixels[5, 6])
        assertEquals(54, pixels[18, 6].toArgb() ushr 24)
    }

    @Test
    fun maskBorderSpaceLeavesEqualGuttersAroundTheEdgeTile() = svgRasterTest {
        val pixels = render("""
            <rect width="24" height="12" fill="red" style="
                mask-border: linear-gradient(white, white) 25% / 3px space stretch"/>
        """)
        assertEquals(Color.Red, pixels[1, 1])
        assertEquals(Color.Transparent, pixels[4, 1])
        assertEquals(Color.Red, pixels[10, 1])
        assertEquals(Color.Transparent, pixels[19, 1])
        assertEquals(Color.Red, pixels[22, 1])
        assertEquals(Color.Red, pixels[4, 6])
    }

    @Test
    fun maskShorthandResetsMaskBorderAndFailedBorderImagesAreIgnored() = svgRasterTest {
        val pixels = render("""
            <rect width="12" height="12" fill="red" style="
                mask-border: linear-gradient(transparent, transparent) 25% fill / 3px;
                --reset: none; mask: var(--reset)"/>
            <rect x="12" width="12" height="12" fill="blue" style="mask-border: url(missing.png) 25% fill / 3px"/>
        """)
        assertEquals(Color.Red, pixels[1, 1])
        assertEquals(Color.Blue, pixels[20, 6])
    }

    @Test
    fun combinesAnExternalMaskWithAResolvedVectorImage() = svgRasterTest {
        val external = SvgImageResource(SVG_MIME_TYPE, svg("""
            <mask id="left" maskContentUnits="objectBoundingBox"><rect width=".5" height="1" fill="white"/></mask>
            <rect width="24" height="6"/>
        """))
        val bytes = svg("""
            <rect width="24" height="12" fill="lime" style="mask: url(tile.svg#left) intersect, url(tile.svg)"/>
        """)
        val pixels = assertNotNull(renderSvgImage(
            bytes,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 24
                imageResolver = SvgImageResolver { href ->
                    if (href == "tile.svg") external else null
                }
            },
        )).bitmap.toPixelMap()
        assertEquals(Color.Green, pixels[4, 3])
        assertEquals(Color.Transparent, pixels[16, 3])
        assertEquals(Color.Transparent, pixels[4, 9])
    }

    @Test
    fun linearRgbMaskGradientInterpolatesAlphaSmoothly() = svgRasterTest {
        val pixels = render("""
            <rect width="24" height="12" fill="red"
                  style="mask-image: linear-gradient(to right in srgb-linear, white, transparent)"/>
        """)
        kotlin.test.assertTrue(pixels[0, 6].alpha > 0.9f)
        val midAlpha = pixels[12, 6].alpha
        kotlin.test.assertTrue(midAlpha in 0.42f..0.58f, "Expected ~0.5 alpha at midpoint, got $midAlpha")
        kotlin.test.assertTrue(pixels[23, 6].alpha < 0.1f)
    }

    @Test
    fun radialGradientMaskHandlesNegativeStopsWithoutCorruptingCenter() = svgRasterTest {
        val pixels = render("""
            <rect width="24" height="12" fill="red"
                  style="mask-image: radial-gradient(circle at 12px 6px, white -6px, transparent 6px)"/>
        """)
        val centerAlpha = pixels[12, 6].alpha
        kotlin.test.assertTrue(centerAlpha in 0.40f..0.60f, "Expected ~0.5 center alpha, got $centerAlpha")
        kotlin.test.assertTrue(pixels[22, 6].alpha < 0.05f)
    }

    private fun svg(body: String) = "<svg width='24' height='12' xmlns='http://www.w3.org/2000/svg'>$body</svg>".encodeToByteArray()
    private fun render(body: String): PixelMap = assertNotNull(renderSvgImage(
        svg(body),
        SvgParseOptions { maxBytes = 4096 },
        SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 24 },
    )).bitmap.toPixelMap()
}
