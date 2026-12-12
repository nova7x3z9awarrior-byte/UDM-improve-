package com.example.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.UdmApplication
import com.example.data.DownloadEntity
import com.example.data.TransferKind
import com.example.data.TransferStatus
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first

class FeedSyncWorker(
  appContext: Context,
  params: WorkerParameters
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    val app = applicationContext as? UdmApplication ?: return Result.success()
    val settings = app.settingsStore.settingsFlow.first()

    // Check yt-dlp release daily when Keep video sites working is ON
    if (settings.keepVideoSitesWorking) {
      val cm = applicationContext.getSystemService(ConnectivityManager::class.java)
      val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
      val isUnmetered = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true ||
        caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
      if (isUnmetered || settings.updateVideoHelperOnMobile) {
        val stale = System.currentTimeMillis() - settings.ytDlpLastCheckedAt > 20L * 3600L * 1000L
        if (stale) {
          app.videoExtractorEngine.fetchLatestYtDlpRelease().onSuccess { version ->
            app.settingsStore.update {
              it.copy(ytDlpVersion = version, ytDlpLastCheckedAt = System.currentTimeMillis())
            }
          }
        }
      }
    }

    val feeds = app.database.feedDao().getEnabled()
    feeds.forEach { feed ->
      val newItems = app.feedAndSubtitleEngine.refreshFeed(feed)
      newItems.forEach { item ->
        val id = UUID.randomUUID().toString()
        val kind =
          if (item.link.startsWith("magnet:", true) || item.link.endsWith(".torrent", true)) {
            TransferKind.TORRENT
          } else {
            TransferKind.DIRECT
          }
        val entity =
          DownloadEntity(
            id = id,
            title = item.title,
            url = item.link,
            kind = kind,
            status = TransferStatus.QUEUED
          )
        app.database.downloadDao().upsert(entity)
        app.database.feedItemDao().markDownloaded(item.guid)
        if (!settings.globalPausedAll && kind != TransferKind.TORRENT) {
          DownloadForegroundService.ensureStarted(applicationContext)
          app.httpDownloadEngine.enqueueAndStart(entity, settings)
        }
      }
    }
    return Result.success()
  }

  companion object {
    private const val WORK_NAME = "udm_feed_sync_periodic"

    fun schedulePeriodic(context: Context) {
      val constraints =
        Constraints.Builder()
          .setRequiredNetworkType(NetworkType.CONNECTED)
          .setRequiresBatteryNotLow(true)
          .build()
      val req =
        PeriodicWorkRequestBuilder<FeedSyncWorker>(6, TimeUnit.HOURS)
          .setConstraints(constraints)
          .build()
      runCatching {
        WorkManager.getInstance(context)
          .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
      }
    }
  }
}
