package com.example.ui.browser

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.FindInPage
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PublicOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.invisibleToUser
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.engine.AdBlockStats
import com.example.ui.icons.UdmPixelIcons
import com.example.ui.settings.UdmToggleSwitch
import com.example.ui.theme.LocalUdmColors
import com.example.ui.theme.SpaceMonoFontFamily
import com.example.viewmodel.BrowserTabState
import kotlinx.coroutines.flow.StateFlow

@Composable
fun LeftTabDrawerOverlay(
  drawerFraction: Float,
  tabs: List<BrowserTabState>,
  activeTabId: String,
  isReordering: Boolean,
  onSetReordering: (Boolean) -> Unit,
  onDragDelta: (deltaX: Float) -> Unit,
  onDragRelease: (velocityX: Float) -> Unit,
  onDismiss: () -> Unit,
  onSelectTab: (String) -> Unit,
  onCloseTab: (String) -> Unit,
  onNewTab: (incognito: Boolean) -> Unit,
  onCloseOtherTabs: () -> Unit,
  onCloseAllTabs: () -> Unit,
  onReorder: (from: Int, to: Int) -> Unit
) {
  LeftTabDrawerOverlay(
    drawerFractionProvider = { drawerFraction },
    tabs = tabs,
    activeTabId = activeTabId,
    isReordering = isReordering,
    onSetReordering = onSetReordering,
    onDragDelta = onDragDelta,
    onDragRelease = onDragRelease,
    onDismiss = onDismiss,
    onSelectTab = onSelectTab,
    onCloseTab = onCloseTab,
    onNewTab = onNewTab,
    onCloseOtherTabs = onCloseOtherTabs,
    onCloseAllTabs = onCloseAllTabs,
    onReorder = onReorder
  )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LeftTabDrawerOverlay(
  drawerFractionProvider: () -> Float,
  tabs: List<BrowserTabState>,
  activeTabId: String,
  isReordering: Boolean,
  onSetReordering: (Boolean) -> Unit,
  onDragDelta: (deltaX: Float) -> Unit,
  onDragRelease: (velocityX: Float) -> Unit,
  onDismiss: () -> Unit,
  onSelectTab: (String) -> Unit,
  onCloseTab: (String) -> Unit,
  onNewTab: (incognito: Boolean) -> Unit,
  onCloseOtherTabs: () -> Unit,
  onCloseAllTabs: () -> Unit,
  onReorder: (from: Int, to: Int) -> Unit
) {
  val colors = LocalUdmColors.current
  val density = LocalDensity.current
  val drawerWidthPx = with(density) { 285.dp.toPx() }
  val quickDismissPx = with(density) { 14.dp.toPx() }
  val isOpen by remember(drawerFractionProvider) {
    derivedStateOf { drawerFractionProvider() > 0.005f }
  }

  Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
    if (isOpen) {
      Box(
        modifier =
          Modifier.fillMaxSize()
            .graphicsLayer { alpha = drawerFractionProvider().coerceIn(0f, 1f) }
            .background(Color.Black.copy(alpha = 0.62f))
            .pointerInput(drawerWidthPx) {
              val tracker = VelocityTracker()
              var totalDragX = 0f
              var dismissedEarly = false
              detectHorizontalDragGestures(
                onDragStart = {
                  tracker.resetTracking()
                  totalDragX = 0f
                  dismissedEarly = false
                },
                onHorizontalDrag = { change, dragAmount ->
                  tracker.addPosition(change.uptimeMillis, change.position)
                  if (dismissedEarly) return@detectHorizontalDragGestures
                  totalDragX += dragAmount
                  if (dragAmount < 0f || drawerFractionProvider() < 1f) {
                    onDragDelta(dragAmount)
                  }
                  if (totalDragX <= -quickDismissPx) {
                    dismissedEarly = true
                    onDismiss()
                  }
                },
                onDragEnd = {
                  if (!dismissedEarly) {
                    val vx = runCatching { tracker.calculateVelocity().x }.getOrDefault(0f)
                    onDragRelease(vx)
                  }
                },
                onDragCancel = {
                  if (!dismissedEarly) onDragRelease(0f)
                }
              )
            }
            .clickable(
              interactionSource = remember { MutableInteractionSource() },
              indication = null,
              onClick = onDismiss
            )
            .testTag("tab_drawer_scrim")
      )
    }

    val touchSlopPx = LocalViewConfiguration.current.touchSlop
    val drawerModifier =
      Modifier.align(Alignment.CenterStart)
        .layout { measurable, constraints ->
          if (!isOpen) {
            layout(0, 0) {}
          } else {
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
          }
        }
        .fillMaxHeight()
        .width(285.dp)
        .graphicsLayer {
          val f = drawerFractionProvider().coerceIn(0f, 1f)
          translationX = -((1f - f) * drawerWidthPx)
        }
        .drawWithCache {
          val strokePx = 1.dp.toPx()
          val half = strokePx / 2f
          val cardColor = colors.card
          val borderColor = colors.border
          onDrawBehind {
            drawRect(color = cardColor)
            drawLine(
              color = borderColor,
              start = Offset(size.width - half, 0f),
              end = Offset(size.width - half, size.height),
              strokeWidth = strokePx
            )
          }
        }
        .let { base ->
          if (isOpen) {
            base.pointerInput(drawerWidthPx, touchSlopPx) {
              awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val tracker = VelocityTracker()
                tracker.addPosition(down.uptimeMillis, down.position)
                var accumX = 0f
                var accumY = 0f
                var horizontalLocked = false
                var dismissedEarly = false
                while (true) {
                  val event = awaitPointerEvent()
                  val change = event.changes.firstOrNull { it.id == down.id } ?: break
                  if (!change.pressed) {
                    if (horizontalLocked && !dismissedEarly) {
                      val vx = runCatching { tracker.calculateVelocity().x }.getOrDefault(0f)
                      onDragRelease(vx)
                    }
                    break
                  }
                  val delta = change.positionChange()
                  if (delta == Offset.Zero) continue
                  tracker.addPosition(change.uptimeMillis, change.position)
                  if (!horizontalLocked) {
                    accumX += delta.x
                    accumY += delta.y
                    if (abs(accumY) > touchSlopPx && abs(accumY) >= abs(accumX)) {
                      // Yield immediately so vertical tab scrolling & flinging stay completely unimpeded
                      break
                    }
                    if (accumX < -touchSlopPx && abs(accumX) > abs(accumY) * 1.35f) {
                      horizontalLocked = true
                      change.consume()
                      onDragDelta(accumX)
                      if (accumX <= -quickDismissPx) {
                        dismissedEarly = true
                        onDismiss()
                        break
                      }
                    }
                  } else {
                    change.consume()
                    accumX += delta.x
                    if (delta.x < 0f || drawerFractionProvider() < 1f) {
                      onDragDelta(delta.x)
                    }
                    if (accumX <= -quickDismissPx) {
                      dismissedEarly = true
                      onDismiss()
                      break
                    }
                  }
                }
              }
            }.testTag("browser_left_tab_drawer")
          } else {
            base.semantics { invisibleToUser() }
          }
        }

    Box(modifier = drawerModifier) {
      Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween
        ) {
          Text(
            "Tabs (${tabs.size})",
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
            fontWeight = FontWeight.Bold
          )
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (isReordering) {
              TextButton(onClick = { onSetReordering(false) }) {
                Text("Done", color = colors.accent, fontWeight = FontWeight.SemiBold)
              }
            } else {
              IconButton(
                onClick = { onNewTab(true); onDismiss() },
                modifier = Modifier.size(40.dp)
              ) {
                Icon(
                  Icons.Default.VisibilityOff,
                  contentDescription = "New incognito tab",
                  tint = colors.downloadActivity,
                  modifier = Modifier.size(20.dp)
                )
              }
              IconButton(
                onClick = { onNewTab(false); onDismiss() },
                modifier = Modifier.size(40.dp).testTag("tab_drawer_new_tab")
              ) {
                Icon(Icons.Default.Add, contentDescription = "New tab", tint = colors.accent)
              }
            }
          }
        }

        if (isReordering) {
          Text(
            "Reordering mode • Drag or tap arrows to move tabs",
            style = MaterialTheme.typography.labelSmall,
            color = colors.accent,
            modifier = Modifier.padding(bottom = 8.dp)
          )
        } else {
          Text(
            "Tap to switch • Long-press to reorder • Swipe left to close",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            modifier = Modifier.padding(bottom = 8.dp)
          )
        }

        val drawerListState = rememberLazyListState()
        LaunchedEffect(isOpen) {
          if (isOpen && tabs.isNotEmpty()) {
            val activeIdx = tabs.indexOfFirst { it.id == activeTabId }
            if (activeIdx >= 0) {
              drawerListState.scrollToItem(activeIdx)
            }
          }
        }
        LazyColumn(
          state = drawerListState,
          flingBehavior = ScrollableDefaults.flingBehavior(),
          contentPadding = PaddingValues(vertical = 2.dp),
          modifier = Modifier.weight(1f),
          verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          itemsIndexed(
            items = tabs,
            key = { _, t -> t.id },
            contentType = { _, _ -> "tab_drawer_row" }
          ) { index, tab ->
            TabDrawerRow(
              tabId = tab.id,
              title = tab.title.ifBlank { "New Tab" },
              host = remember(tab.url) { extractHostFast(tab.url) },
              isIncognito = tab.isIncognito,
              isActive = tab.id == activeTabId,
              isReordering = isReordering,
              index = index,
              lastIndex = tabs.lastIndex,
              onSetReordering = onSetReordering,
              onReorder = onReorder,
              onSelectTab = onSelectTab,
              onCloseTab = onCloseTab,
              onDismiss = onDismiss,
              modifier =
                Modifier.animateItem(
                  fadeInSpec = null,
                  fadeOutSpec = null,
                  placementSpec =
                    spring(
                      stiffness = Spring.StiffnessMediumLow,
                      dampingRatio = Spring.DampingRatioNoBouncy
                    )
                )
            )
          }
        }

        HorizontalDivider(color = colors.border, modifier = Modifier.padding(vertical = 8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween
        ) {
          TextButton(onClick = onCloseOtherTabs, enabled = tabs.size > 1) {
            Text("Close others", color = colors.textSecondary, fontSize = 12.sp)
          }
          TextButton(onClick = { onCloseAllTabs(); onDismiss() }) {
            Text("Close all", color = colors.error, fontSize = 12.sp)
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun RightBrowserMenuOverlay(
  menuFractionProvider: () -> Float,
  tab: BrowserTabState,
  globalAdBlock: Boolean,
  blockPopupAds: Boolean,
  siteAdBlockDisabled: Boolean,
  cloudflareDnsEnabled: Boolean = false,
  adBlockStatsFlow: StateFlow<AdBlockStats>,
  onDismiss: () -> Unit,
  onBack: () -> Unit,
  onForward: () -> Unit,
  onReload: () -> Unit,
  onSharePage: () -> Unit,
  onCopyLink: () -> Unit,
  onFindInPage: () -> Unit,
  onToggleDesktop: () -> Unit,
  onNewTab: () -> Unit,
  onNewIncognitoTab: () -> Unit,
  onToggleBookmark: () -> Unit,
  onOpenBookmarks: () -> Unit,
  onOpenHistory: () -> Unit,
  onToggleCloudflareDns: () -> Unit = {},
  onOpenPasswords: () -> Unit,
  onToggleGlobalAdBlock: () -> Unit,
  onToggleBlockPopupAds: () -> Unit,
  onToggleSiteAdBlock: () -> Unit,
  onCaptureMedia: () -> Unit,
  onViewPageResources: () -> Unit,
  onHideElementMode: () -> Unit,
  onOpenInExternalApp: () -> Unit,
  onRememberTabsAndExit: () -> Unit,
  onExitBrowser: () -> Unit
) {
  val colors = LocalUdmColors.current
  val density = LocalDensity.current
  val topStartCornerRadius = 18.dp
  val topStartShape = remember { RoundedCornerShape(topStart = topStartCornerRadius) }
  val dismissThresholdPx = with(density) { 42.dp.toPx() }
  val isOpen by remember(menuFractionProvider) {
    derivedStateOf { menuFractionProvider() > 0.005f }
  }

  Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
    if (isOpen) {
      Box(
        modifier =
          Modifier.fillMaxSize()
            .graphicsLayer { alpha = menuFractionProvider().coerceIn(0f, 1f) }
            .background(Color.Black.copy(alpha = 0.62f))
            .clickable(
              interactionSource = remember { MutableInteractionSource() },
              indication = null,
              onClick = onDismiss
            )
      )
    }

    val panelModifier =
      Modifier.align(Alignment.CenterEnd)
        .layout { measurable, constraints ->
          if (!isOpen) {
            layout(0, 0) {}
          } else {
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
          }
        }
        .fillMaxHeight()
        .width(277.dp)
        .graphicsLayer {
          val f = menuFractionProvider().coerceIn(0f, 1f)
          transformOrigin = TransformOrigin(1f, 0f)
          val scale = 0.08f + 0.92f * f
          scaleX = scale
          scaleY = scale
          alpha = (f * 1.45f).coerceIn(0f, 1f)
        }
        .clip(topStartShape)
        .drawWithCache {
          val radiusPx = topStartCornerRadius.toPx()
          val strokePx = 1.dp.toPx()
          val half = strokePx / 2f
          val borderStroke = Stroke(width = strokePx)
          val cardColor = colors.card
          val borderColor = colors.border
          val borderPath =
            Path().apply {
              moveTo(size.width, half)
              lineTo(radiusPx, half)
              arcTo(
                rect = Rect(half, half, radiusPx * 2f - half, radiusPx * 2f - half),
                startAngleDegrees = 270f,
                sweepAngleDegrees = -90f,
                forceMoveTo = false
              )
              lineTo(half, size.height)
            }
          onDrawWithContent {
            drawRect(color = cardColor)
            drawContent()
            drawPath(path = borderPath, color = borderColor, style = borderStroke)
          }
        }
        .let { base ->
          if (isOpen) {
            base.pointerInput(dismissThresholdPx) {
              var dragAccum = 0f
              detectHorizontalDragGestures(
                onDragStart = { dragAccum = 0f },
                onHorizontalDrag = { _, dragAmount ->
                  dragAccum += dragAmount
                  if (dragAccum > dismissThresholdPx) {
                    dragAccum = 0f
                    onDismiss()
                  }
                },
                onDragEnd = { dragAccum = 0f },
                onDragCancel = { dragAccum = 0f }
              )
            }.testTag("browser_right_menu")
          } else {
            base.semantics { invisibleToUser() }
          }
        }

    Box(modifier = panelModifier) {
      Column(modifier = Modifier.fillMaxSize()) {
        Row(
          modifier = Modifier.fillMaxWidth().background(colors.raised).padding(horizontal = 6.dp, vertical = 6.dp),
          horizontalArrangement = Arrangement.SpaceEvenly,
          verticalAlignment = Alignment.CenterVertically
        ) {
          IconButton(onClick = { onBack(); onDismiss() }, enabled = tab.canGoBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = if (tab.canGoBack) colors.textPrimary else colors.border)
          }
          IconButton(onClick = { onForward(); onDismiss() }, enabled = tab.canGoForward) {
            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Forward", tint = if (tab.canGoForward) colors.textPrimary else colors.border)
          }
          IconButton(onClick = { onReload(); onDismiss() }) {
            Icon(Icons.Default.Refresh, contentDescription = "Reload", tint = colors.textPrimary)
          }
          IconButton(onClick = { onToggleBookmark(); onDismiss() }) {
            Icon(Icons.Default.BookmarkBorder, contentDescription = "Bookmark page", tint = colors.accent)
          }
          IconButton(onClick = { onSharePage(); onDismiss() }) {
            Icon(Icons.Default.Share, contentDescription = "Share page", tint = colors.textPrimary)
          }
        }

        if (isOpen) {
          ShieldsTelemetryStrip(adBlockStatsFlow = adBlockStatsFlow)
        } else {
          Box(modifier = Modifier.fillMaxWidth().height(34.dp).background(colors.background))
        }
        HorizontalDivider(color = colors.border)

        val menuListState = rememberLazyListState()
        LazyColumn(
          state = menuListState,
          flingBehavior = ScrollableDefaults.flingBehavior(),
          contentPadding = PaddingValues(vertical = 6.dp),
          modifier =
            Modifier.weight(1f)
              .fillMaxWidth()
              .testTag("browser_right_menu_list")
        ) {
          item(key = "new_tab", contentType = "menu_action") {
            MenuRow(Icons.Default.Add, "New Tab") { onNewTab(); onDismiss() }
          }
          item(key = "incognito", contentType = "menu_action") {
            MenuRow(Icons.Default.VisibilityOff, "Anonymous / Incognito Browsing") { onNewIncognitoTab(); onDismiss() }
          }
          item(key = "bookmarks", contentType = "menu_action") {
            MenuRow(UdmPixelIcons.Bookmark, "Bookmarks") { onOpenBookmarks(); onDismiss() }
          }
          item(key = "history", contentType = "menu_action") {
            MenuRow(Icons.Default.History, "History") { onOpenHistory(); onDismiss() }
          }
          item(key = "cloudflare_dns", contentType = "menu_toggle") {
            MenuToggleRow(
              icon = Icons.Default.Dns,
              label = "Cloudflare DNS",
              subtitle = "1.1.1.1",
              checked = cloudflareDnsEnabled,
              onToggle = onToggleCloudflareDns,
              modifier = Modifier.testTag("browser_menu_cloudflare_dns")
            )
          }
          item(key = "passwords", contentType = "menu_action") {
            MenuRow(Icons.Default.Key, "Password Manager") { onOpenPasswords(); onDismiss() }
          }
          item(key = "div_1", contentType = "menu_divider") {
            HorizontalDivider(color = colors.border, modifier = Modifier.padding(vertical = 6.dp))
          }
          item(key = "block_ads", contentType = "menu_toggle") {
            MenuToggleRow(
              icon = UdmPixelIcons.Shield,
              label = "Block Ads",
              checked = globalAdBlock,
              onToggle = onToggleGlobalAdBlock
            )
          }
          item(key = "block_popups", contentType = "menu_toggle") {
            MenuToggleRow(
              icon = UdmPixelIcons.Shield,
              label = "Block Pop-up Ads",
              checked = blockPopupAds,
              onToggle = onToggleBlockPopupAds
            )
          }
          item(key = "site_adblock", contentType = "menu_toggle") {
            MenuToggleRow(
              icon = Icons.Default.PublicOff,
              label = "Disable Adblocker on This Website",
              checked = siteAdBlockDisabled,
              onToggle = onToggleSiteAdBlock
            )
          }
          item(key = "div_2", contentType = "menu_divider") {
            HorizontalDivider(color = colors.border, modifier = Modifier.padding(vertical = 6.dp))
          }
          item(key = "capture_media", contentType = "menu_action") {
            MenuRow(Icons.Default.VideoLibrary, "Capture Audio/Video") { onCaptureMedia(); onDismiss() }
          }
          item(key = "page_resources", contentType = "menu_action") {
            MenuRow(UdmPixelIcons.TorrentFile, "View Page Resources") { onViewPageResources(); onDismiss() }
          }
          item(key = "hide_element", contentType = "menu_action") {
            MenuRow(Icons.Default.VisibilityOff, "Hide Element") { onHideElementMode(); onDismiss() }
          }
          item(key = "find_in_page", contentType = "menu_action") {
            MenuRow(Icons.Default.FindInPage, "Find in Page") { onFindInPage(); onDismiss() }
          }
          item(key = "desktop_site", contentType = "menu_toggle") {
            MenuToggleRow(
              icon = Icons.Default.DesktopWindows,
              label = "Desktop Site",
              checked = tab.desktopMode,
              onToggle = onToggleDesktop
            )
          }
          item(key = "copy_link", contentType = "menu_action") {
            MenuRow(Icons.Default.ContentCopy, "Copy Link") { onCopyLink(); onDismiss() }
          }
          item(key = "open_in_app", contentType = "menu_action") {
            MenuRow(Icons.AutoMirrored.Filled.OpenInNew, "Open in App") { onOpenInExternalApp(); onDismiss() }
          }
          item(key = "div_3", contentType = "menu_divider") {
            HorizontalDivider(color = colors.border, modifier = Modifier.padding(vertical = 6.dp))
          }
          item(key = "remember_exit", contentType = "menu_action") {
            MenuRow(Icons.Default.Save, "Remember Tabs & Exit Browser/App") { onRememberTabsAndExit(); onDismiss() }
          }
          item(key = "exit_browser", contentType = "menu_action") {
            MenuRow(Icons.Default.ExitToApp, "Exit Browser/App", tint = colors.error) { onExitBrowser(); onDismiss() }
          }
        }
      }
    }
  }
}

@Composable
private fun ShieldsTelemetryStrip(adBlockStatsFlow: StateFlow<AdBlockStats>) {
  val colors = LocalUdmColors.current
  val adBlockStats by adBlockStatsFlow.collectAsStateWithLifecycle()
  Row(
    modifier = Modifier.fillMaxWidth().background(colors.background).padding(horizontal = 12.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text(
      "Shields: ${adBlockStats.requestsBlocked} blocked",
      style = MaterialTheme.typography.labelMedium.copy(fontFamily = SpaceMonoFontFamily),
      color = colors.downloadActivity,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f)
    )
    Text(
      "${adBlockStats.popupsBlocked} popups • ${adBlockStats.trackersBlocked} trackers",
      style = MaterialTheme.typography.labelMedium.copy(fontFamily = SpaceMonoFontFamily),
      color = colors.textSecondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
  }
}

@Composable
private fun MenuRow(
  icon: ImageVector,
  label: String,
  tint: Color? = null,
  onClick: () -> Unit
) {
  val colors = LocalUdmColors.current
  val effectiveTint = tint ?: colors.textPrimary
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clickable(onClick = onClick)
        .padding(horizontal = 14.dp, vertical = 11.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Icon(icon, contentDescription = null, tint = tint ?: colors.textSecondary, modifier = Modifier.size(20.dp))
    Spacer(Modifier.width(12.dp))
    Text(
      text = label,
      style = MaterialTheme.typography.bodyMedium,
      color = effectiveTint,
      fontWeight = FontWeight.Medium,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis
    )
  }
}

@Composable
private fun MenuToggleRow(
  icon: ImageVector,
  label: String,
  subtitle: String? = null,
  checked: Boolean,
  onToggle: () -> Unit,
  modifier: Modifier = Modifier
) {
  val colors = LocalUdmColors.current
  Row(
    modifier =
      modifier.fillMaxWidth()
        .clickable(onClick = onToggle)
        .padding(horizontal = 14.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Icon(icon, contentDescription = null, tint = if (checked) colors.accent else colors.textSecondary, modifier = Modifier.size(20.dp))
    Spacer(Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        label,
        style = MaterialTheme.typography.bodyMedium,
        color = colors.textPrimary,
        fontWeight = FontWeight.Medium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
      )
      if (!subtitle.isNullOrBlank()) {
        Text(
          subtitle,
          style = MaterialTheme.typography.labelSmall,
          color = if (checked) colors.accent else colors.textSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
      }
    }
    Spacer(Modifier.width(8.dp))
    UdmToggleSwitch(checked = checked, onCheckedChange = { onToggle() })
  }
}

@Composable
private fun TabDrawerRow(
  tabId: String,
  title: String,
  host: String,
  isIncognito: Boolean,
  isActive: Boolean,
  isReordering: Boolean,
  index: Int,
  lastIndex: Int,
  onSetReordering: (Boolean) -> Unit,
  onReorder: (from: Int, to: Int) -> Unit,
  onSelectTab: (String) -> Unit,
  onCloseTab: (String) -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier
) {
  val colors = LocalUdmColors.current
  val currentIndex by rememberUpdatedState(index)
  val currentLastIndex by rememberUpdatedState(lastIndex)
  val currentIsReordering by rememberUpdatedState(isReordering)
  var dragY by remember { mutableFloatStateOf(0f) }

  Box(
    modifier =
      modifier.fillMaxWidth()
        .drawWithCache {
          val radiusPx = 12.dp.toPx()
          val cr = CornerRadius(radiusPx, radiusPx)
          val activeStroke = 1.5.dp.toPx()
          val normalStroke = 1.dp.toPx()
          val activeHalf = activeStroke / 2f
          val normalHalf = normalStroke / 2f
          val activeStyle = Stroke(width = activeStroke)
          val normalStyle = Stroke(width = normalStroke)
          onDrawBehind {
            val strokePx = if (isActive) activeStroke else normalStroke
            val half = if (isActive) activeHalf else normalHalf
            val bgColor = if (isActive) colors.raised else colors.background
            val borderColor = if (isActive) colors.accent else colors.border
            val borderStroke = if (isActive) activeStyle else normalStyle
            drawRoundRect(color = bgColor, cornerRadius = cr)
            drawRoundRect(
              color = borderColor,
              topLeft = Offset(half, half),
              size = Size(size.width - strokePx, size.height - strokePx),
              cornerRadius = cr,
              style = borderStroke
            )
          }
        }
        .pointerInput(tabId) {
          detectDragGesturesAfterLongPress(
            onDragStart = {
              onSetReordering(true)
              dragY = 0f
            },
            onDrag = { change, dragAmount ->
              change.consume()
              dragY += dragAmount.y
              val idx = currentIndex
              if (dragY > 68f && idx < currentLastIndex) {
                onReorder(idx, idx + 1)
                dragY = 0f
              } else if (dragY < -68f && idx > 0) {
                onReorder(idx, idx - 1)
                dragY = 0f
              }
            },
            onDragEnd = { dragY = 0f }
          )
        }
        .clickable {
          if (!currentIsReordering) {
            onSelectTab(tabId)
            onDismiss()
          }
        }
        .testTag("tab_drawer_item_$tabId")
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Box(
        modifier =
          Modifier.size(32.dp)
            .drawWithCache {
              val cr = CornerRadius(8.dp.toPx(), 8.dp.toPx())
              val pillColor =
                if (isIncognito) colors.downloadActivity.copy(alpha = 0.2f)
                else colors.card
              onDrawBehind {
                drawRoundRect(color = pillColor, cornerRadius = cr)
              }
            },
        contentAlignment = Alignment.Center
      ) {
        Icon(
          imageVector = if (isIncognito) Icons.Default.VisibilityOff else UdmPixelIcons.Globe,
          contentDescription = null,
          tint = if (isActive) colors.accent else colors.textSecondary,
          modifier = Modifier.size(17.dp)
        )
      }
      Spacer(Modifier.width(8.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = title,
          style = MaterialTheme.typography.bodyMedium,
          color = if (isActive) colors.accent else colors.textPrimary,
          fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
        Text(
          text = if (isIncognito) "Incognito • $host" else host,
          style = MaterialTheme.typography.labelSmall,
          color = colors.textSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
      }
      if (isReordering) {
        IconButton(
          onClick = { if (index > 0) onReorder(index, index - 1) },
          enabled = index > 0,
          modifier = Modifier.size(36.dp)
        ) {
          Icon(
            Icons.Default.ArrowUpward,
            contentDescription = "Move up",
            tint = colors.textPrimary,
            modifier = Modifier.size(18.dp)
          )
        }
        IconButton(
          onClick = { if (index < lastIndex) onReorder(index, index + 1) },
          enabled = index < lastIndex,
          modifier = Modifier.size(36.dp)
        ) {
          Icon(
            Icons.Default.ArrowDownward,
            contentDescription = "Move down",
            tint = colors.textPrimary,
            modifier = Modifier.size(18.dp)
          )
        }
      } else {
        IconButton(
          onClick = { onCloseTab(tabId) },
          modifier = Modifier.size(36.dp)
        ) {
          Icon(
            Icons.Default.Close,
            contentDescription = "Close tab",
            tint = colors.textSecondary,
            modifier = Modifier.size(18.dp)
          )
        }
      }
    }
  }
}

private fun extractHostFast(url: String): String {
  if (url.isBlank()) return "Start Page"
  val schemeEnd = url.indexOf("://")
  val start = if (schemeEnd >= 0) schemeEnd + 3 else 0
  if (start >= url.length) return "Start Page"
  var end = url.length
  val slash = url.indexOf('/', start)
  if (slash in start until end) end = slash
  val query = url.indexOf('?', start)
  if (query in start until end) end = query
  val hash = url.indexOf('#', start)
  if (hash in start until end) end = hash
  val authority = url.substring(start, end)
  val at = authority.lastIndexOf('@')
  val hostPort = if (at >= 0) authority.substring(at + 1) else authority
  val colon = hostPort.indexOf(':')
  val host = if (colon >= 0) hostPort.substring(0, colon) else hostPort
  return host.ifBlank { "Start Page" }
}

