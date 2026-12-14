package com.example.ui.transfers

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.DownloadEntity
import com.example.data.TransferKind
import com.example.data.TransferLayoutStyle
import com.example.data.TransferStatus
import com.example.engine.FormatUtils
import com.example.engine.TransferLiveProgress
import com.example.ui.icons.UdmPixelIcons
import com.example.ui.theme.LocalUdmColors
import com.example.ui.theme.SpaceMonoFontFamily
import kotlinx.coroutines.flow.Flow

@Stable
internal class TransferItemCallbacks(
  val onTogglePauseResume: (DownloadEntity) -> Unit,
  val onOpen: (DownloadEntity) -> Unit,
  val onShare: (DownloadEntity) -> Unit,
  val onOpenFolder: (DownloadEntity) -> Unit,
  val onRedownload: (DownloadEntity) -> Unit,
  val onRefreshLink: (DownloadEntity) -> Unit,
  val onRename: (DownloadEntity) -> Unit,
  val onCopyLink: (DownloadEntity) -> Unit,
  val onCopyLinkAndName: (DownloadEntity) -> Unit,
  val onProperties: (DownloadEntity) -> Unit,
  val onRemoveRequest: (DownloadEntity, Boolean) -> Unit
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TransferCard(
  item: DownloadEntity,
  liveProgressFlow: Flow<TransferLiveProgress?>,
  layoutStyle: TransferLayoutStyle,
  nameLines: Int,
  showFileTypeIcon: Boolean,
  isSelected: Boolean = false,
  inSelectionMode: Boolean = false,
  onToggleSelect: () -> Unit = {},
  callbacks: TransferItemCallbacks,
  modifier: Modifier = Modifier
) {
  val colors = LocalUdmColors.current
  var menuExpanded by remember { mutableStateOf(false) }
  val live by liveProgressFlow.collectAsStateWithLifecycle(initialValue = null)

  val sourceHost =
    remember(item.sourcePageUrl, item.url) {
      runCatching { Uri.parse(item.sourcePageUrl.ifBlank { item.url }).host.orEmpty() }.getOrDefault("")
    }

  Column(
    modifier =
      modifier.fillMaxWidth()
        .drawWithCache {
          val r = 14.dp.toPx()
          val cr = CornerRadius(r, r)
          val stroke = if (isSelected) 1.5.dp.toPx() else 1.dp.toPx()
          val half = stroke / 2f
          val borderStroke = Stroke(stroke)
          val cardColor = if (isSelected) colors.accent.copy(alpha = 0.12f) else colors.card
          val borderColor = if (isSelected) colors.accent else colors.border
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
        .combinedClickable(
          onClick = {
            if (inSelectionMode) {
              onToggleSelect()
            } else if (item.status.isCompleted) {
              callbacks.onOpen(item)
            } else {
              callbacks.onTogglePauseResume(item)
            }
          },
          onLongClick = {
            onToggleSelect()
          }
        )
        .padding(if (layoutStyle == TransferLayoutStyle.MINIMAL) 11.dp else 14.dp)
        .testTag("transfer_item_${item.id}")
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically
    ) {
      if (inSelectionMode) {
        Checkbox(
          checked = isSelected,
          onCheckedChange = { onToggleSelect() },
          colors =
            CheckboxDefaults.colors(
              checkedColor = colors.accent,
              checkmarkColor = colors.onAccent
            ),
          modifier = Modifier.testTag("transfer_select_checkbox_${item.id}")
        )
        Spacer(Modifier.width(6.dp))
      }
      if (showFileTypeIcon) {
        val kindIcon =
          when (item.kind) {
            TransferKind.VIDEO, TransferKind.HLS, TransferKind.DASH -> Icons.Default.VideoFile
            TransferKind.AUDIO -> Icons.Default.AudioFile
            TransferKind.TORRENT -> UdmPixelIcons.TorrentFile
            TransferKind.DIRECT -> UdmPixelIcons.DownloadArrow
          }
        Box(
          modifier =
            Modifier.size(32.dp)
              .drawWithCache {
                val r = 8.dp.toPx()
                val cr = CornerRadius(r, r)
                val stroke = 1.dp.toPx()
                val half = stroke / 2f
                val borderStroke = Stroke(stroke)
                val raisedColor = colors.raised
                val borderColor = colors.border
                onDrawBehind {
                  drawRoundRect(color = raisedColor, cornerRadius = cr)
                  drawRoundRect(
                    color = borderColor,
                    topLeft = Offset(half, half),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = cr,
                    style = borderStroke
                  )
                }
              },
          contentAlignment = Alignment.Center
        ) {
          Icon(kindIcon, contentDescription = null, tint = colors.downloadActivity, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(10.dp))
      }

      Column(modifier = Modifier.weight(1f)) {
        Text(
          item.title,
          style = MaterialTheme.typography.titleSmall,
          color = colors.textPrimary,
          maxLines = if (nameLines >= 100) Int.MAX_VALUE else nameLines.coerceIn(1, 3),
          overflow = TextOverflow.Ellipsis,
          fontWeight = FontWeight.SemiBold
        )
        if (layoutStyle == TransferLayoutStyle.DETAILED && sourceHost.isNotBlank()) {
          Spacer(Modifier.height(2.dp))
          Text(
            "$sourceHost · ${item.kind.name} · ${item.partsCount} parts",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }
      }

      if (!item.status.isCompleted) {
        TransferPauseResumeButton(
          item = item,
          live = live,
          onTogglePauseResume = { callbacks.onTogglePauseResume(item) }
        )
      }

      Box {
        IconButton(
          onClick = { menuExpanded = true },
          modifier = Modifier.size(44.dp).testTag("transfer_more_button_${item.id}")
        ) {
          Icon(Icons.Default.MoreVert, contentDescription = "More actions", tint = colors.textSecondary)
        }
        if (menuExpanded) {
          DropdownMenu(
            expanded = true,
            onDismissRequest = { menuExpanded = false },
            containerColor = colors.raised
          ) {
            if (item.status.isCompleted) {
              DropdownMenuItem(text = { Text("Open", color = colors.textPrimary) }, onClick = { menuExpanded = false; callbacks.onOpen(item) })
              DropdownMenuItem(text = { Text("Share", color = colors.textPrimary) }, onClick = { menuExpanded = false; callbacks.onShare(item) })
              DropdownMenuItem(text = { Text("Open folder", color = colors.textPrimary) }, onClick = { menuExpanded = false; callbacks.onOpenFolder(item) })
              DropdownMenuItem(text = { Text("Redownload", color = colors.textPrimary) }, onClick = { menuExpanded = false; callbacks.onRedownload(item) })
              DropdownMenuItem(text = { Text("Redownload with additional options", color = colors.textPrimary) }, onClick = { menuExpanded = false; callbacks.onRefreshLink(item) })
              DropdownMenuItem(text = { Text("Copy download link", color = colors.textPrimary) }, onClick = { menuExpanded = false; callbacks.onCopyLink(item) })
              DropdownMenuItem(text = { Text("Copy/Move/Rename file(s)", color = colors.textPrimary) }, onClick = { menuExpanded = false; callbacks.onRename(item) })
              DropdownMenuItem(text = { Text("Properties", color = colors.textPrimary) }, onClick = { menuExpanded = false; callbacks.onProperties(item) })
              DropdownMenuItem(
                text = { Text("Remove", color = colors.error) },
                onClick = { menuExpanded = false; callbacks.onRemoveRequest(item, false) },
                modifier = Modifier.testTag("transfer_menu_remove_${item.id}")
              )
              DropdownMenuItem(
                text = { Text("Delete file & remove", color = colors.error) },
                onClick = { menuExpanded = false; callbacks.onRemoveRequest(item, true) },
                modifier = Modifier.testTag("transfer_menu_delete_remove_${item.id}")
              )
            } else {
              DropdownMenuItem(
                text = { Text(if (item.status.isActive) "Pause" else "Resume", color = colors.accent) },
                enabled = item.status != TransferStatus.PAUSING,
                onClick = { menuExpanded = false; callbacks.onTogglePauseResume(item) }
              )
              DropdownMenuItem(text = { Text("Restart", color = colors.textPrimary) }, onClick = { menuExpanded = false; callbacks.onRedownload(item) })
              DropdownMenuItem(text = { Text("Refresh link", color = colors.textPrimary) }, onClick = { menuExpanded = false; callbacks.onRefreshLink(item) })
              DropdownMenuItem(text = { Text("Copy download link", color = colors.textPrimary) }, onClick = { menuExpanded = false; callbacks.onCopyLink(item) })
              DropdownMenuItem(text = { Text("Copy link + file name", color = colors.textPrimary) }, onClick = { menuExpanded = false; callbacks.onCopyLinkAndName(item) })
              DropdownMenuItem(text = { Text("Rename file", color = colors.textPrimary) }, onClick = { menuExpanded = false; callbacks.onRename(item) })
              DropdownMenuItem(text = { Text("Properties", color = colors.textPrimary) }, onClick = { menuExpanded = false; callbacks.onProperties(item) })
              DropdownMenuItem(
                text = { Text("Remove", color = colors.error) },
                onClick = { menuExpanded = false; callbacks.onRemoveRequest(item, false) },
                modifier = Modifier.testTag("transfer_menu_remove_${item.id}")
              )
              DropdownMenuItem(
                text = { Text("Delete file & remove", color = colors.error) },
                onClick = { menuExpanded = false; callbacks.onRemoveRequest(item, true) },
                modifier = Modifier.testTag("transfer_menu_delete_remove_${item.id}")
              )
            }
          }
        }
      }
    }

    Spacer(Modifier.height(8.dp))
    TransferLiveProgressSection(
      item = item,
      live = live,
      layoutStyle = layoutStyle
    )
  }
}

@Composable
private fun TransferPauseResumeButton(
  item: DownloadEntity,
  live: TransferLiveProgress?,
  onTogglePauseResume: () -> Unit
) {
  val colors = LocalUdmColors.current
  val effectiveStatus = live?.status ?: item.status
  if (!effectiveStatus.isCompleted) {
    IconButton(
      onClick = onTogglePauseResume,
      enabled = effectiveStatus != TransferStatus.PAUSING,
      modifier = Modifier.size(44.dp).testTag("transfer_pause_resume_${item.id}")
    ) {
      Icon(
        imageVector = if (effectiveStatus.isActive) Icons.Default.Pause else Icons.Default.PlayArrow,
        contentDescription = if (effectiveStatus.isActive) "Pause" else "Resume",
        tint = if (effectiveStatus.isActive) colors.downloadActivity else colors.accent
      )
    }
  }
}

@Composable
private fun TransferLiveProgressSection(
  item: DownloadEntity,
  live: TransferLiveProgress?,
  layoutStyle: TransferLayoutStyle
) {
  val colors = LocalUdmColors.current

  val effectiveStatus = live?.status ?: item.status
  val effectiveDownloaded = live?.downloadedBytes ?: item.downloadedBytes
  val effectiveTotal = live?.totalBytes ?: item.totalBytes
  val effectiveSpeed = live?.speedBytesPerSec ?: item.speedBytesPerSec
  val effectiveEta = live?.etaSeconds ?: item.etaSeconds

  val progress =
    if (effectiveTotal > 0L) (effectiveDownloaded.toFloat() / effectiveTotal.toFloat()).coerceIn(0f, 1f)
    else if (effectiveStatus.isCompleted) 1f else 0f
  val pctInt = (progress * 100f).toInt()

  val barColor =
    when {
      effectiveStatus.isCompleted -> colors.success
      effectiveStatus == TransferStatus.ERROR || effectiveStatus == TransferStatus.NEEDS_LINK -> colors.error
      effectiveStatus == TransferStatus.PAUSED || effectiveStatus == TransferStatus.PAUSING -> colors.textSecondary
      else -> colors.downloadActivity
    }

  val statusLine =
    when {
      effectiveStatus.isCompleted ->
        "${FormatUtils.formatBytes(effectiveTotal.coerceAtLeast(effectiveDownloaded))} • ${effectiveStatus.label}"
      effectiveStatus == TransferStatus.ERROR || effectiveStatus == TransferStatus.NEEDS_LINK ->
        "${effectiveStatus.label}: ${item.errorMessage.ifBlank { "Tap menu to retry or refresh link" }}"
      effectiveStatus == TransferStatus.DOWNLOADING ->
        "${FormatUtils.formatBytes(effectiveDownloaded)} / ${FormatUtils.formatBytes(effectiveTotal)} ($pctInt%) • ${FormatUtils.formatSpeed(effectiveSpeed)} • ${FormatUtils.formatEta(effectiveEta)}"
      else ->
        "${effectiveStatus.label} • ${FormatUtils.formatBytes(effectiveDownloaded)} / ${FormatUtils.formatBytes(effectiveTotal)}"
    }

  if (effectiveStatus == TransferStatus.RESOLVING ||
    (effectiveStatus == TransferStatus.DOWNLOADING && effectiveTotal <= 0L)) {
    LinearProgressIndicator(
      color = barColor,
      trackColor = colors.raised,
      modifier = Modifier.fillMaxWidth().height(4.dp)
    )
  } else {
    val trackColor = colors.raised
    Box(
      modifier =
        Modifier.fillMaxWidth()
          .height(4.dp)
          .drawWithCache {
            val cr = CornerRadius(size.height / 2f, size.height / 2f)
            onDrawBehind {
              drawRoundRect(color = trackColor, cornerRadius = cr)
              if (progress > 0f) {
                drawRoundRect(
                  color = barColor,
                  size = Size(size.width * progress, size.height),
                  cornerRadius = cr
                )
              }
            }
          }
    )
  }
  if (layoutStyle != TransferLayoutStyle.MINIMAL || effectiveStatus == TransferStatus.ERROR) {
    Spacer(Modifier.height(7.dp))
    Text(
      statusLine,
      style = MaterialTheme.typography.labelMedium.copy(fontFamily = SpaceMonoFontFamily),
      color = if (effectiveStatus == TransferStatus.ERROR) colors.error else colors.textSecondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
  }
}
