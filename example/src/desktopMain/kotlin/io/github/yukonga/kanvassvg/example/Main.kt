package io.github.yukonga.kanvassvg.example

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.io.FilenameFilter

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "KanvasSVG Playground",
        state = rememberWindowState(width = 1280.dp, height = 820.dp),
    ) {
        KanvasSvgExampleAppInternal(
            onOpenFile = { pickLocalSvgFile(window) },
        )
    }
}

private fun pickLocalSvgFile(parent: Frame): PlaygroundSource? {
    val dialog = FileDialog(parent, "Open SVG or SVGZ file", FileDialog.LOAD).apply {
        filenameFilter = FilenameFilter { _, name ->
            val lower = name.lowercase()
            lower.endsWith(".svg") || lower.endsWith(".svgz")
        }
        isVisible = true
    }
    val dir = dialog.directory ?: return null
    val fileName = dialog.file ?: return null
    val file = File(dir, fileName)
    if (!file.isFile) return null
    val bytes = file.readBytes()
    val isGzip = bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
    return if (isGzip || file.name.lowercase().endsWith(".svgz")) {
        PlaygroundSource.Binary(label = file.name, bytes = bytes)
    } else {
        PlaygroundSource.Text(label = file.name, xml = bytes.decodeToString())
    }
}
