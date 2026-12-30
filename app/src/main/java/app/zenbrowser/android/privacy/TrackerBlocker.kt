package app.zenbrowser.android.privacy

import android.content.Context
import android.webkit.WebResourceResponse
import app.zenbrowser.android.browser.SearchHandler
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/**
 * Local hostname-based tracker blocker using exact or label-boundary subdomain matching
 * and OkHttp HttpUrl host parsing. Supports asynchronous blocklist loading off the main thread.
 */
class TrackerBlocker(initialDomains: Set<String> = defaultFallbackDomains()) {

    private val domainsRef = AtomicReference(
        initialDomains.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.toSet()
    )

    companion object {
        private const val ASSET_FILE = "tracker_domains.txt"

        fun loadFromAssets(context: Context): Set<String> {
            return runCatching {
                context.assets.open(ASSET_FILE).bufferedReader().useLines { lines ->
                    lines.map { it.trim().lowercase(Locale.ROOT) }
                        .filter { it.isNotEmpty() && !it.startsWith("#") }
                        .toSet()
                }
            }.getOrDefault(defaultFallbackDomains())
        }

        fun fromAssets(context: Context): TrackerBlocker {
            return TrackerBlocker(loadFromAssets(context))
        }

        fun fromDomainSet(domains: Set<String>): TrackerBlocker {
            return TrackerBlocker(domains)
        }

        internal fun defaultFallbackDomains(): Set<String> = setOf(
            "google-analytics.com",
            "analytics.google.com",
            "googletagmanager.com",
            "googletagservices.com",
            "doubleclick.net",
            "googlesyndication.com",
            "connect.facebook.net",
            "pixel.facebook.com",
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

    val ruleCount: Int get() = domainsRef.get().size

    fun updateDomains(domains: Set<String>) {
        if (domains.isNotEmpty()) {
            domainsRef.set(domains.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.toSet())
        }
    }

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
        val blocked = domainsRef.get()
        if (host in blocked) return true

        // Check parent domain boundaries strictly on '.' separators
        var dotIndex = host.indexOf('.')
        while (dotIndex != -1 && dotIndex < host.length - 1) {
            val suffix = host.substring(dotIndex + 1)
            if (suffix in blocked) {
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
        return normalizeHost(SearchHandler.parseHttpUrl(url)?.host)
    }
}
