package io.github.yukonga.kanvassvg.coil3

import coil3.Bitmap
import coil3.PlatformContext

internal val context = PlatformContext.INSTANCE
internal fun Bitmap.pixel(x: Int, y: Int): Int = getColor(x, y)
