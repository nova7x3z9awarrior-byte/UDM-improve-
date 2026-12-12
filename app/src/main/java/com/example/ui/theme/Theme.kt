package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

val LocalUdmColors = staticCompositionLocalOf { buildUdmColors(ThemeMode.OLED, AccentPreset.LIME) }

private val UdmShapes = Shapes(
  extraSmall = RoundedCornerShape(6.dp),
  small = RoundedCornerShape(10.dp),
  medium = RoundedCornerShape(14.dp),
  large = RoundedCornerShape(18.dp),
  extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun UdmTheme(
  themeMode: ThemeMode = ThemeMode.OLED,
  accentPreset: AccentPreset = AccentPreset.LIME,
  fontStylePreset: FontStylePreset = FontStylePreset.DEFAULT,
  content: @Composable () -> Unit
) {
  val systemDark = isSystemInDarkTheme()
  val colors = remember(themeMode, accentPreset, systemDark) {
    buildUdmColors(themeMode, accentPreset, systemDark)
  }
  val m3Scheme = remember(colors) {
    if (colors.isDark) {
      darkColorScheme(
        primary = colors.accent,
        onPrimary = colors.onAccent,
        primaryContainer = colors.accentContainer,
        onPrimaryContainer = colors.accent,
        secondary = colors.downloadActivity,
        onSecondary = colors.onAccent,
        background = colors.background,
        onBackground = colors.textPrimary,
        surface = colors.card,
        onSurface = colors.textPrimary,
        surfaceVariant = colors.raised,
        onSurfaceVariant = colors.textSecondary,
        outline = colors.border,
        error = colors.error
      )
    } else {
      lightColorScheme(
        primary = colors.accent,
        onPrimary = colors.onAccent,
        primaryContainer = colors.accentContainer,
        onPrimaryContainer = colors.accent,
        secondary = colors.downloadActivity,
        onSecondary = colors.onAccent,
        background = colors.background,
        onBackground = colors.textPrimary,
        surface = colors.card,
        onSurface = colors.textPrimary,
        surfaceVariant = colors.raised,
        onSurfaceVariant = colors.textSecondary,
        outline = colors.border,
        error = colors.error
      )
    }
  }
  val typography = remember(fontStylePreset) {
    buildUdmTypography(fontStylePreset)
  }

  val view = LocalView.current
  if (!view.isInEditMode) {
    LaunchedEffect(view, colors.background, colors.isDark) {
      val window = (view.context as? Activity)?.window
      if (window != null) {
        window.statusBarColor = colors.background.toArgb()
        window.navigationBarColor = colors.background.toArgb()
        val insets = WindowCompat.getInsetsController(window, view)
        insets.isAppearanceLightStatusBars = !colors.isDark
        insets.isAppearanceLightNavigationBars = !colors.isDark
      }
    }
  }

  CompositionLocalProvider(LocalUdmColors provides colors) {
    MaterialTheme(
      colorScheme = m3Scheme,
      typography = typography,
      shapes = UdmShapes,
      content = content
    )
  }
}
