package com.example

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.ServiceWorkerClientCompat
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.WebViewFeature
import androidx.work.Configuration
import com.example.data.SettingsDataStore
import com.example.data.UdmDatabase
import com.example.engine.AdBlockEngine
import com.example.engine.BackupManager
import com.example.engine.CloudflareDnsProxyServer
import com.example.engine.CloudflareDnsResolver
import com.example.engine.DebridClient
import com.example.engine.FeedAndSubtitleEngine
import com.example.engine.HlsDashEngine
import com.example.engine.HttpDownloadEngine
import com.example.engine.SearchEngine
import com.example.engine.TokenBucketRateLimiter
import com.example.engine.TorrentDebridResolver
import com.example.engine.VideoExtractorEngine
import com.example.service.DownloadConditionMonitor
import com.example.service.FeedSyncWorker
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.ConnectionPool
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

class UdmApplication : Application(), Configuration.Provider {

  override val workManagerConfiguration: Configuration
    get() = Configuration.Builder().build()

  lateinit var database: UdmDatabase
    private set

  lateinit var settingsStore: SettingsDataStore
    private set

  lateinit var okHttpClient: OkHttpClient
    private set

  lateinit var cloudflareDnsResolver: CloudflareDnsResolver
    private set

  private lateinit var cloudflareDnsProxyServer: CloudflareDnsProxyServer

  @Volatile
  var cloudflareDnsActive: Boolean = false
    private set

  @Volatile
  var isWebViewProxyOverrideActive: Boolean = false
    private set

  @Volatile
  var currentAdBlockEnabled: Boolean = true
    private set

  lateinit var tokenBucketRateLimiter: TokenBucketRateLimiter
    private set

  lateinit var torrentDebridResolver: TorrentDebridResolver
    private set

  lateinit var downloadConditionMonitor: DownloadConditionMonitor
    private set

  lateinit var hlsDashEngine: HlsDashEngine
    private set

  lateinit var httpDownloadEngine: HttpDownloadEngine
    private set

  lateinit var videoExtractorEngine: VideoExtractorEngine
    private set

  lateinit var adBlockEngine: AdBlockEngine
    private set

  lateinit var searchEngine: SearchEngine
    private set

  lateinit var feedAndSubtitleEngine: FeedAndSubtitleEngine
    private set

  lateinit var debridClient: DebridClient
    private set

  lateinit var backupManager: BackupManager
    private set

  private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val mainHandler = Handler(Looper.getMainLooper())
  private val mainThreadExecutor = Executor { r ->
    if (Looper.myLooper() == Looper.getMainLooper()) r.run() else mainHandler.post(r)
  }

  override fun onCreate() {
    super.onCreate()
    ensureWebViewDirectories()
    createNotificationChannels()

    database = UdmDatabase.getInstance(this)
    settingsStore = SettingsDataStore(this)

    cloudflareDnsResolver = CloudflareDnsResolver { cloudflareDnsActive }
    cloudflareDnsProxyServer = CloudflareDnsProxyServer(cloudflareDnsResolver)

    val webViewCookieJar =
      object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
          runCatching {
            val cm = CookieManager.getInstance()
            cookies.forEach { cookie ->
              if (cookie.hostOnly || cookie.domain.equals(url.host, true) || url.host.endsWith(".${cookie.domain}")) {
                cm.setCookie(url.toString(), cookie.toString())
              }
            }
          }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> =
          runCatching {
            val raw = CookieManager.getInstance().getCookie(url.toString()).orEmpty()
            if (raw.isBlank()) return emptyList()
            raw.split(';').mapNotNull { pair ->
              val eq = pair.indexOf('=')
              if (eq <= 0) null
              else {
                val name = pair.substring(0, eq).trim()
                val value = pair.substring(eq + 1).trim()
                if (name.isEmpty()) null
                else Cookie.Builder().name(name).value(value).domain(url.host).build()
              }
            }
          }.getOrDefault(emptyList())
      }

    val okHttpDispatcher =
      Dispatcher().apply {
        maxRequests = 128
        maxRequestsPerHost = 32
      }

    okHttpClient =
      OkHttpClient.Builder()
        .dispatcher(okHttpDispatcher)
        .connectionPool(ConnectionPool(32, 5, TimeUnit.MINUTES))
        .dns(cloudflareDnsResolver)
        .cookieJar(webViewCookieJar)
        .retryOnConnectionFailure(true)
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    tokenBucketRateLimiter = TokenBucketRateLimiter()
    hlsDashEngine = HlsDashEngine(okHttpClient, tokenBucketRateLimiter)
    torrentDebridResolver = TorrentDebridResolver(this, okHttpClient)
    httpDownloadEngine =
      HttpDownloadEngine(
        context = this,
        client = okHttpClient,
        downloadDao = database.downloadDao(),
        hlsDashEngine = hlsDashEngine,
        statsDao = database.statsDao(),
        rateLimiter = tokenBucketRateLimiter,
        debridResolver = torrentDebridResolver
      )
    downloadConditionMonitor =
      DownloadConditionMonitor(this, settingsStore, database, httpDownloadEngine).apply {
        start()
      }
    videoExtractorEngine = VideoExtractorEngine(okHttpClient, hlsDashEngine)
    adBlockEngine =
      AdBlockEngine(
        client = okHttpClient,
        filterListDao = database.filterListDao(),
        siteRuleDao = database.siteRuleDao(),
        blockedPopupDao = database.blockedPopupDao(),
        filterCacheDir = File(filesDir, "filter_cache")
      )
    installServiceWorkerAdBlocker()
    searchEngine = SearchEngine(okHttpClient, database.searchSourceDao())
    feedAndSubtitleEngine =
      FeedAndSubtitleEngine(okHttpClient, database.feedDao(), database.feedItemDao())
    debridClient = DebridClient(okHttpClient)
    backupManager =
      BackupManager(
        settingsStore,
        database.bookmarkDao(),
        database.feedDao(),
        database.searchSourceDao()
      )

    appScope.launch {
      adBlockEngine.ensureDefaultFilterLists()
      searchEngine.ensureDefaultSources()
      FeedSyncWorker.schedulePeriodic(this@UdmApplication)
      launch {
        settingsStore.settingsFlow
          .map { it.cloudflareDnsEnabled }
          .distinctUntilChanged()
          .collect { enabled ->
            applyCloudflareDnsState(enabled)
          }
      }
      launch {
        settingsStore.settingsFlow
          .map { it.adBlockEnabled }
          .distinctUntilChanged()
          .collect { enabled ->
            currentAdBlockEnabled = enabled
          }
      }
      database.siteRuleDao().observeAll().collect { rules ->
        rules.forEach { adBlockEngine.updateSiteRuleInCache(it) }
      }
    }
  }

  private fun installServiceWorkerAdBlocker() {
    runCatching {
      if (!WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE) ||
        !WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST)
      ) {
        return
      }
      ServiceWorkerControllerCompat.getInstance()
        .setServiceWorkerClient(
          object : ServiceWorkerClientCompat() {
            override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
              val reqUrl = request.url?.toString() ?: return null
              val pageUrl = request.requestHeaders["Referer"] ?: request.requestHeaders["Origin"]
              val accept = request.requestHeaders["Accept"]
              if (
                adBlockEngine.shouldBlockRequest(
                  requestUrl = reqUrl,
                  pageUrl = pageUrl,
                  globalAdBlockEnabled = currentAdBlockEnabled,
                  acceptHeader = accept,
                  isMainFrame = false
                )
              ) {
                return WebResourceResponse(
                  "text/plain",
                  "utf-8",
                  200,
                  "OK",
                  mapOf(
                    "Cache-Control" to "no-store, no-cache, must-revalidate, max-age=0",
                    "Pragma" to "no-cache",
                    "Expires" to "0"
                  ),
                  ByteArrayInputStream(ByteArray(0))
                )
              }
              return null
            }
          }
        )
    }
  }

  @Synchronized
  fun applyCloudflareDnsState(enabled: Boolean) {
    cloudflareDnsActive = enabled
    if (enabled) {
      val port = runCatching { cloudflareDnsProxyServer.start() }.getOrDefault(-1)
      if (port > 0 && WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
        val proxyConfig =
          ProxyConfig.Builder()
            .addProxyRule("127.0.0.1:$port")
            .addDirect()
            .build()
        runCatching {
          ProxyController.getInstance().setProxyOverride(proxyConfig, mainThreadExecutor) {
            isWebViewProxyOverrideActive = true
          }
        }.onFailure {
          isWebViewProxyOverrideActive = false
        }
      }
    } else {
      cloudflareDnsResolver.clearCache()
      if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
        runCatching {
          ProxyController.getInstance().clearProxyOverride(mainThreadExecutor) {
            isWebViewProxyOverrideActive = false
          }
        }.onFailure {
          isWebViewProxyOverrideActive = false
        }
      } else {
        isWebViewProxyOverrideActive = false
      }
      runCatching { cloudflareDnsProxyServer.stop() }
    }
  }

  private fun ensureWebViewDirectories() {
    runCatching {
      val webViewBase = File(cacheDir, "WebView")
      File(webViewBase, "Default/HTTP Cache/Code Cache/js").mkdirs()
      File(webViewBase, "Default/HTTP Cache/Code Cache/wasm").mkdirs()
      File(webViewBase, "Default/GPUCache").mkdirs()
      File(webViewBase, "Crashpad/attachments").mkdirs()
      File(webViewBase, "Crashpad/completed").mkdirs()
      File(webViewBase, "Crashpad/pending").mkdirs()
    }
  }

  private fun createNotificationChannels() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val manager = getSystemService(NotificationManager::class.java) ?: return
      val active =
        NotificationChannel(
            CHANNEL_DOWNLOADS,
            getString(R.string.notification_channel_downloads),
            NotificationManager.IMPORTANCE_LOW
          )
          .apply { description = "Ongoing background file and media transfers" }
      val completed =
        NotificationChannel(
            CHANNEL_COMPLETED,
            getString(R.string.notification_channel_completed),
            NotificationManager.IMPORTANCE_DEFAULT
          )
          .apply { description = "Completed download notifications" }
      manager.createNotificationChannel(active)
      manager.createNotificationChannel(completed)
    }
  }

  companion object {
    const val CHANNEL_DOWNLOADS = "udm_downloads_active"
    const val CHANNEL_COMPLETED = "udm_downloads_completed"
  }
}
