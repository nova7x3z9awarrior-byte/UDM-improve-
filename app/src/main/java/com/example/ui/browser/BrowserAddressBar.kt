package com.example.ui.browser

import android.net.Uri
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NorthWest
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.BookmarkEntity
import com.example.data.HistoryEntity
import com.example.ui.icons.UdmPixelIcons
import com.example.ui.theme.LocalUdmColors
import com.example.ui.theme.SpaceMonoFontFamily
import kotlinx.coroutines.withTimeoutOrNull

internal enum class AddressSuggestionKind {
  HISTORY_PAGE,
  BOOKMARK,
  PAST_SEARCH,
  SEARCH_SUGGESTION
}

@Immutable
internal data class AddressSuggestionItem(
  val id: String,
  val kind: AddressSuggestionKind,
  val title: String,
  val subtitle: String,
  val navigationInput: String,
  val fillInput: String
)

private fun extractSearchQueryFromHistoryUrl(url: String): String? {
  val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return null
  val host = parsed.host?.lowercase().orEmpty()
  val isSearchHost =
    host.contains("google.") || host.contains("bing.com") || host.contains("duckduckgo.com") ||
      host.contains("search.brave.com") || host.contains("startpage.com") || host.contains("searx")
  if (!isSearchHost) return null
  val q = parsed.getQueryParameter("q")?.trim()
    ?: parsed.getQueryParameter("query")?.trim()
    ?: parsed.getQueryParameter("p")?.trim()
  return q?.takeIf { it.isNotBlank() }
}

internal fun buildAddressSuggestions(
  query: String,
  history: List<HistoryEntity>,
  bookmarks: List<BookmarkEntity>,
  remoteSuggestions: List<String>
): List<AddressSuggestionItem> {
  val trimmed = query.trim()
  if (trimmed.isEmpty()) return emptyList()
  val lower = trimmed.lowercase()
  val out = ArrayList<AddressSuggestionItem>(12)
  val seenKeys = HashSet<String>(16)

  val looksLikeDirectAddress =
    trimmed.startsWith("http://", true) ||
      trimmed.startsWith("https://", true) ||
      (!trimmed.contains(' ') && trimmed.contains('.') && !trimmed.endsWith('.'))

  seenKeys.add("q:$lower")
  out.add(
    AddressSuggestionItem(
      id = "primary_$lower",
      kind = AddressSuggestionKind.SEARCH_SUGGESTION,
      title = trimmed,
      subtitle = if (looksLikeDirectAddress) "Open address" else "Search for \"$trimmed\"",
      navigationInput = trimmed,
      fillInput = trimmed
    )
  )

  var localCount = 0
  for (bm in bookmarks) {
    if (localCount >= 3) break
    if (bm.title.contains(lower, ignoreCase = true) || bm.url.contains(lower, ignoreCase = true)) {
      val key = "url:${bm.url.lowercase()}"
      if (seenKeys.add(key)) {
        out.add(
          AddressSuggestionItem(
            id = "bm_${bm.id}",
            kind = AddressSuggestionKind.BOOKMARK,
            title = bm.title.ifBlank { bm.url },
            subtitle = bm.url,
            navigationInput = bm.url,
            fillInput = bm.url
          )
        )
        localCount++
      }
    }
  }

  for (h in history) {
    if (localCount >= 5) break
    val pastQuery = extractSearchQueryFromHistoryUrl(h.url)
    if (pastQuery != null && pastQuery.contains(lower, ignoreCase = true)) {
      val key = "q:${pastQuery.lowercase()}"
      if (seenKeys.add(key)) {
        out.add(
          AddressSuggestionItem(
            id = "hq_${h.id}",
            kind = AddressSuggestionKind.PAST_SEARCH,
            title = pastQuery,
            subtitle = "Search for \"$pastQuery\"",
            navigationInput = pastQuery,
            fillInput = pastQuery
          )
        )
        localCount++
      }
    } else if (h.title.contains(lower, ignoreCase = true) || h.url.contains(lower, ignoreCase = true)) {
      val key = "url:${h.url.lowercase()}"
      if (seenKeys.add(key)) {
        out.add(
          AddressSuggestionItem(
            id = "h_${h.id}",
            kind = AddressSuggestionKind.HISTORY_PAGE,
            title = h.title.ifBlank { h.url },
            subtitle = h.url,
            navigationInput = h.url,
            fillInput = h.url
          )
        )
        localCount++
      }
    }
  }

  for (s in remoteSuggestions) {
    val clean = s.trim()
    if (clean.isEmpty()) continue
    val key = "q:${clean.lowercase()}"
    if (seenKeys.add(key)) {
      out.add(
        AddressSuggestionItem(
          id = "sug_${clean.lowercase()}",
          kind = AddressSuggestionKind.SEARCH_SUGGESTION,
          title = clean,
          subtitle = "Search for \"$clean\"",
          navigationInput = clean,
          fillInput = clean
        )
      )
      if (out.size >= 10) break
    }
  }
  return out
}

@Composable
internal fun BrowserTopAddressBar(
  tabCount: Int,
  activeUrl: String,
  isIncognito: Boolean,
  detectedMediaCount: Int,
  isAddressFocused: Boolean,
  hasUserEditedAddress: Boolean,
  addressInput: TextFieldValue,
  urlBarBoundsInRoot: Rect,
  addressFocusRequester: FocusRequester,
  keyboard: SoftwareKeyboardController?,
  onUrlBarBoundsChanged: (Rect) -> Unit,
  onOpenTabDrawer: () -> Unit,
  onAddressSurfaceTap: () -> Unit,
  onAddressInputChanged: (TextFieldValue) -> Unit,
  onHasUserEditedChanged: (Boolean) -> Unit,
  onFocusChanged: (Boolean) -> Unit,
  onDismissAddressFocus: () -> Unit,
  onNavigate: (String) -> Unit,
  onRefresh: () -> Unit,
  onOpenDetectedMedia: () -> Unit,
  onOpenRightMenu: () -> Unit
) {
  val colors = LocalUdmColors.current
  val textToolbar = LocalTextToolbar.current
  val clipboardManager = LocalClipboardManager.current
  val viewConfiguration = LocalViewConfiguration.current
  val hostView = LocalView.current
  val addressSurfaceInteraction = remember { MutableInteractionSource() }

  Row(
    modifier =
      Modifier.fillMaxWidth()
        .padding(
          start = 8.dp,
          end = if (isAddressFocused) 8.dp else 4.dp,
          top = 8.dp,
          bottom = 8.dp
        ),
    verticalAlignment = Alignment.CenterVertically
  ) {
    AnimatedVisibility(
      visible = !isAddressFocused,
      enter = expandHorizontally(tween(150)) + fadeIn(tween(140)),
      exit = shrinkHorizontally(tween(140)) + fadeOut(tween(110))
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
          modifier =
            Modifier.size(38.dp)
              .drawWithCache {
                val r = 10.dp.toPx()
                val cr = CornerRadius(r, r)
                val stroke = 1.5.dp.toPx()
                val strokeStyle = Stroke(stroke)
                val topLeft = Offset(stroke / 2f, stroke / 2f)
                val borderSize = Size(size.width - stroke, size.height - stroke)
                val cardColor = colors.card
                val borderColor = if (isIncognito) colors.downloadActivity else colors.textSecondary
                onDrawBehind {
                  drawRoundRect(color = cardColor, cornerRadius = cr)
                  drawRoundRect(
                    color = borderColor,
                    topLeft = topLeft,
                    size = borderSize,
                    cornerRadius = cr,
                    style = strokeStyle
                  )
                }
              }
              .clickable(onClick = onOpenTabDrawer)
              .testTag("browser_left_tab_button"),
          contentAlignment = Alignment.Center
        ) {
          Text(
            text = tabCount.toString(),
            color = if (isIncognito) colors.downloadActivity else colors.textPrimary,
            fontFamily = SpaceMonoFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp
          )
        }
        Spacer(Modifier.width(6.dp))
      }
    }

    Box(
      modifier =
        Modifier.weight(1f)
          .height(46.dp)
          .onGloballyPositioned { coords -> onUrlBarBoundsChanged(coords.boundsInRoot()) }
          .drawWithCache {
            val r = 14.dp.toPx()
            val cr = CornerRadius(r, r)
            val stroke = 1.dp.toPx()
            val strokeStyle = Stroke(stroke)
            val topLeft = Offset(stroke / 2f, stroke / 2f)
            val borderSize = Size(size.width - stroke, size.height - stroke)
            val cardColor = colors.card
            val borderColor = colors.border
            onDrawBehind {
              drawRoundRect(color = cardColor, cornerRadius = cr)
              drawRoundRect(
                color = borderColor,
                topLeft = topLeft,
                size = borderSize,
                cornerRadius = cr,
                style = strokeStyle
              )
            }
          }
          .clickable(
            interactionSource = addressSurfaceInteraction,
            indication = null,
            enabled = !isAddressFocused,
            onClick = onAddressSurfaceTap
          )
    ) {
      val hasTrailingAction =
        (isAddressFocused && addressInput.text.isNotEmpty()) ||
          (!isAddressFocused && activeUrl.isNotBlank())
      Row(
        modifier =
          Modifier.fillMaxSize()
            .padding(start = 12.dp, end = if (hasTrailingAction) 6.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        if (activeUrl.startsWith("https://")) {
          Icon(
            Icons.Default.Lock,
            contentDescription = "HTTPS secure",
            tint = colors.success,
            modifier = Modifier.size(15.dp)
          )
          Spacer(Modifier.width(6.dp))
        } else if (isIncognito) {
          Icon(
            Icons.Default.VisibilityOff,
            contentDescription = "Incognito",
            tint = colors.downloadActivity,
            modifier = Modifier.size(15.dp)
          )
          Spacer(Modifier.width(6.dp))
        }

        Box(
          modifier =
            Modifier.weight(1f)
              .pointerInput(isAddressFocused) {
                if (!isAddressFocused) return@pointerInput
                val touchSlop = viewConfiguration.touchSlop
                val triggerMs = (viewConfiguration.longPressTimeoutMillis - 70L).coerceIn(220L, 380L)
                awaitEachGesture {
                  val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                  val downPos = down.position
                  var cancelledByMoveOrUp = false
                  val deadline = SystemClock.uptimeMillis() + triggerMs
                  while (SystemClock.uptimeMillis() < deadline) {
                    val remaining = (deadline - SystemClock.uptimeMillis()).coerceAtLeast(1L)
                    val event =
                      withTimeoutOrNull(remaining) {
                        awaitPointerEvent(pass = PointerEventPass.Initial)
                      }
                    if (event == null) {
                      break
                    }
                    val change = event.changes.firstOrNull { it.id == down.id }
                    if (change == null || !change.pressed ||
                      (change.position - downPos).getDistance() > touchSlop
                    ) {
                      cancelledByMoveOrUp = true
                      break
                    }
                  }
                  if (!cancelledByMoveOrUp) {
                    val shouldKeepFullSelection = !addressInput.selection.collapsed || !hasUserEditedAddress
                    if (shouldKeepFullSelection || addressInput.text.isEmpty()) {
                      hostView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                      if (addressInput.text.isNotEmpty()) {
                        onAddressInputChanged(
                          TextFieldValue(addressInput.text, selection = TextRange(0, addressInput.text.length))
                        )
                      }
                      val anchorRect =
                        if (urlBarBoundsInRoot.width > 0f && urlBarBoundsInRoot.height > 0f) urlBarBoundsInRoot
                        else Rect(0f, 0f, 320f, 120f)
                      val canCopyOrCut = !addressInput.selection.collapsed && addressInput.text.isNotEmpty()
                      val hasClip = runCatching { clipboardManager.hasText() }.getOrDefault(false)
                      textToolbar.showMenu(
                        rect = anchorRect,
                        onCopyRequested =
                          if (canCopyOrCut) {
                            {
                              val sel = addressInput.selection
                              val text = addressInput.text.substring(sel.min, sel.max)
                              clipboardManager.setText(AnnotatedString(text))
                              runCatching { textToolbar.hide() }
                            }
                          } else null,
                        onCutRequested =
                          if (canCopyOrCut) {
                            {
                              val sel = addressInput.selection
                              val full = addressInput.text
                              val selected = full.substring(sel.min, sel.max)
                              clipboardManager.setText(AnnotatedString(selected))
                              val nextText = full.removeRange(sel.min, sel.max)
                              onHasUserEditedChanged(true)
                              onAddressInputChanged(TextFieldValue(nextText, selection = TextRange(sel.min)))
                              runCatching { textToolbar.hide() }
                            }
                          } else null,
                        onPasteRequested =
                          if (hasClip) {
                            {
                              val pasted = clipboardManager.getText()?.text.orEmpty()
                              val sel = addressInput.selection
                              val full = addressInput.text
                              val nextText = full.replaceRange(sel.min, sel.max, pasted)
                              onHasUserEditedChanged(true)
                              onAddressInputChanged(
                                TextFieldValue(nextText, selection = TextRange(sel.min + pasted.length))
                              )
                              runCatching { textToolbar.hide() }
                            }
                          } else null,
                        onSelectAllRequested =
                          if (addressInput.text.isNotEmpty() && addressInput.selection.length < addressInput.text.length) {
                            {
                              onAddressInputChanged(
                                TextFieldValue(addressInput.text, selection = TextRange(0, addressInput.text.length))
                              )
                            }
                          } else null
                      )
                      while (true) {
                        val ev = awaitPointerEvent(pass = PointerEventPass.Initial)
                        ev.changes.forEach { it.consume() }
                        if (ev.changes.none { it.pressed }) break
                      }
                    }
                  }
                }
              },
          contentAlignment = Alignment.CenterStart
        ) {
          BasicTextField(
            value = addressInput,
            onValueChange = { next ->
              if (next.text != addressInput.text || next.selection.collapsed) {
                onHasUserEditedChanged(true)
              }
              onAddressInputChanged(next)
            },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary, fontSize = 14.sp),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions =
              KeyboardActions(
                onGo = {
                  val queryOrUrl = addressInput.text
                  onDismissAddressFocus()
                  onNavigate(queryOrUrl)
                }
              ),
            decorationBox = { innerTextField ->
              Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.CenterStart
              ) {
                if (addressInput.text.isEmpty()) {
                  Text(
                    "Search or type an address",
                    color = colors.textSecondary,
                    fontSize = 14.sp,
                    maxLines = 1
                  )
                }
                innerTextField()
              }
            },
            modifier =
              Modifier.fillMaxWidth()
                .focusRequester(addressFocusRequester)
                .onFocusChanged { focus -> onFocusChanged(focus.isFocused) }
                .testTag("browser_address_input")
          )
        }

        if (isAddressFocused && addressInput.text.isNotEmpty()) {
          Spacer(Modifier.width(4.dp))
          IconButton(
            onClick = {
              if (textToolbar.status == TextToolbarStatus.Shown) {
                runCatching { textToolbar.hide() }
              }
              onHasUserEditedChanged(true)
              onAddressInputChanged(TextFieldValue("", selection = TextRange.Zero))
              addressFocusRequester.requestFocus()
              keyboard?.show()
            },
            modifier = Modifier.size(30.dp).testTag("browser_address_clear_button")
          ) {
            Icon(Icons.Default.Close, contentDescription = "Clear URL", tint = colors.textSecondary, modifier = Modifier.size(16.dp))
          }
        } else if (!isAddressFocused && activeUrl.isNotBlank()) {
          Spacer(Modifier.width(4.dp))
          IconButton(
            onClick = onRefresh,
            modifier = Modifier.size(32.dp).testTag("browser_url_refresh_button")
          ) {
            Icon(
              imageVector = Icons.Default.Refresh,
              contentDescription = "Refresh page",
              tint = colors.textSecondary,
              modifier = Modifier.size(19.dp)
            )
          }
        }
      }
    }

    AnimatedVisibility(
      visible = !isAddressFocused,
      enter = expandHorizontally(tween(150)) + fadeIn(tween(140)),
      exit = shrinkHorizontally(tween(140)) + fadeOut(tween(110))
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
      ) {
        Spacer(Modifier.width(4.dp))
        IconButton(
          onClick = onOpenDetectedMedia,
          modifier = Modifier.size(width = 38.dp, height = 44.dp).testTag("browser_download_media_button")
        ) {
          Box(contentAlignment = Alignment.Center, modifier = Modifier.size(28.dp)) {
            Icon(
              imageVector = UdmPixelIcons.DownloadArrow,
              contentDescription = "Detected page downloads",
              tint = if (detectedMediaCount > 0) colors.accent else colors.textPrimary,
              modifier = Modifier.size(21.dp)
            )
            if (detectedMediaCount > 0) {
              Box(
                modifier =
                  Modifier.align(Alignment.TopEnd)
                    .size(15.dp)
                    .drawWithCache {
                      val badgeColor = colors.accent
                      onDrawBehind { drawCircle(color = badgeColor) }
                    },
                contentAlignment = Alignment.Center
              ) {
                Text(
                  text = detectedMediaCount.coerceAtMost(99).toString(),
                  color = colors.onAccent,
                  fontFamily = SpaceMonoFontFamily,
                  fontWeight = FontWeight.Bold,
                  fontSize = 9.sp,
                  maxLines = 1
                )
              }
            }
          }
        }

        IconButton(
          onClick = onOpenRightMenu,
          modifier = Modifier.size(width = 34.dp, height = 44.dp).testTag("browser_right_menu_button")
        ) {
          Icon(
            imageVector = UdmPixelIcons.MorePixels,
            contentDescription = "Browser menu",
            tint = colors.textPrimary,
            modifier = Modifier.size(22.dp)
          )
        }
      }
    }
  }
}

@Composable
internal fun BrowserLoadProgressBar(
  isLoading: Boolean,
  progressProvider: () -> Int
) {
  val colors = LocalUdmColors.current
  val progress = progressProvider()
  if (isLoading && progress in 1..99) {
    LinearProgressIndicator(
      progress = { progress / 100f },
      color = colors.accent,
      trackColor = colors.background,
      modifier = Modifier.fillMaxWidth().height(2.dp)
    )
  }
}

@Composable
internal fun BrowserAddressSuggestionsDropdown(
  suggestions: List<AddressSuggestionItem>,
  onSelect: (AddressSuggestionItem) -> Unit,
  onPopulate: (AddressSuggestionItem) -> Unit,
  modifier: Modifier = Modifier
) {
  val colors = LocalUdmColors.current
  val suggestionsListState = rememberLazyListState()
  Column(
    modifier =
      modifier.fillMaxWidth()
        .background(colors.background)
        .testTag("browser_address_suggestions_list")
  ) {
    HorizontalDivider(color = colors.border, thickness = 1.dp)
    LazyColumn(
      state = suggestionsListState,
      flingBehavior = ScrollableDefaults.flingBehavior(),
      modifier = Modifier.fillMaxWidth()
    ) {
      items(
        items = suggestions,
        key = { it.id },
        contentType = { it.kind }
      ) { item ->
        AddressSuggestionRow(
          item = item,
          onSelect = { onSelect(item) },
          onPopulate = { onPopulate(item) }
        )
      }
    }
  }
}

@Composable
private fun AddressSuggestionRow(
  item: AddressSuggestionItem,
  onSelect: () -> Unit,
  onPopulate: () -> Unit
) {
  val colors = LocalUdmColors.current
  val leadingIcon =
    when (item.kind) {
      AddressSuggestionKind.BOOKMARK -> UdmPixelIcons.Bookmark
      AddressSuggestionKind.HISTORY_PAGE, AddressSuggestionKind.PAST_SEARCH -> Icons.Default.History
      AddressSuggestionKind.SEARCH_SUGGESTION ->
        if (item.subtitle == "Open address") Icons.Default.Public else Icons.Default.Search
    }
  val iconTint =
    if (item.kind == AddressSuggestionKind.BOOKMARK) colors.accent else colors.textSecondary

  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clickable(onClick = onSelect)
        .padding(start = 16.dp, end = 6.dp, top = 9.dp, bottom = 9.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Icon(
      imageVector = leadingIcon,
      contentDescription = null,
      tint = iconTint,
      modifier = Modifier.size(21.dp)
    )
    Spacer(Modifier.width(16.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = item.title,
        color = colors.textPrimary,
        fontSize = 15.sp,
        fontWeight = FontWeight.Normal,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
      Spacer(Modifier.height(1.dp))
      Text(
        text = item.subtitle,
        color = colors.textSecondary,
        fontSize = 12.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
    }
    IconButton(
      onClick = onPopulate,
      modifier = Modifier.size(44.dp)
    ) {
      Icon(
        imageVector = Icons.Default.NorthWest,
        contentDescription = "Insert suggestion",
        tint = colors.textSecondary,
        modifier = Modifier.size(19.dp)
      )
    }
  }
}
