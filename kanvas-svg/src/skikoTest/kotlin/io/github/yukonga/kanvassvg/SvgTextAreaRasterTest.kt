package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SvgTextAreaRasterTest {
    @Test
    fun wrapsStyledWordsAndSuppressesTheWholeLineThatDoesNotFit() = svgRasterTest {
        val pixels = render("""
            <textArea x="4" y="3" width="32" height="43" font-size="16" line-increment="18">
              <tspan fill="red">HH</tspan> <tspan fill="lime">HH</tspan> <tspan fill="blue">HH</tspan>
            </textArea>
        """)
        val first = assertNotNull(ink(pixels, Color.Red))
        val second = assertNotNull(ink(pixels, Color.Green))
        assertEquals(first.left, second.left)
        assertEquals(18, second.top - first.top)
        assertNull(ink(pixels, Color.Blue))
    }

    @Test
    fun nestedAndConsecutiveBreaksContributeToInheritedDisplayAlignment() = svgRasterTest {
        fun renderAligned(align: String): PixelMap = render("""
            <g line-increment="16" text-align="center" display-align="$align">
              <textArea x="8" y="4" width="80" height="66" font-size="14"><tbreak/><tspan fill="red">H<tbreak/></tspan><tbreak style="line-increment:8"/><switch><tspan requiredFeatures="urn:unsupported" fill="blue">H</tspan><tspan fill="lime">H</tspan></switch></textArea>
            </g>
        """)
        val before = assertNotNull(ink(renderAligned("before"), Color.Red))
        val centered = assertNotNull(ink(renderAligned("center"), Color.Red))
        val afterPixels = renderAligned("after")
        val after = assertNotNull(ink(afterPixels, Color.Red))
        val second = assertNotNull(ink(afterPixels, Color.Green))
        assertTrue(before.top >= 20)
        assertTrue(before.left in 40..48)
        assertEquals(5, centered.top - before.top)
        assertEquals(10, after.top - before.top)
        assertEquals(24, second.top - after.top)
    }

    @Test
    fun resolvesStartAndEndFromDirectionAndAllowsAnAutomaticWidth() = svgRasterTest {
        val pixels = render("""
            <textArea x="8" y="0" width="80" height="20" direction="rtl" font-size="16" fill="red">H</textArea>
            <textArea x="8" y="22" width="80" height="20" direction="rtl" text-align="end" text-anchor="end" font-size="16" fill="lime">H</textArea>
            <textArea x="8" y="44" height="20" font-size="16" fill="blue">HH HH HH<tbreak/>HH</textArea>
        """)
        val right = assertNotNull(ink(pixels, Color.Red))
        val left = assertNotNull(ink(pixels, Color.Green))
        assertTrue(right.left > 72)
        assertTrue(left.left in 8..11)
        assertTrue(assertNotNull(ink(pixels, Color.Blue)).right > 60)
        for (y in 64 until pixels.height) for (x in 0 until pixels.width) assertEquals(0f, pixels[x, y].alpha)
    }

    @Test
    fun carriesPreservedSpaceAcrossAnAutomaticLineBreak() = svgRasterTest {
        val pixels = render("""
            <textArea x="8" width="20" xml:space="preserve" font-size="16" line-increment="18"><tspan fill="red">H</tspan> <tspan fill="lime">H</tspan></textArea>
            <textArea x="8" y="40" xml:space="preserve" font-size="16" line-increment="18"> <tspan fill="blue">H</tspan></textArea>
        """)
        val first = assertNotNull(ink(pixels, Color.Red))
        val second = assertNotNull(ink(pixels, Color.Green))
        val spaced = assertNotNull(ink(pixels, Color.Blue))
        assertTrue(spaced.left > first.left)
        assertEquals(spaced.left, second.left)
        assertEquals(18, second.top - first.top)
    }

    @Test
    fun clipsStrokedGlyphsToTheTransformedArea() = svgRasterTest {
        val pixels = render("""
            <textArea x="12" y="8" width="12" height="18" transform="translate(3 2)"
              font-size="16" line-increment="18" fill="red" stroke="red" stroke-width="12">H</textArea>
        """)
        assertEquals(Color.Red, pixels[18, 16])
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
            if (x !in 15 until 27 || y !in 10 until 28) assertEquals(0f, pixels[x, y].alpha, "($x,$y)")
        }
    }

    private class Ink(val left: Int, val top: Int, val right: Int)

    private fun ink(pixels: PixelMap, color: Color): Ink? {
        var left = pixels.width
        var top = pixels.height
        var right = -1
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
            if (pixels[x, y] == color) {
                left = minOf(left, x)
                top = minOf(top, y)
                right = maxOf(right, x)
            }
        }
        return if (right < 0) null else Ink(left, top, right)
    }

    private fun render(body: String): PixelMap = assertNotNull(renderSvgImage(
        """<svg xmlns="http://www.w3.org/2000/svg" width="96" height="84" font-family="monospace" version="1.2" baseProfile="tiny">$body</svg>"""
            .encodeToByteArray(),
        SvgParseOptions { maxBytes = 9_000 },
        SvgRenderOptions { maxLayoutSide = 96; maxRasterSide = 96 },
    )).bitmap.toPixelMap()
}
