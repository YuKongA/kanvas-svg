package io.github.yukonga.kanvassvg.coil3

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import coil3.Bitmap
import coil3.Canvas as CoilCanvas

internal actual fun ImageBitmap.coilBitmap(): Bitmap = asAndroidBitmap()
internal actual fun CoilCanvas.composeCanvas(): Canvas = Canvas(this)
