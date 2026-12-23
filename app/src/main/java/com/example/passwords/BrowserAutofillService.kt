package com.example.passwords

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
import android.view.View
import android.view.autofill.AutofillId
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import com.example.BrowserApplication
import com.example.browser.SearchHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Optional system AutofillService.
 * Strictly matches exact web origin (including scheme on API 28+) and ALWAYS requires
 * fresh biometric verification via AutofillAuthActivity before releasing any credential.
 */
@RequiresApi(Build.VERSION_CODES.O)
class BrowserAutofillService : AutofillService() {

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
        // Explicit saving is handled inside the browser vault UI for transparent user control.
        callback.onSuccess()
    }

    private data class ParsedForm(
        val webScheme: String?,
        val webDomain: String,
        val usernameId: AutofillId?,
        val passwordId: AutofillId?
    )

    private fun parseAssistStructure(structure: AssistStructure): ParsedForm? {
        var scheme: String? = null
        var domain: String? = null
        var userId: AutofillId? = null
        var passId: AutofillId? = null

        fun traverse(node: AssistStructure.ViewNode) {
            if (!node.webDomain.isNullOrBlank() && domain == null) {
                domain = node.webDomain?.trim()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    scheme = node.webScheme?.trim()
                }
            }
            val hints = node.autofillHints.orEmpty()
            val className = node.className.orEmpty()
            val isPassword = hints.any { it.contains("password", ignoreCase = true) } ||
                (node.inputType and 0x80) != 0 || (node.inputType and 0x10) != 0
            val isUsername = hints.any {
                it.contains("username", ignoreCase = true) || it.contains("email", ignoreCase = true)
            } || (className.contains("EditText") && !isPassword && userId == null)

            if (isPassword && node.autofillId != null) {
                passId = node.autofillId
            } else if (isUsername && node.autofillId != null && node.autofillType == View.AUTOFILL_TYPE_TEXT) {
                userId = node.autofillId
            }
            for (i in 0 until node.childCount) {
                traverse(node.getChildAt(i))
            }
        }

        for (i in 0 until structure.windowNodeCount) {
            traverse(structure.getWindowNodeAt(i).rootViewNode)
        }
        val foundDomain = domain?.takeIf { it.isNotBlank() && !it.contains('/') } ?: return null
        if (passId == null) return null
        return ParsedForm(scheme, foundDomain, userId, passId)
    }
}
