package com.example.privacy

import android.content.Context
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.example.BuildConfig
import com.example.data.BrowserPreferences

/**
 * Applies hardened privacy, cookie, Safe Browsing, and debugging policies across all WebViews.
 */
object PrivacyManager {

    fun applyGlobalWebViewPolicy(preferences: BrowserPreferences) {
        // Disable remote WebView debugging in release builds.
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
    }

    fun applyToWebView(webView: WebView, preferences: BrowserPreferences, desktopMode: Boolean) {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, !preferences.blockThirdPartyCookies)

        val settings = webView.settings
        settings.javaScriptEnabled = preferences.javascriptEnabled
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
        settings.cacheMode = WebSettings.LOAD_DEFAULT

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

        applyUserAgent(settings, desktopMode)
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

    fun clearCookiesAndWebsiteData(context: Context, onComplete: () -> Unit = {}) {
        val cookieManager = CookieManager.getInstance()
        cookieManager.removeAllCookies {
            cookieManager.flush()
            WebStorage.getInstance().deleteAllData()
            val tempWebView = runCatching { WebView(context) }.getOrNull()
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
        val tempWebView = runCatching { WebView(context) }.getOrNull()
        tempWebView?.apply {
            clearCache(true)
            destroy()
        }
    }
}
