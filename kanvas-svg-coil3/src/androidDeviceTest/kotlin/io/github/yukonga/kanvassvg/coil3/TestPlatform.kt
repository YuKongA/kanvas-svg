package io.github.yukonga.kanvassvg.coil3

import androidx.test.platform.app.InstrumentationRegistry
import coil3.Bitmap

internal val context get() = InstrumentationRegistry.getInstrumentation().targetContext
internal fun Bitmap.pixel(x: Int, y: Int): Int = getPixel(x, y)
