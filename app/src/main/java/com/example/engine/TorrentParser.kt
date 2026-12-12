package com.example.engine

import android.net.Uri
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Locale

data class TorrentFileEntry(
  val index: Int,
  val path: String,
  val sizeBytes: Long,
  val selected: Boolean = true,
  val priority: Int = 1 // 0 = skip, 1 = normal, 2 = high
)

data class ParsedTorrent(
  val infoHash: String,
  val name: String,
  val totalBytes: Long,
  val pieceLength: Long,
  val trackers: List<String>,
  val files: List<TorrentFileEntry>,
  val isMagnet: Boolean,
  val rawUriOrPath: String
)

/**
 * Pure Kotlin Bencode decoder & Magnet URI parser producing real info-hashes,
 * multi-file trees, piece lengths, and tracker lists.
 */
object TorrentParser {

  fun isMagnetUri(input: String): Boolean =
    input.trim().startsWith("magnet:?", ignoreCase = true)

  fun isTorrentUrl(input: String): Boolean {
    val clean = input.trim().substringBefore('?').lowercase(Locale.US)
    return clean.endsWith(".torrent")
  }

  fun parseMagnet(magnetUri: String): ParsedTorrent? {
    if (!isMagnetUri(magnetUri)) return null
    val uri = runCatching { Uri.parse(magnetUri.trim()) }.getOrNull() ?: return null
    val xtValues = uri.getQueryParameters("xt")
    val btih =
      xtValues
        .firstOrNull { it.startsWith("urn:btih:", ignoreCase = true) }
        ?.substringAfter("urn:btih:", "")
        ?.trim()
        .orEmpty()
    if (btih.isBlank()) return null

    val name = uri.getQueryParameter("dn")?.takeIf { it.isNotBlank() } ?: "Magnet $btih"
    val trackers = uri.getQueryParameters("tr").distinct()
    val xl = uri.getQueryParameter("xl")?.toLongOrNull() ?: -1L
    return ParsedTorrent(
      infoHash = btih.lowercase(Locale.US),
      name = name,
      totalBytes = xl,
      pieceLength = 0L,
      trackers = trackers,
      files =
        listOf(
          TorrentFileEntry(
            index = 0,
            path = name,
            sizeBytes = if (xl > 0) xl else -1L,
            selected = true
          )
        ),
      isMagnet = true,
      rawUriOrPath = magnetUri.trim()
    )
  }

  fun parseTorrentBytes(bytes: ByteArray, sourceRef: String): ParsedTorrent? {
    if (bytes.isEmpty()) return null
    return runCatching {
        val decoder = BencodeDecoder(bytes)
        val root = decoder.decodeNext() as? Map<*, *> ?: return null
        val infoSpan = decoder.lastInfoSpan
        val infoHash =
          if (infoSpan != null) {
            val digest = MessageDigest.getInstance("SHA-1")
            digest.update(bytes, infoSpan.first, infoSpan.second - infoSpan.first)
            digest.digest().joinToString("") { "%02x".format(it) }
          } else {
            ""
          }

        @Suppress("UNCHECKED_CAST")
        val infoMap = root["info"] as? Map<String, Any?> ?: return null
        val nameBytes = infoMap["name"] as? ByteArray
        val name = nameBytes?.toString(Charsets.UTF_8) ?: "Torrent_$infoHash"
        val pieceLength = (infoMap["piece length"] as? Long) ?: 0L

        val trackers = mutableListOf<String>()
        (root["announce"] as? ByteArray)?.toString(Charsets.UTF_8)?.let { trackers.add(it) }
        (root["announce-list"] as? List<*>)?.forEach { tier ->
          (tier as? List<*>)?.forEach { item ->
            (item as? ByteArray)?.toString(Charsets.UTF_8)?.let { trackers.add(it) }
          }
        }

        val files = mutableListOf<TorrentFileEntry>()
        @Suppress("UNCHECKED_CAST")
        val multiFiles = infoMap["files"] as? List<Map<String, Any?>>
        val totalBytes: Long
        if (multiFiles != null) {
          var sum = 0L
          multiFiles.forEachIndexed { idx, fileDict ->
            val len = (fileDict["length"] as? Long) ?: 0L
            sum += len
            val pathParts =
              (fileDict["path"] as? List<*>)?.mapNotNull {
                (it as? ByteArray)?.toString(Charsets.UTF_8)
              } ?: listOf("file_$idx")
            files.add(
              TorrentFileEntry(
                index = idx,
                path = pathParts.joinToString("/"),
                sizeBytes = len,
                selected = true
              )
            )
          }
          totalBytes = sum
        } else {
          val len = (infoMap["length"] as? Long) ?: -1L
          totalBytes = len
          files.add(TorrentFileEntry(index = 0, path = name, sizeBytes = len, selected = true))
        }

        ParsedTorrent(
          infoHash = infoHash,
          name = name,
          totalBytes = totalBytes,
          pieceLength = pieceLength,
          trackers = trackers.distinct(),
          files = files,
          isMagnet = false,
          rawUriOrPath = sourceRef
        )
      }
      .getOrNull()
  }

  private class BencodeDecoder(private val data: ByteArray) {
    private var pos = 0
    var lastInfoSpan: Pair<Int, Int>? = null

    fun decodeNext(): Any? {
      if (pos >= data.size) return null
      return when (data[pos].toInt().toChar()) {
        'i' -> decodeInt()
        'l' -> decodeList()
        'd' -> decodeDict()
        in '0'..'9' -> decodeBytes()
        else -> throw IllegalArgumentException("Invalid bencode token at $pos")
      }
    }

    private fun decodeInt(): Long {
      pos++ // skip 'i'
      val end = findChar('e')
      val value = String(data, pos, end - pos, Charsets.US_ASCII).toLong()
      pos = end + 1
      return value
    }

    private fun decodeBytes(): ByteArray {
      val colon = findChar(':')
      val length = String(data, pos, colon - pos, Charsets.US_ASCII).toInt()
      pos = colon + 1
      val out = data.copyOfRange(pos, (pos + length).coerceAtMost(data.size))
      pos += length
      return out
    }

    private fun decodeList(): List<Any?> {
      pos++ // skip 'l'
      val list = mutableListOf<Any?>()
      while (pos < data.size && data[pos].toInt().toChar() != 'e') {
        list.add(decodeNext())
      }
      if (pos < data.size) pos++
      return list
    }

    private fun decodeDict(): Map<String, Any?> {
      pos++ // skip 'd'
      val map = LinkedHashMap<String, Any?>()
      while (pos < data.size && data[pos].toInt().toChar() != 'e') {
        val key = decodeBytes().toString(Charsets.UTF_8)
        val valueStart = pos
        val value = decodeNext()
        val valueEnd = pos
        if (key == "info") {
          lastInfoSpan = valueStart to valueEnd
        }
        map[key] = value
      }
      if (pos < data.size) pos++
      return map
    }

    private fun findChar(target: Char): Int {
      var i = pos
      while (i < data.size) {
        if (data[i].toInt().toChar() == target) return i
        i++
      }
      throw IllegalArgumentException("Expected '$target' from $pos")
    }
  }
}
