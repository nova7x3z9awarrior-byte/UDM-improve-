package com.example.ui.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Message
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.JavascriptInterface
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.UdmApplication
import com.example.engine.DetectedMediaItem
import com.example.engine.MediaSniffer
import com.example.engine.NavigationAction
import com.example.engine.VideoExtractorEngine
import com.example.ui.theme.LocalUdmColors
import java.io.ByteArrayInputStream
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONObject

const val INCOGNITO_PROFILE_NAME = "udm_incognito"
private const val DESKTOP_USER_AGENT =
  "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

private val DIRECT_BINARY_MIME_MAP = mapOf(
  ".apk" to "application/vnd.android.package-archive",
  ".zip" to "application/zip",
  ".rar" to "application/vnd.rar",
  ".7z" to "application/x-7z-compressed",
  ".tar" to "application/x-tar",
  ".gz" to "application/gzip",
  ".bz2" to "application/x-bzip2",
  ".xz" to "application/x-xz",
  ".iso" to "application/x-iso9660-image",
  ".torrent" to "application/x-bittorrent",
  ".exe" to "application/vnd.microsoft.portable-executable",
  ".msi" to "application/x-msi",
  ".dmg" to "application/x-apple-diskimage",
  ".deb" to "application/vnd.debian.binary-package",
  ".rpm" to "application/x-rpm"
)

private fun guessBinaryDownloadMime(url: String): String? {
  val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.US)
  return DIRECT_BINARY_MIME_MAP.entries.firstOrNull { path.endsWith(it.key) }?.value
}

@Composable
internal fun PullToRefreshIndicatorOverlay(
  enabled: Boolean,
  pullProgressState: MutableFloatState,
  isRefreshing: Boolean,
  modifier: Modifier = Modifier
) {
  val colors = LocalUdmColors.current
  val density = LocalDensity.current
  val isVisible by remember(enabled, pullProgressState, isRefreshing) {
    derivedStateOf { enabled && (isRefreshing || pullProgressState.floatValue > 0.01f) }
  }
  if (!isVisible) return

  val ready by remember(pullProgressState, isRefreshing) {
    derivedStateOf { isRefreshing || pullProgressState.floatValue >= 1f }
  }
  val refreshSettle by animateFloatAsState(
    targetValue = if (isRefreshing) 0.9f else 0f,
    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
    label = "ptr_settle"
  )
  val startOffsetPx = with(density) { -46.dp.toPx() }
  val maxOffsetPx = with(density) { 56.dp.toPx() }

  Surface(
    color = colors.raised,
    shape = CircleShape,
    border = BorderStroke(1.5.dp, if (ready) colors.accent else colors.border),
    shadowElevation = 8.dp,
    modifier =
      modifier
        .size(44.dp)
        .graphicsLayer {
          val p = if (isRefreshing) refreshSettle else pullProgressState.floatValue
          val clamped = p.coerceIn(0f, 1.35f)
          translationY = startOffsetPx + (clamped * (maxOffsetPx - startOffsetPx))
          alpha = (clamped * 2f).coerceIn(0f, 1f)
          val s = (0.78f + clamped * 0.22f).coerceIn(0.78f, 1.06f)
          scaleX = s
          scaleY = s
        }
        .testTag("browser_pull_refresh_indicator")
  ) {
    Box(contentAlignment = Alignment.Center) {
      if (isRefreshing) {
        CircularProgressIndicator(
          color = colors.accent,
          strokeWidth = 2.4.dp,
          modifier = Modifier.size(20.dp)
        )
      } else {
        Icon(
          imageVector = Icons.Default.Refresh,
          contentDescription = "Pull to refresh",
          tint = if (ready) colors.accent else colors.textPrimary,
          modifier =
            Modifier.size(21.dp).graphicsLayer {
              rotationZ = pullProgressState.floatValue * 270f
            }
        )
      }
    }
  }
}

internal class PullRefreshWebViewHost(context: Context) : FrameLayout(context) {
  var webView: WebView? = null
  var pullToRefreshEnabled: Boolean = true
  var hideElementMode: Boolean = false
  var isRefreshing: Boolean = false
  var onWebViewTouched: (() -> Unit)? = null
  var onPullProgress: ((Float) -> Unit)? = null
  var onPullRefresh: (() -> Unit)? = null

  private val density = context.resources.displayMetrics.density
  private val touchSlopPx = ViewConfiguration.get(context).scaledTouchSlop.toFloat().coerceIn(4f * density, 12f * density)
  private val triggerThresholdPx = 44f * density
  private val maxPullPx = 88f * density
  private val damping = 0.72f

  private var downX = 0f
  private var downY = 0f
  private var dragStartY = 0f
  private var armedAtTop = false
  private var isBeingDragged = false
  private var lastPullRatio = 0f

  fun attachWebView(wv: WebView) {
    if (webView === wv && wv.parent === this) return
    if (wv.hasFocus()) wv.clearFocus()
    (wv.parent as? ViewGroup)?.removeView(wv)
    removeAllViews()
    webView = wv
    addView(wv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
  }

  private fun isAtTop(): Boolean {
    val wv = webView ?: return false
    return wv.scrollY <= 0 && !wv.canScrollVertically(-1)
  }

  override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
    when (ev.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        post {
          onWebViewTouched?.invoke()
          webView?.let { wv ->
            if (wv.isAttachedToWindow && !wv.hasFocus()) wv.requestFocusFromTouch()
          }
        }
        downX = ev.x
        downY = ev.y
        dragStartY = ev.y
        isBeingDragged = false
        lastPullRatio = 0f
        armedAtTop = pullToRefreshEnabled && !hideElementMode && !isRefreshing && isAtTop()
        return false
      }
      MotionEvent.ACTION_MOVE -> {
        if (!pullToRefreshEnabled || hideElementMode || isRefreshing || ev.pointerCount > 1) {
          armedAtTop = false
          return false
        }
        if (isBeingDragged) return true
        val dy = ev.y - downY
        val dx = kotlin.math.abs(ev.x - downX)
        if (dy < -touchSlopPx) {
          armedAtTop = false
          return false
        }
        if (armedAtTop && isAtTop() && dy > touchSlopPx && dy > dx * 1.15f) {
          isBeingDragged = true
          dragStartY = ev.y
          lastPullRatio = 0f
          parent?.requestDisallowInterceptTouchEvent(true)
          return true
        }
        return false
      }
      MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
        armedAtTop = false
        isBeingDragged = false
        return false
      }
    }
    return false
  }

  @SuppressLint("ClickableViewAccessibility")
  override fun onTouchEvent(ev: MotionEvent): Boolean {
    if (!pullToRefreshEnabled || hideElementMode || isRefreshing) {
      resetPullVisuals()
      return false
    }
    when (ev.actionMasked) {
      MotionEvent.ACTION_DOWN -> return true
      MotionEvent.ACTION_MOVE -> {
        if (ev.pointerCount > 1) {
          resetPullVisuals()
          return false
        }
        if (!isBeingDragged) {
          val dy = ev.y - downY
          val dx = kotlin.math.abs(ev.x - downX)
          if (armedAtTop && isAtTop() && dy > touchSlopPx && dy > dx * 1.15f) {
            isBeingDragged = true
            dragStartY = ev.y
            parent?.requestDisallowInterceptTouchEvent(true)
          } else {
            return true
          }
        }
        val rawDelta = ev.y - dragStartY
        if (rawDelta <= 0f) {
          lastPullRatio = 0f
          onPullProgress?.invoke(0f)
          webView?.translationY = 0f
          return true
        }
        val damped = (rawDelta * damping).coerceAtMost(maxPullPx)
        val ratio = (damped / triggerThresholdPx).coerceIn(0f, 1.4f)
        if (lastPullRatio < 1f && ratio >= 1f) {
          performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        lastPullRatio = ratio
        onPullProgress?.invoke(ratio)
        webView?.translationY = (rawDelta * 0.2f).coerceAtMost(24f * density)
        return true
      }
      MotionEvent.ACTION_UP -> {
        val shouldRefresh = isBeingDragged && lastPullRatio >= 1f
        resetPullVisuals()
        if (shouldRefresh) {
          onPullRefresh?.invoke()
        }
        return true
      }
      MotionEvent.ACTION_CANCEL -> {
        resetPullVisuals()
        return true
      }
    }
    return super.onTouchEvent(ev)
  }

  private fun resetPullVisuals() {
    armedAtTop = false
    isBeingDragged = false
    lastPullRatio = 0f
    parent?.requestDisallowInterceptTouchEvent(false)
    onPullProgress?.invoke(0f)
    webView?.let { wv ->
      if (wv.translationY != 0f) {
        wv.animate().translationY(0f).setDuration(150).start()
      }
    }
  }
}

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
internal fun UdmWebViewContainer(
  tabId: String,
  initialUrl: String,
  initialScrollX: Int = 0,
  initialScrollY: Int = 0,
  desktopMode: Boolean,
  textZoomPercent: Int,
  darkPages: Boolean,
  isIncognito: Boolean,
  globalAdBlock: Boolean,
  cosmeticEnabled: Boolean,
  blockPopupAds: Boolean,
  redirectProtection: Boolean,
  popupPolicy: String,
  hideElementMode: Boolean,
  pullToRefreshEnabled: Boolean,
  isPullRefreshing: Boolean,
  sendGpcSignal: Boolean,
  stripTrackingParams: Boolean,
  httpsFirst: Boolean,
  softwareLayerFallback: Boolean,
  isTabActive: Boolean = true,
  webViewPool: MutableMap<String, WebView>,
  app: UdmApplication,
  onWebViewActivated: () -> Unit,
  onDetectedSubtitle: (url: String, lang: String, label: String) -> Unit,
  onProgressUpdate: (Int) -> Unit,
  onStateChange: (title: String, url: String, loading: Boolean, progress: Int, canBack: Boolean, canFwd: Boolean) -> Unit,
  onPageFinished: (title: String, url: String) -> Unit,
  onPageNavigationReset: (url: String) -> Unit,
  onServerSwitched: (serverIdentity: String, pageUrl: String) -> Unit,
  onBuildUserScriptsJs: (pageUrl: String) -> String,
  onLongPressContext: (WebViewContextTarget) -> Unit,
  onDetectedMedia: (DetectedMediaItem, Boolean) -> Unit,
  onPageMediaTitle: (String, Boolean) -> Unit,
  onVideoMetadataFound: (String, String, Boolean) -> Unit,
  onRecordResource: (String) -> Unit,
  onDownloadRequest: (url: String, mime: String) -> Unit,
  onPopupNewTab: (String) -> Unit,
  onAskPopup: (sourceHost: String, targetUrl: String, isRedirect: Boolean) -> Unit,
  onLogBlockedPopup: (sourceHost: String, targetUrl: String, reason: String) -> Unit,
  onHideElementPicked: (selector: String) -> Unit,
  onRendererCrash: (didCrash: Boolean) -> Unit,
  onWebViewTouched: () -> Unit,
  onPullProgress: (Float) -> Unit,
  onPullRefresh: () -> Unit,
  onShowCustomVideo: (View, WebChromeClient.CustomViewCallback?) -> Unit,
  onHideCustomVideo: () -> Unit,
  onVideoAspectDetected: (Boolean) -> Unit,
  onSslErrorPrompt: (host: String, url: String, primaryError: Int, handler: SslErrorHandler) -> Unit = { _, _, _, h -> h.cancel() }
) {
  DisposableEffect(tabId, softwareLayerFallback) {
    webViewPool[tabId]?.onResume()
    onDispose {
      webViewPool[tabId]?.onPause()
    }
  }

  AndroidView(
    factory = { ctx ->
      val host = PullRefreshWebViewHost(ctx).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        visibility = if (isTabActive) View.VISIBLE else View.GONE
        this.pullToRefreshEnabled = pullToRefreshEnabled
        this.hideElementMode = hideElementMode
        this.isRefreshing = isPullRefreshing
        this.onWebViewTouched = onWebViewTouched
        this.onPullProgress = onPullProgress
        this.onPullRefresh = onPullRefresh
      }

      val existing = webViewPool[tabId]
      if (existing != null) {
        val desiredUa = if (desktopMode) DESKTOP_USER_AGENT else VideoExtractorEngine.DEFAULT_UA
        if (existing.settings.userAgentString != desiredUa) {
          existing.settings.userAgentString = desiredUa
        }
        (existing.tag as? WebViewThreadSafeState)?.let { holder ->
          holder.desktopMode = desktopMode
          holder.userAgent = desiredUa
          holder.adBlockEnabled = globalAdBlock
          holder.cosmeticEnabled = cosmeticEnabled
          holder.blockPopupAds = blockPopupAds
          holder.redirectProtection = redirectProtection
          holder.popupPolicy = popupPolicy
          holder.hideElementMode = hideElementMode
          holder.wasHideElementMode = hideElementMode
          holder.sendGpcSignal = sendGpcSignal
          holder.stripTrackingParams = stripTrackingParams
          holder.httpsFirst = httpsFirst
          holder.onShowCustomVideo = onShowCustomVideo
          holder.onHideCustomVideo = onHideCustomVideo
          holder.onVideoAspectDetected = onVideoAspectDetected
          holder.onLongPressContext = onLongPressContext
          holder.onBuildUserScriptsJs = onBuildUserScriptsJs
          holder.onPageNavigationReset = onPageNavigationReset
          holder.onServerSwitched = onServerSwitched
          holder.onProgressUpdate = onProgressUpdate
          holder.onPageMediaTitle = onPageMediaTitle
          holder.onVideoMetadataFound = onVideoMetadataFound
          holder.onDetectedSubtitle = onDetectedSubtitle
          holder.onAskPopup = onAskPopup
          holder.onSslErrorPrompt = onSslErrorPrompt
          if (holder.lastAppliedDarkPages != darkPages) {
            applyDarkPageSetting(existing.settings, darkPages)
            holder.lastAppliedDarkPages = darkPages
          }
        } ?: applyDarkPageSetting(existing.settings, darkPages)
        if (existing.settings.textZoom != textZoomPercent) {
          existing.settings.textZoom = textZoomPercent
        }
        val desiredLayer = if (softwareLayerFallback) View.LAYER_TYPE_SOFTWARE else View.LAYER_TYPE_NONE
        if (existing.layerType != desiredLayer) {
          existing.setLayerType(desiredLayer, null)
        }
        existing.overScrollMode =
          if (pullToRefreshEnabled) View.OVER_SCROLL_NEVER
          else View.OVER_SCROLL_IF_CONTENT_SCROLLS
        existing.onResume()
        onWebViewActivated()
        host.attachWebView(existing)
        val liveUrl = existing.url.orEmpty()
        val liveTitle = existing.title.orEmpty()
        val liveProg = existing.progress
        val canBack = existing.canGoBack()
        val canFwd = existing.canGoForward()
        existing.post {
          onStateChange(liveTitle, liveUrl, liveProg in 1..99, liveProg, canBack, canFwd)
        }
        return@AndroidView host
      }

      val holder = WebViewThreadSafeState(
        currentUrl = initialUrl,
        currentTitle = "",
        userAgent = if (desktopMode) DESKTOP_USER_AGENT else VideoExtractorEngine.DEFAULT_UA,
        desktopMode = desktopMode,
        adBlockEnabled = globalAdBlock,
        cosmeticEnabled = cosmeticEnabled,
        blockPopupAds = blockPopupAds,
        redirectProtection = redirectProtection,
        popupPolicy = popupPolicy,
        hideElementMode = hideElementMode,
        wasHideElementMode = hideElementMode,
        lastAppliedDarkPages = darkPages,
        sendGpcSignal = sendGpcSignal,
        stripTrackingParams = stripTrackingParams,
        httpsFirst = httpsFirst,
        onShowCustomVideo = onShowCustomVideo,
        onHideCustomVideo = onHideCustomVideo,
        onVideoAspectDetected = onVideoAspectDetected,
        onLongPressContext = onLongPressContext,
        onBuildUserScriptsJs = onBuildUserScriptsJs,
        onPageNavigationReset = onPageNavigationReset,
        onServerSwitched = onServerSwitched,
        onProgressUpdate = onProgressUpdate,
        onPageMediaTitle = onPageMediaTitle,
        onVideoMetadataFound = onVideoMetadataFound,
        onDetectedSubtitle = onDetectedSubtitle,
        onAskPopup = onAskPopup,
        onSslErrorPrompt = onSslErrorPrompt
      )

      val created = WebView(ctx).apply {
        tag = holder
        if (isIncognito && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
          runCatching { WebViewCompat.setProfile(this, INCOGNITO_PROFILE_NAME) }
        }
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        isFocusable = true
        isFocusableInTouchMode = true
        isVerticalScrollBarEnabled = true
        scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
        setLayerType(if (softwareLayerFallback) View.LAYER_TYPE_SOFTWARE else View.LAYER_TYPE_NONE, null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        }
        val cookieManager =
          if (isIncognito && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            runCatching { WebViewCompat.getProfile(this).cookieManager }.getOrElse { CookieManager.getInstance() }
          } else {
            CookieManager.getInstance()
          }
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(this, !isIncognito)
        overScrollMode =
          if (pullToRefreshEnabled) View.OVER_SCROLL_NEVER
          else View.OVER_SCROLL_IF_CONTENT_SCROLLS

        settings.apply {
          javaScriptEnabled = true
          domStorageEnabled = true
          databaseEnabled = !isIncognito
          cacheMode = if (isIncognito) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
          if (isIncognito) {
            @Suppress("DEPRECATION")
            runCatching { saveFormData = false }
          }
          allowFileAccess = true
          allowContentAccess = true
          useWideViewPort = true
          loadWithOverviewMode = true
          builtInZoomControls = true
          displayZoomControls = false
          textZoom = textZoomPercent
          mediaPlaybackRequiresUserGesture = false
          mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
          offscreenPreRaster = true
          setSupportMultipleWindows(true)
          javaScriptCanOpenWindowsAutomatically = holder.popupPolicy == "ALLOW" || holder.popupPolicy == "ASK"
          userAgentString = holder.userAgent
          applyDarkPageSetting(this, darkPages)
        }

        setOnTouchListener { v, ev ->
          when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
              holder.lastTouchXPx = ev.x
              holder.lastTouchYPx = ev.y
              holder.lastUserTouchMs = System.currentTimeMillis()
              val hitType = runCatching { (v as? WebView)?.hitTestResult?.type }.getOrNull()
                ?: WebView.HitTestResult.UNKNOWN_TYPE
              holder.lastTouchWasAnchor =
                hitType == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
                hitType == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE ||
                hitType == WebView.HitTestResult.ANCHOR_TYPE
            }
            MotionEvent.ACTION_MOVE -> {
              holder.lastTouchXPx = ev.x
              holder.lastTouchYPx = ev.y
            }
            MotionEvent.ACTION_UP -> {
              holder.lastUserTouchMs = System.currentTimeMillis()
            }
          }
          false
        }

        setOnLongClickListener { view ->
          val wv = view as? WebView ?: return@setOnLongClickListener false
          val hit = wv.hitTestResult
          val hitType = hit.type
          val hitExtra = hit.extra.orEmpty()
          val xPx = holder.lastTouchXPx
          val yPx = holder.lastTouchYPx
          val js =
            """
            (function(){
              try {
                var dpr = window.devicePixelRatio || 1;
                var el = document.elementFromPoint($xPx / dpr, $yPx / dpr);
                if (!el) return JSON.stringify({linkUrl:'',mediaUrl:'',kind:''});
                var a = el.closest ? el.closest('a[href]') : null;
                var img = el.tagName === 'IMG' ? el : (el.closest ? el.closest('img[src]') : null);
                var vid = el.tagName === 'VIDEO' ? el : (el.closest ? el.closest('video') : null);
                var aud = el.tagName === 'AUDIO' ? el : (el.closest ? el.closest('audio') : null);
                var mediaUrl = '';
                var kind = '';
                if (vid) { mediaUrl = vid.currentSrc || vid.src || ''; kind = 'VIDEO'; }
                else if (aud) { mediaUrl = aud.currentSrc || aud.src || ''; kind = 'AUDIO'; }
                else if (img) { mediaUrl = img.currentSrc || img.src || ''; kind = 'IMAGE'; }
                var linkUrl = a && a.href ? a.href : '';
                return JSON.stringify({linkUrl: linkUrl, mediaUrl: mediaUrl, kind: kind});
              } catch(e) {
                return JSON.stringify({linkUrl:'',mediaUrl:'',kind:''});
              }
            })();
            """.trimIndent()
          wv.evaluateJavascript(js) { rawJson ->
            val target = resolveWebViewContextTarget(hitType, hitExtra, rawJson)
            if (target != null) {
              wv.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
              wv.post { holder.onLongPressContext?.invoke(target) }
            }
          }
          hitType == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
            hitType == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE ||
            hitType == WebView.HitTestResult.IMAGE_TYPE
        }

        addJavascriptInterface(
          object {
            @JavascriptInterface
            fun onDomMediaFound(url: String, mime: String) {
              onDomMediaFound(url, mime, "")
            }

            @JavascriptInterface
            fun onDomMediaFound(url: String, mime: String, domTitle: String) {
              val candidate =
                MediaSniffer.classifyMediaCandidate(
                  url = url,
                  mimeType = mime,
                  contentLength = -1L,
                  referer = holder.currentUrl,
                  userAgent = holder.userAgent,
                  serverIdentity = holder.currentServerIdentity
                )
              if (candidate != null) post { onDetectedMedia(candidate, false) }
            }

            @JavascriptInterface
            fun onVideoMetadataFound(mediaUrl: String, title: String, isVideoSpecific: Boolean) {
              val cleaned = MediaSniffer.cleanDisplayMediaTitle(title, holder.currentUrl)
              if (cleaned.isBlank()) return
              val entry = MediaSniffer.VideoMetadataEntry(mediaUrl.trim(), cleaned, isVideoSpecific)
              synchronized(holder.videoMetadataEntries) {
                val dupIdx =
                  holder.videoMetadataEntries.indexOfFirst {
                    it.mediaUrl == entry.mediaUrl && it.title.equals(entry.title, ignoreCase = true)
                  }
                if (dupIdx >= 0) {
                  if (entry.isVideoSpecific && !holder.videoMetadataEntries[dupIdx].isVideoSpecific) {
                    holder.videoMetadataEntries[dupIdx] = entry
                  }
                } else {
                  if (holder.videoMetadataEntries.size >= 80) holder.videoMetadataEntries.removeAt(0)
                  holder.videoMetadataEntries.add(entry)
                }
              }
              post { holder.onVideoMetadataFound?.invoke(entry.mediaUrl, cleaned, isVideoSpecific) }
            }

            @JavascriptInterface
            fun onPageMediaTitle(title: String) {
              onPageMediaTitle(title, false)
            }

            @JavascriptInterface
            fun onPageMediaTitle(title: String, isVideoSpecific: Boolean) {
              val cleaned = MediaSniffer.cleanDisplayMediaTitle(title, holder.currentUrl)
              if (cleaned.isNotBlank()) {
                if (holder.hasVideoSpecificDomTitle && !isVideoSpecific) return
                holder.currentDomMediaTitle = cleaned
                if (isVideoSpecific) {
                  holder.hasVideoSpecificDomTitle = true
                }
                post { holder.onPageMediaTitle?.invoke(cleaned, isVideoSpecific) }
              }
            }

            @JavascriptInterface
            fun onServerSwitched(serverIdentity: String, pageUrl: String) {
              val cleanedId = serverIdentity.trim().ifBlank { "server_${System.currentTimeMillis()}" }
              holder.currentServerIdentity = cleanedId
              val targetUrl = pageUrl.ifBlank { holder.currentUrl }
              post { holder.onServerSwitched?.invoke(cleanedId, targetUrl) }
            }

            @JavascriptInterface
            fun onElementSelectorPicked(selector: String) {
              post { onHideElementPicked(selector) }
            }

            @JavascriptInterface
            fun onPopupBlocked(url: String) {
              val sourceHost = runCatching { Uri.parse(holder.currentUrl).host.orEmpty() }.getOrDefault("")
              app.adBlockEngine.recordPopupBlocked()
              post { onLogBlockedPopup(sourceHost, url, "Blocked script pop-up") }
            }

            @JavascriptInterface
            fun onDomSubtitleFound(url: String, lang: String, label: String) {
              post { holder.onDetectedSubtitle?.invoke(url, lang, label) }
            }

            @JavascriptInterface
            fun onVideoAspectDetected(isPortrait: Boolean) {
              post { holder.onVideoAspectDetected?.invoke(isPortrait) }
            }
          },
          "UdmBridge"
        )

        webViewClient =
          object : WebViewClient() {
            private fun injectPageShields(view: WebView?, url: String?) {
              if (view == null || url.isNullOrBlank()) return
              val host = runCatching { Uri.parse(url).host }.getOrNull()
              if (holder.adBlockEnabled && holder.cosmeticEnabled) {
                val cssScript = app.adBlockEngine.buildCosmeticCssScript(host)
                if (cssScript.isNotBlank()) view.evaluateJavascript(cssScript, null)
              }
              val shieldJs =
                app.adBlockEngine.buildPopupShieldScript(
                  pageHost = host,
                  blockPopupAds = holder.blockPopupAds,
                  globalPopupPolicy = holder.popupPolicy,
                  adBlockEnabled = holder.adBlockEnabled,
                  cosmeticEnabled = holder.cosmeticEnabled
                )
              if (shieldJs.isNotBlank()) view.evaluateJavascript(shieldJs, null)
              val gpcJs = app.adBlockEngine.buildGpcScript(holder.sendGpcSignal)
              if (gpcJs.isNotBlank()) view.evaluateJavascript(gpcJs, null)
              view.evaluateJavascript(SERVER_WATCHER_JS, null)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
              super.onPageStarted(view, url, favicon)
              if (!url.isNullOrBlank()) {
                val base = normalizeSessionPageBaseUrl(url)
                if (holder.lastSessionPageBaseUrl.isNotBlank() &&
                  !holder.lastSessionPageBaseUrl.equals(base, ignoreCase = true)
                ) {
                  holder.currentServerIdentity = "page"
                  holder.currentDomMediaTitle = ""
                  holder.hasVideoSpecificDomTitle = false
                  holder.videoMetadataEntries.clear()
                  holder.onPageNavigationReset?.invoke(url)
                }
                holder.lastSessionPageBaseUrl = base
                holder.lastReportedProgress = -1
                holder.currentUrl = url
                holder.userScriptsInjectedThisLoad = false
                holder.notifiedBlockedUrls.clear()
                holder.redirectedOnceUrls.clear()
                holder.sessionDetectedUrls.clear()
                holder.sessionResourceUrls.clear()
                injectPageShields(view, url)
              }
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
              super.onPageCommitVisible(view, url)
              injectPageShields(view, url ?: holder.currentUrl)
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
              val reqUrl = request?.url?.toString() ?: return null
              val pageUrl =
                if (request.isForMainFrame) reqUrl
                else request.requestHeaders["Referer"] ?: holder.currentUrl
              val acceptHeader = request.requestHeaders["Accept"]
              if (
                app.adBlockEngine.shouldBlockRequest(
                  requestUrl = reqUrl,
                  pageUrl = pageUrl,
                  globalAdBlockEnabled = holder.adBlockEnabled,
                  acceptHeader = acceptHeader,
                  isMainFrame = request.isForMainFrame
                )
              ) {
                if (
                  !request.isForMainFrame &&
                  holder.adBlockEnabled &&
                  holder.cosmeticEnabled &&
                  holder.notifiedBlockedUrls.size < 80 &&
                  holder.notifiedBlockedUrls.add(reqUrl)
                ) {
                  val quotedUrl = JSONObject.quote(reqUrl)
                  view?.post {
                    view.evaluateJavascript("window.__udmNotifyBlockedUrl&&window.__udmNotifyBlockedUrl($quotedUrl);", null)
                  }
                }
                return WebResourceResponse(
                  "text/plain",
                  "utf-8",
                  200,
                  "OK",
                  BLOCKED_NO_CACHE_HEADERS,
                  ByteArrayInputStream(ByteArray(0))
                )
              }
              val media =
                MediaSniffer.classifyMediaCandidate(
                  url = reqUrl,
                  mimeType = acceptHeader,
                  contentLength = -1L,
                  referer = pageUrl,
                  userAgent = holder.userAgent,
                  serverIdentity = holder.currentServerIdentity
                )
              if (media != null) {
                if (holder.sessionDetectedUrls.size < 64 && holder.sessionDetectedUrls.add(reqUrl)) {
                  view?.post { onDetectedMedia(media, false) }
                }
              } else if (shouldRecordNetworkResource(reqUrl) &&
                holder.sessionResourceUrls.size < 80 &&
                holder.sessionResourceUrls.add(reqUrl)
              ) {
                onRecordResource(reqUrl)
              }
              return null
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
              val u = request?.url?.toString() ?: return false
              if (u.startsWith("magnet:", true)) {
                onDownloadRequest(u, "application/x-bittorrent")
                return true
              }
              if (holder.allowedRedirectUrls.remove(u)) {
                return false
              }
              if (request.isRedirect) {
                holder.redirectHopCount += 1
                if (holder.currentUrl.startsWith("https://", true) && u.startsWith("http://", true)) {
                  runCatching { Uri.parse(u).host }.getOrNull()?.let { app.adBlockEngine.markHttpsFailed(it) }
                }
              } else {
                holder.redirectHopCount = 0
              }
              val sourceHost = runCatching { Uri.parse(holder.currentUrl).host.orEmpty() }.getOrDefault("")
              val hasRecentAnchorTouch =
                (System.currentTimeMillis() - holder.lastUserTouchMs) <= 800L && holder.lastTouchWasAnchor
              val effectiveGesture = request.hasGesture() || hasRecentAnchorTouch
              val decision =
                app.adBlockEngine.evaluateNavigation(
                  targetUrl = u,
                  currentPageUrl = holder.currentUrl,
                  blockPopupAds = holder.blockPopupAds,
                  redirectProtection = holder.redirectProtection,
                  globalPopupPolicy = holder.popupPolicy,
                  hasUserGesture = effectiveGesture,
                  isRedirect = request.isRedirect,
                  isForMainFrame = request.isForMainFrame,
                  isNewWindowRequest = false,
                  redirectHopCount = holder.redirectHopCount
                )
              when (decision.action) {
                NavigationAction.BLOCK_REDIRECT -> {
                  app.adBlockEngine.recordRedirectBlocked()
                  view?.post { onLogBlockedPopup(sourceHost, u, decision.reason) }
                  return true
                }
                NavigationAction.BLOCK_POPUP -> {
                  app.adBlockEngine.recordPopupBlocked()
                  view?.post { onLogBlockedPopup(sourceHost, u, decision.reason) }
                  return true
                }
                NavigationAction.ASK_POPUP -> {
                  view?.post { holder.onAskPopup?.invoke(sourceHost, u, false) }
                  return true
                }
                NavigationAction.ASK_REDIRECT -> {
                  view?.post { holder.onAskPopup?.invoke(sourceHost, u, true) }
                  return true
                }
                NavigationAction.ALLOW -> Unit
              }

              if (request.isForMainFrame && !request.isRedirect && u.startsWith("http", true)) {
                val binaryMime = guessBinaryDownloadMime(u)
                if (binaryMime != null) {
                  view?.post { onDownloadRequest(u, binaryMime) }
                  return true
                }
                var nextUrl =
                  if (holder.stripTrackingParams) app.adBlockEngine.stripTrackingParameters(u, enabled = true)
                  else u
                if (holder.httpsFirst && nextUrl.startsWith("http://", true)) {
                  val upgraded = app.adBlockEngine.upgradeHttpToHttpsIfEligible(nextUrl, httpsFirst = true)
                  if (!upgraded.equals(nextUrl, ignoreCase = true)) {
                    holder.upgradedFromHttpMap[upgraded] = nextUrl
                    nextUrl = upgraded
                  }
                }
                if (!nextUrl.equals(u, ignoreCase = true) && holder.redirectedOnceUrls.add(u)) {
                  val headers = app.adBlockEngine.gpcRequestHeaders(holder.sendGpcSignal)
                  view?.post {
                    if (headers.isNotEmpty()) view.loadUrl(nextUrl, headers)
                    else view.loadUrl(nextUrl)
                  }
                  return true
                }
              }
              return false
            }

            override fun onReceivedSslError(
              view: WebView?,
              handler: SslErrorHandler?,
              error: SslError?
            ) {
              val failingUrl = error?.url.orEmpty()
              val host = runCatching { Uri.parse(failingUrl).host }.getOrNull()
              val fallbackHttp = holder.upgradedFromHttpMap.remove(failingUrl)
              if (!fallbackHttp.isNullOrBlank() && view != null) {
                handler?.cancel()
                if (!host.isNullOrBlank()) {
                  app.adBlockEngine.markHttpsFailed(host)
                }
                val headers = app.adBlockEngine.gpcRequestHeaders(holder.sendGpcSignal)
                view.post {
                  if (headers.isNotEmpty()) view.loadUrl(fallbackHttp, headers)
                  else view.loadUrl(fallbackHttp)
                }
                return
              }
              if (!host.isNullOrBlank() && host in holder.sslProceedAllowedHosts) {
                handler?.proceed()
                return
              }
              val promptCb = holder.onSslErrorPrompt
              if (handler != null && view != null && promptCb != null) {
                val primaryErr = error?.primaryError ?: -1
                view.post { promptCb(host.orEmpty(), failingUrl, primaryErr, handler) }
              } else {
                handler?.cancel()
              }
            }

            override fun onReceivedError(
              view: WebView?,
              request: WebResourceRequest?,
              error: WebResourceError?
            ) {
              super.onReceivedError(view, request, error)
              if (request?.isForMainFrame != true) return
              val failingUrl = request.url?.toString().orEmpty()
              val host = runCatching { Uri.parse(failingUrl).host }.getOrNull()
              val fallbackHttp = holder.upgradedFromHttpMap.remove(failingUrl)
              if (!fallbackHttp.isNullOrBlank() && view != null) {
                if (!host.isNullOrBlank()) app.adBlockEngine.markHttpsFailed(host)
                val headers = app.adBlockEngine.gpcRequestHeaders(holder.sendGpcSignal)
                view.post {
                  if (headers.isNotEmpty()) view.loadUrl(fallbackHttp, headers)
                  else view.loadUrl(fallbackHttp)
                }
              }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
              super.onPageFinished(view, url)
              if (view == null || url == null) return
              holder.redirectHopCount = 0
              val pageTitle = view.title.orEmpty()
              holder.currentUrl = url
              holder.currentTitle = pageTitle
              injectPageShields(view, url)
              if (!holder.userScriptsInjectedThisLoad) {
                holder.userScriptsInjectedThisLoad = true
                val userJs = holder.onBuildUserScriptsJs?.invoke(url).orEmpty()
                if (userJs.isNotBlank()) view.evaluateJavascript(userJs, null)
              }
              view.evaluateJavascript(MEDIA_SCAN_JS, null)
              view.postDelayed({ view.evaluateJavascript(MEDIA_SCAN_JS, null) }, 1200L)
              if (!holder.restoredInitialScroll && (initialScrollX > 0 || initialScrollY > 0)) {
                holder.restoredInitialScroll = true
                view.post { view.scrollTo(initialScrollX, initialScrollY) }
              }
              val canBack = view.canGoBack()
              val canFwd = view.canGoForward()
              holder.lastSyncedTitle = pageTitle
              holder.lastSyncedUrl = url
              holder.lastSyncedLoading = false
              holder.lastSyncedCanBack = canBack
              holder.lastSyncedCanFwd = canFwd
              holder.onProgressUpdate?.invoke(100)
              onStateChange(pageTitle, url, false, 100, canBack, canFwd)
              onPageFinished(pageTitle, url)
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
              val crashed =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) detail?.didCrash() == true
                else true
              onRendererCrash(crashed)
              return true
            }
          }

        webChromeClient =
          object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView?, title: String?) {
              super.onReceivedTitle(view, title)
              holder.currentTitle = title.orEmpty()
            }

            override fun onProgressChanged(view: WebView?, newProgress: Int) {
              if (view != null) {
                if (newProgress >= 100 ||
                  newProgress <= 5 ||
                  kotlin.math.abs(newProgress - holder.lastReportedProgress) >= 8
                ) {
                  holder.lastReportedProgress = newProgress
                  holder.onProgressUpdate?.invoke(newProgress)
                }
                val curUrl = view.url.orEmpty()
                val curTitle = view.title.orEmpty()
                if (curUrl.isNotBlank()) holder.currentUrl = curUrl
                if (curTitle.isNotBlank()) holder.currentTitle = curTitle
                val isLoadingNow = newProgress < 100
                val canBack = view.canGoBack()
                val canFwd = view.canGoForward()
                if (curTitle != holder.lastSyncedTitle ||
                  curUrl != holder.lastSyncedUrl ||
                  isLoadingNow != holder.lastSyncedLoading ||
                  canBack != holder.lastSyncedCanBack ||
                  canFwd != holder.lastSyncedCanFwd
                ) {
                  holder.lastSyncedTitle = curTitle
                  holder.lastSyncedUrl = curUrl
                  holder.lastSyncedLoading = isLoadingNow
                  holder.lastSyncedCanBack = canBack
                  holder.lastSyncedCanFwd = canFwd
                  onStateChange(curTitle, curUrl, isLoadingNow, newProgress, canBack, canFwd)
                }
              }
            }

            override fun getDefaultVideoPoster(): Bitmap =
              Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
              if (view == null) {
                callback?.onCustomViewHidden()
                return
              }
              holder.onShowCustomVideo?.invoke(view, callback)
              this@apply.post {
                this@apply.evaluateJavascript(VIDEO_ASPECT_DETECT_JS, null)
              }
            }

            override fun onHideCustomView() {
              holder.onHideCustomVideo?.invoke()
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
              if (request == null) return
              val granted =
                request.resources.filter { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }.toTypedArray()
              if (granted.isNotEmpty()) {
                request.grant(granted)
              } else {
                request.deny()
              }
            }

            override fun onJsBeforeUnload(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
              if (holder.blockPopupAds) {
                result?.confirm()
                return true
              }
              return super.onJsBeforeUnload(view, url, message, result)
            }

            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
              val sourceHost = runCatching { Uri.parse(holder.currentUrl).host.orEmpty() }.getOrDefault("")
              val hasRecentAnchorTouch =
                (System.currentTimeMillis() - holder.lastUserTouchMs) <= 800L && holder.lastTouchWasAnchor
              val effectiveGesture = isUserGesture || hasRecentAnchorTouch
              val hit = view?.hitTestResult
              val hitType = hit?.type ?: WebView.HitTestResult.UNKNOWN_TYPE
              val href =
                if (hitType == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
                  hitType == WebView.HitTestResult.ANCHOR_TYPE
                ) {
                  hit?.extra
                } else {
                  null
                }
              if (!href.isNullOrBlank()) {
                val decision =
                  app.adBlockEngine.evaluateNavigation(
                    targetUrl = href,
                    currentPageUrl = holder.currentUrl,
                    blockPopupAds = holder.blockPopupAds,
                    redirectProtection = holder.redirectProtection,
                    globalPopupPolicy = holder.popupPolicy,
                    hasUserGesture = effectiveGesture,
                    isRedirect = false,
                    isForMainFrame = true,
                    isNewWindowRequest = true
                  )
                when (decision.action) {
                  NavigationAction.ALLOW -> onPopupNewTab(href)
                  NavigationAction.ASK_POPUP -> holder.onAskPopup?.invoke(sourceHost, href, false)
                  NavigationAction.ASK_REDIRECT -> holder.onAskPopup?.invoke(sourceHost, href, true)
                  NavigationAction.BLOCK_POPUP -> {
                    app.adBlockEngine.recordPopupBlocked()
                    onLogBlockedPopup(sourceHost, href, decision.reason)
                  }
                  NavigationAction.BLOCK_REDIRECT -> {
                    app.adBlockEngine.recordRedirectBlocked()
                    onLogBlockedPopup(sourceHost, href, decision.reason)
                  }
                }
                return false
              }

              val transport = resultMsg?.obj as? WebView.WebViewTransport
              if (transport != null && view != null) {
                val probe = WebView(view.context)
                var resolved = false
                fun handleTarget(target: String) {
                  if (resolved) return
                  resolved = true
                  val decision =
                    app.adBlockEngine.evaluateNavigation(
                      targetUrl = target,
                      currentPageUrl = holder.currentUrl,
                      blockPopupAds = holder.blockPopupAds,
                      redirectProtection = holder.redirectProtection,
                      globalPopupPolicy = holder.popupPolicy,
                      hasUserGesture = effectiveGesture,
                      isRedirect = false,
                      isForMainFrame = true,
                      isNewWindowRequest = true
                    )
                  when (decision.action) {
                    NavigationAction.ALLOW -> onPopupNewTab(target)
                    NavigationAction.ASK_POPUP -> holder.onAskPopup?.invoke(sourceHost, target, false)
                    NavigationAction.ASK_REDIRECT -> holder.onAskPopup?.invoke(sourceHost, target, true)
                    NavigationAction.BLOCK_POPUP -> {
                      app.adBlockEngine.recordPopupBlocked()
                      onLogBlockedPopup(sourceHost, target, decision.reason)
                    }
                    NavigationAction.BLOCK_REDIRECT -> {
                      app.adBlockEngine.recordRedirectBlocked()
                      onLogBlockedPopup(sourceHost, target, decision.reason)
                    }
                  }
                  probe.post { runCatching { probe.destroy() } }
                }
                probe.webViewClient =
                  object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                      req?.url?.toString()?.let { handleTarget(it) }
                      return true
                    }

                    override fun onPageStarted(v: WebView?, url: String?, favicon: Bitmap?) {
                      if (!url.isNullOrBlank()) handleTarget(url)
                      v?.stopLoading()
                    }
                  }
                transport.webView = probe
                resultMsg.sendToTarget()
                return true
              }

              app.adBlockEngine.recordPopupBlocked()
              onLogBlockedPopup(sourceHost, "window.open()", "Blocked script pop-up window")
              return false
            }
          }

        setDownloadListener(
          DownloadListener { url, _, _, mimetype, _ ->
            onDownloadRequest(url, mimetype ?: "application/octet-stream")
          }
        )

        webViewPool[tabId] = this
        onWebViewActivated()
        val headers = app.adBlockEngine.gpcRequestHeaders(holder.sendGpcSignal)
        if (headers.isNotEmpty()) loadUrl(initialUrl, headers) else loadUrl(initialUrl)
      }
      host.attachWebView(created)
      host
    },
    update = { host ->
      val desiredVis = if (isTabActive) View.VISIBLE else View.GONE
      if (host.visibility != desiredVis) {
        host.visibility = desiredVis
      }
      host.pullToRefreshEnabled = pullToRefreshEnabled
      host.hideElementMode = hideElementMode
      host.isRefreshing = isPullRefreshing
      host.onWebViewTouched = onWebViewTouched
      host.onPullProgress = onPullProgress
      host.onPullRefresh = onPullRefresh
      val wv = host.webView ?: return@AndroidView
      if (wv.settings.textZoom != textZoomPercent) {
        wv.settings.textZoom = textZoomPercent
        wv.requestLayout()
      }
      val desiredJsPopup = popupPolicy == "ALLOW" || popupPolicy == "ASK"
      if (wv.settings.javaScriptCanOpenWindowsAutomatically != desiredJsPopup) {
        wv.settings.javaScriptCanOpenWindowsAutomatically = desiredJsPopup
      }
      val desiredOverScroll =
        if (pullToRefreshEnabled) View.OVER_SCROLL_NEVER
        else View.OVER_SCROLL_IF_CONTENT_SCROLLS
      if (wv.overScrollMode != desiredOverScroll) {
        wv.overScrollMode = desiredOverScroll
      }
      val desiredLayer = if (softwareLayerFallback) View.LAYER_TYPE_SOFTWARE else View.LAYER_TYPE_NONE
      if (wv.layerType != desiredLayer) {
        wv.setLayerType(desiredLayer, null)
      }
      val holder = wv.tag as? WebViewThreadSafeState
      if (holder != null) {
        if (holder.desktopMode != desktopMode) {
          val desiredUa = if (desktopMode) DESKTOP_USER_AGENT else VideoExtractorEngine.DEFAULT_UA
          if (wv.settings.userAgentString != desiredUa) {
            wv.settings.userAgentString = desiredUa
          }
          holder.desktopMode = desktopMode
          holder.userAgent = desiredUa
        } else {
          holder.userAgent = wv.settings.userAgentString
        }
        if (holder.lastAppliedDarkPages != darkPages) {
          applyDarkPageSetting(wv.settings, darkPages)
          holder.lastAppliedDarkPages = darkPages
        }
        holder.adBlockEnabled = globalAdBlock
        holder.cosmeticEnabled = cosmeticEnabled
        holder.blockPopupAds = blockPopupAds
        holder.redirectProtection = redirectProtection
        holder.popupPolicy = popupPolicy
        val enteredHideMode = hideElementMode && !holder.wasHideElementMode
        holder.hideElementMode = hideElementMode
        holder.wasHideElementMode = hideElementMode
        holder.sendGpcSignal = sendGpcSignal
        holder.stripTrackingParams = stripTrackingParams
        holder.httpsFirst = httpsFirst
        holder.onShowCustomVideo = onShowCustomVideo
        holder.onHideCustomVideo = onHideCustomVideo
        holder.onVideoAspectDetected = onVideoAspectDetected
        holder.onLongPressContext = onLongPressContext
        holder.onBuildUserScriptsJs = onBuildUserScriptsJs
        holder.onPageNavigationReset = onPageNavigationReset
        holder.onServerSwitched = onServerSwitched
        holder.onProgressUpdate = onProgressUpdate
        holder.onPageMediaTitle = onPageMediaTitle
        holder.onVideoMetadataFound = onVideoMetadataFound
        holder.onDetectedSubtitle = onDetectedSubtitle
        holder.onAskPopup = onAskPopup
        holder.onSslErrorPrompt = onSslErrorPrompt
        if (enteredHideMode) {
          wv.evaluateJavascript(HIDE_PICKER_JS, null)
        }
      } else {
        applyDarkPageSetting(wv.settings, darkPages)
        if (hideElementMode) {
          wv.evaluateJavascript(HIDE_PICKER_JS, null)
        }
      }
    },
    modifier = Modifier.fillMaxSize()
  )
}

internal class WebViewThreadSafeState(
  @Volatile var currentUrl: String,
  @Volatile var currentTitle: String,
  @Volatile var userAgent: String,
  @Volatile var desktopMode: Boolean = false,
  @Volatile var adBlockEnabled: Boolean,
  @Volatile var cosmeticEnabled: Boolean,
  @Volatile var blockPopupAds: Boolean,
  @Volatile var redirectProtection: Boolean,
  @Volatile var popupPolicy: String,
  @Volatile var redirectHopCount: Int = 0,
  @Volatile var hideElementMode: Boolean = false,
  @Volatile var wasHideElementMode: Boolean = false,
  @Volatile var lastAppliedDarkPages: Boolean? = null,
  @Volatile var lastReportedProgress: Int = -1,
  @Volatile var sendGpcSignal: Boolean = true,
  @Volatile var stripTrackingParams: Boolean = true,
  @Volatile var httpsFirst: Boolean = true,
  @Volatile var lastSessionPageBaseUrl: String = "",
  @Volatile var currentServerIdentity: String = "default",
  @Volatile var userScriptsInjectedThisLoad: Boolean = false,
  @Volatile var lastTouchXPx: Float = 0f,
  @Volatile var lastTouchYPx: Float = 0f,
  @Volatile var lastUserTouchMs: Long = 0L,
  @Volatile var lastTouchWasAnchor: Boolean = false,
  @Volatile var lastSyncedUrl: String = "",
  @Volatile var lastSyncedTitle: String = "",
  @Volatile var lastSyncedLoading: Boolean = false,
  @Volatile var lastSyncedCanBack: Boolean = false,
  @Volatile var lastSyncedCanFwd: Boolean = false,
  val notifiedBlockedUrls: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>()),
  val redirectedOnceUrls: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>()),
  val allowedRedirectUrls: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>()),
  val sslProceedAllowedHosts: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>()),
  val sessionDetectedUrls: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>()),
  val sessionResourceUrls: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>()),
  val upgradedFromHttpMap: ConcurrentHashMap<String, String> = ConcurrentHashMap(),
  val videoMetadataEntries: MutableList<MediaSniffer.VideoMetadataEntry> = Collections.synchronizedList(mutableListOf()),
  @Volatile var onShowCustomVideo: ((View, WebChromeClient.CustomViewCallback?) -> Unit)? = null,
  @Volatile var onHideCustomVideo: (() -> Unit)? = null,
  @Volatile var onVideoAspectDetected: ((Boolean) -> Unit)? = null,
  @Volatile var onLongPressContext: ((WebViewContextTarget) -> Unit)? = null,
  @Volatile var onBuildUserScriptsJs: ((String) -> String)? = null,
  @Volatile var onPageNavigationReset: ((String) -> Unit)? = null,
  @Volatile var onServerSwitched: ((String, String) -> Unit)? = null,
  @Volatile var onProgressUpdate: ((Int) -> Unit)? = null,
  @Volatile var onPageMediaTitle: ((String, Boolean) -> Unit)? = null,
  @Volatile var onVideoMetadataFound: ((String, String, Boolean) -> Unit)? = null,
  @Volatile var onDetectedSubtitle: ((String, String, String) -> Unit)? = null,
  @Volatile var onAskPopup: ((String, String, Boolean) -> Unit)? = null,
  @Volatile var onSslErrorPrompt: ((String, String, Int, SslErrorHandler) -> Unit)? = null,
  @Volatile var restoredInitialScroll: Boolean = false,
  @Volatile var currentDomMediaTitle: String = "",
  @Volatile var hasVideoSpecificDomTitle: Boolean = false
)

fun allowSslHostOnWebView(webView: WebView?, host: String) {
  if (host.isBlank()) return
  (webView?.tag as? WebViewThreadSafeState)?.sslProceedAllowedHosts?.add(host)
}

fun allowOneShotRedirectOnWebView(webView: WebView?, url: String) {
  if (url.isBlank()) return
  (webView?.tag as? WebViewThreadSafeState)?.allowedRedirectUrls?.add(url)
}
