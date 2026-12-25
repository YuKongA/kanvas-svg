package io.github.yukonga.kanvassvg

import android.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SvgRadialGradientTest {
    @Test
    fun tangentRepeatAveragesTheRampOnTheTransformedOutside() {
        val bitmap = checkNotNull(renderSvgImage(
            """
            <svg width="40" height="16">
              <radialGradient id="ink" gradientUnits="userSpaceOnUse" cx="10" cy="8" r="6" fx="16"
                              gradientTransform="translate(32) scale(-1 1)" spreadMethod="repeat">
                <stop stop-color="red" stop-opacity=".25"/>
                <stop offset="1" stop-color="blue" stop-opacity=".75"/>
              </radialGradient>
              <rect width="40" height="16" fill="url(#ink)"/>
            </svg>
            """.trimIndent().encodeToByteArray(),
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 40; maxRasterSide = 40 },
        )).bitmap.asAndroidBitmap()
        try {
            val outside = bitmap.getPixel(8, 4)
            assertTrue("outside ARGB ${outside.toUInt().toString(16)}",
                Color.alpha(outside) in 127..128 && Color.red(outside) in 126..129 &&
                    Color.green(outside) == 0 && Color.blue(outside) in 126..129)
            val inside = bitmap.getPixel(19, 8)
            assertTrue("inside ARGB ${inside.toUInt().toString(16)}", Color.red(inside) > Color.blue(inside))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun eccentricRadialGradientRepeatsColorAndOpacityInTransformedCoordinates() {
        fun render(transform: String, centerX: Int, focusX: Int, y: Int) = checkNotNull(renderSvgImage(
            """
            <svg width="48" height="16">
              <radialGradient id="ink" gradientUnits="userSpaceOnUse" $transform
                              spreadMethod="repeat" cx="$centerX" cy="$y" r="14" fx="$focusX" fy="$y" fr="2">
                <stop stop-color="blue" stop-opacity=".25"/>
                <stop offset="1" stop-color="red" stop-opacity=".75"/>
              </radialGradient>
              <rect width="48" height="16" fill="url(#ink)"/>
            </svg>
            """.trimIndent().encodeToByteArray(),
            SvgParseOptions { maxBytes = 4096 },
            SvgRenderOptions { maxLayoutSide = 96; maxRasterSide = 96 },
        )).bitmap.asAndroidBitmap()
        val bitmap = render("gradientTransform='translate(2 8)'", 10, 2, 0)
        val reference = render("", 12, 4, 8)
        try {
            assertTrue("transformed ${bitmap.getPixel(22, 16).toUInt().toString(16)}, reference ${reference.getPixel(22, 16).toUInt().toString(16)}",
                bitmap.sameAs(reference))
            val early = bitmap.getPixel(22, 16)
            val repeated = bitmap.getPixel(62, 16)
            val late = bitmap.getPixel(42, 16)
            assertTrue("early ARGB ${early.toUInt().toString(16)}",
                Color.red(early) in 60..75 && Color.blue(early) in 180..200 && Color.alpha(early) in 90..105)
            assertTrue("late ARGB ${late.toUInt().toString(16)}",
                Color.red(late) in 190..205 && Color.blue(late) in 50..70 && Color.alpha(late) in 155..170)
            for (channel in listOf<(Int) -> Int>(Color::red, Color::blue, Color::alpha)) {
                assertTrue(abs(channel(early) - channel(repeated)) <= 2)
            }
        } finally {
            bitmap.recycle()
            reference.recycle()
        }
    }
}
