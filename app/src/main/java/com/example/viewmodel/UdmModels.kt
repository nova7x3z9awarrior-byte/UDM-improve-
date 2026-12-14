package com.example.viewmodel

import androidx.compose.runtime.Immutable
import com.example.data.TransferKind
import com.example.data.TransferStatus
import com.example.engine.DetectedMediaItem
import com.example.engine.ExtractionResult
import com.example.engine.ParsedTorrent
import com.example.engine.ProviderStatusSnapshot
import com.example.engine.SearchResultItem
import com.example.engine.SubtitleSearchResult

enum class MainTab(val route: String, val label: String) {
  TRANSFERS("transfers", "Transfers"),
  SEARCH("search", "Search"),
  BROWSER("browser", "Browser"),
  SETTINGS("settings", "Settings"),
  FEEDS("feeds", "Feeds"),
  ASSISTANT("assistant", "Assistant")
}

enum class TransferFilter(val label: String) {
  ALL("All"),
  DOWNLOADING("Downloading"),
  SEEDING("Seeding"),
  PAUSED("Paused"),
  DONE("Done"),
  ERRORS("Errors")
}

enum class TransferSort(val label: String) {
  NEWEST("Newest"),
  NAME("Name"),
  SIZE("Size"),
  PROGRESS("Progress")
}

enum class DetectionSessionStatus {
  ACTIVE,
  SCANNING,
  SUPERSEDED,
  IDLE
}

@Immutable
data class DetectionSession(
  val sessionId: String,
  val tabId: String,
  val pageUrl: String = "",
  val videoPageIdentity: String = "",
  val serverIdentity: String = "default",
  val createdAt: Long = System.currentTimeMillis(),
  val streams: List<DetectedMediaItem> = emptyList(),
  val status: DetectionSessionStatus = DetectionSessionStatus.ACTIVE
)

@Immutable
data class BrowserTabState(
  val id: String,
  val title: String = "New Tab",
  val url: String = "",
  val isIncognito: Boolean = false,
  val isLoading: Boolean = false,
  val progress: Int = 0,
  val canGoBack: Boolean = false,
  val canGoForward: Boolean = false,
  val desktopMode: Boolean = false,
  val isSecure: Boolean = true,
  val activeDetectionSession: DetectionSession = DetectionSession(
    sessionId = "${id}_s0",
    tabId = id,
    pageUrl = url
  ),
  val blockedOnPage: Int = 0,
  val renderGeneration: Int = 0,
  val softwareLayerFallback: Boolean = false,
  val scrollX: Int = 0,
  val scrollY: Int = 0,
  val isHibernated: Boolean = false
) {
  val detectedMedia: List<DetectedMediaItem>
    get() = activeDetectionSession.streams
}

@Immutable
data class SearchUiState(
  val query: String = "",
  val selectedCategory: String = "All",
  val isSearching: Boolean = false,
  val results: List<SearchResultItem> = emptyList(),
  val providerStatuses: List<ProviderStatusSnapshot> = emptyList(),
  val sortBy: String = "Seeders", // Seeders, Size, Title
  val minSeeders: Int = 0
)

@Immutable
data class PendingPopupPrompt(
  val tabId: String,
  val sourceHost: String,
  val targetUrl: String,
  val isRedirect: Boolean = false
)

@Immutable
data class PendingSslErrorPrompt(
  val tabId: String,
  val host: String,
  val url: String,
  val primaryError: Int
)

@Immutable
data class PendingDownloadConfirm(
  val url: String,
  val title: String,
  val sourcePageUrl: String = "",
  val referer: String = "",
  val userAgent: String = "",
  val mimeType: String = "application/octet-stream",
  val kind: TransferKind = TransferKind.DIRECT,
  val estimatedBytes: Long = -1L,
  val isStream: Boolean = false
)

@Immutable
data class PendingTorrentDialog(
  val torrent: ParsedTorrent,
  val isDuplicate: Boolean = false
)

@Immutable
data class PendingExtractionDialog(
  val result: ExtractionResult
)

@Immutable
data class PendingRelinkDialog(
  val downloadId: String,
  val oldTitle: String,
  val newUrl: String,
  val newSize: Long,
  val oldSize: Long,
  val identityMatches: Boolean
)

@Immutable
data class SubtitleDialogState(
  val isLoading: Boolean = false,
  val query: String = "",
  val results: List<SubtitleSearchResult> = emptyList(),
  val error: String? = null
)

enum class DuplicateResolution {
  OPEN_EXISTING,
  OVERWRITE,
  KEEP_BOTH
}

@Immutable
data class PendingDuplicateFileDialog(
  val draftEntity: com.example.data.DownloadEntity,
  val existingFilePath: String,
  val startImmediately: Boolean
)

@Immutable
data class UndoRemoveEvent(
  val items: List<com.example.data.DownloadEntity>,
  val message: String
)

fun TransferStatus.matchesFilter(filter: TransferFilter): Boolean =
  when (filter) {
    TransferFilter.ALL -> true
    TransferFilter.DOWNLOADING ->
      this == TransferStatus.DOWNLOADING ||
        this == TransferStatus.RESOLVING ||
        this == TransferStatus.QUEUED ||
        this == TransferStatus.INITIALIZING ||
        this == TransferStatus.VERIFYING ||
        this == TransferStatus.CHECKING ||
        this == TransferStatus.MOVING
    TransferFilter.SEEDING -> this == TransferStatus.SEEDING
    TransferFilter.PAUSED -> this == TransferStatus.PAUSED || this == TransferStatus.PAUSING
    TransferFilter.DONE -> this == TransferStatus.FINISHED || this == TransferStatus.COMPLETED
    TransferFilter.ERRORS -> this == TransferStatus.ERROR || this == TransferStatus.NEEDS_LINK
  }
