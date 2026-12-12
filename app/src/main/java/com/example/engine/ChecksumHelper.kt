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

  private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
