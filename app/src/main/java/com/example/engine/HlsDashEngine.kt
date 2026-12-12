package com.example.engine

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.StringReader
import java.net.URI
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.w3c.dom.Element
import org.xml.sax.InputSource

data class StreamVariant(
  val id: String,
  val label: String,
  val resolution: String,
  val bandwidthBps: Long,
  val url: String,
  val mimeType: String,
  val isAudioOnly: Boolean = false
)

data class HlsSegment(
  val url: String,
  val durationSec: Double,
  val keyUrl: String? = null,
  val ivBytes: ByteArray? = null,
  val sequenceIndex: Int,
  val initSegmentUrl: String? = null,
  val initByteRangeStart: Long? = null,
  val initByteRangeLength: Long? = null,
  val byteRangeStart: Long? = null,
  val byteRangeLength: Long? = null,
  val isDiscontinuity: Boolean = false
)

data class DashRepresentation(
  val id: String,
  val label: String,
  val resolution: String,
  val bandwidthBps: Long,
  val mimeType: String,
  val isAudioOnly: Boolean,
  val initUrl: String?,
  val segmentUrls: List<String>,
  val isDrmProtected: Boolean = false
)

data class StreamDownloadResult(
  val success: Boolean,
  val errorMessage: String? = null,
  val resolvedMimeType: String = "video/mp4"
)

/**
 * Real HLS (.m3u8) & DASH (.mpd) parser and multi-chunk segment downloader
 * supporting #EXT-X-MAP, #EXT-X-BYTERANGE, #EXT-X-DISCONTINUITY, AES-128,
 * DASH SegmentTemplate ($Number$ / $Time$ / SegmentTimeline), SegmentList, BaseURL,
 * DRM detection, and dual audio+video muxing.
 */
data class HlsSubtitleTrack(
  val name: String,
  val language: String,
  val uri: String,
  val isDefault: Boolean = false,
  val isAutoSelect: Boolean = false
)

class HlsDashEngine(
  private val client: OkHttpClient,
  private val rateLimiter: TokenBucketRateLimiter? = null
) {

  fun inspectHlsSubtitleTracks(
    masterUrl: String,
    headers: Map<String, String> = emptyMap()
  ): List<HlsSubtitleTrack> {
    val text = fetchText(masterUrl, headers) ?: return emptyList()
    val lines = text.lines().map { it.trim() }
    val results = mutableListOf<HlsSubtitleTrack>()
    for (line in lines) {
      if (line.startsWith("#EXT-X-MEDIA:") && line.contains("TYPE=SUBTITLES")) {
        val name = Regex("NAME=\"([^\"]+)\"").find(line)?.groupValues?.getOrNull(1) ?: "Subtitles"
        val lang = Regex("LANGUAGE=\"([^\"]+)\"").find(line)?.groupValues?.getOrNull(1) ?: ""
        val uri = Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.getOrNull(1)
        val isDefault = line.contains("DEFAULT=YES")
        val isAuto = line.contains("AUTOSELECT=YES")
        if (!uri.isNullOrBlank()) {
          results.add(
            HlsSubtitleTrack(
              name = name,
              language = lang,
              uri = resolveUrl(masterUrl, uri),
              isDefault = isDefault,
              isAutoSelect = isAuto
            )
          )
        }
      }
    }
    return results
  }

  fun isHls(url: String, mimeType: String = ""): Boolean {
    val clean = url.substringBefore('?').lowercase()
    return clean.endsWith(".m3u8") ||
      mimeType.contains("mpegurl", ignoreCase = true) ||
      mimeType.contains("vnd.apple.mpegurl", ignoreCase = true)
  }

  fun isDash(url: String, mimeType: String = ""): Boolean {
    val clean = url.substringBefore('?').lowercase()
    return clean.endsWith(".mpd") || mimeType.contains("dash+xml", ignoreCase = true)
  }

  fun inspectHlsVariants(
    masterUrl: String,
    headers: Map<String, String> = emptyMap()
  ): List<StreamVariant> {
    val text = fetchText(masterUrl, headers) ?: return emptyList()
    return parseHlsMasterVariants(masterUrl, text)
  }

  internal fun parseHlsMasterVariants(masterUrl: String, text: String): List<StreamVariant> {
    val lines = text.lines().map { it.trim() }
    val variants = mutableListOf<StreamVariant>()

    var pendingBandwidth = 0L
    var pendingResolution = ""
    var pendingInf = false
    for (line in lines) {
      if (line.startsWith("#EXT-X-STREAM-INF:")) {
        pendingBandwidth =
          Regex("BANDWIDTH=(\\d+)").find(line)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
        pendingResolution =
          Regex("RESOLUTION=(\\d+x\\d+)").find(line)?.groupValues?.getOrNull(1) ?: ""
        pendingInf = true
      } else if (line.isNotBlank() && !line.startsWith("#") && pendingInf) {
        val resolved = resolveUrl(masterUrl, line)
        val height = pendingResolution.substringAfter('x', "").takeIf { it.isNotBlank() }
        val label =
          when {
            height != null -> "${height}p (${pendingBandwidth / 1000} kbps)"
            pendingBandwidth > 0 -> "${pendingBandwidth / 1000} kbps"
            else -> "HLS Stream"
          }
        variants.add(
          StreamVariant(
            id = resolved,
            label = label,
            resolution = pendingResolution,
            bandwidthBps = pendingBandwidth,
            url = resolved,
            mimeType = "application/x-mpegURL"
          )
        )
        pendingBandwidth = 0L
        pendingResolution = ""
        pendingInf = false
      }
    }

    if (variants.isEmpty() && text.contains("#EXTINF:")) {
      variants.add(
        StreamVariant(
          id = masterUrl,
          label = "Default HLS Stream",
          resolution = "Auto",
          bandwidthBps = 0L,
          url = masterUrl,
          mimeType = "application/x-mpegURL"
        )
      )
    }
    return variants.sortedByDescending { it.bandwidthBps }
  }

  fun parseHlsSegments(
    playlistUrl: String,
    headers: Map<String, String> = emptyMap()
  ): List<HlsSegment> {
    val text = fetchText(playlistUrl, headers) ?: return emptyList()
    return parseHlsSegmentsFromText(playlistUrl, text)
  }

  internal fun parseHlsSegmentsFromText(playlistUrl: String, text: String): List<HlsSegment> {
    val lines = text.lines().map { it.trim() }
    val segments = mutableListOf<HlsSegment>()

    var currentKeyUrl: String? = null
    var currentIv: ByteArray? = null
    var mediaSequence = 0
    var pendingDuration = 0.0
    var initSegUrl: String? = null
    var initRangeStart: Long? = null
    var initRangeLen: Long? = null
    var pendingByteRangeStart: Long? = null
    var pendingByteRangeLen: Long? = null
    var lastByteRangeEnd = 0L
    var pendingDiscontinuity = false

    for (line in lines) {
      when {
        line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
          mediaSequence = line.substringAfter(':').trim().toIntOrNull() ?: 0
        }
        line.startsWith("#EXT-X-DISCONTINUITY") -> {
          pendingDiscontinuity = true
        }
        line.startsWith("#EXT-X-MAP:") -> {
          val rawUri = Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.getOrNull(1)
          initSegUrl = rawUri?.let { resolveUrl(playlistUrl, it) }
          val rangeStr = Regex("BYTERANGE=\"([^\"]+)\"").find(line)?.groupValues?.getOrNull(1)
          if (rangeStr != null) {
            val parts = rangeStr.split('@')
            initRangeLen = parts.getOrNull(0)?.toLongOrNull()
            initRangeStart = parts.getOrNull(1)?.toLongOrNull() ?: 0L
          } else {
            initRangeLen = null
            initRangeStart = null
          }
        }
        line.startsWith("#EXT-X-BYTERANGE:") -> {
          val rawRange = line.substringAfter(':').trim()
          val parts = rawRange.split('@')
          val len = parts.getOrNull(0)?.toLongOrNull()
          val start = parts.getOrNull(1)?.toLongOrNull() ?: lastByteRangeEnd
          pendingByteRangeLen = len
          pendingByteRangeStart = start
          if (len != null) lastByteRangeEnd = start + len
        }
        line.startsWith("#EXT-X-KEY:") -> {
          val method = Regex("METHOD=([^,]+)").find(line)?.groupValues?.getOrNull(1)
          if (method.equals("AES-128", ignoreCase = true)) {
            val rawUri = Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.getOrNull(1)
            currentKeyUrl = rawUri?.let { resolveUrl(playlistUrl, it) }
            val ivHex = Regex("IV=0x([0-9a-fA-F]+)").find(line)?.groupValues?.getOrNull(1)
            currentIv = ivHex?.let { hexToBytes(it.padStart(32, '0')) }
          } else if (method.equals("NONE", ignoreCase = true)) {
            currentKeyUrl = null
            currentIv = null
          }
        }
        line.startsWith("#EXTINF:") -> {
          pendingDuration = line.substringAfter(':').substringBefore(',').toDoubleOrNull() ?: 0.0
        }
        line.isNotBlank() && !line.startsWith("#") -> {
          val segIdx = mediaSequence + segments.size
          val effectiveIv =
            currentIv ?: if (currentKeyUrl != null) sequenceToIv(segIdx) else null
          segments.add(
            HlsSegment(
              url = resolveUrl(playlistUrl, line),
              durationSec = pendingDuration,
              keyUrl = currentKeyUrl,
              ivBytes = effectiveIv,
              sequenceIndex = segIdx,
              initSegmentUrl = initSegUrl,
              initByteRangeStart = initRangeStart,
              initByteRangeLength = initRangeLen,
              byteRangeStart = pendingByteRangeStart,
              byteRangeLength = pendingByteRangeLen,
              isDiscontinuity = pendingDiscontinuity
            )
          )
          pendingDuration = 0.0
          pendingByteRangeStart = null
          pendingByteRangeLen = null
          pendingDiscontinuity = false
        }
      }
    }
    return segments
  }

  fun inspectDashVariants(
    mpdUrl: String,
    headers: Map<String, String> = emptyMap()
  ): List<StreamVariant> {
    val xmlText = fetchText(mpdUrl, headers) ?: return emptyList()
    return parseDashRepresentations(mpdUrl, xmlText).map { rep ->
      StreamVariant(
        id = rep.id,
        label = rep.label,
        resolution = rep.resolution,
        bandwidthBps = rep.bandwidthBps,
        url = rep.segmentUrls.firstOrNull() ?: mpdUrl,
        mimeType = rep.mimeType,
        isAudioOnly = rep.isAudioOnly
      )
    }
  }

  internal fun parseDashRepresentations(mpdUrl: String, xmlText: String): List<DashRepresentation> {
    val reps = mutableListOf<DashRepresentation>()
    runCatching {
      val factory = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
        isExpandEntityReferences = false
      }
      val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(xmlText)))
      val root = doc.documentElement
      val mpdDurationSec = parseIsoDurationSeconds(root.getAttribute("mediaPresentationDuration"))
      val mpdBaseUrl = directChildText(root, "BaseURL")?.let { resolveUrl(mpdUrl, it) } ?: mpdUrl

      val periods = directChildren(root, "Period")
      for (period in periods) {
        val periodDur = parseIsoDurationSeconds(period.getAttribute("duration")) ?: mpdDurationSec ?: 60.0
        val periodBase = directChildText(period, "BaseURL")?.let { resolveUrl(mpdBaseUrl, it) } ?: mpdBaseUrl
        val adaptationSets = directChildren(period, "AdaptationSet")
        for (asEl in adaptationSets) {
          val asMime = asEl.getAttribute("mimeType")
          val asBase = directChildText(asEl, "BaseURL")?.let { resolveUrl(periodBase, it) } ?: periodBase
          val asTemplate = directChild(asEl, "SegmentTemplate")
          val asDrm = directChildren(asEl, "ContentProtection").isNotEmpty()
          val repElements = directChildren(asEl, "Representation")

          for (repEl in repElements) {
            val repId = repEl.getAttribute("id").ifBlank { "${reps.size}" }
            val bandwidth = repEl.getAttribute("bandwidth").toLongOrNull() ?: 0L
            val width = repEl.getAttribute("width")
            val height = repEl.getAttribute("height")
            val mime = repEl.getAttribute("mimeType").ifBlank { asMime }.ifBlank { "video/mp4" }
            val isAudio = mime.startsWith("audio/")
            val repBase = directChildText(repEl, "BaseURL")?.let { resolveUrl(asBase, it) } ?: asBase
            val repDrm = asDrm || directChildren(repEl, "ContentProtection").isNotEmpty()

            val segTemplate = directChild(repEl, "SegmentTemplate") ?: asTemplate
            val segList = directChild(repEl, "SegmentList")

            var initUrl: String? = null
            val segUrls = mutableListOf<String>()

            if (segTemplate != null) {
              val timescale = segTemplate.getAttribute("timescale").toLongOrNull()?.coerceAtLeast(1L) ?: 1L
              val startNumber = segTemplate.getAttribute("startNumber").toLongOrNull() ?: 1L
              val durationAttr = segTemplate.getAttribute("duration").toLongOrNull() ?: 0L
              val initAttr = segTemplate.getAttribute("initialization")
              val mediaAttr = segTemplate.getAttribute("media")

              fun expandVars(tmpl: String, number: Long, time: Long): String =
                tmpl
                  .replace("\$RepresentationID\$", repId)
                  .replace("\$Bandwidth\$", bandwidth.toString())
                  .replace("\$Number\$", number.toString())
                  .replace("\$Time\$", time.toString())

              if (initAttr.isNotBlank()) {
                initUrl = resolveUrl(repBase, expandVars(initAttr, startNumber, 0L))
              }
              val timeline = directChild(segTemplate, "SegmentTimeline")
              if (timeline != null && mediaAttr.isNotBlank()) {
                var currentTime = 0L
                var currentNum = startNumber
                for (sEl in directChildren(timeline, "S")) {
                  val tAttr = sEl.getAttribute("t").toLongOrNull()
                  if (tAttr != null) currentTime = tAttr
                  val dAttr = sEl.getAttribute("d").toLongOrNull() ?: continue
                  val rAttr = sEl.getAttribute("r").toIntOrNull() ?: 0
                  val repeatCount = if (rAttr >= 0) rAttr + 1 else 1
                  repeat(repeatCount) {
                    segUrls.add(resolveUrl(repBase, expandVars(mediaAttr, currentNum, currentTime)))
                    currentTime += dAttr
                    currentNum++
                  }
                }
              } else if (durationAttr > 0L && mediaAttr.isNotBlank()) {
                val segSec = durationAttr.toDouble() / timescale.toDouble()
                val count = kotlin.math.ceil(periodDur / segSec.coerceAtLeast(0.5)).toInt().coerceIn(1, 2000)
                for (idx in 0 until count) {
                  val num = startNumber + idx
                  val time = idx * durationAttr
                  segUrls.add(resolveUrl(repBase, expandVars(mediaAttr, num, time)))
                }
              }
            } else if (segList != null) {
              val initEl = directChild(segList, "Initialization")
              val initSource = initEl?.getAttribute("sourceURL").orEmpty()
              if (initSource.isNotBlank()) initUrl = resolveUrl(repBase, initSource)
              for (segEl in directChildren(segList, "SegmentURL")) {
                val media = segEl.getAttribute("media")
                if (media.isNotBlank()) segUrls.add(resolveUrl(repBase, media))
              }
            } else if (repBase != mpdUrl) {
              segUrls.add(repBase)
            }

            val res = if (width.isNotBlank() && height.isNotBlank()) "${width}x$height" else ""
            val label =
              when {
                isAudio -> "Audio (${bandwidth / 1000} kbps)"
                height.isNotBlank() -> "${height}p DASH (${bandwidth / 1000} kbps)"
                else -> "DASH (${bandwidth / 1000} kbps)"
              }
            if (segUrls.isNotEmpty() || repDrm) {
              reps.add(
                DashRepresentation(
                  id = repId,
                  label = label,
                  resolution = res,
                  bandwidthBps = bandwidth,
                  mimeType = mime,
                  isAudioOnly = isAudio,
                  initUrl = initUrl,
                  segmentUrls = segUrls,
                  isDrmProtected = repDrm
                )
              )
            }
          }
        }
      }
    }
    return reps.sortedByDescending { it.bandwidthBps }
  }

  suspend fun downloadHlsToFile(
    playlistUrl: String,
    outputFile: File,
    headers: Map<String, String>,
    concurrency: Int = 6,
    preferredQuality: String = "1080p",
    isCancelled: () -> Boolean,
    onProgress: (downloadedBytes: Long, completedSegments: Int, totalSegments: Int, speedBps: Long) -> Unit
  ): Boolean {
    val variants = inspectHlsVariants(playlistUrl, headers)
    val chosenVariant = pickBestVariant(variants, preferredQuality)
    val targetUrl = chosenVariant?.url ?: playlistUrl
    val segments = parseHlsSegments(targetUrl, headers)
    if (segments.isEmpty()) return false

    val keyCache = ConcurrentHashMap<String, ByteArray>()
    val initCache = ConcurrentHashMap<String, ByteArray>()
    val writtenInits = HashSet<String>()
    val startNs = System.nanoTime()
    var totalWritten = 0L
    val sem = Semaphore(concurrency.coerceIn(1, 12))

    outputFile.parentFile?.mkdirs()
    BufferedOutputStream(FileOutputStream(outputFile, false), 128 * 1024).use { out ->
      val batchSize = concurrency.coerceIn(1, 12)
      var idx = 0
      while (idx < segments.size) {
        if (isCancelled()) return false
        val end = (idx + batchSize).coerceAtMost(segments.size)
        val batchIndices = idx until end

        val batchBytes =
          coroutineScope {
            batchIndices.map { segPos ->
              async(Dispatchers.IO) {
                sem.withPermit {
                  if (isCancelled()) return@withPermit null
                  val seg = segments[segPos]
                  val initBytes =
                    seg.initSegmentUrl?.let { mapUrl ->
                      val cacheKey = "${mapUrl}_${seg.initByteRangeStart}_${seg.initByteRangeLength}"
                      initCache[cacheKey] ?: fetchBytesWithRetry(
                        mapUrl,
                        headers,
                        seg.initByteRangeStart,
                        seg.initByteRangeLength,
                        isCancelled = isCancelled
                      )?.also { if (it.isNotEmpty()) initCache.putIfAbsent(cacheKey, it) }
                        ?: return@withPermit null
                    }
                  val raw =
                    fetchBytesWithRetry(
                      seg.url,
                      headers,
                      seg.byteRangeStart,
                      seg.byteRangeLength,
                      isCancelled = isCancelled
                    ) ?: return@withPermit null
                  val plain =
                    if (seg.keyUrl != null && seg.ivBytes != null) {
                      val keyBytes =
                        keyCache[seg.keyUrl] ?: fetchBytesWithRetry(
                          seg.keyUrl,
                          headers,
                          isCancelled = isCancelled
                        )?.also { if (it.isNotEmpty()) keyCache.putIfAbsent(seg.keyUrl, it) }
                          ?: return@withPermit null
                      decryptAes128Cbc(raw, keyBytes, seg.ivBytes)
                    } else {
                      raw
                    }
                  Triple(seg, initBytes, plain)
                }
              }
            }.awaitAll()
          }

        for (entry in batchBytes) {
          val (seg, initBytes, plain) = entry ?: return false
          if (initBytes != null && seg.initSegmentUrl != null) {
            val initKey = "${seg.initSegmentUrl}_${seg.initByteRangeStart}"
            if (seg.isDiscontinuity || writtenInits.add(initKey)) {
              out.write(initBytes)
              totalWritten += initBytes.size
            }
          }
          out.write(plain)
          totalWritten += plain.size
        }

        idx = end
        val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.1)
        onProgress(totalWritten, idx, segments.size, (totalWritten / elapsedSec).toLong())
      }
      out.flush()
    }
    return true
  }

  suspend fun downloadDashToFile(
    mpdUrl: String,
    outputFile: File,
    headers: Map<String, String>,
    concurrency: Int = 6,
    preferredQuality: String = "1080p",
    isCancelled: () -> Boolean,
    onProgress: (downloadedBytes: Long, completedSegments: Int, totalSegments: Int, speedBps: Long) -> Unit
  ): StreamDownloadResult {
    val xmlText = fetchTextWithRetry(mpdUrl, headers, isCancelled)
      ?: return StreamDownloadResult(false, "Failed to fetch MPD manifest")
    val reps = parseDashRepresentations(mpdUrl, xmlText)
    if (reps.isEmpty()) {
      return StreamDownloadResult(false, "No playable DASH tracks found in MPD manifest")
    }
    val nonDrm = reps.filter { !it.isDrmProtected }
    if (nonDrm.isEmpty()) {
      return StreamDownloadResult(false, "DRM-protected DASH streams cannot be downloaded")
    }

    val videoReps = nonDrm.filter { !it.isAudioOnly }
    val audioReps = nonDrm.filter { it.isAudioOnly }

    val preferredHeight = preferredQuality.removeSuffix("p").toIntOrNull()
    val chosenVideo =
      if (preferredHeight != null && videoReps.isNotEmpty()) {
        videoReps
          .filter { (it.resolution.substringAfter('x', "").toIntOrNull() ?: Int.MAX_VALUE) <= preferredHeight }
          .maxByOrNull { it.bandwidthBps }
          ?: videoReps.maxByOrNull { it.bandwidthBps }
      } else {
        videoReps.maxByOrNull { it.bandwidthBps }
      }
    val chosenAudio = audioReps.maxByOrNull { it.bandwidthBps }

    val primary = chosenVideo ?: chosenAudio
      ?: return StreamDownloadResult(false, "No DASH stream selected")

    val secondary = if (chosenVideo != null && chosenAudio != null) chosenAudio else null
    val totalSegments = primary.segmentUrls.size + (secondary?.segmentUrls?.size ?: 0)
    val startNs = System.nanoTime()
    var completedCount = 0
    var bytesCount = 0L

    outputFile.parentFile?.mkdirs()
    val videoTemp = if (secondary != null) File(outputFile.parentFile, "${outputFile.name}.dashv.mp4") else outputFile
    val audioTemp = if (secondary != null) File(outputFile.parentFile, "${outputFile.name}.dasha.m4a") else null

    suspend fun downloadTrack(rep: DashRepresentation, target: File): Boolean {
      val sem = Semaphore(concurrency.coerceIn(1, 12))
      BufferedOutputStream(FileOutputStream(target, false), 128 * 1024).use { out ->
        if (!rep.initUrl.isNullOrBlank()) {
          val initBytes = fetchBytesWithRetry(rep.initUrl, headers, isCancelled = isCancelled) ?: return false
          out.write(initBytes)
          bytesCount += initBytes.size
        }
        val batchSize = concurrency.coerceIn(1, 12)
        var i = 0
        while (i < rep.segmentUrls.size) {
          if (isCancelled()) return false
          val end = (i + batchSize).coerceAtMost(rep.segmentUrls.size)
          val chunks =
            coroutineScope {
              (i until end).map { pos ->
                async(Dispatchers.IO) {
                  sem.withPermit {
                    if (isCancelled()) null
                    else fetchBytesWithRetry(rep.segmentUrls[pos], headers, isCancelled = isCancelled)
                  }
                }
              }.awaitAll()
            }
          for (chunk in chunks) {
            if (chunk == null) return false
            out.write(chunk)
            bytesCount += chunk.size
          }
          completedCount += (end - i)
          i = end
          val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.1)
          onProgress(bytesCount, completedCount, totalSegments.coerceAtLeast(1), (bytesCount / elapsedSec).toLong())
        }
        out.flush()
      }
      return true
    }

    val vOk = downloadTrack(primary, videoTemp)
    if (!vOk || isCancelled()) {
      if (secondary != null) videoTemp.delete()
      return StreamDownloadResult(false, if (isCancelled()) "Paused" else "Failed fetching DASH video segments")
    }
    if (secondary != null && audioTemp != null) {
      val aOk = downloadTrack(secondary, audioTemp)
      if (!aOk || isCancelled()) {
        videoTemp.delete()
        audioTemp.delete()
        return StreamDownloadResult(false, if (isCancelled()) "Paused" else "Failed fetching DASH audio segments")
      }
      val muxed = muxAudioVideoMp4(videoTemp, audioTemp, outputFile)
      if (!muxed) {
        if (outputFile.exists()) outputFile.delete()
        if (!videoTemp.renameTo(outputFile)) {
          videoTemp.copyTo(outputFile, overwrite = true)
          videoTemp.delete()
        }
      } else {
        videoTemp.delete()
      }
      audioTemp.delete()
    }
    return StreamDownloadResult(true, resolvedMimeType = primary.mimeType.ifBlank { "video/mp4" })
  }

  private fun muxAudioVideoMp4(videoFile: File, audioFile: File, outFile: File): Boolean {
    var muxer: MediaMuxer? = null
    val videoEx = MediaExtractor()
    val audioEx = MediaExtractor()
    return runCatching {
      videoEx.setDataSource(videoFile.absolutePath)
      audioEx.setDataSource(audioFile.absolutePath)
      var vTrackIdx = -1
      var aTrackIdx = -1
      var vFormat: MediaFormat? = null
      var aFormat: MediaFormat? = null
      for (i in 0 until videoEx.trackCount) {
        val fmt = videoEx.getTrackFormat(i)
        if (fmt.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) {
          vTrackIdx = i; vFormat = fmt; break
        }
      }
      for (i in 0 until audioEx.trackCount) {
        val fmt = audioEx.getTrackFormat(i)
        if (fmt.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
          aTrackIdx = i; aFormat = fmt; break
        }
      }
      if (vTrackIdx < 0 || aTrackIdx < 0 || vFormat == null || aFormat == null) return false

      muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
      val outVideoIdx = muxer!!.addTrack(vFormat)
      val outAudioIdx = muxer!!.addTrack(aFormat)
      muxer!!.start()

      val buf = ByteBuffer.allocate(1024 * 1024)
      val info = MediaCodec.BufferInfo()

      videoEx.selectTrack(vTrackIdx)
      while (true) {
        val sampleSize = videoEx.readSampleData(buf, 0)
        if (sampleSize < 0) break
        info.offset = 0
        info.size = sampleSize
        info.presentationTimeUs = videoEx.sampleTime
        info.flags = videoEx.sampleFlags
        muxer!!.writeSampleData(outVideoIdx, buf, info)
        videoEx.advance()
      }

      audioEx.selectTrack(aTrackIdx)
      while (true) {
        val sampleSize = audioEx.readSampleData(buf, 0)
        if (sampleSize < 0) break
        info.offset = 0
        info.size = sampleSize
        info.presentationTimeUs = audioEx.sampleTime
        info.flags = audioEx.sampleFlags
        muxer!!.writeSampleData(outAudioIdx, buf, info)
        audioEx.advance()
      }
      true
    }.getOrDefault(false).also {
      runCatching { muxer?.stop() }
      runCatching { muxer?.release() }
      runCatching { videoEx.release() }
      runCatching { audioEx.release() }
    }
  }

  private fun pickBestVariant(variants: List<StreamVariant>, preferredQuality: String): StreamVariant? {
    if (variants.isEmpty()) return null
    val targetH = preferredQuality.removeSuffix("p").toIntOrNull()
    if (targetH != null) {
      val matchingOrBelow =
        variants.filter { v ->
          val h = v.resolution.substringAfter('x', "").toIntOrNull() ?: return@filter false
          h <= targetH
        }
      if (matchingOrBelow.isNotEmpty()) return matchingOrBelow.maxByOrNull { it.bandwidthBps }
    }
    return variants.maxByOrNull { it.bandwidthBps }
  }

  private fun parseIsoDurationSeconds(iso: String?): Double? {
    if (iso.isNullOrBlank()) return null
    val m = Regex("PT(?:(\\d+(?:\\.\\d+)?)H)?(?:(\\d+(?:\\.\\d+)?)M)?(?:(\\d+(?:\\.\\d+)?)S)?").find(iso)
      ?: return null
    val h = m.groupValues[1].toDoubleOrNull() ?: 0.0
    val min = m.groupValues[2].toDoubleOrNull() ?: 0.0
    val s = m.groupValues[3].toDoubleOrNull() ?: 0.0
    return h * 3600.0 + min * 60.0 + s
  }

  private fun directChildren(parent: Element, tagName: String): List<Element> {
    val out = ArrayList<Element>()
    val children = parent.childNodes
    for (i in 0 until children.length) {
      val node = children.item(i)
      if (node is Element && node.tagName == tagName) out.add(node)
    }
    return out
  }

  private fun directChild(parent: Element, tagName: String): Element? =
    directChildren(parent, tagName).firstOrNull()

  private fun directChildText(parent: Element, tagName: String): String? =
    directChild(parent, tagName)?.textContent?.trim()?.takeIf { it.isNotEmpty() }

  private fun decryptAes128Cbc(cipherBytes: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
    val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
    return cipher.doFinal(cipherBytes)
  }

  private fun isRetryableHttpCode(code: Int): Boolean =
    code == 408 || code == 429 || code in 500..599

  private fun fetchText(url: String, headers: Map<String, String>): String? {
    for (attempt in 0 until 2) {
      val outcome =
        try {
          val builder = Request.Builder().url(url)
          headers.forEach { (k, v) -> builder.header(k, v) }
          client.newCall(builder.build()).execute().use { resp ->
            when {
              resp.isSuccessful -> return resp.body?.string()
              isRetryableHttpCode(resp.code) -> false
              else -> return null
            }
          }
        } catch (_: IOException) {
          false
        }
      if (!outcome && attempt == 0) {
        runCatching { Thread.sleep(250L) }
      }
    }
    return null
  }

  private suspend fun fetchTextWithRetry(
    url: String,
    headers: Map<String, String>,
    isCancelled: () -> Boolean = { false }
  ): String? {
    val maxAttempts = 3
    for (attempt in 0 until maxAttempts) {
      if (isCancelled()) return null
      val retryableFailure =
        try {
          val builder = Request.Builder().url(url)
          headers.forEach { (k, v) -> builder.header(k, v) }
          client.newCall(builder.build()).execute().use { resp ->
            when {
              resp.isSuccessful -> return resp.body?.string()
              isRetryableHttpCode(resp.code) -> true
              else -> return null
            }
          }
        } catch (_: IOException) {
          true
        }
      if (retryableFailure && attempt < maxAttempts - 1 && !isCancelled()) {
        delay(300L * (1 shl attempt))
      }
    }
    return null
  }

  private suspend fun fetchBytesWithRetry(
    url: String,
    headers: Map<String, String>,
    byteRangeStart: Long? = null,
    byteRangeLength: Long? = null,
    isCancelled: () -> Boolean = { false }
  ): ByteArray? {
    val maxAttempts = 3
    for (attempt in 0 until maxAttempts) {
      if (isCancelled()) return null
      val retryableFailure =
        try {
          val builder = Request.Builder().url(url)
          headers.forEach { (k, v) -> builder.header(k, v) }
          if (byteRangeStart != null && byteRangeLength != null && byteRangeLength > 0L) {
            builder.header("Range", "bytes=$byteRangeStart-${byteRangeStart + byteRangeLength - 1L}")
          }
          client.newCall(builder.build()).execute().use { resp ->
            when {
              resp.isSuccessful || resp.code == 206 -> return resp.body?.bytes()
              isRetryableHttpCode(resp.code) -> true
              else -> return null
            }
          }
        } catch (_: IOException) {
          true
        }
      if (retryableFailure && attempt < maxAttempts - 1 && !isCancelled()) {
        delay(250L * (1 shl attempt))
      }
    }
    return null
  }

  private fun resolveUrl(base: String, relative: String): String =
    runCatching { URI(base).resolve(relative).toString() }.getOrDefault(relative)

  private fun hexToBytes(hex: String): ByteArray {
    val clean = hex.lowercase().replace("0x", "")
    val out = ByteArray(clean.length / 2)
    for (i in out.indices) {
      out[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
    return out
  }

  private fun sequenceToIv(seq: Int): ByteArray {
    val iv = ByteArray(16)
    iv[12] = ((seq ushr 24) and 0xFF).toByte()
    iv[13] = ((seq ushr 16) and 0xFF).toByte()
    iv[14] = ((seq ushr 8) and 0xFF).toByte()
    iv[15] = (seq and 0xFF).toByte()
    return iv
  }
}
