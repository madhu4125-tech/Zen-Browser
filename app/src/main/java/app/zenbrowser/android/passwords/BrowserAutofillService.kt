package app.zenbrowser.android.passwords

import android.app.PendingIntent
import android.app.assist.AssistStructure
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import app.zenbrowser.android.BrowserApplication
import app.zenbrowser.android.browser.SearchHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Pure descriptor representation of a ViewNode so autofill field detection can be thoroughly
 * unit tested on the JVM without mocking final framework AssistStructure classes.
 */
data class AutofillNodeDescriptor<ID>(
    val id: ID?,
    val webScheme: String? = null,
    val webDomain: String? = null,
    val htmlTag: String? = null,
    val htmlAttributes: Map<String, String> = emptyMap(),
    val autofillHints: List<String> = emptyList(),
    val inputType: Int = 0,
    val className: String = "",
    val autofillType: Int = View.AUTOFILL_TYPE_TEXT
)

data class ParsedAutofillForm<ID>(
    val webScheme: String?,
    val webDomain: String,
    val usernameId: ID?,
    val passwordId: ID?
)

/**
 * Optional system AutofillService.
 * - Accepts `webDomain` ONLY from an explicit allowlist of known browsers.
 * - Detects password fields via htmlInfo (`type=password`), then `autofillHints`, then proper
 *   `InputType` class/variation masks. First match wins for both username and password.
 * - ALWAYS requires fresh BIOMETRIC_STRONG CryptoObject verification via AutofillAuthActivity.
 */
@RequiresApi(Build.VERSION_CODES.O)
class BrowserAutofillService : AutofillService() {

    companion object {
        val ALLOWED_BROWSER_PACKAGES: Set<String> = setOf(
            "app.zenbrowser.android",
            "com.android.chrome",
            "com.chrome.beta",
            "com.chrome.dev",
            "com.chrome.canary",
            "org.mozilla.firefox",
            "org.mozilla.firefox_beta",
            "org.mozilla.fenix",
            "org.mozilla.focus",
            "com.brave.browser",
            "com.brave.browser_beta",
            "com.brave.browser_nightly",
            "com.microsoft.emmx",
            "com.duckduckgo.mobile.android",
            "com.sec.android.app.sbrowser",
            "com.sec.android.app.sbrowser.beta",
            "com.opera.browser",
            "com.opera.mini.native",
            "com.opera.touch",
            "com.vivaldi.browser",
            "com.kiwibrowser.browser",
            "org.cromite.cromite",
            "org.bromite.bromite",
            "org.torproject.torbrowser"
        )

        fun isAllowedBrowserPackage(packageName: String?): Boolean {
            if (packageName.isNullOrBlank()) return false
            return packageName in ALLOWED_BROWSER_PACKAGES
        }

        internal fun isPasswordInputType(inputType: Int): Boolean {
            val typeClass = inputType and InputType.TYPE_MASK_CLASS
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            return when (typeClass) {
                InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
                else -> false
            }
        }

        internal fun isUsernameInputType(inputType: Int): Boolean {
            val typeClass = inputType and InputType.TYPE_MASK_CLASS
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            return typeClass == InputType.TYPE_CLASS_TEXT && (
                variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
                )
        }

        internal fun <ID> parseDescriptors(nodes: List<AutofillNodeDescriptor<ID>>): ParsedAutofillForm<ID>? {
            var scheme: String? = null
            var domain: String? = null
            var usernameId: ID? = null
            var passwordId: ID? = null

            for (node in nodes) {
                if (!node.webDomain.isNullOrBlank() && domain == null) {
                    domain = node.webDomain.trim()
                    scheme = node.webScheme?.trim()
                }
                val id = node.id ?: continue
                if (node.autofillType != View.AUTOFILL_TYPE_TEXT) continue

                val isInputTag = node.htmlTag.equals("input", ignoreCase = true)
                val htmlType = if (isInputTag) node.htmlAttributes["type"]?.lowercase() else null
                val htmlAutocomplete = if (isInputTag) node.htmlAttributes["autocomplete"]?.lowercase() else null

                val isPasswordByHtml = htmlType == "password"
                val isPasswordByHint = node.autofillHints.any {
                    it.equals("password", ignoreCase = true) ||
                        it.equals("newPassword", ignoreCase = true) ||
                        it.contains("password", ignoreCase = true)
                }
                val isPasswordByType = isPasswordInputType(node.inputType)
                val isPassword = isPasswordByHtml || isPasswordByHint || isPasswordByType

                if (isPassword) {
                    if (passwordId == null) {
                        passwordId = id
                    }
                    continue
                }

                val isUsernameByHtml = htmlType == "email" ||
                    htmlAutocomplete?.contains("username") == true ||
                    htmlAutocomplete?.contains("email") == true
                val isUsernameByHint = node.autofillHints.any {
                    it.contains("username", ignoreCase = true) ||
                        it.contains("email", ignoreCase = true)
                }
                val isUsernameByType = isUsernameInputType(node.inputType)
                val isTextEdit = node.className.contains("EditText", ignoreCase = true) ||
                    (isInputTag && (htmlType == null || htmlType == "text" || htmlType == "tel"))

                if ((isUsernameByHtml || isUsernameByHint || isUsernameByType || isTextEdit) && usernameId == null) {
                    usernameId = id
                }
            }

            val foundDomain = domain?.takeIf {
                it.isNotBlank() && !it.contains('/') && !it.contains('\\')
            } ?: return null
            if (passwordId == null) return null
            return ParsedAutofillForm(scheme, foundDomain, usernameId, passwordId)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onFillRequest(
        request: FillRequest,
        cancellationSignal: CancellationSignal,
        callback: FillCallback
    ) {
        val structure = request.fillContexts.lastOrNull()?.structure ?: run {
            callback.onSuccess(null)
            return
        }

        // Only trust webDomain from explicitly allowlisted browsers.
        val sourcePackage = structure.activityComponent?.packageName
        if (!isAllowedBrowserPackage(sourcePackage)) {
            callback.onSuccess(null)
            return
        }

        val parsed = parseAssistStructure(structure) ?: run {
            callback.onSuccess(null)
            return
        }

        val scheme = parsed.webScheme?.lowercase()?.takeIf { it == "http" || it == "https" } ?: "https"
        val origin = SearchHandler.extractOrigin("$scheme://${parsed.webDomain}") ?: run {
            callback.onSuccess(null)
            return
        }

        val app = applicationContext as? BrowserApplication ?: run {
            callback.onSuccess(null)
            return
        }

        val job = serviceScope.launch {
            val matches = runCatching {
                app.passwordRepository.findMatchesForUrl(origin)
            }.getOrDefault(emptyList())

            if (cancellationSignal.isCanceled) return@launch
            if (matches.isEmpty()) {
                callback.onSuccess(null)
                return@launch
            }

            val responseBuilder = FillResponse.Builder()
            for (meta in matches.take(3)) {
                val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
                    setTextViewText(android.R.id.text1, "${meta.username} • ${meta.name} (Biometric)")
                }
                val authIntent = Intent(this@BrowserAutofillService, AutofillAuthActivity::class.java).apply {
                    putExtra(AutofillAuthActivity.EXTRA_CREDENTIAL_ID, meta.id)
                    putExtra(AutofillAuthActivity.EXTRA_EXPECTED_ORIGIN, origin)
                    parsed.usernameId?.let { putExtra(AutofillAuthActivity.EXTRA_USERNAME_ID, it) }
                    parsed.passwordId?.let { putExtra(AutofillAuthActivity.EXTRA_PASSWORD_ID, it) }
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                val sender = PendingIntent.getActivity(
                    this@BrowserAutofillService,
                    meta.id.toInt(),
                    authIntent,
                    flags
                ).intentSender

                val datasetBuilder = Dataset.Builder(presentation)
                datasetBuilder.setAuthentication(sender)
                parsed.usernameId?.let { datasetBuilder.setValue(it, null, presentation) }
                parsed.passwordId?.let { datasetBuilder.setValue(it, null, presentation) }
                responseBuilder.addDataset(datasetBuilder.build())
            }

            if (!cancellationSignal.isCanceled) {
                callback.onSuccess(responseBuilder.build())
            }
        }

        cancellationSignal.setOnCancelListener { job.cancel() }
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        callback.onSuccess()
    }

    internal fun parseAssistStructure(structure: AssistStructure): ParsedAutofillForm<AutofillId>? {
        val collected = mutableListOf<AutofillNodeDescriptor<AutofillId>>()

        fun traverse(node: AssistStructure.ViewNode) {
            val attrs = mutableMapOf<String, String>()
            val htmlInfo = node.htmlInfo
            val htmlTag = htmlInfo?.tag
            htmlInfo?.attributes?.forEach { pair ->
                val k = pair.first?.lowercase()
                val v = pair.second
                if (!k.isNullOrBlank() && v != null) {
                    attrs[k] = v
                }
            }
            val webScheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                node.webScheme
            } else {
                null
            }
            collected.add(
                AutofillNodeDescriptor(
                    id = node.autofillId,
                    webScheme = webScheme,
                    webDomain = node.webDomain,
                    htmlTag = htmlTag,
                    htmlAttributes = attrs,
                    autofillHints = node.autofillHints?.toList().orEmpty(),
                    inputType = node.inputType,
                    className = node.className.orEmpty(),
                    autofillType = node.autofillType
                )
            )
            for (i in 0 until node.childCount) {
                traverse(node.getChildAt(i))
            }
        }

        for (i in 0 until structure.windowNodeCount) {
            traverse(structure.getWindowNodeAt(i).rootViewNode)
        }
        return parseDescriptors(collected)
    }
}
