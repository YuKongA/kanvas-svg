package io.github.yukonga.kanvassvg

import android.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import org.junit.Assert.assertEquals
import org.junit.Test

class SvgAvifDeviceTest {
    @Test
    fun rendersAvifDataUrlWithAlphaAndIntrinsicAspectRatio() {
        // Lossless 8×4 AVIF with an opaque red left half and a transparent right half.
        val avif = """
            AAAAIGZ0eXBhdmlmAAAAAGF2aWZtaWYxbWlhZk1BMUEAAAGGbWV0YQAAAAAAAAAhaGRscgAAAAAAAAAAcGljdAAA
            AAAAAAAAAAAAAAAAAAAOcGl0bQAAAAAAAQAAACxpbG9jAAAAAEQAAAIAAQAAAAEAAAHFAAAAKAACAAAAAQAAAa4A
            AAAXAAAAQmlpbmYAAAAAAAIAAAAaaW5mZQIAAAAAAQAAYXYwMUNvbG9yAAAAABppbmZlAgAAAAACAABhdjAxQWxw
            aGEAAAAAGmlyZWYAAAAAAAAADmF1eGwAAgABAAEAAADDaXBycAAAAJ1pcGNvAAAAFGlzcGUAAAAAAAAACAAAAAQA
            AAAQcGl4aQAAAAADCAgIAAAADGF2MUOBIAAAAAAAE2NvbHJuY2x4AAEAAgAAgAAAAA5waXhpAAAAAAEIAAAADGF2
            MUOBABwAAAAAOGF1eEMAAAAAdXJuOm1wZWc6bXBlZ0I6Y2ljcDpzeXN0ZW1zOmF1eGlsaWFyeTphbHBoYQAAAAAe
            aXBtYQAAAAAAAAACAAEEAQKDBAACBAEFhgcAAABHbWRhdBIACgUYCH7CoDIMEACGorlBlaQ0AL6sEgAKCDgIfsIC
            BAEgMhoQAAAAD/o/WnQMepGD3cp7Nky14LHw75g44A==
        """.filterNot(Char::isWhitespace)
        val svg = """
            <svg width="16" height="16">
                <rect width="16" height="16" fill="blue"/>
                <image width="16" height="16" href="data:image/avif;base64,$avif"/>
            </svg>
        """.trimIndent().encodeToByteArray()
        val bitmap = checkNotNull(renderSvgImage(
            svg,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 16; maxRasterSide = 16 },
        )).bitmap.asAndroidBitmap()
        try {
            assertEquals(Color.RED, bitmap.getPixel(3, 7))
            assertEquals(Color.BLUE, bitmap.getPixel(12, 7))
            assertEquals(Color.BLUE, bitmap.getPixel(3, 2))
        } finally {
            bitmap.recycle()
        }
    }
}
