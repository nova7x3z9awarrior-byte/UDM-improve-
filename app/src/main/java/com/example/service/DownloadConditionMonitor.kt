package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import com.example.data.TransferStatus
import com.example.data.UdmDatabase
import com.example.data.SettingsDataStore
import com.example.engine.HttpDownloadEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Monitors live network transitions (Wi-Fi, VPN, connectivity) and power/battery changes
 * so rule-paused transfers auto-resume when conditions recover and active transfers pause
 * immediately when guard constraints are violated.
 */
class DownloadConditionMonitor(
  private val context: Context,
  private val settingsStore: SettingsDataStore,
  private val database: UdmDatabase,
  private val engine: HttpDownloadEngine
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var evaluateJob: Job? = null
  private var started = false
  private var lastBatteryBucket: Int = -1

  fun start() {
    if (started) return
    started = true

    runCatching {
      val cm = context.getSystemService(ConnectivityManager::class.java)
      cm?.registerDefaultNetworkCallback(
        object : ConnectivityManager.NetworkCallback() {
          override fun onAvailable(network: Network) = triggerEvaluate()
          override fun onLost(network: Network) = triggerEvaluate()
          override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) =
            triggerEvaluate()
        }
      )
    }

    runCatching {
      val filter =
        IntentFilter().apply {
          addAction(Intent.ACTION_POWER_CONNECTED)
          addAction(Intent.ACTION_POWER_DISCONNECTED)
          addAction(Intent.ACTION_BATTERY_OKAY)
          addAction(Intent.ACTION_BATTERY_LOW)
          addAction(Intent.ACTION_BATTERY_CHANGED)
        }
      val receiver =
        object : BroadcastReceiver() {
          override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_BATTERY_CHANGED) {
              val level = intent.getIntExtra("level", -1)
              val scale = intent.getIntExtra("scale", 100).coerceAtLeast(1)
              val pct = if (level >= 0) (level * 100) / scale else -1
              val bucket = pct / 5
              if (bucket == lastBatteryBucket) return
              lastBatteryBucket = bucket
            }
            triggerEvaluate()
          }
        }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
      } else {
        @Suppress("DEPRECATION")
        context.registerReceiver(receiver, filter)
      }
    }
  }

  private fun triggerEvaluate() {
    evaluateJob?.cancel()
    evaluateJob =
      scope.launch {
        delay(650L)
        evaluateConditionsNow()
      }
  }

  internal suspend fun evaluateConditionsNow() {
    val settings = settingsStore.settingsFlow.first()
    val blockingRule = engine.evaluateBlockingRule(settings)
    val all = database.downloadDao().getAllOnce()
    val hasActiveOrQueued =
      all.any {
        it.status == TransferStatus.DOWNLOADING ||
          it.status == TransferStatus.RESOLVING ||
          it.status == TransferStatus.QUEUED
      }
    val hasRulePaused = all.any { it.status == TransferStatus.PAUSED && it.isPausedByRule }

    if (blockingRule != null && hasActiveOrQueued) {
      engine.scheduleQueue(settings)
    } else if (blockingRule == null && (hasRulePaused || all.any { it.status == TransferStatus.QUEUED })) {
      val resumable =
        all.any {
          (it.status == TransferStatus.QUEUED || (it.status == TransferStatus.PAUSED && it.isPausedByRule)) &&
            engine.evaluateBlockingRuleForItem(it, settings) == null
        }
      if (resumable && !settings.globalPausedAll) {
        DownloadForegroundService.ensureStarted(context)
        engine.scheduleQueue(settings)
      }
    }
  }
}
