package com.example.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.EventNote
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.RssFeed
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.TipsAndUpdates
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.icons.UdmPixelIcons
import com.example.ui.theme.LocalUdmColors
import com.example.viewmodel.UdmViewModel

fun buildBatteryUsageSettingsIntent(context: Context): Intent {
  val appInfoIntent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
      data = Uri.fromParts("package", context.packageName, null)
    }
  return if (appInfoIntent.resolveActivity(context.packageManager) != null) {
    appInfoIntent
  } else {
    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
  }
}

private data class SettingsRowDef(
  val dest: SettingsDest,
  val group: String,
  val icon: ImageVector,
  val label: String,
  val value: String,
  val keywords: String = ""
)

@Composable
fun SettingsScreen(
  viewModel: UdmViewModel,
  isTabActive: Boolean = true,
  modifier: Modifier = Modifier
) {
  var subStack by remember { mutableStateOf<List<SettingsDest>>(emptyList()) }
  var searchQuery by remember { mutableStateOf("") }
  val scrollState = rememberScrollState()

  if (subStack.isNotEmpty()) {
    CompositionLocalProvider(LocalSettingsBackEnabled provides isTabActive) {
      SettingsSubScreenHost(
        dest = subStack.last(),
        viewModel = viewModel,
        onNavigate = { next -> subStack = subStack + next },
        onBack = { subStack = subStack.dropLast(1) }
      )
    }
    return
  }

  val colors = LocalUdmColors.current
  val context = LocalContext.current
  val keyboard = LocalSoftwareKeyboardController.current
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val isBatteryOptimized by viewModel.isBatteryOptimized.collectAsStateWithLifecycle()
  val searchSources by viewModel.searchSources.collectAsStateWithLifecycle()
  val feeds by viewModel.feeds.collectAsStateWithLifecycle()
  val watches by viewModel.watches.collectAsStateWithLifecycle()

  LaunchedEffect(isTabActive) {
    if (isTabActive) {
      kotlinx.coroutines.yield()
      viewModel.refreshSystemWarnings()
    }
  }

  LifecycleResumeEffect(Unit) {
    viewModel.refreshSystemWarnings()
    onPauseOrDispose {}
  }

  val batterySettingsLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
      viewModel.refreshSystemWarnings()
    }

  val enabledSources = searchSources.count { it.enabled }.coerceAtLeast(1)
  val speedSummary =
    "${if (settings.speedLimitKbps <= 0) "Unlimited" else "${settings.speedLimitKbps} KB/s"} · ${settings.maxConcurrentDownloads} at a ti..."
  val debridActive =
    settings.realDebridTokenEnc.isNotBlank() || settings.torBoxTokenEnc.isNotBlank() || settings.allDebridTokenEnc.isNotBlank()

  val allRows =
    remember(
      settings.autoCheckUpdates,
      settings.themeMode,
      settings.accentPreset,
      settings.assistantEnabled,
      settings.adBlockEnabled,
      settings.popupPolicy,
      settings.notificationsEnabled,
      settings.partsCount,
      settings.videoStreamChunks,
      settings.videoSaveAs,
      settings.videoDefaultQuality,
      settings.speedLimitKbps,
      settings.maxConcurrentDownloads,
      settings.storageDisplayPath,
      settings.schedulingEnabled,
      settings.wifiOnly,
      settings.pauseBelowBatteryPercent,
      enabledSources,
      feeds.size,
      watches.size,
      debridActive
    ) {
      listOf(
        // App
        SettingsRowDef(SettingsDest.ABOUT, "App", Icons.Outlined.Info, "About", "1.5", "version license credits"),
        SettingsRowDef(SettingsDest.UPDATES, "App", Icons.Outlined.Download, "Updates", if (settings.autoCheckUpdates) "Checks daily" else "Manual", "version check"),
        SettingsRowDef(SettingsDest.STATS, "App", Icons.Outlined.GridView, "Stats", "Your downloads, by...", "analytics data"),
        SettingsRowDef(SettingsDest.TIPS, "App", Icons.Outlined.TipsAndUpdates, "Tips", "Guides to what UDM...", "help guide"),
        // General
        SettingsRowDef(SettingsDest.APPEARANCE, "General", Icons.Outlined.Palette, "Appearance", "${settings.themeMode.label} · ${settings.accentPreset.label}", "oled dim light system theme accent font"),
        SettingsRowDef(SettingsDest.ASSISTANT, "General", Icons.Outlined.AutoAwesome, "Assistant", if (settings.assistantEnabled) "Experimental · On" else "Experimental · Off", "ai key"),
        SettingsRowDef(
          SettingsDest.BROWSER,
          "General",
          Icons.Outlined.Public,
          "Browser",
          when {
            settings.adBlockEnabled && settings.popupPolicy != "ALLOW" -> "Ads & pop-ups blocked"
            settings.adBlockEnabled -> "Ad blocking on"
            settings.popupPolicy != "ALLOW" -> "Pop-ups: ${settings.popupPolicy.lowercase()}"
            else -> "Blocking off"
          },
          "filter lists popup adblock search engine text size dark pages pull to refresh user scripts gpc tracking fullscreen video rotate orientation portrait landscape"
        ),
        SettingsRowDef(SettingsDest.NOTIFICATIONS, "General", Icons.Outlined.Notifications, "Notifications", if (settings.notificationsEnabled) "On" else "Off", "alerts"),
        SettingsRowDef(SettingsDest.BACKUP, "General", Icons.Outlined.Upload, "Backup and restore", "Settings and downl...", "export import json"),
        // Finding things
        SettingsRowDef(SettingsDest.SEARCH_SOURCES, "Finding things", Icons.Outlined.Search, "Search sources", "$enabledSources on", "providers torznab"),
        SettingsRowDef(SettingsDest.AUTO_DOWNLOAD, "Finding things", Icons.Outlined.RssFeed, "Auto-download", if (feeds.isEmpty()) "Off" else "${feeds.size} feeds", "rss atom feed rules"),
        SettingsRowDef(SettingsDest.SUBTITLES, "Finding things", Icons.Outlined.Subtitles, "Subtitles", "On", "opensubtitles language srt"),
        // Transfers
        SettingsRowDef(SettingsDest.ADDING_FINISHING, "Transfers", Icons.Outlined.CreateNewFolder, "Adding and finishing", "${settings.partsCount} parts · ${settings.videoStreamChunks} chunks", "multipart chunks retry close"),
        SettingsRowDef(SettingsDest.VIDEO_SITES, "Transfers", Icons.Outlined.Videocam, "Video sites", "${settings.videoSaveAs} · ${settings.videoDefaultQuality}", "youtube instagram audio yt-dlp"),
        SettingsRowDef(SettingsDest.DEBRID, "Transfers", Icons.Outlined.CloudQueue, "Debrid services", if (debridActive) "Connected" else "Off", "real-debrid torbox alldebrid"),
        SettingsRowDef(SettingsDest.SPEED_SHARING, "Transfers", Icons.Outlined.Speed, "Speed and sharing", speedSummary, "limit concurrent"),
        SettingsRowDef(SettingsDest.STORAGE, "Transfers", Icons.Outlined.FolderOpen, "Storage", settings.storageDisplayPath, "saf folder directory"),
        SettingsRowDef(SettingsDest.SCHEDULING, "Transfers", Icons.Outlined.Schedule, "Scheduling", if (settings.schedulingEnabled) "On" else "Off", "window time"),
        SettingsRowDef(SettingsDest.WATCHES, "Transfers", Icons.Outlined.EventNote, "Watches", if (watches.isEmpty()) "None" else "${watches.size} active", "monitor page"),
        // Network and power
        SettingsRowDef(SettingsDest.NETWORK, "Network and power", Icons.Outlined.Wifi, "Network", if (settings.wifiOnly) "Wi-Fi only" else "Any network", "vpn wifi"),
        SettingsRowDef(SettingsDest.POWER, "Network and power", Icons.Outlined.BatteryAlert, "Power", "Pause below ${settings.pauseBelowBatteryPercent}%", "battery charging")
      )
    }

  val visibleRows =
    remember(allRows, searchQuery) {
      if (searchQuery.isBlank()) allRows
      else {
        val q = searchQuery.trim().lowercase()
        allRows.filter {
          it.label.lowercase().contains(q) ||
            it.value.lowercase().contains(q) ||
            it.keywords.lowercase().contains(q)
        }
      }
    }

  val grouped = remember(visibleRows) { visibleRows.groupBy { it.group } }

  Column(
    modifier =
      modifier
        .fillMaxSize()
        .background(colors.background)
        .verticalScroll(scrollState)
        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp)
        .testTag("settings_list")
  ) {
    Text(
      "SETTINGS",
      style = MaterialTheme.typography.titleLarge,
      color = colors.textPrimary,
      fontWeight = FontWeight.Bold,
      letterSpacing = 0.8.sp,
      modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
    )

    OutlinedTextField(
      value = searchQuery,
      onValueChange = { searchQuery = it },
      placeholder = { Text("Search settings", color = colors.textSecondary, fontSize = 15.sp) },
      leadingIcon = {
        Icon(
          imageVector = UdmPixelIcons.Search,
          contentDescription = null,
          tint = colors.textSecondary,
          modifier = Modifier.size(18.dp)
        )
      },
      trailingIcon = {
        if (searchQuery.isNotEmpty()) {
          IconButton(onClick = { searchQuery = "" }) {
            Icon(Icons.Default.Close, contentDescription = "Clear", tint = colors.textSecondary)
          }
        }
      },
      singleLine = true,
      colors =
        OutlinedTextFieldDefaults.colors(
          focusedContainerColor = colors.card,
          unfocusedContainerColor = colors.card,
          focusedBorderColor = colors.accent,
          unfocusedBorderColor = colors.border,
          focusedTextColor = colors.textPrimary,
          unfocusedTextColor = colors.textPrimary,
          cursorColor = colors.accent
        ),
      shape = RoundedCornerShape(14.dp),
      modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp).testTag("settings_search_input")
    )

    if (searchQuery.isBlank() && isBatteryOptimized) {
      Column(
        modifier = Modifier.padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        Text(
          "Needs attention",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
          fontWeight = FontWeight.Medium,
          modifier = Modifier.padding(start = 2.dp, top = 4.dp)
        )
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .drawWithCache {
                val r = 16.dp.toPx()
                val cr = CornerRadius(r, r)
                val stroke = 1.dp.toPx()
                val half = stroke / 2f
                val borderStroke = Stroke(stroke)
                val bg = colors.warningSurface
                val borderColor = colors.warningBorder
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
              .padding(16.dp),
          verticalAlignment = Alignment.Top
        ) {
          Icon(
            imageVector = UdmPixelIcons.WarningDiamond,
            contentDescription = null,
            tint = colors.warning,
            modifier = Modifier.size(20.dp).padding(top = 2.dp)
          )
          Spacer(Modifier.width(12.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(
              "Android may stop downloads to save battery",
              style = MaterialTheme.typography.titleSmall,
              color = colors.textPrimary,
              fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
              "Open Battery usage → turn on Allow background usage (Unrestricted).",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary
            )
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
              onClick = {
                val intent = buildBatteryUsageSettingsIntent(context)
                runCatching { batterySettingsLauncher.launch(intent) }
                  .onFailure {
                    runCatching { context.startActivity(intent) }
                  }
              },
              border = BorderStroke(1.dp, colors.border),
              colors = ButtonDefaults.outlinedButtonColors(containerColor = colors.raised),
              shape = RoundedCornerShape(10.dp),
              modifier = Modifier.height(42.dp).testTag("settings_allow_background_button")
            ) {
              Text(
                "Allow background",
                color = colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp
              )
            }
          }
        }
      }
    }

    grouped.forEach { (groupName, rows) ->
      key(groupName) {
        Text(
          groupName,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
          fontWeight = FontWeight.Medium,
          modifier = Modifier.padding(start = 2.dp, top = 6.dp, bottom = 8.dp)
        )
        SettingsCard(modifier = Modifier.padding(bottom = 12.dp)) {
          rows.forEachIndexed { idx, row ->
            key(row.dest) {
              SettingsListRow(
                row = row,
                onClick = {
                  keyboard?.hide()
                  searchQuery = ""
                  subStack = listOf(row.dest)
                }
              )
              if (idx < rows.lastIndex) {
                HorizontalDivider(
                  color = colors.border.copy(alpha = 0.7f),
                  modifier = Modifier.padding(start = 60.dp)
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun SettingsListRow(
  row: SettingsRowDef,
  onClick: () -> Unit
) {
  val colors = LocalUdmColors.current
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clickable(onClick = onClick)
        .padding(horizontal = 14.dp, vertical = 12.dp)
        .testTag("settings_row_${row.dest.name}"),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Box(
      modifier =
        Modifier.size(34.dp)
          .drawWithCache {
            val cr = CornerRadius(10.dp.toPx(), 10.dp.toPx())
            val bg = colors.raised
            onDrawBehind { drawRoundRect(color = bg, cornerRadius = cr) }
          },
      contentAlignment = Alignment.Center
    ) {
      Icon(
        imageVector = row.icon,
        contentDescription = null,
        tint = colors.textSecondary,
        modifier = Modifier.size(18.dp)
      )
    }
    Spacer(Modifier.width(14.dp))
    Text(
      row.label,
      style = MaterialTheme.typography.bodyLarge,
      color = colors.textPrimary,
      fontWeight = FontWeight.Medium,
      modifier = Modifier.weight(1f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
    Spacer(Modifier.width(8.dp))
    Text(
      row.value,
      style = MaterialTheme.typography.bodySmall,
      color = colors.textSecondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
    Spacer(Modifier.width(6.dp))
    Icon(
      imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
      contentDescription = null,
      tint = colors.textSecondary,
      modifier = Modifier.size(18.dp)
    )
  }
}
