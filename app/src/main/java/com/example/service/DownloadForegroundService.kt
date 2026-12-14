package com.example.service

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import com.example.UdmApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class DownloadForegroundService : Service() {

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var observerJob: Job? = null
  private var lastStateFingerprint: String = ""
  private var lastNotifyElapsedMs: Long = 0L

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val app = application as UdmApplication
    when (intent?.action) {
      ACTION_PAUSE_ALL -> {
        app.httpDownloadEngine.pauseAll()
        stopSelf()
        return START_NOT_STICKY
      }
      ACTION_STOP_SERVICE -> {
        app.httpDownloadEngine.pauseAll()
        stopSelf()
        return START_NOT_STICKY
      }
    }

    promoteSummaryToForeground(DownloadNotificationHelper.buildPlaceholderForegroundNotification(this))
    startObservingDownloads(app)
    return START_STICKY
  }

  private fun startObservingDownloads(app: UdmApplication) {
    if (observerJob?.isActive == true) return
    observerJob =
      serviceScope.launch {
        launch {
          app.httpDownloadEngine.completions.collect { done ->
            val settings = app.settingsStore.settingsFlow.first()
            if (settings.notificationsEnabled && settings.completionNotifications) {
              DownloadNotificationHelper.postCompletionNotification(this@DownloadForegroundService, done.id, done.title)
            } else {
              DownloadNotificationHelper.markCancelledOrCompleted(this@DownloadForegroundService, done.id)
            }
          }
        }
        launch {
          app.httpDownloadEngine.closeWhenDoneEvents.collect {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
          }
        }
        combine(
          app.database.downloadDao().observeAll(),
          app.httpDownloadEngine.liveProgress,
          app.settingsStore.settingsFlow
        ) { items, live, settings ->
          Triple(items, live, settings.notificationsEnabled)
        }.collect { (items, live, notificationsEnabled) ->
          val activeItems = items.filter { it.status.isActive }
          val fingerprint =
            items
              .filter { !it.status.isCompleted }
              .joinToString("|") { "${it.id}:${live[it.id]?.status ?: it.status}:${it.isPausedByRule}" }
          val now = SystemClock.elapsedRealtime()
          val structureChanged = fingerprint != lastStateFingerprint
          val throttled = !structureChanged && (now - lastNotifyElapsedMs) < PROGRESS_NOTIFY_INTERVAL_MS
          if (throttled && activeItems.isNotEmpty()) return@collect

          lastStateFingerprint = fingerprint
          lastNotifyElapsedMs = now

          val syncResult =
            DownloadNotificationHelper.syncNotifications(
              context = this@DownloadForegroundService,
              allDownloads = items,
              liveMap = live,
              notificationsEnabled = notificationsEnabled
            )

          if (syncResult.activeCount == 0 || syncResult.summaryNotification == null) {
            if (syncResult.totalTracked > 0) {
              stopForeground(STOP_FOREGROUND_DETACH)
            } else {
              stopForeground(STOP_FOREGROUND_REMOVE)
            }
            stopSelf()
          } else {
            promoteSummaryToForeground(syncResult.summaryNotification)
          }
        }
      }
  }

  private fun promoteSummaryToForeground(notification: Notification) {
    runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        startForeground(
          NOTIFICATION_ID,
          notification,
          ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
      } else {
        startForeground(NOTIFICATION_ID, notification)
      }
    }
  }

  override fun onTimeout(startId: Int, fgsType: Int) {
    runCatching {
      (application as? UdmApplication)?.httpDownloadEngine?.pauseAll(
        byRule = true,
        reason = "System foreground limit reached; tap resume"
      )
    }
    stopSelf()
  }

  override fun onDestroy() {
    serviceScope.cancel()
    super.onDestroy()
  }

  companion object {
    const val NOTIFICATION_ID = DownloadNotificationHelper.SUMMARY_NOTIFICATION_ID
    const val ACTION_PAUSE_ALL = "com.example.udm.PAUSE_ALL"
    const val ACTION_STOP_SERVICE = "com.example.udm.STOP_SERVICE"
    private const val PROGRESS_NOTIFY_INTERVAL_MS = 750L

    fun ensureStarted(context: Context) {
      val intent = Intent(context, DownloadForegroundService::class.java)
      runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          context.startForegroundService(intent)
        } else {
          context.startService(intent)
        }
      }
    }
  }
}
