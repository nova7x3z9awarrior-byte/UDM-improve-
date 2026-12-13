package com.example.engine

import android.app.DownloadManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import androidx.compose.runtime.Immutable
import com.example.data.DownloadDao
import com.example.data.DownloadEntity
import com.example.data.StatsDailyEntity
import com.example.data.StatsDao
import com.example.data.TransferKind
import com.example.data.TransferStatus
import com.example.data.UdmSettings
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.Proxy
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

data class UrlProbeResult(
  val finalUrl: String,
  val fileName: String,
  val totalBytes: Long,
  val mimeType: String,
  val supportsRange: Boolean,
  val eTag: String,
  val lastModified: String,
  val isAccessible: Boolean,
  val errorMessage: String? = null
)

data class DownloadCompletionEvent(val id: String, val title: String, val filePath: String)

data class StorageStats(val freeBytes: Long, val totalBytes: Long) {
  val freePercent: Double
    get() = if (totalBytes > 0L) (freeBytes.toDouble() / totalBytes.toDouble()) * 100.0 else 0.0
}

data class ItemDownloadOptions(
  val wifiOnly: Boolean? = null,
  val retryEnabled: Boolean? = null,
  val proxyAddress: String = "",
  val customTreeUri: String = "",
  val targetSubfolder: String = "",
  val overwriteExisting: Boolean = false
)

@Immutable
data class TransferLiveProgress(
  val downloadedBytes: Long,
  val totalBytes: Long,
  val speedBytesPerSec: Long,
  val etaSeconds: Long,
  val status: TransferStatus
)

/**
 * High-performance HTTP/HTTPS, Multi-Part (up to 32 chunks), HLS & DASH download engine
 * with central queue scheduling, VPN/Wi-Fi/Battery/Overnight window guards, strict HTTP 206 &
 * Content-Range validation, ETag/Last-Modified resume safety, SAF verification, and
 * separated high-frequency telemetry (StateFlow) vs low-frequency Room persistence.
 */
class HttpDownloadEngine(
  private val context: Context,
  private val client: OkHttpClient,
  private val downloadDao: DownloadDao,
  private val hlsDashEngine: HlsDashEngine,
  private val statsDao: StatsDao? = null,
  val rateLimiter: TokenBucketRateLimiter? = null,
  val debridResolver: TorrentDebridResolver? = null
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val activeJobs = ConcurrentHashMap<String, Job>()
  private val activeCalls = ConcurrentHashMap<String, CopyOnWriteArrayList<Call>>()
  private val pauseFlags = ConcurrentHashMap<String, AtomicBoolean>()
  private val deletedIds = ConcurrentHashMap.newKeySet<String>()
  private val schedulerMutex = Mutex()
  private val stagingMutex = Mutex()
  private val statsMutex = Mutex()
  private val itemStateLocks = ConcurrentHashMap<String, Mutex>()
  private val storageHelper = DownloadStorageHelper(context)
  @Volatile private var latestSettings: UdmSettings = UdmSettings()

  private val _liveProgress = MutableStateFlow<Map<String, TransferLiveProgress>>(emptyMap())
  val liveProgress: StateFlow<Map<String, TransferLiveProgress>> = _liveProgress.asStateFlow()

  fun progressFlowFor(id: String): Flow<TransferLiveProgress?> =
    _liveProgress.map { it[id] }.distinctUntilChanged()

  private fun lockFor(id: String): Mutex = itemStateLocks.computeIfAbsent(id) { Mutex() }

  private val _completions = MutableSharedFlow<DownloadCompletionEvent>(extraBufferCapacity = 16)
  val completions: SharedFlow<DownloadCompletionEvent> = _completions

  private val _closeWhenDoneEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
  val closeWhenDoneEvents: SharedFlow<Unit> = _closeWhenDoneEvents

  fun baseDownloadDir(): File = storageHelper.baseDownloadDir()

  fun findExistingDestinationFile(subfolder: String, fileName: String): File? {
    val dir = if (subfolder.isNotBlank()) File(baseDownloadDir(), subfolder) else baseDownloadDir()
    val target = File(dir, fileName)
    if (target.exists() && target.length() > 0L) return target
    val pubDir = publicDownloadDir(subfolder)
    val pubTarget = File(pubDir, fileName)
    if (pubTarget.exists() && pubTarget.length() > 0L) return pubTarget
    return null
  }

  suspend fun computeTransferChecksums(item: DownloadEntity): FileChecksums? {
    val file = File(item.filePath)
    if (!file.exists() || !file.canRead() || file.length() <= 0L) return null
    return ChecksumHelper.computeHashes(file)
  }

  fun publicUdmRootDir(): File = storageHelper.publicUdmRootDir()

  fun publicDownloadDir(category: String = ""): File = storageHelper.publicDownloadDir(category)

  fun ensurePublicCategorySubfolders() = storageHelper.ensurePublicCategorySubfolders()

  private fun resolveEffectiveCategory(
    fileName: String,
    mimeType: String,
    itemOpts: ItemDownloadOptions,
    settings: UdmSettings
  ): String = storageHelper.resolveEffectiveCategory(fileName, mimeType, itemOpts, settings)

  private suspend fun resolveLockedStagingTarget(
    item: DownloadEntity,
    category: String,
    finalName: String,
    overwriteExisting: Boolean = false
  ): File =
    stagingMutex.withLock {
      val claimedByOtherIds =
        downloadDao.getAllOnce()
          .asSequence()
          .filter { other ->
            if (other.id == item.id || other.status.isCompleted || other.filePath.isBlank()) false
            else {
              // Yield to peers that are already actively downloading, created earlier, or break ties by ID
              other.status.isActive ||
                other.createdAt < item.createdAt ||
                (other.createdAt == item.createdAt && other.id < item.id)
            }
          }
          .map { it.filePath }
          .toSet()
      storageHelper.resolveWritableStagingTarget(
        item = item,
        category = category,
        finalName = finalName,
        overwriteExisting = overwriteExisting,
        claimedByOtherIds = claimedByOtherIds
      )
    }

  fun storageStats(path: File = baseDownloadDir()): StorageStats = storageHelper.storageStats(path)

  fun hasEnoughStorage(requiredBytes: Long): Boolean = storageHelper.hasEnoughStorage(requiredBytes)

  private fun isWifiAvailable(): Boolean {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
    val net = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(net) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
      caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
  }

  fun evaluateBlockingRuleForItem(item: DownloadEntity, settings: UdmSettings): String? {
    evaluateBlockingRule(settings)?.let { return it }
    val itemOpts = parseItemOptions(item.metadataJson)
    if (itemOpts.wifiOnly == true && !isWifiAvailable()) {
      return "Waiting for Wi-Fi connection"
    }
    return null
  }

  fun evaluateBlockingRule(settings: UdmSettings): String? {
    if (settings.globalPausedAll) return "Paused all transfers"
    if (settings.schedulingEnabled) {
      val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
      if (!isHourInScheduleWindow(hour, settings.scheduleStartHour, settings.scheduleEndHour)) {
        return "Waiting for scheduled window (${settings.scheduleStartHour}:00–${settings.scheduleEndHour}:00)"
      }
    }
    val cm = context.getSystemService(ConnectivityManager::class.java)
    val net = cm?.activeNetwork
    val caps = cm?.getNetworkCapabilities(net)
    if (settings.requireVpn && caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) {
      return "Waiting for VPN connection"
    }
    if (settings.wifiOnly && caps != null && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
      return "Waiting for Wi-Fi connection"
    }
    val bm = context.getSystemService(BatteryManager::class.java)
    val batteryPct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 100
    val isCharging = bm?.isCharging ?: false
    if (settings.chargingOnly && !isCharging) {
      return "Waiting for charger"
    }
    if (!isCharging && settings.pauseBelowBatteryPercent > 0 && batteryPct in 1 until settings.pauseBelowBatteryPercent) {
      return "Paused: battery below ${settings.pauseBelowBatteryPercent}%"
    }
    return null
  }

  fun scheduleQueue(settings: UdmSettings) {
    latestSettings = settings
    scope.launch {
      schedulerMutex.withLock {
        val all = downloadDao.getAllOnce()
        val blockingRule = evaluateBlockingRule(settings)
        if (blockingRule != null) {
          all.filter { it.status == TransferStatus.DOWNLOADING || it.status == TransferStatus.RESOLVING || it.status == TransferStatus.QUEUED }
            .forEach { d ->
              pauseFlags[d.id]?.set(true)
              activeCalls.remove(d.id)?.forEach { runCatching { it.cancel() } }
              activeJobs.remove(d.id)?.cancel()
              downloadDao.updateStatus(d.id, TransferStatus.PAUSED, byRule = true, reason = blockingRule)
            }
          return@withLock
        }

        val maxConc = settings.maxConcurrentDownloads.coerceIn(1, 6)
        val runningCount = activeJobs.count { it.value.isActive }
        var slotsAvailable = (maxConc - runningCount).coerceAtLeast(0)
        if (slotsAvailable <= 0) return@withLock

        val candidates =
          all.filter {
            (it.status == TransferStatus.QUEUED || (it.status == TransferStatus.PAUSED && it.isPausedByRule)) &&
              activeJobs[it.id]?.isActive != true &&
              !deletedIds.contains(it.id)
          }.sortedWith(compareByDescending<DownloadEntity> { it.priority }.thenBy { it.createdAt })

        candidates.forEach { entity ->
          if (slotsAvailable <= 0) return@forEach
          val itemRule = evaluateBlockingRuleForItem(entity, settings)
          if (itemRule != null) {
            if (entity.status != TransferStatus.PAUSED || !entity.isPausedByRule || entity.pausedReason != itemRule) {
              downloadDao.updateStatus(entity.id, TransferStatus.PAUSED, byRule = true, reason = itemRule)
            }
          } else {
            launchWorker(entity, settings)
            slotsAvailable--
          }
        }
      }
    }
  }

  fun enqueueAndStart(item: DownloadEntity, settings: UdmSettings) {
    latestSettings = settings
    deletedIds.remove(item.id)
    val prepared = item.copy(originalUrl = item.originalUrl.ifBlank { item.url })
    scope.launch {
      lockFor(prepared.id).withLock {
        val itemRule = evaluateBlockingRuleForItem(prepared, settings)
        if (itemRule != null) {
          downloadDao.upsert(prepared.copy(status = TransferStatus.PAUSED, isPausedByRule = true, pausedReason = itemRule))
        } else {
          downloadDao.upsert(prepared.copy(status = TransferStatus.QUEUED, isPausedByRule = false, pausedReason = ""))
        }
      }
      scheduleQueue(settings)
    }
  }

  fun startOrResume(item: DownloadEntity, settings: UdmSettings) {
    latestSettings = settings
    deletedIds.remove(item.id)
    if (activeJobs[item.id]?.isActive == true) return
    scope.launch {
      val latestItem = lockFor(item.id).withLock { downloadDao.getById(item.id) } ?: item
      if (deletedIds.contains(latestItem.id) || latestItem.status.isCompleted) return@launch
      val ruleReason = evaluateBlockingRuleForItem(latestItem, settings)
      if (ruleReason != null) {
        lockFor(latestItem.id).withLock {
          downloadDao.updateStatus(latestItem.id, TransferStatus.PAUSED, byRule = true, reason = ruleReason)
        }
        return@launch
      }
      val maxConc = settings.maxConcurrentDownloads.coerceIn(1, 6)
      val runningCount = activeJobs.count { it.value.isActive }
      if (runningCount >= maxConc) {
        lockFor(latestItem.id).withLock {
          downloadDao.upsert(latestItem.copy(status = TransferStatus.QUEUED, errorMessage = "", isPausedByRule = false, pausedReason = ""))
        }
        return@launch
      }
      launchWorker(latestItem, settings)
    }
  }

  private fun launchWorker(item: DownloadEntity, settings: UdmSettings) {
    if (activeJobs[item.id]?.isActive == true) return
    deletedIds.remove(item.id)
    val cancelFlag = AtomicBoolean(false)
    pauseFlags[item.id] = cancelFlag
    activeCalls[item.id] = CopyOnWriteArrayList()

    val job =
      scope.launch {
        try {
          if (deletedIds.contains(item.id)) return@launch
          val freshItem = lockFor(item.id).withLock { downloadDao.getById(item.id) } ?: item
          if (deletedIds.contains(freshItem.id) || freshItem.status.isCompleted) return@launch
          lockFor(freshItem.id).withLock {
            downloadDao.upsert(
              freshItem.copy(
                status = TransferStatus.RESOLVING,
                errorMessage = "",
                isPausedByRule = false,
                pausedReason = ""
              )
            )
          }

          when {
            freshItem.kind == TransferKind.TORRENT || TorrentParser.isMagnetUri(freshItem.url) -> {
              runTorrentDebridDownload(freshItem, settings, cancelFlag)
            }
            freshItem.kind == TransferKind.HLS || hlsDashEngine.isHls(freshItem.url, freshItem.mimeType) -> {
              runHlsDownload(freshItem, settings, cancelFlag)
            }
            freshItem.kind == TransferKind.DASH || hlsDashEngine.isDash(freshItem.url, freshItem.mimeType) -> {
              runDashDownload(freshItem, settings, cancelFlag)
            }
            else -> {
              runHttpDownload(freshItem, settings, cancelFlag)
            }
          }
        } catch (_: CancellationException) {
          // Handled via pause/cancel
        } catch (e: Exception) {
          if (!cancelFlag.get() && !deletedIds.contains(item.id)) {
            val latest = downloadDao.getById(item.id) ?: item
            handleTransientFailure(latest, e.message ?: "Download failed", latestSettings, retryable = true)
          }
        } finally {
          activeJobs.remove(item.id)
          activeCalls.remove(item.id)
          removeLiveProgress(item.id)
          scheduleQueue(latestSettings)
          checkCloseWhenDone(latestSettings)
        }
      }
    activeJobs[item.id] = job
  }

  private suspend fun runTorrentDebridDownload(
    item: DownloadEntity,
    settings: UdmSettings,
    cancelFlag: AtomicBoolean
  ) {
    val resolver = debridResolver
    if (resolver == null || !resolver.hasConfiguredProvider(settings)) {
      downloadDao.upsert(
        item.copy(
          status = TransferStatus.PAUSED,
          errorMessage = "Configure Real-Debrid, TorBox, or AllDebrid in Settings → Debrid",
          isPausedByRule = false,
          pausedReason = "Configure Real-Debrid, TorBox, or AllDebrid in Settings → Debrid",
          speedBytesPerSec = 0L,
          etaSeconds = -1L
        )
      )
      return
    }

    val (infoHash, selectedPaths) =
      runCatching {
        if (item.metadataJson.isBlank()) "" to emptySet<String>()
        else {
          val obj = JSONObject(item.metadataJson)
          val hash = obj.optString("infoHash")
          val arr = obj.optJSONArray("files")
          val paths = HashSet<String>()
          if (arr != null) {
            for (i in 0 until arr.length()) {
              arr.optJSONObject(i)?.optString("path")?.takeIf { it.isNotBlank() }?.let { paths.add(it) }
            }
          }
          hash to paths
        }
      }.getOrDefault("" to emptySet())

    when (val res = resolver.resolveMagnetOrTorrent(
      magnetOrUrl = item.url,
      infoHash = infoHash,
      preferredFileName = item.title,
      selectedFilePaths = selectedPaths,
      settings = settings
    )) {
      is DebridResolveResult.Failure -> {
        if (!cancelFlag.get() && !deletedIds.contains(item.id)) {
          handleTransientFailure(item, res.reason, settings, retryable = res.retryable)
        }
      }
      is DebridResolveResult.Success -> {
        if (cancelFlag.get() || deletedIds.contains(item.id)) return
        val downloads = res.downloads
        if (downloads.isEmpty()) {
          handleTransientFailure(item, "Debrid returned no downloadable files", settings, retryable = true)
          return
        }
        val primary = downloads.first()
        val resolvedTitle = FormatUtils.sanitizeFileName(primary.fileName.ifBlank { item.title })
        val resolvedEntity =
          item.copy(
            title = resolvedTitle,
            url = primary.directUrl,
            originalUrl = item.originalUrl.ifBlank { item.url },
            mimeType = primary.mimeType.ifBlank { item.mimeType },
            totalBytes = if (primary.fileSize > 0L) primary.fileSize else item.totalBytes,
            kind = TransferKind.DIRECT,
            errorMessage = ""
          )
        lockFor(item.id).withLock {
          if (!cancelFlag.get() && !deletedIds.contains(item.id)) {
            downloadDao.upsert(resolvedEntity)
          }
        }
        // Enqueue remaining files if this multi-file torrent resolved multiple direct links
        downloads.drop(1).forEach { extra ->
          val extraEntity =
            DownloadEntity(
              id = UUID.randomUUID().toString(),
              title = FormatUtils.sanitizeFileName(extra.fileName),
              url = extra.directUrl,
              originalUrl = item.originalUrl.ifBlank { item.url },
              mimeType = extra.mimeType,
              kind = TransferKind.DIRECT,
              status = TransferStatus.QUEUED,
              totalBytes = extra.fileSize.coerceAtLeast(-1L),
              partsCount = settings.partsCount
            )
          downloadDao.upsert(extraEntity)
        }
        runHttpDownload(resolvedEntity, settings, cancelFlag)
      }
    }
  }

  private suspend fun runHttpDownload(
    item: DownloadEntity,
    settings: UdmSettings,
    cancelFlag: AtomicBoolean
  ) {
    val itemOpts = parseItemOptions(item.metadataJson)
    val probe = probeUrl(item.url, item.referer, item.userAgent.ifBlank { VideoExtractorEngine.DEFAULT_UA }, itemOpts.proxyAddress)
    if (!probe.isAccessible) {
      val expired = probe.errorMessage?.contains("403") == true || probe.errorMessage?.contains("410") == true
      if (expired) {
        downloadDao.upsert(
          item.copy(
            status = TransferStatus.NEEDS_LINK,
            errorMessage = probe.errorMessage ?: "Download link expired (HTTP 403/410)",
            speedBytesPerSec = 0L,
            etaSeconds = -1L
          )
        )
        recordDailyFailure()
      } else {
        handleTransientFailure(item, probe.errorMessage ?: "Resource unreachable", settings, retryable = true)
      }
      return
    }

    val effectiveTotalBytes = if (probe.totalBytes > 0L) probe.totalBytes else item.totalBytes
    val finalName = item.title.ifBlank { probe.fileName }.let { FormatUtils.sanitizeFileName(it) }
    val resolvedCategory = resolveEffectiveCategory(finalName, probe.mimeType, itemOpts, settings)
    val targetFile = resolveLockedStagingTarget(item, resolvedCategory, finalName, itemOpts.overwriteExisting)
    try {
      if (!hasEnoughStorage(effectiveTotalBytes)) {
        downloadDao.upsert(
          item.copy(
            status = TransferStatus.ERROR,
            errorMessage = "Insufficient free storage space",
            speedBytesPerSec = 0L
          )
        )
        recordDailyFailure()
        return
      }
      val partFile = File(targetFile.parentFile, "${targetFile.name}.udmpart")

      // Verify ETag / Last-Modified before resuming existing partial data
      val validatorChanged =
        (item.downloadedBytes > 0L || hasChunksMeta(item.metadataJson)) &&
          hasRemoteValidatorChanged(
            previousETag = item.eTag,
            newETag = probe.eTag,
            previousLastModified = item.lastModified,
            newLastModified = probe.lastModified
          )
      val effectiveMeta =
        if (validatorChanged) {
          if (partFile.exists()) partFile.delete()
          clearChunksInMeta(item.metadataJson)
        } else {
          item.metadataJson
        }

      val resolvedItem =
        item.copy(
          title = targetFile.name,
          url = probe.finalUrl,
          originalUrl = item.originalUrl.ifBlank { item.url },
          mimeType = probe.mimeType,
          totalBytes = effectiveTotalBytes,
          downloadedBytes = if (validatorChanged) 0L else item.downloadedBytes,
          supportsRange = probe.supportsRange,
          eTag = probe.eTag,
          lastModified = probe.lastModified,
          filePath = targetFile.absolutePath,
          metadataJson = effectiveMeta,
          status = TransferStatus.DOWNLOADING
        )
      lockFor(item.id).withLock {
        if (!cancelFlag.get() && !deletedIds.contains(item.id)) {
          downloadDao.upsert(resolvedItem)
        }
      }
      if (cancelFlag.get() || deletedIds.contains(item.id)) return

      val savedChunkCount = savedChunkCount(effectiveMeta)
      val requestedParts =
        if (savedChunkCount > 1) savedChunkCount
        else (if (item.partsCount > 0) item.partsCount else settings.partsCount).coerceIn(1, 32)
      val effectiveParts =
        if (probe.supportsRange && effectiveTotalBytes > 512L * 1024L) {
          requestedParts
        } else {
          1
        }

    val success =
      if (effectiveParts > 1) {
        val outcome = downloadMultipart(resolvedItem, partFile, effectiveParts, settings, cancelFlag)
        if (outcome.success) {
          true
        } else if (cancelFlag.get() || deletedIds.contains(item.id)) {
          false
        } else if (outcome.expiredLink) {
          val latest = lockFor(item.id).withLock { downloadDao.getById(item.id) } ?: resolvedItem
          downloadDao.upsert(
            latest.copy(
              status = TransferStatus.NEEDS_LINK,
              errorMessage = outcome.errorMessage ?: "Download link expired",
              speedBytesPerSec = 0L,
              etaSeconds = -1L
            )
          )
          recordDailyFailure()
          false
        } else {
          val latest = lockFor(item.id).withLock { downloadDao.getById(item.id) } ?: resolvedItem
          val chunkProgress = totalChunksDownloaded(latest.metadataJson)
          if (chunkProgress > 0L) {
            // Preserve all partial multipart chunks & .udmpart across transient errors instead of wiping chunks 1..N-1!
            handleTransientFailure(
              latest,
              outcome.errorMessage ?: "Connection interrupted — partial chunks saved",
              settings,
              retryable = true
            )
            false
          } else {
            // No chunk downloaded past byte 0 (e.g. server ignored Range on 206): safely fall back to single stream
            if (partFile.exists()) partFile.delete()
            val clearedItem =
              latest.copy(
                supportsRange = false,
                downloadedBytes = 0L,
                metadataJson = clearChunksInMeta(latest.metadataJson)
              )
            downloadDao.upsert(clearedItem)
            downloadSingleStream(clearedItem, partFile, settings, cancelFlag)
          }
        }
      } else {
        val currentForSingle =
          if (hasChunksMeta(effectiveMeta) && partFile.exists()) {
            val contiguousChunk0End = firstContiguousChunkOffset(effectiveMeta)
            if (contiguousChunk0End > 0L) {
              RandomAccessFile(partFile, "rw").use { raf -> raf.setLength(contiguousChunk0End) }
            } else {
              partFile.delete()
            }
            resolvedItem.copy(
              downloadedBytes = contiguousChunk0End,
              metadataJson = clearChunksInMeta(effectiveMeta)
            )
          } else {
            resolvedItem.copy(metadataJson = clearChunksInMeta(effectiveMeta))
          }
        downloadSingleStream(currentForSingle, partFile, settings, cancelFlag)
      }

      if (cancelFlag.get() || deletedIds.contains(item.id)) {
        if (!deletedIds.contains(item.id)) {
          withContext(NonCancellable) {
            lockFor(item.id).withLock {
              val current = downloadDao.getById(item.id)
              if (current != null && !current.status.isCompleted && current.status != TransferStatus.PAUSED) {
                downloadDao.updateStatus(item.id, TransferStatus.PAUSED, current.isPausedByRule, current.pausedReason)
              }
            }
          }
        }
        return
      }

      if (success && !deletedIds.contains(item.id)) {
        val latestBeforeFinalize = downloadDao.getById(item.id) ?: resolvedItem
        finalizeCompletedFile(latestBeforeFinalize, partFile, targetFile, probe.mimeType, effectiveTotalBytes, settings)
      }
    } finally {
      storageHelper.releaseTargetPath(targetFile, item.id)
    }
  }

  private suspend fun finalizeCompletedFile(
    item: DownloadEntity,
    partFile: File,
    targetFile: File,
    mimeType: String,
    expectedTotalBytes: Long,
    settings: UdmSettings
  ) {
    downloadDao.updateStatus(item.id, TransferStatus.VERIFYING)
    val stagedSource = if (partFile.exists()) partFile else targetFile
    if (!stagedSource.exists() || stagedSource.length() == 0L) {
      downloadDao.upsert(
        item.copy(
          status = TransferStatus.ERROR,
          errorMessage = "Downloaded file is missing or empty",
          speedBytesPerSec = 0L
        )
      )
      recordDailyFailure()
      return
    }
    if (expectedTotalBytes > 0L && stagedSource.length() != expectedTotalBytes) {
      handleTransientFailure(
        item.copy(downloadedBytes = stagedSource.length()),
        "Incomplete download (${stagedSource.length()} / $expectedTotalBytes bytes)",
        settings,
        retryable = true
      )
      return
    }

    if (partFile.absolutePath != targetFile.absolutePath) {
      if (targetFile.exists()) targetFile.delete()
      val renamed = partFile.renameTo(targetFile)
      if (!renamed) {
        val copied =
          runCatching {
            partFile.inputStream().use { input ->
              FileOutputStream(targetFile).use { output ->
                DownloadStorageHelper.copyStreamFast(input, output)
                output.flush()
              }
            }
            partFile.delete()
            targetFile.exists()
          }.getOrDefault(false)
        if (!copied) {
          downloadDao.upsert(
            item.copy(
              status = TransferStatus.ERROR,
              errorMessage = "Could not finalize file on storage",
              speedBytesPerSec = 0L
            )
          )
          recordDailyFailure()
          return
        }
      }
    }

    if (!targetFile.exists() || targetFile.length() == 0L) {
      downloadDao.upsert(
        item.copy(
          status = TransferStatus.ERROR,
          errorMessage = "Downloaded file is missing or empty",
          speedBytesPerSec = 0L
        )
      )
      recordDailyFailure()
      return
    }

    val finalSize = targetFile.length()
    val itemOpts = parseItemOptions(item.metadataJson)
    val effectiveCategory = resolveEffectiveCategory(targetFile.name, mimeType, itemOpts, settings)
    val effectiveTreeUri = itemOpts.customTreeUri.ifBlank { settings.storageTreeUri }

    var finalSafUri = ""
    var finalFilePath = targetFile.absolutePath
    var finalFileName = targetFile.name

    if (effectiveTreeUri.isNotBlank()) {
      downloadDao.updateStatus(item.id, TransferStatus.MOVING)
      val outUri = storageHelper.copyToSafIfConfigured(targetFile, mimeType, effectiveTreeUri, effectiveCategory, itemOpts.overwriteExisting)
      if (outUri.isBlank()) {
        downloadDao.upsert(
          item.copy(
            status = TransferStatus.ERROR,
            errorMessage = "Failed exporting to selected SAF folder",
            speedBytesPerSec = 0L
          )
        )
        recordDailyFailure()
        return
      }
      finalSafUri = outUri
      targetFile.delete()
    } else {
      downloadDao.updateStatus(item.id, TransferStatus.MOVING)
      val published = storageHelper.publishToPublicDownloads(targetFile, mimeType, effectiveCategory, itemOpts.overwriteExisting)
      if (published != null) {
        finalSafUri = published.contentUri
        finalFilePath = published.displayFilePath
        finalFileName = published.fileName
      }
    }

    if (!deletedIds.contains(item.id)) {
      downloadDao.upsert(
        item.copy(
          title = finalFileName,
          filePath = finalFilePath,
          downloadedBytes = finalSize,
          totalBytes = if (expectedTotalBytes > 0L) expectedTotalBytes else finalSize,
          speedBytesPerSec = 0L,
          etaSeconds = 0L,
          status = TransferStatus.FINISHED,
          safUri = finalSafUri,
          retryCount = 0,
          completedAt = System.currentTimeMillis()
        )
      )
      recordDailyFinished()
      _completions.tryEmit(DownloadCompletionEvent(item.id, finalFileName, finalFilePath))
    }
  }

  private suspend fun runHlsDownload(
    item: DownloadEntity,
    settings: UdmSettings,
    cancelFlag: AtomicBoolean
  ) {
    val itemOpts = parseItemOptions(item.metadataJson)
    val safeName =
      FormatUtils.sanitizeFileName(item.title.ifBlank { "stream_${System.currentTimeMillis()}" })
        .let { if (it.endsWith(".mp4", true) || it.endsWith(".ts", true)) it else "${it.substringBeforeLast('.', it)}.mp4" }
    val category = resolveEffectiveCategory(safeName, "video/mp4", itemOpts, settings)
    val outFile = resolveLockedStagingTarget(item, category, safeName)
    val partFile = File(outFile.parentFile, "${outFile.name}.udmpart")
    val headers = buildMap {
      put("User-Agent", item.userAgent.ifBlank { VideoExtractorEngine.DEFAULT_UA })
      if (item.referer.isNotBlank()) put("Referer", item.referer)
    }

    lockFor(item.id).withLock {
      if (!cancelFlag.get() && !deletedIds.contains(item.id)) {
        downloadDao.upsert(
          item.copy(
            title = outFile.name,
            filePath = outFile.absolutePath,
            status = TransferStatus.DOWNLOADING
          )
        )
      }
    }

    var lastPersistMs = 0L
    var lastLiveMs = 0L
    var prevBytes = 0L

    try {
      val result =
        hlsDashEngine.downloadHlsToFile(
          playlistUrl = item.url,
          outputFile = partFile,
          headers = headers,
          concurrency = settings.videoStreamChunks,
          preferredQuality = settings.videoDefaultQuality,
          isCancelled = { cancelFlag.get() },
          onProgress = { bytes, segDone, segTotal, speed ->
            val now = System.currentTimeMillis()
            val estTotal = if (segDone > 0) (bytes * segTotal) / segDone else -1L
            val eta = if (speed > 0 && estTotal > bytes) (estTotal - bytes) / speed else -1L
            if (now - lastLiveMs >= 350L) {
              emitLiveProgress(item.id, TransferLiveProgress(bytes, estTotal, speed, eta, TransferStatus.DOWNLOADING))
              lastLiveMs = now
            }
            if (now - lastPersistMs >= 1500L) {
              val delta = (bytes - prevBytes).coerceAtLeast(0L)
              prevBytes = bytes
              lastPersistMs = now
              scope.launch {
                downloadDao.updateProgress(item.id, bytes, estTotal, speed, eta, TransferStatus.DOWNLOADING)
                recordDailyTraffic(delta, 1L)
              }
            }
          }
        )

      if (cancelFlag.get()) {
        downloadDao.updateStatus(item.id, TransferStatus.PAUSED)
        return
      }
      if (result.success) {
        val finalDelta = (partFile.length() - prevBytes).coerceAtLeast(0L)
        if (finalDelta > 0L) recordDailyTraffic(finalDelta, 1L)

        // Ensure container filename extension always matches actual remuxed/fallback container format
        val desiredExt = result.preferredExtension.lowercase().ifBlank { "mp4" }
        val finalOutFile =
          if (!outFile.name.endsWith(".$desiredExt", ignoreCase = true)) {
            val renamedTitle = "${outFile.name.substringBeforeLast('.', outFile.name)}.$desiredExt"
            storageHelper.uniqueFile(outFile.parentFile ?: baseDownloadDir(), renamedTitle)
          } else {
            outFile
          }

        finalizeCompletedFile(
          item.copy(
            title = finalOutFile.name,
            filePath = finalOutFile.absolutePath,
            mimeType = result.resolvedMimeType
          ),
          partFile,
          finalOutFile,
          result.resolvedMimeType,
          -1L,
          settings
        )
      } else {
        handleTransientFailure(item, result.errorMessage ?: "HLS stream segment error", settings, retryable = true)
      }
    } finally {
      storageHelper.releaseTargetPath(outFile, item.id)
    }
  }

  private suspend fun runDashDownload(
    item: DownloadEntity,
    settings: UdmSettings,
    cancelFlag: AtomicBoolean
  ) {
    val itemOpts = parseItemOptions(item.metadataJson)
    val safeName =
      FormatUtils.sanitizeFileName(item.title.ifBlank { "dash_${System.currentTimeMillis()}" })
        .let { if (it.endsWith(".mp4", true)) it else "${it.substringBeforeLast('.', it)}.mp4" }
    val dashMimeHint = item.mimeType.ifBlank { "video/mp4" }
    val category = resolveEffectiveCategory(safeName, dashMimeHint, itemOpts, settings)
    val outFile = resolveLockedStagingTarget(item, category, safeName)
    val partFile = File(outFile.parentFile, "${outFile.name}.udmpart")
    val headers = buildMap {
      put("User-Agent", item.userAgent.ifBlank { VideoExtractorEngine.DEFAULT_UA })
      if (item.referer.isNotBlank()) put("Referer", item.referer)
    }

    lockFor(item.id).withLock {
      if (!cancelFlag.get() && !deletedIds.contains(item.id)) {
        downloadDao.upsert(
          item.copy(
            title = outFile.name,
            filePath = outFile.absolutePath,
            status = TransferStatus.DOWNLOADING
          )
        )
      }
    }

    var lastPersistMs = 0L
    var lastLiveMs = 0L
    var prevBytes = 0L

    try {
      val result =
        hlsDashEngine.downloadDashToFile(
          mpdUrl = item.url,
          outputFile = partFile,
          headers = headers,
          concurrency = settings.videoStreamChunks,
          preferredQuality = settings.videoDefaultQuality,
          isCancelled = { cancelFlag.get() },
          onProgress = { bytes, segDone, segTotal, speed ->
            val now = System.currentTimeMillis()
            val estTotal = if (segDone > 0) (bytes * segTotal) / segDone else -1L
            val eta = if (speed > 0 && estTotal > bytes) (estTotal - bytes) / speed else -1L
            if (now - lastLiveMs >= 350L) {
              emitLiveProgress(item.id, TransferLiveProgress(bytes, estTotal, speed, eta, TransferStatus.DOWNLOADING))
              lastLiveMs = now
            }
            if (now - lastPersistMs >= 1500L) {
              val delta = (bytes - prevBytes).coerceAtLeast(0L)
              prevBytes = bytes
              lastPersistMs = now
              scope.launch {
                downloadDao.updateProgress(item.id, bytes, estTotal, speed, eta, TransferStatus.DOWNLOADING)
                recordDailyTraffic(delta, 1L)
              }
            }
          }
        )

      if (cancelFlag.get()) {
        downloadDao.updateStatus(item.id, TransferStatus.PAUSED)
        return
      }
      if (result.success) {
        val finalDelta = (partFile.length() - prevBytes).coerceAtLeast(0L)
        if (finalDelta > 0L) recordDailyTraffic(finalDelta, 1L)
        finalizeCompletedFile(
          item.copy(title = outFile.name, filePath = outFile.absolutePath, mimeType = result.resolvedMimeType),
          partFile,
          outFile,
          result.resolvedMimeType,
          -1L,
          settings
        )
      } else {
        val msg = result.errorMessage ?: "DASH download failed"
        val nonRetryable = msg.contains("DRM", true) || msg.contains("No playable", true)
        handleTransientFailure(item, msg, settings, retryable = !nonRetryable)
      }
    } finally {
      storageHelper.releaseTargetPath(outFile, item.id)
    }
  }

  private data class MultipartOutcome(
    val success: Boolean,
    val expiredLink: Boolean = false,
    val errorMessage: String? = null
  )

  private suspend fun downloadSingleStream(
    item: DownloadEntity,
    partFile: File,
    settings: UdmSettings,
    cancelFlag: AtomicBoolean
  ): Boolean {
    var workingItem = item
    var allow416Reset = true
    var prematureRetries = 0
    val maxPrematureRetries = 4
    var transientIoRetries = 0
    val maxTransientIoRetries = 4
    var smoothedSpeed = 0.0

    while (!cancelFlag.get() && !deletedIds.contains(workingItem.id)) {
      val existing =
        if (partFile.exists() && workingItem.supportsRange && !hasChunksMeta(workingItem.metadataJson)) {
          partFile.length()
        } else 0L

      val reqBuilder =
        Request.Builder()
          .url(workingItem.url)
          .header("User-Agent", workingItem.userAgent.ifBlank { VideoExtractorEngine.DEFAULT_UA })
      if (workingItem.referer.isNotBlank()) reqBuilder.header("Referer", workingItem.referer)
      if (existing > 0L) {
        reqBuilder.header("Range", "bytes=$existing-")
        val validator = workingItem.eTag.ifBlank { workingItem.lastModified }
        if (validator.isNotBlank()) {
          reqBuilder.header("If-Range", validator)
        }
      }

      val itemClient = clientForProxy(parseItemOptions(workingItem.metadataJson).proxyAddress)
      val call = itemClient.newCall(reqBuilder.build())
      activeCalls[workingItem.id]?.add(call)

      var retryNextLoop = false
      var completedNormally = false

      try {
        call.execute().use { resp ->
        if (resp.code == 416 && existing > 0L) {
          val remoteTotal = parseUnsatisfiableTotal(resp.header("Content-Range"))
          if (remoteTotal > 0L && existing == remoteTotal) {
            downloadDao.updateProgress(workingItem.id, existing, remoteTotal, 0L, 0L, TransferStatus.DOWNLOADING)
            return true
          }
          if (allow416Reset) {
            allow416Reset = false
            if (partFile.exists()) partFile.delete()
            workingItem = workingItem.copy(downloadedBytes = 0L)
            downloadDao.updateProgress(workingItem.id, 0L, workingItem.totalBytes, 0L, -1L, TransferStatus.DOWNLOADING)
            retryNextLoop = true
            return@use
          } else {
            return false
          }
        }

        if (!resp.isSuccessful && resp.code != 206) {
          val retryAfterHeader = resp.header("Retry-After")?.trim()?.toLongOrNull()
          val itemOpts = parseItemOptions(workingItem.metadataJson)
          val allowInlineRateLimitRetry =
            retryAfterHeader != null || (itemOpts.retryEnabled ?: (settings.retryDelayMinutes > 0))
          if ((resp.code == 429 || resp.code == 503) && allowInlineRateLimitRetry && transientIoRetries < 2) {
            transientIoRetries++
            val retryAfterSec = retryAfterHeader?.coerceIn(1L, 12L) ?: 2L
            retryNextLoop = true
            delay(retryAfterSec * 1000L)
            return@use
          }
          if (resp.code == 403 || resp.code == 410) {
            val latest = downloadDao.getById(workingItem.id) ?: workingItem
            downloadDao.upsert(
              latest.copy(
                status = TransferStatus.NEEDS_LINK,
                errorMessage = "Download link expired (HTTP ${resp.code})",
                speedBytesPerSec = 0L,
                etaSeconds = -1L
              )
            )
            recordDailyFailure()
          } else {
            handleTransientFailure(
              workingItem,
              "HTTP ${resp.code}",
              settings,
              retryable = resp.code in 500..599 || resp.code == 429
            )
          }
          return false
        }

        val append =
          existing > 0L &&
            resp.code == 206 &&
            isValidContentRange(resp.header("Content-Range"), existing, workingItem.totalBytes)
        if (existing > 0L && resp.code == 206 && !append) {
          if (allow416Reset) {
            allow416Reset = false
            if (partFile.exists()) partFile.delete()
            workingItem = workingItem.copy(downloadedBytes = 0L, supportsRange = false)
            downloadDao.updateProgress(workingItem.id, 0L, workingItem.totalBytes, 0L, -1L, TransferStatus.DOWNLOADING)
            retryNextLoop = true
            return@use
          } else {
            return false
          }
        }

        val startOffset = if (append) existing else 0L
        if (!append && existing > 0L) {
          downloadDao.updateProgress(workingItem.id, 0L, workingItem.totalBytes, 0L, -1L, TransferStatus.DOWNLOADING)
        }

        val body = resp.body ?: return false
        val downloadedCounter = AtomicLong(startOffset)
        var bytesThisAttempt = 0L
        var lastLiveTime = System.currentTimeMillis()
        var lastDbTime = System.currentTimeMillis()
        var lastLiveBytes = startOffset
        var lastDbBytes = startOffset

        try {
          BufferedOutputStream(FileOutputStream(partFile, append), 256 * 1024).use { out ->
            val buffer = ByteArray(256 * 1024)
            body.byteStream().use { input ->
              while (!cancelFlag.get()) {
                val read = input.read(buffer)
                if (read == -1) break
                out.write(buffer, 0, read)
                bytesThisAttempt += read.toLong()
                val totalNow = downloadedCounter.addAndGet(read.toLong())
                throttleIfNeeded(settings.speedLimitKbps, read)

                val now = System.currentTimeMillis()
                if (now - lastLiveTime >= 350L) {
                  val elapsedSec = ((now - lastLiveTime) / 1000.0).coerceAtLeast(0.1)
                  val instSpeed = ((totalNow - lastLiveBytes) / elapsedSec).coerceAtLeast(0.0)
                  smoothedSpeed = computeSmoothedSpeed(smoothedSpeed, instSpeed)
                  val speed = smoothedSpeed.toLong().coerceAtLeast(0L)
                  val eta = if (speed > 0 && workingItem.totalBytes > totalNow) (workingItem.totalBytes - totalNow) / speed else -1L
                  emitLiveProgress(workingItem.id, TransferLiveProgress(totalNow, workingItem.totalBytes, speed, eta, TransferStatus.DOWNLOADING))
                  lastLiveTime = now
                  lastLiveBytes = totalNow
                }
                if (now - lastDbTime >= 1500L) {
                  val elapsedSec = ((now - lastDbTime) / 1000.0).coerceAtLeast(0.1)
                  val dbDelta = (totalNow - lastDbBytes).coerceAtLeast(0L)
                  val speed = if (smoothedSpeed > 0.0) smoothedSpeed.toLong() else (dbDelta / elapsedSec).toLong().coerceAtLeast(0L)
                  val eta = if (speed > 0 && workingItem.totalBytes > totalNow) (workingItem.totalBytes - totalNow) / speed else -1L
                  downloadDao.updateProgress(workingItem.id, totalNow, workingItem.totalBytes, speed, eta, TransferStatus.DOWNLOADING)
                  recordDailyTraffic(dbDelta, ((now - lastDbTime) / 1000L).coerceAtLeast(1L))
                  lastDbTime = now
                  lastLiveBytes = totalNow
                  lastDbBytes = totalNow
                }
              }
            }
            out.flush()
          }
        } finally {
          withContext(NonCancellable) {
            val currentTotal = downloadedCounter.get()
            val leftover = (currentTotal - lastDbBytes).coerceAtLeast(0L)
            if (leftover > 0L) {
              recordDailyTraffic(leftover, 1L)
            }
            downloadDao.updateProgress(
              workingItem.id,
              currentTotal,
              workingItem.totalBytes,
              0L,
              -1L,
              if (cancelFlag.get()) TransferStatus.PAUSED else TransferStatus.DOWNLOADING
            )
          }
        }

        if (cancelFlag.get() || deletedIds.contains(workingItem.id)) return false
        val finalOffset = downloadedCounter.get()
        if (workingItem.totalBytes > 0L && finalOffset < workingItem.totalBytes) {
          if (workingItem.supportsRange && prematureRetries < maxPrematureRetries && (bytesThisAttempt > 0L || prematureRetries < 1)) {
            prematureRetries++
            workingItem = workingItem.copy(downloadedBytes = finalOffset)
            retryNextLoop = true
          } else {
            val latest = downloadDao.getById(workingItem.id) ?: workingItem
            handleTransientFailure(
              latest.copy(downloadedBytes = finalOffset),
              "Stream ended early ($finalOffset / ${workingItem.totalBytes} bytes)",
              settings,
              retryable = true
            )
            return false
          }
        } else {
          completedNormally = true
        }
      }
      } catch (e: IOException) {
        if (cancelFlag.get() || deletedIds.contains(workingItem.id)) return false
        val savedSoFar = if (partFile.exists() && workingItem.supportsRange) partFile.length() else 0L
        transientIoRetries++
        if (transientIoRetries <= maxTransientIoRetries && (workingItem.supportsRange || savedSoFar == 0L)) {
          workingItem = workingItem.copy(downloadedBytes = savedSoFar)
          retryNextLoop = true
        } else {
          val latest = downloadDao.getById(workingItem.id) ?: workingItem
          handleTransientFailure(
            latest.copy(downloadedBytes = savedSoFar.coerceAtLeast(latest.downloadedBytes)),
            e.message ?: "Network connection interrupted",
            settings,
            retryable = true
          )
          return false
        }
      } finally {
        activeCalls[workingItem.id]?.remove(call)
      }

      if (completedNormally) return true
      if (!retryNextLoop) return false
      val backoffFactor = maxOf(prematureRetries, transientIoRetries, 1)
      delay((400L * backoffFactor).coerceAtMost(2500L))
    }
    return false
  }

  private suspend fun downloadMultipart(
    item: DownloadEntity,
    partFile: File,
    parts: Int,
    settings: UdmSettings,
    cancelFlag: AtomicBoolean
  ): MultipartOutcome {
    val total = item.totalBytes
    val chunkRanges = loadOrInitChunks(item.metadataJson, total, parts)
    if (chunkRanges.isEmpty()) {
      return MultipartOutcome(success = false, errorMessage = "Invalid multipart chunk layout")
    }
    val hasSavedProgress = chunkRanges.any { it.currentOffset > it.start }
    if (!hasSavedProgress && partFile.exists()) {
      partFile.delete()
    }
    RandomAccessFile(partFile, "rw").use { raf ->
      if (raf.length() != total) raf.setLength(total)
    }

    val totalDownloaded = AtomicLong(chunkRanges.sumOf { (it.currentOffset - it.start).coerceAtLeast(0L) })
    val expiredLink = AtomicBoolean(false)
    val lastError = AtomicReference<String?>(null)
    val itemClient = clientForProxy(parseItemOptions(item.metadataJson).proxyAddress)
    val validator = item.eTag.ifBlank { item.lastModified }

    var results: List<Boolean> = emptyList()
    try {
      coroutineScope {
        val monitorJob =
          launch {
            var lastLiveBytes = totalDownloaded.get()
            var lastLiveTime = System.currentTimeMillis()
            var lastDbBytes = lastLiveBytes
            var lastDbTime = lastLiveTime
            var smoothedSpeed = 0.0
            while (isActive && !cancelFlag.get() && !expiredLink.get()) {
              delay(350L)
              val now = System.currentTimeMillis()
              val current = totalDownloaded.get()
              val liveElapsed = ((now - lastLiveTime) / 1000.0).coerceAtLeast(0.1)
              val instSpeed = ((current - lastLiveBytes) / liveElapsed).coerceAtLeast(0.0)
              smoothedSpeed = computeSmoothedSpeed(smoothedSpeed, instSpeed)
              val speed = smoothedSpeed.toLong().coerceAtLeast(0L)
              val eta = if (speed > 0 && total > current) (total - current) / speed else -1L
              emitLiveProgress(item.id, TransferLiveProgress(current, total, speed, eta, TransferStatus.DOWNLOADING))
              lastLiveBytes = current
              lastLiveTime = now

              if (now - lastDbTime >= 1500L) {
                val delta = (current - lastDbBytes).coerceAtLeast(0L)
                lockFor(item.id).withLock {
                  val latest = downloadDao.getById(item.id)
                  val updatedMeta = serializeChunks(chunkRanges, latest?.metadataJson ?: item.metadataJson)
                  if (latest != null && latest.status == TransferStatus.DOWNLOADING) {
                    downloadDao.upsert(
                      latest.copy(
                        downloadedBytes = current,
                        speedBytesPerSec = speed,
                        etaSeconds = eta,
                        metadataJson = updatedMeta
                      )
                    )
                  }
                }
                recordDailyTraffic(delta, ((now - lastDbTime) / 1000L).coerceAtLeast(1L))
                lastDbBytes = current
                lastDbTime = now
              }
            }
          }

        results =
          chunkRanges.map { chunk ->
            async(Dispatchers.IO) {
              if (chunk.currentOffset > chunk.end) return@async true
              var attempt = 0
              val maxChunkRetries = 5
              while (!cancelFlag.get() && !expiredLink.get() && chunk.currentOffset <= chunk.end) {
                val expectedStart = chunk.currentOffset
                val req =
                  Request.Builder()
                    .url(item.url)
                    .header("User-Agent", item.userAgent.ifBlank { VideoExtractorEngine.DEFAULT_UA })
                    .header("Range", "bytes=$expectedStart-${chunk.end}")
                    .apply {
                      if (item.referer.isNotBlank()) header("Referer", item.referer)
                      if (validator.isNotBlank() && expectedStart > chunk.start) header("If-Range", validator)
                    }
                    .build()

                val call = itemClient.newCall(req)
                activeCalls[item.id]?.add(call)
                try {
                  call.execute().use { resp ->
                    if (resp.code == 403 || resp.code == 410) {
                      expiredLink.set(true)
                      lastError.compareAndSet(null, "Download link expired (HTTP ${resp.code})")
                      return@async false
                    }
                    if ((resp.code == 429 || resp.code == 503) && attempt < maxChunkRetries) {
                      attempt++
                      val retryAfterSec = resp.header("Retry-After")?.trim()?.toLongOrNull()?.coerceIn(1L, 12L) ?: (2L * attempt)
                      delay(retryAfterSec * 1000L)
                      return@use
                    }
                    if (resp.code != 206 || !isValidContentRange(resp.header("Content-Range"), expectedStart, total)) {
                      lastError.compareAndSet(null, "HTTP ${resp.code}")
                      return@async false
                    }
                    val stream = resp.body?.byteStream()
                    if (stream == null) {
                      lastError.compareAndSet(null, "Empty stream body")
                      return@async false
                    }
                    RandomAccessFile(partFile, "rw").use { raf ->
                      raf.seek(chunk.currentOffset)
                      val buf = ByteArray(256 * 1024)
                      while (!cancelFlag.get() && !expiredLink.get()) {
                        val read = stream.read(buf)
                        if (read == -1) break
                        val remainingLong = chunk.end - chunk.currentOffset + 1L
                        val remaining = remainingLong.coerceAtMost(read.toLong()).toInt()
                        if (remaining <= 0) break
                        raf.write(buf, 0, remaining)
                        chunk.currentOffset += remaining.toLong()
                        totalDownloaded.addAndGet(remaining.toLong())
                        val limit =
                          if (rateLimiter != null) settings.speedLimitKbps
                          else settings.speedLimitKbps / parts.coerceAtLeast(1)
                        throttleIfNeeded(limit, remaining)
                      }
                    }
                  }
                  if (chunk.currentOffset > chunk.end) return@async true
                  if (cancelFlag.get() || expiredLink.get()) return@async false
                  attempt++
                  if (attempt > maxChunkRetries) {
                    lastError.compareAndSet(null, "Chunk closed early")
                    return@async false
                  }
                  delay((300L * attempt).coerceAtMost(2500L))
                } catch (e: IOException) {
                  if (cancelFlag.get() || expiredLink.get()) return@async false
                  attempt++
                  if (attempt > maxChunkRetries) {
                    lastError.compareAndSet(null, e.message ?: "Network interrupted")
                    return@async false
                  }
                  delay((350L * attempt * attempt).coerceAtMost(4000L))
                } finally {
                  activeCalls[item.id]?.remove(call)
                }
              }
              chunk.currentOffset > chunk.end
            }
          }.awaitAll()

        monitorJob.cancel()
      }
    } finally {
      withContext(NonCancellable) {
        lockFor(item.id).withLock {
          val finalSum = chunkRanges.sumOf { (it.currentOffset - it.start).coerceAtLeast(0L) }
          val latest = downloadDao.getById(item.id)
          if (latest != null && !deletedIds.contains(item.id)) {
            downloadDao.upsert(
              latest.copy(
                downloadedBytes = finalSum,
                metadataJson = serializeChunks(chunkRanges, latest.metadataJson)
              )
            )
          }
        }
      }
    }

    val allDone =
      !expiredLink.get() &&
        results.isNotEmpty() &&
        results.all { it } &&
        chunkRanges.all { it.currentOffset == it.end + 1L }
    return MultipartOutcome(
      success = allDone,
      expiredLink = expiredLink.get(),
      errorMessage = lastError.get()
    )
  }

  private suspend fun handleTransientFailure(
    item: DownloadEntity,
    message: String,
    settings: UdmSettings,
    retryable: Boolean
  ) {
    val itemOpts = parseItemOptions(item.metadataJson)
    val effectiveDelayMin =
      when (itemOpts.retryEnabled) {
        false -> 0
        true -> if (settings.retryDelayMinutes > 0) settings.retryDelayMinutes else 1
        null -> settings.retryDelayMinutes
      }
    val canRetry =
      retryable &&
        effectiveDelayMin > 0 &&
        (settings.keepTrying || item.retryCount < 3)
    if (canRetry) {
      val nextRetry = item.retryCount + 1
      val waitMin = effectiveDelayMin
      downloadDao.updateRetryState(
        id = item.id,
        status = TransferStatus.PAUSED,
        retryCount = nextRetry,
        errorMessage = "$message (Retry $nextRetry in ${waitMin}m)",
        byRule = true,
        reason = "Retrying in ${waitMin}m"
      )
      scope.launch {
        delay(waitMin * 60_000L)
        val latest = downloadDao.getById(item.id) ?: return@launch
        if (latest.status == TransferStatus.PAUSED && latest.isPausedByRule && !deletedIds.contains(item.id)) {
          startOrResume(latest.copy(retryCount = nextRetry), latestSettings)
        }
      }
    } else {
      downloadDao.upsert(
        item.copy(
          status = TransferStatus.ERROR,
          errorMessage = message,
          speedBytesPerSec = 0L,
          etaSeconds = -1L
        )
      )
      recordDailyFailure()
    }
  }

  fun pause(id: String, byRule: Boolean = false, reason: String = "") {
    pauseFlags.computeIfAbsent(id) { AtomicBoolean(false) }.set(true)
    activeCalls.remove(id)?.forEach { runCatching { it.cancel() } }
    val runningJob = activeJobs.remove(id)
    runningJob?.cancel()
    removeLiveProgress(id)
    scope.launch {
      lockFor(id).withLock {
        if (!deletedIds.contains(id)) {
          if (runningJob != null && runningJob.isActive) {
            downloadDao.updateStatus(id, TransferStatus.PAUSING, byRule, reason)
            runCatching { runningJob.join() }
          }
          if (!deletedIds.contains(id)) {
            downloadDao.updateStatus(id, TransferStatus.PAUSED, byRule, reason)
          }
        }
      }
      scheduleQueue(latestSettings)
    }
  }

  fun cancelAndRemove(item: DownloadEntity, deleteFile: Boolean) {
    deletedIds.add(item.id)
    pauseFlags.computeIfAbsent(item.id) { AtomicBoolean(false) }.set(true)
    activeCalls.remove(item.id)?.forEach { runCatching { it.cancel() } }
    val runningJob = activeJobs.remove(item.id)
    runningJob?.cancel()
    removeLiveProgress(item.id)
    scope.launch {
      lockFor(item.id).withLock {
        runCatching { runningJob?.join() }
        if (deleteFile) deleteFilesFor(item)
        downloadDao.deleteById(item.id)
      }
      scheduleQueue(latestSettings)
    }
  }

  fun pauseAll(byRule: Boolean = false, reason: String = "") {
    pauseFlags.values.forEach { it.set(true) }
    activeCalls.values.forEach { list -> list.forEach { runCatching { it.cancel() } } }
    activeCalls.clear()
    activeJobs.values.forEach { it.cancel() }
    activeJobs.clear()
    _liveProgress.value = emptyMap()
    scope.launch {
      downloadDao.getAllOnce()
        .filter { it.status.isActive }
        .forEach { downloadDao.updateStatus(it.id, TransferStatus.PAUSED, byRule, reason) }
    }
  }

  fun resumeAll(settings: UdmSettings, onlyRulePaused: Boolean = false) {
    latestSettings = settings
    scope.launch {
      val paused =
        downloadDao.getAllOnce()
          .filter { it.status == TransferStatus.PAUSED && (!onlyRulePaused || it.isPausedByRule) }
      paused.forEach {
        downloadDao.updateStatus(it.id, TransferStatus.QUEUED, byRule = false, reason = "")
      }
      scheduleQueue(settings)
    }
  }

  fun restart(item: DownloadEntity, settings: UdmSettings) {
    latestSettings = settings
    pauseFlags[item.id]?.set(true)
    activeJobs.remove(item.id)?.cancel()
    removeLiveProgress(item.id)
    scope.launch {
      deleteFilesFor(item)
      val fresh =
        item.copy(
          downloadedBytes = 0L,
          speedBytesPerSec = 0L,
          etaSeconds = -1L,
          metadataJson = "",
          status = TransferStatus.QUEUED,
          errorMessage = "",
          retryCount = 0,
          isPausedByRule = false,
          pausedReason = ""
        )
      downloadDao.upsert(fresh)
      scheduleQueue(settings)
    }
  }

  fun deleteFilesFor(item: DownloadEntity) = storageHelper.deleteFilesFor(item)

  fun enqueueViaSystemDownloadManager(
    title: String,
    url: String,
    referer: String = "",
    userAgent: String = VideoExtractorEngine.DEFAULT_UA,
    mimeType: String = "application/octet-stream",
    wifiOnly: Boolean = false,
    categorySubfolder: String = FormatUtils.categorySubfolder(title, mimeType)
  ): Result<Long> =
    runCatching {
      val dm = context.getSystemService(DownloadManager::class.java)
        ?: error("System DownloadManager unavailable")
      val safeTitle = FormatUtils.sanitizeFileName(title)
      val sub = categorySubfolder.trim()
      val publicSubPath = if (sub.isNotBlank()) "UDM/$sub/$safeTitle" else "UDM/$safeTitle"
      val req =
        DownloadManager.Request(Uri.parse(url))
          .setTitle(safeTitle)
          .setDescription("Downloading via Android DownloadManager (UDM)")
          .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
          .setAllowedOverMetered(!wifiOnly)
          .setAllowedOverRoaming(!wifiOnly)
          .addRequestHeader("User-Agent", userAgent.ifBlank { VideoExtractorEngine.DEFAULT_UA })
          .apply {
            if (mimeType.isNotBlank() && mimeType != "*/*") setMimeType(mimeType)
            if (referer.isNotBlank()) addRequestHeader("Referer", referer)
            runCatching {
              setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, publicSubPath)
            }.onFailure {
              runCatching {
                setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, publicSubPath)
              }
            }
          }
      dm.enqueue(req)
    }

  private fun clientForProxy(proxyAddress: String): OkHttpClient {
    val trimmed = proxyAddress.trim()
    if (trimmed.isBlank()) return client
    val host = trimmed.substringBeforeLast(':').trim()
    val port = trimmed.substringAfterLast(':', "").trim().toIntOrNull() ?: 8080
    if (host.isBlank() || port !in 1..65535) return client
    return client.newBuilder()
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

            // Return immediately when HEAD reports both length and explicit Range support.
            if (resp.isSuccessful && length >= 0L && (acceptRanges || explicitlyNoRange)) {
              return UrlProbeResult(
                finalUrl = finalUrl,
                fileName = FormatUtils.guessFileName(finalUrl, disp, mime),
                totalBytes = length,
                mimeType = mime.ifBlank { "application/octet-stream" },
                supportsRange = acceptRanges,
                eTag = eTag,
                lastModified = lastMod,
                isAccessible = true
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
                  isAccessible = true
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
              errorMessage = if (!ok) "HTTP ${resp.code}" else null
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

  private fun emitLiveProgress(id: String, progress: TransferLiveProgress) {
    _liveProgress.update { current ->
      HashMap<String, TransferLiveProgress>(current.size + 1).apply {
        putAll(current)
        put(id, progress)
      }
    }
  }

  private fun removeLiveProgress(id: String) {
    if (_liveProgress.value.containsKey(id)) {
      _liveProgress.update { current ->
        if (!current.containsKey(id)) current
        else HashMap<String, TransferLiveProgress>(current.size).apply {
          putAll(current)
          remove(id)
        }
      }
    }
  }

  private suspend fun checkCloseWhenDone(settings: UdmSettings) {
    if (!settings.closeWhenDone) return
    val remainingActive = downloadDao.getAllOnce().any { it.status.isActive }
    if (!remainingActive) {
      _closeWhenDoneEvents.tryEmit(Unit)
    }
  }

  private suspend fun recordDailyTraffic(bytesDelta: Long, secondsDelta: Long) {
    if (statsDao == null || (bytesDelta <= 0L && secondsDelta <= 0L)) return
    val isMetered = isOnMeteredNetwork()
    statsMutex.withLock {
      val key = todayKey()
      val existing = statsDao.getDay(key) ?: StatsDailyEntity(dayKey = key)
      statsDao.upsert(
        existing.copy(
          downloadedBytes = existing.downloadedBytes + bytesDelta,
          mobileBytes = existing.mobileBytes + if (isMetered) bytesDelta else 0L,
          activeSeconds = existing.activeSeconds + secondsDelta
        )
      )
    }
  }

  private suspend fun recordDailyFinished() {
    if (statsDao == null) return
    statsMutex.withLock {
      val key = todayKey()
      val existing = statsDao.getDay(key) ?: StatsDailyEntity(dayKey = key)
      statsDao.upsert(existing.copy(finishedCount = existing.finishedCount + 1))
    }
  }

  private suspend fun recordDailyFailure() {
    if (statsDao == null) return
    statsMutex.withLock {
      val key = todayKey()
      val existing = statsDao.getDay(key) ?: StatsDailyEntity(dayKey = key)
      statsDao.upsert(existing.copy(failedCount = existing.failedCount + 1))
    }
  }

  private fun isOnMeteredNetwork(): Boolean {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
    val net = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(net) ?: return false
    return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
      caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
  }

  private fun todayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

  private suspend fun throttleIfNeeded(limitKbps: Int, bytesRead: Int) {
    if (limitKbps <= 0 || bytesRead <= 0) return
    val limiter = rateLimiter
    if (limiter != null) {
      limiter.acquire(bytesRead, limitKbps)
    } else {
      val limitBps = limitKbps * 1024.0
      val delayMs = ((bytesRead / limitBps) * 1000.0).toLong()
      if (delayMs > 0L) delay(delayMs.coerceAtMost(250L))
    }
  }

  private fun savedChunkCount(metaJson: String): Int = DownloadMetadataHelper.savedChunkCount(metaJson)

  private fun loadOrInitChunks(metaJson: String, total: Long, parts: Int): List<ChunkRange> =
    DownloadMetadataHelper.loadOrInitChunks(metaJson, total, parts)

  private fun serializeChunks(chunks: List<ChunkRange>, existingMeta: String = ""): String =
    DownloadMetadataHelper.serializeChunks(chunks, existingMeta)

  private fun hasChunksMeta(metaJson: String): Boolean = DownloadMetadataHelper.hasChunksMeta(metaJson)

  private fun firstContiguousChunkOffset(metaJson: String): Long =
    DownloadMetadataHelper.firstContiguousChunkOffset(metaJson)

  private fun clearChunksInMeta(existingMeta: String): String =
    DownloadMetadataHelper.clearChunksInMeta(existingMeta)

  companion object {
    fun encodeItemOptions(options: ItemDownloadOptions): String =
      DownloadMetadataHelper.encodeItemOptions(options)

    fun parseItemOptions(metaJson: String): ItemDownloadOptions =
      DownloadMetadataHelper.parseItemOptions(metaJson)

    fun parseUnsatisfiableTotal(header: String?): Long =
      DownloadMetadataHelper.parseUnsatisfiableTotal(header)

    fun isValidContentRange(header: String?, expectedStart: Long, expectedTotal: Long = -1L): Boolean =
      DownloadMetadataHelper.isValidContentRange(header, expectedStart, expectedTotal)

    fun hasRemoteValidatorChanged(
      previousETag: String,
      newETag: String,
      previousLastModified: String,
      newLastModified: String
    ): Boolean =
      DownloadMetadataHelper.hasRemoteValidatorChanged(
        previousETag,
        newETag,
        previousLastModified,
        newLastModified
      )

    fun totalChunksDownloaded(metaJson: String): Long =
      DownloadMetadataHelper.totalChunksDownloaded(metaJson)

    fun computeSmoothedSpeed(
      previousBytesPerSec: Double,
      instantBytesPerSec: Double,
      alpha: Double = 0.35
    ): Double = DownloadMetadataHelper.computeSmoothedSpeed(previousBytesPerSec, instantBytesPerSec, alpha)

    fun isHourInScheduleWindow(hour: Int, startHour: Int, endHour: Int): Boolean =
      DownloadMetadataHelper.isHourInScheduleWindow(hour, startHour, endHour)
  }
}
