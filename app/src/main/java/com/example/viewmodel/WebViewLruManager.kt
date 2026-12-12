package com.example.viewmodel

import android.content.ComponentCallbacks2
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.WebView

/**
 * Maintains an LRU pool of up to [MAX_LIVE_WEBVIEWS] live WebView instances,
 * evicting least-recently-used inactive tabs while capturing their scroll coordinates
 * so tabs resume at their exact scroll offset without exhausting device memory.
 */
class WebViewLruManager(
  private val maxLiveWebViews: Int = MAX_LIVE_WEBVIEWS
) {
  private val mruOrder = ArrayList<String>(16)
  private val lock = Any()
  private val mainHandler = Handler(Looper.getMainLooper())

  fun touchAndEvictIfNeeded(
    activeTabId: String,
    webViewPool: MutableMap<String, WebView>,
    onEvict: (tabId: String, scrollX: Int, scrollY: Int) -> Unit
  ) {
    val toEvict = ArrayList<Pair<String, WebView>>()
    synchronized(lock) {
      mruOrder.remove(activeTabId)
      mruOrder.add(0, activeTabId)
      mruOrder.retainAll(webViewPool.keys + activeTabId)

      if (webViewPool.size > maxLiveWebViews) {
        val candidates =
          mruOrder.asReversed().filter { it != activeTabId && webViewPool.containsKey(it) }
        var remaining = webViewPool.size
        for (id in candidates) {
          if (remaining <= maxLiveWebViews) break
          val wv = webViewPool.remove(id)
          if (wv != null) {
            mruOrder.remove(id)
            toEvict.add(id to wv)
            remaining--
          }
        }
      }
    }
    if (toEvict.isNotEmpty()) {
      destroyEvictedWebViews(toEvict, onEvict)
    }
  }

  fun removeTab(tabId: String) {
    synchronized(lock) {
      mruOrder.remove(tabId)
    }
  }

  fun trimMemory(
    level: Int,
    activeTabId: String,
    webViewPool: MutableMap<String, WebView>,
    onEvict: (tabId: String, scrollX: Int, scrollY: Int) -> Unit
  ) {
    val shouldEvictBackground =
      level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
        level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
        level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
    if (!shouldEvictBackground) return

    val toEvict = ArrayList<Pair<String, WebView>>()
    synchronized(lock) {
      val bgIds = webViewPool.keys.filter { it != activeTabId }
      for (id in bgIds) {
        val wv = webViewPool.remove(id)
        if (wv != null) {
          mruOrder.remove(id)
          toEvict.add(id to wv)
        }
      }
    }
    if (toEvict.isNotEmpty()) {
      destroyEvictedWebViews(toEvict, onEvict)
    }
  }

  private fun destroyEvictedWebViews(
    evicted: List<Pair<String, WebView>>,
    onEvict: (tabId: String, scrollX: Int, scrollY: Int) -> Unit
  ) {
    val action = Runnable {
      for ((id, wv) in evicted) {
        val sx = runCatching { wv.scrollX }.getOrDefault(0)
        val sy = runCatching { wv.scrollY }.getOrDefault(0)
        onEvict(id, sx, sy)
        runCatching {
          wv.stopLoading()
          wv.onPause()
          (wv.parent as? ViewGroup)?.removeView(wv)
          wv.loadUrl("about:blank")
          wv.destroy()
        }
      }
    }
    if (Looper.myLooper() == Looper.getMainLooper()) {
      action.run()
    } else {
      mainHandler.post(action)
    }
  }

  internal fun snapshotMruOrder(): List<String> = synchronized(lock) { mruOrder.toList() }

  companion object {
    const val MAX_LIVE_WEBVIEWS = 5
  }
}
