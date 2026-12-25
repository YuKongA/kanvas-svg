package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SvgOpenTypeFontRasterTest {
    @Test
    fun fontVariantsAndFeatureSettingsSelectAlternateGlyphs() = svgRasterTest {
        val pixels = render(188, """
            <svg xmlns="http://www.w3.org/2000/svg" width="32" height="188" font-family="Fixture" font-size="20">
              <style>
                .numeric { font-variant-numeric: tabular-nums; font-variant-numeric: tabular-nums proportional-nums }
                .alternate { --options: 'salt' 2; font-feature-settings: var(--options) }
              </style>
              <text x="2" y="20">fi</text>
              <g style="font-variant-ligatures: none">
                <text x="2" y="40"><tspan>fi</tspan></text>
                <text x="2" y="60" style="font-feature-settings: 'liga' off, 'l\69 ga' on">fi</text>
                <text x="2" y="80" style="font-variant: discretionary-ligatures">ff</text>
                <text x="2" y="160" style="font: 20px Fixture">fi</text>
              </g>
              <text x="2" y="100" class="numeric">0</text>
              <text x="2" y="120" class="alternate">0</text>
              <text x="2" y="140" style="font-feature-settings: 'TNUM'">0</text>
              <text x="2" y="180" font-variant-ligatures="none">fi</text>
            </svg>
        """)
        for (baseline in listOf(20, 60, 80, 100, 120, 160, 180)) {
            assertEquals(Color.Black, pixels[7, baseline - 12], "alternate glyph at baseline $baseline")
        }
        for (baseline in listOf(40, 140)) {
            assertEquals(Color.Transparent, pixels[7, baseline - 12])
            assertEquals(Color.Black, pixels[5, baseline - 4], "default glyph at baseline $baseline")
        }
    }

    @Test
    fun variationSettingsAffectGlyphOutlinesAndAdvances() = svgRasterTest {
        val pixels = render(128, """
            <svg xmlns="http://www.w3.org/2000/svg" width="32" height="128" font-family="Fixture" font-size="20"
                 style="font-variation-settings: 'TEST' 4">
              <text x="2" y="20" style="font-variation-settings: normal">V</text>
              <text x="2" y="40" style="font-variation-settings: 'TEST' 0, 'junk' 1, 'TEST' calc(.25 + .75)">V</text>
              <text x="2" y="60" style="font-variation-settings: 'test' 1, 'TEST' -4">V</text>
              <text x="2" y="80">V</text>
              <text x="2" y="100" style="font: 20px Fixture">V</text>
              <text x="30" y="120" text-anchor="end">V</text>
            </svg>
        """)
        for (baseline in listOf(20, 60, 100)) {
            assertEquals(Color.Black, pixels[5, baseline - 4], "glyph at baseline $baseline")
            assertEquals(Color.Transparent, pixels[13, baseline - 4], "default axis width at baseline $baseline")
        }
        for (baseline in listOf(40, 80)) {
            assertEquals(Color.Black, pixels[13, baseline - 4], "varied axis width at baseline $baseline")
        }
        assertEquals(Color.Black, pixels[17, 116], "the wide glyph advances farther before end anchoring")
    }

    private fun render(side: Int, svg: String) = assertNotNull(renderSvgImage(
        svg.trimIndent().encodeToByteArray(),
        SvgParseOptions { maxBytes = 16_384 },
        SvgRenderOptions {
            maxLayoutSide = side
            maxRasterSide = side
            fontResolver = SvgFontResolver { _, _, _ -> fixture }
        },
    )).bitmap.toPixelMap()
}

// Original TrueType fixture with rectangular glyphs, GSUB alternates and a custom TEST axis.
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
""".filterNot(Char::isWhitespace))
