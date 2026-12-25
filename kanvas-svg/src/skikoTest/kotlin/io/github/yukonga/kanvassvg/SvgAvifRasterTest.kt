package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import io.github.yukonga.kanvassvg.graphics.decodeSvgRaster
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SvgAvifRasterTest {
    @Test
    fun rendersAvifDataAndResolvedImagesWithIntrinsicAspectRatioAndAlpha() = svgRasterTest {
        val bytes = """
            <svg width="64" height="16">
                <rect width="64" height="16" fill="blue"/>
                <image width="16" height="16" href="data:image/avif;base64,$avif"/>
                <image x="16" width="16" height="16" href="tile.avif"/>
                <image x="32" width="16" height="16" href="mislabeled.png"/>
                <image x="48" width="16" height="16" href="broken.avif"/>
            </svg>
        """.trimIndent().encodeToByteArray()
        val avifBytes = Base64.decode(avif)
        val pixels = assertNotNull(renderSvgImage(
            bytes,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 64
                maxRasterSide = 64
                imageResolver = SvgImageResolver { href ->
                    when (href) {
                        "tile.avif" -> SvgImageResource("image/avif", avifBytes)
                        "mislabeled.png" -> SvgImageResource("image/png", avifBytes)
                        "broken.avif" -> SvgImageResource("image/avif", avifBytes.copyOf(40))
                        else -> null
                    }
                }
            },
        )).bitmap.toPixelMap()
        for (x in listOf(3, 19)) {
            assertEquals(Color.Red, pixels[x, 7])
            assertEquals(Color.Blue, pixels[x + 9, 7])
            assertEquals(Color.Blue, pixels[x, 2])
        }
        assertEquals(Color.Blue, pixels[35, 7])
        assertEquals(Color.Blue, pixels[51, 7])
    }

    @Test
    fun retainsIntrinsicSizeWhenDownsamplingAndChargesForTheFullDecode() = svgRasterTest {
        var charged = 0
        val result = assertNotNull(decodeSvgRaster(Base64.decode(avif), "image/avif", 4,
            chargePixels = { width, height -> charged += width * height },
            chargeInflatedBytes = {}, transform = null,
        ))
        try {
            assertEquals(8, result.width)
            assertEquals(4, result.height)
            assertEquals(4, result.bitmap.width)
            assertEquals(2, result.bitmap.height)
            assertEquals(48, charged)
        } finally {
            result.bitmap.recycle()
        }
    }
}

// Lossless 8×4 AVIF with an opaque red left half and a transparent right half.
private val avif = """
    AAAAIGZ0eXBhdmlmAAAAAGF2aWZtaWYxbWlhZk1BMUEAAAGGbWV0YQAAAAAAAAAhaGRscgAAAAAAAAAAcGljdAAA
    AAAAAAAAAAAAAAAAAAAOcGl0bQAAAAAAAQAAACxpbG9jAAAAAEQAAAIAAQAAAAEAAAHFAAAAKAACAAAAAQAAAa4A
    AAAXAAAAQmlpbmYAAAAAAAIAAAAaaW5mZQIAAAAAAQAAYXYwMUNvbG9yAAAAABppbmZlAgAAAAACAABhdjAxQWxw
    aGEAAAAAGmlyZWYAAAAAAAAADmF1eGwAAgABAAEAAADDaXBycAAAAJ1pcGNvAAAAFGlzcGUAAAAAAAAACAAAAAQA
    AAAQcGl4aQAAAAADCAgIAAAADGF2MUOBIAAAAAAAE2NvbHJuY2x4AAEAAgAAgAAAAA5waXhpAAAAAAEIAAAADGF2
    MUOBABwAAAAAOGF1eEMAAAAAdXJuOm1wZWc6bXBlZ0I6Y2ljcDpzeXN0ZW1zOmF1eGlsaWFyeTphbHBoYQAAAAAe
    aXBtYQAAAAAAAAACAAEEAQKDBAACBAEFhgcAAABHbWRhdBIACgUYCH7CoDIMEACGorlBlaQ0AL6sEgAKCDgIfsIC
    BAEgMhoQAAAAD/o/WnQMepGD3cp7Nky14LHw75g44A==
""".filterNot(Char::isWhitespace)
