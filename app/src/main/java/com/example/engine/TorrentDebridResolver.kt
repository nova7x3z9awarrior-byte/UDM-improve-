package com.example.engine

import android.content.Context
import android.net.Uri
import com.example.data.SecureCrypto
import com.example.data.UdmSettings
import kotlinx.coroutines.delay
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

data class ResolvedDebridDownload(
  val provider: String,
  val directUrl: String,
  val fileName: String,
  val fileSize: Long = -1L,
  val mimeType: String = "application/octet-stream"
)

sealed class DebridResolveResult {
  data class Success(val downloads: List<ResolvedDebridDownload>) : DebridResolveResult()
  data class Failure(val reason: String, val retryable: Boolean = true) : DebridResolveResult()
}

class TorrentDebridResolver(
  private val context: Context,
  private val client: OkHttpClient,
  private val realDebridBaseUrl: String = "https://api.real-debrid.com/rest/1.0",
  private val torBoxBaseUrl: String = "https://api.torbox.app/v1/api",
  private val allDebridBaseUrl: String = "https://api.alldebrid.com/v4",
  private val decryptToken: (String) -> String = { SecureCrypto.decrypt(it) }
) {
  fun hasConfiguredProvider(settings: UdmSettings): Boolean {
    val rd = decryptToken(settings.realDebridTokenEnc).trim()
    val tb = decryptToken(settings.torBoxTokenEnc).trim()
    val ad = decryptToken(settings.allDebridTokenEnc).trim()
    return rd.isNotBlank() || tb.isNotBlank() || ad.isNotBlank()
  }

  suspend fun resolveMagnetOrTorrent(
    magnetOrUrl: String,
    infoHash: String,
    preferredFileName: String = "",
    selectedFilePaths: Set<String> = emptySet(),
    settings: UdmSettings
  ): DebridResolveResult {
    val effectiveMagnet =
      if (magnetOrUrl.startsWith("magnet:", ignoreCase = true)) {
        magnetOrUrl
      } else if (infoHash.isNotBlank()) {
        val dn = Uri.encode(preferredFileName.ifBlank { infoHash })
        "magnet:?xt=urn:btih:$infoHash&dn=$dn"
      } else {
        return DebridResolveResult.Failure("Invalid magnet or torrent info-hash", retryable = false)
      }

    val rdToken = decryptToken(settings.realDebridTokenEnc).trim()
    val tbToken = decryptToken(settings.torBoxTokenEnc).trim()
    val adKey = decryptToken(settings.allDebridTokenEnc).trim()

    if (rdToken.isBlank() && tbToken.isBlank() && adKey.isBlank()) {
      return DebridResolveResult.Failure(
        "Configure Real-Debrid, TorBox, or AllDebrid in Settings → Debrid",
        retryable = false
      )
    }

    var lastFailure: DebridResolveResult.Failure? = null

    if (rdToken.isNotBlank()) {
      when (val res = resolveViaRealDebrid(rdToken, effectiveMagnet, selectedFilePaths)) {
        is DebridResolveResult.Success -> return res
        is DebridResolveResult.Failure -> lastFailure = res
      }
    }
    if (tbToken.isNotBlank()) {
      when (val res = resolveViaTorBox(tbToken, effectiveMagnet, selectedFilePaths)) {
        is DebridResolveResult.Success -> return res
        is DebridResolveResult.Failure -> lastFailure = res
      }
    }
    if (adKey.isNotBlank()) {
      when (val res = resolveViaAllDebrid(adKey, effectiveMagnet, selectedFilePaths)) {
        is DebridResolveResult.Success -> return res
        is DebridResolveResult.Failure -> lastFailure = res
      }
    }

    return lastFailure ?: DebridResolveResult.Failure("Debrid resolution failed")
  }

  private suspend fun resolveViaRealDebrid(
    token: String,
    magnet: String,
    selectedFilePaths: Set<String>
  ): DebridResolveResult {
    val addBody = FormBody.Builder().add("magnet", magnet).build()
    val addReq =
      Request.Builder()
        .url("$realDebridBaseUrl/torrents/addMagnet")
        .header("Authorization", "Bearer $token")
        .post(addBody)
        .build()

    val torrentId =
      runCatching {
        client.newCall(addReq).execute().use { resp ->
          if (resp.code == 401 || resp.code == 403) {
            return DebridResolveResult.Failure("Real-Debrid token rejected (HTTP ${resp.code})", retryable = false)
          }
          if (!resp.isSuccessful) {
            return DebridResolveResult.Failure("Real-Debrid error (HTTP ${resp.code})", retryable = true)
          }
          JSONObject(resp.body?.string().orEmpty()).optString("id")
        }
      }.getOrElse {
        return DebridResolveResult.Failure(it.message ?: "Real-Debrid connection failed", retryable = true)
      }

    if (torrentId.isBlank()) {
      return DebridResolveResult.Failure("Real-Debrid did not return a torrent ID", retryable = false)
    }

    // Fetch torrent info to resolve selected file IDs
    var infoJson = fetchRdTorrentInfo(token, torrentId)
    val filesSelection = resolveRdSelectedFileIds(infoJson, selectedFilePaths)
    val selectBody = FormBody.Builder().add("files", filesSelection).build()
    val selectReq =
      Request.Builder()
        .url("$realDebridBaseUrl/torrents/selectFiles/$torrentId")
        .header("Authorization", "Bearer $token")
        .post(selectBody)
        .build()
    runCatching { client.newCall(selectReq).execute().close() }

    // Poll briefly for instant cached links
    for (poll in 0 until 5) {
      infoJson = fetchRdTorrentInfo(token, torrentId)
      val status = infoJson?.optString("status").orEmpty()
      val links = infoJson?.optJSONArray("links")
      if (links != null && links.length() > 0) {
        val unrestricted = ArrayList<ResolvedDebridDownload>(links.length())
        for (i in 0 until links.length()) {
          val restrictedLink = links.optString(i)
          if (restrictedLink.isBlank()) continue
          unrestrictRdLink(token, restrictedLink)?.let { unrestricted.add(it) }
        }
        if (unrestricted.isNotEmpty()) {
          return DebridResolveResult.Success(unrestricted)
        }
        return DebridResolveResult.Failure("Real-Debrid failed to unrestrict torrent link", retryable = true)
      }
      if (status == "magnet_error" || status == "error" || status == "virus" || status == "dead") {
        return DebridResolveResult.Failure("Real-Debrid torrent error: $status", retryable = false)
      }
      if (poll < 4) delay(700L)
    }

    val statusLabel = infoJson?.optString("status").orEmpty().ifBlank { "queued" }
    val pct = infoJson?.optDouble("progress", 0.0)?.toInt() ?: 0
    return DebridResolveResult.Failure(
      "Real-Debrid caching in progress ($statusLabel, $pct%). Tap resume to check again.",
      retryable = true
    )
  }

  private fun fetchRdTorrentInfo(token: String, torrentId: String): JSONObject? =
    runCatching {
      val req =
        Request.Builder()
          .url("$realDebridBaseUrl/torrents/info/$torrentId")
          .header("Authorization", "Bearer $token")
          .build()
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) null
        else JSONObject(resp.body?.string().orEmpty())
      }
    }.getOrNull()

  private fun resolveRdSelectedFileIds(infoJson: JSONObject?, selectedPaths: Set<String>): String {
    if (infoJson == null || selectedPaths.isEmpty()) return "all"
    val arr = infoJson.optJSONArray("files") ?: return "all"
    val ids = mutableListOf<String>()
    for (i in 0 until arr.length()) {
      val f = arr.optJSONObject(i) ?: continue
      val path = f.optString("path").trimStart('/')
      if (selectedPaths.any { sel ->
          val cleanSel = sel.trimStart('/')
          path.equals(cleanSel, ignoreCase = true) || path.endsWith("/$cleanSel", ignoreCase = true)
        }
      ) {
        val id = f.optInt("id", -1)
        if (id > 0) ids.add(id.toString())
      }
    }
    return if (ids.isNotEmpty()) ids.joinToString(",") else "all"
  }

  private fun unrestrictRdLink(token: String, link: String): ResolvedDebridDownload? =
    runCatching {
      val body = FormBody.Builder().add("link", link).build()
      val req =
        Request.Builder()
          .url("$realDebridBaseUrl/unrestrict/link")
          .header("Authorization", "Bearer $token")
          .post(body)
          .build()
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return@use null
        val obj = JSONObject(resp.body?.string().orEmpty())
        val dl = obj.optString("download")
        if (dl.isBlank()) return@use null
        ResolvedDebridDownload(
          provider = "Real-Debrid",
          directUrl = dl,
          fileName = obj.optString("filename").ifBlank { FormatUtils.guessFileName(dl) },
          fileSize = obj.optLong("filesize", -1L),
          mimeType = obj.optString("mimeType").ifBlank { "application/octet-stream" }
        )
      }
    }.getOrNull()

  private suspend fun resolveViaTorBox(
    token: String,
    magnet: String,
    selectedFilePaths: Set<String>
  ): DebridResolveResult {
    val createBody = FormBody.Builder().add("magnet", magnet).build()
    val createReq =
      Request.Builder()
        .url("$torBoxBaseUrl/torrents/createtorrent")
        .header("Authorization", "Bearer $token")
        .post(createBody)
        .build()

    val torrentId =
      runCatching {
        client.newCall(createReq).execute().use { resp ->
          if (resp.code == 401 || resp.code == 403) {
            return DebridResolveResult.Failure("TorBox token rejected (HTTP ${resp.code})", retryable = false)
          }
          if (!resp.isSuccessful) {
            return DebridResolveResult.Failure("TorBox error (HTTP ${resp.code})", retryable = true)
          }
          val root = JSONObject(resp.body?.string().orEmpty())
          root.optJSONObject("data")?.optLong("torrent_id", -1L)?.takeIf { it > 0L }
        }
      }.getOrElse {
        return DebridResolveResult.Failure(it.message ?: "TorBox connection failed", retryable = true)
      } ?: return DebridResolveResult.Failure("TorBox did not return a torrent ID", retryable = true)

    for (poll in 0 until 4) {
      val listReq =
        Request.Builder()
          .url("$torBoxBaseUrl/torrents/mylist?id=$torrentId")
          .header("Authorization", "Bearer $token")
          .build()
      val itemObj =
        runCatching {
          client.newCall(listReq).execute().use { resp ->
            if (!resp.isSuccessful) null
            else {
              val data = JSONObject(resp.body?.string().orEmpty()).opt("data")
              when (data) {
                is JSONObject -> data
                is org.json.JSONArray -> data.optJSONObject(0)
                else -> null
              }
            }
          }
        }.getOrNull()

      if (itemObj != null && itemObj.optBoolean("download_present", false)) {
        val files = itemObj.optJSONArray("files")
        var bestFileId = 0L
        var bestName = itemObj.optString("name", "torrent_download")
        var bestSize = itemObj.optLong("size", -1L)
        if (files != null && files.length() > 0) {
          val matching = mutableListOf<JSONObject>()
          for (i in 0 until files.length()) {
            val f = files.optJSONObject(i) ?: continue
            val shortName = f.optString("short_name", f.optString("name"))
            if (selectedFilePaths.isEmpty() || selectedFilePaths.any { shortName.contains(it, ignoreCase = true) }) {
              matching.add(f)
            }
          }
          val picked =
            (if (matching.isNotEmpty()) matching else listOfNotNull(files.optJSONObject(0)))
              .maxByOrNull { it.optLong("size", 0L) }
          if (picked != null) {
            bestFileId = picked.optLong("id", 0L)
            bestName = picked.optString("short_name", picked.optString("name", bestName))
            bestSize = picked.optLong("size", bestSize)
          }
        }

        val dlReq =
          Request.Builder()
            .url("$torBoxBaseUrl/torrents/requestdl?token=${Uri.encode(token)}&torrent_id=$torrentId&file_id=$bestFileId")
            .build()
        val directUrl =
          runCatching {
            client.newCall(dlReq).execute().use { resp ->
              if (!resp.isSuccessful) null
              else JSONObject(resp.body?.string().orEmpty()).optString("data")
            }
          }.getOrNull()

        if (!directUrl.isNullOrBlank()) {
          return DebridResolveResult.Success(
            listOf(
              ResolvedDebridDownload(
                provider = "TorBox",
                directUrl = directUrl,
                fileName = FormatUtils.sanitizeFileName(bestName),
                fileSize = bestSize
              )
            )
          )
        }
      }
      if (poll < 3) delay(700L)
    }

    return DebridResolveResult.Failure("TorBox torrent is still caching. Retry shortly.", retryable = true)
  }

  private suspend fun resolveViaAllDebrid(
    apiKey: String,
    magnet: String,
    selectedFilePaths: Set<String>
  ): DebridResolveResult {
    val uploadReq =
      Request.Builder()
        .url("$allDebridBaseUrl/magnet/upload?agent=UDM&apikey=${Uri.encode(apiKey)}&magnets[]=${Uri.encode(magnet)}")
        .build()

    val magnetId =
      runCatching {
        client.newCall(uploadReq).execute().use { resp ->
          if (resp.code == 401 || resp.code == 403) {
            return DebridResolveResult.Failure("AllDebrid key rejected (HTTP ${resp.code})", retryable = false)
          }
          if (!resp.isSuccessful) {
            return DebridResolveResult.Failure("AllDebrid error (HTTP ${resp.code})", retryable = true)
          }
          val root = JSONObject(resp.body?.string().orEmpty())
          val first = root.optJSONObject("data")?.optJSONArray("magnets")?.optJSONObject(0)
          first?.optLong("id", -1L)?.takeIf { it > 0L }
        }
      }.getOrElse {
        return DebridResolveResult.Failure(it.message ?: "AllDebrid connection failed", retryable = true)
      } ?: return DebridResolveResult.Failure("AllDebrid did not accept magnet", retryable = true)

    for (poll in 0 until 4) {
      val statusReq =
        Request.Builder()
          .url("$allDebridBaseUrl/magnet/status?agent=UDM&apikey=${Uri.encode(apiKey)}&id=$magnetId")
          .build()
      val magnetObj =
        runCatching {
          client.newCall(statusReq).execute().use { resp ->
            if (!resp.isSuccessful) null
            else JSONObject(resp.body?.string().orEmpty()).optJSONObject("data")?.optJSONObject("magnets")
          }
        }.getOrNull()

      if (magnetObj != null && magnetObj.optInt("statusCode", 0) == 4) {
        val links = magnetObj.optJSONArray("links")
        if (links != null && links.length() > 0) {
          val resolved = mutableListOf<ResolvedDebridDownload>()
          for (i in 0 until links.length()) {
            val lObj = links.optJSONObject(i) ?: continue
            val linkUrl = lObj.optString("link")
            val fname = lObj.optString("filename")
            if (linkUrl.isBlank()) continue
            if (selectedFilePaths.isNotEmpty() && selectedFilePaths.none { fname.contains(it, ignoreCase = true) }) {
              continue
            }
            unlockAllDebridLink(apiKey, linkUrl)?.let { resolved.add(it) }
          }
          if (resolved.isEmpty() && links.length() > 0) {
            val firstLink = links.optJSONObject(0)?.optString("link").orEmpty()
            if (firstLink.isNotBlank()) unlockAllDebridLink(apiKey, firstLink)?.let { resolved.add(it) }
          }
          if (resolved.isNotEmpty()) return DebridResolveResult.Success(resolved)
        }
      }
      if (poll < 3) delay(700L)
    }

    return DebridResolveResult.Failure("AllDebrid torrent is still downloading on remote cache.", retryable = true)
  }

  private fun unlockAllDebridLink(apiKey: String, linkUrl: String): ResolvedDebridDownload? =
    runCatching {
      val req =
        Request.Builder()
          .url("$allDebridBaseUrl/link/unlock?agent=UDM&apikey=${Uri.encode(apiKey)}&link=${Uri.encode(linkUrl)}")
          .build()
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return@use null
        val data = JSONObject(resp.body?.string().orEmpty()).optJSONObject("data") ?: return@use null
        val dl = data.optString("link")
        if (dl.isBlank()) return@use null
        ResolvedDebridDownload(
          provider = "AllDebrid",
          directUrl = dl,
          fileName = data.optString("filename").ifBlank { FormatUtils.guessFileName(dl) },
          fileSize = data.optLong("filesize", -1L)
        )
      }
    }.getOrNull()
}
