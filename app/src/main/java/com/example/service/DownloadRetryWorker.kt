package com.example.service

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.UdmApplication
import com.example.data.TransferStatus
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first

/**
 * WorkManager-backed retry worker so transient download retries survive app process death.
 */
class DownloadRetryWorker(
  appContext: Context,
  params: WorkerParameters
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    val transferId = inputData.getString(KEY_TRANSFER_ID).orEmpty()
    if (transferId.isBlank()) return Result.success()

    val app = applicationContext as? UdmApplication ?: return Result.success()
    val entity = app.database.downloadDao().getById(transferId) ?: return Result.success()
    if (entity.status.isCompleted) return Result.success()
    if (entity.status != TransferStatus.PAUSED || !entity.isPausedByRule) {
      return Result.success()
    }

    val settings = app.settingsStore.settingsFlow.first()
    if (settings.globalPausedAll) return Result.success()

    val blockReason = app.httpDownloadEngine.evaluateBlockingRuleForItem(entity, settings)
    if (blockReason != null) {
      app.database.downloadDao().updateStatus(entity.id, TransferStatus.PAUSED, byRule = true, reason = blockReason)
      return Result.success()
    }

    DownloadForegroundService.ensureStarted(applicationContext)
    app.httpDownloadEngine.startOrResume(entity, settings)
    return Result.success()
  }

  companion object {
    const val KEY_TRANSFER_ID = "transfer_id"

    private fun uniqueWorkName(transferId: String): String = "udm_retry_$transferId"

    fun schedule(context: Context, transferId: String, delayMinutes: Int) {
      val delayMin = delayMinutes.coerceAtLeast(1).toLong()
      val req =
        OneTimeWorkRequestBuilder<DownloadRetryWorker>()
          .setInitialDelay(delayMin, TimeUnit.MINUTES)
          .setInputData(workDataOf(KEY_TRANSFER_ID to transferId))
          .setConstraints(
            Constraints.Builder()
              .setRequiredNetworkType(NetworkType.CONNECTED)
              .build()
          )
          .build()
      runCatching {
        WorkManager.getInstance(context)
          .enqueueUniqueWork(uniqueWorkName(transferId), ExistingWorkPolicy.REPLACE, req)
      }
    }

    fun cancel(context: Context, transferId: String) {
      runCatching {
        WorkManager.getInstance(context).cancelUniqueWork(uniqueWorkName(transferId))
      }
    }
  }
}
