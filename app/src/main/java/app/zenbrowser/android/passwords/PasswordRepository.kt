package app.zenbrowser.android.passwords

import app.zenbrowser.android.browser.SearchHandler
import app.zenbrowser.android.data.PasswordDao
import app.zenbrowser.android.data.PasswordEntity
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
        val exact = passwordDao.findByOrigin(origin)
        val exactIds = exact.mapTo(HashSet()) { it.id }
        val fallback = passwordDao.getAllSnapshot().filter { entity ->
            entity.id !in exactIds && SearchHandler.isSafeCredentialOriginMatch(pageUrl, entity.origin)
        }
        return (exact + fallback).map { PasswordMeta.fromEntity(it) }
    }

    suspend fun findExact(origin: String, username: String): PasswordEntity? {
        return passwordDao.findExact(origin, username)
    }

    suspend fun findById(id: Long): PasswordEntity? = passwordDao.findById(id)

    suspend fun getAllSnapshot(): List<PasswordEntity> = passwordDao.getAllSnapshot()

    /**
     * Saves or updates a credential using a biometric-unlocked [VaultSession].
     * Rejects duplicate (origin, username) conflicts with a different row instead of deleting it,
     * and preserves `createdAt` on updates.
     */
    suspend fun saveCredential(
        id: Long = 0L,
        name: String,
        url: String,
        username: String,
        plaintextPassword: String,
        notes: String = "",
        session: VaultSession
    ): Result<Long> {
        return runCatching {
            val normalizedUrl = SearchHandler.resolveInputToUrl(url)
                ?.takeIf { SearchHandler.isLikelyUrl(url) || url.startsWith("http", ignoreCase = true) }
                ?: throw IllegalArgumentException("Please enter a valid website URL.")
            val origin = SearchHandler.extractOrigin(normalizedUrl)
                ?: throw IllegalArgumentException("Could not determine website origin.")
            val cleanUser = username.trim()
            if (cleanUser.isEmpty()) throw IllegalArgumentException("Username cannot be empty.")
            if (plaintextPassword.isEmpty()) throw IllegalArgumentException("Password cannot be empty.")

            val conflict = passwordDao.findExact(origin, cleanUser)
            if (conflict != null && conflict.id != id) {
                throw IllegalArgumentException("A login for '$cleanUser' at $origin already exists.")
            }

            val encrypted = session.encrypt(plaintextPassword)
            val now = System.currentTimeMillis()
            if (id > 0L) {
                val existing = passwordDao.findById(id)
                    ?: throw IllegalArgumentException("Saved credential could not be found.")
                val updated = existing.copy(
                    name = name.trim().ifBlank { SearchHandler.extractDomain(normalizedUrl) },
                    url = normalizedUrl,
                    origin = origin,
                    username = cleanUser,
                    encryptedPasswordBase64 = encrypted.ciphertextBase64,
                    ivBase64 = encrypted.ivBase64,
                    notes = notes.trim(),
                    createdAt = existing.createdAt,
                    updatedAt = now
                )
                passwordDao.update(updated)
                id
            } else {
                val entity = PasswordEntity(
                    name = name.trim().ifBlank { SearchHandler.extractDomain(normalizedUrl) },
                    url = normalizedUrl,
                    origin = origin,
                    username = cleanUser,
                    encryptedPasswordBase64 = encrypted.ciphertextBase64,
                    ivBase64 = encrypted.ivBase64,
                    notes = notes.trim(),
                    createdAt = now,
                    updatedAt = now
                )
                passwordDao.insert(entity)
            }
        }
    }

    /**
     * Updates credential metadata while preserving the existing encrypted password ciphertext, IV,
     * and `createdAt`. Rejects duplicate (origin, username) collisions with a different row.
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
                ?.takeIf { SearchHandler.isLikelyUrl(url) || url.startsWith("http", ignoreCase = true) }
                ?: throw IllegalArgumentException("Please enter a valid website URL.")
            val origin = SearchHandler.extractOrigin(normalizedUrl)
                ?: throw IllegalArgumentException("Could not determine website origin.")
            val cleanUser = username.trim()
            if (cleanUser.isEmpty()) throw IllegalArgumentException("Username cannot be empty.")

            val conflict = passwordDao.findExact(origin, cleanUser)
            if (conflict != null && conflict.id != id) {
                throw IllegalArgumentException("A login for '$cleanUser' at $origin already exists.")
            }

            val updated = existing.copy(
                name = name.trim().ifBlank { SearchHandler.extractDomain(normalizedUrl) },
                url = normalizedUrl,
                origin = origin,
                username = cleanUser,
                notes = notes.trim(),
                createdAt = existing.createdAt,
                updatedAt = System.currentTimeMillis()
            )
            passwordDao.update(updated)
            id
        }
    }

    /**
     * Saves an imported credential while preserving `createdAt` when updating an existing row.
     */
    suspend fun saveImportedCredential(
        name: String,
        url: String,
        origin: String,
        username: String,
        plaintextPassword: CharArray,
        notes: String = "",
        existingId: Long = 0L,
        session: VaultSession
    ): Long {
        val cleanUser = username.trim()
        val encrypted = try {
            session.encrypt(plaintextPassword)
        } finally {
            plaintextPassword.fill('\u0000')
        }
        val now = System.currentTimeMillis()
        val existingById = if (existingId > 0L) passwordDao.findById(existingId) else null
        val targetExisting = existingById ?: passwordDao.findExact(origin, cleanUser)

        return if (targetExisting != null) {
            val updated = targetExisting.copy(
                name = name.trim().ifBlank { SearchHandler.extractDomain(url) },
                url = url,
                origin = origin,
                username = cleanUser,
                encryptedPasswordBase64 = encrypted.ciphertextBase64,
                ivBase64 = encrypted.ivBase64,
                notes = notes.trim(),
                createdAt = targetExisting.createdAt,
                updatedAt = now
            )
            passwordDao.update(updated)
            updated.id
        } else {
            val entity = PasswordEntity(
                name = name.trim().ifBlank { SearchHandler.extractDomain(url) },
                url = url,
                origin = origin,
                username = cleanUser,
                encryptedPasswordBase64 = encrypted.ciphertextBase64,
                ivBase64 = encrypted.ivBase64,
                notes = notes.trim(),
                createdAt = now,
                updatedAt = now
            )
            passwordDao.insert(entity)
        }
    }

    /**
     * Call ONLY immediately with a short-lived [VaultSession] unlocked via BiometricPrompt CryptoObject.
     */
    suspend fun decryptPasswordById(id: Long, session: VaultSession): String? {
        val entity = passwordDao.findById(id) ?: return null
        return runCatching {
            session.decrypt(EncryptedPayload(entity.encryptedPasswordBase64, entity.ivBase64))
        }.getOrNull()
    }

    suspend fun deleteById(id: Long) = passwordDao.deleteById(id)

    /**
     * Exports all vault credentials inside a passphrase-encrypted AES-256-GCM JSON envelope.
     * Requires a [VaultSession] unlocked via BiometricPrompt CryptoObject.
     */
    suspend fun exportEncryptedBackup(passphrase: CharArray, session: VaultSession): Result<String> {
        return try {
            runCatching {
                if (passphrase.size < 8) {
                    throw IllegalArgumentException("Backup passphrase must be at least 8 characters.")
                }
                val entities = passwordDao.getAllSnapshot()
                val arr = JSONArray()
                for (entity in entities) {
                    val plain = session.decrypt(
                        EncryptedPayload(entity.encryptedPasswordBase64, entity.ivBase64)
                    )
                    arr.put(
                        JSONObject().apply {
                            put("name", entity.name)
                            put("url", entity.url)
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
        } finally {
            passphrase.fill('\u0000')
        }
    }

    /**
     * Restores credentials from a passphrase-encrypted backup envelope using a biometric-unlocked [VaultSession].
     * Always derives `origin` from the sanitized `url`; ignores any `origin` field inside the JSON.
     */
    suspend fun importEncryptedBackup(
        envelopeJson: String,
        passphrase: CharArray,
        session: VaultSession
    ): Result<Int> {
        return runCatching {
            val decryptedJson = encryptionManager.decryptBackup(envelopeJson, passphrase)
            val root = JSONObject(decryptedJson)
            val entries = root.getJSONArray("entries")
            var imported = 0
            for (i in 0 until entries.length()) {
                val obj = entries.optJSONObject(i) ?: continue
                val rawUrl = obj.optString("url")
                val safeUrl = SearchHandler.sanitizeNavigationUrl(rawUrl) ?: continue
                val origin = SearchHandler.extractOrigin(safeUrl) ?: continue
                val username = obj.optString("username").trim()
                val password = obj.optString("password")
                if (username.isBlank() || password.isBlank()) continue
                val existing = passwordDao.findExact(origin, username)
                saveImportedCredential(
                    name = obj.optString("name"),
                    url = safeUrl,
                    origin = origin,
                    username = username,
                    plaintextPassword = password.toCharArray(),
                    notes = obj.optString("notes"),
                    existingId = existing?.id ?: 0L,
                    session = session
                )
                imported++
            }
            imported
        }
    }
}
