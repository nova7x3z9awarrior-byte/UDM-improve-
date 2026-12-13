package com.example.viewmodel

import android.app.ActivityManager
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.MediaStore
import android.webkit.WebView
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.UdmApplication
import com.example.data.BlockedPopupLogEntity
import com.example.data.BookmarkEntity
import com.example.data.BrowserTabEntity
import com.example.data.DownloadEntity
import com.example.data.FeedEntity
import com.example.data.FilterListEntity
import com.example.data.HistoryEntity
import com.example.data.RecentSearchEntity
import com.example.data.SavedCredentialEntity
import com.example.data.SearchSourceEntity
import com.example.data.SecureCrypto
import com.example.data.SiteRuleEntity
import com.example.data.StatsDailyEntity
import com.example.data.TransferKind
import com.example.data.TransferStatus
import com.example.data.UdmSettings
import com.example.data.UserScriptEntity
import com.example.data.WatchEntity
import com.example.engine.AdBlockEngine
import com.example.engine.AdBlockStats
import com.example.engine.DebridStatusResult
import com.example.engine.DetectedMediaItem
import com.example.engine.FileChecksums
import com.example.engine.FormatUtils
import com.example.engine.HttpDownloadEngine
import com.example.engine.ItemDownloadOptions
import com.example.engine.MediaSniffer
import com.example.engine.SearchResultItem
import com.example.engine.StorageStats
import com.example.engine.SubtitleSearchResult
import com.example.engine.TorrentFileEntry
import com.example.engine.TorrentParser
import com.example.engine.TransferLiveProgress
import com.example.engine.UrlProbeResult
import com.example.engine.UserScriptValidationResult
import com.example.engine.VideoExtractorEngine
import com.example.service.DownloadForegroundService
import com.example.service.DownloadNotificationHelper
import com.example.service.FeedSyncWorker
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class UdmViewModel(application: Application) : AndroidViewModel(application) {
  private val app = application as UdmApplication
  private val db = app.database

  private val _settings = MutableStateFlow(UdmSettings())
  val settings: StateFlow<UdmSettings> = _settings.asStateFlow()

  val downloads: StateFlow<List<DownloadEntity>> =
    db.downloadDao().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val liveProgress: StateFlow<Map<String, TransferLiveProgress>> = app.httpDownloadEngine.liveProgress

  fun progressFlowFor(id: String): Flow<TransferLiveProgress?> = app.httpDownloadEngine.progressFlowFor(id)

  val userScripts: StateFlow<List<UserScriptEntity>> =
    db.userScriptDao().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  @Volatile private var cachedApprovedUserScripts: List<UserScriptEntity> = emptyList()

  val statsDaily: StateFlow<List<StatsDailyEntity>> =
    db.statsDao().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val blockedPopups: StateFlow<List<BlockedPopupLogEntity>> =
    db.blockedPopupDao().observeRecent().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val bookmarks: StateFlow<List<BookmarkEntity>> =
    db.bookmarkDao().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val history: StateFlow<List<HistoryEntity>> =
    db.historyDao().observeRecent().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val recentSearches: StateFlow<List<RecentSearchEntity>> =
    db.recentSearchDao().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val searchSources: StateFlow<List<SearchSourceEntity>> =
    db.searchSourceDao().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val filterLists: StateFlow<List<FilterListEntity>> =
    db.filterListDao().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val siteRules: StateFlow<List<SiteRuleEntity>> =
    db.siteRuleDao().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val feeds: StateFlow<List<FeedEntity>> =
    db.feedDao().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val watches: StateFlow<List<WatchEntity>> =
    db.watchDao().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val savedCredentials: StateFlow<List<SavedCredentialEntity>> =
    db.savedCredentialDao().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val adBlockStats: StateFlow<AdBlockStats> = app.adBlockEngine.stats

  private val _currentTab = MutableStateFlow(MainTab.TRANSFERS)
  val currentTab: StateFlow<MainTab> = _currentTab.asStateFlow()

  private val _transferFilter = MutableStateFlow(TransferFilter.ALL)
  val transferFilter: StateFlow<TransferFilter> = _transferFilter.asStateFlow()

  private val _transferSort = MutableStateFlow(TransferSort.NEWEST)
  val transferSort: StateFlow<TransferSort> = _transferSort.asStateFlow()

  private val _clipboardLink = MutableStateFlow<String?>(null)
  val clipboardLink: StateFlow<String?> = _clipboardLink.asStateFlow()

  private val _dismissedClipboard = MutableStateFlow<String?>(null)

  private val _searchState = MutableStateFlow(SearchUiState())
  val searchState: StateFlow<SearchUiState> = _searchState.asStateFlow()

  private val _browserTabs = MutableStateFlow<List<BrowserTabState>>(listOf(BrowserTabState(id = UUID.randomUUID().toString())))
  val browserTabs: StateFlow<List<BrowserTabState>> = _browserTabs.asStateFlow()

  private val _activeBrowserTabId = MutableStateFlow(_browserTabs.value.first().id)
  val activeBrowserTabId: StateFlow<String> = _activeBrowserTabId.asStateFlow()

  val webViewPool = mutableMapOf<String, WebView>()

  private val _isScanningBrowserMedia = MutableStateFlow(false)
  val isScanningBrowserMedia: StateFlow<Boolean> = _isScanningBrowserMedia.asStateFlow()

  private val _isBrowserFullscreenVideo = MutableStateFlow(false)
  val isBrowserFullscreenVideo: StateFlow<Boolean> = _isBrowserFullscreenVideo.asStateFlow()

  private val _pendingPopupPrompt = MutableStateFlow<PendingPopupPrompt?>(null)
  val pendingPopupPrompt: StateFlow<PendingPopupPrompt?> = _pendingPopupPrompt.asStateFlow()

  private val _pendingDownloadConfirm = MutableStateFlow<PendingDownloadConfirm?>(null)
  val pendingDownloadConfirm: StateFlow<PendingDownloadConfirm?> = _pendingDownloadConfirm.asStateFlow()

  private val _pendingTorrent = MutableStateFlow<PendingTorrentDialog?>(null)
  val pendingTorrent: StateFlow<PendingTorrentDialog?> = _pendingTorrent.asStateFlow()

  private val _pendingExtraction = MutableStateFlow<PendingExtractionDialog?>(null)
  val pendingExtraction: StateFlow<PendingExtractionDialog?> = _pendingExtraction.asStateFlow()

  private val _pendingRelink = MutableStateFlow<PendingRelinkDialog?>(null)
  val pendingRelink: StateFlow<PendingRelinkDialog?> = _pendingRelink.asStateFlow()

  private val _pendingDuplicateDialog = MutableStateFlow<PendingDuplicateFileDialog?>(null)
  val pendingDuplicateDialog: StateFlow<PendingDuplicateFileDialog?> = _pendingDuplicateDialog.asStateFlow()

  private val _activeRelinkTarget = MutableStateFlow<DownloadEntity?>(null)
  val activeRelinkTarget: StateFlow<DownloadEntity?> = _activeRelinkTarget.asStateFlow()

  private val _subtitleDialog = MutableStateFlow(SubtitleDialogState())
  val subtitleDialog: StateFlow<SubtitleDialogState> = _subtitleDialog.asStateFlow()

  private val _debridStatuses = MutableStateFlow<List<DebridStatusResult>>(emptyList())
  val debridStatuses: StateFlow<List<DebridStatusResult>> = _debridStatuses.asStateFlow()

  private val _isBatteryOptimized = MutableStateFlow(false)
  val isBatteryOptimized: StateFlow<Boolean> = _isBatteryOptimized.asStateFlow()

  private val _filterUpdateInProgress = MutableStateFlow(false)
  val filterUpdateInProgress: StateFlow<Boolean> = _filterUpdateInProgress.asStateFlow()

  private val _ytDlpCheckInProgress = MutableStateFlow(false)
  val ytDlpCheckInProgress: StateFlow<Boolean> = _ytDlpCheckInProgress.asStateFlow()

  private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
  val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

  private val _undoEvents = MutableSharedFlow<UndoRemoveEvent>(extraBufferCapacity = 8)
  val undoEvents: SharedFlow<UndoRemoveEvent> = _undoEvents.asSharedFlow()

  private var searchJob: Job? = null
  private val tabInspectJobs = ConcurrentHashMap<String, Job>()
  private val tabPageResources = ConcurrentHashMap<String, MutableSet<String>>()
  private val tabVideoMetadata = ConcurrentHashMap<String, MutableList<MediaSniffer.VideoMetadataEntry>>()
  private val detectionSessionCounter = AtomicLong(1L)
  @Volatile private var tabsMutatedByUser = false
  private val backNavGuard = BackNavigationGuard()
  private val webViewLruManager = WebViewLruManager()

  init {
    restoreSavedTabs()
    refreshSystemWarnings()
    recoverInterruptedDownloads()
    FeedSyncWorker.schedulePeriodic(app)
    viewModelScope.launch(Dispatchers.IO) {
      app.httpDownloadEngine.ensurePublicCategorySubfolders()
    }
    viewModelScope.launch(Dispatchers.IO) {
      app.settingsStore.settingsFlow.collect { _settings.value = it }
    }
    viewModelScope.launch(Dispatchers.IO) {
      db.userScriptDao().observeAll().collect { list ->
        cachedApprovedUserScripts = list.filter { it.enabled && it.approvedByUser }
      }
    }
  }

  fun selectMainTab(tab: MainTab) {
    if (tab != MainTab.BROWSER) {
      _isBrowserFullscreenVideo.value = false
    }
    _currentTab.value = tab
  }

  fun setBrowserFullscreenVideo(fullscreen: Boolean) {
    _isBrowserFullscreenVideo.value = fullscreen
  }

  fun pauseAllWebViews() {
    webViewPool.values.forEach { wv ->
      runCatching { wv.onPause() }
    }
  }

  fun resumeActiveBrowserWebView() {
    if (_currentTab.value == MainTab.BROWSER) {
      webViewPool[_activeBrowserTabId.value]?.let { wv ->
        runCatching { wv.onResume() }
      }
    }
  }

  fun setTransferFilter(filter: TransferFilter) {
    _transferFilter.value = filter
  }

  fun setTransferSort(sort: TransferSort) {
    _transferSort.value = sort
  }

  fun refreshSystemWarnings() {
    val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val ignoring =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && pm != null) {
        pm.isIgnoringBatteryOptimizations(app.packageName)
      } else true
    val backgroundRestricted =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && am != null) {
        am.isBackgroundRestricted
      } else false
    _isBatteryOptimized.value = !ignoring || backgroundRestricted
  }

  fun checkClipboardForLink() {
    if (!settings.value.offerCopiedLinks) {
      _clipboardLink.value = null
      return
    }
    val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val text = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
    val looksLikeUrl =
      text.startsWith("http://", true) ||
        text.startsWith("https://", true) ||
        text.startsWith("magnet:?", true) ||
        Regex("^[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}(/.*)?$").matches(text)
    if (looksLikeUrl && text != _dismissedClipboard.value) {
      _clipboardLink.value = text
    }
  }

  fun dismissClipboardPrompt() {
    _dismissedClipboard.value = _clipboardLink.value
    _clipboardLink.value = null
  }

  private fun recoverInterruptedDownloads() {
    viewModelScope.launch(Dispatchers.IO) {
      val s = app.settingsStore.settingsFlow.first()
      if (!s.resumeAfterRestart || s.globalPausedAll) return@launch
      val list = db.downloadDao().getAllOnce()
      val active = list.filter { it.status == TransferStatus.DOWNLOADING || it.status == TransferStatus.QUEUED }
      if (active.isNotEmpty() && app.httpDownloadEngine.evaluateBlockingRule(s) == null) {
        withContext(Dispatchers.Main) { DownloadForegroundService.ensureStarted(app) }
        app.httpDownloadEngine.scheduleQueue(s)
      }
    }
  }

  fun addLinkFromInput(rawInput: String, referer: String = "", userAgent: String = "") {
    val trimmed = rawInput.trim()
    if (trimmed.isBlank()) return
    val normalized =
      if (!trimmed.contains("://") && !TorrentParser.isMagnetUri(trimmed)) "https://$trimmed" else trimmed

    _clipboardLink.value = null
    val curSettings = settings.value

    if (TorrentParser.isMagnetUri(normalized)) {
      val parsed = TorrentParser.parseMagnet(normalized)
      if (parsed != null) {
        if (curSettings.addWithoutAsking) {
          confirmTorrentDownload(parsed, parsed.files)
        } else {
          viewModelScope.launch(Dispatchers.IO) {
            val dup = db.downloadDao().getByUrl(normalized) != null
            _pendingTorrent.value = PendingTorrentDialog(parsed, dup)
          }
        }
      } else {
        _snackbarMessages.tryEmit("Invalid magnet URI")
      }
      return
    }

    if (TorrentParser.isTorrentUrl(normalized)) {
      viewModelScope.launch(Dispatchers.IO) {
        val bytes =
          runCatching {
              app.okHttpClient
                .newCall(okhttp3.Request.Builder().url(normalized).build())
                .execute()
                .use { it.body?.bytes() }
            }
            .getOrNull()
        val parsed = bytes?.let { TorrentParser.parseTorrentBytes(it, normalized) }
        if (parsed != null) {
          if (curSettings.addWithoutAsking) {
            confirmTorrentDownload(parsed, parsed.files)
          } else {
            val dup = db.downloadDao().getByUrl(normalized) != null
            _pendingTorrent.value = PendingTorrentDialog(parsed, dup)
          }
        } else {
          _snackbarMessages.tryEmit("Could not parse .torrent metadata")
        }
      }
      return
    }

    viewModelScope.launch(Dispatchers.IO) {
      if (app.hlsDashEngine.isHls(normalized) ||
        app.hlsDashEngine.isDash(normalized) ||
        app.videoExtractorEngine.isLikelyMediaPage(normalized)) {
        _snackbarMessages.tryEmit("Inspecting media formats...")
        val extraction = app.videoExtractorEngine.extract(normalized)
        if (extraction.formats.isNotEmpty() || app.videoExtractorEngine.isLikelyMediaPage(normalized)) {
          val askEachTime = curSettings.videoDefaultQuality.equals("Ask each time", true)
          if (!askEachTime && curSettings.addWithoutAsking && extraction.formats.isNotEmpty()) {
            val preferred = pickPreferredExtractedFormat(extraction.formats, curSettings)
            startExtractedFormat(extraction.title, normalized, preferred)
          } else {
            _pendingExtraction.value = PendingExtractionDialog(extraction)
          }
          return@launch
        }
      }

      val kind =
        when {
          app.hlsDashEngine.isHls(normalized) -> TransferKind.HLS
          app.hlsDashEngine.isDash(normalized) -> TransferKind.DASH
          else -> TransferKind.DIRECT
        }
      enqueueDirectDownload(
        title = FormatUtils.guessFileName(normalized),
        url = normalized,
        kind = kind,
        referer = referer,
        userAgent = userAgent
      )
    }
  }

  private fun pickPreferredExtractedFormat(
    formats: List<com.example.engine.ExtractedMediaFormat>,
    s: UdmSettings
  ): com.example.engine.ExtractedMediaFormat {
    if (s.videoSaveAs.equals("Audio", true)) {
      return formats.firstOrNull { it.isAudioOnly } ?: formats.first()
    }
    val targetH = s.videoDefaultQuality.removeSuffix("p").toIntOrNull()
    val videos = formats.filter { !it.isAudioOnly }
    if (targetH != null && videos.isNotEmpty()) {
      return videos.firstOrNull {
        val h = it.quality.removeSuffix("p").toIntOrNull()
        h != null && h <= targetH
      } ?: videos.first()
    }
    return formats.first()
  }

  fun openTorrentDocument(uri: Uri) {
    viewModelScope.launch(Dispatchers.IO) {
      val bytes =
        runCatching { app.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
      if (bytes == null) {
        _snackbarMessages.tryEmit("Unable to read .torrent file")
        return@launch
      }
      val parsed = TorrentParser.parseTorrentBytes(bytes, uri.toString())
      if (parsed == null) {
        _snackbarMessages.tryEmit("Invalid .torrent file")
        return@launch
      }
      if (settings.value.addWithoutAsking) {
        confirmTorrentDownload(parsed, parsed.files)
      } else {
        val dup = db.downloadDao().getAllOnce().any { it.metadataJson.contains(parsed.infoHash) }
        _pendingTorrent.value = PendingTorrentDialog(parsed, dup)
      }
    }
  }

  fun dismissTorrentDialog() {
    _pendingTorrent.value = null
  }

  fun confirmTorrentDownload(
    torrent: com.example.engine.ParsedTorrent,
    selectedFiles: List<TorrentFileEntry>
  ) {
    _pendingTorrent.value = null
    viewModelScope.launch(Dispatchers.IO) {
      val chosenIndices = JSONArray()
      val chosen = mutableListOf<TorrentFileEntry>()
      selectedFiles.forEachIndexed { idx, entry ->
        if (entry.selected) {
          chosen.add(entry)
          chosenIndices.put(idx)
        }
      }
      val totalSelected = chosen.sumOf { it.sizeBytes.coerceAtLeast(0L) }
      val filesArr = JSONArray()
      chosen.forEach { f ->
        filesArr.put(JSONObject().apply { put("path", f.path); put("size", f.sizeBytes); put("priority", f.priority) })
      }
      val meta =
        JSONObject()
          .apply {
            put("infoHash", torrent.infoHash)
            put("trackers", JSONArray(torrent.trackers))
            put("files", filesArr)
            put("torrentRef", torrent.rawUriOrPath)
            put("torrentSelectedIndices", chosenIndices)
          }
          .toString()

      val s = settings.value
      val hasDebrid = app.torrentDebridResolver.hasConfiguredProvider(s)
      val entity =
        DownloadEntity(
          id = UUID.randomUUID().toString(),
          title = FormatUtils.sanitizeFileName(torrent.name),
          url = torrent.rawUriOrPath,
          originalUrl = torrent.rawUriOrPath,
          mimeType = "application/x-bittorrent",
          kind = TransferKind.TORRENT,
          status = TransferStatus.QUEUED,
          totalBytes = if (totalSelected > 0) totalSelected else torrent.totalBytes,
          partsCount = s.partsCount,
          metadataJson = meta,
          errorMessage =
            if (hasDebrid) ""
            else "Metadata parsed (${chosen.size} files). Connect Real-Debrid, TorBox, or AllDebrid in Settings → Debrid."
        )

      val ruleReason = app.httpDownloadEngine.evaluateBlockingRuleForItem(entity, s)
      if (ruleReason != null) {
        db.downloadDao().upsert(entity.copy(status = TransferStatus.PAUSED, isPausedByRule = true, pausedReason = ruleReason))
        _snackbarMessages.tryEmit("Queued ($ruleReason)")
        return@launch
      }

      if (hasDebrid) {
        withContext(Dispatchers.Main) { DownloadForegroundService.ensureStarted(app) }
        app.httpDownloadEngine.enqueueAndStart(entity, s)
        _snackbarMessages.tryEmit("Resolving torrent via Debrid: ${entity.title}")
      } else {
        db.downloadDao().upsert(
          entity.copy(
            status = TransferStatus.PAUSED,
            isPausedByRule = false,
            pausedReason = "Configure Real-Debrid, TorBox, or AllDebrid in Settings → Debrid"
          )
        )
        _snackbarMessages.tryEmit("Connect Debrid in Settings to download torrents")
      }
    }
  }

  fun dismissExtractionDialog() {
    _pendingExtraction.value = null
  }

  fun startExtractedFormat(
    title: String,
    pageUrl: String,
    format: com.example.engine.ExtractedMediaFormat
  ) {
    _pendingExtraction.value = null
    val ext =
      when {
        format.isStream -> ".ts"
        format.isAudioOnly ->
          when (settings.value.audioDefaultFormat) {
            "Opus" -> ".opus"
            "M4A" -> ".m4a"
            else -> ".mp3"
          }
        else -> ".mp4"
      }
    val safeTitle = FormatUtils.sanitizeFileName(title).let { if (it.contains('.')) it else "$it$ext" }
    val kind =
      when {
        format.url.contains(".m3u8", true) -> TransferKind.HLS
        format.url.contains(".mpd", true) -> TransferKind.DASH
        format.isAudioOnly -> TransferKind.AUDIO
        else -> TransferKind.VIDEO
      }
    enqueueDirectDownload(
      title = safeTitle,
      url = format.url,
      kind = kind,
      sourcePageUrl = pageUrl,
      referer = pageUrl
    )
  }

  fun openDownloadConfirm(confirm: PendingDownloadConfirm) {
    _pendingDownloadConfirm.value = confirm
  }

  fun dismissDownloadConfirm() {
    _pendingDownloadConfirm.value = null
  }

  suspend fun probeDownloadConfirmUrl(
    url: String,
    referer: String,
    userAgent: String,
    proxyAddress: String = ""
  ): UrlProbeResult =
    withContext(Dispatchers.IO) {
      app.httpDownloadEngine.probeUrl(
        url = url,
        referer = referer,
        userAgent = userAgent.ifBlank { VideoExtractorEngine.DEFAULT_UA },
        proxyAddress = proxyAddress
      )
    }

  fun getStorageStats(): StorageStats = app.httpDownloadEngine.storageStats()

  fun getDefaultDownloadFolderPath(fileName: String, mimeType: String): String {
    val s = settings.value
    if (s.storageTreeUri.isNotBlank()) return s.storageTreeUri
    val category = if (s.sortByTypeSubfolders) FormatUtils.categorySubfolder(fileName, mimeType) else ""
    return app.httpDownloadEngine.publicDownloadDir(category).absolutePath
  }

  fun getSaveFolderPresets(): List<String> {
    app.httpDownloadEngine.ensurePublicCategorySubfolders()
    val dirs =
      FormatUtils.DEFAULT_TYPE_SUBFOLDERS.map { cat ->
        app.httpDownloadEngine.publicDownloadDir(cat)
      } + app.httpDownloadEngine.publicDownloadDir("")
    return dirs.map { it.absolutePath }.distinct()
  }

  private fun resolveCategoryFromSavePath(
    savePathOrTreeUri: String,
    finalTitle: String,
    mimeType: String,
    sortByTypeSubfolders: Boolean
  ): String {
    val cleanPath = savePathOrTreeUri.trimEnd('/', '\\')
    val publicRootPath = app.httpDownloadEngine.publicUdmRootDir().absolutePath.trimEnd('/', '\\')
    return when {
      cleanPath.startsWith("content://", ignoreCase = true) -> {
        if (sortByTypeSubfolders) FormatUtils.categorySubfolder(finalTitle, mimeType) else "__ROOT__"
      }
      cleanPath.isBlank() -> {
        if (sortByTypeSubfolders) FormatUtils.categorySubfolder(finalTitle, mimeType) else "__ROOT__"
      }
      cleanPath.equals(publicRootPath, ignoreCase = true) -> "__ROOT__"
      else -> {
        val matched =
          FormatUtils.DEFAULT_TYPE_SUBFOLDERS.firstOrNull { cat ->
            cleanPath.endsWith("/$cat", ignoreCase = true) || cleanPath.equals(cat, ignoreCase = true)
          }
        matched ?: if (sortByTypeSubfolders) FormatUtils.categorySubfolder(finalTitle, mimeType) else "__ROOT__"
      }
    }
  }

  fun submitConfirmedDownload(
    url: String,
    fileNameStem: String,
    fileExtension: String,
    savePathOrTreeUri: String,
    wifiOnly: Boolean,
    retryEnabled: Boolean,
    useProxy: Boolean,
    proxyAddress: String,
    hiddenFile: Boolean,
    useAdvancedMethod: Boolean,
    partsCount: Int,
    useSystemDownloadManager: Boolean,
    sourcePageUrl: String,
    referer: String,
    userAgent: String,
    mimeType: String,
    kind: TransferKind,
    totalBytes: Long,
    startImmediately: Boolean
  ) {
    _pendingDownloadConfirm.value = null
    val cleanUrl = url.trim()
    if (cleanUrl.isBlank()) return

    val cleanStem = fileNameStem.trim().removePrefix(".")
    val cleanExt = fileExtension.trim().removePrefix(".")
    val rawName =
      when {
        cleanStem.isBlank() && cleanExt.isBlank() -> FormatUtils.guessFileName(cleanUrl, mimeType = mimeType)
        cleanExt.isBlank() -> cleanStem
        else -> "$cleanStem.$cleanExt"
      }
    val prefixedName = if (hiddenFile && !rawName.startsWith(".")) ".$rawName" else rawName
    val finalTitle = FormatUtils.sanitizeFileName(prefixedName)

    if (useSystemDownloadManager) {
      val s = settings.value
      val sub = resolveCategoryFromSavePath(savePathOrTreeUri, finalTitle, mimeType, s.sortByTypeSubfolders)
      val dmSub = if (sub == "__ROOT__") "" else sub
      val result =
        app.httpDownloadEngine.enqueueViaSystemDownloadManager(
          title = finalTitle,
          url = cleanUrl,
          referer = referer,
          userAgent = userAgent,
          mimeType = mimeType,
          wifiOnly = wifiOnly,
          categorySubfolder = dmSub
        )
      result
        .onSuccess { dmId ->
          _snackbarMessages.tryEmit("System DownloadManager #$dmId started: $finalTitle")
        }
        .onFailure { err ->
          _snackbarMessages.tryEmit("System DownloadManager error: ${err.message ?: "Unavailable"}")
        }
      return
    }

    viewModelScope.launch(Dispatchers.IO) {
      val s = settings.value
      val isSafTree = savePathOrTreeUri.startsWith("content://", ignoreCase = true)
      val selectedSubfolder =
        resolveCategoryFromSavePath(savePathOrTreeUri, finalTitle, mimeType, s.sortByTypeSubfolders)
      val stagingCat = if (selectedSubfolder == "__ROOT__") "" else selectedSubfolder
      val stagingDir =
        if (stagingCat.isNotBlank()) File(app.httpDownloadEngine.baseDownloadDir(), stagingCat)
        else app.httpDownloadEngine.baseDownloadDir()
      if (!stagingDir.exists()) stagingDir.mkdirs()

      val resolvedKind =
        when {
          kind == TransferKind.HLS || app.hlsDashEngine.isHls(cleanUrl, mimeType) -> TransferKind.HLS
          kind == TransferKind.DASH || app.hlsDashEngine.isDash(cleanUrl, mimeType) -> TransferKind.DASH
          TorrentParser.isMagnetUri(cleanUrl) || TorrentParser.isTorrentUrl(cleanUrl) -> TransferKind.TORRENT
          else -> kind
        }

      val itemOpts =
        ItemDownloadOptions(
          wifiOnly = wifiOnly,
          retryEnabled = retryEnabled,
          proxyAddress = if (useProxy) proxyAddress.trim() else "",
          customTreeUri = if (isSafTree) savePathOrTreeUri else "",
          targetSubfolder = selectedSubfolder
        )
      val encodedMeta = HttpDownloadEngine.encodeItemOptions(itemOpts)
      val effectiveParts = if (useAdvancedMethod) partsCount.coerceIn(1, 32) else 1
      val activeClaimedPaths =
        db.downloadDao().getAllOnce()
          .asSequence()
          .filter { !it.status.isCompleted && it.filePath.isNotBlank() }
          .map { it.filePath }
          .toSet()
      val existingDest = app.httpDownloadEngine.findExistingDestinationFile(stagingCat, finalTitle)
      val pubCheckDir = app.httpDownloadEngine.publicDownloadDir(stagingCat)

      fun pickUniqueAvailableName(baseTitle: String): String {
        var candidateFile = File(stagingDir, baseTitle)
        val stem = baseTitle.substringBeforeLast('.', baseTitle)
        val ext = if (baseTitle.contains('.')) ".${baseTitle.substringAfterLast('.')}" else ""
        var idx = 1
        while (
          (candidateFile.exists() ||
            File(stagingDir, "${candidateFile.name}.udmpart").exists() ||
            File(pubCheckDir, candidateFile.name).exists() ||
            candidateFile.absolutePath in activeClaimedPaths) &&
          idx < 500
        ) {
          candidateFile = File(stagingDir, "$stem ($idx)$ext")
          idx++
        }
        return candidateFile.name
      }

      var finalName = finalTitle
      if (existingDest != null) {
        if (!s.addWithoutAsking) {
          val draftEntity =
            DownloadEntity(
              id = UUID.randomUUID().toString(),
              title = finalTitle,
              url = cleanUrl,
              originalUrl = cleanUrl,
              sourcePageUrl = sourcePageUrl,
              referer = referer,
              userAgent = userAgent,
              mimeType = mimeType,
              kind = resolvedKind,
              status = if (startImmediately) TransferStatus.QUEUED else TransferStatus.PAUSED,
              totalBytes = totalBytes.coerceAtLeast(-1L),
              partsCount = effectiveParts,
              filePath = if (isSafTree) "" else File(stagingDir, finalTitle).absolutePath,
              safUri = "",
              metadataJson = encodedMeta,
              isPausedByRule = false,
              pausedReason = if (!startImmediately) "Added paused by user" else ""
            )
          _pendingDuplicateDialog.value =
            PendingDuplicateFileDialog(
              draftEntity = draftEntity,
              existingFilePath = existingDest.absolutePath,
              startImmediately = startImmediately
            )
          return@launch
        } else {
          finalName = pickUniqueAvailableName(finalTitle)
        }
      } else {
        // Also avoid sharing a .udmpart or staging file with an in-flight / queued transfer
        val initialCandidate = File(stagingDir, finalTitle)
        if (File(stagingDir, "${finalTitle}.udmpart").exists() ||
          initialCandidate.absolutePath in activeClaimedPaths
        ) {
          finalName = pickUniqueAvailableName(finalTitle)
        }
      }

      val stagingFile = File(stagingDir, finalName)
      val entity =
        DownloadEntity(
          id = UUID.randomUUID().toString(),
          title = finalName,
          url = cleanUrl,
          originalUrl = cleanUrl,
          sourcePageUrl = sourcePageUrl,
          referer = referer,
          userAgent = userAgent,
          mimeType = mimeType,
          kind = resolvedKind,
          status = if (startImmediately) TransferStatus.QUEUED else TransferStatus.PAUSED,
          totalBytes = totalBytes.coerceAtLeast(-1L),
          partsCount = effectiveParts,
          filePath = if (isSafTree) "" else stagingFile.absolutePath,
          safUri = "",
          metadataJson = encodedMeta,
          isPausedByRule = false,
          pausedReason = if (!startImmediately) "Added paused by user" else ""
        )
      dispatchPreparedDownload(entity, s, startImmediately)
    }
  }

  private suspend fun dispatchPreparedDownload(
    entity: DownloadEntity,
    s: UdmSettings,
    startImmediately: Boolean
  ) {
    if (!startImmediately) {
      db.downloadDao().upsert(entity)
      _snackbarMessages.tryEmit("Added to queue (paused): ${entity.title}")
      return
    }
    val ruleReason = app.httpDownloadEngine.evaluateBlockingRuleForItem(entity, s)
    if (ruleReason != null) {
      db.downloadDao().upsert(entity.copy(status = TransferStatus.PAUSED, isPausedByRule = true, pausedReason = ruleReason))
      _snackbarMessages.tryEmit("Queued ($ruleReason)")
      return
    }
    withContext(Dispatchers.Main) { DownloadForegroundService.ensureStarted(app) }
    app.httpDownloadEngine.enqueueAndStart(entity, s)
    _snackbarMessages.tryEmit("Started: ${entity.title}")
  }

  fun dismissDuplicateDialog() {
    _pendingDuplicateDialog.value = null
  }

  fun resolveDuplicateDownload(choice: DuplicateResolution) {
    val pending = _pendingDuplicateDialog.value ?: return
    _pendingDuplicateDialog.value = null
    if (choice == DuplicateResolution.OPEN_EXISTING) return

    viewModelScope.launch(Dispatchers.IO) {
      val s = settings.value
      val draft = pending.draftEntity
      val opts = HttpDownloadEngine.parseItemOptions(draft.metadataJson)
      val isSafTree = opts.customTreeUri.isNotBlank()
      val stagingCat = if (opts.targetSubfolder == "__ROOT__") "" else opts.targetSubfolder
      val stagingDir =
        if (stagingCat.isNotBlank()) File(app.httpDownloadEngine.baseDownloadDir(), stagingCat)
        else app.httpDownloadEngine.baseDownloadDir()
      if (!stagingDir.exists()) stagingDir.mkdirs()

      val resolvedEntity =
        when (choice) {
          DuplicateResolution.OVERWRITE -> {
            runCatching { File(pending.existingFilePath).delete() }
            if (draft.filePath.isNotBlank()) {
              runCatching { File(draft.filePath).delete() }
              runCatching { File("${draft.filePath}.udmpart").delete() }
            }
            val overwriteMeta = HttpDownloadEngine.encodeItemOptions(opts.copy(overwriteExisting = true))
            draft.copy(metadataJson = overwriteMeta)
          }
          DuplicateResolution.KEEP_BOTH -> {
            val pubCheckDir = app.httpDownloadEngine.publicDownloadDir(stagingCat)
            val activeClaimed =
              db.downloadDao().getAllOnce()
                .asSequence()
                .filter { !it.status.isCompleted && it.filePath.isNotBlank() }
                .map { it.filePath }
                .toSet()
            val stem = draft.title.substringBeforeLast('.', draft.title)
            val ext = if (draft.title.contains('.')) ".${draft.title.substringAfterLast('.')}" else ""
            var idx = 1
            var uniqueFile = File(stagingDir, "$stem ($idx)$ext")
            while (
              (uniqueFile.exists() ||
                File(stagingDir, "${uniqueFile.name}.udmpart").exists() ||
                File(pubCheckDir, uniqueFile.name).exists() ||
                uniqueFile.absolutePath in activeClaimed) &&
              idx < 500
            ) {
              idx++
              uniqueFile = File(stagingDir, "$stem ($idx)$ext")
            }
            draft.copy(
              title = uniqueFile.name,
              filePath = if (isSafTree) "" else uniqueFile.absolutePath
            )
          }
          DuplicateResolution.OPEN_EXISTING -> return@launch
        }
      dispatchPreparedDownload(resolvedEntity, s, pending.startImmediately)
    }
  }

  fun openExistingFileByPath(filePath: String, mimeType: String): Intent? {
    val file = File(filePath)
    if (!file.exists()) {
      _snackbarMessages.tryEmit("File not found on storage")
      return null
    }
    val uri =
      runCatching {
        FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
      }.getOrNull() ?: return null
    return Intent(Intent.ACTION_VIEW).apply {
      setDataAndType(uri, mimeType.ifBlank { "*/*" })
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
  }

  fun enqueueDirectDownload(
    title: String,
    url: String,
    kind: TransferKind = TransferKind.DIRECT,
    sourcePageUrl: String = "",
    referer: String = "",
    userAgent: String = "",
    mimeType: String = "application/octet-stream"
  ) {
    viewModelScope.launch(Dispatchers.IO) {
      val s = settings.value
      val id = UUID.randomUUID().toString()
      val entity =
        DownloadEntity(
          id = id,
          title = FormatUtils.sanitizeFileName(title),
          url = url,
          originalUrl = url,
          sourcePageUrl = sourcePageUrl,
          referer = referer,
          userAgent = userAgent,
          mimeType = mimeType,
          kind = kind,
          status = TransferStatus.QUEUED,
          partsCount = s.partsCount
        )
      val ruleReason = app.httpDownloadEngine.evaluateBlockingRule(s)
      if (ruleReason != null) {
        db.downloadDao().upsert(entity.copy(status = TransferStatus.PAUSED, isPausedByRule = true, pausedReason = ruleReason))
        _snackbarMessages.tryEmit("Queued ($ruleReason)")
        return@launch
      }
      withContext(Dispatchers.Main) { DownloadForegroundService.ensureStarted(app) }
      app.httpDownloadEngine.enqueueAndStart(entity, s)
      _snackbarMessages.tryEmit("Added: ${entity.title}")
    }
  }

  fun togglePauseResume(item: DownloadEntity) {
    if (item.status == TransferStatus.PAUSING) return
    val s = settings.value
    if (item.status.isActive) {
      app.httpDownloadEngine.pause(item.id)
    } else {
      viewModelScope.launch(Dispatchers.IO) {
        val ruleReason = app.httpDownloadEngine.evaluateBlockingRule(s)
        if (ruleReason != null) {
          _snackbarMessages.tryEmit(ruleReason)
        } else {
          db.downloadDao().updateStatus(item.id, TransferStatus.QUEUED)
          withContext(Dispatchers.Main) { DownloadForegroundService.ensureStarted(app) }
          app.httpDownloadEngine.startOrResume(item, s)
        }
      }
    }
  }

  fun pauseAll() {
    viewModelScope.launch(Dispatchers.IO) {
      app.settingsStore.update { it.copy(globalPausedAll = true) }
      app.httpDownloadEngine.pauseAll()
    }
  }

  fun resumeAll() {
    viewModelScope.launch(Dispatchers.IO) {
      app.settingsStore.update { it.copy(globalPausedAll = false) }
      val s = settings.value.copy(globalPausedAll = false)
      withContext(Dispatchers.Main) { DownloadForegroundService.ensureStarted(app) }
      app.httpDownloadEngine.resumeAll(s)
    }
  }

  fun restartTransfer(item: DownloadEntity) {
    DownloadForegroundService.ensureStarted(app)
    app.httpDownloadEngine.restart(item, settings.value)
  }

  fun removeTransfer(item: DownloadEntity, deleteFile: Boolean) {
    DownloadNotificationHelper.markCancelledOrCompleted(app, item.id)
    app.httpDownloadEngine.cancelAndRemove(item, deleteFile)
    if (_activeRelinkTarget.value?.id == item.id) {
      _activeRelinkTarget.value = null
    }
    if (!deleteFile) {
      _undoEvents.tryEmit(UndoRemoveEvent(listOf(item), "Removed \"${item.title}\""))
    }
  }

  fun removeTransfersBatch(items: List<DownloadEntity>, deleteFile: Boolean) {
    if (items.isEmpty()) return
    items.forEach { item ->
      DownloadNotificationHelper.markCancelledOrCompleted(app, item.id)
      app.httpDownloadEngine.cancelAndRemove(item, deleteFile)
      if (_activeRelinkTarget.value?.id == item.id) {
        _activeRelinkTarget.value = null
      }
    }
    if (!deleteFile) {
      _undoEvents.tryEmit(UndoRemoveEvent(items, "Removed ${items.size} transfer(s)"))
    }
  }

  fun restoreRemovedTransfers(items: List<DownloadEntity>) {
    if (items.isEmpty()) return
    viewModelScope.launch(Dispatchers.IO) {
      items.forEach { item ->
        val restored =
          if (item.status.isActive) {
            item.copy(status = TransferStatus.PAUSED, pausedReason = "Restored")
          } else {
            item
          }
        db.downloadDao().upsert(restored)
      }
      _snackbarMessages.tryEmit("Restored ${items.size} transfer(s)")
    }
  }

  fun pauseTransfersBatch(items: List<DownloadEntity>) {
    items.filter { it.status.isActive }.forEach { app.httpDownloadEngine.pause(it.id) }
  }

  fun resumeTransfersBatch(items: List<DownloadEntity>) {
    val resumable = items.filter { !it.status.isCompleted && !it.status.isActive && it.status != TransferStatus.PAUSING }
    if (resumable.isEmpty()) return
    val s = settings.value
    viewModelScope.launch(Dispatchers.IO) {
      val ruleReason = app.httpDownloadEngine.evaluateBlockingRule(s)
      if (ruleReason != null) {
        _snackbarMessages.tryEmit(ruleReason)
        return@launch
      }
      withContext(Dispatchers.Main) { DownloadForegroundService.ensureStarted(app) }
      resumable.forEach { app.httpDownloadEngine.startOrResume(it, s) }
    }
  }

  suspend fun computeTransferChecksums(item: DownloadEntity): FileChecksums? =
    app.httpDownloadEngine.computeTransferChecksums(item)

  fun renameTransferFile(item: DownloadEntity, newName: String) {
    val sanitized = FormatUtils.sanitizeFileName(newName)
    viewModelScope.launch(Dispatchers.IO) {
      var updatedPath = item.filePath
      if (item.safUri.isNotBlank()) {
        runCatching {
          val uri = Uri.parse(item.safUri)
          val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, sanitized) }
          app.contentResolver.update(uri, values, null, null)
        }
      }
      if (item.filePath.isNotBlank()) {
        val oldFile = File(item.filePath)
        if (oldFile.exists()) {
          val dest = File(oldFile.parentFile, sanitized)
          if (oldFile.renameTo(dest)) updatedPath = dest.absolutePath
        } else if (oldFile.parentFile != null) {
          updatedPath = File(oldFile.parentFile, sanitized).absolutePath
        }
      }
      db.downloadDao().upsert(item.copy(title = sanitized, filePath = updatedPath))
    }
  }

  fun startBrowserRefreshLink(item: DownloadEntity): Boolean {
    val originUrl = item.sourcePageUrl.ifBlank { item.referer }.trim()
    if (!originUrl.startsWith("http://", true) && !originUrl.startsWith("https://", true)) {
      return false
    }
    _activeRelinkTarget.value = item
    val normalizedOrigin = originUrl.substringBefore('#').trimEnd('/')
    val existingTab =
      _browserTabs.value.firstOrNull {
        !it.isIncognito && it.url.substringBefore('#').trimEnd('/').equals(normalizedOrigin, ignoreCase = true)
      }
    if (existingTab != null) {
      switchBrowserTab(existingTab.id)
      webViewPool[existingTab.id]?.let { wv ->
        val headers = app.adBlockEngine.gpcRequestHeaders(settings.value.sendGpcSignal)
        if (headers.isNotEmpty()) wv.loadUrl(originUrl, headers) else wv.loadUrl(originUrl)
      }
    } else {
      newBrowserTab(url = originUrl, incognito = false, switchToTab = true)
    }
    _currentTab.value = MainTab.BROWSER
    _snackbarMessages.tryEmit("Reloaded source page — capture or start media to relink \"${item.title}\"")
    return true
  }

  fun cancelBrowserRefreshLink() {
    _activeRelinkTarget.value = null
  }

  fun applyBrowserRelinkUrl(
    newUrl: String,
    referer: String = "",
    userAgent: String = "",
    sourcePageUrl: String = ""
  ) {
    val target = _activeRelinkTarget.value ?: return
    _activeRelinkTarget.value = null
    viewModelScope.launch(Dispatchers.IO) {
      val fresh = db.downloadDao().getById(target.id) ?: target
      val updatedTarget =
        fresh.copy(
          referer = referer.ifBlank { fresh.referer },
          userAgent = userAgent.ifBlank { fresh.userAgent },
          sourcePageUrl = sourcePageUrl.ifBlank { fresh.sourcePageUrl }
        )
      refreshDownloadLink(updatedTarget, newUrl)
      _currentTab.value = MainTab.TRANSFERS
    }
  }

  fun refreshDownloadLink(item: DownloadEntity, newUrl: String) {
    val trimmed = newUrl.trim()
    if (trimmed.isBlank()) return
    viewModelScope.launch(Dispatchers.IO) {
      val freshItem = db.downloadDao().getById(item.id) ?: item
      val probe = app.httpDownloadEngine.probeUrl(trimmed, freshItem.referer, freshItem.userAgent)
      if (!probe.isAccessible) {
        _snackbarMessages.tryEmit("Replacement link unreachable: ${probe.errorMessage}")
        return@launch
      }
      val sameIdentity =
        (freshItem.totalBytes > 0 && probe.totalBytes == freshItem.totalBytes) ||
          (freshItem.eTag.isNotBlank() && freshItem.eTag == probe.eTag)
      if (sameIdentity || freshItem.downloadedBytes == 0L || probe.totalBytes <= 0L) {
        val resolvedTotal = if (probe.totalBytes > 0L) probe.totalBytes else freshItem.totalBytes
        val updated =
          freshItem.copy(
            url = probe.finalUrl,
            referer = freshItem.referer,
            userAgent = freshItem.userAgent,
            sourcePageUrl = freshItem.sourcePageUrl,
            totalBytes = resolvedTotal,
            eTag = probe.eTag,
            lastModified = probe.lastModified,
            supportsRange = probe.supportsRange,
            status = TransferStatus.QUEUED,
            errorMessage = "",
            isPausedByRule = false,
            pausedReason = ""
          )
        db.downloadDao().upsert(updated)
        withContext(Dispatchers.Main) { DownloadForegroundService.ensureStarted(app) }
        app.httpDownloadEngine.startOrResume(updated, settings.value)
        _snackbarMessages.tryEmit("Link refreshed — resuming ${updated.title}")
      } else {
        _pendingRelink.value =
          PendingRelinkDialog(
            downloadId = freshItem.id,
            oldTitle = freshItem.title,
            newUrl = probe.finalUrl,
            newSize = probe.totalBytes,
            oldSize = freshItem.totalBytes,
            identityMatches = false
          )
      }
    }
  }

  fun confirmRelink(keepProgress: Boolean) {
    val dlg = _pendingRelink.value ?: return
    _pendingRelink.value = null
    viewModelScope.launch(Dispatchers.IO) {
      val item = db.downloadDao().getById(dlg.downloadId) ?: return@launch
      if (keepProgress) {
        val updated =
          item.copy(
            url = dlg.newUrl,
            status = TransferStatus.QUEUED,
            errorMessage = "",
            isPausedByRule = false,
            pausedReason = ""
          )
        db.downloadDao().upsert(updated)
        withContext(Dispatchers.Main) { DownloadForegroundService.ensureStarted(app) }
        app.httpDownloadEngine.startOrResume(updated, settings.value)
      } else {
        app.httpDownloadEngine.restart(item.copy(url = dlg.newUrl), settings.value)
      }
    }
  }

  fun dismissRelinkDialog() {
    _pendingRelink.value = null
  }

  private fun resolveShareableUri(item: DownloadEntity): Uri? {
    if (item.safUri.isNotBlank()) {
      val contentUri = Uri.parse(item.safUri)
      val readable =
        runCatching {
          app.contentResolver.openAssetFileDescriptor(contentUri, "r")?.use { true } ?: false
        }.getOrDefault(false)
      if (readable) return contentUri
    }
    if (item.filePath.isNotBlank()) {
      val file = File(item.filePath)
      if (file.exists()) {
        return runCatching {
          FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
        }.getOrNull()
      }
    }
    return null
  }

  fun openDownloadedFile(item: DownloadEntity): Intent? {
    val uri = resolveShareableUri(item)
    if (uri == null) {
      _snackbarMessages.tryEmit("File not found on storage")
      return null
    }
    return Intent(Intent.ACTION_VIEW).apply {
      setDataAndType(uri, item.mimeType.ifBlank { "*/*" })
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
  }

  fun shareDownloadedFile(item: DownloadEntity): Intent? {
    val uri = resolveShareableUri(item)
    if (uri == null) {
      _snackbarMessages.tryEmit("File not found on storage")
      return null
    }
    return Intent(Intent.ACTION_SEND).apply {
      type = item.mimeType.ifBlank { "*/*" }
      putExtra(Intent.EXTRA_STREAM, uri)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
  }

  fun copyToClipboard(label: String, value: String) {
    val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, value))
    _snackbarMessages.tryEmit("Copied to clipboard")
  }

  // --- Search ---

  fun updateSearchQuery(query: String) {
    _searchState.update { it.copy(query = query) }
  }

  fun selectSearchCategory(cat: String) {
    _searchState.update { it.copy(selectedCategory = cat) }
    if (_searchState.value.query.isNotBlank()) runSearch()
  }

  fun updateSearchSort(sortBy: String, minSeeders: Int) {
    _searchState.update { it.copy(sortBy = sortBy, minSeeders = minSeeders) }
  }

  fun runSearch(customQuery: String? = null) {
    val q = (customQuery ?: _searchState.value.query).trim()
    if (q.isBlank()) return
    searchJob?.cancel()
    val s = settings.value
    _searchState.update { it.copy(query = q, isSearching = true, results = emptyList()) }
    searchJob =
      viewModelScope.launch(Dispatchers.IO) {
        db.recentSearchDao().upsert(RecentSearchEntity(query = q, category = _searchState.value.selectedCategory))
        val results =
          app.searchEngine.searchParallel(
            query = q,
            category = _searchState.value.selectedCategory,
            timeoutSec = s.searchTimeoutSec,
            resultsPerSource = s.resultsPerSource,
            hideDeadTorrents = s.hideDeadTorrents,
            trustedUploadersOnly = s.trustedUploadersOnly,
            includeAdult = s.showAdultSources
          ) { statuses ->
            _searchState.update { it.copy(providerStatuses = statuses) }
          }
        _searchState.update { it.copy(isSearching = false, results = results) }
      }
  }

  fun clearRecentSearches() {
    viewModelScope.launch(Dispatchers.IO) { db.recentSearchDao().clearAll() }
  }

  fun addSearchResult(item: SearchResultItem) {
    addLinkFromInput(item.downloadUrl)
    _currentTab.value = MainTab.TRANSFERS
  }

  // --- Browser Tab Management ---

  private fun disposeTabResources(tabId: String) {
    tabInspectJobs.remove(tabId)?.cancel()
    tabPageResources.remove(tabId)
    tabVideoMetadata.remove(tabId)
    webViewLruManager.removeTab(tabId)
    val wv = webViewPool.remove(tabId) ?: return
    val teardown = Runnable {
      runCatching {
        wv.stopLoading()
        wv.onPause()
        (wv.parent as? android.view.ViewGroup)?.removeView(wv)
        wv.loadUrl("about:blank")
        wv.clearHistory()
        wv.destroy()
      }
    }
    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
      teardown.run()
    } else {
      android.os.Handler(android.os.Looper.getMainLooper()).post(teardown)
    }
  }

  fun touchBrowserWebView(tabId: String) {
    webViewLruManager.touchAndEvictIfNeeded(tabId, webViewPool) { evictedId, sx, sy ->
      updateTabState(evictedId) { tab ->
        tab.copy(scrollX = sx, scrollY = sy, isHibernated = true)
      }
    }
  }

  fun clearTabHibernation(tabId: String) {
    updateTabState(tabId) { tab ->
      if (!tab.isHibernated) tab else tab.copy(isHibernated = false)
    }
  }

  fun trimWebViewMemory(level: Int) {
    webViewLruManager.trimMemory(level, _activeBrowserTabId.value, webViewPool) { evictedId, sx, sy ->
      updateTabState(evictedId) { tab ->
        tab.copy(scrollX = sx, scrollY = sy, isHibernated = true)
      }
    }
  }

  private fun restoreSavedTabs() {
    viewModelScope.launch(Dispatchers.IO) {
      val s = app.settingsStore.settingsFlow.first()
      if (!s.rememberTabsOnExit || tabsMutatedByUser) return@launch
      val saved = db.browserTabDao().getSavedNormalTabs()
      if (saved.isNotEmpty() && !tabsMutatedByUser) {
        val mapped =
          saved.map {
            BrowserTabState(id = it.id, title = it.title, url = it.url, isIncognito = false)
          }
        val active = saved.firstOrNull { it.isActive }?.id ?: mapped.first().id
        _browserTabs.value = mapped
        _activeBrowserTabId.value = active
      }
    }
  }

  fun persistNormalTabs() {
    viewModelScope.launch(Dispatchers.IO) {
      val activeId = _activeBrowserTabId.value
      val normal =
        _browserTabs.value
          .filter { !it.isIncognito }
          .mapIndexed { idx, t ->
            BrowserTabEntity(
              id = t.id,
              title = t.title,
              url = t.url,
              sortOrder = idx,
              isIncognito = false,
              isActive = t.id == activeId
            )
          }
      db.browserTabDao().clearAll()
      if (normal.isNotEmpty()) db.browserTabDao().saveTabs(normal)
    }
  }

  fun newBrowserTab(
    url: String = "",
    incognito: Boolean = false,
    switchToTab: Boolean = true
  ) {
    tabsMutatedByUser = true
    val tab =
      BrowserTabState(
        id = UUID.randomUUID().toString(),
        title = if (incognito) "Private Tab" else "New Tab",
        url = url,
        isIncognito = incognito,
        desktopMode = settings.value.desktopModeDefault
      )
    _browserTabs.update { it + tab }
    if (switchToTab) {
      _activeBrowserTabId.value = tab.id
      touchBrowserWebView(tab.id)
    }
    if (!incognito) persistNormalTabs()
  }

  fun switchBrowserTab(tabId: String) {
    tabsMutatedByUser = true
    if (_activeBrowserTabId.value == tabId) return
    if (_browserTabs.value.any { it.id == tabId }) {
      _activeBrowserTabId.value = tabId
      touchBrowserWebView(tabId)
      persistNormalTabs()
    }
  }

  fun tryAcquireBackAction(): Boolean = backNavGuard.tryAcquire()

  fun handleBrowserBackTabStep(): Boolean {
    if (!backNavGuard.tryAcquire()) return true
    val currentTabs = _browserTabs.value
    if (currentTabs.size <= 1) return false
    val activeId = _activeBrowserTabId.value
    val targetToClose = currentTabs.firstOrNull { it.id == activeId }?.id ?: return false
    closeBrowserTab(targetToClose)
    return true
  }

  fun closeBrowserTab(tabId: String) {
    tabsMutatedByUser = true
    val list = _browserTabs.value
    if (list.none { it.id == tabId }) return
    disposeTabResources(tabId)
    val nextId =
      BrowserTabNavigator.selectActiveTabIdAfterClose(
        tabs = list,
        activeTabId = _activeBrowserTabId.value,
        closedTabId = tabId
      )
    val remaining = list.filterNot { it.id == tabId }
    if (remaining.isEmpty() || nextId == null) {
      val fresh = BrowserTabState(id = UUID.randomUUID().toString())
      _browserTabs.value = listOf(fresh)
      _activeBrowserTabId.value = fresh.id
      touchBrowserWebView(fresh.id)
    } else {
      _browserTabs.value = remaining
      _activeBrowserTabId.value = nextId
      touchBrowserWebView(nextId)
    }
    persistNormalTabs()
  }

  fun closeOtherTabs(keepTabId: String) {
    tabsMutatedByUser = true
    val kept = _browserTabs.value.firstOrNull { it.id == keepTabId } ?: return
    _browserTabs.value.filter { it.id != keepTabId }.forEach {
      disposeTabResources(it.id)
    }
    _browserTabs.value = listOf(kept)
    _activeBrowserTabId.value = kept.id
    touchBrowserWebView(kept.id)
    persistNormalTabs()
  }

  fun closeAllTabs() {
    tabsMutatedByUser = true
    _browserTabs.value.forEach { disposeTabResources(it.id) }
    val fresh = BrowserTabState(id = UUID.randomUUID().toString())
    _browserTabs.value = listOf(fresh)
    _activeBrowserTabId.value = fresh.id
    touchBrowserWebView(fresh.id)
    persistNormalTabs()
  }

  fun reorderBrowserTabs(fromIndex: Int, toIndex: Int) {
    tabsMutatedByUser = true
    _browserTabs.update { list ->
      if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return@update list
      val mutable = list.toMutableList()
      val moved = mutable.removeAt(fromIndex)
      mutable.add(toIndex, moved)
      mutable
    }
    persistNormalTabs()
  }

  fun updateTabState(tabId: String, transform: (BrowserTabState) -> BrowserTabState) {
    _browserTabs.update { list ->
      if (list.none { it.id == tabId }) return@update list
      list.map { if (it.id == tabId) transform(it) else it }
    }
  }

  fun recoverCrashedTabWebView(tabId: String, didCrash: Boolean) {
    viewModelScope.launch(Dispatchers.Main) {
      disposeTabResources(tabId)
      _browserTabs.update { list ->
        list.map { tab ->
          if (tab.id != tabId) tab
          else tab.copy(
            isLoading = tab.url.isNotBlank(),
            renderGeneration = tab.renderGeneration + 1,
            softwareLayerFallback = tab.softwareLayerFallback || didCrash
          )
        }
      }
    }
  }

  fun showPopupPrompt(tabId: String, sourceHost: String, targetUrl: String) {
    _pendingPopupPrompt.value = PendingPopupPrompt(tabId, sourceHost, targetUrl)
  }

  fun dismissPopupPrompt() {
    _pendingPopupPrompt.value = null
  }

  fun logBlockedPopup(sourceHost: String, targetUrl: String, reason: String) {
    viewModelScope.launch(Dispatchers.IO) {
      app.adBlockEngine.logBlockedPopup(sourceHost, targetUrl, reason)
    }
  }

  fun clearBlockedPopups() {
    viewModelScope.launch(Dispatchers.IO) { db.blockedPopupDao().clearAll() }
  }

  fun switchDetectionServerSession(
    tabId: String,
    serverIdentity: String,
    pageUrl: String,
    videoPageIdentity: String = ""
  ): String {
    tabInspectJobs.remove(tabId)?.cancel()
    _isScanningBrowserMedia.value = false
    val cleanServer = serverIdentity.ifBlank { "default" }
    if (cleanServer == "page" || cleanServer == "nav") {
      tabPageResources.remove(tabId)
      tabVideoMetadata.remove(tabId)
    }
    val newSessionId = "${tabId}_s${detectionSessionCounter.incrementAndGet()}"
    _browserTabs.update { list ->
      list.map { tab ->
        if (tab.id != tabId) tab
        else tab.copy(
          activeDetectionSession =
            DetectionSession(
              sessionId = newSessionId,
              tabId = tabId,
              pageUrl = pageUrl.ifBlank { tab.url },
              videoPageIdentity = videoPageIdentity.ifBlank { tab.title },
              serverIdentity = cleanServer,
              createdAt = System.currentTimeMillis(),
              streams = emptyList(),
              status = DetectionSessionStatus.ACTIVE
            )
        )
      }
    }
    return newSessionId
  }

  fun dismissDetectedMedia(tabId: String, mediaUrl: String) {
    _browserTabs.update { list ->
      list.map { tab ->
        if (tab.id != tabId) tab
        else {
          val filtered = tab.activeDetectionSession.streams.filterNot { it.url == mediaUrl }
          tab.copy(activeDetectionSession = tab.activeDetectionSession.copy(streams = filtered))
        }
      }
    }
  }

  fun clearDetectedMedia(tabId: String) {
    tabInspectJobs.remove(tabId)?.cancel()
    _isScanningBrowserMedia.value = false
    _browserTabs.update { list ->
      list.map { tab ->
        if (tab.id != tabId) tab
        else tab.copy(activeDetectionSession = tab.activeDetectionSession.copy(streams = emptyList()))
      }
    }
  }

  private val probedMediaUrls = ConcurrentHashMap.newKeySet<String>()

  private data class ProbedMediaMetadata(
    val sizeBytes: Long = -1L,
    val fileName: String = ""
  )

  fun recordVideoMetadataEntry(
    tabId: String,
    mediaUrl: String,
    title: String,
    isVideoSpecific: Boolean = true
  ) {
    val tabSnapshot = _browserTabs.value.firstOrNull { it.id == tabId }
    val effectivePageUrl =
      tabSnapshot?.let { it.activeDetectionSession.pageUrl.ifBlank { it.url } }.orEmpty()
    val cleaned = MediaSniffer.cleanDisplayMediaTitle(title, effectivePageUrl)
    if (cleaned.isBlank()) return

    val list =
      tabVideoMetadata.getOrPut(tabId) {
        java.util.Collections.synchronizedList(mutableListOf())
      }
    val entry = MediaSniffer.VideoMetadataEntry(mediaUrl.trim(), cleaned, isVideoSpecific)
    val snapshot =
      synchronized(list) {
        val dupIdx =
          list.indexOfFirst {
            it.mediaUrl == entry.mediaUrl && it.title.equals(entry.title, ignoreCase = true)
          }
        if (dupIdx >= 0) {
          if (entry.isVideoSpecific && !list[dupIdx].isVideoSpecific) {
            list[dupIdx] = entry
          }
        } else {
          if (list.size >= 80) list.removeAt(0)
          list.add(entry)
        }
        list.toList()
      }

    _browserTabs.update { tabs ->
      tabs.map { tab ->
        if (tab.id != tabId) tab
        else {
          val session = tab.activeDetectionSession
          val pageUrl = session.pageUrl.ifBlank { tab.url }
          var changed = false
          val updatedStreams =
            session.streams.map { stream ->
              val matched = MediaSniffer.matchBestMetadataTitleForUrl(stream.url, pageUrl, snapshot)
              if (matched == null) {
                stream
              } else {
                val isWeak =
                  MediaSniffer.isGenericOrOpaqueTitle(stream.title, pageUrl) ||
                    isHostFallbackMediaTitle(stream.title, pageUrl)
                if (!matched.isVideoSpecific && !isWeak) {
                  stream
                } else {
                  val upgraded =
                    MediaSniffer.resolvePreferredMediaTitle(
                      url = stream.url,
                      candidateTitle = null,
                      pageTitle = session.videoPageIdentity.ifBlank { tab.title },
                      mimeType = stream.mimeType,
                      extension = stream.extension,
                      isAudio = stream.isAudio,
                      isImage = stream.isImage,
                      isStream = stream.isStream,
                      pageUrl = pageUrl,
                      isCandidateVideoSpecific = false,
                      matchedMetadata = snapshot
                    )
                  if (upgraded != stream.title && !MediaSniffer.isGenericOrOpaqueTitle(upgraded, pageUrl)) {
                    changed = true
                    stream.copy(title = upgraded)
                  } else {
                    stream
                  }
                }
              }
            }
          if (!changed) tab
          else tab.copy(activeDetectionSession = session.copy(streams = updatedStreams))
        }
      }
    }
  }

  private fun snapshotVideoMetadata(tabId: String): List<MediaSniffer.VideoMetadataEntry> {
    val list = tabVideoMetadata[tabId] ?: return emptyList()
    return synchronized(list) { list.toList() }
  }

  fun recordDetectedMedia(
    tabId: String,
    candidate: DetectedMediaItem,
    expectedSessionId: String? = null,
    isCandidateVideoSpecific: Boolean = false
  ) {
    var addedItem: DetectedMediaItem? = null
    var targetSessionId: String? = null
    val metaSnapshot = snapshotVideoMetadata(tabId)
    _browserTabs.update { list ->
      list.map { tab ->
        if (tab.id != tabId) tab
        else {
          val session = tab.activeDetectionSession
          if (expectedSessionId != null && session.sessionId != expectedSessionId) {
            // Stale async detection callback from superseded server session: ignore cleanly
            tab
          } else {
            val effectivePageUrl = session.pageUrl.ifBlank { tab.url }
            val fallbackPageTitle =
              session.videoPageIdentity.takeUnless {
                MediaSniffer.isGenericOrOpaqueTitle(it, effectivePageUrl)
              } ?: tab.title
            val candidateHint =
              candidate.title.takeUnless {
                isHostFallbackMediaTitle(it, effectivePageUrl) ||
                  MediaSniffer.isGenericOrOpaqueTitle(it, effectivePageUrl)
              }
            val resolvedTitle =
              MediaSniffer.resolvePreferredMediaTitle(
                url = candidate.url,
                candidateTitle = candidateHint,
                pageTitle = fallbackPageTitle,
                mimeType = candidate.mimeType,
                extension = candidate.extension,
                isAudio = candidate.isAudio,
                isImage = candidate.isImage,
                isStream = candidate.isStream,
                pageUrl = effectivePageUrl,
                isCandidateVideoSpecific = isCandidateVideoSpecific && candidateHint != null,
                matchedMetadata = metaSnapshot
              )
            val taggedCandidate =
              candidate.copy(
                title = resolvedTitle,
                serverIdentity =
                  if (candidate.serverIdentity.isBlank()) session.serverIdentity
                  else candidate.serverIdentity
              )
            val existingIdx = session.streams.indexOfFirst { it.url == taggedCandidate.url }
            if (existingIdx >= 0) {
              val existing = session.streams[existingIdx]
              val existingWeak =
                MediaSniffer.isGenericOrOpaqueTitle(existing.title, effectivePageUrl) ||
                  isHostFallbackMediaTitle(existing.title, effectivePageUrl)
              val incomingStrong =
                !MediaSniffer.isGenericOrOpaqueTitle(resolvedTitle, effectivePageUrl) &&
                  !isHostFallbackMediaTitle(resolvedTitle, effectivePageUrl)
              val matchedSpecific =
                MediaSniffer.matchBestMetadataTitleForUrl(existing.url, effectivePageUrl, metaSnapshot)
                  ?.isVideoSpecific == true
              val existingMatchesSpecific =
                matchedSpecific &&
                  metaSnapshot.any {
                    it.isVideoSpecific &&
                      it.title.equals(existing.title.substringBeforeLast('.'), ignoreCase = true)
                  }
              val shouldUpgrade =
                incomingStrong &&
                  existing.title != resolvedTitle &&
                  (existingWeak || isCandidateVideoSpecific || (matchedSpecific && !existingMatchesSpecific))
              if (shouldUpgrade) {
                val updatedStreams = session.streams.toMutableList()
                updatedStreams[existingIdx] = existing.copy(title = resolvedTitle)
                tab.copy(activeDetectionSession = session.copy(streams = updatedStreams))
              } else {
                tab
              }
            } else {
              addedItem = taggedCandidate
              targetSessionId = session.sessionId
              val updatedStreams = listOf(taggedCandidate) + session.streams.take(47)
              tab.copy(activeDetectionSession = session.copy(streams = updatedStreams))
            }
          }
        }
      }
    }
    val itemToProbe = addedItem
    val sessionIdToProbe = targetSessionId
    if (itemToProbe != null &&
      sessionIdToProbe != null &&
      !itemToProbe.isStream &&
      itemToProbe.sizeBytes <= 0L &&
      probedMediaUrls.add("${sessionIdToProbe}|${itemToProbe.url}")
    ) {
      viewModelScope.launch(Dispatchers.IO) {
        val meta = probeMediaMetadata(itemToProbe)
        if (meta.sizeBytes > 0L || meta.fileName.isNotBlank()) {
          updateDetectedMediaMetadata(
            tabId = tabId,
            expectedSessionId = sessionIdToProbe,
            mediaUrl = itemToProbe.url,
            sizeBytes = meta.sizeBytes,
            probedTitle = meta.fileName
          )
        }
      }
    }
  }

  private fun isHostFallbackMediaTitle(title: String, pageUrl: String): Boolean {
    val stem = title.substringBeforeLast('.').trim().lowercase()
    if (stem.isBlank()) return false
    val hostRoot =
      runCatching { java.net.URI(pageUrl).host.orEmpty().removePrefix("www.").substringBefore('.').lowercase() }
        .getOrDefault("")
    return hostRoot.isNotBlank() &&
      (stem == "${hostRoot}_video" || stem == "${hostRoot}_audio" || stem == "${hostRoot}_image")
  }

  fun updateSessionMediaTitles(
    tabId: String,
    rawTitle: String,
    pageUrlHint: String = "",
    isVideoSpecific: Boolean = false
  ) {
    val effectiveHint = pageUrlHint.trim()
    if (effectiveHint.isBlank()) return
    _browserTabs.update { list ->
      list.map { tab ->
        if (tab.id != tabId) tab
        else {
          val session = tab.activeDetectionSession
          val effectivePageUrl = effectiveHint.ifBlank { session.pageUrl.ifBlank { tab.url } }
          val urlTitle = MediaSniffer.extractTitleFromPageUrl(effectivePageUrl)
          if (urlTitle.isBlank()) {
            tab
          } else {
            val nextIdentity =
              if (MediaSniffer.isGenericOrOpaqueTitle(session.videoPageIdentity, effectivePageUrl)) urlTitle
              else session.videoPageIdentity
            var changed = nextIdentity != session.videoPageIdentity
            val updatedStreams =
              session.streams.map { stream ->
                val isWeak =
                  MediaSniffer.isGenericOrOpaqueTitle(stream.title, effectivePageUrl) ||
                    isHostFallbackMediaTitle(stream.title, effectivePageUrl)
                if (!isWeak) {
                  stream
                } else {
                  val upgraded =
                    MediaSniffer.resolvePreferredMediaTitle(
                      url = stream.url,
                      mimeType = stream.mimeType,
                      extension = stream.extension,
                      isAudio = stream.isAudio,
                      isImage = stream.isImage,
                      isStream = stream.isStream,
                      pageUrl = effectivePageUrl
                    )
                  if (upgraded != stream.title && !MediaSniffer.isGenericOrOpaqueTitle(upgraded, effectivePageUrl)) {
                    changed = true
                    stream.copy(title = upgraded)
                  } else {
                    stream
                  }
                }
              }
            if (!changed) tab
            else {
              tab.copy(
                activeDetectionSession =
                  session.copy(
                    videoPageIdentity = nextIdentity,
                    streams = updatedStreams
                  )
              )
            }
          }
        }
      }
    }
  }

  private fun updateDetectedMediaMetadata(
    tabId: String,
    expectedSessionId: String,
    mediaUrl: String,
    sizeBytes: Long,
    probedTitle: String = ""
  ) {
    _browserTabs.update { list ->
      list.map { tab ->
        if (tab.id != tabId) tab
        else {
          val session = tab.activeDetectionSession
          if (session.sessionId != expectedSessionId) tab
          else {
            val effectivePageUrl = session.pageUrl.ifBlank { tab.url }
            var changed = false
            val updated =
              session.streams.map { stream ->
                if (stream.url == mediaUrl) {
                  val nextSize = if (sizeBytes > 0L) sizeBytes else stream.sizeBytes
                  val canUpgradeTitle =
                    probedTitle.isNotBlank() &&
                      !MediaSniffer.isGenericOrOpaqueTitle(probedTitle, effectivePageUrl) &&
                      (MediaSniffer.isGenericOrOpaqueTitle(stream.title, effectivePageUrl) ||
                        isHostFallbackMediaTitle(stream.title, effectivePageUrl))
                  val nextTitle = if (canUpgradeTitle) probedTitle else stream.title
                  if (nextSize != stream.sizeBytes || nextTitle != stream.title) {
                    changed = true
                    stream.copy(sizeBytes = nextSize, title = nextTitle)
                  } else {
                    stream
                  }
                } else {
                  stream
                }
              }
            if (!changed) tab
            else tab.copy(activeDetectionSession = session.copy(streams = updated))
          }
        }
      }
    }
  }

  private fun probeMediaMetadata(item: DetectedMediaItem): ProbedMediaMetadata {
    val probeClient =
      app.okHttpClient.newBuilder()
        .callTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
        .connectTimeout(3, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(3, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    fun buildReq(head: Boolean): okhttp3.Request {
      val builder = okhttp3.Request.Builder().url(item.url)
      if (item.referer.isNotBlank()) builder.header("Referer", item.referer)
      if (item.userAgent.isNotBlank()) builder.header("User-Agent", item.userAgent)
      return if (head) builder.head().build()
      else builder.header("Range", "bytes=0-0").get().build()
    }

    fun extractHeaderFileName(resp: okhttp3.Response): String {
      val disp = resp.header("Content-Disposition")
      if (disp.isNullOrBlank()) return ""
      val mime = resp.header("Content-Type")?.substringBefore(';')?.trim() ?: item.mimeType
      val guessed = FormatUtils.guessFileName(resp.request.url.toString(), disp, mime)
      return if (!MediaSniffer.isGenericOrOpaqueTitle(guessed, item.referer)) guessed else ""
    }

    val headMeta =
      runCatching {
        probeClient.newCall(buildReq(head = true)).execute().use { resp ->
          if (resp.isSuccessful) {
            ProbedMediaMetadata(
              sizeBytes = resp.header("Content-Length")?.toLongOrNull() ?: -1L,
              fileName = extractHeaderFileName(resp)
            )
          } else null
        }
      }.getOrNull()
    if (headMeta != null && headMeta.sizeBytes > 0L) return headMeta

    val rangeMeta =
      runCatching {
        probeClient.newCall(buildReq(head = false)).execute().use { resp ->
          val contentRange = resp.header("Content-Range")
          val totalFromRange = contentRange?.substringAfterLast('/')?.trim()?.toLongOrNull()
          val len =
            if (totalFromRange != null && totalFromRange > 0L) totalFromRange
            else if (resp.code == 200) resp.header("Content-Length")?.toLongOrNull() ?: -1L
            else -1L
          val name = extractHeaderFileName(resp).ifBlank { headMeta?.fileName.orEmpty() }
          ProbedMediaMetadata(sizeBytes = len, fileName = name)
        }
      }.getOrNull()
    return rangeMeta ?: headMeta ?: ProbedMediaMetadata()
  }

  fun inspectTabMediaDownloads(tabId: String) {
    val tab = _browserTabs.value.firstOrNull { it.id == tabId } ?: return
    if (tab.url.isBlank() || tab.url.startsWith("about:")) return
    val targetSession = tab.activeDetectionSession
    val expectedSessionId = targetSession.sessionId
    tabInspectJobs.remove(tabId)?.cancel()
    val job =
      viewModelScope.launch(Dispatchers.IO) {
        _isScanningBrowserMedia.value = true
        _browserTabs.update { list ->
          list.map { t ->
            if (t.id == tabId && t.activeDetectionSession.sessionId == expectedSessionId) {
              t.copy(activeDetectionSession = t.activeDetectionSession.copy(status = DetectionSessionStatus.SCANNING))
            } else t
          }
        }
        try {
          val currentStreams = _browserTabs.value.firstOrNull { it.id == tabId }?.activeDetectionSession?.streams.orEmpty()
          currentStreams
            .filter { !it.isStream && it.sizeBytes <= 0L }
            .take(12)
            .forEach { unprobed ->
              if (_browserTabs.value.firstOrNull { it.id == tabId }?.activeDetectionSession?.sessionId != expectedSessionId) {
                return@launch
              }
              val meta = probeMediaMetadata(unprobed)
              if (meta.sizeBytes > 0L || meta.fileName.isNotBlank()) {
                updateDetectedMediaMetadata(
                  tabId = tabId,
                  expectedSessionId = expectedSessionId,
                  mediaUrl = unprobed.url,
                  sizeBytes = meta.sizeBytes,
                  probedTitle = meta.fileName
                )
              }
            }

          val existingStreams = targetSession.streams.filter { it.isStream }.toList()
          existingStreams.forEach { stream ->
            if (_browserTabs.value.firstOrNull { it.id == tabId }?.activeDetectionSession?.sessionId != expectedSessionId) {
              return@launch
            }
            val headers =
              buildMap {
                if (stream.referer.isNotBlank()) put("Referer", stream.referer)
                if (stream.userAgent.isNotBlank()) put("User-Agent", stream.userAgent)
              }
            val variants =
              when {
                app.hlsDashEngine.isHls(stream.url) -> app.hlsDashEngine.inspectHlsVariants(stream.url, headers)
                app.hlsDashEngine.isDash(stream.url) -> app.hlsDashEngine.inspectDashVariants(stream.url, headers)
                else -> emptyList()
              }
                variants.forEach { v ->
                  val qLabel = v.resolution.ifBlank { if (v.isAudioOnly) "Audio" else stream.qualityHint }
                  val variantExt = if (v.isAudioOnly) "m4a" else "mp4"
                  val liveTab = _browserTabs.value.firstOrNull { it.id == tabId } ?: tab
                  val liveSession = liveTab.activeDetectionSession
                  val metaSnapshot = snapshotVideoMetadata(tabId)
                  val resolvedVariantTitle =
                    MediaSniffer.resolvePreferredMediaTitle(
                      url = v.url,
                      candidateTitle = stream.title.takeUnless {
                        MediaSniffer.isGenericOrOpaqueTitle(it, liveTab.url) || isHostFallbackMediaTitle(it, liveTab.url)
                      },
                      pageTitle = liveSession.videoPageIdentity.ifBlank { liveTab.title },
                      mimeType = v.mimeType,
                      extension = variantExt,
                      isAudio = v.isAudioOnly,
                      isImage = false,
                      isStream = true,
                      pageUrl = liveTab.url,
                      isCandidateVideoSpecific = false,
                      matchedMetadata = metaSnapshot
                    )
                  recordDetectedMedia(
                    tabId = tabId,
                    expectedSessionId = expectedSessionId,
                    candidate =
                      DetectedMediaItem(
                        url = v.url,
                        title = resolvedVariantTitle,
                        mimeType = v.mimeType,
                        extension = variantExt,
                        sizeBytes = stream.sizeBytes,
                        qualityHint = qLabel,
                        referer = liveTab.url,
                        userAgent = stream.userAgent,
                        isAudio = v.isAudioOnly,
                        isStream = true,
                        serverIdentity = targetSession.serverIdentity
                      )
                  )
                }
                if (app.hlsDashEngine.isHls(stream.url)) {
                  val subTracks = app.hlsDashEngine.inspectHlsSubtitleTracks(stream.url, headers)
                  val liveTab = _browserTabs.value.firstOrNull { it.id == tabId } ?: tab
                  subTracks.forEach { sub ->
                    MediaSniffer.createSubtitleItem(
                      url = sub.uri,
                      language = sub.language,
                      label = sub.name,
                      referer = liveTab.url,
                      userAgent = stream.userAgent,
                      serverIdentity = targetSession.serverIdentity
                    )?.let { subItem ->
                      recordDetectedMedia(
                        tabId = tabId,
                        expectedSessionId = expectedSessionId,
                        candidate = subItem
                      )
                    }
                  }
                }
              }

          val extraction = app.videoExtractorEngine.extract(tab.url)
          if (_browserTabs.value.firstOrNull { it.id == tabId }?.activeDetectionSession?.sessionId != expectedSessionId) {
            return@launch
          }
          val liveTabAfterExtract = _browserTabs.value.firstOrNull { it.id == tabId } ?: tab
          if (!MediaSniffer.isGenericOrOpaqueTitle(extraction.title, liveTabAfterExtract.url)) {
            updateSessionMediaTitles(tabId, extraction.title, liveTabAfterExtract.url, isVideoSpecific = false)
          }
          val extractMetaSnapshot = snapshotVideoMetadata(tabId)
          extraction.formats.forEach { f ->
            val ext =
              when {
                f.isStream -> "m3u8"
                f.isAudioOnly -> "mp3"
                f.mimeType.contains("webm", true) -> "webm"
                else -> "mp4"
              }
            val resolvedFormatTitle =
              MediaSniffer.resolvePreferredMediaTitle(
                url = f.url,
                candidateTitle = extraction.title,
                pageTitle = liveTabAfterExtract.activeDetectionSession.videoPageIdentity.ifBlank { liveTabAfterExtract.title },
                mimeType = f.mimeType,
                extension = ext,
                isAudio = f.isAudioOnly,
                isImage = false,
                isStream = f.isStream,
                pageUrl = liveTabAfterExtract.url,
                isCandidateVideoSpecific = false,
                matchedMetadata = extractMetaSnapshot
              )
            recordDetectedMedia(
              tabId = tabId,
              expectedSessionId = expectedSessionId,
              candidate =
                DetectedMediaItem(
                  url = f.url,
                  title = resolvedFormatTitle,
                  mimeType = f.mimeType,
                  extension = ext,
                  sizeBytes = f.estimatedBytes,
                  qualityHint = f.quality,
                  referer = liveTabAfterExtract.url,
                  userAgent = VideoExtractorEngine.DEFAULT_UA,
                  isAudio = f.isAudioOnly,
                  isStream = f.isStream,
                  serverIdentity = targetSession.serverIdentity
                )
            )
          }
        } catch (_: Throwable) {
        } finally {
          _browserTabs.update { list ->
            list.map { t ->
              if (t.id == tabId && t.activeDetectionSession.sessionId == expectedSessionId) {
                t.copy(activeDetectionSession = t.activeDetectionSession.copy(status = DetectionSessionStatus.ACTIVE))
              } else t
            }
          }
          _isScanningBrowserMedia.value = false
        }
      }
    tabInspectJobs[tabId] = job
  }

  fun recordDetectedSubtitle(
    tabId: String,
    url: String,
    language: String = "",
    label: String = "",
    referer: String = "",
    userAgent: String = ""
  ) {
    val tab = _browserTabs.value.firstOrNull { it.id == tabId }
    val effReferer = referer.ifBlank { tab?.url.orEmpty() }
    val item =
      MediaSniffer.createSubtitleItem(
        url = url,
        language = language,
        label = label,
        referer = effReferer,
        userAgent = userAgent,
        serverIdentity = tab?.activeDetectionSession?.serverIdentity.orEmpty()
      ) ?: return
    recordDetectedMedia(tabId, item)
  }

  fun recordPageResource(tabId: String, resourceUrl: String) {
    val set =
      tabPageResources.getOrPut(tabId) {
        java.util.Collections.synchronizedSet(LinkedHashSet())
      }
    synchronized(set) {
      if (set.size < 80) {
        set.add(resourceUrl)
      }
    }
  }

  fun getPageResources(tabId: String): List<String> {
    val set = tabPageResources[tabId] ?: return emptyList()
    return synchronized(set) { set.toList() }
  }

  fun recordHistoryIfAllowed(tab: BrowserTabState, title: String, url: String) {
    if (!settings.value.saveBrowserHistory || tab.isIncognito || url.isBlank() || url.startsWith("about:")) return
    viewModelScope.launch(Dispatchers.IO) {
      db.historyDao().insert(HistoryEntity(title = title.ifBlank { url }, url = url))
      persistNormalTabs()
    }
  }

  fun toggleBookmark(title: String, url: String) {
    if (url.isBlank()) return
    viewModelScope.launch(Dispatchers.IO) {
      if (db.bookmarkDao().isBookmarked(url)) {
        db.bookmarkDao().deleteByUrl(url)
        _snackbarMessages.tryEmit("Bookmark removed")
      } else {
        db.bookmarkDao().upsert(BookmarkEntity(title = title.ifBlank { url }, url = url))
        _snackbarMessages.tryEmit("Bookmarked")
      }
    }
  }

  fun removeBookmark(id: Long) {
    viewModelScope.launch(Dispatchers.IO) { db.bookmarkDao().deleteById(id) }
  }

  fun deleteHistoryItem(id: Long) {
    viewModelScope.launch(Dispatchers.IO) { db.historyDao().deleteById(id) }
  }

  fun clearHistory() {
    viewModelScope.launch(Dispatchers.IO) { db.historyDao().clearAll() }
  }

  private suspend fun clearPooledWebViewCache() {
    withContext(Dispatchers.Main) {
      webViewPool.values.firstOrNull()?.let { wv ->
        runCatching { wv.clearCache(true) }
      }
    }
  }

  fun toggleSiteAdBlock(host: String) {
    if (host.isBlank()) return
    viewModelScope.launch(Dispatchers.IO) {
      val current = db.siteRuleDao().getForHost(host) ?: SiteRuleEntity(host = host)
      val next = current.copy(adBlockDisabled = !current.adBlockDisabled, updatedAt = System.currentTimeMillis())
      db.siteRuleDao().upsert(next)
      app.adBlockEngine.updateSiteRuleInCache(next)
      clearPooledWebViewCache()
      _snackbarMessages.tryEmit(if (next.adBlockDisabled) "Adblocker disabled on $host" else "Adblocker enabled on $host")
    }
  }

  fun setSitePopupPolicy(host: String, policy: String) {
    if (host.isBlank()) return
    viewModelScope.launch(Dispatchers.IO) {
      val current = db.siteRuleDao().getForHost(host) ?: SiteRuleEntity(host = host)
      val next = current.copy(popupPolicy = policy, updatedAt = System.currentTimeMillis())
      db.siteRuleDao().upsert(next)
      app.adBlockEngine.updateSiteRuleInCache(next)
    }
  }

  fun deleteSiteRule(host: String) {
    viewModelScope.launch(Dispatchers.IO) {
      db.siteRuleDao().deleteByHost(host)
      app.adBlockEngine.removeSiteRuleFromCache(host)
    }
  }

  fun saveUserScript(
    id: Long = 0L,
    name: String,
    matchPattern: String,
    scriptCode: String,
    enabled: Boolean = true,
    approvedByUser: Boolean = true
  ): UserScriptValidationResult {
    val validation = AdBlockEngine.validateUserScript(name, matchPattern, scriptCode)
    if (!validation.isValid) return validation
    viewModelScope.launch(Dispatchers.IO) {
      db.userScriptDao().upsert(
        UserScriptEntity(
          id = id,
          name = name.trim(),
          matchPattern = matchPattern.trim(),
          scriptCode = scriptCode.trim(),
          enabled = enabled,
          approvedByUser = approvedByUser,
          updatedAt = System.currentTimeMillis()
        )
      )
      _snackbarMessages.tryEmit("User script saved")
    }
    return validation
  }

  fun toggleUserScript(script: UserScriptEntity) {
    viewModelScope.launch(Dispatchers.IO) {
      db.userScriptDao().setEnabled(script.id, !script.enabled)
    }
  }

  fun setUserScriptApproved(id: Long, approved: Boolean) {
    viewModelScope.launch(Dispatchers.IO) {
      db.userScriptDao().setApproved(id, approved)
    }
  }

  fun deleteUserScript(id: Long) {
    viewModelScope.launch(Dispatchers.IO) {
      db.userScriptDao().deleteById(id)
    }
  }

  fun buildUserScriptsJsForUrl(pageUrl: String): String =
    app.adBlockEngine.buildUserScriptsInjectionJs(cachedApprovedUserScripts, pageUrl)

  fun sanitizeNavigationUrl(rawUrl: String): String =
    app.adBlockEngine.stripTrackingParameters(rawUrl, enabled = settings.value.stripTrackingParams)

  fun resetAdBlockStats() {
    app.adBlockEngine.resetStats()
  }

  fun addCustomHideSelector(host: String, selector: String) {
    if (host.isBlank() || selector.isBlank()) return
    viewModelScope.launch(Dispatchers.IO) {
      val current = db.siteRuleDao().getForHost(host) ?: SiteRuleEntity(host = host)
      val combined =
        (current.customHideSelectors.split('\n') + selector)
          .map { it.trim() }
          .filter { it.isNotBlank() }
          .distinct()
          .joinToString("\n")
      val next = current.copy(customHideSelectors = combined, updatedAt = System.currentTimeMillis())
      db.siteRuleDao().upsert(next)
      app.adBlockEngine.updateSiteRuleInCache(next)
    }
  }

  fun saveCredential(host: String, username: String, passwordPlain: String) {
    if (host.isBlank() || username.isBlank() || passwordPlain.isBlank()) return
    viewModelScope.launch(Dispatchers.IO) {
      val enc = SecureCrypto.encrypt(passwordPlain)
      db.savedCredentialDao().upsert(SavedCredentialEntity(host = host, username = username, encryptedPassword = enc))
      _snackbarMessages.tryEmit("Credential encrypted & saved")
    }
  }

  fun deleteCredential(id: Long) {
    viewModelScope.launch(Dispatchers.IO) { db.savedCredentialDao().deleteById(id) }
  }

  // --- Settings, Filter Lists, Sources, Feeds, Subtitles, Debrid, Backup ---

  fun updateSettings(transform: (UdmSettings) -> UdmSettings) {
    val prev = _settings.value
    _settings.update(transform)
    viewModelScope.launch(Dispatchers.IO) {
      val updated = app.settingsStore.update(transform)
      _settings.value = updated
      if (prev.adBlockEnabled != updated.adBlockEnabled ||
        prev.cosmeticFilteringEnabled != updated.cosmeticFilteringEnabled
      ) {
        clearPooledWebViewCache()
      }
      app.httpDownloadEngine.scheduleQueue(updated)
    }
  }

  fun toggleFilterList(list: FilterListEntity) {
    viewModelScope.launch(Dispatchers.IO) {
      app.adBlockEngine.onListToggled(list, !list.enabled)
      clearPooledWebViewCache()
    }
  }

  fun updateFilterListNow(list: FilterListEntity) {
    viewModelScope.launch(Dispatchers.IO) {
      val res = app.adBlockEngine.updateFilterList(list)
      clearPooledWebViewCache()
      res.onSuccess { _snackbarMessages.tryEmit("${it.name} updated (${it.ruleCount} rules)") }
        .onFailure { _snackbarMessages.tryEmit("${list.name}: ${it.message}") }
    }
  }

  fun updateAllEnabledFilterListsNow() {
    if (_filterUpdateInProgress.value) return
    viewModelScope.launch(Dispatchers.IO) {
      _filterUpdateInProgress.value = true
      try {
        val enabled = db.filterListDao().getAllOnce().filter { it.enabled && it.url.isNotBlank() }
        var okCount = 0
        coroutineScope {
          enabled.chunked(4).forEach { batch ->
            val res = batch.map { item -> async { app.adBlockEngine.updateFilterList(item) } }.awaitAll()
            okCount += res.count { it.isSuccess }
          }
        }
        clearPooledWebViewCache()
        app.settingsStore.update { it.copy(filterListsLastCheckedAt = System.currentTimeMillis()) }
        _snackbarMessages.tryEmit("Updated $okCount of ${enabled.size} active lists")
      } finally {
        _filterUpdateInProgress.value = false
      }
    }
  }

  fun addCustomFilterList(name: String, url: String) {
    viewModelScope.launch(Dispatchers.IO) {
      val res = app.adBlockEngine.addCustomFilterList(name, url)
      clearPooledWebViewCache()
      res.onSuccess { _snackbarMessages.tryEmit("Added ${it.name} (${it.ruleCount} rules)") }
        .onFailure { _snackbarMessages.tryEmit(it.message ?: "Could not add filter list") }
    }
  }

  fun deleteCustomFilterList(id: String) {
    viewModelScope.launch(Dispatchers.IO) {
      app.adBlockEngine.deleteCustomFilterList(id)
      clearPooledWebViewCache()
    }
  }

  fun toggleSearchSource(src: SearchSourceEntity) {
    viewModelScope.launch(Dispatchers.IO) { db.searchSourceDao().upsert(src.copy(enabled = !src.enabled)) }
  }

  fun addCustomTorznabSource(name: String, endpoint: String) {
    if (name.isBlank() || endpoint.isBlank()) return
    viewModelScope.launch(Dispatchers.IO) {
      val cleanEndpoint = endpoint.trim()
      val formattedUrl =
        if (cleanEndpoint.contains("{query}")) cleanEndpoint
        else if (cleanEndpoint.contains("?")) "$cleanEndpoint&q={query}"
        else "${cleanEndpoint.trimEnd('/')}/api?t=search&q={query}"
      db.searchSourceDao().upsert(
        SearchSourceEntity(
          id = "custom_${System.currentTimeMillis()}",
          name = name.trim(),
          categorySupport = "All,Movies,TV,Anime,Music,Apps,Books",
          endpointUrl = formattedUrl,
          kind = "TORZNAB",
          enabled = true,
          isBuiltIn = false,
          subtitle = "Jackett / Prowlarr",
          monogram = name.trim().take(2).uppercase(),
          sortOrder = 999
        )
      )
      _snackbarMessages.tryEmit("Connected $name")
    }
  }

  fun checkYtDlpReleaseNow() {
    if (_ytDlpCheckInProgress.value) return
    viewModelScope.launch(Dispatchers.IO) {
      _ytDlpCheckInProgress.value = true
      try {
        app.videoExtractorEngine.fetchLatestYtDlpRelease()
          .onSuccess { tag ->
            app.settingsStore.update {
              it.copy(ytDlpVersion = tag, ytDlpLastCheckedAt = System.currentTimeMillis())
            }
            _snackbarMessages.tryEmit("Video helper checked: yt-dlp $tag")
          }
          .onFailure { err ->
            app.settingsStore.update { it.copy(ytDlpLastCheckedAt = System.currentTimeMillis()) }
            _snackbarMessages.tryEmit("Check failed: ${err.message ?: "Network error"}")
          }
      } finally {
        _ytDlpCheckInProgress.value = false
      }
    }
  }

  fun addFeed(title: String, url: String, regex: String) {
    if (url.isBlank()) return
    viewModelScope.launch(Dispatchers.IO) {
      val id = db.feedDao().upsert(FeedEntity(title = title.ifBlank { url }, url = url.trim(), matchRegex = regex.trim()))
      val inserted = db.feedDao().getEnabled().firstOrNull { it.id == id }
      if (inserted != null) app.feedAndSubtitleEngine.refreshFeed(inserted)
    }
  }

  fun refreshAllFeedsNow() {
    viewModelScope.launch(Dispatchers.IO) {
      var totalNew = 0
      db.feedDao().getEnabled().forEach { feed ->
        val matched = app.feedAndSubtitleEngine.refreshFeed(feed)
        totalNew += matched.size
        matched.forEach { item ->
          val kind =
            if (TorrentParser.isMagnetUri(item.link) || TorrentParser.isTorrentUrl(item.link)) {
              TransferKind.TORRENT
            } else {
              TransferKind.DIRECT
            }
          enqueueDirectDownload(item.title, item.link, kind = kind)
          db.feedItemDao().markDownloaded(item.guid)
        }
      }
      _snackbarMessages.tryEmit("Feeds checked ($totalNew new matches)")
    }
  }

  fun deleteFeed(id: Long) {
    viewModelScope.launch(Dispatchers.IO) { db.feedDao().deleteById(id) }
  }

  fun addWatch(title: String, pageUrl: String) {
    if (pageUrl.isBlank()) return
    viewModelScope.launch(Dispatchers.IO) {
      db.watchDao().upsert(WatchEntity(title = title.ifBlank { pageUrl }, pageUrl = pageUrl.trim()))
    }
  }

  fun deleteWatch(id: Long) {
    viewModelScope.launch(Dispatchers.IO) { db.watchDao().deleteById(id) }
  }

  fun searchSubtitles(query: String) {
    _subtitleDialog.value = SubtitleDialogState(isLoading = true, query = query)
    viewModelScope.launch(Dispatchers.IO) {
      val lang = settings.value.subtitleLanguage
      val res = app.feedAndSubtitleEngine.searchSubtitles(query, lang)
      _subtitleDialog.value =
        SubtitleDialogState(
          isLoading = false,
          query = query,
          results = res,
          error = if (res.isEmpty()) "No subtitles found for \"$query\"" else null
        )
    }
  }

  fun downloadSubtitle(sub: SubtitleSearchResult) {
    enqueueDirectDownload("${sub.title}.${sub.format}", sub.downloadUrl, TransferKind.DIRECT)
  }

  fun saveDebridToken(provider: String, rawToken: String) {
    val enc = SecureCrypto.encrypt(rawToken.trim())
    viewModelScope.launch(Dispatchers.IO) {
      app.settingsStore.update { s ->
        when (provider) {
          "Real-Debrid" -> s.copy(realDebridTokenEnc = enc)
          "TorBox" -> s.copy(torBoxTokenEnc = enc)
          "AllDebrid" -> s.copy(allDebridTokenEnc = enc)
          else -> s
        }
      }
      verifyDebridAccounts()
    }
  }

  fun verifyDebridAccounts() {
    viewModelScope.launch(Dispatchers.IO) {
      val s = settings.value
      _debridStatuses.value =
        listOf(
          app.debridClient.verifyRealDebrid(s.realDebridTokenEnc),
          app.debridClient.verifyTorBox(s.torBoxTokenEnc),
          app.debridClient.verifyAllDebrid(s.allDebridTokenEnc)
        )
    }
  }

  fun exportBackupToUri(uri: Uri) {
    viewModelScope.launch(Dispatchers.IO) {
      runCatching {
        val json = app.backupManager.exportSafeBackupJson()
        app.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
        _snackbarMessages.tryEmit("Backup exported safely (credentials excluded)")
      }.onFailure {
        _snackbarMessages.tryEmit("Backup failed: ${it.message}")
      }
    }
  }

  fun restoreBackupFromUri(uri: Uri) {
    viewModelScope.launch(Dispatchers.IO) {
      runCatching {
        val raw = app.contentResolver.openInputStream(uri)?.bufferedReader()?.readText().orEmpty()
        app.backupManager.restoreBackupJson(raw)
          .onSuccess { _snackbarMessages.tryEmit(it) }
          .onFailure { _snackbarMessages.tryEmit("Restore error: ${it.message}") }
      }.onFailure {
        _snackbarMessages.tryEmit("Could not read backup file")
      }
    }
  }

  fun toggleCloudflareDns() {
    val next = !settings.value.cloudflareDnsEnabled
    app.applyCloudflareDnsState(next)
    updateSettings { it.copy(cloudflareDnsEnabled = next) }
  }

  fun clearStatsHistory() {
    viewModelScope.launch(Dispatchers.IO) { db.statsDao().clearAll() }
  }

  fun resolveSearchEngineUrl(input: String, s: UdmSettings): String {
    val trimmed = input.trim()
    val rawUrl =
      when {
        trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true) -> trimmed
        !trimmed.contains(' ') && trimmed.contains('.') -> {
          if (s.httpsFirst) "https://$trimmed" else "http://$trimmed"
        }
        else -> {
          val q = Uri.encode(trimmed)
          when (s.searchEngine) {
            "Google" -> "https://www.google.com/search?q=$q"
            "Bing" -> "https://www.bing.com/search?q=$q"
            "Brave" -> "https://search.brave.com/search?q=$q"
            "Startpage" -> "https://www.startpage.com/do/search?q=$q"
            "Custom", "SearXNG" ->
              if (s.customSearchTemplate.isNotBlank()) s.customSearchTemplate.replace("{query}", q)
              else "https://searx.be/search?q=$q"
            else -> "https://html.duckduckgo.com/?q=$q"
          }
        }
      }
    val stripped = app.adBlockEngine.stripTrackingParameters(rawUrl, enabled = s.stripTrackingParams)
    return app.adBlockEngine.upgradeHttpToHttpsIfEligible(stripped, s.httpsFirst)
  }

  suspend fun fetchBrowserSearchSuggestions(
    query: String,
    engineName: String,
    isIncognito: Boolean
  ): List<String> =
    withContext(Dispatchers.IO) {
      val clean = query.trim()
      if (clean.isEmpty() || isIncognito) return@withContext emptyList()
      if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) {
        return@withContext emptyList()
      }
      val encoded = Uri.encode(clean)
      val endpoint =
        when (engineName) {
          "Bing" -> "https://api.bing.com/osjson.aspx?query=$encoded"
          "DuckDuckGo" -> "https://duckduckgo.com/ac/?q=$encoded&type=list"
          "Brave" -> "https://search.brave.com/api/suggest?q=$encoded"
          else -> "https://suggestqueries.google.com/complete/search?client=firefox&q=$encoded"
        }
      runCatching {
        val suggestClient =
          app.okHttpClient.newBuilder()
            .callTimeout(2500, java.util.concurrent.TimeUnit.MILLISECONDS)
            .connectTimeout(2000, java.util.concurrent.TimeUnit.MILLISECONDS)
            .readTimeout(2000, java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()
        val req =
          okhttp3.Request.Builder()
            .url(endpoint)
            .header("Accept", "application/json")
            .build()
        suggestClient.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) return@use emptyList()
          val raw = resp.body?.string().orEmpty().trim()
          if (raw.isEmpty()) return@use emptyList()
          val arr = JSONArray(raw)
          val out = ArrayList<String>(8)
          if (arr.length() >= 2 && arr.optJSONArray(1) != null) {
            val suggestions = arr.getJSONArray(1)
            for (i in 0 until suggestions.length()) {
              val item = suggestions.optString(i).trim()
              if (item.isNotEmpty()) out.add(item)
            }
          } else {
            for (i in 0 until arr.length()) {
              val obj = arr.optJSONObject(i)
              val phrase = obj?.optString("phrase")?.trim().orEmpty()
              if (phrase.isNotEmpty()) out.add(phrase)
            }
          }
          out.distinctBy { it.lowercase() }.take(8)
        }
      }.getOrDefault(emptyList())
    }

  override fun onCleared() {
    webViewPool.keys.toList().forEach { disposeTabResources(it) }
    super.onCleared()
  }
}
