package com.example.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.StatsDailyEntity
import com.example.data.TransferKind
import com.example.data.TransferLayoutStyle
import com.example.engine.FormatUtils
import com.example.ui.icons.StatsGaugePixelIcon
import com.example.ui.icons.StatsHourglassPixelIcon
import com.example.ui.icons.StatsPhonePixelIcon
import com.example.ui.icons.UdmAppIconPreview
import com.example.ui.icons.buildSpeedTrainBodyPath
import com.example.ui.icons.buildSpeedTrainSlitPath
import com.example.ui.icons.drawSpeedTrainCached
import com.example.ui.theme.AccentPreset
import com.example.ui.theme.FontStylePreset
import com.example.ui.theme.LocalUdmColors
import com.example.ui.theme.SilkscreenFontFamily
import com.example.ui.theme.SpaceMonoFontFamily
import com.example.ui.theme.ThemeMode
import com.example.viewmodel.MainTab
import com.example.viewmodel.UdmViewModel
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

@Composable
fun StatsSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val daily by viewModel.statsDaily.collectAsStateWithLifecycle()
  val downloads by viewModel.downloads.collectAsStateWithLifecycle()
  var periodIdx by remember { mutableIntStateOf(0) } // 0=Week, 1=Month, 2=Year
  var offset by remember { mutableIntStateOf(0) } // 0 = current
  var showInfoDialog by remember { mutableStateOf(false) }

  val buckets =
    remember(daily, periodIdx, offset) {
      buildStatsBuckets(daily, periodIdx, offset)
    }

  val totalBytes = remember(buckets) { buckets.sumOf { it.downloadedBytes } }
  val totalMobile = remember(buckets) { buckets.sumOf { it.mobileBytes } }
  val totalShared = remember(buckets) { buckets.sumOf { it.uploadedBytes } }
  val totalSeconds = remember(buckets) { buckets.sumOf { it.activeSeconds } }
  val avgSpeed = if (totalSeconds > 0L) totalBytes / totalSeconds else 0L
  val finishedCount =
    remember(buckets, downloads) {
      val bSum = buckets.sumOf { it.finishedCount }
      if (offset == 0 && bSum == 0) downloads.count { it.status.isCompleted } else bSum
    }
  val failedCount =
    remember(buckets, downloads) {
      val bSum = buckets.sumOf { it.failedCount }
      if (offset == 0 && bSum == 0) downloads.count { it.status.name == "ERROR" } else bSum
    }

  val kindBreakdown =
    remember(downloads) {
      val completed = downloads.filter { it.status.isCompleted }
      if (completed.isEmpty()) null
      else {
        val top = completed.groupBy { it.kind }.maxByOrNull { it.value.size }
        val pct = ((top!!.value.size * 100f) / completed.size).toInt()
        val label =
          when (top.key) {
            TransferKind.VIDEO, TransferKind.HLS, TransferKind.DASH -> "Videos"
            TransferKind.AUDIO -> "Audio"
            TransferKind.TORRENT -> "Torrents"
            TransferKind.DIRECT -> "Files"
          }
        label to pct
      }
    }

  if (showInfoDialog) {
    AlertDialog(
      onDismissRequest = { showInfoDialog = false },
      containerColor = colors.card,
      title = { Text("About Stats", color = colors.textPrimary) },
      text = {
        Text(
          "Stats are recorded locally on this phone from your completed and active transfers, including metered mobile usage and average speed. You can clear stored statistics anytime.",
          color = colors.textSecondary
        )
      },
      dismissButton = {
        TextButton(onClick = { viewModel.clearStatsHistory(); showInfoDialog = false }) {
          Text("Reset stats", color = colors.error)
        }
      },
      confirmButton = {
        TextButton(onClick = { showInfoDialog = false }) {
          Text("Close", color = colors.accent)
        }
      }
    )
  }

  val periodLabel =
    when {
      offset == 0 && periodIdx == 0 -> "This week"
      offset == 0 && periodIdx == 1 -> "This month"
      offset == 0 && periodIdx == 2 -> "This year"
      periodIdx == 0 -> "${-offset}w ago"
      periodIdx == 1 -> "${-offset}m ago"
      else -> "${Calendar.getInstance().get(Calendar.YEAR) + offset}"
    }

  val sinceLabel = buckets.firstOrNull()?.rangeStartLabel ?: ""

  SettingsScrollSubScaffold(title = "Stats", onBack = onBack) {
    SegmentedBar(
      options = listOf("Week", "Month", "Year"),
      selectedIndex = periodIdx,
      onSelect = { periodIdx = it; offset = 0 }
    )

    Row(
      modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween
    ) {
      IconButton(onClick = { offset -= 1 }) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous", tint = colors.textSecondary)
      }
      Text(
        periodLabel,
        style = MaterialTheme.typography.titleMedium,
        color = colors.textPrimary,
        fontWeight = FontWeight.SemiBold
      )
      IconButton(onClick = { if (offset < 0) offset += 1 }, enabled = offset < 0) {
        Icon(
          Icons.AutoMirrored.Filled.KeyboardArrowRight,
          contentDescription = "Next",
          tint = if (offset < 0) colors.textPrimary else colors.textSecondary.copy(alpha = 0.35f)
        )
      }
    }

    // Hero Graph Card
    SettingsCard {
      Column(modifier = Modifier.padding(16.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
          Column {
            Text(
              FormatUtils.formatBytes(totalBytes),
              style = MaterialTheme.typography.headlineMedium,
              color = colors.textPrimary,
              fontWeight = FontWeight.Bold
            )
            if (sinceLabel.isNotBlank()) {
              Text("Since $sinceLabel", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
            Spacer(Modifier.height(4.dp))
            Text(
              "downloaded ${periodLabel.lowercase()} so far",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary
            )
          }
          IconButton(onClick = { showInfoDialog = true }, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Outlined.Info, contentDescription = "Stats info", tint = colors.textSecondary, modifier = Modifier.size(18.dp))
          }
        }

        Spacer(Modifier.height(16.dp))
        StatsRailChart(
          buckets = buckets,
          accent = colors.accent,
          cyan = colors.downloadActivity,
          railTrack = colors.border,
          textSecondary = colors.textSecondary,
          textPrimary = colors.textPrimary
        )
        Spacer(Modifier.height(12.dp))
        if (totalBytes == 0L) {
          Text(
            "Nothing downloaded in $periodLabel",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
          )
          Text(
            "When a download finishes, its building goes up",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
          )
        }
      }
    }

    SettingsSectionHeader("Downloads")

    SettingsCard {
      Row(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        Column {
          Text("Finished", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
          Spacer(Modifier.height(4.dp))
          Text(
            finishedCount.toString(),
            style = MaterialTheme.typography.headlineSmall,
            color = colors.textPrimary,
            fontWeight = FontWeight.Bold
          )
          if (failedCount > 0) {
            Spacer(Modifier.height(6.dp))
            Box(
              modifier =
                Modifier.drawWithCache {
                  val r = 12.dp.toPx()
                  val cr = CornerRadius(r, r)
                  val stroke = 1.dp.toPx()
                  val strokeStyle = Stroke(stroke)
                  val topLeft = Offset(stroke / 2f, stroke / 2f)
                  val borderSize = Size(size.width - stroke, size.height - stroke)
                  val bgColor = colors.error.copy(alpha = 0.14f)
                  val borderColor = colors.error
                  onDrawBehind {
                    drawRoundRect(color = bgColor, cornerRadius = cr)
                    drawRoundRect(
                      color = borderColor,
                      topLeft = topLeft,
                      size = borderSize,
                      cornerRadius = cr,
                      style = strokeStyle
                    )
                  }
                }
            ) {
              Text(
                "$failedCount failed",
                color = colors.error,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
              )
            }
          }
        }
        Canvas(modifier = Modifier.size(width = 44.dp, height = 14.dp)) {
          drawRect(colors.textSecondary.copy(alpha = 0.55f), Offset(0f, 0f), Size(size.width, 3f))
          drawRect(colors.textSecondary.copy(alpha = 0.55f), Offset(size.width * 0.18f, 3f), Size(4f, 6f))
          drawRect(colors.textSecondary.copy(alpha = 0.55f), Offset(size.width * 0.72f, 3f), Size(4f, 6f))
        }
      }
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      SettingsCard(modifier = Modifier.weight(1f)) {
        Column(modifier = Modifier.padding(14.dp)) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Time spent", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            Text(">", color = colors.textSecondary, fontSize = 13.sp)
          }
          Spacer(Modifier.height(10.dp))
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("${totalSeconds} s", style = MaterialTheme.typography.titleLarge, color = colors.textPrimary, fontWeight = FontWeight.Bold)
            StatsHourglassPixelIcon(accentColor = colors.downloadActivity, borderColor = colors.border)
          }
          Spacer(Modifier.height(4.dp))
          Text(periodLabel.lowercase(), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
      }
      SettingsCard(modifier = Modifier.weight(1f)) {
        Column(modifier = Modifier.padding(14.dp)) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Average speed", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            Text(">", color = colors.textSecondary, fontSize = 13.sp)
          }
          Spacer(Modifier.height(10.dp))
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
              if (avgSpeed <= 0L) "0 KB/s" else FormatUtils.formatSpeed(avgSpeed),
              style = MaterialTheme.typography.titleLarge,
              color = colors.textPrimary,
              fontWeight = FontWeight.Bold
            )
            StatsGaugePixelIcon(strokeColor = colors.textSecondary.copy(alpha = 0.65f))
          }
          Spacer(Modifier.height(4.dp))
          Text("while downloading", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
      }
    }

    SettingsCaption("Habits and records show up after a week of downloads.")

    SettingsSectionHeader("Data")

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      SettingsCard(modifier = Modifier.weight(1f)) {
        Column(modifier = Modifier.padding(14.dp)) {
          Text("Mobile data", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
          Spacer(Modifier.height(14.dp))
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(FormatUtils.formatBytes(totalMobile), style = MaterialTheme.typography.titleLarge, color = colors.textPrimary, fontWeight = FontWeight.Bold)
            StatsPhonePixelIcon(frameColor = colors.border, accentColor = colors.downloadActivity)
          }
        }
      }
      SettingsCard(modifier = Modifier.weight(1f)) {
        Column(modifier = Modifier.padding(14.dp)) {
          Text("You shared", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
          Spacer(Modifier.height(14.dp))
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(FormatUtils.formatBytes(totalShared), style = MaterialTheme.typography.titleLarge, color = colors.textPrimary, fontWeight = FontWeight.Bold)
            Canvas(modifier = Modifier.size(28.dp)) {
              drawRect(colors.downloadActivity, Offset(size.width * 0.2f, 2f), Size(size.width * 0.4f, 4f))
              drawRect(colors.downloadActivity, Offset(size.width * 0.3f, 6f), Size(size.width * 0.2f, 4f))
              drawRect(colors.border, Offset(size.width * 0.1f, size.height * 0.8f), Size(size.width * 0.8f, 3f))
            }
          }
        }
      }
    }

    SettingsSectionHeader("What you download")

    SettingsCard {
      Column(modifier = Modifier.padding(16.dp)) {
        Text("Most downloaded", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        Spacer(Modifier.height(6.dp))
        if (kindBreakdown == null) {
          Text("—", style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)
          Spacer(Modifier.height(4.dp))
          Text("Shows once something has finished", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        } else {
          Text("${kindBreakdown.first} (${kindBreakdown.second}%)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(12.dp))
        val filledBlocks = ((kindBreakdown?.second ?: 0) * 18) / 100
        Canvas(modifier = Modifier.fillMaxWidth().height(10.dp)) {
          val gap = 3.dp.toPx()
          val count = 18
          val blockW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(1f)
          val radius = 2.dp.toPx()
          val cr = CornerRadius(radius, radius)
          for (i in 0 until count) {
            drawRoundRect(
              color = if (i < filledBlocks) colors.accent else colors.raised,
              topLeft = Offset(i * (blockW + gap), 0f),
              size = Size(blockW, size.height),
              cornerRadius = cr
            )
          }
        }
      }
    }

    SettingsCaption("Stats stay on this phone.")
  }
}

private data class StatsBucket(
  val label: String,
  val rangeStartLabel: String,
  val downloadedBytes: Long,
  val uploadedBytes: Long,
  val mobileBytes: Long,
  val activeSeconds: Long,
  val finishedCount: Int,
  val failedCount: Int,
  val isToday: Boolean = false
)

private fun buildStatsBuckets(
  daily: List<StatsDailyEntity>,
  periodIdx: Int,
  offset: Int
): List<StatsBucket> {
  val byKey = daily.associateBy { it.dayKey }
  val cal = Calendar.getInstance()
  val keyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
  val todayKey = keyFmt.format(cal.time)
  val shortDateFmt = SimpleDateFormat("MMM d", Locale.US)

  return when (periodIdx) {
    0 -> { // Week (Mon..Sun)
      cal.add(Calendar.WEEK_OF_YEAR, offset)
      cal.firstDayOfWeek = Calendar.MONDAY
      cal.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
      val since = shortDateFmt.format(cal.time)
      val names = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
      names.mapIndexed { idx, name ->
        val k = keyFmt.format(cal.time)
        val e = byKey[k]
        cal.add(Calendar.DAY_OF_YEAR, 1)
        StatsBucket(
          label = name,
          rangeStartLabel = since,
          downloadedBytes = e?.downloadedBytes ?: 0L,
          uploadedBytes = e?.uploadedBytes ?: 0L,
          mobileBytes = e?.mobileBytes ?: 0L,
          activeSeconds = e?.activeSeconds ?: 0L,
          finishedCount = e?.finishedCount ?: 0,
          failedCount = e?.failedCount ?: 0,
          isToday = k == todayKey
        )
      }
    }
    1 -> { // 4 weeks of selected month
      cal.add(Calendar.MONTH, offset)
      cal.set(Calendar.DAY_OF_MONTH, 1)
      val since = shortDateFmt.format(cal.time)
      val monthPrefix = SimpleDateFormat("yyyy-MM", Locale.US).format(cal.time)
      val monthDays = daily.filter { it.dayKey.startsWith(monthPrefix) }
      (0..3).map { wk ->
        val slice = monthDays.filter {
          val dayNum = it.dayKey.takeLast(2).toIntOrNull() ?: 1
          (dayNum - 1) / 8 == wk
        }
        StatsBucket(
          label = "W${wk + 1}",
          rangeStartLabel = since,
          downloadedBytes = slice.sumOf { it.downloadedBytes },
          uploadedBytes = slice.sumOf { it.uploadedBytes },
          mobileBytes = slice.sumOf { it.mobileBytes },
          activeSeconds = slice.sumOf { it.activeSeconds },
          finishedCount = slice.sumOf { it.finishedCount },
          failedCount = slice.sumOf { it.failedCount },
          isToday = offset == 0 && wk == ((Calendar.getInstance().get(Calendar.DAY_OF_MONTH) - 1) / 8).coerceIn(0, 3)
        )
      }
    }
    else -> { // 12 months
      cal.add(Calendar.YEAR, offset)
      val yr = cal.get(Calendar.YEAR)
      val mNames = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
      mNames.mapIndexed { mIdx, mName ->
        val prefix = String.format(Locale.US, "%04d-%02d", yr, mIdx + 1)
        val slice = daily.filter { it.dayKey.startsWith(prefix) }
        StatsBucket(
          label = mName,
          rangeStartLabel = "Jan 1",
          downloadedBytes = slice.sumOf { it.downloadedBytes },
          uploadedBytes = slice.sumOf { it.uploadedBytes },
          mobileBytes = slice.sumOf { it.mobileBytes },
          activeSeconds = slice.sumOf { it.activeSeconds },
          finishedCount = slice.sumOf { it.finishedCount },
          failedCount = slice.sumOf { it.failedCount },
          isToday = offset == 0 && mIdx == Calendar.getInstance().get(Calendar.MONTH)
        )
      }
    }
  }
}

@Composable
private fun StatsRailChart(
  buckets: List<StatsBucket>,
  accent: Color,
  cyan: Color,
  railTrack: Color,
  textSecondary: Color,
  textPrimary: Color
) {
  val maxBytes = (buckets.maxOfOrNull { it.downloadedBytes } ?: 0L).coerceAtLeast(1L)
  val todayIdx = buckets.indexOfFirst { it.isToday }.let { if (it >= 0) it else 0 }

  Column {
    Row(
      modifier = Modifier.fillMaxWidth().height(92.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.Bottom
    ) {
      buckets.forEachIndexed { idx, bucket ->
        val ratio = (bucket.downloadedBytes.toFloat() / maxBytes.toFloat()).coerceIn(0f, 1f)
        Column(
          modifier = Modifier.weight(1f),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Bottom
        ) {
          if (bucket.downloadedBytes > 0L || idx <= todayIdx) {
            Text(
              if (bucket.downloadedBytes == 0L) "0" else FormatUtils.formatBytes(bucket.downloadedBytes).substringBefore(" "),
              fontSize = 10.sp,
              color = textSecondary
            )
          }
          Spacer(Modifier.height(4.dp))
          Box(
            modifier =
              Modifier.width(if (buckets.size > 7) 10.dp else 22.dp)
                .height((4 + (ratio * 58f)).dp)
                .drawWithCache {
                  val r = 2.dp.toPx()
                  val cr = CornerRadius(r, r)
                  val barColor = if (bucket.downloadedBytes > 0L) accent else railTrack
                  onDrawBehind {
                    drawRoundRect(color = barColor, cornerRadius = cr)
                  }
                }
          )
        }
      }
    }
    Spacer(Modifier.height(6.dp))
    // Rail with pixel speed train at active day
    Box(
      modifier =
        Modifier.fillMaxWidth()
          .height(20.dp)
          .drawWithCache {
            val trainW = 30.dp.toPx()
            val trainH = 16.dp.toPx()
            val bodyPath = buildSpeedTrainBodyPath(trainW, trainH)
            val slitPath = buildSpeedTrainSlitPath(trainW, trainH)
            val railStroke = 2.dp.toPx()
            onDrawBehind {
              drawRect(railTrack, Offset(0f, size.height * 0.55f), Size(size.width, railStroke))
              val step = size.width / buckets.size.coerceAtLeast(1)
              val leftX = (todayIdx * step + (step - trainW) / 2f).coerceIn(0f, (size.width - trainW).coerceAtLeast(0f))
              translate(left = leftX, top = 0f) {
                drawSpeedTrainCached(
                  w = trainW,
                  h = trainH,
                  bodyPath = bodyPath,
                  slitPath = slitPath,
                  bodyColor = accent,
                  speedLineColor = cyan,
                  cockpitColor = Color(0xFF05070A),
                  railColor = cyan
                )
              }
            }
          }
    )
    Spacer(Modifier.height(4.dp))
    Row(modifier = Modifier.fillMaxWidth()) {
      buckets.forEach { bucket ->
        Text(
          bucket.label,
          fontSize = if (buckets.size > 7) 9.sp else 11.sp,
          color = if (bucket.isToday) textPrimary else textSecondary,
          fontWeight = if (bucket.isToday) FontWeight.SemiBold else FontWeight.Normal,
          textAlign = TextAlign.Center,
          modifier = Modifier.weight(1f)
        )
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppearanceSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  var showLayoutDialog by remember { mutableStateOf(false) }

  val tabOrder =
    remember(settings.enabledBottomTabsOrder, settings.assistantEnabled) {
      val saved = settings.enabledBottomTabsOrder.split(',').mapNotNull { name ->
        MainTab.entries.firstOrNull { it.name == name.trim() }
      }
      val allEditable =
        buildList {
          addAll(saved)
          MainTab.entries.forEach { tab ->
            if (tab !in this && (tab != MainTab.ASSISTANT || settings.assistantEnabled)) {
              add(tab)
            }
          }
        }
      allEditable
    }

  val enabledTabSet =
    remember(settings.enabledBottomTabsOrder) {
      settings.enabledBottomTabsOrder.split(',').map { it.trim() }.toSet()
    }

  if (showLayoutDialog) {
    AlertDialog(
      onDismissRequest = { showLayoutDialog = false },
      containerColor = colors.card,
      title = { Text("Download page layout", color = colors.textPrimary) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          TransferLayoutStyle.entries.forEach { style ->
            val selected = settings.transferLayoutStyle == style
            SettingsCard(
              highlighted = selected,
              modifier = Modifier.clickable {
                viewModel.updateSettings { it.copy(transferLayoutStyle = style) }
                showLayoutDialog = false
              }
            ) {
              Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(style.label, color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                  Text(style.description, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
                UdmPixelCheckbox(selected = selected)
              }
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { showLayoutDialog = false }) { Text("Done", color = colors.accent) }
      }
    )
  }

  val iconPresets =
    remember {
      listOf(
        "Teal", "All Dark", "Lime", "Cyan",
        "Mono", "Mono Black", "Mono White", "Mono Gray",
        "U Keycap Teal", "U Keycap Lime", "U Keycap Light", "U Keycap Mono",
        "U Keycap Cyan", "U Lime", "U Teal", "U Mono",
        "Nose", "Dash", "CRT", "Amber"
      )
    }

  SettingsScrollSubScaffold(title = "Appearance", onBack = onBack) {
    SettingsSectionHeader("Mode")

    val modes = ThemeMode.entries
    SegmentedBar(
      options = modes.map { it.label },
      selectedIndex = modes.indexOf(settings.themeMode).coerceAtLeast(0),
      onSelect = { idx -> viewModel.updateSettings { it.copy(themeMode = modes[idx]) } }
    )

    SettingsCaption("System follows your phone's dark or light setting.")

    SettingsSectionHeader("Accent")

    SettingsCard {
      val rows = remember { AccentPreset.entries.chunked(4) }
      Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        rows.forEach { rowPresets ->
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            rowPresets.forEach { preset ->
              val selected = settings.accentPreset == preset
              Column(
                modifier = Modifier.weight(1f).clickable { viewModel.updateSettings { it.copy(accentPreset = preset) } },
                horizontalAlignment = Alignment.CenterHorizontally
              ) {
                Box(
                  modifier =
                    Modifier.size(44.dp)
                      .drawWithCache {
                        val r = 10.dp.toPx()
                        val cr = CornerRadius(r, r)
                        val stroke = 2.5.dp.toPx()
                        val strokeStyle = Stroke(stroke)
                        val half = stroke / 2f
                        val topLeft = Offset(half, half)
                        val borderSize = Size(size.width - stroke, size.height - stroke)
                        val fillColor = preset.color
                        onDrawBehind {
                          drawRoundRect(color = fillColor, cornerRadius = cr)
                          if (selected) {
                            drawRoundRect(
                              color = Color.White,
                              topLeft = topLeft,
                              size = borderSize,
                              cornerRadius = cr,
                              style = strokeStyle
                            )
                          }
                        }
                      },
                  contentAlignment = Alignment.Center
                ) {
                  if (selected) {
                    Icon(Icons.Default.Check, contentDescription = "Selected", tint = preset.onColor, modifier = Modifier.size(20.dp))
                  }
                }
                Spacer(Modifier.height(6.dp))
                Text(preset.label, style = MaterialTheme.typography.bodySmall, color = colors.textPrimary)
              }
            }
          }
        }
      }
    }

    SettingsSectionHeader("Font")

    FontStylePreset.entries.forEach { preset ->
      val selected = settings.fontStylePreset == preset
      val icon =
        when (preset) {
          FontStylePreset.DEFAULT -> Icons.Outlined.ViewAgenda
          FontStylePreset.COMPACT -> Icons.Outlined.GridView
          FontStylePreset.SYSTEM -> Icons.Outlined.Description
        }
      val previewFamily =
        when (preset) {
          FontStylePreset.DEFAULT -> MaterialTheme.typography.bodyLarge.fontFamily
          FontStylePreset.COMPACT -> SilkscreenFontFamily
          FontStylePreset.SYSTEM -> SpaceMonoFontFamily
        }
      SettingsCard(
        highlighted = selected,
        modifier = Modifier.clickable { viewModel.updateSettings { it.copy(fontStylePreset = preset) } }
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(14.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Box(
            modifier =
              Modifier.size(38.dp)
                .drawWithCache {
                  val r = 10.dp.toPx()
                  val cr = CornerRadius(r, r)
                  val bgColor = colors.raised
                  onDrawBehind {
                    drawRoundRect(color = bgColor, cornerRadius = cr)
                  }
                },
            contentAlignment = Alignment.Center
          ) {
            Icon(icon, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
          }
          Spacer(Modifier.width(12.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(preset.label, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(preset.description, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            Spacer(Modifier.height(6.dp))
            Text(
              "Big Buck Bunny 1080p · 691 MB",
              fontFamily = previewFamily,
              fontSize = if (preset == FontStylePreset.COMPACT) 11.sp else 13.sp,
              color = colors.textPrimary,
              fontWeight = FontWeight.Medium
            )
          }
          Spacer(Modifier.width(10.dp))
          UdmPixelCheckbox(selected = selected)
        }
      }
    }

    SettingsCaption("Applies as soon as you pick it.")

    SettingsSectionHeader("Transfers")

    SettingsCard {
      Row(
        modifier = Modifier.fillMaxWidth().clickable { showLayoutDialog = true }.padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Download page", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.Medium)
          Text(settings.transferLayoutStyle.description, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        Box(
          modifier =
            Modifier.size(width = 42.dp, height = 26.dp)
              .drawWithCache {
                val r = 8.dp.toPx()
                val cr = CornerRadius(r, r)
                val stroke = 1.dp.toPx()
                val strokeStyle = Stroke(stroke)
                val topLeft = Offset(stroke / 2f, stroke / 2f)
                val borderSize = Size(size.width - stroke, size.height - stroke)
                val bgColor = colors.background
                val borderColor = colors.border
                onDrawBehind {
                  drawRoundRect(color = bgColor, cornerRadius = cr)
                  drawRoundRect(
                    color = borderColor,
                    topLeft = topLeft,
                    size = borderSize,
                    cornerRadius = cr,
                    style = strokeStyle
                  )
                }
              }
              .padding(5.dp)
        ) {
          Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(colors.textPrimary, Offset(0f, 1f), Size(size.width * 0.6f, 3f))
            drawRect(colors.textSecondary, Offset(0f, 8f), Size(size.width * 0.35f, 2f))
            drawRect(colors.downloadActivity, Offset(0f, size.height - 3f), Size(size.width * 0.72f, 3f))
          }
        }
        Spacer(Modifier.width(8.dp))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
      }
      CardDivider()
      Column(modifier = Modifier.padding(16.dp)) {
        Text("Transfer name lines", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf(1 to "1", 2 to "2", 3 to "3", Int.MAX_VALUE to "Full name").forEach { (linesVal, label) ->
            UdmOptionPill(
              label = label,
              selected = settings.transferNameLines == linesVal,
              onClick = { viewModel.updateSettings { it.copy(transferNameLines = linesVal) } }
            )
          }
        }
        Spacer(Modifier.height(8.dp))
        Text(
          "How many lines a long name can use on each card in Transfers. Full name shows all of it.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary
        )
      }
      CardDivider()
      SettingsToggleRow(
        title = "Speed totals",
        subtitle = "Shows total download and upload speed above your transfers, with Pause all.",
        checked = settings.showSpeedTotals,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(showSpeedTotals = v) } }
      )
      CardDivider()
      SettingsToggleRow(
        title = "Show file type icons in Transfers",
        subtitle = "Show an icon for the kind of file on each download.",
        checked = settings.showFileTypeIcons,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(showFileTypeIcons = v) } }
      )
    }

    SettingsSectionHeader("Tabs")

    SettingsCard {
      val visibleOrder = tabOrder.filter { it != MainTab.ASSISTANT || settings.assistantEnabled }
      visibleOrder.forEachIndexed { idx, tab ->
        val alwaysShown = tab == MainTab.TRANSFERS || tab == MainTab.SETTINGS
        val isShown = alwaysShown || tab.name in enabledTabSet
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Icon(Icons.Default.DragIndicator, contentDescription = null, tint = colors.textSecondary.copy(alpha = 0.6f), modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(8.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(tab.label, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.Medium)
            if (alwaysShown) {
              Text("Always shown", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
          }
          if (idx > 0) {
            IconButton(
              onClick = {
                val reordered = visibleOrder.toMutableList()
                val item = reordered.removeAt(idx)
                reordered.add(idx - 1, item)
                val nextCsv = reordered.filter { it == MainTab.TRANSFERS || it == MainTab.SETTINGS || it.name in enabledTabSet }.joinToString(",") { it.name }
                viewModel.updateSettings { it.copy(enabledBottomTabsOrder = nextCsv) }
              },
              modifier = Modifier.size(34.dp)
            ) {
              Icon(Icons.Default.ArrowUpward, contentDescription = "Move up", tint = colors.textSecondary, modifier = Modifier.size(16.dp))
            }
          }
          if (idx < visibleOrder.lastIndex) {
            IconButton(
              onClick = {
                val reordered = visibleOrder.toMutableList()
                val item = reordered.removeAt(idx)
                reordered.add(idx + 1, item)
                val nextCsv = reordered.filter { it == MainTab.TRANSFERS || it == MainTab.SETTINGS || it.name in enabledTabSet }.joinToString(",") { it.name }
                viewModel.updateSettings { it.copy(enabledBottomTabsOrder = nextCsv) }
              },
              modifier = Modifier.size(34.dp)
            ) {
              Icon(Icons.Default.ArrowDownward, contentDescription = "Move down", tint = colors.textSecondary, modifier = Modifier.size(16.dp))
            }
          }
          Spacer(Modifier.width(6.dp))
          UdmToggleSwitch(
            checked = isShown,
            enabled = !alwaysShown,
            onCheckedChange = { enable ->
              val activeSet = enabledTabSet.toMutableSet()
              if (enable) activeSet.add(tab.name) else activeSet.remove(tab.name)
              activeSet.add(MainTab.TRANSFERS.name)
              activeSet.add(MainTab.SETTINGS.name)
              val nextCsv = visibleOrder.filter { it.name in activeSet }.joinToString(",") { it.name }
              viewModel.updateSettings { it.copy(enabledBottomTabsOrder = nextCsv) }
            }
          )
        }
        if (idx < visibleOrder.lastIndex) CardDivider(startPaddingDp = 38)
      }
    }

    SettingsCaption(
      "Reorder tabs with arrows and toggle visibility. Applies as soon as you change it. Turn the Assistant on in Settings to add its tab here."
    )

    SettingsSectionHeader("App icon")

    val iconRows = remember(iconPresets) { iconPresets.chunked(4) }
    SettingsCard {
      Column(modifier = Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        iconRows.forEach { rowIcons ->
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            rowIcons.forEach { preset ->
              val selected = settings.appIconPreset == preset
              Column(
                modifier =
                  Modifier.weight(1f)
                    .clickable { viewModel.updateSettings { it.copy(appIconPreset = preset) } }
                    .padding(horizontal = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally
              ) {
                Box(
                  modifier =
                    Modifier.size(58.dp)
                      .drawWithCache {
                        val stroke = 2.dp.toPx()
                        val strokeStyle = Stroke(stroke)
                        val half = stroke / 2f
                        val topLeft = Offset(half, half)
                        val borderSize = Size(size.width - stroke, size.height - stroke)
                        val r = 29.dp.toPx()
                        val cr = CornerRadius(r, r)
                        val borderColor = colors.accent
                        onDrawBehind {
                          if (selected) {
                            drawRoundRect(
                              color = borderColor,
                              topLeft = topLeft,
                              size = borderSize,
                              cornerRadius = cr,
                              style = strokeStyle
                            )
                          }
                        }
                      }
                      .padding(3.dp),
                  contentAlignment = Alignment.Center
                ) {
                  UdmAppIconPreview(presetName = preset, size = 50.dp)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                  preset,
                  fontSize = 11.sp,
                  color = if (selected) colors.textPrimary else colors.textSecondary,
                  textAlign = TextAlign.Center,
                  lineHeight = 13.sp,
                  maxLines = 2
                )
              }
            }
          }
        }
      }
    }

    SettingsCaption("Changes when you leave UDM. Your home screen may take a moment to update.")
  }
}
