package com.example.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.webkit.DownloadListener
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.data.BrowserPreferences
import com.example.downloads.DetectedVideo
import com.example.downloads.VideoDetector
import com.example.privacy.PrivacyManager
import com.example.privacy.TrackerBlocker
import com.example.translation.PageTranslator
import com.example.translation.TranslationBridge
import com.example.translation.TranslationUiState
import org.json.JSONArray
import org.json.JSONTokener
import java.util.concurrent.atomic.AtomicReference

data class PendingDownloadPrompt(
    val url: String,
    val userAgent: String?,
    val contentDisposition: String?,
    val mimeType: String?,
    val contentLength: Long
)

/**
 * Maintains a memory-bounded LRU pool of live Android System WebView instances per tab.
 * Old inactive WebViews are destroyed under memory pressure and reloaded cleanly on selection.
 */
class BrowserWebViewPool(
    private val maxLiveViews: Int = 4
) {
    private val liveViews = LinkedHashMap<String, WebView>(maxLiveViews, 0.75f, true)

    fun getExisting(tabId: String): WebView? = liveViews[tabId]

    @SuppressLint("SetJavaScriptEnabled")
    fun getOrCreate(
        context: Context,
        tab: BrowserTabState,
        preferencesProvider: () -> BrowserPreferences,
        trackerBlocker: TrackerBlocker,
        onPageStarted: (tabId: String, url: String) -> Unit,
        onPageFinished: (tabId: String, url: String, title: String, canBack: Boolean, canForward: Boolean) -> Unit,
        onProgressChanged: (tabId: String, progress: Int) -> Unit,
        onTitleChanged: (tabId: String, title: String) -> Unit,
        onFaviconChanged: (tabId: String, icon: Bitmap?) -> Unit,
        onTrackerBlocked: (tabId: String) -> Unit,
        onVideoDetected: (tabId: String, video: DetectedVideo) -> Unit,
        onError: (tabId: String, message: String, isSsl: Boolean) -> Unit,
        onDownloadRequest: (PendingDownloadPrompt) -> Unit,
        onTextBatchForTranslation: (tabId: String, originUrl: String, jsonPayload: String) -> Unit,
        onArticleExtracted: (tabId: String, originUrl: String, jsonPayload: String) -> Unit,
        onExternalUrl: (Uri) -> Unit,
        onHistoryUpdated: (tabId: String, url: String, canBack: Boolean, canForward: Boolean) -> Unit = { _, _, _, _ -> }
    ): WebView {
        liveViews[tab.id]?.let { existing ->
            PrivacyManager.applyToWebView(existing, preferencesProvider(), tab.desktopMode)
            return existing
        }

        evictIfNeeded()

        val currentUrlRef = AtomicReference(tab.url)

        val webView = WebView(context).apply {
            val prefs = preferencesProvider()
            PrivacyManager.applyToWebView(this, prefs, tab.desktopMode)

            // Attach ONLY the minimal origin-validated translation bridge.
            // Use thread-safe AtomicReference because @JavascriptInterface runs on a background thread.
            addJavascriptInterface(
                TranslationBridge(
                    currentTopLevelUrl = { currentUrlRef.get() },
                    onPageTextBatch = { origin, json ->
                        onTextBatchForTranslation(tab.id, origin, json)
                    },
                    onArticleExtracted = { origin, json ->
                        onArticleExtracted(tab.id, origin, json)
                    }
                ),
                TranslationBridge.INTERFACE_NAME
            )

            setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
                onDownloadRequest(
                    PendingDownloadPrompt(
                        url = url,
                        userAgent = userAgent,
                        contentDisposition = contentDisposition,
                        mimeType = mimeType,
                        contentLength = contentLength
                    )
                )
            })

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    onProgressChanged(tab.id, newProgress)
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (!title.isNullOrBlank()) {
                        onTitleChanged(tab.id, title)
                    }
                }

                override fun onReceivedIcon(view: WebView?, icon: Bitmap?) {
                    onFaviconChanged(tab.id, icon)
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val uri = request?.url ?: return false
                    val urlStr = uri.toString()
                    val scheme = uri.scheme?.lowercase().orEmpty()

                    if (scheme == "http" || scheme == "https") {
                        if (request.isForMainFrame) {
                            currentUrlRef.set(urlStr)
                        }
                        return false // Allow WebView to navigate normally
                    }
                    if (SearchHandler.isExternalScheme(urlStr)) {
                        onExternalUrl(uri)
                        return true
                    }
                    // Block unsafe schemes like javascript:, file:, content:, data:
                    return true
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val reqUrl = request?.url?.toString() ?: return null
                    if (request.isForMainFrame) {
                        currentUrlRef.set(reqUrl)
                    }
                    val pageUrl = currentUrlRef.get().takeIf { it.isNotBlank() }
                    val prefsNow = preferencesProvider()

                    // Passive direct-video detection (never auto-downloads, respects DRM)
                    if (prefsNow.videoDetectionEnabled) {
                        val accept = request.requestHeaders?.get("Accept")
                        val detected = VideoDetector.detect(
                            url = reqUrl,
                            mimeType = accept?.takeIf { it.startsWith("video/") },
                            sourceDomain = SearchHandler.extractDomain(pageUrl ?: reqUrl)
                        )
                        if (detected != null) {
                            view?.post { onVideoDetected(tab.id, detected) }
                        }
                    }

                    // Local hostname-based tracker blocking
                    if (prefsNow.trackerBlockingEnabled && trackerBlocker.shouldBlock(reqUrl, pageUrl)) {
                        view?.post { onTrackerBlocked(tab.id) }
                        return TrackerBlocker.createBlockedResponse()
                    }

                    return super.shouldInterceptRequest(view, request)
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    if (!url.isNullOrBlank()) {
                        currentUrlRef.set(url)
                        onPageStarted(tab.id, url)
                    }
                }

                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    super.doUpdateVisitedHistory(view, url, isReload)
                    if (view != null && !url.isNullOrBlank()) {
                        currentUrlRef.set(url)
                        onHistoryUpdated(tab.id, url, view.canGoBack(), view.canGoForward())
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (view == null || url.isNullOrBlank()) return
                    currentUrlRef.set(url)
                    onPageFinished(
                        tab.id,
                        url,
                        view.title.orEmpty(),
                        view.canGoBack(),
                        view.canGoForward()
                    )
                    // Scan DOM <video> tags passively
                    if (preferencesProvider().videoDetectionEnabled) {
                        view.evaluateJavascript(PageTranslator.DETECT_VIDEO_ELEMENTS_JS) { raw ->
                            val domain = SearchHandler.extractDomain(url)
                            runCatching {
                                if (raw.isNullOrBlank() || raw == "null") return@runCatching
                                val decoded = JSONTokener(raw).nextValue() as? String ?: return@runCatching
                                val arr = JSONArray(decoded)
                                for (i in 0 until arr.length()) {
                                    val src = arr.optString(i)
                                    val detected = VideoDetector.detect(src, sourceDomain = domain)
                                    if (detected != null) {
                                        onVideoDetected(tab.id, detected)
                                    }
                                }
                            }
                        }
                    }
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        val desc = error?.description?.toString()?.takeIf { it.isNotBlank() }
                            ?: "Unable to load this page."
                        onError(tab.id, desc, false)
                    }
                }

                override fun onReceivedSslError(
                    view: WebView?,
                    handler: SslErrorHandler?,
                    error: SslError?
                ) {
                    // STRICT SECURITY: Never bypass SSL/TLS certificate errors.
                    handler?.cancel()
                    onError(
                        tab.id,
                        "Connection blocked: this site's security certificate could not be verified.",
                        true
                    )
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean {
                    // Discard the dead WebView so the user can reload this tab without crashing the app.
                    discard(tab.id)
                    val crashed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        detail?.didCrash() == true
                    } else {
                        false
                    }
                    val message = if (crashed) {
                        "This webpage stopped unexpectedly. Tap Try again to reload it."
                    } else {
                        "This webpage was closed to free memory. Tap Try again to reload it."
                    }
                    onError(tab.id, message, false)
                    return true
                }
            }
        }

        if (tab.url.isNotBlank()) {
            SearchHandler.sanitizeNavigationUrl(tab.url)?.let { webView.loadUrl(it) }
        }
        liveViews[tab.id] = webView
        return webView
    }

    fun discard(tabId: String) {
        liveViews.remove(tabId)?.let { wv ->
            runCatching {
                wv.stopLoading()
                wv.removeJavascriptInterface(TranslationBridge.INTERFACE_NAME)
                wv.destroy()
            }
        }
    }

    fun trimMemory() {
        // Keep only the most recently accessed WebView when memory is tight.
        while (liveViews.size > 1) {
            val eldestKey = liveViews.entries.firstOrNull()?.key ?: break
            discard(eldestKey)
        }
    }

    fun destroyAll() {
        val keys = liveViews.keys.toList()
        keys.forEach { discard(it) }
    }

    private fun evictIfNeeded() {
        while (liveViews.size >= maxLiveViews) {
            val eldestKey = liveViews.entries.firstOrNull()?.key ?: break
            discard(eldestKey)
        }
    }

    companion object {
        /**
         * Safely fills login inputs ONLY after fresh biometric confirmation AND strict exact-origin verification.
         * Never exposes vault contents back to arbitrary webpage JavaScript.
         */
        fun fillCredentialsSafely(
            webView: WebView,
            expectedOrigin: String,
            username: String,
            password: String
        ) {
            val currentOrigin = SearchHandler.extractOrigin(webView.url) ?: return
            if (currentOrigin != expectedOrigin) return

            val userJson = org.json.JSONObject.quote(username)
            val passJson = org.json.JSONObject.quote(password)
            val js = """
                (function() {
                  var u = $userJson;
                  var p = $passJson;
                  var passField = document.querySelector('input[type="password"]');
                  if (!passField) return false;
                  var form = passField.closest('form') || document;
                  var userField = form.querySelector('input[type="email"], input[name*="user" i], input[name*="email" i], input[autocomplete="username"], input[type="text"]');
                  function setVal(el, val) {
                    if (!el) return;
                    var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
                    setter.call(el, val);
                    el.dispatchEvent(new Event('input', { bubbles: true }));
                    el.dispatchEvent(new Event('change', { bubbles: true }));
                  }
                  setVal(userField, u);
                  setVal(passField, p);
                  return true;
                })();
            """.trimIndent()
            webView.evaluateJavascript(js, null)
        }

        fun openExternalIntent(context: Context, uri: Uri): Boolean {
            return try {
                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            } catch (_: Exception) {
                false
            }
        }

        fun applyTranslationStateOnResume(tabState: BrowserTabState): TranslationUiState {
            return tabState.translationState
        }
    }
}
