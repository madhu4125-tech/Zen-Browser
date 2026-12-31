package app.zenbrowser.android.controllers

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import app.zenbrowser.android.browser.BrowserWebViewPool
import app.zenbrowser.android.browser.SearchHandler
import app.zenbrowser.android.browser.TabManager
import app.zenbrowser.android.data.BrowserPreferences
import app.zenbrowser.android.passwords.ChromeCsvImporter
import app.zenbrowser.android.passwords.ChromeImportSummary
import app.zenbrowser.android.passwords.DuplicateAction
import app.zenbrowser.android.passwords.ParsedChromeCredential
import app.zenbrowser.android.passwords.PasswordMeta
import app.zenbrowser.android.passwords.PasswordRepository
import app.zenbrowser.android.passwords.VaultSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

data class UnlockedAutofillState(
    val tabId: String,
    val meta: PasswordMeta,
    val password: String,
    val lastFillResult: String,
    val revealPassword: Boolean = false
)

/**
 * Coordinates the encrypted Password Vault, short-lived cryptographic [VaultSession] operations,
 * single-auth two-step autofill state, clipboard auto-clear, Chrome CSV import preview, and
 * passphrase-encrypted backup export/import.
 */
class VaultController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val passwordRepo: PasswordRepository,
    private val tabManager: TabManager,
    private val webViewPool: BrowserWebViewPool,
    private val preferencesProvider: () -> BrowserPreferences,
    private val onEmitMessage: (String) -> Unit
) {
    private val _revealedCredentialId = MutableStateFlow<Long?>(null)
    val revealedCredentialId: StateFlow<Long?> = _revealedCredentialId.asStateFlow()

    private val _revealedPasswordText = MutableStateFlow<String?>(null)
    val revealedPasswordText: StateFlow<String?> = _revealedPasswordText.asStateFlow()

    private val _unlockedAutofill = MutableStateFlow<UnlockedAutofillState?>(null)
    val unlockedAutofill: StateFlow<UnlockedAutofillState?> = _unlockedAutofill.asStateFlow()

    private val _csvPreviewItems = MutableStateFlow<List<ParsedChromeCredential>>(emptyList())
    val csvPreviewItems: StateFlow<List<ParsedChromeCredential>> = _csvPreviewItems.asStateFlow()

    private val _pendingVaultPrefill = MutableStateFlow<Pair<String, String>?>(null)
    val pendingVaultPrefill: StateFlow<Pair<String, String>?> = _pendingVaultPrefill.asStateFlow()

    private var clipboardClearJob: Job? = null
    private var autofillExpiryJob: Job? = null

    fun setPrefill(name: String, url: String) {
        _pendingVaultPrefill.value = name.trim() to url.trim()
    }

    fun consumePrefill() {
        _pendingVaultPrefill.value = null
    }

    fun lockMemory() {
        _revealedCredentialId.value = null
        _revealedPasswordText.value = null
        clearUnlockedAutofill()
    }

    fun clearUnlockedAutofill(tabId: String? = null) {
        val current = _unlockedAutofill.value ?: return
        if (tabId == null || current.tabId == tabId) {
            autofillExpiryJob?.cancel()
            autofillExpiryJob = null
            _unlockedAutofill.value = null
        }
    }

    fun toggleUnlockedAutofillPasswordVisibility() {
        _unlockedAutofill.update { current ->
            current?.copy(revealPassword = !current.revealPassword)
        }
    }

    private fun scheduleUnlockedAutofill(state: UnlockedAutofillState) {
        _unlockedAutofill.value = state
        autofillExpiryJob?.cancel()
        autofillExpiryJob = scope.launch {
            delay(AUTOFILL_UNLOCK_TTL_MS)
            if (_unlockedAutofill.value?.tabId == state.tabId &&
                _unlockedAutofill.value?.meta?.id == state.meta.id
            ) {
                _unlockedAutofill.value = null
            }
        }
    }

    fun fillWithUnlockedAutofill(): Boolean {
        val state = _unlockedAutofill.value ?: return false
        val activeTab = tabManager.activeTab ?: return false
        if (activeTab.id != state.tabId) {
            clearUnlockedAutofill()
            return false
        }
        val activeOrigin = SearchHandler.extractOrigin(activeTab.url)
        if (activeOrigin == null || !SearchHandler.isSafeCredentialOriginMatch(activeTab.url, state.meta.origin)) {
            clearUnlockedAutofill(activeTab.id)
            return false
        }
        val wv = webViewPool.getExisting(activeTab.id) ?: return false
        BrowserWebViewPool.fillCredentialsSafely(wv, activeOrigin, state.meta.username, state.password) { result ->
            scheduleUnlockedAutofill(state.copy(lastFillResult = result))
            when (result) {
                "both" -> onEmitMessage("Filled login for ${state.meta.username}")
                "password" -> onEmitMessage("Filled password for ${state.meta.username}")
                "username" -> onEmitMessage("Filled username. Tap Fill on the password step (no fingerprint needed).")
                else -> onEmitMessage("No login fields found on this page yet.")
            }
        }
        return true
    }

    fun revealCredential(id: Long, session: VaultSession) {
        scope.launch {
            val plain = withContext(Dispatchers.IO) {
                session.use { passwordRepo.decryptPasswordById(id, it) }
            }
            if (plain != null) {
                _revealedCredentialId.value = id
                _revealedPasswordText.value = plain
            } else {
                onEmitMessage("Could not decrypt credential.")
            }
        }
    }

    fun copyPassword(id: Long, label: String, session: VaultSession) {
        scope.launch {
            val plain = withContext(Dispatchers.IO) {
                session.use { passwordRepo.decryptPasswordById(id, it) }
            }
            if (plain == null) {
                onEmitMessage("Could not decrypt password.")
                return@launch
            }
            copySensitiveText(label, plain)
        }
    }

    fun autofillActiveTab(meta: PasswordMeta, session: VaultSession) {
        scope.launch {
            val activeTab = tabManager.activeTab
            if (activeTab == null) {
                session.close()
                return@launch
            }
            val activeOrigin = SearchHandler.extractOrigin(activeTab.url)
            if (activeOrigin == null || !SearchHandler.isSafeCredentialOriginMatch(activeTab.url, meta.origin)) {
                session.close()
                onEmitMessage("Blocked autofill: page origin does not match saved site.")
                return@launch
            }
            val plain = withContext(Dispatchers.IO) {
                session.use { passwordRepo.decryptPasswordById(meta.id, it) }
            }
            if (plain == null) {
                onEmitMessage("Could not decrypt credential.")
                return@launch
            }
            val wv = webViewPool.getExisting(activeTab.id) ?: return@launch
            BrowserWebViewPool.fillCredentialsSafely(wv, activeOrigin, meta.username, plain) { result ->
                // Keep this single credential unlocked briefly for this tab & site so
                // two-step logins don't prompt for fingerprint twice and the user can peek at the password.
                scheduleUnlockedAutofill(
                    UnlockedAutofillState(
                        tabId = activeTab.id,
                        meta = meta,
                        password = plain,
                        lastFillResult = result,
                        revealPassword = false
                    )
                )
                when (result) {
                    "both" -> onEmitMessage("Filled login for ${meta.username}")
                    "password" -> onEmitMessage("Filled password for ${meta.username}")
                    "username" -> onEmitMessage("Filled username. Tap Fill on the password step (no fingerprint needed).")
                    else -> onEmitMessage("No login fields found on this page yet.")
                }
            }
        }
    }

    fun copyPlainText(label: String, text: String, toastMessage: String = "Link copied to clipboard.") {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        onEmitMessage(toastMessage)
    }

    fun copySensitiveText(label: String, secret: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(label, secret)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        clipboard.setPrimaryClip(clip)

        val clearSec = preferencesProvider().autoClearClipboardSeconds
        if (clearSec > 0) {
            clipboardClearJob?.cancel()
            clipboardClearJob = scope.launch {
                delay(clearSec * 1000L)
                val currentText = runCatching {
                    clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
                }.getOrNull()
                if (currentText == secret) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        runCatching { clipboard.clearPrimaryClip() }
                    } else {
                        clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
                    }
                }
            }
            onEmitMessage("Copied. Auto-clearing clipboard in ${clearSec}s.")
        } else {
            onEmitMessage("Copied to clipboard.")
        }
    }

    fun updateCredentialMetadata(id: Long, name: String, url: String, username: String, notes: String) {
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                passwordRepo.updateCredentialMetadata(id, name, url, username, notes)
            }
            onEmitMessage(
                res.fold(
                    onSuccess = { "Credential updated." },
                    onFailure = { it.message ?: "Could not update credential." }
                )
            )
        }
    }

    fun saveCredential(
        id: Long,
        name: String,
        url: String,
        username: String,
        password: String,
        notes: String,
        session: VaultSession
    ) {
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                session.use {
                    passwordRepo.saveCredential(id, name, url, username, password, notes, it)
                }
            }
            onEmitMessage(
                res.fold(
                    onSuccess = { if (id == 0L) "Credential encrypted & saved." else "Credential updated." },
                    onFailure = { it.message ?: "Could not save credential." }
                )
            )
        }
    }

    fun deleteCredential(id: Long) {
        if (_revealedCredentialId.value == id) lockMemory()
        if (_unlockedAutofill.value?.meta?.id == id) clearUnlockedAutofill()
        scope.launch(Dispatchers.IO) {
            passwordRepo.deleteById(id)
            onEmitMessage("Credential removed.")
        }
    }

    suspend fun findMatchingCredentialsForActiveTab(): List<PasswordMeta> {
        val url = tabManager.activeTab?.url.orEmpty()
        if (url.isBlank()) return emptyList()
        return withContext(Dispatchers.IO) { passwordRepo.findMatchesForUrl(url) }
    }

    private fun readUriTextBounded(uri: Uri, maxBytes: Int, label: String): String? {
        return context.contentResolver.openInputStream(uri)?.use { stream ->
            val buffer = ByteArray(8192)
            val out = ByteArrayOutputStream()
            var total = 0
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw IllegalArgumentException("$label is too large (max ${maxBytes / (1024 * 1024)} MB).")
                }
                out.write(buffer, 0, read)
            }
            out.toString(Charsets.UTF_8.name())
        }
    }

    fun loadChromeCsvFromUri(uri: Uri) {
        scope.launch {
            val csvText = withContext(Dispatchers.IO) {
                runCatching {
                    readUriTextBounded(uri, MAX_IMPORT_BYTES, "CSV file")
                }.getOrElse { err ->
                    onEmitMessage(err.message ?: "Could not read selected CSV file.")
                    return@withContext null
                }
            }
            if (csvText.isNullOrBlank()) return@launch
            val existing = withContext(Dispatchers.IO) {
                passwordRepo.getAllSnapshot().associate { (it.origin to it.username) to it.id }
            }
            val parsed = withContext(Dispatchers.Default) {
                ChromeCsvImporter.parseCsvWithStats(csvText, existing)
            }
            parsed.fold(
                onSuccess = { result ->
                    if (result.items.isEmpty()) {
                        val extra = if (result.skippedAndroidAppCount > 0) {
                            " (${result.skippedAndroidAppCount} Android app entries skipped)."
                        } else {
                            "."
                        }
                        onEmitMessage("No valid web password entries found in CSV$extra")
                    } else {
                        _csvPreviewItems.value = result.items
                        val parts = mutableListOf<String>()
                        if (result.skippedAndroidAppCount > 0) {
                            parts.add("${result.skippedAndroidAppCount} Android app")
                        }
                        if (result.skippedOtherCount > 0) {
                            parts.add("${result.skippedOtherCount} invalid")
                        }
                        if (parts.isNotEmpty()) {
                            onEmitMessage("Loaded ${result.items.size} logins. Skipped ${parts.joinToString(" and ")} rows.")
                        }
                    }
                },
                onFailure = { onEmitMessage(it.message ?: "Invalid CSV file.") }
            )
        }
    }

    fun updateCsvDuplicateAction(index: Int, action: DuplicateAction) {
        _csvPreviewItems.update { list ->
            list.mapIndexed { i, item -> if (i == index) item.withResolution(action) else item }
        }
    }

    fun setAllCsvDuplicatesAction(action: DuplicateAction) {
        _csvPreviewItems.update { list ->
            list.map { if (it.isDuplicate) it.withResolution(action) else it }
        }
    }

    fun commitCsvImport(session: VaultSession, onDone: (ChromeImportSummary) -> Unit = {}) {
        val items = _csvPreviewItems.value
        if (items.isEmpty()) {
            session.close()
            return
        }
        scope.launch {
            val summary = withContext(Dispatchers.IO) {
                session.use { ChromeCsvImporter.commitImport(items, passwordRepo, it) }
            }
            _csvPreviewItems.value = emptyList()
            onEmitMessage(
                "Imported ${summary.importedCount}, replaced ${summary.replacedCount}, skipped ${summary.skippedCount}. Delete your exported CSV file now."
            )
            onDone(summary)
        }
    }

    fun clearCsvPreview() {
        _csvPreviewItems.value.forEach { it.wipe() }
        _csvPreviewItems.value = emptyList()
    }

    fun exportEncryptedBackupToUri(uri: Uri, passphrase: String, session: VaultSession) {
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                session.use {
                    passwordRepo.exportEncryptedBackup(passphrase.toCharArray(), it)
                }
            }
            res.fold(
                onSuccess = { envelope ->
                    val written = withContext(Dispatchers.IO) {
                        runCatching {
                            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                                it.write(envelope)
                            }
                        }.isSuccess
                    }
                    onEmitMessage(if (written) "Encrypted backup saved." else "Could not write backup file.")
                },
                onFailure = { onEmitMessage(it.message ?: "Export failed.") }
            )
        }
    }

    fun importEncryptedBackupFromUri(uri: Uri, passphrase: String, session: VaultSession) {
        scope.launch {
            val envelope = withContext(Dispatchers.IO) {
                runCatching {
                    readUriTextBounded(uri, MAX_IMPORT_BYTES, "Backup file")
                }.getOrElse { err ->
                    onEmitMessage(err.message ?: "Could not read backup file.")
                    return@withContext null
                }
            }
            if (envelope.isNullOrBlank()) {
                session.close()
                return@launch
            }
            val res = withContext(Dispatchers.IO) {
                session.use {
                    passwordRepo.importEncryptedBackup(envelope, passphrase.toCharArray(), it)
                }
            }
            onEmitMessage(
                res.fold(
                    onSuccess = { "Restored $it encrypted credentials." },
                    onFailure = { "Invalid passphrase or corrupted backup." }
                )
            )
        }
    }

    fun clear() {
        clipboardClearJob?.cancel()
        lockMemory()
        clearCsvPreview()
    }

    companion object {
        private const val MAX_IMPORT_BYTES = 10 * 1024 * 1024 // 10 MB
        private const val AUTOFILL_UNLOCK_TTL_MS = 90_000L // 90 seconds
    }
}
