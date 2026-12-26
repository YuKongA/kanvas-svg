package io.github.yukonga.kanvassvg

import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.skiaCanvas
import io.github.yukonga.kanvassvg.graphics.Canvas
import org.jetbrains.skia.Picture
import org.jetbrains.skia.PictureRecorder
import org.jetbrains.skia.Rect as SkRect
import kotlin.math.ceil

internal actual class SvgDisplayList(
    private val picture: Picture,
    actual val width: Float,
    actual val height: Float,
) {
    actual fun isValid(): Boolean = !picture.isClosed

    actual fun replay(composeCanvas: ComposeCanvas, targetWidth: Float, targetHeight: Float): Boolean {
        if (picture.isClosed) return false
        val target = composeCanvas.skiaCanvas
        val save = target.save()
        try {
            target.clipRect(SkRect.makeWH(targetWidth, targetHeight))
            if (targetWidth != width || targetHeight != height) {
                target.scale(targetWidth / width, targetHeight / height)
            }
            target.drawPicture(picture)
        } finally {
            target.restoreToCount(save)
        }
        return true
    }

    actual fun dispose() {
        if (!picture.isClosed) picture.close()
    }
}

internal actual fun recordSvgDisplayList(
    composeCanvas: ComposeCanvas,
    recordWidth: Float,
    recordHeight: Float,
    draw: (Canvas) -> Unit,
): SvgDisplayList? {
    val intW = ceil(recordWidth).toInt().coerceAtLeast(1)
    val intH = ceil(recordHeight).toInt().coerceAtLeast(1)
    val recorder = PictureRecorder()
    var picture: Picture? = null
    return try {
        val skCanvas = recorder.beginRecording(SkRect.makeWH(recordWidth, recordHeight))
        val canvas = Canvas(skCanvas, intW, intH)
        draw(canvas)
        picture = recorder.finishRecordingAsPicture()
        SvgDisplayList(picture, recordWidth, recordHeight)
    } catch (error: Throwable) {
        picture?.close()
        throw error
    } finally {
        recorder.close()
    }
}
