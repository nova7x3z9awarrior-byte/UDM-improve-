package com.example.ui.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.SecureCrypto
import com.example.engine.FormatUtils
import com.example.engine.TempCleanupResult
import com.example.ui.icons.UdmAppIconPreview
import com.example.ui.theme.LocalUdmColors
import com.example.ui.theme.SpaceMonoFontFamily
import com.example.viewmodel.UdmViewModel
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SettingsSubScreenHost(
  dest: SettingsDest,
  viewModel: UdmViewModel,
  onNavigate: (SettingsDest) -> Unit,
  onBack: () -> Unit
) {
  when (dest) {
    SettingsDest.STATS -> StatsSubScreen(viewModel, onBack)
    SettingsDest.APPEARANCE -> AppearanceSubScreen(viewModel, onBack)
    SettingsDest.BROWSER -> BrowserRootSubScreen(viewModel, onNavigate, onBack)
    SettingsDest.BROWSER_GENERAL -> BrowserGeneralSubScreen(viewModel, onBack)
    SettingsDest.BROWSER_START_PAGE -> BrowserStartPageSubScreen(viewModel, onBack)
    SettingsDest.BROWSER_PRIVACY -> BrowserPrivacySubScreen(viewModel, onBack)
    SettingsDest.BROWSER_ADS_POPUPS -> BrowserAdsPopupsSubScreen(viewModel, onNavigate, onBack)
    SettingsDest.BROWSER_FILTER_LISTS -> FilterListsSubScreen(viewModel, onBack)
    SettingsDest.BROWSER_ALLOWED_SITES -> BrowserAllowedSitesSubScreen(viewModel, onBack)
    SettingsDest.BROWSER_BLOCKED_POPUPS -> BrowserBlockedPopupsSubScreen(viewModel, onBack)
    SettingsDest.BROWSER_MORE -> BrowserMoreSubScreen(viewModel, onBack)
    SettingsDest.BROWSER_BOOKMARKS -> BrowserBookmarksSubScreen(viewModel, onBack)
    SettingsDest.BROWSER_HISTORY -> BrowserHistorySubScreen(viewModel, onBack)
    SettingsDest.BROWSER_USER_SCRIPTS -> BrowserUserScriptsSubScreen(viewModel, onBack)
    SettingsDest.SEARCH_SOURCES -> SearchSourcesSubScreen(viewModel, onBack)
    SettingsDest.ADDING_FINISHING -> AddingFinishingSubScreen(viewModel, onBack)
    SettingsDest.VIDEO_SITES -> VideoSitesSubScreen(viewModel, onBack)
    SettingsDest.ABOUT -> AboutSubScreen(onBack)
    SettingsDest.UPDATES -> UpdatesSubScreen(viewModel, onBack)
    SettingsDest.TIPS -> TipsSubScreen(onBack)
    SettingsDest.ASSISTANT -> AssistantSubScreen(viewModel, onBack)
    SettingsDest.NOTIFICATIONS -> NotificationsSubScreen(viewModel, onBack)
    SettingsDest.BACKUP -> BackupSubScreen(viewModel, onBack)
    SettingsDest.AUTO_DOWNLOAD -> AutoDownloadSubScreen(viewModel, onBack)
    SettingsDest.SUBTITLES -> SubtitlesSubScreen(viewModel, onBack)
    SettingsDest.DEBRID -> DebridSubScreen(viewModel, onBack)
    SettingsDest.SPEED_SHARING -> SpeedSharingSubScreen(viewModel, onBack)
    SettingsDest.STORAGE -> StorageSubScreen(viewModel, onBack)
    SettingsDest.SCHEDULING -> SchedulingSubScreen(viewModel, onBack)
    SettingsDest.WATCHES -> WatchesSubScreen(viewModel, onBack)
    SettingsDest.NETWORK -> NetworkSubScreen(viewModel, onBack)
    SettingsDest.POWER -> PowerSubScreen(viewModel, onBack)
  }
}

@Composable
private fun AboutSubScreen(onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  SettingsScrollSubScaffold(title = "About", onBack = onBack) {
    SettingsCard {
      Row(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        UdmAppIconPreview(presetName = "U Keycap Lime", size = 56.dp)
        Spacer(Modifier.width(14.dp))
        Column {
          Text(
            "UDM",
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
            fontWeight = FontWeight.Bold
          )
          Text(
            "Universal Download Manager · Version 1.5",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary
          )
        }
      }
      CardDivider()
      Column(modifier = Modifier.padding(16.dp)) {
        InfoRow("Application", "UDM")
        InfoRow("Version", "1.5")
        InfoRow("License", "GPL-3.0")
        InfoRow("Engine", "Native Kotlin · OkHttp · Room · WebView")
      }
    }
    SettingsCard {
      Column(modifier = Modifier.padding(16.dp)) {
        Text("Credits & open-source filter projects", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
        Spacer(Modifier.height(6.dp))
        Text(
          "UDM uses Pixelarticons-style iconography, EasyList / EasyPrivacy / uBlock Origin / HaGeZi / StevenBlack filter lists, OkHttp, Jetpack Room, AndroidX WorkManager, and GitHub release metadata for yt-dlp.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary
        )
      }
    }
  }
}

@Composable
private fun UpdatesSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  SettingsScrollSubScaffold(title = "Updates", onBack = onBack) {
    SettingsCard {
      SettingsToggleRow(
        title = "Check for updates automatically",
        subtitle = "Checks daily in the background on Wi-Fi.",
        checked = settings.autoCheckUpdates,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(autoCheckUpdates = v) } }
      )
      CardDivider()
      Column(modifier = Modifier.padding(16.dp)) {
        InfoRow("Installed version", "UDM 1.5")
        InfoRow("Filter & helper updates", "Daily Wi-Fi background sync")
      }
    }
  }
}

@Composable
private fun TipsSubScreen(onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val tips = remember {
    listOf(
      "Tab drawer" to "Tap the tab count badge in the Browser bar to open the tab drawer. Long-press to drag-reorder tabs, or swipe left to close one.",
      "Find videos automatically" to "Open any video page in Browser: UDM detects MP4, HLS (.m3u8), and DASH (.mpd) streams right under the address bar while filtering tiny tracking pixels.",
      "Share links into UDM" to "Share any link from Chrome, YouTube, Instagram, or another app directly into UDM using Android's Share sheet.",
      "Pull to refresh & tap URL" to "Tap the Browser address bar once to select the whole URL and open the keyboard, or swipe down at the top of a page to refresh."
    )
  }
  SettingsScrollSubScaffold(title = "Tips", onBack = onBack) {
    tips.forEach { (title, body) ->
      SettingsCard {
        Column(modifier = Modifier.padding(16.dp)) {
          Text(title, style = MaterialTheme.typography.titleSmall, color = colors.accent, fontWeight = FontWeight.SemiBold)
          Spacer(Modifier.height(6.dp))
          Text(body, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
      }
    }
  }
}

@Composable
private fun AssistantSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val initialKey = remember(settings.assistantApiKeyEnc) { SecureCrypto.decrypt(settings.assistantApiKeyEnc) }
  var endpoint by remember(settings.assistantEndpoint) { mutableStateOf(settings.assistantEndpoint) }
  var apiKey by remember(initialKey) { mutableStateOf(initialKey) }

  SettingsScrollSubScaffold(title = "Assistant", onBack = onBack) {
    SettingsCard {
      Column(modifier = Modifier.padding(16.dp)) {
        Text("Experimental Assistant", style = MaterialTheme.typography.titleSmall, color = colors.warning)
        Spacer(Modifier.height(4.dp))
        Text(
          "Configure your own OpenAI-compatible endpoint & Keystore-encrypted API key. Turn on to show the Assistant tab in Appearance → Tabs.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary
        )
      }
      CardDivider()
      SettingsToggleRow(
        title = "Enable experimental assistant",
        subtitle = "Adds an optional Assistant tab for prompt queries.",
        checked = settings.assistantEnabled,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(assistantEnabled = v) } }
      )
      CardDivider()
      Column(modifier = Modifier.padding(16.dp)) {
        StyledField(endpoint, { endpoint = it }, "Endpoint URL")
        Spacer(Modifier.height(8.dp))
        StyledField(apiKey, { apiKey = it }, "API Key (encrypted in Keystore)", isPassword = true)
        Spacer(Modifier.height(10.dp))
        Button(
          onClick = {
            viewModel.updateSettings {
              it.copy(
                assistantEndpoint = endpoint.trim(),
                assistantApiKeyEnc = SecureCrypto.encrypt(apiKey.trim())
              )
            }
          },
          colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent)
        ) { Text("Save configuration") }
      }
    }
  }
}

@Composable
private fun NotificationsSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  SettingsScrollSubScaffold(title = "Notifications", onBack = onBack) {
    SettingsCard {
      SettingsToggleRow(
        title = "Background transfer notifications",
        subtitle = "Show live speed and progress while transfers run.",
        checked = settings.notificationsEnabled,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(notificationsEnabled = v) } }
      )
      CardDivider()
      SettingsToggleRow(
        title = "Completion alerts",
        subtitle = "Notify when a download finishes.",
        checked = settings.completionNotifications,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(completionNotifications = v) } }
      )
    }
  }
}

@Composable
private fun BackupSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val exportLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
      if (uri != null) viewModel.exportBackupToUri(uri)
    }
  val importLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) viewModel.restoreBackupFromUri(uri)
    }

  SettingsScrollSubScaffold(title = "Backup and restore", onBack = onBack) {
    SettingsCard {
      Column(modifier = Modifier.padding(16.dp)) {
        Text("Safe Backup & Restore", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
        Spacer(Modifier.height(6.dp))
        Text(
          "Exports settings, bookmarks, and feeds as JSON. Passwords, API keys, debrid tokens, and cookies are strictly excluded.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Button(
            onClick = { exportLauncher.launch("udm_backup_${System.currentTimeMillis()}.json") },
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
            modifier = Modifier.weight(1f)
          ) { Text("Export") }
          OutlinedButton(
            onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) },
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.weight(1f)
          ) { Text("Restore", color = colors.textPrimary) }
        }
      }
    }
  }
}

@Composable
private fun AutoDownloadSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val feeds by viewModel.feeds.collectAsStateWithLifecycle()
  var feedTitle by remember { mutableStateOf("") }
  var feedUrl by remember { mutableStateOf("") }
  var feedRegex by remember { mutableStateOf("") }

  SettingsSubScaffold(title = "Auto-download", onBack = onBack) {
    item(key = "feed_form", contentType = "feed_form") {
      SettingsCard {
        Column(modifier = Modifier.padding(16.dp)) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("RSS / Atom Feeds (${feeds.size})", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            OutlinedButton(onClick = { viewModel.refreshAllFeedsNow() }, border = BorderStroke(1.dp, colors.border)) {
              Text("Check now", color = colors.accent, fontSize = 12.sp)
            }
          }
          Spacer(Modifier.height(8.dp))
          StyledField(feedTitle, { feedTitle = it }, "Feed title")
          Spacer(Modifier.height(6.dp))
          StyledField(feedUrl, { feedUrl = it }, "RSS / Atom XML URL")
          Spacer(Modifier.height(6.dp))
          StyledField(feedRegex, { feedRegex = it }, "Match regex rule (optional)")
          Spacer(Modifier.height(10.dp))
          Button(
            onClick = {
              viewModel.addFeed(feedTitle, feedUrl, feedRegex)
              feedTitle = ""; feedUrl = ""; feedRegex = ""
            },
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent)
          ) { Text("Add feed") }
        }
      }
    }
    items(feeds, key = { it.id }, contentType = { "feed_item" }) { f ->
      SettingsCard {
        Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text(f.title, color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
            Text(f.url, color = colors.textSecondary, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${f.lastItemCount} items · Rule: ${f.matchRegex.ifBlank { "All" }}", color = colors.downloadActivity, style = MaterialTheme.typography.labelSmall)
          }
          IconButton(onClick = { viewModel.deleteFeed(f.id) }) {
            Icon(Icons.Default.Delete, contentDescription = "Delete feed", tint = colors.error)
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubtitlesSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val subDialog by viewModel.subtitleDialog.collectAsStateWithLifecycle()
  var subQuery by remember { mutableStateOf("") }

  SettingsSubScaffold(title = "Subtitles", onBack = onBack) {
    item(key = "sub_header", contentType = "sub_form") {
      SettingsCard {
        Column(modifier = Modifier.padding(16.dp)) {
          Text("Preferred language", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
          Spacer(Modifier.height(8.dp))
          FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("eng" to "English", "urd" to "Urdu", "spa" to "Spanish", "ara" to "Arabic").forEach { (code, name) ->
              UdmOptionPill(
                label = name,
                selected = settings.subtitleLanguage == code,
                onClick = { viewModel.updateSettings { it.copy(subtitleLanguage = code) } }
              )
            }
          }
          Spacer(Modifier.height(10.dp))
          StyledField(subQuery, { subQuery = it }, "Search subtitles by movie or release name...")
          Spacer(Modifier.height(8.dp))
          Button(
            onClick = { viewModel.searchSubtitles(subQuery) },
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent)
          ) { Text(if (subDialog.isLoading) "Searching..." else "Search OpenSubtitles") }
        }
      }
    }
    subDialog.error?.let { err ->
      item(key = "sub_error", contentType = "caption") { SettingsCaption(err) }
    }
    items(
      items = subDialog.results,
      key = { s -> "${s.provider}_${s.downloadUrl}_${s.title}" },
      contentType = { "subtitle_result" }
    ) { s ->
      SettingsCard {
        Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text(s.title, color = colors.textPrimary, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${s.language} · ${s.provider} · .${s.format}", color = colors.textSecondary, style = MaterialTheme.typography.labelSmall)
          }
          OutlinedButton(onClick = { viewModel.downloadSubtitle(s) }, border = BorderStroke(1.dp, colors.accent)) {
            Text("Download", color = colors.accent, fontSize = 12.sp)
          }
        }
      }
    }
  }
}

@Composable
private fun DebridSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val debridStatuses by viewModel.debridStatuses.collectAsStateWithLifecycle()
  LaunchedEffect(Unit) { viewModel.verifyDebridAccounts() }
  val initialRd = remember(settings.realDebridTokenEnc) { SecureCrypto.decrypt(settings.realDebridTokenEnc) }
  val initialTb = remember(settings.torBoxTokenEnc) { SecureCrypto.decrypt(settings.torBoxTokenEnc) }
  var rdToken by remember(initialRd) { mutableStateOf(initialRd) }
  var tbToken by remember(initialTb) { mutableStateOf(initialTb) }

  SettingsScrollSubScaffold(title = "Debrid services", onBack = onBack) {
    SettingsCard {
      Column(modifier = Modifier.padding(16.dp)) {
        Text("Real-Debrid", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
        Spacer(Modifier.height(6.dp))
        StyledField(rdToken, { rdToken = it }, "Real-Debrid API Token", isPassword = true)
        Spacer(Modifier.height(8.dp))
        Button(
          onClick = { viewModel.saveDebridToken("Real-Debrid", rdToken) },
          colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent)
        ) { Text("Save & verify") }
      }
    }
    SettingsCard {
      Column(modifier = Modifier.padding(16.dp)) {
        Text("TorBox (Experimental)", style = MaterialTheme.typography.titleSmall, color = colors.warning)
        Spacer(Modifier.height(6.dp))
        StyledField(tbToken, { tbToken = it }, "TorBox API Token", isPassword = true)
        Spacer(Modifier.height(8.dp))
        Button(
          onClick = { viewModel.saveDebridToken("TorBox", tbToken) },
          colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent)
        ) { Text("Save & verify") }
      }
    }
    if (debridStatuses.isNotEmpty()) {
      SettingsCard {
        Column(modifier = Modifier.padding(16.dp)) {
          debridStatuses.forEach { st ->
            InfoRow(st.providerName, if (st.connected) "${st.username} (${st.statusMessage})" else st.statusMessage)
          }
        }
      }
    }
  }
}

@Composable
private fun SpeedSharingSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  SettingsScrollSubScaffold(title = "Speed and sharing", onBack = onBack) {
    SettingsCard {
      Column(modifier = Modifier.padding(16.dp)) {
        Text("Max concurrent downloads: ${settings.maxConcurrentDownloads}", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
        Slider(
          value = settings.maxConcurrentDownloads.toFloat(),
          onValueChange = { v -> viewModel.updateSettings { it.copy(maxConcurrentDownloads = v.toInt().coerceIn(1, 6)) } },
          valueRange = 1f..6f,
          steps = 4,
          colors = SliderDefaults.colors(thumbColor = colors.accent, activeTrackColor = colors.accent)
        )
        Spacer(Modifier.height(8.dp))
        Text(
          "Speed limit: ${if (settings.speedLimitKbps <= 0) "Unlimited" else "${settings.speedLimitKbps} KB/s"}",
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary
        )
        Slider(
          value = settings.speedLimitKbps.toFloat(),
          onValueChange = { v -> viewModel.updateSettings { it.copy(speedLimitKbps = v.toInt()) } },
          valueRange = 0f..10240f,
          colors = SliderDefaults.colors(thumbColor = colors.accent, activeTrackColor = colors.accent)
        )
      }
    }
  }
}

@Composable
private fun StorageSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val context = LocalContext.current
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val safFolderLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
      if (uri != null) {
        runCatching {
          context.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
          )
        }
        viewModel.updateSettings {
          it.copy(
            storageTreeUri = uri.toString(),
            storageDisplayPath = uri.lastPathSegment ?: "Custom SAF folder"
          )
        }
      }
    }

  var tempCleanupPreview by remember { mutableStateOf<TempCleanupResult?>(null) }
  LaunchedEffect(Unit) {
    tempCleanupPreview =
      withContext(Dispatchers.IO) {
        viewModel.cleanOrphanedTempFiles(dryRun = true, maxAgeMs = 0L)
      }
  }

  SettingsScrollSubScaffold(title = "Storage", onBack = onBack) {
    SettingsCard {
      Column(modifier = Modifier.padding(16.dp)) {
        InfoRow("Download folder", settings.storageDisplayPath)
        InfoRow(
          "Type subfolders",
          if (settings.sortByTypeSubfolders) FormatUtils.DEFAULT_TYPE_SUBFOLDERS.joinToString(" · ")
          else "Off (all in UDM)"
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
            onClick = { safFolderLauncher.launch(null) },
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent)
          ) { Text("Choose SAF Folder") }
          if (settings.storageTreeUri.isNotBlank()) {
            OutlinedButton(
              onClick = {
                viewModel.updateSettings {
                  it.copy(storageTreeUri = "", storageDisplayPath = "Download/UDM")
                }
              },
              border = BorderStroke(1.dp, colors.border)
            ) { Text("Use Download/UDM", color = colors.textPrimary) }
          }
        }
      }
    }
    Spacer(Modifier.height(12.dp))
    SettingsCard {
      Column(modifier = Modifier.padding(16.dp)) {
        val preview = tempCleanupPreview
        InfoRow(
          "Orphaned temp files",
          if (preview == null) "Scanning..."
          else "${preview.removedFiles} file(s) · ${FormatUtils.formatBytes(preview.freedBytes)}"
        )
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
          onClick = {
            viewModel.cleanOrphanedTempFilesNow {
              tempCleanupPreview = TempCleanupResult(0, 0L)
            }
          },
          enabled = preview != null && preview.removedFiles > 0,
          border = BorderStroke(1.dp, colors.border),
          modifier = Modifier.testTag("clean_orphaned_temp_button")
        ) {
          Icon(
            Icons.Default.Delete,
            contentDescription = "Clean temp files",
            modifier = Modifier.size(16.dp)
          )
          Spacer(Modifier.width(6.dp))
          Text("Clean temp files", color = colors.textPrimary)
        }
      }
    }
  }
}

@Composable
private fun SchedulingSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  SettingsScrollSubScaffold(title = "Scheduling", onBack = onBack) {
    SettingsCard {
      SettingsToggleRow(
        title = "Enable scheduled download window",
        subtitle = "Pause automatic transfers outside the allowed hours.",
        checked = settings.schedulingEnabled,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(schedulingEnabled = v) } }
      )
      CardDivider()
      Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        InfoRow(
          "Active window",
          String.format(Locale.US, "%02d:00 – %02d:00", settings.scheduleStartHour, settings.scheduleEndHour)
        )
        HourPickerRow("Start hour", settings.scheduleStartHour) { h ->
          viewModel.updateSettings { it.copy(scheduleStartHour = h) }
        }
        HourPickerRow("End hour", settings.scheduleEndHour) { h ->
          viewModel.updateSettings { it.copy(scheduleEndHour = h) }
        }
      }
    }
  }
}

@Composable
private fun HourPickerRow(label: String, hour: Int, onChange: (Int) -> Unit) {
  val colors = LocalUdmColors.current
  Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary, modifier = Modifier.weight(1f))
    IconButton(onClick = { onChange((hour + 23) % 24) }, modifier = Modifier.size(36.dp)) {
      Icon(Icons.Default.Remove, contentDescription = "Decrease hour", tint = colors.textPrimary)
    }
    Text(
      String.format(Locale.US, "%02d:00", hour),
      style = MaterialTheme.typography.labelLarge.copy(fontFamily = SpaceMonoFontFamily),
      color = colors.textPrimary,
      modifier = Modifier.padding(horizontal = 8.dp)
    )
    IconButton(onClick = { onChange((hour + 1) % 24) }, modifier = Modifier.size(36.dp)) {
      Icon(Icons.Default.Add, contentDescription = "Increase hour", tint = colors.textPrimary)
    }
  }
}

@Composable
private fun WatchesSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val watches by viewModel.watches.collectAsStateWithLifecycle()
  var wTitle by remember { mutableStateOf("") }
  var wUrl by remember { mutableStateOf("") }

  SettingsSubScaffold(title = "Watches", onBack = onBack) {
    item(key = "watch_form", contentType = "watch_form") {
      SettingsCard {
        Column(modifier = Modifier.padding(16.dp)) {
          Text("Page Watches (${watches.size})", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
          Spacer(Modifier.height(8.dp))
          StyledField(wTitle, { wTitle = it }, "Watch label")
          Spacer(Modifier.height(6.dp))
          StyledField(wUrl, { wUrl = it }, "Page URL to watch")
          Spacer(Modifier.height(8.dp))
          Button(
            onClick = { viewModel.addWatch(wTitle, wUrl); wTitle = ""; wUrl = "" },
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent)
          ) { Text("Add watch") }
        }
      }
    }
    items(watches, key = { it.id }, contentType = { "watch_item" }) { w ->
      SettingsCard {
        Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text(w.title, color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
            Text(w.pageUrl, color = colors.textSecondary, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          IconButton(onClick = { viewModel.deleteWatch(w.id) }) {
            Icon(Icons.Default.Delete, contentDescription = "Delete watch", tint = colors.error)
          }
        }
      }
    }
  }
}

@Composable
private fun NetworkSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  SettingsScrollSubScaffold(title = "Network", onBack = onBack) {
    SettingsCard {
      SettingsToggleRow(
        title = "Wi-Fi only downloads",
        subtitle = "Pause active transfers on metered mobile data.",
        checked = settings.wifiOnly,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(wifiOnly = v) } }
      )
      CardDivider()
      SettingsToggleRow(
        title = "Require active VPN",
        subtitle = "Stop transfers if VPN transport disconnects.",
        checked = settings.requireVpn,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(requireVpn = v) } }
      )
    }
  }
}

@Composable
private fun PowerSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val context = LocalContext.current
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val isBatteryOptimized by viewModel.isBatteryOptimized.collectAsStateWithLifecycle()

  LifecycleResumeEffect(Unit) {
    viewModel.refreshSystemWarnings()
    onPauseOrDispose {}
  }

  val batterySettingsLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
      viewModel.refreshSystemWarnings()
    }

  SettingsScrollSubScaffold(title = "Power", onBack = onBack) {
    if (isBatteryOptimized) {
      SettingsCard {
        Column(modifier = Modifier.padding(16.dp)) {
          Text(
            "Allow background usage",
            style = MaterialTheme.typography.titleSmall,
            color = colors.warning,
            fontWeight = FontWeight.SemiBold
          )
          Spacer(Modifier.height(4.dp))
          Text(
            "Android may pause downloads when UDM is in the background. Open Battery usage and choose Unrestricted.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary
          )
          Spacer(Modifier.height(10.dp))
          OutlinedButton(
            onClick = {
              val intent = buildBatteryUsageSettingsIntent(context)
              runCatching { batterySettingsLauncher.launch(intent) }
                .onFailure { runCatching { context.startActivity(intent) } }
            },
            border = BorderStroke(1.dp, colors.border),
            colors = ButtonDefaults.outlinedButtonColors(containerColor = colors.raised),
            modifier = Modifier.testTag("power_allow_background_button")
          ) {
            Text("Allow background", color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
          }
        }
      }
    }
    SettingsCard {
      if (!isBatteryOptimized) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
          InfoRow("Background usage", "Unrestricted · Allowed")
        }
        CardDivider()
      }
      Column(modifier = Modifier.padding(16.dp)) {
        Text("Pause below battery: ${settings.pauseBelowBatteryPercent}%", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
        Slider(
          value = settings.pauseBelowBatteryPercent.toFloat(),
          onValueChange = { v -> viewModel.updateSettings { it.copy(pauseBelowBatteryPercent = v.toInt()) } },
          valueRange = 5f..50f,
          colors = SliderDefaults.colors(thumbColor = colors.accent, activeTrackColor = colors.accent)
        )
      }
      CardDivider()
      SettingsToggleRow(
        title = "Download only while charging",
        subtitle = "Wait until external power is connected.",
        checked = settings.chargingOnly,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(chargingOnly = v) } }
      )
    }
  }
}

@Composable
private fun InfoRow(label: String, value: String) {
  val colors = LocalUdmColors.current
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
    Spacer(Modifier.width(12.dp))
    Text(
      value,
      style = MaterialTheme.typography.labelMedium.copy(fontFamily = SpaceMonoFontFamily),
      color = colors.textPrimary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
  }
}

@Composable
private fun StyledField(
  value: String,
  onValueChange: (String) -> Unit,
  label: String,
  isPassword: Boolean = false
) {
  val colors = LocalUdmColors.current
  OutlinedTextField(
    value = value,
    onValueChange = onValueChange,
    label = { Text(label, color = colors.textSecondary) },
    singleLine = true,
    visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
    colors =
      OutlinedTextFieldDefaults.colors(
        focusedBorderColor = colors.accent,
        unfocusedBorderColor = colors.border,
        focusedTextColor = colors.textPrimary,
        unfocusedTextColor = colors.textPrimary
      ),
    modifier = Modifier.fillMaxWidth()
  )
}
