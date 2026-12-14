package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

class UdmTypeConverters {
  @TypeConverter fun fromTransferKind(value: TransferKind): String = value.name

  @TypeConverter fun toTransferKind(value: String): TransferKind =
    runCatching { TransferKind.valueOf(value) }.getOrDefault(TransferKind.DIRECT)

  @TypeConverter fun fromTransferStatus(value: TransferStatus): String = value.name

  @TypeConverter fun toTransferStatus(value: String): TransferStatus =
    runCatching { TransferStatus.valueOf(value) }.getOrDefault(TransferStatus.QUEUED)
}

@Database(
  entities = [
    DownloadEntity::class,
    BookmarkEntity::class,
    HistoryEntity::class,
    RecentSearchEntity::class,
    SearchSourceEntity::class,
    FilterListEntity::class,
    SiteRuleEntity::class,
    FeedEntity::class,
    FeedItemEntity::class,
    WatchEntity::class,
    SavedCredentialEntity::class,
    BrowserTabEntity::class,
    StatsDailyEntity::class,
    BlockedPopupLogEntity::class,
    UserScriptEntity::class
  ],
  version = 4,
  exportSchema = false
)
@TypeConverters(UdmTypeConverters::class)
abstract class UdmDatabase : RoomDatabase() {
  abstract fun downloadDao(): DownloadDao
  abstract fun bookmarkDao(): BookmarkDao
  abstract fun historyDao(): HistoryDao
  abstract fun recentSearchDao(): RecentSearchDao
  abstract fun searchSourceDao(): SearchSourceDao
  abstract fun filterListDao(): FilterListDao
  abstract fun siteRuleDao(): SiteRuleDao
  abstract fun feedDao(): FeedDao
  abstract fun feedItemDao(): FeedItemDao
  abstract fun watchDao(): WatchDao
  abstract fun savedCredentialDao(): SavedCredentialDao
  abstract fun browserTabDao(): BrowserTabDao
  abstract fun statsDao(): StatsDao
  abstract fun blockedPopupDao(): BlockedPopupDao
  abstract fun userScriptDao(): UserScriptDao

  companion object {
    @Volatile private var INSTANCE: UdmDatabase? = null

    val MIGRATION_1_2: Migration =
      object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL("ALTER TABLE downloads ADD COLUMN retryCount INTEGER NOT NULL DEFAULT 0")
          db.execSQL("ALTER TABLE search_sources ADD COLUMN subtitle TEXT NOT NULL DEFAULT ''")
          db.execSQL("ALTER TABLE search_sources ADD COLUMN monogram TEXT NOT NULL DEFAULT ''")
          db.execSQL("ALTER TABLE search_sources ADD COLUMN isUnsafe INTEGER NOT NULL DEFAULT 0")
          db.execSQL("ALTER TABLE search_sources ADD COLUMN isAdult INTEGER NOT NULL DEFAULT 0")
          db.execSQL("ALTER TABLE search_sources ADD COLUMN sortOrder INTEGER NOT NULL DEFAULT 0")
          db.execSQL("ALTER TABLE filter_lists ADD COLUMN eTag TEXT NOT NULL DEFAULT ''")
          db.execSQL("ALTER TABLE filter_lists ADD COLUMN lastModified TEXT NOT NULL DEFAULT ''")
          db.execSQL("ALTER TABLE filter_lists ADD COLUMN sortOrder INTEGER NOT NULL DEFAULT 0")
          db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS stats_daily (
              dayKey TEXT NOT NULL PRIMARY KEY,
              downloadedBytes INTEGER NOT NULL,
              uploadedBytes INTEGER NOT NULL,
              mobileBytes INTEGER NOT NULL,
              activeSeconds INTEGER NOT NULL,
              finishedCount INTEGER NOT NULL,
              failedCount INTEGER NOT NULL
            )
            """.trimIndent()
          )
          db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS blocked_popups (
              id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
              sourceHost TEXT NOT NULL,
              targetUrl TEXT NOT NULL,
              reason TEXT NOT NULL,
              blockedAt INTEGER NOT NULL
            )
            """.trimIndent()
          )
          db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_blocked_popups_blockedAt ON blocked_popups (blockedAt)"
          )
        }
      }

    val MIGRATION_2_3: Migration =
      object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL("ALTER TABLE downloads ADD COLUMN originalUrl TEXT NOT NULL DEFAULT ''")
          db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS user_scripts (
              id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
              name TEXT NOT NULL,
              matchPattern TEXT NOT NULL,
              scriptCode TEXT NOT NULL,
              enabled INTEGER NOT NULL,
              approvedByUser INTEGER NOT NULL,
              updatedAt INTEGER NOT NULL
            )
            """.trimIndent()
          )
        }
      }

    val MIGRATION_3_4: Migration =
      object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL(
            "ALTER TABLE site_rules ADD COLUMN desktopModeOverride TEXT NOT NULL DEFAULT 'DEFAULT'"
          )
        }
      }

    fun getInstance(context: Context): UdmDatabase =
      INSTANCE ?: synchronized(this) {
        INSTANCE ?: Room.databaseBuilder(
            context.applicationContext,
            UdmDatabase::class.java,
            "udm_database.db"
          )
          .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
          .build()
          .also { INSTANCE = it }
      }
  }
}
