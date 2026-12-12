package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

enum class ThemeMode(val label: String) {
  OLED("OLED"),
  DIM("Dim"),
  LIGHT("Light"),
  SYSTEM("System")
}

enum class AccentPreset(val label: String, val color: Color, val onColor: Color) {
  LIME("Lime", Color(0xFFCCFF00), Color(0xFF05070A)),
  CYAN("Cyan", Color(0xFF00E5FF), Color(0xFF05070A)),
  PINK("Pink", Color(0xFFFF4D9D), Color(0xFFFFFFFF)),
  ORANGE("Orange", Color(0xFFFF9800), Color(0xFF05070A)),
  VIOLET("Violet", Color(0xFF9E8CFF), Color(0xFF05070A)),
  BLUE("Blue", Color(0xFF4C8DFF), Color(0xFFFFFFFF)),
  AMBER("Amber", Color(0xFFFFC107), Color(0xFF05070A)),
  MINT("Mint", Color(0xFF4CE8B5), Color(0xFF05070A));

  companion object {
    fun fromPersisted(raw: String?): AccentPreset =
      when (raw) {
        "EMERALD" -> MINT
        else -> entries.firstOrNull { it.name == raw } ?: LIME
      }
  }
}

enum class FontStylePreset(val label: String, val description: String) {
  DEFAULT("Clean", "Easy to read. Inter for titles, names and numbers."),
  COMPACT("Retro", "Pixel titles and fixed-width numbers, like an old terminal."),
  SYSTEM("Mono", "Fixed-width titles, names and numbers. Labels and text stay easy to read.")
}

enum class DensityPreset(val label: String) {
  COMFORTABLE("Comfortable"),
  COMPACT("Compact")
}

@Immutable
data class UdmColors(
  val background: Color,
  val card: Color,
  val raised: Color,
  val border: Color,
  val textPrimary: Color,
  val textSecondary: Color,
  val accent: Color,
  val onAccent: Color,
  val accentContainer: Color,
  val downloadActivity: Color,
  val error: Color,
  val warning: Color,
  val warningSurface: Color,
  val warningBorder: Color,
  val success: Color,
  val isDark: Boolean
)

fun buildUdmColors(mode: ThemeMode, accentPreset: AccentPreset, systemIsDark: Boolean = true): UdmColors {
  val effectiveMode =
    if (mode == ThemeMode.SYSTEM) {
      if (systemIsDark) ThemeMode.OLED else ThemeMode.LIGHT
    } else mode
  val accent = accentPreset.color
  val onAccent = accentPreset.onColor
  return when (effectiveMode) {
    ThemeMode.OLED, ThemeMode.SYSTEM ->
      UdmColors(
        background = Color(0xFF05070A),
        card = Color(0xFF0D1117),
        raised = Color(0xFF161B22),
        border = Color(0xFF1F2937),
        textPrimary = Color(0xFFF3F4F6),
        textSecondary = Color(0xFF9CA3AF),
        accent = accent,
        onAccent = onAccent,
        accentContainer = accent.copy(alpha = 0.16f),
        downloadActivity = Color(0xFF00E5FF),
        error = Color(0xFFFF4D79),
        warning = Color(0xFFFFB020),
        warningSurface = Color(0xFF1E1605),
        warningBorder = Color(0xFF523808),
        success = Color(0xFF3DDC84),
        isDark = true
      )
    ThemeMode.DIM ->
      UdmColors(
        background = Color(0xFF0F141B),
        card = Color(0xFF161D26),
        raised = Color(0xFF1F2834),
        border = Color(0xFF2B3748),
        textPrimary = Color(0xFFF3F4F6),
        textSecondary = Color(0xFFA0AEC0),
        accent = accent,
        onAccent = onAccent,
        accentContainer = accent.copy(alpha = 0.18f),
        downloadActivity = Color(0xFF00E5FF),
        error = Color(0xFFFF4D79),
        warning = Color(0xFFFFB020),
        warningSurface = Color(0xFF281E0A),
        warningBorder = Color(0xFF6B490B),
        success = Color(0xFF3DDC84),
        isDark = true
      )
    ThemeMode.LIGHT ->
      UdmColors(
        background = Color(0xFFF4F6F9),
        card = Color(0xFFFFFFFF),
        raised = Color(0xFFEFF3F8),
        border = Color(0xFFD5DCE6),
        textPrimary = Color(0xFF0F172A),
        textSecondary = Color(0xFF64748B),
        accent = if (accentPreset == AccentPreset.LIME) Color(0xFF65A30D) else accent,
        onAccent = Color.White,
        accentContainer =
          (if (accentPreset == AccentPreset.LIME) Color(0xFF65A30D) else accent).copy(alpha = 0.14f),
        downloadActivity = Color(0xFF0284C7),
        error = Color(0xFFE11D48),
        warning = Color(0xFFD97706),
        warningSurface = Color(0xFFFEF3C7),
        warningBorder = Color(0xFFF59E0B),
        success = Color(0xFF16A34A),
        isDark = false
      )
  }
}
