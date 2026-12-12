package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.UdmApplication
import com.example.data.DownloadEntity
import com.example.data.TransferStatus
import com.example.engine.FormatUtils
import com.example.engine.TransferLiveProgress

data class NotificationItemSnapshot(
  val entity: DownloadEntity,
  val downloadedBytes: Long,
  val totalBytes: Long,
  val speedBytesPerSec: Long,
  val etaSeconds: Long,
  val status: TransferStatus,
  val progressPercent: Int,
  val indeterminate: Boolean
)

object DownloadNotificationHelper {
  const val DOWNLOAD_GROUP_KEY = "com.example.udm.DOWNLOAD_GROUP"
  const val SUMMARY_NOTIFICATION_ID = 4102
  private const val CHILD_ID_BASE = 20_000
  private const val CHILD_ID_SPAN = 400_000
  private const val COMPLETED_ID_OFFSET = 500_000

  private const val PREFS_NAME = "udm_notification_state"
  private const val KEY_SESSION_IDS = "session_tracked_ids"
  private const val KEY_POSTED_CHILD_MAP = "posted_child_id_map"

  fun childNotificationId(downloadId: String): Int {
    val positiveHash = downloadId.hashCode() and 0x7FFFFFFF
    val candidate = CHILD_ID_BASE + (positiveHash % CHILD_ID_SPAN)
    return if (candidate == SUMMARY_NOTIFICATION_ID) candidate + 1 else candidate
  }

  fun completionNotificationId(downloadId: String): Int =
    childNotificationId(downloadId) + COMPLETED_ID_OFFSET

  fun hasNotificationPermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(
      context,
      Manifest.permission.POST_NOTIFICATIONS
    ) == PackageManager.PERMISSION_GRANTED
  }

  fun formatChildProgressText(snap: NotificationItemSnapshot): String {
    val entity = snap.entity
    return when {
      snap.status == TransferStatus.DOWNLOADING -> {
        val parts = mutableListOf<String>()
        if (snap.totalBytes > 0L) {
          parts += "${snap.progressPercent}%"
          parts += "${FormatUtils.formatBytes(snap.downloadedBytes)} / ${FormatUtils.formatBytes(snap.totalBytes)}"
        } else {
          parts += FormatUtils.formatBytes(snap.downloadedBytes)
        }
        if (snap.speedBytesPerSec > 0L) {
          parts += FormatUtils.formatSpeed(snap.speedBytesPerSec)
        }
        if (snap.totalBytes > 0L && snap.etaSeconds > 0L) {
          parts += FormatUtils.formatEta(snap.etaSeconds)
        }
        parts.joinToString(" • ")
      }
      snap.status == TransferStatus.PAUSED -> {
        val base =
          if (snap.totalBytes > 0L) {
            "Paused (${snap.progressPercent}%) • ${FormatUtils.formatBytes(snap.downloadedBytes)} / ${FormatUtils.formatBytes(snap.totalBytes)}"
          } else {
            "Paused • ${FormatUtils.formatBytes(snap.downloadedBytes)}"
          }
        if (entity.isPausedByRule && entity.pausedReason.isNotBlank()) {
          "$base • ${entity.pausedReason}"
        } else {
          base
        }
      }
      snap.status == TransferStatus.ERROR || snap.status == TransferStatus.NEEDS_LINK -> {
        val msg = entity.errorMessage.ifBlank { snap.status.label }
        "${snap.status.label}: $msg"
      }
      else -> {
        if (snap.totalBytes > 0L && snap.downloadedBytes > 0L) {
          "${snap.status.label} (${snap.progressPercent}%) • ${FormatUtils.formatBytes(snap.downloadedBytes)} / ${FormatUtils.formatBytes(snap.totalBytes)}"
        } else {
          snap.status.label
        }
      }
    }
  }

  fun toSnapshot(
    item: DownloadEntity,
    live: TransferLiveProgress?
  ): NotificationItemSnapshot {
    val status = live?.status ?: item.status
    val downloaded = (live?.downloadedBytes ?: item.downloadedBytes).coerceAtLeast(0L)
    val total = (live?.totalBytes ?: item.totalBytes)
    val speed = (live?.speedBytesPerSec ?: item.speedBytesPerSec).coerceAtLeast(0L)
    val eta = live?.etaSeconds ?: item.etaSeconds
    val pct =
      if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
      else 0
    val indeterminate =
      status == TransferStatus.RESOLVING ||
        status == TransferStatus.INITIALIZING ||
        status == TransferStatus.QUEUED ||
        status == TransferStatus.VERIFYING ||
        status == TransferStatus.CHECKING ||
        status == TransferStatus.MOVING ||
        (status == TransferStatus.DOWNLOADING && total <= 0L)
    return NotificationItemSnapshot(
      entity = item,
      downloadedBytes = downloaded,
      totalBytes = total,
      speedBytesPerSec = speed,
      etaSeconds = eta,
      status = status,
      progressPercent = pct,
      indeterminate = indeterminate
    )
  }

  @Synchronized
  fun buildPlaceholderForegroundNotification(context: Context): Notification {
    val openIntent = buildOpenAppIntent(context, requestCode = 0)
    return NotificationCompat.Builder(context, UdmApplication.CHANNEL_DOWNLOADS)
      .setSmallIcon(R.drawable.ic_notification_udm)
      .setContentTitle(context.getString(R.string.app_name))
      .setContentText("Preparing downloads...")
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setGroup(DOWNLOAD_GROUP_KEY)
      .setGroupSummary(true)
      .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
      .setContentIntent(openIntent)
      .build()
  }

  @Synchronized
  fun syncNotifications(
    context: Context,
    allDownloads: List<DownloadEntity>,
    liveMap: Map<String, TransferLiveProgress>,
    notificationsEnabled: Boolean = true
  ): SyncResult {
    val nm = context.getSystemService(NotificationManager::class.java)
      ?: return SyncResult(activeCount = 0, summaryNotification = null, totalTracked = 0)

    val byId = allDownloads.associateBy { it.id }
    val sessionIds = readSessionIds(context).toMutableSet()

    // Register every currently active transfer in the notification tracking session
    allDownloads.forEach { d ->
      val effStatus = liveMap[d.id]?.status ?: d.status
      if (effStatus.isActive || effStatus == TransferStatus.PAUSING) {
        sessionIds.add(d.id)
      }
    }

    // Prune items that were removed or finished
    sessionIds.removeAll { id ->
      val entity = byId[id]
      entity == null || entity.status.isCompleted
    }
    writeSessionIds(context, sessionIds)

    val trackedSnapshots =
      allDownloads
        .filter { it.id in sessionIds && !it.status.isCompleted }
        .map { toSnapshot(it, liveMap[it.id]) }

    val previousPosted = readPostedMap(context)
    val currentChildIds = trackedSnapshots.associate { it.entity.id to childNotificationId(it.entity.id) }

    // Cancel stale child notifications that are no longer tracked (completed, deleted, or cleared)
    previousPosted.forEach { (downloadId, notifId) ->
      if (!currentChildIds.containsKey(downloadId)) {
        nm.cancel(notifId)
      }
    }

    if (!notificationsEnabled || trackedSnapshots.isEmpty()) {
      currentChildIds.values.forEach { nm.cancel(it) }
      nm.cancel(SUMMARY_NOTIFICATION_ID)
      writePostedMap(context, emptyMap())
      return SyncResult(activeCount = 0, summaryNotification = null, totalTracked = 0)
    }

    val canNotify = hasNotificationPermission(context)
    if (canNotify) {
      trackedSnapshots.forEach { snap ->
        val childId = currentChildIds.getValue(snap.entity.id)
        nm.notify(childId, buildChildNotification(context, snap))
      }
    }

    val summary = buildSummaryNotification(context, trackedSnapshots)
    val activeCount = trackedSnapshots.count { it.status.isActive || it.status == TransferStatus.PAUSING }
    if (activeCount == 0 && canNotify) {
      // No active FGS holding summary; keep summary visible for paused/failed session items
      nm.notify(SUMMARY_NOTIFICATION_ID, summary)
    }
    writePostedMap(context, currentChildIds)

    return SyncResult(
      activeCount = activeCount,
      summaryNotification = summary,
      totalTracked = trackedSnapshots.size
    )
  }

  @Synchronized
  fun markCancelledOrCompleted(context: Context, downloadId: String) {
    val nm = context.getSystemService(NotificationManager::class.java)
    nm?.cancel(childNotificationId(downloadId))

    val sessionIds = readSessionIds(context).toMutableSet()
    sessionIds.remove(downloadId)
    writeSessionIds(context, sessionIds)

    val posted = readPostedMap(context).toMutableMap()
    posted.remove(downloadId)?.let { nm?.cancel(it) }
    writePostedMap(context, posted)

    if (posted.isEmpty()) {
      nm?.cancel(SUMMARY_NOTIFICATION_ID)
    }
  }

  fun postCompletionNotification(context: Context, downloadId: String, title: String) {
    markCancelledOrCompleted(context, downloadId)
    if (!hasNotificationPermission(context)) return
    val nm = context.getSystemService(NotificationManager::class.java) ?: return
    val notifId = completionNotificationId(downloadId)
    val openIntent = buildOpenAppIntent(context, requestCode = notifId)
    val notif =
      NotificationCompat.Builder(context, UdmApplication.CHANNEL_COMPLETED)
        .setSmallIcon(R.drawable.ic_notification_udm)
        .setContentTitle("Download finished")
        .setContentText(title)
        .setSubText(context.getString(R.string.app_name))
        .setAutoCancel(true)
        .setContentIntent(openIntent)
        .build()
    nm.notify(notifId, notif)
  }

  private fun buildSummaryNotification(
    context: Context,
    snapshots: List<NotificationItemSnapshot>
  ): Notification {
    val appName = context.getString(R.string.app_name)
    val activeSnaps = snapshots.filter { it.status.isActive || it.status == TransferStatus.PAUSING }
    val pausedSnaps = snapshots.filter { it.status == TransferStatus.PAUSED }
    val errorSnaps = snapshots.filter { it.status == TransferStatus.ERROR || it.status == TransferStatus.NEEDS_LINK }

    val totalSpeed = activeSnaps.sumOf { it.speedBytesPerSec }
    val knownTotal = snapshots.filter { it.totalBytes > 0L }.sumOf { it.totalBytes }
    val knownDone = snapshots.filter { it.totalBytes > 0L }.sumOf { it.downloadedBytes }
    val overallPct =
      if (knownTotal > 0L) ((knownDone * 100L) / knownTotal).toInt().coerceIn(0, 100) else 0

    val summaryTitle =
      when {
        activeSnaps.isNotEmpty() ->
          "${activeSnaps.size} active download${if (activeSnaps.size == 1) "" else "s"}"
        errorSnaps.isNotEmpty() ->
          "${errorSnaps.size} download${if (errorSnaps.size == 1) "" else "s"} need attention"
        else ->
          "${pausedSnaps.size} paused download${if (pausedSnaps.size == 1) "" else "s"}"
      }

    val summaryText =
      buildList {
        if (activeSnaps.isNotEmpty() && knownTotal > 0L) add("$overallPct%")
        if (totalSpeed > 0L) add(FormatUtils.formatSpeed(totalSpeed))
        if (pausedSnaps.isNotEmpty()) add("${pausedSnaps.size} paused")
        if (errorSnaps.isNotEmpty()) add("${errorSnaps.size} failed")
      }.joinToString(" • ").ifBlank {
        snapshots.firstOrNull()?.entity?.title ?: "Managing downloads"
      }

    val inbox = NotificationCompat.InboxStyle().setBigContentTitle("$appName • $summaryTitle")
    snapshots.take(7).forEach { snap ->
      val line =
        if (snap.status == TransferStatus.DOWNLOADING && snap.totalBytes > 0L) {
          "${snap.entity.title} (${snap.progressPercent}%)"
        } else {
          "${snap.entity.title} (${snap.status.label})"
        }
      inbox.addLine(line)
    }
    if (snapshots.size > 7) {
      inbox.setSummaryText("+${snapshots.size - 7} more")
    } else {
      inbox.setSummaryText(appName)
    }

    val builder =
      NotificationCompat.Builder(context, UdmApplication.CHANNEL_DOWNLOADS)
        .setSmallIcon(R.drawable.ic_notification_udm)
        .setContentTitle(summaryTitle)
        .setContentText(summaryText)
        .setSubText(appName)
        .setStyle(inbox)
        .setOngoing(activeSnaps.isNotEmpty())
        .setOnlyAlertOnce(true)
        .setGroup(DOWNLOAD_GROUP_KEY)
        .setGroupSummary(true)
        .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
        .setContentIntent(buildOpenAppIntent(context, requestCode = SUMMARY_NOTIFICATION_ID))

    if (activeSnaps.isNotEmpty()) {
      builder.addAction(
        0,
        "Pause all",
        buildActionBroadcastIntent(
          context,
          DownloadNotificationActionReceiver.ACTION_PAUSE_ALL,
          downloadId = "__ALL__",
          requestCode = 9001
        )
      )
    } else if (pausedSnaps.isNotEmpty()) {
      builder.addAction(
        0,
        "Resume all",
        buildActionBroadcastIntent(
          context,
          DownloadNotificationActionReceiver.ACTION_RESUME_ALL,
          downloadId = "__ALL__",
          requestCode = 9002
        )
      )
    }
    return builder.build()
  }

  private fun buildChildNotification(
    context: Context,
    snap: NotificationItemSnapshot
  ): Notification {
    val item = snap.entity
    val childId = childNotificationId(item.id)
    val contentText = formatChildProgressText(snap)
    val isOngoing = snap.status.isActive || snap.status == TransferStatus.PAUSING

    val builder =
      NotificationCompat.Builder(context, UdmApplication.CHANNEL_DOWNLOADS)
        .setSmallIcon(R.drawable.ic_notification_udm)
        .setContentTitle(item.title)
        .setContentText(contentText)
        .setOngoing(isOngoing)
        .setOnlyAlertOnce(true)
        .setGroup(DOWNLOAD_GROUP_KEY)
        .setGroupSummary(false)
        .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
        .setContentIntent(buildOpenAppIntent(context, requestCode = childId))

    if (snap.status == TransferStatus.ERROR || snap.status == TransferStatus.NEEDS_LINK) {
      builder.setProgress(0, 0, false)
    } else {
      builder.setProgress(100, snap.progressPercent, snap.indeterminate)
    }

    if (snap.status.isActive) {
      builder.addAction(
        0,
        "Pause",
        buildActionBroadcastIntent(
          context,
          DownloadNotificationActionReceiver.ACTION_PAUSE_ITEM,
          item.id,
          requestCode = childId * 3 + 1
        )
      )
    } else if (snap.status == TransferStatus.PAUSED) {
      builder.addAction(
        0,
        "Resume",
        buildActionBroadcastIntent(
          context,
          DownloadNotificationActionReceiver.ACTION_RESUME_ITEM,
          item.id,
          requestCode = childId * 3 + 2
        )
      )
    } else if (snap.status == TransferStatus.ERROR || snap.status == TransferStatus.NEEDS_LINK) {
      builder.addAction(
        0,
        "Retry",
        buildActionBroadcastIntent(
          context,
          DownloadNotificationActionReceiver.ACTION_RETRY_ITEM,
          item.id,
          requestCode = childId * 3 + 2
        )
      )
    }

    if (snap.status != TransferStatus.PAUSING) {
      builder.addAction(
        0,
        "Cancel",
        buildActionBroadcastIntent(
          context,
          DownloadNotificationActionReceiver.ACTION_CANCEL_ITEM,
          item.id,
          requestCode = childId * 3 + 3
        )
      )
    }

    return builder.build()
  }

  private fun buildOpenAppIntent(context: Context, requestCode: Int): PendingIntent =
    PendingIntent.getActivity(
      context,
      requestCode,
      Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      },
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

  private fun buildActionBroadcastIntent(
    context: Context,
    action: String,
    downloadId: String,
    requestCode: Int
  ): PendingIntent {
    val intent =
      Intent(context, DownloadNotificationActionReceiver::class.java).apply {
        this.action = action
        this.data = Uri.parse("udm://notification/$action/$downloadId")
        putExtra(DownloadNotificationActionReceiver.EXTRA_DOWNLOAD_ID, downloadId)
      }
    return PendingIntent.getBroadcast(
      context,
      requestCode,
      intent,
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
  }

  private fun readSessionIds(context: Context): Set<String> =
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      .getStringSet(KEY_SESSION_IDS, emptySet())
      .orEmpty()

  private fun writeSessionIds(context: Context, ids: Set<String>) {
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      .edit()
      .putStringSet(KEY_SESSION_IDS, HashSet(ids))
      .apply()
  }

  private fun readPostedMap(context: Context): Map<String, Int> {
    val raw =
      context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .getStringSet(KEY_POSTED_CHILD_MAP, emptySet())
        .orEmpty()
    val out = HashMap<String, Int>(raw.size)
    raw.forEach { entry ->
      val idx = entry.lastIndexOf('|')
      if (idx > 0) {
        val id = entry.substring(0, idx)
        val notifId = entry.substring(idx + 1).toIntOrNull()
        if (notifId != null) out[id] = notifId
      }
    }
    return out
  }

  private fun writePostedMap(context: Context, map: Map<String, Int>) {
    val encoded = map.entries.mapTo(HashSet(map.size)) { "${it.key}|${it.value}" }
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      .edit()
      .putStringSet(KEY_POSTED_CHILD_MAP, encoded)
      .apply()
  }

  data class SyncResult(
    val activeCount: Int,
    val summaryNotification: Notification?,
    val totalTracked: Int
  )
}
