package com.example

import android.content.Context
import android.os.Environment
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.DownloadEntity
import com.example.data.TransferKind
import com.example.data.TransferStatus
import com.example.data.UdmDatabase
import com.example.data.UdmSettings
import com.example.engine.DebridResolveResult
import com.example.engine.HlsDashEngine
import com.example.engine.HttpDownloadEngine
import com.example.engine.TorrentDebridResolver
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UdmDownloadEngineTest {

  private lateinit var context: Context
  private lateinit var db: UdmDatabase
  private lateinit var client: OkHttpClient
  private lateinit var engine: HttpDownloadEngine
  private var activeServer: MockHttpRangeServer? = null

  private val defaultTestSettings =
    UdmSettings(
      partsCount = 1,
      retryDelayMinutes = 0,
      sortByTypeSubfolders = false,
      storageTreeUri = ""
    )

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db =
      Room.inMemoryDatabaseBuilder(context, UdmDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    client =
      OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()
    engine = HttpDownloadEngine(context, client, db.downloadDao(), HlsDashEngine(client), db.statsDao())

    val dlRoot = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, "UDM")
    dlRoot.mkdirs()
    dlRoot.listFiles()?.forEach { it.deleteRecursively() }
    engine.publicUdmRootDir().listFiles()?.forEach { it.deleteRecursively() }
    ShadowStatFs.registerStats(dlRoot.absolutePath, 1_000_000, 1_000_000, 1_000_000)
  }

  @After
  fun tearDown() {
    activeServer?.close()
    activeServer = null
    db.close()
    engine.baseDownloadDir().listFiles()?.forEach { it.deleteRecursively() }
    engine.publicUdmRootDir().listFiles()?.forEach { it.deleteRecursively() }
    ShadowStatFs.reset()
  }

  private fun deterministicPayload(size: Int, seedByte: Int = 37): ByteArray =
    ByteArray(size) { i -> ((i * 131 + seedByte) and 0xFF).toByte() }

  private suspend fun awaitStatus(
    id: String,
    timeoutMs: Long = 8_000L,
    predicate: (DownloadEntity) -> Boolean
  ): DownloadEntity =
    withTimeout(timeoutMs) {
      while (true) {
        val cur = db.downloadDao().getById(id)
        if (cur != null && predicate(cur)) return@withTimeout cur
        delay(25)
      }
      @Suppress("UNREACHABLE_CODE")
      error("Unreachable")
    }

  @Test
  fun freshHttpDownload_completesWithExactBytes() = runBlocking {
    val payload = deterministicPayload(96 * 1024)
    val server = MockHttpRangeServer { req ->
      MockResponse(
        status = 200,
        headers = mapOf(
          "Content-Length" to payload.size.toString(),
          "Content-Type" to "application/octet-stream",
          "Accept-Ranges" to "bytes",
          "ETag" to "\"v1\""
        ),
        body = if (req.method == "HEAD") ByteArray(0) else payload
      )
    }
    activeServer = server

    val entity =
      DownloadEntity(
        id = "dl_fresh",
        title = "fresh.bin",
        url = server.url("/fresh.bin"),
        kind = TransferKind.DIRECT,
        partsCount = 1
      )
    engine.enqueueAndStart(entity, defaultTestSettings)

    val done = awaitStatus("dl_fresh") { it.status == TransferStatus.FINISHED }
    val outFile = File(done.filePath)
    assertTrue(outFile.exists())
    assertArrayEquals(payload, outFile.readBytes())
    assertFalse(File("${done.filePath}.udmpart").exists())
  }

  @Test
  fun pauseAndResume_usesHttp206AndPreservesBytes() = runBlocking {
    val payload = deterministicPayload(128 * 1024, seedByte = 11)
    val firstChunkSent = AtomicBoolean(false)
    val sawRangeHeader = AtomicReference<String?>(null)

    val server = MockHttpRangeServer { req ->
      when {
        req.method == "HEAD" -> {
          MockResponse(
            status = 200,
            headers = mapOf(
              "Content-Length" to payload.size.toString(),
              "Accept-Ranges" to "bytes",
              "ETag" to "\"etag-resume\"",
              "Content-Type" to "application/octet-stream"
            ),
            body = ByteArray(0)
          )
        }
        req.headers["range"] != null -> {
          val range = req.headers["range"]!!
          sawRangeHeader.set(range)
          val start = range.removePrefix("bytes=").substringBefore('-').toInt()
          val slice = payload.copyOfRange(start, payload.size)
          MockResponse(
            status = 206,
            headers = mapOf(
              "Content-Length" to slice.size.toString(),
              "Content-Range" to "bytes $start-${payload.size - 1}/${payload.size}",
              "Accept-Ranges" to "bytes",
              "ETag" to "\"etag-resume\""
            ),
            body = slice
          )
        }
        else -> {
          // Stream first 24 KB slowly so test deterministically pauses mid-transfer
          MockResponse(
            status = 200,
            headers = mapOf(
              "Content-Length" to payload.size.toString(),
              "Accept-Ranges" to "bytes",
              "ETag" to "\"etag-resume\""
            ),
            body = payload,
            throttleAfterBytes = 24 * 1024,
            throttleDelayMs = 45,
            onThresholdReached = { firstChunkSent.set(true) }
          )
        }
      }
    }
    activeServer = server

    val entity =
      DownloadEntity(
        id = "dl_pause_resume",
        title = "resumable.bin",
        url = server.url("/resumable.bin"),
        kind = TransferKind.DIRECT,
        partsCount = 1
      )
    engine.enqueueAndStart(entity, defaultTestSettings)

    withTimeout(5_000L) {
      while (!firstChunkSent.get()) delay(15)
    }
    engine.pause("dl_pause_resume")

    val paused = awaitStatus("dl_pause_resume") { it.status == TransferStatus.PAUSED }
    val partFile = File("${paused.filePath}.udmpart")
    assertTrue("Partial file must remain on disk while paused", partFile.exists() && partFile.length() > 0L)

    engine.startOrResume(paused, defaultTestSettings)
    val finished = awaitStatus("dl_pause_resume") { it.status == TransferStatus.FINISHED }

    assertNotNull("Resume must send Range header", sawRangeHeader.get())
    assertTrue(sawRangeHeader.get()!!.startsWith("bytes="))
    assertArrayEquals(payload, File(finished.filePath).readBytes())
  }

  @Test
  fun simulatedProcessRestart_resumesFromPersistedPartialFile() = runBlocking {
    val payload = deterministicPayload(64 * 1024, seedByte = 77)
    val prefixLen = 20_000
    val seenRange = AtomicReference<String?>(null)

    val server = MockHttpRangeServer { req ->
      if (req.method == "HEAD") {
        MockResponse(
          status = 200,
          headers = mapOf(
            "Content-Length" to payload.size.toString(),
            "Accept-Ranges" to "bytes",
            "ETag" to "\"persisted-v1\""
          ),
          body = ByteArray(0)
        )
      } else {
        val range = req.headers["range"]
        seenRange.set(range)
        val start = range?.removePrefix("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
        val slice = payload.copyOfRange(start, payload.size)
        MockResponse(
          status = if (range != null) 206 else 200,
          headers = buildMap {
            put("Content-Length", slice.size.toString())
            if (range != null) put("Content-Range", "bytes $start-${payload.size - 1}/${payload.size}")
            put("ETag", "\"persisted-v1\"")
          },
          body = slice
        )
      }
    }
    activeServer = server

    val targetFile = File(engine.baseDownloadDir(), "restarted.bin")
    val partFile = File("${targetFile.absolutePath}.udmpart")
    partFile.writeBytes(payload.copyOfRange(0, prefixLen))

    val persisted =
      DownloadEntity(
        id = "dl_restart",
        title = "restarted.bin",
        url = server.url("/restarted.bin"),
        originalUrl = server.url("/restarted.bin"),
        filePath = targetFile.absolutePath,
        totalBytes = payload.size.toLong(),
        downloadedBytes = prefixLen.toLong(),
        supportsRange = true,
        eTag = "\"persisted-v1\"",
        status = TransferStatus.PAUSED,
        partsCount = 1
      )
    db.downloadDao().upsert(persisted)

    // New engine instance simulating fresh app process start
    val restartedEngine =
      HttpDownloadEngine(context, client, db.downloadDao(), HlsDashEngine(client), db.statsDao())
    restartedEngine.startOrResume(persisted, defaultTestSettings)

    val finished = awaitStatus("dl_restart") { it.status == TransferStatus.FINISHED }
    assertEquals("bytes=$prefixLen-", seenRange.get())
    assertArrayEquals(payload, File(finished.filePath).readBytes())
  }

  @Test
  fun resumeWhenServerReturnsHttp200InsteadOf206_overwritesCleanlyFromZero() = runBlocking {
    val payload = deterministicPayload(48 * 1024, seedByte = 5)
    val server = MockHttpRangeServer { req ->
      if (req.method == "HEAD") {
        MockResponse(
          status = 200,
          headers = mapOf(
            "Content-Length" to payload.size.toString(),
            "Accept-Ranges" to "bytes",
            "ETag" to "\"same-etag\""
          ),
          body = ByteArray(0)
        )
      } else {
        // Server ignores Range header and returns full HTTP 200
        MockResponse(
          status = 200,
          headers = mapOf(
            "Content-Length" to payload.size.toString(),
            "ETag" to "\"same-etag\""
          ),
          body = payload
        )
      }
    }
    activeServer = server

    val targetFile = File(engine.baseDownloadDir(), "fallback200.bin")
    File("${targetFile.absolutePath}.udmpart").writeBytes(ByteArray(12_345) { 0x55 })

    val item =
      DownloadEntity(
        id = "dl_http200_reset",
        title = "fallback200.bin",
        url = server.url("/fallback200.bin"),
        filePath = targetFile.absolutePath,
        totalBytes = payload.size.toLong(),
        downloadedBytes = 12_345L,
        supportsRange = true,
        eTag = "\"same-etag\"",
        status = TransferStatus.PAUSED,
        partsCount = 1
      )
    db.downloadDao().upsert(item)
    engine.startOrResume(item, defaultTestSettings)

    val done = awaitStatus("dl_http200_reset") { it.status == TransferStatus.FINISHED }
    assertEquals(payload.size.toLong(), done.downloadedBytes)
    assertArrayEquals(payload, File(done.filePath).readBytes())
  }

  @Test
  fun resumeWithStaleOversizedPartial_handlesHttp416ResetAndCompletes() = runBlocking {
    val payload = deterministicPayload(16 * 1024, seedByte = 99)
    val server = MockHttpRangeServer { req ->
      when {
        req.method == "HEAD" -> {
          MockResponse(
            status = 200,
            headers = mapOf(
              "Content-Length" to payload.size.toString(),
              "Accept-Ranges" to "bytes"
            ),
            body = ByteArray(0)
          )
        }
        req.headers["range"] != null -> {
          MockResponse(
            status = 416,
            headers = mapOf("Content-Range" to "bytes */${payload.size}"),
            body = ByteArray(0)
          )
        }
        else -> {
          MockResponse(
            status = 200,
            headers = mapOf("Content-Length" to payload.size.toString()),
            body = payload
          )
        }
      }
    }
    activeServer = server

    val targetFile = File(engine.baseDownloadDir(), "stale416.bin")
    // Oversized partial file relative to server payload -> triggers 416 reset + single retry from 0
    File("${targetFile.absolutePath}.udmpart").writeBytes(ByteArray(payload.size + 4096) { 0x11 })

    val item =
      DownloadEntity(
        id = "dl_416_stale",
        title = "stale416.bin",
        url = server.url("/stale416.bin"),
        filePath = targetFile.absolutePath,
        totalBytes = payload.size.toLong(),
        downloadedBytes = (payload.size + 4096).toLong(),
        supportsRange = true,
        status = TransferStatus.PAUSED,
        partsCount = 1
      )
    db.downloadDao().upsert(item)
    engine.startOrResume(item, defaultTestSettings)

    val done = awaitStatus("dl_416_stale") { it.status == TransferStatus.FINISHED }
    assertArrayEquals(payload, File(done.filePath).readBytes())
  }

  @Test
  fun resumeWhenETagChanges_discardsOldPartialAndDownloadsNewVersion() = runBlocking {
    val newPayload = deterministicPayload(24 * 1024, seedByte = 88)
    val sawRangeOnGet = AtomicBoolean(false)

    val server = MockHttpRangeServer { req ->
      if (req.method == "HEAD") {
        MockResponse(
          status = 200,
          headers = mapOf(
            "Content-Length" to newPayload.size.toString(),
            "Accept-Ranges" to "bytes",
            "ETag" to "\"v2-new\""
          ),
          body = ByteArray(0)
        )
      } else {
        if (req.headers["range"] != null) sawRangeOnGet.set(true)
        MockResponse(
          status = 200,
          headers = mapOf(
            "Content-Length" to newPayload.size.toString(),
            "ETag" to "\"v2-new\""
          ),
          body = newPayload
        )
      }
    }
    activeServer = server

    val targetFile = File(engine.baseDownloadDir(), "etag_changed.bin")
    File("${targetFile.absolutePath}.udmpart").writeBytes(ByteArray(8192) { 0x7F })

    val item =
      DownloadEntity(
        id = "dl_etag_change",
        title = "etag_changed.bin",
        url = server.url("/etag_changed.bin"),
        filePath = targetFile.absolutePath,
        totalBytes = newPayload.size.toLong(),
        downloadedBytes = 8192L,
        supportsRange = true,
        eTag = "\"v1-old\"",
        status = TransferStatus.PAUSED,
        partsCount = 1
      )
    db.downloadDao().upsert(item)
    engine.startOrResume(item, defaultTestSettings)

    val done = awaitStatus("dl_etag_change") { it.status == TransferStatus.FINISHED }
    assertFalse("Changed ETag should reset from byte 0 rather than sending Range", sawRangeOnGet.get())
    assertArrayEquals(newPayload, File(done.filePath).readBytes())
  }

  @Test
  fun probeHeadUnknownLengthWithAcceptRanges_reportsSupportsRangeTrue() {
    val server = MockHttpRangeServer { req ->
      if (req.method == "HEAD") {
        MockResponse(
          status = 200,
          headers = mapOf("Accept-Ranges" to "bytes", "Content-Type" to "video/mp4"),
          body = ByteArray(0),
          omitContentLengthOnHead = true
        )
      } else {
        MockResponse(status = 200, headers = mapOf("Content-Length" to "4"), body = "abcd".toByteArray())
      }
    }
    activeServer = server

    val probe = engine.probeUrl(server.url("/stream.mp4"))
    assertTrue(probe.isAccessible)
    assertEquals(-1L, probe.totalBytes)
    assertTrue(probe.supportsRange)
  }

  @Test
  fun http503AndCancelAndRemove_handlesErrorAndDeletesFiles() = runBlocking {
    val getAttempts = AtomicInteger(0)
    val server = MockHttpRangeServer { req ->
      if (req.method == "HEAD") {
        MockResponse(
          status = 200,
          headers = mapOf("Content-Length" to "1024", "Accept-Ranges" to "bytes"),
          body = ByteArray(0)
        )
      } else {
        getAttempts.incrementAndGet()
        MockResponse(status = 503, headers = mapOf("Content-Length" to "0"), body = ByteArray(0))
      }
    }
    activeServer = server

    val targetFile = File(engine.baseDownloadDir(), "failing.bin")
    val partFile = File("${targetFile.absolutePath}.udmpart")
    partFile.writeBytes(ByteArray(100))

    val entity =
      DownloadEntity(
        id = "dl_503",
        title = "failing.bin",
        url = server.url("/failing.bin"),
        filePath = targetFile.absolutePath,
        partsCount = 1
      )
    engine.enqueueAndStart(entity, defaultTestSettings)

    val errored = awaitStatus("dl_503") { it.status == TransferStatus.ERROR }
    assertEquals(1, getAttempts.get())
    assertTrue(errored.errorMessage.contains("503"))

    engine.cancelAndRemove(errored, deleteFile = true)
    withTimeout(4_000L) {
      while (db.downloadDao().getById("dl_503") != null) delay(20)
    }
    assertFalse(partFile.exists())
    assertFalse(targetFile.exists())
  }

  @Test
  fun categorySubfoldersEnabled_routesCompletedFilesToPublicUdmSubfolders() = runBlocking {
    val payload = deterministicPayload(4096, seedByte = 21)
    val server = MockHttpRangeServer { req ->
      val mime =
        when {
          req.path.endsWith(".jpg") -> "image/jpeg"
          req.path.endsWith(".zip") -> "application/zip"
          else -> "application/octet-stream"
        }
      MockResponse(
        status = 200,
        headers = mapOf(
          "Content-Length" to payload.size.toString(),
          "Content-Type" to mime
        ),
        body = if (req.method == "HEAD") ByteArray(0) else payload
      )
    }
    activeServer = server

    val sortedSettings = UdmSettings(partsCount = 1, retryDelayMinutes = 0, sortByTypeSubfolders = true)
    val imgEntity =
      DownloadEntity(
        id = "dl_cat_img",
        title = "poster.jpg",
        url = server.url("/poster.jpg"),
        mimeType = "image/jpeg",
        kind = TransferKind.DIRECT,
        partsCount = 1
      )
    val zipEntity =
      DownloadEntity(
        id = "dl_cat_zip",
        title = "bundle.zip",
        url = server.url("/bundle.zip"),
        mimeType = "application/zip",
        kind = TransferKind.DIRECT,
        partsCount = 1
      )

    engine.enqueueAndStart(imgEntity, sortedSettings)
    engine.enqueueAndStart(zipEntity, sortedSettings)

    val imgDone = awaitStatus("dl_cat_img") { it.status == TransferStatus.FINISHED }
    val zipDone = awaitStatus("dl_cat_zip") { it.status == TransferStatus.FINISHED }

    assertTrue("Image path should land inside UDM/Images: ${imgDone.filePath}", imgDone.filePath.contains("/UDM/Images/"))
    assertTrue("Compressed path should land inside UDM/Compressed: ${zipDone.filePath}", zipDone.filePath.contains("/UDM/Compressed/"))
    assertTrue(File(imgDone.filePath).exists())
    assertTrue(File(zipDone.filePath).exists())
    assertArrayEquals(payload, File(imgDone.filePath).readBytes())
    assertArrayEquals(payload, File(zipDone.filePath).readBytes())
  }

  @Test
  fun http429RetryAfter_recoversAutomaticallyOnSubsequent200() = runBlocking {
    val payload = deterministicPayload(4096, seedByte = 77)
    val getAttempts = AtomicInteger(0)
    val server = MockHttpRangeServer { req ->
      if (req.method == "HEAD") {
        MockResponse(
          status = 200,
          headers = mapOf("Content-Length" to payload.size.toString(), "Accept-Ranges" to "bytes"),
          body = ByteArray(0)
        )
      } else {
        val attempt = getAttempts.incrementAndGet()
        if (attempt == 1) {
          MockResponse(
            status = 429,
            headers = mapOf("Retry-After" to "1", "Content-Length" to "0"),
            body = ByteArray(0)
          )
        } else {
          MockResponse(
            status = 200,
            headers = mapOf("Content-Length" to payload.size.toString()),
            body = payload
          )
        }
      }
    }
    activeServer = server

    val targetFile = File(engine.baseDownloadDir(), "ratelimited.bin")
    val entity =
      DownloadEntity(
        id = "dl_429_recover",
        title = "ratelimited.bin",
        url = server.url("/ratelimited.bin"),
        filePath = targetFile.absolutePath,
        partsCount = 1
      )
    engine.enqueueAndStart(entity, defaultTestSettings)

    val done = awaitStatus("dl_429_recover") { it.status == TransferStatus.FINISHED }
    assertEquals(2, getAttempts.get())
    assertArrayEquals(payload, File(done.filePath).readBytes())
  }

  @Test
  fun torrentDebridResolver_requiresKeysAndResolvesRealDebridMagnet() = runBlocking {
    val resolverNoAuth = TorrentDebridResolver(context = context, client = client)
    val missingRes =
      resolverNoAuth.resolveMagnetOrTorrent(
        magnetOrUrl = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Sample",
        infoHash = "0123456789abcdef0123456789abcdef01234567",
        settings = UdmSettings()
      )
    assertTrue(missingRes is DebridResolveResult.Failure)
    assertFalse((missingRes as DebridResolveResult.Failure).retryable)

    val server = MockHttpRangeServer { req ->
      when {
        req.path == "/rest/1.0/torrents/addMagnet" ->
          MockResponse(
            status = 200,
            headers = mapOf("Content-Type" to "application/json"),
            body = """{"id":"rd_tor_42"}""".toByteArray()
          )
        req.path == "/rest/1.0/torrents/info/rd_tor_42" ->
          MockResponse(
            status = 200,
            headers = mapOf("Content-Type" to "application/json"),
            body =
              """
              {
                "id": "rd_tor_42",
                "status": "downloaded",
                "progress": 100,
                "files": [{"id": 1, "path": "/Sample.mkv"}],
                "links": ["https://real-debrid.com/d/RESTRICTED123"]
              }
              """.trimIndent().toByteArray()
          )
        req.path == "/rest/1.0/torrents/selectFiles/rd_tor_42" ->
          MockResponse(status = 204, body = ByteArray(0))
        req.path == "/rest/1.0/unrestrict/link" ->
          MockResponse(
            status = 200,
            headers = mapOf("Content-Type" to "application/json"),
            body =
              """
              {
                "download": "https://cdn.real-debrid.example/Sample.mkv",
                "filename": "Sample.mkv",
                "filesize": 1048576,
                "mimeType": "video/x-matroska"
              }
              """.trimIndent().toByteArray()
          )
        else -> MockResponse(status = 404, body = ByteArray(0))
      }
    }
    activeServer = server

    val resolver =
      TorrentDebridResolver(
        context = context,
        client = client,
        realDebridBaseUrl = server.url("/rest/1.0"),
        decryptToken = { raw -> raw }
      )
    val resolved =
      resolver.resolveMagnetOrTorrent(
        magnetOrUrl = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Sample",
        infoHash = "0123456789abcdef0123456789abcdef01234567",
        selectedFilePaths = setOf("Sample.mkv"),
        settings = UdmSettings(realDebridTokenEnc = "test_rd_token")
      )
    assertTrue(resolved is DebridResolveResult.Success)
    val downloads = (resolved as DebridResolveResult.Success).downloads
    assertEquals(1, downloads.size)
    assertEquals("Real-Debrid", downloads[0].provider)
    assertEquals("https://cdn.real-debrid.example/Sample.mkv", downloads[0].directUrl)
    assertEquals("Sample.mkv", downloads[0].fileName)
    assertEquals(1048576L, downloads[0].fileSize)
  }

  @Test
  fun concurrentSameNameDownloads_neverShareStagingOrMixFileBytes() = runBlocking {
    val payloadA = deterministicPayload(640 * 1024, seedByte = 17)
    val payloadB = deterministicPayload(640 * 1024, seedByte = 93)
    val server = MockHttpRangeServer { req ->
      val body = if (req.path.startsWith("/a")) payloadA else payloadB
      if (req.method == "HEAD") {
        MockResponse(
          status = 200,
          headers = mapOf(
            "Content-Length" to body.size.toString(),
            "Accept-Ranges" to "bytes",
            "Content-Type" to "video/mp4"
          ),
          body = ByteArray(0)
        )
      } else {
        val range = req.headers["range"]
        if (range != null) {
          val bounds = range.removePrefix("bytes=").split('-')
          val start = bounds[0].toInt()
          val end = bounds.getOrNull(1)?.toIntOrNull() ?: (body.size - 1)
          val slice = body.copyOfRange(start, end + 1)
          MockResponse(
            status = 206,
            headers = mapOf(
              "Content-Length" to slice.size.toString(),
              "Content-Range" to "bytes $start-$end/${body.size}",
              "Accept-Ranges" to "bytes",
              "Content-Type" to "video/mp4"
            ),
            body = slice,
            throttleAfterBytes = 32 * 1024,
            throttleDelayMs = 15
          )
        } else {
          MockResponse(
            status = 200,
            headers = mapOf("Content-Length" to body.size.toString(), "Content-Type" to "video/mp4"),
            body = body
          )
        }
      }
    }
    activeServer = server

    val concSettings = UdmSettings(partsCount = 4, maxConcurrentDownloads = 4, retryDelayMinutes = 0, sortByTypeSubfolders = false)
    val itemA =
      DownloadEntity(
        id = "dl_same_a",
        title = "same_video.mp4",
        url = server.url("/a/video.mp4"),
        mimeType = "video/mp4",
        kind = TransferKind.DIRECT,
        partsCount = 4
      )
    val itemB =
      DownloadEntity(
        id = "dl_same_b",
        title = "same_video.mp4",
        url = server.url("/b/video.mp4"),
        mimeType = "video/mp4",
        kind = TransferKind.DIRECT,
        partsCount = 4
      )
    engine.enqueueAndStart(itemA, concSettings)
    engine.enqueueAndStart(itemB, concSettings)

    val doneA = awaitStatus("dl_same_a", timeoutMs = 15_000L) { it.status == TransferStatus.FINISHED }
    val doneB = awaitStatus("dl_same_b", timeoutMs = 15_000L) { it.status == TransferStatus.FINISHED }

    assertTrue("Two concurrent identical names must get distinct files", doneA.filePath != doneB.filePath)
    assertArrayEquals(payloadA, File(doneA.filePath).readBytes())
    assertArrayEquals(payloadB, File(doneB.filePath).readBytes())
  }

  @Test
  fun hlsByteRange_slicesServerHttp200InsteadOfDuplicatingFullBody() = runBlocking {
    val seg0 = ByteArray(188 * 2) { i -> if (i % 188 == 0) 0x47 else ((i * 7) and 0xFF).toByte() }
    val seg1 = ByteArray(188 * 2) { i -> if (i % 188 == 0) 0x47 else ((i * 19 + 5) and 0xFF).toByte() }
    val fullStream = seg0 + seg1
    lateinit var srv: MockHttpRangeServer
    srv = MockHttpRangeServer { req ->
      when {
        req.path.endsWith(".m3u8") -> {
          val m3u8 =
            """
            #EXTM3U
            #EXT-X-TARGETDURATION:4
            #EXTINF:4.0,
            #EXT-X-BYTERANGE:${seg0.size}@0
            media.ts
            #EXTINF:4.0,
            #EXT-X-BYTERANGE:${seg1.size}@${seg0.size}
            media.ts
            #EXT-X-ENDLIST
            """.trimIndent().toByteArray()
          MockResponse(
            status = 200,
            headers = mapOf("Content-Type" to "application/x-mpegURL", "Content-Length" to m3u8.size.toString()),
            body = m3u8
          )
        }
        else -> {
          // Deliberately ignore Range header and return 200 full resource
          MockResponse(
            status = 200,
            headers = mapOf("Content-Type" to "video/mp2t", "Content-Length" to fullStream.size.toString()),
            body = fullStream
          )
        }
      }
    }
    activeServer = srv

    val item =
      DownloadEntity(
        id = "dl_hls_byterange_200",
        title = "clip.mp4",
        url = srv.url("/master.m3u8"),
        mimeType = "application/x-mpegURL",
        kind = TransferKind.HLS
      )
    engine.enqueueAndStart(item, defaultTestSettings)

    val done = awaitStatus("dl_hls_byterange_200", timeoutMs = 10_000L) { it.status == TransferStatus.FINISHED }
    val bytes = File(done.filePath).readBytes()
    assertArrayEquals("Byte-range HTTP 200 responses must be sliced cleanly to exact segment length", fullStream, bytes)
    assertTrue("Fallback TS container must not keep .mp4 extension", done.filePath.endsWith(".ts"))
  }

  @Test
  fun cleanOrphanedTempFiles_sparesActiveAndFreshTempsWhileDeletingExpiredOrphans() = runBlocking {
    val root = engine.baseDownloadDir()
    val orphanExpired = File(root, "orphan_old.bin.udmpart").apply {
      writeBytes(ByteArray(2048))
      setLastModified(System.currentTimeMillis() - 48L * 3600_000L)
    }
    val freshOrphan = File(root, "orphan_fresh.bin.udmpart").apply {
      writeBytes(ByteArray(1024))
      setLastModified(System.currentTimeMillis())
    }
    val activeTarget = File(root, "active_file.bin")
    val activePart = File(root, "active_file.bin.udmpart").apply {
      writeBytes(ByteArray(4096))
      setLastModified(System.currentTimeMillis() - 48L * 3600_000L)
    }
    db.downloadDao().upsert(
      DownloadEntity(
        id = "dl_active_temp",
        title = "active_file.bin",
        url = "https://example.com/active_file.bin",
        filePath = activeTarget.absolutePath,
        status = TransferStatus.PAUSED
      )
    )

    val dryRunRes = engine.cleanOrphanedTempFiles(dryRun = true, maxAgeMs = 24L * 3600_000L)
    assertEquals(1, dryRunRes.removedFiles)
    assertEquals(2048L, dryRunRes.freedBytes)
    assertTrue(orphanExpired.exists())

    val cleanRes = engine.cleanOrphanedTempFiles(dryRun = false, maxAgeMs = 24L * 3600_000L)
    assertEquals(1, cleanRes.removedFiles)
    assertFalse("Expired orphaned temp file must be removed", orphanExpired.exists())
    assertTrue("Fresh temp file under maxAgeMs must be spared", freshOrphan.exists())
    assertTrue("Active download temp file must never be removed", activePart.exists())
  }

  @Test
  fun hlsDashEngine_downloadsCleanlyWithRateLimiterEnabled() = runBlocking {
    val seg = ByteArray(188 * 4) { i -> if (i % 188 == 0) 0x47 else ((i * 11) and 0xFF).toByte() }
    val srv = MockHttpRangeServer { req ->
      if (req.path.endsWith(".m3u8")) {
        val m3u8 =
          """
          #EXTM3U
          #EXT-X-TARGETDURATION:4
          #EXTINF:4.0,
          seg0.ts
          #EXT-X-ENDLIST
          """.trimIndent().toByteArray()
        MockResponse(200, mapOf("Content-Type" to "application/x-mpegURL", "Content-Length" to m3u8.size.toString()), m3u8)
      } else {
        MockResponse(200, mapOf("Content-Type" to "video/mp2t", "Content-Length" to seg.size.toString()), seg)
      }
    }
    activeServer = srv

    val limitedHls = HlsDashEngine(client, com.example.engine.TokenBucketRateLimiter())
    val outFile = File(engine.baseDownloadDir(), "throttled_hls.ts")
    val result =
      limitedHls.downloadHlsToFile(
        playlistUrl = srv.url("/master.m3u8"),
        outputFile = outFile,
        headers = emptyMap(),
        concurrency = 2,
        speedLimitKbps = 64,
        isCancelled = { false },
        onProgress = { _, _, _, _ -> }
      )
    assertTrue(result.success)
    assertArrayEquals(seg, outFile.readBytes())
  }

  @Test
  fun httpDownloadEngine_rejectsCorruptedPayloadMatchingBadContentMd5Header() = runBlocking {
    val payload = deterministicPayload(48 * 1024, seedByte = 29)
    val wrongMd5B64 = "AAAAAAAAAAAAAAAAAAAAAA==" // 16 zero bytes
    val server = MockHttpRangeServer { req ->
      MockResponse(
        status = 200,
        headers = mapOf(
          "Content-Length" to payload.size.toString(),
          "Content-Type" to "application/octet-stream",
          "Accept-Ranges" to "none",
          "Content-MD5" to wrongMd5B64
        ),
        body = if (req.method == "HEAD") ByteArray(0) else payload
      )
    }
    activeServer = server

    val entity =
      DownloadEntity(
        id = "dl_bad_md5",
        title = "bad_md5.bin",
        url = server.url("/bad_md5.bin"),
        kind = TransferKind.DIRECT,
        partsCount = 1
      )
    engine.enqueueAndStart(entity, defaultTestSettings)

    val failed = awaitStatus("dl_bad_md5") { it.status == TransferStatus.ERROR }
    assertTrue(failed.errorMessage.contains("Checksum mismatch", ignoreCase = true))
    assertFalse("Corrupted target file must be deleted on checksum mismatch", File(failed.filePath).exists())
  }
}

private data class MockRequest(
  val method: String,
  val path: String,
  val headers: Map<String, String>
)

private data class MockResponse(
  val status: Int,
  val headers: Map<String, String> = emptyMap(),
  val body: ByteArray = ByteArray(0),
  val throttleAfterBytes: Int = Int.MAX_VALUE,
  val throttleDelayMs: Long = 0L,
  val omitContentLengthOnHead: Boolean = false,
  val onThresholdReached: (() -> Unit)? = null
)

private class MockHttpRangeServer(
  private val handler: (MockRequest) -> MockResponse
) {
  private val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
  private val running = AtomicBoolean(true)
  private val workerThread =
    Thread {
      while (running.get()) {
        val clientSocket = runCatching { serverSocket.accept() }.getOrNull() ?: break
        Thread { handleClient(clientSocket) }.apply { isDaemon = true }.start()
      }
    }.apply {
      isDaemon = true
      start()
    }

  fun url(path: String): String = "http://127.0.0.1:${serverSocket.localPort}$path"

  fun close() {
    running.set(false)
    runCatching { serverSocket.close() }
    runCatching { workerThread.interrupt() }
  }

  private fun handleClient(socket: Socket) {
    socket.use { sock ->
      sock.soTimeout = 5000
      val input = BufferedInputStream(sock.getInputStream())
      val out = BufferedOutputStream(sock.getOutputStream())
      val headerText = readHttpHeaders(input) ?: return
      val lines = headerText.split("\r\n").filter { it.isNotEmpty() }
      if (lines.isEmpty()) return
      val reqParts = lines.first().split(' ')
      val method = reqParts.getOrNull(0).orEmpty()
      val path = reqParts.getOrNull(1).orEmpty()
      val hdrMap = HashMap<String, String>()
      for (i in 1 until lines.size) {
        val idx = lines[i].indexOf(':')
        if (idx > 0) {
          hdrMap[lines[i].substring(0, idx).trim().lowercase()] = lines[i].substring(idx + 1).trim()
        }
      }

      val resp = handler(MockRequest(method, path, hdrMap))
      val reason =
        when (resp.status) {
          200 -> "OK"
          206 -> "Partial Content"
          416 -> "Range Not Satisfiable"
          503 -> "Service Unavailable"
          else -> "Status"
        }
      val sb = StringBuilder("HTTP/1.1 ${resp.status} $reason\r\n")
      resp.headers.forEach { (k, v) ->
        if (!(method == "HEAD" && resp.omitContentLengthOnHead && k.equals("Content-Length", true))) {
          sb.append("$k: $v\r\n")
        }
      }
      sb.append("Connection: close\r\n\r\n")
      out.write(sb.toString().toByteArray(Charsets.US_ASCII))
      out.flush()

      if (method != "HEAD" && resp.body.isNotEmpty()) {
        if (resp.throttleAfterBytes < resp.body.size && resp.throttleDelayMs > 0L) {
          var offset = 0
          while (offset < resp.body.size && running.get()) {
            val chunk = minOf(8192, resp.body.size - offset)
            out.write(resp.body, offset, chunk)
            out.flush()
            offset += chunk
            if (offset >= resp.throttleAfterBytes) {
              resp.onThresholdReached?.invoke()
              try {
                Thread.sleep(resp.throttleDelayMs)
              } catch (_: InterruptedException) {
                break
              }
            }
          }
        } else {
          out.write(resp.body)
          out.flush()
        }
      }
    }
  }

  private fun readHttpHeaders(input: BufferedInputStream): String? {
    val buf = ByteArrayOutputStream()
    var state = 0
    while (true) {
      val b = input.read()
      if (b == -1) break
      buf.write(b)
      state =
        when (state) {
          0 -> if (b == '\r'.code) 1 else 0
          1 -> if (b == '\n'.code) 2 else if (b == '\r'.code) 1 else 0
          2 -> if (b == '\r'.code) 3 else 0
          3 -> if (b == '\n'.code) return buf.toString(Charsets.US_ASCII.name()) else if (b == '\r'.code) 1 else 0
          else -> 0
        }
      if (buf.size() > 32 * 1024) break
    }
    return null
  }
}
