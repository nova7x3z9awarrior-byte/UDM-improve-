package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.R

val InterFontFamily = FontFamily(
  Font(R.font.inter, FontWeight.Normal),
  Font(R.font.inter, FontWeight.Medium),
  Font(R.font.inter, FontWeight.SemiBold),
  Font(R.font.inter, FontWeight.Bold)
)

val SpaceMonoFontFamily = FontFamily(
  Font(R.font.space_mono, FontWeight.Normal),
  Font(R.font.space_mono, FontWeight.Bold)
)

val SilkscreenFontFamily = FontFamily(
  Font(R.font.silkscreen, FontWeight.Normal),
  Font(R.font.silkscreen, FontWeight.Bold)
)

fun buildUdmTypography(preset: FontStylePreset): Typography {
  val titleFamily =
    when (preset) {
      FontStylePreset.DEFAULT -> InterFontFamily
      FontStylePreset.COMPACT -> SilkscreenFontFamily
      FontStylePreset.SYSTEM -> SpaceMonoFontFamily
    }
  val bodyFamily =
    when (preset) {
      FontStylePreset.DEFAULT -> InterFontFamily
      FontStylePreset.COMPACT -> InterFontFamily
      FontStylePreset.SYSTEM -> InterFontFamily
    }
  val numberFamily =
    when (preset) {
      FontStylePreset.DEFAULT -> InterFontFamily
      FontStylePreset.COMPACT -> SpaceMonoFontFamily
      FontStylePreset.SYSTEM -> SpaceMonoFontFamily
    }
  val nameFamily =
    when (preset) {
      FontStylePreset.DEFAULT -> InterFontFamily
      FontStylePreset.COMPACT -> InterFontFamily
      FontStylePreset.SYSTEM -> SpaceMonoFontFamily
    }

  return Typography(
    displaySmall =
      TextStyle(
        fontFamily = SilkscreenFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = 1.sp
      ),
    headlineSmall =
      TextStyle(
        fontFamily = titleFamily,
        fontWeight = FontWeight.Bold,
        fontSize = if (preset == FontStylePreset.COMPACT) 18.sp else 20.sp,
        lineHeight = 26.sp
      ),
    titleLarge =
      TextStyle(
        fontFamily = titleFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = if (preset == FontStylePreset.COMPACT) 16.sp else 18.sp,
        lineHeight = 24.sp
      ),
    titleMedium =
      TextStyle(
        fontFamily = nameFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp
      ),
    titleSmall =
      TextStyle(
        fontFamily = nameFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp
      ),
    bodyLarge =
      TextStyle(
        fontFamily = nameFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
      ),
    bodyMedium =
      TextStyle(
        fontFamily = bodyFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp
      ),
    bodySmall =
      TextStyle(
        fontFamily = bodyFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
      ),
    labelLarge =
      TextStyle(
        fontFamily = titleFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp
      ),
    labelMedium =
      TextStyle(
        fontFamily = numberFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp
      ),
    labelSmall =
      TextStyle(
        fontFamily = bodyFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp
      )
  )
}
