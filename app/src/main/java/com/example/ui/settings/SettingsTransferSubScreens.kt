package com.example.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.engine.FormatUtils
import com.example.ui.theme.LocalUdmColors
import com.example.viewmodel.UdmViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddingFinishingSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val settings by viewModel.settings.collectAsStateWithLifecycle()

  SettingsScrollSubScaffold(title = "Adding and finishing", onBack = onBack) {
    SettingsSectionHeader("Adding downloads")
    SettingsCard {
      SettingsToggleRow(
        title = "Add without asking",
        subtitle = "Shared magnets, torrent files and file links start at once. Web pages still show a link picker.",
        checked = settings.addWithoutAsking,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(addWithoutAsking = v) } }
      )
      CardDivider()
      SettingsToggleRow(
        title = "Offer to download copied links",
        subtitle = "Asks when you open UDM with a link copied. Android shows a notice when it reads the clipboard.",
        checked = settings.offerCopiedLinks,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(offerCopiedLinks = v) } }
      )
    }

    SettingsSectionHeader("Link downloads")
    SettingsCard {
      Column(modifier = Modifier.padding(16.dp)) {
        Text("Parts per download", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf(1, 2, 4, 8, 16, 32).forEach { parts ->
            UdmOptionPill(
              label = parts.toString(),
              selected = settings.partsCount == parts,
              onClick = { viewModel.updateSettings { it.copy(partsCount = parts) } }
            )
          }
        }
        Spacer(Modifier.height(8.dp))
        Text(
          "More parts can be faster. Some servers refuse many at once, and UDM then uses one.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary
        )

        Spacer(Modifier.height(18.dp))

        Text("Video stream chunks at once", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf(3, 6, 9, 12).forEach { chunks ->
            UdmOptionPill(
              label = chunks.toString(),
              selected = settings.videoStreamChunks == chunks,
              onClick = { viewModel.updateSettings { it.copy(videoStreamChunks = chunks) } }
            )
          }
        }
        Spacer(Modifier.height(8.dp))
        Text(
          "More can be faster on a fast connection. It also uses more memory.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary
        )
      }
    }

    SettingsCard {
      Column(modifier = Modifier.padding(16.dp)) {
        Text("Retry failed downloads", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(10.dp))
        val retryOpts = listOf(0 to "Off", 1 to "After 1 min", 5 to "After 5 min", 15 to "After 15 min", 60 to "After 1 hour")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          retryOpts.forEach { (mins, label) ->
            UdmOptionPill(
              label = label,
              selected = settings.retryDelayMinutes == mins,
              onClick = { viewModel.updateSettings { it.copy(retryDelayMinutes = mins) } }
            )
          }
        }
      }
      CardDivider()
      SettingsToggleRow(
        title = "Keep trying",
        subtitle = "Off: stop after 3 tries.",
        checked = settings.keepTrying,
        enabled = settings.retryDelayMinutes > 0,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(keepTrying = v) } }
      )
    }

    SettingsCaption("Only for downloads that failed on a bad connection or a busy server.")

    SettingsSectionHeader("When downloads finish")
    SettingsCard {
      SettingsToggleRow(
        title = "Close when done",
        subtitle = "Exit UDM after the last download finishes.",
        checked = settings.closeWhenDone,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(closeWhenDone = v) } }
      )
      CardDivider()
      SettingsToggleRow(
        title = "Resume after restart",
        subtitle = "Continue downloads after the phone restarts or UDM updates.",
        checked = settings.resumeAfterRestart,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(resumeAfterRestart = v) } }
      )
      CardDivider()
      SettingsToggleRow(
        title = "Organize into type folders",
        subtitle = "Place finished downloads in Video, Audio, Images, Compressed, Documents or Other folders.",
        checked = settings.sortByTypeSubfolders,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(sortByTypeSubfolders = v) } }
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VideoSitesSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val creds by viewModel.savedCredentials.collectAsStateWithLifecycle()
  val checkingHelper by viewModel.ytDlpCheckInProgress.collectAsStateWithLifecycle()
  var showAccountsDialog by remember { mutableStateOf(false) }
  var addHost by remember { mutableStateOf("") }
  var addUser by remember { mutableStateOf("") }
  var addPass by remember { mutableStateOf("") }

  if (showAccountsDialog) {
    AlertDialog(
      onDismissRequest = { showAccountsDialog = false },
      containerColor = colors.card,
      title = { Text("Sites that use your account", color = colors.textPrimary) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          if (creds.isEmpty()) {
            Text("No site logins saved yet.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
          } else {
            creds.forEach { c ->
              Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(c.host, color = colors.textPrimary, fontWeight = FontWeight.Medium)
                  Text(c.username, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
                IconButton(onClick = { viewModel.deleteCredential(c.id) }) {
                  Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove", tint = colors.error)
                }
              }
            }
          }
          Spacer(Modifier.height(4.dp))
          Text("Add site credential (Keystore encrypted)", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
          OutlinedTextField(value = addHost, onValueChange = { addHost = it }, label = { Text("Site host (e.g. vimeo.com)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
          OutlinedTextField(value = addUser, onValueChange = { addUser = it }, label = { Text("Username / Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
          OutlinedTextField(
            value = addPass,
            onValueChange = { addPass = it },
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
          )
        }
      },
      dismissButton = {
        TextButton(onClick = { showAccountsDialog = false }) { Text("Close", color = colors.textSecondary) }
      },
      confirmButton = {
        TextButton(
          onClick = {
            if (addHost.isNotBlank() && addUser.isNotBlank() && addPass.isNotBlank()) {
              viewModel.saveCredential(addHost.trim(), addUser.trim(), addPass)
              addHost = ""; addUser = ""; addPass = ""
            } else {
              showAccountsDialog = false
            }
          }
        ) {
          Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.accent)
          Spacer(Modifier.width(4.dp))
          Text(if (addHost.isNotBlank()) "Save" else "Done", color = colors.accent)
        }
      }
    )
  }

  SettingsScrollSubScaffold(title = "Video sites", onBack = onBack) {
    SettingsCard {
      Column(modifier = Modifier.padding(16.dp)) {
        Text("Save as", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf("Video", "Audio").forEach { mode ->
            UdmOptionPill(
              label = mode,
              selected = settings.videoSaveAs == mode,
              onClick = { viewModel.updateSettings { it.copy(videoSaveAs = mode) } }
            )
          }
        }
        Spacer(Modifier.height(8.dp))
        Text(
          "Used for video links. Audio uses the audio settings below.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary
        )
      }
    }

    SettingsCard {
      Column(modifier = Modifier.padding(16.dp)) {
        Text("Video quality", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf("2160p", "1440p", "1080p", "720p", "480p", "360p", "Ask each time").forEach { q ->
            UdmOptionPill(
              label = q,
              selected = settings.videoDefaultQuality == q,
              onClick = { viewModel.updateSettings { it.copy(videoDefaultQuality = q) } }
            )
          }
        }
        Spacer(Modifier.height(8.dp))
        Text(
          "UDM takes this height, or the closest one below it. Heights that only come as HDR are skipped.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary
        )
      }
    }

    SettingsCard {
      Column(modifier = Modifier.padding(16.dp)) {
        Text("Sound language", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf("Original", "Phone's language").forEach { lang ->
            UdmOptionPill(
              label = lang,
              selected = settings.soundLanguage == lang,
              onClick = { viewModel.updateSettings { it.copy(soundLanguage = lang) } }
            )
          }
        }
        Spacer(Modifier.height(8.dp))
        Text(
          "Used when a video has more than one. If it has none in your language, you get the original.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary
        )
      }
    }

    SettingsCard {
      Column(modifier = Modifier.padding(16.dp)) {
        Text("Audio quality", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf("Best", "Up to 160 kbps", "Up to 128 kbps", "Up to 96 kbps", "Up to 64 kbps", "Smallest").forEach { aq ->
            UdmOptionPill(
              label = aq,
              selected = settings.audioQualityKbps == aq,
              onClick = { viewModel.updateSettings { it.copy(audioQualityKbps = aq) } }
            )
          }
        }
        Spacer(Modifier.height(8.dp))
        Text(
          "UDM takes this bitrate, or the closest one below it.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary
        )
      }
    }

    SettingsCard {
      Column(modifier = Modifier.padding(16.dp)) {
        Text("Audio format", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf("Best quality", "Original", "Opus", "M4A", "MP3").forEach { af ->
            UdmOptionPill(
              label = af,
              selected = settings.audioDefaultFormat == af,
              onClick = { viewModel.updateSettings { it.copy(audioDefaultFormat = af) } }
            )
          }
        }
        Spacer(Modifier.height(8.dp))
        Text(
          "Best quality takes the best sound the site has and saves it as it is. Original keeps the site's file. Opus is the best sound for its size. M4A and MP3 play everywhere.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary
        )
      }
    }

    SettingsCard(modifier = Modifier.clickable { showAccountsDialog = true }) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Sites that use your account", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.Medium)
          Spacer(Modifier.height(2.dp))
          Text(
            if (creds.isEmpty()) "None yet" else "${creds.size} saved login${if (creds.size == 1) "" else "s"}",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary
          )
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
      }
    }

    Row(
      modifier = Modifier.padding(start = 4.dp, top = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      Text(
        "Keeping video sites working",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
        fontWeight = FontWeight.Medium
      )
      Box(
        modifier =
          Modifier.drawBehind {
            val r = 10.dp.toPx()
            val stroke = 1.dp.toPx()
            drawRoundRect(color = colors.raised, cornerRadius = CornerRadius(r, r))
            drawRoundRect(
              color = colors.border,
              topLeft = Offset(stroke / 2f, stroke / 2f),
              size = Size(size.width - stroke, size.height - stroke),
              cornerRadius = CornerRadius(r, r),
              style = Stroke(stroke)
            )
          }
      ) {
        Text(
          "Experimental",
          color = colors.textSecondary,
          fontSize = 11.sp,
          fontWeight = FontWeight.Medium,
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
      }
    }

    SettingsCaption(
      "The part that reads video links from YouTube, X, Instagram and more. Experimental: some sites may fail. It tracks yt-dlp's newest release from GitHub in the background."
    )

    SettingsCard {
      SettingsToggleRow(
        title = "Keep video sites working",
        subtitle = "Update the reader once a day, in the background, on Wi-Fi.",
        checked = settings.keepVideoSitesWorking,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(keepVideoSitesWorking = v) } }
      )
      CardDivider()
      SettingsToggleRow(
        title = "Update on mobile data",
        subtitle = "Also update when you are not on Wi-Fi.",
        checked = settings.updateVideoHelperOnMobile,
        enabled = settings.keepVideoSitesWorking,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(updateVideoHelperOnMobile = v) } }
      )
      CardDivider()
      Row(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("Video site helper", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.Medium)
          Spacer(Modifier.height(2.dp))
          val checkedPart =
            if (settings.ytDlpLastCheckedAt > 0L) "checked ${FormatUtils.relativeTime(settings.ytDlpLastCheckedAt)}"
            else "not checked yet"
          Text(
            "yt-dlp ${settings.ytDlpVersion} · $checkedPart",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
          )
        }
        Spacer(Modifier.width(12.dp))
        OutlinedButton(
          onClick = { viewModel.checkYtDlpReleaseNow() },
          enabled = !checkingHelper,
          shape = RoundedCornerShape(10.dp),
          border = BorderStroke(1.dp, colors.border),
          colors = ButtonDefaults.outlinedButtonColors(containerColor = colors.raised)
        ) {
          Text(
            if (checkingHelper) "Checking..." else "Check now",
            color = colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp
          )
        }
      }
    }
  }
}
