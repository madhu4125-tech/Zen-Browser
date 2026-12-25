package com.example.browser

import com.example.AppConfig
import java.net.URLEncoder
import java.util.Locale

/**
 * Resolves omnibox input into safe Google Search or direct URLs,
 * and enforces strict scheme & origin normalization.
 */
object SearchHandler {

    private val ALLOWED_SCHEMES = setOf("http", "https")
    private val BLOCKED_SCHEMES = setOf(
        "javascript", "data", "file", "content", "vbscript",
        "about", "blob", "chrome", "jar", "view-source", "filesystem"
    )
    private val SCHEME_REGEX = Regex("^[a-z][a-z0-9+.-]{0,31}$")
    private val IPV4_REGEX = Regex("^\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?(/.*)?$")
    private val DOMAIN_LIKE_REGEX = Regex("^[a-zA-Z0-9-]+(\\.[a-zA-Z0-9-]+)+(:\\d+)?(/.*)?$")

    fun extractScheme(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val trimmed = url.trim()
        val colonIdx = trimmed.indexOf(':')
        if (colonIdx <= 0) return null
        val candidate = trimmed.substring(0, colonIdx).lowercase(Locale.ROOT)
        return candidate.takeIf { SCHEME_REGEX.matches(it) }
    }

    fun isBlockedScheme(url: String?): Boolean {
        val scheme = extractScheme(url) ?: return false
        return scheme in BLOCKED_SCHEMES
    }

    fun resolveInputToUrl(rawInput: String): String? {
        val input = rawInput.trim()
        if (input.isEmpty()) return null

        // Block dangerous explicit schemes right away.
        if (isBlockedScheme(input)) {
            return null
        }

        // Explicit http/https URL
        val lower = input.lowercase(Locale.ROOT)
        if (lower.startsWith("https://") || lower.startsWith("http://")) {
            return sanitizeNavigationUrl(input)
        }

        // Likely domain or IP without scheme -> default to HTTPS
        if (!input.contains(' ') && (DOMAIN_LIKE_REGEX.matches(input) || IPV4_REGEX.matches(input))) {
            return sanitizeNavigationUrl("https://$input")
        }

        // Otherwise send to Google Search
        val encoded = URLEncoder.encode(input, "UTF-8")
        return String.format(Locale.US, AppConfig.GOOGLE_SEARCH_URL_TEMPLATE, encoded)
    }

    fun isLikelyUrl(rawInput: String): Boolean {
        val input = rawInput.trim()
        if (input.isEmpty() || input.contains(' ')) return false
        val lower = input.lowercase(Locale.ROOT)
        if (lower.startsWith("https://") || lower.startsWith("http://")) return true
        return DOMAIN_LIKE_REGEX.matches(input) || IPV4_REGEX.matches(input)
    }

    /**
     * Allows strictly http:// and https:// URLs with a non-empty host.
     */
    fun sanitizeNavigationUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val trimmed = url.trim()
        val scheme = trimmed.substringBefore("://", "").lowercase(Locale.ROOT)
        if (scheme !in ALLOWED_SCHEMES) return null
        val afterScheme = trimmed.substringAfter("://", "")
        if (afterScheme.isEmpty()) return null
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = authority.substringAfterLast('@').substringBefore(':')
        if (host.isBlank() || host.contains(' ')) return null
        return trimmed
    }

    /**
     * Returns canonical origin string "scheme://host[:non-default-port]" for strict autofill matching.
     * Never matches subdomains or lookalike suffixes.
     */
    fun extractOrigin(url: String?): String? {
        val safe = sanitizeNavigationUrl(url) ?: return null
        val scheme = safe.substringBefore("://").lowercase(Locale.ROOT)
        val authority = safe.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        val hostPort = authority.substringAfterLast('@')
        val rawHost = hostPort.substringBefore(':').trimEnd('.').lowercase(Locale.ROOT)
        if (rawHost.isBlank()) return null
        val port = if (hostPort.contains(':')) hostPort.substringAfter(':') else ""
        val defaultPort = if (scheme == "https") "443" else "80"
        return if (port.isNotEmpty() && port != defaultPort) {
            "$scheme://$rawHost:$port"
        } else {
            "$scheme://$rawHost"
        }
    }

    fun isExactOriginMatch(urlA: String?, urlB: String?): Boolean {
        val originA = extractOrigin(urlA) ?: return false
        val originB = extractOrigin(urlB) ?: return false
        return originA == originB
    }

    fun extractDomain(url: String?): String {
        if (url.isNullOrBlank()) return ""
        val afterScheme = url.substringAfter("://", url)
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        return authority.substringAfterLast('@')
            .substringBefore(':')
            .removePrefix("www.")
            .lowercase(Locale.ROOT)
    }

    /**
     * Returns true for valid external app link schemes (magnet:, intent:, mailto:, tel:, sms:,
     * geo:, market:, whatsapp:, tg:, upi:, etc.) while rejecting http/https and unsafe schemes.
     */
    fun isExternalScheme(url: String): Boolean {
        val trimmed = url.trim()
        val scheme = extractScheme(trimmed) ?: return false
        if (scheme in ALLOWED_SCHEMES || scheme in BLOCKED_SCHEMES) return false
        // Require something after "scheme:" (reject bare "magnet:" or "tel:")
        val rest = trimmed.substringAfter(':', "")
        return rest.isNotEmpty()
    }

    fun externalSchemeLabel(url: String): String {
        return when (extractScheme(url)) {
            "magnet" -> "torrent app"
            "mailto" -> "email app"
            "tel" -> "phone app"
            "sms", "smsto", "mms" -> "messaging app"
            "geo" -> "maps app"
            "market" -> "app store"
            else -> "app"
        }
    }
}
