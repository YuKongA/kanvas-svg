package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SvgExternalReferenceTest {
    private fun svg(body: String) =
        """<svg xmlns="http://www.w3.org/2000/svg" width="32" height="8">$body</svg>""".encodeToByteArray()

    @Test
    fun spriteKeepsItsSelectorsAndLocalIdsButInheritsHostPaint() = svgRasterTest {
        val sprite = svg("""
            <style>.local { fill: url(#ink) }</style>
            <linearGradient id="ink"><stop stop-color="lime"/></linearGradient>
            <rect id="tile" width="8" height="8"/>
            <symbol id="pair" viewBox="0 0 16 8">
                <use href="#tile" class="local"/><use href="#tile" x="8"/>
            </symbol>
        """)
        val source = svg("""
            <style>.local { fill: red !important }</style>
            <linearGradient id="ink"><stop stop-color="blue"/></linearGradient>
            <defs><rect id="tile" width="2" height="2" fill="red"/></defs>
            <use href="icons.svg#p%61ir" width="16" height="8" fill="url(#ink)"/>
            <use href="icons.svg#pair" x="16" width="16" height="8" fill="red"/>
        """)
        val calls = mutableListOf<String>()
        val pixels = assertNotNull(renderSvgImage(
            source,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 32
                imageResolver = SvgImageResolver {
                    calls.add(it)
                    SvgImageResource(SVG_MIME_TYPE, sprite)
                }
            },
        )).bitmap.toPixelMap()
        assertEquals(listOf("icons.svg"), calls)
        assertEquals(Color.Green, pixels[4, 4])
        assertEquals(Color.Blue, pixels[12, 4])
        assertEquals(Color.Green, pixels[20, 4])
        assertEquals(Color.Red, pixels[28, 4])
        assertNull(renderSvgImage(
            svg("""<use href="icons.svg#pair"/>"""),
            SvgParseOptions { input = SvgInput.Readme; maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 32 },
        ))
    }

    @Test
    fun externalPaintAndEffectsShareOneDocumentAndRespectLocalReferences() = svgRasterTest {
        val assets = svg("""
            <style>stop { stop-color: lime } .paint { fill: blue }</style>
            <linearGradient id="ink"><stop/></linearGradient>
            <linearGradient id="chain" href="#ink"/>
            <pattern id="pattern" patternUnits="userSpaceOnUse" width="4" height="4">
                <rect class="paint" width="4" height="4"/>
            </pattern>
            <clipPath id="clip"><rect x="16" width="4" height="8"/></clipPath>
            <mask id="mask"><rect x="24" width="4" height="8" fill="white"/></mask>
            <filter id="effect"><feFlood flood-color="red"/></filter>
        """)
        val source = svg("""
            <linearGradient id="local" href="asset.svg#chain"/>
            <rect width="8" height="8" fill="url(#local)"/>
            <rect x="8" width="8" height="8" fill="url('asset.svg#pattern') red"/>
            <rect x="16" width="8" height="8" fill="blue" clip-path="url(asset.svg#clip)" filter="url(asset.svg#effect)"/>
            <rect x="24" width="8" height="8" fill="lime" mask="url(asset.svg#mask)"/>
        """)
        val pixels = assertNotNull(renderSvgImage(
            source,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 32
                imageResolver = SvgImageResolver {
                    if (it == "asset.svg") SvgImageResource(SVG_MIME_TYPE, assets) else null
                }
            },
        )).bitmap.toPixelMap()
        assertEquals(Color.Green, pixels[4, 4])
        assertEquals(Color.Blue, pixels[12, 4])
        assertEquals(Color.Red, pixels[18, 4])
        assertEquals(Color.Transparent, pixels[22, 4])
        assertEquals(Color.Green, pixels[26, 4])
        assertEquals(Color.Transparent, pixels[30, 4])
    }

    @Test
    fun importedContentStillRequiresResolverApprovalAndCannotSeeHostIds() = svgRasterTest {
        val assets = svg("""
            <g id="tile"><use href="#missing"/><use href="other.svg#shape"/>
                <image width="8" height="8" href="picture.png"/>
                <use href="#tile"/><rect x="8" width="8" height="8" fill="blue"/>
            </g>
        """)
        val calls = mutableListOf<String>()
        val source = svg("""
            <defs><rect id="missing" width="8" height="8" fill="red"/></defs>
            <use href="sprite.svg#tile"/>
            <rect x="16" width="8" height="8" fill="url('broken(1).svg#gradient') lime"/>
            <rect x="24" width="8" height="8" fill="url(sprite.svg#unknown) blue"/>
        """)
        val pixels = assertNotNull(renderSvgImage(
            source,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 32
                imageResolver = SvgImageResolver {
                    calls.add(it)
                    when (it) {
                        "sprite.svg" -> SvgImageResource(SVG_MIME_TYPE, assets)
                        "broken(1).svg" -> SvgImageResource(SVG_MIME_TYPE, "<invalid>".encodeToByteArray())
                        else -> null
                    }
                }
            },
        )).bitmap.toPixelMap()
        assertEquals(listOf("sprite.svg", "other.svg", "picture.png", "broken(1).svg"), calls)
        assertEquals(Color.Transparent, pixels[4, 4])
        assertEquals(Color.Blue, pixels[12, 4])
        assertEquals(Color.Green, pixels[20, 4])
        assertEquals(Color.Blue, pixels[28, 4])
    }

    @Test
    fun dataPaintServersWorkOfflineWithoutEnablingDataUseInstances() = svgRasterTest {
        val source = svg("""
            <rect width="8" height="8" fill="url('data:image/svg+xml,%3Csvg%20xmlns=%22http://www.w3.org/2000/svg%22%3E%3ClinearGradient%20id=%22ink%22%3E%3Cstop%20stop-color=%22blue%22/%3E%3C/linearGradient%3E%3C/svg%3E#ink')"/>
            <use href="data:image/svg+xml,%3Csvg%20xmlns='http://www.w3.org/2000/svg'%3E%3Crect%20id='a'%20width='8'%20height='8'%20fill='red'/%3E%3C/svg%3E#a"/>
            <rect x="8" width="8" height="8" fill="url(no.svg#ink) rgb(0 255 0)"/>
        """)
        val pixels = assertNotNull(renderSvgImage(
            source,
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 32; maxRasterSide = 32 },
        )).bitmap.toPixelMap()
        assertEquals(Color.Blue, pixels[4, 4])
        assertEquals(Color.Green, pixels[12, 4])
    }
}
