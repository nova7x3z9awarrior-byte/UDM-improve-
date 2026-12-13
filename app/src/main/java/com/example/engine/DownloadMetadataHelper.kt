package com.example.engine

import com.squareup.moshi.Moshi
import org.json.JSONArray
import org.json.JSONObject

internal data class ChunkRange(val start: Long, val end: Long, @Volatile var currentOffset: Long)

/**
 * Serialization and HTTP resume-validation helpers extracted from HttpDownloadEngine
 * so per-item metadata, chunk progress, and HTTP Content-Range/ETag checks remain modular.
 */
internal object DownloadMetadataHelper {
  private val optionsJsonAdapter by lazy {
    Moshi.Builder().build().adapter(Map::class.java)
  }

  fun encodeItemOptions(options: ItemDownloadOptions): String {
    val map = LinkedHashMap<String, Any>()
    options.wifiOnly?.let { map["wifiOnly"] = it }
    options.retryEnabled?.let { map["retryEnabled"] = it }
    if (options.proxyAddress.isNotBlank()) map["proxy"] = options.proxyAddress.trim()
    if (options.customTreeUri.isNotBlank()) map["customTreeUri"] = options.customTreeUri.trim()
    if (options.targetSubfolder.isNotBlank()) map["targetSubfolder"] = options.targetSubfolder.trim()
    if (options.overwriteExisting) map["overwriteExisting"] = true
    return if (map.isEmpty()) "" else optionsJsonAdapter.toJson(map)
  }

  fun parseItemOptions(metaJson: String): ItemDownloadOptions {
    if (metaJson.isBlank()) return ItemDownloadOptions()
    return runCatching {
      @Suppress("UNCHECKED_CAST")
      val map = optionsJsonAdapter.fromJson(metaJson) as? Map<String, Any?> ?: return ItemDownloadOptions()
      ItemDownloadOptions(
        wifiOnly = map["wifiOnly"] as? Boolean,
        retryEnabled = map["retryEnabled"] as? Boolean,
        proxyAddress = (map["proxy"] as? String).orEmpty(),
        customTreeUri = (map["customTreeUri"] as? String).orEmpty(),
        targetSubfolder = (map["targetSubfolder"] as? String).orEmpty(),
        overwriteExisting = (map["overwriteExisting"] as? Boolean) == true
      )
    }.getOrDefault(ItemDownloadOptions())
  }

  fun savedChunkCount(metaJson: String): Int {
    if (metaJson.isBlank()) return 0
    return runCatching {
      JSONObject(metaJson).optJSONArray("chunks")?.length() ?: 0
    }.getOrDefault(0)
  }

  fun loadOrInitChunks(metaJson: String, total: Long, parts: Int): List<ChunkRange> {
    val safeParts = parts.coerceAtLeast(1)
    if (metaJson.isNotBlank() && total > 0L) {
      runCatching {
        val obj = JSONObject(metaJson)
        val arr = obj.optJSONArray("chunks")
        if (arr != null && arr.length() == safeParts && arr.length() > 0) {
          val parsed =
            (0 until arr.length()).map { i ->
              val c = arr.getJSONObject(i)
              ChunkRange(c.getLong("s"), c.getLong("e"), c.getLong("c"))
            }
          val isContiguous =
            parsed.first().start == 0L &&
              parsed.last().end == total - 1L &&
              parsed.indices.all { idx ->
                val cur = parsed[idx]
                val validBounds = cur.start in 0L..cur.end && cur.currentOffset in cur.start..(cur.end + 1L)
                val validChain = idx == 0 || cur.start == parsed[idx - 1].end + 1L
                validBounds && validChain
              }
          if (isContiguous) return parsed
        }
      }
    }
    if (total <= 0L) return emptyList()
    val chunkSize = total / safeParts
    return (0 until safeParts).map { idx ->
      val start = idx * chunkSize
      val end = if (idx == safeParts - 1) total - 1 else ((idx + 1) * chunkSize) - 1
      ChunkRange(start, end, start)
    }
  }

  fun serializeChunks(chunks: List<ChunkRange>, existingMeta: String = ""): String {
    val arr = JSONArray()
    chunks.forEach { c ->
      arr.put(
        JSONObject().apply {
          put("s", c.start)
          put("e", c.end)
          put("c", c.currentOffset)
        }
      )
    }
    val obj =
      if (existingMeta.isNotBlank()) runCatching { JSONObject(existingMeta) }.getOrDefault(JSONObject())
      else JSONObject()
    return obj.put("chunks", arr).toString()
  }

  fun hasChunksMeta(metaJson: String): Boolean {
    if (metaJson.isBlank()) return false
    return runCatching {
      val arr = JSONObject(metaJson).optJSONArray("chunks")
      arr != null && arr.length() > 0
    }.getOrDefault(false)
  }

  fun firstContiguousChunkOffset(metaJson: String): Long {
    if (metaJson.isBlank()) return 0L
    return runCatching {
      val arr = JSONObject(metaJson).optJSONArray("chunks") ?: return 0L
      if (arr.length() == 0) return 0L
      val first = arr.getJSONObject(0)
      val s = first.optLong("s", -1L)
      val e = first.optLong("e", -1L)
      val c = first.optLong("c", 0L)
      if (s == 0L && e >= 0L) c.coerceIn(0L, e + 1L) else 0L
    }.getOrDefault(0L)
  }

  fun clearChunksInMeta(existingMeta: String): String {
    if (existingMeta.isBlank()) return ""
    return runCatching {
      JSONObject(existingMeta).apply { remove("chunks") }.toString()
    }.getOrDefault("")
  }

  fun parseUnsatisfiableTotal(header: String?): Long {
    if (header.isNullOrBlank()) return -1L
    val match = Regex("bytes\\s+\\*/(\\d+)", RegexOption.IGNORE_CASE).find(header.trim()) ?: return -1L
    return match.groupValues[1].toLongOrNull() ?: -1L
  }

  fun isValidContentRange(header: String?, expectedStart: Long, expectedTotal: Long = -1L): Boolean {
    if (header.isNullOrBlank()) return false
    val match = Regex("bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)", RegexOption.IGNORE_CASE).find(header.trim())
      ?: return false
    val start = match.groupValues[1].toLongOrNull() ?: return false
    val end = match.groupValues[2].toLongOrNull() ?: return false
    if (start != expectedStart || end < start) return false
    val totalToken = match.groupValues[3]
    if (totalToken != "*") {
      val total = totalToken.toLongOrNull() ?: return false
      if (end >= total) return false
      if (expectedTotal > 0L && total != expectedTotal) return false
    }
    return true
  }

  fun hasRemoteValidatorChanged(
    previousETag: String,
    newETag: String,
    previousLastModified: String,
    newLastModified: String
  ): Boolean {
    if (previousETag.isNotBlank() && newETag.isNotBlank() && previousETag != newETag) return true
    if (previousLastModified.isNotBlank() && newLastModified.isNotBlank() && previousLastModified != newLastModified) {
      return true
    }
    return false
  }

  fun totalChunksDownloaded(metaJson: String): Long {
    if (metaJson.isBlank()) return 0L
    return runCatching {
      val arr = JSONObject(metaJson).optJSONArray("chunks") ?: return 0L
      var sum = 0L
      for (i in 0 until arr.length()) {
        val c = arr.getJSONObject(i)
        val start = c.optLong("s", 0L)
        val curr = c.optLong("c", start)
        sum += (curr - start).coerceAtLeast(0L)
      }
      sum
    }.getOrDefault(0L)
  }

  fun computeSmoothedSpeed(
    previousBytesPerSec: Double,
    instantBytesPerSec: Double,
    alpha: Double = 0.35
  ): Double {
    if (instantBytesPerSec <= 0.0) return previousBytesPerSec * (1.0 - alpha)
    return if (previousBytesPerSec <= 0.0) instantBytesPerSec
    else (alpha * instantBytesPerSec) + ((1.0 - alpha) * previousBytesPerSec)
  }

  fun isHourInScheduleWindow(hour: Int, startHour: Int, endHour: Int): Boolean {
    if (startHour == endHour) return true
    return if (startHour < endHour) {
      hour in startHour until endHour
    } else {
      hour >= startHour || hour < endHour
    }
  }
}
