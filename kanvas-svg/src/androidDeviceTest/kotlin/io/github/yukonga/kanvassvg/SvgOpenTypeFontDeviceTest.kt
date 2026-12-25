package io.github.yukonga.kanvassvg

import android.graphics.Color
import android.util.Base64
import androidx.compose.ui.graphics.asAndroidBitmap
import org.junit.Assert.assertEquals
import org.junit.Test

class SvgOpenTypeFontDeviceTest {
    @Test
    fun openTypeSettingsAffectShapedGlyphsAndVariationMetrics() {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="32" height="128" font-family="Fixture" font-size="20">
              <g style="font-variant-ligatures: none">
                <text x="2" y="20">fi</text>
                <text x="2" y="40" style="font-feature-settings: 'liga' off, 'liga' on">fi</text>
              </g>
              <text x="2" y="60" style="font-variant-numeric: tabular-nums">0</text>
              <text x="2" y="80">V</text>
              <text x="2" y="100" style="font-variation-settings: 'TEST' 0, 'junk' 1, 'TEST' 4">V</text>
              <text x="30" y="120" text-anchor="end" style="font-variation-settings: 'TEST' 1">V</text>
            </svg>
        """.trimIndent().encodeToByteArray()
        val bitmap = requireNotNull(renderSvgImage(
            svg,
            SvgParseOptions { maxBytes = 16_384 },
            SvgRenderOptions {
                maxLayoutSide = 128
                maxRasterSide = 128
                fontResolver = SvgFontResolver { _, _, _ -> fixture }
            },
        )).bitmap.asAndroidBitmap()
        try {
            assertEquals(Color.BLACK, bitmap.getPixel(5, 16))
            assertEquals(Color.TRANSPARENT, bitmap.getPixel(7, 8))
            assertEquals(Color.BLACK, bitmap.getPixel(7, 28))
            assertEquals(Color.BLACK, bitmap.getPixel(7, 48))
            assertEquals(Color.BLACK, bitmap.getPixel(5, 76))
            assertEquals(Color.TRANSPARENT, bitmap.getPixel(13, 76))
            assertEquals(Color.BLACK, bitmap.getPixel(13, 96))
            assertEquals(Color.BLACK, bitmap.getPixel(17, 116))
        } finally {
            bitmap.recycle()
        }
    }
}

// The same TrueType fixture used by SvgOpenTypeFontRasterTest.
private val fixture = Base64.decode("""
    AAEAAAAPAIAAAwBwR1NVQm8ScK4AAASkAAAAykhWQVJA4UFlAAAFcAAAAENPUy8yRUJErQAAAXgAAABgU1RBVFVOU2wAAAW0
    AAAAHGNtYXABBADnAAAB/AAAAExmdmFyVFhUcgAABdAAAAAkZ2x5Zt8RtwgAAAJcAAAAzGd2YXLKmUfnAAAF9AAAAD5oZWFk
    WrOlMgAAAPwAAAA2aGhlYQamAvgAAAE0AAAAJGhtdHgWEgTiAAAB2AAAACRsb2NhAMwBAAAAAkgAAAAUbWF4cAALAAYAAAFY
    AAAAIG5hbWXbez8DAAADKAAAASlwb3N0NOeRGwAABFQAAABQAAEAAAABAABQRqMZXw889QADA+gAAAAAfCWwgAAAAAB8JbCA
    AGQAZALuAu4AAAADAAIAAAAAAAAAAQAAA1L/OAAAA1IAZABkAu4AAQAAAAAAAAAAAAAAAAAAAAkAAQAAAAkABAABAAAAAAAC
    AAAAAAAAAAAAAAAAAAAAAAADAnQBkAAFAAQAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAA
    AAA/Pz8/AAAAMABpA1L/OAAAA1IAyAAAAAAAAAAAAAAAAAAAACAAAgJYAAACWABkAlgAZAJYAGQCWABkAlgAZAJYAGQDUgIm
    AlgAZAAAAAIAAAADAAAAFAADAAEAAAAUAAQAOAAAAAoACAACAAIAMABWAGYAaf//AAAAMABWAGYAaf///9X/sv+b/5kAAQAA
    AAAAAAAAAAAAAAAAAAwAGAAmADQAQABOAFoAZgABAGQAZAD6ASwAAwAANzUzFWSWZMjIAAABAGQAZAD6ASwAAwAANzUzFWSW
    ZMjIAAABAGQBwgGQAu4AAwAAExEhEWQBLAHCASz+1AAAAQBkAcIBkALuAAMAABMRIRFkASwBwgEs/tQAAAEAZABkAPoBLAAD
    AAA3NTMVZJZkyMgAAAEAZAHCAZAC7gADAAATESERZAEsAcIBLP7UAAABAiYAZALuASwAAwAAJTUzFQImyGTIyAABAGQAZAD6
    ASwAAwAANzUzFWSWZMjIAAAAAAwAlgABAAAAAAABABEAAAABAAAAAAACAAcAEQABAAAAAAADABEAAAABAAAAAAAEABEAAAAB
    AAAAAAAGAA8AGAABAAAAAAEAAAoAJwADAAEECQABACIAMQADAAEECQACAA4AUwADAAEECQADACIAMQADAAEECQAEACIAMQAD
    AAEECQAGAB4AYQADAAEECQEAABQAf0thbnZhcyBPVCBGaXh0dXJlUmVndWxhckthbnZhc09URml4dHVyZVRlc3QgU2hhcGUA
    SwBhAG4AdgBhAHMAIABPAFQAIABGAGkAeAB0AHUAcgBlAFIAZQBnAHUAbABhAHIASwBhAG4AdgBhAHMATwBUAEYAaQB4AHQA
    dQByAGUAVABlAHMAdAAgAFMAaABhAHAAZQAAAAACAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAkAAABJAEwAwAEC
    ABMBAwEEADkHZmYuZGxpZwl6ZXJvLnRudW0JemVyby5zYWx0AAEAAAAKACoAXAACREZMVAAObGF0bgAOAAQAAAAA//8ABAAA
    AAEAAgADAARkbGlnABpsaWdhACBzYWx0ACZ0bnVtACwAAAABAAEAAAABAAAAAAABAAMAAAABAAIABAAKACQARABSAAQAAAAB
    AAgAAQAsAAEACAABAAQAAwACAAIABAAAAAEACAABABIAAQAIAAEABAAEAAIAAQABAAEAAQABAAAAAQAIAAEAHAABAAMAAAAB
    AAgAAQAOAAEACAACAAcABgABAAEABQAAAAEAAAAAABQAAAA2AAAAAAAAAAAAAQAAAAwAAQAAABYAAQABAABAAEAAAAIAAQAB
    AAAAAADIAAAACQAAAAAAAAAAAQAAAQABAAgAAQAAABQAAAAAAAAAAlRFU1QBAAAAAAEAAAAQAAIAAQAUAAAACFRFU1QAAAAA
    AAAAAAABAAAAAAEAAAEAAAABAAAAAAAoAAkAAAAAACgAAAAAAAAAAAAAAAAAAAAAAAAAC4ABAAoAB4AAQAADAgECAoBBAcIA
    yIIAAA==
""", Base64.DEFAULT)
