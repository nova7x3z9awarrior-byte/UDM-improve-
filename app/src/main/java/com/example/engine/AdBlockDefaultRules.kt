package com.example.engine

import com.example.data.FilterListEntity
import java.net.URI

internal enum class RuleCategory {
  AD,
  PRIVACY,
  MALWARE,
  ANNOYANCE
}

internal data class NetworkFilterRule(
  val rawKey: String,
  val category: RuleCategory,
  val isException: Boolean,
  val isImportant: Boolean,
  val isPopupOnly: Boolean,
  val isBadFilter: Boolean,
  val domainAnchorHost: String?,
  val startAnchored: Boolean,
  val endAnchored: Boolean,
  val compiledRegex: Regex?,
  val literalNeedle: String?,
  val allowedTypes: Set<AdResourceType>,
  val blockedTypes: Set<AdResourceType>,
  val thirdPartyFilter: Boolean?,
  val includeDomains: Set<String>,
  val excludeDomains: Set<String>
)

internal data class StyleInjectionRule(
  val selector: String,
  val declarations: String,
  val includeDomains: Set<String>,
  val excludeDomains: Set<String>
)

internal data class ProceduralCosmeticRule(
  val baseSelector: String,
  val hasTextPattern: String?,
  val hasTextIgnoreCase: Boolean,
  val upwardSteps: Int,
  val upwardSelector: String?,
  val removeNode: Boolean,
  val includeDomains: Set<String>,
  val excludeDomains: Set<String>
)

internal data class ParsedSubscription(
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

internal data class RuleSnapshot(
  val domainBlocks: Map<String, RuleCategory>,
  val domainExceptions: Set<String>,
  val blockRules: List<NetworkFilterRule>,
  val importantBlockRules: List<NetworkFilterRule>,
  val exceptionRules: List<NetworkFilterRule>,
  val blockByHost: Map<String, List<NetworkFilterRule>> = emptyMap(),
  val blockGeneric: List<NetworkFilterRule> = emptyList(),
  val importantByHost: Map<String, List<NetworkFilterRule>> = emptyMap(),
  val importantGeneric: List<NetworkFilterRule> = emptyList(),
  val exceptionByHost: Map<String, List<NetworkFilterRule>> = emptyMap(),
  val exceptionGeneric: List<NetworkFilterRule> = emptyList(),
  val globalCosmeticSelectors: List<String>,
  val globalCosmeticExceptions: Set<String>,
  val domainCosmeticSelectors: Map<String, List<String>>,
  val domainCosmeticExceptions: Map<String, Set<String>>,
  val styleRules: List<StyleInjectionRule>,
  val proceduralRules: List<ProceduralCosmeticRule>,
  val unsupportedCount: Int,
  val totalRuleCount: Int
)

internal object AdBlockDefaultRules {

  const val GPC_HEADER_NAME = "Sec-GPC"
  const val GPC_HEADER_VALUE = "1"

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

  val DANGEROUS_ROOT_SELECTORS = setOf(
    "*", "html", "body", "head", "main", "article", "section", "header", "footer", "nav",
    "div", "span", "p", "a", "ul", "ol", "li", "img", "iframe", "video", "audio",
    "#app", "#root", "#__next", "#main", "#content", "#page", ".container", ".wrapper", ".content", ".page"
  )

  val TRIVIAL_NEEDLES = setOf(
    "http://", "https://", "http", "https", "://", ".com", ".net", ".org", "www.", "html", "index"
  )

  val SAFE_PROBE_URLS = listOf(
    "https://example.com/",
    "https://www.google.com/search?q=test",
    "https://en.wikipedia.org/wiki/Main_Page"
  )

  val TRUSTED_AUTH_PAYMENT_DOMAINS = setOf(
    "accounts.google.com", "login.microsoftonline.com", "appleid.apple.com",
    "github.com", "checkout.stripe.com", "paypal.com", "auth0.com", "okta.com"
  )

  val DEFAULT_AD_TRACKER_DOMAINS = setOf(
    "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
    "pagead2.googlesyndication.com", "adnxs.com", "adsrvr.org", "advertising.com",
    "taboola.com", "outbrain.com", "mgid.com", "revcontent.com", "criteo.com",
    "pubmatic.com", "rubiconproject.com", "openx.net", "casalemedia.com", "smartadserver.com",
    "popads.net", "popcash.net", "propellerads.com", "propellerclick.com", "onclickads.net",
    "onclkds.com", "acscdn.com", "clickadu.com", "galaksion.com", "evadav.com",
    "rollerads.com", "richpush.co", "pushame.com", "izooto.com", "monetag.com",
    "exoclick.com", "exosrv.com", "realsrv.com", "magsrv.com", "tsyndicate.com", "tsyndicate.net",
    "juicyads.com", "trafficjunky.net", "trafficjunky.com", "trafficstars.com", "ero-advertising.com",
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
    "imasdk.googleapis.com", "spotxchange.com", "spotx.tv", "springserve.com", "lkqd.net",
    "vidazoo.com", "aniview.com", "connatix.com", "vidoomy.com", "reklamstore.com", "adspyglass.com",
    "trafficforce.com", "popunderjs.com", "onclickperformance.com", "dolohen.com",
    "wpadmngr.com", "adxadserv.com", "jads.co", "bebi.com", "dtscout.com",
    "pushwhy.com", "notifpush.com", "adform.net", "bidswitch.net", "bidr.io",
    "onetag-sys.com", "ad-delivery.net", "getadmiral.com", "blockthrough.com",
    "btloader.com", "adthrive.com", "mediavine.com"
  )

  val DEFAULT_TRACKER_DOMAINS = setOf(
    "google-analytics.com", "googletagmanager.com", "analytics.google.com",
    "connect.facebook.net", "pixel.facebook.com", "analytics.tiktok.com",
    "ads-twitter.com", "analytics.twitter.com", "bat.bing.com",
    "hotjar.com", "fullstory.com", "mixpanel.com", "segment.io", "segment.com",
    "amplitude.com", "sentry.io", "newrelic.com", "bugsnag.com",
    "branch.io", "appsflyer.com", "adjust.com", "kochava.com", "clarity.ms",
    "omtrdc.net", "demdex.net", "krxd.net", "bluekai.com", "rlcdn.com", "tapad.com"
  )

  val DEFAULT_AD_URL_PATTERNS = listOf(
    "/pagead/", "/adserver", "/adserve", "/adframe", "/adbanner", "/popunder",
    "/pop.js", "/pu.js", "/pop.php", "/popup", "popunder.js", "/afu.php", "/apu.php", "/afr.php",
    "/adredirect", "/aclick", "/vast.xml", "/vast?", "/vast/", "/vpaid", "/preroll", "/midroll", "/postroll",
    "/ad_break", "/adbreak", "/adtag", "/ad_tag", "ima3.js", "imasdk", "/clicktrack", "zoneid=",
    "googlesyndication", "doubleclick", "getadmiral", "blockadblock", "fuckadblock",
    "/pixel.gif", "/beacon?", "analytics.js", "gtag/js", "fbevents.js"
  )

  val STREAMING_AD_MEDIA_MARKERS = listOf(
    "vast", "vpaid", "preroll", "midroll", "postroll", "ad_video", "video-ad", "adserver", "adbreak"
  )

  val POPUP_URL_PATTERNS = listOf(
    "popunder", "/pop.js", "/pu.js", "/pop.php", "/popup", "/afu.php", "/apu.php", "/afr.php",
    "/adredirect", "/redirect.php", "/go.php", "/out.php", "/clicktrack",
    "popads", "popcash", "propeller", "onclk", "onclick", "adsterra", "admaven", "magsrv",
    "realsrv", "exoclick", "exosrv", "tsyndicate", "clickadu", "monetag",
    "adspyglass", "wpadmngr", "dolohen", "galaksion", "hilltopads", "bidgear",
    "trafficstars", "clickaine", "popmyads", "juicyads"
  )

  val SUSPICIOUS_REDIRECT_PARAMS = listOf(
    "zoneid=", "clickid=", "click_id=", "subid=", "sub_id=", "aff_id=", "aff_sub=",
    "bannerid=", "campaignid=", "offer_id=", "partner_id=", "pub_id=", "adurl=",
    "pop=", "clk=", "utm_medium=cpc"
  )

  val DEFAULT_COSMETIC_SELECTORS = listOf(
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
    "[class*='preroll']",
    "[id*='preroll']",
    "[class*='ad-player']",
    "[id*='ad-player']",
    ".ima-ad-container",
    "[id^='ima_']",
    ".vjs-overlay-ad",
    ".jw-ad",
    ".jw-ad-label",
    ".vjs-ad-control-bar",
    ".player-ad-overlay",
    "[class*='anti-adblock']",
    "[id*='anti-adblock']",
    "[class*='adblock-modal']",
    "[id*='adblock-modal']",
    "a[href*='popads']",
    "a[href*='exoclick']",
    "a[href*='adsterra']",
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

  val DEFAULT_PROCEDURAL_RULES = listOf(
    ProceduralCosmeticRule(
      baseSelector = "div, aside, section",
      hasTextPattern = "disable your ad ?blocker|turn off ad ?block|please disable adblock|ad ?blocker detected",
      hasTextIgnoreCase = true,
      upwardSteps = 2,
      upwardSelector = "[class*='modal'], [class*='overlay'], [class*='backdrop'], [id*='adblock']",
      removeNode = false,
      includeDomains = emptySet(),
      excludeDomains = emptySet()
    ),
    ProceduralCosmeticRule(
      baseSelector = "div, aside, section, span",
      hasTextPattern = "^(skip ad|ad will end in|advertisement)\\s*\\d*${'$'}",
      hasTextIgnoreCase = true,
      upwardSteps = 1,
      upwardSelector = "[class*='ad-overlay'], [class*='preroll'], [class*='ima-'], [id*='vast']",
      removeNode = false,
      includeDomains = emptySet(),
      excludeDomains = emptySet()
    )
  )

  val TRACKING_QUERY_PARAMS = setOf(
    "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "utm_id",
    "utm_source_platform", "utm_creative_format", "utm_marketing_tactic",
    "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "yclid",
    "mc_cid", "mc_eid", "igshid", "si", "_hsenc", "_hsmi", "mkt_tok",
    "vero_conv", "vero_id", "oly_enc_id", "oly_anon_id", "spm", "scm",
    "ref_src", "ref_url", "_ga", "_gl", "wickedid", "twclid"
  )

  val PROTECTED_AUTH_PARAMS = setOf(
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
