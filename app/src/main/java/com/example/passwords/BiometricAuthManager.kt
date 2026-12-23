package com.example.passwords

import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

sealed interface BiometricAvailability {
    data object Available : BiometricAvailability
    data class Unavailable(val reason: String) : BiometricAvailability
}

/**
 * Mandatory per-access biometric verification gate.
 * Never maintains an unlocked session and never silently downgrades when biometrics are missing.
 */
object BiometricAuthManager {

    fun checkAvailability(
        context: Context,
        allowDeviceCredentialFallback: Boolean
    ): BiometricAvailability {
        val authenticators = allowedAuthenticators(allowDeviceCredentialFallback)
        val manager = BiometricManager.from(context)
        return when (manager.canAuthenticate(authenticators)) {
            BiometricManager.BIOMETRIC_SUCCESS -> BiometricAvailability.Available
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE ->
                BiometricAvailability.Unavailable("This device does not have biometric hardware available.")
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE ->
                BiometricAvailability.Unavailable("Biometric hardware is currently unavailable.")
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
                BiometricAvailability.Unavailable("No biometric credential is enrolled in Android Settings.")
            BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED ->
                BiometricAvailability.Unavailable("A security update is required before biometrics can be used.")
            else -> BiometricAvailability.Unavailable("Biometric authentication is unavailable on this device.")
        }
    }

    /**
     * Triggers a fresh BiometricPrompt every single time sensitive password material is accessed.
     */
    fun authenticateForAccess(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        allowDeviceCredentialFallback: Boolean,
        onSuccess: () -> Unit,
        onFailure: (message: String) -> Unit
    ) {
        val availability = checkAvailability(activity, allowDeviceCredentialFallback)
        if (availability is BiometricAvailability.Unavailable) {
            onFailure(availability.reason)
            return
        }

        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    onFailure(errString.toString().ifBlank { "Authentication cancelled." })
                }

                override fun onAuthenticationFailed() {
                    super.onAuthenticationFailed()
                    // Keep prompt active so user can retry; do not prematurely treat as cancelled.
                }
            }
        )

        val authenticators = allowedAuthenticators(allowDeviceCredentialFallback)
        val infoBuilder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setConfirmationRequired(true)

        if (allowDeviceCredentialFallback && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            infoBuilder.setAllowedAuthenticators(authenticators)
        } else {
            infoBuilder.setAllowedAuthenticators(BIOMETRIC_STRONG or BIOMETRIC_WEAK)
            infoBuilder.setNegativeButtonText("Cancel")
        }

        prompt.authenticate(infoBuilder.build())
    }

    private fun allowedAuthenticators(allowDeviceCredentialFallback: Boolean): Int {
        return if (allowDeviceCredentialFallback && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BIOMETRIC_STRONG or BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        } else {
            BIOMETRIC_STRONG or BIOMETRIC_WEAK
        }
    }
}
