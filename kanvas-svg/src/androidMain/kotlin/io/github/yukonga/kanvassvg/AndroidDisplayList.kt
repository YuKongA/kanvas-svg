package io.github.yukonga.kanvassvg

import android.graphics.RenderNode
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.nativeCanvas
import io.github.yukonga.kanvassvg.graphics.Canvas
import kotlin.math.ceil

internal actual class SvgDisplayList(
    private val node: RenderNode,
    actual val width: Float,
    actual val height: Float,
) {
    actual fun isValid(): Boolean = node.hasDisplayList()

    actual fun replay(composeCanvas: ComposeCanvas, targetWidth: Float, targetHeight: Float): Boolean {
        val target = composeCanvas.nativeCanvas
        if (!target.isHardwareAccelerated || !node.hasDisplayList()) return false
        val save = target.save()
        try {
            target.clipRect(0f, 0f, targetWidth, targetHeight)
            if (targetWidth != width || targetHeight != height) {
                target.scale(targetWidth / width, targetHeight / height)
            }
            target.drawRenderNode(node)
        } finally {
            target.restoreToCount(save)
        }
        return true
    }

    actual fun dispose() {
        node.discardDisplayList()
    }
}

internal actual fun recordSvgDisplayList(
    composeCanvas: ComposeCanvas,
    recordWidth: Float,
    recordHeight: Float,
    draw: (Canvas) -> Unit,
): SvgDisplayList? {
    if (!composeCanvas.nativeCanvas.isHardwareAccelerated) return null
    val intW = ceil(recordWidth).toInt().coerceAtLeast(1)
    val intH = ceil(recordHeight).toInt().coerceAtLeast(1)
    val node = RenderNode("KanvasSvgDisplayList").apply {
        setPosition(0, 0, intW, intH)
        setClipToBounds(true)
    }
    var complete = false
    val recording = node.beginRecording(intW, intH)
    try {
        val canvas = Canvas(androidx.compose.ui.graphics.Canvas(recording), intW, intH)
        draw(canvas)
        complete = true
    } finally {
        node.endRecording()
        if (!complete) node.discardDisplayList()
    }
    return SvgDisplayList(node, recordWidth, recordHeight)
}
