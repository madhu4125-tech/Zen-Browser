package app.zenbrowser.android.privacy

import android.content.Context
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import app.zenbrowser.android.BuildConfig
import app.zenbrowser.android.data.BrowserPreferences

/**
 * Applies hardened privacy, cookie, Safe Browsing, incognito, and debugging policies across all WebViews.
 */
object PrivacyManager {

    fun applyGlobalWebViewPolicy(preferences: BrowserPreferences) {
        // Disable remote WebView debugging in release builds.
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
    }

    fun privacyHeaders(preferences: BrowserPreferences): Map<String, String> {
        return if (preferences.sendGpcAndDnt) {
            mapOf("Sec-GPC" to "1", "DNT" to "1")
        } else {
            emptyMap()
        }
    }

    fun applyToWebView(
        webView: WebView,
        preferences: BrowserPreferences,
        desktopMode: Boolean,
        isIncognito: Boolean = false,
        siteOverride: app.zenbrowser.android.data.SitePrivacyOverride? = null
    ) {
        val blockThirdParty = siteOverride?.blockThirdPartyCookies ?: preferences.blockThirdPartyCookies
        val allowThirdParty = !isIncognito && !blockThirdParty
        val profileCookieManager = if (isIncognito && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            runCatching {
                androidx.webkit.ProfileStore.getInstance()
                    .getOrCreateProfile(INCOGNITO_PROFILE_NAME)
                    .cookieManager
            }.getOrNull()
        } else {
            null
        }
        val cookieManager = profileCookieManager ?: CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        // Always block third-party cookies inside private tabs regardless of global preference.
        cookieManager.setAcceptThirdPartyCookies(webView, allowThirdParty)

        val settings = webView.settings
        settings.javaScriptEnabled = siteOverride?.javascript ?: preferences.javascriptEnabled
        settings.domStorageEnabled = true
        settings.databaseEnabled = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.setGeolocationEnabled(false)
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(false)
        settings.mediaPlaybackRequiresUserGesture = true
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.cacheMode = if (isIncognito) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT

        // Apply Safe Browsing when supported by the installed Android System WebView.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
            WebSettingsCompat.setSafeBrowsingEnabled(settings, preferences.safeBrowsingEnabled)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            settings.safeBrowsingEnabled = preferences.safeBrowsingEnabled
        }

        // Disable outdated/unnecessary file URL access flags safely.
        @Suppress("DEPRECATION")
        settings.allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        settings.allowUniversalAccessFromFileURLs = false

        applyUserAgent(settings, siteOverride?.desktopMode ?: desktopMode)
    }

    fun applyUserAgent(settings: WebSettings, desktopMode: Boolean) {
        if (desktopMode) {
            settings.userAgentString =
                "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        } else {
            // Reset to Android System WebView default mobile UA.
            settings.userAgentString = null
        }
    }

    const val INCOGNITO_PROFILE_NAME = "zen_incognito"

    fun clearIncognitoData(context: Context, onComplete: (isolatedProfile: Boolean) -> Unit = {}) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            val profileStore = runCatching { androidx.webkit.ProfileStore.getInstance() }.getOrNull()
            if (profileStore != null) {
                runCatching {
                    val profile = profileStore.getProfile(INCOGNITO_PROFILE_NAME)
                    profile?.cookieManager?.removeAllCookies {
                        profile.cookieManager.flush()
                        runCatching { profile.webStorage.deleteAllData() }
                        runCatching { profileStore.deleteProfile(INCOGNITO_PROFILE_NAME) }
                        onComplete(true)
                    } ?: run {
                        onComplete(true)
                    }
                }.onFailure {
                    clearCookiesAndWebsiteData(context) { onComplete(false) }
                }
                return
            }
        }
        clearCookiesAndWebsiteData(context) { onComplete(false) }
    }

    fun clearCookiesAndWebsiteData(context: Context, onComplete: () -> Unit = {}) {
        val cookieManager = CookieManager.getInstance()
        cookieManager.removeAllCookies {
            cookieManager.flush()
            runCatching { WebStorage.getInstance().deleteAllData() }
            val tempWebView = runCatching { WebView(context.applicationContext) }.getOrNull()
            tempWebView?.apply {
                clearCache(true)
                clearHistory()
                clearFormData()
                destroy()
            }
            onComplete()
        }
    }

    fun clearCacheOnly(context: Context) {
        val tempWebView = runCatching { WebView(context.applicationContext) }.getOrNull()
        tempWebView?.apply {
            clearCache(true)
            destroy()
        }
    }
}
