package com.example.engine

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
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
  val resolvedMimeType: String = "video/mp4",
  val preferredExtension: String = "mp4"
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
        val periodDur = parseIsoDurationSeconds(period.getAttribute("duration")) ?: mpdDurationSec ?: 600.0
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
                val count = kotlin.math.ceil(periodDur / segSec.coerceAtLeast(0.5)).toInt().coerceIn(1, 20_000)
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
    concurrency: Int = 8,
    preferredQuality: String = "1080p",
    speedLimitKbps: Int = 0,
    isCancelled: () -> Boolean,
    onProgress: (downloadedBytes: Long, completedSegments: Int, totalSegments: Int, speedBps: Long) -> Unit
  ): StreamDownloadResult {
    val variants = inspectHlsVariants(playlistUrl, headers)
    val chosenVariant = pickBestVariant(variants, preferredQuality)
    val targetUrl = chosenVariant?.url ?: playlistUrl
    val segments = parseHlsSegments(targetUrl, headers)
    if (segments.isEmpty()) {
      return StreamDownloadResult(false, "HLS playlist contains no downloadable segments")
    }

    val keyCache = ConcurrentHashMap<String, ByteArray>()
    val initCache = ConcurrentHashMap<String, ByteArray>()
    val startNs = System.nanoTime()
    var totalWritten = 0L
    val effectiveConcurrency = concurrency.coerceIn(1, 16)
    val sem = Semaphore(effectiveConcurrency)

    outputFile.parentFile?.mkdirs()
    val groupFiles = ArrayList<File>()
    var currentGroupFile: File? = null
    var currentOut: BufferedOutputStream? = null
    var currentInitKey: String? = null
    var detectedIsoBmff = segments.any { it.initSegmentUrl != null }
    var detectedMpegTs = false

    fun openNewGroup(): BufferedOutputStream {
      currentOut?.flush()
      currentOut?.close()
      val grp = File(outputFile.parentFile, "${outputFile.name}.hlsgrp_${groupFiles.size}")
      groupFiles.add(grp)
      currentGroupFile = grp
      return BufferedOutputStream(FileOutputStream(grp, false), 256 * 1024).also { currentOut = it }
    }

    try {
      var activeOut = openNewGroup()
      val batchSize = effectiveConcurrency
      var idx = 0
      while (idx < segments.size) {
        if (isCancelled()) return StreamDownloadResult(false, "Paused")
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
                        speedLimitKbps = speedLimitKbps,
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
                      speedLimitKbps = speedLimitKbps,
                      isCancelled = isCancelled
                    ) ?: return@withPermit null
                  if (raw.isEmpty()) return@withPermit null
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
          val (seg, initBytes, plain) = entry ?: return StreamDownloadResult(false, "HLS stream segment error")
          if (!detectedMpegTs && !detectedIsoBmff) {
            when {
              isLikelyMpegTs(plain) -> detectedMpegTs = true
              isLikelyIsoBmff(initBytes ?: plain) -> detectedIsoBmff = true
            }
          }
          val initKey = seg.initSegmentUrl?.let { "${it}_${seg.initByteRangeStart}_${seg.initByteRangeLength}" }
          val groupAlreadyHasData = (currentGroupFile?.length() ?: 0L) > 0L || totalWritten > 0L
          val needsNewGroup =
            (seg.isDiscontinuity && groupAlreadyHasData) ||
              (initKey != null && currentInitKey != null && initKey != currentInitKey)
          if (needsNewGroup) {
            activeOut = openNewGroup()
            currentInitKey = null
          }
          if (initBytes != null && initKey != null && initKey != currentInitKey) {
            activeOut.write(initBytes)
            totalWritten += initBytes.size
            currentInitKey = initKey
          }
          activeOut.write(plain)
          totalWritten += plain.size
        }

        idx = end
        val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.1)
        onProgress(totalWritten, idx, segments.size, (totalWritten / elapsedSec).toLong())
      }
      activeOut.flush()
      activeOut.close()
      currentOut = null

      val nonEmptyGroups = groupFiles.filter { it.exists() && it.length() > 0L }
      if (nonEmptyGroups.isEmpty()) {
        return StreamDownloadResult(false, "Downloaded HLS stream is empty")
      }

      // Always try remuxing TS/discontinuity/fMP4 groups into a single clean fast-start MP4 with monotonic PTS
      val remuxTmp = File(outputFile.parentFile, "${outputFile.name}.remux.mp4")
      if (remuxTmp.exists()) remuxTmp.delete()
      val remuxed = remuxMediaGroupsToMp4(nonEmptyGroups, remuxTmp)
      if (remuxed && remuxTmp.exists() && remuxTmp.length() > 0L) {
        if (outputFile.exists()) outputFile.delete()
        if (!remuxTmp.renameTo(outputFile)) {
          DownloadStorageHelper.copyStreamFast(FileInputStream(remuxTmp), FileOutputStream(outputFile))
          remuxTmp.delete()
        }
        return StreamDownloadResult(
          success = true,
          resolvedMimeType = "video/mp4",
          preferredExtension = "mp4"
        )
      } else {
        remuxTmp.delete()
      }

      // Fallback when platform MediaMuxer is unavailable (e.g., JVM tests or exotic codecs)
      if (outputFile.exists()) outputFile.delete()
      if (nonEmptyGroups.size == 1) {
        val single = nonEmptyGroups.first()
        if (!single.renameTo(outputFile)) {
          BufferedOutputStream(FileOutputStream(outputFile, false), 256 * 1024).use { out ->
            FileInputStream(single).use { input -> DownloadStorageHelper.copyStreamFast(input, out) }
            out.flush()
          }
        }
      } else {
        BufferedOutputStream(FileOutputStream(outputFile, false), 256 * 1024).use { out ->
          nonEmptyGroups.forEach { grp ->
            FileInputStream(grp).use { input -> DownloadStorageHelper.copyStreamFast(input, out) }
          }
          out.flush()
        }
      }
      val fallbackIsTs = detectedMpegTs || !detectedIsoBmff
      return StreamDownloadResult(
        success = outputFile.exists() && outputFile.length() > 0L,
        resolvedMimeType = if (fallbackIsTs) "video/mp2t" else "video/mp4",
        preferredExtension = if (fallbackIsTs) "ts" else "mp4"
      )
    } finally {
      runCatching { currentOut?.close() }
      groupFiles.forEach { runCatching { if (it.exists()) it.delete() } }
    }
  }

  suspend fun downloadDashToFile(
    mpdUrl: String,
    outputFile: File,
    headers: Map<String, String>,
    concurrency: Int = 8,
    preferredQuality: String = "1080p",
    speedLimitKbps: Int = 0,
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
    val videoTemp = File(outputFile.parentFile, "${outputFile.name}.dashv.mp4")
    val audioTemp = if (secondary != null) File(outputFile.parentFile, "${outputFile.name}.dasha.m4a") else null

    suspend fun downloadTrack(rep: DashRepresentation, target: File): Boolean {
      val effectiveConc = concurrency.coerceIn(1, 16)
      val sem = Semaphore(effectiveConc)
      BufferedOutputStream(FileOutputStream(target, false), 256 * 1024).use { out ->
        if (!rep.initUrl.isNullOrBlank()) {
          val initBytes = fetchBytesWithRetry(rep.initUrl, headers, speedLimitKbps = speedLimitKbps, isCancelled = isCancelled) ?: return false
          out.write(initBytes)
          bytesCount += initBytes.size
        }
        val batchSize = effectiveConc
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
                    else fetchBytesWithRetry(rep.segmentUrls[pos], headers, speedLimitKbps = speedLimitKbps, isCancelled = isCancelled)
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

    try {
      val vOk = downloadTrack(primary, videoTemp)
      if (!vOk || isCancelled()) {
        return StreamDownloadResult(false, if (isCancelled()) "Paused" else "Failed fetching DASH video segments")
      }
      if (secondary != null && audioTemp != null) {
        val aOk = downloadTrack(secondary, audioTemp)
        if (!aOk || isCancelled()) {
          return StreamDownloadResult(false, if (isCancelled()) "Paused" else "Failed fetching DASH audio segments")
        }
        val muxed = muxAudioVideoMp4(videoTemp, audioTemp, outputFile)
        if (!muxed) {
          if (outputFile.exists()) outputFile.delete()
          if (!videoTemp.renameTo(outputFile)) {
            FileInputStream(videoTemp).use { input ->
              FileOutputStream(outputFile).use { out -> DownloadStorageHelper.copyStreamFast(input, out) }
            }
          }
        }
      } else {
        // Remux single-track fMP4 to clean seekable MP4 when MediaMuxer is available
        val remuxed = remuxMediaGroupsToMp4(listOf(videoTemp), outputFile)
        if (!remuxed || !outputFile.exists() || outputFile.length() <= 0L) {
          if (outputFile.exists()) outputFile.delete()
          if (!videoTemp.renameTo(outputFile)) {
            FileInputStream(videoTemp).use { input ->
              FileOutputStream(outputFile).use { out -> DownloadStorageHelper.copyStreamFast(input, out) }
            }
          }
        }
      }
      return StreamDownloadResult(
        success = outputFile.exists() && outputFile.length() > 0L,
        resolvedMimeType = primary.mimeType.ifBlank { "video/mp4" },
        preferredExtension = "mp4"
      )
    } finally {
      if (videoTemp.exists()) videoTemp.delete()
      if (audioTemp != null && audioTemp.exists()) audioTemp.delete()
    }
  }

  private fun isLikelyMpegTs(bytes: ByteArray): Boolean {
    if (bytes.size < 4 || bytes[0].toInt() and 0xFF != 0x47) return false
    return bytes.size < 189 || (bytes[188].toInt() and 0xFF == 0x47)
  }

  private fun isLikelyIsoBmff(bytes: ByteArray): Boolean {
    if (bytes.size < 8) return false
    val tag = String(bytes, 4, 4, Charsets.US_ASCII)
    return tag == "ftyp" || tag == "styp" || tag == "moof" || tag == "sidx"
  }

  /**
   * Remuxes one or more TS/fMP4 discontinuity groups into a single standard MP4 with
   * normalized monotonic timestamps across #EXT-X-DISCONTINUITY boundaries and mid-stream PTS jumps.
   */
  private fun remuxMediaGroupsToMp4(groupFiles: List<File>, outFile: File): Boolean {
    if (groupFiles.isEmpty()) return false
    var muxer: MediaMuxer? = null
    return runCatching {
      var outVideoIdx = -1
      var outAudioIdx = -1
      var bufSize = 2 * 1024 * 1024
      var timelineAnchorUs = 0L
      var lastOverallMaxOutPtsUs = 0L

      val firstEx = MediaExtractor()
      try {
        firstEx.setDataSource(groupFiles.first().absolutePath)
        var vFormat: MediaFormat? = null
        var aFormat: MediaFormat? = null
        for (i in 0 until firstEx.trackCount) {
          val fmt = firstEx.getTrackFormat(i)
          val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
          val maxInput =
            if (fmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
              runCatching { fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrDefault(0)
            } else 0
          if (maxInput > bufSize) bufSize = maxInput + 65536
          if (mime.startsWith("video/") && vFormat == null) vFormat = fmt
          else if (mime.startsWith("audio/") && aFormat == null) aFormat = fmt
        }
        if (vFormat == null && aFormat == null) return false

        muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        if (vFormat != null) outVideoIdx = muxer!!.addTrack(vFormat)
        if (aFormat != null) outAudioIdx = muxer!!.addTrack(aFormat)
        muxer!!.start()
      } finally {
        runCatching { firstEx.release() }
      }

      var buf = ByteBuffer.allocate(bufSize)
      val info = MediaCodec.BufferInfo()

      for (grpFile in groupFiles) {
        val ex = MediaExtractor()
        try {
          ex.setDataSource(grpFile.absolutePath)
          var grpVideoTrack = -1
          var grpAudioTrack = -1
          for (i in 0 until ex.trackCount) {
            val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("video/") && grpVideoTrack < 0 && outVideoIdx >= 0) {
              grpVideoTrack = i
              ex.selectTrack(i)
            } else if (mime.startsWith("audio/") && grpAudioTrack < 0 && outAudioIdx >= 0) {
              grpAudioTrack = i
              ex.selectTrack(i)
            }
          }
          if (grpVideoTrack < 0 && grpAudioTrack < 0) continue

          var groupBaseRawUs = -1L
          var lastVideoRawUs = -1L
          var lastAudioRawUs = -1L
          var intraJumpShiftUs = 0L
          var groupMaxRelativeOutUs = 0L

          while (true) {
            val trackIdx = ex.sampleTrackIndex
            if (trackIdx < 0) break
            val outTrackIdx =
              when (trackIdx) {
                grpVideoTrack -> outVideoIdx
                grpAudioTrack -> outAudioIdx
                else -> -1
              }
            if (outTrackIdx < 0) {
              ex.advance()
              continue
            }

            var sampleSize =
              try {
                ex.readSampleData(buf, 0)
              } catch (_: IllegalArgumentException) {
                buf = ByteBuffer.allocate(buf.capacity() * 2)
                ex.readSampleData(buf, 0)
              }
            if (sampleSize < 0) break

            val rawPtsUs = ex.sampleTime.coerceAtLeast(0L)
            if (groupBaseRawUs < 0L) {
              groupBaseRawUs = rawPtsUs
            }

            val isVideo = trackIdx == grpVideoTrack
            val prevTrackRawUs = if (isVideo) lastVideoRawUs else lastAudioRawUs
            if (prevTrackRawUs >= 0L) {
              val rawDelta = rawPtsUs - prevTrackRawUs
              // Detect sudden mid-stream timestamp reset or multi-second ad-splice gap
              if (rawDelta < -1_500_000L || rawDelta > 4_000_000L) {
                val expectedNextRaw = prevTrackRawUs + (if (isVideo) 33_333L else 21_333L)
                intraJumpShiftUs += (expectedNextRaw - rawPtsUs)
              }
            }
            if (isVideo) lastVideoRawUs = rawPtsUs else lastAudioRawUs = rawPtsUs

            val relOutUs = ((rawPtsUs - groupBaseRawUs) + intraJumpShiftUs).coerceAtLeast(0L)
            if (relOutUs > groupMaxRelativeOutUs) groupMaxRelativeOutUs = relOutUs
            val finalPtsUs = timelineAnchorUs + relOutUs
            if (finalPtsUs > lastOverallMaxOutPtsUs) lastOverallMaxOutPtsUs = finalPtsUs

            info.offset = 0
            info.size = sampleSize
            info.presentationTimeUs = finalPtsUs
            info.flags = ex.sampleFlags
            buf.position(0)
            buf.limit(sampleSize)
            muxer!!.writeSampleData(outTrackIdx, buf, info)
            ex.advance()
          }
          timelineAnchorUs = lastOverallMaxOutPtsUs + 33_333L
        } finally {
          runCatching { ex.release() }
        }
      }
      lastOverallMaxOutPtsUs > 0L
    }.getOrDefault(false).also {
      runCatching { muxer?.stop() }
      runCatching { muxer?.release() }
    }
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
      var bufSize = 2 * 1024 * 1024
      for (i in 0 until videoEx.trackCount) {
        val fmt = videoEx.getTrackFormat(i)
        if (fmt.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) {
          vTrackIdx = i
          vFormat = fmt
          if (fmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
            bufSize = maxOf(bufSize, runCatching { fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrDefault(0) + 65536)
          }
          break
        }
      }
      for (i in 0 until audioEx.trackCount) {
        val fmt = audioEx.getTrackFormat(i)
        if (fmt.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
          aTrackIdx = i
          aFormat = fmt
          break
        }
      }
      if (vTrackIdx < 0 || aTrackIdx < 0 || vFormat == null || aFormat == null) return false

      muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
      val outVideoIdx = muxer!!.addTrack(vFormat)
      val outAudioIdx = muxer!!.addTrack(aFormat)
      muxer!!.start()

      var buf = ByteBuffer.allocate(bufSize)
      val info = MediaCodec.BufferInfo()

      videoEx.selectTrack(vTrackIdx)
      audioEx.selectTrack(aTrackIdx)

      var vHasMore = videoEx.sampleTrackIndex >= 0
      var aHasMore = audioEx.sampleTrackIndex >= 0
      val vBaseRaw = if (vHasMore) videoEx.sampleTime.coerceAtLeast(0L) else 0L
      val aBaseRaw = if (aHasMore) audioEx.sampleTime.coerceAtLeast(0L) else 0L
      val commonBase = minOf(vBaseRaw, aBaseRaw)

      // Interleave video and audio samples chronologically so players never seek across the entire file
      while (vHasMore || aHasMore) {
        val vPts = if (vHasMore) (videoEx.sampleTime.coerceAtLeast(0L) - commonBase).coerceAtLeast(0L) else Long.MAX_VALUE
        val aPts = if (aHasMore) (audioEx.sampleTime.coerceAtLeast(0L) - commonBase).coerceAtLeast(0L) else Long.MAX_VALUE
        if (vHasMore && vPts <= aPts) {
          val sampleSize =
            try {
              videoEx.readSampleData(buf, 0)
            } catch (_: IllegalArgumentException) {
              buf = ByteBuffer.allocate(buf.capacity() * 2)
              videoEx.readSampleData(buf, 0)
            }
          if (sampleSize < 0) {
            vHasMore = false
          } else {
            info.offset = 0
            info.size = sampleSize
            info.presentationTimeUs = vPts
            info.flags = videoEx.sampleFlags
            buf.position(0)
            buf.limit(sampleSize)
            muxer!!.writeSampleData(outVideoIdx, buf, info)
            vHasMore = videoEx.advance()
          }
        } else if (aHasMore) {
          val sampleSize =
            try {
              audioEx.readSampleData(buf, 0)
            } catch (_: IllegalArgumentException) {
              buf = ByteBuffer.allocate(buf.capacity() * 2)
              audioEx.readSampleData(buf, 0)
            }
          if (sampleSize < 0) {
            aHasMore = false
          } else {
            info.offset = 0
            info.size = sampleSize
            info.presentationTimeUs = aPts
            info.flags = audioEx.sampleFlags
            buf.position(0)
            buf.limit(sampleSize)
            muxer!!.writeSampleData(outAudioIdx, buf, info)
            aHasMore = audioEx.advance()
          }
        }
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
    val m =
      Regex("PT(?:(\\d+(?:\\.\\d+)?)H)?(?:(\\d+(?:\\.\\d+)?)M)?(?:(\\d+(?:\\.\\d+)?)S)?", RegexOption.IGNORE_CASE)
        .find(iso)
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

  private fun isHtmlErrorPayload(contentType: String?, bytes: ByteArray): Boolean {
    if (contentType != null && contentType.contains("text/html", ignoreCase = true)) return true
    if (bytes.isEmpty()) return true
    val head = String(bytes, 0, minOf(bytes.size, 64), Charsets.US_ASCII).trimStart().lowercase()
    return head.startsWith("<!doctype") || head.startsWith("<html")
  }

  private suspend fun fetchBytesWithRetry(
    url: String,
    headers: Map<String, String>,
    byteRangeStart: Long? = null,
    byteRangeLength: Long? = null,
    speedLimitKbps: Int = 0,
    isCancelled: () -> Boolean = { false }
  ): ByteArray? {
    val maxAttempts = 3
    for (attempt in 0 until maxAttempts) {
      if (isCancelled()) return null
      val retryableFailure =
        try {
          val builder = Request.Builder().url(url)
          headers.forEach { (k, v) -> builder.header(k, v) }
          val hasByteRange = byteRangeStart != null && byteRangeLength != null && byteRangeLength > 0L
          if (hasByteRange) {
            builder.header("Range", "bytes=$byteRangeStart-${byteRangeStart!! + byteRangeLength!! - 1L}")
          }
          client.newCall(builder.build()).execute().use { resp ->
            val contentType = resp.header("Content-Type")
            when {
              resp.code == 206 -> {
                if (hasByteRange) {
                  val cr = resp.header("Content-Range")
                  if (cr != null && !DownloadMetadataHelper.isValidContentRange(cr, byteRangeStart!!)) {
                    return null
                  }
                }
                val raw = resp.body?.bytes() ?: return null
                if (isHtmlErrorPayload(contentType, raw)) return null
                val expectedLen = byteRangeLength?.toInt()
                val sliced =
                  if (hasByteRange && expectedLen != null && raw.size > expectedLen) {
                    raw.copyOfRange(0, expectedLen)
                  } else {
                    raw
                  }
                if (speedLimitKbps > 0 && sliced.isNotEmpty()) {
                  rateLimiter?.acquire(sliced.size, speedLimitKbps)
                }
                return sliced
              }
              resp.isSuccessful -> {
                if (hasByteRange) {
                  // Server ignored Range header and sent HTTP 200 full resource: slice exact byte range
                  val bodyStream = resp.body?.byteStream() ?: return null
                  var toSkip = byteRangeStart!!
                  val skipBuf = ByteArray(16 * 1024)
                  while (toSkip > 0L) {
                    val skipped = bodyStream.read(skipBuf, 0, minOf(skipBuf.size.toLong(), toSkip).toInt())
                    if (skipped == -1) break
                    toSkip -= skipped
                  }
                  if (toSkip > 0L) return null
                  val targetLen = byteRangeLength!!.toInt()
                  val sliced = ByteArray(targetLen)
                  var filled = 0
                  while (filled < targetLen) {
                    val r = bodyStream.read(sliced, filled, targetLen - filled)
                    if (r == -1) break
                    filled += r
                  }
                  val trimmed = if (filled == targetLen) sliced else sliced.copyOf(filled)
                  if (isHtmlErrorPayload(contentType, trimmed)) return null
                  if (speedLimitKbps > 0 && trimmed.isNotEmpty()) {
                    rateLimiter?.acquire(trimmed.size, speedLimitKbps)
                  }
                  return trimmed
                } else {
                  val raw = resp.body?.bytes() ?: return null
                  if (isHtmlErrorPayload(contentType, raw)) return null
                  if (speedLimitKbps > 0 && raw.isNotEmpty()) {
                    rateLimiter?.acquire(raw.size, speedLimitKbps)
                  }
                  return raw
                }
              }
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
