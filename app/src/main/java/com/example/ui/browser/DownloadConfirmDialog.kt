package com.example.ui.browser

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.TransferKind
import com.example.data.UdmSettings
import com.example.engine.FormatUtils
import com.example.engine.StorageStats
import com.example.engine.UrlProbeResult
import com.example.engine.VideoExtractorEngine
import com.example.ui.icons.UdmPixelIcons
import com.example.ui.theme.LocalUdmColors
import com.example.ui.theme.SpaceMonoFontFamily
import com.example.viewmodel.PendingDownloadConfirm
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadConfirmDialog(
  pending: PendingDownloadConfirm,
  settings: UdmSettings,
  storageStats: StorageStats,
  defaultFolderPath: String,
  folderPresets: List<String>,
  onProbeUrl: suspend (url: String, referer: String, userAgent: String, proxyAddress: String) -> UrlProbeResult,
  onCopyLink: (String) -> Unit,
  onDismiss: () -> Unit,
  onConfirm: (
    url: String,
    fileNameStem: String,
    fileExtension: String,
    savePathOrTreeUri: String,
    wifiOnly: Boolean,
    retryEnabled: Boolean,
    useProxy: Boolean,
    proxyAddress: String,
    hiddenFile: Boolean,
    useAdvancedMethod: Boolean,
    partsCount: Int,
    useSystemDownloadManager: Boolean,
    referer: String,
    userAgent: String,
    mimeType: String,
    totalBytes: Long,
    startImmediately: Boolean
  ) -> Unit
) {
  val colors = LocalUdmColors.current
  val context = LocalContext.current
  val coroutineScope = rememberCoroutineScope()
  val urlFocusRequester = remember { FocusRequester() }
  val dialogScrollState = rememberScrollState()

  val initialFileName = remember(pending.url, pending.title, pending.mimeType) {
    val raw = pending.title.ifBlank { FormatUtils.guessFileName(pending.url, mimeType = pending.mimeType) }
    FormatUtils.sanitizeFileName(raw)
  }
  val initialStem = remember(initialFileName) {
    if (initialFileName.contains('.')) initialFileName.substringBeforeLast('.') else initialFileName
  }
  val initialExt = remember(initialFileName, pending.mimeType, pending.isStream) {
    val guessedExt =
      if (initialFileName.contains('.')) initialFileName.substringAfterLast('.') else ""
    if (guessedExt.isNotBlank() && guessedExt.length <= 6) {
      guessedExt.lowercase(Locale.US)
    } else if (pending.isStream) {
      "mp4"
    } else if (pending.mimeType.contains("audio/", true)) {
      "mp3"
    } else {
      "mp4"
    }
  }

  var editableUrl by remember(pending) { mutableStateOf(pending.url) }
  var fileNameStem by remember(pending) { mutableStateOf(initialStem) }
  var fileExtension by remember(pending) { mutableStateOf(initialExt) }
  var savePath by remember(pending, defaultFolderPath) { mutableStateOf(defaultFolderPath) }
  var presetIndex by remember(folderPresets) {
    mutableIntStateOf(folderPresets.indexOf(defaultFolderPath).coerceAtLeast(0))
  }

  var showFullUrl by remember { mutableStateOf(true) }
  var showHeadersDetails by remember { mutableStateOf(false) }
  var wifiOnly by remember(pending, settings.wifiOnly) { mutableStateOf(settings.wifiOnly) }
  var retryEnabled by remember(pending, settings.retryDelayMinutes) { mutableStateOf(settings.retryDelayMinutes > 0) }
  var useProxy by remember { mutableStateOf(false) }
  var proxyAddress by remember { mutableStateOf("") }
  var hiddenFile by remember { mutableStateOf(false) }
  var useAdvancedMethod by remember(pending, settings.partsCount) { mutableStateOf(settings.partsCount > 1) }
  var partsCount by remember(pending, settings.partsCount) { mutableIntStateOf(settings.partsCount.coerceIn(1, 32)) }
  var showAdvanceOptions by remember { mutableStateOf(false) }
  var useSystemDownloadManager by remember { mutableStateOf(false) }

  var referer by remember(pending) { mutableStateOf(pending.referer) }
  var userAgent by remember(pending) {
    mutableStateOf(pending.userAgent.ifBlank { VideoExtractorEngine.DEFAULT_UA })
  }
  var detectedMime by remember(pending) { mutableStateOf(pending.mimeType) }
  var detectedBytes by remember(pending) { mutableLongStateOf(pending.estimatedBytes) }
  var resumeSupported by remember(pending) { mutableStateOf<Boolean?>(null) }
  var eTagValue by remember { mutableStateOf("") }
  var isProbing by remember { mutableStateOf(false) }

  fun runProbe() {
    if (isProbing || editableUrl.isBlank()) return
    coroutineScope.launch {
      isProbing = true
      val result =
        onProbeUrl(
          editableUrl.trim(),
          referer.trim(),
          userAgent.trim(),
          if (useProxy) proxyAddress.trim() else ""
        )
      isProbing = false
      if (result.isAccessible) {
        resumeSupported = result.supportsRange
        if (result.totalBytes > 0L) detectedBytes = result.totalBytes
        if (result.mimeType.isNotBlank()) detectedMime = result.mimeType
        if (result.eTag.isNotBlank()) eTagValue = result.eTag
        if (result.fileName.isNotBlank() && result.fileName != "download" && !result.fileName.startsWith("download_")) {
          if (fileNameStem.startsWith("media_") || fileNameStem.startsWith("udm_")) {
            fileNameStem = result.fileName.substringBeforeLast('.', result.fileName)
            val probedExt = result.fileName.substringAfterLast('.', "")
            if (probedExt.isNotBlank() && probedExt.length <= 6) {
              fileExtension = probedExt.lowercase(Locale.US)
            }
          }
        }
      } else {
        resumeSupported = null
      }
    }
  }

  LaunchedEffect(pending.url) {
    if (!pending.isStream && pending.url.startsWith("http", ignoreCase = true)) {
      runProbe()
    }
  }

  val folderPickerLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
      if (uri != null) {
        runCatching {
          context.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
          )
        }
        savePath = uri.toString()
      }
    }

  val resumeText =
    when (resumeSupported) {
      true -> "Resume: Yes"
      false -> "Resume: No"
      null -> "Resume: N/A"
    }
  val numberFormat = remember { NumberFormat.getIntegerInstance(Locale.US) }
  val sizeLine =
    when {
      isProbing && detectedBytes <= 0L -> "Probing size..."
      detectedBytes > 0L -> "${FormatUtils.formatBytes(detectedBytes)} (${numberFormat.format(detectedBytes)} B)"
      pending.isStream -> "Stream (chunked download)"
      else -> "Size unknown (tap probe)"
    }
  val freePctText = String.format(Locale.US, "%.1f%%", storageStats.freePercent)
  val usedFraction =
    if (storageStats.totalBytes > 0L) {
      ((storageStats.totalBytes - storageStats.freeBytes).toFloat() / storageStats.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else 0f
  val storageValueColor = if (storageStats.freePercent < 5.0 && storageStats.totalBytes > 0L) colors.warning else colors.downloadActivity
  val displaySavePath =
    if (savePath.startsWith("content://")) {
      "SAF: ${Uri.parse(savePath).lastPathSegment ?: savePath}"
    } else {
      savePath
    }
  val kindIcon: ImageVector =
    when {
      pending.isStream -> Icons.Default.Cast
      pending.kind == TransferKind.AUDIO -> Icons.Default.AudioFile
      pending.kind == TransferKind.VIDEO -> Icons.Default.VideoFile
      else -> UdmPixelIcons.DownloadArrow
    }
  val kindLabel =
    when {
      pending.kind == TransferKind.HLS -> "HLS Stream"
      pending.kind == TransferKind.DASH -> "DASH Stream"
      pending.kind == TransferKind.AUDIO -> "Audio"
      pending.kind == TransferKind.VIDEO -> "Video"
      else -> "File"
    }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false)
  ) {
    Surface(
      color = colors.card,
      shape = RoundedCornerShape(22.dp),
      border = BorderStroke(1.dp, colors.border),
      shadowElevation = 16.dp,
      modifier =
        Modifier.fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 18.dp)
          .widthIn(max = 460.dp)
          .testTag("download_confirm_dialog")
    ) {
      Column(
        modifier = Modifier.fillMaxWidth().padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        // Header: Kind Icon Badge + Title + Metadata Pills + Probe Button
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
          Box(
            modifier =
              Modifier.size(42.dp).drawWithCache {
                val r = 12.dp.toPx()
                val cr = CornerRadius(r, r)
                val stroke = 1.dp.toPx()
                val strokeStyle = Stroke(stroke)
                val half = stroke / 2f
                val bg = colors.raised
                val border = colors.border
                onDrawBehind {
                  drawRoundRect(color = bg, cornerRadius = cr)
                  drawRoundRect(
                    color = border,
                    topLeft = Offset(half, half),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = cr,
                    style = strokeStyle
                  )
                }
              },
            contentAlignment = Alignment.Center
          ) {
            Icon(
              imageVector = kindIcon,
              contentDescription = null,
              tint = colors.accent,
              modifier = Modifier.size(21.dp)
            )
          }

          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
              text = "Download file",
              style = MaterialTheme.typography.titleLarge,
              color = colors.textPrimary,
              fontWeight = FontWeight.Bold
            )
            Row(
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Surface(
                color = colors.raised,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, colors.border)
              ) {
                Text(
                  text = kindLabel,
                  color = colors.textSecondary,
                  style = MaterialTheme.typography.labelSmall.copy(fontFamily = SpaceMonoFontFamily, fontSize = 10.sp),
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
              }
              Surface(
                color = if (resumeSupported == true) colors.accentContainer else colors.raised,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, if (resumeSupported == true) colors.accent.copy(alpha = 0.5f) else colors.border)
              ) {
                Text(
                  text = resumeText,
                  color = if (resumeSupported == true) colors.accent else colors.textSecondary,
                  style = MaterialTheme.typography.labelSmall.copy(fontFamily = SpaceMonoFontFamily, fontSize = 10.sp),
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
              }
            }
          }

          Surface(
            color = colors.raised,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.size(38.dp)
          ) {
            IconButton(
              onClick = { runProbe() },
              enabled = !isProbing,
              modifier = Modifier.testTag("download_confirm_probe_btn")
            ) {
              if (isProbing) {
                CircularProgressIndicator(
                  color = colors.accent,
                  strokeWidth = 2.dp,
                  modifier = Modifier.size(17.dp)
                )
              } else {
                Icon(
                  imageVector = Icons.Default.Dns,
                  contentDescription = "Probe link & file info",
                  tint = colors.accent,
                  modifier = Modifier.size(19.dp)
                )
              }
            }
          }
        }

        // Scrollable Body
        Column(
          modifier =
            Modifier.fillMaxWidth()
              .weight(1f, fill = false)
              .heightIn(max = 520.dp)
              .verticalScroll(dialogScrollState),
          verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          // Source URL Card + Quick Actions
          Surface(
            color = colors.raised,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.fillMaxWidth()
          ) {
            Column(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                if (showFullUrl) {
                  BasicTextField(
                    value = editableUrl,
                    onValueChange = { editableUrl = it },
                    singleLine = true,
                    textStyle =
                      MaterialTheme.typography.bodySmall.copy(
                        color = colors.textPrimary,
                        fontFamily = SpaceMonoFontFamily,
                        fontSize = 11.5.sp
                      ),
                    cursorBrush = SolidColor(colors.accent),
                    modifier =
                      Modifier.weight(1f)
                        .focusRequester(urlFocusRequester)
                        .testTag("download_confirm_url_input")
                  )
                } else {
                  Text(
                    text =
                      if (editableUrl.length > 36) editableUrl.take(24) + "••••••••" + editableUrl.takeLast(10)
                      else editableUrl,
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = SpaceMonoFontFamily, fontSize = 11.5.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                  )
                }
                IconButton(
                  onClick = {
                    showFullUrl = true
                    runCatching { urlFocusRequester.requestFocus() }
                  },
                  modifier = Modifier.size(30.dp)
                ) {
                  Icon(Icons.Default.Edit, contentDescription = "Edit URL", tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                }
              }

              HorizontalDivider(thickness = 1.dp, color = colors.border.copy(alpha = 0.7f))

              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                  ConfirmToolIconBtn(
                    icon = Icons.Default.ContentCopy,
                    contentDescription = "Copy link",
                    onClick = { onCopyLink(editableUrl) },
                    modifier = Modifier.testTag("download_confirm_copy_btn")
                  )
                  ConfirmToolIconBtn(
                    icon = Icons.Default.PlayCircleOutline,
                    contentDescription = "Play preview",
                    onClick = {
                      val mimeHint =
                        if (detectedMime.startsWith("video/") || detectedMime.startsWith("audio/")) detectedMime
                        else if (pending.kind == TransferKind.AUDIO) "audio/*"
                        else "video/*"
                      val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(Uri.parse(editableUrl), mimeHint)
                      }
                      runCatching { context.startActivity(viewIntent) }
                        .onFailure {
                          runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(editableUrl))) }
                        }
                    },
                    modifier = Modifier.testTag("download_confirm_preview_btn")
                  )
                  ConfirmToolIconBtn(
                    icon = if (showFullUrl) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                    contentDescription = if (showFullUrl) "Mask URL" else "Show full URL",
                    onClick = { showFullUrl = !showFullUrl },
                    modifier = Modifier.testTag("download_confirm_toggle_url_btn")
                  )
                  ConfirmToolIconBtn(
                    icon = Icons.Default.Share,
                    contentDescription = "Share link",
                    onClick = {
                      val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, editableUrl)
                      }
                      runCatching { context.startActivity(Intent.createChooser(shareIntent, "Share download link")) }
                    },
                    modifier = Modifier.testTag("download_confirm_share_btn")
                  )
                }

                Row(
                  modifier =
                    Modifier.clip(RoundedCornerShape(8.dp))
                      .clickable { showHeadersDetails = !showHeadersDetails }
                      .padding(horizontal = 8.dp, vertical = 4.dp)
                      .testTag("download_confirm_headers_btn"),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                  Text(
                    text = "Headers",
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold
                  )
                  Icon(
                    imageVector = if (showHeadersDetails) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = "Toggle request details",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(16.dp)
                  )
                }
              }

              AnimatedVisibility(
                visible = showHeadersDetails,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
              ) {
                Column(
                  modifier =
                    Modifier.fillMaxWidth()
                      .clip(RoundedCornerShape(10.dp))
                      .background(colors.card)
                      .padding(horizontal = 10.dp, vertical = 8.dp),
                  verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                  Text("MIME: $detectedMime", color = colors.textPrimary, style = MaterialTheme.typography.labelSmall, fontFamily = SpaceMonoFontFamily)
                  if (referer.isNotBlank()) {
                    Text("Referer: $referer", color = colors.textSecondary, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                  }
                  if (eTagValue.isNotBlank()) {
                    Text("ETag: $eTagValue", color = colors.textSecondary, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                  }
                }
              }
            }
          }

          // Save As (Filename + Extension)
          Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
              text = "Save as",
              color = colors.textSecondary,
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.SemiBold
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Surface(
                color = colors.raised,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier.weight(1f)
              ) {
                BasicTextField(
                  value = fileNameStem,
                  onValueChange = { fileNameStem = it },
                  maxLines = 2,
                  textStyle =
                    MaterialTheme.typography.bodyMedium.copy(
                      color = colors.textPrimary,
                      fontSize = 14.sp,
                      fontWeight = FontWeight.Medium
                    ),
                  cursorBrush = SolidColor(colors.accent),
                  modifier =
                    Modifier.fillMaxWidth()
                      .padding(horizontal = 12.dp, vertical = 10.dp)
                      .testTag("download_confirm_name_input")
                )
              }
              Surface(
                color = colors.raised,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, colors.accent.copy(alpha = 0.45f)),
                modifier = Modifier.width(76.dp)
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Text(
                    text = ".",
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = SpaceMonoFontFamily, fontWeight = FontWeight.Bold)
                  )
                  BasicTextField(
                    value = fileExtension,
                    onValueChange = { fileExtension = it.take(8) },
                    singleLine = true,
                    textStyle =
                      MaterialTheme.typography.bodyMedium.copy(
                        color = colors.accent,
                        fontFamily = SpaceMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                      ),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.fillMaxWidth().testTag("download_confirm_ext_input")
                  )
                }
              }
            }
          }

          val isLowStorage = detectedBytes > 0L && storageStats.freeBytes > 0L && (detectedBytes + 16L * 1024L * 1024L > storageStats.freeBytes)
          if (isLowStorage) {
            Surface(
              color = colors.error.copy(alpha = 0.15f),
              shape = RoundedCornerShape(12.dp),
              border = BorderStroke(1.dp, colors.error),
              modifier = Modifier.fillMaxWidth().testTag("download_confirm_low_storage_warning")
            ) {
              Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                Icon(
                  imageVector = Icons.Default.Warning,
                  contentDescription = "Low storage warning",
                  tint = colors.error,
                  modifier = Modifier.size(18.dp)
                )
                Text(
                  text = "Low free storage: file may not fit (${FormatUtils.formatBytes(detectedBytes)} needed, ${FormatUtils.formatBytes(storageStats.freeBytes)} free)",
                  color = colors.error,
                  style = MaterialTheme.typography.bodySmall,
                  fontWeight = FontWeight.SemiBold
                )
              }
            }
          }

          // File Size & Storage Card
          Surface(
            color = colors.raised,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.fillMaxWidth()
          ) {
            Column(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Text(
                  text = "Size",
                  color = colors.textSecondary,
                  style = MaterialTheme.typography.labelSmall,
                  fontWeight = FontWeight.Medium
                )
                Text(
                  text = sizeLine,
                  color = colors.textPrimary,
                  style = MaterialTheme.typography.bodySmall.copy(fontFamily = SpaceMonoFontFamily, fontSize = 11.5.sp),
                  fontWeight = FontWeight.SemiBold,
                  modifier = Modifier.testTag("download_confirm_size_text")
                )
              }
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Text(
                  text = "Storage",
                  color = colors.textSecondary,
                  style = MaterialTheme.typography.labelSmall,
                  fontWeight = FontWeight.Medium
                )
                Text(
                  text = "${FormatUtils.formatBytes(storageStats.freeBytes)} / ${FormatUtils.formatBytes(storageStats.totalBytes)} ($freePctText free)",
                  color = storageValueColor,
                  style = MaterialTheme.typography.bodySmall.copy(fontFamily = SpaceMonoFontFamily, fontSize = 11.5.sp)
                )
              }
              if (storageStats.totalBytes > 0L) {
                LinearProgressIndicator(
                  progress = { usedFraction },
                  color = storageValueColor,
                  trackColor = colors.card,
                  modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(999.dp))
                )
              }
            }
          }

          // Save Folder Selector Card
          Surface(
            color = colors.raised,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.fillMaxWidth()
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              IconButton(
                onClick = {
                  if (folderPresets.isNotEmpty()) {
                    val nextIdx = (presetIndex + 1) % folderPresets.size
                    presetIndex = nextIdx
                    savePath = folderPresets[nextIdx]
                  }
                },
                modifier = Modifier.size(34.dp).testTag("download_confirm_folder_cycle_btn")
              ) {
                Icon(Icons.Default.History, contentDescription = "Cycle recent folders", tint = colors.textSecondary, modifier = Modifier.size(18.dp))
              }
              Icon(Icons.Default.Folder, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
              Text(
                text = displaySavePath,
                color = colors.textPrimary,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
              )
              IconButton(
                onClick = { runCatching { folderPickerLauncher.launch(null) } },
                modifier = Modifier.size(34.dp).testTag("download_confirm_folder_picker_btn")
              ) {
                Icon(Icons.Default.CreateNewFolder, contentDescription = "Browse folder", tint = colors.accent, modifier = Modifier.size(19.dp))
              }
            }
          }

          // Options Pill Grid
          FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            ConfirmOptionChip(
              selected = wifiOnly,
              onClick = { wifiOnly = !wifiOnly },
              label = "Wi-Fi only",
              warnWhenSelected = true,
              modifier = Modifier.testTag("download_confirm_wifi_cb")
            )
            ConfirmOptionChip(
              selected = retryEnabled,
              onClick = { retryEnabled = !retryEnabled },
              label = "Auto-retry",
              modifier = Modifier.testTag("download_confirm_retry_cb")
            )
            ConfirmOptionChip(
              selected = useProxy,
              onClick = {
                useProxy = !useProxy
                if (useProxy) showAdvanceOptions = true
              },
              label = "Use proxy",
              modifier = Modifier.testTag("download_confirm_proxy_cb")
            )
            ConfirmOptionChip(
              selected = hiddenFile,
              onClick = { hiddenFile = !hiddenFile },
              label = "Hidden file",
              modifier = Modifier.testTag("download_confirm_hidden_cb")
            )
            ConfirmOptionChip(
              selected = useAdvancedMethod,
              onClick = { useAdvancedMethod = !useAdvancedMethod },
              label = if (useAdvancedMethod) "Multi-part (${partsCount}x)" else "Multi-part",
              modifier = Modifier.testTag("download_confirm_adv_method_cb")
            )
            ConfirmOptionChip(
              selected = showAdvanceOptions,
              onClick = { showAdvanceOptions = !showAdvanceOptions },
              label = "Advanced",
              modifier = Modifier.testTag("download_confirm_adv_opt_cb")
            )
          }

          AnimatedVisibility(
            visible = showAdvanceOptions,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
          ) {
            Surface(
              color = colors.raised,
              shape = RoundedCornerShape(12.dp),
              border = BorderStroke(1.dp, colors.border),
              modifier = Modifier.fillMaxWidth()
            ) {
              Column(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                if (useAdvancedMethod) {
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                  ) {
                    Text(
                      text = "Parts",
                      color = colors.textSecondary,
                      style = MaterialTheme.typography.labelSmall,
                      fontWeight = FontWeight.SemiBold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                      listOf(1, 4, 8, 16, 32).forEach { p ->
                        val sel = partsCount == p
                        Surface(
                          color = if (sel) colors.accent else colors.card,
                          shape = RoundedCornerShape(8.dp),
                          border = BorderStroke(1.dp, if (sel) colors.accent else colors.border),
                          modifier = Modifier.clickable { partsCount = p }
                        ) {
                          Text(
                            text = p.toString(),
                            color = if (sel) colors.onAccent else colors.textPrimary,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = SpaceMonoFontFamily, fontWeight = FontWeight.Bold),
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                          )
                        }
                      }
                    }
                  }
                }
                ConfirmInlineField(label = "Referer", value = referer, onValueChange = { referer = it })
                ConfirmInlineField(label = "User-Agent", value = userAgent, onValueChange = { userAgent = it })
                if (useProxy) {
                  ConfirmInlineField(
                    label = "Proxy (host:port)",
                    value = proxyAddress,
                    onValueChange = { proxyAddress = it }
                  )
                }
              }
            }
          }

          // System Download Manager Toggle Card
          Surface(
            color = if (useSystemDownloadManager) colors.warningSurface else colors.raised,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, if (useSystemDownloadManager) colors.warningBorder else colors.border),
            modifier =
              Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { useSystemDownloadManager = !useSystemDownloadManager }
                .testTag("download_confirm_sys_dm_cb")
          ) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
              Surface(
                color = if (useSystemDownloadManager) colors.warning else colors.card,
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, if (useSystemDownloadManager) colors.warning else colors.border),
                modifier = Modifier.size(18.dp)
              ) {
                if (useSystemDownloadManager) {
                  Box(contentAlignment = Alignment.Center) {
                    Icon(
                      imageVector = Icons.Default.Check,
                      contentDescription = null,
                      tint = colors.onAccent,
                      modifier = Modifier.size(13.dp)
                    )
                  }
                }
              }
              Text(
                text = "Use system download manager (UDM won't track progress)",
                color = if (useSystemDownloadManager) colors.warning else colors.textSecondary,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                maxLines = 2
              )
            }
          }
        }

        // Bottom Action Row matching app Buttons
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          TextButton(
            onClick = onDismiss,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.height(44.dp).testTag("download_confirm_cancel_btn")
          ) {
            Text(
              text = "Cancel",
              color = colors.textSecondary,
              fontWeight = FontWeight.SemiBold,
              fontSize = 14.sp
            )
          }

          OutlinedButton(
            onClick = {
              onConfirm(
                editableUrl,
                fileNameStem,
                fileExtension,
                savePath,
                wifiOnly,
                retryEnabled,
                useProxy,
                proxyAddress,
                hiddenFile,
                useAdvancedMethod,
                partsCount,
                useSystemDownloadManager,
                referer,
                userAgent,
                detectedMime,
                detectedBytes,
                false
              )
            },
            border = BorderStroke(1.dp, colors.border),
            colors = ButtonDefaults.outlinedButtonColors(containerColor = colors.raised),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 14.dp),
            modifier = Modifier.weight(1f).height(44.dp).testTag("download_confirm_add_btn")
          ) {
            Text(
              text = "Queue",
              color = colors.downloadActivity,
              fontWeight = FontWeight.SemiBold,
              fontSize = 14.sp
            )
          }

          Button(
            onClick = {
              onConfirm(
                editableUrl,
                fileNameStem,
                fileExtension,
                savePath,
                wifiOnly,
                retryEnabled,
                useProxy,
                proxyAddress,
                hiddenFile,
                useAdvancedMethod,
                partsCount,
                useSystemDownloadManager,
                referer,
                userAgent,
                detectedMime,
                detectedBytes,
                true
              )
            },
            colors =
              ButtonDefaults.buttonColors(
                containerColor = colors.accent,
                contentColor = colors.onAccent
              ),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            modifier = Modifier.weight(1.25f).height(44.dp).testTag("download_confirm_start_btn")
          ) {
            Icon(
              imageVector = Icons.Default.Download,
              contentDescription = null,
              modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
              text = "Start",
              fontWeight = FontWeight.Bold,
              fontSize = 14.sp
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ConfirmToolIconBtn(
  icon: ImageVector,
  contentDescription: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  val colors = LocalUdmColors.current
  IconButton(
    onClick = onClick,
    modifier = modifier.size(32.dp)
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = colors.textSecondary,
      modifier = Modifier.size(17.dp)
    )
  }
}

@Composable
private fun ConfirmOptionChip(
  selected: Boolean,
  onClick: () -> Unit,
  label: String,
  warnWhenSelected: Boolean = false,
  modifier: Modifier = Modifier
) {
  val colors = LocalUdmColors.current
  val bgColor =
    when {
      selected && warnWhenSelected -> colors.warningSurface
      selected -> colors.accentContainer
      else -> colors.raised
    }
  val borderColor =
    when {
      selected && warnWhenSelected -> colors.warningBorder
      selected -> colors.accent
      else -> colors.border
    }
  val textColor =
    when {
      selected && warnWhenSelected -> colors.warning
      selected -> colors.accent
      else -> colors.textSecondary
    }
  Surface(
    color = bgColor,
    shape = RoundedCornerShape(999.dp),
    border = BorderStroke(1.dp, borderColor),
    modifier = modifier.clip(RoundedCornerShape(999.dp)).clickable(onClick = onClick)
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
      if (selected) {
        Icon(
          imageVector = Icons.Default.Check,
          contentDescription = null,
          tint = textColor,
          modifier = Modifier.size(13.dp)
        )
      }
      Text(
        text = label,
        color = textColor,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
      )
    }
  }
}

@Composable
private fun ConfirmInlineField(
  label: String,
  value: String,
  onValueChange: (String) -> Unit
) {
  val colors = LocalUdmColors.current
  Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
    Text(label, color = colors.textSecondary, style = MaterialTheme.typography.labelSmall, fontSize = 10.sp)
    Surface(
      color = colors.card,
      shape = RoundedCornerShape(8.dp),
      border = BorderStroke(1.dp, colors.border),
      modifier = Modifier.fillMaxWidth()
    ) {
      BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodySmall.copy(color = colors.textPrimary, fontFamily = SpaceMonoFontFamily, fontSize = 11.sp),
        cursorBrush = SolidColor(colors.accent),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp)
      )
    }
  }
}
