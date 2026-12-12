package com.example.engine

import java.net.URI
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

data class ExtractedMediaFormat(
  val id: String,
  val label: String,
  val url: String,
  val mimeType: String,
  val quality: String,
  val isAudioOnly: Boolean = false,
  val isStream: Boolean = false,
  val estimatedBytes: Long = -1L
)

data class ExtractionResult(
  val pageUrl: String,
  val title: String,
  val thumbnailUrl: String = "",
  val formats: List<ExtractedMediaFormat>,
  val isPlaylist: Boolean = false,
  val errorMessage: String? = null
)

/**
 * Real network media link classifier, HTML/OpenGraph/JSON stream extractor,
 * and GitHub yt-dlp release version checker.
 */
class VideoExtractorEngine(
  private val client: OkHttpClient,
  private val hlsDashEngine: HlsDashEngine
) {

  fun isLikelyMediaPage(url: String): Boolean {
    val lower = url.lowercase()
    return lower.contains("youtube.com/watch") ||
      lower.contains("youtu.be/") ||
      lower.contains("youtube.com/shorts") ||
      lower.contains("instagram.com/reel") ||
      lower.contains("instagram.com/p/") ||
      lower.contains("x.com/") ||
      lower.contains("twitter.com/") ||
      lower.contains("tiktok.com/") ||
      lower.contains("vimeo.com/") ||
      lower.contains("dailymotion.com/") ||
      lower.contains("reddit.com/") ||
      lower.contains("twitch.tv/") ||
      lower.contains("archive.org/details/")
  }

  fun fetchLatestYtDlpRelease(): Result<String> =
    runCatching {
      val req =
        Request.Builder()
          .url("https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest")
          .header("User-Agent", "UDM/1.5")
          .header("Accept", "application/vnd.github+json")
          .build()
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) error("HTTP ${resp.code}")
        val body = resp.body?.string() ?: error("Empty response")
        val tag = JSONObject(body).optString("tag_name").trim()
        tag.takeIf { it.isNotBlank() } ?: error("No release tag found")
      }
    }

  fun extract(url: String, userAgent: String = DEFAULT_UA): ExtractionResult {
    // 1. Direct HLS/DASH manifest
    if (hlsDashEngine.isHls(url)) {
      val variants = hlsDashEngine.inspectHlsVariants(url, mapOf("User-Agent" to userAgent))
      val formats =
        variants.map {
          ExtractedMediaFormat(
            id = it.id,
            label = it.label,
            url = it.url,
            mimeType = it.mimeType,
            quality = it.resolution.ifBlank { "HLS" },
            isStream = true
          )
        }
      return ExtractionResult(
        pageUrl = url,
        title = MediaSniffer.resolvePreferredMediaTitle(url = url, mimeType = "application/x-mpegURL", extension = "m3u8", isStream = true, pageUrl = url),
        formats = formats
      )
    }
    if (hlsDashEngine.isDash(url)) {
      val variants = hlsDashEngine.inspectDashVariants(url, mapOf("User-Agent" to userAgent))
      val formats =
        variants.map {
          ExtractedMediaFormat(
            id = it.id,
            label = it.label,
            url = it.url,
            mimeType = it.mimeType,
            quality = it.resolution.ifBlank { "DASH" },
            isAudioOnly = it.isAudioOnly,
            isStream = true
          )
        }
      return ExtractionResult(
        pageUrl = url,
        title = MediaSniffer.resolvePreferredMediaTitle(url = url, mimeType = "application/dash+xml", extension = "mpd", isStream = true, pageUrl = url),
        formats = formats
      )
    }

    // 2. Fetch webpage HTML & inspect OpenGraph / Twitter cards / HTML5 video / JSON stream links
    val html = fetchHtml(url, userAgent)
    if (html == null) {
      return ExtractionResult(
        pageUrl = url,
        title = MediaSniffer.extractCleanedTitleFromUrls(mediaUrl = url, pageUrl = url).ifBlank { FormatUtils.guessFileName(url) },
        formats = emptyList(),
        errorMessage = "Could not load page metadata."
      )
    }

    val title =
      MediaSniffer.extractCleanedTitleFromUrls(mediaUrl = url, pageUrl = url)
        .ifBlank { FormatUtils.guessFileName(url) }

    val thumb =
      Regex("<meta[^>]+property=[\"']og:image[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        .find(html)?.groupValues?.getOrNull(1).orEmpty()

    val found = linkedMapOf<String, ExtractedMediaFormat>()

    val ogMatches =
      Regex(
        "<meta[^>]+(?:property|name)=[\"'](?:og:video(?::url|:secure_url)?|og:audio(?::url)?|twitter:player:stream)[\"'][^>]+content=[\"']([^\"']+)[\"']",
        RegexOption.IGNORE_CASE
      ).findAll(html)
    ogMatches.forEach { m ->
      val mediaUrl = resolveUrl(url, m.groupValues[1].replace("&amp;", "&"))
      addCandidate(found, mediaUrl, "Extracted Stream")
    }

    val tagMatches =
      Regex("<(?:video|audio|source)[^>]+src=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        .findAll(html)
    tagMatches.forEach { m ->
      val mediaUrl = resolveUrl(url, m.groupValues[1].replace("&amp;", "&"))
      addCandidate(found, mediaUrl, "HTML5 Media")
    }

    val jsonMediaMatches =
      Regex("(https?:\\\\?/\\\\?/[^\"'\\s<>]+?\\.(?:mp4|webm|m3u8|mpd|mp3|m4a)(?:\\?[^\"'\\s<>]*)?)", RegexOption.IGNORE_CASE)
        .findAll(html)
    jsonMediaMatches.take(16).forEach { m ->
      val raw = m.groupValues[1].replace("\\/", "/")
      addCandidate(found, raw, "Page Stream")
    }

    return ExtractionResult(
      pageUrl = url,
      title = android.text.Html.fromHtml(title, android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim(),
      thumbnailUrl = thumb,
      formats = found.values.toList(),
      errorMessage =
        if (found.isEmpty()) {
          "No unencrypted direct video/audio streams exposed in page HTML. Try opening in Browser to capture active player streams."
        } else null
    )
  }

  private fun addCandidate(
    map: MutableMap<String, ExtractedMediaFormat>,
    mediaUrl: String,
    sourceLabel: String
  ) {
    if (mediaUrl.isBlank() || map.containsKey(mediaUrl)) return
    val lower = mediaUrl.lowercase()
    if (lower.contains("doubleclick") || lower.contains("googlesyndication") || lower.contains("pixel")) {
      return
    }
    val isAudio = lower.contains(".mp3") || lower.contains(".m4a") || lower.contains(".opus") || lower.contains(".aac")
    val isStream = lower.contains(".m3u8") || lower.contains(".mpd")
    val quality =
      when {
        lower.contains("2160") || lower.contains("4k") -> "2160p"
        lower.contains("1440") -> "1440p"
        lower.contains("1080") -> "1080p"
        lower.contains("720") -> "720p"
        lower.contains("480") -> "480p"
        lower.contains("360") -> "360p"
        isAudio -> "Audio"
        isStream -> "Adaptive Stream"
        else -> "Video"
      }
    val mime =
      when {
        lower.contains(".m3u8") -> "application/x-mpegURL"
        lower.contains(".mpd") -> "application/dash+xml"
        lower.contains(".mp3") -> "audio/mpeg"
        lower.contains(".m4a") -> "audio/mp4"
        lower.contains(".webm") -> "video/webm"
        else -> "video/mp4"
      }
    map[mediaUrl] =
      ExtractedMediaFormat(
        id = mediaUrl,
        label = "$quality • $sourceLabel",
        url = mediaUrl,
        mimeType = mime,
        quality = quality,
        isAudioOnly = isAudio,
        isStream = isStream
      )
  }

  private fun fetchHtml(url: String, userAgent: String): String? =
    runCatching {
        val req = Request.Builder().url(url).header("User-Agent", userAgent).build()
        client.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) null else resp.body?.string()
        }
      }
      .getOrNull()

  private fun resolveUrl(base: String, rel: String): String =
    runCatching { URI(base).resolve(rel).toString() }.getOrDefault(rel)

  companion object {
    const val DEFAULT_UA =
      "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
  }
}
