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
    private val IPV4_REGEX = Regex("^\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?(/.*)?$")
    private val DOMAIN_LIKE_REGEX = Regex("^[a-zA-Z0-9-]+(\\.[a-zA-Z0-9-]+)+(:\\d+)?(/.*)?$")

    fun resolveInputToUrl(rawInput: String): String? {
        val input = rawInput.trim()
        if (input.isEmpty()) return null

        // Block dangerous explicit schemes right away.
        val lower = input.lowercase(Locale.ROOT)
        if (lower.startsWith("javascript:") ||
            lower.startsWith("data:") ||
            lower.startsWith("file:") ||
            lower.startsWith("content:") ||
            lower.startsWith("vbscript:")
        ) {
            return null
        }

        // Explicit http/https URL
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

    fun isExternalScheme(url: String): Boolean {
        val lower = url.trim().lowercase(Locale.ROOT)
        return lower.startsWith("mailto:") ||
            lower.startsWith("tel:") ||
            lower.startsWith("sms:") ||
            lower.startsWith("geo:") ||
            lower.startsWith("market:")
    }
}
