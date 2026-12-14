package com.example.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalUdmColors

enum class SettingsDest(val title: String) {
  ABOUT("About"),
  UPDATES("Updates"),
  STATS("Stats"),
  TIPS("Tips"),
  APPEARANCE("Appearance"),
  ASSISTANT("Assistant"),
  BROWSER("Browser"),
  BROWSER_GENERAL("General"),
  BROWSER_START_PAGE("Start page"),
  BROWSER_PRIVACY("Privacy and site data"),
  BROWSER_ADS_POPUPS("Ads and pop-ups"),
  BROWSER_FILTER_LISTS("Filter lists"),
  BROWSER_ALLOWED_SITES("Allowed sites"),
  BROWSER_BLOCKED_POPUPS("Blocked pop-ups"),
  BROWSER_MORE("More"),
  BROWSER_BOOKMARKS("Bookmarks"),
  BROWSER_HISTORY("History"),
  BROWSER_USER_SCRIPTS("User scripts"),
  NOTIFICATIONS("Notifications"),
  BACKUP("Backup and restore"),
  SEARCH_SOURCES("Search sources"),
  AUTO_DOWNLOAD("Auto-download"),
  SUBTITLES("Subtitles"),
  ADDING_FINISHING("Adding and finishing"),
  VIDEO_SITES("Video sites"),
  DEBRID("Debrid services"),
  SPEED_SHARING("Speed and sharing"),
  STORAGE("Storage"),
  SCHEDULING("Scheduling"),
  WATCHES("Watches"),
  NETWORK("Network"),
  POWER("Power")
}

internal val LocalSettingsBackEnabled = compositionLocalOf { true }

@Composable
fun SettingsSubScaffold(
  title: String,
  onBack: () -> Unit,
  itemSpacing: androidx.compose.ui.unit.Dp = 12.dp,
  listTestTag: String = "settings_sub_list",
  content: LazyListScope.() -> Unit
) {
  val colors = LocalUdmColors.current
  val listState = rememberLazyListState()
  BackHandler(enabled = LocalSettingsBackEnabled.current, onBack = onBack)
  Column(modifier = Modifier.fillMaxSize().background(colors.background)) {
    SettingsSubHeaderBar(title = title, onBack = onBack)
    LazyColumn(
      state = listState,
      flingBehavior = ScrollableDefaults.flingBehavior(),
      modifier = Modifier.fillMaxSize().testTag(listTestTag),
      contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
      verticalArrangement = Arrangement.spacedBy(itemSpacing),
      content = content
    )
  }
}

@Composable
fun SettingsScrollSubScaffold(
  title: String,
  onBack: () -> Unit,
  itemSpacing: androidx.compose.ui.unit.Dp = 12.dp,
  scrollTestTag: String = "settings_sub_scroll",
  content: @Composable ColumnScope.() -> Unit
) {
  val colors = LocalUdmColors.current
  val scrollState = rememberScrollState()
  BackHandler(enabled = LocalSettingsBackEnabled.current, onBack = onBack)
  Column(modifier = Modifier.fillMaxSize().background(colors.background)) {
    SettingsSubHeaderBar(title = title, onBack = onBack)
    Column(
      modifier =
        Modifier.fillMaxSize()
          .verticalScroll(scrollState)
          .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp)
          .testTag(scrollTestTag),
      verticalArrangement = Arrangement.spacedBy(itemSpacing),
      content = content
    )
  }
}

@Composable
private fun SettingsSubHeaderBar(
  title: String,
  onBack: () -> Unit
) {
  val colors = LocalUdmColors.current
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    IconButton(
      onClick = onBack,
      modifier = Modifier.size(48.dp).testTag("settings_sub_back")
    ) {
      Icon(
        Icons.AutoMirrored.Filled.ArrowBack,
        contentDescription = "Back",
        tint = colors.textPrimary
      )
    }
    Spacer(Modifier.width(4.dp))
    Text(
      title,
      style = MaterialTheme.typography.titleLarge,
      color = colors.textPrimary,
      fontWeight = FontWeight.Bold
    )
  }
}

@Composable
fun SettingsSectionHeader(text: String) {
  val colors = LocalUdmColors.current
  Text(
    text = text,
    style = MaterialTheme.typography.bodySmall,
    color = colors.textSecondary,
    fontWeight = FontWeight.Medium,
    modifier = Modifier.padding(start = 4.dp, top = 4.dp)
  )
}

@Composable
fun SettingsCaption(text: String) {
  val colors = LocalUdmColors.current
  Text(
    text = text,
    style = MaterialTheme.typography.bodySmall,
    color = colors.textSecondary,
    lineHeight = 17.sp,
    modifier = Modifier.padding(horizontal = 4.dp)
  )
}

@Composable
fun GroupedSettingsItemCard(
  isFirst: Boolean,
  isLast: Boolean,
  bottomSpacing: androidx.compose.ui.unit.Dp = 12.dp,
  modifier: Modifier = Modifier,
  content: @Composable ColumnScope.() -> Unit
) {
  val colors = LocalUdmColors.current
  val cardColor = colors.card
  val borderColor = colors.border
  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .padding(bottom = if (isLast) bottomSpacing else 0.dp)
        .drawWithCache {
          val radius = 16.dp.toPx()
          val stroke = 1.dp.toPx()
          val halfStroke = stroke / 2f
          if (isFirst && isLast) {
            onDrawBehind {
              drawRoundRect(color = cardColor, cornerRadius = CornerRadius(radius, radius))
              drawRoundRect(
                color = borderColor,
                topLeft = Offset(halfStroke, halfStroke),
                size = Size(size.width - stroke, size.height - stroke),
                cornerRadius = CornerRadius(radius, radius),
                style = Stroke(stroke)
              )
            }
          } else if (!isFirst && !isLast) {
            onDrawBehind {
              drawRect(color = cardColor)
              drawLine(
                color = borderColor,
                start = Offset(halfStroke, 0f),
                end = Offset(halfStroke, size.height),
                strokeWidth = stroke
              )
              drawLine(
                color = borderColor,
                start = Offset(size.width - halfStroke, 0f),
                end = Offset(size.width - halfStroke, size.height),
                strokeWidth = stroke
              )
            }
          } else {
            val topR = if (isFirst) CornerRadius(radius, radius) else CornerRadius.Zero
            val bottomR = if (isLast) CornerRadius(radius, radius) else CornerRadius.Zero
            val fillPath =
              Path().apply {
                addRoundRect(
                  RoundRect(
                    rect = Rect(0f, 0f, size.width, size.height),
                    topLeft = topR,
                    topRight = topR,
                    bottomRight = bottomR,
                    bottomLeft = bottomR
                  )
                )
              }
            val borderPath =
              Path().apply {
                if (isFirst) {
                  moveTo(halfStroke, size.height)
                  lineTo(halfStroke, radius)
                  arcTo(
                    rect = Rect(halfStroke, halfStroke, halfStroke + radius * 2f, halfStroke + radius * 2f),
                    startAngleDegrees = 180f,
                    sweepAngleDegrees = 90f,
                    forceMoveTo = false
                  )
                  lineTo(size.width - halfStroke - radius, halfStroke)
                  arcTo(
                    rect = Rect(size.width - halfStroke - radius * 2f, halfStroke, size.width - halfStroke, halfStroke + radius * 2f),
                    startAngleDegrees = 270f,
                    sweepAngleDegrees = 90f,
                    forceMoveTo = false
                  )
                  lineTo(size.width - halfStroke, size.height)
                } else {
                  moveTo(halfStroke, 0f)
                  lineTo(halfStroke, size.height - radius)
                  arcTo(
                    rect = Rect(halfStroke, size.height - halfStroke - radius * 2f, halfStroke + radius * 2f, size.height - halfStroke),
                    startAngleDegrees = 180f,
                    sweepAngleDegrees = -90f,
                    forceMoveTo = false
                  )
                  lineTo(size.width - halfStroke - radius, size.height - halfStroke)
                  arcTo(
                    rect = Rect(size.width - halfStroke - radius * 2f, size.height - halfStroke - radius * 2f, size.width - halfStroke, size.height - halfStroke),
                    startAngleDegrees = 90f,
                    sweepAngleDegrees = -90f,
                    forceMoveTo = false
                  )
                  lineTo(size.width - halfStroke, 0f)
                }
              }
            onDrawBehind {
              drawPath(fillPath, color = cardColor)
              drawPath(borderPath, color = borderColor, style = Stroke(stroke))
            }
          }
        },
    content = content
  )
}

@Composable
fun SettingsCard(
  modifier: Modifier = Modifier,
  highlighted: Boolean = false,
  content: @Composable ColumnScope.() -> Unit
) {
  val colors = LocalUdmColors.current
  val bg = if (highlighted) colors.accentContainer else colors.card
  val borderColor = if (highlighted) colors.accent else colors.border
  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .drawWithCache {
          val r = 16.dp.toPx()
          val cr = CornerRadius(r, r)
          val stroke = 1.dp.toPx()
          val half = stroke / 2f
          val borderStroke = Stroke(stroke)
          onDrawBehind {
            drawRoundRect(color = bg, cornerRadius = cr)
            drawRoundRect(
              color = borderColor,
              topLeft = Offset(half, half),
              size = Size(size.width - stroke, size.height - stroke),
              cornerRadius = cr,
              style = borderStroke
            )
          }
        }
        .padding(vertical = 4.dp),
    content = content
  )
}

@Composable
fun UdmToggleSwitch(
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  enabled: Boolean = true,
  modifier: Modifier = Modifier
) {
  val colors = LocalUdmColors.current
  val thumbProgress by
    animateFloatAsState(
      targetValue = if (checked) 1f else 0f,
      animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
      label = "udm_toggle_thumb"
    )
  val trackColor =
    when {
      checked && enabled -> colors.accent
      checked && !enabled -> colors.accent.copy(alpha = 0.45f)
      else -> colors.raised
    }
  val borderColor = if (checked) trackColor else colors.border
  val thumbColor =
    if (checked) colors.onAccent else colors.textSecondary.copy(alpha = 0.75f)
  Box(
    modifier =
      modifier
        .size(width = 48.dp, height = 28.dp)
        .clickable(enabled = enabled) { onCheckedChange(!checked) }
        .drawWithCache {
          val outerR = 7.dp.toPx()
          val outerCr = CornerRadius(outerR, outerR)
          val stroke = 1.dp.toPx()
          val half = stroke / 2f
          val borderStroke = Stroke(stroke)
          val inset = 3.dp.toPx()
          val thumbSize = 20.dp.toPx()
          val thumbSizeObj = Size(thumbSize, thumbSize)
          val thumbR = 4.dp.toPx()
          val thumbCr = CornerRadius(thumbR, thumbR)
          val thumbTravel = (size.width - inset - thumbSize) - inset
          val thumbTop = (size.height - thumbSize) / 2f
          onDrawBehind {
            drawRoundRect(color = trackColor, cornerRadius = outerCr)
            if (!checked) {
              drawRoundRect(
                color = borderColor,
                topLeft = Offset(half, half),
                size = Size(size.width - stroke, size.height - stroke),
                cornerRadius = outerCr,
                style = borderStroke
              )
            }
            val thumbLeft = inset + thumbTravel * thumbProgress
            drawRoundRect(
              color = thumbColor,
              topLeft = Offset(thumbLeft, thumbTop),
              size = thumbSizeObj,
              cornerRadius = thumbCr
            )
          }
        }
  )
}

@Composable
fun UdmPixelCheckbox(selected: Boolean) {
  val colors = LocalUdmColors.current
  val borderColor = if (selected) colors.accent else colors.textSecondary.copy(alpha = 0.55f)
  val accentColor = colors.accent
  Box(
    modifier =
      Modifier.size(20.dp)
        .drawWithCache {
          val r = 2.dp.toPx()
          val cr = CornerRadius(r, r)
          val stroke = 2.dp.toPx()
          val half = stroke / 2f
          val borderStroke = Stroke(stroke)
          val inner = 10.dp.toPx()
          val off = (size.width - inner) / 2f
          val innerOffset = Offset(off, off)
          val innerSize = Size(inner, inner)
          onDrawBehind {
            drawRoundRect(
              color = borderColor,
              topLeft = Offset(half, half),
              size = Size(size.width - stroke, size.height - stroke),
              cornerRadius = cr,
              style = borderStroke
            )
            if (selected) {
              drawRect(color = accentColor, topLeft = innerOffset, size = innerSize)
            }
          }
        }
  )
}

@Composable
fun UdmOptionPill(
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  val colors = LocalUdmColors.current
  val bgColor = if (selected) colors.accentContainer else colors.raised.copy(alpha = 0.45f)
  val borderColor = if (selected) colors.accent else colors.border
  Box(
    modifier =
      modifier
        .drawWithCache {
          val r = 22.dp.toPx()
          val cr = CornerRadius(r, r)
          val stroke = 1.2.dp.toPx()
          val half = stroke / 2f
          val borderStroke = Stroke(stroke)
          onDrawBehind {
            drawRoundRect(color = bgColor, cornerRadius = cr)
            drawRoundRect(
              color = borderColor,
              topLeft = Offset(half, half),
              size = Size(size.width - stroke, size.height - stroke),
              cornerRadius = cr,
              style = borderStroke
            )
          }
        }
        .clickable(onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 9.dp)
  ) {
    Text(
      text = label,
      color = if (selected) colors.accent else colors.textPrimary,
      style = MaterialTheme.typography.bodyMedium,
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
    )
  }
}

@Composable
fun SettingsToggleRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  enabled: Boolean = true
) {
  val colors = LocalUdmColors.current
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clickable(enabled = enabled) { onCheckedChange(!checked) }
        .padding(horizontal = 16.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        title,
        style = MaterialTheme.typography.bodyLarge,
        color = colors.textPrimary,
        fontWeight = FontWeight.Medium
      )
      if (subtitle.isNotBlank()) {
        Spacer(Modifier.height(2.dp))
        Text(
          subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis
        )
      }
    }
    Spacer(Modifier.width(12.dp))
    UdmToggleSwitch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
  }
}

@Composable
fun SettingsNavRow(
  icon: ImageVector? = null,
  title: String,
  subtitle: String? = null,
  trailingValue: String? = null,
  onClick: () -> Unit
) {
  val colors = LocalUdmColors.current
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clickable(onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 13.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    if (icon != null) {
      Box(
        modifier =
          Modifier.size(36.dp)
            .drawWithCache {
              val cr = CornerRadius(10.dp.toPx(), 10.dp.toPx())
              val raisedColor = colors.raised
              onDrawBehind { drawRoundRect(color = raisedColor, cornerRadius = cr) }
            },
        contentAlignment = Alignment.Center
      ) {
        Icon(icon, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
      }
      Spacer(Modifier.width(14.dp))
    }
    Column(modifier = Modifier.weight(1f)) {
      Text(
        title,
        style = MaterialTheme.typography.bodyLarge,
        color = colors.textPrimary,
        fontWeight = FontWeight.Medium
      )
      if (!subtitle.isNullOrBlank()) {
        Spacer(Modifier.height(2.dp))
        Text(
          subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis
        )
      }
    }
    if (!trailingValue.isNullOrBlank()) {
      Spacer(Modifier.width(8.dp))
      Text(
        trailingValue,
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary
      )
    }
    Spacer(Modifier.width(6.dp))
    Icon(
      Icons.AutoMirrored.Filled.KeyboardArrowRight,
      contentDescription = null,
      tint = colors.textSecondary,
      modifier = Modifier.size(18.dp)
    )
  }
}

@Composable
fun CardDivider(startPaddingDp: Int = 16) {
  val colors = LocalUdmColors.current
  HorizontalDivider(
    color = colors.border.copy(alpha = 0.65f),
    modifier = Modifier.padding(horizontal = startPaddingDp.dp)
  )
}

@Composable
fun SegmentedBar(
  options: List<String>,
  selectedIndex: Int,
  onSelect: (Int) -> Unit,
  modifier: Modifier = Modifier
) {
  val colors = LocalUdmColors.current
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .drawWithCache {
          val r = 14.dp.toPx()
          val cr = CornerRadius(r, r)
          val stroke = 1.dp.toPx()
          val half = stroke / 2f
          val borderStroke = Stroke(stroke)
          val cardColor = colors.card
          val borderColor = colors.border
          onDrawBehind {
            drawRoundRect(color = cardColor, cornerRadius = cr)
            drawRoundRect(
              color = borderColor,
              topLeft = Offset(half, half),
              size = Size(size.width - stroke, size.height - stroke),
              cornerRadius = cr,
              style = borderStroke
            )
          }
        }
        .padding(4.dp)
  ) {
    options.forEachIndexed { idx, label ->
      val selected = idx == selectedIndex
      val accentColor = colors.accent
      Box(
        modifier =
          Modifier.weight(1f)
            .drawWithCache {
              val cr = CornerRadius(10.dp.toPx(), 10.dp.toPx())
              onDrawBehind {
                if (selected) {
                  drawRoundRect(color = accentColor, cornerRadius = cr)
                }
              }
            }
            .clickable { onSelect(idx) }
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
      ) {
        Text(
          label,
          color = if (selected) colors.onAccent else colors.textSecondary,
          fontWeight = FontWeight.SemiBold,
          fontSize = 14.sp
        )
      }
    }
  }
}
