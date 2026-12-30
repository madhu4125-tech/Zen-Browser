package app.zenbrowser.android.passwords

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.Base64
import java.io.Closeable
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class EncryptedPayload(
    val ciphertextBase64: String,
    val ivBase64: String
)

/**
 * Short-lived decrypted vault key handle authorized by a BiometricPrompt CryptoObject.
 * Always use with `.use { ... }` so the in-memory DEK bytes are overwritten when the operation finishes.
 */
class VaultSession(private val dekBytes: ByteArray) : Closeable {
    private val secretKey: SecretKey = SecretKeySpec(dekBytes, "AES")
    @Volatile
    private var closed = false

    fun encrypt(plaintext: CharArray): EncryptedPayload {
        check(!closed) { "Vault session is closed." }
        return EncryptionManager.encryptWithKey(secretKey, plaintext)
    }

    fun encrypt(plaintext: String): EncryptedPayload {
        check(!closed) { "Vault session is closed." }
        val chars = plaintext.toCharArray()
        return try {
            EncryptionManager.encryptWithKey(secretKey, chars)
        } finally {
            chars.fill('\u0000')
        }
    }

    fun decrypt(payload: EncryptedPayload): String {
        check(!closed) { "Vault session is closed." }
        return EncryptionManager.decryptWithKey(secretKey, payload)
    }

    override fun close() {
        if (!closed) {
            closed = true
            dekBytes.fill(0)
        }
    }
}

/**
 * Cryptographic vault key manager:
 * - A hardware-backed Android Keystore AES-256-GCM master key (KEK) with
 *   `setUserAuthenticationRequired(true)`, `setInvalidatedByBiometricEnrollment(true)`,
 *   per-use `AUTH_BIOMETRIC_STRONG`, and StrongBox when supported by the device.
 * - A random 256-bit Data Encryption Key (DEK) wrapped by the KEK. Unwrapping/wrapping
 *   requires a BiometricPrompt CryptoObject authentication on every vault access.
 * - PBKDF2WithHmacSHA256 + AES-256-GCM encrypted backup envelopes.
 */
class EncryptionManager(private val context: Context? = null) {

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "zen_browser_vault_kek_v2"
        private const val PREFS_NAME = "zen_vault_wrapped_dek"
        private const val PREF_DEK_CIPHERTEXT = "dek_ct"
        private const val PREF_DEK_IV = "dek_iv"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val GCM_IV_BYTES = 12
        private const val BACKUP_SALT_BYTES = 16
        private const val BACKUP_ITERATIONS = 120_000
        private const val KEY_BITS = 256
        private const val DEK_BYTES = 32

        private const val LOWER = "abcdefghijkmnopqrstuvwxyz"
        private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"
        private const val DIGITS = "23456789"
        private const val SYMBOLS = "!@#\$%^&*-_=+?"

        private const val MIN_BACKUP_ITERATIONS = 10_000
        private const val MAX_BACKUP_ITERATIONS = 500_000

        /**
         * Pure AES-256-GCM encrypt helper usable directly in JVM unit tests as well as runtime.
         */
        fun encryptWithKey(key: SecretKey, plaintext: CharArray): EncryptedPayload {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val charBuffer = java.nio.CharBuffer.wrap(plaintext)
            val byteBuffer = StandardCharsets.UTF_8.encode(charBuffer)
            val bytes = ByteArray(byteBuffer.remaining())
            byteBuffer.get(bytes)
            if (byteBuffer.hasArray()) {
                byteBuffer.array().fill(0)
            }
            return try {
                cipher.init(Cipher.ENCRYPT_MODE, key)
                val encrypted = cipher.doFinal(bytes)
                val iv = cipher.iv
                EncryptedPayload(
                    ciphertextBase64 = encodeBase64Compat(encrypted),
                    ivBase64 = encodeBase64Compat(iv)
                )
            } finally {
                bytes.fill(0)
            }
        }

        fun decryptWithKey(key: SecretKey, payload: EncryptedPayload): String {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val iv = decodeBase64Compat(payload.ivBase64)
            val ciphertext = decodeBase64Compat(payload.ciphertextBase64)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            val decrypted = cipher.doFinal(ciphertext)
            return try {
                String(decrypted, StandardCharsets.UTF_8)
            } finally {
                decrypted.fill(0)
            }
        }

        internal fun encodeBase64Compat(bytes: ByteArray): String {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                java.util.Base64.getEncoder().encodeToString(bytes)
            } else {
                try {
                    Base64.encodeToString(bytes, Base64.NO_WRAP)
                } catch (_: Throwable) {
                    java.util.Base64.getEncoder().encodeToString(bytes)
                }
            }
        }

        internal fun decodeBase64Compat(encoded: String): ByteArray {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                java.util.Base64.getDecoder().decode(encoded)
            } else {
                try {
                    Base64.decode(encoded, Base64.NO_WRAP)
                } catch (_: Throwable) {
                    java.util.Base64.getDecoder().decode(encoded)
                }
            }
        }

        fun generateStrongPassword(
            length: Int = 20,
            includeUppercase: Boolean = true,
            includeDigits: Boolean = true,
            includeSymbols: Boolean = true
        ): String {
            val safeLen = length.coerceIn(8, 64)
            val random = SecureRandom()
            val pools = mutableListOf(LOWER)
            if (includeUppercase) pools.add(UPPER)
            if (includeDigits) pools.add(DIGITS)
            if (includeSymbols) pools.add(SYMBOLS)

            val allChars = pools.joinToString("")
            val chars = CharArray(safeLen)

            pools.forEachIndexed { idx, pool ->
                if (idx < safeLen) {
                    chars[idx] = pool[random.nextInt(pool.length)]
                }
            }
            for (i in pools.size until safeLen) {
                chars[i] = allChars[random.nextInt(allChars.length)]
            }
            for (i in chars.lastIndex downTo 1) {
                val j = random.nextInt(i + 1)
                val tmp = chars[i]
                chars[i] = chars[j]
                chars[j] = tmp
            }
            return String(chars).also { chars.fill('\u0000') }
        }

        fun deriveKeyFromPassphrase(
            passphrase: CharArray,
            salt: ByteArray,
            iterations: Int = BACKUP_ITERATIONS
        ): SecretKey {
            require(iterations in MIN_BACKUP_ITERATIONS..MAX_BACKUP_ITERATIONS) {
                "Unsupported backup key derivation iteration count."
            }
            val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BITS)
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val encoded = factory.generateSecret(spec).encoded
            spec.clearPassword()
            return try {
                SecretKeySpec(encoded, "AES")
            } finally {
                encoded.fill(0)
            }
        }
    }

    private fun dekPrefs() = requireNotNull(context) {
        "Android Context is required for Keystore-wrapped vault operations."
    }.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun hasWrappedDek(): Boolean {
        val prefs = dekPrefs()
        return !prefs.getString(PREF_DEK_CIPHERTEXT, null).isNullOrBlank() &&
            !prefs.getString(PREF_DEK_IV, null).isNullOrBlank()
    }

    private fun buildKeySpec(useStrongBox: Boolean): KeyGenParameterSpec {
        val builder = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_BITS)
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }

        if (useStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setIsStrongBoxBacked(true)
        }
        return builder.build()
    }

    private fun getOrCreateKeystoreKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val hasStrongBox = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            context?.packageManager?.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE) == true

        if (hasStrongBox) {
            try {
                generator.init(buildKeySpec(useStrongBox = true))
                return generator.generateKey()
            } catch (_: StrongBoxUnavailableException) {
                // Fall back to hardware-backed TEE keystore if StrongBox is unavailable.
            }
        }
        generator.init(buildKeySpec(useStrongBox = false))
        return generator.generateKey()
    }

    /**
     * Initializes an unauthenticated Cipher bound to the biometric-required Keystore master key.
     * Pass this Cipher inside `BiometricPrompt.CryptoObject`.
     * Returns `(cipher, isInitializingNewDek)`.
     */
    fun prepareVaultCipher(): Pair<Cipher, Boolean> {
        val key = getOrCreateKeystoreKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val prefs = dekPrefs()
        val ivBase64 = prefs.getString(PREF_DEK_IV, null)
        val ctBase64 = prefs.getString(PREF_DEK_CIPHERTEXT, null)
        return if (!ivBase64.isNullOrBlank() && !ctBase64.isNullOrBlank()) {
            val iv = decodeBase64Compat(ivBase64)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher to false
        } else {
            cipher.init(Cipher.ENCRYPT_MODE, key)
            cipher to true
        }
    }

    /**
     * Must ONLY be called with the Cipher returned by `BiometricPrompt.AuthenticationResult.cryptoObject`.
     */
    fun unlockSessionFromCipher(authenticatedCipher: Cipher, isInitializingNewDek: Boolean): VaultSession {
        val prefs = dekPrefs()
        return if (isInitializingNewDek) {
            val dek = ByteArray(DEK_BYTES).also { SecureRandom().nextBytes(it) }
            val wrapped = authenticatedCipher.doFinal(dek)
            val iv = authenticatedCipher.iv
            val saved = prefs.edit()
                .putString(PREF_DEK_CIPHERTEXT, encodeBase64Compat(wrapped))
                .putString(PREF_DEK_IV, encodeBase64Compat(iv))
                .commit()
            if (!saved) {
                dek.fill(0)
                error("Could not persist wrapped vault key.")
            }
            VaultSession(dek)
        } else {
            val ctBase64 = prefs.getString(PREF_DEK_CIPHERTEXT, null)
                ?: error("Wrapped vault key is missing.")
            val wrapped = decodeBase64Compat(ctBase64)
            val dek = authenticatedCipher.doFinal(wrapped)
            VaultSession(dek)
        }
    }

    /**
     * Resets the Keystore KEK and wrapped DEK if the key was permanently invalidated by new
     * biometric enrollment. Call ONLY after explicit user confirmation.
     */
    fun resetInvalidatedKeystore() {
        runCatching {
            val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) {
                keyStore.deleteEntry(KEY_ALIAS)
            }
        }
        dekPrefs().edit().clear().commit()
    }

    fun encryptBackup(jsonPayload: String, passphrase: CharArray): String {
        val salt = ByteArray(BACKUP_SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(GCM_IV_BYTES).also { SecureRandom().nextBytes(it) }
        val plainBytes = jsonPayload.toByteArray(StandardCharsets.UTF_8)
        return try {
            val key = deriveKeyFromPassphrase(passphrase, salt, BACKUP_ITERATIONS)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            val encrypted = cipher.doFinal(plainBytes)
            org.json.JSONObject().apply {
                put("version", 1)
                put("kdf", "PBKDF2WithHmacSHA256")
                put("iterations", BACKUP_ITERATIONS)
                put("salt", encodeBase64Compat(salt))
                put("iv", encodeBase64Compat(iv))
                put("data", encodeBase64Compat(encrypted))
            }.toString()
        } finally {
            plainBytes.fill(0)
            passphrase.fill('\u0000')
        }
    }

    fun decryptBackup(envelopeJson: String, passphrase: CharArray): String {
        return try {
            val obj = org.json.JSONObject(envelopeJson)
            val version = obj.optInt("version", -1)
            require(version == 1) { "Unsupported backup format version." }
            val kdf = obj.optString("kdf", "")
            require(kdf == "PBKDF2WithHmacSHA256") { "Unsupported backup key derivation algorithm." }
            val iterations = obj.optInt("iterations", -1)
            require(iterations in MIN_BACKUP_ITERATIONS..MAX_BACKUP_ITERATIONS) {
                "Invalid backup iteration count."
            }
            val salt = decodeBase64Compat(obj.getString("salt"))
            val iv = decodeBase64Compat(obj.getString("iv"))
            val data = decodeBase64Compat(obj.getString("data"))
            require(salt.size >= 8 && iv.size == GCM_IV_BYTES && data.isNotEmpty()) {
                "Corrupted backup envelope parameters."
            }
            val key = deriveKeyFromPassphrase(passphrase, salt, iterations)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            val decrypted = cipher.doFinal(data)
            try {
                String(decrypted, StandardCharsets.UTF_8)
            } finally {
                decrypted.fill(0)
            }
        } finally {
            passphrase.fill('\u0000')
        }
    }
}
