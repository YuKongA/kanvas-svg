package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SvgResolvedImageTest {
    @Test
    fun imageAndFilterUseTheSameCallerSuppliedBitmap() = svgRasterTest {
        val bytes = svg("""
            <filter id="tile" filterUnits="userSpaceOnUse" x="8" y="0" width="8" height="8">
                <feImage href="asset.png"/>
            </filter>
            <image width="8" height="8" href="asset.png"/>
            <rect x="8" width="8" height="8" filter="url(#tile)"/>
        """)
        val withoutResolver = assertNotNull(renderSvgImage(
            bytes, SvgParseOptions { maxBytes = 4096 }, SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 16 },
        )).bitmap.toPixelMap()
        assertEquals(Color.Transparent, withoutResolver[3, 4])
        assertEquals(Color.Transparent, withoutResolver[12, 4])

        val resource = SvgImageResource("image/png", decodeSvgData(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGP4z8AAAAMBAQDJ/pLvAAAAAElFTkSuQmCC", base64 = true,
        ))
        var calls = 0
        val pixels = assertNotNull(renderSvgImage(
            bytes,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 16
                imageResolver = SvgImageResolver { href ->
                    if (href == "asset.png") {
                        calls++
                        resource
                    } else null
                }
            },
        )).bitmap.toPixelMap()
        assertEquals(Color.Red, pixels[3, 4])
        assertEquals(Color.Red, pixels[12, 4])
        assertEquals(1, calls)
    }

    @Test
    fun svgImagesResolveTheirViewButCannotLoadNestedExternalImages() = svgRasterTest {
        val document = svg("""
            <image width="8" height="8" href="tile.svg#right"/>
            <image x="8" width="8" height="8" href="bad.svg"/>
            <rect x="8" width="4" height="8" fill="blue"/>
        """)
        val tile = SvgImageResource(SVG_MIME_TYPE, svg("""
            <view id="right" viewBox="8 0 8 8"/>
            <rect width="8" height="8" fill="red"/>
            <rect x="8" width="8" height="8" fill="lime"/>
            <image x="8" width="8" height="8" href="nested.svg"/>
        """))
        val pixels = assertNotNull(renderSvgImage(
            document,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 16
                imageResolver = SvgImageResolver { href ->
                    when (href) {
                        "tile.svg" -> tile
                        "bad.svg" -> SvgImageResource(SVG_MIME_TYPE, "<invalid>".encodeToByteArray())
                        "nested.svg" -> SvgImageResource(SVG_MIME_TYPE, svg("""<rect width="16" height="8" fill="red"/>"""))
                        else -> null
                    }
                }
            },
        )).bitmap.toPixelMap()
        assertEquals(Color.Green, pixels[3, 4])
        assertEquals(Color.Blue, pixels[10, 4])
        assertEquals(Color.Transparent, pixels[14, 4])
    }

    @Test
    fun embeddedSvgIgnoresInvalidRootAndSelectedViewBoxes() = svgRasterTest {
        val document = svg("""
            <image width="8" height="8" href="tile.svg"/>
            <image x="8" width="8" height="8" href="tile.svg#bad"/>
        """)
        val tile = SvgImageResource(SVG_MIME_TYPE, """
            <svg xmlns="http://www.w3.org/2000/svg" width="8" height="8" viewBox="broken">
                <view id="bad" viewBox="0 0 4 -4"/>
                <rect x="2" width="4" height="8" fill="lime"/>
            </svg>
        """.trimIndent().encodeToByteArray())
        val pixels = assertNotNull(renderSvgImage(
            document,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 16; imageResolver = SvgImageResolver { tile } },
        )).bitmap.toPixelMap()
        assertEquals(Color.Transparent, pixels[1, 4])
        assertEquals(Color.Green, pixels[4, 4])
        assertEquals(Color.Transparent, pixels[9, 4])
        assertEquals(Color.Green, pixels[12, 4])
    }

    @Test
    fun embeddedSvgAspectRatioUsesTheImageAlignmentUnlessItDefers() = svgRasterTest {
        val document = svg("""
            <image width="8" height="8" href="wide.svg" preserveAspectRatio="none"/>
            <image x="8" width="8" height="8" href="wide.svg" preserveAspectRatio="defer xMidYMax meet"/>
        """)
        val tile = SvgImageResource(SVG_MIME_TYPE, """
            <svg xmlns="http://www.w3.org/2000/svg" width="16" height="8" viewBox="0 0 8 8"
                 preserveAspectRatio="xMinYMin meet">
                <rect width="8" height="8" fill="lime"/>
            </svg>
        """.trimIndent().encodeToByteArray())
        val pixels = assertNotNull(renderSvgImage(
            document,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 16; imageResolver = SvgImageResolver { tile } },
        )).bitmap.toPixelMap()
        assertEquals(Color.Green, pixels[7, 6])
        assertEquals(Color.Green, pixels[15, 1])
        assertEquals(Color.Transparent, pixels[15, 6])
    }

    @Test
    fun svgImageFitsAndPositionsTheObjectBeforeApplyingSvgAlignment() = svgRasterTest {
        val tile = SvgImageResource(SVG_MIME_TYPE, """
            <svg xmlns="http://www.w3.org/2000/svg" width="4" height="2" viewBox="0 0 4 2">
                <rect width="2" height="2" fill="red"/><rect x="2" width="2" height="2" fill="blue"/>
            </svg>
        """.trimIndent().encodeToByteArray())
        fun pixels(style: String, aspect: String = "xMinYMin slice") = assertNotNull(renderSvgImage(
            svg("""
                <style>image { object-fit: contain; object-position: bottom }</style>
                <image x="4" width="8" height="8" href="wide.svg" style="$style" preserveAspectRatio="$aspect"/>
            """),
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 16; imageResolver = SvgImageResolver { tile } },
        )).bitmap.toPixelMap()

        // CSS Images 3 §4.5–4.6 and SVG 2 §12.3: contain creates an 8×4 object at the bottom.
        val contain = pixels("object-fit: invalid; object-position: 5")
        assertEquals(Color.Transparent, contain[5, 1])
        assertEquals(Color.Red, contain[5, 5])
        assertEquals(Color.Blue, contain[10, 5])

        val cover = pixels("object-fit: cover; object-position: right")
        assertEquals(Color.Blue, cover[5, 3])
        assertEquals(Color.Transparent, cover[2, 3])
        val visible = pixels("object-fit: cover; object-position: right; overflow: visible")
        assertEquals(Color.Red, visible[2, 3])
        assertEquals(Color.Blue, visible[5, 3])

        val natural = pixels("object-fit: none; object-position: right calc(1px + 1px) bottom 1px")
        assertEquals(Color.Transparent, natural[5, 5])
        assertEquals(Color.Red, natural[6, 5])
        assertEquals(Color.Blue, natural[9, 6])
        assertEquals(Color.Transparent, natural[10, 6])

        val down = pixels("object-fit: scale-down; object-position: center")
        assertEquals(Color.Transparent, down[6, 2])
        assertEquals(Color.Red, down[6, 3])
        assertEquals(Color.Blue, down[9, 4])
        assertEquals(Color.Transparent, down[10, 4])

        val fill = pixels("object-fit: fill; object-position: 1px 1px", "none")
        assertEquals(Color.Transparent, fill[4, 3])
        assertEquals(Color.Transparent, fill[6, 0])
        assertEquals(Color.Red, fill[6, 3])
        assertEquals(Color.Blue, fill[11, 3])
        assertEquals(Color.Transparent, fill[12, 3])
    }

    @Test
    fun embeddedSvgMediaAndViewportUnitsUseEachImageRenderingRectangle() = svgRasterTest {
        val tile = SvgImageResource(SVG_MIME_TYPE, """
            <svg xmlns="http://www.w3.org/2000/svg" width="4" height="2" viewBox="0 0 4 2">
                <style>@media (min-width: 7px) and (max-height: 4px) { rect { fill: lime } }</style>
                <rect width="50vw" height="100%" fill="red"/>
            </svg>
        """.trimIndent().encodeToByteArray())
        val document = svg("""
            <image width="8" height="8" href="wide.svg" style="object-fit:contain"/>
            <image x="8" y="2" width="4" height="2" href="wide.svg"/>
        """)
        val pixels = assertNotNull(renderSvgImage(
            document,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 16; imageResolver = SvgImageResolver { tile } },
        )).bitmap.toPixelMap()
        assertEquals(Color.Transparent, pixels[6, 1])
        assertEquals(Color.Green, pixels[6, 3])
        assertEquals(Color.Red, pixels[9, 3])
        assertEquals(Color.Transparent, pixels[11, 3])
    }

    @Test
    fun imageContextSynthesizesMissingViewBoxAxesFromTheRenderedSize() = svgRasterTest {
        val document = svg("""<image width="8" height="8" href="tile.svg" preserveAspectRatio="none"/>""")
        for ((geometry, lastPaintedRow) in listOf(
            "width='4' height='2'" to 3,
            "width='4'" to 0,
            "width='50%' height='50%'" to 1,
        )) {
            val tile = SvgImageResource(SVG_MIME_TYPE, """
                <svg xmlns="http://www.w3.org/2000/svg" $geometry><rect width="2" height="1" fill="lime"/></svg>
            """.trimIndent().encodeToByteArray())
            val pixels = assertNotNull(renderSvgImage(
                document,
                SvgParseOptions { maxBytes = 4096 },
                SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 16; imageResolver = SvgImageResolver { tile } },
            )).bitmap.toPixelMap()
            assertEquals(Color.Green, pixels[3, lastPaintedRow], geometry)
            assertEquals(Color.Transparent, pixels[4, lastPaintedRow], geometry)
            assertEquals(Color.Transparent, pixels[3, lastPaintedRow + 1], geometry)
        }
    }

    @Test
    fun sliceOverflowsOnlyWhenTheImageAllowsItEvenWithGroupOpacity() = svgRasterTest {
        val document = svg("""
            <g opacity=".5">
                <image x="3" y="2" width="4" height="4" href="wide.svg" preserveAspectRatio="xMidYMid slice"/>
                <image x="10" y="2" width="4" height="4" href="wide.svg" preserveAspectRatio="xMidYMid slice"
                       overflow="visible"/>
            </g>
        """)
        val tile = SvgImageResource(SVG_MIME_TYPE, """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 8 4"><rect width="8" height="4" fill="lime"/></svg>
        """.trimIndent().encodeToByteArray())
        val pixels = assertNotNull(renderSvgImage(
            document,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 16; imageResolver = SvgImageResolver { tile } },
        )).bitmap.toPixelMap()
        for (x in 0 until 16) {
            val alpha = if (x in 3..6 || x in 8..15) 128f / 255f else 0f
            assertEquals(alpha, pixels[x, 4].alpha, "x=$x")
        }
    }

    @Test
    fun imageViewportClipIncludesTheBackgroundEvenWhenTheResourceIsMissing() = svgRasterTest {
        val document = svg("""
            <image width="8" height="8" href="missing.svg" clip="rect(1,2,3,4)" viewport-fill="red"/>
            <image x="8" width="8" height="8" href="tile.svg" clip="rect(1,2,3,4)" viewport-fill="blue" preserveAspectRatio="none"/>
        """)
        val tile = SvgImageResource(SVG_MIME_TYPE, svg("""<rect x="8" width="8" height="8" fill="lime"/>"""))
        val pixels = assertNotNull(renderSvgImage(
            document,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 16
                imageResolver = SvgImageResolver { if (it == "tile.svg") tile else null }
            },
        )).bitmap.toPixelMap()
        for (y in 0 until 8) for (x in 0 until 16) {
            val expected = when {
                y !in 1..4 -> Color.Transparent
                x in 4..5 -> Color.Red
                x in 12..13 -> Color.Green
                else -> Color.Transparent
            }
            assertEquals(expected, pixels[x, y], "($x,$y)")
        }
    }

    @Test
    fun combinedEncodedImageBudgetSkipsTheNextResource() = svgRasterTest {
        val document = svg("""
            <image width="8" height="8" href="one.svg"/>
            <image x="8" width="8" height="8" href="two.svg"/>
        """)
        val bytes = svg("""<!--${"x".repeat(220)}--><rect width="16" height="8" fill="red"/>""")
        val pixels = assertNotNull(renderSvgImage(
            document,
            SvgParseOptions { maxBytes = 400 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 16
                imageResolver = SvgImageResolver { SvgImageResource(SVG_MIME_TYPE, bytes) }
            },
        )).bitmap.toPixelMap()
        assertEquals(Color.Red, pixels[3, 4])
        assertEquals(Color.Transparent, pixels[12, 4])
    }

    @Test
    fun malformedDataImagesDoNotHideSiblingGraphics() = svgRasterTest {
        for (href in listOf(
            "data:image/svg+xml;base64,H4sIAAAAAAACAwMAAAAAAAAAAAA=",
            "data:image/svg+xml,%ZZ",
            "data:image/svg+xml,%3Csvg%20xmlns='http://www.w3.org/2000/svg'/%3E#missing",
            "data:image/png;base64,A",
        )) {
            val bytes = svg("""
                <image width="8" height="8" href="$href"/>
                <rect x="8" width="8" height="8" fill="blue"/>
            """)
            val pixels = assertNotNull(renderSvgImage(
                bytes, SvgParseOptions { maxBytes = 4096 }, SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 16 },
            )).bitmap.toPixelMap()
            assertEquals(Color.Transparent, pixels[3, 4], href)
            assertEquals(Color.Blue, pixels[12, 4], href)
        }
    }

    @Test
    fun decodeSvgDataPreservesRawPercentBytesAndRejectsInvalidBase64() {
        val raw = decodeSvgData("%89PNG%0D%0A%1A%0A", base64 = false)
        assertEquals(0x89, raw[0].toInt() and 0xff)
        assertEquals('P'.code, raw[1].toInt() and 0xff)
        assertEquals(8, raw.size)
        assertEquals("Hello", decodeSvgData("SGVsbG8", base64 = true).decodeToString())
        assertEquals("Hello", decodeSvgData("SGVs\n bG8=", base64 = true).decodeToString())
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            decodeSvgData("SGVs%3DbG8=", base64 = true)
        }
    }

    private fun svg(body: String): ByteArray =
        "<svg xmlns='http://www.w3.org/2000/svg' width='16' height='8'>$body</svg>".encodeToByteArray()
}
