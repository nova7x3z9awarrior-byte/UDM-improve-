package com.example.ui.browser

import android.os.Build
import android.webkit.WebSettings
import android.webkit.WebView
import org.json.JSONObject

internal val BLOCKED_NO_CACHE_HEADERS = mapOf(
  "Cache-Control" to "no-store, no-cache, must-revalidate, max-age=0",
  "Pragma" to "no-cache",
  "Expires" to "0"
)

internal val MEDIA_SCAN_JS = """
  (function() {
    try {
      var nodes = document.querySelectorAll('video, audio, source');
      for (var i = 0; i < nodes.length; i++) {
        var node = nodes[i];
        var src = node.currentSrc || node.src;
        var type = node.type || (node.tagName === 'AUDIO' ? 'audio/mpeg' : 'video/mp4');
        if (src && src.indexOf('http') === 0) {
          window.UdmBridge.onDomMediaFound(src, type, '');
        }
      }
      var tracks = document.querySelectorAll('track[src]');
      for (var t = 0; t < tracks.length; t++) {
        var tr = tracks[t];
        var tsrc = tr.src || tr.getAttribute('src') || '';
        if (tsrc && tsrc.indexOf('http') === 0 && window.UdmBridge && window.UdmBridge.onDomSubtitleFound) {
          window.UdmBridge.onDomSubtitleFound(tsrc, tr.srclang || '', tr.label || '');
        }
      }
      var imgs = document.querySelectorAll('img[src]');
      for (var j = 0; j < imgs.length && j < 40; j++) {
        var im = imgs[j];
        var isrc = im.currentSrc || im.src;
        if (isrc && isrc.indexOf('http') === 0 && (im.naturalWidth >= 140 || im.naturalHeight >= 140 || (im.width >= 140 && im.height >= 140))) {
          window.UdmBridge.onDomMediaFound(isrc, 'image/jpeg', '');
        }
      }
      if (!window.__udmPlayMediaHookInstalled) {
        window.__udmPlayMediaHookInstalled = true;
        document.addEventListener('play', function(ev) {
          try {
            var target = ev.target;
            if (target && (target.tagName === 'VIDEO' || target.tagName === 'AUDIO')) {
              var psrc = target.currentSrc || target.src;
              var ptype = target.type || (target.tagName === 'AUDIO' ? 'audio/mpeg' : 'video/mp4');
              if (psrc && psrc.indexOf('http') === 0) {
                window.UdmBridge.onDomMediaFound(psrc, ptype, '');
              }
              var subTracks = target.querySelectorAll ? target.querySelectorAll('track[src]') : [];
              for (var st = 0; st < subTracks.length; st++) {
                var subEl = subTracks[st];
                var ssrc = subEl.src || subEl.getAttribute('src') || '';
                if (ssrc && ssrc.indexOf('http') === 0 && window.UdmBridge && window.UdmBridge.onDomSubtitleFound) {
                  window.UdmBridge.onDomSubtitleFound(ssrc, subEl.srclang || '', subEl.label || '');
                }
              }
            }
          } catch(e) {}
        }, true);
      }
    } catch(e) {}
  })();
""".trimIndent()

internal val SERVER_WATCHER_JS = """
  (function() {
    if (window.__udmServerWatcherInstalled) return;
    window.__udmServerWatcherInstalled = true;
    try {
      document.addEventListener('click', function(ev) {
        var el = ev.target && ev.target.closest ? ev.target.closest('[data-server],[data-server-id],[data-embed],[data-source],[data-src],.server-item,.server-btn,.server,.mirror,[aria-label*="Server" i],button,a') : null;
        if (!el) return;
        var idAttr = el.getAttribute('data-server-id') || el.getAttribute('data-server') || el.getAttribute('data-embed') || el.getAttribute('data-source') || '';
        var text = (el.innerText || el.getAttribute('aria-label') || '').trim();
        var looksLikeServer = idAttr.length > 0 || el.matches('.server-item,.server-btn,.server,.mirror') || /\b(server|mirror|source|stream|hd|fhd)\s*\d*\b/i.test(text);
        if (looksLikeServer && text.length <= 60) {
          var serverId = (idAttr || text || 'server').slice(0, 48);
          if (window.__udmLastServerId !== serverId) {
            window.__udmLastServerId = serverId;
            window.UdmBridge && window.UdmBridge.onServerSwitched(serverId, location.href);
          }
        }
      }, true);
    } catch(e) {}
  })();
""".trimIndent()

internal val VIDEO_ASPECT_DETECT_JS = """
  (function() {
    try {
      var fs = document.fullscreenElement || document.webkitFullscreenElement;
      var v = null;
      if (fs) {
        v = fs.tagName === 'VIDEO' ? fs : (fs.querySelector ? fs.querySelector('video') : null);
      }
      if (!v) {
        var vids = document.querySelectorAll('video');
        var bestScore = -1;
        for (var i = 0; i < vids.length; i++) {
          var cand = vids[i];
          var score = (!cand.paused ? 1000000 : 0) + ((cand.videoWidth || 0) * (cand.videoHeight || 0));
          if (score > bestScore) {
            bestScore = score;
            v = cand;
          }
        }
      }
      if (!v) return;
      var report = function() {
        if (v.videoWidth > 0 && v.videoHeight > 0 && window.UdmBridge && window.UdmBridge.onVideoAspectDetected) {
          window.UdmBridge.onVideoAspectDetected(v.videoHeight > v.videoWidth);
        }
      };
      report();
      if (!(v.videoWidth > 0 && v.videoHeight > 0)) {
        v.addEventListener('loadedmetadata', report, { once: true });
        v.addEventListener('resize', report, { once: true });
      }
    } catch(e) {}
  })();
""".trimIndent()

internal val HIDE_PICKER_JS = """
  (function() {
    if (window.__udmPickerInstalled) return;
    window.__udmPickerInstalled = true;
    document.addEventListener('click', function(ev) {
      var el = ev.target;
      if (!el || el === document.body || el === document.documentElement) return;
      ev.preventDefault();
      ev.stopPropagation();
      el.style.setProperty('display', 'none', 'important');
      var sel = el.id ? ('#' + el.id) : (el.className && typeof el.className === 'string' ? ('.' + el.className.trim().split(/\s+/)[0]) : el.tagName.toLowerCase());
      window.UdmBridge.onElementSelectorPicked(sel);
    }, true);
  })();
""".trimIndent()

internal fun resolveWebViewContextTarget(
  hitType: Int,
  hitExtra: String,
  rawJson: String?
): WebViewContextTarget? {
  val parsed =
    runCatching {
      val trimmed = rawJson?.trim().orEmpty()
      if (trimmed.isBlank() || trimmed == "null") null
      else {
        val unquoted =
          if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            JSONObject("{\"v\":$trimmed}").getString("v")
          } else {
            trimmed
          }
        JSONObject(unquoted)
      }
    }.getOrNull()

  val jsLink = parsed?.optString("linkUrl").orEmpty().trim()
  val jsMedia = parsed?.optString("mediaUrl").orEmpty().trim()
  val jsKind = parsed?.optString("kind").orEmpty().trim().uppercase()

  val resolvedLink =
    jsLink.ifBlank {
      if (hitType == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
        hitType == WebView.HitTestResult.ANCHOR_TYPE
      ) hitExtra else ""
    }
  val resolvedMedia =
    jsMedia.ifBlank {
      if (hitType == WebView.HitTestResult.IMAGE_TYPE ||
        hitType == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
      ) hitExtra else ""
    }

  return when {
    jsKind == "VIDEO" && resolvedMedia.isNotBlank() ->
      WebViewContextTarget(type = ContextTargetType.VIDEO, linkUrl = resolvedLink, mediaUrl = resolvedMedia)
    jsKind == "AUDIO" && resolvedMedia.isNotBlank() ->
      WebViewContextTarget(type = ContextTargetType.AUDIO, linkUrl = resolvedLink, mediaUrl = resolvedMedia)
    resolvedLink.isNotBlank() && resolvedMedia.isNotBlank() ->
      WebViewContextTarget(type = ContextTargetType.LINK_IMAGE, linkUrl = resolvedLink, mediaUrl = resolvedMedia)
    resolvedLink.isNotBlank() ->
      WebViewContextTarget(type = ContextTargetType.LINK, linkUrl = resolvedLink)
    resolvedMedia.isNotBlank() ->
      WebViewContextTarget(type = ContextTargetType.IMAGE, mediaUrl = resolvedMedia)
    else -> null
  }
}

internal fun applyDarkPageSetting(ws: WebSettings, dark: Boolean) {
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    if (ws.isAlgorithmicDarkeningAllowed != dark) {
      ws.isAlgorithmicDarkeningAllowed = dark
    }
  } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
    @Suppress("DEPRECATION")
    val desired = if (dark) WebSettings.FORCE_DARK_ON else WebSettings.FORCE_DARK_OFF
    @Suppress("DEPRECATION")
    if (ws.forceDark != desired) {
      ws.forceDark = desired
    }
  }
}

internal fun shouldRecordNetworkResource(url: String): Boolean {
  if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return false
  val lower = url.substringBefore('?').substringBefore('#').lowercase()
  val noisyExts = listOf(".css", ".woff", ".woff2", ".ttf", ".otf", ".svg", ".ico", ".png", ".jpg", ".jpeg", ".gif", ".webp")
  return noisyExts.none { lower.endsWith(it) }
}
