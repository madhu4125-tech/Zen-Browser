package app.zenbrowser.android.browser

import app.zenbrowser.android.AppConfig
import app.zenbrowser.android.SearchEngine
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URLEncoder
import java.util.Locale

/**
 * Resolves omnibox input into safe search or direct URLs using OkHttp HttpUrl parsing,
 * and enforces strict scheme & origin normalization.
 */
object SearchHandler {

    private val ALLOWED_SCHEMES = setOf("http", "https")
    private val BLOCKED_SCHEMES = setOf(
        "javascript", "data", "file", "content", "vbscript",
        "about", "blob", "chrome", "jar", "view-source", "filesystem"
    )
    private val SCHEME_REGEX = Regex("^[a-z][a-z0-9+.-]{0,31}$")
    private val IPV4_REGEX = Regex("^\\d{1,3}(\\.\\d{1,3}){3}(:\\d{1,5})?(/.*)?$")
    private val LOCALHOST_REGEX = Regex("^localhost(:\\d{1,5})?([/?#].*)?$", RegexOption.IGNORE_CASE)
    private val DOMAIN_LIKE_REGEX = Regex("^[a-zA-Z0-9-]+(\\.[a-zA-Z0-9-]+)+(:\\d{1,5})?([/?#].*)?$")

    /**
     * Common file extensions that should be treated as search queries when entered without
     * a scheme, port, or path (e.g. `file.txt`, `node.js`, `notes.md`).
     */
    private val NON_DOMAIN_EXTENSIONS = setOf(
        "txt", "md", "js", "ts", "jsx", "tsx", "py", "kt", "java", "c", "cpp", "h", "hpp",
        "cs", "go", "rs", "rb", "php", "sh", "bat", "ps1", "json", "xml", "yaml", "yml",
        "toml", "ini", "cfg", "conf", "csv", "log", "sql", "pdf", "doc", "docx", "xls",
        "xlsx", "ppt", "pptx", "png", "jpg", "jpeg", "gif", "webp", "svg", "bmp", "ico",
        "mp3", "mp4", "mkv", "avi", "mov", "webm", "wav", "flac", "zip", "tar", "gz",
        "rar", "7z", "apk", "aab", "jar", "dex", "so", "dll", "exe", "bin", "iso", "img",
        "html", "htm", "css", "scss", "sass", "less", "wasm", "bak", "tmp", "lock"
    )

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

    /**
     * Parses strictly http/https URLs via OkHttp HttpUrl.
     * Note: OkHttp normalizes backslashes (`\`) as path separators per WHATWG URL rules,
     * so `https://evil.com\@google.com/` correctly resolves to host `evil.com`.
     */
    fun parseHttpUrl(url: String?): HttpUrl? {
        if (url.isNullOrBlank()) return null
        val trimmed = url.trim()
        val parsed = trimmed.toHttpUrlOrNull() ?: return null
        if (parsed.scheme !in ALLOWED_SCHEMES) return null
        if (parsed.host.isBlank()) return null
        return parsed
    }

    fun resolveInputToUrl(
        rawInput: String,
        searchEngine: SearchEngine = AppConfig.DEFAULT_SEARCH_ENGINE
    ): String? {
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

        // Localhost defaults to HTTP so local dev servers work out of the box
        if (!input.contains(' ') && LOCALHOST_REGEX.matches(input)) {
            return sanitizeNavigationUrl("http://$input")
        }

        // Likely domain or IP without scheme -> default to HTTPS
        if (isBareHostOrUrl(input)) {
            return sanitizeNavigationUrl("https://$input")
        }

        // Otherwise send to selected search engine
        val encoded = URLEncoder.encode(input, "UTF-8")
        return String.format(Locale.US, searchEngine.urlTemplate, encoded)
    }

    fun isLikelyUrl(rawInput: String): Boolean {
        val input = rawInput.trim()
        if (input.isEmpty() || input.contains(' ')) return false
        val lower = input.lowercase(Locale.ROOT)
        if (lower.startsWith("https://") || lower.startsWith("http://")) {
            return parseHttpUrl(input) != null
        }
        return LOCALHOST_REGEX.matches(input) || isBareHostOrUrl(input)
    }

    private fun isBareHostOrUrl(input: String): Boolean {
        if (input.contains(' ')) return false
        if (IPV4_REGEX.matches(input)) return parseHttpUrl("https://$input") != null
        if (!DOMAIN_LIKE_REGEX.matches(input)) return false

        // Reject bare filename-like strings such as "file.txt", "node.js", "notes.md"
        val hasExplicitPathOrPort = input.contains('/') || input.contains('?') ||
            input.contains('#') || input.contains(':')
        if (!hasExplicitPathOrPort) {
            val labels = input.trimEnd('.').split('.')
            val tld = labels.lastOrNull()?.lowercase(Locale.ROOT).orEmpty()
            if (labels.size == 2 && tld in NON_DOMAIN_EXTENSIONS) {
                return false
            }
        }
        return parseHttpUrl("https://$input") != null
    }

    /**
     * Allows strictly http:// and https:// URLs validated by OkHttp HttpUrl.
     */
    fun sanitizeNavigationUrl(url: String?): String? {
        val parsed = parseHttpUrl(url) ?: return null
        return parsed.toString()
    }

    /**
     * Returns canonical origin string "scheme://host[:non-default-port]" for strict autofill matching.
     * Never matches subdomains, userinfo tricks, backslash spoofs, or lookalike suffixes.
     */
    fun extractOrigin(url: String?): String? {
        val parsed = parseHttpUrl(url) ?: return null
        val host = parsed.host.trimEnd('.').lowercase(Locale.ROOT)
        if (host.isBlank()) return null
        val defaultPort = HttpUrl.defaultPort(parsed.scheme)
        val formattedHost = if (host.contains(':') && !host.startsWith('[')) "[$host]" else host
        return if (parsed.port != defaultPort) {
            "${parsed.scheme}://$formattedHost:${parsed.port}"
        } else {
            "${parsed.scheme}://$formattedHost"
        }
    }

    fun isExactOriginMatch(urlA: String?, urlB: String?): Boolean {
        val originA = extractOrigin(urlA) ?: return false
        val originB = extractOrigin(urlB) ?: return false
        return originA == originB
    }

    private val COMMON_SECOND_LEVEL_TLDS = setOf(
        "co.uk", "org.uk", "ac.uk", "gov.uk",
        "co.in", "org.in", "ac.in", "gov.in", "net.in", "edu.in",
        "com.au", "net.au", "org.au", "edu.au", "gov.au",
        "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp",
        "com.br", "com.mx", "com.sg", "com.hk", "com.tw", "com.tr",
        "co.nz", "co.za", "co.kr", "co.il", "co.id", "co.th"
    )

    private val PURE_IPV4_HOST_REGEX = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

    /**
     * Extracts the registrable base domain (eTLD+1 approximation) for safe credential fallback
     * matching (e.g. `accounts.google.com` -> `google.com`, `www.bank.co.in` -> `bank.co.in`).
     * Returns null for IP addresses, localhost, or single-label hosts.
     */
    fun extractRegistrableDomain(urlOrHost: String?): String? {
        if (urlOrHost.isNullOrBlank()) return null
        val host = (parseHttpUrl(urlOrHost)?.host ?: urlOrHost)
            .trim()
            .trimEnd('.')
            .lowercase(Locale.ROOT)
        if (host.isBlank() || host == "localhost" || host.contains(':') || PURE_IPV4_HOST_REGEX.matches(host)) {
            return null
        }
        val labels = host.split('.')
        if (labels.size < 2 || labels.any { it.isBlank() }) return null
        val lastTwo = "${labels[labels.size - 2]}.${labels[labels.size - 1]}"
        return if (lastTwo in COMMON_SECOND_LEVEL_TLDS && labels.size >= 3) {
            "${labels[labels.size - 3]}.$lastTwo"
        } else {
            lastTwo
        }
    }

    /**
     * Returns true when [savedOrigin] is safe to offer/fill for [pageUrl]:
     * - Always true for exact origin match.
     * - Otherwise allows same registrable domain (e.g. `www.`, `m.`, `login.`, `accounts.`),
     *   same scheme or `http` -> `https` upgrade (never `https` -> `http` downgrade),
     *   and matching default or explicit ports.
     * - Rejects lookalikes (e.g. `evil-example.com`, `example.com.evil.org`) and cross-IP matches.
     */
    fun isSafeCredentialOriginMatch(pageUrl: String?, savedOrigin: String?): Boolean {
        if (isExactOriginMatch(pageUrl, savedOrigin)) return true
        val page = parseHttpUrl(pageUrl) ?: return false
        val saved = parseHttpUrl(savedOrigin) ?: return false

        // Never downgrade a saved HTTPS credential onto an HTTP page.
        if (saved.scheme == "https" && page.scheme != "https") return false

        val pageDefaultPort = HttpUrl.defaultPort(page.scheme)
        val savedDefaultPort = HttpUrl.defaultPort(saved.scheme)
        val portsMatch = (page.port == pageDefaultPort && saved.port == savedDefaultPort) ||
            page.port == saved.port
        if (!portsMatch) return false

        val pageBase = extractRegistrableDomain(page.host) ?: return false
        val savedBase = extractRegistrableDomain(saved.host) ?: return false
        return pageBase == savedBase
    }

    fun extractDomain(url: String?): String {
        if (url.isNullOrBlank()) return ""
        val parsed = parseHttpUrl(url) ?: return ""
        return parsed.host
            .trimEnd('.')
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
