package io.github.yukonga.kanvassvg.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

internal enum class AppColorMode(
    val code: Int,
    val label: String,
) {
    System(0, "Follow System"),
    Light(1, "Light"),
    Dark(2, "Dark"),
    ;

    companion object {
        fun fromCode(code: Int): AppColorMode = entries.firstOrNull { it.code == code } ?: System
    }
}

internal val LocalAppDarkMode = compositionLocalOf { false }
internal val LocalBlurEnabled = compositionLocalOf { false }
internal val LocalIsWideScreen = compositionLocalOf { false }
internal val LocalPageBackdrop = staticCompositionLocalOf<LayerBackdrop?> { null }

internal object PlaygroundStatusColors {
    @Composable
    @ReadOnlyComposable
    fun successContainer(): Color = if (LocalAppDarkMode.current) Color(0xFF1A3825) else Color(0xFFDFFAE4)

    @Composable
    @ReadOnlyComposable
    fun successContent(): Color = if (LocalAppDarkMode.current) Color(0xFF81C784) else Color(0xFF1E7E45)

    @Composable
    @ReadOnlyComposable
    fun errorContainer(): Color = if (LocalAppDarkMode.current) Color(0xFF3A2020) else Color(0xFFFDE8E8)

    @Composable
    @ReadOnlyComposable
    fun errorContent(): Color = if (LocalAppDarkMode.current) Color(0xFFEF9A9A) else Color(0xFFD32F2F)

    @Composable
    @ReadOnlyComposable
    fun infoContainer(): Color = if (LocalAppDarkMode.current) Color(0xFF1A3040) else Color(0xFFE3F2FD)

    @Composable
    @ReadOnlyComposable
    fun infoContent(): Color = if (LocalAppDarkMode.current) Color(0xFF64B5F6) else Color(0xFF1976D2)

    @Composable
    @ReadOnlyComposable
    fun pipelineParse(): Color = if (LocalAppDarkMode.current) Color(0xFF42A5F5) else Color(0xFF1E88E5)

    @Composable
    @ReadOnlyComposable
    fun pipelineRender(): Color = if (LocalAppDarkMode.current) Color(0xFF81C784) else Color(0xFF4CAF50)
}

@Composable
internal fun PlaygroundTheme(
    colorMode: AppColorMode,
    blurEnabled: Boolean,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val isDark = when (colorMode) {
        AppColorMode.Light -> false
        AppColorMode.Dark -> true
        AppColorMode.System -> systemDark
    }
    val controller = remember(colorMode) {
        when (colorMode) {
            AppColorMode.Light -> ThemeController(ColorSchemeMode.Light)
            AppColorMode.Dark -> ThemeController(ColorSchemeMode.Dark)
            AppColorMode.System -> ThemeController(ColorSchemeMode.System)
        }
    }
    MiuixTheme(controller = controller) {
        CompositionLocalProvider(
            LocalAppDarkMode provides isDark,
            LocalBlurEnabled provides (blurEnabled && isRuntimeShaderSupported()),
            LocalContentColor provides MiuixTheme.colorScheme.onBackground,
            content = content,
        )
    }
}

@Composable
internal fun rememberBlurBackdrop(): LayerBackdrop? {
    if (!LocalBlurEnabled.current) return null
    return rememberLayerBackdrop(backgroundColor = MiuixTheme.colorScheme.surface)
}

internal fun Modifier.optionalLayerBackdrop(backdrop: LayerBackdrop?): Modifier =
    if (backdrop != null) layerBackdrop(backdrop) else this

/**
 * Captures the full page tree into [LocalPageBackdrop] so root-hosted glass overlays
 * (dropdowns and bottom sheets) blur top bars, content, and navigation without self-sampling.
 */
@Composable
internal fun PageBackdropBox(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val pageBackdrop = rememberBlurBackdrop()
    CompositionLocalProvider(LocalPageBackdrop provides pageBackdrop) {
        Box(modifier = modifier.optionalLayerBackdrop(pageBackdrop)) {
            content()
        }
    }
}
