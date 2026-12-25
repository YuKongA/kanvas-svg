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
                <rect width="8" height="8" fill="lime" requiredFeatures="${feature}Gradient ${feature}Pattern ${feature}Marker ${feature}Mask ${feature}Filter ${feature}Text ${feature}Font ${feature}Extensibility ${feature}XlinkAttribute"/>
                <rect width="8" height="8" fill="red"/>
            </switch>
        """)
        val rendered = assertNotNull(renderSvgImage(
            bytes,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 16; maxRasterSide = 8 },
        ))
        assertEquals(Color.Green, rendered.bitmap.toPixelMap()[4, 4])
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
        val rendered = assertNotNull(renderSvgImage(
            bytes,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 16; maxRasterSide = 8 },
        ))
        assertEquals(Color.Green, rendered.bitmap.toPixelMap()[4, 4])
    }

    @Test
    fun svgzMembersDecodeAtRootAndThroughImageResolver() = svgRasterTest {
        val parse = SvgParseOptions { maxBytes = 434 }
        val render = SvgRenderOptions { maxLayoutSide = 16; maxRasterSide = 8 }
        assertEquals(Color.Green, assertNotNull(renderSvgImage(svgz, parse, render)).bitmap.toPixelMap()[4, 4])
        val image = svg("""<image href="icon.svgz" width="8" height="8"/>""")
        val rendered = renderSvgImage(image, parse, render.newBuilder().apply {
            imageResolver = SvgImageResolver { href ->
                if (href == "icon.svgz") SvgImageResource(SVG_MIME_TYPE, svgz) else null
            }
        }.build())
        assertEquals(Color.Green, assertNotNull(rendered).bitmap.toPixelMap()[4, 4])
    }

    @Test
    fun svgzRejectsDamagedMembersAndExpansionBeyondByteLimit() = svgRasterTest {
        val parse = SvgParseOptions { maxBytes = 434 }
        val render = SvgRenderOptions { maxLayoutSide = 16; maxRasterSide = 8 }
        val badCrc = svgz.copyOf().apply { this[size - 8] = (this[size - 8].toInt() xor 1).toByte() }
        assertNull(renderSvgImage(badCrc, parse, render))
        assertNull(renderSvgImage(svgz.copyOf(svgz.size - 1), parse, render))
        assertEquals(
            SvgFailureReason.InputLimitExceeded,
            (renderSvgImageResult(svgz, SvgParseOptions { maxBytes = 433 }, render) as SvgResult.Failure).reason,
        )
        assertNull(renderSvgImage(svgz, SvgParseOptions { input = SvgInput.Readme; maxBytes = 434 }, render))
    }

    private fun svg(body: String): ByteArray =
        "<svg xmlns='http://www.w3.org/2000/svg' width='8' height='8'>$body</svg>".encodeToByteArray()
}
