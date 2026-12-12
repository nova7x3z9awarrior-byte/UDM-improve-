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
import java.net.URI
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

private enum class RuleCategory {
  AD,
  PRIVACY,
  MALWARE,
  ANNOYANCE
}

private data class NetworkFilterRule(
  val rawKey: String,
  val category: RuleCategory,
  val isException: Boolean,
  val isImportant: Boolean,
  val isPopupOnly: Boolean,
  val isBadFilter: Boolean,
  val domainAnchorHost: String?, // non-null for fast ||domain^ rules with optional modifiers
  val startAnchored: Boolean,
  val endAnchored: Boolean,
  val compiledRegex: Regex?,
  val literalNeedle: String?,
  val allowedTypes: Set<AdResourceType>,
  val blockedTypes: Set<AdResourceType>,
  val thirdPartyFilter: Boolean?, // true = 3p only, false = 1p only, null = either
  val includeDomains: Set<String>,
  val excludeDomains: Set<String>
)

private data class StyleInjectionRule(
  val selector: String,
  val declarations: String,
  val includeDomains: Set<String>,
  val excludeDomains: Set<String>
)

private data class ProceduralCosmeticRule(
  val baseSelector: String,
  val hasTextPattern: String?,
  val hasTextIgnoreCase: Boolean,
  val upwardSteps: Int,
  val upwardSelector: String?,
  val removeNode: Boolean,
  val includeDomains: Set<String>,
  val excludeDomains: Set<String>
)

private data class ParsedSubscription(
  val listId: String,
  val category: RuleCategory,
  val domainBlocks: Map<String, RuleCategory>,
  val domainExceptions: Set<String>,
  val networkRules: List<NetworkFilterRule>,
  val badFilterKeys: Set<String>,
  val globalCosmeticSelectors: List<String>,
  val globalCosmeticExceptions: Set<String>,
  val domainCosmeticSelectors: Map<String, List<String>>,
  val domainCosmeticExceptions: Map<String, Set<String>>,
  val styleRules: List<StyleInjectionRule>,
  val proceduralRules: List<ProceduralCosmeticRule>,
  val totalParsedLines: Int,
  val unsupportedCount: Int
)

private data class RuleSnapshot(
  val domainBlocks: Map<String, RuleCategory>,
  val domainExceptions: Set<String>,
  val blockRules: List<NetworkFilterRule>,
  val importantBlockRules: List<NetworkFilterRule>,
  val exceptionRules: List<NetworkFilterRule>,
  val globalCosmeticSelectors: List<String>,
  val globalCosmeticExceptions: Set<String>,
  val domainCosmeticSelectors: Map<String, List<String>>,
  val domainCosmeticExceptions: Map<String, Set<String>>,
  val styleRules: List<StyleInjectionRule>,
  val proceduralRules: List<ProceduralCosmeticRule>,
  val unsupportedCount: Int,
  val totalRuleCount: Int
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

  fun buildGpcScript(enabled: Boolean): String {
    if (!enabled) return ""
    return """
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
  }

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
    for (rule in snapshot.blockRules) {
      if (isMainFrameDoc && AdResourceType.DOCUMENT !in rule.allowedTypes) {
        continue
      }
      if (isDirectMedia && !lowerUrl.contains("vast") && !lowerUrl.contains("vpaid") && !lowerUrl.contains("preroll")) {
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
      if (!mediaExt) {
        val adHit = DEFAULT_AD_URL_PATTERNS.any { lowerUrl.contains(it) }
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
    if (targetHost != null && TRUSTED_AUTH_PAYMENT_DOMAINS.any { PublicSuffixHelper.isSameSite(targetHost, it) || targetHost.endsWith(".$it") || targetHost == it }) {
      return NavigationDecision(NavigationAction.ALLOW)
    }

    if (lower == "about:blank" && isNewWindowRequest && !hasUserGesture) {
      return NavigationDecision(NavigationAction.BLOCK_POPUP, "Blocked blank pop-up window")
    }

    val effectivePopupPolicy = getPopupPolicyForHost(currentHost, globalPopupPolicy)
    val snapshot = snapshotRef.get()
    val targetBlockedByDomain =
      targetHost != null && findDomainBlockCategory(targetHost, snapshot.domainBlocks) != null
    val isKnownAdPopupUrl = POPUP_URL_PATTERNS.any { lower.contains(it) } || targetBlockedByDomain

    // Redirect protection works independently of popup blocking
    if (redirectProtection) {
      if (redirectHopCount >= 5 && currentHost != null && targetHost != null && !PublicSuffixHelper.isSameSite(currentHost, targetHost)) {
        return NavigationDecision(NavigationAction.BLOCK_REDIRECT, "Blocked multi-hop cross-site redirect chain")
      }
      val crossDomain = currentHost != null && targetHost != null && !PublicSuffixHelper.isSameSite(currentHost, targetHost)
      if (crossDomain && (isKnownAdPopupUrl || SUSPICIOUS_REDIRECT_PARAMS.any { lower.contains(it) })) {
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

    return """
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

    return buildCombinedShieldJs(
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
        if (needle != null && (needle.length < 4 || needle in TRIVIAL_NEEDLES)) {
          unsupportedCount++
          return@forEach
        }
        if (regex != null && includeDomains.isEmpty()) {
          val matchesSafeRoot =
            SAFE_PROBE_URLS.any { probe -> runCatching { regex.containsMatchIn(probe) }.getOrDefault(false) }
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
    if (lower in DANGEROUS_ROOT_SELECTORS) return false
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
            DEFAULT_AD_URL_PATTERNS.size
      )
    snapshotRef.set(newSnap)
    publishStats()
  }

  private fun buildDefaultBaselineSnapshot(): RuleSnapshot {
    val domains = HashMap<String, RuleCategory>(DEFAULT_AD_TRACKER_DOMAINS.size + DEFAULT_TRACKER_DOMAINS.size)
    DEFAULT_AD_TRACKER_DOMAINS.forEach { domains[it] = RuleCategory.AD }
    DEFAULT_TRACKER_DOMAINS.forEach { domains[it] = RuleCategory.PRIVACY }
    return RuleSnapshot(
      domainBlocks = domains,
      domainExceptions = emptySet(),
      blockRules = emptyList(),
      importantBlockRules = emptyList(),
      exceptionRules = emptyList(),
      globalCosmeticSelectors = DEFAULT_COSMETIC_SELECTORS,
      globalCosmeticExceptions = emptySet(),
      domainCosmeticSelectors = emptyMap(),
      domainCosmeticExceptions = emptyMap(),
      styleRules = emptyList(),
      proceduralRules = DEFAULT_PROCEDURAL_RULES,
      unsupportedCount = 0,
      totalRuleCount = domains.size + DEFAULT_AD_URL_PATTERNS.size + DEFAULT_COSMETIC_SELECTORS.size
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
    /**
     * Full 7-category filter list catalog matching EasyList, uBlock Origin, AdGuard, HaGeZi, StevenBlack,
     * Dan Pollock, Peter Lowe, and 37 regional lists (plus UDM fixes).
     */
    fun defaultFilterLists(): List<FilterListEntity> {
      val list = ArrayList<FilterListEntity>(68)
      var order = 0
      fun add(
        id: String,
        name: String,
        desc: String,
        url: String,
        category: String,
        enabled: Boolean,
        ruleCount: Int
      ) {
        list.add(
          FilterListEntity(
            id = id,
            name = name,
            description = desc,
            url = url,
            category = category,
            enabled = enabled,
            isBuiltIn = true,
            ruleCount = ruleCount,
            lastUpdated = 0L,
            status = if (enabled) "Active" else "Off",
            sortOrder = order++
          )
        )
      }

      // Built in (11) - 9 enabled by default
      add("easylist", "EasyList", "Ads on most websites.", "https://easylist.to/easylist/easylist.txt", "Built in", true, 78954)
      add("ublock_filters", "uBlock Origin filters", "More ads and pop-ups that EasyList misses.", "https://ublockorigin.github.io/uAssets/filters/filters.txt", "Built in", true, 22751)
      add("easyprivacy", "EasyPrivacy", "Trackers that follow you from site to site.", "https://easylist.to/easylist/easyprivacy.txt", "Built in", true, 56988)
      add("ublock_privacy", "uBlock Origin privacy", "More trackers, and tracking added to links.", "https://ublockorigin.github.io/uAssets/filters/privacy.txt", "Built in", true, 1567)
      add("ublock_badware", "uBlock Origin badware", "Sites known for scams and malware.", "https://ublockorigin.github.io/uAssets/filters/badware.txt", "Built in", true, 4802)
      add("ublock_unbreak", "uBlock Origin unbreak", "Lets through what sites need to work.", "https://ublockorigin.github.io/uAssets/filters/unbreak.txt", "Built in", true, 2427)
      add("ublock_quick", "uBlock Origin quick fixes", "Fixes for sites the other lists break, often the same day.", "https://ublockorigin.github.io/uAssets/filters/quick-fixes.txt", "Built in", true, 303)
      add("hagezi_pro", "HaGeZi Pro: trackers and telemetry", "Tracking, telemetry and ad servers that DNS blockers catch.", "https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/adblock/pro.txt", "Built in", true, 230768)
      add("udm_fixes", "UDM fixes", "Sign-in pop-ups and \"open in app\" banners other lists miss.", "https://ublockorigin.github.io/uAssets/filters/annoyances-others.txt", "Built in", true, 11)
      add("stevenblack", "StevenBlack hosts", "A large list of ad and malware addresses. Not on your phone until you turn it on.", "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts", "Built in", false, 0)
      add("ublock_experimental", "uBlock filters – Experimental", "Experimental filter rules from uBlock Origin.", "https://ublockorigin.github.io/uAssets/filters/filters-experimental.txt", "Built in", false, 0)

      // Ads (2) - 1 enabled
      add("adguard_ads", "AdGuard – Ads", "AdGuard Base desktop and web ad blocking filters.", "https://filters.adtidy.org/extension/ublock/filters/2_without_easylist.txt", "Ads", false, 0)
      add("adguard_mobile_ads", "AdGuard – Mobile Ads", "Mobile web ad networks and redirect banners.", "https://filters.adtidy.org/extension/ublock/filters/11.txt", "Ads", true, 7981)

      // Privacy (2) - 1 enabled
      add("adguard_url_tracking", "AdGuard/uBO – URL Tracking Protection", "Strips tracking parameters from shared and opened links.", "https://filters.adtidy.org/extension/ublock/filters/17.txt", "Privacy", true, 2559)
      add("block_lan_intrusion", "Block Outsider Intrusion into LAN", "Blocks public websites from probing private LAN addresses.", "https://ublockorigin.github.io/uAssets/filters/lan-block.txt", "Privacy", false, 0)

      // Malware (2) - 1 enabled
      add("online_malicious", "Online Malicious URL Blocklist", "Known malicious distribution and drive-by URLs.", "https://malware-filter.gitlab.io/malware-filter/urlhaus-filter-online.txt", "Malware", true, 2192)
      add("phishing_blocklist", "Phishing URL Blocklist", "Verified phishing and credential harvesting domains.", "https://malware-filter.gitlab.io/malware-filter/phishing-filter.txt", "Malware", false, 0)

      // Annoyances (16) - 4 enabled
      add("adguard_cookies", "AdGuard – Cookie Notices", "Hides intrusive GDPR & consent pop-ups.", "https://filters.adtidy.org/extension/ublock/filters/18.txt", "Annoyances", true, 20948)
      add("ublock_cookies", "uBlock filters – Cookie Notices", "Additional cookie notice suppression rules.", "https://ublockorigin.github.io/uAssets/filters/annoyances-cookies.txt", "Annoyances", true, 2398)
      add("easylist_cookies", "EasyList – Cookie Notices", "Community cookie notice filter list.", "https://secure.fanboy.co.nz/fanboy-cookiemonster.txt", "Annoyances", false, 0)
      add("adguard_social", "AdGuard – Social Widgets", "Hides third-party share buttons and social embeds.", "https://filters.adtidy.org/extension/ublock/filters/4.txt", "Annoyances", false, 0)
      add("easylist_social", "EasyList – Social Widgets", "Fanboy social widget and share counter rules.", "https://easylist.to/easylist/fanboy-social.txt", "Annoyances", false, 0)
      add("fanboy_antifb", "Fanboy – Anti-Facebook", "Blocks third-party Facebook embeds and tracking widgets.", "https://www.fanboy.co.nz/fanboy-antifacebook.txt", "Annoyances", false, 0)
      add("adguard_popup_overlays", "AdGuard – Popup Overlays", "Removes full-page overlays and anti-scroll modals.", "https://filters.adtidy.org/extension/ublock/filters/19.txt", "Annoyances", true, 22745)
      add("adguard_mobile_app_banners", "AdGuard – Mobile App Banners", "Hides \"Open in app\" prompts on mobile sites.", "https://filters.adtidy.org/extension/ublock/filters/20.txt", "Annoyances", true, 5565)
      add("adguard_other_annoyances", "AdGuard – Other Annoyances", "Floating bars, survey prompts and nag dialogs.", "https://filters.adtidy.org/extension/ublock/filters/21.txt", "Annoyances", false, 0)
      add("adguard_widgets", "AdGuard – Widgets", "Support chat bubbles and third-party site widgets.", "https://filters.adtidy.org/extension/ublock/filters/22.txt", "Annoyances", false, 0)
      add("easylist_other_annoyances", "EasyList – Other Annoyances", "Fanboy's Annoyance extra UI clutter rules.", "https://secure.fanboy.co.nz/fanboy-annoyance.txt", "Annoyances", false, 0)
      add("easylist_chat", "EasyList – Chat Widgets", "Hides third-party customer support chat boxes.", "https://easylist-downloads.adblockplus.org/easylist-chat.txt", "Annoyances", false, 0)
      add("easylist_ai", "EasyList – AI Widgets", "Hides unsolicited embedded AI assistant pop-ups.", "https://easylist-downloads.adblockplus.org/easylist-ai.txt", "Annoyances", false, 0)
      add("easylist_newsletters", "EasyList – Newsletter Notices", "Hides email signup overlays and exit-intent modals.", "https://easylist-downloads.adblockplus.org/easylist-newsletters.txt", "Annoyances", false, 0)
      add("easylist_notifications", "EasyList – Notifications", "Blocks web push notification prompt overlays.", "https://easylist-downloads.adblockplus.org/easylist-notifications.txt", "Annoyances", false, 0)
      add("ublock_annoyances", "uBlock filters – Annoyances", "uBlock Origin annoyance and overlay cleanup rules.", "https://ublockorigin.github.io/uAssets/filters/annoyances.txt", "Annoyances", false, 0)

      // Multipurpose (2) - 1 enabled
      add("dan_pollock", "Dan Pollock's hosts file", "Long-running ad, tracker and shock-site hosts list.", "https://someonewhocares.org/hosts/hosts", "Multipurpose", false, 0)
      add("peter_lowe", "Peter Lowe's Ad and tracking server list", "Curated ad & tracking servers blocklist.", "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=adblockplus&showintro=0&mimetype=plaintext", "Multipurpose", true, 3579)

      // Regions (37)
      val regionalLists = listOf(
        Triple("reg_ar", "ARA: AdGuard Arabic", "https://filters.adtidy.org/extension/ublock/filters/14.txt"),
        Triple("reg_bg", "BGR: Bulgarian Adblock list", "https://stanev.org/abp/adblock_bg.txt"),
        Triple("reg_zh", "CHN: AdGuard Chinese", "https://filters.adtidy.org/extension/ublock/filters/224.txt"),
        Triple("reg_cz", "CZE, SVK: EasyList Czech and Slovak", "https://raw.githubusercontent.com/tomasko126/easylistczechandslovak/master/filters.txt"),
        Triple("reg_de", "DEU: EasyList Germany", "https://easylist.to/easylistgermany/easylistgermany.txt"),
        Triple("reg_es", "SPA: AdGuard Spanish/Portuguese", "https://filters.adtidy.org/extension/ublock/filters/9.txt"),
        Triple("reg_ee", "EST: Eesti saitidele kohandatud filter", "https://adblock.ee/list.txt"),
        Triple("reg_fa", "IRN: PersianBlocker", "https://raw.githubusercontent.com/MasterKia/PersianBlocker/main/PersianBlocker.txt"),
        Triple("reg_fi", "FIN: Adblock List for Finland", "https://raw.githubusercontent.com/finnish-easylist-addition/finnish-easylist-addition/master/Finland_adb.txt"),
        Triple("reg_fr", "FRA: AdGuard French", "https://filters.adtidy.org/extension/ublock/filters/16.txt"),
        Triple("reg_gr", "GRC: Greek AdBlock Filter", "https://www.void.gr/kargig/void-gr-filters.txt"),
        Triple("reg_he", "ISR: EasyList Hebrew", "https://raw.githubusercontent.com/easylist/EasyListHebrew/master/EasyListHebrew.txt"),
        Triple("reg_hu", "HUN: hufilter", "https://raw.githubusercontent.com/hufilter/hufilter/master/hufilter-ublock.txt"),
        Triple("reg_id", "IDN, MYS: ABPindo", "https://raw.githubusercontent.com/ABPindo/indonesianadblockrules/master/subscriptions/abpindo.txt"),
        Triple("reg_in", "IND: IndianList", "https://easylist-downloads.adblockplus.org/indianlist.txt"),
        Triple("reg_is", "ISL: Icelandic Adblock List", "https://adblock.gardar.net/is.abp.txt"),
        Triple("reg_it", "ITA: EasyList Italy", "https://easylist-downloads.adblockplus.org/easylistitaly.txt"),
        Triple("reg_jp", "JPN: AdGuard Japanese", "https://filters.adtidy.org/extension/ublock/filters/7.txt"),
        Triple("reg_kr", "KOR: List-KR", "https://cdn.jsdelivr.net/gh/List-KR/List-KR@latest/filter.txt"),
        Triple("reg_lt", "LTU: EasyList Lithuania", "https://raw.githubusercontent.com/EasyList-Lithuania/easylist_lithuania/master/easylistlithuania.txt"),
        Triple("reg_lv", "LVA: Latvian List", "https://raw.githubusercontent.com/Latvian-List/adblock-latvian/master/lists/latvian-list.txt"),
        Triple("reg_mk", "MKD: Macedonian adBlock Filters", "https://raw.githubusercontent.com/tomek89/Macedonian-adBlock-Filters/master/Filters"),
        Triple("reg_nl", "NLD: AdGuard Dutch", "https://filters.adtidy.org/extension/ublock/filters/8.txt"),
        Triple("reg_no", "NOR: Dandelion Sprout's Nordic Filters", "https://raw.githubusercontent.com/DandelionSprout/adfilt/master/NorwegianList.txt"),
        Triple("reg_pl", "POL: Oficjalne Polskie Filtry do AdBlocka", "https://raw.githubusercontent.com/MajkiIT/polish-ads-filter/master/polish-adblock-filters/adblock.txt"),
        Triple("reg_pt", "PRT, BRA: EasyList Portuguese", "https://easylist-downloads.adblockplus.org/easylistportuguese.txt"),
        Triple("reg_ro", "ROU: ROList", "https://www.zoso.ro/pages/rolist.txt"),
        Triple("reg_ru", "RUS: AdGuard Russian", "https://filters.adtidy.org/extension/ublock/filters/1.txt"),
        Triple("reg_se", "SWE: Frellwit's Swedish Filter", "https://raw.githubusercontent.com/lassekongo83/Frellwits-filter-lists/master/Frellwits-Swedish-Filter.txt"),
        Triple("reg_th", "THA: EasyList Thailand", "https://raw.githubusercontent.com/easylist-thailand/easylist-thailand/master/subscription/easylist-thailand.txt"),
        Triple("reg_tr", "TUR: AdGuard Turkish", "https://filters.adtidy.org/extension/ublock/filters/13.txt"),
        Triple("reg_ua", "UKR: AdGuard Ukrainian", "https://filters.adtidy.org/extension/ublock/filters/23.txt"),
        Triple("reg_vn", "VNM: ABPVN List", "https://raw.githubusercontent.com/abpvn/abpvn/master/filter/abpvn.txt"),
        Triple("reg_cjx", "CHN: CJX's Annoyances", "https://raw.githubusercontent.com/cjx82630/cjxlist/master/cjx-annoyance.txt"),
        Triple("reg_fr_el", "FRA: Liste FR", "https://easylist-downloads.adblockplus.org/liste_fr.txt"),
        Triple("reg_es_el", "SPA: EasyList Spanish", "https://easylist-downloads.adblockplus.org/easylistspanish.txt"),
        Triple("reg_kr_yous", "KOR: YousList", "https://raw.githubusercontent.com/yous/YousList/master/youslist.txt")
      )
      regionalLists.forEach { (id, name, url) ->
        add(id, name, "Regional filter list", url, "Regions", false, 0)
      }
      return list
    }

    private val DANGEROUS_ROOT_SELECTORS = setOf(
      "*", "html", "body", "head", "main", "article", "section", "header", "footer", "nav",
      "div", "span", "p", "a", "ul", "ol", "li", "img", "iframe", "video", "audio",
      "#app", "#root", "#__next", "#main", "#content", "#page", ".container", ".wrapper", ".content", ".page"
    )

    private val TRIVIAL_NEEDLES = setOf(
      "http://", "https://", "http", "https", "://", ".com", ".net", ".org", "www.", "html", "index"
    )

    private val SAFE_PROBE_URLS = listOf(
      "https://example.com/",
      "https://www.google.com/search?q=test",
      "https://en.wikipedia.org/wiki/Main_Page"
    )

    private val TRUSTED_AUTH_PAYMENT_DOMAINS = setOf(
      "accounts.google.com", "login.microsoftonline.com", "appleid.apple.com",
      "github.com", "checkout.stripe.com", "paypal.com", "auth0.com", "okta.com"
    )

    private val DEFAULT_AD_TRACKER_DOMAINS = setOf(
      "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
      "pagead2.googlesyndication.com", "adnxs.com", "adsrvr.org", "advertising.com",
      "taboola.com", "outbrain.com", "mgid.com", "revcontent.com", "criteo.com",
      "pubmatic.com", "rubiconproject.com", "openx.net", "casalemedia.com", "smartadserver.com",
      "popads.net", "popcash.net", "propellerads.com", "propellerclick.com", "onclickads.net",
      "onclkds.com", "acscdn.com", "clickadu.com", "galaksion.com", "evadav.com",
      "rollerads.com", "richpush.co", "pushame.com", "izooto.com", "monetag.com",
      "exoclick.com", "exosrv.com", "realsrv.com", "magsrv.com", "tsyndicate.com",
      "juicyads.com", "trafficjunky.net", "trafficstars.com", "ero-advertising.com",
      "plugrush.com", "adtng.com", "adxpansion.com", "adsterra.com", "highperformanceformat.com",
      "profitabledisplaynetwork.com", "profitablecpmrate.com", "admaven.com", "ad-maven.com",
      "adcash.com", "bidgear.com", "a-ads.com", "bidvertiser.com", "hilltopads.net",
      "alwingulla.com", "thaudray.com", "betteradsystem.com", "twinrdengine.com",
      "popmyads.com", "adskeeper.com", "clickaine.com", "pubfuture.com",
      "shorte.st", "adf.ly", "ouo.io", "shrinkme.io", "linkvertise.com",
      "zedo.com", "media.net", "amazon-adsystem.com", "moatads.com",
      "scorecardresearch.com", "quantserve.com", "yieldmo.com", "teads.tv",
      "3lift.com", "sharethrough.com", "triplelift.com", "smaato.net", "inmobi.com",
      "unityads.unity3d.com", "applovin.com", "vungle.com", "ironsrc.com", "chartboost.com",
      "coinhive.com", "coin-hive.com", "jsecoin.com", "minero.cc",
      "imasdk.googleapis.com", "spotxchange.com", "springserve.com", "lkqd.net",
      "vidazoo.com", "aniview.com", "connatix.com", "reklamstore.com", "adspyglass.com",
      "trafficforce.com", "popunderjs.com", "onclickperformance.com", "dolohen.com",
      "wpadmngr.com", "adxadserv.com", "jads.co", "bebi.com", "dtscout.com",
      "pushwhy.com", "notifpush.com"
    )

    private val DEFAULT_TRACKER_DOMAINS = setOf(
      "google-analytics.com", "googletagmanager.com", "analytics.google.com",
      "connect.facebook.net", "pixel.facebook.com", "analytics.tiktok.com",
      "ads-twitter.com", "analytics.twitter.com", "bat.bing.com",
      "hotjar.com", "fullstory.com", "mixpanel.com", "segment.io", "segment.com",
      "amplitude.com", "sentry.io", "newrelic.com", "bugsnag.com",
      "branch.io", "appsflyer.com", "adjust.com", "kochava.com", "clarity.ms",
      "omtrdc.net", "demdex.net", "krxd.net", "bluekai.com", "rlcdn.com", "tapad.com"
    )

    private val DEFAULT_AD_URL_PATTERNS = listOf(
      "/pagead/", "/adserver", "/adserve", "/adframe", "/adbanner", "/popunder",
      "/pop.js", "/pu.js", "/pop.php", "/popup", "popunder.js", "/afu.php",
      "/adredirect", "/aclick", "/vast.xml", "/vast?", "/vpaid", "/preroll",
      "ima3.js", "/clicktrack", "zoneid=", "googlesyndication", "doubleclick",
      "/pixel.gif", "/beacon?", "analytics.js", "gtag/js", "fbevents.js"
    )

    private val POPUP_URL_PATTERNS = listOf(
      "popunder", "/pop.js", "/pu.js", "/pop.php", "/popup", "/afu.php",
      "/adredirect", "/redirect.php", "/go.php", "/out.php", "/clicktrack",
      "popads", "popcash", "propeller", "onclk", "adsterra", "admaven", "magsrv",
      "realsrv", "exoclick", "exosrv", "tsyndicate", "clickadu", "monetag",
      "adspyglass", "wpadmngr", "dolohen"
    )

    private val SUSPICIOUS_REDIRECT_PARAMS = listOf(
      "zoneid=", "clickid=", "click_id=", "subid=", "sub_id=", "aff_id=", "aff_sub=",
      "bannerid=", "campaignid=", "offer_id=", "partner_id=", "pub_id=", "adurl=",
      "pop=", "clk=", "utm_medium=cpc"
    )

    private val DEFAULT_COSMETIC_SELECTORS = listOf(
      "ins.adsbygoogle",
      "[data-google-query-id]",
      "[id^='google_ads_']",
      "[id^='div-gpt-ad']",
      "[data-ad-slot]",
      "[data-ad-unit]",
      "[data-ad-client]",
      "[class*='adsbygoogle']",
      ".ad-banner",
      ".ad-container",
      ".ad-wrapper",
      ".ad-slot",
      ".ad-placeholder",
      ".ad-leaderboard",
      ".ad-sidebar",
      ".ad-sticky",
      ".sticky-ad",
      ".floating-ad",
      ".ad-overlay",
      "#ad-overlay",
      "[class*='overlay-ad']",
      "[id*='overlay-ad']",
      "[class*='video-ad']",
      "[class*='vast-']",
      "[id*='vast-']",
      ".jw-ad",
      ".vjs-ad-control-bar",
      "div[id*='popunder']",
      "div[class*='popunder']",
      "iframe[src*='doubleclick']",
      "iframe[src*='googlesyndication']",
      "iframe[src*='popads']",
      "iframe[src*='exoclick']",
      "iframe[src*='adsterra']",
      "iframe[src*='magsrv']",
      "iframe[src*='tsyndicate']",
      ".taboola-widget",
      "[id^='taboola-']",
      ".OUTBRAIN",
      "[data-widget-id*='outbrain']",
      ".mgbox",
      ".sponsored-content",
      ".cookie-consent-banner",
      "#onetrust-banner-sdk",
      ".fc-consent-root",
      ".qc-cmp2-container",
      ".app-install-banner",
      "[aria-label='Advertisement']",
      "[aria-label='Sponsored']"
    )

    private val DEFAULT_PROCEDURAL_RULES = listOf(
      ProceduralCosmeticRule(
        baseSelector = "div, aside, section",
        hasTextPattern = "disable your ad ?blocker|turn off ad ?block|please disable adblock|ad ?blocker detected",
        hasTextIgnoreCase = true,
        upwardSteps = 2,
        upwardSelector = "[class*='modal'], [class*='overlay'], [class*='backdrop'], [id*='adblock']",
        removeNode = false,
        includeDomains = emptySet(),
        excludeDomains = emptySet()
      )
    )

    private fun buildCombinedShieldJs(
      popupGuardEnabled: Boolean,
      layoutCollapseEnabled: Boolean,
      proceduralRulesJson: String
    ): String {
      return """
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

          var adPattern = /(popunder|popads|popcash|propeller|onclk|adsterra|admaven|magsrv|realsrv|exoclick|exosrv|tsyndicate|clickadu|monetag|doubleclick|googlesyndication|googleadservices|adnxs|taboola|outbrain|mgid|criteo|pubmatic|rubicon|openx|adspyglass|wpadmngr|dolohen|afu\.php|zoneid=|clickid=|click_id=|subid=|aff_id=|offer_id=|\/pagead\/|\/adserver|\/adframe|\/pop\.js|\/pu\.js|\/pop\.php|\/vast|\/vpaid|\/preroll)/i;
          var adTokenRe = /(^|[-_\s])(ad|ads|advert|advertisement|adslot|ad-slot|ad-box|ad-unit|ad-wrap|ad-wrapper|ad-banner|banner-ad|ad-container|ad-placeholder|adsbygoogle|gpt-ad|taboola|outbrain|mgid|sponsored-ad|promo-ad|sticky-ad|floating-ad|popunder|anti-adblock|adb-modal|adb-overlay)([-_\s]|${'$'})/i;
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
              if (cls.indexOf('ad-') !== -1 || cls.indexOf('pop') !== -1 || cls.indexOf('close-ad') !== -1) return false;
              return true;
            }
            if (el.closest && el.closest('button, .vjs-control-bar, .vjs-big-play-button, .vjs-play-control, .vjs-fullscreen-control, .jw-controls, .jw-icon, .plyr__controls, .plyr__control, .ytp-button, .ytp-chrome-bottom')) {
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
              if (el.querySelector('video, audio, form, input[type="password"], nav, .video-js, .jwplayer, .plyr, #movie_player, .html5-video-player')) {
                return true;
              }
              var iframes = el.querySelectorAll('iframe');
              for (var i = 0; i < iframes.length; i++) {
                var ifr = iframes[i];
                if (ifr.getAttribute('data-udm-collapsed') === '1') continue;
                var isrc = (ifr.getAttribute('src') || ifr.src || '').toLowerCase();
                if (isrc && !isUrlMarkedBlocked(isrc) && isrc !== 'about:blank' &&
                    (isrc.indexOf('youtube.com/embed') !== -1 || isrc.indexOf('vimeo.com') !== -1 ||
                     isrc.indexOf('dailymotion') !== -1 || isrc.indexOf('player') !== -1 ||
                     isrc.indexOf('stripe') !== -1 || isrc.indexOf('captcha') !== -1)) {
                  return true;
                }
              }
            }

            var txt = (el.textContent || '').trim();
            if (txt.length > 48 && !adTextLabelRe.test(txt)) {
              // Reject protecting only if explicitly identified anti-adblock modal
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

              // Only collapse structural wrapper if it either carries ad signals or has reserved empty height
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

            var clsId = (typeof iframe.className === 'string' ? iframe.className : '') + ' ' + (iframe.id || '') + ' ' + (iframe.name || '');
            var hasAdAttr = adTokenRe.test(clsId) || (iframe.id && iframe.id.indexOf('google_ads_') === 0);
            var r = iframe.getBoundingClientRect ? iframe.getBoundingClientRect() : { width: 0, height: 0 };
            var sizeKey = Math.round(r.width) + 'x' + Math.round(r.height);
            var isIabSlot = !!iabAdSizes[sizeKey];

            // Same-origin or about:blank empty iframe (e.g. our blocked 200 OK empty body!)
            var isEmptyDoc = false;
            try {
              if (iframe.contentDocument && iframe.contentDocument.body) {
                var body = iframe.contentDocument.body;
                if (body.children.length === 0 && (body.textContent || '').trim().length === 0) {
                  isEmptyDoc = true;
                }
              }
            } catch(e) {
              // Cross-origin: only collapse if ad src or explicitly inside an ad slot & unloaded
            }
            if (isEmptyDoc && (hasAdAttr || isIabSlot || !src || src === 'about:blank')) {
              // Verify parent or iframe carries at least one ad hint before hiding empty about:blank
              var pCls = iframe.parentElement ? ((typeof iframe.parentElement.className === 'string' ? iframe.parentElement.className : '') + ' ' + (iframe.parentElement.id || '')) : '';
              if (hasAdAttr || isIabSlot || adTokenRe.test(pCls)) return true;
            }
            return false;
          }

          function evaluateSingleCandidate(el) {
            if (!el || el.nodeType !== 1) return;
            if (el.tagName === 'HTML' || el.tagName === 'BODY' || el.tagName === 'SCRIPT' || el.tagName === 'STYLE') return;

            var alreadyHiddenByCss = false;
            try {
              var st = win.getComputedStyle(el);
              alreadyHiddenByCss = st && st.display === 'none';
            } catch(e) {}

            // Case 1: Already hidden by injected cosmetic CSS rules -> ensure parents collapse too
            if (alreadyHiddenByCss) {
              if (el.getAttribute('data-udm-collapsed') !== '1') {
                el.setAttribute('data-udm-collapsed', '1');
                collapseParentChain(el);
              }
              return;
            }

            if (evaluatedSet && evaluatedSet.has(el) && el.tagName !== 'IFRAME') return;
            if (evaluatedSet) evaluatedSet.add(el);

            var tag = el.tagName;
            if (tag === 'IFRAME') {
              var src = el.getAttribute('src') || el.src || '';
              if (isConfirmedEmptyAdIframe(el)) {
                if (collapseNode(el, src || 'empty-ad-iframe')) {
                  collapseParentChain(el);
                }
                return;
              }
              try {
                if (win.__udmShieldCfg.popupGuard && el.contentDocument && el.contentWindow) {
                  installUdmShield(el.contentDocument, el.contentWindow);
                }
              } catch(err) {}
              return;
            }

            if (tag === 'IMG' || tag === 'EMBED' || tag === 'OBJECT') {
              var mSrc = el.getAttribute('src') || el.getAttribute('data') || '';
              if (isUrlMarkedBlocked(mSrc)) {
                if (collapseNode(el, mSrc)) collapseParentChain(el);
              }
              return;
            }

            if (tag === 'INS') {
              var cls = (typeof el.className === 'string' ? el.className : '');
              if (cls.indexOf('adsbygoogle') !== -1 || el.hasAttribute('data-ad-client') || el.hasAttribute('data-ad-slot')) {
                var emptyIns = !el.querySelector('iframe:not([data-udm-collapsed])') || (el.textContent || '').trim().length === 0;
                if (emptyIns && collapseNode(el, 'empty-adsbygoogle')) {
                  collapseParentChain(el);
                }
              }
              return;
            }

            var elClsId = ((typeof el.className === 'string' ? el.className : '') + ' ' + (el.id || '')).trim();
            var hasExplicitAdMeta = adTokenRe.test(elClsId) || el.hasAttribute('data-ad-slot') ||
              el.hasAttribute('data-google-query-id') || el.hasAttribute('data-ad-unit') ||
              (el.getAttribute && (el.getAttribute('aria-label') === 'Advertisement' || el.getAttribute('aria-label') === 'Sponsored'));

            if (hasExplicitAdMeta && !hasProtectedContent(el)) {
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

          // --- Popup & Overlay Clickjack Protection (only when popupGuard == true) ---
          var lastTrustedTapAt = 0;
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
                return {
                  closed: true,
                  focus: function() {}, blur: function() {}, close: function() {}, postMessage: function() {},
                  document: { write: function() {}, open: function() {}, close: function() {} },
                  location: { href: strUrl, replace: function() {}, assign: function() {} }
                };
              }
              var recentUserTap = (Date.now() - lastTrustedTapAt) <= 1500;
              if (recentUserTap && (isSameSiteUrl(strUrl) || origWindowOpen)) {
                return origWindowOpen ? origWindowOpen.apply(win, arguments) : null;
              }
              notifyBlocked(strUrl);
              return {
                closed: true,
                focus: function() {}, blur: function() {}, close: function() {}, postMessage: function() {},
                document: { write: function() {}, open: function() {}, close: function() {} },
                location: { href: strUrl, replace: function() {}, assign: function() {} }
              };
            };

            if (win.HTMLAnchorElement && win.HTMLAnchorElement.prototype) {
              var origAnchorClick = win.HTMLAnchorElement.prototype.click;
              win.HTMLAnchorElement.prototype.click = function() {
                if (win.__udmShieldCfg && win.__udmShieldCfg.popupGuard) {
                  var href = this.href || '';
                  var target = (this.target || '').toLowerCase();
                  var recentUserTap = (Date.now() - lastTrustedTapAt) <= 1500;
                  if (adPattern.test(href) || (target === '_blank' && !recentUserTap)) {
                    notifyBlocked(href);
                    return;
                  }
                }
                return origAnchorClick.apply(this, arguments);
              };
            }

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
              if ((coversVideo && z >= 20) || z >= 999) return true;
            }
            return false;
          }

          function guardEvent(ev) {
            if (ev.isTrusted) {
              lastTrustedTapAt = Date.now();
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
              var selector = 'iframe, ins, img[src], aside, [id*="ad"], [class*="ad"], [data-ad-slot], [data-ad-unit], [data-ad-client], [data-google-query-id], [aria-label="Advertisement"], [aria-label="Sponsored"]';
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
              var overlays = doc.querySelectorAll('a[target="_blank"], div[style*="z-index"], div[style*="position: fixed"], div[style*="position:fixed"], iframe[src]');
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
              for (var i = 0; i < addedNodes.length && pendingNodes.length < 120; i++) {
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
                var batch = pendingNodes.splice(0, 120);
                if (doFull || batch.length > 0) {
                  sweepTargetedCandidates(doFull ? null : batch);
                }
              });
            }, 90);
          }

          function attachObserverOnce() {
            var root = doc.documentElement || doc.body;
            if (docObserver || !root || !win.MutationObserver) return;
            docObserver = new win.MutationObserver(function(mutations) {
              var collected = [];
              var fullNeeded = false;
              for (var i = 0; i < mutations.length; i++) {
                var m = mutations[i];
                if (m.type === 'childList') {
                  for (var j = 0; j < m.addedNodes.length; j++) {
                    var n = m.addedNodes[j];
                    if (n.nodeType === 1 && n.tagName !== 'SCRIPT' && n.tagName !== 'STYLE') {
                      collected.push(n);
                    }
                  }
                } else if (m.type === 'attributes' && m.target && m.target.nodeType === 1) {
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
            win.setTimeout(function() { sweepTargetedCandidates(null); }, 650);
            win.setTimeout(function() { sweepTargetedCandidates(null); }, 1800);
          }, { once: true });

          win.addEventListener('pagehide', cleanupLifecycle, { once: true });
          win.addEventListener('beforeunload', cleanupLifecycle, { once: true });
        } catch(e) {}
      })(document, window);
      """.trimIndent()
    }

    const val GPC_HEADER_NAME = "Sec-GPC"
    const val GPC_HEADER_VALUE = "1"

    private val TRACKING_QUERY_PARAMS = setOf(
      "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "utm_id",
      "utm_source_platform", "utm_creative_format", "utm_marketing_tactic",
      "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "yclid",
      "mc_cid", "mc_eid", "igshid", "si", "_hsenc", "_hsmi", "mkt_tok",
      "vero_conv", "vero_id", "oly_enc_id", "oly_anon_id", "spm", "scm",
      "ref_src", "ref_url", "_ga", "_gl", "wickedid", "twclid"
    )

    private val PROTECTED_AUTH_PARAMS = setOf(
      "code", "state", "nonce", "token", "access_token", "id_token", "client_id",
      "redirect_uri", "sig", "signature", "expires", "policy", "key", "auth",
      "checkout", "session", "session_id", "payment_intent"
    )

    fun stripTrackingParameters(rawUrl: String): String {
      if (!rawUrl.startsWith("http://", true) && !rawUrl.startsWith("https://", true)) return rawUrl
      val qIdx = rawUrl.indexOf('?')
      if (qIdx < 0) return rawUrl

      val host = PublicSuffixHelper.extractHost(rawUrl)
      if (host != null && TRUSTED_AUTH_PAYMENT_DOMAINS.any { host == it || host.endsWith(".$it") }) {
        return rawUrl
      }

      val hashIdx = rawUrl.indexOf('#', startIndex = qIdx)
      val prefix = rawUrl.substring(0, qIdx)
      val query = if (hashIdx >= 0) rawUrl.substring(qIdx + 1, hashIdx) else rawUrl.substring(qIdx + 1)
      val fragment = if (hashIdx >= 0) rawUrl.substring(hashIdx) else ""
      if (query.isEmpty()) return rawUrl

      val parts = query.split('&').filter { it.isNotEmpty() }
      val kept = ArrayList<String>(parts.size)
      var removedAny = false
      for (part in parts) {
        val eqIdx = part.indexOf('=')
        val key = (if (eqIdx >= 0) part.substring(0, eqIdx) else part).lowercase()
        if (key in TRACKING_QUERY_PARAMS && key !in PROTECTED_AUTH_PARAMS) {
          removedAny = true
        } else {
          kept.add(part)
        }
      }
      if (!removedAny) return rawUrl
      return if (kept.isEmpty()) "$prefix$fragment" else "$prefix?${kept.joinToString("&")}$fragment"
    }

    fun validateUserScript(name: String, matchPattern: String, scriptCode: String): UserScriptValidationResult {
      if (name.trim().isBlank()) {
        return UserScriptValidationResult(false, "Script name cannot be empty.")
      }
      val pat = matchPattern.trim()
      if (pat.isBlank() || pat == "*" || pat == "*://*/*" || pat == "http://*/*" || pat == "https://*/*") {
        return UserScriptValidationResult(false, "Specify a site pattern (for example https://example.com/* or *.example.com).")
      }
      val hostToken =
        pat.removePrefix("https://").removePrefix("http://").removePrefix("*://").substringBefore('/')
          .substringBefore(':')
      if (hostToken.isBlank() || (!hostToken.contains('.') && hostToken != "localhost")) {
        return UserScriptValidationResult(false, "Enter a valid domain pattern such as *.example.com or https://example.com/*.")
      }
      val code = scriptCode.trim()
      if (code.isBlank()) {
        return UserScriptValidationResult(false, "Script code cannot be empty.")
      }
      if (code.length > 65_536) {
        return UserScriptValidationResult(false, "Script exceeds 64 KB safety limit.")
      }
      return UserScriptValidationResult(true)
    }

    fun matchesUserScriptPattern(pattern: String, pageUrl: String): Boolean {
      val pat = pattern.trim()
      if (pat.isBlank()) return false
      if (!pageUrl.startsWith("http://", true) && !pageUrl.startsWith("https://", true)) return false
      val uri = runCatching { URI(pageUrl) }.getOrNull() ?: return false
      val pageHost = uri.host?.lowercase() ?: return false
      val pageScheme = uri.scheme?.lowercase() ?: "https"
      val pagePath = (uri.rawPath ?: "/").ifEmpty { "/" }

      // Bare domain or *.domain shorthand
      if (!pat.contains("://")) {
        val cleanDom = pat.substringBefore('/').lowercase().removePrefix("*.")
        val patIsWildcard = pat.startsWith("*.")
        val hostOk =
          if (patIsWildcard) pageHost == cleanDom || pageHost.endsWith(".$cleanDom")
          else pageHost == cleanDom
        if (!hostOk) return false
        val pathPart = if (pat.contains('/')) "/" + pat.substringAfter('/') else "/*"
        return globMatches(pathPart, pagePath)
      }

      val patScheme = pat.substringBefore("://").lowercase()
      if (patScheme != "*" && patScheme != pageScheme) return false
      val rest = pat.substringAfter("://")
      val patHost = rest.substringBefore('/').substringBefore(':').lowercase()
      val patPath = if (rest.contains('/')) "/" + rest.substringAfter('/') else "/*"

      val hostOk =
        if (patHost.startsWith("*.")) {
          val base = patHost.removePrefix("*.")
          pageHost == base || pageHost.endsWith(".$base")
        } else {
          pageHost == patHost
        }
      if (!hostOk) return false
      return globMatches(patPath, pagePath)
    }

    private fun globMatches(glob: String, candidate: String): Boolean {
      if (glob == "*" || glob == "/*") return true
      val regexStr = buildString {
        append('^')
        for (ch in glob) {
          when (ch) {
            '*' -> append(".*")
            '?' -> append('.')
            '.', '+', '$', '^', '(', ')', '[', ']', '{', '}', '|', '\\' -> append('\\').append(ch)
            else -> append(ch)
          }
        }
        append('$')
      }
      return runCatching { Regex(regexStr, RegexOption.IGNORE_CASE).matches(candidate) }.getOrDefault(false)
    }
  }
}
