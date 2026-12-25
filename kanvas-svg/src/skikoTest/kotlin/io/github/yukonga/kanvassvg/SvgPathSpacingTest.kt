package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SvgPathSpacingTest {
    @Test
    fun automaticSpacingAdjustsCurvesAndKeepsStraightBaseline() = svgRasterTest {
        fun render(path: String, spacing: String) = assertNotNull(renderSvgImage(
            """<svg width="64" height="48">
                <path id="baseline" d="$path" fill="none"/>
                <text font-family="monospace" font-size="18">
                    <textPath href="#baseline" spacing="$spacing">MMMM</textPath>
                </text>
            </svg>""".encodeToByteArray(),
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 64; maxRasterSide = 64 },
        )).bitmap.toPixelMap()

        val straight = "M2 30 H62"
        val curve = "M8 35 A18 18 0 0 1 44 35"
        val straightExact = render(straight, "exact")
        val straightAuto = render(straight, "auto")
        val curveExact = render(curve, "exact")
        val curveAuto = render(curve, "auto")
        var changed = false
        for (y in 0 until 48) for (x in 0 until 64) {
            assertEquals(straightExact[x, y], straightAuto[x, y])
            changed = changed || curveExact[x, y] != curveAuto[x, y]
        }
        assertTrue(changed)
    }
}
