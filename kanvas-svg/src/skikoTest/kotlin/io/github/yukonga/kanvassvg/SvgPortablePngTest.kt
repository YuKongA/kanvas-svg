package io.github.yukonga.kanvassvg

import io.github.yukonga.kanvassvg.graphics.InvalidPngZlib
import io.github.yukonga.kanvassvg.graphics.inflatePng
import io.github.yukonga.kanvassvg.graphics.sampleLargePng
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SvgPortablePngTest {
    @Test
    fun inflatesStoredFixedAndDynamicBlocksWithinTheExpectedLength() {
        val streams = listOf(
            31 to "eAEBHwDg/wABAgMEBQYAAQIDBAUGAAECAwQFBgABAgMEBQYAAQIFcQBY",
            4000 to "eAFjYGRiZmFlYxilRqlRapQapUapUWqUGqVGqVFqlBqlRqlRauAoADQALts=",
            4000 to "eNrtxbEBADAEADC0/H+yMyzJksh6vyckSZIkSdJdCzQALts=",
        )
        for ((length, base64) in streams) {
            val stream = Base64.decode(base64)
            var emitted = 0
            inflatePng(stream, length) { assertEquals(emitted++ % 7, it) }
            assertEquals(length, emitted)
            emitted = 0
            assertFailsWith<InvalidPngZlib> { inflatePng(stream, length - 1) { emitted++ } }
            assertEquals(true, emitted < length)
            stream[stream.lastIndex] = (stream.last().toInt() xor 1).toByte()
            assertFailsWith<InvalidPngZlib> { inflatePng(stream, length) {} }
        }
    }

    @Test
    fun samplesPackedIndexedAdam7AcrossPasses() = svgRasterTest {
        val png = Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAcAAAAFAgMAAAGD8y7dAAAADFBMVEX/AAAA/wAAAP/////7AGD2AAAABHRSTlP/AP//07BylAAAAB1JREFUeNpjYGBoAMIChgsMOQwSQLyBgXUNQ9QHADtFBdwzOL2GAAAAAElFTkSuQmCC")
        val bitmap = assertNotNull(sampleLargePng(png, 7, 5, 2, { _, _ -> }, {}))
        try {
            assertEquals(4, bitmap.width)
            assertEquals(3, bitmap.height)
            val pixels = IntArray(12)
            bitmap.getPixels(pixels, 0, 4, 0, 0, 4, 3)
            val red = 0xffff0000.toInt()
            val blue = 0xff0000ff.toInt()
            val white = -1
            assertContentEquals(intArrayOf(red, 0, blue, white, 0, blue, white, red, blue, white, red, 0), pixels)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun comparesTransparencyBeforeReducingSixteenBitChannels() = svgRasterTest {
        val png = Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAMAAAABEAIAAADEEl+gAAAABnRSTlMR/yL/M/8BgsjGAAAAFklEQVR42mMQ/K/03/j/agYQEGQAsQFAVgZzT98+iAAAAABJRU5ErkJggg==")
        val bitmap = assertNotNull(sampleLargePng(png, 3, 1, 2, { _, _ -> }, {}))
        try {
            val pixels = IntArray(2)
            bitmap.getPixels(pixels, 0, 2, 0, 0, 2, 1)
            assertEquals(0, pixels[0])
            assertEquals(255, pixels[1] ushr 24)
            assertEquals(17, pixels[1] ushr 16 and 255)
        } finally {
            bitmap.recycle()
        }
        assertNull(sampleLargePng(png.copyOf(png.size - 1), 3, 1, 2, { _, _ -> }, {}))
    }
}
