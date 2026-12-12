package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {
  @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
  fun observeAll(): Flow<List<DownloadEntity>>

  @Query("SELECT * FROM downloads")
  suspend fun getAllOnce(): List<DownloadEntity>

  @Query("SELECT * FROM downloads WHERE id = :id LIMIT 1")
  suspend fun getById(id: String): DownloadEntity?

  @Query("SELECT * FROM downloads WHERE url = :url LIMIT 1")
  suspend fun getByUrl(url: String): DownloadEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(item: DownloadEntity)

  @Update
  suspend fun update(item: DownloadEntity)

  @Query("UPDATE downloads SET status = :status, speedBytesPerSec = 0, etaSeconds = -1, isPausedByRule = :byRule, pausedReason = :reason WHERE id = :id")
  suspend fun updateStatus(id: String, status: TransferStatus, byRule: Boolean = false, reason: String = "")

  @Query("UPDATE downloads SET downloadedBytes = :downloaded, totalBytes = :total, speedBytesPerSec = :speed, etaSeconds = :eta, status = :status WHERE id = :id")
  suspend fun updateProgress(id: String, downloaded: Long, total: Long, speed: Long, eta: Long, status: TransferStatus)

  @Query("UPDATE downloads SET status = :status, retryCount = :retryCount, errorMessage = :errorMessage, isPausedByRule = :byRule, pausedReason = :reason, speedBytesPerSec = 0, etaSeconds = -1 WHERE id = :id")
  suspend fun updateRetryState(
    id: String,
    status: TransferStatus,
    retryCount: Int,
    errorMessage: String,
    byRule: Boolean,
    reason: String
  )

  @Query("DELETE FROM downloads WHERE id = :id")
  suspend fun deleteById(id: String)

  @Query("DELETE FROM downloads WHERE status IN ('FINISHED', 'COMPLETED')")
  suspend fun deleteCompleted()
}

@Dao
interface BookmarkDao {
  @Query("SELECT * FROM bookmarks ORDER BY createdAt DESC")
  fun observeAll(): Flow<List<BookmarkEntity>>

  @Query("SELECT * FROM bookmarks WHERE title LIKE '%' || :q || '%' OR url LIKE '%' || :q || '%' LIMIT 10")
  suspend fun search(q: String): List<BookmarkEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(item: BookmarkEntity)

  @Query("DELETE FROM bookmarks WHERE id = :id")
  suspend fun deleteById(id: Long)

  @Query("DELETE FROM bookmarks WHERE url = :url")
  suspend fun deleteByUrl(url: String)

  @Query("SELECT EXISTS(SELECT 1 FROM bookmarks WHERE url = :url)")
  suspend fun isBookmarked(url: String): Boolean
}

@Dao
interface HistoryDao {
  @Query("SELECT * FROM history ORDER BY visitedAt DESC LIMIT 200")
  fun observeRecent(): Flow<List<HistoryEntity>>

  @Query("SELECT * FROM history WHERE title LIKE '%' || :q || '%' OR url LIKE '%' || :q || '%' ORDER BY visitedAt DESC LIMIT 10")
  suspend fun search(q: String): List<HistoryEntity>

  @Insert
  suspend fun insert(item: HistoryEntity)

  @Query("DELETE FROM history WHERE id = :id")
  suspend fun deleteById(id: Long)

  @Query("DELETE FROM history WHERE visitedAt >= :sinceMs")
  suspend fun clearSince(sinceMs: Long)

  @Query("DELETE FROM history")
  suspend fun clearAll()
}

@Dao
interface RecentSearchDao {
  @Query("SELECT * FROM recent_searches ORDER BY searchedAt DESC LIMIT 20")
  fun observeAll(): Flow<List<RecentSearchEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(item: RecentSearchEntity)

  @Query("DELETE FROM recent_searches")
  suspend fun clearAll()
}

@Dao
interface SearchSourceDao {
  @Query("SELECT * FROM search_sources ORDER BY sortOrder ASC, isBuiltIn DESC, name ASC")
  fun observeAll(): Flow<List<SearchSourceEntity>>

  @Query("SELECT * FROM search_sources WHERE enabled = 1 ORDER BY sortOrder ASC, name ASC")
  suspend fun getEnabled(): List<SearchSourceEntity>

  @Query("SELECT * FROM search_sources ORDER BY sortOrder ASC, name ASC")
  suspend fun getAllOnce(): List<SearchSourceEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(items: List<SearchSourceEntity>)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(item: SearchSourceEntity)

  @Query("DELETE FROM search_sources WHERE id = :id AND isBuiltIn = 0")
  suspend fun deleteCustom(id: String)
}

@Dao
interface FilterListDao {
  @Query("SELECT * FROM filter_lists ORDER BY sortOrder ASC, isBuiltIn DESC, name ASC")
  fun observeAll(): Flow<List<FilterListEntity>>

  @Query("SELECT * FROM filter_lists ORDER BY sortOrder ASC, isBuiltIn DESC, name ASC")
  suspend fun getAllOnce(): List<FilterListEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(items: List<FilterListEntity>)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(item: FilterListEntity)

  @Query("DELETE FROM filter_lists WHERE id = :id AND isBuiltIn = 0")
  suspend fun deleteCustom(id: String)
}

@Dao
interface SiteRuleDao {
  @Query("SELECT * FROM site_rules ORDER BY updatedAt DESC")
  fun observeAll(): Flow<List<SiteRuleEntity>>

  @Query("SELECT * FROM site_rules")
  suspend fun getAllOnce(): List<SiteRuleEntity>

  @Query("SELECT * FROM site_rules WHERE host = :host LIMIT 1")
  suspend fun getForHost(host: String): SiteRuleEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(rule: SiteRuleEntity)

  @Query("DELETE FROM site_rules WHERE host = :host")
  suspend fun deleteByHost(host: String)
}

@Dao
interface FeedDao {
  @Query("SELECT * FROM feeds ORDER BY id DESC")
  fun observeAll(): Flow<List<FeedEntity>>

  @Query("SELECT * FROM feeds WHERE enabled = 1")
  suspend fun getEnabled(): List<FeedEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(feed: FeedEntity): Long

  @Query("DELETE FROM feeds WHERE id = :id")
  suspend fun deleteById(id: Long)
}

@Dao
interface FeedItemDao {
  @Query("SELECT * FROM feed_items ORDER BY publishedAt DESC LIMIT 100")
  fun observeRecent(): Flow<List<FeedItemEntity>>

  @Query("SELECT EXISTS(SELECT 1 FROM feed_items WHERE guid = :guid)")
  suspend fun exists(guid: String): Boolean

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insert(item: FeedItemEntity)

  @Query("UPDATE feed_items SET downloaded = 1 WHERE guid = :guid")
  suspend fun markDownloaded(guid: String)
}

@Dao
interface WatchDao {
  @Query("SELECT * FROM watches ORDER BY id DESC")
  fun observeAll(): Flow<List<WatchEntity>>

  @Query("SELECT * FROM watches WHERE enabled = 1")
  suspend fun getEnabled(): List<WatchEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(watch: WatchEntity): Long

  @Query("DELETE FROM watches WHERE id = :id")
  suspend fun deleteById(id: Long)
}

@Dao
interface SavedCredentialDao {
  @Query("SELECT * FROM saved_credentials ORDER BY updatedAt DESC")
  fun observeAll(): Flow<List<SavedCredentialEntity>>

  @Query("SELECT * FROM saved_credentials WHERE host = :host")
  suspend fun getForHost(host: String): List<SavedCredentialEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(item: SavedCredentialEntity)

  @Query("DELETE FROM saved_credentials WHERE id = :id")
  suspend fun deleteById(id: Long)
}

@Dao
interface BrowserTabDao {
  @Query("SELECT * FROM browser_tabs WHERE isIncognito = 0 ORDER BY sortOrder ASC")
  suspend fun getSavedNormalTabs(): List<BrowserTabEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun saveTabs(tabs: List<BrowserTabEntity>)

  @Query("DELETE FROM browser_tabs")
  suspend fun clearAll()
}

@Dao
interface StatsDao {
  @Query("SELECT * FROM stats_daily ORDER BY dayKey ASC")
  fun observeAll(): Flow<List<StatsDailyEntity>>

  @Query("SELECT * FROM stats_daily WHERE dayKey = :dayKey LIMIT 1")
  suspend fun getDay(dayKey: String): StatsDailyEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(item: StatsDailyEntity)

  @Query("DELETE FROM stats_daily")
  suspend fun clearAll()
}

@Dao
interface BlockedPopupDao {
  @Query("SELECT * FROM blocked_popups ORDER BY blockedAt DESC LIMIT 100")
  fun observeRecent(): Flow<List<BlockedPopupLogEntity>>

  @Insert
  suspend fun insert(item: BlockedPopupLogEntity)

  @Query("DELETE FROM blocked_popups")
  suspend fun clearAll()
}

@Dao
interface UserScriptDao {
  @Query("SELECT * FROM user_scripts ORDER BY updatedAt DESC")
  fun observeAll(): Flow<List<UserScriptEntity>>

  @Query("SELECT * FROM user_scripts WHERE enabled = 1 AND approvedByUser = 1 ORDER BY id ASC")
  suspend fun getEnabledApproved(): List<UserScriptEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(script: UserScriptEntity): Long

  @Query("UPDATE user_scripts SET enabled = :enabled, updatedAt = :updatedAt WHERE id = :id")
  suspend fun setEnabled(id: Long, enabled: Boolean, updatedAt: Long = System.currentTimeMillis())

  @Query("UPDATE user_scripts SET approvedByUser = :approved, updatedAt = :updatedAt WHERE id = :id")
  suspend fun setApproved(id: Long, approved: Boolean, updatedAt: Long = System.currentTimeMillis())

  @Query("DELETE FROM user_scripts WHERE id = :id")
  suspend fun deleteById(id: Long)
}
