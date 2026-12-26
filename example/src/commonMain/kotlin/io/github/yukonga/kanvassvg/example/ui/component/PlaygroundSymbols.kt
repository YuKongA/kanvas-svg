package io.github.yukonga.kanvassvg.example.ui.component

import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.ControlCenter
import top.yukonga.miuix.kmp.icon.symbol.MoveFile
import top.yukonga.miuix.kmp.icon.symbol.NotesFill
import top.yukonga.miuix.kmp.icon.symbol.Photos
import top.yukonga.miuix.kmp.icon.symbol.Undo
import top.yukonga.miuix.kmp.symbol.toImageVector

internal object PlaygroundSymbols {
    val Preview by lazy { MiuixIcons.Symbol.Photos.toImageVector(defaultSize = 28.dp) }
    val Options by lazy { MiuixIcons.Symbol.ControlCenter.toImageVector(defaultSize = 28.dp) }
    val Source by lazy { MiuixIcons.Symbol.NotesFill.toImageVector(defaultSize = 28.dp) }
    val OpenFile by lazy { MiuixIcons.Symbol.MoveFile.toImageVector(defaultSize = 28.dp) }
    val Reset by lazy { MiuixIcons.Symbol.Undo.toImageVector(defaultSize = 28.dp) }
    val Close by lazy { MiuixIcons.Symbol.Close1.toImageVector(defaultSize = 28.dp) }
}
