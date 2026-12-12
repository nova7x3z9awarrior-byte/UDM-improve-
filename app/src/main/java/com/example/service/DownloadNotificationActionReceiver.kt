package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.UdmApplication
import com.example.data.TransferStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class DownloadNotificationActionReceiver : BroadcastReceiver() {

  override fun onReceive(context: Context, intent: Intent?) {
    val action = intent?.action ?: return
    val downloadId = intent.getStringExtra(EXTRA_DOWNLOAD_ID).orEmpty()
    val pendingResult = goAsync()
    val app = context.applicationContext as? UdmApplication
    if (app == null) {
      pendingResult.finish()
      return
    }

    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
      try {
        val settings = app.settingsStore.settingsFlow.first()
        val dao = app.database.downloadDao()
        when (action) {
          ACTION_PAUSE_ITEM -> {
            if (downloadId.isNotBlank()) {
              app.httpDownloadEngine.pause(downloadId)
              dao.updateStatus(downloadId, TransferStatus.PAUSED, byRule = false, reason = "")
            }
          }
          ACTION_RESUME_ITEM, ACTION_RETRY_ITEM -> {
            if (downloadId.isNotBlank()) {
              val item = dao.getById(downloadId)
              if (item != null && !item.status.isCompleted) {
                app.settingsStore.update { it.copy(globalPausedAll = false) }
                val effectiveSettings = settings.copy(globalPausedAll = false)
                val updated = item.copy(status = TransferStatus.QUEUED, errorMessage = "", isPausedByRule = false, pausedReason = "")
                dao.upsert(updated)
                DownloadForegroundService.ensureStarted(app)
                app.httpDownloadEngine.startOrResume(updated, effectiveSettings)
              }
            }
          }
          ACTION_CANCEL_ITEM -> {
            if (downloadId.isNotBlank()) {
              val item = dao.getById(downloadId)
              DownloadNotificationHelper.markCancelledOrCompleted(app, downloadId)
              if (item != null) {
                app.httpDownloadEngine.cancelAndRemove(item, deleteFile = false)
              }
            }
          }
          ACTION_PAUSE_ALL -> {
            app.settingsStore.update { it.copy(globalPausedAll = true) }
            app.httpDownloadEngine.pauseAll()
          }
          ACTION_RESUME_ALL -> {
            app.settingsStore.update { it.copy(globalPausedAll = false) }
            val effectiveSettings = settings.copy(globalPausedAll = false)
            DownloadForegroundService.ensureStarted(app)
            app.httpDownloadEngine.resumeAll(effectiveSettings)
          }
        }
        val latestList = dao.getAllOnce()
        val live = app.httpDownloadEngine.liveProgress.value
        DownloadNotificationHelper.syncNotifications(
          context = app,
          allDownloads = latestList,
          liveMap = live,
          notificationsEnabled = settings.notificationsEnabled
        )
      } finally {
        pendingResult.finish()
      }
    }
  }

  companion object {
    const val EXTRA_DOWNLOAD_ID = "extra_download_id"
    const val ACTION_PAUSE_ITEM = "com.example.udm.ACTION_PAUSE_ITEM"
    const val ACTION_RESUME_ITEM = "com.example.udm.ACTION_RESUME_ITEM"
    const val ACTION_RETRY_ITEM = "com.example.udm.ACTION_RETRY_ITEM"
    const val ACTION_CANCEL_ITEM = "com.example.udm.ACTION_CANCEL_ITEM"
    const val ACTION_PAUSE_ALL = "com.example.udm.ACTION_PAUSE_ALL"
    const val ACTION_RESUME_ALL = "com.example.udm.ACTION_RESUME_ALL"
  }
}
