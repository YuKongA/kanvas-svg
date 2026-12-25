package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.jetbrains.skia.FontMgr

class SvgRequiredFontsTest {
    @Test
    fun requiredFontsMatchAnInstalledFamilyWithoutUsingFallbackFamilies() {
        val family = FontMgr.default.getFamilyName(0)
        val quoted = "'${family.replace("\\", "\\\\").replace("'", "\\'")}'"
            .replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")
        val pixels = assertNotNull(renderSvgImage("""
            <svg xmlns="http://www.w3.org/2000/svg" width="16" height="8">
                <switch>
                    <rect width="8" height="8" fill="red" requiredFonts="$quoted, 'kanvas-no-such-family-53e1'"/>
                    <rect width="8" height="8" fill="lime" requiredFonts="$quoted"/>
                    <rect width="8" height="8" fill="red"/>
                </switch>
                <switch>
                    <rect x="8" width="8" height="8" fill="red" requiredFonts="$quoted,"/>
                    <rect x="8" width="8" height="8" fill="lime"/>
                </switch>
            </svg>
        """.encodeToByteArray(),
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 16 },
        )).bitmap.toPixelMap()
        assertEquals(Color.Green, pixels[4, 4])
        assertEquals(Color.Green, pixels[12, 4])
    }
}
