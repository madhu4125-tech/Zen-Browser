package com.example.passwords

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.autofill.Dataset
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.example.BrowserApplication
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Minimal biometric gate Activity launched by BrowserAutofillService.
 * Decrypts and returns a single matched credential ONLY after fresh biometric confirmation.
 */
@RequiresApi(Build.VERSION_CODES.O)
class AutofillAuthActivity : FragmentActivity() {

    companion object {
        const val EXTRA_CREDENTIAL_ID = "credential_id"
        const val EXTRA_EXPECTED_ORIGIN = "expected_origin"
        const val EXTRA_USERNAME_ID = "username_id"
        const val EXTRA_PASSWORD_ID = "password_id"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val credId = intent.getLongExtra(EXTRA_CREDENTIAL_ID, -1L)
        val expectedOrigin = intent.getStringExtra(EXTRA_EXPECTED_ORIGIN).orEmpty()
        @Suppress("DEPRECATION")
        val usernameId = intent.getParcelableExtra<AutofillId>(EXTRA_USERNAME_ID)
        @Suppress("DEPRECATION")
        val passwordId = intent.getParcelableExtra<AutofillId>(EXTRA_PASSWORD_ID)

        if (credId <= 0L || expectedOrigin.isBlank() || passwordId == null) {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }

        val app = applicationContext as? BrowserApplication ?: run {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }

        lifecycleScope.launch {
            val prefs = app.preferencesRepository.preferences.first()
            BiometricAuthManager.authenticateForAccess(
                activity = this@AutofillAuthActivity,
                title = "Autofill login",
                subtitle = "Confirm identity for $expectedOrigin",
                allowDeviceCredentialFallback = prefs.allowDeviceCredentialFallback,
                onSuccess = {
                    lifecycleScope.launch {
                        val all = app.passwordRepository.getAllSnapshot()
                        val entity = all.firstOrNull { it.id == credId && it.origin == expectedOrigin }
                        val plain = if (entity != null) app.passwordRepository.decryptPasswordById(credId) else null
                        if (entity == null || plain == null) {
                            setResult(Activity.RESULT_CANCELED)
                            finish()
                            return@launch
                        }
                        val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
                            setTextViewText(android.R.id.text1, entity.username)
                        }
                        val builder = Dataset.Builder(presentation)
                        if (usernameId != null) {
                            builder.setValue(usernameId, AutofillValue.forText(entity.username), presentation)
                        }
                        builder.setValue(passwordId, AutofillValue.forText(plain), presentation)
                        val reply = Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, builder.build())
                        setResult(Activity.RESULT_OK, reply)
                        finish()
                    }
                },
                onFailure = {
                    setResult(Activity.RESULT_CANCELED)
                    finish()
                }
            )
        }
    }
}
