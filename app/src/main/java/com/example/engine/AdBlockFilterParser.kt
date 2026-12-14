package com.example.engine

import com.example.data.FilterListEntity

/**
 * Pure ABP / uBlock Origin / Hosts / Cosmetic / Procedural filter parser and indexed snapshot builder.
 */
internal object AdBlockFilterParser {

  fun parseFilterText(listId: String, category: RuleCategory, bodyText: String): ParsedSubscription {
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
        if (!line.startsWith("##") && !line.startsWith("#@#") && !line.startsWith("#$#")) return@forEach
      }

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
        if (bodyExpr.startsWith("+") || bodyExpr.startsWith("^")) {
          unsupportedCount++
          return@forEach
        }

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

  fun buildDefaultBaselineSnapshot(): RuleSnapshot {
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

  fun buildSnapshotFromSubscriptions(
    subscriptions: Collection<ParsedSubscription>,
    listCatalogMap: Map<String, FilterListEntity>
  ): RuleSnapshot {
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

    subscriptions.forEach { sub ->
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
    val (blockByHost, blockGeneric) = indexNetworkRules(blockRules)
    val (importantByHost, importantGeneric) = indexNetworkRules(importantBlocks)
    val (exceptionByHost, exceptionGeneric) = indexNetworkRules(exceptions)
    val distinctGlobalCosmetic = globalCosmetic.distinct()

    return RuleSnapshot(
      domainBlocks = domainBlocks,
      domainExceptions = domainExceptions,
      blockRules = blockRules,
      importantBlockRules = importantBlocks,
      exceptionRules = exceptions,
      blockByHost = blockByHost,
      blockGeneric = blockGeneric,
      importantByHost = importantByHost,
      importantGeneric = importantGeneric,
      exceptionByHost = exceptionByHost,
      exceptionGeneric = exceptionGeneric,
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
  }

  private fun indexNetworkRules(
    rules: List<NetworkFilterRule>
  ): Pair<Map<String, List<NetworkFilterRule>>, List<NetworkFilterRule>> {
    if (rules.isEmpty()) return emptyMap<String, List<NetworkFilterRule>>() to emptyList()
    val byHost = HashMap<String, MutableList<NetworkFilterRule>>(rules.size / 2 + 16)
    val generic = ArrayList<NetworkFilterRule>()
    for (rule in rules) {
      val anchor = rule.domainAnchorHost
      if (anchor != null) {
        byHost.getOrPut(anchor) { ArrayList(2) }.add(rule)
      } else {
        generic.add(rule)
      }
    }
    return byHost to generic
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

  fun isSafeCssSelector(selector: String): Boolean {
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
}
