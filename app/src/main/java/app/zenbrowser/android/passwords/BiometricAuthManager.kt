package app.zenbrowser.android.passwords

import android.content.Context
import android.security.keystore.KeyPermanentlyInvalidatedException
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import javax.crypto.Cipher

sealed interface BiometricAvailability {
    data object Available : BiometricAvailability
    data class Unavailable(val reason: String) : BiometricAvailability
}

/**
 * Cryptographic per-access biometric verification gate.
 * Strictly requires BIOMETRIC_STRONG with a BiometricPrompt.CryptoObject bound to the
 * hardware-backed Keystore key. Never downgrades to BIOMETRIC_WEAK or DEVICE_CREDENTIAL.
 */
object BiometricAuthManager {

    fun checkAvailability(context: Context): BiometricAvailability {
        val manager = BiometricManager.from(context)
        return when (manager.canAuthenticate(BIOMETRIC_STRONG)) {
            BiometricManager.BIOMETRIC_SUCCESS -> BiometricAvailability.Available
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE ->
                BiometricAvailability.Unavailable("This device does not have strong biometric hardware available.")
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE ->
                BiometricAvailability.Unavailable("Biometric hardware is currently unavailable.")
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
                BiometricAvailability.Unavailable("No strong biometric credential is enrolled in Android Settings.")
            BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED ->
                BiometricAvailability.Unavailable("A security update is required before biometrics can be used.")
            else -> BiometricAvailability.Unavailable("Strong biometric authentication is unavailable on this device.")
        }
    }

    /**
     * Triggers a fresh BIOMETRIC_STRONG BiometricPrompt bound to [cipher] via CryptoObject.
     */
    fun authenticateWithCrypto(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        cipher: Cipher,
        onSuccess: (Cipher) -> Unit,
        onFailure: (message: String) -> Unit
    ) {
        val availability = checkAvailability(activity)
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
                    val authedCipher = result.cryptoObject?.cipher
                    if (authedCipher != null) {
                        onSuccess(authedCipher)
                    } else {
                        onFailure("Biometric verification did not return a cryptographic unlock token.")
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    onFailure(errString.toString().ifBlank { "Authentication cancelled." })
                }

                override fun onAuthenticationFailed() {
                    super.onAuthenticationFailed()
                    // Keep prompt active so user can retry.
                }
            }
        )

        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setConfirmationRequired(true)
            .setAllowedAuthenticators(BIOMETRIC_STRONG)
            .setNegativeButtonText("Cancel")
            .build()

        prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }

    /**
     * Unlocks a short-lived [VaultSession] using BIOMETRIC_STRONG + CryptoObject.
     * Callers MUST close the session (`session.use { ... }`) immediately after the single operation.
     */
    fun authenticateVault(
        activity: FragmentActivity,
        encryptionManager: EncryptionManager,
        title: String,
        subtitle: String,
        onUnlocked: (VaultSession) -> Unit,
        onFailure: (message: String) -> Unit
    ) {
        val availability = checkAvailability(activity)
        if (availability is BiometricAvailability.Unavailable) {
            onFailure(availability.reason)
            return
        }

        val (cipher, isInitializing) = try {
            encryptionManager.prepareVaultCipher()
        } catch (_: KeyPermanentlyInvalidatedException) {
            onFailure("Biometric enrollment changed, so the vault key was invalidated for safety. Restore from an encrypted backup after resetting.")
            return
        } catch (t: Throwable) {
            onFailure(t.message ?: "Could not initialize vault encryption key.")
            return
        }

        authenticateWithCrypto(
            activity = activity,
            title = title,
            subtitle = subtitle,
            cipher = cipher,
            onSuccess = { authedCipher ->
                val session = runCatching {
                    encryptionManager.unlockSessionFromCipher(authedCipher, isInitializing)
                }.getOrElse { err ->
                    onFailure(err.message ?: "Failed to unlock vault key.")
                    return@authenticateWithCrypto
                }
                onUnlocked(session)
            },
            onFailure = onFailure
        )
    }
}
