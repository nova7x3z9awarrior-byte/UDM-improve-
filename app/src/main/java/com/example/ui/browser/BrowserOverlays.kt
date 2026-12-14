package com.example.ui.browser

import android.net.Uri
import android.net.http.SslError
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.data.BookmarkEntity
import com.example.ui.icons.UdmPixelIcons
import com.example.ui.theme.LocalUdmColors
import com.example.ui.theme.SpaceMonoFontFamily
import com.example.viewmodel.PendingPopupPrompt
import com.example.viewmodel.PendingSslErrorPrompt

@Composable
internal fun BrowserPopupRedirectCard(
  prompt: PendingPopupPrompt,
  onAlwaysAllow: (promptHost: String) -> Unit,
  onAllowOnce: () -> Unit,
  onBlock: (promptHost: String) -> Unit
) {
  val colors = LocalUdmColors.current
  val promptHost =
    remember(prompt.sourceHost, prompt.targetUrl) {
      prompt.sourceHost
        .ifBlank { runCatching { Uri.parse(prompt.targetUrl).host.orEmpty() }.getOrDefault("") }
        .removePrefix("www.")
        .ifBlank { "this site" }
    }
  val titleLabel = if (prompt.isRedirect) "Cross-site redirect" else "Pop-up redirect"

  Box(
    modifier =
      Modifier.fillMaxSize()
        .zIndex(15f)
        .clickable(
          interactionSource = remember { MutableInteractionSource() },
          indication = null,
          onClick = { onBlock(promptHost) }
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
            text = titleLabel,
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
            onClick = { onAlwaysAllow(promptHost) },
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
            onClick = onAllowOnce,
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
            onClick = { onBlock(promptHost) },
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

@Composable
internal fun SslErrorWarningDialog(
  prompt: PendingSslErrorPrompt,
  onGoBack: () -> Unit,
  onProceed: () -> Unit
) {
  val colors = LocalUdmColors.current
  val reasonText =
    when (prompt.primaryError) {
      SslError.SSL_EXPIRED -> "The security certificate has expired."
      SslError.SSL_IDMISMATCH -> "The certificate host name does not match this site."
      SslError.SSL_UNTRUSTED -> "The certificate authority is not trusted."
      SslError.SSL_NOTYETVALID -> "The security certificate is not yet valid."
      SslError.SSL_DATE_INVALID -> "The certificate date is invalid."
      else -> "The site's TLS/SSL certificate could not be verified."
    }

  AlertDialog(
    onDismissRequest = onGoBack,
    containerColor = colors.card,
    titleContentColor = colors.textPrimary,
    textContentColor = colors.textSecondary,
    modifier = Modifier.testTag("ssl_warning_dialog"),
    icon = {
      Icon(
        imageVector = Icons.Default.Warning,
        contentDescription = "Certificate warning",
        tint = colors.error
      )
    },
    title = {
      Text(
        text = "Security warning",
        fontWeight = FontWeight.Bold
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = reasonText,
          style = MaterialTheme.typography.bodyMedium,
          color = colors.textPrimary
        )
        Text(
          text = prompt.host.ifBlank { prompt.url },
          style = MaterialTheme.typography.bodySmall,
          fontFamily = SpaceMonoFontFamily,
          color = colors.textSecondary,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis
        )
      }
    },
    dismissButton = {
      TextButton(
        onClick = onGoBack,
        modifier = Modifier.testTag("ssl_warning_cancel_button")
      ) {
        Text("Go back", color = colors.accent, fontWeight = FontWeight.SemiBold)
      }
    },
    confirmButton = {
      TextButton(
        onClick = onProceed,
        modifier = Modifier.testTag("ssl_warning_proceed_button")
      ) {
        Text("Proceed anyway", color = colors.error, fontWeight = FontWeight.SemiBold)
      }
    }
  )
}

@Composable
internal fun BrowserStartPage(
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
