package com.example.engine

import java.net.URI

/**
 * Compact Public Suffix / eTLD+1 domain resolver for accurate first-party vs third-party
 * checks across network requests, cookie boundaries, and redirect protection.
 */
object PublicSuffixHelper {

  private val MULTI_LABEL_SUFFIXES = setOf(
    // UK
    "co.uk", "org.uk", "me.uk", "net.uk", "ac.uk", "gov.uk", "nhs.uk", "plc.uk", "ltd.uk",
    // Australia & NZ
    "com.au", "net.au", "org.au", "edu.au", "gov.au", "asn.au", "id.au",
    "co.nz", "net.nz", "org.nz", "govt.nz", "ac.nz", "geek.nz",
    // Japan & East Asia
    "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp", "gr.jp", "ed.jp", "ad.jp",
    "co.kr", "ne.kr", "or.kr", "go.kr", "re.kr",
    "com.cn", "net.cn", "org.cn", "gov.cn", "edu.cn", "com.hk", "edu.hk", "gov.hk",
    "com.tw", "org.tw", "net.tw", "gov.tw", "com.sg", "org.sg", "gov.sg",
    "com.my", "net.my", "org.my", "com.ph", "net.ph", "org.ph", "co.id", "co.th", "in.th", "com.vn",
    // South Asia & Middle East
    "co.in", "net.in", "org.in", "firm.in", "gen.in", "ind.in", "ac.in", "gov.in", "edu.in",
    "com.pk", "net.pk", "org.pk", "edu.pk", "gov.pk", "com.bd", "co.il", "org.il", "ac.il", "com.sa", "com.eg", "ae.org",
    // Europe & Americas & Africa
    "com.br", "net.br", "org.br", "gov.br", "com.mx", "org.mx", "com.ar", "com.co", "com.pe", "com.ve",
    "com.tr", "org.tr", "gen.tr", "web.tr", "com.ua", "org.ua", "net.ua", "co.za", "org.za", "gov.za", "com.ng",
    "co.ke", "com.es", "nom.es", "org.es", "com.pl", "net.pl", "org.pl", "com.pt", "co.hu", "co.at",
    "asso.fr", "nom.fr", "com.ro", "co.ee", "org.lv", "co.rs",
    // Common platform hosting public suffixes
    "github.io", "gitlab.io", "pages.dev", "workers.dev", "vercel.app", "netlify.app",
    "herokuapp.com", "blogspot.com", "wordpress.com", "tumblr.com", "cloudfront.net", "s3.amazonaws.com"
  )

  private val IPV4_REGEX = Regex("^(\\d{1,3}\\.){3}\\d{1,3}$")

  fun normalizeHost(rawHost: String?): String? {
    val clean = rawHost?.trim()?.lowercase()?.trimEnd('.') ?: return null
    if (clean.isEmpty()) return null
    return clean.removePrefix("[").removeSuffix("]")
  }

  fun extractHost(url: String?): String? {
    if (url.isNullOrBlank()) return null
    val trimmed = url.trim()
    val candidate =
      when {
        trimmed.startsWith("//") -> "https:$trimmed"
        !trimmed.contains("://") && trimmed.contains('.') -> "https://$trimmed"
        else -> trimmed
      }
    return runCatching {
      val host = URI(candidate).host
      if (!host.isNullOrBlank()) normalizeHost(host) else null
    }.getOrNull()
  }

  fun registrableDomain(host: String?): String? {
    val normalized = normalizeHost(host) ?: return null
    if (normalized == "localhost" || !normalized.contains('.') || IPV4_REGEX.matches(normalized) || normalized.contains(':')) {
      return normalized
    }
    val labels = normalized.split('.').filter { it.isNotEmpty() }
    if (labels.size <= 2) return normalized
    val lastTwo = "${labels[labels.size - 2]}.${labels[labels.size - 1]}"
    if (lastTwo in MULTI_LABEL_SUFFIXES && labels.size >= 3) {
      return "${labels[labels.size - 3]}.$lastTwo"
    }
    return lastTwo
  }

  fun isSameSite(hostA: String?, hostB: String?): Boolean {
    val normA = normalizeHost(hostA) ?: return false
    val normB = normalizeHost(hostB) ?: return false
    if (normA == normB) return true
    return registrableDomain(normA) == registrableDomain(normB)
  }

  fun isPrivateOrLanHost(host: String?): Boolean {
    val norm = normalizeHost(host) ?: return false
    if (norm == "localhost" || norm == "::1" || norm.endsWith(".local") || norm.endsWith(".lan")) {
      return true
    }
    if (!IPV4_REGEX.matches(norm)) return false
    val parts = norm.split('.').mapNotNull { it.toIntOrNull() }
    if (parts.size != 4) return false
    return parts[0] == 10 ||
      parts[0] == 127 ||
      (parts[0] == 192 && parts[1] == 168) ||
      (parts[0] == 172 && parts[1] in 16..31) ||
      (parts[0] == 169 && parts[1] == 254)
  }
}
