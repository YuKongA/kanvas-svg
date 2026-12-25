package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SvgTextDecorationRasterTest {
    @Test
    fun lineStylesProduceContinuousBandsDotsDashesAndWaves() = svgRasterTest {
        val solid = render("text-decoration='underline solid'")
        val double = render("text-decoration='underline double'")
        val dotted = render("text-decoration='underline dotted'")
        val dashed = render("text-decoration='underline dashed'")
        val wavy = render("text-decoration='underline wavy'")
        val columns = 24..244
        val rows = 128..191

        assertTrue(columns.all { x -> rows.countRuns { y -> solid[x, y].alpha > 0f } == 1 })
        assertTrue(columns.all { x -> rows.countRuns { y -> double[x, y].alpha > 0f } == 2 })
        val dotCount = columns.countRuns { x -> rows.any { y -> dotted[x, y].alpha > 0f } }
        val dashCount = columns.countRuns { x -> rows.any { y -> dashed[x, y].alpha > 0f } }
        assertTrue(dotCount > dashCount && dashCount > 1, "Expected more dots ($dotCount) than dashes ($dashCount)")
        val waveTops = columns.map { x -> rows.first { y -> wavy[x, y].alpha > 0f } }
        assertTrue(waveTops.max() - waveTops.min() > 1)
    }

    @Test
    fun shorthandResetsOmittedStyleAndCascadesWithLonghands() = svgRasterTest {
        val solid = render("text-decoration='underline'")
        val dash = render("text-decoration='dashed underline'")
        assertSamePixels(solid, render("style='text-decoration-style: double; text-decoration: underline'"))
        assertSamePixels(solid, render("text-decoration='underline' text-decoration-style='double'"))
        assertSamePixels(dash, render("""
            style='text-decoration: underline; text-decoration-style: DASHED;
                text-decoration-line: none underline; text-decoration-style: zigzag;
                text-decoration: underline dashed dotted; text-decoration: underline, overline'
        """))
        assertSamePixels(dash, render("""
            style='--decoration: rgb(0 255 0 / 100%) dashed underline; text-decoration: var(--decoration)'
        """))
        val twoLines = render("text-decoration='double overline underline'", fontSize = 64)
        assertSamePixels(twoLines, render(
            "style='text-decoration-line: overline&#x9;underline; text-decoration-style: double'", fontSize = 64,
        ))
        assertTrue((0..127).any { y -> twoLines[60, y].alpha > 0f })
    }

    @Test
    fun propagatedLinesKeepOriginStyleAndPaintUntilRedeclared() = svgRasterTest {
        val parent = "fill='red' stroke='blue' stroke-width='2' text-decoration='double underline lime'"
        val inherited = render(parent, """
            <tspan fill="lime" stroke="yellow" style="text-decoration-line: none; text-decoration-style: wavy">XXXXXXXXXX</tspan>
        """.trimIndent())
        assertSamePixels(render(parent), inherited)

        val replacement = render(parent, """
            XXXXX<tspan fill="lime" stroke="yellow" style="text-decoration-line: underline">XXXXX</tspan>
        """.trimIndent())
        val left = (128..191).map { y -> replacement[60, y] }
        val right = (128..191).map { y -> replacement[180, y] }
        assertTrue(Color.Red in left && Color.Blue in left)
        assertTrue(Color.Green in right && Color.Yellow in right)
        assertEquals(1, (128..191).countRuns { y -> replacement[180, y].alpha > 0f })
    }

    private fun render(attributes: String, content: String = "XXXXXXXXXX", fontSize: Int = 128): PixelMap = assertNotNull(renderSvgImage(
        """
        <svg xmlns="http://www.w3.org/2000/svg" width="320" height="192">
            <defs><font horiz-adv-x="200"><font-face font-family="DecorationFixture" units-per-em="1000"/>
                <glyph unicode="X"/>
            </font></defs>
            <text x="12" y="132" font-family="DecorationFixture, sans-serif" font-size="$fontSize" $attributes>$content</text>
        </svg>
        """.trimIndent().encodeToByteArray(),
        SvgParseOptions { maxBytes = 4096 },
        SvgRenderOptions { maxLayoutSide = 320; maxRasterSide = 320 },
    )).bitmap.toPixelMap()

    private inline fun IntRange.countRuns(painted: (Int) -> Boolean): Int {
        var previous = false
        var count = 0
        for (index in this) {
            val current = painted(index)
            if (current && !previous) count++
            previous = current
        }
        return count
    }

    private fun assertSamePixels(expected: PixelMap, actual: PixelMap) {
        for (y in 0 until 192) for (x in 0 until 320) assertEquals(expected[x, y], actual[x, y], "pixel ($x, $y)")
    }
}
