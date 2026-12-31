package app.zenbrowser.android

/**
 * Selectable search engines for omnibox queries.
 */
enum class SearchEngine(val displayName: String, val urlTemplate: String) {
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q=%s"),
    DUCKDUCKGO_LITE("DuckDuckGo Lite", "https://lite.duckduckgo.com/lite/?q=%s"),
    BRAVE("Brave", "https://search.brave.com/search?q=%s"),
    STARTPAGE("Startpage", "https://www.startpage.com/sp/search?query=%s"),
    GOOGLE("Google", "https://www.google.com/search?q=%s");

    companion object {
        fun fromName(raw: String?): SearchEngine {
            if (raw.isNullOrBlank()) return GOOGLE
            return entries.firstOrNull {
                it.displayName.equals(raw.trim(), ignoreCase = true) ||
                    it.name.equals(raw.trim(), ignoreCase = true)
            } ?: GOOGLE
        }
    }
}

/**
 * Single configurable location for the browser's brand identity.
 * Update these values whenever you finalize the browser's name.
 */
object AppConfig {
    const val DEFAULT_WORDMARK = "Zen Browser"
    val DEFAULT_SEARCH_ENGINE = SearchEngine.GOOGLE
    const val DEFAULT_SEARCH_ENGINE_NAME = "Google"
    const val PRIVACY_VERSION = "Local-First • No Ads"
    const val MIN_PASSWORD_LENGTH = 8
    const val DEFAULT_PASSWORD_LENGTH = 20
    const val MAX_FAVORITE_SHORTCUTS = 8
    const val MAX_RECENT_PAGES = 6
    const val CLIPBOARD_CLEAR_SECONDS_DEFAULT = 30
    const val GITHUB_REPO = "madhu4125-tech/Zen-Browser"
}
