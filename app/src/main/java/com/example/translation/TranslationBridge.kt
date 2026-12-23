package com.example.translation

import android.net.Uri
import android.webkit.JavascriptInterface

/**
 * Strictly minimal JavaScript bridge scoped ONLY to DOM text translation.
 * Exposes NO password, storage, network, filesystem, or device APIs.
 * Every message is origin-validated against the active top-level page URL.
 */
class TranslationBridge(
    private val currentTopLevelUrl: () -> String,
    private val onPageTextBatch: (originUrl: String, jsonPayload: String) -> Unit,
    private val onArticleExtracted: (originUrl: String, jsonPayload: String) -> Unit
) {
    companion object {
        const val INTERFACE_NAME = "ZenTranslateBridge"
        private const val MAX_PAYLOAD_CHARS = 250_000
    }

    @JavascriptInterface
    fun submitTextBatch(sourceUrl: String?, jsonPayload: String?) {
        if (sourceUrl.isNullOrBlank() || jsonPayload.isNullOrBlank()) return
        if (jsonPayload.length > MAX_PAYLOAD_CHARS) return
        if (!isSameOrigin(sourceUrl, currentTopLevelUrl())) return
        onPageTextBatch(sourceUrl, jsonPayload)
    }

    @JavascriptInterface
    fun submitArticle(sourceUrl: String?, jsonPayload: String?) {
        if (sourceUrl.isNullOrBlank() || jsonPayload.isNullOrBlank()) return
        if (jsonPayload.length > MAX_PAYLOAD_CHARS) return
        if (!isSameOrigin(sourceUrl, currentTopLevelUrl())) return
        onArticleExtracted(sourceUrl, jsonPayload)
    }

    private fun isSameOrigin(a: String, b: String): Boolean {
        val ua = runCatching { Uri.parse(a) }.getOrNull() ?: return false
        val ub = runCatching { Uri.parse(b) }.getOrNull() ?: return false
        val hostA = ua.host?.lowercase() ?: return false
        val hostB = ub.host?.lowercase() ?: return false
        return ua.scheme?.equals(ub.scheme, ignoreCase = true) == true && hostA == hostB
    }
}
