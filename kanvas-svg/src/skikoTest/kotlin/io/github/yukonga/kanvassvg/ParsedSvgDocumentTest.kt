package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ParsedSvgDocumentTest {
    @Test
    fun rendersIndependentViewportsAndTargetsFromOneDocument() = svgRasterTest {
        val bytes = """
            <svg width="100%" height="100%">
                <style>@media (min-width: 20px) { rect { fill: blue } } :target { fill: lime }</style>
                <rect id="ink" width="50%" height="100%" fill="red"/>
            </svg>
        """.trimIndent().encodeToByteArray()
        val document = assertNotNull(parseSvgDocument(bytes, maxBytes = bytes.size))
        bytes.fill(0)

        fun render(width: Int, fragment: String? = null) = document.render(
            maxSide = 32, rasterSide = 16,
            options = SvgRenderOptions(viewportWidth = width, viewportHeight = 8, fragment = fragment),
        )

        val narrow = assertNotNull(render(16))
        assertEquals(16, narrow.width)
        assertEquals(Color.Red, narrow.bitmap.toPixelMap()[4, 2])
        assertNull(render(24, "#missing"))
        assertNull(document.render(32, 16, SvgRenderOptions(viewportWidth = 16)))
        val wide = assertNotNull(render(24))
        assertEquals(24, wide.width)
        assertEquals(16, wide.bitmap.width)
        assertEquals(Color.Blue, wide.bitmap.toPixelMap()[4, 2])
        assertEquals(Color.Transparent, wide.bitmap.toPixelMap()[12, 2])
        assertEquals(Color.Green, assertNotNull(render(24, "#ink")).bitmap.toPixelMap()[4, 2])
        assertEquals(Color.Red, assertNotNull(render(16)).bitmap.toPixelMap()[4, 2])
    }

    @Test
    fun usesTheResolverAndResourceBudgetOfEachRender() = svgRasterTest {
        val bytes = """<svg width="8" height="8"><use href="tile.svg#tile"/></svg>""".encodeToByteArray()
        assertNull(parseSvgDocument(bytes, maxBytes = bytes.size - 1))
        val document = assertNotNull(parseSvgDocument(bytes, maxBytes = 256))
        fun render(fill: String) = document.render(8, 8, SvgRenderOptions(imageResolver = SvgImageResolver { href ->
            assertEquals("tile.svg", href)
            val pad = " ".repeat(100)
            SvgImageResource(SVG_MIME_TYPE, """
                <svg><!--$pad--><rect id="tile" width="8" height="8" fill="$fill"/></svg>
            """.trimIndent().encodeToByteArray())
        }))
        assertEquals(Color.Red, assertNotNull(render("red")).bitmap.toPixelMap()[4, 4])
        assertEquals(Color.Blue, assertNotNull(render("blue")).bitmap.toPixelMap()[4, 4])
        assertEquals(Color.Transparent, assertNotNull(document.render(8, 8)).bitmap.toPixelMap()[4, 4])
    }
}
