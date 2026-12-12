package com.example.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.FilterListEntity
import com.example.data.SearchSourceEntity
import com.example.engine.FormatUtils
import com.example.ui.theme.LocalUdmColors
import com.example.viewmodel.UdmViewModel
import java.text.NumberFormat
import java.util.Locale

@Composable
fun FilterListsSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val lists by viewModel.filterLists.collectAsStateWithLifecycle()
  val isUpdating by viewModel.filterUpdateInProgress.collectAsStateWithLifecycle()
  var regionsExpanded by remember { mutableStateOf(false) }
  var showAddCustomDialog by remember { mutableStateOf(false) }
  var customName by remember { mutableStateOf("") }
  var customUrl by remember { mutableStateOf("") }

  if (showAddCustomDialog) {
    AlertDialog(
      onDismissRequest = { showAddCustomDialog = false },
      containerColor = colors.card,
      title = { Text("Add list address", color = colors.textPrimary) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Enter an Adblock Plus or hosts filter list URL.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
          OutlinedTextField(
            value = customName,
            onValueChange = { customName = it },
            label = { Text("Name (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
          )
          OutlinedTextField(
            value = customUrl,
            onValueChange = { customUrl = it },
            label = { Text("https://...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
          )
        }
      },
      dismissButton = {
        TextButton(onClick = { showAddCustomDialog = false }) { Text("Cancel", color = colors.textSecondary) }
      },
      confirmButton = {
        TextButton(
          onClick = {
            if (customUrl.isNotBlank()) {
              viewModel.addCustomFilterList(customName, customUrl)
              customName = ""; customUrl = ""
              showAddCustomDialog = false
            }
          }
        ) { Text("Add", color = colors.accent) }
      }
    )
  }

  val enabledCount = remember(lists) { lists.count { it.enabled } }
  val grouped = remember(lists) { lists.groupBy { it.category } }
  val numFmt = remember { NumberFormat.getIntegerInstance(Locale.US) }
  val categoryOrder = listOf("Built in", "Ads", "Privacy", "Malware", "Annoyances", "Multipurpose", "Custom")

  SettingsScrollSubScaffold(title = "Filter lists", onBack = onBack, itemSpacing = 0.dp) {
    Box(modifier = Modifier.padding(bottom = 12.dp)) {
      SettingsCaption(
        "$enabledCount lists on. UDM checks for new versions once a day on Wi-Fi, even when it's closed."
      )
    }

    categoryOrder.forEach { catName ->
      val catItems = grouped[catName].orEmpty()
      val isBuiltInCat = catName == "Built in"
      if (catItems.isNotEmpty() || isBuiltInCat) {
        Box(modifier = Modifier.padding(top = 6.dp, bottom = 6.dp)) {
          SettingsSectionHeader(catName)
        }
        SettingsCard(modifier = Modifier.padding(bottom = 6.dp)) {
          catItems.forEachIndexed { idx, fl ->
            FilterListToggleRow(
              item = fl,
              numFmt = numFmt,
              onToggle = { viewModel.toggleFilterList(fl) },
              onDeleteCustom = if (!fl.isBuiltIn) { { viewModel.deleteCustomFilterList(fl.id) } } else null
            )
            if (idx < catItems.lastIndex || isBuiltInCat) {
              CardDivider()
            }
          }
          if (isBuiltInCat) {
            Row(
              modifier =
                Modifier.fillMaxWidth()
                  .clickable { showAddCustomDialog = true }
                  .padding(horizontal = 16.dp, vertical = 14.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Box(
                modifier =
                  Modifier.size(32.dp).drawWithCache {
                    val r = 8.dp.toPx()
                    val cr = CornerRadius(r, r)
                    val bgColor = colors.raised
                    onDrawBehind {
                      drawRoundRect(color = bgColor, cornerRadius = cr)
                    }
                  },
                contentAlignment = Alignment.Center
              ) {
                Icon(Icons.Outlined.Add, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
              }
              Spacer(Modifier.width(12.dp))
              Text("Add list address", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, modifier = Modifier.weight(1f))
              Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
            }
          }
        }
      }
    }

    val regionItems = grouped["Regions"].orEmpty()
    if (regionItems.isNotEmpty()) {
      Box(modifier = Modifier.padding(top = 6.dp, bottom = 6.dp)) {
        SettingsSectionHeader("Regions")
      }
      SettingsCard(modifier = Modifier.padding(bottom = 6.dp)) {
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .clickable { regionsExpanded = !regionsExpanded }
              .padding(horizontal = 16.dp, vertical = 14.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("${regionItems.size} lists", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, modifier = Modifier.weight(1f))
          Text(if (regionsExpanded) "Hide" else "Show", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
          Spacer(Modifier.width(4.dp))
          Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
        }
        if (regionsExpanded) {
          CardDivider()
          regionItems.forEachIndexed { idx, fl ->
            FilterListToggleRow(
              item = fl,
              numFmt = numFmt,
              onToggle = { viewModel.toggleFilterList(fl) }
            )
            if (idx < regionItems.lastIndex) CardDivider()
          }
        }
      }
    }

    OutlinedButton(
      onClick = { viewModel.updateAllEnabledFilterListsNow() },
      enabled = !isUpdating,
      shape = RoundedCornerShape(12.dp),
      border = BorderStroke(1.dp, colors.border),
      colors = ButtonDefaults.outlinedButtonColors(containerColor = colors.card),
      modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(48.dp)
    ) {
      Icon(Icons.Outlined.Download, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(18.dp))
      Spacer(Modifier.width(8.dp))
      Text(
        if (isUpdating) "Updating lists..." else "Update now",
        color = colors.textPrimary,
        fontWeight = FontWeight.SemiBold
      )
    }

    Box(modifier = Modifier.padding(top = 6.dp)) {
      SettingsCaption(
        "Lists come from the projects that make them: easylist.to, uBlock Origin and StevenBlack on GitHub.\n\n" +
          "A list you turn on is downloaded to your phone from its authors. The list of lists comes from uBlock Origin, at a version a day old or more."
      )
    }
  }
}

@Composable
private fun FilterListToggleRow(
  item: FilterListEntity,
  numFmt: NumberFormat,
  onToggle: () -> Unit,
  onDeleteCustom: (() -> Unit)? = null
) {
  val colors = LocalUdmColors.current
  val metaText =
    if (item.enabled && item.ruleCount > 0) {
      val updatedStr =
        if (item.lastUpdated > 0L) "Updated ${FormatUtils.relativeTime(item.lastUpdated)}"
        else if (item.status.startsWith("Error")) item.status
        else "Active"
      "${numFmt.format(item.ruleCount)} rules · $updatedStr"
    } else ""

  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clickable(onClick = onToggle)
        .padding(horizontal = 16.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        item.name,
        style = MaterialTheme.typography.bodyLarge,
        color = colors.textPrimary,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
      if (item.description.isNotBlank() && item.category != "Regions") {
        Spacer(Modifier.height(2.dp))
        Text(
          item.description,
          style = MaterialTheme.typography.bodySmall,
          color = colors.textSecondary,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis
        )
      }
      if (metaText.isNotBlank()) {
        Spacer(Modifier.height(2.dp))
        Text(
          metaText,
          style = MaterialTheme.typography.labelSmall,
          color = if (item.status.startsWith("Error")) colors.error else colors.textSecondary
        )
      }
    }
    if (onDeleteCustom != null) {
      IconButton(onClick = onDeleteCustom, modifier = Modifier.size(34.dp)) {
        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete list", tint = colors.error, modifier = Modifier.size(18.dp))
      }
    }
    Spacer(Modifier.width(10.dp))
    UdmToggleSwitch(checked = item.enabled, onCheckedChange = { onToggle() })
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchSourcesSubScreen(viewModel: UdmViewModel, onBack: () -> Unit) {
  val colors = LocalUdmColors.current
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val sources by viewModel.searchSources.collectAsStateWithLifecycle()
  var selectedCat by remember { mutableStateOf("All") }
  var showAddTorznabDialog by remember { mutableStateOf(false) }
  var torznabName by remember { mutableStateOf("") }
  var torznabUrl by remember { mutableStateOf("") }

  if (showAddTorznabDialog) {
    AlertDialog(
      onDismissRequest = { showAddTorznabDialog = false },
      containerColor = colors.card,
      title = { Text("Connect Jackett or Prowlarr", color = colors.textPrimary) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Enter your Torznab feed name and URL (including apikey=...).", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
          OutlinedTextField(value = torznabName, onValueChange = { torznabName = it }, label = { Text("Indexer name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
          OutlinedTextField(value = torznabUrl, onValueChange = { torznabUrl = it }, label = { Text("Torznab URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
      },
      dismissButton = { TextButton(onClick = { showAddTorznabDialog = false }) { Text("Cancel", color = colors.textSecondary) } },
      confirmButton = {
        TextButton(
          onClick = {
            if (torznabName.isNotBlank() && torznabUrl.isNotBlank()) {
              viewModel.addCustomTorznabSource(torznabName, torznabUrl)
              torznabName = ""; torznabUrl = ""
              showAddTorznabDialog = false
            }
          }
        ) { Text("Connect", color = colors.accent) }
      }
    )
  }

  val filteredSources =
    remember(sources, settings.showAdultSources, selectedCat) {
      sources.filter { src ->
        (settings.showAdultSources || !src.isAdult) &&
          (selectedCat == "All" || src.categorySupport.contains(selectedCat, ignoreCase = true) || src.categorySupport.contains("Everything", ignoreCase = true))
      }
    }
  val onList = remember(filteredSources) { filteredSources.filter { it.enabled } }
  val offList = remember(filteredSources) { filteredSources.filter { !it.enabled } }

  SettingsScrollSubScaffold(title = "Search sources", onBack = onBack, itemSpacing = 0.dp) {
    Box(modifier = Modifier.padding(bottom = 10.dp)) {
      SettingsCaption(
        "UDM asks every source you turn on at the same time. Open a source to set which one wins when two return the same torrent."
      )
    }

    Box(modifier = Modifier.padding(top = 6.dp, bottom = 6.dp)) { SettingsSectionHeader("What sources to show") }
    SettingsCard(modifier = Modifier.padding(bottom = 10.dp)) {
      SettingsToggleRow(
        title = "Show adult sources",
        subtitle = "Hidden until you turn this on",
        checked = settings.showAdultSources,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(showAdultSources = v) } }
      )
      CardDivider()
      SettingsToggleRow(
        title = "Warn about risky sources",
        subtitle = "Mark results from sources known for fake or harmful uploads.",
        checked = settings.warnRiskySources,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(warnRiskySources = v) } }
      )
    }

    Box(modifier = Modifier.padding(top = 6.dp, bottom = 6.dp)) { SettingsSectionHeader("How search behaves") }
    SettingsCard(modifier = Modifier.padding(bottom = 10.dp)) {
      Column(modifier = Modifier.padding(16.dp)) {
        Text("Wait for slow sources", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf(5, 8, 15).forEach { sec ->
            UdmOptionPill(
              label = "$sec s",
              selected = settings.searchTimeoutSec == sec,
              onClick = { viewModel.updateSettings { it.copy(searchTimeoutSec = sec) } }
            )
          }
        }
        Spacer(Modifier.height(14.dp))
        Text("Results per source", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf(25, 50, 100).forEach { cnt ->
            UdmOptionPill(
              label = "$cnt",
              selected = settings.resultsPerSource == cnt,
              onClick = { viewModel.updateSettings { it.copy(resultsPerSource = cnt) } }
            )
          }
        }
      }
      CardDivider()
      SettingsToggleRow(
        title = "Hide dead torrents",
        subtitle = "Results no one is sharing",
        checked = settings.hideDeadTorrents,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(hideDeadTorrents = v) } }
      )
      CardDivider()
      SettingsToggleRow(
        title = "Trusted uploaders only",
        subtitle = "Hide Pirate Bay uploads from ordinary members",
        checked = settings.trustedUploadersOnly,
        onCheckedChange = { v -> viewModel.updateSettings { it.copy(trustedUploadersOnly = v) } }
      )
    }

    Box(modifier = Modifier.padding(top = 6.dp, bottom = 6.dp)) { SettingsSectionHeader("Results") }
    SettingsCard(modifier = Modifier.padding(bottom = 6.dp)) {
      Column(modifier = Modifier.padding(16.dp)) {
        Text("Result name lines", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf(1 to "1", 2 to "2", 3 to "3", Int.MAX_VALUE to "Full name").forEach { (lines, label) ->
            UdmOptionPill(
              label = label,
              selected = settings.searchResultNameLines == lines,
              onClick = { viewModel.updateSettings { it.copy(searchResultNameLines = lines) } }
            )
          }
        }
      }
    }
    Box(modifier = Modifier.padding(bottom = 10.dp)) { SettingsCaption("How many lines a long result name can use in Search.") }

    Box(modifier = Modifier.padding(top = 6.dp, bottom = 6.dp)) { SettingsSectionHeader("Show sources for") }
    Row(
      modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      listOf("All", "Movies", "TV", "Anime", "Music", "Apps", "Books").forEach { cat ->
        UdmOptionPill(label = cat, selected = selectedCat == cat, onClick = { selectedCat = cat })
      }
    }

    Box(modifier = Modifier.padding(top = 6.dp, bottom = 6.dp)) { SettingsSectionHeader("On · ${onList.size}") }
    if (onList.isNotEmpty()) {
      SettingsCard(modifier = Modifier.padding(bottom = 6.dp)) {
        onList.forEachIndexed { idx, src ->
          SearchSourceRowItem(
            indexText = "${idx + 1}",
            src = src,
            warnRisky = settings.warnRiskySources,
            onToggle = { viewModel.toggleSearchSource(src) }
          )
          if (idx < onList.lastIndex) CardDivider(startPaddingDp = 52)
        }
      }
    }

    Box(modifier = Modifier.padding(top = 6.dp, bottom = 6.dp)) { SettingsSectionHeader("Off") }
    if (offList.isNotEmpty()) {
      SettingsCard(modifier = Modifier.padding(bottom = 6.dp)) {
        offList.forEachIndexed { idx, src ->
          SearchSourceRowItem(
            indexText = null,
            src = src,
            warnRisky = settings.warnRiskySources,
            onToggle = { viewModel.toggleSearchSource(src) }
          )
          if (idx < offList.lastIndex) CardDivider(startPaddingDp = 52)
        }
      }
    }

    Box(modifier = Modifier.padding(top = 6.dp, bottom = 6.dp)) { SettingsSectionHeader("Your own indexer") }
    SettingsCard(modifier = Modifier.padding(bottom = 10.dp).clickable { showAddTorznabDialog = true }) {
      Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
          modifier =
            Modifier.size(36.dp).drawWithCache {
              val r = 10.dp.toPx()
              val cr = CornerRadius(r, r)
              val bgColor = colors.raised
              onDrawBehind {
                drawRoundRect(color = bgColor, cornerRadius = cr)
              }
            },
          contentAlignment = Alignment.Center
        ) {
          Icon(Icons.Outlined.Add, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text("Connect Jackett or Prowlarr", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.Medium)
          Text("Search any tracker your server supports, including private ones", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
      }
    }

    SettingsCaption("UDM doesn't host or index anything. Sources are third-party websites; you're responsible for what you download.")
  }
}

@Composable
private fun SearchSourceRowItem(
  indexText: String?,
  src: SearchSourceEntity,
  warnRisky: Boolean,
  onToggle: () -> Unit
) {
  val colors = LocalUdmColors.current
  val monogram = src.monogram.ifBlank { src.name.take(2).uppercase() }
  val subtitle = src.subtitle.ifBlank { src.categorySupport }

  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clickable(onClick = onToggle)
        .padding(horizontal = 14.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    if (indexText != null) {
      Text(
        indexText,
        color = colors.textSecondary,
        fontSize = 13.sp,
        modifier = Modifier.width(20.dp)
      )
    }
    Box(
      modifier =
        Modifier.size(30.dp).drawWithCache {
          val r = 6.dp.toPx()
          val cr = CornerRadius(r, r)
          val strokeStyle = Stroke(width = 1.dp.toPx())
          val fillColor = if (src.enabled) colors.accentContainer else colors.raised
          val borderColor = if (src.enabled) colors.accent else colors.border
          onDrawBehind {
            drawRoundRect(color = fillColor, cornerRadius = cr)
            drawRoundRect(color = borderColor, cornerRadius = cr, style = strokeStyle)
          }
        },
      contentAlignment = Alignment.Center
    ) {
      Text(
        monogram,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        color = if (src.enabled) colors.accent else colors.textSecondary
      )
    }
    Spacer(Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          src.name,
          style = MaterialTheme.typography.bodyLarge,
          color = colors.textPrimary,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
        if (src.isUnsafe && warnRisky) {
          Spacer(Modifier.width(8.dp))
          Box(
            modifier =
              Modifier.drawWithCache {
                val r = 4.dp.toPx()
                val cr = CornerRadius(r, r)
                val strokeStyle = Stroke(width = 1.dp.toPx())
                val fillColor = colors.warningSurface
                val borderColor = colors.warningBorder
                onDrawBehind {
                  drawRoundRect(color = fillColor, cornerRadius = cr)
                  drawRoundRect(color = borderColor, cornerRadius = cr, style = strokeStyle)
                }
              }.padding(horizontal = 5.dp, vertical = 1.dp)
          ) {
            Text(
              "Unsafe",
              color = colors.warning,
              fontSize = 10.sp,
              fontWeight = FontWeight.SemiBold
            )
          }
        }
      }
      Text(
        subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = if (src.isUnsafe && warnRisky) colors.warning.copy(alpha = 0.9f) else colors.textSecondary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
      )
    }
    Spacer(Modifier.width(10.dp))
    UdmToggleSwitch(checked = src.enabled, onCheckedChange = { onToggle() })
  }
}
