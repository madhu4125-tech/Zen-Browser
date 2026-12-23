package com.example.privacy

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.util.Locale

/**
 * Local hostname-based tracker blocker using exact or label-boundary subdomain matching.
 * Never invents counts and avoids blocking unrelated domains that happen to share substrings.
 */
class TrackerBlocker(private val blockedDomains: Set<String>) {

    companion object {
        private const val ASSET_FILE = "tracker_domains.txt"

        fun fromAssets(context: Context): TrackerBlocker {
            val domains = runCatching {
                context.assets.open(ASSET_FILE).bufferedReader().useLines { lines ->
                    lines.map { it.trim().lowercase(Locale.ROOT) }
                        .filter { it.isNotEmpty() && !it.startsWith("#") }
                        .toSet()
                }
            }.getOrDefault(defaultFallbackDomains())
            return TrackerBlocker(domains)
        }

        fun fromDomainSet(domains: Set<String>): TrackerBlocker {
            return TrackerBlocker(domains.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.toSet())
        }

        private fun defaultFallbackDomains(): Set<String> = setOf(
            "google-analytics.com",
            "googletagmanager.com",
            "doubleclick.net",
            "googlesyndication.com",
            "connect.facebook.net",
            "scorecardresearch.com",
            "hotjar.com",
            "mixpanel.com",
            "segment.io",
            "amplitude.com",
            "taboola.com",
            "outbrain.com",
            "criteo.com"
        )

        fun createBlockedResponse(): WebResourceResponse {
            return WebResourceResponse(
                "text/plain",
                "utf-8",
                204,
                "Blocked",
                emptyMap(),
                ByteArrayInputStream(ByteArray(0))
            )
        }

        fun normalizeHost(rawHost: String?): String? {
            if (rawHost.isNullOrBlank()) return null
            return rawHost.trim().trimEnd('.').lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }
        }
    }

    val ruleCount: Int get() = blockedDomains.size

    fun shouldBlock(requestUrl: String?, pageUrl: String?): Boolean {
        if (requestUrl.isNullOrBlank()) return false
        val requestHost = extractHost(requestUrl) ?: return false
        val pageHost = pageUrl?.let { extractHost(it) }

        // Allow strictly first-party requests matching the active top-level host.
        if (pageHost != null && isSameHostOrSubdomain(requestHost, pageHost)) {
            return false
        }

        return isTrackerHost(requestHost)
    }

    fun isTrackerHost(rawHost: String?): Boolean {
        val host = normalizeHost(rawHost) ?: return false
        if (host in blockedDomains) return true

        // Check parent domain boundaries strictly on '.' separators
        var dotIndex = host.indexOf('.')
        while (dotIndex != -1 && dotIndex < host.length - 1) {
            val suffix = host.substring(dotIndex + 1)
            if (suffix in blockedDomains) {
                return true
            }
            dotIndex = host.indexOf('.', dotIndex + 1)
        }
        return false
    }

    private fun isSameHostOrSubdomain(host: String, referenceHost: String): Boolean {
        return host == referenceHost || host.endsWith(".$referenceHost")
    }

    private fun extractHost(url: String): String? {
        return runCatching {
            val uri = Uri.parse(url)
            normalizeHost(uri.host)
        }.getOrNull() ?: extractHostPure(url)
    }

    /** Pure JVM fallback used during unit tests where android.net.Uri may not be available. */
    private fun extractHostPure(url: String): String? {
        val afterScheme = url.substringAfter("://", "")
        if (afterScheme.isEmpty()) return null
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostPort = authority.substringAfterLast('@')
        val host = hostPort.substringBefore(':')
        return normalizeHost(host)
    }
}
