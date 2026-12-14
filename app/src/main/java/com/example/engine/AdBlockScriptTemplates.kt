package com.example.engine

internal object AdBlockScriptTemplates {

  fun buildGpcScript(): String =
    """
      (function() {
        try {
          if (typeof Navigator !== 'undefined' && Navigator.prototype) {
            Object.defineProperty(Navigator.prototype, 'globalPrivacyControl', {
              get: function() { return true; },
              configurable: true
            });
          }
          if (window.navigator) {
            Object.defineProperty(window.navigator, 'globalPrivacyControl', {
              get: function() { return true; },
              configurable: true
            });
          }
        } catch(e) {}
      })();
    """.trimIndent()

  fun buildCosmeticCssInjector(cssSignature: String, escapedCss: String): String =
    """
      (function() {
        try {
          var sig = '$cssSignature';
          var applyStyle = function() {
            var root = document.head || document.documentElement;
            if (!root) return false;
            var id = 'udm-cosmetic-style';
            var existing = document.getElementById(id);
            if (existing && existing.getAttribute('data-udm-sig') === sig) return true;
            var style = existing || document.createElement('style');
            style.id = id;
            style.setAttribute('data-udm-sig', sig);
            style.textContent = '$escapedCss';
            if (!existing) root.appendChild(style);
            return true;
          };
          if (!applyStyle()) {
            document.addEventListener('DOMContentLoaded', applyStyle, { once: true });
          }
        } catch(e) {}
      })();
    """.trimIndent()

  fun buildCombinedShieldJs(
    popupGuardEnabled: Boolean,
    layoutCollapseEnabled: Boolean,
    proceduralRulesJson: String
  ): String =
    """
      (function installUdmShield(doc, win) {
        try {
          doc = doc || document;
          win = win || window;
          if (!doc || !win) return;

          win.__udmShieldCfg = {
            popupGuard: ${if (popupGuardEnabled) "true" else "false"},
            layoutCollapse: ${if (layoutCollapseEnabled) "true" else "false"},
            procedural: $proceduralRulesJson
          };

          if (win.__udmShieldInstalled) {
            if (win.__udmEnsurePopupHooks) win.__udmEnsurePopupHooks();
            if (win.__udmScheduleCollapse) win.__udmScheduleCollapse(null, true);
            return;
          }

          var adPattern = /(popunder|popads|popcash|propeller|onclk|adsterra|admaven|magsrv|realsrv|exoclick|exosrv|tsyndicate|clickadu|monetag|doubleclick|googlesyndication|googleadservices|adnxs|taboola|outbrain|mgid|criteo|pubmatic|rubicon|openx|adspyglass|wpadmngr|dolohen|galaksion|hilltopads|bidgear|trafficstars|clickaine|popmyads|juicyads|getadmiral|imasdk|ima3\.js|afu\.php|apu\.php|afr\.php|zoneid=|clickid=|click_id=|subid=|aff_id=|offer_id=|\/pagead\/|\/adserver|\/adframe|\/pop\.js|\/pu\.js|\/pop\.php|\/vast|\/vpaid|\/preroll|\/midroll|\/postroll)/i;
          var adTokenRe = /(^|[-_\s])(ad|ads|advert|advertisement|adslot|ad-slot|ad-box|ad-unit|ad-wrap|ad-wrapper|ad-banner|banner-ad|ad-container|ad-placeholder|adsbygoogle|gpt-ad|taboola|outbrain|mgid|sponsored-ad|promo-ad|sticky-ad|floating-ad|popunder|preroll|midroll|ima-ad|vast-ad|anti-adblock|adb-modal|adb-overlay)([-_\s]|${'$'})/i;
          var authPayRe = /(login|signin|sign-in|oauth|checkout|payment|stripe|paypal|billing|card-number|password|recaptcha)/i;
          var adTextLabelRe = /^(advertisement|sponsored|sponsored content|promoted|ad|ads|publicidad|anzeige)${'$'}/i;
          var iabAdSizes = {
            '300x250':1, '300x600':1, '728x90':1, '320x50':1, '320x100':1,
            '160x600':1, '970x90':1, '970x250':1, '250x250':1, '468x60':1, '336x280':1
          };

          var blockedUrlSet = {};
          var blockedHostSet = {};
          var evaluatedSet = (typeof WeakSet !== 'undefined') ? new WeakSet() : null;
          var pendingNodes = [];
          var fullPassQueued = false;
          var collapseTimer = null;
          var rafPending = false;
          var docObserver = null;

          win.__udmNotifyBlockedUrl = function(rawUrl) {
            try {
              if (!rawUrl) return;
              var s = String(rawUrl);
              blockedUrlSet[s] = 1;
              blockedUrlSet[s.split('#')[0]] = 1;
              try {
                var parsed = new URL(s);
                blockedHostSet[parsed.hostname.toLowerCase()] = 1;
              } catch(e) {}
              if (win.__udmShieldCfg && win.__udmShieldCfg.layoutCollapse) {
                scheduleNodeBatchCollapse(null, true);
              }
            } catch(e) {}
          };

          function notifyBlocked(url) {
            try {
              if (window.UdmBridge && window.UdmBridge.onPopupBlocked) {
                window.UdmBridge.onPopupBlocked(String(url || ''));
              }
            } catch(e) {}
          }

          function isUrlMarkedBlocked(src) {
            if (!src) return false;
            var s = String(src);
            if (blockedUrlSet[s] || blockedUrlSet[s.split('#')[0]]) return true;
            if (adPattern.test(s)) return true;
            try {
              var h = new URL(s, win.location ? win.location.href : undefined).hostname.toLowerCase();
              if (blockedHostSet[h]) return true;
            } catch(e) {}
            return false;
          }

          function isExternalUrl(url) {
            if (!url || url.indexOf('http') !== 0) return false;
            try {
              var host = new URL(url).hostname.toLowerCase();
              var cur = (win.location && win.location.hostname || '').toLowerCase();
              return host && cur && host !== cur && !host.endsWith('.' + cur) && !cur.endsWith('.' + host);
            } catch(e) { return false; }
          }

          function isLegitPlayerControl(el) {
            if (!el || el.nodeType !== 1) return false;
            var tag = el.tagName;
            if (tag === 'VIDEO' || tag === 'AUDIO' || tag === 'INPUT' || tag === 'FORM') return true;
            if (tag === 'A') return false;
            if (tag === 'BUTTON' || (el.getAttribute && el.getAttribute('role') === 'button')) {
              var cls = (el.className && typeof el.className === 'string') ? el.className.toLowerCase() : '';
              if (cls.indexOf('ad-') !== -1 || cls.indexOf('pop') !== -1 || cls.indexOf('close-ad') !== -1 || cls.indexOf('ima-') !== -1) return false;
              return true;
            }
            if (el.closest && el.closest('button, .vjs-control-bar, .vjs-big-play-button, .vjs-play-control, .vjs-fullscreen-control, .jw-controls, .jw-icon, .plyr__controls, .plyr__control, .ytp-button, .ytp-chrome-bottom, .shaka-controls-container, .dplayer-controller, .art-controls')) {
              return true;
            }
            if (el.querySelector && el.querySelector('video, audio')) return true;
            return false;
          }

          function hasProtectedContent(el) {
            if (!el || el.nodeType !== 1) return true;
            var tag = el.tagName;
            if (tag === 'HTML' || tag === 'BODY' || tag === 'MAIN' || tag === 'NAV' ||
                tag === 'FORM' || tag === 'VIDEO' || tag === 'AUDIO' || tag === 'INPUT' ||
                tag === 'TEXTAREA' || tag === 'SELECT') {
              return true;
            }
            var role = (el.getAttribute && el.getAttribute('role')) || '';
            if (role === 'navigation' || role === 'main') return true;
            var elIdLower = (el.id || '').toLowerCase();
            if (elIdLower === 'app' || elIdLower === 'root' || elIdLower === '__next' ||
                elIdLower === 'main' || elIdLower === 'content' || elIdLower === 'page') {
              return true;
            }
            var clsId = ((typeof el.className === 'string' ? el.className : '') + ' ' + (el.id || '')).toLowerCase();
            if (authPayRe.test(clsId) && !adTokenRe.test(clsId)) return true;

            if (el.querySelector) {
              if (el.querySelector('video, audio, form, input[type="password"], nav, .video-js, .jwplayer, .plyr, #movie_player, .html5-video-player, .shaka-video-container, .dplayer, .artplayer-app')) {
                return true;
              }
              var iframes = el.querySelectorAll('iframe');
              for (var i = 0; i < iframes.length; i++) {
                var ifr = iframes[i];
                if (ifr.getAttribute('data-udm-collapsed') === '1') continue;
                var isrc = (ifr.getAttribute('src') || ifr.getAttribute('data-src') || ifr.src || '').toLowerCase();
                var allowAttr = (ifr.getAttribute('allow') || '').toLowerCase();
                var hasVideoAttr = ifr.hasAttribute('allowfullscreen') ||
                  allowAttr.indexOf('autoplay') !== -1 ||
                  allowAttr.indexOf('encrypted-media') !== -1 ||
                  allowAttr.indexOf('picture-in-picture') !== -1;
                var looksLikePlayer = isrc.indexOf('youtube.com/embed') !== -1 || isrc.indexOf('vimeo.com') !== -1 ||
                  isrc.indexOf('dailymotion') !== -1 || isrc.indexOf('player') !== -1 ||
                  isrc.indexOf('/embed') !== -1 || isrc.indexOf('video') !== -1 ||
                  isrc.indexOf('stream') !== -1 || isrc.indexOf('stripe') !== -1 || isrc.indexOf('captcha') !== -1;
                var rIf = ifr.getBoundingClientRect ? ifr.getBoundingClientRect() : null;
                var sizeIf = rIf ? (Math.round(rIf.width) + 'x' + Math.round(rIf.height)) : '';
                var largeNonAdFrame = rIf && rIf.width >= 240 && rIf.height >= 135 && !iabAdSizes[sizeIf];
                if (isrc && !isUrlMarkedBlocked(isrc) && isrc !== 'about:blank' && (hasVideoAttr || looksLikePlayer || largeNonAdFrame)) {
                  return true;
                }
              }
            }

            var txt = (el.textContent || '').trim();
            if (txt.length > 48 && !adTextLabelRe.test(txt)) {
              if (el.getAttribute && el.getAttribute('data-udm-antiadb') === '1') return false;
              return true;
            }
            return false;
          }

          function isElementCollapsedOrEmpty(node) {
            if (!node) return true;
            if (node.nodeType === 3) {
              var t = (node.textContent || '').trim();
              return t.length === 0 || adTextLabelRe.test(t);
            }
            if (node.nodeType !== 1) return true;
            var tag = node.tagName;
            if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'NOSCRIPT' || tag === 'LINK' || tag === 'META') return true;
            if (node.getAttribute && node.getAttribute('data-udm-collapsed') === '1') return true;
            var st = win.getComputedStyle ? win.getComputedStyle(node) : null;
            if (st && (st.display === 'none' || st.visibility === 'hidden')) return true;
            if (node.offsetWidth === 0 && node.offsetHeight === 0 && !node.querySelector('video, audio, input, form')) {
              return true;
            }
            var t2 = (node.textContent || '').trim();
            if (t2.length > 0 && adTextLabelRe.test(t2) && !node.querySelector('img:not([data-udm-collapsed]), video, iframe:not([data-udm-collapsed])')) {
              return true;
            }
            return false;
          }

          function hasDirectMeaningfulText(el) {
            for (var c = el.firstChild; c; c = c.nextSibling) {
              if (c.nodeType === 3) {
                var txt = (c.textContent || '').trim();
                if (txt.length > 0 && !adTextLabelRe.test(txt)) return true;
              }
            }
            return false;
          }

          function collapseNode(el, reason) {
            if (!el || el.nodeType !== 1 || el.getAttribute('data-udm-collapsed') === '1') return false;
            if (el.tagName === 'HTML' || el.tagName === 'BODY') return false;
            if (hasProtectedContent(el) && el.getAttribute('data-udm-antiadb') !== '1') return false;

            el.setAttribute('data-udm-collapsed', '1');
            el.setAttribute('data-udm-reason', String(reason || 'ad'));
            el.classList.add('udm-ad-collapsed');
            if (el.style) {
              el.style.setProperty('display', 'none', 'important');
              el.style.setProperty('height', '0', 'important');
              el.style.setProperty('min-height', '0', 'important');
              el.style.setProperty('margin', '0', 'important');
              el.style.setProperty('padding', '0', 'important');
              el.style.setProperty('pointer-events', 'none', 'important');
            }
            return true;
          }

          function collapseParentChain(startEl) {
            var cur = startEl ? startEl.parentElement : null;
            var depth = 0;
            while (cur && depth < 5) {
              var tag = cur.tagName;
              if (tag === 'HTML' || tag === 'BODY' || tag === 'MAIN' || tag === 'ARTICLE' ||
                  tag === 'NAV' || tag === 'FORM' || tag === 'HEADER') {
                break;
              }
              if (hasProtectedContent(cur)) break;
              if (hasDirectMeaningfulText(cur)) break;

              var allChildrenCollapsed = true;
              var kids = cur.children;
              for (var i = 0; i < kids.length; i++) {
                if (!isElementCollapsedOrEmpty(kids[i])) {
                  allChildrenCollapsed = false;
                  break;
                }
              }
              if (!allChildrenCollapsed) break;

              var clsId = (typeof cur.className === 'string' ? cur.className : '') + ' ' + (cur.id || '');
              var rect = cur.getBoundingClientRect ? cur.getBoundingClientRect() : null;
              var hasReservedBox = rect && rect.height >= 20 && (rect.height <= 450 || adTokenRe.test(clsId));
              var isWrapper = adTokenRe.test(clsId) || cur.hasAttribute('data-ad-slot') ||
                cur.hasAttribute('data-google-query-id') || cur.hasAttribute('data-ad-unit') ||
                tag === 'ASIDE' || tag === 'INS' || hasReservedBox;

              if (!isWrapper) break;
              collapseNode(cur, 'empty-ad-parent');
              cur = cur.parentElement;
              depth++;
            }
          }

          function unlockBodyScrollIfAntiAdblock(el) {
            try {
              var st = win.getComputedStyle(el);
              if (st && (st.position === 'fixed' || st.zIndex >= 500)) {
                doc.documentElement && doc.documentElement.classList.add('udm-antiadb-unlock');
                doc.body && doc.body.classList.add('udm-antiadb-unlock');
              }
            } catch(e) {}
          }

          function isConfirmedEmptyAdIframe(iframe) {
            var src = iframe.getAttribute('src') || iframe.src || '';
            var dataSrc = iframe.getAttribute('data-src') || '';
            if (isUrlMarkedBlocked(src) || isUrlMarkedBlocked(dataSrc)) return true;

            var allowAttr = (iframe.getAttribute('allow') || '').toLowerCase();
            if (iframe.hasAttribute('allowfullscreen') || allowAttr.indexOf('encrypted-media') !== -1) {
              return false;
            }
            var clsId = (typeof iframe.className === 'string' ? iframe.className : '') + ' ' + (iframe.id || '') + ' ' + (iframe.name || '');
            var hasAdAttr = adTokenRe.test(clsId) || (iframe.id && iframe.id.indexOf('google_ads_') === 0);
            var r = iframe.getBoundingClientRect ? iframe.getBoundingClientRect() : { width: 0, height: 0 };
            var sizeKey = Math.round(r.width) + 'x' + Math.round(r.height);
            var isIabSlot = !!iabAdSizes[sizeKey];

            var isEmptyDoc = false;
            try {
              if (iframe.contentDocument && iframe.contentDocument.body) {
                var body = iframe.contentDocument.body;
                if (body.children.length === 0 && (body.textContent || '').trim().length === 0) {
                  isEmptyDoc = true;
                }
              }
            } catch(e) {}
            if (isEmptyDoc && (hasAdAttr || isIabSlot || !src || src === 'about:blank')) {
              var pCls = iframe.parentElement ? ((typeof iframe.parentElement.className === 'string' ? iframe.parentElement.className : '') + ' ' + (iframe.parentElement.id || '')) : '';
              if (hasAdAttr || isIabSlot || adTokenRe.test(pCls)) return true;
            }
            return false;
          }

          function evaluateSingleCandidate(el) {
            if (!el || el.nodeType !== 1) return;
            var tag = el.tagName;
            if (tag === 'HTML' || tag === 'BODY' || tag === 'SCRIPT' || tag === 'STYLE' || tag === 'VIDEO' || tag === 'AUDIO') return;

            if (evaluatedSet && evaluatedSet.has(el) && tag !== 'IFRAME') return;

            if (tag === 'IFRAME') {
              var src = el.getAttribute('src') || el.src || '';
              if (isConfirmedEmptyAdIframe(el)) {
                if (collapseNode(el, src || 'empty-ad-iframe')) {
                  collapseParentChain(el);
                }
                return;
              }
              if (evaluatedSet) evaluatedSet.add(el);
              try {
                if (win.__udmShieldCfg.popupGuard && el.contentDocument && el.contentWindow) {
                  installUdmShield(el.contentDocument, el.contentWindow);
                }
              } catch(err) {}
              return;
            }

            if (tag === 'IMG' || tag === 'EMBED' || tag === 'OBJECT') {
              if (evaluatedSet) evaluatedSet.add(el);
              var mSrc = el.getAttribute('src') || el.getAttribute('data') || '';
              if (isUrlMarkedBlocked(mSrc)) {
                if (collapseNode(el, mSrc)) collapseParentChain(el);
              }
              return;
            }

            if (tag === 'INS') {
              if (evaluatedSet) evaluatedSet.add(el);
              var cls = (typeof el.className === 'string' ? el.className : '');
              if (cls.indexOf('adsbygoogle') !== -1 || el.hasAttribute('data-ad-client') || el.hasAttribute('data-ad-slot')) {
                var emptyIns = !el.querySelector('iframe:not([data-udm-collapsed])') || (el.textContent || '').trim().length === 0;
                if (emptyIns && collapseNode(el, 'empty-adsbygoogle')) {
                  collapseParentChain(el);
                }
              }
              return;
            }

            if (evaluatedSet) evaluatedSet.add(el);
            var elClsId = ((typeof el.className === 'string' ? el.className : '') + ' ' + (el.id || '')).trim();
            var hasExplicitAdMeta = adTokenRe.test(elClsId) || el.hasAttribute('data-ad-slot') ||
              el.hasAttribute('data-google-query-id') || el.hasAttribute('data-ad-unit') ||
              (el.getAttribute && (el.getAttribute('aria-label') === 'Advertisement' || el.getAttribute('aria-label') === 'Sponsored'));

            if (!hasExplicitAdMeta) return;
            var alreadyHiddenByCss = el.style && el.style.display === 'none';
            if (!alreadyHiddenByCss && win.getComputedStyle) {
              try { alreadyHiddenByCss = win.getComputedStyle(el).display === 'none'; } catch(e) {}
            }
            if (alreadyHiddenByCss) {
              if (el.getAttribute('data-udm-collapsed') !== '1') {
                el.setAttribute('data-udm-collapsed', '1');
                collapseParentChain(el);
              }
              return;
            }

            if (!hasProtectedContent(el)) {
              var r = el.getBoundingClientRect ? el.getBoundingClientRect() : null;
              var sizeKey = r ? (Math.round(r.width) + 'x' + Math.round(r.height)) : '';
              var allKidsEmpty = true;
              for (var k = 0; k < el.children.length; k++) {
                if (!isElementCollapsedOrEmpty(el.children[k])) { allKidsEmpty = false; break; }
              }
              var txt = (el.textContent || '').trim();
              if (allKidsEmpty && (txt.length === 0 || adTextLabelRe.test(txt) || iabAdSizes[sizeKey])) {
                if (collapseNode(el, 'ad-slot-placeholder')) {
                  collapseParentChain(el);
                }
              }
            }
          }

          function runProceduralRules() {
            var rules = (win.__udmShieldCfg && win.__udmShieldCfg.procedural) || [];
            if (!rules.length) return;
            for (var r = 0; r < rules.length; r++) {
              var rule = rules[r];
              try {
                var matches = doc.querySelectorAll(rule.sel);
                var limit = Math.min(matches.length, 60);
                var rx = rule.text ? new RegExp(rule.text, rule.ic ? 'i' : '') : null;
                for (var m = 0; m < limit; m++) {
                  var node = matches[m];
                  if (!node || node.getAttribute('data-udm-collapsed') === '1') continue;
                  if (rx && !rx.test((node.textContent || '').trim())) continue;
                  var target = node;
                  if (rule.upSel && node.closest) {
                    var anc = node.closest(rule.upSel);
                    if (anc) target = anc;
                  } else if (rule.upN > 0) {
                    for (var s = 0; s < rule.upN && target && target.parentElement; s++) {
                      target = target.parentElement;
                    }
                  }
                  if (!target || target === doc.body || target === doc.documentElement) continue;
                  if (rx && /ad ?block/i.test(rule.text)) {
                    target.setAttribute('data-udm-antiadb', '1');
                    unlockBodyScrollIfAntiAdblock(target);
                  }
                  if (!hasProtectedContent(target) || target.getAttribute('data-udm-antiadb') === '1') {
                    if (rule.rm && target.parentElement) {
                      target.parentElement.removeChild(target);
                    } else if (collapseNode(target, 'procedural-rule')) {
                      collapseParentChain(target);
                    }
                  }
                }
              } catch(e) {}
            }
          }

          var lastTrustedTapAt = 0;
          var lastTrustedAnchorSameSite = false;
          var origWindowOpen = (typeof win.open === 'function') ? win.open.bind(win) : null;

          function isSameSiteUrl(url) {
            if (!url) return true;
            try {
              var resolved = new URL(String(url), win.location ? win.location.href : undefined);
              if (resolved.protocol !== 'http:' && resolved.protocol !== 'https:') return true;
              var host = resolved.hostname.toLowerCase();
              var cur = (win.location && win.location.hostname || '').toLowerCase();
              if (!host || !cur) return true;
              return host === cur || host.endsWith('.' + cur) || cur.endsWith('.' + host);
            } catch(e) { return false; }
          }

          function fakeBlockedWindow(strUrl) {
            return {
              closed: true,
              focus: function() {}, blur: function() {}, close: function() {}, postMessage: function() {},
              document: { write: function() {}, open: function() {}, close: function() {} },
              location: { href: strUrl, replace: function() {}, assign: function() {} }
            };
          }

          function stripMetaRefreshRedirects() {
            try {
              if (!win.__udmShieldCfg || !win.__udmShieldCfg.popupGuard) return;
              var metas = doc.querySelectorAll('meta[http-equiv]');
              for (var i = 0; i < metas.length; i++) {
                var m = metas[i];
                if ((m.getAttribute('http-equiv') || '').toLowerCase() === 'refresh') {
                  var content = m.getAttribute('content') || '';
                  var uMatch = content.match(/url\s*=\s*['"]?([^'"\s>]+)/i);
                  var dest = uMatch && uMatch[1] ? uMatch[1].trim() : '';
                  if (dest && isExternalUrl(dest)) {
                    if (m.parentElement) m.parentElement.removeChild(m);
                    notifyBlocked(dest);
                  }
                }
              }
            } catch(e) {}
          }

          function installPopupHooksOnce() {
            if (win.__udmPopupHooksInstalled) return;
            if (!win.__udmShieldCfg || !win.__udmShieldCfg.popupGuard) return;
            win.__udmPopupHooksInstalled = true;

            win.open = function(url, target, features) {
              var strUrl = String(url || '').trim();
              if (!win.__udmShieldCfg || !win.__udmShieldCfg.popupGuard) {
                return origWindowOpen ? origWindowOpen.apply(win, arguments) : null;
              }
              if (!strUrl || strUrl === 'about:blank' || adPattern.test(strUrl)) {
                notifyBlocked(strUrl || 'about:blank');
                return fakeBlockedWindow(strUrl);
              }
              var recentUserTap = (Date.now() - lastTrustedTapAt) <= 900;
              if (recentUserTap && isSameSiteUrl(strUrl)) {
                return origWindowOpen ? origWindowOpen.apply(win, arguments) : null;
              }
              notifyBlocked(strUrl);
              return fakeBlockedWindow(strUrl);
            };

            if (win.HTMLAnchorElement && win.HTMLAnchorElement.prototype) {
              var origAnchorClick = win.HTMLAnchorElement.prototype.click;
              win.HTMLAnchorElement.prototype.click = function() {
                if (win.__udmShieldCfg && win.__udmShieldCfg.popupGuard) {
                  var href = this.href || '';
                  var target = (this.target || '').toLowerCase();
                  var recentUserTap = (Date.now() - lastTrustedTapAt) <= 900;
                  if (adPattern.test(href) || ((target === '_blank' || isExternalUrl(href)) && !recentUserTap)) {
                    notifyBlocked(href);
                    return;
                  }
                }
                return origAnchorClick.apply(this, arguments);
              };
            }

            try {
              if (win.Location && win.Location.prototype) {
                var origReplace = win.Location.prototype.replace;
                var origAssign = win.Location.prototype.assign;
                if (typeof origReplace === 'function') {
                  win.Location.prototype.replace = function(nextUrl) {
                    var u = String(nextUrl || '');
                    var recentTap = (Date.now() - lastTrustedTapAt) <= 900 && lastTrustedAnchorSameSite;
                    if (win.__udmShieldCfg && win.__udmShieldCfg.popupGuard && isExternalUrl(u) && (adPattern.test(u) || !recentTap)) {
                      notifyBlocked(u);
                      return;
                    }
                    return origReplace.apply(this, arguments);
                  };
                }
                if (typeof origAssign === 'function') {
                  win.Location.prototype.assign = function(nextUrl) {
                    var u = String(nextUrl || '');
                    var recentTap = (Date.now() - lastTrustedTapAt) <= 900 && lastTrustedAnchorSameSite;
                    if (win.__udmShieldCfg && win.__udmShieldCfg.popupGuard && isExternalUrl(u) && (adPattern.test(u) || !recentTap)) {
                      notifyBlocked(u);
                      return;
                    }
                    return origAssign.apply(this, arguments);
                  };
                }
              }
            } catch(e) {}

            doc.addEventListener('pointerdown', guardEvent, true);
            doc.addEventListener('touchstart', guardEvent, true);
            doc.addEventListener('mousedown', guardEvent, true);
            doc.addEventListener('click', guardEvent, true);
          }

          function overlapsVideo(rect, srcEl) {
            if (!rect || rect.width < 40 || rect.height < 30) return false;
            var videos = doc.querySelectorAll('video');
            for (var i = 0; i < videos.length; i++) {
              var vid = videos[i];
              if (srcEl && ((srcEl.contains && srcEl.contains(vid)) || (vid.contains && vid.contains(srcEl)))) continue;
              var vr = vid.getBoundingClientRect();
              if (vr.width < 120 || vr.height < 70) continue;
              var ix = Math.max(0, Math.min(rect.right, vr.right) - Math.max(rect.left, vr.left));
              var iy = Math.max(0, Math.min(rect.bottom, vr.bottom) - Math.max(rect.top, vr.top));
              if (ix * iy >= (vr.width * vr.height) * 0.35) return true;
            }
            return false;
          }

          function isClickjackOverlay(el) {
            if (!el || el.nodeType !== 1) return false;
            var tag = el.tagName;
            if (tag === 'BODY' || tag === 'HTML' || isLegitPlayerControl(el)) return false;
            var parentAnchor = el.closest ? el.closest('a[href]') : null;
            if (parentAnchor && !adPattern.test(parentAnchor.href || '') && isSameSiteUrl(parentAnchor.href || '')) {
              return false;
            }
            var st = win.getComputedStyle(el);
            if (!st || st.pointerEvents === 'none' || st.display === 'none' || st.visibility === 'hidden') return false;
            var pos = st.position;
            if (pos !== 'fixed' && pos !== 'absolute') return false;
            var r = el.getBoundingClientRect();
            var vw = win.innerWidth || 360;
            var vh = win.innerHeight || 640;
            var coversViewport = r.width >= vw * 0.65 && r.height >= vh * 0.50;
            var coversVideo = overlapsVideo(r, el);
            if (!coversViewport && !coversVideo) return false;

            var opacity = parseFloat(st.opacity);
            var isTransparent = opacity <= 0.15 || st.backgroundColor === 'rgba(0, 0, 0, 0)' || st.backgroundColor === 'transparent';
            var textLen = (el.innerText || '').trim().length;
            var hasUiChild = el.querySelector && el.querySelector('svg, img, canvas, button, input');
            if (tag === 'A') {
              var href = el.href || '';
              if (adPattern.test(href) || (isExternalUrl(href) && (coversViewport || (coversVideo && textLen === 0)))) return true;
            }
            if ((tag === 'DIV' || tag === 'SPAN') && textLen === 0 && !hasUiChild && isTransparent) {
              var z = parseInt(st.zIndex, 10);
              if (isNaN(z)) z = 0;
              if ((coversVideo && z >= 5) || z >= 999) return true;
            }
            return false;
          }

          function guardEvent(ev) {
            if (ev.isTrusted) {
              lastTrustedTapAt = Date.now();
              var tappedA = ev.target && ev.target.closest ? ev.target.closest('a[href]') : null;
              lastTrustedAnchorSameSite = !!(tappedA && isSameSiteUrl(tappedA.href || ''));
            }
            if (!win.__udmShieldCfg || !win.__udmShieldCfg.popupGuard) return;
            try {
              var target = ev.target;
              var anchor = target && target.closest ? target.closest('a') : null;
              if (anchor) {
                var href = anchor.href || '';
                var ast = win.getComputedStyle ? win.getComputedStyle(anchor) : null;
                var isFloating = ast && (ast.position === 'fixed' || ast.position === 'absolute');
                var ar = isFloating ? anchor.getBoundingClientRect() : null;
                var isVideoOverlayLink = isFloating && isExternalUrl(href) && overlapsVideo(ar, anchor) && (anchor.innerText || '').trim().length === 0;
                var isSyntheticBlank = !ev.isTrusted && (anchor.target || '').toLowerCase() === '_blank' && isExternalUrl(href);
                if (isSyntheticBlank || adPattern.test(href) || isVideoOverlayLink) {
                  ev.preventDefault(); ev.stopPropagation(); ev.stopImmediatePropagation();
                  collapseNode(anchor, href);
                  notifyBlocked(href);
                  return;
                }
                if ((anchor.target || '').toLowerCase() === '_blank' && isSameSiteUrl(href)) {
                  anchor.removeAttribute('target');
                }
              }
              if (target && isClickjackOverlay(target)) {
                ev.preventDefault(); ev.stopPropagation(); ev.stopImmediatePropagation();
                collapseNode(target, 'overlay-click');
                notifyBlocked('overlay-click');
                return;
              }
            } catch(e) {}
          }

          function sweepTargetedCandidates(roots) {
            var cfg = win.__udmShieldCfg || {};
            if (cfg.layoutCollapse) {
              var selector = 'iframe, ins, img[src], aside, [class~="ad"], [class~="ads"], [class^="ad-"], [class^="ad_"], [class*=" ad-"], [class*=" ad_"], [class$="-ad"], [id^="ad-"], [id^="ad_"], [id$="-ad"], [data-ad-slot], [data-ad-unit], [data-ad-client], [data-google-query-id], [aria-label="Advertisement"], [aria-label="Sponsored"]';
              if (roots && roots.length > 0) {
                for (var r = 0; r < roots.length; r++) {
                  var root = roots[r];
                  if (!root || root.nodeType !== 1) continue;
                  evaluateSingleCandidate(root);
                  if (root.querySelectorAll) {
                    var sub = root.querySelectorAll(selector);
                    for (var i = 0; i < sub.length; i++) evaluateSingleCandidate(sub[i]);
                  }
                }
              } else {
                var all = doc.querySelectorAll(selector);
                for (var j = 0; j < all.length; j++) evaluateSingleCandidate(all[j]);
                runProceduralRules();
              }
            }

            if (cfg.popupGuard) {
              stripMetaRefreshRedirects();
              var overlays = doc.querySelectorAll('a[target="_blank"], div[style*="z-index"], div[style*="position: fixed"], div[style*="position:fixed"], div[style*="position: absolute"], div[style*="position:absolute"], iframe[src]');
              for (var k = 0; k < overlays.length; k++) {
                var el = overlays[k];
                if (el.tagName === 'A') {
                  var href = el.href || '';
                  if (adPattern.test(href)) {
                    collapseNode(el, href);
                    notifyBlocked(href);
                  } else if ((el.target || '').toLowerCase() === '_blank') {
                    el.removeAttribute('target');
                  }
                } else if (isClickjackOverlay(el)) {
                  collapseNode(el, 'clickjack-overlay');
                  notifyBlocked('clickjack-overlay');
                }
              }
            }
          }

          function scheduleNodeBatchCollapse(addedNodes, fullCandidatePass) {
            if (fullCandidatePass) {
              fullPassQueued = true;
              pendingNodes.length = 0;
            } else if (!fullPassQueued && addedNodes) {
              for (var i = 0; i < addedNodes.length && pendingNodes.length < 100; i++) {
                if (addedNodes[i] && addedNodes[i].nodeType === 1) pendingNodes.push(addedNodes[i]);
              }
            }
            if (collapseTimer || rafPending) return;
            collapseTimer = win.setTimeout(function() {
              collapseTimer = null;
              rafPending = true;
              win.requestAnimationFrame(function() {
                rafPending = false;
                var doFull = fullPassQueued;
                fullPassQueued = false;
                var batch = pendingNodes.splice(0, 100);
                if (doFull || batch.length > 0) {
                  sweepTargetedCandidates(doFull ? null : batch);
                }
              });
            }, 180);
          }

          function isPlayerSubtreeMutation(target) {
            if (!target || !target.closest) return false;
            return !!target.closest('video, audio, .video-js, .jw-wrapper, .plyr, .shaka-video-container, .ytp-chrome-bottom, .dplayer-controller');
          }

          function attachObserverOnce() {
            var root = doc.documentElement || doc.body;
            if (docObserver || !root || !win.MutationObserver) return;
            docObserver = new win.MutationObserver(function(mutations) {
              var collected = [];
              var fullNeeded = false;
              for (var i = 0; i < mutations.length; i++) {
                var m = mutations[i];
                var inPlayer = isPlayerSubtreeMutation(m.target);
                if (m.type === 'childList') {
                  for (var j = 0; j < m.addedNodes.length; j++) {
                    var n = m.addedNodes[j];
                    if (n.nodeType !== 1 || n.tagName === 'SCRIPT' || n.tagName === 'STYLE') continue;
                    if (inPlayer && n.tagName !== 'IFRAME' && n.tagName !== 'A') continue;
                    collected.push(n);
                  }
                } else if (m.type === 'attributes' && m.target && m.target.nodeType === 1 && !inPlayer) {
                  collected.push(m.target);
                }
              }
              if (collected.length > 0) {
                scheduleNodeBatchCollapse(collected, fullNeeded);
              }
            });
            docObserver.observe(root, {
              childList: true,
              subtree: true,
              attributes: true,
              attributeFilter: ['src', 'class', 'id', 'style']
            });
          }

          function cleanupLifecycle() {
            try {
              if (collapseTimer) { win.clearTimeout(collapseTimer); collapseTimer = null; }
              if (docObserver) { docObserver.disconnect(); docObserver = null; }
            } catch(e) {}
          }

          win.__udmShieldInstalled = true;
          win.__udmEnsurePopupHooks = installPopupHooksOnce;
          win.__udmScheduleCollapse = scheduleNodeBatchCollapse;

          installPopupHooksOnce();
          attachObserverOnce();
          sweepTargetedCandidates(null);

          doc.addEventListener('DOMContentLoaded', function() {
            attachObserverOnce();
            sweepTargetedCandidates(null);
          }, { once: true });

          win.addEventListener('load', function() {
            attachObserverOnce();
            sweepTargetedCandidates(null);
            win.setTimeout(function() { sweepTargetedCandidates(null); }, 800);
            win.setTimeout(function() { sweepTargetedCandidates(null); }, 2200);
          }, { once: true });

          win.addEventListener('pagehide', cleanupLifecycle, { once: true });
          win.addEventListener('beforeunload', cleanupLifecycle, { once: true });
        } catch(e) {}
      })(document, window);
    """.trimIndent()
}
