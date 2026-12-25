package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SvgWoff2RasterTest {
    @Test
    fun rendersAnEmbeddedWoff2FaceAndFallsBackFromARejectedSource() = svgRasterTest {
        val bytes = """
            <svg width="40" height="24">
                <style>
                    @font-face { font-family: Inline; src: url('data:font/woff2;base64,$squarePeriodWoff2') format('woff2'); }
                    @font-face { font-family: Callback; src: url(broken.woff2) format('woff2'), url(square.woff2) format('woff2'); }
                </style>
                <switch>
                    <g requiredFonts="Inline, Callback" font-size="16">
                        <text x="2" y="20" font-family="Inline">.</text>
                        <text x="20" y="20" font-family="Callback">.</text>
                    </g>
                    <rect width="40" height="24" fill="red"/>
                </switch>
            </svg>
        """.trimIndent().encodeToByteArray()
        val font = Base64.decode(squarePeriodWoff2)
        val calls = mutableListOf<String>()
        val pixels = assertNotNull(renderSvgImage(
            bytes,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 40
                maxRasterSide = 40
                imageResolver = SvgImageResolver { href ->
                    calls.add(href)
                    when (href) {
                        "broken.woff2" -> SvgImageResource("font/woff2", font.copyOf(49))
                        "square.woff2" -> SvgImageResource("font/woff2", font)
                        else -> null
                    }
                }
            },
        )).bitmap.toPixelMap()
        assertEquals(listOf("broken.woff2", "square.woff2"), calls)
        assertEquals(Color.Black, pixels[8, 12])
        assertEquals(Color.Black, pixels[26, 12])
        assertEquals(Color.Transparent, pixels[18, 12])
    }
}
