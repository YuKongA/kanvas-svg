package io.github.yukonga.kanvassvg

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import io.github.yukonga.kanvassvg.graphics.Bitmap
import kotlin.test.Test
import kotlin.test.assertEquals

class SvgCanvasBackgroundTest {
    private fun checkCanvas(
        attributes: String,
        content: String = "",
        options: SvgRenderOptions = SvgRenderOptions { maxRasterScale = 1f },
        checkPixels: (PixelMap) -> Unit,
    ) {
        val doc = parseSvgDocumentResult("""
            <svg xmlns="http://www.w3.org/2000/svg" width="24" height="8" $attributes>$content</svg>
        """.trimIndent()).getOrThrow()
        val width = options.viewport?.width ?: 24
        val target = Bitmap.createBitmap(width, 8, Bitmap.Config.ARGB_8888)
        try {
            doc.drawResult(target.newCanvas().asComposeCanvas(), Size(width.toFloat(), 8f), options).getOrThrow()
            checkPixels(target.asImageBitmap().toPixelMap())
            checkPixels(doc.renderResult(options).getOrThrow().bitmap.toPixelMap())
        } finally {
            target.recycle()
        }
    }

    @Test
    fun rootBlendUsesFragmentContentButNotTheCanvasBackground() = svgRasterTest {
        checkCanvas(
            """style="background:red" """,
            """<rect width="8" height="8" fill="blue"/>
               <rect width="16" height="8" fill="lime" style="mix-blend-mode:multiply"/>""",
        ) {
            // Multiply sees the blue sibling, but the red canvas is outside the fragment.
            assertEquals(0xff000000.toInt(), it[4, 4].toArgb())
            assertEquals(0xff00ff00.toInt(), it[12, 4].toArgb())
            assertEquals(0xffff0000.toInt(), it[20, 4].toArgb())
        }
    }

    @Test
    fun canvasCoversLetterboxingOutsideRootEffects() = svgRasterTest {
        checkCanvas(
            """viewBox="0 0 8 8" style="background:#fff;opacity:0.5" """,
            """<rect width="8" height="8" fill="red"/>""",
            SvgRenderOptions { darkMode = true; maxRasterScale = 1f },
        ) {
            assertEquals(0xffffffff.toInt(), it[2, 4].toArgb())
            assertEquals(1f, it[12, 4].alpha)
            assertEquals(1f, it[12, 4].red)
            assertEquals(0.5f, it[12, 4].green, 0.01f)
        }
    }

    @Test
    fun backgroundUsesTheCascadeAndSpansTheDocumentViewport() = svgRasterTest {
        checkCanvas(
            """style="color:lime;background:red;transform:translateX(8px);visibility:hidden" """,
            """<style>:root { --bg:currentColor; background-color:var(--bg) !important }</style>""",
            SvgRenderOptions { viewport = SvgSize(40, 8); maxRasterScale = 1f },
        ) {
            assertEquals(0xff00ff00.toInt(), it[2, 4].toArgb())
            assertEquals(0xff00ff00.toInt(), it[38, 4].toArgb())
        }
    }

    @Test
    fun viewportFillCompositesAboveCanvasAndBelowContent() = svgRasterTest {
        checkCanvas(
            """style="background-color:red" viewport-fill="blue" viewport-fill-opacity=".5" """,
            """<rect width="8" height="8" fill="lime"/>""",
        ) {
            assertEquals(0xff00ff00.toInt(), it[4, 4].toArgb())
            assertEquals(1f, it[16, 4].alpha)
            assertEquals(0.5f, it[16, 4].red, 0.01f)
            assertEquals(0.5f, it[16, 4].blue, 0.01f)
        }
    }

    @Test
    fun onlyTheDocumentRootPaintsTheCanvasOnce() = svgRasterTest {
        val nested = """<svg width="8" height="8" style="background:red"/>"""
        checkCanvas("""style="background:#0008" """, nested) {
            assertEquals(0x88000000.toInt(), it[4, 4].toArgb())
        }
        for (attributes in listOf("", """style="background:red;background-color:transparent" """,
            """style="background:red;display:none" """)) {
            checkCanvas(attributes, nested) { assertEquals(0f, it[4, 4].alpha) }
        }
    }
}
