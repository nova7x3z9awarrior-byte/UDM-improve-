package com.example.engine

import android.net.Uri
import android.util.Xml
import com.example.data.BookmarkDao
import com.example.data.BookmarkEntity
import com.example.data.FeedDao
import com.example.data.FeedEntity
import com.example.data.FeedItemDao
import com.example.data.FeedItemEntity
import com.example.data.SearchSourceDao
import com.example.data.SecureCrypto
import com.example.data.SettingsDataStore
import com.example.data.UdmSettings
import kotlinx.coroutines.flow.first
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser

data class SubtitleSearchResult(
  val id: String,
  val title: String,
  val language: String,
  val provider: String,
  val downloadUrl: String,
  val format: String = "srt"
)

data class DebridStatusResult(
  val providerName: String,
  val connected: Boolean,
  val username: String = "",
  val statusMessage: String = ""
)

class FeedAndSubtitleEngine(
  private val client: OkHttpClient,
  private val feedDao: FeedDao,
  private val feedItemDao: FeedItemDao
) {

  suspend fun refreshFeed(feed: FeedEntity): List<FeedItemEntity> {
    val xml = fetchString(feed.url) ?: return emptyList()
    val parsed = parseRssOrAtom(feed.id, xml)
    val regex =
      feed.matchRegex.takeIf { it.isNotBlank() }?.let {
        runCatching { Regex(it, RegexOption.IGNORE_CASE) }.getOrNull()
      }

    val newlyMatched = mutableListOf<FeedItemEntity>()
    parsed.forEach { item ->
      val seen = feedItemDao.exists(item.guid)
      if (!seen) {
        feedItemDao.insert(item)
        val matchesRule = regex == null || regex.containsMatchIn(item.title)
        if (feed.autoDownload && matchesRule && item.link.isNotBlank()) {
          newlyMatched.add(item)
        }
      }
    }
    feedDao.upsert(feed.copy(lastCheckedAt = System.currentTimeMillis(), lastItemCount = parsed.size))
    return newlyMatched
  }

  private fun parseRssOrAtom(feedId: Long, xml: String): List<FeedItemEntity> {
    val list = mutableListOf<FeedItemEntity>()
    runCatching {
      val parser = Xml.newPullParser()
      parser.setInput(xml.reader())
      var event = parser.eventType
      var inItem = false
      var title = ""
      var link = ""
      var guid = ""
      while (event != XmlPullParser.END_DOCUMENT) {
        when (event) {
          XmlPullParser.START_TAG -> {
            when (parser.name) {
              "item", "entry" -> {
                inItem = true; title = ""; link = ""; guid = ""
              }
              "title" -> if (inItem) title = parser.nextText().trim()
              "guid", "id" -> if (inItem) guid = parser.nextText().trim()
              "link" -> if (inItem) {
                val href = parser.getAttributeValue(null, "href")
                link = if (!href.isNullOrBlank()) href else parser.nextText().trim()
              }
              "enclosure" -> if (inItem) {
                val enc = parser.getAttributeValue(null, "url")
                if (!enc.isNullOrBlank()) link = enc
              }
            }
          }
          XmlPullParser.END_TAG -> {
            if ((parser.name == "item" || parser.name == "entry") && inItem && title.isNotBlank()) {
              val finalGuid = guid.ifBlank { "${feedId}_$link" }
              list.add(FeedItemEntity(feedId = feedId, guid = finalGuid, title = title, link = link))
              inItem = false
            }
          }
        }
        event = parser.next()
      }
    }
    return list
  }

  fun searchSubtitles(query: String, language: String): List<SubtitleSearchResult> {
    if (query.isBlank()) return emptyList()
    val results = mutableListOf<SubtitleSearchResult>()
    // OpenSubtitles REST public v1 search endpoint
    runCatching {
      val encoded = Uri.encode(query)
      val url = "https://rest.opensubtitles.org/search/query-$encoded/sublanguageid-${language.ifBlank { "eng" }}"
      val req =
        Request.Builder()
          .url(url)
          .header("User-Agent", "UDM v1.5")
          .build()
      client.newCall(req).execute().use { resp ->
        if (resp.isSuccessful) {
          val body = resp.body?.string().orEmpty()
          val arr = JSONArray(body)
          for (i in 0 until arr.length().coerceAtMost(20)) {
            val obj = arr.getJSONObject(i)
            val dlUrl = obj.optString("SubDownloadLink").takeIf { it.isNotBlank() } ?: continue
            results.add(
              SubtitleSearchResult(
                id = obj.optString("IDSubtitleFile", "$i"),
                title = obj.optString("MovieReleaseName", obj.optString("MovieName", query)),
                language = obj.optString("LanguageName", language),
                provider = "OpenSubtitles",
                downloadUrl = dlUrl,
                format = obj.optString("SubFormat", "srt")
              )
            )
          }
        }
      }
    }
    return results
  }

  private fun fetchString(url: String): String? =
    runCatching {
        client.newCall(Request.Builder().url(url).header("User-Agent", "UDM/1.5").build()).execute().use { resp ->
          if (resp.isSuccessful) resp.body?.string() else null
        }
      }
      .getOrNull()
}

class DebridClient(private val client: OkHttpClient) {

  fun verifyRealDebrid(encryptedToken: String): DebridStatusResult {
    val token = SecureCrypto.decrypt(encryptedToken)
    if (token.isBlank()) return DebridStatusResult("Real-Debrid", false, statusMessage = "Not configured")
    return runCatching {
        val req =
          Request.Builder()
            .url("https://api.real-debrid.com/rest/1.0/user")
            .header("Authorization", "Bearer $token")
            .build()
        client.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) error("HTTP ${resp.code}")
          val json = JSONObject(resp.body?.string().orEmpty())
          DebridStatusResult(
            providerName = "Real-Debrid",
            connected = true,
            username = json.optString("username", "Connected"),
            statusMessage = "Type: ${json.optString("type", "active")}"
          )
        }
      }
      .getOrElse {
        DebridStatusResult("Real-Debrid", false, statusMessage = it.message ?: "Verification failed")
      }
  }

  fun submitMagnetToRealDebrid(encryptedToken: String, magnet: String): Result<String> {
    val token = SecureCrypto.decrypt(encryptedToken)
    if (token.isBlank()) return Result.failure(IllegalStateException("Real-Debrid token not set"))
    return runCatching {
      val body = FormBody.Builder().add("magnet", magnet).build()
      val req =
        Request.Builder()
          .url("https://api.real-debrid.com/rest/1.0/torrents/addMagnet")
          .header("Authorization", "Bearer $token")
          .post(body)
          .build()
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) error("HTTP ${resp.code}")
        val obj = JSONObject(resp.body?.string().orEmpty())
        obj.optString("id", "Submitted")
      }
    }
  }

  fun verifyTorBox(encryptedToken: String): DebridStatusResult {
    val token = SecureCrypto.decrypt(encryptedToken)
    if (token.isBlank()) return DebridStatusResult("TorBox (Experimental)", false, statusMessage = "Not configured")
    return runCatching {
        val req =
          Request.Builder()
            .url("https://api.torbox.app/v1/api/user/me")
            .header("Authorization", "Bearer $token")
            .build()
        client.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) error("HTTP ${resp.code}")
          val json = JSONObject(resp.body?.string().orEmpty())
          val email = json.optJSONObject("data")?.optString("email", "Connected") ?: "Connected"
          DebridStatusResult("TorBox (Experimental)", true, username = email, statusMessage = "Active")
        }
      }
      .getOrElse { DebridStatusResult("TorBox (Experimental)", false, statusMessage = it.message ?: "Error") }
  }

  fun verifyAllDebrid(encryptedApiKey: String): DebridStatusResult {
    val key = SecureCrypto.decrypt(encryptedApiKey)
    if (key.isBlank()) return DebridStatusResult("AllDebrid", false, statusMessage = "Not configured")
    return runCatching {
        val req =
          Request.Builder()
            .url("https://api.alldebrid.com/v4/user?agent=UDM&apikey=$key")
            .build()
        client.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) error("HTTP ${resp.code}")
          val json = JSONObject(resp.body?.string().orEmpty())
          val data = json.optJSONObject("data")?.optJSONObject("user")
          val username = data?.optString("username", "Connected") ?: "Connected"
          val isPremium = data?.optBoolean("isPremium", false) ?: false
          DebridStatusResult("AllDebrid", true, username = username, statusMessage = if (isPremium) "Premium" else "Free")
        }
      }
      .getOrElse { DebridStatusResult("AllDebrid", false, statusMessage = it.message ?: "Verification failed") }
  }
}

class BackupManager(
  private val settingsStore: SettingsDataStore,
  private val bookmarkDao: BookmarkDao,
  private val feedDao: FeedDao,
  private val searchSourceDao: SearchSourceDao
) {
  /**
   * Exports settings, bookmarks, and feeds as JSON.
   * Explicitly excludes passwords, API keys, debrid tokens, and cookies.
   */
  suspend fun exportSafeBackupJson(): String {
    val s = settingsStore.settingsFlow.first()
    val bookmarks = bookmarkDao.observeAll().first()
    val feeds = feedDao.observeAll().first()

    val root = JSONObject()
    root.put("app", "UDM")
    root.put("version", "1.5")
    root.put("exportedAt", System.currentTimeMillis())

    root.put(
      "settings",
      JSONObject().apply {
        put("themeMode", s.themeMode.name)
        put("accentPreset", s.accentPreset.name)
        put("fontStylePreset", s.fontStylePreset.name)
        put("adBlockEnabled", s.adBlockEnabled)
        put("cosmeticFilteringEnabled", s.cosmeticFilteringEnabled)
        put("httpsFirst", s.httpsFirst)
        put("popupPolicy", s.popupPolicy)
        put("searchEngine", s.searchEngine)
        put("partsCount", s.partsCount)
        put("maxConcurrentDownloads", s.maxConcurrentDownloads)
        put("speedLimitKbps", s.speedLimitKbps)
        put("wifiOnly", s.wifiOnly)
        put("pauseBelowBatteryPercent", s.pauseBelowBatteryPercent)
        put("subtitleLanguage", s.subtitleLanguage)
      }
    )

    val bArr = JSONArray()
    bookmarks.forEach { b ->
      bArr.put(JSONObject().apply { put("title", b.title); put("url", b.url); put("folder", b.folder) })
    }
    root.put("bookmarks", bArr)

    val fArr = JSONArray()
    feeds.forEach { f ->
      fArr.put(
        JSONObject().apply {
          put("title", f.title); put("url", f.url); put("matchRegex", f.matchRegex); put("autoDownload", f.autoDownload)
        }
      )
    }
    root.put("feeds", fArr)
    return root.toString(2)
  }

  suspend fun restoreBackupJson(rawJson: String): Result<String> = runCatching {
    val root = JSONObject(rawJson)
    if (root.optString("app") != "UDM") error("Not a valid UDM backup file")

    root.optJSONObject("settings")?.let { sObj ->
      settingsStore.update { cur: UdmSettings ->
        cur.copy(
          adBlockEnabled = sObj.optBoolean("adBlockEnabled", cur.adBlockEnabled),
          cosmeticFilteringEnabled = sObj.optBoolean("cosmeticFilteringEnabled", cur.cosmeticFilteringEnabled),
          httpsFirst = sObj.optBoolean("httpsFirst", cur.httpsFirst),
          popupPolicy = sObj.optString("popupPolicy", cur.popupPolicy),
          searchEngine = sObj.optString("searchEngine", cur.searchEngine),
          partsCount = sObj.optInt("partsCount", cur.partsCount),
          maxConcurrentDownloads = sObj.optInt("maxConcurrentDownloads", cur.maxConcurrentDownloads),
          speedLimitKbps = sObj.optInt("speedLimitKbps", cur.speedLimitKbps),
          wifiOnly = sObj.optBoolean("wifiOnly", cur.wifiOnly),
          pauseBelowBatteryPercent = sObj.optInt("pauseBelowBatteryPercent", cur.pauseBelowBatteryPercent),
          subtitleLanguage = sObj.optString("subtitleLanguage", cur.subtitleLanguage)
        )
      }
    }

    var restoredBookmarks = 0
    root.optJSONArray("bookmarks")?.let { bArr ->
      for (i in 0 until bArr.length()) {
        val b = bArr.getJSONObject(i)
        val url = b.optString("url")
        if (url.isNotBlank()) {
          bookmarkDao.upsert(BookmarkEntity(title = b.optString("title", url), url = url, folder = b.optString("folder", "Bookmarks")))
          restoredBookmarks++
        }
      }
    }

    var restoredFeeds = 0
    root.optJSONArray("feeds")?.let { fArr ->
      for (i in 0 until fArr.length()) {
        val f = fArr.getJSONObject(i)
        val url = f.optString("url")
        if (url.isNotBlank()) {
          feedDao.upsert(FeedEntity(title = f.optString("title", url), url = url, matchRegex = f.optString("matchRegex"), autoDownload = f.optBoolean("autoDownload", true)))
          restoredFeeds++
        }
      }
    }

    "Restored settings, $restoredBookmarks bookmarks, and $restoredFeeds feeds"
  }
}
