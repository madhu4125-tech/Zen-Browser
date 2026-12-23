package com.example

/**
 * Single configurable location for the browser's brand identity.
 * Update these values whenever you finalize the browser's name.
 */
object AppConfig {
    const val DEFAULT_WORDMARK = "Zen Browser"
    const val DEFAULT_SEARCH_ENGINE_NAME = "Google"
    const val GOOGLE_SEARCH_URL_TEMPLATE = "https://www.google.com/search?q=%s"
    const val PRIVACY_VERSION = "Local-First • Zero Telemetry"
    const val MIN_PASSWORD_LENGTH = 8
    const val DEFAULT_PASSWORD_LENGTH = 20
    const val MAX_FAVORITE_SHORTCUTS = 8
    const val MAX_RECENT_PAGES = 6
    const val CLIPBOARD_CLEAR_SECONDS_DEFAULT = 30
}
