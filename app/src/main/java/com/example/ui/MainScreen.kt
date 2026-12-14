package com.example.ui

import android.app.Application
import android.content.Intent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.UdmApplication
import com.example.data.SecureCrypto
import com.example.ui.browser.BrowserScreen
import com.example.ui.icons.UdmPixelIcons
import com.example.ui.search.SearchScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.LocalUdmColors
import com.example.ui.transfers.DuplicateFileConfirmDialog
import com.example.ui.transfers.TransfersScreen
import com.example.viewmodel.DuplicateResolution
import com.example.viewmodel.MainTab
import com.example.viewmodel.UdmViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun MainScreen(
  viewModel: UdmViewModel,
  onExitApp: () -> Unit
) {
  val colors = LocalUdmColors.current
  val currentTab by viewModel.currentTab.collectAsStateWithLifecycle()
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val isBrowserFullscreenVideo by viewModel.isBrowserFullscreenVideo.collectAsStateWithLifecycle()
  val isFullscreenVideoActive = isBrowserFullscreenVideo && currentTab == MainTab.BROWSER
  val snackbarHostState = remember { SnackbarHostState() }
  val mountedTabs = remember { LinkedHashSet<MainTab>() }

  val bottomTabs =
    remember(settings.enabledBottomTabsOrder, settings.assistantEnabled) {
      val ordered =
        settings.enabledBottomTabsOrder.split(',').mapNotNull { token ->
          MainTab.entries.firstOrNull { it.name == token.trim() }
        }.filter { it != MainTab.ASSISTANT || settings.assistantEnabled }.toMutableList()
      if (MainTab.TRANSFERS !in ordered) ordered.add(0, MainTab.TRANSFERS)
      if (MainTab.SETTINGS !in ordered) ordered.add(MainTab.SETTINGS)
      ordered.distinct()
    }

  LaunchedEffect(bottomTabs, currentTab) {
    if (currentTab !in bottomTabs) {
      viewModel.selectMainTab(bottomTabs.firstOrNull() ?: MainTab.TRANSFERS)
    }
  }

  LaunchedEffect(Unit) {
    viewModel.snackbarMessages.collect { msg ->
      snackbarHostState.showSnackbar(msg)
    }
  }

  LaunchedEffect(Unit) {
    viewModel.undoEvents.collect { event ->
      val result = snackbarHostState.showSnackbar(
        message = event.message,
        actionLabel = "Undo",
        duration = SnackbarDuration.Long
      )
      if (result == SnackbarResult.ActionPerformed) {
        viewModel.restoreRemovedTransfers(event.items)
      }
    }
  }

  val pendingDuplicate by viewModel.pendingDuplicateDialog.collectAsStateWithLifecycle()
  val context = LocalContext.current

  pendingDuplicate?.let { pending ->
    DuplicateFileConfirmDialog(
      pending = pending,
      onDismiss = { viewModel.dismissDuplicateDialog() },
      onOpenExisting = {
        viewModel.dismissDuplicateDialog()
        val intent = viewModel.openExistingFileByPath(pending.existingFilePath, pending.draftEntity.mimeType)
        if (intent != null) {
          runCatching { context.startActivity(Intent.createChooser(intent, "Open file")) }
        }
      },
      onOverwrite = {
        viewModel.resolveDuplicateDownload(DuplicateResolution.OVERWRITE)
      },
      onKeepBoth = {
        viewModel.resolveDuplicateDownload(DuplicateResolution.KEEP_BOTH)
      }
    )
  }

  Scaffold(
    containerColor = colors.background,
    contentWindowInsets = WindowInsets(0, 0, 0, 0),
    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    bottomBar = {
      if (!isFullscreenVideoActive) {
        UdmBottomBar(
          tabs = bottomTabs,
          currentTab = currentTab,
          onSelectTab = { viewModel.selectMainTab(it) }
        )
      }
    }
  ) { innerPadding ->
    val renderTabs =
      remember(currentTab, bottomTabs) {
        mountedTabs.add(currentTab)
        val allowed = bottomTabs.toSet()
        mountedTabs.retainAll { it in allowed || it == currentTab }
        mountedTabs.toList()
      }

    Box(
      modifier =
        Modifier.fillMaxSize()
          .background(colors.background)
          .let {
            if (isFullscreenVideoActive) it
            else it.statusBarsPadding().padding(innerPadding)
          }
    ) {
      renderTabs.forEach { tab ->
        key(tab) {
          val isActive = tab == currentTab
          TabKeepAliveSlot(
            isActive = isActive,
            animateOnInitialMount = renderTabs.size > 1 && tab != MainTab.BROWSER
          ) {
            when (tab) {
              MainTab.TRANSFERS ->
                TransfersScreen(
                  viewModel = viewModel,
                  onNavigateTab = { viewModel.selectMainTab(it) },
                  isTabActive = isActive
                )
              MainTab.SEARCH ->
                SearchScreen(viewModel = viewModel)
              MainTab.BROWSER ->
                BrowserScreen(
                  viewModel = viewModel,
                  onNavigateTab = { viewModel.selectMainTab(it) },
                  onExitApp = onExitApp,
                  isTabActive = isActive
                )
              MainTab.FEEDS ->
                FeedsTabScreen(viewModel = viewModel)
              MainTab.ASSISTANT ->
                AssistantTabScreen(
                  viewModel = viewModel,
                  onOpenSettings = { viewModel.selectMainTab(MainTab.SETTINGS) }
                )
              MainTab.SETTINGS ->
                SettingsScreen(
                  viewModel = viewModel,
                  isTabActive = isActive
                )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun TabKeepAliveSlot(
  isActive: Boolean,
  animateOnInitialMount: Boolean,
  content: @Composable () -> Unit
) {
  var keepPlaced by remember { mutableStateOf(isActive) }
  val alphaAnim = remember { Animatable(if (isActive && !animateOnInitialMount) 1f else 0f) }

  LaunchedEffect(isActive) {
    if (isActive) {
      keepPlaced = true
      if (animateOnInitialMount) {
        if (alphaAnim.value >= 1f) {
          alphaAnim.snapTo(0.72f)
        }
        alphaAnim.animateTo(
          targetValue = 1f,
          animationSpec = tween(durationMillis = 50, easing = FastOutSlowInEasing)
        )
      } else if (alphaAnim.value != 1f) {
        alphaAnim.snapTo(1f)
      }
    } else {
      delay(55)
      alphaAnim.snapTo(if (animateOnInitialMount) 0.72f else 1f)
      keepPlaced = false
    }
  }

  val shouldPlace = isActive || keepPlaced
  Box(
    modifier =
      Modifier.fillMaxSize()
        .zIndex(if (isActive) 1f else 0f)
        .focusProperties { canFocus = isActive }
        .let { if (isActive) it else it.clearAndSetSemantics {} }
        .graphicsLayer {
          alpha = if (isActive && animateOnInitialMount) alphaAnim.value else 1f
        }
        .layout { measurable, constraints ->
          val placeable = measurable.measure(constraints)
          layout(placeable.width, placeable.height) {
            if (shouldPlace) {
              placeable.placeRelative(0, 0)
            }
          }
        }
  ) {
    content()
  }
}

@Composable
private fun UdmBottomBar(
  tabs: List<MainTab>,
  currentTab: MainTab,
  onSelectTab: (MainTab) -> Unit
) {
  val colors = LocalUdmColors.current

  Column(
    modifier =
      Modifier.fillMaxWidth()
        .background(colors.card)
        .navigationBarsPadding()
  ) {
    HorizontalDivider(color = colors.border, thickness = 1.dp)
    Row(
      modifier = Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 6.dp),
      horizontalArrangement = Arrangement.SpaceAround,
      verticalAlignment = Alignment.CenterVertically
    ) {
      tabs.forEach { tab ->
        val icon =
          when (tab) {
            MainTab.TRANSFERS -> UdmPixelIcons.Transfers
            MainTab.SEARCH -> UdmPixelIcons.Search
            MainTab.BROWSER -> UdmPixelIcons.Globe
            MainTab.FEEDS -> UdmPixelIcons.Feeds
            MainTab.ASSISTANT -> Icons.Outlined.AutoAwesome
            MainTab.SETTINGS -> UdmPixelIcons.Settings
          }
        BottomNavItem(
          tab = tab,
          icon = icon,
          selected = currentTab == tab,
          onClick = { onSelectTab(tab) },
          modifier = Modifier.weight(1f)
        )
      }
    }
  }
}

@Composable
private fun BottomNavItem(
  tab: MainTab,
  icon: ImageVector,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  val colors = LocalUdmColors.current
  val haptic = LocalHapticFeedback.current
  val pillBg by
    animateColorAsState(
      targetValue = if (selected) colors.accentContainer else colors.card.copy(alpha = 0f),
      animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
      label = "nav_pill"
    )
  val contentColor by
    animateColorAsState(
      targetValue = if (selected) colors.accent else colors.textSecondary,
      animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
      label = "nav_tint"
    )
  val iconScale by
    animateFloatAsState(
      targetValue = if (selected) 1.08f else 1.0f,
      animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
      label = "nav_icon_scale"
    )
  val pillScaleX by
    animateFloatAsState(
      targetValue = if (selected) 1.0f else 0.86f,
      animationSpec = spring(dampingRatio = 0.80f, stiffness = Spring.StiffnessMedium),
      label = "nav_pill_scale"
    )

  Column(
    modifier =
      modifier
        .clickable(
          interactionSource = remember { MutableInteractionSource() },
          indication = null,
          onClick = {
            if (!selected) {
              haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            onClick()
          }
        )
        .padding(vertical = 4.dp)
        .testTag("bottom_nav_${tab.route}"),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center
  ) {
    Box(
      modifier =
        Modifier.width(58.dp)
          .height(32.dp)
          .graphicsLayer { scaleX = pillScaleX }
          .drawWithCache {
            val cr = CornerRadius(16.dp.toPx(), 16.dp.toPx())
            onDrawBehind {
              val pillColor = pillBg
              if (pillColor.alpha > 0.005f) {
                drawRoundRect(color = pillColor, cornerRadius = cr)
              }
            }
          },
      contentAlignment = Alignment.Center
    ) {
      Icon(
        imageVector = icon,
        contentDescription = tab.label,
        tint = contentColor,
        modifier = Modifier.size(22.dp).graphicsLayer {
          scaleX = iconScale
          scaleY = iconScale
        }
      )
    }
    Spacer(Modifier.height(2.dp))
    Text(
      text = tab.label,
      style = MaterialTheme.typography.labelSmall,
      color = contentColor,
      fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
      fontSize = 11.5.sp,
      maxLines = 1
    )
  }
}

@Composable
private fun FeedsTabScreen(viewModel: UdmViewModel) {
  val colors = LocalUdmColors.current
  val feeds by viewModel.feeds.collectAsStateWithLifecycle()
  var feedTitle by remember { mutableStateOf("") }
  var feedUrl by remember { mutableStateOf("") }
  var feedRegex by remember { mutableStateOf("") }

  val feedsListState = rememberLazyListState()
  LazyColumn(
    state = feedsListState,
    flingBehavior = ScrollableDefaults.flingBehavior(),
    modifier = Modifier.fillMaxSize().background(colors.background),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item(key = "feeds_header", contentType = "header") {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("Feeds", style = MaterialTheme.typography.headlineSmall, color = colors.textPrimary, fontWeight = FontWeight.Bold)
        OutlinedButton(onClick = { viewModel.refreshAllFeedsNow() }, border = BorderStroke(1.dp, colors.border)) {
          Text("Check now", color = colors.accent, fontSize = 13.sp)
        }
      }
    }
    item(key = "feeds_add_form", contentType = "form") {
      Column(
        modifier =
          Modifier.fillMaxWidth()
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
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        Text("Add RSS / Atom subscription", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
        OutlinedTextField(
          value = feedTitle,
          onValueChange = { feedTitle = it },
          label = { Text("Title", color = colors.textSecondary) },
          singleLine = true,
          colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = colors.accent, unfocusedBorderColor = colors.border),
          modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
          value = feedUrl,
          onValueChange = { feedUrl = it },
          label = { Text("Feed XML URL", color = colors.textSecondary) },
          singleLine = true,
          colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = colors.accent, unfocusedBorderColor = colors.border),
          modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
          value = feedRegex,
          onValueChange = { feedRegex = it },
          label = { Text("Auto-download regex (optional)", color = colors.textSecondary) },
          singleLine = true,
          colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = colors.accent, unfocusedBorderColor = colors.border),
          modifier = Modifier.fillMaxWidth()
        )
        Button(
          onClick = {
            viewModel.addFeed(feedTitle, feedUrl, feedRegex)
            feedTitle = ""; feedUrl = ""; feedRegex = ""
          },
          colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent)
        ) { Text("Add feed") }
      }
    }
    if (feeds.isEmpty()) {
      item(key = "feeds_empty", contentType = "empty") {
        Text("No RSS/Atom feeds configured yet.", color = colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
      }
    } else {
      items(feeds, key = { it.id }, contentType = { "feed_row" }) { f ->
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .drawWithCache {
                val r = 14.dp.toPx()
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
              .padding(14.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(f.title, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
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

@Composable
private fun AssistantTabScreen(
  viewModel: UdmViewModel,
  onOpenSettings: () -> Unit
) {
  val colors = LocalUdmColors.current
  val app = LocalContext.current.applicationContext as UdmApplication
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val scope = rememberCoroutineScope()
  var prompt by remember { mutableStateOf("") }
  var isSending by remember { mutableStateOf(false) }
  val messages = remember { mutableStateListOf<Pair<String, String>>() }

  val decryptedKey = remember(settings.assistantApiKeyEnc) { SecureCrypto.decrypt(settings.assistantApiKeyEnc) }

  Column(modifier = Modifier.fillMaxSize().background(colors.background).padding(16.dp)) {
    Text("Assistant", style = MaterialTheme.typography.headlineSmall, color = colors.textPrimary, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(6.dp))
    if (settings.assistantEndpoint.isBlank()) {
      Column(
        modifier =
          Modifier.fillMaxWidth()
            .drawWithCache {
              val r = 14.dp.toPx()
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
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        Text("No endpoint configured", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
        Text("Add your OpenAI-compatible endpoint URL and Keystore-encrypted API key in Settings → Assistant.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        Button(
          onClick = onOpenSettings,
          colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent)
        ) { Text("Open Settings") }
      }
    } else {
      val assistantListState = rememberLazyListState()
      LazyColumn(
        state = assistantListState,
        flingBehavior = ScrollableDefaults.flingBehavior(),
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        items(messages.size, key = { it }, contentType = { "assistant_msg" }) { idx ->
          val (role, text) = messages[idx]
          val bubbleBg = if (role == "You") colors.accentContainer else colors.card
          Column(
            modifier =
              Modifier.fillMaxWidth()
                .drawWithCache {
                  val r = 12.dp.toPx()
                  val cr = CornerRadius(r, r)
                  val stroke = 1.dp.toPx()
                  val half = stroke / 2f
                  val borderStroke = Stroke(stroke)
                  val borderColor = colors.border
                  onDrawBehind {
                    drawRoundRect(color = bubbleBg, cornerRadius = cr)
                    drawRoundRect(
                      color = borderColor,
                      topLeft = Offset(half, half),
                      size = Size(size.width - stroke, size.height - stroke),
                      cornerRadius = cr,
                      style = borderStroke
                    )
                  }
                }
                .padding(12.dp)
          ) {
            Text(role, style = MaterialTheme.typography.labelSmall, color = if (role == "You") colors.accent else colors.downloadActivity, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
          }
        }
      }
      Spacer(Modifier.height(8.dp))
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
          value = prompt,
          onValueChange = { prompt = it },
          placeholder = { Text("Ask endpoint...", color = colors.textSecondary) },
          singleLine = true,
          colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = colors.accent, unfocusedBorderColor = colors.border),
          modifier = Modifier.weight(1f)
        )
        Button(
          enabled = !isSending && prompt.isNotBlank(),
          onClick = {
            val q = prompt.trim()
            prompt = ""
            messages.add("You" to q)
            isSending = true
            scope.launch {
              val reply =
                withContext(Dispatchers.IO) {
                  runCatching {
                    val endpointUrl = settings.assistantEndpoint.trimEnd('/') + "/v1/chat/completions"
                    val body =
                      JSONObject()
                        .put("model", "gpt-4o-mini")
                        .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", q)))
                        .toString()
                        .toRequestBody("application/json".toMediaType())
                    val req =
                      Request.Builder()
                        .url(endpointUrl)
                        .post(body)
                        .apply {
                          if (decryptedKey.isNotBlank()) header("Authorization", "Bearer $decryptedKey")
                        }
                        .build()
                    app.okHttpClient.newCall(req).execute().use { resp ->
                      val raw = resp.body?.string().orEmpty()
                      if (!resp.isSuccessful) "HTTP ${resp.code}: ${raw.take(180)}"
                      else {
                        JSONObject(raw)
                          .optJSONArray("choices")
                          ?.optJSONObject(0)
                          ?.optJSONObject("message")
                          ?.optString("content")
                          ?.ifBlank { raw }
                          ?: raw
                      }
                    }
                  }.getOrElse { it.message ?: "Request failed" }
                }
              messages.add("Assistant" to reply)
              isSending = false
            }
          },
          colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent)
        ) {
          if (isSending) CircularProgressIndicator(color = colors.onAccent, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
          else Text("Send")
        }
      }
    }
  }
}
