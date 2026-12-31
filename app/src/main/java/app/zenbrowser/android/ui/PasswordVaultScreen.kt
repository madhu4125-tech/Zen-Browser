package app.zenbrowser.android.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zenbrowser.android.AppConfig
import app.zenbrowser.android.passwords.DuplicateAction
import app.zenbrowser.android.passwords.EncryptionManager
import app.zenbrowser.android.passwords.ParsedChromeCredential
import app.zenbrowser.android.passwords.PasswordMeta
import app.zenbrowser.android.passwords.VaultSession
import app.zenbrowser.android.ui.theme.VaultMonoFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PasswordVaultScreen(
    entries: List<PasswordMeta>,
    revealedId: Long?,
    revealedPassword: String?,
    csvPreviewItems: List<ParsedChromeCredential>,
    initialPrefillName: String = "",
    initialPrefillUrl: String = "",
    onConsumePrefill: () -> Unit = {},
    onRequestVaultSession: (title: String, subtitle: String, onUnlocked: (VaultSession) -> Unit) -> Unit,
    onRevealPassword: (Long, VaultSession) -> Unit,
    onHidePassword: () -> Unit,
    onCopyPassword: (id: Long, label: String, session: VaultSession) -> Unit,
    onSaveCredential: (id: Long, name: String, url: String, username: String, password: String, notes: String, session: VaultSession) -> Unit,
    onUpdateCredentialMetadata: (id: Long, name: String, url: String, username: String, notes: String) -> Unit,
    onDeleteCredential: (Long) -> Unit,
    onImportChromeCsvUri: (Uri) -> Unit,
    onUpdateCsvAction: (index: Int, action: DuplicateAction) -> Unit,
    onSetAllCsvDuplicates: (DuplicateAction) -> Unit,
    onCommitCsvImport: (VaultSession) -> Unit,
    onCancelCsvImport: () -> Unit,
    onExportEncryptedBackup: (Uri, passphrase: String, session: VaultSession) -> Unit,
    onImportEncryptedBackup: (Uri, passphrase: String, session: VaultSession) -> Unit,
    clipboardClearSeconds: Int = 30,
    onSetClipboardClearSeconds: (Int) -> Unit = {},
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var editingMeta by remember { mutableStateOf<PasswordMeta?>(null) }
    var prefillName by remember { mutableStateOf("") }
    var prefillUrl by remember { mutableStateOf("") }
    var showAddEditDialog by remember { mutableStateOf(false) }
    var pendingDeleteMeta by remember { mutableStateOf<PasswordMeta?>(null) }
    var showBackupExportDialog by remember { mutableStateOf(false) }
    var showBackupImportDialog by remember { mutableStateOf(false) }
    var showVaultSettingsDialog by remember { mutableStateOf(false) }
    var pendingExportPassphrase by remember { mutableStateOf("") }
    var pendingImportPassphrase by remember { mutableStateOf("") }

    LaunchedEffect(initialPrefillUrl, initialPrefillName) {
        if (initialPrefillUrl.isNotBlank()) {
            editingMeta = null
            prefillName = initialPrefillName
            prefillUrl = initialPrefillUrl
            showAddEditDialog = true
            onConsumePrefill()
        }
    }

    // Always clear any revealed password from memory when leaving the Vault screen.
    DisposableEffect(Unit) {
        onDispose { onHidePassword() }
    }

    val csvPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportChromeCsvUri(uri)
    }

    val backupExportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val pass = pendingExportPassphrase
        pendingExportPassphrase = ""
        if (uri != null && pass.length >= 8) {
            onRequestVaultSession(
                "Export vault backup",
                "Confirm identity to decrypt and export credentials"
            ) { session ->
                onExportEncryptedBackup(uri, pass, session)
            }
        }
    }

    val backupImportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val pass = pendingImportPassphrase
        pendingImportPassphrase = ""
        if (uri != null && pass.isNotBlank()) {
            onRequestVaultSession(
                "Restore vault backup",
                "Confirm identity to encrypt restored credentials"
            ) { session ->
                onImportEncryptedBackup(uri, pass, session)
            }
        }
    }

    val filtered = remember(entries, searchQuery) {
        if (searchQuery.isBlank()) entries
        else entries.filter {
            it.name.contains(searchQuery, ignoreCase = true) ||
                it.origin.contains(searchQuery, ignoreCase = true) ||
                it.username.contains(searchQuery, ignoreCase = true)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("vault_back_button")) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
            }
            Text(
                text = "Password vault",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = { showVaultSettingsDialog = true },
                modifier = Modifier.testTag("vault_settings_button")
            ) {
                Icon(Icons.Outlined.Settings, contentDescription = "Vault & autofill settings")
            }
            IconButton(
                onClick = {
                    editingMeta = null
                    prefillName = ""
                    prefillUrl = ""
                    showAddEditDialog = true
                },
                modifier = Modifier.testTag("vault_add_button")
            ) {
                Icon(Icons.Outlined.Add, contentDescription = "Add password")
            }
        }

        Box(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 600.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Biometric security notice
                item {
                    EditorialCard {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Outlined.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = "Encrypted with a hardware-backed Android Keystore key (StrongBox when available). Strong biometric verification unlocks a cryptographic key for each reveal, copy, autofill, save, import, or export.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Import & encrypted backup actions
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { csvPicker.launch(arrayOf("text/csv", "text/comma-separated-values", "*/*")) },
                            modifier = Modifier.weight(1f).testTag("import_chrome_csv_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Outlined.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Chrome CSV", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { showBackupExportDialog = true },
                            modifier = Modifier.weight(1f).testTag("export_vault_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Outlined.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Backup", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    TextButton(
                        onClick = { showBackupImportDialog = true },
                        modifier = Modifier.testTag("restore_backup_button")
                    ) {
                        Text("Restore encrypted backup")
                    }
                }

                // Search bar
                item {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search website or username") },
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("vault_search_input")
                    )
                }

                if (filtered.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 40.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                Icons.Outlined.Key,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text("No saved logins", style = MaterialTheme.typography.titleLarge)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                "Add a credential manually or import a Chrome password CSV export.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    items(filtered, key = { it.id }) { meta ->
                        val isRevealed = revealedId == meta.id && !revealedPassword.isNullOrEmpty()
                        CredentialCard(
                            meta = meta,
                            isRevealed = isRevealed,
                            revealedText = if (isRevealed) revealedPassword.orEmpty() else "",
                            onToggleReveal = {
                                if (isRevealed) {
                                    onHidePassword()
                                } else {
                                    onRequestVaultSession(
                                        "Reveal password",
                                        "Authenticate to view ${meta.name}"
                                    ) { session ->
                                        onRevealPassword(meta.id, session)
                                    }
                                }
                            },
                            onCopy = {
                                onRequestVaultSession(
                                    "Copy password",
                                    "Authenticate to copy ${meta.name}"
                                ) { session ->
                                    onCopyPassword(meta.id, meta.name, session)
                                }
                            },
                            onEdit = {
                                editingMeta = meta
                                prefillName = ""
                                prefillUrl = ""
                                showAddEditDialog = true
                            },
                            onDelete = { pendingDeleteMeta = meta }
                        )
                    }
                }
            }
        }
    }

    pendingDeleteMeta?.let { toDelete ->
        AlertDialog(
            onDismissRequest = { pendingDeleteMeta = null },
            title = { Text("Delete saved login?", style = MaterialTheme.typography.headlineMedium) },
            text = {
                Text(
                    text = "Remove ${toDelete.name} (${toDelete.username}) from this device's encrypted vault? This cannot be undone.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteCredential(toDelete.id)
                        pendingDeleteMeta = null
                    },
                    modifier = Modifier.testTag("confirm_delete_credential_button")
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteMeta = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showAddEditDialog) {
        AddEditCredentialDialog(
            initial = editingMeta,
            prefillName = prefillName,
            prefillUrl = prefillUrl,
            onDismiss = {
                showAddEditDialog = false
                prefillName = ""
                prefillUrl = ""
            },
            onSave = { name, url, username, password, notes ->
                val targetId = editingMeta?.id ?: 0L
                showAddEditDialog = false
                prefillName = ""
                prefillUrl = ""
                if (targetId > 0L && password.isEmpty()) {
                    onUpdateCredentialMetadata(targetId, name, url, username, notes)
                } else {
                    onRequestVaultSession(
                        if (targetId == 0L) "Save password" else "Update password",
                        "Authenticate to encrypt credentials in the vault"
                    ) { session ->
                        onSaveCredential(targetId, name, url, username, password, notes, session)
                    }
                }
            }
        )
    }

    if (csvPreviewItems.isNotEmpty()) {
        ChromeCsvPreviewDialog(
            items = csvPreviewItems,
            onUpdateAction = onUpdateCsvAction,
            onSetAllDuplicates = onSetAllCsvDuplicates,
            onConfirm = {
                onRequestVaultSession(
                    "Import passwords",
                    "Authenticate to encrypt imported logins"
                ) { session ->
                    onCommitCsvImport(session)
                }
            },
            onDismiss = onCancelCsvImport
        )
    }

    if (showBackupExportDialog) {
        PassphraseDialog(
            title = "Export encrypted backup",
            description = "Choose a passphrase (8+ characters) to encrypt your backup file with PBKDF2 + AES-256-GCM. Biometric confirmation runs after choosing where to save.",
            confirmLabel = "Choose location",
            onDismiss = { showBackupExportDialog = false },
            onConfirm = { pass ->
                showBackupExportDialog = false
                pendingExportPassphrase = pass
                backupExportPicker.launch("vault-backup.json")
            }
        )
    }

    if (showBackupImportDialog) {
        PassphraseDialog(
            title = "Restore encrypted backup",
            description = "Enter the passphrase that was used when this backup file was created. Biometric confirmation runs after choosing the file.",
            confirmLabel = "Choose file",
            onDismiss = { showBackupImportDialog = false },
            onConfirm = { pass ->
                showBackupImportDialog = false
                pendingImportPassphrase = pass
                backupImportPicker.launch(arrayOf("application/json", "*/*"))
            }
        )
    }

    if (showVaultSettingsDialog) {
        AlertDialog(
            onDismissRequest = { showVaultSettingsDialog = false },
            title = { Text("Vault & autofill settings", style = MaterialTheme.typography.headlineSmall) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Hardware-backed biometric lock", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Always required (Class 3 / BIOMETRIC_STRONG with Keystore CryptoObject). Device PIN fallback is disabled to protect the encrypted vault key. Enrolling a new biometric invalidates the key for security.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Auto-clear clipboard", style = MaterialTheme.typography.titleSmall)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(15, 30, 60, 0).forEach { sec ->
                                FilterChip(
                                    selected = clipboardClearSeconds == sec,
                                    onClick = { onSetClipboardClearSeconds(sec) },
                                    label = { Text(if (sec == 0) "Off" else "${sec}s") }
                                )
                            }
                        }
                        Text(
                            "Android limits clearing clipboard in the background on some OS versions.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("System Autofill service", style = MaterialTheme.typography.titleSmall)
                        OutlinedButton(onClick = {
                            val opened = runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE).apply {
                                        data = Uri.parse("package:${context.packageName}")
                                    }
                                )
                            }.isSuccess
                            if (!opened) {
                                android.widget.Toast.makeText(
                                    context,
                                    "Could not open Android Autofill settings.",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        }) {
                            Text("Open Android Autofill Settings")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showVaultSettingsDialog = false }) {
                    Text("Done")
                }
            }
        )
    }
}

@Composable
private fun CredentialCard(
    meta: PasswordMeta,
    isRevealed: Boolean,
    revealedText: String,
    onToggleReveal: () -> Unit,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    EditorialCard {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DomainMonogram(title = meta.name, sizeDp = 36)
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = meta.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = meta.origin,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onEdit) {
                    Icon(Icons.Outlined.Edit, contentDescription = "Edit ${meta.name}", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Outlined.DeleteOutline,
                        contentDescription = "Delete ${meta.name}",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Text(
                text = meta.username,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isRevealed) revealedText else "••••••••••••",
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = VaultMonoFamily),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 2
                )
                IconButton(onClick = onToggleReveal) {
                    Icon(
                        imageVector = if (isRevealed) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (isRevealed) "Hide password" else "Reveal password"
                    )
                }
                IconButton(onClick = onCopy) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy password")
                }
            }
        }
    }
}

@Composable
private fun AddEditCredentialDialog(
    initial: PasswordMeta?,
    prefillName: String = "",
    prefillUrl: String = "",
    onDismiss: () -> Unit,
    onSave: (name: String, url: String, username: String, password: String, notes: String) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name ?: prefillName) }
    var url by remember { mutableStateOf(initial?.url ?: prefillUrl) }
    var username by remember { mutableStateOf(initial?.username.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf(initial?.notes.orEmpty()) }
    var genLen by remember { mutableFloatStateOf(AppConfig.DEFAULT_PASSWORD_LENGTH.toFloat()) }
    var useSymbols by remember { mutableStateOf(true) }
    var showPass by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (initial == null) "Add credential" else "Update credential",
                style = MaterialTheme.typography.headlineMedium
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Site name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Website URL") },
                    placeholder = { Text("https://example.com") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username / email") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(if (initial == null) "Password" else "New password (optional)") },
                    supportingText = if (initial != null) {
                        { Text("Leave blank to keep the existing encrypted password.") }
                    } else null,
                    singleLine = true,
                    visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPass = !showPass }) {
                            Icon(
                                if (showPass) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = "Toggle password visibility"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(
                        onClick = {
                            password = EncryptionManager.generateStrongPassword(
                                length = genLen.toInt(),
                                includeSymbols = useSymbols
                            )
                            showPass = true
                        }
                    ) {
                        Icon(Icons.Outlined.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Generate (${genLen.toInt()})")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = useSymbols, onCheckedChange = { useSymbols = it })
                        Text("Symbols", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Slider(
                    value = genLen,
                    onValueChange = { genLen = it },
                    valueRange = 12f..32f
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes (optional)") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name, url, username, password, notes) },
                enabled = url.isNotBlank() && username.isNotBlank() && (initial != null || password.isNotEmpty())
            ) {
                Text(if (initial == null) "Encrypt & Save" else "Save changes")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun ChromeCsvPreviewDialog(
    items: List<ParsedChromeCredential>,
    onUpdateAction: (Int, DuplicateAction) -> Unit,
    onSetAllDuplicates: (DuplicateAction) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val duplicates = items.count { it.isDuplicate }
    val newItems = items.size - duplicates

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import preview", style = MaterialTheme.typography.headlineMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Found $newItems new and $duplicates duplicate logins. Plaintext CSV exports are risky — delete the CSV file immediately after importing.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (duplicates > 0) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = { onSetAllDuplicates(DuplicateAction.KEEP_EXISTING) }) {
                            Text("Keep all")
                        }
                        TextButton(onClick = { onSetAllDuplicates(DuplicateAction.REPLACE) }) {
                            Text("Replace all")
                        }
                    }
                }
                LazyColumn(
                    modifier = Modifier.height(220.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(items.size) { idx ->
                        val item = items[idx]
                        EditorialCard {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                                Text(
                                    "${item.origin} · ${item.username}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (item.isDuplicate) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        TextButton(onClick = { onUpdateAction(idx, DuplicateAction.SKIP) }) {
                                            Text(if (item.resolution == DuplicateAction.SKIP) "✓ Skip" else "Skip")
                                        }
                                        TextButton(onClick = { onUpdateAction(idx, DuplicateAction.REPLACE) }) {
                                            Text(if (item.resolution == DuplicateAction.REPLACE) "✓ Replace" else "Replace")
                                        }
                                        TextButton(onClick = { onUpdateAction(idx, DuplicateAction.KEEP_EXISTING) }) {
                                            Text(if (item.resolution == DuplicateAction.KEEP_EXISTING) "✓ Keep" else "Keep")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text("Encrypt & Import")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun PassphraseDialog(
    title: String,
    description: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var passphrase by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.headlineMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text("Passphrase") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(passphrase) },
                enabled = passphrase.length >= 8
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
