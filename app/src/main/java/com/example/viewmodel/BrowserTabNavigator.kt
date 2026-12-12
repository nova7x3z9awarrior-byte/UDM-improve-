package com.example.viewmodel

/**
 * Pure, deterministic state-transition rules for browser tab closing and
 * Android system Back button tab stepping using stable tab IDs.
 */
object BrowserTabNavigator {

  /**
   * Computes which tab ID should become active after closing [closedTabId].
   *
   * Rules:
   * - Closing the last remaining tab returns null (caller creates a fresh Start Page tab).
   * - Closing an inactive tab keeps [activeTabId] unchanged if still present.
   * - Closing the active tab selects the tab immediately to its right if one exists
   *   (`closedIdx < remaining.size` -> `remaining[closedIdx]`), otherwise the tab
   *   immediately to its left (`remaining.last()`).
   */
  fun selectActiveTabIdAfterClose(
    tabs: List<BrowserTabState>,
    activeTabId: String,
    closedTabId: String
  ): String? {
    val closedIdx = tabs.indexOfFirst { it.id == closedTabId }
    if (closedIdx == -1) {
      return tabs.firstOrNull { it.id == activeTabId }?.id ?: tabs.firstOrNull()?.id
    }
    val remaining = tabs.filterNot { it.id == closedTabId }
    if (remaining.isEmpty()) return null

    if (closedTabId != activeTabId) {
      val stillActive = remaining.firstOrNull { it.id == activeTabId }
      if (stillActive != null) return stillActive.id
    }

    val nextIdx =
      if (closedIdx < remaining.size) closedIdx
      else remaining.lastIndex
    return remaining[nextIdx].id
  }

  /**
   * Computes which tab ID should be activated when the Android Back button is pressed,
   * the active webpage has no backward history left (`!canGoBack`), and multiple tabs
   * are open so the current tab is closed.
   *
   * Priority:
   * - If only 0 or 1 tab exists, returns null (fall back to app exit / start-tab behavior).
   * - Otherwise closes [activeTabId] and activates the right neighbor if one exists,
   *   else the left/previous neighbor (`selectActiveTabIdAfterClose`).
   */
  fun selectNextTabIdOnBackExhausted(
    tabs: List<BrowserTabState>,
    activeTabId: String
  ): String? {
    if (tabs.size <= 1) return null
    if (tabs.none { it.id == activeTabId }) return tabs.first().id
    return selectActiveTabIdAfterClose(
      tabs = tabs,
      activeTabId = activeTabId,
      closedTabId = activeTabId
    )
  }
}

class BackNavigationGuard(
  private val minIntervalNanos: Long = 120_000_000L
) {
  @Volatile private var lastAcceptedNanos: Long = 0L

  @Synchronized
  fun tryAcquire(nowNanos: Long = System.nanoTime()): Boolean {
    val delta = nowNanos - lastAcceptedNanos
    if (lastAcceptedNanos != 0L && delta in 0 until minIntervalNanos) {
      return false
    }
    lastAcceptedNanos = nowNanos
    return true
  }
}
