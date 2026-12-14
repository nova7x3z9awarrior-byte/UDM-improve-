package com.example.data

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class TransferKind {
  DIRECT,
  VIDEO,
  AUDIO,
  HLS,
  DASH,
  TORRENT
}

enum class TransferStatus(val label: String, val isActive: Boolean, val isTerminal: Boolean) {
  RESOLVING("Resolving", true, false),
  INITIALIZING("Initializing", true, false),
  QUEUED("Queued", true, false),
  DOWNLOADING("Downloading", true, false),
  SEEDING("Seeding", true, false),
  PAUSING("Pausing", false, false),
  PAUSED("Paused", false, false),
  VERIFYING("Verifying", true, false),
  CHECKING("Checking", true, false),
  MOVING("Moving", true, false),
  NEEDS_LINK("Needs link", false, false),
  FINISHED("Finished", false, true),
  COMPLETED("Completed", false, true),
  ERROR("Error", false, false);

  val isCompleted: Boolean
    get() = this == FINISHED || this == COMPLETED
}

@Immutable
@Entity(
  tableName = "downloads",
  indices = [Index(value = ["status"]), Index(value = ["createdAt"])]
)
data class DownloadEntity(
  @PrimaryKey val id: String,
  val title: String,
  val url: String,
  val originalUrl: String = "",
  val sourcePageUrl: String = "",
  val referer: String = "",
  val userAgent: String = "",
  val mimeType: String = "application/octet-stream",
  val kind: TransferKind = TransferKind.DIRECT,
  val status: TransferStatus = TransferStatus.QUEUED,
  val totalBytes: Long = -1L,
  val downloadedBytes: Long = 0L,
  val uploadedBytes: Long = 0L,
  val speedBytesPerSec: Long = 0L,
  val uploadSpeedBytesPerSec: Long = 0L,
  val etaSeconds: Long = -1L,
  val peersCount: Int = 0,
  val seedsCount: Int = 0,
  val partsCount: Int = 8,
  val supportsRange: Boolean = false,
  val eTag: String = "",
  val lastModified: String = "",
  val filePath: String = "",
  val safUri: String = "",
  val errorMessage: String = "",
  val metadataJson: String = "",
  val isPausedByRule: Boolean = false,
  val pausedReason: String = "",
  val scheduledWindow: String = "",
  val priority: Int = 0,
  val retryCount: Int = 0,
  val createdAt: Long = System.currentTimeMillis(),
  val completedAt: Long = 0L
)

@Immutable
@Entity(tableName = "bookmarks", indices = [Index(value = ["url"], unique = true)])
data class BookmarkEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val title: String,
  val url: String,
  val folder: String = "Bookmarks",
  val createdAt: Long = System.currentTimeMillis()
)

@Immutable
@Entity(tableName = "history", indices = [Index(value = ["visitedAt"])])
data class HistoryEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val title: String,
  val url: String,
  val visitedAt: Long = System.currentTimeMillis()
)

@Immutable
@Entity(tableName = "recent_searches", indices = [Index(value = ["query"], unique = true)])
data class RecentSearchEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val query: String,
  val category: String = "All",
  val searchedAt: Long = System.currentTimeMillis()
)

@Immutable
@Entity(tableName = "search_sources")
data class SearchSourceEntity(
  @PrimaryKey val id: String,
  val name: String,
  val categorySupport: String,
  val endpointUrl: String,
  val kind: String, // "ARCHIVE", "YTS", "EZTV", "TORRENTS_CSV", "NYAA_RSS", "GUTENDEX", "LIBRIVOX", "HTML_INDEX", "TORZNAB"
  val enabled: Boolean = true,
  val isBuiltIn: Boolean = true,
  val lastStatus: String = "Ready",
  val lastLatencyMs: Long = 0L,
  val subtitle: String = "",
  val monogram: String = "",
  val isUnsafe: Boolean = false,
  val isAdult: Boolean = false,
  val sortOrder: Int = 0
)

@Immutable
@Entity(tableName = "filter_lists")
data class FilterListEntity(
  @PrimaryKey val id: String,
  val name: String,
  val description: String,
  val url: String,
  val category: String,
  val enabled: Boolean = true,
  val isBuiltIn: Boolean = true,
  val ruleCount: Int = 0,
  val lastUpdated: Long = 0L,
  val status: String = "Active",
  val eTag: String = "",
  val lastModified: String = "",
  val sortOrder: Int = 0
)

@Immutable
@Entity(tableName = "site_rules")
data class SiteRuleEntity(
  @PrimaryKey val host: String,
  val adBlockDisabled: Boolean = false,
  val popupPolicy: String = "DEFAULT", // DEFAULT, BLOCK, ALLOW, ASK
  val customHideSelectors: String = "",
  val updatedAt: Long = System.currentTimeMillis(),
  val desktopModeOverride: String = "DEFAULT" // DEFAULT, DESKTOP, MOBILE
)

@Immutable
@Entity(tableName = "feeds")
data class FeedEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val title: String,
  val url: String,
  val matchRegex: String = "",
  val categoryFilter: String = "",
  val autoDownload: Boolean = true,
  val enabled: Boolean = true,
  val lastCheckedAt: Long = 0L,
  val lastItemCount: Int = 0
)

@Immutable
@Entity(tableName = "feed_items", indices = [Index(value = ["guid"], unique = true)])
data class FeedItemEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val feedId: Long,
  val guid: String,
  val title: String,
  val link: String,
  val publishedAt: Long = System.currentTimeMillis(),
  val downloaded: Boolean = false
)

@Immutable
@Entity(tableName = "watches")
data class WatchEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val title: String,
  val pageUrl: String,
  val selectorHint: String = "",
  val autoQueue: Boolean = false,
  val enabled: Boolean = true,
  val lastCheckedAt: Long = 0L,
  val lastStatus: String = "Idle"
)

@Immutable
@Entity(tableName = "saved_credentials", indices = [Index(value = ["host", "username"], unique = true)])
data class SavedCredentialEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val host: String,
  val username: String,
  val encryptedPassword: String,
  val updatedAt: Long = System.currentTimeMillis()
)

@Immutable
@Entity(tableName = "browser_tabs")
data class BrowserTabEntity(
  @PrimaryKey val id: String,
  val title: String,
  val url: String,
  val sortOrder: Int,
  val isIncognito: Boolean = false,
  val isActive: Boolean = false
)

@Immutable
@Entity(tableName = "stats_daily")
data class StatsDailyEntity(
  @PrimaryKey val dayKey: String, // yyyy-MM-dd
  val downloadedBytes: Long = 0L,
  val uploadedBytes: Long = 0L,
  val mobileBytes: Long = 0L,
  val activeSeconds: Long = 0L,
  val finishedCount: Int = 0,
  val failedCount: Int = 0
)

@Immutable
@Entity(tableName = "blocked_popups", indices = [Index(value = ["blockedAt"])])
data class BlockedPopupLogEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val sourceHost: String,
  val targetUrl: String,
  val reason: String,
  val blockedAt: Long = System.currentTimeMillis()
)

@Immutable
@Entity(tableName = "user_scripts")
data class UserScriptEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val name: String,
  val matchPattern: String,
  val scriptCode: String,
  val enabled: Boolean = true,
  val approvedByUser: Boolean = false,
  val updatedAt: Long = System.currentTimeMillis()
)
