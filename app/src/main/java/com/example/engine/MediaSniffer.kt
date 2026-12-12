package com.example.engine

import androidx.compose.runtime.Immutable
import java.net.URI
import java.util.Locale

@Immutable
data class DetectedMediaItem(
  val url: String,
  val title: String,
  val mimeType: String,
  val extension: String,
  val sizeBytes: Long = -1L,
  val qualityHint: String = "",
  val referer: String = "",
  val userAgent: String = "",
  val isAudio: Boolean = false,
  val isImage: Boolean = false,
  val isStream: Boolean = false,
  val serverIdentity: String = "",
  val detectedAt: Long = System.currentTimeMillis(),
  val isSubtitle: Boolean = false
)

/**
 * Separates genuine downloadable video/audio/HLS/DASH/image media from ads,
 * tracking pixels, CSS, JS, fonts, and decorative page assets.
 */
object MediaSniffer {

  private val VIDEO_EXTENSIONS = setOf("mp4", "webm", "mkv", "mov", "m4v", "ts")
  private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac")
  private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif", "avif")
  private val STREAM_EXTENSIONS = setOf("m3u8", "mpd")

  private val IGNORED_EXTENSIONS = setOf(
    "js", "css", "woff", "woff2", "ttf", "otf", "eot",
    "svg", "ico", "json", "xml", "html", "htm", "vtt", "srt"
  )

  private val AD_NOISE_PATTERNS = listOf(
    "doubleclick", "googlesyndication", "analytics", "beacon",
    "pixel", "telemetry", "impression", "adservice", "vast", "vpaid", "prebid",
    "1x1", "spacer", "favicon"
  )

  const val SMALL_VIDEO_AUDIO_THRESHOLD_BYTES = 1_048_576L // 1 MB
  const val SMALL_IMAGE_THRESHOLD_BYTES = 51_200L // 50 KB

  fun isSmallMediaItem(
    item: DetectedMediaItem,
    minVideoAudioBytes: Long = SMALL_VIDEO_AUDIO_THRESHOLD_BYTES
  ): Boolean {
    if (minVideoAudioBytes <= 0L) return false
    if (item.isStream) return false
    if (item.sizeBytes <= 0L) return false
    if (item.isSubtitle) return false
    return if (item.isImage) {
      item.sizeBytes < minOf(SMALL_IMAGE_THRESHOLD_BYTES, minVideoAudioBytes)
    } else {
      item.sizeBytes < minVideoAudioBytes
    }
  }

  fun createSubtitleItem(
    url: String,
    language: String = "",
    label: String = "",
    referer: String = "",
    userAgent: String = "",
    serverIdentity: String = ""
  ): DetectedMediaItem? {
    val cleanUrl = url.trim()
    if (!cleanUrl.startsWith("http://", true) && !cleanUrl.startsWith("https://", true)) return null
    val pathExt =
      runCatching { URI(cleanUrl).path.orEmpty() }
        .getOrDefault("")
        .substringAfterLast('.', "")
        .lowercase(Locale.US)
    val ext = when {
      pathExt in setOf("vtt", "srt", "ass", "ssa", "ttml") -> pathExt
      cleanUrl.contains(".srt", ignoreCase = true) -> "srt"
      else -> "vtt"
    }
    val mime = when (ext) {
      "srt" -> "application/x-subrip"
      "ass", "ssa" -> "text/x-ssa"
      else -> "text/vtt"
    }
    val descriptor =
      listOf(label.trim(), language.trim())
        .filter { it.isNotBlank() }
        .distinct()
        .joinToString(" - ")
    val baseFromUrl = extractCleanedTitleFromUrls(mediaUrl = cleanUrl, pageUrl = referer, mimeType = mime)
    val stem =
      when {
        descriptor.isNotBlank() && baseFromUrl.isNotBlank() -> "$baseFromUrl ($descriptor)"
        descriptor.isNotBlank() -> "subtitles_$descriptor"
        baseFromUrl.isNotBlank() -> baseFromUrl
        else -> "subtitles"
      }
    val fileTitle = FormatUtils.sanitizeFileName("${stem.take(68)}.$ext")
    return DetectedMediaItem(
      url = cleanUrl,
      title = fileTitle,
      mimeType = mime,
      extension = ext,
      sizeBytes = -1L,
      qualityHint = descriptor.ifBlank { ext.uppercase(Locale.US) },
      referer = referer,
      userAgent = userAgent,
      isAudio = false,
      isImage = false,
      isStream = false,
      serverIdentity = serverIdentity,
      isSubtitle = true
    )
  }

  private val GENERIC_MEDIA_STEMS = setOf(
    "download", "video", "videos", "videoplayback", "play", "player", "stream", "streams",
    "media", "watch", "clip", "clips", "movie", "movies", "episode", "ep", "master",
    "index", "playlist", "chunklist", "manifest", "segment", "seg", "init", "audio",
    "track", "sound", "image", "images", "img", "photo", "pic", "file", "files",
    "source", "src", "raw", "default", "embed", "hls", "dash", "hd", "sd", "fhd",
    "uhd", "4k", "v", "m", "a", "out", "output", "asset", "content", "preview",
    "trailer", "sample", "blob", "untitled", "main", "prog_index", "v1", "v2",
    "a1", "av", "vod", "h264", "h265", "hevc", "av1", "vp9", "mp4", "webm", "m3u8", "mpd",
    "hq", "lq", "sq", "aac", "mp3", "m4a", "opus", "avc", "ts", "fmp4", "live",
    "cdn", "cache", "enc", "dec", "drm", "orig", "web", "mobile", "desktop", "promo", "teaser"
  )

  private val UNRELATED_CHROME_TITLES = setOf(
    "related videos", "recommended", "recommended videos", "up next", "more videos",
    "trending", "most popular", "featured", "featured videos", "latest videos",
    "top rated", "popular videos", "comments", "leave a comment", "sign in",
    "log in", "login", "register", "create account", "subscribe", "newsletter",
    "cookie policy", "cookies", "privacy policy", "terms of service", "terms of use",
    "advertisement", "sponsored", "skip ad", "menu", "navigation", "search results",
    "home page", "browse", "categories", "tags", "watch later", "share", "queue",
    "free hd videos", "watch free hd videos", "watch free videos", "videos online"
  )

  private val DURATION_ONLY_REGEX = Regex("^\\d{1,2}:\\d{2}(?::\\d{2})?$")
  private val VIEW_COUNT_ONLY_REGEX =
    Regex("^[\\d.,]+\\s*[kmb]?\\s*(?:views?|likes?|dislikes?|comments?|watching)$", RegexOption.IGNORE_CASE)
  private val CODE_NOISE_REGEX = Regex("(?:function\\s*\\(|=>|\\{[^}]*\\}|px;|var\\s+|const\\s+|let\\s+)")
  private val GENERIC_PROMO_TAIL_REGEX =
    Regex("^(?:watch\\s+)?free\\s+(?:hd\\s+)?videos?(?:\\s+online)?$", RegexOption.IGNORE_CASE)

  private val GENERIC_UI_OR_WALL_TITLES = setOf(
    "new tab", "untitled", "about:blank", "loading", "loading...", "please wait",
    "just a moment", "just a moment...", "attention required!", "attention required",
    "access denied", "403 forbidden", "404 not found", "error", "redirecting",
    "verify you are human", "video player", "html5 video", "media player",
    "play video", "embed player", "watch online", "watch video", "watch free",
    "home", "index", "player", "video", "stream"
  )

  private val URL_NOISE_SEGMENTS = setOf(
    "watch", "video", "videos", "view", "embed", "player", "play", "stream", "streams",
    "movie", "movies", "series", "episode", "episodes", "clip", "clips", "reel", "reels",
    "shorts", "post", "posts", "article", "index", "default", "v", "e", "w", "p", "en",
    "hd", "amp", "share", "download", "downloads", "category", "tag", "channel", "user",
    "vod", "hls", "dash", "cdn", "media", "files", "assets", "uploads", "content"
  )

  private val RESOLUTION_ONLY_REGEX =
    Regex("^(?:\\d{3,4}p(?:\\d{2})?|\\d{3,5}kbps|\\d{3,5}k|low|med|medium|high|auto|orig|original)$")
  private val DIGITS_SEPARATORS_REGEX = Regex("^[\\d_\\-.]+$")
  private val HEX_HASH_REGEX = Regex("^[0-9a-f]{8,}$")
  private val UUID_REGEX =
    Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
  private val TRACK_TAG_REGEX = Regex("^[vaft]\\d{1,3}$")
  private val HEX_WITH_DIGIT_REGEX = Regex("^(?=.*\\d)[0-9a-f]{6,}$")
  private val SHORT_ALNUM_WITH_DIGIT_REGEX = Regex("^(?=.*\\d)(?=.*[a-z])[a-z0-9]{2,15}$")
  private val PREFIXED_ID_TOKEN_REGEX =
    Regex("^(?:vid|video|clip|file|stream|media|movie|mov|cam|ch|srv|cdn|seg|chunk|part|track|audio|img|pic|thumb|poster|preview)[_-]?\\d+$")

  data class VideoMetadataEntry(
    val mediaUrl: String,
    val title: String,
    val isVideoSpecific: Boolean = true
  )

  fun isGenericOrOpaqueTitle(rawTitle: String?, pageUrl: String = ""): Boolean {
    val trimmed = rawTitle?.trim().orEmpty()
    if (trimmed.isBlank()) return true
    if (trimmed.length < 2) return true
    if (!trimmed.any { it.isLetter() }) return true
    val lowerTrimmed = trimmed.lowercase(Locale.US)
    if (lowerTrimmed in GENERIC_UI_OR_WALL_TITLES) return true
    if (lowerTrimmed in UNRELATED_CHROME_TITLES) return true
    if (DURATION_ONLY_REGEX.matches(trimmed) || VIEW_COUNT_ONLY_REGEX.matches(trimmed)) return true
    if (CODE_NOISE_REGEX.containsMatchIn(trimmed)) return true
    if (GENERIC_PROMO_TAIL_REGEX.matches(trimmed)) return true
    if (
      trimmed.startsWith("http://", ignoreCase = true) ||
      trimmed.startsWith("https://", ignoreCase = true) ||
      trimmed.startsWith("blob:", ignoreCase = true) ||
      trimmed.startsWith("data:", ignoreCase = true) ||
      trimmed.startsWith("www.", ignoreCase = true)
    ) {
      return true
    }
    val host = runCatching { URI(pageUrl).host.orEmpty().removePrefix("www.") }.getOrDefault("")
    val domainRoot = host.substringBefore('.').lowercase(Locale.US)
    if (
      host.isNotBlank() &&
      (trimmed.equals(host, ignoreCase = true) ||
        trimmed.equals("www.$host", ignoreCase = true) ||
        (domainRoot.length >= 3 && trimmed.equals(domainRoot, ignoreCase = true)))
    ) {
      return true
    }

    val stem = trimmed.substringBeforeLast('.').trim()
    if (stem.isBlank()) return true
    val lowerStem = stem.lowercase(Locale.US)
    if (lowerStem in GENERIC_UI_OR_WALL_TITLES || lowerStem in UNRELATED_CHROME_TITLES) return true
    if (GENERIC_PROMO_TAIL_REGEX.matches(stem)) return true

    if (
      lowerStem.startsWith("download_") ||
      lowerStem.startsWith("udm_download_") ||
      lowerStem.startsWith("media_") ||
      lowerStem.startsWith("chunk_") ||
      lowerStem.startsWith("seg_") ||
      lowerStem.startsWith("segment")
    ) {
      return true
    }
    if (lowerStem in GENERIC_MEDIA_STEMS) return true
    if (PREFIXED_ID_TOKEN_REGEX.matches(lowerStem)) return true
    if (RESOLUTION_ONLY_REGEX.matches(lowerStem)) return true
    if (DIGITS_SEPARATORS_REGEX.matches(lowerStem)) return true
    if (HEX_HASH_REGEX.matches(lowerStem) || UUID_REGEX.matches(lowerStem)) return true

    val tokens =
      lowerStem.split('_', '-', '.', ' ').filter { it.isNotBlank() }
    val readableWordCount =
      tokens.count { tok ->
        tok.length >= 3 &&
          tok.all { it.isLetter() } &&
          tok !in GENERIC_MEDIA_STEMS &&
          !RESOLUTION_ONLY_REGEX.matches(tok)
      }
    val noSpaces = !lowerStem.contains(' ')
    if (noSpaces && readableWordCount == 0 && lowerStem.length >= 16 && lowerStem.count { it.isDigit() } >= 4) return true
    if (noSpaces && readableWordCount == 0 && lowerStem.length >= 24 && lowerStem.any { it.isDigit() }) return true
    if (noSpaces && SHORT_ALNUM_WITH_DIGIT_REGEX.matches(lowerStem)) return true

    if (tokens.isNotEmpty()) {
      val allGeneric =
        tokens.all { tok ->
          tok in GENERIC_MEDIA_STEMS ||
            RESOLUTION_ONLY_REGEX.matches(tok) ||
            DIGITS_SEPARATORS_REGEX.matches(tok) ||
            TRACK_TAG_REGEX.matches(tok) ||
            HEX_WITH_DIGIT_REGEX.matches(tok) ||
            SHORT_ALNUM_WITH_DIGIT_REGEX.matches(tok)
        }
      if (allGeneric) return true
    }
    return false
  }

  private fun extractMeaningfulUrlTokens(url: String): Set<String> {
    val uri = runCatching { URI(url) }.getOrNull() ?: return emptySet()
    val out = LinkedHashSet<String>()
    val pathSegments = uri.rawPath.orEmpty().split('/').filter { it.isNotBlank() }
    for (seg in pathSegments) {
      val decoded = runCatching { java.net.URLDecoder.decode(seg, "UTF-8") }.getOrDefault(seg)
      val clean = decoded.replace(Regex("\\.[a-z0-9]{2,5}$", RegexOption.IGNORE_CASE), "")
      for (part in clean.lowercase(Locale.US).split('-', '_', '.', ' ')) {
        if (part.length >= 3 && part !in URL_NOISE_SEGMENTS && part !in GENERIC_MEDIA_STEMS && !RESOLUTION_ONLY_REGEX.matches(part)) {
          out.add(part)
        }
      }
    }
    val query = uri.rawQuery.orEmpty()
    if (query.isNotBlank()) {
      val idKeys = setOf("v", "id", "vid", "video_id", "title", "name")
      for (pair in query.split('&')) {
        val eq = pair.indexOf('=')
        if (eq <= 0) continue
        val key = pair.substring(0, eq).lowercase(Locale.US)
        if (key in idKeys) {
          val v = pair.substring(eq + 1).lowercase(Locale.US)
          if (v.length >= 4) out.add(v)
        }
      }
    }
    return out
  }

  private fun extractTitleTokens(title: String): Set<String> {
    val stem = title.substringBeforeLast('.').lowercase(Locale.US)
    return stem.split(Regex("[^a-z0-9]+"))
      .filter { it.length >= 3 && it !in GENERIC_MEDIA_STEMS && it !in URL_NOISE_SEGMENTS }
      .toSet()
  }

  fun matchBestMetadataTitleForUrl(
    mediaUrl: String,
    pageUrl: String,
    entries: List<VideoMetadataEntry>
  ): VideoMetadataEntry? {
    if (entries.isEmpty()) return null
    val mediaBase = mediaUrl.substringBefore('?').substringBefore('#').trimEnd('/')
    val mediaDir = mediaBase.substringBeforeLast('/', "")
    val mediaTokens = extractMeaningfulUrlTokens(mediaUrl)
    val pageTokens = extractMeaningfulUrlTokens(pageUrl)

    var bestEntry: VideoMetadataEntry? = null
    var bestScore = Int.MIN_VALUE

    for (entry in entries) {
      val cleaned = cleanDisplayMediaTitle(entry.title, pageUrl)
      if (cleaned.isBlank()) continue

      var score = if (entry.isVideoSpecific) 100 else 10
      val entryUrl = entry.mediaUrl.trim()
      if (entryUrl.isNotBlank()) {
        val entryBase = entryUrl.substringBefore('?').substringBefore('#').trimEnd('/')
        val entryDir = entryBase.substringBeforeLast('/', "")
        when {
          entryUrl == mediaUrl -> score += 1000
          entryBase.isNotBlank() && entryBase == mediaBase -> score += 800
          mediaDir.length >= 12 && entryDir == mediaDir -> score += 450
          else -> {
            val entryTokens = extractMeaningfulUrlTokens(entryUrl)
            val overlap = entryTokens.intersect(mediaTokens).size
            if (overlap > 0) {
              score += 220 * overlap
            } else if (mediaUrl.isNotBlank() && entryTokens.isNotEmpty() && mediaTokens.isNotEmpty()) {
              // Mismatched explicit video URL belonging to a different video on the page: penalize heavily
              score -= 250
            }
          }
        }
      }

      val titleTokens = extractTitleTokens(cleaned)
      val mediaWordOverlap = titleTokens.intersect(mediaTokens).size
      val pageWordOverlap = titleTokens.intersect(pageTokens).size
      score += mediaWordOverlap * 90 + pageWordOverlap * 60

      if (score > bestScore && score >= 50) {
        bestScore = score
        bestEntry = entry.copy(title = cleaned)
      }
    }
    return bestEntry
  }

  fun extractTitleFromPageUrl(pageUrl: String): String {
    if (!pageUrl.startsWith("http://", true) && !pageUrl.startsWith("https://", true)) return ""
    val uri = runCatching { URI(pageUrl) }.getOrNull() ?: return ""

    // 1. Check explicit title query parameters if present (e.g., ?title=My+Video)
    val query = uri.rawQuery.orEmpty()
    if (query.isNotBlank()) {
      val titleKeys = setOf("title", "video_title", "name", "filename")
      for (pair in query.split('&')) {
        val eq = pair.indexOf('=')
        if (eq <= 0) continue
        val key = pair.substring(0, eq).lowercase(Locale.US)
        if (key in titleKeys) {
          val rawVal =
            runCatching { java.net.URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }
              .getOrDefault(pair.substring(eq + 1))
          val cleaned = cleanUrlSlugToTitle(rawVal, pageUrl)
          if (cleaned.isNotBlank()) return cleaned
        }
      }
    }

    // 2. Inspect path segments from right to left for a descriptive slug
    val segments = uri.rawPath.orEmpty().split('/').filter { it.isNotBlank() }
    for (i in segments.indices.reversed()) {
      val rawSeg =
        runCatching { java.net.URLDecoder.decode(segments[i], "UTF-8") }
          .getOrDefault(segments[i])
      val cleaned = cleanUrlSlugToTitle(rawSeg, pageUrl)
      if (cleaned.isNotBlank()) return cleaned
    }
    return ""
  }

  private fun cleanUrlSlugToTitle(rawSegment: String, pageUrl: String): String {
    var seg = rawSegment.trim()
    if (seg.isBlank()) return ""
    seg =
      seg.replace(
        Regex(
          "\\.(?:html?|php|aspx?|jsp|cgi|mp4|webm|mkv|mov|m4v|ts|m3u8|mpd|mp3|m4a|aac|ogg|opus|wav|flac|png|jpe?g|webp|gif|avif)$",
          RegexOption.IGNORE_CASE
        ),
        ""
      ).trim()
    if (seg.isBlank()) return ""
    if (seg.lowercase(Locale.US) in URL_NOISE_SEGMENTS) return ""

    // Strip leading numeric ID like "123456-awesome-video" if followed by real words
    seg = seg.replace(Regex("^\\d{3,}[-_+]+(?=[A-Za-z].*[A-Za-z])"), "")
    // Strip trailing short opaque alphanumeric/hex ID like "awesome-video-8f9a2b1c" or "awesome-video-id12345"
    seg =
      seg.replace(
        Regex("[-_+]+(?:[0-9a-f]{7,}|(?=.*\\d)(?=.*[a-z])[a-z0-9]{6,})$", RegexOption.IGNORE_CASE),
        ""
      )

    val hasSeparator = seg.contains('-') || seg.contains('_') || seg.contains(' ') || seg.contains('+') || seg.contains('.')
    val normalized =
      seg.replace('+', ' ')
        .replace('-', ' ')
        .replace('_', ' ')
        .replace('.', ' ')
        .replace(Regex("\\s{2,}"), " ")
        .trim()
    if (normalized.length < 3 || isGenericOrOpaqueTitle(normalized, pageUrl)) return ""

    val words = normalized.split(' ').filter { it.isNotBlank() }
    val alphaWords = words.filter { w -> w.count { it.isLetter() } >= 2 }
    if (alphaWords.isEmpty()) return ""
    if (!hasSeparator && (words.size == 1 && normalized.length < 5 || normalized.any { it.isDigit() })) {
      // Avoid single short/mixed-digit route tokens like "v2abc" or "view"
      return ""
    }

    val titled =
      words.joinToString(" ") { w ->
        when {
          w.length <= 4 && w.all { it.isUpperCase() || it.isDigit() } && w.any { it.isLetter() } -> w
          w.lowercase(Locale.US) in setOf("hd", "fhd", "uhd", "4k", "tv", "ai", "uk", "us") ->
            w.uppercase(Locale.US)
          else ->
            w.replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString() }
        }
      }
    if (isGenericOrOpaqueTitle(titled, pageUrl)) return ""
    return FormatUtils.sanitizeFileName(titled.take(72))
  }

  fun cleanDisplayMediaTitle(rawTitle: String?, pageUrl: String = ""): String {
    var cleaned =
      rawTitle
        ?.replace(Regex("[\\r\\n\\t]+"), " ")
        ?.replace(Regex("\\s{2,}"), " ")
        ?.trim()
        .orEmpty()
    if (cleaned.isBlank() || isGenericOrOpaqueTitle(cleaned, pageUrl)) return ""

    val host = runCatching { URI(pageUrl).host.orEmpty().removePrefix("www.") }.getOrDefault("")
    val domainRoot = host.substringBefore('.').lowercase(Locale.US)
    for (sep in listOf(" - ", " | ", " — ", " · ")) {
      val idx = cleaned.lastIndexOf(sep)
      if (idx > 4) {
        val tail = cleaned.substring(idx + sep.length).trim()
        val tailLower = tail.lowercase(Locale.US)
        val matchesSite =
          (host.isNotBlank() && tailLower.contains(host.lowercase(Locale.US))) ||
            (domainRoot.length >= 3 && (tailLower == domainRoot || tailLower.startsWith("$domainRoot."))) ||
            tailLower.endsWith(".com") ||
            tailLower.endsWith(".net") ||
            tailLower.endsWith(".org") ||
            tailLower.endsWith(".tv") ||
            tailLower.endsWith(".io") ||
            GENERIC_PROMO_TAIL_REGEX.matches(tail)
        if (matchesSite) {
          cleaned = cleaned.substring(0, idx).trim()
          break
        }
      }
    }
    if (isGenericOrOpaqueTitle(cleaned, pageUrl)) return ""
    return FormatUtils.sanitizeFileName(cleaned.take(72))
  }

  fun extractCleanedTitleFromUrls(
    mediaUrl: String,
    pageUrl: String = "",
    mimeType: String? = null
  ): String {
    val guessedFromUrl = FormatUtils.guessFileName(mediaUrl, mimeType = mimeType)
    if (!isGenericOrOpaqueTitle(guessedFromUrl, pageUrl)) {
      val stem = guessedFromUrl.substringBeforeLast('.', guessedFromUrl)
      val cleanedStem =
        cleanUrlSlugToTitle(stem, pageUrl)
          .ifBlank { FormatUtils.sanitizeFileName(stem.take(72)) }
      if (cleanedStem.isNotBlank() && !isGenericOrOpaqueTitle(cleanedStem, pageUrl)) {
        return cleanedStem
      }
    }
    val fromPageUrl = extractTitleFromPageUrl(pageUrl)
    if (fromPageUrl.isNotBlank()) return fromPageUrl
    val fromMediaUrl = extractTitleFromPageUrl(mediaUrl)
    if (fromMediaUrl.isNotBlank()) return fromMediaUrl
    return ""
  }

  fun resolvePreferredMediaTitle(
    url: String,
    candidateTitle: String? = null,
    pageTitle: String? = null,
    mimeType: String? = null,
    extension: String = "",
    isAudio: Boolean = false,
    isImage: Boolean = false,
    isStream: Boolean = false,
    pageUrl: String = "",
    isCandidateVideoSpecific: Boolean = false,
    matchedMetadata: List<VideoMetadataEntry> = emptyList()
  ): String {
    val cleanExt = extension.lowercase(Locale.US).trim().trimStart('.')
    val preferredExt =
      when {
        isStream && isAudio -> "m4a"
        isStream -> "mp4"
        cleanExt.isNotBlank() -> cleanExt
        isAudio -> "mp3"
        isImage -> "jpg"
        else -> "mp4"
      }

    // Derive cleaned-up video name exclusively from URLs (explicit media filename -> page URL slug -> media URL path)
    val urlBasedTitle = extractCleanedTitleFromUrls(mediaUrl = url, pageUrl = pageUrl, mimeType = mimeType)
    if (urlBasedTitle.isNotBlank()) {
      return if (urlBasedTitle.endsWith(".$preferredExt", ignoreCase = true) ||
        (cleanExt.isNotBlank() && urlBasedTitle.endsWith(".$cleanExt", ignoreCase = true))
      ) {
        urlBasedTitle
      } else {
        "$urlBasedTitle.$preferredExt"
      }
    }

    val guessedFromUrl = FormatUtils.guessFileName(url, mimeType = mimeType)
    val hostFallback =
      runCatching { URI(pageUrl.ifBlank { url }).host.orEmpty().removePrefix("www.") }
        .getOrDefault("")
        .substringBefore('.')
        .takeIf { it.isNotBlank() }
    return if (hostFallback != null) {
      val mediaKind = when {
        isAudio -> "audio"
        isImage -> "image"
        else -> "video"
      }
      FormatUtils.sanitizeFileName("${hostFallback}_$mediaKind.$preferredExt")
    } else {
      guessedFromUrl
    }
  }

  fun classifyMediaCandidate(
    url: String,
    mimeType: String? = null,
    contentLength: Long = -1L,
    pageTitle: String = "",
    referer: String = "",
    userAgent: String = "",
    serverIdentity: String = "",
    domTitle: String = "",
    isDomTitleVideoSpecific: Boolean = domTitle.isNotBlank(),
    matchedMetadata: List<VideoMetadataEntry> = emptyList()
  ): DetectedMediaItem? {
    if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return null
    val lowerUrl = url.lowercase(Locale.US)
    if (AD_NOISE_PATTERNS.any { lowerUrl.contains(it) }) return null

    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val path = uri.path.orEmpty().lowercase(Locale.US)
    val ext = path.substringAfterLast('.', "").substringBefore('?').substringBefore('#')
    val cleanMime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.US).orEmpty()

    if (ext in IGNORED_EXTENSIONS &&
      !cleanMime.startsWith("video/") &&
      !cleanMime.startsWith("audio/") &&
      !(cleanMime.startsWith("image/") && !cleanMime.contains("svg") && !cleanMime.contains("icon"))
    ) {
      return null
    }
    if (cleanMime.startsWith("text/") || cleanMime.contains("javascript") || cleanMime.contains("font") || cleanMime.contains("svg")) {
      return null
    }

    val isStream =
      ext in STREAM_EXTENSIONS ||
        cleanMime.contains("mpegurl") ||
        cleanMime.contains("dash+xml")
    val isVideo =
      ext in VIDEO_EXTENSIONS || cleanMime.startsWith("video/")
    val isAudio =
      ext in AUDIO_EXTENSIONS || cleanMime.startsWith("audio/")
    val isImage =
      !isStream && !isVideo && !isAudio &&
        (ext in IMAGE_EXTENSIONS || (cleanMime.startsWith("image/") && !cleanMime.contains("svg") && !cleanMime.contains("icon")))

    if (!isStream && !isVideo && !isAudio && !isImage) return null

    // Drop tiny beacons / tracking pixels unconditionally
    if (isImage && contentLength in 1L..2048L) return null
    // Drop tiny non-stream media segments (< 48 KB) that are UI sound effects or tracker stubs
    if ((isVideo || isAudio) && !isStream && contentLength in 1L..49152L) return null

    val quality =
      when {
        lowerUrl.contains("2160") || lowerUrl.contains("4k") -> "2160p"
        lowerUrl.contains("1440") -> "1440p"
        lowerUrl.contains("1080") -> "1080p"
        lowerUrl.contains("720") -> "720p"
        lowerUrl.contains("480") -> "480p"
        lowerUrl.contains("360") -> "360p"
        ext == "m3u8" -> "HLS"
        ext == "mpd" -> "DASH"
        isAudio -> ext.uppercase(Locale.US).ifBlank { "AUDIO" }
        isImage -> ext.uppercase(Locale.US).ifBlank { "IMAGE" }
        else -> ext.uppercase(Locale.US).ifBlank { "VIDEO" }
      }

    val inferredName =
      resolvePreferredMediaTitle(
        url = url,
        candidateTitle = domTitle.takeIf { it.isNotBlank() },
        pageTitle = pageTitle,
        mimeType = cleanMime,
        extension = ext,
        isAudio = isAudio,
        isImage = isImage,
        isStream = isStream,
        pageUrl = referer,
        isCandidateVideoSpecific = isDomTitleVideoSpecific,
        matchedMetadata = matchedMetadata
      )

    return DetectedMediaItem(
      url = url,
      title = inferredName,
      mimeType =
        cleanMime.ifBlank {
          when {
            ext == "m3u8" -> "application/x-mpegURL"
            ext == "mpd" -> "application/dash+xml"
            isAudio -> "audio/${ext.ifBlank { "mpeg" }}"
            isImage -> "image/${if (ext == "jpg") "jpeg" else ext.ifBlank { "jpeg" }}"
            else -> "video/${ext.ifBlank { "mp4" }}"
          }
        },
      extension = ext.ifBlank { if (isAudio) "mp3" else if (isImage) "jpg" else "mp4" },
      sizeBytes = contentLength,
      qualityHint = quality,
      referer = referer,
      userAgent = userAgent,
      isAudio = isAudio,
      isImage = isImage,
      isStream = isStream,
      serverIdentity = serverIdentity
    )
  }
}
