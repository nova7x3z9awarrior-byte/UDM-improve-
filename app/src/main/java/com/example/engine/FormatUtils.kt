package com.example.engine

import android.webkit.MimeTypeMap
import java.net.URI
import java.net.URLDecoder
import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow

object FormatUtils {
  fun formatBytes(bytes: Long): String {
    if (bytes < 0L) return "Unknown"
    if (bytes == 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    val digitGroups = (log10(bytes.toDouble()) / log10(1024.0)).toInt().coerceIn(0, units.lastIndex)
    val value = bytes / 1024.0.pow(digitGroups.toDouble())
    return if (digitGroups == 0) {
      "$bytes B"
    } else {
      String.format(Locale.US, "%.1f %s", value, units[digitGroups])
    }
  }

  fun formatMinSizeKb(sizeKb: Int): String {
    if (sizeKb <= 0) return "Off"
    if (sizeKb < 1024) return "$sizeKb KB"
    return if (sizeKb % 1024 == 0) {
      "${sizeKb / 1024} MB"
    } else {
      String.format(Locale.US, "%.1f MB", sizeKb / 1024.0)
    }
  }

  fun formatSpeed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0 B/s"
    return "${formatBytes(bytesPerSec)}/s"
  }

  fun formatEta(seconds: Long): String {
    if (seconds < 0L) return "--"
    if (seconds < 60L) return "${seconds}s"
    val mins = seconds / 60L
    val secs = seconds % 60L
    if (mins < 60L) return "${mins}m ${secs}s"
    val hours = mins / 60L
    val remMins = mins % 60L
    return "${hours}h ${remMins}m"
  }

  fun relativeTime(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (timestampMs <= 0L) return "never"
    val diffSec = ((nowMs - timestampMs).coerceAtLeast(0L)) / 1000L
    return when {
      diffSec < 60L -> "just now"
      diffSec < 3600L -> "${diffSec / 60L} min ago"
      diffSec < 86_400L -> "${diffSec / 3600L} h ago"
      else -> "${diffSec / 86_400L} d ago"
    }
  }

  fun sanitizeFileName(raw: String): String {
    val cleaned = raw.trim().replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1F]"), "_")
    return cleaned.ifBlank { "udm_download_${System.currentTimeMillis()}" }.take(180)
  }

  fun guessFileName(
    url: String,
    contentDisposition: String? = null,
    mimeType: String? = null
  ): String {
    if (!contentDisposition.isNullOrBlank()) {
      val utf8Match =
        Regex("filename\\*=UTF-8''([^;\\s]+)", RegexOption.IGNORE_CASE)
          .find(contentDisposition)
          ?.groupValues
          ?.getOrNull(1)
      if (!utf8Match.isNullOrBlank()) {
        return sanitizeFileName(runCatching { URLDecoder.decode(utf8Match, "UTF-8") }.getOrDefault(utf8Match))
      }
      val plainMatch =
        Regex("filename=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE)
          .find(contentDisposition)
          ?.groupValues
          ?.getOrNull(1)
      if (!plainMatch.isNullOrBlank()) {
        return sanitizeFileName(plainMatch)
      }
    }

    val lastSegment =
      runCatching { URI(url).path?.substringAfterLast('/')?.substringBefore('?')?.substringBefore('#') }
        .getOrNull()
    if (!lastSegment.isNullOrBlank() && lastSegment.contains('.')) {
      return sanitizeFileName(runCatching { URLDecoder.decode(lastSegment, "UTF-8") }.getOrDefault(lastSegment))
    }

    val ext =
      mimeType?.let { runCatching { MimeTypeMap.getSingleton().getExtensionFromMimeType(it.substringBefore(';')) }.getOrNull() }
    val base = lastSegment?.takeIf { it.isNotBlank() } ?: "download_${System.currentTimeMillis()}"
    return if (!ext.isNullOrBlank() && !base.endsWith(".$ext", ignoreCase = true)) {
      sanitizeFileName("$base.$ext")
    } else {
      sanitizeFileName(base)
    }
  }

  val DEFAULT_TYPE_SUBFOLDERS = listOf("Video", "Audio", "Images", "Compressed", "Documents", "Other")

  fun categorySubfolder(fileName: String, mimeType: String): String {
    val lower = fileName.lowercase(Locale.US)
    val mime = mimeType.lowercase(Locale.US).substringBefore(';').trim()
    return when {
      mime.startsWith("video/") ||
        lower.endsWith(".mp4") ||
        lower.endsWith(".mkv") ||
        lower.endsWith(".webm") ||
        lower.endsWith(".ts") ||
        lower.endsWith(".m4v") ||
        lower.endsWith(".mov") ||
        lower.endsWith(".avi") ||
        lower.endsWith(".flv") ||
        lower.endsWith(".3gp") ||
        lower.endsWith(".wmv") ||
        lower.endsWith(".mpeg") ||
        lower.endsWith(".mpg") ||
        lower.endsWith(".m3u8") ||
        lower.endsWith(".mpd") -> "Video"
      mime.startsWith("audio/") ||
        lower.endsWith(".mp3") ||
        lower.endsWith(".m4a") ||
        lower.endsWith(".opus") ||
        lower.endsWith(".ogg") ||
        lower.endsWith(".aac") ||
        lower.endsWith(".flac") ||
        lower.endsWith(".wav") ||
        lower.endsWith(".wma") ||
        lower.endsWith(".amr") ||
        lower.endsWith(".mid") ||
        lower.endsWith(".midi") -> "Audio"
      mime.startsWith("image/") ||
        lower.endsWith(".jpg") ||
        lower.endsWith(".jpeg") ||
        lower.endsWith(".png") ||
        lower.endsWith(".webp") ||
        lower.endsWith(".gif") ||
        lower.endsWith(".bmp") ||
        lower.endsWith(".avif") ||
        lower.endsWith(".heic") ||
        lower.endsWith(".heif") ||
        lower.endsWith(".svg") ||
        lower.endsWith(".ico") ||
        lower.endsWith(".tiff") ||
        lower.endsWith(".tif") -> "Images"
      mime.contains("zip") ||
        mime.contains("rar") ||
        mime.contains("7z") ||
        mime.contains("compressed") ||
        mime.contains("x-tar") ||
        mime.contains("gzip") ||
        mime.contains("x-bzip") ||
        mime.contains("x-xz") ||
        lower.endsWith(".zip") ||
        lower.endsWith(".rar") ||
        lower.endsWith(".7z") ||
        lower.endsWith(".tar") ||
        lower.endsWith(".gz") ||
        lower.endsWith(".tgz") ||
        lower.endsWith(".tar.gz") ||
        lower.endsWith(".tar.bz2") ||
        lower.endsWith(".tar.xz") ||
        lower.endsWith(".bz2") ||
        lower.endsWith(".xz") ||
        lower.endsWith(".iso") ||
        lower.endsWith(".cab") -> "Compressed"
      mime.startsWith("text/") ||
        mime.contains("pdf") ||
        mime.contains("msword") ||
        mime.contains("wordprocessingml") ||
        mime.contains("spreadsheetml") ||
        mime.contains("presentationml") ||
        mime.contains("epub") ||
        mime.contains("rtf") ||
        mime.contains("vnd.ms-") ||
        lower.endsWith(".pdf") ||
        lower.endsWith(".doc") ||
        lower.endsWith(".docx") ||
        lower.endsWith(".xls") ||
        lower.endsWith(".xlsx") ||
        lower.endsWith(".ppt") ||
        lower.endsWith(".pptx") ||
        lower.endsWith(".txt") ||
        lower.endsWith(".epub") ||
        lower.endsWith(".mobi") ||
        lower.endsWith(".csv") ||
        lower.endsWith(".rtf") ||
        lower.endsWith(".odt") ||
        lower.endsWith(".ods") ||
        lower.endsWith(".odp") ||
        lower.endsWith(".md") ||
        lower.endsWith(".srt") ||
        lower.endsWith(".vtt") ||
        lower.endsWith(".ass") ||
        lower.endsWith(".json") ||
        lower.endsWith(".xml") -> "Documents"
      else -> "Other"
    }
  }
}
