package com.example.passwords

import com.example.browser.SearchHandler
import com.example.data.PasswordDao
import com.example.data.PasswordEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

/**
 * Safe metadata view of a stored credential containing NO password material.
 * Shown in the Vault UI list before biometric verification.
 */
data class PasswordMeta(
    val id: Long,
    val name: String,
    val url: String,
    val origin: String,
    val username: String,
    val notes: String,
    val updatedAt: Long
) {
    companion object {
        fun fromEntity(entity: PasswordEntity) = PasswordMeta(
            id = entity.id,
            name = entity.name,
            url = entity.url,
            origin = entity.origin,
            username = entity.username,
            notes = entity.notes,
            updatedAt = entity.updatedAt
        )
    }
}

class PasswordRepository(
    private val passwordDao: PasswordDao,
    private val encryptionManager: EncryptionManager
) {
    val entries: Flow<List<PasswordMeta>> = passwordDao.observeAll().map { list ->
        list.map { PasswordMeta.fromEntity(it) }
    }

    suspend fun findMatchesForUrl(pageUrl: String): List<PasswordMeta> {
        val origin = SearchHandler.extractOrigin(pageUrl) ?: return emptyList()
        return passwordDao.findByOrigin(origin).map { PasswordMeta.fromEntity(it) }
    }

    suspend fun findExact(origin: String, username: String): PasswordEntity? {
        return passwordDao.findExact(origin, username)
    }

    suspend fun findById(id: Long): PasswordEntity? = passwordDao.findById(id)

    suspend fun getAllSnapshot(): List<PasswordEntity> = passwordDao.getAllSnapshot()

    suspend fun saveCredential(
        id: Long = 0L,
        name: String,
        url: String,
        username: String,
        plaintextPassword: String,
        notes: String = ""
    ): Result<Long> {
        return runCatching {
            val normalizedUrl = SearchHandler.resolveInputToUrl(url)
                ?.takeIf { SearchHandler.isLikelyUrl(url) || url.startsWith("http") }
                ?: throw IllegalArgumentException("Please enter a valid website URL.")
            val origin = SearchHandler.extractOrigin(normalizedUrl)
                ?: throw IllegalArgumentException("Could not determine website origin.")
            val cleanUser = username.trim()
            if (cleanUser.isEmpty()) throw IllegalArgumentException("Username cannot be empty.")
            if (plaintextPassword.isEmpty()) throw IllegalArgumentException("Password cannot be empty.")

            val encrypted = encryptionManager.encrypt(plaintextPassword)
            val now = System.currentTimeMillis()
            val existingCreatedAt = if (id > 0L) passwordDao.findById(id)?.createdAt ?: now else now
            val entity = PasswordEntity(
                id = id,
                name = name.trim().ifBlank { SearchHandler.extractDomain(normalizedUrl) },
                url = normalizedUrl,
                origin = origin,
                username = cleanUser,
                encryptedPasswordBase64 = encrypted.ciphertextBase64,
                ivBase64 = encrypted.ivBase64,
                notes = notes.trim(),
                createdAt = existingCreatedAt,
                updatedAt = now
            )
            passwordDao.upsert(entity)
        }
    }

    /**
     * Updates credential metadata while preserving the existing encrypted password ciphertext and IV.
     */
    suspend fun updateCredentialMetadata(
        id: Long,
        name: String,
        url: String,
        username: String,
        notes: String = ""
    ): Result<Long> {
        return runCatching {
            val existing = passwordDao.findById(id)
                ?: throw IllegalArgumentException("Saved credential could not be found.")
            val normalizedUrl = SearchHandler.resolveInputToUrl(url)
                ?.takeIf { SearchHandler.isLikelyUrl(url) || url.startsWith("http") }
                ?: throw IllegalArgumentException("Please enter a valid website URL.")
            val origin = SearchHandler.extractOrigin(normalizedUrl)
                ?: throw IllegalArgumentException("Could not determine website origin.")
            val cleanUser = username.trim()
            if (cleanUser.isEmpty()) throw IllegalArgumentException("Username cannot be empty.")

            val updated = existing.copy(
                name = name.trim().ifBlank { SearchHandler.extractDomain(normalizedUrl) },
                url = normalizedUrl,
                origin = origin,
                username = cleanUser,
                notes = notes.trim(),
                updatedAt = System.currentTimeMillis()
            )
            passwordDao.update(updated)
            id
        }
    }

    suspend fun saveImportedCredential(
        name: String,
        url: String,
        origin: String,
        username: String,
        plaintextPassword: CharArray,
        notes: String = "",
        existingId: Long = 0L
    ): Long {
        val encrypted = encryptionManager.encryptChars(plaintextPassword)
        val now = System.currentTimeMillis()
        val entity = PasswordEntity(
            id = existingId,
            name = name.trim().ifBlank { SearchHandler.extractDomain(url) },
            url = url,
            origin = origin,
            username = username.trim(),
            encryptedPasswordBase64 = encrypted.ciphertextBase64,
            ivBase64 = encrypted.ivBase64,
            notes = notes.trim(),
            createdAt = now,
            updatedAt = now
        )
        return passwordDao.upsert(entity)
    }

    /**
     * Call ONLY immediately after a fresh BiometricAuthManager success callback.
     */
    suspend fun decryptPasswordById(id: Long): String? {
        val entity = passwordDao.findById(id) ?: return null
        return runCatching {
            encryptionManager.decrypt(
                EncryptedPayload(entity.encryptedPasswordBase64, entity.ivBase64)
            )
        }.getOrNull()
    }

    suspend fun deleteById(id: Long) = passwordDao.deleteById(id)

    /**
     * Exports all vault credentials inside a passphrase-encrypted AES-256-GCM JSON envelope.
     * Call ONLY after fresh biometric confirmation.
     */
    suspend fun exportEncryptedBackup(passphrase: CharArray): Result<String> {
        return runCatching {
            if (passphrase.size < 8) {
                throw IllegalArgumentException("Backup passphrase must be at least 8 characters.")
            }
            val entities = passwordDao.getAllSnapshot()
            val arr = JSONArray()
            for (entity in entities) {
                val plain = encryptionManager.decrypt(
                    EncryptedPayload(entity.encryptedPasswordBase64, entity.ivBase64)
                )
                arr.put(
                    JSONObject().apply {
                        put("name", entity.name)
                        put("url", entity.url)
                        put("origin", entity.origin)
                        put("username", entity.username)
                        put("password", plain)
                        put("notes", entity.notes)
                    }
                )
            }
            val payload = JSONObject().apply {
                put("format", "zen-browser-vault")
                put("version", 1)
                put("entries", arr)
            }.toString()
            encryptionManager.encryptBackup(payload, passphrase)
        }
    }

    suspend fun importEncryptedBackup(envelopeJson: String, passphrase: CharArray): Result<Int> {
        return runCatching {
            val decryptedJson = encryptionManager.decryptBackup(envelopeJson, passphrase)
            val root = JSONObject(decryptedJson)
            val entries = root.getJSONArray("entries")
            var imported = 0
            for (i in 0 until entries.length()) {
                val obj = entries.optJSONObject(i) ?: continue
                val url = obj.optString("url")
                val origin = obj.optString("origin").ifBlank { SearchHandler.extractOrigin(url).orEmpty() }
                val username = obj.optString("username")
                val password = obj.optString("password")
                if (origin.isBlank() || username.isBlank() || password.isBlank()) continue
                val existing = passwordDao.findExact(origin, username)
                saveImportedCredential(
                    name = obj.optString("name"),
                    url = url,
                    origin = origin,
                    username = username,
                    plaintextPassword = password.toCharArray(),
                    notes = obj.optString("notes"),
                    existingId = existing?.id ?: 0L
                )
                imported++
            }
            imported
        }
    }
}
