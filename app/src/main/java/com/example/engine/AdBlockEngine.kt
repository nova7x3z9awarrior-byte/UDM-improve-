package com.example.engine

import androidx.compose.runtime.Immutable
import com.example.data.BlockedPopupDao
import com.example.data.BlockedPopupLogEntity
import com.example.data.FilterListDao
import com.example.data.FilterListEntity
import com.example.data.SiteRuleDao
import com.example.data.SiteRuleEntity
import com.example.data.UserScriptEntity
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request

data class UserScriptValidationResult(val isValid: Boolean, val errorMessage: String? = null)

enum class AdResourceType {
  DOCUMENT,
  SCRIPT,
  IMAGE,
  STYLESHEET,
  XMLHTTPREQUEST,
  SUBDOCUMENT,
  FONT,
  MEDIA,
  WEBSOCKET,
  OTHER
}

enum class NavigationAction {
  ALLOW,
  BLOCK_POPUP,
  ASK_POPUP,
  BLOCK_REDIRECT
}

data class NavigationDecision(
  val action: NavigationAction,
  val reason: String = ""
)

@Immutable
data class AdBlockStats(
  val requestsChecked: Long = 0L,
  val requestsBlocked: Long = 0L,
  val adsBlocked: Long = 0L,
  val trackersBlocked: Long = 0L,
  val malwareBlocked: Long = 0L,
  val annoyancesBlocked: Long = 0L,
  val popupsBlocked: Long = 0L,
  val redirectsBlocked: Long = 0L,
  val allowedByException: Long = 0L,
  val unsupportedRulesSkipped: Long = 0L,
  val activeRuleCount: Int = 0
)

/**
 * Native Kotlin Ad, Tracker, Annoyance, Pop-up & Redirect Protection Engine
 * with Public-Suffix domain matching, per-subscription ownership, atomic snapshot swaps,
 * ABP/uBlock/hosts parsing, conditional ETag/Last-Modified caching, and independent redirect/popup controls.
 */
class AdBlockEngine(
  private val client: OkHttpClient,
  private val filterListDao: FilterListDao,
  private val siteRuleDao: SiteRuleDao,
  private val blockedPopupDao: BlockedPopupDao? = null,
  private val filterCacheDir: File? = null
) {

  private val subscriptions = ConcurrentHashMap<String, ParsedSubscription>()
  private val listCatalogMap = ConcurrentHashMap<String, FilterListEntity>()
  private val snapshotRef = AtomicReference(buildDefaultBaselineSnapshot())
  private val siteRuleCache = ConcurrentHashMap<String, SiteRuleEntity>()
  private val httpsFailedHosts = ConcurrentHashMap<String, Long>()

  private val checkedCounter = AtomicLong(0L)
  private val blockedCounter = AtomicLong(0L)
  private val adsCounter = AtomicLong(0L)
  private val trackerCounter = AtomicLong(0L)
  private val malwareCounter = AtomicLong(0L)
  private val annoyanceCounter = AtomicLong(0L)
  private val popupCounter = AtomicLong(0L)
  private val redirectCounter = AtomicLong(0L)
  private val exceptionCounter = AtomicLong(0L)

  private val _stats =
    MutableStateFlow(
      AdBlockStats(activeRuleCount = snapshotRef.get().totalRuleCount)
    )
  val stats: StateFlow<AdBlockStats> = _stats.asStateFlow()

  suspend fun ensureDefaultFilterLists() {
    filterCacheDir?.mkdirs()
    val existing = filterListDao.getAllOnce().associateBy { it.id }
    val defaults = defaultFilterLists()
    val missingOrUpdatedMeta =
      defaults.mapNotNull { def ->
        val cur = existing[def.id]
        if (cur == null) {
          def
        } else if (cur.url != def.url || cur.category != def.category || cur.sortOrder != def.sortOrder) {
          cur.copy(
            name = def.name,
            description = def.description,
            url = def.url,
            category = def.category,
            sortOrder = def.sortOrder,
            ruleCount = if (cur.lastUpdated > 0L) cur.ruleCount else def.ruleCount
          )
        } else {
          null
        }
      }
    if (missingOrUpdatedMeta.isNotEmpty()) {
      filterListDao.upsertAll(missingOrUpdatedMeta)
    }
    refreshSiteRulesCache()
    reloadEnabledCachedSubscriptions()
  }

  suspend fun reloadEnabledCachedSubscriptions() {
    val lists = filterListDao.getAllOnce()
    lists.forEach { entity ->
      listCatalogMap[entity.id] = entity
      if (entity.enabled && !subscriptions.containsKey(entity.id)) {
        val cacheFile = cacheFileFor(entity.id)
        if (cacheFile != null && cacheFile.isFile && cacheFile.length() > 0L) {
          runCatching { cacheFile.readText() }.getOrNull()?.let { text ->
            val parsed = parseFilterText(entity.id, categoryForList(entity), text)
            if (parsed.totalParsedLines >= 1) {
              subscriptions[entity.id] = parsed
            }
          }
        }
      }
    }
    rebuildSnapshot()
  }

  suspend fun onListToggled(list: FilterListEntity, enabled: Boolean) {
    val updated = list.copy(enabled = enabled)
    filterListDao.upsert(updated)
    listCatalogMap[updated.id] = updated
    if (enabled) {
      val cacheFile = cacheFileFor(updated.id)
      if (cacheFile != null && cacheFile.isFile && cacheFile.length() > 0L) {
        runCatching { cacheFile.readText() }.getOrNull()?.let { text ->
          val parsed = parseFilterText(updated.id, categoryForList(updated), text)
          subscriptions[updated.id] = parsed
        }
      }
    } else {
      subscriptions.remove(updated.id)
    }
    rebuildSnapshot()
  }

  suspend fun refreshSiteRulesCache() {
    val all = siteRuleDao.getAllOnce()
    siteRuleCache.clear()
    all.forEach { rule ->
      siteRuleCache[rule.host.lowercase()] = rule
    }
  }

  fun updateSiteRuleInCache(rule: SiteRuleEntity) {
    siteRuleCache[rule.host.lowercase()] = rule
  }

  fun removeSiteRuleFromCache(host: String) {
    siteRuleCache.remove(host.lowercase())
  }

  fun isSiteDisabled(pageHost: String?): Boolean {
    val normalized = PublicSuffixHelper.normalizeHost(pageHost) ?: return false
    if (siteRuleCache[normalized]?.adBlockDisabled == true) return true
    val reg = PublicSuffixHelper.registrableDomain(normalized)
    return reg != null && reg != normalized && siteRuleCache[reg]?.adBlockDisabled == true
  }

  fun getPopupPolicyForHost(pageHost: String?, globalDefault: String): String {
    val normalized = PublicSuffixHelper.normalizeHost(pageHost) ?: return globalDefault
    val rule =
      siteRuleCache[normalized]
        ?: PublicSuffixHelper.registrableDomain(normalized)?.let { siteRuleCache[it] }
        ?: return globalDefault
    return if (rule.popupPolicy == "DEFAULT") globalDefault else rule.popupPolicy
  }

  fun upgradeHttpToHttpsIfEligible(url: String, httpsFirst: Boolean): String {
    if (!httpsFirst || !url.startsWith("http://", ignoreCase = true)) return url
    val host = PublicSuffixHelper.extractHost(url) ?: return url
    if (PublicSuffixHelper.isPrivateOrLanHost(host)) return url
    if (isHttpsFailedHost(host)) return url
    return "https://" + url.substring(7)
  }

  fun markHttpsFailed(urlOrHost: String) {
    val host = PublicSuffixHelper.extractHost(urlOrHost) ?: PublicSuffixHelper.normalizeHost(urlOrHost) ?: return
    if (httpsFailedHosts.size > 512) {
      httpsFailedHosts.keys.take(128).forEach { httpsFailedHosts.remove(it) }
    }
    httpsFailedHosts[host] = System.currentTimeMillis()
  }

  fun clearHttpsFailure(urlOrHost: String) {
    val host = PublicSuffixHelper.extractHost(urlOrHost) ?: PublicSuffixHelper.normalizeHost(urlOrHost) ?: return
    httpsFailedHosts.remove(host)
  }

  fun isHttpsFailedHost(urlOrHost: String): Boolean {
    val host = PublicSuffixHelper.extractHost(urlOrHost) ?: PublicSuffixHelper.normalizeHost(urlOrHost) ?: return false
    val ts = httpsFailedHosts[host] ?: return false
    if (System.currentTimeMillis() - ts > 30L * 60L * 1000L) {
      httpsFailedHosts.remove(host)
      return false
    }
    return true
  }

  fun stripTrackingParameters(
    rawUrl: String,
    pageHost: String? = null,
    enabled: Boolean = true
  ): String {
    if (!enabled) return rawUrl
    val effectiveHost = pageHost ?: PublicSuffixHelper.extractHost(rawUrl)
    if (effectiveHost != null && isSiteDisabled(effectiveHost)) return rawUrl
    return Companion.stripTrackingParameters(rawUrl)
  }

  fun gpcRequestHeaders(enabled: Boolean): Map<String, String> =
    if (enabled) mapOf(GPC_HEADER_NAME to GPC_HEADER_VALUE) else emptyMap()

  fun buildGpcScript(enabled: Boolean): String =
    if (enabled) AdBlockScriptTemplates.buildGpcScript() else ""

  fun buildUserScriptsInjectionJs(scripts: List<UserScriptEntity>, pageUrl: String): String {
    val matching =
      scripts.filter { script ->
        script.enabled &&
          script.approvedByUser &&
          matchesUserScriptPattern(script.matchPattern, pageUrl)
      }
    if (matching.isEmpty()) return ""
    val blocks =
      matching.joinToString("\n") { script ->
        val safeId = script.id
        """
        if (!ran['$safeId:' + hrefKey]) {
          ran['$safeId:' + hrefKey] = true;
          try {
            (function() {
              ${script.scriptCode}
            })();
          } catch(e) {}
        }
        """.trimIndent()
      }
    return """
      (function() {
        try {
          var hrefKey = String((window.location && window.location.href) || '');
          var ran = window.__udmUserScriptsRan = window.__udmUserScriptsRan || {};
          $blocks
        } catch(e) {}
      })();
    """.trimIndent()
  }

  fun inferResourceType(
    requestUrl: String,
    acceptHeader: String?,
    isMainFrame: Boolean
  ): AdResourceType {
    if (isMainFrame) return AdResourceType.DOCUMENT
    val cleanPath = requestUrl.lowercase().substringBefore('?').substringBefore('#')
    val accept = acceptHeader?.lowercase().orEmpty()
    return when {
      cleanPath.endsWith(".js") || cleanPath.endsWith(".mjs") || accept.contains("javascript") ->
        AdResourceType.SCRIPT
      cleanPath.endsWith(".css") || accept.contains("text/css") ->
        AdResourceType.STYLESHEET
      cleanPath.endsWith(".png") || cleanPath.endsWith(".jpg") || cleanPath.endsWith(".jpeg") ||
        cleanPath.endsWith(".webp") || cleanPath.endsWith(".gif") || cleanPath.endsWith(".svg") ||
        cleanPath.endsWith(".ico") || cleanPath.endsWith(".avif") || accept.startsWith("image/") ->
        AdResourceType.IMAGE
      cleanPath.endsWith(".woff2") || cleanPath.endsWith(".woff") || cleanPath.endsWith(".ttf") ||
        cleanPath.endsWith(".otf") -> AdResourceType.FONT
      cleanPath.endsWith(".mp4") || cleanPath.endsWith(".m3u8") || cleanPath.endsWith(".mpd") ||
        cleanPath.endsWith(".ts") || cleanPath.endsWith(".webm") || cleanPath.endsWith(".mp3") ||
        cleanPath.endsWith(".m4a") || cleanPath.endsWith(".aac") -> AdResourceType.MEDIA
      requestUrl.startsWith("ws://") || requestUrl.startsWith("wss://") -> AdResourceType.WEBSOCKET
      accept.contains("application/json") || cleanPath.contains("/api/") || cleanPath.contains("vast") ->
        AdResourceType.XMLHTTPREQUEST
      else -> AdResourceType.OTHER
    }
  }

  fun shouldBlockRequest(
    requestUrl: String,
    pageUrl: String?,
    globalAdBlockEnabled: Boolean,
    resourceType: AdResourceType = AdResourceType.OTHER,
    acceptHeader: String? = null,
    isMainFrame: Boolean = false
  ): Boolean {
    val checked = checkedCounter.incrementAndGet()
    if (!globalAdBlockEnabled) {
      if (checked % 20L == 0L) publishStats()
      return false
    }

    val pageHost = PublicSuffixHelper.extractHost(pageUrl)
    if (isSiteDisabled(pageHost)) {
      if (checked % 20L == 0L) publishStats()
      return false
    }

    val reqHost = PublicSuffixHelper.extractHost(requestUrl) ?: return false
    val effectiveType =
      if (resourceType != AdResourceType.OTHER) resourceType
      else inferResourceType(requestUrl, acceptHeader, isMainFrame)

    val isFirstParty = pageHost != null && PublicSuffixHelper.isSameSite(reqHost, pageHost)
    val isThirdParty = pageHost != null && !isFirstParty
    val isMainFrameDoc = isMainFrame || effectiveType == AdResourceType.DOCUMENT
    val snapshot = snapshotRef.get()
    val lowerUrl = requestUrl.lowercase()

    // Block Outsider Intrusion into LAN if that list is active
    if (
      listCatalogMap["block_lan_intrusion"]?.enabled == true &&
      pageHost != null &&
      !PublicSuffixHelper.isPrivateOrLanHost(pageHost) &&
      PublicSuffixHelper.isPrivateOrLanHost(reqHost)
    ) {
      recordCategoryBlock(RuleCategory.PRIVACY)
      return true
    }

    // 1. Check $important block rules first (never let subresource rules blank top-level documents)
    for (rule in snapshot.importantBlockRules) {
      if (isMainFrameDoc && AdResourceType.DOCUMENT !in rule.allowedTypes && rule.category != RuleCategory.MALWARE) {
        continue
      }
      if (matchesNetworkRule(rule, lowerUrl, reqHost, pageHost, isThirdParty, effectiveType)) {
        recordCategoryBlock(rule.category)
        return true
      }
    }

    // 2. Check domain and URL @@ exception rules
    if (matchesDomainSet(reqHost, snapshot.domainExceptions)) {
      exceptionCounter.incrementAndGet()
      if (checked % 15L == 0L) publishStats()
      return false
    }
    for (rule in snapshot.exceptionRules) {
      if (matchesNetworkRule(rule, lowerUrl, reqHost, pageHost, isThirdParty, effectiveType)) {
        exceptionCounter.incrementAndGet()
        if (checked % 15L == 0L) publishStats()
        return false
      }
    }

    // 3. Domain blocklist lookup (do not turn normal top-level navigations into empty 200 OK blank pages)
    val domainCategory = findDomainBlockCategory(reqHost, snapshot.domainBlocks)
    if (domainCategory != null) {
      val blockMainFrameDomain = isMainFrameDoc && domainCategory == RuleCategory.MALWARE
      val allowFirstPartyMedia = isFirstParty && effectiveType == AdResourceType.MEDIA
      if ((!isMainFrameDoc || blockMainFrameDomain) && !allowFirstPartyMedia) {
        recordCategoryBlock(domainCategory)
        return true
      }
    }

    // 4. Network pattern rules (protect direct video/audio streams & top-level documents without explicit $document)
    val isDirectMedia = effectiveType == AdResourceType.MEDIA
    val hasExplicitStreamingAdSignal =
      AdBlockDefaultRules.STREAMING_AD_MEDIA_MARKERS.any { lowerUrl.contains(it) }
    for (rule in snapshot.blockRules) {
      if (isMainFrameDoc && AdResourceType.DOCUMENT !in rule.allowedTypes) {
        continue
      }
      if (isDirectMedia && !hasExplicitStreamingAdSignal) {
        if (rule.domainAnchorHost == null && rule.literalNeedle == null) continue
      }
      if (matchesNetworkRule(rule, lowerUrl, reqHost, pageHost, isThirdParty, effectiveType)) {
        recordCategoryBlock(rule.category)
        return true
      }
    }

    // 5. Fallback substring guard for first-party/third-party ad subresources (never block main-frame documents)
    if (!isMainFrameDoc) {
      val cleanPath = lowerUrl.substringBefore('?').substringBefore('#')
      val mediaExt =
        cleanPath.endsWith(".mp4") || cleanPath.endsWith(".m3u8") || cleanPath.endsWith(".mpd") ||
          cleanPath.endsWith(".ts") || cleanPath.endsWith(".webm") || cleanPath.endsWith(".mp3") ||
          cleanPath.endsWith(".m4a")
      if (!mediaExt || hasExplicitStreamingAdSignal) {
        val adHit = AdBlockDefaultRules.DEFAULT_AD_URL_PATTERNS.any { lowerUrl.contains(it) }
        val firstPartyExplicitAd =
          isFirstParty && (lowerUrl.contains("/ads/") || lowerUrl.contains("/pagead/") || lowerUrl.contains("/adserver"))
        if (adHit || firstPartyExplicitAd) {
          val cat =
            if (lowerUrl.contains("analytics") || lowerUrl.contains("beacon") || lowerUrl.contains("pixel") || lowerUrl.contains("gtag")) {
              RuleCategory.PRIVACY
            } else {
              RuleCategory.AD
            }
          recordCategoryBlock(cat)
          return true
        }
      }
    }

    if (checked % 15L == 0L) publishStats()
    return false
  }

  private fun recordCategoryBlock(category: RuleCategory) {
    blockedCounter.incrementAndGet()
    when (category) {
      RuleCategory.AD -> adsCounter.incrementAndGet()
      RuleCategory.PRIVACY -> trackerCounter.incrementAndGet()
      RuleCategory.MALWARE -> malwareCounter.incrementAndGet()
      RuleCategory.ANNOYANCE -> annoyanceCounter.incrementAndGet()
    }
    publishStats()
  }

  fun recordPopupBlocked() {
    popupCounter.incrementAndGet()
    blockedCounter.incrementAndGet()
    publishStats()
  }

  fun recordRedirectBlocked() {
    redirectCounter.incrementAndGet()
    blockedCounter.incrementAndGet()
    publishStats()
  }

  suspend fun logBlockedPopup(sourceHost: String, targetUrl: String, reason: String) {
    blockedPopupDao?.insert(
      BlockedPopupLogEntity(
        sourceHost = sourceHost.ifBlank { "unknown" },
        targetUrl = targetUrl.take(512),
        reason = reason
      )
    )
  }

  /**
   * Independent evaluation of pop-ups and redirects so turning off popup blocking
   * does NOT disable redirect protection and ASK policy surfaces a user prompt card.
   */
  fun evaluateNavigation(
    targetUrl: String,
    currentPageUrl: String?,
    blockPopupAds: Boolean,
    redirectProtection: Boolean,
    globalPopupPolicy: String,
    hasUserGesture: Boolean,
    isRedirect: Boolean,
    isForMainFrame: Boolean = true,
    isNewWindowRequest: Boolean = false,
    redirectHopCount: Int = 0
  ): NavigationDecision {
    val lower = targetUrl.lowercase()
    val currentHost = PublicSuffixHelper.extractHost(currentPageUrl)
    if (isSiteDisabled(currentHost)) return NavigationDecision(NavigationAction.ALLOW)

    if (lower.startsWith("intent:") || lower.startsWith("market:") || lower.startsWith("itms-apps:")) {
      return if (isNewWindowRequest || blockPopupAds || redirectProtection) {
        NavigationDecision(NavigationAction.BLOCK_REDIRECT, "Blocked external app launch scheme")
      } else {
        NavigationDecision(NavigationAction.ALLOW)
      }
    }

    // Never interfere with trusted Auth / OAuth / Payment flows
    val targetHost = PublicSuffixHelper.extractHost(targetUrl)
    if (targetHost != null && AdBlockDefaultRules.TRUSTED_AUTH_PAYMENT_DOMAINS.any { PublicSuffixHelper.isSameSite(targetHost, it) || targetHost.endsWith(".$it") || targetHost == it }) {
      return NavigationDecision(NavigationAction.ALLOW)
    }

    if (lower == "about:blank" && isNewWindowRequest && !hasUserGesture) {
      return NavigationDecision(NavigationAction.BLOCK_POPUP, "Blocked blank pop-up window")
    }

    val effectivePopupPolicy = getPopupPolicyForHost(currentHost, globalPopupPolicy)
    val snapshot = snapshotRef.get()
    val targetBlockedByDomain =
      targetHost != null && findDomainBlockCategory(targetHost, snapshot.domainBlocks) != null
    val isKnownAdPopupUrl = AdBlockDefaultRules.POPUP_URL_PATTERNS.any { lower.contains(it) } || targetBlockedByDomain

    // Redirect protection works independently of popup blocking
    if (redirectProtection) {
      if (redirectHopCount >= 5 && currentHost != null && targetHost != null && !PublicSuffixHelper.isSameSite(currentHost, targetHost)) {
        return NavigationDecision(NavigationAction.BLOCK_REDIRECT, "Blocked multi-hop cross-site redirect chain")
      }
      val crossDomain = currentHost != null && targetHost != null && !PublicSuffixHelper.isSameSite(currentHost, targetHost)
      if (crossDomain && (isKnownAdPopupUrl || AdBlockDefaultRules.SUSPICIOUS_REDIRECT_PARAMS.any { lower.contains(it) })) {
        return NavigationDecision(NavigationAction.BLOCK_REDIRECT, "Blocked suspicious tracking redirect")
      }
      if (isForMainFrame && crossDomain && !isRedirect && !hasUserGesture) {
        return NavigationDecision(NavigationAction.BLOCK_REDIRECT, "Blocked unsolicited script redirect")
      }
    }

    val isSameSite =
      currentHost != null && targetHost != null && PublicSuffixHelper.isSameSite(currentHost, targetHost)

    // Pop-up / new-window handling respecting ASK / BLOCK / ALLOW
    if (isNewWindowRequest) {
      return when {
        hasUserGesture && isSameSite && !isKnownAdPopupUrl ->
          NavigationDecision(NavigationAction.ALLOW)
        effectivePopupPolicy == "ALLOW" && !isKnownAdPopupUrl ->
          NavigationDecision(NavigationAction.ALLOW)
        isKnownAdPopupUrl && effectivePopupPolicy != "ALLOW" ->
          NavigationDecision(NavigationAction.BLOCK_POPUP, "Blocked ad pop-up")
        effectivePopupPolicy == "ASK" ->
          NavigationDecision(NavigationAction.ASK_POPUP, "Site wants to open a pop-up window")
        blockPopupAds || effectivePopupPolicy == "BLOCK" ->
          NavigationDecision(NavigationAction.BLOCK_POPUP, "Pop-ups blocked by site/global policy")
        else -> NavigationDecision(NavigationAction.ALLOW)
      }
    }

    if (blockPopupAds && isKnownAdPopupUrl) {
      return NavigationDecision(NavigationAction.BLOCK_POPUP, "Blocked known pop-up destination")
    }
    return NavigationDecision(NavigationAction.ALLOW)
  }

  fun isPopupOrAdRedirect(
    targetUrl: String,
    currentPageUrl: String?,
    blockPopupAds: Boolean,
    redirectProtection: Boolean,
    hasUserGesture: Boolean,
    isRedirect: Boolean,
    isForMainFrame: Boolean = true
  ): Boolean {
    val decision =
      evaluateNavigation(
        targetUrl = targetUrl,
        currentPageUrl = currentPageUrl,
        blockPopupAds = blockPopupAds,
        redirectProtection = redirectProtection,
        globalPopupPolicy = if (blockPopupAds) "BLOCK" else "ALLOW",
        hasUserGesture = hasUserGesture,
        isRedirect = isRedirect,
        isForMainFrame = isForMainFrame,
        isNewWindowRequest = false
      )
    return decision.action == NavigationAction.BLOCK_POPUP || decision.action == NavigationAction.BLOCK_REDIRECT
  }

  fun buildCosmeticCssScript(pageHost: String?): String {
    if (isSiteDisabled(pageHost)) return ""
    val normalizedHost = PublicSuffixHelper.normalizeHost(pageHost)
    val snapshot = snapshotRef.get()
    val regDomain = PublicSuffixHelper.registrableDomain(normalizedHost)

    val domainSpecific = ArrayList<String>()
    val domainExcluded = HashSet<String>(snapshot.globalCosmeticExceptions)
    if (normalizedHost != null) {
      snapshot.domainCosmeticSelectors[normalizedHost]?.let { domainSpecific.addAll(it) }
      if (regDomain != null && regDomain != normalizedHost) {
        snapshot.domainCosmeticSelectors[regDomain]?.let { domainSpecific.addAll(it) }
      }
      snapshot.domainCosmeticExceptions[normalizedHost]?.let { domainExcluded.addAll(it) }
      if (regDomain != null && regDomain != normalizedHost) {
        snapshot.domainCosmeticExceptions[regDomain]?.let { domainExcluded.addAll(it) }
      }
    }

    val customSelectors =
      normalizedHost?.let { siteRuleCache[it]?.customHideSelectors }
        ?.split('\n')
        ?.map { it.trim() }
        ?.filter { it.isNotBlank() && isSafeCssSelector(it) }
        .orEmpty()

    // Prioritize domain-specific and custom selectors first, followed by generic subscription & baseline selectors
    val prioritizedSelectors =
      (domainSpecific + customSelectors + snapshot.globalCosmeticSelectors)
        .asSequence()
        .filter { it !in domainExcluded }
        .distinct()
        .take(900)
        .toList()

    val activeStyleRules =
      snapshot.styleRules
        .asSequence()
        .filter { rule -> matchesCosmeticHostScope(normalizedHost, rule.includeDomains, rule.excludeDomains) }
        .take(160)
        .map { "${it.selector} { ${it.declarations} }" }
        .toList()

    if (prioritizedSelectors.isEmpty() && activeStyleRules.isEmpty()) return ""

    val collapseCss =
      "display: none !important; visibility: hidden !important; opacity: 0 !important; " +
        "height: 0 !important; min-height: 0 !important; max-height: 0 !important; " +
        "width: 0 !important; min-width: 0 !important; margin: 0 !important; padding: 0 !important; " +
        "border: 0 !important; overflow: hidden !important; pointer-events: none !important;"

    val utilityCss =
      ".udm-ad-collapsed { $collapseCss } " +
        ".udm-antiadb-unlock { overflow: auto !important; position: static !important; touch-action: auto !important; } "

    val rulesCss =
      if (prioritizedSelectors.isNotEmpty()) {
        prioritizedSelectors.joinToString(", ") + " { $collapseCss } "
      } else ""

    val extraStyleCss = activeStyleRules.joinToString(" ")
    val fullCss = utilityCss + rulesCss + extraStyleCss
    val cssSignature = fullCss.hashCode().toString()
    val escapedCss =
      fullCss
        .replace("\\", "\\\\")
        .replace("'", "\\'")
        .replace("\n", " ")
        .replace("\r", " ")
        .replace("\u2028", "")
        .replace("\u2029", "")

    return AdBlockScriptTemplates.buildCosmeticCssInjector(cssSignature, escapedCss)
  }

  fun buildPopupShieldScript(
    pageHost: String?,
    blockPopupAds: Boolean,
    globalPopupPolicy: String = "ASK",
    adBlockEnabled: Boolean = true,
    cosmeticEnabled: Boolean = true
  ): String {
    if (isSiteDisabled(pageHost)) return ""
    val normalizedHost = PublicSuffixHelper.normalizeHost(pageHost)
    val shouldGuardPopups = blockPopupAds && getPopupPolicyForHost(pageHost, globalPopupPolicy) != "ALLOW"
    val shouldCollapseAds = adBlockEnabled && cosmeticEnabled
    if (!shouldGuardPopups && !shouldCollapseAds) return ""

    val procRulesJson =
      if (shouldCollapseAds) {
        buildProceduralRulesJson(normalizedHost)
      } else {
        "[]"
      }

    return AdBlockScriptTemplates.buildCombinedShieldJs(
      popupGuardEnabled = shouldGuardPopups,
      layoutCollapseEnabled = shouldCollapseAds,
      proceduralRulesJson = procRulesJson
    )
  }

  private fun matchesCosmeticHostScope(
    host: String?,
    includeDomains: Set<String>,
    excludeDomains: Set<String>
  ): Boolean {
    if (host != null && excludeDomains.any { host == it || host.endsWith(".$it") }) return false
    if (includeDomains.isEmpty()) return true
    if (host == null) return false
    return includeDomains.any { host == it || host.endsWith(".$it") }
  }

  private fun buildProceduralRulesJson(host: String?): String {
    val active =
      snapshotRef.get().proceduralRules
        .asSequence()
        .filter { matchesCosmeticHostScope(host, it.includeDomains, it.excludeDomains) }
        .take(80)
        .toList()
    if (active.isEmpty()) return "[]"
    return buildString {
      append('[')
      active.forEachIndexed { idx, r ->
        if (idx > 0) append(',')
        append('{')
        append("\"sel\":").append(escapeJsonString(r.baseSelector))
        if (!r.hasTextPattern.isNullOrEmpty()) {
          append(",\"text\":").append(escapeJsonString(r.hasTextPattern))
          append(",\"ic\":").append(r.hasTextIgnoreCase)
        }
        if (r.upwardSteps > 0) append(",\"upN\":").append(r.upwardSteps)
        if (!r.upwardSelector.isNullOrEmpty()) append(",\"upSel\":").append(escapeJsonString(r.upwardSelector))
        append(",\"rm\":").append(r.removeNode)
        append('}')
      }
      append(']')
    }
  }

  private fun escapeJsonString(value: String): String =
    buildString(value.length + 4) {
      append('"')
      for (ch in value) {
        when (ch) {
          '\\' -> append("\\\\")
          '"' -> append("\\\"")
          '\n' -> append("\\n")
          '\r' -> append("\\r")
          '\t' -> append("\\t")
          '<' -> append("\\u003C")
          else -> append(ch)
        }
      }
      append('"')
    }

  suspend fun addCustomFilterList(name: String, url: String): Result<FilterListEntity> {
    val cleanUrl = url.trim()
    if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
      return Result.failure(IllegalArgumentException("Enter a valid http(s) filter list URL"))
    }
    val cleanName =
      name.trim().ifBlank {
        PublicSuffixHelper.extractHost(cleanUrl) ?: "Custom filter list"
      }
    val entity =
      FilterListEntity(
        id = "custom_${cleanUrl.hashCode().toUInt()}",
        name = cleanName,
        description = cleanUrl,
        url = cleanUrl,
        category = "Custom",
        enabled = true,
        isBuiltIn = false,
        ruleCount = 0,
        lastUpdated = 0L,
        status = "Pending",
        sortOrder = 999
      )
    filterListDao.upsert(entity)
    listCatalogMap[entity.id] = entity
    return updateFilterList(entity)
  }

  suspend fun deleteCustomFilterList(id: String) {
    subscriptions.remove(id)
    listCatalogMap.remove(id)
    cacheFileFor(id)?.delete()
    filterListDao.deleteCustom(id)
    rebuildSnapshot()
  }

  suspend fun updateFilterList(list: FilterListEntity): Result<FilterListEntity> {
    if (list.url.isBlank()) {
      return Result.failure(IllegalArgumentException("Filter list URL is empty"))
    }
    return runCatching {
      val reqBuilder =
        Request.Builder()
          .url(list.url)
          .header("User-Agent", "UDM/1.5")
      if (list.eTag.isNotBlank()) reqBuilder.header("If-None-Match", list.eTag)
      if (list.lastModified.isNotBlank()) reqBuilder.header("If-Modified-Since", list.lastModified)

      client.newCall(reqBuilder.build()).execute().use { resp ->
        if (resp.code == 304) {
          val unchanged =
            list.copy(lastUpdated = System.currentTimeMillis(), status = "Up to date")
          filterListDao.upsert(unchanged)
          listCatalogMap[unchanged.id] = unchanged
          return@use unchanged
        }
        if (!resp.isSuccessful) error("HTTP ${resp.code}")
        val bodyText = resp.body?.string() ?: error("Empty response")
        val parsed = parseFilterText(list.id, categoryForList(list), bodyText)
        if (parsed.totalParsedLines < 5) {
          error("Canary check failed: too few valid filter lines (${parsed.totalParsedLines})")
        }
        cacheFileFor(list.id)?.let { file ->
          file.parentFile?.mkdirs()
          val tmp = File(file.parentFile, "${file.name}.tmp")
          tmp.writeText(bodyText)
          if (file.exists()) file.delete()
          tmp.renameTo(file)
        }
        subscriptions[list.id] = parsed
        val updated =
          list.copy(
            ruleCount = parsed.totalParsedLines,
            lastUpdated = System.currentTimeMillis(),
            status = "Active",
            eTag = resp.header("ETag").orEmpty().ifBlank { list.eTag },
            lastModified = resp.header("Last-Modified").orEmpty().ifBlank { list.lastModified }
          )
        filterListDao.upsert(updated)
        listCatalogMap[updated.id] = updated
        rebuildSnapshot()
        updated
      }
    }.onFailure { err ->
      filterListDao.upsert(list.copy(status = "Error: ${err.message ?: "Update failed"}"))
    }
  }

  fun resetStats() {
    checkedCounter.set(0L)
    blockedCounter.set(0L)
    adsCounter.set(0L)
    trackerCounter.set(0L)
    malwareCounter.set(0L)
    annoyanceCounter.set(0L)
    popupCounter.set(0L)
    redirectCounter.set(0L)
    exceptionCounter.set(0L)
    publishStats()
  }

  /**
   * Pure parser exposed cleanly for unit testing as well as network/cache ingestion.
   */
  internal fun parseRuleLineForTest(line: String): Boolean {
    val sub = parseFilterText("test", RuleCategory.AD, line)
    return sub.totalParsedLines > 0
  }

  internal fun loadRawSubscriptionForTest(listId: String, bodyText: String) {
    subscriptions[listId] = parseFilterText(listId, RuleCategory.AD, bodyText)
    rebuildSnapshot()
  }

  internal fun unloadSubscriptionForTest(listId: String) {
    subscriptions.remove(listId)
    rebuildSnapshot()
  }

  private fun parseFilterText(listId: String, category: RuleCategory, bodyText: String): ParsedSubscription {
    val domainBlocks = HashMap<String, RuleCategory>(2048)
    val domainExceptions = HashSet<String>(128)
    val networkRules = ArrayList<NetworkFilterRule>(1024)
    val badFilterKeys = HashSet<String>(64)
    val globalCosmetic = ArrayList<String>(256)
    val globalCosmeticExceptions = HashSet<String>(32)
    val domainCosmetic = HashMap<String, MutableList<String>>(64)
    val domainCosmeticEx = HashMap<String, MutableSet<String>>(32)
    val styleRules = ArrayList<StyleInjectionRule>(64)
    val proceduralRules = ArrayList<ProceduralCosmeticRule>(64)
    var validLines = 0
    var unsupportedCount = 0

    bodyText.lineSequence().forEach { raw ->
      val line = raw.trim()
      if (line.isEmpty() || line.startsWith("!") || line.startsWith("[Adblock") || line.startsWith("# ")) {
        return@forEach
      }
      if (line.startsWith("#")) {
        // Standalone hosts comment without space (except ##, #@# and #$#)
        if (!line.startsWith("##") && !line.startsWith("#@#") && !line.startsWith("#$#")) return@forEach
      }

      // AdGuard CSS injection (#$# or domain#$#selector { decl })
      val styleInjectIdx = line.indexOf("#$#")
      if (styleInjectIdx >= 0) {
        val domainsPart = line.substring(0, styleInjectIdx).trim()
        val expr = line.substring(styleInjectIdx + 3).trim()
        val braceOpen = expr.indexOf('{')
        val braceClose = expr.lastIndexOf('}')
        if (braceOpen > 0 && braceClose > braceOpen) {
          val sel = expr.substring(0, braceOpen).trim()
          val decl = expr.substring(braceOpen + 1, braceClose).trim()
          if (isSafeCssSelector(sel) && isSafeCssDeclarations(decl)) {
            val (inc, exc) = splitCosmeticDomains(domainsPart)
            if (styleRules.size < 400) {
              styleRules.add(StyleInjectionRule(sel, decl, inc, exc))
            }
            validLines++
          } else {
            unsupportedCount++
          }
        } else {
          unsupportedCount++
        }
        return@forEach
      }

      // Cosmetic exception (#@#) & hiding / procedural (##)
      val cosmeticExIdx = line.indexOf("#@#")
      if (cosmeticExIdx >= 0) {
        validLines++
        val domainsPart = line.substring(0, cosmeticExIdx).trim()
        val selector = line.substring(cosmeticExIdx + 3).trim()
        if (isSafeCssSelector(selector)) {
          if (domainsPart.isEmpty()) {
            globalCosmeticExceptions.add(selector)
          } else {
            domainsPart.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.forEach { dom ->
              domainCosmeticEx.getOrPut(dom.removePrefix("~")) { HashSet() }.add(selector)
            }
          }
        } else {
          unsupportedCount++
        }
        return@forEach
      }

      val cosmeticIdx = line.indexOf("##")
      if (cosmeticIdx >= 0) {
        val domainsPart = line.substring(0, cosmeticIdx).trim()
        val bodyExpr = line.substring(cosmeticIdx + 2).trim()
        if (bodyExpr.isEmpty()) return@forEach
        // Skip uBO scriptlets (#+js), HTML filters (#^...), and responseheader rules cleanly
        if (bodyExpr.startsWith("+") || bodyExpr.startsWith("^")) {
          unsupportedCount++
          return@forEach
        }

        // Handle :style(...) injection suffix
        val styleMarker = ":style("
        val styleIdx = bodyExpr.indexOf(styleMarker)
        if (styleIdx > 0 && bodyExpr.endsWith(")")) {
          val sel = bodyExpr.substring(0, styleIdx).trim()
          val decl = bodyExpr.substring(styleIdx + styleMarker.length, bodyExpr.length - 1).trim()
          if (isSafeCssSelector(sel) && isSafeCssDeclarations(decl)) {
            val (inc, exc) = splitCosmeticDomains(domainsPart)
            if (styleRules.size < 400) {
              styleRules.add(StyleInjectionRule(sel, decl, inc, exc))
            }
            validLines++
          } else {
            unsupportedCount++
          }
          return@forEach
        }

        // Handle supported procedural operators (:has-text, :upward, :remove)
        if (bodyExpr.contains(":has-text(") || bodyExpr.contains(":upward(") || bodyExpr.endsWith(":remove()")) {
          val proc = parseProceduralCosmeticRule(domainsPart, bodyExpr)
          if (proc != null) {
            if (proceduralRules.size < 250) proceduralRules.add(proc)
            validLines++
          } else {
            unsupportedCount++
          }
          return@forEach
        }

        if (!isSafeCssSelector(bodyExpr)) {
          unsupportedCount++
          return@forEach
        }

        validLines++
        val (incDomains, excDomains) = splitCosmeticDomains(domainsPart)
        if (incDomains.isEmpty()) {
          if (globalCosmetic.size < 1200) globalCosmetic.add(bodyExpr)
          excDomains.forEach { exDom ->
            domainCosmeticEx.getOrPut(exDom) { HashSet() }.add(bodyExpr)
          }
        } else {
          incDomains.forEach { dom ->
            domainCosmetic.getOrPut(dom) { ArrayList() }.add(bodyExpr)
          }
          excDomains.forEach { exDom ->
            domainCosmeticEx.getOrPut(exDom) { HashSet() }.add(bodyExpr)
          }
        }
        return@forEach
      }

      // Hosts format: 0.0.0.0 host or 127.0.0.1 host
      if (line.startsWith("0.0.0.0 ") || line.startsWith("127.0.0.1 ") ||
        line.startsWith("0.0.0.0\t") || line.startsWith("127.0.0.1\t")
      ) {
        val host =
          line.substring(line.indexOfFirst { it == ' ' || it == '\t' } + 1)
            .trim()
            .substringBefore('#')
            .trim()
            .lowercase()
        if (host.contains('.') && host != "localhost" && host != "0.0.0.0" && !host.contains('*')) {
          domainBlocks[host] = category
          validLines++
        }
        return@forEach
      }

      // Plain ABP network rule / exception rule
      val isException = line.startsWith("@@")
      val body = if (isException) line.removePrefix("@@") else line
      val isRawRegexFilter = body.startsWith("/") && body.length > 2 && (body.endsWith("/") || body.contains("/$"))
      val dollarIdx =
        if (isRawRegexFilter) {
          val closeRegexOpt = body.lastIndexOf("/$")
          if (closeRegexOpt > 0) closeRegexOpt + 1 else -1
        } else {
          body.lastIndexOf('$')
        }
      val pattern = if (dollarIdx >= 0) body.substring(0, dollarIdx) else body
      val optionsStr = if (dollarIdx >= 0) body.substring(dollarIdx + 1) else ""

      if (pattern.isEmpty() && optionsStr.isEmpty()) return@forEach

      var isImportant = false
      var isPopupOnly = false
      var isBadFilter = false
      var thirdParty: Boolean? = null
      val allowedTypes = HashSet<AdResourceType>()
      val blockedTypes = HashSet<AdResourceType>()
      val includeDomains = HashSet<String>()
      val excludeDomains = HashSet<String>()
      var hasNonBlockingModifier = false
      var hasRedirectModifier = false

      if (optionsStr.isNotEmpty()) {
        optionsStr.split(',').forEach { rawOpt ->
          val opt = rawOpt.trim().lowercase()
          when {
            opt == "important" -> isImportant = true
            opt == "popup" -> isPopupOnly = true
            opt == "badfilter" -> isBadFilter = true
            opt == "third-party" || opt == "3p" -> thirdParty = true
            opt == "~third-party" || opt == "1p" || opt == "first-party" -> thirdParty = false
            opt.startsWith("domain=") || opt.startsWith("from=") -> {
              val valPart = opt.substringAfter('=')
              valPart.split('|').map { it.trim() }.filter { it.isNotEmpty() }.forEach { d ->
                if (d.startsWith("~")) excludeDomains.add(d.removePrefix("~"))
                else includeDomains.add(d)
              }
            }
            else -> {
              val negated = opt.startsWith("~")
              val typeName = opt.removePrefix("~")
              val mapped =
                when (typeName) {
                  "script" -> AdResourceType.SCRIPT
                  "image" -> AdResourceType.IMAGE
                  "stylesheet" -> AdResourceType.STYLESHEET
                  "xmlhttprequest", "xhr" -> AdResourceType.XMLHTTPREQUEST
                  "subdocument", "frame" -> AdResourceType.SUBDOCUMENT
                  "font" -> AdResourceType.FONT
                  "media" -> AdResourceType.MEDIA
                  "websocket" -> AdResourceType.WEBSOCKET
                  "other" -> AdResourceType.OTHER
                  "document", "doc" -> AdResourceType.DOCUMENT
                  else -> null
                }
              if (mapped != null) {
                if (negated) blockedTypes.add(mapped) else allowedTypes.add(mapped)
              } else if (
                opt.startsWith("redirect-rule") ||
                opt.startsWith("csp=") ||
                opt.startsWith("removeparam") ||
                opt.startsWith("header=") ||
                opt.startsWith("replace=") ||
                opt.startsWith("uritransform=") ||
                opt.startsWith("permissions=") ||
                opt.startsWith("denyallow=") ||
                opt.startsWith("method=") ||
                opt.startsWith("to=") ||
                opt.startsWith("ipaddress=") ||
                opt == "empty" || opt == "mp4" || opt == "noop" ||
                opt == "inline-script" || opt == "inline-font" || opt == "webrtc" ||
                opt == "generichide" || opt == "ghide" ||
                opt == "elemhide" || opt == "ehide" ||
                opt == "specifichide" || opt == "shide" ||
                opt == "cname"
              ) {
                // Non-blocking / semantic modifiers must NEVER silently downgrade into a full network block/allow rule
                hasNonBlockingModifier = true
              } else if (opt.startsWith("redirect")) {
                hasRedirectModifier = true
              }
            }
          }
        }
      }

      val normalizedKey = "${if (isException) "@@" else ""}$pattern"
      if (isBadFilter) {
        badFilterKeys.add(normalizedKey)
        validLines++
        return@forEach
      }
      if (hasNonBlockingModifier) {
        unsupportedCount++
        return@forEach
      }

      // Fast path for pure ||domain^ without extra path or complex options
      if (
        !isRawRegexFilter &&
        pattern.startsWith("||") && pattern.endsWith("^") &&
        !pattern.substring(2, pattern.length - 1).contains('/') &&
        !pattern.substring(2, pattern.length - 1).contains('*') &&
        optionsStr.isEmpty()
      ) {
        val host = pattern.substring(2, pattern.length - 1).lowercase()
        if (host.contains('.') && !host.contains('^')) {
          if (isException) domainExceptions.add(host) else domainBlocks[host] = category
          validLines++
        }
        return@forEach
      }

      if (pattern.length < 3 || (pattern.contains('/') && pattern.length < 4)) {
        return@forEach
      }

      val anchorHost =
        if (!isRawRegexFilter && pattern.startsWith("||")) {
          val after = pattern.removePrefix("||").substringBefore('^').substringBefore('/')
          if (after.contains('.') && !after.contains('*') && !after.contains('?')) after.lowercase() else null
        } else null

      if (hasRedirectModifier && anchorHost == null && allowedTypes.isEmpty()) {
        unsupportedCount++
        return@forEach
      }

      val regex =
        if (isRawRegexFilter) {
          val rawInner = pattern.removePrefix("/").removeSuffix("/")
          val compiled = if (rawInner.length >= 4) runCatching { Regex(rawInner) }.getOrNull() else null
          if (compiled == null) {
            unsupportedCount++
            return@forEach
          }
          compiled
        } else {
          val hasWildcardOrSep =
            pattern.contains('*') || pattern.contains('^') || pattern.startsWith("|") || pattern.endsWith("|")
          if (anchorHost != null && (pattern == "||$anchorHost^" || pattern == "||$anchorHost")) {
            null
          } else if (hasWildcardOrSep) {
            compileAbpPattern(pattern)
          } else {
            null
          }
        }

      val needle =
        if (!isRawRegexFilter && regex == null && anchorHost == null) {
          pattern.removePrefix("||").removePrefix("|").removeSuffix("|").removeSuffix("^").lowercase()
        } else null

      // Safety guard against overly broad rules (e.g. *://*, |https://, *.*, trivial needles) that blank arbitrary pages
      if (anchorHost == null) {
        val literalCharCount = pattern.count { it.isLetterOrDigit() }
        if (literalCharCount < 4) {
          unsupportedCount++
          return@forEach
        }
        if (needle != null && (needle.length < 4 || needle in AdBlockDefaultRules.TRIVIAL_NEEDLES)) {
          unsupportedCount++
          return@forEach
        }
        if (regex != null && includeDomains.isEmpty()) {
          val matchesSafeRoot =
            AdBlockDefaultRules.SAFE_PROBE_URLS.any { probe -> runCatching { regex.containsMatchIn(probe) }.getOrDefault(false) }
          if (matchesSafeRoot) {
            unsupportedCount++
            return@forEach
          }
        }
      }

      if (networkRules.size < 18000) {
        networkRules.add(
          NetworkFilterRule(
            rawKey = normalizedKey,
            category = category,
            isException = isException,
            isImportant = isImportant,
            isPopupOnly = isPopupOnly,
            isBadFilter = false,
            domainAnchorHost = anchorHost,
            startAnchored = !isRawRegexFilter && pattern.startsWith("|") && !pattern.startsWith("||"),
            endAnchored = !isRawRegexFilter && pattern.endsWith("|"),
            compiledRegex = regex,
            literalNeedle = needle,
            allowedTypes = allowedTypes,
            blockedTypes = blockedTypes,
            thirdPartyFilter = thirdParty,
            includeDomains = includeDomains,
            excludeDomains = excludeDomains
          )
        )
      }
      validLines++
    }

    return ParsedSubscription(
      listId = listId,
      category = category,
      domainBlocks = domainBlocks,
      domainExceptions = domainExceptions,
      networkRules = networkRules,
      badFilterKeys = badFilterKeys,
      globalCosmeticSelectors = globalCosmetic,
      globalCosmeticExceptions = globalCosmeticExceptions,
      domainCosmeticSelectors = domainCosmetic,
      domainCosmeticExceptions = domainCosmeticEx,
      styleRules = styleRules,
      proceduralRules = proceduralRules,
      totalParsedLines = validLines,
      unsupportedCount = unsupportedCount
    )
  }

  private fun splitCosmeticDomains(domainsPart: String): Pair<Set<String>, Set<String>> {
    if (domainsPart.isBlank()) return emptySet<String>() to emptySet()
    val include = HashSet<String>()
    val exclude = HashSet<String>()
    domainsPart.split(',').forEach { raw ->
      val d = raw.trim().lowercase()
      if (d.isEmpty()) return@forEach
      if (d.startsWith("~")) {
        val clean = d.removePrefix("~")
        if (clean.isNotEmpty()) exclude.add(clean)
      } else {
        include.add(d)
      }
    }
    return include to exclude
  }

  private fun isSafeCssDeclarations(decl: String): Boolean {
    if (decl.isBlank() || decl.length > 400) return false
    val lower = decl.lowercase()
    return !lower.contains("javascript:") &&
      !lower.contains("expression(") &&
      !lower.contains("-moz-binding") &&
      !lower.contains("behavior:") &&
      !lower.contains("@import") &&
      !lower.contains("url(data:text/html")
  }

  private fun parseProceduralCosmeticRule(domainsPart: String, expr: String): ProceduralCosmeticRule? {
    var work = expr.trim()
    var removeNode = false
    if (work.endsWith(":remove()")) {
      removeNode = true
      work = work.removeSuffix(":remove()").trim()
    }

    var upwardSteps = 0
    var upwardSelector: String? = null
    val upMatch = Regex(":upward\\(([^)]+)\\)$").find(work)
    if (upMatch != null) {
      val arg = upMatch.groupValues[1].trim()
      val intSteps = arg.toIntOrNull()
      if (intSteps != null) {
        upwardSteps = intSteps.coerceIn(1, 5)
      } else if (isSafeCssSelector(arg)) {
        upwardSelector = arg
      } else {
        return null
      }
      work = work.removeRange(upMatch.range).trim()
    }

    var hasTextPattern: String? = null
    var hasTextIgnoreCase = true
    val textMatch = Regex(":has-text\\((.+?)\\)$").find(work)
    if (textMatch != null) {
      val rawArg = textMatch.groupValues[1].trim()
      if (rawArg.startsWith("/") && rawArg.lastIndexOf('/') > 0) {
        val lastSlash = rawArg.lastIndexOf('/')
        hasTextPattern = rawArg.substring(1, lastSlash)
        val flags = rawArg.substring(lastSlash + 1)
        hasTextIgnoreCase = flags.contains('i') || !flags.contains('c')
      } else {
        hasTextPattern = Regex.escape(rawArg.trim('"', '\''))
        hasTextIgnoreCase = true
      }
      work = work.removeRange(textMatch.range).trim()
    }

    // Any remaining unsupported procedural pseudo-class should be skipped cleanly
    if (work.contains("+js(") || work.contains(":xpath(") || work.contains(":matches-css(") || work.contains(":style(")) {
      return null
    }
    val baseSelector = work.ifBlank { "*" }
    if (!isSafeCssSelector(baseSelector)) return null
    val (inc, exc) = splitCosmeticDomains(domainsPart)
    return ProceduralCosmeticRule(
      baseSelector = baseSelector,
      hasTextPattern = hasTextPattern,
      hasTextIgnoreCase = hasTextIgnoreCase,
      upwardSteps = upwardSteps,
      upwardSelector = upwardSelector,
      removeNode = removeNode,
      includeDomains = inc,
      excludeDomains = exc
    )
  }

  private fun isSafeCssSelector(selector: String): Boolean {
    val trimmed = selector.trim()
    if (trimmed.isBlank() || trimmed.length > 220) return false
    if (trimmed.startsWith("^") || trimmed.startsWith("+")) return false
    if (trimmed.contains("+js(") || trimmed.contains(":has-text(") || trimmed.contains(":xpath(") ||
      trimmed.contains(":upward(") || trimmed.contains(":matches-css(") || trimmed.contains(":style(") ||
      trimmed.contains(":remove(") || trimmed.contains(":matches-attr(")
    ) {
      return false
    }
    if (trimmed.contains('{') || trimmed.contains('}') || trimmed.contains('<') ||
      trimmed.contains("/*") || trimmed.contains("*/") ||
      trimmed.contains('\u2028') || trimmed.contains('\u2029')
    ) {
      return false
    }
    val lower = trimmed.lowercase()
    if (lower in AdBlockDefaultRules.DANGEROUS_ROOT_SELECTORS) return false
    return true
  }

  private fun compileAbpPattern(pattern: String): Regex? =
    runCatching {
      var core = pattern
      val prefix =
        when {
          core.startsWith("||") -> {
            core = core.removePrefix("||")
            "^https?://([a-z0-9-]+\\.)*"
          }
          core.startsWith("|") -> {
            core = core.removePrefix("|")
            "^"
          }
          else -> ""
        }
      val suffix =
        if (core.endsWith("|")) {
          core = core.removeSuffix("|")
          "$"
        } else ""

      val sb = StringBuilder(prefix)
      for (ch in core) {
        when (ch) {
          '*' -> sb.append(".*")
          '^' -> sb.append("([^a-zA-Z0-9_.%-]|$)")
          '.', '?', '+', '$', '(', ')', '[', ']', '{', '}', '|', '\\' -> sb.append('\\').append(ch)
          else -> sb.append(ch.lowercaseChar())
        }
      }
      sb.append(suffix)
      Regex(sb.toString())
    }.getOrNull()

  private fun matchesNetworkRule(
    rule: NetworkFilterRule,
    lowerUrl: String,
    reqHost: String,
    pageHost: String?,
    isThirdParty: Boolean,
    resourceType: AdResourceType
  ): Boolean {
    if (rule.thirdPartyFilter != null) {
      if (pageHost == null) return false
      if (rule.thirdPartyFilter != isThirdParty) return false
    }
    if (rule.allowedTypes.isNotEmpty() && resourceType !in rule.allowedTypes) return false
    if (rule.blockedTypes.isNotEmpty() && resourceType in rule.blockedTypes) return false

    if (rule.includeDomains.isNotEmpty()) {
      val host = pageHost ?: return false
      if (rule.includeDomains.none { host == it || host.endsWith(".$it") }) return false
    }
    if (rule.excludeDomains.isNotEmpty() && pageHost != null) {
      if (rule.excludeDomains.any { pageHost == it || pageHost.endsWith(".$it") }) return false
    }

    if (rule.domainAnchorHost != null && !matchesSingleDomain(reqHost, rule.domainAnchorHost)) {
      return false
    }
    if (rule.compiledRegex != null) {
      return rule.compiledRegex.containsMatchIn(lowerUrl)
    }
    if (rule.literalNeedle != null) {
      return lowerUrl.contains(rule.literalNeedle)
    }
    return rule.domainAnchorHost != null
  }

  private fun matchesSingleDomain(host: String, domain: String): Boolean =
    host == domain || host.endsWith(".$domain")

  private fun matchesDomainSet(host: String, set: Set<String>): Boolean {
    if (set.contains(host)) return true
    var idx = host.indexOf('.')
    while (idx != -1) {
      val parent = host.substring(idx + 1)
      if (set.contains(parent)) return true
      idx = host.indexOf('.', idx + 1)
    }
    return false
  }

  private fun findDomainBlockCategory(host: String, map: Map<String, RuleCategory>): RuleCategory? {
    map[host]?.let { return it }
    var idx = host.indexOf('.')
    while (idx != -1) {
      val parent = host.substring(idx + 1)
      map[parent]?.let { return it }
      idx = host.indexOf('.', idx + 1)
    }
    return null
  }

  private fun rebuildSnapshot() {
    val baseline = buildDefaultBaselineSnapshot()
    val domainBlocks = HashMap<String, RuleCategory>(baseline.domainBlocks)
    val domainExceptions = HashSet<String>(baseline.domainExceptions)
    val allBadFilters = HashSet<String>()
    val allNetwork = ArrayList<NetworkFilterRule>()
    val globalCosmetic = ArrayList<String>(baseline.globalCosmeticSelectors)
    val globalCosmeticEx = HashSet<String>(baseline.globalCosmeticExceptions)
    val domainCosmetic = HashMap<String, MutableList<String>>()
    val domainCosmeticEx = HashMap<String, MutableSet<String>>()
    val styleRules = ArrayList<StyleInjectionRule>(baseline.styleRules)
    val proceduralRules = ArrayList<ProceduralCosmeticRule>(baseline.proceduralRules)
    var unsupported = 0

    subscriptions.values.forEach { sub ->
      val listEntity = listCatalogMap[sub.listId]
      if (listEntity != null && !listEntity.enabled) return@forEach
      domainBlocks.putAll(sub.domainBlocks)
      domainExceptions.addAll(sub.domainExceptions)
      allBadFilters.addAll(sub.badFilterKeys)
      allNetwork.addAll(sub.networkRules)
      globalCosmetic.addAll(sub.globalCosmeticSelectors)
      globalCosmeticEx.addAll(sub.globalCosmeticExceptions)
      sub.domainCosmeticSelectors.forEach { (dom, sels) ->
        domainCosmetic.getOrPut(dom) { ArrayList() }.addAll(sels)
      }
      sub.domainCosmeticExceptions.forEach { (dom, sels) ->
        domainCosmeticEx.getOrPut(dom) { HashSet() }.addAll(sels)
      }
      styleRules.addAll(sub.styleRules)
      proceduralRules.addAll(sub.proceduralRules)
      unsupported += sub.unsupportedCount
    }

    allBadFilters.forEach { bad ->
      if (bad.startsWith("||") && bad.endsWith("^")) {
        val badHost = bad.substring(2, bad.length - 1).lowercase()
        domainBlocks.remove(badHost)
      }
    }

    val activeNetwork = allNetwork.filter { it.rawKey !in allBadFilters && !it.isPopupOnly }
    val blockRules = activeNetwork.filter { !it.isException && !it.isImportant }
    val importantBlocks = activeNetwork.filter { !it.isException && it.isImportant }
    val exceptions = activeNetwork.filter { it.isException }
    val distinctGlobalCosmetic = globalCosmetic.distinct()

    val newSnap =
      RuleSnapshot(
        domainBlocks = domainBlocks,
        domainExceptions = domainExceptions,
        blockRules = blockRules,
        importantBlockRules = importantBlocks,
        exceptionRules = exceptions,
        globalCosmeticSelectors = distinctGlobalCosmetic,
        globalCosmeticExceptions = globalCosmeticEx,
        domainCosmeticSelectors = domainCosmetic,
        domainCosmeticExceptions = domainCosmeticEx,
        styleRules = styleRules,
        proceduralRules = proceduralRules,
        unsupportedCount = unsupported,
        totalRuleCount =
          domainBlocks.size +
            activeNetwork.size +
            distinctGlobalCosmetic.size +
            styleRules.size +
            proceduralRules.size +
            AdBlockDefaultRules.DEFAULT_AD_URL_PATTERNS.size
      )
    snapshotRef.set(newSnap)
    publishStats()
  }

  private fun buildDefaultBaselineSnapshot(): RuleSnapshot {
    val domains =
      HashMap<String, RuleCategory>(
        AdBlockDefaultRules.DEFAULT_AD_TRACKER_DOMAINS.size + AdBlockDefaultRules.DEFAULT_TRACKER_DOMAINS.size
      )
    AdBlockDefaultRules.DEFAULT_AD_TRACKER_DOMAINS.forEach { domains[it] = RuleCategory.AD }
    AdBlockDefaultRules.DEFAULT_TRACKER_DOMAINS.forEach { domains[it] = RuleCategory.PRIVACY }
    return RuleSnapshot(
      domainBlocks = domains,
      domainExceptions = emptySet(),
      blockRules = emptyList(),
      importantBlockRules = emptyList(),
      exceptionRules = emptyList(),
      globalCosmeticSelectors = AdBlockDefaultRules.DEFAULT_COSMETIC_SELECTORS,
      globalCosmeticExceptions = emptySet(),
      domainCosmeticSelectors = emptyMap(),
      domainCosmeticExceptions = emptyMap(),
      styleRules = emptyList(),
      proceduralRules = AdBlockDefaultRules.DEFAULT_PROCEDURAL_RULES,
      unsupportedCount = 0,
      totalRuleCount =
        domains.size +
          AdBlockDefaultRules.DEFAULT_AD_URL_PATTERNS.size +
          AdBlockDefaultRules.DEFAULT_COSMETIC_SELECTORS.size
    )
  }

  private fun categoryForList(entity: FilterListEntity): RuleCategory =
    when {
      entity.category.equals("Privacy", true) -> RuleCategory.PRIVACY
      entity.category.equals("Malware", true) || entity.id.contains("badware") -> RuleCategory.MALWARE
      entity.category.equals("Annoyances", true) || entity.id.contains("annoy") -> RuleCategory.ANNOYANCE
      else -> RuleCategory.AD
    }

  private fun cacheFileFor(listId: String): File? =
    filterCacheDir?.let { File(it, "${listId.replace(Regex("[^a-zA-Z0-9_-]"), "_")}.txt") }

  private fun publishStats() {
    val snap = snapshotRef.get()
    _stats.value =
      AdBlockStats(
        requestsChecked = checkedCounter.get(),
        requestsBlocked = blockedCounter.get(),
        adsBlocked = adsCounter.get(),
        trackersBlocked = trackerCounter.get(),
        malwareBlocked = malwareCounter.get(),
        annoyancesBlocked = annoyanceCounter.get(),
        popupsBlocked = popupCounter.get(),
        redirectsBlocked = redirectCounter.get(),
        allowedByException = exceptionCounter.get(),
        unsupportedRulesSkipped = snap.unsupportedCount.toLong(),
        activeRuleCount = snap.totalRuleCount
      )
  }

  companion object {
    const val GPC_HEADER_NAME = AdBlockDefaultRules.GPC_HEADER_NAME
    const val GPC_HEADER_VALUE = AdBlockDefaultRules.GPC_HEADER_VALUE

    fun defaultFilterLists(): List<FilterListEntity> = AdBlockDefaultRules.defaultFilterLists()

    fun stripTrackingParameters(rawUrl: String): String = AdBlockDefaultRules.stripTrackingParameters(rawUrl)

    fun validateUserScript(name: String, matchPattern: String, scriptCode: String): UserScriptValidationResult =
      AdBlockDefaultRules.validateUserScript(name, matchPattern, scriptCode)

    fun matchesUserScriptPattern(pattern: String, pageUrl: String): Boolean =
      AdBlockDefaultRules.matchesUserScriptPattern(pattern, pageUrl)
  }
}
