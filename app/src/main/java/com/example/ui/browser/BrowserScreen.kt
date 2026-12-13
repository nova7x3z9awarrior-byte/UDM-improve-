package com.example.ui.browser

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.UdmApplication
import com.example.data.BookmarkEntity
import com.example.data.TransferKind
import com.example.engine.FormatUtils
import com.example.engine.MediaSniffer
import com.example.engine.VideoExtractorEngine
import com.example.ui.icons.UdmPixelIcons
import com.example.ui.theme.LocalUdmColors
import com.example.ui.theme.SpaceMonoFontFamily
import com.example.ui.transfers.RefreshLinkDialog
import com.example.viewmodel.MainTab
import com.example.viewmodel.PendingDownloadConfirm
import com.example.viewmodel.UdmViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun BrowserScreen(
  viewModel: UdmViewModel,
  onNavigateTab: (MainTab) -> Unit,
  onExitApp: () -> Unit,
  modifier: Modifier = Modifier
) {
  val colors = LocalUdmColors.current
  val context = LocalContext.current
  val density = LocalDensity.current
  val app = context.applicationContext as UdmApplication
  val keyboard = LocalSoftwareKeyboardController.current
  val focusManager = LocalFocusManager.current
  val textToolbar = LocalTextToolbar.current
  val hostView = LocalView.current
  val addressFocusRequester = remember { FocusRequester() }
  var isAddressFocused by remember { mutableStateOf(false) }
  var urlBarBoundsInRoot by remember { mutableStateOf(Rect.Zero) }
  var customVideoView by remember { mutableStateOf<View?>(null) }
  var customVideoCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
  var fullscreenVideoIsPortrait by remember { mutableStateOf<Boolean?>(null) }
  val isFullscreenVideo = customVideoView != null

  LaunchedEffect(isFullscreenVideo) {
    viewModel.setBrowserFullscreenVideo(isFullscreenVideo)
    if (!isFullscreenVideo) {
      fullscreenVideoIsPortrait = null
    }
  }
  DisposableEffect(Unit) {
    onDispose {
      runCatching { customVideoCallback?.onCustomViewHidden() }
      customVideoView = null
      customVideoCallback = null
      viewModel.setBrowserFullscreenVideo(false)
    }
  }
  DisposableEffect(customVideoView) {
    val videoView = customVideoView
    val activity = context.findActivity()
    val contentRoot = activity?.findViewById<ViewGroup>(android.R.id.content)
    if (videoView != null && contentRoot != null) {
      (videoView.parent as? ViewGroup)?.removeView(videoView)
      val overlay =
        FrameLayout(activity).apply {
          setBackgroundColor(android.graphics.Color.BLACK)
          isClickable = true
          addView(
            videoView,
            FrameLayout.LayoutParams(
              ViewGroup.LayoutParams.MATCH_PARENT,
              ViewGroup.LayoutParams.MATCH_PARENT
            )
          )
        }
      contentRoot.addView(
        overlay,
        ViewGroup.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT,
          ViewGroup.LayoutParams.MATCH_PARENT
        )
      )
      onDispose {
        (videoView.parent as? ViewGroup)?.removeView(videoView)
        contentRoot.removeView(overlay)
      }
    } else {
      onDispose {}
    }
  }
  DisposableEffect(isFullscreenVideo) {
    val activity = context.findActivity()
    val window = activity?.window
    if (isFullscreenVideo && activity != null && window != null) {
      val prevOrientation = activity.requestedOrientation
      val insetsController = WindowCompat.getInsetsController(window, hostView)
      insetsController.systemBarsBehavior =
        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
      insetsController.hide(WindowInsetsCompat.Type.systemBars())
      onDispose {
        insetsController.show(WindowInsetsCompat.Type.systemBars())
        activity.requestedOrientation = prevOrientation
      }
    } else {
      onDispose {}
    }
  }

  val tabs by viewModel.browserTabs.collectAsStateWithLifecycle()
  val activeTabId by viewModel.activeBrowserTabId.collectAsStateWithLifecycle()
  val activeTab = tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()
  LaunchedEffect(activeTab.id) {
    if (customVideoView != null) {
      runCatching { customVideoCallback?.onCustomViewHidden() }
      customVideoView = null
      customVideoCallback = null
    }
  }
  val pullProgressState = remember(activeTab.id) { mutableFloatStateOf(0f) }
  var isPullRefreshing by remember(activeTab.id) { mutableStateOf(false) }
  val activeLoadProgress = remember(activeTab.id) { mutableIntStateOf(activeTab.progress) }
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  LaunchedEffect(
    isFullscreenVideo,
    settings.fullscreenAutoRotate,
    settings.smartFullscreenVideoOrientation,
    fullscreenVideoIsPortrait
  ) {
    if (!isFullscreenVideo) return@LaunchedEffect
    val activity = context.findActivity() ?: return@LaunchedEffect
    val desiredOrientation =
      if (settings.smartFullscreenVideoOrientation) {
        when (fullscreenVideoIsPortrait) {
          true -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
          false -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
          null ->
            if (settings.fullscreenAutoRotate) ActivityInfo.SCREEN_ORIENTATION_SENSOR
            else ActivityInfo.SCREEN_ORIENTATION_LOCKED
        }
      } else {
        if (settings.fullscreenAutoRotate) ActivityInfo.SCREEN_ORIENTATION_SENSOR
        else ActivityInfo.SCREEN_ORIENTATION_LOCKED
      }
    if (activity.requestedOrientation != desiredOrientation) {
      activity.requestedOrientation = desiredOrientation
    }
  }
  val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
  val history by viewModel.history.collectAsStateWithLifecycle()
  val credentials by viewModel.savedCredentials.collectAsStateWithLifecycle()
  val siteRules by viewModel.siteRules.collectAsStateWithLifecycle()
  val isScanningMedia by viewModel.isScanningBrowserMedia.collectAsStateWithLifecycle()
  val pendingPopupPrompt by viewModel.pendingPopupPrompt.collectAsStateWithLifecycle()
  val pendingDownloadConfirm by viewModel.pendingDownloadConfirm.collectAsStateWithLifecycle()
  val activeRelinkTarget by viewModel.activeRelinkTarget.collectAsStateWithLifecycle()
  var showManualRelinkDialog by remember { mutableStateOf(false) }

  val coroutineScope = rememberCoroutineScope()
  val drawerWidthPx = with(density) { 285.dp.toPx() }
  val quickOpenThresholdPx = with(density) { 14.dp.toPx() }
  val tabDrawerAnim = remember { Animatable(0f) }
  var dragFractionOverride by remember { mutableFloatStateOf(-1f) }
  var isEdgeDragging by remember { mutableStateOf(false) }
  fun currentTabDrawerFraction(): Float =
    if (dragFractionOverride >= 0f) dragFractionOverride else tabDrawerAnim.value
  val isTabDrawerOpen by remember { derivedStateOf { currentTabDrawerFraction() > 0.01f } }
  var isTabReordering by remember { mutableStateOf(false) }

  fun openTabDrawer() {
    val startVal = currentTabDrawerFraction().coerceIn(0f, 1f)
    dragFractionOverride = -1f
    coroutineScope.launch {
      if (tabDrawerAnim.value != startVal) tabDrawerAnim.snapTo(startVal)
      tabDrawerAnim.animateTo(
        1f,
        spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)
      )
    }
  }

  fun closeTabDrawer() {
    val startVal = currentTabDrawerFraction().coerceIn(0f, 1f)
    dragFractionOverride = -1f
    isTabReordering = false
    coroutineScope.launch {
      if (tabDrawerAnim.value != startVal) tabDrawerAnim.snapTo(startVal)
      tabDrawerAnim.animateTo(
        0f,
        spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow)
      )
    }
  }

  fun settleTabDrawerOpening(velocityX: Float, totalDragX: Float = 0f) {
    val startVal = currentTabDrawerFraction().coerceIn(0f, 1f)
    dragFractionOverride = -1f
    val shouldOpen = velocityX > 35f || totalDragX >= 6f || startVal >= 0.02f
    if (!shouldOpen) isTabReordering = false
    coroutineScope.launch {
      if (tabDrawerAnim.value != startVal) tabDrawerAnim.snapTo(startVal)
      tabDrawerAnim.animateTo(
        targetValue = if (shouldOpen) 1f else 0f,
        initialVelocity = (velocityX / drawerWidthPx).coerceIn(-4f, 4f),
        animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)
      )
    }
  }

  fun settleTabDrawerClosing(velocityX: Float) {
    val startVal = currentTabDrawerFraction().coerceIn(0f, 1f)
    dragFractionOverride = -1f
    val shouldClose = velocityX < -35f || (velocityX <= 35f && startVal <= 0.96f)
    if (shouldClose) isTabReordering = false
    coroutineScope.launch {
      if (tabDrawerAnim.value != startVal) tabDrawerAnim.snapTo(startVal)
      tabDrawerAnim.animateTo(
        targetValue = if (shouldClose) 0f else 1f,
        initialVelocity = (velocityX / drawerWidthPx).coerceIn(-4f, 4f),
        animationSpec = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow)
      )
    }
  }

  val currentHost = remember(activeTab.url) { runCatching { Uri.parse(activeTab.url).host.orEmpty() }.getOrDefault("") }
  val siteAdBlockDisabled = remember(siteRules, currentHost) {
    siteRules.firstOrNull { it.host.equals(currentHost, ignoreCase = true) }?.adBlockDisabled == true
  }
  val effectivePopupPolicy =
    remember(siteRules, currentHost, settings.popupPolicy) {
      app.adBlockEngine.getPopupPolicyForHost(currentHost, settings.popupPolicy)
    }
  val frequentSites =
    remember(history, settings.startPageShowFrequent) {
      if (!settings.startPageShowFrequent) emptyList()
      else {
        history
          .asSequence()
          .filter { it.url.startsWith("http://", true) || it.url.startsWith("https://", true) }
          .groupBy { h ->
            runCatching { Uri.parse(h.url).host.orEmpty().removePrefix("www.") }.getOrDefault("").lowercase()
          }
          .filterKeys { it.isNotBlank() }
          .entries
          .sortedByDescending { it.value.size }
          .take(6)
          .map { (host, items) ->
            val latest = items.maxByOrNull { it.visitedAt } ?: items.first()
            Triple(host, latest.title.ifBlank { host }, latest.url)
          }
      }
    }

  LaunchedEffect(activeTab.id, activeTab.isLoading, isPullRefreshing) {
    if (isPullRefreshing) {
      if (!activeTab.isLoading) {
        delay(350)
        isPullRefreshing = false
      } else {
        delay(12_000)
        isPullRefreshing = false
      }
    }
  }

  var showRightMenu by remember { mutableStateOf(false) }
  val rightMenuFraction = remember { Animatable(0f) }
  LaunchedEffect(showRightMenu) {
    rightMenuFraction.animateTo(
      targetValue = if (showRightMenu) 1f else 0f,
      animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
    )
  }
  var showBookmarksDialog by remember { mutableStateOf(false) }
  var showHistoryDialog by remember { mutableStateOf(false) }
  var showPasswordsDialog by remember { mutableStateOf(false) }
  var showResourcesDialog by remember { mutableStateOf(false) }
  var showDetectedDownloadsDialog by remember { mutableStateOf(false) }
  var showFindBar by remember { mutableStateOf(false) }
  var findQuery by remember { mutableStateOf("") }
  var hideElementMode by remember { mutableStateOf(false) }
  var contextMenuTarget by remember { mutableStateOf<WebViewContextTarget?>(null) }

  var addressInput by remember(activeTab.id) {
    mutableStateOf(TextFieldValue(activeTab.url, selection = TextRange(activeTab.url.length)))
  }
  var hasUserEditedAddress by remember(activeTab.id) { mutableStateOf(false) }
  var remoteSuggestions by remember(activeTab.id) { mutableStateOf<List<String>>(emptyList()) }

  fun dismissAddressBarFocus() {
    hasUserEditedAddress = false
    if (textToolbar.status == TextToolbarStatus.Shown) {
      runCatching { textToolbar.hide() }
    }
    if (isAddressFocused) {
      focusManager.clearFocus()
    }
    keyboard?.hide()
  }

  LaunchedEffect(activeTab.url, isAddressFocused) {
    if (!isAddressFocused) {
      hasUserEditedAddress = false
      if (addressInput.text != activeTab.url || !addressInput.selection.collapsed) {
        addressInput = TextFieldValue(activeTab.url, selection = TextRange.Zero)
      }
    }
  }
  LaunchedEffect(isAddressFocused) {
    if (isAddressFocused) {
      keyboard?.show()
    } else {
      hasUserEditedAddress = false
      remoteSuggestions = emptyList()
      if (textToolbar.status == TextToolbarStatus.Shown) {
        runCatching { textToolbar.hide() }
      }
    }
  }

  LaunchedEffect(isAddressFocused, hasUserEditedAddress, addressInput.text, settings.searchEngine, activeTab.isIncognito) {
    val q = addressInput.text.trim()
    if (!isAddressFocused || !hasUserEditedAddress || q.isBlank()) {
      remoteSuggestions = emptyList()
      return@LaunchedEffect
    }
    delay(130)
    remoteSuggestions = viewModel.fetchBrowserSearchSuggestions(q, settings.searchEngine, activeTab.isIncognito)
  }

  val addressSuggestions by remember(
    isAddressFocused,
    hasUserEditedAddress,
    addressInput.text,
    history,
    bookmarks,
    remoteSuggestions
  ) {
    derivedStateOf {
      if (!isAddressFocused || !hasUserEditedAddress || addressInput.text.isBlank()) {
        emptyList()
      } else {
        buildAddressSuggestions(
          query = addressInput.text,
          history = history,
          bookmarks = bookmarks,
          remoteSuggestions = remoteSuggestions
        )
      }
    }
  }
  val showAddressSuggestions =
    isAddressFocused &&
      hasUserEditedAddress &&
      addressInput.text.isNotBlank() &&
      addressSuggestions.isNotEmpty()

  BackHandler(enabled = true) {
    when {
      customVideoView != null -> {
        customVideoCallback?.onCustomViewHidden()
        customVideoView = null
        customVideoCallback = null
        fullscreenVideoIsPortrait = null
      }
      contextMenuTarget != null -> contextMenuTarget = null
      showRightMenu -> showRightMenu = false
      isTabDrawerOpen -> {
        if (isTabReordering) isTabReordering = false else closeTabDrawer()
      }
      pendingPopupPrompt?.tabId == activeTab.id -> {
        pendingPopupPrompt?.let { prompt ->
          viewModel.logBlockedPopup(
            prompt.sourceHost,
            prompt.targetUrl,
            "Blocked by dismissing pop-up prompt"
          )
        }
        viewModel.dismissPopupPrompt()
      }
      pendingDownloadConfirm != null -> viewModel.dismissDownloadConfirm()
      showDetectedDownloadsDialog -> showDetectedDownloadsDialog = false
      showBookmarksDialog -> showBookmarksDialog = false
      showHistoryDialog -> showHistoryDialog = false
      showPasswordsDialog -> showPasswordsDialog = false
      showResourcesDialog -> showResourcesDialog = false
      showFindBar -> {
        showFindBar = false
        viewModel.webViewPool[activeTab.id]?.clearMatches()
      }
      hideElementMode -> hideElementMode = false
      isAddressFocused -> dismissAddressBarFocus()
      viewModel.webViewPool[activeTab.id]?.canGoBack() == true -> {
        if (viewModel.tryAcquireBackAction()) {
          viewModel.webViewPool[activeTab.id]?.goBack()
        }
      }
      viewModel.handleBrowserBackTabStep() -> Unit
      else -> {
        if (viewModel.tryAcquireBackAction()) {
          onNavigateTab(MainTab.TRANSFERS)
        }
      }
    }
  }

  fun navigateActiveTab(rawInput: String) {
    val resolved = viewModel.resolveSearchEngineUrl(rawInput, settings)
    viewModel.updateTabState(activeTab.id) {
      it.copy(url = resolved, isLoading = true)
    }
    viewModel.switchDetectionServerSession(
      tabId = activeTab.id,
      serverIdentity = "nav",
      pageUrl = resolved,
      videoPageIdentity = resolved.substringBefore('#')
    )
    val wv = viewModel.webViewPool[activeTab.id]
    val headers = app.adBlockEngine.gpcRequestHeaders(settings.sendGpcSignal)
    if (wv != null) {
      if (headers.isNotEmpty()) wv.loadUrl(resolved, headers) else wv.loadUrl(resolved)
    }
  }

  val visibleDetectedMedia =
    remember(activeTab.detectedMedia, settings.hideSmallDetectedFiles, settings.minDetectedMediaSizeKb) {
      val minBytes = (settings.minDetectedMediaSizeKb.coerceAtLeast(0)).toLong() * 1024L
      if (!settings.hideSmallDetectedFiles || minBytes <= 0L) activeTab.detectedMedia
      else activeTab.detectedMedia.filterNot { MediaSniffer.isSmallMediaItem(it, minBytes) }
    }

  Box(modifier = modifier.fillMaxSize().background(colors.background)) {
    Column(modifier = Modifier.fillMaxSize()) {
      BrowserTopAddressBar(
        tabCount = tabs.size,
        activeUrl = activeTab.url,
        isIncognito = activeTab.isIncognito,
        detectedMediaCount = visibleDetectedMedia.size,
        isAddressFocused = isAddressFocused,
        hasUserEditedAddress = hasUserEditedAddress,
        addressInput = addressInput,
        urlBarBoundsInRoot = urlBarBoundsInRoot,
        addressFocusRequester = addressFocusRequester,
        keyboard = keyboard,
        onUrlBarBoundsChanged = { urlBarBoundsInRoot = it },
        onOpenTabDrawer = { openTabDrawer() },
        onAddressSurfaceTap = {
          hasUserEditedAddress = false
          addressInput = TextFieldValue(activeTab.url, selection = TextRange(activeTab.url.length))
          addressFocusRequester.requestFocus()
          keyboard?.show()
        },
        onAddressInputChanged = { addressInput = it },
        onHasUserEditedChanged = { hasUserEditedAddress = it },
        onFocusChanged = { focused ->
          val gaining = focused && !isAddressFocused
          isAddressFocused = focused
          if (gaining) {
            hasUserEditedAddress = false
            if (!addressInput.selection.collapsed) {
              addressInput = TextFieldValue(
                addressInput.text,
                selection = TextRange(addressInput.text.length)
              )
            }
            keyboard?.show()
          } else if (!focused) {
            hasUserEditedAddress = false
          }
        },
        onDismissAddressFocus = { dismissAddressBarFocus() },
        onNavigate = { navigateActiveTab(it) },
        onRefresh = {
          dismissAddressBarFocus()
          activeLoadProgress.intValue = 5
          viewModel.updateTabState(activeTab.id) { it.copy(isLoading = true, progress = 5) }
          val wv = viewModel.webViewPool[activeTab.id]
          if (wv != null && !wv.url.isNullOrBlank()) {
            wv.reload()
          } else {
            navigateActiveTab(activeTab.url)
          }
        },
        onOpenDetectedMedia = {
          if (activeTab.url.isNotBlank()) {
            viewModel.webViewPool[activeTab.id]?.evaluateJavascript(MEDIA_SCAN_JS, null)
            viewModel.inspectTabMediaDownloads(activeTab.id)
          }
          showDetectedDownloadsDialog = true
        },
        onOpenRightMenu = { showRightMenu = true }
      )

      BrowserLoadProgressBar(
        isLoading = activeTab.isLoading,
        progressProvider = { activeLoadProgress.intValue }
      )

      activeRelinkTarget?.let { relink ->
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .background(colors.accentContainer)
              .padding(horizontal = 12.dp, vertical = 6.dp)
              .testTag("browser_relink_banner"),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          Icon(
            imageVector = Icons.Default.Refresh,
            contentDescription = "Refreshing link",
            tint = colors.accent,
            modifier = Modifier.size(16.dp)
          )
          Text(
            text = "Capture new link for: ${relink.title}",
            color = colors.textPrimary,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
          )
          TextButton(
            onClick = { showManualRelinkDialog = true },
            modifier = Modifier.testTag("browser_relink_paste_button")
          ) {
            Text("Paste URL", color = colors.accent, fontWeight = FontWeight.SemiBold)
          }
          TextButton(
            onClick = { viewModel.cancelBrowserRefreshLink() },
            modifier = Modifier.testTag("browser_relink_cancel_button")
          ) {
            Text("Cancel", color = colors.textSecondary)
          }
        }
      }

      AnimatedVisibility(visible = showFindBar, enter = expandVertically(), exit = shrinkVertically()) {
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .drawWithCache {
                val stroke = 1.dp.toPx()
                val strokeStyle = Stroke(stroke)
                val topLeft = Offset(stroke / 2f, stroke / 2f)
                val borderSize = Size(size.width - stroke, size.height - stroke)
                val bgColor = colors.raised
                val borderColor = colors.border
                onDrawBehind {
                  drawRect(color = bgColor)
                  drawRect(
                    color = borderColor,
                    topLeft = topLeft,
                    size = borderSize,
                    style = strokeStyle
                  )
                }
              }
              .padding(horizontal = 12.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          BasicTextField(
            value = findQuery,
            onValueChange = { q ->
              findQuery = q
              viewModel.webViewPool[activeTab.id]?.findAllAsync(q)
            },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
            cursorBrush = SolidColor(colors.accent),
            modifier = Modifier.weight(1f)
          )
          IconButton(onClick = { viewModel.webViewPool[activeTab.id]?.findNext(false) }, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.ArrowUpward, contentDescription = "Previous", tint = colors.textPrimary, modifier = Modifier.size(18.dp))
          }
          IconButton(onClick = { viewModel.webViewPool[activeTab.id]?.findNext(true) }, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Default.ArrowDownward, contentDescription = "Next", tint = colors.textPrimary, modifier = Modifier.size(18.dp))
          }
          IconButton(
            onClick = {
              showFindBar = false
              findQuery = ""
              viewModel.webViewPool[activeTab.id]?.clearMatches()
            },
            modifier = Modifier.size(36.dp)
          ) {
            Icon(Icons.Default.Close, contentDescription = "Close find", tint = colors.textSecondary, modifier = Modifier.size(18.dp))
          }
        }
      }

      AnimatedVisibility(visible = hideElementMode) {
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .background(colors.accentContainer)
              .padding(horizontal = 14.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween
        ) {
          Text(
            "Tap any page banner/element to hide it on $currentHost",
            color = colors.accent,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f)
          )
          TextButton(onClick = { hideElementMode = false }) {
            Text("Done", color = colors.accent, fontWeight = FontWeight.Bold)
          }
        }
      }

      Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
        if (activeTab.url.isBlank()) {
          BrowserStartPage(
            showFrequent = settings.startPageShowFrequent && frequentSites.isNotEmpty(),
            showBookmarks = settings.startPageShowBookmarks && bookmarks.isNotEmpty(),
            frequentSites = frequentSites,
            bookmarks = bookmarks,
            onNavigate = { navigateActiveTab(it) }
          )
        } else {
          key(activeTab.id, activeTab.renderGeneration) {
            UdmWebViewContainer(
              tabId = activeTab.id,
              initialUrl = activeTab.url,
              initialScrollX = activeTab.scrollX,
              initialScrollY = activeTab.scrollY,
              desktopMode = activeTab.desktopMode,
              textZoomPercent = settings.textSizePercent,
              darkPages = settings.darkPagesEnabled && colors.isDark,
              isIncognito = activeTab.isIncognito,
              globalAdBlock = settings.adBlockEnabled,
              cosmeticEnabled = settings.cosmeticFilteringEnabled,
              blockPopupAds = settings.blockPopupAds,
              redirectProtection = settings.redirectProtection,
              popupPolicy = effectivePopupPolicy,
              hideElementMode = hideElementMode,
              pullToRefreshEnabled = settings.pullToRefreshEnabled,
              isPullRefreshing = isPullRefreshing,
              sendGpcSignal = settings.sendGpcSignal,
              stripTrackingParams = settings.stripTrackingParams,
              httpsFirst = settings.httpsFirst,
              softwareLayerFallback = activeTab.softwareLayerFallback,
              webViewPool = viewModel.webViewPool,
              app = app,
              onWebViewActivated = {
                viewModel.touchBrowserWebView(activeTab.id)
                viewModel.clearTabHibernation(activeTab.id)
              },
              onDetectedSubtitle = { subUrl, lang, label ->
                viewModel.recordDetectedSubtitle(
                  tabId = activeTab.id,
                  url = subUrl,
                  language = lang,
                  label = label,
                  referer = activeTab.url,
                  userAgent = viewModel.webViewPool[activeTab.id]?.settings?.userAgentString.orEmpty()
                )
              },
              onProgressUpdate = { p -> activeLoadProgress.intValue = p },
              onStateChange = { title, url, loading, progress, canBack, canFwd ->
                activeLoadProgress.intValue = progress
                viewModel.updateTabState(activeTab.id) {
                  it.copy(
                    title = title.ifBlank { it.title },
                    url = url.ifBlank { it.url },
                    isLoading = loading,
                    progress = progress,
                    canGoBack = canBack,
                    canGoForward = canFwd,
                    isSecure = url.startsWith("https://")
                  )
                }
                viewModel.updateSessionMediaTitles(activeTab.id, "", url)
              },
              onPageFinished = { title, url ->
                isPullRefreshing = false
                viewModel.recordHistoryIfAllowed(activeTab, title, url)
                viewModel.updateSessionMediaTitles(activeTab.id, "", url)
              },
              onPageNavigationReset = { pageUrl ->
                viewModel.switchDetectionServerSession(
                  tabId = activeTab.id,
                  serverIdentity = "page",
                  pageUrl = pageUrl,
                  videoPageIdentity = pageUrl.substringBefore('#')
                )
              },
              onServerSwitched = { serverId, pageUrl ->
                viewModel.switchDetectionServerSession(
                  tabId = activeTab.id,
                  serverIdentity = serverId,
                  pageUrl = pageUrl,
                  videoPageIdentity = pageUrl.substringBefore('#')
                )
                viewModel.webViewPool[activeTab.id]?.let { wv ->
                  (wv.tag as? WebViewThreadSafeState)?.sessionDetectedUrls?.clear()
                  wv.postDelayed({
                    wv.evaluateJavascript(MEDIA_SCAN_JS, null)
                    viewModel.inspectTabMediaDownloads(activeTab.id)
                  }, 420L)
                }
              },
              onBuildUserScriptsJs = { pageUrl -> viewModel.buildUserScriptsJsForUrl(pageUrl) },
              onLongPressContext = { ctxTarget -> contextMenuTarget = ctxTarget },
              onDetectedMedia = { item, isVideoSpecific ->
                viewModel.recordDetectedMedia(activeTab.id, item, isCandidateVideoSpecific = isVideoSpecific)
              },
              onPageMediaTitle = { mediaTitle, isVideoSpecific ->
                viewModel.updateSessionMediaTitles(
                  tabId = activeTab.id,
                  rawTitle = mediaTitle,
                  pageUrlHint = activeTab.url,
                  isVideoSpecific = isVideoSpecific
                )
              },
              onVideoMetadataFound = { mediaUrl, metaTitle, isVideoSpecific ->
                viewModel.recordVideoMetadataEntry(activeTab.id, mediaUrl, metaTitle, isVideoSpecific)
              },
              onRecordResource = { url -> viewModel.recordPageResource(activeTab.id, url) },
              onDownloadRequest = { url, mime ->
                if (activeRelinkTarget != null) {
                  viewModel.applyBrowserRelinkUrl(
                    newUrl = url,
                    referer = activeTab.url,
                    userAgent = viewModel.webViewPool[activeTab.id]?.settings?.userAgentString.orEmpty(),
                    sourcePageUrl = activeTab.url
                  )
                } else if (url.startsWith("magnet:", ignoreCase = true) || settings.addWithoutAsking) {
                  viewModel.addLinkFromInput(url, referer = activeTab.url)
                } else {
                  viewModel.openDownloadConfirm(
                    PendingDownloadConfirm(
                      url = url,
                      title = FormatUtils.guessFileName(url, mimeType = mime),
                      sourcePageUrl = activeTab.url,
                      referer = activeTab.url,
                      mimeType = mime,
                      kind =
                        when {
                          url.contains(".m3u8", true) -> TransferKind.HLS
                          url.contains(".mpd", true) -> TransferKind.DASH
                          mime.startsWith("video/", true) -> TransferKind.VIDEO
                          mime.startsWith("audio/", true) -> TransferKind.AUDIO
                          else -> TransferKind.DIRECT
                        },
                      isStream = url.contains(".m3u8", true) || url.contains(".mpd", true)
                    )
                  )
                }
              },
              onPopupNewTab = { popupUrl -> viewModel.newBrowserTab(popupUrl, activeTab.isIncognito) },
              onAskPopup = { sourceHost, targetUrl -> viewModel.showPopupPrompt(activeTab.id, sourceHost, targetUrl) },
              onLogBlockedPopup = { sourceHost, targetUrl, reason ->
                viewModel.logBlockedPopup(sourceHost, targetUrl, reason)
              },
              onHideElementPicked = { selector -> viewModel.addCustomHideSelector(currentHost, selector) },
              onRendererCrash = { didCrash -> viewModel.recoverCrashedTabWebView(activeTab.id, didCrash) },
              onWebViewTouched = {
                if (isAddressFocused) {
                  dismissAddressBarFocus()
                }
              },
              onPullProgress = { p -> pullProgressState.floatValue = p },
              onPullRefresh = {
                pullProgressState.floatValue = 0f
                isPullRefreshing = true
                activeLoadProgress.intValue = 5
                viewModel.updateTabState(activeTab.id) { it.copy(isLoading = true, progress = 5) }
                viewModel.webViewPool[activeTab.id]?.reload()
              },
              onShowCustomVideo = { view, callback ->
                if (customVideoView != null && customVideoView !== view) {
                  runCatching { customVideoCallback?.onCustomViewHidden() }
                }
                (view.parent as? ViewGroup)?.removeView(view)
                fullscreenVideoIsPortrait = null
                customVideoView = view
                customVideoCallback = callback
              },
              onHideCustomVideo = {
                customVideoView = null
                customVideoCallback = null
                fullscreenVideoIsPortrait = null
              },
              onVideoAspectDetected = { isPortrait -> fullscreenVideoIsPortrait = isPortrait }
            )
          }

          PullToRefreshIndicatorOverlay(
            enabled = settings.pullToRefreshEnabled,
            pullProgressState = pullProgressState,
            isRefreshing = isPullRefreshing,
            modifier = Modifier.align(Alignment.TopCenter).zIndex(10f)
          )
        }

        if (isAddressFocused) {
          Box(
            modifier =
              Modifier.fillMaxSize()
                .zIndex(20f)
                .background(if (showAddressSuggestions) colors.background else Color.Transparent)
                .clickable(
                  interactionSource = remember { MutableInteractionSource() },
                  indication = null
                ) { dismissAddressBarFocus() }
                .testTag("browser_address_dismiss_scrim")
          )
        }

        if (showAddressSuggestions) {
          BrowserAddressSuggestionsDropdown(
            suggestions = addressSuggestions,
            onSelect = { item ->
              dismissAddressBarFocus()
              navigateActiveTab(item.navigationInput)
            },
            onPopulate = { item ->
              if (textToolbar.status == TextToolbarStatus.Shown) {
                runCatching { textToolbar.hide() }
              }
              hasUserEditedAddress = true
              addressInput = TextFieldValue(item.fillInput, selection = TextRange(item.fillInput.length))
              addressFocusRequester.requestFocus()
              keyboard?.show()
            },
            modifier = Modifier.align(Alignment.TopCenter).zIndex(25f)
          )
        }
      }
    }

    if (!showRightMenu && (!isTabDrawerOpen || isEdgeDragging) && customVideoView == null) {
      Box(
        modifier =
          Modifier.align(Alignment.CenterStart)
            .fillMaxHeight()
            .width(28.dp)
            .zIndex(18f)
            .pointerInput(drawerWidthPx, quickOpenThresholdPx) {
              awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                isEdgeDragging = true
                var totalDragX = 0f
                var openedEarly = false
                val tracker = VelocityTracker()
                tracker.addPosition(down.uptimeMillis, down.position)
                try {
                  val dragStart =
                    awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                      tracker.addPosition(change.uptimeMillis, change.position)
                      if (over > 0f) {
                        change.consume()
                        totalDragX = over
                        dragFractionOverride = (over / drawerWidthPx).coerceIn(0f, 1f)
                      }
                    }
                  if (dragStart != null) {
                    if (totalDragX >= quickOpenThresholdPx) {
                      openedEarly = true
                      openTabDrawer()
                    }
                    horizontalDrag(dragStart.id) { change ->
                      val deltaX = change.positionChange().x
                      change.consume()
                      tracker.addPosition(change.uptimeMillis, change.position)
                      if (!openedEarly) {
                        totalDragX += deltaX
                        dragFractionOverride = (totalDragX / drawerWidthPx).coerceIn(0f, 1f)
                        if (totalDragX >= quickOpenThresholdPx) {
                          openedEarly = true
                          openTabDrawer()
                        }
                      }
                    }
                  }
                  if (!openedEarly) {
                    val vx = runCatching { tracker.calculateVelocity().x }.getOrDefault(0f)
                    if (totalDragX > 0f || vx > 35f || currentTabDrawerFraction() > 0.01f) {
                      settleTabDrawerOpening(vx, totalDragX)
                    } else {
                      dragFractionOverride = -1f
                    }
                  }
                } catch (_: CancellationException) {
                  if (!openedEarly && currentTabDrawerFraction() > 0.01f) {
                    openTabDrawer()
                  } else if (!openedEarly) {
                    dragFractionOverride = -1f
                  }
                } finally {
                  isEdgeDragging = false
                }
              }
            }
            .testTag("browser_left_edge_tab_strip")
      )
    }

    val prompt = pendingPopupPrompt
    if (prompt != null && prompt.tabId == activeTab.id) {
      val promptHost =
        remember(prompt.sourceHost, prompt.targetUrl) {
          prompt.sourceHost
            .ifBlank { runCatching { Uri.parse(prompt.targetUrl).host.orEmpty() }.getOrDefault("") }
            .removePrefix("www.")
            .ifBlank { "this site" }
        }
      val blockAndDismiss: () -> Unit = {
        viewModel.logBlockedPopup(
          prompt.sourceHost.ifBlank { promptHost },
          prompt.targetUrl,
          "Blocked by dismissing pop-up prompt"
        )
        viewModel.dismissPopupPrompt()
      }
      Box(
        modifier =
          Modifier.fillMaxSize()
            .zIndex(15f)
            .clickable(
              interactionSource = remember { MutableInteractionSource() },
              indication = null,
              onClick = blockAndDismiss
            )
            .testTag("popup_permission_scrim")
      ) {
        Surface(
          color = colors.card,
          shape = RoundedCornerShape(16.dp),
          border = BorderStroke(1.dp, colors.border),
          shadowElevation = 10.dp,
          modifier =
            Modifier.align(Alignment.BottomCenter)
              .padding(horizontal = 12.dp, vertical = 8.dp)
              .widthIn(max = 360.dp)
              .fillMaxWidth()
              .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
              ) {}
              .testTag("popup_permission_card")
        ) {
          Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(
                text = "Pop-up redirect",
                color = colors.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
              )
              Spacer(Modifier.width(8.dp))
              Text(
                text = promptHost,
                color = colors.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
              )
            }
            Spacer(Modifier.height(8.dp))
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              TextButton(
                onClick = {
                  viewModel.setSitePopupPolicy(promptHost, "ALLOW")
                  viewModel.newBrowserTab(prompt.targetUrl, activeTab.isIncognito)
                  viewModel.dismissPopupPrompt()
                },
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                modifier =
                  Modifier.defaultMinSize(minWidth = 1.dp, minHeight = 36.dp)
                    .testTag("popup_always_allow_button")
              ) {
                Text(
                  text = "Always allow",
                  color = colors.accent,
                  fontSize = 12.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  softWrap = false
                )
              }
              OutlinedButton(
                onClick = {
                  viewModel.newBrowserTab(prompt.targetUrl, activeTab.isIncognito)
                  viewModel.dismissPopupPrompt()
                },
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, colors.border),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                modifier =
                  Modifier.weight(1f)
                    .defaultMinSize(minWidth = 1.dp, minHeight = 36.dp)
                    .testTag("popup_allow_once_button")
              ) {
                Text(
                  text = "Allow once",
                  color = colors.textPrimary,
                  fontSize = 12.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  softWrap = false,
                  overflow = TextOverflow.Ellipsis
                )
              }
              Button(
                onClick = {
                  viewModel.logBlockedPopup(
                    prompt.sourceHost.ifBlank { promptHost },
                    prompt.targetUrl,
                    "Blocked by user prompt"
                  )
                  viewModel.dismissPopupPrompt()
                },
                shape = RoundedCornerShape(10.dp),
                colors =
                  ButtonDefaults.buttonColors(
                    containerColor = colors.error,
                    contentColor = Color(0xFF05070A)
                  ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier =
                  Modifier.defaultMinSize(minWidth = 1.dp, minHeight = 36.dp)
                    .testTag("popup_block_button")
              ) {
                Text(
                  text = "Block",
                  fontSize = 12.sp,
                  fontWeight = FontWeight.Bold,
                  maxLines = 1,
                  softWrap = false
                )
              }
            }
          }
        }
      }
    }

    LeftTabDrawerOverlay(
      drawerFractionProvider = { currentTabDrawerFraction() },
      tabs = tabs,
      activeTabId = activeTab.id,
      isReordering = isTabReordering,
      onSetReordering = { isTabReordering = it },
      onDragDelta = { dragAmount ->
        val base = currentTabDrawerFraction().coerceIn(0f, 1f)
        dragFractionOverride = (base + dragAmount / drawerWidthPx).coerceIn(0f, 1f)
      },
      onDragRelease = { vx -> settleTabDrawerClosing(vx) },
      onDismiss = { closeTabDrawer() },
      onSelectTab = { viewModel.switchBrowserTab(it) },
      onCloseTab = { viewModel.closeBrowserTab(it) },
      onNewTab = { inc -> viewModel.newBrowserTab("", inc) },
      onCloseOtherTabs = { viewModel.closeOtherTabs(activeTab.id) },
      onCloseAllTabs = { viewModel.closeAllTabs() },
      onReorder = { from, to -> viewModel.reorderBrowserTabs(from, to) }
    )

    RightBrowserMenuOverlay(
      menuFractionProvider = { rightMenuFraction.value },
      tab = activeTab,
      globalAdBlock = settings.adBlockEnabled,
      blockPopupAds = settings.blockPopupAds,
      siteAdBlockDisabled = siteAdBlockDisabled,
      cloudflareDnsEnabled = settings.cloudflareDnsEnabled,
      adBlockStatsFlow = viewModel.adBlockStats,
      onDismiss = { showRightMenu = false },
      onBack = { viewModel.webViewPool[activeTab.id]?.goBack() },
      onForward = { viewModel.webViewPool[activeTab.id]?.goForward() },
      onReload = { viewModel.webViewPool[activeTab.id]?.reload() },
      onSharePage = {
        if (activeTab.url.isNotBlank()) {
          val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, activeTab.url)
          }
          runCatching { context.startActivity(Intent.createChooser(intent, "Share link")) }
        }
      },
      onCopyLink = {
        if (activeTab.url.isNotBlank()) viewModel.copyToClipboard("Page link", activeTab.url)
      },
      onFindInPage = { showFindBar = true },
      onToggleDesktop = {
        val next = !activeTab.desktopMode
        viewModel.updateTabState(activeTab.id) { it.copy(desktopMode = next) }
        viewModel.webViewPool[activeTab.id]?.let { wv ->
          wv.settings.userAgentString =
            if (next) "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
            else VideoExtractorEngine.DEFAULT_UA
          wv.reload()
        }
      },
      onNewTab = { viewModel.newBrowserTab("", false) },
      onNewIncognitoTab = { viewModel.newBrowserTab("", true) },
      onToggleBookmark = { viewModel.toggleBookmark(activeTab.title, activeTab.url) },
      onOpenBookmarks = { showBookmarksDialog = true },
      onOpenHistory = { showHistoryDialog = true },
      onToggleCloudflareDns = {
        viewModel.toggleCloudflareDns()
        if (activeTab.url.isNotBlank()) {
          viewModel.webViewPool[activeTab.id]?.reload()
        }
      },
      onOpenPasswords = { showPasswordsDialog = true },
      onToggleGlobalAdBlock = {
        viewModel.updateSettings { it.copy(adBlockEnabled = !it.adBlockEnabled) }
        viewModel.webViewPool[activeTab.id]?.reload()
      },
      onToggleBlockPopupAds = {
        val next = !settings.blockPopupAds
        viewModel.updateSettings {
          it.copy(
            blockPopupAds = next,
            popupPolicy = if (next) "BLOCK" else "ALLOW"
          )
        }
        viewModel.webViewPool[activeTab.id]?.reload()
      },
      onToggleSiteAdBlock = {
        viewModel.toggleSiteAdBlock(currentHost)
        viewModel.webViewPool[activeTab.id]?.reload()
      },
      onCaptureMedia = {
        if (activeTab.url.isNotBlank()) {
          viewModel.webViewPool[activeTab.id]?.evaluateJavascript(MEDIA_SCAN_JS, null)
          viewModel.inspectTabMediaDownloads(activeTab.id)
        }
        showDetectedDownloadsDialog = true
      },
      onViewPageResources = { showResourcesDialog = true },
      onHideElementMode = { hideElementMode = !hideElementMode },
      onOpenInExternalApp = {
        if (activeTab.url.isNotBlank()) {
          runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(activeTab.url)))
          }
        }
      },
      onRememberTabsAndExit = {
        viewModel.updateSettings { it.copy(rememberTabsOnExit = true) }
        viewModel.persistNormalTabs()
        onExitApp()
      },
      onExitBrowser = {
        viewModel.closeAllTabs()
        onExitApp()
      }
    )

    if (customVideoView != null) {
      Box(
        modifier =
          Modifier.fillMaxSize()
            .zIndex(60f)
            .background(Color.Black)
            .testTag("browser_fullscreen_video")
      )
    }
  }

  if (showBookmarksDialog) {
    BookmarksDialog(
      bookmarks = bookmarks,
      currentUrl = activeTab.url,
      currentTitle = activeTab.title,
      onDismiss = { showBookmarksDialog = false },
      onOpenBookmark = { navigateActiveTab(it) },
      onAddCurrent = { viewModel.toggleBookmark(activeTab.title, activeTab.url) },
      onRemove = { viewModel.removeBookmark(it) }
    )
  }

  if (showHistoryDialog) {
    HistoryDialog(
      history = history,
      onDismiss = { showHistoryDialog = false },
      onOpenUrl = { navigateActiveTab(it) },
      onDeleteItem = { viewModel.deleteHistoryItem(it) },
      onClearAll = { viewModel.clearHistory() }
    )
  }

  if (showPasswordsDialog) {
    PasswordManagerDialog(
      credentials = credentials,
      currentHost = currentHost,
      onDismiss = { showPasswordsDialog = false },
      onSaveCredential = { h, u, p -> viewModel.saveCredential(h, u, p) },
      onDeleteCredential = { viewModel.deleteCredential(it) },
      onCopyPassword = { plain -> viewModel.copyToClipboard("Password", plain) }
    )
  }

  if (showDetectedDownloadsDialog) {
    DetectedMediaDownloadsDialog(
      mediaItems = activeTab.detectedMedia,
      defaultFilesFilter = settings.defaultFilesFilter,
      hideSmallFiles = settings.hideSmallDetectedFiles,
      minDetectedMediaSizeKb = settings.minDetectedMediaSizeKb,
      isScanning = isScanningMedia,
      canScan = activeTab.url.isNotBlank(),
      onToggleHideSmallFiles = { next ->
        viewModel.updateSettings { it.copy(hideSmallDetectedFiles = next) }
      },
      onDismissItem = { m -> viewModel.dismissDetectedMedia(activeTab.id, m.url) },
      onClearAll = { viewModel.clearDetectedMedia(activeTab.id) },
      onRescan = {
        if (activeTab.url.isNotBlank()) {
          viewModel.webViewPool[activeTab.id]?.evaluateJavascript(MEDIA_SCAN_JS, null)
          viewModel.inspectTabMediaDownloads(activeTab.id)
        }
      },
      onDismiss = { showDetectedDownloadsDialog = false },
      onDownloadMedia = { m ->
        showDetectedDownloadsDialog = false
        if (activeRelinkTarget != null) {
          viewModel.applyBrowserRelinkUrl(
            newUrl = m.url,
            referer = m.referer.ifBlank { activeTab.url },
            userAgent = m.userAgent,
            sourcePageUrl = activeTab.url
          )
        } else {
          val detectedKind =
            when {
              m.url.contains(".m3u8", true) -> TransferKind.HLS
              m.url.contains(".mpd", true) -> TransferKind.DASH
              m.isSubtitle || m.isImage -> TransferKind.DIRECT
              m.isAudio -> TransferKind.AUDIO
              else -> TransferKind.VIDEO
            }
          viewModel.openDownloadConfirm(
            PendingDownloadConfirm(
              url = m.url,
              title = m.title,
              sourcePageUrl = activeTab.url,
              referer = m.referer.ifBlank { activeTab.url },
              userAgent = m.userAgent,
              mimeType = m.mimeType,
              kind = detectedKind,
              estimatedBytes = m.sizeBytes,
              isStream = m.isStream
            )
          )
        }
      }
    )
  }

  contextMenuTarget?.let { target ->
    WebViewContextMenuDialog(
      target = target,
      onDismiss = { contextMenuTarget = null },
      onOpenNewTab = { raw ->
        val cleaned = viewModel.sanitizeNavigationUrl(raw)
        viewModel.newBrowserTab(cleaned, activeTab.isIncognito, switchToTab = true)
      },
      onOpenBackgroundTab = { raw ->
        val cleaned = viewModel.sanitizeNavigationUrl(raw)
        viewModel.newBrowserTab(cleaned, activeTab.isIncognito, switchToTab = false)
      },
      onCopyLink = { raw ->
        viewModel.copyToClipboard("Link", viewModel.sanitizeNavigationUrl(raw))
      },
      onDownloadUrl = { raw, mime ->
        val cleaned = viewModel.sanitizeNavigationUrl(raw)
        if (activeRelinkTarget != null) {
          viewModel.applyBrowserRelinkUrl(
            newUrl = cleaned,
            referer = activeTab.url,
            sourcePageUrl = activeTab.url
          )
        } else {
          val kind =
            when {
              cleaned.contains(".m3u8", true) -> TransferKind.HLS
              cleaned.contains(".mpd", true) -> TransferKind.DASH
              mime.startsWith("video/", true) -> TransferKind.VIDEO
              mime.startsWith("audio/", true) -> TransferKind.AUDIO
              else -> TransferKind.DIRECT
            }
          viewModel.openDownloadConfirm(
            PendingDownloadConfirm(
              url = cleaned,
              title = FormatUtils.guessFileName(cleaned, mimeType = mime),
              sourcePageUrl = activeTab.url,
              referer = activeTab.url,
              mimeType = mime,
              kind = kind,
              isStream = kind == TransferKind.HLS || kind == TransferKind.DASH
            )
          )
        }
      },
      onShareLink = { raw ->
        val cleaned = viewModel.sanitizeNavigationUrl(raw)
        if (cleaned.isNotBlank()) {
          val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, cleaned)
          }
          runCatching { context.startActivity(Intent.createChooser(intent, "Share link")) }
        }
      }
    )
  }

  if (showResourcesDialog) {
    val tabResources = remember(activeTab.id, showResourcesDialog) { viewModel.getPageResources(activeTab.id) }
    PageResourcesDialog(
      mediaItems = activeTab.detectedMedia,
      resources = tabResources,
      onDismiss = { showResourcesDialog = false },
      onDownloadMedia = { m ->
        showResourcesDialog = false
        if (activeRelinkTarget != null) {
          viewModel.applyBrowserRelinkUrl(
            newUrl = m.url,
            referer = m.referer.ifBlank { activeTab.url },
            userAgent = m.userAgent,
            sourcePageUrl = activeTab.url
          )
        } else {
          val detectedKind =
            when {
              m.url.contains(".m3u8", true) -> TransferKind.HLS
              m.url.contains(".mpd", true) -> TransferKind.DASH
              m.isSubtitle || m.isImage -> TransferKind.DIRECT
              m.isAudio -> TransferKind.AUDIO
              else -> TransferKind.VIDEO
            }
          viewModel.openDownloadConfirm(
            PendingDownloadConfirm(
              url = m.url,
              title = m.title,
              sourcePageUrl = activeTab.url,
              referer = m.referer.ifBlank { activeTab.url },
              userAgent = m.userAgent,
              mimeType = m.mimeType,
              kind = detectedKind,
              estimatedBytes = m.sizeBytes,
              isStream = m.isStream
            )
          )
        }
      },
      onDownloadUrl = { url ->
        showResourcesDialog = false
        if (activeRelinkTarget != null) {
          viewModel.applyBrowserRelinkUrl(url, referer = activeTab.url, sourcePageUrl = activeTab.url)
        } else {
          viewModel.addLinkFromInput(url, referer = activeTab.url)
        }
      }
    )
  }

  if (showManualRelinkDialog) {
    val relink = activeRelinkTarget
    if (relink != null) {
      RefreshLinkDialog(
        item = relink,
        onDismiss = { showManualRelinkDialog = false },
        onConfirmNewUrl = { pastedUrl ->
          showManualRelinkDialog = false
          viewModel.applyBrowserRelinkUrl(pastedUrl, referer = activeTab.url, sourcePageUrl = activeTab.url)
        }
      )
    } else {
      showManualRelinkDialog = false
    }
  }

  val confirmItem = pendingDownloadConfirm
  if (confirmItem != null) {
    val storageStats = remember(confirmItem.url) { viewModel.getStorageStats() }
    val folderPresets = remember(confirmItem.url) { viewModel.getSaveFolderPresets() }
    val defaultFolder = remember(confirmItem.url, settings.storageTreeUri, settings.sortByTypeSubfolders) {
      viewModel.getDefaultDownloadFolderPath(confirmItem.title, confirmItem.mimeType)
    }
    DownloadConfirmDialog(
      pending = confirmItem,
      settings = settings,
      storageStats = storageStats,
      defaultFolderPath = defaultFolder,
      folderPresets = folderPresets,
      onProbeUrl = { u, ref, ua, proxy -> viewModel.probeDownloadConfirmUrl(u, ref, ua, proxy) },
      onCopyLink = { link -> viewModel.copyToClipboard("Download link", link) },
      onDismiss = { viewModel.dismissDownloadConfirm() },
      onConfirm = {
        u,
        stem,
        ext,
        pathOrUri,
        wifiOnly,
        retryEnabled,
        useProxy,
        proxyAddress,
        hiddenFile,
        useAdvancedMethod,
        partsCount,
        useSystemDm,
        ref,
        ua,
        mime,
        totalBytes,
        startImmediately ->
        viewModel.submitConfirmedDownload(
          url = u,
          fileNameStem = stem,
          fileExtension = ext,
          savePathOrTreeUri = pathOrUri,
          wifiOnly = wifiOnly,
          retryEnabled = retryEnabled,
          useProxy = useProxy,
          proxyAddress = proxyAddress,
          hiddenFile = hiddenFile,
          useAdvancedMethod = useAdvancedMethod,
          partsCount = partsCount,
          useSystemDownloadManager = useSystemDm,
          sourcePageUrl = confirmItem.sourcePageUrl,
          referer = ref,
          userAgent = ua,
          mimeType = mime,
          kind = confirmItem.kind,
          totalBytes = totalBytes,
          startImmediately = startImmediately
        )
      }
    )
  }
}

@Composable
private fun BrowserStartPage(
  showFrequent: Boolean,
  showBookmarks: Boolean,
  frequentSites: List<Triple<String, String, String>>,
  bookmarks: List<BookmarkEntity>,
  onNavigate: (String) -> Unit
) {
  val colors = LocalUdmColors.current
  if (!showFrequent && !showBookmarks) {
    Column(
      modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp),
      horizontalAlignment = Alignment.CenterHorizontally
    ) {
      Spacer(Modifier.height(48.dp))
      Box(
        modifier =
          Modifier.size(52.dp).drawWithCache {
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
          },
        contentAlignment = Alignment.Center
      ) {
        Icon(
          imageVector = UdmPixelIcons.Bookmark,
          contentDescription = null,
          tint = colors.textSecondary,
          modifier = Modifier.size(22.dp)
        )
      }
      Spacer(Modifier.height(18.dp))
      Text(
        "No bookmarks yet",
        style = MaterialTheme.typography.headlineSmall,
        color = colors.textPrimary,
        fontWeight = FontWeight.Bold
      )
      Spacer(Modifier.height(8.dp))
      Text(
        "Open a page, then choose Bookmark from the page menu.",
        style = MaterialTheme.typography.bodyLarge,
        color = colors.textSecondary,
        textAlign = TextAlign.Center
      )
    }
  } else {
    val startPageListState = rememberLazyListState()
    val frequentPairs = remember(frequentSites) { frequentSites.chunked(2) }
    LazyColumn(
      state = startPageListState,
      flingBehavior = ScrollableDefaults.flingBehavior(),
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      if (showFrequent) {
        item(key = "hdr_frequent", contentType = "section_header") {
          Text(
            "Often visited",
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 2.dp)
          )
        }
        items(
          frequentPairs,
          key = { pair -> pair.joinToString("|") { it.first } },
          contentType = { "frequent_pair" }
        ) { rowItems ->
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
          ) {
            rowItems.forEach { (host, _, url) ->
              Row(
                modifier =
                  Modifier.weight(1f)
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
                    .clickable { onNavigate(url) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
              ) {
                Box(
                  modifier =
                    Modifier.size(28.dp).drawWithCache {
                      val r = 8.dp.toPx()
                      val cr = CornerRadius(r, r)
                      val stroke = 1.dp.toPx()
                      val half = stroke / 2f
                      val borderStroke = Stroke(stroke)
                      val containerColor = colors.accentContainer
                      val borderColor = colors.accent.copy(alpha = 0.4f)
                      onDrawBehind {
                        drawRoundRect(color = containerColor, cornerRadius = cr)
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
                  Text(
                    text = host.firstOrNull()?.uppercaseChar()?.toString() ?: "W",
                    color = colors.accent,
                    fontFamily = SpaceMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                  )
                }
                Text(
                  text = host,
                  color = colors.textPrimary,
                  style = MaterialTheme.typography.bodySmall,
                  fontWeight = FontWeight.Medium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f)
                )
              }
            }
            if (rowItems.size == 1) {
              Spacer(Modifier.weight(1f))
            }
          }
        }
      }

      if (showBookmarks) {
        item(key = "hdr_bookmarks", contentType = "section_header") {
          Text(
            "Bookmarks",
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = if (showFrequent) 6.dp else 0.dp, bottom = 2.dp)
          )
        }
        items(bookmarks, key = { it.id }, contentType = { "start_bookmark" }) { bm ->
          Row(
            modifier =
              Modifier.fillMaxWidth()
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
                .clickable { onNavigate(bm.url) }
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Icon(UdmPixelIcons.Bookmark, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(bm.title, color = colors.textPrimary, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
              Text(bm.url, color = colors.textSecondary, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          }
        }
      }
    }
  }
}

private tailrec fun Context.findActivity(): Activity? =
  when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
  }
