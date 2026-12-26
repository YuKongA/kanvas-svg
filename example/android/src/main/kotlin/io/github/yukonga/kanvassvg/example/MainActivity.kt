package io.github.yukonga.kanvassvg.example

import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.remember
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : ComponentActivity() {
    private var colorModeState = 0
    private var lastEdgeToEdgeDark: Boolean? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        colorModeState = savedInstanceState?.getInt(KEY_COLOR_MODE, 0) ?: 0
        super.onCreate(savedInstanceState)
        updateEdgeToEdge(colorModeState)

        setContent {
            val onColorModeChange = remember {
                { next: Int ->
                    if (colorModeState != next) {
                        colorModeState = next
                        updateEdgeToEdge(next)
                    }
                }
            }

            KanvasSvgExampleApp(
                initialColorMode = colorModeState,
                onColorModeChange = onColorModeChange,
            )
        }
    }

    override fun onResume() {
        super.onResume()
        updateEdgeToEdge(colorModeState)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) updateEdgeToEdge(colorModeState)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateEdgeToEdge(colorModeState)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_COLOR_MODE, colorModeState)
    }

    private fun updateEdgeToEdge(colorMode: Int) {
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val isDark = when (colorMode) {
            2 -> true
            1 -> false
            else -> systemDark
        }
        if (lastEdgeToEdgeDark != isDark) {
            lastEdgeToEdgeDark = isDark
            val barStyle = if (isDark) {
                SystemBarStyle.dark(Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            }
            enableEdgeToEdge(
                statusBarStyle = barStyle,
                navigationBarStyle = barStyle,
            )
            window.isNavigationBarContrastEnforced = false
        }
        enforceSystemBarsAppearance(isDark)
        window.decorView.post {
            enforceSystemBarsAppearance(isDark)
        }
    }

    private fun enforceSystemBarsAppearance(isDark: Boolean) {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isDark
            isAppearanceLightNavigationBars = !isDark
        }
    }

    private companion object {
        const val KEY_COLOR_MODE = "color_mode"
    }
}
