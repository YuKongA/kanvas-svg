package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import kotlin.io.encoding.Base64
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SvgIccPaintRasterTest {
    @Test
    fun resolvesProfileOnceAcrossSolidGradientStrokeAndFilterPaint() = svgRasterTest {
        val document = svg("""
            <defs xml:base="profiles/">
                <color-profile name="Swap" xlink:href="swap.icc"/>
                <linearGradient id="ink"><stop stop-color="lime icc-color(Swap, 1, 0, 0)"/></linearGradient>
                <filter id="flood" color-interpolation-filters="sRGB">
                    <feFlood flood-color="red icc-color(Swap, 1, 0, 0)"/>
                </filter>
            </defs>
            <g requiredFeatures="http://www.w3.org/TR/SVG11/feature#ColorProfile" color="red icc-color(Swap, 1, 0, 0)">
                <rect width="8" height="8" fill="currentColor"/>
            </g>
            <rect x="8" width="8" height="8" fill="url(#ink)"/>
            <rect x="16" width="8" height="8" filter="url(#flood)"/>
            <rect x="25" y="1" width="6" height="6" fill="none" stroke-width="2"
                  stroke="url(#missing) rgb(255, 0, 0) icc-color(Swap 1 0 0)"/>
        """)
        val calls = mutableListOf<String>()
        val profile = SvgImageResource("application/vnd.iccprofile", swapProfile())
        val pixels = assertNotNull(renderSvgImage(
            document,
            SvgParseOptions { maxBytes = 8192 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 32
                imageResolver = SvgImageResolver { href ->
                    calls.add(href)
                    profile.takeIf { href == "profiles/swap.icc" }
                }
            },
        )).bitmap.toPixelMap()
        assertEquals(listOf("profiles/swap.icc"), calls)
        for (x in listOf(4, 12, 20, 25)) assertNear(Color.Blue, pixels[x, 4])
        assertEquals(Color.Transparent, pixels[28, 4])
    }

    @Test
    fun usesRgbFallbackForMissingUnsupportedOrInvalidAlternates() = svgRasterTest {
        val broken = swapProfile().apply { put32(136, Int.MAX_VALUE) }
        val document = svg("""
            <color-profile name="Broken" href="broken.icc"/>
            <color-profile name="Swap" href="good.icc"/>
            <rect width="8" height="8" fill="red icc-color(Broken, 1, 0, 0)"/>
            <rect x="8" width="8" height="8" fill="lime icc-color(swap, 1, 0, 0)"/>
            <rect x="16" width="8" height="8" fill="blue icc-color(Swap, 1, 0)"/>
            <rect x="24" width="8" height="8" fill="yellow icc-color(Swap, 1e999, 0, 0)"/>
        """)
        val calls = mutableListOf<String>()
        val pixels = assertNotNull(renderSvgImage(
            document,
            SvgParseOptions { maxBytes = 8192 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 32
                imageResolver = SvgImageResolver {
                    calls.add(it)
                    SvgImageResource("application/vnd.iccprofile", if (it == "broken.icc") broken else swapProfile())
                }
            },
        )).bitmap.toPixelMap()
        assertEquals(listOf("broken.icc", "good.icc"), calls)
        assertEquals(Color.Red, pixels[4, 4])
        assertEquals(Color.Green, pixels[12, 4])
        assertEquals(Color.Blue, pixels[20, 4])
        assertEquals(Color.Yellow, pixels[28, 4])
    }

    @Test
    fun stylesheetProfilePrecedesElementAndMissingCssSourceFallsBackToElement() = svgRasterTest {
        val profile = Base64.encode(swapProfile())
        val document = """<?xml-stylesheet href="theme/paint.css" type="text/css"?>""".encodeToByteArray() + svg("""
            <color-profile name="Precedence" href="unused.icc"/>
            <color-profile name="Embedded" href="data:application/vnd.iccprofile;base64,$profile"/>
            <color-profile name="sRGB" href="unused.icc"/>
            <rect width="8" height="8" class="css"/>
            <rect x="8" width="8" height="8" fill="red icc-color(Embedded, 1, 0, 0)"/>
            <rect x="16" width="8" height="8" fill="red icc-color(sRGB, 0, 1, 0)"/>
            <rect x="24" width="8" height="8" fill="red icc-color(Alias, 0, 0, 1)"/>
        """)
        val calls = mutableListOf<String>()
        val options = SvgRenderOptions {
            maxLayoutSide = 32
            maxRasterSide = 32
            styleSheetLoader = SvgStyleSheetLoader { href ->
                if (href == "theme/paint.css") """
                    @color-profile { name: Precedence; src: url('swap.icc'); }
                    @color-profile { name: Embedded; src: local(missing) url('missing.icc'); }
                    @color-profile { name: Alias; src: sRGB; }
                    .css { fill: red icc-color(Precedence, 1, 0, 0); }
                """ else null
            }
            imageResolver = SvgImageResolver { href ->
                calls.add(href)
                if (href == "theme/swap.icc") SvgImageResource("application/octet-stream", swapProfile()) else null
            }
        }
        val parsed = assertNotNull(parseSvgDocument(document, SvgParseOptions { maxBytes = 8192 }))
        val pixels = assertNotNull(parsed.render(options)).bitmap.toPixelMap()
        assertEquals(listOf("theme/swap.icc", "theme/missing.icc"), calls)
        assertNear(Color.Blue, pixels[4, 4])
        assertNear(Color.Blue, pixels[12, 4])
        assertEquals(Color.Green, pixels[20, 4])
        assertEquals(Color.Blue, pixels[28, 4])
    }

    @Test
    fun importedUseKeepsProfilesWithTheDeclarationThatSelectedThem() = svgRasterTest {
        val document = svg("""
            <style>@color-profile { name: Shared; src: sRGB; }</style>
            <use href="icons/sprite.svg#group" fill="yellow icc-color(Shared, 0, 1, 0)"/>
        """)
        val sprite = svg("""
            <color-profile name="Shared" href="swap.icc"/>
            <g id="group">
                <rect width="8" height="8" fill="red icc-color(Shared, 1, 0, 0)"/>
                <rect x="8" width="8" height="8"/>
            </g>
        """)
        val calls = mutableListOf<String>()
        val pixels = assertNotNull(renderSvgImage(
            document,
            SvgParseOptions { maxBytes = 8192 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 32
                imageResolver = SvgImageResolver { href ->
                    calls.add(href)
                    when (href) {
                        "icons/sprite.svg" -> SvgImageResource(SVG_MIME_TYPE, sprite)
                        "icons/swap.icc" -> SvgImageResource("application/vnd.iccprofile", swapProfile())
                        else -> null
                    }
                }
            },
        )).bitmap.toPixelMap()
        assertEquals(listOf("icons/sprite.svg", "icons/swap.icc"), calls)
        assertNear(Color.Blue, pixels[4, 4])
        assertEquals(Color.Green, pixels[12, 4])
    }

    @Test
    fun cmykLutSelectsRenderingIntentAndInterpolatesKInLabPcs() = svgRasterTest {
        val lut16 = profile("CMYK", "Lab ", 2,
            "A2B0" to legacyCmykLut(constantBlack = true), "A2B1" to legacyCmykLut(constantBlack = false),
        )
        val lutAToB = profile("CMYK", "Lab ", 4, "A2B0" to cmykAToB())
        val document = svg("""
            <color-profile name="Proof" href="legacy.icc" rendering-intent="relative-colorimetric"/>
            <color-profile name="Intent" href="legacy.icc" rendering-intent="perceptual"/>
            <color-profile name="Modern" href="modern.icc"/>
            <rect width="8" height="8" fill="red icc-color(Proof, .2, .4, .1, .5)"/>
            <rect x="8" width="8" height="8" fill="red icc-color(Intent, 0, 0, 0, 0)"/>
            <rect x="16" width="8" height="8" fill="red icc-color(Modern, .2, .4, .1, .5)"/>
            <rect x="24" width="8" height="8" fill="red icc-color(Modern, 0, 0, 0, 0)"/>
        """)
        val pixels = assertNotNull(renderSvgImage(
            document,
            SvgParseOptions { maxBytes = 8192 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 32
                imageResolver = SvgImageResolver {
                    SvgImageResource("application/vnd.iccprofile", if (it == "modern.icc") lutAToB else lut16)
                }
            },
        )).bitmap.toPixelMap()
        val middleGray = Color(0xff777777)
        assertNear(middleGray, pixels[4, 4])
        assertNear(Color.Black, pixels[12, 4])
        assertNear(middleGray, pixels[20, 4])
        assertNear(Color.White, pixels[28, 4])
    }

    @Test
    fun rasterProfileOverridesEmbeddedColorBeforeConversionAndPreservesAlpha() = svgRasterTest {
        val document = """<?xml-stylesheet href="theme/paint.css" type="text/css"?>""".encodeToByteArray() + svg("""
            <color-profile name="Swap" href="theme/swap.icc"/>
            <image href="linear.png" width="8" height="4" image-rendering="pixelated"/>
            <image href="linear.png" x="8" width="8" height="4" image-rendering="pixelated" color-profile="sRGB"/>
            <g color-profile="Swap"><image href="linear.png" x="16" width="8" image-rendering="pixelated"/></g>
            <image href="linear.png" x="24" width="8" height="4" image-rendering="pixelated" class="direct"/>
        """)
        val calls = mutableListOf<String>()
        val options = SvgRenderOptions {
            maxLayoutSide = 32
            maxRasterSide = 32
            styleSheetLoader = SvgStyleSheetLoader { href ->
                if (href == "theme/paint.css") ".direct { color-profile: url('swap.icc'); }" else null
            }
            imageResolver = SvgImageResolver { href ->
                calls.add(href)
                when (href) {
                    "linear.png" -> SvgImageResource("image/png", linearRedPng())
                    "theme/swap.icc" -> SvgImageResource("application/vnd.iccprofile", swapProfile())
                    else -> null
                }
            }
        }
        val parsed = assertNotNull(parseSvgDocument(document, SvgParseOptions { maxBytes = 8192 }))
        val pixels = assertNotNull(parsed.render(options)).bitmap.toPixelMap()
        assertEquals(listOf("linear.png", "theme/swap.icc"), calls)
        assertNear(Color(0x80bc0000), pixels[2, 2])
        assertNear(Color(0x80800000), pixels[10, 2])
        assertNear(Color(0x800000bc), pixels[18, 2])
        assertNear(Color(0x800000bc), pixels[26, 2])
        for (x in listOf(2, 10, 18, 26)) {
            assertEquals(128f / 255, pixels[x, 2].alpha)
            assertEquals(0f, pixels[x + 4, 2].alpha)
        }
    }

    @Test
    fun cmykJpegOverrideReplacesTheEmbeddedProfileAndSelectsTheSvgIntent() = svgRasterTest {
        // Opaque cyan JPEG with four Adobe CMYK components.
        val jpeg = Base64.decode("/9j/7gAOQWRvYmUAZAAAAAAC/9sAQwADAgICAgIDAgICAwMDAwQGBAQEBAQIBgYFBgkICgoJCAkJCgwPDAoLDgsJCQ0RDQ4PEBAREAoMEhMSEBMPEBAQ/9sAQwEDAwMEAwQIBAQIEAsJCxAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ/8AAFAgACAAIBAERAAIRAQMRAQQRAP/EABUAAQEAAAAAAAAAAAAAAAAAAAgJ/8QAFBABAAAAAAAAAAAAAAAAAAAAAP/EABUBAQEAAAAAAAAAAAAAAAAAAAcJ/8QAFBEBAAAAAAAAAAAAAAAAAAAAAP/aAA4EAQACEQMRBAAAPwA6AxVNVN//2Q==")
        val black = legacyCmykLut(constantBlack = true)
        val embedded = profile("CMYK", "Lab ", 2, "A2B0" to black)
        val original = assertNotNull(jpegWithProfile(jpeg, embedded))
        val override = profile("CMYK", "Lab ", 4, "A2B0" to cmykAToB(constantBlack = true), "A2B1" to cmykAToB())
            .copyOf(66_000).apply { put32(0, size) }
        val document = svg("""
            <color-profile name="Proof" href="proof.icc" rendering-intent="relative-colorimetric"/>
            <color-profile name="Intent" href="proof.icc" rendering-intent="perceptual"/>
            <image href="image.jpg" width="8" height="8"/>
            <image href="image.jpg" x="8" width="8" height="8" color-profile="Proof"/>
            <image href="image.jpg" x="16" width="8" height="8" color-profile="Intent"/>
        """)
        val pixels = assertNotNull(renderSvgImage(
            document,
            SvgParseOptions { maxBytes = 128 * 1024 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 32
                imageResolver = SvgImageResolver { href ->
                    when (href) {
                        "image.jpg" -> SvgImageResource("image/jpeg", original)
                        "proof.icc" -> SvgImageResource("application/vnd.iccprofile", override)
                        else -> null
                    }
                }
            },
        )).bitmap.toPixelMap()
        assertNear(Color.Black, pixels[4, 4])
        assertNear(Color.White, pixels[12, 4])
        assertNear(Color.Black, pixels[20, 4])
    }

    @Test
    fun absoluteCmykAndYcckUseTheInkAndProfileMediaWhite() = svgRasterTest {
        // The left eight pixels contain full cyan ink; the right eight contain no ink.
        val fixtures = listOf(
            "/9j/7gAOQWRvYmUAZAAAAAAA/9sAQwABAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEB" +
                "AQEBAQEBAQEBAQEB/8AAFAgACAAQBEMRAE0RAFkRAEsRAP/EAB8AAAEFAQEBAQEBAAAAAAAAAAABAgMEBQYHCAkKC//EALUQAAIB" +
                "AwMCBAMFBQQEAAABfQECAwAEEQUSITFBBhNRYQcicRQygZGhCCNCscEVUtHwJDNicoIJChYXGBkaJSYnKCkqNDU2Nzg5OkNERUZH" +
                "SElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6g4SFhoeIiYqSk5SVlpeYmZqio6Slpqeoqaqys7S1tre4ubrCw8TFxsfIycrS09TV" +
                "1tfY2drh4uPk5ebn6Onq8fLz9PX29/j5+v/aAA4EQwBNAFkASwAAPwD/AD/6/v4r+/iv7+K/3+KKKK//2Q==",
            "/9j/7gAOQWRvYmUAZAAAAAAC/9sAQwABAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEB" +
                "AQEBAQEBAQEBAQEB/9sAQwEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEB" +
                "AQEBAQEB/8AAFAgACAAQBAERAAIRAQMRAQQRAP/EAB8AAAEFAQEBAQEBAAAAAAAAAAABAgMEBQYHCAkKC//EALUQAAIBAwMCBAMF" +
                "BQQEAAABfQECAwAEEQUSITFBBhNRYQcicRQygZGhCCNCscEVUtHwJDNicoIJChYXGBkaJSYnKCkqNDU2Nzg5OkNERUZHSElKU1RV" +
                "VldYWVpjZGVmZ2hpanN0dXZ3eHl6g4SFhoeIiYqSk5SVlpeYmZqio6Slpqeoqaqys7S1tre4ubrCw8TFxsfIycrS09TV1tfY2drh" +
                "4uPk5ebn6Onq8fLz9PX29/j5+v/EAB8BAAMBAQEBAQEBAQEAAAAAAAABAgMEBQYHCAkKC//EALURAAIBAgQEAwQHBQQEAAECdwAB" +
                "AgMRBAUhMQYSQVEHYXETIjKBCBRCkaGxwQkjM1LwFWJy0QoWJDThJfEXGBkaJicoKSo1Njc4OTpDREVGR0hJSlNUVVZXWFlaY2Rl" +
                "ZmdoaWpzdHV2d3h5eoKDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uLj5OXm5+jp" +
                "6vLz9PX29/j5+v/aAA4EAQACEQMRBAAAPwD8X6/ynP8Av4P7+K/mfr/Vg/4Bwr//2Q==",
        )
        val table = cmykAToB().apply {
            repeat(16) { cell -> put16(88 + cell * 6, if (cell and 9 == 8) 65535 else 0) }
        }
        val icc = profile("CMYK", "Lab ", 4, "A2B0" to cmykAToB(constantBlack = true),
            "A2B1" to table, "wtpt" to xyz(0.4821, 0.5, 0.41245))
        val bytes = svg("""
            <color-profile name="Proof" href="proof.icc" rendering-intent="absolute-colorimetric"/>
            <image href="proof.jpg" width="16" height="8" color-profile="Proof"/>
        """)
        for (fixture in fixtures) {
            val jpeg = Base64.decode(fixture)
            val pixels = assertNotNull(renderSvgImage(
                bytes,
                SvgParseOptions { maxBytes = 4096 },
                SvgRenderOptions {
                    maxLayoutSide = 32
                    maxRasterSide = 32
                    imageResolver = SvgImageResolver { href ->
                        when (href) {
                            "proof.jpg" -> SvgImageResource("image/jpeg", jpeg)
                            "proof.icc" -> SvgImageResource("application/vnd.iccprofile", icc)
                            else -> null
                        }
                    }
                },
            )).bitmap.toPixelMap()
            assertNear(Color(0xffbcbcbc), pixels[4, 4])
            assertNear(Color.Black, pixels[12, 4])
        }
    }

    @Test
    fun missingOrIncompatibleRasterProfileUsesTheEmbeddedProfile() = svgRasterTest {
        val cmyk = profile("CMYK", "Lab ", 2, "A2B0" to legacyCmykLut(constantBlack = true))
        val document = svg("""
            <color-profile name="Proof" href="proof.icc"/>
            <image href="linear.png" width="8" height="4" image-rendering="pixelated" color-profile="Missing"/>
            <image href="linear.png" x="8" width="8" height="4" image-rendering="pixelated" color-profile="Proof"/>
        """)
        val pixels = assertNotNull(renderSvgImage(
            document,
            SvgParseOptions { maxBytes = 8192 },
            SvgRenderOptions {
                maxLayoutSide = 32
                maxRasterSide = 32
                imageResolver = SvgImageResolver { href ->
                    when (href) {
                        "linear.png" -> SvgImageResource("image/png", linearRedPng())
                        "proof.icc" -> SvgImageResource("application/vnd.iccprofile", cmyk)
                        else -> null
                    }
                }
            },
        )).bitmap.toPixelMap()
        assertNear(Color(0x80bc0000), pixels[2, 2])
        assertNear(Color(0x80bc0000), pixels[10, 2])
    }

    private fun linearRedPng(): ByteArray = Base64.decode(
        // Two RGBA pixels with an embedded linear-sRGB profile. The first is half-opaque red (128, 0, 0).
        "iVBORw0KGgoAAAANSUhEUgAAAAIAAAABCAYAAAD0In+KAAAA+GlDQ1BMaW5lYXIgUkdCAAB4nGNgYDzDAAQsBgwMuXklRUHuTgoRkVEK7E8YGIEQDBKTiwsY8IJv1yBqL+viV4cVcKakFicD6Q9AbJBcUFTCwMCoAGSblZcUgNgRQLZIEdBRQHYOiJ0OYTeA2EkQ9hSwmpAgZyB7BZDNkw5hbwGxkyDsAyB2bk5pMtRekIt5UvNCg0F6gViGwYchkyGPIZUhkaGIQYEhiMGdwQmHeimw+gCGUoYkhhygrmSg+hSGfIZcoF6QGQygMEQPG4RY/mIGBotvDAzMExFiSUA/bG9lYJC4gxBTWcjAwA8U23YlubSoDBZguNgAWJdCbU8pC+gAAAARSURBVHicY2hgYGj4z8DAAAAKhQIAprKj9wAAAABJRU5ErkJggg==",
    )

    private fun svg(body: String): ByteArray = """
        <svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="32" height="8">
            $body
        </svg>
    """.trimIndent().encodeToByteArray()

    private fun swapProfile(): ByteArray {
        // A linear RGB profile with the red and blue colorants exchanged.
        val linear = ByteArray(16).apply {
            putSignature(0, "para")
            put32(12, 65536)
        }
        return profile("RGB ", "XYZ ", 4,
            "rXYZ" to xyz(.1430804, .0606169, .7141733),
            "gXYZ" to xyz(.3850649, .7168786, .0971045),
            "bXYZ" to xyz(.4360747, .2225045, .0139322),
            "rTRC" to linear, "gTRC" to linear, "bTRC" to linear,
        )
    }

    private fun legacyCmykLut(constantBlack: Boolean): ByteArray = ByteArray(176).apply {
        putSignature(0, "mft2")
        this[8] = 4
        this[9] = 3
        this[10] = 2
        put16(48, 2)
        put16(50, 2)
        repeat(4) { put16(54 + it * 4, 65535) }
        repeat(16) { cell ->
            val lightness = if (constantBlack || cell % 2 == 1) 0 else 65280
            put16(68 + cell * 6, lightness)
            put16(70 + cell * 6, 32768)
            put16(72 + cell * 6, 32768)
        }
        repeat(3) { put16(166 + it * 4, 65535) }
    }

    private fun cmykAToB(constantBlack: Boolean = false): ByteArray = ByteArray(232).apply {
        putSignature(0, "mAB ")
        this[8] = 4
        this[9] = 3
        put32(12, 32)
        put32(24, 68)
        put32(28, 184)
        repeat(3) { putSignature(32 + it * 12, "curv") }
        repeat(4) { this[68 + it] = 2 }
        this[84] = 2
        repeat(16) { cell ->
            put16(88 + cell * 6, if (constantBlack || cell % 2 == 1) 0 else 65535)
            put16(90 + cell * 6, 32896)
            put16(92 + cell * 6, 32896)
        }
        repeat(4) { putSignature(184 + it * 12, "curv") }
    }

    private fun xyz(x: Double, y: Double, z: Double) = ByteArray(20).apply {
        putSignature(0, "XYZ ")
        put32(8, (x * 65536).roundToInt())
        put32(12, (y * 65536).roundToInt())
        put32(16, (z * 65536).roundToInt())
    }

    private fun profile(device: String, pcs: String, version: Int, vararg tags: Pair<String, ByteArray>): ByteArray {
        var offset = 132 + 12 * tags.size
        val size = offset + tags.sumOf { (_, payload) -> (payload.size + 3) and -4 }
        return ByteArray(size).apply {
            put32(0, size)
            this[8] = version.toByte()
            putSignature(12, if (device == "RGB ") "mntr" else "prtr")
            putSignature(16, device)
            putSignature(20, pcs)
            putSignature(36, "acsp")
            put32(68, 63190)
            put32(72, 65536)
            put32(76, 54061)
            put32(128, tags.size)
            tags.forEachIndexed { index, (tag, payload) ->
                val entry = 132 + 12 * index
                putSignature(entry, tag)
                put32(entry + 4, offset)
                put32(entry + 8, payload.size)
                payload.copyInto(this, offset)
                offset += (payload.size + 3) and -4
            }
        }
    }

    private fun ByteArray.putSignature(at: Int, tag: String) {
        for (index in tag.indices) this[at + index] = tag[index].code.toByte()
    }

    private fun ByteArray.put16(at: Int, value: Int) {
        this[at] = (value ushr 8).toByte()
        this[at + 1] = value.toByte()
    }

    private fun ByteArray.put32(at: Int, value: Int) {
        put16(at, value ushr 16)
        put16(at + 2, value)
    }

    private fun assertNear(expected: Color, actual: Color) {
        val tolerance = 2f / 255
        assertTrue(abs(expected.red - actual.red) <= tolerance, "$expected vs $actual")
        assertTrue(abs(expected.green - actual.green) <= tolerance, "$expected vs $actual")
        assertTrue(abs(expected.blue - actual.blue) <= tolerance, "$expected vs $actual")
        assertEquals(expected.alpha, actual.alpha)
    }
}
