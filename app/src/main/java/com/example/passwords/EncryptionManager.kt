package com.example.passwords

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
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
 * Provides AES-256-GCM encryption backed by Android Keystore for stored credentials,
 * PBKDF2+AES-256-GCM encrypted backup envelopes, and SecureRandom password generation.
 * Never logs plaintext secrets or keys.
 */
class EncryptionManager {

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "zen_browser_vault_aes_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val GCM_IV_BYTES = 12
        private const val BACKUP_SALT_BYTES = 16
        private const val BACKUP_ITERATIONS = 120_000
        private const val KEY_BITS = 256

        private const val LOWER = "abcdefghijkmnopqrstuvwxyz"
        private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"
        private const val DIGITS = "23456789"
        private const val SYMBOLS = "!@#\$%^&*-_=+?"

        /**
         * Pure AES-256-GCM encrypt helper usable directly in JVM unit tests as well as runtime.
         */
        fun encryptWithKey(key: SecretKey, plaintext: CharArray): EncryptedPayload {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val bytes = String(plaintext).toByteArray(StandardCharsets.UTF_8)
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
            return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                java.util.Base64.getEncoder().encodeToString(bytes)
            } else {
                try {
                    Base64.encodeToString(bytes, Base64.NO_WRAP)
                } catch (_: Throwable) {
                    // Fallback for local JVM unit tests where android.util.Base64 is not mocked
                    java.util.Base64.getEncoder().encodeToString(bytes)
                }
            }
        }

        internal fun decodeBase64Compat(encoded: String): ByteArray {
            return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                java.util.Base64.getDecoder().decode(encoded)
            } else {
                try {
                    Base64.decode(encoded, Base64.NO_WRAP)
                } catch (_: Throwable) {
                    // Fallback for local JVM unit tests where android.util.Base64 is not mocked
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

            // Guarantee at least one character from each enabled pool.
            pools.forEachIndexed { idx, pool ->
                if (idx < safeLen) {
                    chars[idx] = pool[random.nextInt(pool.length)]
                }
            }
            for (i in pools.size until safeLen) {
                chars[i] = allChars[random.nextInt(allChars.length)]
            }
            // Fisher-Yates shuffle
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

        private const val MIN_BACKUP_ITERATIONS = 10_000
        private const val MAX_BACKUP_ITERATIONS = 500_000
    }

    private fun getOrCreateKeystoreKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_BITS)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    fun encrypt(plaintext: String): EncryptedPayload {
        val chars = plaintext.toCharArray()
        return try {
            encryptWithKey(getOrCreateKeystoreKey(), chars)
        } finally {
            chars.fill('\u0000')
        }
    }

    fun encryptChars(plaintext: CharArray): EncryptedPayload {
        return try {
            encryptWithKey(getOrCreateKeystoreKey(), plaintext)
        } finally {
            plaintext.fill('\u0000')
        }
    }

    fun decrypt(payload: EncryptedPayload): String {
        return decryptWithKey(getOrCreateKeystoreKey(), payload)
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
