package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.TransferKind
import com.example.data.TransferStatus
import com.example.data.UdmDatabase
import com.example.data.UserScriptEntity
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UdmMigrationTest {

  @Test
  fun migration2To3_preservesExistingDownloadsAndCreatesUserScriptsTable() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val dbFile = File(context.cacheDir, "migration_v2_to_v3_test.db").apply {
      if (exists()) delete()
    }

    // Create raw v2 schema database without downloads.originalUrl and without user_scripts
    val rawV2 = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
    try {
      rawV2.execSQL(
        """
        CREATE TABLE downloads (
          id TEXT NOT NULL PRIMARY KEY,
          title TEXT NOT NULL,
          url TEXT NOT NULL,
          sourcePageUrl TEXT NOT NULL,
          referer TEXT NOT NULL,
          userAgent TEXT NOT NULL,
          mimeType TEXT NOT NULL,
          kind TEXT NOT NULL,
          status TEXT NOT NULL,
          totalBytes INTEGER NOT NULL,
          downloadedBytes INTEGER NOT NULL,
          uploadedBytes INTEGER NOT NULL,
          speedBytesPerSec INTEGER NOT NULL,
          uploadSpeedBytesPerSec INTEGER NOT NULL,
          etaSeconds INTEGER NOT NULL,
          peersCount INTEGER NOT NULL,
          seedsCount INTEGER NOT NULL,
          partsCount INTEGER NOT NULL,
          supportsRange INTEGER NOT NULL,
          eTag TEXT NOT NULL,
          lastModified TEXT NOT NULL,
          filePath TEXT NOT NULL,
          safUri TEXT NOT NULL,
          errorMessage TEXT NOT NULL,
          metadataJson TEXT NOT NULL,
          isPausedByRule INTEGER NOT NULL,
          pausedReason TEXT NOT NULL,
          scheduledWindow TEXT NOT NULL,
          priority INTEGER NOT NULL,
          retryCount INTEGER NOT NULL,
          createdAt INTEGER NOT NULL,
          completedAt INTEGER NOT NULL
        )
        """.trimIndent()
      )
      rawV2.execSQL("CREATE INDEX index_downloads_status ON downloads (status)")
      rawV2.execSQL("CREATE INDEX index_downloads_createdAt ON downloads (createdAt)")
      rawV2.execSQL(
        "CREATE TABLE bookmarks (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, url TEXT NOT NULL, folder TEXT NOT NULL, createdAt INTEGER NOT NULL)"
      )
      rawV2.execSQL("CREATE UNIQUE INDEX index_bookmarks_url ON bookmarks (url)")
      rawV2.execSQL(
        "CREATE TABLE history (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, url TEXT NOT NULL, visitedAt INTEGER NOT NULL)"
      )
      rawV2.execSQL("CREATE INDEX index_history_visitedAt ON history (visitedAt)")
      rawV2.execSQL(
        "CREATE TABLE recent_searches (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, query TEXT NOT NULL, category TEXT NOT NULL, searchedAt INTEGER NOT NULL)"
      )
      rawV2.execSQL("CREATE UNIQUE INDEX index_recent_searches_query ON recent_searches (query)")
      rawV2.execSQL(
        "CREATE TABLE search_sources (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, categorySupport TEXT NOT NULL, endpointUrl TEXT NOT NULL, kind TEXT NOT NULL, enabled INTEGER NOT NULL, isBuiltIn INTEGER NOT NULL, lastStatus TEXT NOT NULL, lastLatencyMs INTEGER NOT NULL, subtitle TEXT NOT NULL, monogram TEXT NOT NULL, isUnsafe INTEGER NOT NULL, isAdult INTEGER NOT NULL, sortOrder INTEGER NOT NULL)"
      )
      rawV2.execSQL(
        "CREATE TABLE filter_lists (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, description TEXT NOT NULL, url TEXT NOT NULL, category TEXT NOT NULL, enabled INTEGER NOT NULL, isBuiltIn INTEGER NOT NULL, ruleCount INTEGER NOT NULL, lastUpdated INTEGER NOT NULL, status TEXT NOT NULL, eTag TEXT NOT NULL, lastModified TEXT NOT NULL, sortOrder INTEGER NOT NULL)"
      )
      rawV2.execSQL(
        "CREATE TABLE site_rules (host TEXT NOT NULL PRIMARY KEY, adBlockDisabled INTEGER NOT NULL, popupPolicy TEXT NOT NULL, customHideSelectors TEXT NOT NULL, updatedAt INTEGER NOT NULL)"
      )
      rawV2.execSQL(
        "CREATE TABLE feeds (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, url TEXT NOT NULL, matchRegex TEXT NOT NULL, categoryFilter TEXT NOT NULL, autoDownload INTEGER NOT NULL, enabled INTEGER NOT NULL, lastCheckedAt INTEGER NOT NULL, lastItemCount INTEGER NOT NULL)"
      )
      rawV2.execSQL(
        "CREATE TABLE feed_items (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, feedId INTEGER NOT NULL, guid TEXT NOT NULL, title TEXT NOT NULL, link TEXT NOT NULL, publishedAt INTEGER NOT NULL, downloaded INTEGER NOT NULL)"
      )
      rawV2.execSQL("CREATE UNIQUE INDEX index_feed_items_guid ON feed_items (guid)")
      rawV2.execSQL(
        "CREATE TABLE watches (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, pageUrl TEXT NOT NULL, selectorHint TEXT NOT NULL, autoQueue INTEGER NOT NULL, enabled INTEGER NOT NULL, lastCheckedAt INTEGER NOT NULL, lastStatus TEXT NOT NULL)"
      )
      rawV2.execSQL(
        "CREATE TABLE saved_credentials (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, host TEXT NOT NULL, username TEXT NOT NULL, encryptedPassword TEXT NOT NULL, updatedAt INTEGER NOT NULL)"
      )
      rawV2.execSQL(
        "CREATE UNIQUE INDEX index_saved_credentials_host_username ON saved_credentials (host, username)"
      )
      rawV2.execSQL(
        "CREATE TABLE browser_tabs (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, url TEXT NOT NULL, sortOrder INTEGER NOT NULL, isIncognito INTEGER NOT NULL, isActive INTEGER NOT NULL)"
      )
      rawV2.execSQL(
        "CREATE TABLE stats_daily (dayKey TEXT NOT NULL PRIMARY KEY, downloadedBytes INTEGER NOT NULL, uploadedBytes INTEGER NOT NULL, mobileBytes INTEGER NOT NULL, activeSeconds INTEGER NOT NULL, finishedCount INTEGER NOT NULL, failedCount INTEGER NOT NULL)"
      )
      rawV2.execSQL(
        "CREATE TABLE blocked_popups (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, sourceHost TEXT NOT NULL, targetUrl TEXT NOT NULL, reason TEXT NOT NULL, blockedAt INTEGER NOT NULL)"
      )
      rawV2.execSQL("CREATE INDEX index_blocked_popups_blockedAt ON blocked_popups (blockedAt)")

      rawV2.execSQL(
        """
        INSERT INTO downloads (
          id, title, url, sourcePageUrl, referer, userAgent, mimeType, kind, status,
          totalBytes, downloadedBytes, uploadedBytes, speedBytesPerSec, uploadSpeedBytesPerSec,
          etaSeconds, peersCount, seedsCount, partsCount, supportsRange, eTag, lastModified,
          filePath, safUri, errorMessage, metadataJson, isPausedByRule, pausedReason,
          scheduledWindow, priority, retryCount, createdAt, completedAt
        ) VALUES (
          'v2_dl_1', 'movie.mkv', 'https://cdn.example.com/movie.mkv', 'https://example.com', 'https://example.com',
          'UA', 'video/x-matroska', 'VIDEO', 'PAUSED',
          2048, 1024, 0, 0, 0,
          -1, 0, 0, 4, 1, '"e1"', '',
          '/tmp/movie.mkv', '', '', '', 0, '',
          '', 0, 0, 1000, 0
        )
        """.trimIndent()
      )
      rawV2.version = 2
    } finally {
      rawV2.close()
    }

    val migratedDb =
      Room.databaseBuilder(context, UdmDatabase::class.java, dbFile.absolutePath)
        .addMigrations(
          UdmDatabase.MIGRATION_1_2,
          UdmDatabase.MIGRATION_2_3,
          UdmDatabase.MIGRATION_3_4
        )
        .allowMainThreadQueries()
        .build()

    try {
      val preserved = migratedDb.downloadDao().getById("v2_dl_1")
      assertNotNull(preserved)
      assertEquals("movie.mkv", preserved!!.title)
      assertEquals(TransferKind.VIDEO, preserved.kind)
      assertEquals(TransferStatus.PAUSED, preserved.status)
      assertEquals(1024L, preserved.downloadedBytes)
      assertEquals("", preserved.originalUrl)

      // Verify newly created user_scripts table and approval gating
      val approvedId =
        migratedDb.userScriptDao().upsert(
          UserScriptEntity(
            name = "Dark helper",
            matchPattern = "https://example.com/*",
            scriptCode = "console.log('hi');",
            enabled = true,
            approvedByUser = true
          )
        )
      val unapprovedId =
        migratedDb.userScriptDao().upsert(
          UserScriptEntity(
            name = "Untrusted helper",
            matchPattern = "https://example.com/*",
            scriptCode = "console.log('no');",
            enabled = true,
            approvedByUser = false
          )
        )
      assertTrue(approvedId > 0L)
      assertTrue(unapprovedId > 0L)
      val runnable = migratedDb.userScriptDao().getEnabledApproved()
      assertEquals(listOf("Dark helper"), runnable.map { it.name })
      assertFalse(runnable.any { it.id == unapprovedId })
    } finally {
      migratedDb.close()
      dbFile.delete()
    }
  }

  @Test
  fun migration3To4_addsDesktopModeOverrideToSiteRules() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val dbFile = File(context.cacheDir, "migration_v3_to_v4_test.db").apply {
      if (exists()) delete()
    }

    val rawV3 = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
    try {
      rawV3.execSQL(
        "CREATE TABLE downloads (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, url TEXT NOT NULL, originalUrl TEXT NOT NULL DEFAULT '', sourcePageUrl TEXT NOT NULL, referer TEXT NOT NULL, userAgent TEXT NOT NULL, mimeType TEXT NOT NULL, kind TEXT NOT NULL, status TEXT NOT NULL, totalBytes INTEGER NOT NULL, downloadedBytes INTEGER NOT NULL, uploadedBytes INTEGER NOT NULL, speedBytesPerSec INTEGER NOT NULL, uploadSpeedBytesPerSec INTEGER NOT NULL, etaSeconds INTEGER NOT NULL, peersCount INTEGER NOT NULL, seedsCount INTEGER NOT NULL, partsCount INTEGER NOT NULL, supportsRange INTEGER NOT NULL, eTag TEXT NOT NULL, lastModified TEXT NOT NULL, filePath TEXT NOT NULL, safUri TEXT NOT NULL, errorMessage TEXT NOT NULL, metadataJson TEXT NOT NULL, isPausedByRule INTEGER NOT NULL, pausedReason TEXT NOT NULL, scheduledWindow TEXT NOT NULL, priority INTEGER NOT NULL, retryCount INTEGER NOT NULL, createdAt INTEGER NOT NULL, completedAt INTEGER NOT NULL)"
      )
      rawV3.execSQL("CREATE INDEX index_downloads_status ON downloads (status)")
      rawV3.execSQL("CREATE INDEX index_downloads_createdAt ON downloads (createdAt)")
      rawV3.execSQL("CREATE TABLE bookmarks (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, url TEXT NOT NULL, folder TEXT NOT NULL, createdAt INTEGER NOT NULL)")
      rawV3.execSQL("CREATE UNIQUE INDEX index_bookmarks_url ON bookmarks (url)")
      rawV3.execSQL("CREATE TABLE history (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, url TEXT NOT NULL, visitedAt INTEGER NOT NULL)")
      rawV3.execSQL("CREATE INDEX index_history_visitedAt ON history (visitedAt)")
      rawV3.execSQL("CREATE TABLE recent_searches (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, query TEXT NOT NULL, category TEXT NOT NULL, searchedAt INTEGER NOT NULL)")
      rawV3.execSQL("CREATE UNIQUE INDEX index_recent_searches_query ON recent_searches (query)")
      rawV3.execSQL("CREATE TABLE search_sources (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, categorySupport TEXT NOT NULL, endpointUrl TEXT NOT NULL, kind TEXT NOT NULL, enabled INTEGER NOT NULL, isBuiltIn INTEGER NOT NULL, lastStatus TEXT NOT NULL, lastLatencyMs INTEGER NOT NULL, subtitle TEXT NOT NULL, monogram TEXT NOT NULL, isUnsafe INTEGER NOT NULL, isAdult INTEGER NOT NULL, sortOrder INTEGER NOT NULL)")
      rawV3.execSQL("CREATE TABLE filter_lists (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, description TEXT NOT NULL, url TEXT NOT NULL, category TEXT NOT NULL, enabled INTEGER NOT NULL, isBuiltIn INTEGER NOT NULL, ruleCount INTEGER NOT NULL, lastUpdated INTEGER NOT NULL, status TEXT NOT NULL, eTag TEXT NOT NULL, lastModified TEXT NOT NULL, sortOrder INTEGER NOT NULL)")
      rawV3.execSQL("CREATE TABLE site_rules (host TEXT NOT NULL PRIMARY KEY, adBlockDisabled INTEGER NOT NULL, popupPolicy TEXT NOT NULL, customHideSelectors TEXT NOT NULL, updatedAt INTEGER NOT NULL)")
      rawV3.execSQL("INSERT INTO site_rules (host, adBlockDisabled, popupPolicy, customHideSelectors, updatedAt) VALUES ('video.example.com', 0, 'BLOCK', '', 12345)")
      rawV3.execSQL("CREATE TABLE feeds (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, url TEXT NOT NULL, matchRegex TEXT NOT NULL, categoryFilter TEXT NOT NULL, autoDownload INTEGER NOT NULL, enabled INTEGER NOT NULL, lastCheckedAt INTEGER NOT NULL, lastItemCount INTEGER NOT NULL)")
      rawV3.execSQL("CREATE TABLE feed_items (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, feedId INTEGER NOT NULL, guid TEXT NOT NULL, title TEXT NOT NULL, link TEXT NOT NULL, publishedAt INTEGER NOT NULL, downloaded INTEGER NOT NULL)")
      rawV3.execSQL("CREATE UNIQUE INDEX index_feed_items_guid ON feed_items (guid)")
      rawV3.execSQL("CREATE TABLE watches (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, pageUrl TEXT NOT NULL, selectorHint TEXT NOT NULL, autoQueue INTEGER NOT NULL, enabled INTEGER NOT NULL, lastCheckedAt INTEGER NOT NULL, lastStatus TEXT NOT NULL)")
      rawV3.execSQL("CREATE TABLE saved_credentials (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, host TEXT NOT NULL, username TEXT NOT NULL, encryptedPassword TEXT NOT NULL, updatedAt INTEGER NOT NULL)")
      rawV3.execSQL("CREATE UNIQUE INDEX index_saved_credentials_host_username ON saved_credentials (host, username)")
      rawV3.execSQL("CREATE TABLE browser_tabs (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, url TEXT NOT NULL, sortOrder INTEGER NOT NULL, isIncognito INTEGER NOT NULL, isActive INTEGER NOT NULL)")
      rawV3.execSQL("CREATE TABLE stats_daily (dayKey TEXT NOT NULL PRIMARY KEY, downloadedBytes INTEGER NOT NULL, uploadedBytes INTEGER NOT NULL, mobileBytes INTEGER NOT NULL, activeSeconds INTEGER NOT NULL, finishedCount INTEGER NOT NULL, failedCount INTEGER NOT NULL)")
      rawV3.execSQL("CREATE TABLE blocked_popups (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, sourceHost TEXT NOT NULL, targetUrl TEXT NOT NULL, reason TEXT NOT NULL, blockedAt INTEGER NOT NULL)")
      rawV3.execSQL("CREATE INDEX index_blocked_popups_blockedAt ON blocked_popups (blockedAt)")
      rawV3.execSQL("CREATE TABLE user_scripts (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, matchPattern TEXT NOT NULL, scriptCode TEXT NOT NULL, enabled INTEGER NOT NULL, approvedByUser INTEGER NOT NULL, updatedAt INTEGER NOT NULL)")
      rawV3.version = 3
    } finally {
      rawV3.close()
    }

    val migratedDb =
      Room.databaseBuilder(context, UdmDatabase::class.java, dbFile.absolutePath)
        .addMigrations(UdmDatabase.MIGRATION_3_4)
        .allowMainThreadQueries()
        .build()
    try {
      val rule = migratedDb.siteRuleDao().getForHost("video.example.com")
      assertNotNull(rule)
      assertEquals("DEFAULT", rule!!.desktopModeOverride)
      assertEquals("BLOCK", rule.popupPolicy)
      migratedDb.siteRuleDao().upsert(rule.copy(desktopModeOverride = "DESKTOP"))
      assertEquals("DESKTOP", migratedDb.siteRuleDao().getForHost("video.example.com")?.desktopModeOverride)
    } finally {
      migratedDb.close()
      dbFile.delete()
    }
  }
}
