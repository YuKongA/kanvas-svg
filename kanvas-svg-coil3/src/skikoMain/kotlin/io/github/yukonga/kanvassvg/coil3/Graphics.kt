package io.github.yukonga.kanvassvg.coil3

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.asSkiaBitmap
import coil3.Bitmap
import coil3.Canvas as CoilCanvas

internal actual fun ImageBitmap.coilBitmap(): Bitmap = asSkiaBitmap()
internal actual fun CoilCanvas.composeCanvas(): Canvas = asComposeCanvas()
