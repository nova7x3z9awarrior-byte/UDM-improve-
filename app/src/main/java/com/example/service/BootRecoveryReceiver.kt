package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.UdmApplication
import com.example.data.TransferStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class BootRecoveryReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
    val app = context.applicationContext as? UdmApplication ?: return
    val pending = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
      try {
        val settings = app.settingsStore.settingsFlow.first()
        if (settings.resumeAfterRestart && !settings.globalPausedAll) {
          val downloads = app.database.downloadDao().getAllOnce()
          val recoverable =
            downloads.filter {
              it.status == TransferStatus.DOWNLOADING || it.status == TransferStatus.QUEUED
            }
          if (recoverable.isNotEmpty()) {
            DownloadForegroundService.ensureStarted(context)
            app.httpDownloadEngine.scheduleQueue(settings)
          }
        }
        FeedSyncWorker.schedulePeriodic(context)
      } finally {
        pending.finish()
      }
    }
  }
}
