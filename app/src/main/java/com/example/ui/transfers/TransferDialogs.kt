package com.example.ui.transfers

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.DownloadEntity
import com.example.engine.ChecksumHelper
import com.example.engine.ExtractedMediaFormat
import com.example.engine.FileChecksums
import com.example.engine.FormatUtils
import com.example.engine.TorrentFileEntry
import com.example.ui.theme.LocalUdmColors
import com.example.ui.theme.SpaceMonoFontFamily
import com.example.viewmodel.DuplicateResolution
import com.example.viewmodel.PendingDuplicateFileDialog
import com.example.viewmodel.PendingExtractionDialog
import com.example.viewmodel.PendingRelinkDialog
import com.example.viewmodel.PendingTorrentDialog
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

@Composable
fun AddLinkDialog(
  initialValue: String = "",
  onDismiss: () -> Unit,
  onSubmit: (String) -> Unit
) {
  val colors = LocalUdmColors.current
  var urlText by remember { mutableStateOf(initialValue) }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = colors.card,
    titleContentColor = colors.textPrimary,
    textContentColor = colors.textSecondary,
    title = {
      Text("Add a link", style = MaterialTheme.typography.titleLarge)
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          "Paste HTTP/HTTPS file link, video page URL, HLS (.m3u8), DASH (.mpd), or magnet URI.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary
        )
        OutlinedTextField(
          value = urlText,
          onValueChange = { urlText = it },
          placeholder = { Text("https://... or magnet:?xt=...", color = colors.textSecondary) },
          singleLine = false,
          maxLines = 4,
          colors =
            OutlinedTextFieldDefaults.colors(
              focusedBorderColor = colors.accent,
              unfocusedBorderColor = colors.border,
              focusedTextColor = colors.textPrimary,
              unfocusedTextColor = colors.textPrimary,
              cursorColor = colors.accent
            ),
          modifier = Modifier.fillMaxWidth().testTag("add_link_input")
        )
      }
    },
    confirmButton = {
      Button(
        onClick = { if (urlText.isNotBlank()) onSubmit(urlText) },
        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.testTag("add_link_confirm_button")
      ) {
        Text("Download", fontWeight = FontWeight.SemiBold)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text("Cancel", color = colors.textSecondary)
      }
    }
  )
}

@Composable
fun TorrentSelectionDialog(
  pending: PendingTorrentDialog,
  onDismiss: () -> Unit,
  onConfirm: (List<TorrentFileEntry>) -> Unit
) {
  val colors = LocalUdmColors.current
  val files = remember(pending) { mutableStateListOf(*pending.torrent.files.toTypedArray()) }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = colors.card,
    title = {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          pending.torrent.name,
          style = MaterialTheme.typography.titleMedium,
          color = colors.textPrimary,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis
        )
        if (pending.isDuplicate) {
          Text(
            "Already in your transfer list",
            style = MaterialTheme.typography.labelSmall,
            color = colors.warning
          )
        }
        Text(
          "Hash: ${pending.torrent.infoHash.take(12)}... • ${pending.torrent.trackers.size} trackers",
          style = MaterialTheme.typography.labelMedium,
          color = colors.textSecondary
        )
      }
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(
            onClick = {
              for (i in files.indices) files[i] = files[i].copy(selected = true)
            },
            border = BorderStroke(1.dp, colors.border),
            shape = RoundedCornerShape(8.dp)
          ) {
            Text("Select all", color = colors.textPrimary, fontSize = 12.sp)
          }
          OutlinedButton(
            onClick = {
              for (i in files.indices) files[i] = files[i].copy(selected = false)
            },
            border = BorderStroke(1.dp, colors.border),
            shape = RoundedCornerShape(8.dp)
          ) {
            Text("Deselect all", color = colors.textSecondary, fontSize = 12.sp)
          }
        }
        LazyColumn(
          flingBehavior = ScrollableDefaults.flingBehavior(),
          modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp)
        ) {
          itemsIndexed(files, key = { idx, e -> "${idx}_${e.path}" }, contentType = { _, _ -> "torrent_file" }) { idx, entry ->
            Row(
              modifier =
                Modifier.fillMaxWidth()
                  .clickable { files[idx] = entry.copy(selected = !entry.selected) }
                  .padding(vertical = 4.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Checkbox(
                checked = entry.selected,
                onCheckedChange = { files[idx] = entry.copy(selected = it) },
                colors = CheckboxDefaults.colors(checkedColor = colors.accent, checkmarkColor = colors.onAccent)
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  entry.path,
                  style = MaterialTheme.typography.bodySmall,
                  color = colors.textPrimary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis
                )
                Text(
                  FormatUtils.formatBytes(entry.sizeBytes),
                  style = MaterialTheme.typography.labelMedium,
                  color = colors.textSecondary
                )
              }
            }
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = { onConfirm(files.toList()) },
        enabled = files.any { it.selected },
        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
        shape = RoundedCornerShape(10.dp)
      ) {
        Text("Add (${files.count { it.selected }})", fontWeight = FontWeight.SemiBold)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel", color = colors.textSecondary) }
    }
  )
}

@Composable
fun ExtractionFormatsDialog(
  pending: PendingExtractionDialog,
  onDismiss: () -> Unit,
  onSelectFormat: (ExtractedMediaFormat) -> Unit
) {
  val colors = LocalUdmColors.current
  val res = pending.result
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = colors.card,
    title = {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        if (res.thumbnailUrl.isNotBlank()) {
          AsyncImage(
            model = res.thumbnailUrl,
            contentDescription = res.title,
            modifier = Modifier.size(44.dp)
          )
        }
        Text(
          res.title.ifBlank { "Detected Media" },
          style = MaterialTheme.typography.titleMedium,
          color = colors.textPrimary,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis
        )
      }
    },
    text = {
      if (res.formats.isEmpty()) {
        Text(
          res.errorMessage ?: "No downloadable formats found.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary
        )
      } else {
        LazyColumn(
          flingBehavior = ScrollableDefaults.flingBehavior(),
          modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          itemsIndexed(res.formats, key = { idx, fmt -> "${idx}_${fmt.url}" }, contentType = { _, _ -> "extracted_format" }) { _, fmt ->
            Row(
              modifier =
                Modifier.fillMaxWidth()
                  .drawBehind {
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
                  .clickable { onSelectFormat(fmt) }
                  .padding(12.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  fmt.label,
                  style = MaterialTheme.typography.bodyMedium,
                  color = colors.textPrimary,
                  fontWeight = FontWeight.Medium
                )
                Text(
                  fmt.mimeType,
                  style = MaterialTheme.typography.labelMedium,
                  color = colors.textSecondary
                )
              }
              Spacer(Modifier.width(8.dp))
              Text(
                fmt.quality,
                color = colors.accent,
                style = MaterialTheme.typography.labelMedium,
                modifier =
                  Modifier.drawBehind {
                      val r = 6.dp.toPx()
                      drawRoundRect(color = colors.accentContainer, cornerRadius = CornerRadius(r, r))
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
              )
            }
          }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) { Text("Close", color = colors.accent) }
    }
  )
}

@Composable
fun RefreshLinkDialog(
  item: DownloadEntity,
  onDismiss: () -> Unit,
  onConfirmNewUrl: (String) -> Unit
) {
  val colors = LocalUdmColors.current
  var newUrl by remember { mutableStateOf(item.url) }
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = colors.card,
    title = { Text("Refresh download link", color = colors.textPrimary) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          "Provide a fresh media or file URL for \"${item.title}\". Existing partial bytes will be verified before resuming.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary
        )
        OutlinedTextField(
          value = newUrl,
          onValueChange = { newUrl = it },
          maxLines = 3,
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
    },
    confirmButton = {
      Button(
        onClick = { if (newUrl.isNotBlank()) onConfirmNewUrl(newUrl.trim()) },
        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent)
      ) {
        Text("Probe & Relink")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel", color = colors.textSecondary) }
    }
  )
}

@Composable
fun RelinkConflictDialog(
  pending: PendingRelinkDialog,
  onDismiss: () -> Unit,
  onDecision: (keepProgress: Boolean) -> Unit
) {
  val colors = LocalUdmColors.current
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = colors.card,
    title = { Text("Verify replacement file", color = colors.textPrimary) },
    text = {
      Text(
        "The new URL reports ${FormatUtils.formatBytes(pending.newSize)} while the previous file was ${FormatUtils.formatBytes(pending.oldSize)}. Keep partial progress or restart cleanly?",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary
      )
    },
    confirmButton = {
      Button(
        onClick = { onDecision(false) },
        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent)
      ) {
        Text("Start over")
      }
    },
    dismissButton = {
      TextButton(onClick = { onDecision(true) }) {
        Text("Keep progress", color = colors.textPrimary)
      }
    }
  )
}

@Composable
fun RenameTransferDialog(
  item: DownloadEntity,
  onDismiss: () -> Unit,
  onConfirm: (String) -> Unit
) {
  val colors = LocalUdmColors.current
  var name by remember { mutableStateOf(item.title) }
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = colors.card,
    title = { Text("Rename file", color = colors.textPrimary) },
    text = {
      OutlinedTextField(
        value = name,
        onValueChange = { name = it },
        singleLine = true,
        colors =
          OutlinedTextFieldDefaults.colors(
            focusedBorderColor = colors.accent,
            unfocusedBorderColor = colors.border,
            focusedTextColor = colors.textPrimary,
            unfocusedTextColor = colors.textPrimary
          ),
        modifier = Modifier.fillMaxWidth()
      )
    },
    confirmButton = {
      Button(
        onClick = { if (name.isNotBlank()) onConfirm(name) },
        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent)
      ) { Text("Save") }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel", color = colors.textSecondary) }
    }
  )
}

@Composable
fun TransferPropertiesDialog(
  item: DownloadEntity,
  onDismiss: () -> Unit,
  onComputeChecksums: (suspend (DownloadEntity) -> FileChecksums?)? = null
) {
  val colors = LocalUdmColors.current
  val scope = rememberCoroutineScope()
  var computedChecksums by remember(item.id) {
    mutableStateOf(ChecksumHelper.readChecksumsFromMeta(item.metadataJson))
  }
  var isComputing by remember { mutableStateOf(false) }
  var expectedHashInput by remember { mutableStateOf("") }

  val verifyResult = remember(computedChecksums, expectedHashInput) {
    val current = computedChecksums
    val expected = expectedHashInput.trim()
    if (current == null || expected.isBlank()) null
    else ChecksumHelper.verifyChecksum(current, expected)
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = colors.card,
    modifier = Modifier.testTag("transfer_properties_dialog"),
    title = {
      Text(item.title, color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
    },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
      ) {
        PropRow("Status", item.status.label)
        PropRow("Kind", item.kind.name)
        PropRow("Size", FormatUtils.formatBytes(item.totalBytes))
        PropRow("Downloaded", FormatUtils.formatBytes(item.downloadedBytes))
        PropRow("MIME", item.mimeType)
        PropRow("Resumable", if (item.supportsRange) "Yes (Range)" else "No")
        PropRow("Parts", item.partsCount.toString())
        HorizontalDivider(color = colors.border, modifier = Modifier.padding(vertical = 4.dp))
        Text("URL", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
        Text(
          item.url,
          style = MaterialTheme.typography.labelMedium,
          color = colors.textPrimary,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis
        )
        if (item.filePath.isNotBlank()) {
          Text("Path", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
          Text(
            item.filePath,
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
          )
        }

        HorizontalDivider(color = colors.border, modifier = Modifier.padding(vertical = 4.dp))
        Text("Integrity & Checksums", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary, fontWeight = FontWeight.Bold)

        val currentSha = computedChecksums?.sha256.orEmpty()
        val currentMd5 = computedChecksums?.md5.orEmpty()

        if (currentSha.isNotBlank()) {
          PropRow("SHA-256", "${currentSha.take(12)}...${currentSha.takeLast(8)}")
        }
        if (currentMd5.isNotBlank()) {
          PropRow("MD5", currentMd5)
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          if (onComputeChecksums != null) {
            OutlinedButton(
              onClick = {
                if (!isComputing) {
                  isComputing = true
                  scope.launch {
                    val res = onComputeChecksums(item)
                    computedChecksums = res
                    isComputing = false
                  }
                }
              },
              border = BorderStroke(1.dp, colors.accent),
              shape = RoundedCornerShape(8.dp),
              modifier = Modifier.testTag("properties_compute_checksum_btn")
            ) {
              if (isComputing) {
                CircularProgressIndicator(
                  color = colors.accent,
                  strokeWidth = 2.dp,
                  modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("Computing...", color = colors.accent, fontSize = 12.sp)
              } else {
                Text(
                  if (computedChecksums == null) "Compute Checksum" else "Recompute Hash",
                  color = colors.accent,
                  fontSize = 12.sp
                )
              }
            }
          }
        }

        OutlinedTextField(
          value = expectedHashInput,
          onValueChange = { expectedHashInput = it },
          placeholder = { Text("Paste expected SHA-256 or MD5...", color = colors.textSecondary, fontSize = 12.sp) },
          singleLine = true,
          colors =
            OutlinedTextFieldDefaults.colors(
              focusedBorderColor = colors.accent,
              unfocusedBorderColor = colors.border,
              focusedTextColor = colors.textPrimary,
              unfocusedTextColor = colors.textPrimary
            ),
          modifier = Modifier.fillMaxWidth().testTag("properties_expected_hash_input")
        )

        if (verifyResult != null) {
          Row(
            modifier = Modifier.fillMaxWidth().testTag("properties_hash_verify_result"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            Icon(
              imageVector = if (verifyResult) Icons.Default.Check else Icons.Default.Close,
              contentDescription = null,
              tint = if (verifyResult) colors.success else colors.error,
              modifier = Modifier.size(16.dp)
            )
            Text(
              text = if (verifyResult) "Checksum matches" else "Checksum mismatch",
              color = if (verifyResult) colors.success else colors.error,
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.Bold
            )
          }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) { Text("Close", color = colors.accent) }
    }
  )
}

@Composable
fun BatchRemoveTransfersConfirmDialog(
  items: List<DownloadEntity>,
  onDismiss: () -> Unit,
  onConfirm: (deleteFiles: Boolean) -> Unit
) {
  val colors = LocalUdmColors.current
  val hasFilesOnDisk = items.any { it.filePath.isNotBlank() }
  var deleteFiles by remember(items) { mutableStateOf(false) }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = colors.card,
    modifier = Modifier.testTag("batch_remove_dialog"),
    title = {
      Text(
        text = "Remove ${items.size} transfer(s)?",
        color = colors.textPrimary
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          text = "Remove the selected ${items.size} transfer(s) from the list?",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary
        )
        if (hasFilesOnDisk) {
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .clickable { deleteFiles = !deleteFiles }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Checkbox(
              checked = deleteFiles,
              onCheckedChange = { deleteFiles = it },
              colors =
                CheckboxDefaults.colors(
                  checkedColor = colors.error,
                  checkmarkColor = colors.onAccent
                ),
              modifier = Modifier.testTag("batch_remove_delete_checkbox")
            )
            Text(
              text = "Also delete downloaded files from storage",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textPrimary
            )
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = { onConfirm(deleteFiles) },
        colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.textPrimary),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.testTag("batch_remove_confirm_button")
      ) {
        Text(if (deleteFiles) "Delete & Remove" else "Remove", fontWeight = FontWeight.SemiBold)
      }
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        modifier = Modifier.testTag("batch_remove_cancel_button")
      ) {
        Text("Cancel", color = colors.textSecondary)
      }
    }
  )
}

@Composable
fun DuplicateFileConfirmDialog(
  pending: PendingDuplicateFileDialog,
  onDismiss: () -> Unit,
  onOpenExisting: () -> Unit,
  onOverwrite: () -> Unit,
  onKeepBoth: () -> Unit
) {
  val colors = LocalUdmColors.current
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = colors.card,
    modifier = Modifier.testTag("duplicate_file_dialog"),
    title = {
      Text("File already exists", color = colors.textPrimary, style = MaterialTheme.typography.titleMedium)
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = "\"${pending.draftEntity.title}\" already exists on your device storage.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary
        )
        Text(
          text = "Choose whether to open the existing file, overwrite it, or keep both copies.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary
        )
      }
    },
    confirmButton = {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
      ) {
        Button(
          onClick = onKeepBoth,
          colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier.fillMaxWidth().testTag("duplicate_keep_both_btn")
        ) {
          Text("Keep both (rename)", fontWeight = FontWeight.SemiBold)
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          OutlinedButton(
            onClick = onOpenExisting,
            border = BorderStroke(1.dp, colors.border),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.weight(1f).testTag("duplicate_open_existing_btn")
          ) {
            Text("Open existing", color = colors.textPrimary, fontSize = 13.sp)
          }
          Button(
            onClick = onOverwrite,
            colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.textPrimary),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.weight(1f).testTag("duplicate_overwrite_btn")
          ) {
            Text("Overwrite", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
          }
        }
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.testTag("duplicate_cancel_btn")) {
        Text("Cancel", color = colors.textSecondary)
      }
    }
  )
}

@Composable
fun RemoveTransferConfirmDialog(
  item: DownloadEntity,
  initialDeleteFile: Boolean,
  onDismiss: () -> Unit,
  onConfirm: (deleteFile: Boolean) -> Unit
) {
  val colors = LocalUdmColors.current
  val hasFileOnDisk = item.filePath.isNotBlank()
  var deleteFile by remember(item.id, initialDeleteFile) {
    mutableStateOf(initialDeleteFile && hasFileOnDisk)
  }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = colors.card,
    modifier = Modifier.testTag("remove_transfer_dialog"),
    title = {
      Text(
        text = if (item.status.isCompleted) "Remove download?" else "Cancel & remove transfer?",
        color = colors.textPrimary
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          text =
            if (item.status.isCompleted) {
              "Remove \"${item.title}\" from the transfer list?"
            } else {
              "Stop \"${item.title}\" and remove it from the transfer list?"
            },
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary
        )
        if (hasFileOnDisk) {
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .clickable { deleteFile = !deleteFile }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Checkbox(
              checked = deleteFile,
              onCheckedChange = { deleteFile = it },
              colors =
                CheckboxDefaults.colors(
                  checkedColor = colors.error,
                  checkmarkColor = colors.onAccent
                ),
              modifier = Modifier.testTag("remove_transfer_delete_checkbox")
            )
            Text(
              text =
                if (item.status.isCompleted) "Also delete file from storage"
                else "Also delete partial file",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textPrimary
            )
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = { onConfirm(deleteFile) },
        colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.textPrimary),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.testTag("remove_transfer_confirm_button")
      ) {
        Text(if (deleteFile) "Delete & Remove" else "Remove", fontWeight = FontWeight.SemiBold)
      }
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        modifier = Modifier.testTag("remove_transfer_cancel_button")
      ) {
        Text("Cancel", color = colors.textSecondary)
      }
    }
  )
}

@Composable
private fun PropRow(label: String, value: String) {
  val colors = LocalUdmColors.current
  Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    Text(label, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
    Text(
      value,
      style = MaterialTheme.typography.labelMedium.copy(fontFamily = SpaceMonoFontFamily),
      color = colors.textPrimary
    )
  }
}
