package app.zenbrowser.android.downloads

import android.content.Context
import app.zenbrowser.android.browser.SearchHandler
import org.json.JSONObject
import java.util.Locale

/**
 * Declarative matcher for supported single-video pages (YouTube, Instagram Reels, X/Twitter,
 * TikTok, Vimeo, Twitch clips/videos, Reddit, Dailymotion, Facebook).
 *
 * Inspired by Maglev's `VideoHosts` pattern: rules live in `assets/video_hosts.json`, sorted
 * longest-host-first so e.g. `clips.twitch.tv` matches before `twitch.tv`, and profiles,
 * channels, and feeds are never treated as downloadable single videos.
 */
object VideoHosts {

    data class HostRule(
        val host: String,
        val name: String,
        val path: Regex,
        val query: Regex? = null
    )

    private const val ASSET_FILE = "video_hosts.json"

    @Volatile
    private var cachedRules: List<HostRule> = defaultFallbackRules()

    fun loadFromAssets(context: Context): List<HostRule> {
        val loaded = runCatching {
            val text = context.assets.open(ASSET_FILE).bufferedReader(Charsets.UTF_8).use { it.readText() }
            parseJson(text)
        }.getOrDefault(emptyList())
        if (loaded.isNotEmpty()) {
            cachedRules = loaded
        }
        return cachedRules
    }

    fun updateRules(rules: List<HostRule>) {
        if (rules.isNotEmpty()) {
            cachedRules = rules.sortedByDescending { it.host.length }
        }
    }

    fun allRules(): List<HostRule> = cachedRules

    fun match(url: String?): HostRule? {
        val parsed = SearchHandler.parseHttpUrl(url) ?: return null
        val host = parsed.host.lowercase(Locale.ROOT).trimEnd('.')
        val path = parsed.encodedPath.ifBlank { "/" }
        val query = parsed.encodedQuery.orEmpty()

        for (rule in cachedRules) {
            if (host != rule.host) continue
            if (rule.query != null && query.isNotEmpty() && rule.query.containsMatchIn(query)) {
                return rule
            }
            if (rule.path.matches(path)) {
                // For YouTube watch URLs, path `/watch` requires `?v=<id>`.
                if (rule.host.endsWith("youtube.com") && path.trimEnd('/') == "/watch") {
                    continue
                }
                // For Facebook `/watch`, require `?v=<id>`.
                if (rule.host.endsWith("facebook.com") && path.trimEnd('/') == "/watch") {
                    continue
                }
                // For Reddit root `/foo`, only allow `v.redd.it`.
                if (rule.host.endsWith("reddit.com") && !path.startsWith("/r/")) {
                    continue
                }
                return rule
            }
        }
        return null
    }

    internal fun parseJson(text: String): List<HostRule> {
        val arr = JSONObject(text).optJSONArray("hosts") ?: return emptyList()
        val out = ArrayList<HostRule>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val host = o.optString("host", "").trim().lowercase(Locale.ROOT)
            val pathPattern = o.optString("path", "")
            if (host.isEmpty() || pathPattern.isEmpty()) continue
            val pathRe = runCatching { Regex(pathPattern) }.getOrNull() ?: continue
            val queryPattern = o.optString("query", "")
            val queryRe = if (queryPattern.isNotEmpty()) runCatching { Regex(queryPattern) }.getOrNull() else null
            val name = o.optString("name", host).ifBlank { host }
            val rule = HostRule(host = host, name = name, path = pathRe, query = queryRe)
            out.add(rule)
            val also = o.optJSONArray("also")
            if (also != null) {
                for (k in 0 until also.length()) {
                    val alt = also.optString(k, "").trim().lowercase(Locale.ROOT)
                    if (alt.isNotEmpty()) {
                        out.add(rule.copy(host = alt))
                    }
                }
            }
        }
        return out.sortedByDescending { it.host.length }
    }

    internal fun defaultFallbackRules(): List<HostRule> = listOf(
        HostRule("www.youtube.com", "YouTube", Regex("^/(shorts|live|embed|v)/[A-Za-z0-9_-]{11}/?$"), Regex("(?:^|&)v=[A-Za-z0-9_-]{11}(?:&|$)")),
        HostRule("m.youtube.com", "YouTube", Regex("^/(shorts|live|embed|v)/[A-Za-z0-9_-]{11}/?$"), Regex("(?:^|&)v=[A-Za-z0-9_-]{11}(?:&|$)")),
        HostRule("youtube.com", "YouTube", Regex("^/(shorts|live|embed|v)/[A-Za-z0-9_-]{11}/?$"), Regex("(?:^|&)v=[A-Za-z0-9_-]{11}(?:&|$)")),
        HostRule("music.youtube.com", "YouTube", Regex("^/(shorts|live|embed|v)/[A-Za-z0-9_-]{11}/?$"), Regex("(?:^|&)v=[A-Za-z0-9_-]{11}(?:&|$)")),
        HostRule("youtu.be", "YouTube", Regex("^/[A-Za-z0-9_-]{11}/?$")),
        HostRule("www.instagram.com", "Instagram", Regex("^/(?:reel|reels|p|tv)/[A-Za-z0-9_-]+/?$")),
        HostRule("instagram.com", "Instagram", Regex("^/(?:reel|reels|p|tv)/[A-Za-z0-9_-]+/?$")),
        HostRule("x.com", "X", Regex("^/[^/]+/status/[0-9]+(?:/.*)?$")),
        HostRule("twitter.com", "X", Regex("^/[^/]+/status/[0-9]+(?:/.*)?$")),
        HostRule("www.tiktok.com", "TikTok", Regex("^/@[^/]+/video/[0-9]+/?$")),
        HostRule("vm.tiktok.com", "TikTok", Regex("^/[A-Za-z0-9_-]+/?$")),
        HostRule("vimeo.com", "Vimeo", Regex("^/(?:video/)?[0-9]+/?$")),
        HostRule("clips.twitch.tv", "Twitch Clip", Regex("^/[A-Za-z0-9_-]+/?$")),
        HostRule("www.reddit.com", "Reddit", Regex("^/r/[^/]+/comments/[A-Za-z0-9]+(?:/.*)?$")),
        HostRule("v.redd.it", "Reddit", Regex("^/[A-Za-z0-9]+/?$"))
    ).sortedByDescending { it.host.length }
}
