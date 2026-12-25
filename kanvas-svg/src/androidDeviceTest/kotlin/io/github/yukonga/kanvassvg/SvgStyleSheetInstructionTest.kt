package io.github.yukonga.kanvassvg

import android.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import org.junit.Assert.assertEquals
import org.junit.Test

class SvgStyleSheetInstructionTest {
    @Test
    fun processingInstructionResolvesCssThroughTheCaller() {
        val svg = """
            <?xml-stylesheet
                type="text/css" href="css/theme.css?x=1&amp;y=2"?>
            <svg width="8" height="8"><rect width="8" height="8" fill="red"/></svg>
        """.trimIndent().encodeToByteArray()
        val options = SvgRenderOptions(styleSheetLoader = { href ->
            if (href == "css/theme.css?x=1&y=2") "rect { fill: blue; }" else null
        })
        val raster = requireNotNull(renderSvgImage(svg, 4096, 64, 8, options))
        assertEquals(Color.BLUE, raster.bitmap.asAndroidBitmap().getPixel(4, 4))
    }
}
