package com.example.viewmodel

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import com.example.UdmApplication
import com.example.data.BrowserTabEntity
import com.example.data.SiteRuleEntity
import com.example.data.UdmSettings
import com.example.ui.browser.INCOGNITO_PROFILE_NAME
import com.example.ui.browser.allowOneShotRedirectOnWebView
import com.example.ui.browser.allowSslHostOnWebView
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class BrowserTabDelegate(
  private val app: UdmApplication,
  private val scope: CoroutineScope,
  private val settings: StateFlow<UdmSettings>,
  private val browserTabs: MutableStateFlow<List<BrowserTabState>>,
  private val activeBrowserTabId: MutableStateFlow<String>,
  private val pendingPopupPrompt: MutableStateFlow<PendingPopupPrompt?>,
  private val pendingSslErrorPrompt: MutableStateFlow<PendingSslErrorPrompt?>,
  private val webViewPool: MutableMap<String, WebView>,
  private val webViewLruManager: WebViewLruManager,
  private val backNavGuard: BackNavigationGuard,
  private val onCancelTabInspect: (String) -> Unit,
  private val onClearTabCaches: (String) -> Unit,
  private val onEmitSnackbar: (String) -> Unit
) {
  private val db = app.database
  private var persistTabsJob: Job? = null
  @Volatile var tabsMutatedByUser: Boolean = false
    private set
  private val pendingSslHandlers = ConcurrentHashMap<String, SslErrorHandler>()

  fun disposeTabResources(tabId: String) {
    onCancelTabInspect(tabId)
    onClearTabCaches(tabId)
    pendingSslHandlers.remove(tabId)?.let { handler ->
      runCatching { handler.cancel() }
    }
    if (pendingSslErrorPrompt.value?.tabId == tabId) {
      pendingSslErrorPrompt.value = null
    }
    if (pendingPopupPrompt.value?.tabId == tabId) {
      pendingPopupPrompt.value = null
    }
    webViewLruManager.removeTab(tabId)
    val wv = webViewPool.remove(tabId) ?: return
    val teardown = Runnable {
      runCatching {
        wv.stopLoading()
        wv.onPause()
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.loadUrl("about:blank")
        wv.clearHistory()
        wv.destroy()
      }
    }
    if (Looper.myLooper() == Looper.getMainLooper()) {
      teardown.run()
    } else {
      Handler(Looper.getMainLooper()).post(teardown)
    }
  }

  fun touchBrowserWebView(tabId: String) {
    webViewLruManager.touchAndEvictIfNeeded(tabId, webViewPool) { evictedId, sx, sy ->
      updateTabState(evictedId) { tab ->
        tab.copy(scrollX = sx, scrollY = sy, isHibernated = true)
      }
    }
  }

  fun clearTabHibernation(tabId: String) {
    updateTabState(tabId) { tab ->
      if (!tab.isHibernated) tab else tab.copy(isHibernated = false)
    }
  }

  fun trimWebViewMemory(level: Int) {
    webViewLruManager.trimMemory(level, activeBrowserTabId.value, webViewPool) { evictedId, sx, sy ->
      updateTabState(evictedId) { tab ->
        tab.copy(scrollX = sx, scrollY = sy, isHibernated = true)
      }
    }
  }

  fun restoreSavedTabs() {
    scope.launch(Dispatchers.IO) {
      val s = app.settingsStore.settingsFlow.first()
      if (!s.rememberTabsOnExit || tabsMutatedByUser) return@launch
      val saved = db.browserTabDao().getSavedNormalTabs()
      if (saved.isNotEmpty() && !tabsMutatedByUser) {
        val mapped =
          saved.map {
            BrowserTabState(
              id = it.id,
              title = it.title,
              url = it.url,
              isIncognito = false,
              desktopMode = resolveDesktopModeForHost(it.url, s.desktopModeDefault)
            )
          }
        val active = saved.firstOrNull { it.isActive }?.id ?: mapped.first().id
        browserTabs.value = mapped
        activeBrowserTabId.value = active
      }
    }
  }

  fun persistNormalTabs() {
    persistTabsJob?.cancel()
    persistTabsJob =
      scope.launch(Dispatchers.IO) {
        delay(350L)
        persistNormalTabsInternal()
      }
  }

  fun persistNormalTabsNow() {
    persistTabsJob?.cancel()
    scope.launch(Dispatchers.IO) {
      persistNormalTabsInternal()
    }
  }

  private suspend fun persistNormalTabsInternal() {
    val activeId = activeBrowserTabId.value
    val normal =
      browserTabs.value
        .filter { !it.isIncognito }
        .mapIndexed { idx, t ->
          BrowserTabEntity(
            id = t.id,
            title = t.title,
            url = t.url,
            sortOrder = idx,
            isIncognito = false,
            isActive = t.id == activeId
          )
        }
    db.browserTabDao().clearAll()
    if (normal.isNotEmpty()) db.browserTabDao().saveTabs(normal)
  }

  fun resolveDesktopModeForHost(urlOrHost: String, fallback: Boolean): Boolean {
    val host =
      if (urlOrHost.contains("://")) runCatching { Uri.parse(urlOrHost).host.orEmpty() }.getOrDefault("")
      else urlOrHost
    if (host.isBlank()) return fallback
    return when (app.adBlockEngine.getDesktopModeOverrideForHost(host).uppercase()) {
      "DESKTOP" -> true
      "MOBILE" -> false
      else -> fallback
    }
  }

  fun newBrowserTab(
    url: String = "",
    incognito: Boolean = false,
    switchToTab: Boolean = true
  ) {
    tabsMutatedByUser = true
    val desktop = resolveDesktopModeForHost(url, settings.value.desktopModeDefault)
    val tab =
      BrowserTabState(
        id = UUID.randomUUID().toString(),
        title = if (incognito) "Private Tab" else "New Tab",
        url = url,
        isIncognito = incognito,
        desktopMode = desktop
      )
    browserTabs.update { it + tab }
    if (switchToTab) {
      activeBrowserTabId.value = tab.id
      touchBrowserWebView(tab.id)
    }
    if (!incognito) persistNormalTabs()
  }

  fun switchBrowserTab(tabId: String) {
    tabsMutatedByUser = true
    if (activeBrowserTabId.value == tabId) return
    if (browserTabs.value.any { it.id == tabId }) {
      activeBrowserTabId.value = tabId
      touchBrowserWebView(tabId)
      persistNormalTabs()
    }
  }

  fun tryAcquireBackAction(): Boolean = backNavGuard.tryAcquire()

  fun handleBrowserBackTabStep(): Boolean {
    if (!backNavGuard.tryAcquire()) return true
    val currentTabs = browserTabs.value
    if (currentTabs.size <= 1) return false
    val activeId = activeBrowserTabId.value
    val targetToClose = currentTabs.firstOrNull { it.id == activeId }?.id ?: return false
    closeBrowserTab(targetToClose)
    return true
  }

  fun closeBrowserTab(tabId: String) {
    tabsMutatedByUser = true
    val list = browserTabs.value
    val closedTab = list.firstOrNull { it.id == tabId } ?: return
    disposeTabResources(tabId)
    val nextId =
      BrowserTabNavigator.selectActiveTabIdAfterClose(
        tabs = list,
        activeTabId = activeBrowserTabId.value,
        closedTabId = tabId
      )
    val remaining = list.filterNot { it.id == tabId }
    if (remaining.isEmpty() || nextId == null) {
      val fresh =
        BrowserTabState(
          id = UUID.randomUUID().toString(),
          desktopMode = settings.value.desktopModeDefault
        )
      browserTabs.value = listOf(fresh)
      activeBrowserTabId.value = fresh.id
      touchBrowserWebView(fresh.id)
    } else {
      browserTabs.value = remaining
      activeBrowserTabId.value = nextId
      touchBrowserWebView(nextId)
    }
    if (closedTab.isIncognito) {
      cleanupIncognitoStorageIfNoneRemaining()
    }
    persistNormalTabs()
  }

  fun closeOtherTabs(keepTabId: String) {
    tabsMutatedByUser = true
    val list = browserTabs.value
    val kept = list.firstOrNull { it.id == keepTabId } ?: return
    val anyIncognitoClosed = list.any { it.id != keepTabId && it.isIncognito }
    list.filter { it.id != keepTabId }.forEach { disposeTabResources(it.id) }
    browserTabs.value = listOf(kept)
    activeBrowserTabId.value = kept.id
    touchBrowserWebView(kept.id)
    if (anyIncognitoClosed) {
      cleanupIncognitoStorageIfNoneRemaining()
    }
    persistNormalTabs()
  }

  fun closeAllTabs() {
    tabsMutatedByUser = true
    val anyIncognitoClosed = browserTabs.value.any { it.isIncognito }
    browserTabs.value.forEach { disposeTabResources(it.id) }
    val fresh =
      BrowserTabState(
        id = UUID.randomUUID().toString(),
        desktopMode = settings.value.desktopModeDefault
      )
    browserTabs.value = listOf(fresh)
    activeBrowserTabId.value = fresh.id
    touchBrowserWebView(fresh.id)
    if (anyIncognitoClosed) {
      cleanupIncognitoStorageIfNoneRemaining()
    }
    persistNormalTabs()
  }

  private fun cleanupIncognitoStorageIfNoneRemaining() {
    if (browserTabs.value.any { it.isIncognito }) return
    val hasNormalTabsWithUrls = browserTabs.value.any { !it.isIncognito && it.url.isNotBlank() }
    val cleanAction = Runnable {
      if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
        runCatching { ProfileStore.getInstance().deleteProfile(INCOGNITO_PROFILE_NAME) }
      }
      runCatching { CookieManager.getInstance().removeSessionCookies(null) }
      if (!hasNormalTabsWithUrls && !WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
        runCatching { WebStorage.getInstance().deleteAllData() }
      }
    }
    if (Looper.myLooper() == Looper.getMainLooper()) {
      cleanAction.run()
    } else {
      Handler(Looper.getMainLooper()).post(cleanAction)
    }
  }

  fun reorderBrowserTabs(fromIndex: Int, toIndex: Int) {
    tabsMutatedByUser = true
    browserTabs.update { list ->
      if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return@update list
      val mutable = list.toMutableList()
      val moved = mutable.removeAt(fromIndex)
      mutable.add(toIndex, moved)
      mutable
    }
    persistNormalTabs()
  }

  fun updateTabState(tabId: String, transform: (BrowserTabState) -> BrowserTabState) {
    browserTabs.update { list ->
      if (list.none { it.id == tabId }) return@update list
      list.map { if (it.id == tabId) transform(it) else it }
    }
  }

  fun recoverCrashedTabWebView(tabId: String, didCrash: Boolean) {
    scope.launch(Dispatchers.Main) {
      disposeTabResources(tabId)
      browserTabs.update { list ->
        list.map { tab ->
          if (tab.id != tabId) tab
          else tab.copy(
            isLoading = tab.url.isNotBlank(),
            renderGeneration = tab.renderGeneration + 1,
            softwareLayerFallback = tab.softwareLayerFallback || didCrash
          )
        }
      }
    }
  }

  fun showPopupPrompt(
    tabId: String,
    sourceHost: String,
    targetUrl: String,
    isRedirect: Boolean = false
  ) {
    pendingPopupPrompt.value = PendingPopupPrompt(tabId, sourceHost, targetUrl, isRedirect)
  }

  fun dismissPopupPrompt() {
    pendingPopupPrompt.value = null
  }

  fun allowRedirectAndNavigateActiveTab(tabId: String, targetUrl: String) {
    val wv = webViewPool[tabId]
    allowOneShotRedirectOnWebView(wv, targetUrl)
    updateTabState(tabId) { it.copy(url = targetUrl, isLoading = true) }
    val headers = app.adBlockEngine.gpcRequestHeaders(settings.value.sendGpcSignal)
    if (wv != null) {
      if (headers.isNotEmpty()) wv.loadUrl(targetUrl, headers) else wv.loadUrl(targetUrl)
    }
  }

  fun showSslErrorPrompt(
    tabId: String,
    host: String,
    url: String,
    primaryError: Int,
    handler: SslErrorHandler
  ) {
    pendingSslHandlers.put(tabId, handler)?.let { old ->
      if (old !== handler) runCatching { old.cancel() }
    }
    pendingSslErrorPrompt.value = PendingSslErrorPrompt(tabId, host, url, primaryError)
  }

  fun resolveSslErrorPrompt(proceed: Boolean) {
    val prompt = pendingSslErrorPrompt.value ?: return
    pendingSslErrorPrompt.value = null
    val handler = pendingSslHandlers.remove(prompt.tabId) ?: return
    if (proceed) {
      allowSslHostOnWebView(webViewPool[prompt.tabId], prompt.host)
      runCatching { handler.proceed() }
    } else {
      runCatching { handler.cancel() }
    }
  }

  fun setSiteDesktopMode(host: String, desktop: Boolean) {
    if (host.isBlank()) return
    scope.launch(Dispatchers.IO) {
      val current = db.siteRuleDao().getForHost(host) ?: SiteRuleEntity(host = host)
      val next =
        current.copy(
          desktopModeOverride = if (desktop) "DESKTOP" else "MOBILE",
          updatedAt = System.currentTimeMillis()
        )
      db.siteRuleDao().upsert(next)
      app.adBlockEngine.updateSiteRuleInCache(next)
      onEmitSnackbar(
        if (desktop) "Desktop mode saved for $host" else "Mobile mode saved for $host"
      )
    }
  }
}
