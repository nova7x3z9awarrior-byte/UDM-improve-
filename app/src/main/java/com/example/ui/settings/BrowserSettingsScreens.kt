package com.example.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.WebAsset
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.UserScriptEntity
import com.example.engine.FormatUtils
import com.example.ui.icons.UdmPixelIcons
import com.example.ui.theme.LocalUdmColors
import com.example.viewmodel.MainTab
import com.example.viewmodel.UdmViewModel

@Composable
fun BrowserRootSubScreen(
  viewModel: UdmViewModel,
  onNavigate: (SettingsDest) -> Unit,
  onBack: () -> Unit
) {
  val settings by viewModel.settings.collectAsStateWithLifecycle()

  val startSummary =
    buildList {
      if (settings.startPageShowFrequent) add("Often visited sites")
      if (settings.startPageShowBookmarks) add("Bookmarks")
    }.joinToString(" · ").ifBlank { "Blank" }

  val adsSummary = if (settings.adBlockEnabled) "Ads blocked" else "Ads allowed"
  val popupLabel =
    when (settings.popupPolicy) {
      "BLOCK" -> "Always block"
      "ALLOW" -> "Always allow"
      else -> "Ask"
    }

  val moreSummary =
    buildList {
      if (settings.hideSmallDetectedFiles) add("Hide < ${FormatUtils.formatMinSizeKb(settings.minDetectedMediaSizeKb)}")
      if (settings.cloudflareDnsEnabled) add("Cloudflare 1.1.1.1")
      if (settings.httpsFirst) add("HTTPS first")
    }.joinToString(" · ").ifBlank { "Standard" }

  SettingsScrollSubScaffold(title = "Browser", onBack = onBack) {
    SettingsSectionHeader("Browsing")
    SettingsCard {
      SettingsNavRow(
        icon = Icons.Outlined.Settings,
        title = "General",
        subtitle = "${settings.searchEngine} · Text ${settings.textSizePercent}% · Dark pages ${if (settings.darkPagesEnabled) "on" else "off"}",
        onClick = { onNavigate(SettingsDest.BROWSER_GENERAL) }
      )
      CardDivider(startPaddingDp = 64)
      SettingsNavRow(
        icon = Icons.Outlined.Dashboard,
        title = "Start page",
        subtitle = startSummary,
        onClick = { onNavigate(SettingsDest.BROWSER_START_PAGE) }
      )
    }

    SettingsSectionHeader("Privacy and safety")
    SettingsCard {
      SettingsNavRow(
        icon = Icons.Outlined.Lock,
        title = "Privacy and site data",
        subtitle = "Private browsing off · ${if (settings.saveBrowserHistory) "History saved" else "History off"}",
        onClick = { onNavigate(SettingsDest.BROWSER_PRIVACY) }
      )
      CardDivider(startPaddingDp = 64)
      SettingsNavRow(
        icon = Icons.Outlined.Shield,
        title = "Ads and pop-ups",
        subtitle = "$adsSummary · Pop-ups: $popupLabel",
        onClick = { onNavigate(SettingsDest.BROWSER_ADS_POPUPS) }
      )
    }

    SettingsSectionHeader("Your pages")
    SettingsCard {
      SettingsNavRow(
        icon = Icons.Outlined.BookmarkBorder,
        title = "Bookmarks",
        onClick = { onNavigate(SettingsDest.BROWSER_BOOKMARKS) }
      )
      CardDivider(startPaddingDp = 64)
      SettingsNavRow(
        icon = Icons.Outlined.History,
        title = "History",
        onClick = { onNavigate(SettingsDest.BROWSER_HISTORY) }
      )
    }

    SettingsSectionHeader("More")
    SettingsCard {
      SettingsNavRow(
        icon = Icons.Outlined.WebAsset,
        title = "More",
        subtitle = moreSummary,
        onClick = { onNavigate(SettingsDest.BROWSER_MORE) }
      )
      CardDivider(startPaddingDp = 64)
      SettingsNavRow(
        icon = Icons.Outlined.Code,
        title = "User scripts",
        subtitle = "Experimental per-site scripts",
        onClick = { onNavigate(SettingsDest.BROWSER_USER_SCRIPTS) }
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrowserGeneralSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  var showCustomEngineDialog by remember { mutableStateOf(false) }
  var customTemplate by remember(settings.customSearchTemplate) { mutableStateOf(settings.customSearchTemplate) }

  if (showCustomEngineDialog) {
    AlertDialog(
      onDismissRequest = { showCustomEngineDialog = false },
      containerColor = colors.card,
      title = { Text("Add search engine", color = colors.textPrimary) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Enter a search URL template containing {query} (e.g. https://kagi.com/search?q={query}).", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
          OutlinedTextField(
            value = customTemplate,
            onValueChange = { customTemplate = it },
            placeholder = { Text("https://searx.be/search?q={query}") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
          )
        }
      },
      dismissButton = {
        TextButton(onClick = { showCustomEngineDialog = false }) { Text("Cancel", color = colors.textSecondary) }
      },
      confirmButton = {
        TextButton(
          onClick = {
            if (customTemplate.contains("{query}") || customTemplate.startsWith("http")) {
              viewModel.updateSettings {
                it.copy(searchEngine = "Custom", customSearchTemplate = customTemplate.trim())
              }
            }
            showCustomEngineDialog = false
          }
        ) {
          Text("Save", color = colors.accent)
        }
      }
    )
  }

  val engines =
    remember(settings.customSearchTemplate) {
      buildList {
        add(Triple("DuckDuckGo", "html.duckduckgo.com", "DuckDuckGo"))
        add(Triple("Google", "www.google.com", "Google"))
        add(Triple("Bing", "www.bing.com", "Bing"))
        add(Triple("Brave", "search.brave.com", "Brave"))
        if (settings.customSearchTemplate.isNotBlank()) {
          add(Triple("Custom", settings.customSearchTemplate, "Custom"))
        }
      }
    }

  SettingsScrollSubScaffold(title = "General", onBack = onBack) {
    SettingsSectionHeader("Search engine")

    engines.forEach { (name, domain, key) ->
      val selected = settings.searchEngine == key
      SettingsCard(
        highlighted = selected,
        modifier = Modifier.clickable { viewModel.updateSettings { it.copy(searchEngine = key) } }
      ) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(14.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Box(
            modifier =
              Modifier.size(38.dp).drawBehind {
                val r = 10.dp.toPx()
                drawRoundRect(color = colors.raised, cornerRadius = CornerRadius(r, r))
              },
            contentAlignment = Alignment.Center
          ) {
            Icon(Icons.Outlined.Search, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
          }
          Spacer(Modifier.width(12.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
            Text(domain, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          UdmPixelCheckbox(selected = selected)
        }
      }
    }

    SettingsCard(modifier = Modifier.clickable { showCustomEngineDialog = true }) {
      Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
          modifier =
            Modifier.size(38.dp).drawBehind {
              val r = 10.dp.toPx()
              drawRoundRect(color = colors.raised, cornerRadius = CornerRadius(r, r))
            },
          contentAlignment = Alignment.Center
        ) {
          Icon(Icons.Outlined.Add, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text("Add search engine", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.Medium)
          Text("Use a site such as SearXNG or Kagi.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        Text(">", color = colors.textSecondary)
      }
    }

    SettingsCaption("Used when you type words instead of an address.")

    SettingsSectionHeader("Text size")

    SettingsCard {
      Column(modifier = Modifier.padding(16.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text("Text size", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.Medium)
          Text("${settings.textSizePercent}%", style = MaterialTheme.typography.labelLarge, color = colors.accent, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(6.dp))
        Slider(
          value = settings.textSizePercent.toFloat().coerceIn(50f, 200f),
          onValueChange = { v -> viewModel.updateSettings { it.copy(textSizePercent = v.toInt().coerceIn(50, 200)) } },
          valueRange = 50f..200f,
          steps = 14,
          colors = SliderDefaults.colors(thumbColor = colors.accent, activeTrackColor = colors.accent),
          modifier = Modifier.fillMaxWidth().testTag("text_size_slider")
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf(80, 90, 100, 115, 130, 150, 175, 200).forEach { pct ->
            UdmOptionPill(
              label = "$pct%",
              selected = settings.textSizePercent == pct,
              onClick = { viewModel.updateSettings { it.copy(textSizePercent = pct) } }
            )
          }
        }
        Spacer(Modifier.height(14.dp))
        Text(
          "The quick brown fox jumps over the lazy dog.",
          fontSize = (14f * (settings.textSizePercent / 100f)).coerceIn(11f, 24f).sp,
          lineHeight = (20f * (settings.textSizePercent / 100f)).coerceIn(15f, 32f).sp,
          color = colors.textSecondary
        )
      }
    }

    SettingsSectionHeader("Pages")

    SettingsCard {
      SettingsToggleRow(
        title = "Dark pages",
        subtitle = "Darken pages that only have a light look, when UDM is dark.",
        checked = settings.darkPagesEnabled,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(darkPagesEnabled = v) } }
      )
      CardDivider()
      SettingsToggleRow(
        title = "Desktop site by default",
        subtitle = "Ask sites for their desktop version by default.",
        checked = settings.desktopModeDefault,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(desktopModeDefault = v) } }
      )
    }
  }
}

@Composable
fun BrowserStartPageSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  SettingsScrollSubScaffold(title = "Start page", onBack = onBack) {
    SettingsCard {
      SettingsToggleRow(
        title = "Often visited sites",
        subtitle = "Show quick links to sites you visit frequently on a new tab.",
        checked = settings.startPageShowFrequent,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(startPageShowFrequent = v) } }
      )
      CardDivider()
      SettingsToggleRow(
        title = "Bookmarks",
        subtitle = "Show saved bookmarks on your start page.",
        checked = settings.startPageShowBookmarks,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(startPageShowBookmarks = v) } }
      )
    }
  }
}

@Composable
fun BrowserPrivacySubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val creds by viewModel.savedCredentials.collectAsStateWithLifecycle()

  SettingsSubScaffold(title = "Privacy and site data", onBack = onBack) {
    item(key = "privacy_card", contentType = "settings_card") {
      SettingsCard {
        SettingsToggleRow(
          title = "Save browsing history",
          subtitle = "Keep history for non-private tabs.",
          checked = settings.saveBrowserHistory,
          onCheckedChange = { v -> viewModel.updateSettings { it.copy(saveBrowserHistory = v) } }
        )
        CardDivider()
        SettingsToggleRow(
          title = "Remember open tabs on exit",
          subtitle = "Restore non-private browser tabs when opening UDM.",
          checked = settings.rememberTabsOnExit,
          onCheckedChange = { v -> viewModel.updateSettings { it.copy(rememberTabsOnExit = v) } }
        )
        CardDivider()
        SettingsToggleRow(
          title = "Block harmful redirects",
          subtitle = "Stop cross-site script redirects and tracking bounce URLs.",
          checked = settings.redirectProtection,
          onCheckedChange = { v -> viewModel.updateSettings { it.copy(redirectProtection = v) } }
        )
        CardDivider()
        SettingsToggleRow(
          title = "Remove tracking parameters from URLs",
          subtitle = "Strip utm_*, fbclid, gclid, and similar trackers while keeping auth and media tokens.",
          checked = settings.stripTrackingParams,
          onCheckedChange = { v -> viewModel.updateSettings { it.copy(stripTrackingParams = v) } }
        )
        CardDivider()
        SettingsToggleRow(
          title = "Send Global Privacy Control (Sec-GPC)",
          subtitle = "Signal websites not to sell or share your data.",
          checked = settings.sendGpcSignal,
          onCheckedChange = { v -> viewModel.updateSettings { it.copy(sendGpcSignal = v) } }
        )
      }
    }

    item(key = "clear_history_btn", contentType = "button") {
      OutlinedButton(
        onClick = { viewModel.clearHistory() },
        modifier = Modifier.fillMaxWidth()
      ) {
        Text("Clear browsing history", color = colors.error)
      }
    }

    if (creds.isNotEmpty()) {
      item(key = "saved_logins_header", contentType = "section_header") { SettingsSectionHeader("Saved logins (${creds.size})") }
      items(creds, key = { it.id }, contentType = { "credential_row" }) { c ->
        SettingsCard {
          Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
              Text(c.host, color = colors.textPrimary, fontWeight = FontWeight.Medium)
              Text(c.username, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
            IconButton(onClick = { viewModel.deleteCredential(c.id) }) {
              Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete login", tint = colors.error)
            }
          }
        }
      }
    }
  }
}

@Composable
fun BrowserAdsPopupsSubScreen(
  viewModel: UdmViewModel,
  onNavigate: (SettingsDest) -> Unit,
  onBack: () -> Unit
) {
  val colors = LocalUdmColors.current
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val filterLists by viewModel.filterLists.collectAsStateWithLifecycle()
  val siteRules by viewModel.siteRules.collectAsStateWithLifecycle()
  val blockedPopups by viewModel.blockedPopups.collectAsStateWithLifecycle()

  val enabledListsCount = remember(filterLists) { filterLists.count { it.enabled } }
  val adAllowedCount = remember(siteRules) { siteRules.count { it.adBlockDisabled } }
  val popupAllowedCount = remember(siteRules) { siteRules.count { it.popupPolicy == "ALLOW" } }
  val updatedText =
    if (settings.filterListsLastCheckedAt > 0L) {
      "updated ${FormatUtils.relativeTime(settings.filterListsLastCheckedAt)}"
    } else "built-in rules ready"

  SettingsScrollSubScaffold(title = "Ads and pop-ups", onBack = onBack) {
    SettingsSectionHeader("Ads")
    SettingsCard {
      SettingsToggleRow(
        title = "Ad blocking",
        subtitle = "Blocks ads and trackers on the pages you open.",
        checked = settings.adBlockEnabled,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(adBlockEnabled = v) } }
      )
      CardDivider()
      SettingsNavRow(
        title = "Filter lists",
        subtitle = "$enabledListsCount lists on, $updatedText",
        onClick = { onNavigate(SettingsDest.BROWSER_FILTER_LISTS) }
      )
      CardDivider()
      SettingsNavRow(
        title = "Allowed sites",
        trailingValue = if (adAllowedCount == 0) "None" else "$adAllowedCount",
        onClick = { onNavigate(SettingsDest.BROWSER_ALLOWED_SITES) }
      )
    }

    SettingsCaption("Turn blocking off for one site from the page's ⋮ menu.")

    SettingsSectionHeader("Pop-ups and redirects")

    val popupOptions =
      listOf(
        Triple("ASK", "Ask me", "A card asks before a pop-up opens."),
        Triple("BLOCK", "Always block", "Pop-ups never open. Site settings and Blocked pop-ups count them."),
        Triple("ALLOW", "Always allow", "Pop-ups open in a new tab.")
      )

    popupOptions.forEach { (key, title, desc) ->
      val selected = settings.popupPolicy == key
      val icon =
        when (key) {
          "ASK" -> UdmPixelIcons.Bell
          "BLOCK" -> UdmPixelIcons.Shield
          else -> UdmPixelIcons.ExternalOpen
        }
      SettingsCard(
        highlighted = selected,
        modifier = Modifier.clickable {
          viewModel.updateSettings {
            it.copy(
              popupPolicy = key,
              blockPopupAds = key != "ALLOW"
            )
          }
        }
      ) {
        Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
          Box(
            modifier =
              Modifier.size(38.dp).drawBehind {
                val r = 10.dp.toPx()
                drawRoundRect(color = colors.raised, cornerRadius = CornerRadius(r, r))
              },
            contentAlignment = Alignment.Center
          ) {
            Icon(icon, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
          }
          Spacer(Modifier.width(12.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
          }
          Spacer(Modifier.width(10.dp))
          UdmPixelCheckbox(selected = selected)
        }
      }
    }

    SettingsCard {
      SettingsNavRow(
        title = "Blocked pop-ups",
        subtitle = if (blockedPopups.isEmpty()) "None" else "${blockedPopups.size} recent blocked",
        onClick = { onNavigate(SettingsDest.BROWSER_BLOCKED_POPUPS) }
      )
      CardDivider()
      SettingsNavRow(
        title = "Sites allowed to open pop-ups",
        trailingValue = if (popupAllowedCount == 0) "None" else "$popupAllowedCount",
        onClick = { onNavigate(SettingsDest.BROWSER_ALLOWED_SITES) }
      )
    }
  }
}

@Composable
fun BrowserAllowedSitesSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val siteRules by viewModel.siteRules.collectAsStateWithLifecycle()
  val customSites = remember(siteRules) { siteRules.filter { it.adBlockDisabled || it.popupPolicy != "DEFAULT" } }

  SettingsSubScaffold(title = "Allowed sites", onBack = onBack) {
    if (customSites.isEmpty()) {
      item(key = "allowed_empty", contentType = "empty_card") {
        SettingsCard {
          Text(
            "No sites excluded yet. Turn blocking or pop-ups off for a site from the browser's ⋮ menu.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            modifier = Modifier.padding(16.dp)
          )
        }
      }
    } else {
      items(customSites, key = { it.host }, contentType = { "site_rule_row" }) { rule ->
        SettingsCard {
          Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
              Text(rule.host, color = colors.textPrimary, fontWeight = FontWeight.Medium)
              val parts = buildList {
                if (rule.adBlockDisabled) add("Ads allowed")
                if (rule.popupPolicy != "DEFAULT") add("Pop-ups: ${rule.popupPolicy}")
              }
              Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
            IconButton(onClick = { viewModel.deleteSiteRule(rule.host) }) {
              Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove rule", tint = colors.error)
            }
          }
        }
      }
    }
  }
}

@Composable
fun BrowserBlockedPopupsSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val logs by viewModel.blockedPopups.collectAsStateWithLifecycle()

  SettingsSubScaffold(title = "Blocked pop-ups", onBack = onBack) {
    if (logs.isEmpty()) {
      item(key = "popups_empty", contentType = "empty_card") {
        SettingsCard {
          Text(
            "No pop-ups or harmful redirects blocked yet.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            modifier = Modifier.padding(16.dp)
          )
        }
      }
    } else {
      item(key = "clear_popups_btn", contentType = "button") {
        OutlinedButton(onClick = { viewModel.clearBlockedPopups() }, modifier = Modifier.fillMaxWidth()) {
          Text("Clear blocked pop-ups log", color = colors.error)
        }
      }
      items(logs, key = { it.id }, contentType = { "blocked_popup_row" }) { log ->
        SettingsCard {
          Column(modifier = Modifier.padding(14.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
              Text(log.sourceHost, color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
              Text(FormatUtils.relativeTime(log.blockedAt), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
            Text(log.targetUrl, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(log.reason, style = MaterialTheme.typography.labelSmall, color = colors.accent)
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrowserMoreSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val minSizeLabel = FormatUtils.formatMinSizeKb(settings.minDetectedMediaSizeKb)
  var showCustomSizeDialog by remember { mutableStateOf(false) }
  var customSizeInput by remember(settings.minDetectedMediaSizeKb) {
    mutableStateOf(
      if (settings.minDetectedMediaSizeKb >= 1024 && settings.minDetectedMediaSizeKb % 1024 == 0) {
        (settings.minDetectedMediaSizeKb / 1024).toString()
      } else if (settings.minDetectedMediaSizeKb >= 1024) {
        String.format(java.util.Locale.US, "%.1f", settings.minDetectedMediaSizeKb / 1024.0)
      } else {
        settings.minDetectedMediaSizeKb.toString()
      }
    )
  }
  var customUnitMb by remember(settings.minDetectedMediaSizeKb) {
    mutableStateOf(settings.minDetectedMediaSizeKb >= 1024 || settings.minDetectedMediaSizeKb == 0)
  }

  val sizePresets =
    remember {
      listOf(
        256 to "256 KB",
        512 to "512 KB",
        1024 to "1 MB",
        2048 to "2 MB",
        5120 to "5 MB",
        10240 to "10 MB",
        25600 to "25 MB",
        51200 to "50 MB"
      )
    }

  if (showCustomSizeDialog) {
    AlertDialog(
      onDismissRequest = { showCustomSizeDialog = false },
      containerColor = colors.card,
      title = { Text("Minimum file size", color = colors.textPrimary) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(
            "Videos and files smaller than this size will be hidden in the Files popup.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary
          )
          OutlinedTextField(
            value = customSizeInput,
            onValueChange = { customSizeInput = it },
            label = { Text(if (customUnitMb) "Size (MB)" else "Size (KB)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth().testTag("custom_min_size_input")
          )
          FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            UdmOptionPill(
              label = "MB",
              selected = customUnitMb,
              onClick = { customUnitMb = true }
            )
            UdmOptionPill(
              label = "KB",
              selected = !customUnitMb,
              onClick = { customUnitMb = false }
            )
          }
        }
      },
      dismissButton = {
        TextButton(onClick = { showCustomSizeDialog = false }) {
          Text("Cancel", color = colors.textSecondary)
        }
      },
      confirmButton = {
        TextButton(
          onClick = {
            val parsed = customSizeInput.trim().toDoubleOrNull()
            if (parsed != null && parsed >= 0.0) {
              val kb =
                if (customUnitMb) kotlin.math.round(parsed * 1024.0).toInt()
                else kotlin.math.round(parsed).toInt()
              viewModel.updateSettings {
                it.copy(
                  minDetectedMediaSizeKb = kb.coerceIn(0, 524_288),
                  hideSmallDetectedFiles = kb > 0
                )
              }
              showCustomSizeDialog = false
            }
          },
          modifier = Modifier.testTag("custom_min_size_save")
        ) {
          Text("Save", color = colors.accent)
        }
      }
    )
  }

  SettingsScrollSubScaffold(title = "More", onBack = onBack) {
    SettingsSectionHeader("Found files")
    SettingsCard {
      SettingsToggleRow(
        title = "Hide small files in Find videos",
        subtitle =
          if (settings.minDetectedMediaSizeKb > 0) {
            "Hides video and audio under $minSizeLabel and images under 50 KB in the list of found files."
          } else {
            "Minimum size filter is off; all detected sizes are shown."
          },
        checked = settings.hideSmallDetectedFiles,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(hideSmallDetectedFiles = v) } }
      )
      CardDivider()
      Column(modifier = Modifier.padding(16.dp)) {
        Text(
          "Minimum video & file size",
          style = MaterialTheme.typography.bodyLarge,
          color = colors.textPrimary,
          fontWeight = FontWeight.Medium
        )
        Spacer(Modifier.height(4.dp))
        Text(
          "Current threshold: $minSizeLabel (default 1 MB). Files below this size are hidden when filtering is on.",
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary
        )
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          sizePresets.forEach { (kb, label) ->
            UdmOptionPill(
              label = label,
              selected = settings.hideSmallDetectedFiles && settings.minDetectedMediaSizeKb == kb,
              onClick = {
                viewModel.updateSettings {
                  it.copy(
                    minDetectedMediaSizeKb = kb,
                    hideSmallDetectedFiles = true
                  )
                }
              },
              modifier = Modifier.testTag("min_size_preset_$kb")
            )
          }
          val isPreset = sizePresets.any { it.first == settings.minDetectedMediaSizeKb }
          UdmOptionPill(
            label = if (!isPreset && settings.minDetectedMediaSizeKb > 0) "Custom ($minSizeLabel)" else "Custom",
            selected = settings.hideSmallDetectedFiles && !isPreset && settings.minDetectedMediaSizeKb > 0,
            onClick = { showCustomSizeDialog = true },
            modifier = Modifier.testTag("min_size_custom_button")
          )
        }
      }
      CardDivider()
      Column(modifier = Modifier.padding(16.dp)) {
        Text("Default category in Files", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(4.dp))
        Text("Initial filter selected when opening detected page files.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf("Video", "All", "Image", "Audio").forEach { cat ->
            UdmOptionPill(
              label = cat,
              selected = settings.defaultFilesFilter.equals(cat, ignoreCase = true),
              onClick = { viewModel.updateSettings { it.copy(defaultFilesFilter = cat) } }
            )
          }
        }
      }
    }

    SettingsSectionHeader("Security")
    SettingsCard {
      SettingsToggleRow(
        title = "Cloudflare DNS (1.1.1.1)",
        subtitle = "Resolves browser pages and downloads using encrypted Cloudflare 1.1.1.1 DNS-over-HTTPS.",
        checked = settings.cloudflareDnsEnabled,
        onCheckedChange = { viewModel.toggleCloudflareDns() }
      )
      CardDivider()
      SettingsToggleRow(
        title = "Try https first",
        subtitle = "Opens the secure version of a site when there is one.",
        checked = settings.httpsFirst,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(httpsFirst = v) } }
      )
    }

    SettingsSectionHeader("Navigation")
    SettingsCard {
      SettingsToggleRow(
        title = "Pull to refresh page",
        subtitle = "Swipe down at the top of a web page in Browser to reload it.",
        checked = settings.pullToRefreshEnabled,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(pullToRefreshEnabled = v) } }
      )
    }

    SettingsSectionHeader("Video & fullscreen")
    SettingsCard {
      SettingsToggleRow(
        title = "Auto-rotate fullscreen video",
        subtitle = "Follow phone orientation in fullscreen (portrait stays portrait, landscape rotates to landscape). Turn off to keep current orientation locked.",
        checked = settings.fullscreenAutoRotate,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(fullscreenAutoRotate = v) } }
      )
      CardDivider()
      SettingsToggleRow(
        title = "Smart video orientation",
        subtitle = "Automatically open landscape videos in landscape and portrait videos in portrait.",
        checked = settings.smartFullscreenVideoOrientation,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(smartFullscreenVideoOrientation = v) } }
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrowserUserScriptsSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val scripts by viewModel.userScripts.collectAsStateWithLifecycle()
  var editingScript by remember { mutableStateOf<UserScriptEntity?>(null) }
  var showEditor by remember { mutableStateOf(false) }
  var name by remember { mutableStateOf("") }
  var matchPattern by remember { mutableStateOf("") }
  var scriptCode by remember { mutableStateOf("") }
  var approveNow by remember { mutableStateOf(true) }
  var validationError by remember { mutableStateOf<String?>(null) }

  if (showEditor) {
    AlertDialog(
      onDismissRequest = { showEditor = false },
      containerColor = colors.card,
      title = { Text(if (editingScript == null) "New user script" else "Edit user script", color = colors.textPrimary) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = name,
            onValueChange = { name = it; validationError = null },
            label = { Text("Script name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("user_script_name_input")
          )
          OutlinedTextField(
            value = matchPattern,
            onValueChange = { matchPattern = it; validationError = null },
            label = { Text("Site pattern (e.g. https://example.com/*)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("user_script_pattern_input")
          )
          OutlinedTextField(
            value = scriptCode,
            onValueChange = { scriptCode = it; validationError = null },
            label = { Text("JavaScript") },
            minLines = 4,
            maxLines = 8,
            modifier = Modifier.fillMaxWidth().testTag("user_script_code_input")
          )
          SettingsToggleRow(
            title = "Approve script to run",
            subtitle = "Only approved scripts run on matching sites.",
            checked = approveNow,
            onCheckedChange = { approveNow = it }
          )
          validationError?.let { err ->
            Text(err, color = colors.error, style = MaterialTheme.typography.bodySmall)
          }
        }
      },
      dismissButton = {
        TextButton(onClick = { showEditor = false }) { Text("Cancel", color = colors.textSecondary) }
      },
      confirmButton = {
        TextButton(
          onClick = {
            val res =
              viewModel.saveUserScript(
                id = editingScript?.id ?: 0L,
                name = name,
                matchPattern = matchPattern,
                scriptCode = scriptCode,
                enabled = editingScript?.enabled ?: true,
                approvedByUser = approveNow
              )
            if (res.isValid) {
              showEditor = false
            } else {
              validationError = res.errorMessage ?: "Invalid user script"
            }
          },
          modifier = Modifier.testTag("user_script_save_button")
        ) { Text("Save", color = colors.accent) }
      }
    )
  }

  SettingsSubScaffold(title = "User scripts", onBack = onBack) {
    item(key = "user_scripts_intro", contentType = "settings_card") {
      SettingsCard {
        Column(modifier = Modifier.padding(16.dp)) {
          Text("Experimental custom scripts", style = MaterialTheme.typography.titleSmall, color = colors.warning)
          Spacer(Modifier.height(4.dp))
          Text(
            "User scripts run only on pages matching an explicit site pattern. Untrusted scripts must be explicitly approved before execution.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary
          )
          Spacer(Modifier.height(10.dp))
          Button(
            onClick = {
              editingScript = null
              name = ""
              matchPattern = "https://"
              scriptCode = ""
              approveNow = true
              validationError = null
              showEditor = true
            },
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
            modifier = Modifier.testTag("add_user_script_button")
          ) { Text("Add user script") }
        }
      }
    }

    if (scripts.isEmpty()) {
      item(key = "user_scripts_empty", contentType = "empty_card") {
        SettingsCard {
          Text(
            "No user scripts added yet.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            modifier = Modifier.padding(16.dp)
          )
        }
      }
    } else {
      items(scripts, key = { it.id }, contentType = { "user_script_row" }) { s ->
        SettingsCard {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
              Column(modifier = Modifier.weight(1f)) {
                Text(s.name, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(s.matchPattern, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
              }
              IconButton(
                onClick = {
                  editingScript = s
                  name = s.name
                  matchPattern = s.matchPattern
                  scriptCode = s.scriptCode
                  approveNow = s.approvedByUser
                  validationError = null
                  showEditor = true
                }
              ) { Icon(Icons.Outlined.Edit, contentDescription = "Edit script", tint = colors.textSecondary) }
              IconButton(onClick = { viewModel.deleteUserScript(s.id) }) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete script", tint = colors.error)
              }
              UdmToggleSwitch(checked = s.enabled, onCheckedChange = { viewModel.toggleUserScript(s) })
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
              UdmOptionPill(
                label = if (s.approvedByUser) "Approved" else "Needs approval",
                selected = s.approvedByUser,
                onClick = { viewModel.setUserScriptApproved(s.id, !s.approvedByUser) }
              )
            }
          }
        }
      }
    }
  }
}

@Composable
fun BrowserBookmarksSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
  SettingsSubScaffold(title = "Bookmarks", onBack = onBack) {
    if (bookmarks.isEmpty()) {
      item(key = "bookmarks_empty", contentType = "empty_card") {
        SettingsCard {
          Text("No bookmarks saved yet.", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary, modifier = Modifier.padding(16.dp))
        }
      }
    } else {
      items(bookmarks, key = { it.id }, contentType = { "bookmark_row" }) { bm ->
        SettingsCard(
          modifier = Modifier.clickable {
            viewModel.newBrowserTab(bm.url)
            viewModel.selectMainTab(MainTab.BROWSER)
          }
        ) {
          Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
              Text(bm.title, color = colors.textPrimary, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
              Text(bm.url, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { viewModel.removeBookmark(bm.id) }) {
              Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove bookmark", tint = colors.error)
            }
          }
        }
      }
    }
  }
}

@Composable
fun BrowserHistorySubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val history by viewModel.history.collectAsStateWithLifecycle()
  SettingsSubScaffold(title = "History", onBack = onBack) {
    if (history.isEmpty()) {
      item(key = "history_empty", contentType = "empty_card") {
        SettingsCard {
          Text("No browsing history.", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary, modifier = Modifier.padding(16.dp))
        }
      }
    } else {
      item(key = "clear_history_btn", contentType = "button") {
        OutlinedButton(onClick = { viewModel.clearHistory() }, modifier = Modifier.fillMaxWidth()) {
          Text("Clear all history", color = colors.error)
        }
      }
      items(history, key = { it.id }, contentType = { "history_row" }) { h ->
        SettingsCard(
          modifier = Modifier.clickable {
            viewModel.newBrowserTab(h.url)
            viewModel.selectMainTab(MainTab.BROWSER)
          }
        ) {
          Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
              Text(h.title, color = colors.textPrimary, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
              Text(h.url, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { viewModel.deleteHistoryItem(h.id) }) {
              Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete history entry", tint = colors.error)
            }
          }
        }
      }
    }
  }
}
