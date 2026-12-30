package app.zenbrowser.android.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.zenbrowser.android.AppConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.browserDataStore by preferencesDataStore(name = "browser_preferences")

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
    AMOLED("AMOLED Black")
}

data class BrowserPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val wordmark: String = AppConfig.DEFAULT_WORDMARK,
    val searchEngine: String = AppConfig.DEFAULT_SEARCH_ENGINE_NAME,
    val trackerBlockingEnabled: Boolean = true,
    val blockThirdPartyCookies: Boolean = true,
    val safeBrowsingEnabled: Boolean = true,
    val autoTranslateEnabled: Boolean = true,
    val wifiOnlyTranslationModels: Boolean = false,
    val desktopModeDefault: Boolean = false,
    val readingFontSizeSp: Float = 18f,
    val readingLineHeightMultiplier: Float = 1.65f,
    val readingWarmPaper: Boolean = false,
    val allowDeviceCredentialFallback: Boolean = false,
    val autoClearClipboardSeconds: Int = AppConfig.CLIPBOARD_CLEAR_SECONDS_DEFAULT,
    val askBeforeDownload: Boolean = true,
    val videoDetectionEnabled: Boolean = true,
    val restoreTabsOnStartup: Boolean = true,
    val javascriptEnabled: Boolean = true,
    val confirmBeforeExit: Boolean = true,
    val clearTabsOnExit: Boolean = true,
    val clearCrashLogsOnExit: Boolean = false
)

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val WORDMARK = stringPreferencesKey("wordmark")
        val SEARCH_ENGINE = stringPreferencesKey("search_engine")
        val TRACKER_BLOCKING = booleanPreferencesKey("tracker_blocking_enabled")
        val BLOCK_THIRD_PARTY_COOKIES = booleanPreferencesKey("block_third_party_cookies")
        val SAFE_BROWSING = booleanPreferencesKey("safe_browsing_enabled")
        val AUTO_TRANSLATE = booleanPreferencesKey("auto_translate_enabled")
        val WIFI_ONLY_MODELS = booleanPreferencesKey("wifi_only_translation_models")
        val DESKTOP_MODE_DEFAULT = booleanPreferencesKey("desktop_mode_default")
        val READING_FONT_SIZE = floatPreferencesKey("reading_font_size_sp")
        val READING_LINE_HEIGHT = floatPreferencesKey("reading_line_height_multiplier")
        val READING_WARM_PAPER = booleanPreferencesKey("reading_warm_paper")
        val DEVICE_CREDENTIAL_FALLBACK = booleanPreferencesKey("allow_device_credential_fallback")
        val CLIPBOARD_CLEAR_SECONDS = intPreferencesKey("auto_clear_clipboard_seconds")
        val ASK_BEFORE_DOWNLOAD = booleanPreferencesKey("ask_before_download")
        val VIDEO_DETECTION = booleanPreferencesKey("video_detection_enabled")
        val RESTORE_TABS = booleanPreferencesKey("restore_tabs_on_startup")
        val JAVASCRIPT_ENABLED = booleanPreferencesKey("javascript_enabled")
        val CONFIRM_BEFORE_EXIT = booleanPreferencesKey("confirm_before_exit")
        val CLEAR_TABS_ON_EXIT = booleanPreferencesKey("clear_tabs_on_exit")
        val CLEAR_CRASH_LOGS_ON_EXIT = booleanPreferencesKey("clear_crash_logs_on_exit")
    }

    val preferences: Flow<BrowserPreferences> = context.browserDataStore.data.map { prefs ->
        val mode = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
            ?: ThemeMode.SYSTEM
        BrowserPreferences(
            themeMode = mode,
            wordmark = prefs[Keys.WORDMARK]?.takeIf { it.isNotBlank() } ?: AppConfig.DEFAULT_WORDMARK,
            searchEngine = prefs[Keys.SEARCH_ENGINE] ?: AppConfig.DEFAULT_SEARCH_ENGINE_NAME,
            trackerBlockingEnabled = prefs[Keys.TRACKER_BLOCKING] ?: true,
            blockThirdPartyCookies = prefs[Keys.BLOCK_THIRD_PARTY_COOKIES] ?: true,
            safeBrowsingEnabled = prefs[Keys.SAFE_BROWSING] ?: true,
            autoTranslateEnabled = prefs[Keys.AUTO_TRANSLATE] ?: true,
            wifiOnlyTranslationModels = prefs[Keys.WIFI_ONLY_MODELS] ?: false,
            desktopModeDefault = prefs[Keys.DESKTOP_MODE_DEFAULT] ?: false,
            readingFontSizeSp = prefs[Keys.READING_FONT_SIZE] ?: 18f,
            readingLineHeightMultiplier = prefs[Keys.READING_LINE_HEIGHT] ?: 1.65f,
            readingWarmPaper = prefs[Keys.READING_WARM_PAPER] ?: false,
            allowDeviceCredentialFallback = prefs[Keys.DEVICE_CREDENTIAL_FALLBACK] ?: false,
            autoClearClipboardSeconds = prefs[Keys.CLIPBOARD_CLEAR_SECONDS]
                ?: AppConfig.CLIPBOARD_CLEAR_SECONDS_DEFAULT,
            askBeforeDownload = prefs[Keys.ASK_BEFORE_DOWNLOAD] ?: true,
            videoDetectionEnabled = prefs[Keys.VIDEO_DETECTION] ?: true,
            restoreTabsOnStartup = prefs[Keys.RESTORE_TABS] ?: true,
            javascriptEnabled = prefs[Keys.JAVASCRIPT_ENABLED] ?: true,
            confirmBeforeExit = prefs[Keys.CONFIRM_BEFORE_EXIT] ?: true,
            clearTabsOnExit = prefs[Keys.CLEAR_TABS_ON_EXIT] ?: true,
            clearCrashLogsOnExit = prefs[Keys.CLEAR_CRASH_LOGS_ON_EXIT] ?: false
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.browserDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setWordmark(wordmark: String) {
        context.browserDataStore.edit {
            it[Keys.WORDMARK] = wordmark.trim().take(24).ifBlank { AppConfig.DEFAULT_WORDMARK }
        }
    }

    suspend fun setSearchEngine(engineName: String) {
        context.browserDataStore.edit {
            it[Keys.SEARCH_ENGINE] = app.zenbrowser.android.SearchEngine.fromName(engineName).displayName
        }
    }

    suspend fun setTrackerBlocking(enabled: Boolean) {
        context.browserDataStore.edit { it[Keys.TRACKER_BLOCKING] = enabled }
    }

    suspend fun setBlockThirdPartyCookies(enabled: Boolean) {
        context.browserDataStore.edit { it[Keys.BLOCK_THIRD_PARTY_COOKIES] = enabled }
    }

    suspend fun setSafeBrowsing(enabled: Boolean) {
        context.browserDataStore.edit { it[Keys.SAFE_BROWSING] = enabled }
    }

    suspend fun setAutoTranslate(enabled: Boolean) {
        context.browserDataStore.edit { it[Keys.AUTO_TRANSLATE] = enabled }
    }

    suspend fun setWifiOnlyModels(enabled: Boolean) {
        context.browserDataStore.edit { it[Keys.WIFI_ONLY_MODELS] = enabled }
    }

    suspend fun setDesktopModeDefault(enabled: Boolean) {
        context.browserDataStore.edit { it[Keys.DESKTOP_MODE_DEFAULT] = enabled }
    }

    suspend fun setReadingFontSize(sizeSp: Float) {
        context.browserDataStore.edit { it[Keys.READING_FONT_SIZE] = sizeSp.coerceIn(14f, 26f) }
    }

    suspend fun setReadingLineHeight(multiplier: Float) {
        context.browserDataStore.edit { it[Keys.READING_LINE_HEIGHT] = multiplier.coerceIn(1.3f, 2.1f) }
    }

    suspend fun setReadingWarmPaper(enabled: Boolean) {
        context.browserDataStore.edit { it[Keys.READING_WARM_PAPER] = enabled }
    }

    suspend fun setAllowDeviceCredentialFallback(enabled: Boolean) {
        context.browserDataStore.edit { it[Keys.DEVICE_CREDENTIAL_FALLBACK] = enabled }
    }

    suspend fun setAutoClearClipboardSeconds(seconds: Int) {
        context.browserDataStore.edit { it[Keys.CLIPBOARD_CLEAR_SECONDS] = seconds.coerceIn(0, 120) }
    }

    suspend fun setAskBeforeDownload(enabled: Boolean) {
        context.browserDataStore.edit { it[Keys.ASK_BEFORE_DOWNLOAD] = enabled }
    }

    suspend fun setVideoDetection(enabled: Boolean) {
        context.browserDataStore.edit { it[Keys.VIDEO_DETECTION] = enabled }
    }

    suspend fun setRestoreTabs(enabled: Boolean) {
        context.browserDataStore.edit { it[Keys.RESTORE_TABS] = enabled }
    }

    suspend fun setJavascriptEnabled(enabled: Boolean) {
        context.browserDataStore.edit { it[Keys.JAVASCRIPT_ENABLED] = enabled }
    }

    suspend fun setConfirmBeforeExit(enabled: Boolean) {
        context.browserDataStore.edit { it[Keys.CONFIRM_BEFORE_EXIT] = enabled }
    }

    suspend fun setClearTabsOnExit(enabled: Boolean) {
        context.browserDataStore.edit { it[Keys.CLEAR_TABS_ON_EXIT] = enabled }
    }

    suspend fun setClearCrashLogsOnExit(enabled: Boolean) {
        context.browserDataStore.edit { it[Keys.CLEAR_CRASH_LOGS_ON_EXIT] = enabled }
    }
}
