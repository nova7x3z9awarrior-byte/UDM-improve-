package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.data.FilterListDao
import com.example.data.FilterListEntity
import com.example.data.SiteRuleDao
import com.example.data.SiteRuleEntity
import com.example.data.UserScriptEntity
import com.example.data.UdmSettings
import com.example.engine.AdBlockEngine
import com.example.engine.CloudflareDnsProxyServer
import com.example.engine.CloudflareDnsResolver
import com.example.engine.DetectedMediaItem
import com.example.engine.FormatUtils
import com.example.engine.MediaSniffer
import com.example.viewmodel.DetectionSessionStatus
import com.example.viewmodel.UdmViewModel
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UdmBrowserPrivacyAndMediaTest {

  private fun stubAdBlockEngine(): AdBlockEngine {
    val filterDao =
      object : FilterListDao {
        override fun observeAll(): Flow<List<FilterListEntity>> = emptyFlow()
        override suspend fun getAllOnce(): List<FilterListEntity> = emptyList()
        override suspend fun upsertAll(items: List<FilterListEntity>) {}
        override suspend fun upsert(item: FilterListEntity) {}
        override suspend fun deleteCustom(id: String) {}
      }
    val siteDao =
      object : SiteRuleDao {
        override fun observeAll(): Flow<List<SiteRuleEntity>> = emptyFlow()
        override suspend fun getAllOnce(): List<SiteRuleEntity> = emptyList()
        override suspend fun getForHost(host: String): SiteRuleEntity? = null
        override suspend fun upsert(rule: SiteRuleEntity) {}
        override suspend fun deleteByHost(host: String) {}
      }
    return AdBlockEngine(OkHttpClient(), filterDao, siteDao)
  }

  @Test
  fun trackingParameterStripping_removesTrackersWhilePreservingAuthAndVideoParams() {
    val engine = stubAdBlockEngine()

    val tracked = "https://news.example.com/article?id=99&utm_source=twitter&utm_medium=social&fbclid=IwAR123&gclid=xyz#section2"
    val stripped = engine.stripTrackingParameters(tracked, enabled = true)
    assertEquals("https://news.example.com/article?id=99#section2", stripped)

    // Preserve OAuth / signed download parameters
    val authUrl = "https://accounts.google.com/o/oauth2/auth?code=abc&state=xyz&utm_source=keep"
    assertEquals(authUrl, engine.stripTrackingParameters(authUrl, enabled = true))

    val signedMedia = "https://cdn.example.com/video.mp4?token=tok123&sig=hash456&utm_campaign=ref"
    assertEquals(
      "https://cdn.example.com/video.mp4?token=tok123&sig=hash456",
      engine.stripTrackingParameters(signedMedia, enabled = true)
    )

    // Respect disabled setting
    assertEquals(tracked, engine.stripTrackingParameters(tracked, enabled = false))
  }

  @Test
  fun gpcSignals_produceHeaderAndNavigatorScriptOnlyWhenEnabled() {
    val engine = stubAdBlockEngine()

    assertEquals(mapOf("Sec-GPC" to "1"), engine.gpcRequestHeaders(true))
    assertTrue(engine.gpcRequestHeaders(false).isEmpty())

    val js = engine.buildGpcScript(true)
    assertTrue(js.contains("globalPrivacyControl"))
    assertEquals("", engine.buildGpcScript(false))
  }

  @Test
  fun httpsFirst_upgradesPublicHttpAndFallsBackAfterFailure() {
    val engine = stubAdBlockEngine()

    assertEquals(
      "https://example.org/watch?v=1",
      engine.upgradeHttpToHttpsIfEligible("http://example.org/watch?v=1", httpsFirst = true)
    )
    assertEquals(
      "http://example.org/watch?v=1",
      engine.upgradeHttpToHttpsIfEligible("http://example.org/watch?v=1", httpsFirst = false)
    )
    assertEquals(
      "http://localhost:8080/test",
      engine.upgradeHttpToHttpsIfEligible("http://localhost:8080/test", httpsFirst = true)
    )
    assertEquals(
      "http://192.168.1.10/media.mp4",
      engine.upgradeHttpToHttpsIfEligible("http://192.168.1.10/media.mp4", httpsFirst = true)
    )

    engine.markHttpsFailed("http://example.org/watch?v=1")
    assertTrue(engine.isHttpsFailedHost("example.org"))
    assertEquals(
      "http://example.org/watch?v=1",
      engine.upgradeHttpToHttpsIfEligible("http://example.org/watch?v=1", httpsFirst = true)
    )

    engine.clearHttpsFailure("example.org")
    assertEquals(
      "https://example.org/watch?v=1",
      engine.upgradeHttpToHttpsIfEligible("http://example.org/watch?v=1", httpsFirst = true)
    )
  }

  @Test
  fun userScripts_validateAndInjectOnlyApprovedEnabledMatchingScripts() {
    assertFalse(AdBlockEngine.validateUserScript("", "https://example.com/*", "console.log(1);").isValid)
    assertFalse(AdBlockEngine.validateUserScript("Global", "*://*/*", "console.log(1);").isValid)
    assertFalse(AdBlockEngine.validateUserScript("BadHost", "https://notadomain/*", "console.log(1);").isValid)
    assertFalse(AdBlockEngine.validateUserScript("EmptyCode", "https://example.com/*", "   ").isValid)
    assertTrue(AdBlockEngine.validateUserScript("Player Fix", "https://*.example.com/watch*", "document.title='ok';").isValid)

    val engine = stubAdBlockEngine()
    val scripts =
      listOf(
        UserScriptEntity(
          id = 1L,
          name = "Approved Match",
          matchPattern = "https://*.example.com/watch*",
          scriptCode = "window.__approvedHit = true;",
          enabled = true,
          approvedByUser = true
        ),
        UserScriptEntity(
          id = 2L,
          name = "Unapproved Match",
          matchPattern = "https://*.example.com/*",
          scriptCode = "window.__unapprovedHit = true;",
          enabled = true,
          approvedByUser = false
        ),
        UserScriptEntity(
          id = 3L,
          name = "Disabled Approved",
          matchPattern = "https://*.example.com/*",
          scriptCode = "window.__disabledHit = true;",
          enabled = false,
          approvedByUser = true
        ),
        UserScriptEntity(
          id = 4L,
          name = "Other Domain",
          matchPattern = "https://other.org/*",
          scriptCode = "window.__otherDomainHit = true;",
          enabled = true,
          approvedByUser = true
        )
      )

    val injected = engine.buildUserScriptsInjectionJs(scripts, "https://video.example.com/watch?id=5")
    assertTrue(injected.contains("__approvedHit"))
    assertFalse(injected.contains("__unapprovedHit"))
    assertFalse(injected.contains("__disabledHit"))
    assertFalse(injected.contains("__otherDomainHit"))
    assertTrue(injected.contains("__udmUserScriptsRan"))
  }

  @Test
  fun serverSessionIsolation_replacesOldStreamsAndRejectsStaleAsyncCallbacks() {
    val app = ApplicationProvider.getApplicationContext<UdmApplication>()
    val vm = UdmViewModel(app)

    val tab1 = vm.browserTabs.value.first().id
    vm.newBrowserTab(url = "https://other.example.com/video", switchToTab = false)
    val tab2 = vm.browserTabs.value[1].id

    // Server 1 active session on tab 1
    val s1 = vm.switchDetectionServerSession(tab1, "server_1", "https://stream.example.com/v/1")
    val stream1a =
      DetectedMediaItem(
        url = "https://cdn1.example.com/s1/1080p.m3u8",
        title = "s1_1080p.m3u8",
        mimeType = "application/x-mpegURL",
        extension = "m3u8",
        isStream = true
      )
    val stream1b =
      DetectedMediaItem(
        url = "https://cdn1.example.com/s1/720p.m3u8",
        title = "s1_720p.m3u8",
        mimeType = "application/x-mpegURL",
        extension = "m3u8",
        isStream = true
      )
    vm.recordDetectedMedia(tab1, stream1a, expectedSessionId = s1)
    vm.recordDetectedMedia(tab1, stream1b, expectedSessionId = s1)
    assertEquals(2, vm.browserTabs.value.first { it.id == tab1 }.detectedMedia.size)

    // Switch to Server 2 -> clears Server 1 streams immediately
    val s2 = vm.switchDetectionServerSession(tab1, "server_2", "https://stream.example.com/v/1")
    assertEquals(s2, vm.browserTabs.value.first { it.id == tab1 }.activeDetectionSession.sessionId)
    assertEquals(DetectionSessionStatus.ACTIVE, vm.browserTabs.value.first { it.id == tab1 }.activeDetectionSession.status)
    assertTrue(vm.browserTabs.value.first { it.id == tab1 }.detectedMedia.isEmpty())

    // Late/stale callback from s1 MUST be ignored
    vm.recordDetectedMedia(
      tab1,
      stream1a.copy(url = "https://cdn1.example.com/s1/480p.m3u8"),
      expectedSessionId = s1
    )
    assertTrue(vm.browserTabs.value.first { it.id == tab1 }.detectedMedia.isEmpty())

    // Server 2 stream appears cleanly; tab 2 remains completely isolated
    val stream2 =
      DetectedMediaItem(
        url = "https://cdn2.example.com/s2/master.mp4",
        title = "s2_master.mp4",
        mimeType = "video/mp4",
        extension = "mp4"
      )
    vm.recordDetectedMedia(tab1, stream2, expectedSessionId = s2)
    vm.recordDetectedMedia(
      tab2,
      stream2.copy(url = "https://tab2.example.com/only_tab2.mp4", title = "tab2.mp4")
    )

    val tab1Streams = vm.browserTabs.value.first { it.id == tab1 }.detectedMedia
    val tab2Streams = vm.browserTabs.value.first { it.id == tab2 }.detectedMedia
    assertEquals(listOf("https://cdn2.example.com/s2/master.mp4"), tab1Streams.map { it.url })
    assertEquals(listOf("https://tab2.example.com/only_tab2.mp4"), tab2Streams.map { it.url })

    // Dismiss & Clear helpers work per session
    vm.dismissDetectedMedia(tab1, stream2.url)
    assertTrue(vm.browserTabs.value.first { it.id == tab1 }.detectedMedia.isEmpty())
    vm.recordDetectedMedia(tab1, stream2, expectedSessionId = s2)
    assertEquals(1, vm.browserTabs.value.first { it.id == tab1 }.detectedMedia.size)
    vm.clearDetectedMedia(tab1)
    assertTrue(vm.browserTabs.value.first { it.id == tab1 }.detectedMedia.isEmpty())
  }

  @Test
  fun mediaSniffer_hidesUnder1MbByDefaultAndRespectsCustomThresholds() {
    val defaults = UdmSettings()
    assertTrue(defaults.hideSmallDetectedFiles)
    assertEquals(1024, defaults.minDetectedMediaSizeKb)
    assertFalse(defaults.cloudflareDnsEnabled)
    assertEquals("1 MB", FormatUtils.formatMinSizeKb(1024))
    assertEquals("512 KB", FormatUtils.formatMinSizeKb(512))

    val smallVideo =
      DetectedMediaItem(
        url = "https://cdn.example.com/preview.mp4",
        title = "preview.mp4",
        mimeType = "video/mp4",
        extension = "mp4",
        sizeBytes = 900_000L // < 1 MB
      )
    val mediumVideo =
      DetectedMediaItem(
        url = "https://cdn.example.com/clip.mp4",
        title = "clip.mp4",
        mimeType = "video/mp4",
        extension = "mp4",
        sizeBytes = 3_000_000L // ~2.9 MB
      )
    val hlsStream =
      DetectedMediaItem(
        url = "https://cdn.example.com/master.m3u8",
        title = "master.m3u8",
        mimeType = "application/x-mpegURL",
        extension = "m3u8",
        isStream = true
      )

    assertTrue(MediaSniffer.isSmallMediaItem(smallVideo))
    assertFalse(MediaSniffer.isSmallMediaItem(mediumVideo))
    assertFalse(MediaSniffer.isSmallMediaItem(hlsStream))

    // Custom 5 MB threshold hides both 900 KB and 3 MB videos
    val fiveMbBytes = 5120L * 1024L
    assertTrue(MediaSniffer.isSmallMediaItem(smallVideo, fiveMbBytes))
    assertTrue(MediaSniffer.isSmallMediaItem(mediumVideo, fiveMbBytes))
    assertFalse(MediaSniffer.isSmallMediaItem(hlsStream, fiveMbBytes))
  }

  @Test
  fun cloudflareDnsResolver_parsesDohJsonAndProxyConnectTunnelsCleanly() {
    val sampleJson = """
      {
        "Status": 0,
        "Answer": [
          {"name": "example.com", "type": 28, "TTL": 180, "data": "2606:2800:220:1:248:1893:25c8:1946"},
          {"name": "example.com", "type": 1, "TTL": 120, "data": "93.184.216.34"}
        ]
      }
    """.trimIndent()
    val parsed = CloudflareDnsResolver.parseDohJsonResponse(sampleJson)
    assertTrue(parsed != null)
    assertEquals("93.184.216.34", parsed!!.first.first().hostAddress)
    assertEquals(120L, parsed.second)

    val resolver = CloudflareDnsResolver { true }
    val proxy = CloudflareDnsProxyServer(resolver)
    val echoServer = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
    try {
      val echoThread =
        Thread {
          runCatching {
            echoServer.accept().use { s ->
              val reader = BufferedReader(InputStreamReader(s.getInputStream()))
              val line = reader.readLine()
              s.getOutputStream().write(("ECHO:$line\n").toByteArray())
              s.getOutputStream().flush()
            }
          }
        }.apply { isDaemon = true; start() }

      val proxyPort = proxy.start()
      assertTrue(proxy.isRunning() && proxyPort > 0)

      Socket("127.0.0.1", proxyPort).use { client ->
        client.soTimeout = 3000
        val out = client.getOutputStream()
        out.write("CONNECT 127.0.0.1:${echoServer.localPort} HTTP/1.1\r\nHost: 127.0.0.1:${echoServer.localPort}\r\n\r\n".toByteArray())
        out.flush()
        val reader = BufferedReader(InputStreamReader(client.getInputStream()))
        val statusLine = reader.readLine().orEmpty()
        assertTrue(statusLine.contains("200"))
        while (true) {
          val h = reader.readLine() ?: break
          if (h.isEmpty()) break
        }
        out.write("hello_cf\n".toByteArray())
        out.flush()
        val echoed = reader.readLine()
        assertEquals("ECHO:hello_cf", echoed)
      }
      echoThread.join(1500)
    } finally {
      proxy.stop()
      runCatching { echoServer.close() }
    }
  }

  @Test
  fun mediaDetection_samePathQueryChangePreservesBaseUrlAndSiteDesktopPersists() = kotlinx.coroutines.runBlocking {
    assertEquals(
      com.example.ui.browser.normalizeSessionPageBaseUrl("https://video.example.com/watch?v=abc&t=12"),
      com.example.ui.browser.normalizeSessionPageBaseUrl("https://video.example.com/watch?v=abc&t=99#player")
    )

    val app = ApplicationProvider.getApplicationContext<UdmApplication>()
    val vm = UdmViewModel(app)
    vm.setSiteDesktopMode("desktop.example.com", true)
    kotlinx.coroutines.delay(150)
    assertTrue(vm.resolveDesktopModeForHost("https://desktop.example.com/watch", fallback = false))
    vm.setSiteDesktopMode("desktop.example.com", false)
    kotlinx.coroutines.delay(150)
    assertFalse(vm.resolveDesktopModeForHost("https://desktop.example.com/watch", fallback = true))
  }
}
