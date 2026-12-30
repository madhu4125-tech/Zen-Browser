package app.zenbrowser.android.translation

import android.net.Uri
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.zenbrowser.android.browser.SearchHandler
import org.json.JSONObject

/**
 * Strictly minimal origin-validated WebMessage bridge scoped ONLY to DOM text translation
 * and Reading Mode article extraction.
 *
 * Uses [WebViewCompat.addWebMessageListener] instead of `@JavascriptInterface`, and validates
 * the browser-provided [sourceOrigin] and [isMainFrame] rather than trusting any page-supplied URL.
 */
class TranslationBridge(
    private val currentTopLevelUrl: () -> String,
    private val onPageTextBatch: (originUrl: String, jsonPayload: String) -> Unit,
    private val onArticleExtracted: (originUrl: String, jsonPayload: String) -> Unit
) : WebViewCompat.WebMessageListener {

    override fun onPostMessage(
        view: WebView,
        message: WebMessageCompat,
        sourceOrigin: Uri,
        isMainFrame: Boolean,
        replyProxy: JavaScriptReplyProxy
    ) {
        if (!isMainFrame) return
        val raw = message.data ?: return
        if (raw.isBlank() || raw.length > MAX_PAYLOAD_CHARS) return

        val verifiedOrigin = validateSourceOrigin(sourceOrigin.toString(), currentTopLevelUrl()) ?: return
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val type = json.optString("type", "")
        when (type) {
            TYPE_TEXT_BATCH -> onPageTextBatch(verifiedOrigin, raw)
            TYPE_ARTICLE -> onArticleExtracted(verifiedOrigin, raw)
        }
    }

    companion object {
        const val LISTENER_NAME = "ZenTranslateBridge"
        const val TYPE_TEXT_BATCH = "text_batch"
        const val TYPE_ARTICLE = "article"
        private const val MAX_PAYLOAD_CHARS = 250_000
        private val ALLOWED_ORIGIN_RULES = setOf("https://*", "http://*")

        fun attach(webView: WebView, listener: TranslationBridge): Boolean {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                return false
            }
            WebViewCompat.addWebMessageListener(
                webView,
                LISTENER_NAME,
                ALLOWED_ORIGIN_RULES,
                listener
            )
            return true
        }

        fun detach(webView: WebView) {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                runCatching {
                    WebViewCompat.removeWebMessageListener(webView, LISTENER_NAME)
                }
            }
        }

        internal fun validateSourceOrigin(sourceOrigin: String?, topLevelUrl: String?): String? {
            val normalizedSource = SearchHandler.extractOrigin(sourceOrigin) ?: return null
            val normalizedTop = SearchHandler.extractOrigin(topLevelUrl) ?: return null
            if (!normalizedSource.startsWith("https://") && !normalizedSource.startsWith("http://")) {
                return null
            }
            return if (normalizedSource == normalizedTop) normalizedSource else null
        }
    }
}
