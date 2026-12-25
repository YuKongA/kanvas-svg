package io.github.yukonga.kanvassvg

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SvgTextDecorationDeviceTest {
    @Test
    fun verticalDottedUnderlineFollowsTheTextColumnWithGaps() {
        val solid = render("""
            <text x="144" y="12" writing-mode="vertical-rl" style="text-orientation: upright"
                  text-decoration="underline">XXXXXXXXXX</text>
        """)
        val dotted = render("""
            <text x="144" y="12" writing-mode="vertical-rl"
                  style="text-orientation: upright; text-decoration-line: underline; text-decoration-style: dotted">XXXXXXXXXX</text>
        """)
        val rows = 32..224
        fun Bitmap.hasInk(row: Int) = (0 until width).any { x -> Color.alpha(getPixel(x, row)) > 0 }
        assertTrue(rows.all { y -> solid.hasInk(y) })
        assertTrue(rows.any { y -> dotted.hasInk(y) })
        assertTrue(rows.any { y -> !dotted.hasInk(y) })
    }

    @Test
    fun strokeOnlyDecorationUsesTheOriginatingElementPaint() {
        val ink = render("""
            <text x="12" y="132" fill="none" stroke="blue" stroke-width="2"
                  style="text-decoration: lime double underline">
                <tspan fill="none" stroke="red" style="text-decoration-style: solid">XXXXXXXXXX</tspan>
            </text>
        """)
        val column = (128..191).map { y -> ink.getPixel(60, y) }
        assertTrue(Color.BLUE in column)
        assertEquals(0, column.count { pixel -> Color.red(pixel) > 0 || Color.green(pixel) > 0 })
        val edges = column.indices.count { row ->
            Color.alpha(column[row]) > 0 && (row == 0 || Color.alpha(column[row - 1]) == 0)
        }
        assertEquals(4, edges)
    }

    private fun render(content: String): Bitmap = checkNotNull(renderSvgImage(
        """
        <svg xmlns="http://www.w3.org/2000/svg" width="320" height="288"
             font-family="DecorationFixture, sans-serif" font-size="128">
            <defs><font horiz-adv-x="200" vert-adv-y="200"><font-face font-family="DecorationFixture" units-per-em="1000"/>
                <glyph unicode="X"/>
            </font></defs>
            $content
        </svg>
        """.trimIndent().encodeToByteArray(),
        SvgParseOptions { maxBytes = 4096 },
        SvgRenderOptions { maxLayoutSide = 320; maxRasterSide = 320 },
    )).bitmap.asAndroidBitmap()
}
