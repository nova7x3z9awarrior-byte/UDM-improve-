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
  BLOCK_REDIRECT,
  ASK_REDIRECT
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
 * with indexed host-bucket matching, Public-Suffix domain lookup, throttled stats publishing,
 * atomic snapshot swaps, and independent redirect/popup policies (BLOCK / ASK / ALLOW).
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
  private val snapshotRef = AtomicReference(AdBlockFilterParser.buildDefaultBaselineSnapshot())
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
  private val lastStatsPublishMs = AtomicLong(0L)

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
            val parsed = AdBlockFilterParser.parseFilterText(entity.id, categoryForList(entity), text)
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
          val parsed = AdBlockFilterParser.parseFilterText(updated.id, categoryForList(updated), text)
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

  fun getDesktopModeOverrideForHost(pageHost: String?): String {
    val normalized = PublicSuffixHelper.normalizeHost(pageHost) ?: return "DEFAULT"
    val rule =
      siteRuleCache[normalized]
        ?: PublicSuffixHelper.registrableDomain(normalized)?.let { siteRuleCache[it] }
        ?: return "DEFAULT"
    return rule.desktopModeOverride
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
    checkedCounter.incrementAndGet()
    if (!globalAdBlockEnabled) {
      publishStats(force = false)
      return false
    }

    val pageHost = PublicSuffixHelper.extractHost(pageUrl)
    if (isSiteDisabled(pageHost)) {
      publishStats(force = false)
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

    if (
      listCatalogMap["block_lan_intrusion"]?.enabled == true &&
      pageHost != null &&
      !PublicSuffixHelper.isPrivateOrLanHost(pageHost) &&
      PublicSuffixHelper.isPrivateOrLanHost(reqHost)
    ) {
      recordCategoryBlock(RuleCategory.PRIVACY)
      return true
    }

    // 1. $important block rules (indexed by host + generic fallback)
    findMatchedIndexedRule(
      byHost = snapshot.importantByHost,
      generic = snapshot.importantGeneric,
      fallbackAll = snapshot.importantBlockRules,
      lowerUrl = lowerUrl,
      reqHost = reqHost,
      pageHost = pageHost,
      isThirdParty = isThirdParty,
      effectiveType = effectiveType
    ) { rule ->
      !isMainFrameDoc || AdResourceType.DOCUMENT in rule.allowedTypes || rule.category == RuleCategory.MALWARE
    }?.let { matchedImportant ->
      recordCategoryBlock(matchedImportant.category)
      return true
    }

    // 2. Domain and URL @@ exception rules (indexed by host + generic fallback)
    if (matchesDomainSet(reqHost, snapshot.domainExceptions)) {
      exceptionCounter.incrementAndGet()
      publishStats(force = false)
      return false
    }
    if (
      findMatchedIndexedRule(
        byHost = snapshot.exceptionByHost,
        generic = snapshot.exceptionGeneric,
        fallbackAll = snapshot.exceptionRules,
        lowerUrl = lowerUrl,
        reqHost = reqHost,
        pageHost = pageHost,
        isThirdParty = isThirdParty,
        effectiveType = effectiveType
      ) != null
    ) {
      exceptionCounter.incrementAndGet()
      publishStats(force = false)
      return false
    }

    // 3. Domain blocklist lookup
    val domainCategory = findDomainBlockCategory(reqHost, snapshot.domainBlocks)
    if (domainCategory != null) {
      val blockMainFrameDomain = isMainFrameDoc && domainCategory == RuleCategory.MALWARE
      val allowFirstPartyMedia = isFirstParty && effectiveType == AdResourceType.MEDIA
      if ((!isMainFrameDoc || blockMainFrameDomain) && !allowFirstPartyMedia) {
        recordCategoryBlock(domainCategory)
        return true
      }
    }

    // 4. Indexed network pattern rules
    val isDirectMedia = effectiveType == AdResourceType.MEDIA
    val hasExplicitStreamingAdSignal =
      AdBlockDefaultRules.STREAMING_AD_MEDIA_MARKERS.any { lowerUrl.contains(it) }
    findMatchedIndexedRule(
      byHost = snapshot.blockByHost,
      generic = snapshot.blockGeneric,
      fallbackAll = snapshot.blockRules,
      lowerUrl = lowerUrl,
      reqHost = reqHost,
      pageHost = pageHost,
      isThirdParty = isThirdParty,
      effectiveType = effectiveType
    ) { rule ->
      if (isMainFrameDoc && AdResourceType.DOCUMENT !in rule.allowedTypes) return@findMatchedIndexedRule false
      if (isDirectMedia && !hasExplicitStreamingAdSignal && rule.domainAnchorHost == null && rule.literalNeedle == null) {
        return@findMatchedIndexedRule false
      }
      true
    }?.let { matchedRule ->
      recordCategoryBlock(matchedRule.category)
      return true
    }

    // 5. Fallback substring guard for first-party/third-party ad subresources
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

    publishStats(force = false)
    return false
  }

  private inline fun findMatchedIndexedRule(
    byHost: Map<String, List<NetworkFilterRule>>,
    generic: List<NetworkFilterRule>,
    fallbackAll: List<NetworkFilterRule>,
    lowerUrl: String,
    reqHost: String,
    pageHost: String?,
    isThirdParty: Boolean,
    effectiveType: AdResourceType,
    preFilter: (NetworkFilterRule) -> Boolean = { true }
  ): NetworkFilterRule? {
    if (byHost.isEmpty() && generic.isEmpty()) {
      for (rule in fallbackAll) {
        if (preFilter(rule) && matchesNetworkRule(rule, lowerUrl, reqHost, pageHost, isThirdParty, effectiveType)) {
          return rule
        }
      }
      return null
    }
    if (byHost.isNotEmpty()) {
      byHost[reqHost]?.forEach { rule ->
        if (preFilter(rule) && matchesNetworkRule(rule, lowerUrl, reqHost, pageHost, isThirdParty, effectiveType)) {
          return rule
        }
      }
      var idx = reqHost.indexOf('.')
      while (idx != -1) {
        val parent = reqHost.substring(idx + 1)
        byHost[parent]?.forEach { rule ->
          if (preFilter(rule) && matchesNetworkRule(rule, lowerUrl, reqHost, pageHost, isThirdParty, effectiveType)) {
            return rule
          }
        }
        idx = reqHost.indexOf('.', idx + 1)
      }
    }
    for (rule in generic) {
      if (preFilter(rule) && matchesNetworkRule(rule, lowerUrl, reqHost, pageHost, isThirdParty, effectiveType)) {
        return rule
      }
    }
    return null
  }

  private fun recordCategoryBlock(category: RuleCategory) {
    blockedCounter.incrementAndGet()
    when (category) {
      RuleCategory.AD -> adsCounter.incrementAndGet()
      RuleCategory.PRIVACY -> trackerCounter.incrementAndGet()
      RuleCategory.MALWARE -> malwareCounter.incrementAndGet()
      RuleCategory.ANNOYANCE -> annoyanceCounter.incrementAndGet()
    }
    publishStats(force = false)
  }

  fun recordPopupBlocked() {
    popupCounter.incrementAndGet()
    blockedCounter.incrementAndGet()
    publishStats(force = true)
  }

  fun recordRedirectBlocked() {
    redirectCounter.incrementAndGet()
    blockedCounter.incrementAndGet()
    publishStats(force = true)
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
   * Independent evaluation of pop-ups and redirects:
   * - Known ad/tracker/multi-hop/external app schemes are always blocked when redirectProtection is enabled.
   * - Cross-site HTTP redirects or unsolicited cross-site main-frame navigations either block directly
   *   or ask the user for confirmation via ASK_REDIRECT based on effective policy.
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
    val isSameSite =
      currentHost != null && targetHost != null && PublicSuffixHelper.isSameSite(currentHost, targetHost)
    val crossDomain = currentHost != null && targetHost != null && !isSameSite

    if (redirectProtection) {
      if (redirectHopCount >= 5 && crossDomain) {
        return NavigationDecision(NavigationAction.BLOCK_REDIRECT, "Blocked multi-hop cross-site redirect chain")
      }
      if (crossDomain && (isKnownAdPopupUrl || AdBlockDefaultRules.SUSPICIOUS_REDIRECT_PARAMS.any { lower.contains(it) })) {
        return NavigationDecision(NavigationAction.BLOCK_REDIRECT, "Blocked suspicious tracking redirect")
      }
      if (isForMainFrame && crossDomain && isRedirect && effectivePopupPolicy != "ALLOW") {
        return if (effectivePopupPolicy == "BLOCK" || (blockPopupAds && globalPopupPolicy == "BLOCK")) {
          NavigationDecision(NavigationAction.BLOCK_REDIRECT, "Blocked cross-site HTTP redirect")
        } else {
          NavigationDecision(NavigationAction.ASK_REDIRECT, "Site wants to redirect to $targetHost")
        }
      }
      if (isForMainFrame && crossDomain && !isRedirect && !hasUserGesture) {
        return if (effectivePopupPolicy == "ASK" && !isKnownAdPopupUrl) {
          NavigationDecision(NavigationAction.ASK_REDIRECT, "Site attempted an automatic redirect")
        } else {
          NavigationDecision(NavigationAction.BLOCK_REDIRECT, "Blocked unsolicited script redirect")
        }
      }
    }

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
        ?.filter { it.isNotBlank() && AdBlockFilterParser.isSafeCssSelector(it) }
        .orEmpty()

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
        val parsed = AdBlockFilterParser.parseFilterText(list.id, categoryForList(list), bodyText)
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
    publishStats(force = true)
  }

  internal fun parseRuleLineForTest(line: String): Boolean {
    val sub = AdBlockFilterParser.parseFilterText("test", RuleCategory.AD, line)
    return sub.totalParsedLines > 0
  }

  internal fun loadRawSubscriptionForTest(listId: String, bodyText: String) {
    subscriptions[listId] = AdBlockFilterParser.parseFilterText(listId, RuleCategory.AD, bodyText)
    rebuildSnapshot()
  }

  internal fun unloadSubscriptionForTest(listId: String) {
    subscriptions.remove(listId)
    rebuildSnapshot()
  }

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
    val newSnap = AdBlockFilterParser.buildSnapshotFromSubscriptions(subscriptions.values, listCatalogMap)
    snapshotRef.set(newSnap)
    publishStats(force = true)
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

  private fun publishStats(force: Boolean = false) {
    val now = System.currentTimeMillis()
    if (!force) {
      val prev = lastStatsPublishMs.get()
      if (now - prev < 350L || !lastStatsPublishMs.compareAndSet(prev, now)) {
        return
      }
    } else {
      lastStatsPublishMs.set(now)
    }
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
