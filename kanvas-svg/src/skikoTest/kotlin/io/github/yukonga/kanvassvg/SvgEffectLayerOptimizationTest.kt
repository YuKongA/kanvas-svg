package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SvgEffectLayerOptimizationTest {

    @Test
    fun opacityAndBlendWithFilterAndMaskCompositeAfterEffects() = svgRasterTest {
        val direct = assertNotNull(
            renderSvgImage(
                """
                <svg xmlns="http://www.w3.org/2000/svg" width="96" height="32">
                  <defs>
                    <filter id="blur" x="-50%" y="-50%" width="200%" height="200%">
                      <feGaussianBlur stdDeviation="1"/>
                    </filter>
                    <filter id="idBlur">
                      <feGaussianBlur stdDeviation="0"/>
                    </filter>
                    <mask id="halfMask" maskUnits="userSpaceOnUse" x="0" y="0" width="96" height="32">
                      <rect x="64" y="0" width="16" height="32" fill="#ffffff"/>
                    </mask>
                  </defs>
                  <rect width="96" height="32" fill="#ffffff"/>
                  <rect x="4" y="4" width="24" height="24" fill="#ff0000" opacity="0.5" filter="url(#blur)"/>
                  <rect x="36" y="4" width="24" height="24" fill="#00ff00" style="mix-blend-mode:multiply" opacity="0.5" filter="url(#idBlur)"/>
                  <rect x="64" y="4" width="28" height="24" fill="#0000ff" opacity="0.5" mask="url(#halfMask)"/>
                </svg>
                """.trimIndent().encodeToByteArray(),
                renderOptions = SvgRenderOptions { maxRasterScale = 1f },
            ),
        ).bitmap.toPixelMap()

        // Blurred red rect at 50% opacity over white: interior is ~#ff8080, outside stays white.
        val blurCenter = direct[16, 16].toArgb()
        assertEquals(0xff, (blurCenter ushr 16) and 0xff)
        assertTrue(((blurCenter ushr 8) and 0xff) in 126..130)
        assertTrue((blurCenter and 0xff) in 126..130)

        // Identity blur fast path with multiply + 0.5 opacity over white: ~#80ff80.
        val idCenter = direct[48, 16].toArgb()
        assertTrue(((idCenter ushr 16) and 0xff) in 126..130)
        assertEquals(0xff, (idCenter ushr 8) and 0xff)
        assertTrue((idCenter and 0xff) in 126..130)

        // Masked blue rect at 50% opacity: inside mask ~#8080ff, outside mask remains white.
        val maskInside = direct[72, 16].toArgb()
        assertTrue(((maskInside ushr 16) and 0xff) in 126..130)
        assertTrue(((maskInside ushr 8) and 0xff) in 126..130)
        assertEquals(0xff, maskInside and 0xff)
        assertEquals(0xffffffff.toInt(), direct[86, 16].toArgb())
    }

    @Test
    fun oversizedGaussianBlurRegionPreservesBlurTailAndRespectsEdgeModeDuplicate() = svgRasterTest {
        val tight = assertNotNull(
            renderSvgImage(
                """
                <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64" width="64" height="64">
                  <defs>
                    <filter id="b" x="-50%" y="-50%" width="200%" height="200%">
                      <feGaussianBlur stdDeviation="2"/>
                    </filter>
                  </defs>
                  <rect x="20" y="20" width="24" height="24" fill="#ff0000" filter="url(#b)"/>
                </svg>
                """.trimIndent().encodeToByteArray(),
                renderOptions = SvgRenderOptions { maxRasterScale = 1f },
            ),
        ).bitmap.toPixelMap()

        // Blur tail extends beyond [20, 44] without being clipped, while far corner stays transparent.
        assertEquals(0xffff0000.toInt(), tight[32, 32].toArgb())
        assertTrue((tight[18, 32].toArgb() ushr 24) in 20..180)
        assertEquals(0, tight[2, 2].toArgb())

        // edgeMode="duplicate" must still sample from the declared filter region boundary.
        val duplicated = assertNotNull(
            renderSvgImage(
                """
                <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64" width="64" height="64">
                  <defs>
                    <filter id="dup" x="0%" y="0%" width="100%" height="100%">
                      <feGaussianBlur stdDeviation="4" edgeMode="duplicate"/>
                    </filter>
                  </defs>
                  <rect x="0" y="0" width="64" height="64" fill="#00ff00" filter="url(#dup)"/>
                </svg>
                """.trimIndent().encodeToByteArray(),
                renderOptions = SvgRenderOptions { maxRasterScale = 1f },
            ),
        ).bitmap.toPixelMap()

        assertEquals(0xff00ff00.toInt(), duplicated[0, 0].toArgb())
        assertEquals(0xff00ff00.toInt(), duplicated[63, 63].toArgb())
    }

    @Test
    fun multiMaskAndShadowIconRendersWhileExcessiveLayersStillHitBudgetLimit() = svgRasterTest {
        val multiShadowIcon = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48" width="1024" height="1024">
              <defs>
                <mask id="m0" maskUnits="userSpaceOnUse" x="0" y="0" width="48" height="48">
                  <rect x="4" y="4" width="40" height="18" rx="4" fill="#ffffff"/>
                </mask>
                <mask id="m1" maskUnits="userSpaceOnUse" x="0" y="0" width="48" height="48">
                  <rect x="4" y="14" width="40" height="18" rx="4" fill="#ffffff"/>
                </mask>
                <mask id="m2" maskUnits="userSpaceOnUse" x="0" y="0" width="48" height="48">
                  <rect x="4" y="24" width="40" height="18" rx="4" fill="#ffffff"/>
                </mask>
                <filter id="f1" x="-50%" y="-50%" width="200%" height="200%">
                  <feGaussianBlur stdDeviation="0.4"/>
                </filter>
                <filter id="f2" x="-50%" y="-50%" width="200%" height="200%">
                  <feGaussianBlur stdDeviation="0.6"/>
                </filter>
              </defs>
              <rect x="4" y="4" width="40" height="18" fill="#152337" opacity="0.22" filter="url(#f1)"/>
              <rect x="4" y="4" width="40" height="18" fill="#152337" opacity="0.11" filter="url(#f2)"/>
              <g mask="url(#m0)"><rect x="0" y="0" width="48" height="48" fill="#6490b5"/></g>
              <rect x="4" y="14" width="40" height="18" fill="#152337" opacity="0.22" filter="url(#f1)"/>
              <rect x="4" y="14" width="40" height="18" fill="#152337" opacity="0.11" filter="url(#f2)"/>
              <g mask="url(#m1)"><rect x="0" y="0" width="48" height="48" fill="#3d74a2"/></g>
              <rect x="4" y="24" width="40" height="18" fill="#152337" opacity="0.22" filter="url(#f1)"/>
              <rect x="4" y="24" width="40" height="18" fill="#152337" opacity="0.11" filter="url(#f2)"/>
              <g mask="url(#m2)"><rect x="0" y="0" width="48" height="48" fill="#1e3a5f"/></g>
              <rect x="14" y="14" width="20" height="20" fill="#152337" opacity="0.2" filter="url(#f1)"/>
              <rect x="14" y="14" width="20" height="20" fill="#152337" opacity="0.14" filter="url(#f2)"/>
              <rect x="14" y="14" width="20" height="20" fill="#ffffff"/>
            </svg>
        """.trimIndent().encodeToByteArray()

        val rendered = assertIs<SvgResult.Success<SvgImageRaster>>(
            renderSvgImageResult(multiShadowIcon),
        ).value
        assertEquals(1024, rendered.width)
        assertEquals(1024, rendered.height)
        assertEquals(2048, rendered.bitmap.width)
        assertEquals(2048, rendered.bitmap.height)

        // Safety budget must still reject excessive full-canvas intermediate layers.
        val maskLayers = (1..24).joinToString("") {
            """<g mask="url(#m)"><rect width="64" height="64" fill="#ff0000"/></g>"""
        }
        val excessive = """
            <svg xmlns="http://www.w3.org/2000/svg" width="64" height="64">
              <defs><mask id="m" maskUnits="userSpaceOnUse" x="0" y="0" width="64" height="64"><rect width="64" height="64" fill="#fff"/></mask></defs>
              $maskLayers
            </svg>
        """.trimIndent().encodeToByteArray()
        val failure = assertIs<SvgResult.Failure>(
            renderSvgImageResult(
                excessive,
                renderOptions = SvgRenderOptions { maxRasterSide = 64; maxRasterScale = 1f },
            ),
        )
        assertEquals(SvgFailureReason.RenderLimitExceeded, failure.reason)
    }
}
