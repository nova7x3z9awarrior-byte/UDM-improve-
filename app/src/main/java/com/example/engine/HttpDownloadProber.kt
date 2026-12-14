package com.example.engine

import java.net.InetSocketAddress
import java.net.Proxy
import okhttp3.OkHttpClient
import okhttp3.Request

data class UrlProbeResult(
  val finalUrl: String,
  val fileName: String,
  val totalBytes: Long,
  val mimeType: String,
  val supportsRange: Boolean,
  val eTag: String,
  val lastModified: String,
  val isAccessible: Boolean,
  val errorMessage: String? = null,
  val expectedChecksum: String = ""
)

internal class HttpDownloadProber(
  private val baseClient: OkHttpClient
) {

  fun clientForProxy(proxyAddress: String): OkHttpClient {
    val trimmed = proxyAddress.trim()
    if (trimmed.isBlank()) return baseClient
    val host = trimmed.substringBeforeLast(':').trim()
    val port = trimmed.substringAfterLast(':', "").trim().toIntOrNull() ?: 8080
    if (host.isBlank() || port !in 1..65535) return baseClient
    return baseClient.newBuilder()
      .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(host, port)))
      .build()
  }

  fun probeUrl(
    url: String,
    referer: String = "",
    userAgent: String = VideoExtractorEngine.DEFAULT_UA,
    proxyAddress: String = ""
  ): UrlProbeResult {
    val effectiveClient = clientForProxy(proxyAddress)
    var lastErr: Throwable? = null
    for (attempt in 0 until 2) {
      val result =
        runCatching {
          val headReq =
            Request.Builder()
              .url(url)
              .head()
              .header("User-Agent", userAgent)
              .apply { if (referer.isNotBlank()) header("Referer", referer) }
              .build()

          var headFallback: UrlProbeResult? = null
          effectiveClient.newCall(headReq).execute().use { resp ->
            val finalUrl = resp.request.url.toString()
            val length = resp.header("Content-Length")?.toLongOrNull() ?: -1L
            val acceptRangesHeader = resp.header("Accept-Ranges")?.trim().orEmpty()
            val acceptRanges = acceptRangesHeader.contains("bytes", ignoreCase = true)
            val explicitlyNoRange = acceptRangesHeader.equals("none", ignoreCase = true)
            val mime = resp.header("Content-Type")?.substringBefore(';')?.trim().orEmpty()
            val disp = resp.header("Content-Disposition")
            val eTag = resp.header("ETag").orEmpty()
            val lastMod = resp.header("Last-Modified").orEmpty()
            val expectedChecksum =
              ChecksumHelper.parseServerChecksumHeaders(
                contentMd5 = resp.header("Content-MD5"),
                digest = resp.header("Digest"),
                reprDigest = resp.header("Repr-Digest")
              ).orEmpty()

            if (resp.isSuccessful && length >= 0L && (acceptRanges || explicitlyNoRange)) {
              return UrlProbeResult(
                finalUrl = finalUrl,
                fileName = FormatUtils.guessFileName(finalUrl, disp, mime),
                totalBytes = length,
                mimeType = mime.ifBlank { "application/octet-stream" },
                supportsRange = acceptRanges,
                eTag = eTag,
                lastModified = lastMod,
                isAccessible = true,
                expectedChecksum = expectedChecksum
              )
            }
            if (resp.isSuccessful && acceptRanges) {
              headFallback =
                UrlProbeResult(
                  finalUrl = finalUrl,
                  fileName = FormatUtils.guessFileName(finalUrl, disp, mime),
                  totalBytes = length,
                  mimeType = mime.ifBlank { "application/octet-stream" },
                  supportsRange = true,
                  eTag = eTag,
                  lastModified = lastMod,
                  isAccessible = true,
                  expectedChecksum = expectedChecksum
                )
            }
          }

          val rangeReq =
            Request.Builder()
              .url(url)
              .get()
              .header("User-Agent", userAgent)
              .header("Range", "bytes=0-0")
              .apply { if (referer.isNotBlank()) header("Referer", referer) }
              .build()

          effectiveClient.newCall(rangeReq).execute().use { resp ->
            val finalUrl = resp.request.url.toString()
            val contentRange = resp.header("Content-Range")
            val totalFromRange = contentRange?.substringAfter('/')?.toLongOrNull() ?: -1L
            if (headFallback != null && resp.code != 206) {
              return@runCatching headFallback!!
            }
            val length =
              if (totalFromRange > 0L) totalFromRange
              else resp.header("Content-Length")?.toLongOrNull() ?: (headFallback?.totalBytes ?: -1L)
            val mime = resp.header("Content-Type")?.substringBefore(';')?.trim().orEmpty()
            val disp = resp.header("Content-Disposition")
            val eTag = resp.header("ETag").orEmpty()
            val lastMod = resp.header("Last-Modified").orEmpty()
            val expectedChecksum =
              ChecksumHelper.parseServerChecksumHeaders(
                contentMd5 = resp.header("Content-MD5"),
                digest = resp.header("Digest"),
                reprDigest = resp.header("Repr-Digest")
              ) ?: headFallback?.expectedChecksum.orEmpty()
            val ok = resp.isSuccessful || resp.code == 206
            UrlProbeResult(
              finalUrl = finalUrl,
              fileName = FormatUtils.guessFileName(finalUrl, disp, mime),
              totalBytes = length,
              mimeType = mime.ifBlank { "application/octet-stream" },
              supportsRange = (resp.code == 206 && length > 0L) || (headFallback?.supportsRange == true),
              eTag = eTag,
              lastModified = lastMod,
              isAccessible = ok,
              errorMessage = if (!ok) "HTTP ${resp.code}" else null,
              expectedChecksum = expectedChecksum
            )
          }
        }
      if (result.isSuccess) {
        val probe = result.getOrThrow()
        if (probe.isAccessible || attempt == 1) return probe
      } else {
        lastErr = result.exceptionOrNull()
      }
      if (attempt == 0) {
        runCatching { Thread.sleep(300L) }
      }
    }
    return UrlProbeResult(
      finalUrl = url,
      fileName = FormatUtils.guessFileName(url),
      totalBytes = -1L,
      mimeType = "application/octet-stream",
      supportsRange = false,
      eTag = "",
      lastModified = "",
      isAccessible = false,
      errorMessage = lastErr?.message ?: "Network error"
    )
  }
}
