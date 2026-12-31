package app.zenbrowser.android.browser

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.view.View
import android.webkit.DownloadListener
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import app.zenbrowser.android.data.BrowserPreferences
import app.zenbrowser.android.downloads.DetectedVideo
import app.zenbrowser.android.downloads.VideoDetector
import app.zenbrowser.android.privacy.PrivacyManager
import app.zenbrowser.android.privacy.TrackerBlocker
import app.zenbrowser.android.translation.PageTranslator
import app.zenbrowser.android.translation.TranslationBridge
import app.zenbrowser.android.translation.TranslationUiState
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.atomic.AtomicReference

data class PendingDownloadPrompt(
    val url: String,
    val userAgent: String?,
    val contentDisposition: String?,
    val mimeType: String?,
    val contentLength: Long,
    val referer: String? = null,
    val includeCookies: Boolean = true
)

/**
 * Maintains a memory-bounded LRU pool of live Android System WebView instances per tab.
 *
 * - WebViews are created with a [MutableContextWrapper] backed by the application context to avoid
 *   leaking an Activity across configuration changes or tab eviction; the base context can be swapped
 *   temporarily when attached to a window.
 * - Evicted WebViews save their back/forward navigation state into a [Bundle] and restore it on
 *   recreation. Permanently closed tabs drop their saved state.
 * - Uses [WebViewCompat.addWebMessageListener] for translation/reader messaging instead of
 *   `@JavascriptInterface`.
 */
class BrowserWebViewPool(
    private val maxLiveViews: Int = 4,
    private val maxSavedStates: Int = 20
) {
    private val liveViews = LinkedHashMap<String, WebView>(maxLiveViews, 0.75f, true)
    private val savedStates = object : LinkedHashMap<String, Bundle>(maxSavedStates, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bundle>?): Boolean {
            return size > maxSavedStates
        }
    }

    fun getExisting(tabId: String): WebView? = liveViews[tabId]

    fun attachActivityContext(webView: WebView, activityContext: Context) {
        val wrapper = webView.context as? MutableContextWrapper ?: return
        wrapper.baseContext = activityContext
    }

    fun detachActivityContext(webView: WebView) {
        val wrapper = webView.context as? MutableContextWrapper ?: return
        wrapper.baseContext = wrapper.applicationContext
    }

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
        onHistoryUpdated: (tabId: String, url: String, canBack: Boolean, canForward: Boolean) -> Unit = { _, _, _, _ -> },
        onShowFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams) -> Boolean = { _, _ -> false },
        onShowCustomView: (View, WebChromeClient.CustomViewCallback) -> Unit = { _, callback -> callback.onCustomViewHidden() },
        onHideCustomView: () -> Unit = {}
    ): WebView {
        liveViews[tab.id]?.let { existing ->
            attachActivityContext(existing, context)
            val prefsNow = preferencesProvider()
            PrivacyManager.applyToWebView(
                existing,
                prefsNow,
                tab.desktopMode,
                tab.isIncognito,
                siteOverride = prefsNow.siteOverrideFor(tab.domain)
            )
            return existing
        }

        evictIfNeeded()

        val currentUrlRef = AtomicReference(tab.url)
        val contextWrapper = MutableContextWrapper(context.applicationContext)

        val webView = WebView(contextWrapper).apply {
            if (tab.isIncognito && androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.MULTI_PROFILE)) {
                runCatching {
                    androidx.webkit.WebViewCompat.setProfile(this, PrivacyManager.INCOGNITO_PROFILE_NAME)
                }
            }
            val prefs = preferencesProvider()
            PrivacyManager.applyToWebView(
                this,
                prefs,
                tab.desktopMode,
                tab.isIncognito,
                siteOverride = prefs.siteOverrideFor(tab.domain)
            )

            TranslationBridge.attach(
                this,
                TranslationBridge(
                    currentTopLevelUrl = { currentUrlRef.get() },
                    onPageTextBatch = { origin, json ->
                        onTextBatchForTranslation(tab.id, origin, json)
                    },
                    onArticleExtracted = { origin, json ->
                        onArticleExtracted(tab.id, origin, json)
                    }
                )
            )

            setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
                onDownloadRequest(
                    PendingDownloadPrompt(
                        url = url,
                        userAgent = userAgent,
                        contentDisposition = contentDisposition,
                        mimeType = mimeType,
                        contentLength = contentLength,
                        referer = currentUrlRef.get().takeIf { it.isNotBlank() },
                        includeCookies = !tab.isIncognito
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

                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    if (filePathCallback == null || fileChooserParams == null) return false
                    return onShowFileChooser(filePathCallback, fileChooserParams)
                }

                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                    if (view == null || callback == null) return
                    onShowCustomView(view, callback)
                }

                override fun onHideCustomView() {
                    onHideCustomView()
                }

                override fun onPermissionRequest(request: PermissionRequest?) {
                    // Deny camera, microphone, protected media, and MIDI requests by default.
                    request?.deny()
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
                        val host = uri.host?.lowercase().orEmpty()
                        val isLocalHost = host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]"
                        if (scheme == "http" && request.isForMainFrame && !isLocalHost && preferencesProvider().httpsOnlyMode) {
                            onError(
                                tab.id,
                                "Blocked insecure HTTP connection (HTTPS-only mode). Turn off HTTPS-only mode in Settings → Privacy to visit http://$host.",
                                false
                            )
                            return true
                        }
                        if (request.isForMainFrame) {
                            currentUrlRef.set(urlStr)
                        }
                        return false
                    }
                    if (SearchHandler.isBlockedScheme(urlStr)) {
                        return true
                    }
                    if (SearchHandler.isExternalScheme(urlStr)) {
                        if (request.isForMainFrame || request.hasGesture()) {
                            onExternalUrl(uri)
                        }
                        return true
                    }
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
                    val pageDomain = SearchHandler.extractDomain(pageUrl ?: reqUrl)
                    val siteOverride = prefsNow.siteOverrideFor(pageDomain)

                    if (prefsNow.videoDetectionEnabled) {
                        val accept = request.requestHeaders?.get("Accept")
                        val reqUa = request.requestHeaders?.get("User-Agent")?.takeIf { it.isNotBlank() }
                        val reqReferer = request.requestHeaders?.get("Referer")?.takeIf { it.isNotBlank() } ?: pageUrl
                        val detected = VideoDetector.detect(
                            url = reqUrl,
                            mimeType = accept?.takeIf { it.startsWith("video/") },
                            sourceDomain = pageDomain,
                            userAgent = reqUa,
                            referer = reqReferer
                        )
                        if (detected != null) {
                            view?.post { onVideoDetected(tab.id, detected) }
                        }
                    }

                    val blockTrackers = siteOverride?.trackerBlocking ?: prefsNow.trackerBlockingEnabled
                    if (blockTrackers && trackerBlocker.shouldBlock(reqUrl, pageUrl)) {
                        view?.post { onTrackerBlocked(tab.id) }
                        return TrackerBlocker.createBlockedResponse()
                    }

                    return super.shouldInterceptRequest(view, request)
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    if (!url.isNullOrBlank()) {
                        currentUrlRef.set(url)
                        if (view != null) {
                            val prefsNow = preferencesProvider()
                            val domain = SearchHandler.extractDomain(url)
                            PrivacyManager.applyToWebView(
                                view,
                                prefsNow,
                                tab.desktopMode,
                                tab.isIncognito,
                                siteOverride = prefsNow.siteOverrideFor(domain)
                            )
                        }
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
                    discard(tab.id, preserveState = false)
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

        // Restore back/forward history if this tab was previously evicted under memory pressure.
        val restored = savedStates.remove(tab.id)?.let { bundle ->
            runCatching { webView.restoreState(bundle) }.getOrNull() != null
        } ?: false

        if (!restored && tab.url.isNotBlank()) {
            SearchHandler.sanitizeNavigationUrl(tab.url)?.let { safe ->
                val headers = PrivacyManager.privacyHeaders(preferencesProvider())
                if (headers.isNotEmpty()) webView.loadUrl(safe, headers) else webView.loadUrl(safe)
            }
        }
        attachActivityContext(webView, context)
        liveViews[tab.id] = webView
        return webView
    }

    fun discard(tabId: String, preserveState: Boolean = true) {
        if (!preserveState) {
            savedStates.remove(tabId)
        }
        liveViews.remove(tabId)?.let { wv ->
            runCatching {
                if (preserveState) {
                    val hasHistory = wv.copyBackForwardList().size > 0
                    if (hasHistory) {
                        val bundle = Bundle()
                        if (wv.saveState(bundle) != null) {
                            savedStates[tabId] = bundle
                        }
                    }
                }
                wv.stopLoading()
                TranslationBridge.detach(wv)
                detachActivityContext(wv)
                wv.destroy()
            }
        }
    }

    fun detachAllActivityContexts() {
        liveViews.values.forEach { detachActivityContext(it) }
    }

    fun trimMemory() {
        while (liveViews.size > 1) {
            val eldestKey = liveViews.entries.firstOrNull()?.key ?: break
            discard(eldestKey, preserveState = true)
        }
    }

    fun destroyAll() {
        val keys = liveViews.keys.toList()
        keys.forEach { discard(it, preserveState = false) }
        savedStates.clear()
    }

    private fun evictIfNeeded() {
        while (liveViews.size >= maxLiveViews) {
            val eldestKey = liveViews.entries.firstOrNull()?.key ?: break
            discard(eldestKey, preserveState = true)
        }
    }

    companion object {
        /**
         * Safely fills login inputs ONLY after fresh biometric confirmation AND strict exact-origin
         * verification of the active WebView URL in both Kotlin and the injected script.
         * Supports two-step (username-first) login forms and reports `"both"`, `"password"`,
         * `"username"`, or `"none"` to [onResult].
         */
        fun fillCredentialsSafely(
            webView: WebView,
            expectedOrigin: String,
            username: String,
            password: String,
            onResult: (String) -> Unit = {}
        ) {
            val currentOrigin = SearchHandler.extractOrigin(webView.url) ?: run {
                onResult("none")
                return
            }
            if (currentOrigin != expectedOrigin) {
                onResult("none")
                return
            }

            val expectedOriginJson = JSONObject.quote(expectedOrigin)
            val userJson = JSONObject.quote(username)
            val passJson = JSONObject.quote(password)
            val js = """
                (function() {
                  if (location.origin !== $expectedOriginJson) return "none";
                  var u = $userJson;
                  var p = $passJson;
                  function isVisible(el) {
                    if (!el || el.disabled || el.readOnly) return false;
                    var r = el.getBoundingClientRect();
                    return r.width > 0 && r.height > 0;
                  }
                  function setVal(el, val) {
                    if (!el) return false;
                    var proto = window.HTMLInputElement.prototype;
                    var desc = Object.getOwnPropertyDescriptor(proto, 'value');
                    if (desc && desc.set) {
                      desc.set.call(el, val);
                    } else {
                      el.value = val;
                    }
                    el.dispatchEvent(new Event('input', { bubbles: true }));
                    el.dispatchEvent(new Event('change', { bubbles: true }));
                    return true;
                  }
                  var passFields = Array.prototype.slice.call(document.querySelectorAll('input[type="password"]'));
                  var passField = passFields.find(isVisible) || passFields[0] || null;
                  if (passField) {
                    var form = passField.closest('form') || document;
                    var userCandidates = Array.prototype.slice.call(
                      form.querySelectorAll('input[type="email"], input[autocomplete*="username" i], input[autocomplete*="email" i], input[name*="user" i], input[name*="email" i], input[name*="login" i], input[id*="email" i], input[id*="user" i], input[type="text"]')
                    );
                    var userField = userCandidates.find(isVisible) || userCandidates[0] || null;
                    var filledUser = setVal(userField, u);
                    var filledPass = setVal(passField, p);
                    if (filledUser && filledPass) return "both";
                    if (filledPass) return "password";
                    return "none";
                  }
                  var step1Candidates = Array.prototype.slice.call(
                    document.querySelectorAll('input[type="email"], input[autocomplete*="username" i], input[autocomplete*="email" i], input[name*="email" i], input[name*="user" i], input[name*="login" i], input[id*="email" i], input[id*="user" i]')
                  );
                  var step1User = step1Candidates.find(isVisible) || step1Candidates[0] || null;
                  if (step1User && setVal(step1User, u)) {
                    return "username";
                  }
                  return "none";
                })();
            """.trimIndent()
            webView.evaluateJavascript(js) { raw ->
                val result = runCatching {
                    JSONTokener(raw).nextValue() as? String
                }.getOrNull() ?: "none"
                onResult(result)
            }
        }

        private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9._]+$")
        private const val GRANT_URI_FLAGS =
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION

        enum class ExternalOpenResult {
            OPENED,
            FALLBACK_LOADED,
            NO_APP_FOUND,
            BLOCKED
        }

        fun openExternalIntent(
            context: Context,
            uri: Uri,
            onFallbackUrl: (String) -> Unit = {}
        ): ExternalOpenResult {
            val urlStr = uri.toString().trim()
            if (urlStr.isEmpty() || SearchHandler.isBlockedScheme(urlStr)) {
                return ExternalOpenResult.BLOCKED
            }
            val scheme = SearchHandler.extractScheme(urlStr) ?: return ExternalOpenResult.BLOCKED

            if (scheme == "intent") {
                return handleIntentScheme(context, urlStr, onFallbackUrl)
            }

            if (!SearchHandler.isExternalScheme(urlStr)) {
                return ExternalOpenResult.BLOCKED
            }

            val browsableIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(browsableIntent)
                return ExternalOpenResult.OPENED
            } catch (_: ActivityNotFoundException) {
                if (scheme == "magnet") {
                    val directMagnetIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    return try {
                        context.startActivity(directMagnetIntent)
                        ExternalOpenResult.OPENED
                    } catch (_: Exception) {
                        ExternalOpenResult.NO_APP_FOUND
                    }
                }
                return ExternalOpenResult.NO_APP_FOUND
            } catch (_: SecurityException) {
                return ExternalOpenResult.BLOCKED
            } catch (_: Exception) {
                return ExternalOpenResult.NO_APP_FOUND
            }
        }

        private fun handleIntentScheme(
            context: Context,
            urlStr: String,
            onFallbackUrl: (String) -> Unit
        ): ExternalOpenResult {
            val parsed = runCatching {
                Intent.parseUri(urlStr, Intent.URI_INTENT_SCHEME)
            }.getOrNull() ?: return ExternalOpenResult.BLOCKED

            parsed.dataString?.let { data ->
                if (SearchHandler.isBlockedScheme(data)) {
                    return ExternalOpenResult.BLOCKED
                }
            }
            parsed.component = null
            parsed.selector = null
            parsed.flags = parsed.flags and GRANT_URI_FLAGS.inv()
            parsed.addCategory(Intent.CATEGORY_BROWSABLE)
            parsed.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

            try {
                context.startActivity(parsed)
                return ExternalOpenResult.OPENED
            } catch (_: ActivityNotFoundException) {
                val fallback = parsed.getStringExtra("browser_fallback_url")
                val safeFallback = SearchHandler.sanitizeNavigationUrl(fallback)
                if (safeFallback != null) {
                    onFallbackUrl(safeFallback)
                    return ExternalOpenResult.FALLBACK_LOADED
                }
                val pkg = parsed.`package`?.takeIf { PACKAGE_NAME_REGEX.matches(it) }
                if (pkg != null) {
                    val marketIntent = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("market://details?id=$pkg")
                    ).apply {
                        addCategory(Intent.CATEGORY_BROWSABLE)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    return try {
                        context.startActivity(marketIntent)
                        ExternalOpenResult.OPENED
                    } catch (_: Exception) {
                        ExternalOpenResult.NO_APP_FOUND
                    }
                }
                return ExternalOpenResult.NO_APP_FOUND
            } catch (_: SecurityException) {
                return ExternalOpenResult.BLOCKED
            } catch (_: Exception) {
                return ExternalOpenResult.NO_APP_FOUND
            }
        }

        fun applyTranslationStateOnResume(tabState: BrowserTabState): TranslationUiState {
            return tabState.translationState
        }
    }
}
