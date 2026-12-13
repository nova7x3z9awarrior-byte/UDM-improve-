package com.example.ui.browser

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.BookmarkEntity
import com.example.data.HistoryEntity
import com.example.data.SavedCredentialEntity
import com.example.data.SecureCrypto
import com.example.engine.DetectedMediaItem
import com.example.engine.FormatUtils
import com.example.engine.MediaSniffer
import com.example.ui.icons.UdmPixelIcons
import com.example.ui.theme.LocalUdmColors
import com.example.ui.theme.SpaceMonoFontFamily

enum class ContextTargetType {
  LINK,
  IMAGE,
  LINK_IMAGE,
  VIDEO,
  AUDIO
}

data class WebViewContextTarget(
  val type: ContextTargetType,
  val linkUrl: String = "",
  val mediaUrl: String = "",
  val title: String = ""
) {
  val primaryUrl: String
    get() = linkUrl.ifBlank { mediaUrl }
}

@Composable
fun BookmarksDialog(
  bookmarks: List<BookmarkEntity>,
  currentUrl: String,
  currentTitle: String,
  onDismiss: () -> Unit,
  onOpenBookmark: (String) -> Unit,
  onAddCurrent: () -> Unit,
  onRemove: (Long) -> Unit
) {
  val colors = LocalUdmColors.current
  var query by remember { mutableStateOf("") }
  val filtered =
    remember(bookmarks, query) {
      if (query.isBlank()) bookmarks
      else bookmarks.filter { it.title.contains(query, true) || it.url.contains(query, true) }
    }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = colors.card,
    title = {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text("Bookmarks", color = colors.textPrimary)
        if (currentUrl.isNotBlank()) {
          TextButton(onClick = onAddCurrent) {
            Text("+ Bookmark current", color = colors.accent)
          }
        }
      }
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = query,
          onValueChange = { query = it },
          placeholder = { Text("Search bookmarks...", color = colors.textSecondary) },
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
        if (filtered.isEmpty()) {
          Text("No bookmarks saved.", color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        } else {
          LazyColumn(
            state = rememberLazyListState(),
            flingBehavior = ScrollableDefaults.flingBehavior(),
            modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            items(filtered, key = { it.id }, contentType = { "bookmark_item" }) { bm ->
              Row(
                modifier =
                  Modifier.fillMaxWidth()
                    .animateItem(placementSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow))
                    .drawWithCache {
                      val r = 10.dp.toPx()
                      val cr = CornerRadius(r, r)
                      val stroke = 1.dp.toPx()
                      val strokeStyle = Stroke(stroke)
                      val topLeft = Offset(stroke / 2f, stroke / 2f)
                      val borderSize = Size(size.width - stroke, size.height - stroke)
                      val bgColor = colors.raised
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
                    .clickable { onOpenBookmark(bm.url); onDismiss() }
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(bm.title, color = colors.textPrimary, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                  Text(bm.url, color = colors.textSecondary, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { onRemove(bm.id) }, modifier = Modifier.size(36.dp)) {
                  Icon(Icons.Default.Delete, contentDescription = "Delete bookmark", tint = colors.error, modifier = Modifier.size(18.dp))
                }
              }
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
fun HistoryDialog(
  history: List<HistoryEntity>,
  onDismiss: () -> Unit,
  onOpenUrl: (String) -> Unit,
  onDeleteItem: (Long) -> Unit,
  onClearAll: () -> Unit
) {
  val colors = LocalUdmColors.current
  var query by remember { mutableStateOf("") }
  val filtered =
    remember(history, query) {
      if (query.isBlank()) history
      else history.filter { it.title.contains(query, true) || it.url.contains(query, true) }
    }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = colors.card,
    title = {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text("History", color = colors.textPrimary)
        if (history.isNotEmpty()) {
          TextButton(onClick = onClearAll) { Text("Clear all", color = colors.error) }
        }
      }
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = query,
          onValueChange = { query = it },
          placeholder = { Text("Search history...", color = colors.textSecondary) },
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
        if (filtered.isEmpty()) {
          Text("No browsing history.", color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        } else {
          LazyColumn(
            state = rememberLazyListState(),
            flingBehavior = ScrollableDefaults.flingBehavior(),
            modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            items(filtered, key = { it.id }, contentType = { "history_item" }) { item ->
              Row(
                modifier =
                  Modifier.fillMaxWidth()
                    .animateItem(placementSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow))
                    .drawWithCache {
                      val r = 10.dp.toPx()
                      val cr = CornerRadius(r, r)
                      val stroke = 1.dp.toPx()
                      val strokeStyle = Stroke(stroke)
                      val topLeft = Offset(stroke / 2f, stroke / 2f)
                      val borderSize = Size(size.width - stroke, size.height - stroke)
                      val bgColor = colors.raised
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
                    .clickable { onOpenUrl(item.url); onDismiss() }
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(item.title, color = colors.textPrimary, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                  Text(item.url, color = colors.textSecondary, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { onDeleteItem(item.id) }, modifier = Modifier.size(36.dp)) {
                  Icon(Icons.Default.Delete, contentDescription = "Remove", tint = colors.textSecondary, modifier = Modifier.size(18.dp))
                }
              }
            }
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Close", color = colors.accent) } }
  )
}

@Composable
fun PasswordManagerDialog(
  credentials: List<SavedCredentialEntity>,
  currentHost: String,
  onDismiss: () -> Unit,
  onSaveCredential: (host: String, username: String, passwordPlain: String) -> Unit,
  onDeleteCredential: (Long) -> Unit,
  onCopyPassword: (String) -> Unit
) {
  val colors = LocalUdmColors.current
  var host by remember { mutableStateOf(currentHost) }
  var username by remember { mutableStateOf("") }
  var password by remember { mutableStateOf("") }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = colors.card,
    title = { Text("Password Manager (Keystore AES-256)", color = colors.textPrimary) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = host,
          onValueChange = { host = it },
          label = { Text("Website host", color = colors.textSecondary) },
          singleLine = true,
          colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = colors.accent, unfocusedBorderColor = colors.border, focusedTextColor = colors.textPrimary, unfocusedTextColor = colors.textPrimary),
          modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
          value = username,
          onValueChange = { username = it },
          label = { Text("Username / Email", color = colors.textSecondary) },
          singleLine = true,
          colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = colors.accent, unfocusedBorderColor = colors.border, focusedTextColor = colors.textPrimary, unfocusedTextColor = colors.textPrimary),
          modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
          value = password,
          onValueChange = { password = it },
          label = { Text("Password", color = colors.textSecondary) },
          visualTransformation = PasswordVisualTransformation(),
          singleLine = true,
          colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = colors.accent, unfocusedBorderColor = colors.border, focusedTextColor = colors.textPrimary, unfocusedTextColor = colors.textPrimary),
          modifier = Modifier.fillMaxWidth()
        )
        Button(
          onClick = {
            if (host.isNotBlank() && username.isNotBlank() && password.isNotBlank()) {
              onSaveCredential(host, username, password)
              username = ""; password = ""
            }
          },
          colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
          modifier = Modifier.fillMaxWidth()
        ) {
          Text("Encrypt & Save", fontWeight = FontWeight.SemiBold)
        }
        LazyColumn(
          state = rememberLazyListState(),
          flingBehavior = ScrollableDefaults.flingBehavior(),
          modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          items(credentials, key = { it.id }, contentType = { "credential_item" }) { cred ->
            Row(
              modifier =
                Modifier.fillMaxWidth()
                  .animateItem(placementSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow))
                  .drawWithCache {
                    val r = 10.dp.toPx()
                    val cr = CornerRadius(r, r)
                    val stroke = 1.dp.toPx()
                    val strokeStyle = Stroke(stroke)
                    val topLeft = Offset(stroke / 2f, stroke / 2f)
                    val borderSize = Size(size.width - stroke, size.height - stroke)
                    val bgColor = colors.raised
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
                  .padding(10.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(cred.host, color = colors.textPrimary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text(cred.username, color = colors.textSecondary, style = MaterialTheme.typography.labelSmall)
              }
              TextButton(onClick = { onCopyPassword(SecureCrypto.decrypt(cred.encryptedPassword)) }) {
                Text("Copy", color = colors.accent)
              }
              IconButton(onClick = { onDeleteCredential(cred.id) }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = colors.error, modifier = Modifier.size(18.dp))
              }
            }
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Close", color = colors.accent) } }
  )
}

@Composable
fun WebViewContextMenuDialog(
  target: WebViewContextTarget,
  onDismiss: () -> Unit,
  onOpenNewTab: (String) -> Unit,
  onOpenBackgroundTab: (String) -> Unit,
  onCopyLink: (String) -> Unit,
  onDownloadUrl: (String, String) -> Unit,
  onShareLink: (String) -> Unit
) {
  val colors = LocalUdmColors.current
  val displayUrl = target.primaryUrl

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false)
  ) {
    val menuEntrance = remember { Animatable(0.94f) }
    LaunchedEffect(Unit) {
      menuEntrance.animateTo(
        1f,
        spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium)
      )
    }
    Surface(
      color = colors.card,
      shape = RoundedCornerShape(22.dp),
      border = BorderStroke(1.dp, colors.border),
      modifier =
        Modifier.fillMaxWidth()
          .padding(horizontal = 16.dp)
          .widthIn(max = 460.dp)
          .graphicsLayer {
            val s = menuEntrance.value
            scaleX = s
            scaleY = s
            alpha = ((s - 0.90f) / 0.10f).coerceIn(0f, 1f)
          }
          .testTag("webview_context_menu_dialog")
    ) {
      Column(modifier = Modifier.padding(vertical = 18.dp, horizontal = 18.dp)) {
        Text(
          text = displayUrl,
          color = colors.textPrimary,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis
        )

        Spacer(Modifier.height(14.dp))

        when (target.type) {
          ContextTargetType.LINK,
          ContextTargetType.LINK_IMAGE -> {
            ContextMenuOptionRow(Icons.Default.Add, "Open in new tab", "ctx_open_new_tab") {
              onOpenNewTab(target.linkUrl)
              onDismiss()
            }
            ContextMenuOptionRow(Icons.AutoMirrored.Filled.OpenInNew, "Open in background tab", "ctx_open_bg_tab") {
              onOpenBackgroundTab(target.linkUrl)
              onDismiss()
            }
            ContextMenuOptionRow(Icons.Default.ContentCopy, "Copy link", "ctx_copy_link") {
              onCopyLink(target.linkUrl)
              onDismiss()
            }
            ContextMenuOptionRow(Icons.Default.Download, "Download link", "ctx_download_link") {
              onDownloadUrl(target.linkUrl, "application/octet-stream")
              onDismiss()
            }
            ContextMenuOptionRow(Icons.Default.Share, "Share link", "ctx_share_link") {
              onShareLink(target.linkUrl)
              onDismiss()
            }
            if (target.type == ContextTargetType.LINK_IMAGE && target.mediaUrl.isNotBlank()) {
              ContextMenuOptionRow(Icons.Default.Download, "Download image", "ctx_download_image") {
                onDownloadUrl(target.mediaUrl, "image/jpeg")
                onDismiss()
              }
            }
          }

          ContextTargetType.IMAGE -> {
            ContextMenuOptionRow(Icons.Default.Add, "Open image in new tab", "ctx_open_new_tab") {
              onOpenNewTab(target.mediaUrl)
              onDismiss()
            }
            ContextMenuOptionRow(Icons.Default.Download, "Download image", "ctx_download_image") {
              onDownloadUrl(target.mediaUrl, "image/jpeg")
              onDismiss()
            }
            ContextMenuOptionRow(Icons.Default.ContentCopy, "Copy image link", "ctx_copy_link") {
              onCopyLink(target.mediaUrl)
              onDismiss()
            }
            ContextMenuOptionRow(Icons.Default.Share, "Share image link", "ctx_share_link") {
              onShareLink(target.mediaUrl)
              onDismiss()
            }
          }

          ContextTargetType.VIDEO -> {
            ContextMenuOptionRow(Icons.Default.Download, "Download video", "ctx_download_video") {
              onDownloadUrl(target.mediaUrl, "video/mp4")
              onDismiss()
            }
            ContextMenuOptionRow(Icons.Default.Add, "Open video in new tab", "ctx_open_new_tab") {
              onOpenNewTab(target.mediaUrl)
              onDismiss()
            }
            ContextMenuOptionRow(Icons.Default.ContentCopy, "Copy video link", "ctx_copy_link") {
              onCopyLink(target.mediaUrl)
              onDismiss()
            }
            ContextMenuOptionRow(Icons.Default.Share, "Share video link", "ctx_share_link") {
              onShareLink(target.mediaUrl)
              onDismiss()
            }
          }

          ContextTargetType.AUDIO -> {
            ContextMenuOptionRow(Icons.Default.Download, "Download audio", "ctx_download_audio") {
              onDownloadUrl(target.mediaUrl, "audio/mpeg")
              onDismiss()
            }
            ContextMenuOptionRow(Icons.Default.Add, "Open audio in new tab", "ctx_open_new_tab") {
              onOpenNewTab(target.mediaUrl)
              onDismiss()
            }
            ContextMenuOptionRow(Icons.Default.ContentCopy, "Copy audio link", "ctx_copy_link") {
              onCopyLink(target.mediaUrl)
              onDismiss()
            }
            ContextMenuOptionRow(Icons.Default.Share, "Share audio link", "ctx_share_link") {
              onShareLink(target.mediaUrl)
              onDismiss()
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ContextMenuOptionRow(
  icon: ImageVector,
  label: String,
  tag: String,
  onClick: () -> Unit
) {
  val colors = LocalUdmColors.current
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clickable(onClick = onClick)
        .padding(vertical = 8.dp, horizontal = 4.dp)
        .testTag(tag),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Box(
      modifier =
        Modifier.size(38.dp).drawWithCache {
          val r = 10.dp.toPx()
          val cr = CornerRadius(r, r)
          val stroke = 1.dp.toPx()
          val strokeStyle = Stroke(stroke)
          val topLeft = Offset(stroke / 2f, stroke / 2f)
          val borderSize = Size(size.width - stroke, size.height - stroke)
          val bgColor = colors.raised
          val borderColor = colors.border.copy(alpha = 0.7f)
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
        },
      contentAlignment = Alignment.Center
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = colors.textSecondary,
        modifier = Modifier.size(19.dp)
      )
    }
    Spacer(Modifier.width(14.dp))
    Text(
      text = label,
      color = colors.textPrimary,
      style = MaterialTheme.typography.bodyLarge,
      fontSize = 15.sp,
      modifier = Modifier.weight(1f)
    )
    Icon(
      imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
      contentDescription = null,
      tint = colors.textSecondary,
      modifier = Modifier.size(18.dp)
    )
  }
}

@Composable
fun DetectedMediaDownloadsDialog(
  mediaItems: List<DetectedMediaItem>,
  defaultFilesFilter: String = "Video",
  hideSmallFiles: Boolean = true,
  minDetectedMediaSizeKb: Int = 1024,
  isScanning: Boolean,
  canScan: Boolean,
  onToggleHideSmallFiles: (Boolean) -> Unit = {},
  onDismissItem: (DetectedMediaItem) -> Unit = {},
  onClearAll: () -> Unit = {},
  onRescan: () -> Unit,
  onDismiss: () -> Unit,
  onDownloadMedia: (DetectedMediaItem) -> Unit
) {
  val colors = LocalUdmColors.current
  var selectedCategory by remember(defaultFilesFilter) {
    mutableStateOf(
      when (defaultFilesFilter.trim().lowercase()) {
        "all" -> "All"
        "image" -> "Image"
        "audio" -> "Audio"
        else -> "Video"
      }
    )
  }

  val minBytes = (minDetectedMediaSizeKb.coerceAtLeast(0)).toLong() * 1024L
  val sizeFilteredItems =
    remember(mediaItems, mediaItems.size, hideSmallFiles, minBytes) {
      if (!hideSmallFiles || minBytes <= 0L) mediaItems
      else mediaItems.filterNot { MediaSniffer.isSmallMediaItem(it, minBytes) }
    }
  val listScrollState = rememberScrollState()
  LaunchedEffect(selectedCategory) {
    listScrollState.scrollTo(0)
  }

  val videoItems = remember(sizeFilteredItems) {
    sizeFilteredItems.filter { !it.isImage && !it.isAudio }
  }
  val imageItems = remember(sizeFilteredItems) {
    sizeFilteredItems.filter { it.isImage }
  }
  val audioItems = remember(sizeFilteredItems) {
    sizeFilteredItems.filter { it.isAudio && !it.isImage }
  }

  val displayedItems =
    remember(selectedCategory, sizeFilteredItems, videoItems, imageItems, audioItems) {
      val base =
        when (selectedCategory) {
          "Video" -> videoItems
          "Image" -> imageItems
          "Audio" -> audioItems
          else -> sizeFilteredItems
        }
      base.sortedWith(
        compareByDescending<DetectedMediaItem> { it.sizeBytes.coerceAtLeast(0L) }
          .thenByDescending { qualitySortScore(it.qualityHint) }
          .thenByDescending { it.detectedAt }
      )
    }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false)
  ) {
    val dialogEntrance = remember { Animatable(0.94f) }
    LaunchedEffect(Unit) {
      dialogEntrance.animateTo(
        1f,
        spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium)
      )
    }
    Surface(
      color = colors.card,
      shape = RoundedCornerShape(22.dp),
      border = BorderStroke(1.dp, colors.border),
      modifier =
        Modifier.fillMaxWidth()
          .padding(horizontal = 14.dp)
          .widthIn(max = 520.dp)
          .graphicsLayer {
            val s = dialogEntrance.value
            scaleX = s
            scaleY = s
            alpha = ((s - 0.90f) / 0.10f).coerceIn(0f, 1f)
          }
          .testTag("detected_media_downloads_dialog")
    ) {
      Column(modifier = Modifier.padding(14.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.Top,
          horizontalArrangement = Arrangement.SpaceBetween
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "Files",
              style = MaterialTheme.typography.headlineSmall,
              color = colors.textPrimary,
              fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(2.dp))
            Text(
              text = "${sizeFilteredItems.size} found on this page",
              style = MaterialTheme.typography.bodyMedium,
              color = colors.textSecondary
            )
          }
          Row(verticalAlignment = Alignment.CenterVertically) {
            if (isScanning) {
              CircularProgressIndicator(
                color = colors.accent,
                strokeWidth = 2.dp,
                modifier = Modifier.size(18.dp)
              )
              Spacer(Modifier.width(8.dp))
            }
            IconButton(
              onClick = onDismiss,
              modifier = Modifier.size(34.dp).testTag("files_dialog_close")
            ) {
              Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Close",
                tint = colors.textSecondary,
                modifier = Modifier.size(18.dp)
              )
            }
          }
        }

        Spacer(Modifier.height(8.dp))

        // Filter Chips Row + Clear button
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Row(
            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            FilesFilterChip(
              label = "All",
              count = sizeFilteredItems.size,
              selected = selectedCategory == "All",
              onClick = { selectedCategory = "All" },
              modifier = Modifier.testTag("files_filter_all")
            )
            FilesFilterChip(
              label = "Video",
              count = videoItems.size,
              selected = selectedCategory == "Video",
              onClick = { selectedCategory = "Video" },
              modifier = Modifier.testTag("files_filter_video")
            )
            FilesFilterChip(
              label = "Image",
              count = if (imageItems.isNotEmpty() || selectedCategory == "Image") imageItems.size else null,
              selected = selectedCategory == "Image",
              onClick = { selectedCategory = "Image" },
              modifier = Modifier.testTag("files_filter_image")
            )
            FilesFilterChip(
              label = "Audio",
              count = if (audioItems.isNotEmpty() || selectedCategory == "Audio") audioItems.size else null,
              selected = selectedCategory == "Audio",
              onClick = { selectedCategory = "Audio" },
              modifier = Modifier.testTag("files_filter_audio")
            )
          }
          if (mediaItems.isNotEmpty()) {
            Text(
              text = "Clear",
              color = colors.error,
              fontWeight = FontWeight.SemiBold,
              fontSize = 14.sp,
              modifier =
                Modifier.clickable(onClick = onClearAll)
                  .padding(horizontal = 10.dp, vertical = 6.dp)
                  .testTag("files_clear_button")
            )
          }
        }

        Spacer(Modifier.height(6.dp))

        // Hide small files pill toggle matching screenshot
        Box(
          modifier =
            Modifier.drawWithCache {
                val r = 22.dp.toPx()
                val cr = CornerRadius(r, r)
                val stroke = 1.5.dp.toPx()
                val strokeStyle = Stroke(stroke)
                val topLeft = Offset(stroke / 2f, stroke / 2f)
                val borderSize = Size(size.width - stroke, size.height - stroke)
                val bgColor = if (hideSmallFiles) colors.accentContainer else colors.raised
                val borderColor = if (hideSmallFiles) colors.accent else colors.border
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
              .clickable { onToggleHideSmallFiles(!hideSmallFiles) }
              .padding(horizontal = 16.dp, vertical = 9.dp)
              .testTag("files_hide_small_toggle")
        ) {
          val minLabel = FormatUtils.formatMinSizeKb(minDetectedMediaSizeKb)
          Text(
            text = if (minDetectedMediaSizeKb > 0) "Hide small files (< $minLabel)" else "Hide small files",
            color = if (hideSmallFiles) colors.accent else colors.textSecondary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp
          )
        }

        Spacer(Modifier.height(8.dp))

        if (displayedItems.isEmpty()) {
          Column(
            modifier =
              Modifier.fillMaxWidth()
                .drawWithCache {
                  val r = 14.dp.toPx()
                  val cr = CornerRadius(r, r)
                  val stroke = 1.dp.toPx()
                  val strokeStyle = Stroke(stroke)
                  val topLeft = Offset(stroke / 2f, stroke / 2f)
                  val borderSize = Size(size.width - stroke, size.height - stroke)
                  val bgColor = colors.raised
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
                .padding(horizontal = 16.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            Icon(
              imageVector = UdmPixelIcons.DownloadArrow,
              contentDescription = null,
              tint = colors.textSecondary,
              modifier = Modifier.size(26.dp)
            )
            Text(
              text =
                when {
                  isScanning -> "Scanning page for files..."
                  mediaItems.isNotEmpty() && selectedCategory != "All" ->
                    "No ${selectedCategory.lowercase()} files matched"
                  else -> "No files detected yet"
                },
              style = MaterialTheme.typography.bodyMedium,
              color = colors.textPrimary,
              fontWeight = FontWeight.SemiBold
            )
            Text(
              text =
                if (canScan) "Start playback or scroll the page, then tap Scan again."
                else "Open a webpage first to detect downloadable files.",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary
            )
          }
        } else {
          Column(
            modifier =
              Modifier.fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = 480.dp)
                .verticalScroll(listScrollState),
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            displayedItems.forEachIndexed { index, m ->
              key(m.url) {
              val iconVec =
                when {
                  m.isImage -> Icons.Default.Image
                  m.isAudio -> Icons.Default.AudioFile
                  m.isStream -> Icons.Default.Cast
                  else -> Icons.Default.VideoFile
                }
              val sizeText =
                when {
                  m.sizeBytes > 0L -> "~${FormatUtils.formatBytes(m.sizeBytes)}"
                  m.isStream -> "Stream"
                  else -> m.extension.uppercase().ifBlank { "File" }
                }
              val qualityText =
                m.qualityHint.ifBlank {
                  m.extension.uppercase().ifBlank {
                    when {
                      m.isImage -> "IMG"
                      m.isAudio -> "AUDIO"
                      else -> "VIDEO"
                    }
                  }
                }
              val sourceLabel =
                m.serverIdentity.takeIf { it.isNotBlank() && it != "default" && it != "page" }
                  ?: runCatching { android.net.Uri.parse(m.url).host.orEmpty().removePrefix("www.") }.getOrDefault("")
              val subtitleText =
                buildString {
                  append(sizeText)
                  if (qualityText.isNotBlank()) {
                    append(" · ")
                    append(qualityText)
                  }
                  if (sourceLabel.isNotBlank()) {
                    append(" · ")
                    append(sourceLabel)
                  }
                }

              Row(
                modifier =
                  Modifier.fillMaxWidth()
                    .clickable {
                      onDownloadMedia(m)
                      onDismiss()
                    }
                    .padding(vertical = 1.dp)
                    .testTag("detected_media_popup_item"),
                verticalAlignment = Alignment.CenterVertically
              ) {
                Box(
                  modifier =
                    Modifier.size(36.dp).drawWithCache {
                      val r = 10.dp.toPx()
                      val cr = CornerRadius(r, r)
                      val stroke = 1.dp.toPx()
                      val strokeStyle = Stroke(stroke)
                      val topLeft = Offset(stroke / 2f, stroke / 2f)
                      val borderSize = Size(size.width - stroke, size.height - stroke)
                      val bgColor = colors.raised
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
                    },
                  contentAlignment = Alignment.Center
                ) {
                  Icon(
                    imageVector = iconVec,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp)
                  )
                }

                Spacer(Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                  val displayTitle =
                    m.title.trim().ifBlank {
                      FormatUtils.guessFileName(m.url, mimeType = m.mimeType)
                    }
                  Text(
                    text = displayTitle,
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                  )
                  Spacer(Modifier.height(2.dp))
                  Text(
                    text = subtitleText,
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                  )
                }

                IconButton(
                  onClick = { onDismissItem(m) },
                  modifier = Modifier.size(36.dp).testTag("detected_media_dismiss_$index")
                ) {
                  Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Dismiss item",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp)
                  )
                }
              }
              }
            }
          }
        }

        if (canScan) {
          Spacer(Modifier.height(14.dp))
          Row(
            modifier =
              Modifier.align(Alignment.CenterHorizontally)
                .clickable(enabled = !isScanning, onClick = onRescan)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("files_scan_again_button"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Icon(
              imageVector = Icons.Default.Refresh,
              contentDescription = null,
              tint = colors.accent,
              modifier = Modifier.size(18.dp)
            )
            Text(
              text = if (isScanning) "Scanning..." else "Scan again",
              color = colors.accent,
              fontWeight = FontWeight.Bold,
              fontSize = 15.sp
            )
          }
        }
      }
    }
  }
}

@Composable
private fun FilesFilterChip(
  label: String,
  count: Int?,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  val colors = LocalUdmColors.current
  Row(
    modifier =
      modifier
        .drawWithCache {
          val r = 22.dp.toPx()
          val cr = CornerRadius(r, r)
          val stroke = 1.5.dp.toPx()
          val strokeStyle = Stroke(stroke)
          val topLeft = Offset(stroke / 2f, stroke / 2f)
          val borderSize = Size(size.width - stroke, size.height - stroke)
          val bgColor = if (selected) colors.accentContainer else colors.background
          val borderColor = if (selected) colors.accent else colors.border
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
        .clickable(onClick = onClick)
        .padding(horizontal = 14.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    Text(
      text = label,
      color = if (selected) colors.accent else colors.textPrimary,
      fontWeight = FontWeight.SemiBold,
      fontSize = 14.sp,
      maxLines = 1
    )
    if (count != null) {
      Box(
        modifier =
          Modifier.drawWithCache {
              val r = 6.dp.toPx()
              val cr = CornerRadius(r, r)
              val badgeBg = if (selected) colors.accent.copy(alpha = 0.2f) else colors.raised
              onDrawBehind {
                drawRoundRect(color = badgeBg, cornerRadius = cr)
              }
            }
            .padding(horizontal = 6.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center
      ) {
        Text(
          text = count.toString(),
          color = if (selected) colors.accent else colors.textSecondary,
          fontFamily = SpaceMonoFontFamily,
          fontSize = 11.sp,
          fontWeight = FontWeight.Bold
        )
      }
    }
  }
}

private fun qualitySortScore(quality: String): Int {
  val digits = Regex("(\\d{3,4})p", RegexOption.IGNORE_CASE).find(quality)?.groupValues?.getOrNull(1)?.toIntOrNull()
  if (digits != null) return 1000 + digits
  val q = quality.lowercase()
  val kbps = Regex("(\\d{2,5})\\s*kbps", RegexOption.IGNORE_CASE).find(quality)?.groupValues?.getOrNull(1)?.toIntOrNull()
  return when {
    q.contains("8k") || q.contains("4320") -> 5320
    q.contains("4k") || q.contains("uhd") || q.contains("2160") -> 3160
    q.contains("2k") || q.contains("qhd") || q.contains("1440") -> 2440
    q.contains("fhd") || q.contains("full hd") -> 2080
    q.contains("hd") -> 1720
    q.contains("sd") -> 1480
    kbps != null -> 550 + (kbps / 10).coerceAtMost(400)
    q.contains("hls") -> 500
    q.contains("dash") -> 450
    q.contains("mp4") || q.contains("video") -> 300
    q.contains("audio") || q.contains("mp3") -> 200
    else -> 100
  }
}

@Composable
fun PageResourcesDialog(
  mediaItems: List<DetectedMediaItem>,
  resources: List<String>,
  onDismiss: () -> Unit,
  onDownloadMedia: (DetectedMediaItem) -> Unit,
  onDownloadUrl: (String) -> Unit
) {
  val colors = LocalUdmColors.current
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = colors.card,
    title = { Text("Detected Media & Resources", color = colors.textPrimary) },
    text = {
      LazyColumn(
        state = rememberLazyListState(),
        flingBehavior = ScrollableDefaults.flingBehavior(),
        modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        if (mediaItems.isNotEmpty()) {
          item(key = "hdr_media", contentType = "header") {
            Text("Captured Audio / Video (${mediaItems.size})", style = MaterialTheme.typography.labelLarge, color = colors.accent)
          }
          items(mediaItems, key = { it.url }, contentType = { "media_item" }) { m ->
            Row(
              modifier =
                Modifier.fillMaxWidth()
                  .drawWithCache {
                    val r = 10.dp.toPx()
                    val cr = CornerRadius(r, r)
                    val stroke = 1.dp.toPx()
                    val strokeStyle = Stroke(stroke)
                    val topLeft = Offset(stroke / 2f, stroke / 2f)
                    val borderSize = Size(size.width - stroke, size.height - stroke)
                    val bgColor = colors.raised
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
                  .clickable { onDownloadMedia(m); onDismiss() }
                  .padding(10.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(m.title, color = colors.textPrimary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${m.qualityHint} • ${m.mimeType} • ${FormatUtils.formatBytes(m.sizeBytes)}", color = colors.textSecondary, style = MaterialTheme.typography.labelMedium.copy(fontFamily = SpaceMonoFontFamily))
              }
              Spacer(Modifier.width(8.dp))
              Icon(Icons.Default.Download, contentDescription = "Download", tint = colors.accent)
            }
          }
        }
        if (resources.isNotEmpty()) {
          item(key = "hdr_resources", contentType = "header") {
            Text("Recent Network Resources (${resources.size})", style = MaterialTheme.typography.labelLarge, color = colors.textSecondary)
          }
          items(resources, key = { it }, contentType = { "resource_item" }) { res ->
            Text(
              res,
              color = colors.textSecondary,
              style = MaterialTheme.typography.labelSmall,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
              modifier =
                Modifier.fillMaxWidth()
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
                  .clickable { onDownloadUrl(res); onDismiss() }
                  .padding(8.dp)
            )
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Close", color = colors.accent) } }
  )
}
