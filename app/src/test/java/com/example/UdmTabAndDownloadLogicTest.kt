package com.example

import com.example.data.DownloadEntity
import com.example.data.TransferStatus
import com.example.engine.HttpDownloadEngine
import com.example.engine.TransferLiveProgress
import com.example.service.DownloadNotificationHelper
import com.example.viewmodel.BackNavigationGuard
import com.example.viewmodel.BrowserTabNavigator
import com.example.viewmodel.BrowserTabState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UdmTabAndDownloadLogicTest {

  private fun makeTabs(count: Int): List<BrowserTabState> =
    (1..count).map { idx ->
      BrowserTabState(
        id = "tab_$idx",
        title = "Page $idx",
        url = "https://example.com/$idx"
      )
    }

  @Test
  fun closeLastActiveTab_activatesImmediatelyPrecedingTab() {
    val tabs = makeTabs(5)
    val next = BrowserTabNavigator.selectActiveTabIdAfterClose(tabs, activeTabId = "tab_5", closedTabId = "tab_5")
    assertEquals("tab_4", next)
  }

  @Test
  fun closeMiddleActiveTab_activatesImmediatelyRightTab() {
    val tabs = makeTabs(5)
    val next = BrowserTabNavigator.selectActiveTabIdAfterClose(tabs, activeTabId = "tab_3", closedTabId = "tab_3")
    assertEquals("tab_4", next)
  }

  @Test
  fun closeFirstActiveTab_activatesTab2() {
    val tabs = makeTabs(4)
    val next = BrowserTabNavigator.selectActiveTabIdAfterClose(tabs, activeTabId = "tab_1", closedTabId = "tab_1")
    assertEquals("tab_2", next)
  }

  @Test
  fun tenTabs_scenariosForClose10_Close3_Close1() {
    val tabs = makeTabs(10)
    assertEquals("tab_9", BrowserTabNavigator.selectActiveTabIdAfterClose(tabs, "tab_10", "tab_10"))
    assertEquals("tab_4", BrowserTabNavigator.selectActiveTabIdAfterClose(tabs, "tab_3", "tab_3"))
    assertEquals("tab_2", BrowserTabNavigator.selectActiveTabIdAfterClose(tabs, "tab_1", "tab_1"))
  }

  @Test
  fun closeInactiveTab_keepsCurrentActiveTabUnchanged() {
    val tabs = makeTabs(10)
    val next = BrowserTabNavigator.selectActiveTabIdAfterClose(tabs, activeTabId = "tab_5", closedTabId = "tab_2")
    assertEquals("tab_5", next)

    val nextAfterClosingLast = BrowserTabNavigator.selectActiveTabIdAfterClose(tabs, activeTabId = "tab_5", closedTabId = "tab_10")
    assertEquals("tab_5", nextAfterClosingLast)
  }

  @Test
  fun closeOnlyRemainingTab_returnsNullToCreateStartPage() {
    val tabs = makeTabs(1)
    assertNull(BrowserTabNavigator.selectActiveTabIdAfterClose(tabs, activeTabId = "tab_1", closedTabId = "tab_1"))
  }

  @Test
  fun rapidConsecutiveActiveCloses_neverProducesInvalidTabId() {
    var tabs = makeTabs(6)
    var active = "tab_3"
    val orderToClose = listOf("tab_3", "tab_4", "tab_5", "tab_6", "tab_2")
    orderToClose.forEach { closing ->
      val next = BrowserTabNavigator.selectActiveTabIdAfterClose(tabs, active, closing)
      tabs = tabs.filterNot { it.id == closing }
      assertTrue(next != null && tabs.any { it.id == next })
      active = next!!
    }
    assertEquals("tab_1", active)
    assertNull(BrowserTabNavigator.selectActiveTabIdAfterClose(tabs, active, "tab_1"))
  }

  @Test
  fun backButtonExhausted_closesCurrentTabAndSelectsRightThenLeft() {
    val fourTabs = makeTabs(4)
    // 4 tabs open, Tab 4 active -> closes Tab 4, opens Tab 3
    assertEquals("tab_3", BrowserTabNavigator.selectNextTabIdOnBackExhausted(fourTabs, "tab_4"))

    val fiveTabs = makeTabs(5)
    // 5 tabs open, Tab 4 active -> closes Tab 4, opens Tab 5
    assertEquals("tab_5", BrowserTabNavigator.selectNextTabIdOnBackExhausted(fiveTabs, "tab_4"))
    // First tab -> closes Tab 1, opens Tab 2
    assertEquals("tab_2", BrowserTabNavigator.selectNextTabIdOnBackExhausted(fiveTabs, "tab_1"))
    // Single tab -> null (exit/start behavior)
    assertNull(BrowserTabNavigator.selectNextTabIdOnBackExhausted(makeTabs(1), "tab_1"))
  }

  @Test
  fun backNavigationGuard_blocksRapidDoubleTrigger() {
    val guard = BackNavigationGuard(minIntervalNanos = 120_000_000L)
    assertTrue(guard.tryAcquire(1_000_000_000L))
    assertFalse(guard.tryAcquire(1_050_000_000L))
    assertTrue(guard.tryAcquire(1_150_000_000L))
  }

  @Test
  fun notificationIds_areDeterministicAndDistinctFromSummaryAndCompletion() {
    val ids = (1..25).map { "download_id_$it" }
    val childIds = ids.map { DownloadNotificationHelper.childNotificationId(it) }
    val completionIds = ids.map { DownloadNotificationHelper.completionNotificationId(it) }

    assertEquals(childIds.size, childIds.toSet().size)
    assertEquals(completionIds.size, completionIds.toSet().size)
    childIds.forEach { id ->
      assertNotEquals(DownloadNotificationHelper.SUMMARY_NOTIFICATION_ID, id)
    }
    assertTrue(childIds.intersect(completionIds.toSet()).isEmpty())
  }

  @Test
  fun notificationSnapshot_formatsProgressSpeedEtaAndErrors() {
    val item =
      DownloadEntity(
        id = "d1",
        title = "movie_1080p.mp4",
        url = "https://cdn.example.com/movie.mp4",
        totalBytes = 100_000_000L,
        downloadedBytes = 42_000_000L,
        status = TransferStatus.DOWNLOADING
      )
    val live =
      TransferLiveProgress(
        downloadedBytes = 50_000_000L,
        totalBytes = 100_000_000L,
        speedBytesPerSec = 2_000_000L,
        etaSeconds = 25L,
        status = TransferStatus.DOWNLOADING
      )
    val snap = DownloadNotificationHelper.toSnapshot(item, live)
    assertEquals(50, snap.progressPercent)
    assertFalse(snap.indeterminate)

    val text = DownloadNotificationHelper.formatChildProgressText(snap)
    assertTrue(text.contains("50%"))
    assertTrue(text.contains("/"))

    val errSnap =
      DownloadNotificationHelper.toSnapshot(
        item.copy(status = TransferStatus.NEEDS_LINK, errorMessage = "Download link expired (HTTP 403)"),
        null
      )
    val errText = DownloadNotificationHelper.formatChildProgressText(errSnap)
    assertTrue(errText.contains("HTTP 403"))
  }

  @Test
  fun rangeValidation_validatorChecks_andEwmaSpeedSmoothing_behaveAccurately() {
    assertTrue(HttpDownloadEngine.isValidContentRange("bytes 0-999/5000", 0L))
    assertTrue(HttpDownloadEngine.isValidContentRange("bytes 1000-1999/5000", 1000L))
    assertFalse(HttpDownloadEngine.isValidContentRange("bytes 0-999/5000", 500L))
    assertEquals(5000L, HttpDownloadEngine.parseUnsatisfiableTotal("bytes */5000"))

    assertFalse(HttpDownloadEngine.hasRemoteValidatorChanged("\"v1\"", "\"v1\"", "", ""))
    assertTrue(HttpDownloadEngine.hasRemoteValidatorChanged("\"v1\"", "\"v2\"", "", ""))

    val s1 = HttpDownloadEngine.computeSmoothedSpeed(0.0, 2_000_000.0)
    assertEquals(2_000_000.0, s1, 0.1)
    // Transient 0-byte stall shouldn't instantly collapse displayed speed to 0
    val s2 = HttpDownloadEngine.computeSmoothedSpeed(s1, 0.0)
    assertTrue(s2 > 1_000_000.0)
  }

  @Test
  fun fullscreenVideoOrientationDefaults_matchExpectedBehavior() {
    val defaults = com.example.data.UdmSettings()
    assertTrue(defaults.fullscreenAutoRotate)
    assertFalse(defaults.smartFullscreenVideoOrientation)
  }
}
