package com.example.engine

import android.net.Uri
import android.util.Xml
import androidx.compose.runtime.Immutable
import com.example.data.SearchSourceDao
import com.example.data.SearchSourceEntity
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser

@Immutable
data class SearchResultItem(
  val id: String,
  val title: String,
  val sizeBytes: Long,
  val sourceName: String,
  val category: String,
  val seeders: Int,
  val leechers: Int,
  val downloadUrl: String, // magnet:, .torrent URL, or direct HTTP media URL
  val infoHash: String = "",
  val quality: String = "",
  val isDirectHttp: Boolean = false,
  val isUnsafeSource: Boolean = false,
  val isTrustedUploader: Boolean = false
)

enum class ProviderSearchStatus {
  SEARCHING,
  DONE,
  EMPTY,
  TIMED_OUT,
  ERROR
}

@Immutable
data class ProviderStatusSnapshot(
  val sourceId: String,
  val sourceName: String,
  val status: ProviderSearchStatus,
  val resultCount: Int = 0,
  val message: String = ""
)

/**
 * Multi-source parallel search engine with the full 40-source catalog + Jackett/Prowlarr Torznab,
 * configurable timeout, per-source result limits, dead-torrent filtering, and trusted-uploader filtering.
 */
class SearchEngine(
  private val baseClient: OkHttpClient,
  private val sourceDao: SearchSourceDao
) {

  suspend fun ensureDefaultSources() {
    val existing = sourceDao.getAllOnce().associateBy { it.id }
    val defaults = defaultSources()
    val missingOrMeta =
      defaults.mapNotNull { def ->
        val cur = existing[def.id]
        if (cur == null) {
          def
        } else if (cur.monogram.isBlank() || cur.subtitle.isBlank() || cur.sortOrder != def.sortOrder) {
          cur.copy(
            subtitle = def.subtitle,
            monogram = def.monogram,
            isUnsafe = def.isUnsafe,
            isAdult = def.isAdult,
            sortOrder = def.sortOrder,
            categorySupport = def.categorySupport
          )
        } else null
      }
    if (missingOrMeta.isNotEmpty()) {
      sourceDao.upsertAll(missingOrMeta)
    }
  }

  suspend fun searchParallel(
    query: String,
    category: String,
    timeoutSec: Int = 8,
    resultsPerSource: Int = 50,
    hideDeadTorrents: Boolean = true,
    trustedUploadersOnly: Boolean = false,
    includeAdult: Boolean = false,
    onProviderUpdate: (List<ProviderStatusSnapshot>) -> Unit
  ): List<SearchResultItem> = withContext(Dispatchers.IO) {
    val sources =
      sourceDao.getEnabled().filter { src ->
        (includeAdult || !src.isAdult) && categoryMatches(src.categorySupport, category)
      }
    if (sources.isEmpty() || query.isBlank()) return@withContext emptyList()

    val client =
      baseClient.newBuilder()
        .connectTimeout(timeoutSec.toLong().coerceIn(3L, 30L), TimeUnit.SECONDS)
        .readTimeout(timeoutSec.toLong().coerceIn(3L, 30L), TimeUnit.SECONDS)
        .callTimeout((timeoutSec + 2).toLong().coerceIn(5L, 35L), TimeUnit.SECONDS)
        .build()

    val statuses =
      sources.associateBy(
        { it.id },
        { ProviderStatusSnapshot(it.id, it.name, ProviderSearchStatus.SEARCHING) }
      ).toMutableMap()
    onProviderUpdate(statuses.values.toList())

    val allResults =
      coroutineScope {
        sources.map { src ->
          async {
            val startMs = System.currentTimeMillis()
            val res = runCatching {
              queryProvider(client, src, query, category, resultsPerSource.coerceIn(10, 100), trustedUploadersOnly)
            }
            val elapsed = System.currentTimeMillis() - startMs
            res.fold(
              onSuccess = { rawItems ->
                val items =
                  rawItems
                    .filter { !hideDeadTorrents || it.isDirectHttp || it.seeders > 0 }
                    .filter { !trustedUploadersOnly || !src.isUnsafe || it.isTrustedUploader }
                    .take(resultsPerSource.coerceIn(10, 100))
                statuses[src.id] =
                  ProviderStatusSnapshot(
                    sourceId = src.id,
                    sourceName = src.name,
                    status = if (items.isEmpty()) ProviderSearchStatus.EMPTY else ProviderSearchStatus.DONE,
                    resultCount = items.size
                  )
                sourceDao.upsert(src.copy(lastStatus = if (items.isEmpty()) "Empty" else "OK (${items.size})", lastLatencyMs = elapsed))
                onProviderUpdate(statuses.values.toList())
                items
              },
              onFailure = { err ->
                val timedOut = err.message?.contains("timeout", true) == true
                statuses[src.id] =
                  ProviderStatusSnapshot(
                    sourceId = src.id,
                    sourceName = src.name,
                    status = if (timedOut) ProviderSearchStatus.TIMED_OUT else ProviderSearchStatus.ERROR,
                    message = err.message ?: "Error"
                  )
                sourceDao.upsert(src.copy(lastStatus = if (timedOut) "Timeout" else "Error", lastLatencyMs = elapsed))
                onProviderUpdate(statuses.values.toList())
                emptyList()
              }
            )
          }
        }.awaitAll().flatten()
      }

    // Deduplicate by infoHash or normalized title
    val deduped = linkedMapOf<String, SearchResultItem>()
    allResults.forEach { item ->
      val key =
        if (item.infoHash.isNotBlank()) item.infoHash.lowercase()
        else item.title.lowercase().replace(Regex("[^a-z0-9]"), "") + "_" + item.sourceName
      val existing = deduped[key]
      if (existing == null || item.seeders > existing.seeders) {
        deduped[key] = item
      }
    }
    deduped.values.sortedByDescending { it.seeders }
  }

  private fun categoryMatches(support: String, requested: String): Boolean {
    if (requested == "All" || support.contains("All", ignoreCase = true) || support.contains("Everything", ignoreCase = true)) {
      return true
    }
    return support.split(',').any { it.trim().equals(requested, ignoreCase = true) }
  }

  private fun queryProvider(
    client: OkHttpClient,
    source: SearchSourceEntity,
    query: String,
    category: String,
    limit: Int,
    trustedOnly: Boolean
  ): List<SearchResultItem> {
    val encoded = Uri.encode(query)
    return when (source.kind) {
      "ARCHIVE" -> queryInternetArchive(client, source, encoded, category, limit)
      "YTS" -> queryYts(client, source, encoded, limit)
      "EZTV" -> queryEztv(client, source, encoded)
      "TORRENTS_CSV" -> queryTorrentsCsv(client, source, encoded, category, limit)
      "NYAA_RSS" -> queryRssTorznab(client, source, "https://nyaa.si/?page=rss&q=$encoded", "Anime")
      "KNABEN" -> queryKnaben(client, source, query, category, limit)
      "GUTENDEX" -> queryGutendex(client, source, encoded, limit)
      "LIBRIVOX" -> queryLibriVox(client, source, encoded, limit)
      "APIBAY" -> queryApibay(client, source, encoded, trustedOnly)
      "SOLID" -> querySolidTorrents(client, source, encoded, category)
      "TORZNAB" -> queryRssTorznab(client, source, source.endpointUrl.replace("{query}", encoded), category)
      "RSS_FEED" -> queryRssTorznab(client, source, source.endpointUrl.replace("{query}", encoded), category)
      "HTML_INDEX" -> queryGenericHtmlIndex(client, source, encoded, category)
      else -> emptyList()
    }
  }

  private fun queryKnaben(
    client: OkHttpClient,
    src: SearchSourceEntity,
    query: String,
    category: String,
    limit: Int
  ): List<SearchResultItem> {
    val url = "https://api.knaben.org/v1"
    val json =
      JSONObject().apply {
        put("search_field", "title")
        put("query", query)
        put("order_by", "seeders")
        put("order_direction", "desc")
        put("from", 0)
        put("size", limit.coerceAtMost(50))
      }
    val req =
      okhttp3.Request.Builder()
        .url(url)
        .post(json.toString().toRequestBody("application/json".toMediaType()))
        .header("User-Agent", "UDM/1.5")
        .build()
    val body =
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) null else resp.body?.string()
      } ?: return emptyList()
    val hits = JSONObject(body).optJSONArray("hits") ?: return emptyList()
    return (0 until hits.length()).mapNotNull { i ->
      val h = hits.getJSONObject(i)
      val title = h.optString("title").takeIf { it.isNotBlank() } ?: return@mapNotNull null
      val magnet = h.optString("magnetUrl").ifBlank { h.optString("link") }
      if (magnet.isBlank()) return@mapNotNull null
      val hash = h.optString("hash")
      SearchResultItem(
        id = "knaben_${i}_$hash",
        title = title,
        sizeBytes = h.optLong("bytes", -1L),
        sourceName = src.name,
        category = category,
        seeders = h.optInt("seeders", 0),
        leechers = h.optInt("peers", 0),
        downloadUrl = magnet,
        infoHash = hash,
        isUnsafeSource = src.isUnsafe,
        isTrustedUploader = true
      )
    }
  }

  private fun queryInternetArchive(
    client: OkHttpClient,
    src: SearchSourceEntity,
    encodedQuery: String,
    category: String,
    limit: Int
  ): List<SearchResultItem> {
    val mediaTypeFilter =
      when (category) {
        "Movies", "TV", "Anime" -> "+AND+mediatype:(movies)"
        "Music" -> "+AND+mediatype:(audio)"
        "Books" -> "+AND+mediatype:(texts)"
        else -> ""
      }
    val url =
      "https://archive.org/advancedsearch.php?q=$encodedQuery$mediaTypeFilter&fl[]=identifier,title,mediatype,item_size&rows=${limit.coerceAtMost(40)}&output=json"
    val body = fetchString(client, url) ?: return emptyList()
    val docs = JSONObject(body).optJSONObject("response")?.optJSONArray("docs") ?: return emptyList()
    return (0 until docs.length()).mapNotNull { i ->
      val d = docs.getJSONObject(i)
      val id = d.optString("identifier").takeIf { it.isNotBlank() } ?: return@mapNotNull null
      val title = d.optString("title", id)
      val size = d.optLong("item_size", -1L)
      val mt = d.optString("mediatype", "media")
      SearchResultItem(
        id = "archive_$id",
        title = title,
        sizeBytes = size,
        sourceName = src.name,
        category = mt.replaceFirstChar { it.uppercase() },
        seeders = 100,
        leechers = 0,
        downloadUrl = "https://archive.org/download/$id/${id}_archive.torrent",
        isDirectHttp = false,
        isTrustedUploader = true
      )
    }
  }

  private fun queryGutendex(
    client: OkHttpClient,
    src: SearchSourceEntity,
    encodedQuery: String,
    limit: Int
  ): List<SearchResultItem> {
    val url = "https://gutendex.com/books?search=$encodedQuery"
    val body = fetchString(client, url) ?: return emptyList()
    val results = JSONObject(body).optJSONArray("results") ?: return emptyList()
    return (0 until results.length().coerceAtMost(limit)).mapNotNull { i ->
      val b = results.getJSONObject(i)
      val id = b.optInt("id")
      val title = b.optString("title").takeIf { it.isNotBlank() } ?: return@mapNotNull null
      val formats = b.optJSONObject("formats") ?: return@mapNotNull null
      val link =
        formats.optString("application/epub+zip")
          .ifBlank { formats.optString("application/x-mobipocket-ebook") }
          .ifBlank { formats.optString("text/plain; charset=utf-8") }
      if (link.isBlank()) return@mapNotNull null
      SearchResultItem(
        id = "gutenberg_$id",
        title = "$title (EPUB)",
        sizeBytes = -1L,
        sourceName = src.name,
        category = "Books",
        seeders = b.optInt("download_count", 10),
        leechers = 0,
        downloadUrl = link,
        isDirectHttp = true,
        isTrustedUploader = true
      )
    }
  }

  private fun queryLibriVox(
    client: OkHttpClient,
    src: SearchSourceEntity,
    encodedQuery: String,
    limit: Int
  ): List<SearchResultItem> {
    val decoded = Uri.decode(encodedQuery)
    val url = "https://librivox.org/api/feed/audiobooks?title=${Uri.encode("^$decoded")}&format=json&extended=1"
    val body = fetchString(client, url) ?: return emptyList()
    val books = JSONObject(body).optJSONArray("books") ?: return emptyList()
    return (0 until books.length().coerceAtMost(limit)).mapNotNull { i ->
      val b = books.getJSONObject(i)
      val id = b.optString("id")
      val title = b.optString("title").takeIf { it.isNotBlank() } ?: return@mapNotNull null
      val zipUrl = b.optString("url_zip_file").ifBlank { b.optString("url_rss") }
      if (zipUrl.isBlank()) return@mapNotNull null
      SearchResultItem(
        id = "librivox_$id",
        title = "$title (Audiobook)",
        sizeBytes = -1L,
        sourceName = src.name,
        category = "Books",
        seeders = 50,
        leechers = 0,
        downloadUrl = zipUrl,
        isDirectHttp = true,
        isTrustedUploader = true
      )
    }
  }

  private fun queryYts(
    client: OkHttpClient,
    src: SearchSourceEntity,
    encodedQuery: String,
    limit: Int
  ): List<SearchResultItem> {
    val url = "https://yts.mx/api/v2/list_movies.json?query_term=$encodedQuery&limit=${limit.coerceAtMost(40)}"
    val body = fetchString(client, url) ?: return emptyList()
    val movies = JSONObject(body).optJSONObject("data")?.optJSONArray("movies") ?: return emptyList()
    val out = mutableListOf<SearchResultItem>()
    for (i in 0 until movies.length()) {
      val m = movies.getJSONObject(i)
      val title = m.optString("title_long", m.optString("title"))
      val torrents = m.optJSONArray("torrents") ?: continue
      for (tIdx in 0 until torrents.length()) {
        val t = torrents.getJSONObject(tIdx)
        val hash = t.optString("hash")
        val quality = t.optString("quality")
        out.add(
          SearchResultItem(
            id = "yts_${hash}_$quality",
            title = "$title [$quality]",
            sizeBytes = t.optLong("size_bytes", -1L),
            sourceName = src.name,
            category = "Movies",
            seeders = t.optInt("seeds", 0),
            leechers = t.optInt("peers", 0),
            downloadUrl = "magnet:?xt=urn:btih:$hash&dn=${Uri.encode("$title $quality")}",
            infoHash = hash,
            quality = quality,
            isTrustedUploader = true
          )
        )
      }
    }
    return out
  }

  private fun queryEztv(
    client: OkHttpClient,
    src: SearchSourceEntity,
    encodedQuery: String
  ): List<SearchResultItem> {
    val url = "https://eztvx.to/api/get-torrents?limit=40&page=1"
    val body = fetchString(client, url) ?: return emptyList()
    val torrents = JSONObject(body).optJSONArray("torrents") ?: return emptyList()
    val needle = Uri.decode(encodedQuery).lowercase()
    return (0 until torrents.length()).mapNotNull { i ->
      val t = torrents.getJSONObject(i)
      val title = t.optString("title")
      if (!title.lowercase().contains(needle)) return@mapNotNull null
      SearchResultItem(
        id = "eztv_${t.optString("id")}",
        title = title,
        sizeBytes = t.optString("size_bytes").toLongOrNull() ?: -1L,
        sourceName = src.name,
        category = "TV",
        seeders = t.optInt("seeds", 0),
        leechers = t.optInt("peers", 0),
        downloadUrl = t.optString("magnet_url"),
        infoHash = t.optString("hash"),
        isTrustedUploader = true
      )
    }
  }

  private fun queryTorrentsCsv(
    client: OkHttpClient,
    src: SearchSourceEntity,
    encodedQuery: String,
    category: String,
    limit: Int
  ): List<SearchResultItem> {
    val url = "https://torrents-csv.com/service/search?q=$encodedQuery&size=${limit.coerceAtMost(50)}"
    val body = fetchString(client, url) ?: return emptyList()
    val arr = JSONObject(body).optJSONArray("torrents") ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
      val t = arr.getJSONObject(i)
      val hash = t.optString("infohash").takeIf { it.isNotBlank() } ?: return@mapNotNull null
      val name = t.optString("name", hash)
      SearchResultItem(
        id = "tcsv_$hash",
        title = name,
        sizeBytes = t.optLong("size_bytes", -1L),
        sourceName = src.name,
        category = category,
        seeders = t.optInt("seeders", 0),
        leechers = t.optInt("leechers", 0),
        downloadUrl = "magnet:?xt=urn:btih:$hash&dn=${Uri.encode(name)}",
        infoHash = hash
      )
    }
  }

  private fun queryApibay(
    client: OkHttpClient,
    src: SearchSourceEntity,
    encodedQuery: String,
    trustedOnly: Boolean
  ): List<SearchResultItem> {
    val url = "https://apibay.org/q.php?q=$encodedQuery"
    val body = fetchString(client, url) ?: return emptyList()
    val arr = JSONArray(body)
    return (0 until arr.length()).mapNotNull { i ->
      val t = arr.getJSONObject(i)
      val name = t.optString("name")
      val hash = t.optString("info_hash")
      if (name.isBlank() || hash.isBlank() || hash == "0000000000000000000000000000000000000000") return@mapNotNull null
      val status = t.optString("status") // "vip", "trusted", "member"
      val isTrusted = status.equals("vip", true) || status.equals("trusted", true)
      if (trustedOnly && !isTrusted) return@mapNotNull null
      SearchResultItem(
        id = "tpb_$hash",
        title = name,
        sizeBytes = t.optString("size").toLongOrNull() ?: -1L,
        sourceName = src.name,
        category = "All",
        seeders = t.optString("seeders").toIntOrNull() ?: 0,
        leechers = t.optString("leechers").toIntOrNull() ?: 0,
        downloadUrl = "magnet:?xt=urn:btih:$hash&dn=${Uri.encode(name)}",
        infoHash = hash,
        isUnsafeSource = src.isUnsafe,
        isTrustedUploader = isTrusted
      )
    }
  }

  private fun querySolidTorrents(
    client: OkHttpClient,
    src: SearchSourceEntity,
    encodedQuery: String,
    category: String
  ): List<SearchResultItem> {
    val url = "https://solidtorrents.to/api/v1/search?q=$encodedQuery&sort=seeders"
    val body = fetchString(client, url) ?: return emptyList()
    val arr = JSONObject(body).optJSONArray("results") ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
      val t = arr.getJSONObject(i)
      val magnet = t.optString("magnet").takeIf { it.isNotBlank() } ?: return@mapNotNull null
      val swarm = t.optJSONObject("swarm")
      SearchResultItem(
        id = "solid_${t.optString("_id", i.toString())}",
        title = t.optString("title"),
        sizeBytes = t.optLong("size", -1L),
        sourceName = src.name,
        category = t.optString("category", category),
        seeders = swarm?.optInt("seeders", 0) ?: 0,
        leechers = swarm?.optInt("leechers", 0) ?: 0,
        downloadUrl = magnet,
        infoHash = t.optString("infohash"),
        isUnsafeSource = src.isUnsafe
      )
    }
  }

  private fun queryGenericHtmlIndex(
    client: OkHttpClient,
    src: SearchSourceEntity,
    encodedQuery: String,
    category: String
  ): List<SearchResultItem> {
    val searchUrl = src.endpointUrl.replace("{query}", encodedQuery)
    val html = fetchString(client, searchUrl) ?: return emptyList()
    val matches = Regex("href=[\"'](magnet:\\?xt=urn:btih:[^\"']+)[\"'][^>]*>([^<]*)", RegexOption.IGNORE_CASE).findAll(html)
    val out = mutableListOf<SearchResultItem>()
    matches.take(30).forEachIndexed { idx, m ->
      val magnet = m.groupValues[1].replace("&amp;", "&")
      val dn = Regex("dn=([^&]+)").find(magnet)?.groupValues?.getOrNull(1)?.let { Uri.decode(it) }
      val title = m.groupValues[2].trim().ifBlank { dn ?: "Result ${idx + 1}" }
      val hash = Regex("urn:btih:([a-zA-Z0-9]+)").find(magnet)?.groupValues?.getOrNull(1).orEmpty()
      out.add(
        SearchResultItem(
          id = "${src.id}_${idx}_$hash",
          title = title,
          sizeBytes = -1L,
          sourceName = src.name,
          category = category,
          seeders = 1,
          leechers = 0,
          downloadUrl = magnet,
          infoHash = hash,
          isUnsafeSource = src.isUnsafe
        )
      )
    }
    return out
  }

  private fun queryRssTorznab(
    client: OkHttpClient,
    src: SearchSourceEntity,
    url: String,
    category: String
  ): List<SearchResultItem> {
    val xml = fetchString(client, url) ?: return emptyList()
    val results = mutableListOf<SearchResultItem>()
    val parser = Xml.newPullParser()
    parser.setInput(xml.reader())
    var event = parser.eventType
    var inItem = false
    var title = ""
    var link = ""
    var size = -1L
    var seeders = 0
    var leechers = 0
    var hash = ""

    while (event != XmlPullParser.END_DOCUMENT) {
      when (event) {
        XmlPullParser.START_TAG -> {
          val tag = parser.name
          if (tag == "item") {
            inItem = true
            title = ""; link = ""; size = -1L; seeders = 0; leechers = 0; hash = ""
          } else if (inItem) {
            when (tag) {
              "title" -> title = parser.nextText().trim()
              "link" -> link = parser.nextText().trim()
              "nyaa:seeders" -> seeders = parser.nextText().toIntOrNull() ?: 0
              "nyaa:leechers" -> leechers = parser.nextText().toIntOrNull() ?: 0
              "nyaa:infoHash" -> hash = parser.nextText().trim()
              "enclosure" -> {
                val encUrl = parser.getAttributeValue(null, "url")
                if (!encUrl.isNullOrBlank()) link = encUrl
                val encLen = parser.getAttributeValue(null, "length")?.toLongOrNull()
                if (encLen != null && encLen > 0) size = encLen
              }
              "torznab:attr" -> {
                val attrName = parser.getAttributeValue(null, "name")
                val attrVal = parser.getAttributeValue(null, "value")
                when (attrName) {
                  "seeders" -> seeders = attrVal?.toIntOrNull() ?: seeders
                  "peers" -> leechers = attrVal?.toIntOrNull() ?: leechers
                  "size" -> size = attrVal?.toLongOrNull() ?: size
                  "magneturl" -> if (!attrVal.isNullOrBlank()) link = attrVal
                  "infohash" -> if (!attrVal.isNullOrBlank()) hash = attrVal
                }
              }
            }
          }
        }
        XmlPullParser.END_TAG -> {
          if (parser.name == "item" && inItem && title.isNotBlank() && link.isNotBlank()) {
            val magnetOrLink =
              if (hash.isNotBlank() && !link.startsWith("magnet:")) {
                "magnet:?xt=urn:btih:$hash&dn=${Uri.encode(title)}"
              } else link
            results.add(
              SearchResultItem(
                id = "${src.id}_${results.size}_$hash",
                title = title,
                sizeBytes = size,
                sourceName = src.name,
                category = category,
                seeders = seeders,
                leechers = leechers,
                downloadUrl = magnetOrLink,
                infoHash = hash,
                isUnsafeSource = src.isUnsafe,
                isTrustedUploader = !src.isUnsafe
              )
            )
            inItem = false
          }
        }
      }
      event = parser.next()
    }
    return results
  }

  private fun fetchString(client: OkHttpClient, url: String): String? {
    val req = Request.Builder().url(url).header("User-Agent", "UDM/1.5").build()
    client.newCall(req).execute().use { resp ->
      if (!resp.isSuccessful) return null
      return resp.body?.string()
    }
  }

  companion object {
    fun defaultSources(): List<SearchSourceEntity> {
      var order = 0
      fun src(
        id: String,
        name: String,
        cats: String,
        sub: String,
        mono: String,
        url: String,
        kind: String,
        enabled: Boolean,
        unsafe: Boolean = false,
        adult: Boolean = false
      ) =
        SearchSourceEntity(
          id = id,
          name = name,
          categorySupport = cats,
          endpointUrl = url,
          kind = kind,
          enabled = enabled,
          isBuiltIn = true,
          subtitle = sub,
          monogram = mono,
          isUnsafe = unsafe,
          isAdult = adult,
          sortOrder = order++
        )

      return listOf(
        // Default ON (6)
        src("knaben", "Knaben", "All,Movies,TV,Anime,Music,Apps,Books", "Everything", "KN", "https://api.knaben.org/v1", "KNABEN", true),
        src("archive", "Internet Archive", "All,Movies,TV,Music,Books", "Movies, Music, Books and more", "IA", "https://archive.org", "ARCHIVE", true),
        src("nyaa", "Nyaa", "Anime,Music,Books", "Anime, Music, Books and more", "NY", "https://nyaa.si/?page=rss&q={query}", "NYAA_RSS", true),
        src("yts", "YTS", "Movies", "Movies", "YT", "https://yts.mx", "YTS", true),
        src("gutenberg", "Project Gutenberg", "Books", "Books", "PG", "https://gutendex.com", "GUTENDEX", true),
        src("librivox", "LibriVox", "Books", "Books", "LV", "https://librivox.org", "LIBRIVOX", true),

        // Default OFF (34)
        src("torrents_csv", "Torrents-CSV", "All,Other,Movies,TV,Music,Apps", "Other", "TC", "https://torrents-csv.com", "TORRENTS_CSV", false),
        src("tpb", "The Pirate Bay", "All,Movies,TV,Music,Apps", "Many fake or malware uploads. Check comments before downloading.", "PB", "https://apibay.org", "APIBAY", false, unsafe = true),
        src("bitsearch", "BitSearch", "All,Movies,TV,Music,Apps", "Everything", "BS", "https://bitsearch.to/search?q={query}", "HTML_INDEX", false),
        src("linuxtracker", "LinuxTracker", "Apps", "Apps", "LT", "https://linuxtracker.org/rss.php?q={query}", "RSS_FEED", false),
        src("eztv", "EZTV", "TV", "TV", "EZ", "https://eztvx.to", "EZTV", false),
        src("subsplease", "SubsPlease", "Anime", "Anime", "SP", "https://subsplease.org/rss/?t&q={query}", "RSS_FEED", false),
        src("animetosho", "AnimeTosho", "Anime", "Anime", "AT", "https://feed.animetosho.org/rss2?q={query}", "RSS_FEED", false),
        src("1337x", "1337x", "All,Movies,TV,Music,Apps", "Some uploads are fake or carry malware. Check the comments and uploader.", "13", "https://1337x.to/search/{query}/1/", "HTML_INDEX", false, unsafe = true),
        src("tokyotoshokan", "Tokyo Toshokan", "Anime,Music,Books", "Anime, Music, Books and more", "TT", "https://www.tokyotosho.info/rss.php?q={query}", "RSS_FEED", false),
        src("nekobt", "NekoBT", "Anime", "Anime", "NK", "https://nekobt.to/search?q={query}", "HTML_INDEX", false),
        src("mikan", "Mikan", "Anime", "Anime", "MK", "https://mikanani.me/RSS/Search?searchstr={query}", "RSS_FEED", false),
        src("dmhy", "Dmhy", "Anime,Books,Apps", "Anime, Books, Games and more", "DM", "https://share.dmhy.org/topics/rss/rss.xml?keyword={query}", "RSS_FEED", false),
        src("bangumi_moe", "Bangumi Moe", "Anime", "Anime", "BM", "https://bangumi.moe/rss/search/{query}", "RSS_FEED", false),
        src("anilibria", "AniLibria", "Anime", "Anime", "AL", "https://anilibria.tv/search?q={query}", "HTML_INDEX", false),
        src("anirena", "AniRena", "Anime,Music,Books", "Anime, Music, Books and more", "AR", "https://www.anirena.com/rss.php?q={query}", "RSS_FEED", false),
        src("btsow", "Btsow", "All,Movies,TV,Music", "A search over the public DHT. Nobody checks what gets listed.", "BW", "https://btsow.motorcycles/search/{query}", "HTML_INDEX", false, unsafe = true),
        src("torrentkitty", "TorrentKitty", "All,Movies,TV", "A search over the public DHT. Nobody checks what gets listed.", "TK", "https://www.torrentkitty.tv/search/{query}/", "HTML_INDEX", false, unsafe = true),
        src("filemood", "FileMood", "All,Apps,Movies", "A search over the public DHT. Nobody checks what gets listed.", "FM", "https://filemood.com/search?q={query}", "HTML_INDEX", false, unsafe = true),
        src("fitgirl", "FitGirl Repacks", "Apps", "Games", "FG", "https://fitgirl-repacks.site/?s={query}&feed=rss2", "RSS_FEED", false),
        src("blueroms", "BlueRoms", "Apps", "Games", "BR", "https://blueroms.com/search?q={query}", "HTML_INDEX", false),
        src("audiobookbay", "AudioBookBay", "Books", "Books", "AB", "https://audiobookbay.lu/?s={query}", "HTML_INDEX", false),
        src("epublibre", "EpubLibre", "Books", "Books", "EL", "https://epublibre.org/catalogo/index/{query}", "HTML_INDEX", false),
        src("rutor", "Rutor", "All,Movies,TV,Apps", "Everything", "RU", "https://rutor.info/search/{query}", "HTML_INDEX", false),
        src("megapeer", "MegaPeer", "Movies,TV,Music", "Movies, TV, Music and more", "MP", "https://megapeer.ru/search?q={query}", "HTML_INDEX", false),
        src("oxtorrent", "OxTorrent", "Movies,TV,Music", "Movies, TV, Music and more", "OX", "https://oxtorrent.co/recherche/{query}", "HTML_INDEX", false),
        src("torrent9", "Torrent9", "Movies,TV,Music", "Movies, TV, Music and more", "T9", "https://torrent9.to/recherche/{query}", "HTML_INDEX", false),
        src("limetorrents", "LimeTorrents", "All,Movies,TV,Music,Apps", "Many uploads are fake or carry malware. Check the file list before downloading.", "LT", "https://www.limetorrents.lol/searchrss/{query}/", "RSS_FEED", false, unsafe = true),
        src("torrentdownloads", "TorrentDownloads", "All,Movies,TV,Music,Apps", "Everything", "TL", "https://www.torrentdownloads.me/rss.xml?type=search&search={query}", "RSS_FEED", false),
        src("torrentdownload", "TorrentDownload", "All,Movies,TV,Music,Apps", "Everything", "TD", "https://www.torrentdownload.info/feed?q={query}", "RSS_FEED", false),
        src("therarbg", "TheRarBg", "All,Movies,TV,Music,Apps", "Many uploads are fake or carry malware. Check the comments and uploader.", "RB", "https://therarbg.to/get-posts/keywords:{query}/", "HTML_INDEX", false, unsafe = true),
        src("ext", "Ext", "All,Movies,TV,Apps", "Everything", "EX", "https://ext.to/search/?q={query}", "HTML_INDEX", false),
        src("showrss", "ShowRSS", "TV", "TV", "SR", "https://showrss.info/other/all.rss", "RSS_FEED", false),
        src("distrowatch", "DistroWatch", "Apps", "Apps", "DW", "https://distrowatch.com/news/torrents.xml", "RSS_FEED", false),
        src("acgrip", "ACG.RIP", "Anime", "Anime", "AG", "https://acg.rip/.xml?term={query}", "RSS_FEED", false),
        // Adult-gated source (hidden unless Show adult sources is turned ON)
        src("sukebei", "Sukebei Nyaa", "All,Anime,Movies", "Adult", "SN", "https://sukebei.nyaa.si/?page=rss&q={query}", "NYAA_RSS", false, adult = true)
      )
    }
  }
}
