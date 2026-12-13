package com.example.data

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.example.ui.theme.AccentPreset
import com.example.ui.theme.DensityPreset
import com.example.ui.theme.FontStylePreset
import com.example.ui.theme.ThemeMode
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private object SettingsDataStoreRegistry {
  private val stores = ConcurrentHashMap<String, DataStore<Preferences>>()

  fun get(context: Context): DataStore<Preferences> {
    val appCtx = context.applicationContext ?: context
    val file = appCtx.preferencesDataStoreFile("udm_settings")
    val key = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
    return stores.computeIfAbsent(key) {
      PreferenceDataStoreFactory.create(
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
        produceFile = { file }
      )
    }
  }
}

enum class TransferLayoutStyle(val label: String, val description: String) {
  COMPACT("Compact", "Compact: speed and time left"),
  DETAILED("Detailed", "Detailed: source, parts and ETA"),
  MINIMAL("Minimal", "Minimal: name and progress bar")
}

@Immutable
data class UdmSettings(
  // Appearance
  val themeMode: ThemeMode = ThemeMode.OLED,
  val accentPreset: AccentPreset = AccentPreset.LIME,
  val fontStylePreset: FontStylePreset = FontStylePreset.DEFAULT,
  val densityPreset: DensityPreset = DensityPreset.COMFORTABLE,
  val transferLayoutStyle: TransferLayoutStyle = TransferLayoutStyle.COMPACT,
  val transferNameLines: Int = 2,
  val showSpeedTotals: Boolean = false,
  val swipeActionsEnabled: Boolean = true,
  val showFileTypeIcons: Boolean = true,
  val enabledBottomTabsOrder: String = "TRANSFERS,SEARCH,BROWSER,SETTINGS",
  val appIconPreset: String = "Teal",
  val rememberTabsOnExit: Boolean = true,
  // Browser
  val adBlockEnabled: Boolean = true,
  val cosmeticFilteringEnabled: Boolean = true,
  val blockPopupAds: Boolean = true,
  val httpsFirst: Boolean = true,
  val popupPolicy: String = "ASK", // ASK, BLOCK, ALLOW
  val redirectProtection: Boolean = true,
  val searchEngine: String = "Google",
  val customSearchTemplate: String = "",
  val textSizePercent: Int = 100,
  val darkPagesEnabled: Boolean = true,
  val desktopModeDefault: Boolean = false,
  val pullToRefreshEnabled: Boolean = true,
  val startPageShowFrequent: Boolean = true,
  val startPageShowBookmarks: Boolean = true,
  val saveBrowserHistory: Boolean = true,
  val hideSmallDetectedFiles: Boolean = true,
  val minDetectedMediaSizeKb: Int = 1024, // 1 MB default
  val defaultFilesFilter: String = "Video", // Video, All, Image, Audio
  val cloudflareDnsEnabled: Boolean = false,
  val stripTrackingParams: Boolean = true,
  val sendGpcSignal: Boolean = true,
  val filterListsLastCheckedAt: Long = 0L,
  val fullscreenAutoRotate: Boolean = true,
  val smartFullscreenVideoOrientation: Boolean = false,
  // Adding and finishing & Transfers
  val addWithoutAsking: Boolean = false,
  val offerCopiedLinks: Boolean = true,
  val partsCount: Int = 8,
  val videoStreamChunks: Int = 6,
  val retryDelayMinutes: Int = 5,
  val keepTrying: Boolean = false,
  val closeWhenDone: Boolean = false,
  val resumeAfterRestart: Boolean = true,
  val maxConcurrentDownloads: Int = 3,
  val speedLimitKbps: Int = 0, // 0 = Unlimited
  // Video sites
  val videoSaveAs: String = "Video", // Video, Audio
  val videoDefaultQuality: String = "1080p",
  val soundLanguage: String = "Original", // Original, Phone's language
  val audioQualityKbps: String = "Best",
  val audioDefaultFormat: String = "Best quality",
  val keepVideoSitesWorking: Boolean = true,
  val updateVideoHelperOnMobile: Boolean = false,
  val ytDlpVersion: String = "2025.03.31",
  val ytDlpLastCheckedAt: Long = 0L,
  // Storage & Torrents
  val storageTreeUri: String = "",
  val storageDisplayPath: String = "Download/UDM",
  val sortByTypeSubfolders: Boolean = true,
  val seedRatioLimit: String = "1.5",
  val seedTimeMinutes: Int = 60,
  // Search sources
  val showAdultSources: Boolean = false,
  val warnRiskySources: Boolean = true,
  val searchTimeoutSec: Int = 8,
  val resultsPerSource: Int = 50,
  val hideDeadTorrents: Boolean = true,
  val trustedUploadersOnly: Boolean = true,
  val searchResultNameLines: Int = 2,
  // Scheduling
  val schedulingEnabled: Boolean = false,
  val scheduleStartHour: Int = 1,
  val scheduleEndHour: Int = 6,
  // Network & Power
  val wifiOnly: Boolean = false,
  val requireVpn: Boolean = false,
  val pauseBelowBatteryPercent: Int = 20,
  val chargingOnly: Boolean = false,
  // Notifications & Updates
  val notificationsEnabled: Boolean = true,
  val completionNotifications: Boolean = true,
  val autoCheckUpdates: Boolean = true,
  // Subtitles
  val subtitleLanguage: String = "en",
  // Debrid (encrypted tokens)
  val torBoxTokenEnc: String = "",
  val realDebridTokenEnc: String = "",
  val allDebridTokenEnc: String = "",
  // Assistant (experimental)
  val assistantEnabled: Boolean = false,
  val assistantEndpoint: String = "",
  val assistantApiKeyEnc: String = "",
  // Global Pause state
  val globalPausedAll: Boolean = false
)

class SettingsDataStore(private val context: Context) {

  private object Keys {
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val ACCENT_PRESET = stringPreferencesKey("accent_preset")
    val FONT_STYLE = stringPreferencesKey("font_style")
    val DENSITY = stringPreferencesKey("density")
    val TRANSFER_LAYOUT_STYLE = stringPreferencesKey("transfer_layout_style")
    val NAME_LINES = intPreferencesKey("name_lines")
    val SHOW_SPEED_TOTALS = booleanPreferencesKey("show_speed_totals")
    val SWIPE_ACTIONS = booleanPreferencesKey("swipe_actions")
    val SHOW_FILE_ICONS = booleanPreferencesKey("show_file_icons")
    val TABS_ORDER = stringPreferencesKey("tabs_order")
    val APP_ICON_PRESET = stringPreferencesKey("app_icon_preset")
    val REMEMBER_TABS = booleanPreferencesKey("remember_tabs")
    val ADBLOCK_ENABLED = booleanPreferencesKey("adblock_enabled")
    val COSMETIC_ENABLED = booleanPreferencesKey("cosmetic_enabled")
    val BLOCK_POPUP_ADS = booleanPreferencesKey("block_popup_ads")
    val HTTPS_FIRST = booleanPreferencesKey("https_first")
    val POPUP_POLICY = stringPreferencesKey("popup_policy")
    val REDIRECT_PROTECTION = booleanPreferencesKey("redirect_protection")
    val SEARCH_ENGINE = stringPreferencesKey("search_engine")
    val CUSTOM_SEARCH_TEMPLATE = stringPreferencesKey("custom_search_template")
    val TEXT_SIZE_PERCENT = intPreferencesKey("text_size_percent")
    val DARK_PAGES = booleanPreferencesKey("dark_pages")
    val DESKTOP_MODE = booleanPreferencesKey("desktop_mode")
    val PULL_TO_REFRESH = booleanPreferencesKey("pull_to_refresh")
    val START_FREQUENT = booleanPreferencesKey("start_frequent")
    val START_BOOKMARKS = booleanPreferencesKey("start_bookmarks")
    val SAVE_HISTORY = booleanPreferencesKey("save_history")
    val HIDE_SMALL_FILES = booleanPreferencesKey("hide_small_files")
    val MIN_DETECTED_MEDIA_SIZE_KB = intPreferencesKey("min_detected_media_size_kb")
    val DEFAULT_FILES_FILTER = stringPreferencesKey("default_files_filter")
    val CLOUDFLARE_DNS_ENABLED = booleanPreferencesKey("cloudflare_dns_enabled")
    val STRIP_TRACKING_PARAMS = booleanPreferencesKey("strip_tracking_params")
    val SEND_GPC_SIGNAL = booleanPreferencesKey("send_gpc_signal")
    val FILTER_CHECKED_AT = longPreferencesKey("filter_checked_at")
    val FULLSCREEN_AUTO_ROTATE = booleanPreferencesKey("fullscreen_auto_rotate")
    val SMART_FULLSCREEN_VIDEO_ORIENTATION = booleanPreferencesKey("smart_fullscreen_video_orientation")
    val ADD_WITHOUT_ASKING = booleanPreferencesKey("add_without_asking")
    val OFFER_COPIED_LINKS = booleanPreferencesKey("offer_copied_links")
    val PARTS_COUNT = intPreferencesKey("parts_count")
    val VIDEO_STREAM_CHUNKS = intPreferencesKey("video_stream_chunks")
    val RETRY_DELAY_MIN = intPreferencesKey("retry_delay_min")
    val KEEP_TRYING = booleanPreferencesKey("keep_trying")
    val CLOSE_WHEN_DONE = booleanPreferencesKey("close_when_done")
    val RESUME_AFTER_RESTART = booleanPreferencesKey("resume_after_restart")
    val MAX_CONCURRENT = intPreferencesKey("max_concurrent")
    val SPEED_LIMIT_KBPS = intPreferencesKey("speed_limit_kbps")
    val VIDEO_SAVE_AS = stringPreferencesKey("video_save_as")
    val VIDEO_QUALITY = stringPreferencesKey("video_quality")
    val SOUND_LANGUAGE = stringPreferencesKey("sound_language")
    val AUDIO_QUALITY_KBPS = stringPreferencesKey("audio_quality_kbps")
    val AUDIO_FORMAT = stringPreferencesKey("audio_format")
    val KEEP_VIDEO_SITES = booleanPreferencesKey("keep_video_sites")
    val UPDATE_HELPER_MOBILE = booleanPreferencesKey("update_helper_mobile")
    val YTDLP_VERSION = stringPreferencesKey("ytdlp_version")
    val YTDLP_CHECKED_AT = longPreferencesKey("ytdlp_checked_at")
    val STORAGE_URI = stringPreferencesKey("storage_uri")
    val STORAGE_DISPLAY = stringPreferencesKey("storage_display")
    val SORT_BY_TYPE = booleanPreferencesKey("sort_by_type")
    val SEED_RATIO = stringPreferencesKey("seed_ratio")
    val SEED_TIME = intPreferencesKey("seed_time")
    val SHOW_ADULT_SOURCES = booleanPreferencesKey("show_adult_sources")
    val WARN_RISKY_SOURCES = booleanPreferencesKey("warn_risky_sources")
    val SEARCH_TIMEOUT_SEC = intPreferencesKey("search_timeout_sec")
    val RESULTS_PER_SOURCE = intPreferencesKey("results_per_source")
    val HIDE_DEAD_TORRENTS = booleanPreferencesKey("hide_dead_torrents")
    val TRUSTED_UPLOADERS_ONLY = booleanPreferencesKey("trusted_uploaders_only")
    val SEARCH_NAME_LINES = intPreferencesKey("search_name_lines")
    val SCHEDULING_ENABLED = booleanPreferencesKey("scheduling_enabled")
    val SCHEDULE_START = intPreferencesKey("schedule_start")
    val SCHEDULE_END = intPreferencesKey("schedule_end")
    val WIFI_ONLY = booleanPreferencesKey("wifi_only")
    val REQUIRE_VPN = booleanPreferencesKey("require_vpn")
    val BATTERY_THRESHOLD = intPreferencesKey("battery_threshold")
    val CHARGING_ONLY = booleanPreferencesKey("charging_only")
    val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
    val COMPLETION_NOTIFS = booleanPreferencesKey("completion_notifs")
    val AUTO_UPDATES = booleanPreferencesKey("auto_updates")
    val SUBTITLE_LANG = stringPreferencesKey("subtitle_lang")
    val TORBOX_TOKEN = stringPreferencesKey("torbox_token")
    val REALDEBRID_TOKEN = stringPreferencesKey("realdebrid_token")
    val ALLDEBRID_TOKEN = stringPreferencesKey("alldebrid_token")
    val ASSISTANT_ENABLED = booleanPreferencesKey("assistant_enabled")
    val ASSISTANT_ENDPOINT = stringPreferencesKey("assistant_endpoint")
    val ASSISTANT_KEY = stringPreferencesKey("assistant_key")
    val GLOBAL_PAUSED = booleanPreferencesKey("global_paused")
  }

  private fun readFromPreferences(p: Preferences): UdmSettings =
    UdmSettings(
      themeMode = runCatching { ThemeMode.valueOf(p[Keys.THEME_MODE] ?: "OLED") }.getOrDefault(ThemeMode.OLED),
      accentPreset = AccentPreset.fromPersisted(p[Keys.ACCENT_PRESET]),
      fontStylePreset =
        runCatching { FontStylePreset.valueOf(p[Keys.FONT_STYLE] ?: "DEFAULT") }
          .getOrDefault(FontStylePreset.DEFAULT),
      densityPreset =
        runCatching { DensityPreset.valueOf(p[Keys.DENSITY] ?: "COMFORTABLE") }
          .getOrDefault(DensityPreset.COMFORTABLE),
      transferLayoutStyle =
        runCatching { TransferLayoutStyle.valueOf(p[Keys.TRANSFER_LAYOUT_STYLE] ?: "COMPACT") }
          .getOrDefault(TransferLayoutStyle.COMPACT),
      transferNameLines = p[Keys.NAME_LINES] ?: 2,
      showSpeedTotals = p[Keys.SHOW_SPEED_TOTALS] ?: false,
      swipeActionsEnabled = p[Keys.SWIPE_ACTIONS] ?: true,
      showFileTypeIcons = p[Keys.SHOW_FILE_ICONS] ?: true,
      enabledBottomTabsOrder = p[Keys.TABS_ORDER] ?: "TRANSFERS,SEARCH,BROWSER,SETTINGS",
      appIconPreset = p[Keys.APP_ICON_PRESET] ?: "Teal",
      rememberTabsOnExit = p[Keys.REMEMBER_TABS] ?: true,
      adBlockEnabled = p[Keys.ADBLOCK_ENABLED] ?: true,
      cosmeticFilteringEnabled = p[Keys.COSMETIC_ENABLED] ?: true,
      blockPopupAds = p[Keys.BLOCK_POPUP_ADS] ?: true,
      httpsFirst = p[Keys.HTTPS_FIRST] ?: true,
      popupPolicy = p[Keys.POPUP_POLICY] ?: "ASK",
      redirectProtection = p[Keys.REDIRECT_PROTECTION] ?: true,
      searchEngine = p[Keys.SEARCH_ENGINE] ?: "Google",
      customSearchTemplate = p[Keys.CUSTOM_SEARCH_TEMPLATE] ?: "",
      textSizePercent = p[Keys.TEXT_SIZE_PERCENT] ?: 100,
      darkPagesEnabled = p[Keys.DARK_PAGES] ?: true,
      desktopModeDefault = p[Keys.DESKTOP_MODE] ?: false,
      pullToRefreshEnabled = p[Keys.PULL_TO_REFRESH] ?: true,
      startPageShowFrequent = p[Keys.START_FREQUENT] ?: true,
      startPageShowBookmarks = p[Keys.START_BOOKMARKS] ?: true,
      saveBrowserHistory = p[Keys.SAVE_HISTORY] ?: true,
      hideSmallDetectedFiles = p[Keys.HIDE_SMALL_FILES] ?: true,
      minDetectedMediaSizeKb = (p[Keys.MIN_DETECTED_MEDIA_SIZE_KB] ?: 1024).coerceIn(0, 524_288),
      defaultFilesFilter = p[Keys.DEFAULT_FILES_FILTER] ?: "Video",
      cloudflareDnsEnabled = p[Keys.CLOUDFLARE_DNS_ENABLED] ?: false,
      stripTrackingParams = p[Keys.STRIP_TRACKING_PARAMS] ?: true,
      sendGpcSignal = p[Keys.SEND_GPC_SIGNAL] ?: true,
      filterListsLastCheckedAt = p[Keys.FILTER_CHECKED_AT] ?: 0L,
      fullscreenAutoRotate = p[Keys.FULLSCREEN_AUTO_ROTATE] ?: true,
      smartFullscreenVideoOrientation = p[Keys.SMART_FULLSCREEN_VIDEO_ORIENTATION] ?: false,
      addWithoutAsking = p[Keys.ADD_WITHOUT_ASKING] ?: false,
      offerCopiedLinks = p[Keys.OFFER_COPIED_LINKS] ?: true,
      partsCount = (p[Keys.PARTS_COUNT] ?: 8).coerceIn(1, 32),
      videoStreamChunks = (p[Keys.VIDEO_STREAM_CHUNKS] ?: 6).coerceIn(3, 12),
      retryDelayMinutes = p[Keys.RETRY_DELAY_MIN] ?: 5,
      keepTrying = p[Keys.KEEP_TRYING] ?: false,
      closeWhenDone = p[Keys.CLOSE_WHEN_DONE] ?: false,
      resumeAfterRestart = p[Keys.RESUME_AFTER_RESTART] ?: true,
      maxConcurrentDownloads = p[Keys.MAX_CONCURRENT] ?: 3,
      speedLimitKbps = p[Keys.SPEED_LIMIT_KBPS] ?: 0,
      videoSaveAs = p[Keys.VIDEO_SAVE_AS] ?: "Video",
      videoDefaultQuality = p[Keys.VIDEO_QUALITY] ?: "1080p",
      soundLanguage = p[Keys.SOUND_LANGUAGE] ?: "Original",
      audioQualityKbps = p[Keys.AUDIO_QUALITY_KBPS] ?: "Best",
      audioDefaultFormat = p[Keys.AUDIO_FORMAT] ?: "Best quality",
      keepVideoSitesWorking = p[Keys.KEEP_VIDEO_SITES] ?: true,
      updateVideoHelperOnMobile = p[Keys.UPDATE_HELPER_MOBILE] ?: false,
      ytDlpVersion = p[Keys.YTDLP_VERSION] ?: "2025.03.31",
      ytDlpLastCheckedAt = p[Keys.YTDLP_CHECKED_AT] ?: 0L,
      storageTreeUri = p[Keys.STORAGE_URI] ?: "",
      storageDisplayPath = p[Keys.STORAGE_DISPLAY] ?: "Download/UDM",
      sortByTypeSubfolders = p[Keys.SORT_BY_TYPE] ?: true,
      seedRatioLimit = p[Keys.SEED_RATIO] ?: "1.5",
      seedTimeMinutes = p[Keys.SEED_TIME] ?: 60,
      showAdultSources = p[Keys.SHOW_ADULT_SOURCES] ?: false,
      warnRiskySources = p[Keys.WARN_RISKY_SOURCES] ?: true,
      searchTimeoutSec = p[Keys.SEARCH_TIMEOUT_SEC] ?: 8,
      resultsPerSource = p[Keys.RESULTS_PER_SOURCE] ?: 50,
      hideDeadTorrents = p[Keys.HIDE_DEAD_TORRENTS] ?: true,
      trustedUploadersOnly = p[Keys.TRUSTED_UPLOADERS_ONLY] ?: true,
      searchResultNameLines = p[Keys.SEARCH_NAME_LINES] ?: 2,
      schedulingEnabled = p[Keys.SCHEDULING_ENABLED] ?: false,
      scheduleStartHour = p[Keys.SCHEDULE_START] ?: 1,
      scheduleEndHour = p[Keys.SCHEDULE_END] ?: 6,
      wifiOnly = p[Keys.WIFI_ONLY] ?: false,
      requireVpn = p[Keys.REQUIRE_VPN] ?: false,
      pauseBelowBatteryPercent = p[Keys.BATTERY_THRESHOLD] ?: 20,
      chargingOnly = p[Keys.CHARGING_ONLY] ?: false,
      notificationsEnabled = p[Keys.NOTIFICATIONS_ENABLED] ?: true,
      completionNotifications = p[Keys.COMPLETION_NOTIFS] ?: true,
      autoCheckUpdates = p[Keys.AUTO_UPDATES] ?: true,
      subtitleLanguage = p[Keys.SUBTITLE_LANG] ?: "en",
      torBoxTokenEnc = p[Keys.TORBOX_TOKEN] ?: "",
      realDebridTokenEnc = p[Keys.REALDEBRID_TOKEN] ?: "",
      allDebridTokenEnc = p[Keys.ALLDEBRID_TOKEN] ?: "",
      assistantEnabled = p[Keys.ASSISTANT_ENABLED] ?: false,
      assistantEndpoint = p[Keys.ASSISTANT_ENDPOINT] ?: "",
      assistantApiKeyEnc = p[Keys.ASSISTANT_KEY] ?: "",
      globalPausedAll = p[Keys.GLOBAL_PAUSED] ?: false
    )

  private val dataStore: DataStore<Preferences> by lazy {
    SettingsDataStoreRegistry.get(context)
  }

  val settingsFlow: Flow<UdmSettings> =
    dataStore.data.map(::readFromPreferences)

  suspend fun update(transform: (UdmSettings) -> UdmSettings): UdmSettings {
    var resultSettings = UdmSettings()
    dataStore.edit { p ->
      val current = readFromPreferences(p)
      val next = transform(current)
      resultSettings = next
      p[Keys.THEME_MODE] = next.themeMode.name
      p[Keys.ACCENT_PRESET] = next.accentPreset.name
      p[Keys.FONT_STYLE] = next.fontStylePreset.name
      p[Keys.DENSITY] = next.densityPreset.name
      p[Keys.TRANSFER_LAYOUT_STYLE] = next.transferLayoutStyle.name
      p[Keys.NAME_LINES] = next.transferNameLines
      p[Keys.SHOW_SPEED_TOTALS] = next.showSpeedTotals
      p[Keys.SWIPE_ACTIONS] = next.swipeActionsEnabled
      p[Keys.SHOW_FILE_ICONS] = next.showFileTypeIcons
      p[Keys.TABS_ORDER] = next.enabledBottomTabsOrder
      p[Keys.APP_ICON_PRESET] = next.appIconPreset
      p[Keys.REMEMBER_TABS] = next.rememberTabsOnExit
      p[Keys.ADBLOCK_ENABLED] = next.adBlockEnabled
      p[Keys.COSMETIC_ENABLED] = next.cosmeticFilteringEnabled
      p[Keys.BLOCK_POPUP_ADS] = next.blockPopupAds
      p[Keys.HTTPS_FIRST] = next.httpsFirst
      p[Keys.POPUP_POLICY] = next.popupPolicy
      p[Keys.REDIRECT_PROTECTION] = next.redirectProtection
      p[Keys.SEARCH_ENGINE] = next.searchEngine
      p[Keys.CUSTOM_SEARCH_TEMPLATE] = next.customSearchTemplate
      p[Keys.TEXT_SIZE_PERCENT] = next.textSizePercent
      p[Keys.DARK_PAGES] = next.darkPagesEnabled
      p[Keys.DESKTOP_MODE] = next.desktopModeDefault
      p[Keys.PULL_TO_REFRESH] = next.pullToRefreshEnabled
      p[Keys.START_FREQUENT] = next.startPageShowFrequent
      p[Keys.START_BOOKMARKS] = next.startPageShowBookmarks
      p[Keys.SAVE_HISTORY] = next.saveBrowserHistory
      p[Keys.HIDE_SMALL_FILES] = next.hideSmallDetectedFiles
      p[Keys.MIN_DETECTED_MEDIA_SIZE_KB] = next.minDetectedMediaSizeKb.coerceIn(0, 524_288)
      p[Keys.DEFAULT_FILES_FILTER] = next.defaultFilesFilter
      p[Keys.CLOUDFLARE_DNS_ENABLED] = next.cloudflareDnsEnabled
      p[Keys.STRIP_TRACKING_PARAMS] = next.stripTrackingParams
      p[Keys.SEND_GPC_SIGNAL] = next.sendGpcSignal
      p[Keys.FILTER_CHECKED_AT] = next.filterListsLastCheckedAt
      p[Keys.FULLSCREEN_AUTO_ROTATE] = next.fullscreenAutoRotate
      p[Keys.SMART_FULLSCREEN_VIDEO_ORIENTATION] = next.smartFullscreenVideoOrientation
      p[Keys.ADD_WITHOUT_ASKING] = next.addWithoutAsking
      p[Keys.OFFER_COPIED_LINKS] = next.offerCopiedLinks
      p[Keys.PARTS_COUNT] = next.partsCount.coerceIn(1, 32)
      p[Keys.VIDEO_STREAM_CHUNKS] = next.videoStreamChunks.coerceIn(3, 12)
      p[Keys.RETRY_DELAY_MIN] = next.retryDelayMinutes
      p[Keys.KEEP_TRYING] = next.keepTrying
      p[Keys.CLOSE_WHEN_DONE] = next.closeWhenDone
      p[Keys.RESUME_AFTER_RESTART] = next.resumeAfterRestart
      p[Keys.MAX_CONCURRENT] = next.maxConcurrentDownloads
      p[Keys.SPEED_LIMIT_KBPS] = next.speedLimitKbps
      p[Keys.VIDEO_SAVE_AS] = next.videoSaveAs
      p[Keys.VIDEO_QUALITY] = next.videoDefaultQuality
      p[Keys.SOUND_LANGUAGE] = next.soundLanguage
      p[Keys.AUDIO_QUALITY_KBPS] = next.audioQualityKbps
      p[Keys.AUDIO_FORMAT] = next.audioDefaultFormat
      p[Keys.KEEP_VIDEO_SITES] = next.keepVideoSitesWorking
      p[Keys.UPDATE_HELPER_MOBILE] = next.updateVideoHelperOnMobile
      p[Keys.YTDLP_VERSION] = next.ytDlpVersion
      p[Keys.YTDLP_CHECKED_AT] = next.ytDlpLastCheckedAt
      p[Keys.STORAGE_URI] = next.storageTreeUri
      p[Keys.STORAGE_DISPLAY] = next.storageDisplayPath
      p[Keys.SORT_BY_TYPE] = next.sortByTypeSubfolders
      p[Keys.SEED_RATIO] = next.seedRatioLimit
      p[Keys.SEED_TIME] = next.seedTimeMinutes
      p[Keys.SHOW_ADULT_SOURCES] = next.showAdultSources
      p[Keys.WARN_RISKY_SOURCES] = next.warnRiskySources
      p[Keys.SEARCH_TIMEOUT_SEC] = next.searchTimeoutSec
      p[Keys.RESULTS_PER_SOURCE] = next.resultsPerSource
      p[Keys.HIDE_DEAD_TORRENTS] = next.hideDeadTorrents
      p[Keys.TRUSTED_UPLOADERS_ONLY] = next.trustedUploadersOnly
      p[Keys.SEARCH_NAME_LINES] = next.searchResultNameLines
      p[Keys.SCHEDULING_ENABLED] = next.schedulingEnabled
      p[Keys.SCHEDULE_START] = next.scheduleStartHour
      p[Keys.SCHEDULE_END] = next.scheduleEndHour
      p[Keys.WIFI_ONLY] = next.wifiOnly
      p[Keys.REQUIRE_VPN] = next.requireVpn
      p[Keys.BATTERY_THRESHOLD] = next.pauseBelowBatteryPercent
      p[Keys.CHARGING_ONLY] = next.chargingOnly
      p[Keys.NOTIFICATIONS_ENABLED] = next.notificationsEnabled
      p[Keys.COMPLETION_NOTIFS] = next.completionNotifications
      p[Keys.AUTO_UPDATES] = next.autoCheckUpdates
      p[Keys.SUBTITLE_LANG] = next.subtitleLanguage
      p[Keys.TORBOX_TOKEN] = next.torBoxTokenEnc
      p[Keys.REALDEBRID_TOKEN] = next.realDebridTokenEnc
      p[Keys.ALLDEBRID_TOKEN] = next.allDebridTokenEnc
      p[Keys.ASSISTANT_ENABLED] = next.assistantEnabled
      p[Keys.ASSISTANT_ENDPOINT] = next.assistantEndpoint
      p[Keys.ASSISTANT_KEY] = next.assistantApiKeyEnc
      p[Keys.GLOBAL_PAUSED] = next.globalPausedAll
    }
    return resultSettings
  }
}
