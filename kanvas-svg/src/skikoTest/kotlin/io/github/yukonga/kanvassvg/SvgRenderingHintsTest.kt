package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SvgRenderingHintsTest {
    // One red pixel followed by one blue pixel.
    private val image = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAIAAAABCAIAAAB7QOjdAAAADUlEQVR4nGP4zwAE/wEHAAH/4iOeWQAAAABJRU5ErkJggg=="

    @Test
    fun shapeRenderingControlsFillAndStrokeCoverage() = svgRasterTest {
        val pixels = render("""
            <g style="shape-rendering: CRISPEDGES">
                <rect x="1.25" width="2" height="16"/>
                <rect x="5.25" width="2" height="16" shape-rendering="geometricPrecision"/>
            </g>
            <path d="M10.25 0V16" stroke="black" stroke-width="2" shape-rendering="optimizeSpeed"
                  style="shape-rendering: crisp-edges"/>
            <rect x="13.25" width="2" height="16"/>
        """)
        for (x in listOf(1, 9)) {
            assertEquals(Color.Black, pixels[x, 8])
            assertEquals(0f, pixels[x + 2, 8].alpha)
        }
        for (x in listOf(5, 13)) {
            assertEquals(.75f, pixels[x, 8].alpha, .04f)
            assertEquals(.25f, pixels[x + 2, 8].alpha, .04f)
        }
    }

    @Test
    fun sharedImageUsesEachElementsInheritedOrOverriddenSampling() = svgRasterTest {
        val pixels = render("""
            <image x="8" width="8" height="4" href="$image"/>
            <g style="image-rendering: PIXELATED">
                <image width="8" height="4" href="$image"/>
                <image x="8" y="4" width="8" height="4" href="$image" image-rendering="smooth"/>
                <image x="8" y="8" width="8" height="4" href="$image" image-rendering="optimizeQuality"/>
                <image x="8" y="12" width="8" height="4" href="$image" image-rendering="high-quality"/>
            </g>
            <image y="4" width="8" height="4" href="$image" image-rendering="crisp-edges" style="image-rendering: crispEdges"/>
            <image y="8" width="8" height="4" href="$image" image-rendering="optimizeSpeed"/>
        """)
        for (y in listOf(2, 6, 10)) {
            assertEquals(Color.Red, pixels[3, y])
            assertEquals(Color.Blue, pixels[4, y])
            assertEquals(.375f, pixels[11, y].blue, .02f)
            assertEquals(.375f, pixels[12, y].red, .02f)
        }
        val cubic = pixels[10, 14].blue
        assertTrue(cubic > 0f && cubic < pixels[10, 2].blue)
    }

    @Test
    fun filterImageInheritsSamplingFromFilterDefinition() = svgRasterTest {
        val pixels = render("""
            <filter id="tile" filterUnits="userSpaceOnUse" x="0" y="0" width="16" height="8" image-rendering="crisp-edges">
                <feImage href="$image"/>
            </filter>
            <rect width="16" height="8" filter="url(#tile)" image-rendering="smooth"/>
        """)
        assertEquals(Color.Red, pixels[7, 4])
        assertEquals(Color.Blue, pixels[8, 4])
    }

    private fun render(body: String) = assertNotNull(renderSvgImage(
        "<svg xmlns='http://www.w3.org/2000/svg' width='16' height='16'>$body</svg>".encodeToByteArray(),
        SvgParseOptions { maxBytes = 4096 },
        SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 16 },
    )).bitmap.toPixelMap()
}
