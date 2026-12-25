package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SvgAndroidAssetCompatibilityTest {
    private val svgz = Base64.decode(
        "H4sICAAAAAAC/2ljb24uc3ZnALMpLktXqMjNySu2VcooKSmw0tcvLy/XKzfWyy9K1zcyMDDQB6pQUijPTCnJsFWyUFLISM1MzygBMe1sFHV1FQgDAJigWilkAAAA" +
            "H4sIAAAAAAAC/1NQGAU4ga6unU1RanKJQnlmSkmGrZKFkkJGamZ6RgmYmZaZk2OrlJOZm6qkb2ejX1yWbgcAEhUdAU4BAAA=",
    )

    @Test
    fun legacyFeatureSwitchChoosesSupportedPaintAndSkipsUnknownFeatures() = svgRasterTest {
        val feature = "http://www.w3.org/TR/SVG11/feature#"
        val bytes = svg("""
            <switch>
                <rect width="8" height="8" fill="blue" requiredFeatures="${feature}Gradient ${feature}Animation"/>
                <rect width="8" height="8" fill="lime" requiredFeatures="${feature}Gradient ${feature}Pattern ${feature}Marker ${feature}Mask"/>
                <rect width="8" height="8" fill="red"/>
            </switch>
        """)
        assertEquals(Color.Green, assertNotNull(renderSvgImage(bytes, 4096, 16, 8)).bitmap.toPixelMap()[4, 4])
    }

    @Test
    fun tinyFeatureSwitchSelectsSupportedStaticCapabilities() = svgRasterTest {
        val tiny = "http://www.w3.org/Graphics/SVG/feature/1.2/#"
        val bytes = svg("""
            <switch>
                <rect width="8" height="8" fill="blue" requiredFeatures="${tiny}TimedAnimation"/>
                <rect width="8" height="8" fill="lime" requiredFeatures="${tiny}Shape ${tiny}Gradient"/>
                <rect width="8" height="8" fill="red"/>
            </switch>
        """)
        assertEquals(Color.Green, assertNotNull(renderSvgImage(bytes, 4096, 16, 8)).bitmap.toPixelMap()[4, 4])
    }

    @Test
    fun svgzMembersDecodeAtRootAndThroughImageResolver() = svgRasterTest {
        assertEquals(Color.Green, assertNotNull(renderSvgImage(svgz, 434, 16, 8)).bitmap.toPixelMap()[4, 4])
        val image = svg("""<image href="icon.svgz" width="8" height="8"/>""")
        val rendered = renderSvgImage(image, 434, 16, 8, imageResolver = { href ->
            if (href == "icon.svgz") SvgImageResource(SVG_MIME_TYPE, svgz) else null
        })
        assertEquals(Color.Green, assertNotNull(rendered).bitmap.toPixelMap()[4, 4])
    }

    @Test
    fun svgzRejectsDamagedMembersAndExpansionBeyondByteLimit() = svgRasterTest {
        val badCrc = svgz.copyOf().apply { this[size - 8] = (this[size - 8].toInt() xor 1).toByte() }
        assertNull(renderSvgImage(badCrc, 434, 16, 8))
        assertNull(renderSvgImage(svgz.copyOf(svgz.size - 1), 434, 16, 8))
        assertNull(renderSvgImage(svgz, 433, 16, 8))
        assertNull(renderSvgImage(svgz, 434, 16, 8, SvgInput.Readme))
    }

    private fun svg(body: String): ByteArray =
        "<svg xmlns='http://www.w3.org/2000/svg' width='8' height='8'>$body</svg>".encodeToByteArray()
}
