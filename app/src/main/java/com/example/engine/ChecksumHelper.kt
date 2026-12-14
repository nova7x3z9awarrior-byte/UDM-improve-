package com.example.engine

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest
import org.json.JSONObject

data class FileChecksums(
  val sha256: String,
  val md5: String
)

/**
 * Streaming MD5 & SHA-256 digest helper supporting File and content:// Uri sources,
 * metadata JSON persistence, and case-insensitive hash verification.
 */
object ChecksumHelper {
  private const val BUFFER_SIZE = 256 * 1024

  fun computeHashes(file: File): FileChecksums? {
    if (!file.exists() || !file.isFile) return null
    return runCatching {
      FileInputStream(file).use { stream -> computeFromStream(stream) }
    }.getOrNull()
  }

  fun computeStreamingChecksums(file: File): FileChecksums? = computeHashes(file)

  fun computeHashes(context: Context, uri: Uri): FileChecksums? {
    return runCatching {
      context.contentResolver.openInputStream(uri)?.use { stream -> computeFromStream(stream) }
    }.getOrNull()
  }

  fun computeFromStream(input: InputStream): FileChecksums {
    val shaDigest = MessageDigest.getInstance("SHA-256")
    val md5Digest = MessageDigest.getInstance("MD5")
    val buffer = ByteArray(BUFFER_SIZE)
    while (true) {
      val read = input.read(buffer)
      if (read <= 0) break
      shaDigest.update(buffer, 0, read)
      md5Digest.update(buffer, 0, read)
    }
    return FileChecksums(
      sha256 = shaDigest.digest().toHex(),
      md5 = md5Digest.digest().toHex()
    )
  }

  fun verifyChecksum(actual: FileChecksums, expectedRaw: String): Boolean {
    val cleaned =
      expectedRaw
        .trim()
        .removePrefix("sha256:")
        .removePrefix("SHA256:")
        .removePrefix("sha-256:")
        .removePrefix("SHA-256:")
        .removePrefix("md5:")
        .removePrefix("MD5:")
        .replace(" ", "")
        .replace("-", "")
        .lowercase()
    if (cleaned.isBlank()) return false
    return when (cleaned.length) {
      64 -> actual.sha256.equals(cleaned, ignoreCase = true)
      32 -> actual.md5.equals(cleaned, ignoreCase = true)
      else -> actual.sha256.equals(cleaned, ignoreCase = true) || actual.md5.equals(cleaned, ignoreCase = true)
    }
  }

  fun mergeChecksumsIntoMeta(existingMeta: String, checksums: FileChecksums): String {
    val obj =
      if (existingMeta.isNotBlank()) runCatching { JSONObject(existingMeta) }.getOrDefault(JSONObject())
      else JSONObject()
    obj.put("sha256", checksums.sha256)
    obj.put("md5", checksums.md5)
    return obj.toString()
  }

  fun readChecksumsFromMeta(metaJson: String): FileChecksums? {
    if (metaJson.isBlank()) return null
    return runCatching {
      val obj = JSONObject(metaJson)
      val sha = obj.optString("sha256", "")
      val md5 = obj.optString("md5", "")
      if (sha.isBlank() && md5.isBlank()) null else FileChecksums(sha256 = sha, md5 = md5)
    }.getOrNull()
  }

  fun parseServerChecksumHeaders(
    contentMd5: String?,
    digest: String?,
    reprDigest: String?
  ): String? {
    if (!reprDigest.isNullOrBlank()) {
      Regex("""sha-256=:([A-Za-z0-9+/=_-]+):""", RegexOption.IGNORE_CASE)
        .find(reprDigest)
        ?.groupValues
        ?.getOrNull(1)
        ?.let { b64 ->
          decodeBase64Compat(b64)?.takeIf { it.size == 32 }?.let { return "sha256:${it.toHex()}" }
        }
    }
    if (!digest.isNullOrBlank()) {
      Regex("""sha-256=([A-Za-z0-9+/=_-]+)""", RegexOption.IGNORE_CASE)
        .find(digest)
        ?.groupValues
        ?.getOrNull(1)
        ?.let { b64 ->
          decodeBase64Compat(b64)?.takeIf { it.size == 32 }?.let { return "sha256:${it.toHex()}" }
        }
      Regex("""md5=([A-Za-z0-9+/=_-]+)""", RegexOption.IGNORE_CASE)
        .find(digest)
        ?.groupValues
        ?.getOrNull(1)
        ?.let { b64 ->
          decodeBase64Compat(b64)?.takeIf { it.size == 16 }?.let { return "md5:${it.toHex()}" }
        }
    }
    if (!contentMd5.isNullOrBlank()) {
      val trimmed = contentMd5.trim()
      decodeBase64Compat(trimmed)?.takeIf { it.size == 16 }?.let { return "md5:${it.toHex()}" }
    }
    return null
  }

  private fun decodeBase64Compat(input: String): ByteArray? {
    val clean = input.trim().replace('-', '+').replace('_', '/')
    if (clean.isEmpty()) return null
    val padded =
      when (clean.length % 4) {
        0 -> clean
        2 -> "$clean=="
        3 -> "$clean="
        else -> return null
      }
    val out = ArrayList<Byte>((padded.length * 3) / 4)
    var buffer = 0
    var bits = 0
    for (ch in padded) {
      if (ch == '=') break
      val v =
        when (ch) {
          in 'A'..'Z' -> ch - 'A'
          in 'a'..'z' -> ch - 'a' + 26
          in '0'..'9' -> ch - '0' + 52
          '+' -> 62
          '/' -> 63
          else -> return null
        }
      buffer = (buffer shl 6) or v
      bits += 6
      if (bits >= 8) {
        bits -= 8
        out.add(((buffer ushr bits) and 0xFF).toByte())
      }
    }
    return out.toByteArray()
  }

  private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
