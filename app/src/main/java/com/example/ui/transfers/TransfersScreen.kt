package com.example.ui.transfers

import android.app.DownloadManager
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.DownloadEntity
import com.example.data.TransferKind
import com.example.data.TransferLayoutStyle
import com.example.data.TransferStatus
import com.example.engine.FormatUtils
import com.example.engine.TransferLiveProgress
import com.example.ui.icons.UdmBrandLogo
import com.example.ui.icons.UdmPixelIcons
import com.example.ui.theme.LocalUdmColors
import com.example.ui.theme.SilkscreenFontFamily
import com.example.ui.theme.SpaceMonoFontFamily
import com.example.viewmodel.MainTab
import com.example.viewmodel.TransferFilter
import com.example.viewmodel.TransferSort
import com.example.viewmodel.UdmViewModel
import com.example.viewmodel.matchesFilter
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

@Composable
fun TransfersScreen(
  viewModel: UdmViewModel,
  onNavigateTab: (MainTab) -> Unit,
  isTabActive: Boolean = true,
  modifier: Modifier = Modifier
) {
  val colors = LocalUdmColors.current
  val context = LocalContext.current
  val downloads by viewModel.downloads.collectAsStateWithLifecycle()
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val searchSources by viewModel.searchSources.collectAsStateWithLifecycle()
  val currentFilter by viewModel.transferFilter.collectAsStateWithLifecycle()
  val currentSort by viewModel.transferSort.collectAsStateWithLifecycle()
  val clipboardLink by viewModel.clipboardLink.collectAsStateWithLifecycle()
  val pendingTorrent by viewModel.pendingTorrent.collectAsStateWithLifecycle()
  val pendingExtraction by viewModel.pendingExtraction.collectAsStateWithLifecycle()
  val pendingRelink by viewModel.pendingRelink.collectAsStateWithLifecycle()

  var showAddLinkDialog by remember { mutableStateOf(false) }
  var addLinkInitial by remember { mutableStateOf("") }
  var showSearchField by remember { mutableStateOf(false) }
  var filterQuery by remember { mutableStateOf("") }
  var showSortMenu by remember { mutableStateOf(false) }
  var propertiesTarget by remember { mutableStateOf<DownloadEntity?>(null) }
  var renameTarget by remember { mutableStateOf<DownloadEntity?>(null) }
  var relinkTarget by remember { mutableStateOf<DownloadEntity?>(null) }
  var removeTarget by remember { mutableStateOf<Pair<DownloadEntity, Boolean>?>(null) }
  var selectedIds by remember { mutableStateOf(emptySet<String>()) }
  val inSelectionMode = selectedIds.isNotEmpty()
  var batchRemoveTargets by remember { mutableStateOf<List<DownloadEntity>?>(null) }

  BackHandler(enabled = isTabActive && inSelectionMode) {
    selectedIds = emptySet()
  }

  LaunchedEffect(downloads) {
    val validIds = downloads.map { it.id }.toSet()
    val pruned = selectedIds.intersect(validIds)
    if (pruned.size != selectedIds.size) {
      selectedIds = pruned
    }
  }

  val torrentPickerLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
      if (uri != null) viewModel.openTorrentDocument(uri)
    }

  LaunchedEffect(isTabActive) {
    if (isTabActive) {
      kotlinx.coroutines.yield()
      viewModel.checkClipboardForLink()
    }
  }

  val visibleDownloads =
    remember(downloads, currentFilter, currentSort, filterQuery) {
      downloads
        .filter { it.status.matchesFilter(currentFilter) }
        .filter { filterQuery.isBlank() || it.title.contains(filterQuery, ignoreCase = true) }
        .let { list ->
          when (currentSort) {
            TransferSort.NEWEST -> list.sortedByDescending { it.createdAt }
            TransferSort.NAME -> list.sortedBy { it.title.lowercase() }
            TransferSort.SIZE -> list.sortedByDescending { it.totalBytes }
            TransferSort.PROGRESS ->
              list.sortedByDescending {
                if (it.totalBytes > 0) it.downloadedBytes.toFloat() / it.totalBytes else 0f
              }
          }
        }
    }

  val transferCallbacks =
    remember(viewModel, context) {
      TransferItemCallbacks(
        onTogglePauseResume = { item -> viewModel.togglePauseResume(item) },
        onOpen = { item ->
          viewModel.openDownloadedFile(item)?.let { intent ->
            runCatching { context.startActivity(Intent.createChooser(intent, "Open file")) }
          }
        },
        onShare = { item ->
          viewModel.shareDownloadedFile(item)?.let {
            runCatching { context.startActivity(Intent.createChooser(it, "Share file")) }
          }
        },
        onOpenFolder = { item ->
          val parent = File(item.filePath).parentFile
          val opened =
            runCatching {
              val extRoot = Environment.getExternalStorageDirectory().absolutePath
              val rel =
                parent?.absolutePath?.let { abs ->
                  if (abs.startsWith("$extRoot/")) abs.removePrefix("$extRoot/")
                  else "Download/UDM"
                } ?: "Download/UDM"
              val docUri =
                DocumentsContract.buildDocumentUri(
                  "com.android.externalstorage.documents",
                  "primary:$rel"
                )
              context.startActivity(
                Intent(Intent.ACTION_VIEW).apply {
                  setDataAndType(docUri, "vnd.android.document/directory")
                  addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
              )
            }.isSuccess
          if (!opened) {
            runCatching {
              context.startActivity(
                Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
              )
            }.onFailure {
              viewModel.copyToClipboard("Folder path", parent?.absolutePath ?: "Download/UDM")
            }
          }
        },
        onRedownload = { item -> viewModel.restartTransfer(item) },
        onRefreshLink = { item ->
          if (!viewModel.startBrowserRefreshLink(item)) {
            relinkTarget = item
          }
        },
        onRename = { item -> renameTarget = item },
        onCopyLink = { item -> viewModel.copyToClipboard("Download link", item.url) },
        onCopyLinkAndName = { item ->
          viewModel.copyToClipboard("Download", "${item.title}\n${item.url}")
        },
        onProperties = { item -> propertiesTarget = item },
        onRemoveRequest = { item, preselectDelete ->
          removeTarget = item to preselectDelete
        }
      )
    }

  val filterRowState = rememberLazyListState()
  val transfersListState = rememberLazyListState()

  Box(modifier = modifier.fillMaxSize().background(colors.background)) {
    Column(modifier = Modifier.fillMaxSize()) {
      // Header: Contextual batch toolbar if inSelectionMode, else normal header
      AnimatedContent(
        targetState = inSelectionMode,
        transitionSpec = {
          fadeIn(tween(130)) togetherWith fadeOut(tween(100))
        },
        label = "transfers_header_mode"
      ) { selectionActive ->
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween
        ) {
          if (selectionActive) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
              onClick = { selectedIds = emptySet() },
              modifier = Modifier.testTag("transfers_batch_close")
            ) {
              Icon(Icons.Default.Close, contentDescription = "Close selection", tint = colors.textPrimary)
            }
            Spacer(Modifier.width(8.dp))
            Text(
              text = "${selectedIds.size} selected",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
              color = colors.textPrimary
            )
          }
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(
              onClick = {
                val allVisible = visibleDownloads.map { it.id }.toSet()
                selectedIds = if (selectedIds.containsAll(allVisible)) emptySet() else allVisible
              },
              modifier = Modifier.testTag("transfers_batch_select_all")
            ) {
              Icon(
                imageVector = Icons.Default.SelectAll,
                contentDescription = "Select or clear all",
                tint = colors.textPrimary,
                modifier = Modifier.size(22.dp)
              )
            }
            IconButton(
              onClick = { viewModel.pauseTransfersBatch(downloads.filter { it.id in selectedIds }) },
              modifier = Modifier.testTag("transfers_batch_pause")
            ) {
              Icon(
                imageVector = Icons.Default.Pause,
                contentDescription = "Pause selected",
                tint = colors.textPrimary,
                modifier = Modifier.size(22.dp)
              )
            }
            IconButton(
              onClick = { viewModel.resumeTransfersBatch(downloads.filter { it.id in selectedIds }) },
              modifier = Modifier.testTag("transfers_batch_resume")
            ) {
              Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = "Resume selected",
                tint = colors.accent,
                modifier = Modifier.size(22.dp)
              )
            }
            IconButton(
              onClick = {
                batchRemoveTargets = downloads.filter { it.id in selectedIds }
              },
              modifier = Modifier.testTag("transfers_batch_delete")
            ) {
              Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = "Delete selected",
                tint = colors.error,
                modifier = Modifier.size(22.dp)
              )
            }
          }
        } else {
          Row(verticalAlignment = Alignment.CenterVertically) {
            UdmBrandLogo(accentColor = colors.accent, secondaryColor = colors.downloadActivity)
            Spacer(Modifier.width(10.dp))
            Text(
              text = "UDM",
              fontFamily = SilkscreenFontFamily,
              fontSize = 18.sp,
              fontWeight = FontWeight.Bold,
              letterSpacing = 2.sp,
              color = colors.textPrimary
            )
          }
          Row(verticalAlignment = Alignment.CenterVertically) {
            Box {
              IconButton(
                onClick = { showSortMenu = true },
                modifier = Modifier.testTag("transfers_sort_button")
              ) {
                Icon(
                  imageVector = UdmPixelIcons.Sort,
                  contentDescription = "Sort transfers",
                  tint = colors.textPrimary,
                  modifier = Modifier.size(22.dp)
                )
              }
              DropdownMenu(
                expanded = showSortMenu,
                onDismissRequest = { showSortMenu = false },
                containerColor = colors.raised
              ) {
                TransferSort.entries.forEach { sort ->
                  DropdownMenuItem(
                    text = {
                      Text(
                        sort.label,
                        color = if (currentSort == sort) colors.accent else colors.textPrimary
                      )
                    },
                    onClick = {
                      viewModel.setTransferSort(sort)
                      showSortMenu = false
                    }
                  )
                }
                HorizontalDivider(color = colors.border)
                DropdownMenuItem(
                  text = { Text("Pause all", color = colors.textPrimary) },
                  onClick = {
                    viewModel.pauseAll()
                    showSortMenu = false
                  }
                )
                DropdownMenuItem(
                  text = { Text("Resume all", color = colors.accent) },
                  onClick = {
                    viewModel.resumeAll()
                    showSortMenu = false
                  }
                )
              }
            }

            IconButton(
              onClick = {
                showSearchField = !showSearchField
                if (!showSearchField) filterQuery = ""
              },
              modifier = Modifier.testTag("transfers_search_button")
            ) {
              Icon(
                imageVector = if (showSearchField) Icons.Default.Close else UdmPixelIcons.Search,
                contentDescription = "Filter transfers",
                tint = colors.textPrimary,
                modifier = Modifier.size(22.dp)
              )
            }
          }
        }
      }
      }

      AnimatedVisibility(
        visible = showSearchField,
        enter = expandVertically(spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)) + fadeIn(tween(140)),
        exit = shrinkVertically(spring(dampingRatio = 0.90f, stiffness = Spring.StiffnessMedium)) + fadeOut(tween(110))
      ) {
        OutlinedTextField(
          value = filterQuery,
          onValueChange = { filterQuery = it },
          placeholder = { Text("Filter transfers...", color = colors.textSecondary) },
          singleLine = true,
          colors =
            OutlinedTextFieldDefaults.colors(
              focusedBorderColor = colors.accent,
              unfocusedBorderColor = colors.border,
              focusedTextColor = colors.textPrimary,
              unfocusedTextColor = colors.textPrimary
            ),
          shape = RoundedCornerShape(12.dp),
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
        )
      }

      // Clipboard copied-link prompt card matching Screenshot 3
      AnimatedVisibility(
        visible = clipboardLink != null,
        enter = expandVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) + fadeIn(tween(150)),
        exit = shrinkVertically(spring(dampingRatio = 0.90f, stiffness = Spring.StiffnessMedium)) + fadeOut(tween(120))
      ) {
        clipboardLink?.let { link ->
          Column(
            modifier =
              Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .drawWithCache {
                  val r = 16.dp.toPx()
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
                .padding(16.dp)
          ) {
            Text(
              "Download the copied link?",
              style = MaterialTheme.typography.titleMedium,
              color = colors.textPrimary,
              fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
              link,
              style = MaterialTheme.typography.bodyMedium,
              color = colors.textSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(14.dp))
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
              Button(
                onClick = { viewModel.addLinkFromInput(link) },
                colors =
                  ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = colors.onAccent
                  ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f).height(46.dp).testTag("clipboard_download_button")
              ) {
                Text("Download", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
              }
              OutlinedButton(
                onClick = { viewModel.dismissClipboardPrompt() },
                border = BorderStroke(1.dp, colors.border),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = colors.background),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f).height(46.dp).testTag("clipboard_dismiss_button")
              ) {
                Text(
                  "Not now",
                  color = colors.textPrimary,
                  fontWeight = FontWeight.SemiBold,
                  fontSize = 15.sp
                )
              }
            }
          }
        }
      }

      if (downloads.isEmpty()) {
        // Empty State matching Screenshot 3
        Column(
          modifier =
            Modifier.fillMaxSize()
              .verticalScroll(rememberScrollState())
              .padding(horizontal = 20.dp),
          horizontalAlignment = Alignment.CenterHorizontally
        ) {
          Spacer(Modifier.height(14.dp))
          Box(
            modifier =
              Modifier.size(52.dp).drawWithCache {
                val r = 14.dp.toPx()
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
            Icon(
              imageVector = UdmPixelIcons.Transfers,
              contentDescription = null,
              tint = colors.textSecondary,
              modifier = Modifier.size(24.dp)
            )
          }
          Spacer(Modifier.height(18.dp))
          Text(
            "Nothing downloading",
            style = MaterialTheme.typography.headlineSmall,
            color = colors.textPrimary,
            fontWeight = FontWeight.Bold
          )
          Spacer(Modifier.height(8.dp))
          Text(
            "Paste a link to a video, file, magnet or torrent, or find something.",
            style = MaterialTheme.typography.bodyLarge,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
          )
          Spacer(Modifier.height(22.dp))
          Button(
            onClick = {
              addLinkInitial = ""
              showAddLinkDialog = true
            },
            colors =
              ButtonDefaults.buttonColors(
                containerColor = colors.accent,
                contentColor = colors.onAccent
              ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().height(50.dp).testTag("empty_add_link_button")
          ) {
            Icon(
              imageVector = UdmPixelIcons.Link,
              contentDescription = null,
              modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text("Add a link", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
          }
          Spacer(Modifier.height(14.dp))
          Row(
            modifier =
              Modifier.clickable {
                  torrentPickerLauncher.launch(arrayOf("application/x-bittorrent", "*/*"))
                }
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .testTag("empty_open_torrent_button"),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Icon(
              imageVector = UdmPixelIcons.TorrentFile,
              contentDescription = null,
              tint = colors.accent,
              modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
              "Open a .torrent file",
              color = colors.accent,
              fontWeight = FontWeight.SemiBold,
              fontSize = 15.sp
            )
          }

          Spacer(Modifier.height(22.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
          ) {
            HorizontalDivider(modifier = Modifier.weight(1f), color = colors.border)
            Text(
              "or find something",
              style = MaterialTheme.typography.bodySmall,
              color = colors.textSecondary,
              modifier = Modifier.padding(horizontal = 12.dp)
            )
            HorizontalDivider(modifier = Modifier.weight(1f), color = colors.border)
          }
          Spacer(Modifier.height(16.dp))

          val enabledSrcCount = remember(searchSources) { searchSources.count { it.enabled }.coerceAtLeast(1) }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
          ) {
            DiscoveryCard(
              icon = UdmPixelIcons.Search,
              title = "Search",
              subtitle = "$enabledSrcCount sources at once",
              onClick = { onNavigateTab(MainTab.SEARCH) },
              modifier = Modifier.weight(1f).testTag("discovery_search_card")
            )
            DiscoveryCard(
              icon = UdmPixelIcons.Globe,
              title = "Browser",
              subtitle = "Find videos on a page",
              onClick = { onNavigateTab(MainTab.BROWSER) },
              modifier = Modifier.weight(1f).testTag("discovery_browser_card")
            )
          }

          Spacer(Modifier.height(26.dp))
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(bottom = 84.dp)
          ) {
            Icon(
              imageVector = Icons.Outlined.IosShare,
              contentDescription = null,
              tint = colors.textSecondary,
              modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
              text =
                buildAnnotatedString {
                  withStyle(SpanStyle(color = colors.textSecondary)) { append("In another app, tap ") }
                  withStyle(SpanStyle(color = colors.textPrimary, fontWeight = FontWeight.SemiBold)) {
                    append("\"Share\"")
                  }
                  withStyle(SpanStyle(color = colors.textSecondary)) { append(", then ") }
                  withStyle(SpanStyle(color = colors.textPrimary, fontWeight = FontWeight.SemiBold)) {
                    append("UDM")
                  }
                  withStyle(SpanStyle(color = colors.textSecondary)) { append(".") }
                },
              fontSize = 13.sp
            )
          }
        }
      } else {
        // Filter chips row
        LazyRow(
          state = filterRowState,
          flingBehavior = ScrollableDefaults.flingBehavior(),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          items(TransferFilter.entries, key = { it.name }, contentType = { "transfer_filter" }) { filter ->
            val selected = currentFilter == filter
            Box(
              modifier =
                Modifier.drawWithCache {
                    val r = 20.dp.toPx()
                    val cr = CornerRadius(r, r)
                    val stroke = 1.dp.toPx()
                    val half = stroke / 2f
                    val borderStroke = Stroke(stroke)
                    onDrawBehind {
                      val chipBg = if (selected) colors.raised else colors.card
                      val chipBorder = if (selected) colors.accent else colors.border
                      drawRoundRect(color = chipBg, cornerRadius = cr)
                      drawRoundRect(
                        color = chipBorder,
                        topLeft = Offset(half, half),
                        size = Size(size.width - stroke, size.height - stroke),
                        cornerRadius = cr,
                        style = borderStroke
                      )
                    }
                  }
                  .clickable { viewModel.setTransferFilter(filter) }
                  .padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
              Text(
                filter.label,
                color = if (selected) colors.accent else colors.textPrimary,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
              )
            }
          }
        }

        // Optional Speed Totals banner (collects liveProgress in isolated child scope)
        if (settings.showSpeedTotals) {
          SpeedTotalsBanner(
            downloads = downloads,
            liveProgressFlow = viewModel.liveProgress,
            onPauseAll = { viewModel.pauseAll() },
            onResumeAll = { viewModel.resumeAll() }
          )
        }

        // Active / Completed Transfers list
        LazyColumn(
          state = transfersListState,
          flingBehavior = ScrollableDefaults.flingBehavior(),
          modifier = Modifier.fillMaxSize().testTag("transfers_list"),
          contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 92.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          items(
            items = visibleDownloads,
            key = { it.id },
            contentType = { "transfer_card" }
          ) { item ->
            val progressFlow = remember(item.id) { viewModel.progressFlowFor(item.id) }
            val isSelected = item.id in selectedIds
            TransferCard(
              item = item,
              liveProgressFlow = progressFlow,
              layoutStyle = settings.transferLayoutStyle,
              nameLines = settings.transferNameLines,
              showFileTypeIcon = settings.showFileTypeIcons,
              isSelected = isSelected,
              inSelectionMode = inSelectionMode,
              onToggleSelect = {
                selectedIds = if (isSelected) selectedIds - item.id else selectedIds + item.id
              },
              callbacks = transferCallbacks,
              modifier =
                Modifier.animateItem(
                  fadeInSpec = spring(stiffness = Spring.StiffnessMedium),
                  fadeOutSpec = spring(stiffness = Spring.StiffnessMedium),
                  placementSpec =
                    spring(
                      dampingRatio = 0.9f,
                      stiffness = Spring.StiffnessMedium
                    )
                )
            )
          }
        }
      }
    }

    // Lime FAB matching Screenshot 3
    FloatingActionButton(
      onClick = {
        addLinkInitial = ""
        showAddLinkDialog = true
      },
      containerColor = colors.accent,
      contentColor = colors.onAccent,
      shape = RoundedCornerShape(16.dp),
      elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 0.dp),
      modifier =
        Modifier.align(Alignment.BottomEnd)
          .padding(end = 16.dp, bottom = 16.dp)
          .testTag("transfers_fab_add")
    ) {
      Icon(Icons.Default.Add, contentDescription = "Add download")
    }
  }

  if (showAddLinkDialog) {
    AddLinkDialog(
      initialValue = addLinkInitial,
      onDismiss = { showAddLinkDialog = false },
      onSubmit = { url ->
        showAddLinkDialog = false
        viewModel.addLinkFromInput(url)
      }
    )
  }

  pendingTorrent?.let { pending ->
    TorrentSelectionDialog(
      pending = pending,
      onDismiss = { viewModel.dismissTorrentDialog() },
      onConfirm = { chosen -> viewModel.confirmTorrentDownload(pending.torrent, chosen) }
    )
  }

  pendingExtraction?.let { pending ->
    ExtractionFormatsDialog(
      pending = pending,
      onDismiss = { viewModel.dismissExtractionDialog() },
      onSelectFormat = { fmt ->
        viewModel.startExtractedFormat(pending.result.title, pending.result.pageUrl, fmt)
      }
    )
  }

  pendingRelink?.let { pending ->
    RelinkConflictDialog(
      pending = pending,
      onDismiss = { viewModel.dismissRelinkDialog() },
      onDecision = { keep -> viewModel.confirmRelink(keep) }
    )
  }

  relinkTarget?.let { item ->
    RefreshLinkDialog(
      item = item,
      onDismiss = { relinkTarget = null },
      onConfirmNewUrl = { url ->
        relinkTarget = null
        viewModel.refreshDownloadLink(item, url)
      }
    )
  }

  renameTarget?.let { item ->
    RenameTransferDialog(
      item = item,
      onDismiss = { renameTarget = null },
      onConfirm = { newName ->
        renameTarget = null
        viewModel.renameTransferFile(item, newName)
      }
    )
  }

  propertiesTarget?.let { item ->
    TransferPropertiesDialog(
      item = item,
      onDismiss = { propertiesTarget = null },
      onComputeChecksums = { viewModel.computeTransferChecksums(it) }
    )
  }

  removeTarget?.let { (item, preselectDelete) ->
    RemoveTransferConfirmDialog(
      item = item,
      initialDeleteFile = preselectDelete,
      onDismiss = { removeTarget = null },
      onConfirm = { deleteFile ->
        removeTarget = null
        viewModel.removeTransfer(item, deleteFile = deleteFile)
      }
    )
  }

  batchRemoveTargets?.let { targets ->
    BatchRemoveTransfersConfirmDialog(
      items = targets,
      onDismiss = { batchRemoveTargets = null },
      onConfirm = { deleteFiles ->
        batchRemoveTargets = null
        selectedIds = emptySet()
        viewModel.removeTransfersBatch(targets, deleteFile = deleteFiles)
      }
    )
  }
}

@Composable
private fun SpeedTotalsBanner(
  downloads: List<DownloadEntity>,
  liveProgressFlow: StateFlow<Map<String, TransferLiveProgress>>,
  onPauseAll: () -> Unit,
  onResumeAll: () -> Unit
) {
  val colors = LocalUdmColors.current
  val liveMap by liveProgressFlow.collectAsStateWithLifecycle()
  val totalDlSpeed = remember(liveMap) { liveMap.values.sumOf { it.speedBytesPerSec } }
  val activeCount = remember(downloads) { downloads.count { it.status.isActive } }
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 4.dp)
        .drawWithCache {
          val r = 12.dp.toPx()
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
        .padding(horizontal = 14.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween
  ) {
    Text(
      "↓ ${FormatUtils.formatSpeed(totalDlSpeed)} · $activeCount active",
      style = MaterialTheme.typography.labelMedium.copy(fontFamily = SpaceMonoFontFamily),
      color = colors.downloadActivity,
      fontWeight = FontWeight.SemiBold
    )
    Text(
      if (activeCount > 0) "Pause all" else "Resume all",
      style = MaterialTheme.typography.labelLarge,
      color = colors.accent,
      modifier =
        Modifier.clickable { if (activeCount > 0) onPauseAll() else onResumeAll() }
          .padding(horizontal = 8.dp, vertical = 4.dp)
    )
  }
}

@Composable
private fun DiscoveryCard(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  title: String,
  subtitle: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  val colors = LocalUdmColors.current
  Column(
    modifier =
      modifier
        .drawWithCache {
          val r = 16.dp.toPx()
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
        .clickable(onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 18.dp),
    horizontalAlignment = Alignment.CenterHorizontally
  ) {
    Icon(
      imageVector = icon,
      contentDescription = title,
      tint = colors.downloadActivity,
      modifier = Modifier.size(24.dp)
    )
    Spacer(Modifier.height(10.dp))
    Text(
      title,
      style = MaterialTheme.typography.titleMedium,
      color = colors.textPrimary,
      fontWeight = FontWeight.SemiBold
    )
    Spacer(Modifier.height(2.dp))
    Text(
      subtitle,
      style = MaterialTheme.typography.bodySmall,
      color = colors.textSecondary,
      textAlign = TextAlign.Center,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
  }
}
