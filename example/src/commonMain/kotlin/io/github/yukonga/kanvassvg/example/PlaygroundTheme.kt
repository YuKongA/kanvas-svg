package io.github.yukonga.kanvassvg.example

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

@Immutable
internal data class PlaygroundPalette(
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceMuted: Color,
    val border: Color,
    val borderStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accent: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val success: Color,
    val successSoft: Color,
    val error: Color,
    val errorSoft: Color,
    val codeBackground: Color,
    val codeText: Color,
)

internal val lightPlaygroundPalette = PlaygroundPalette(
    background = Color(0xFFF3F5F9),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFF8FAFC),
    surfaceMuted = Color(0xFFEFF3F8),
    border = Color(0xFFE2E8F0),
    borderStrong = Color(0xFFCBD5E1),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF334155),
    textMuted = Color(0xFF64748B),
    accent = Color(0xFF2563EB),
    accentSoft = Color(0xFFDBEAFE),
    onAccent = Color(0xFFFFFFFF),
    success = Color(0xFF15803D),
    successSoft = Color(0xFFDCFCE7),
    error = Color(0xFFB91C1C),
    errorSoft = Color(0xFFFEE2E2),
    codeBackground = Color(0xFFF8FAFC),
    codeText = Color(0xFF0F172A),
)

internal val darkPlaygroundPalette = PlaygroundPalette(
    background = Color(0xFF0B1120),
    surface = Color(0xFF111827),
    surfaceElevated = Color(0xFF1E293B),
    surfaceMuted = Color(0xFF172033),
    border = Color(0xFF273549),
    borderStrong = Color(0xFF3B4D68),
    textPrimary = Color(0xFFF8FAFC),
    textSecondary = Color(0xFFCBD5E1),
    textMuted = Color(0xFF94A3B8),
    accent = Color(0xFF38BDF8),
    accentSoft = Color(0xFF0C4A6E),
    onAccent = Color(0xFF082F49),
    success = Color(0xFF4ADE80),
    successSoft = Color(0xFF14532D),
    error = Color(0xFFF87171),
    errorSoft = Color(0xFF450A0A),
    codeBackground = Color(0xFF090E1A),
    codeText = Color(0xFFE2E8F0),
)
