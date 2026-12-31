package app.zenbrowser.android.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zenbrowser.android.AppConfig
import app.zenbrowser.android.BuildConfig
import app.zenbrowser.android.SearchEngine
import app.zenbrowser.android.SecondaryScreen
import app.zenbrowser.android.SettingsCategory
import app.zenbrowser.android.data.BookmarkEntity
import app.zenbrowser.android.data.BrowserPreferences
import app.zenbrowser.android.data.HistoryEntity
import app.zenbrowser.android.data.ThemeMode
import app.zenbrowser.android.downloads.FileDownloadManager
import app.zenbrowser.android.updater.GitHubUpdater
import app.zenbrowser.android.updater.ReleaseInfo
import app.zenbrowser.android.updater.UpdateCheckResult
import kotlinx.coroutines.launch

@Composable
fun MoreScreen(
    bookmarkCount: Int,
    historyCount: Int,
    vaultCount: Int,
    trackerRuleCount: Int,
    crashLogCount: Int = 0,
    onOpen: (SecondaryScreen) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp),
            contentPadding = PaddingValues(start = 22.dp, end = 22.dp, top = 20.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            item {
                Text(
                    text = "More",
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            item {
                EditorialCard {
                    MoreRow(
                        icon = Icons.Outlined.Key,
                        title = "Password vault",
                        subtitle = "$vaultCount encrypted · Biometric required",
                        tag = "more_vault",
                        onClick = { onOpen(SecondaryScreen.PASSWORD_VAULT) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    MoreRow(
                        icon = Icons.Outlined.BookmarkBorder,
                        title = "Bookmarks",
                        subtitle = "$bookmarkCount saved pages",
                        tag = "more_bookmarks",
                        onClick = { onOpen(SecondaryScreen.BOOKMARKS) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    MoreRow(
                        icon = Icons.Outlined.History,
                        title = "History",
                        subtitle = "$historyCount recent visits",
                        tag = "more_history",
                        onClick = { onOpen(SecondaryScreen.HISTORY) }
                    )
                }
            }

            item {
                EditorialCard {
                    MoreRow(
                        icon = Icons.Outlined.Shield,
                        title = "Privacy controls",
                        subtitle = "$trackerRuleCount local tracker rules",
                        tag = "more_privacy",
                        onClick = { onOpen(SecondaryScreen.PRIVACY) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    MoreRow(
                        icon = Icons.Outlined.Settings,
                        title = "Settings",
                        subtitle = "Appearance, translation, vault & browsing",
                        tag = "more_settings",
                        onClick = { onOpen(SecondaryScreen.SETTINGS) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    MoreRow(
                        icon = Icons.Outlined.BugReport,
                        title = "Crash logs",
                        subtitle = if (crashLogCount == 0) "No crashes recorded · Local only" else "$crashLogCount saved · Local only",
                        tag = "more_crash_logs",
                        onClick = { onOpen(SecondaryScreen.CRASH_LOGS) }
                    )
                    HorizontalDivider(modifier = Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    MoreRow(
                        icon = Icons.Outlined.Info,
                        title = "About",
                        subtitle = AppConfig.PRIVACY_VERSION,
                        tag = "more_about",
                        onClick = { onOpen(SecondaryScreen.ABOUT) }
                    )
                }
            }
        }
    }
}

@Composable
private fun MoreRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag(tag)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun BookmarksScreen(
    bookmarks: List<BookmarkEntity>,
    onOpenUrl: (String) -> Unit,
    onToggleFavorite: (BookmarkEntity) -> Unit,
    onDelete: (Long) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    SubScreenScaffold(title = "Bookmarks", onBack = onBack, modifier = modifier) {
        if (bookmarks.isEmpty()) {
            EmptyMessage("No bookmarks yet", "Save pages from the browser menu to keep them here.")
        } else {
            LazyColumn(
                contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(bookmarks, key = { it.id }) { item ->
                    EditorialCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenUrl(item.url) }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            DomainMonogram(title = item.title, sizeDp = 36)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(item.domain, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                            IconButton(onClick = { onToggleFavorite(item) }) {
                                Icon(
                                    imageVector = if (item.isFavorite) Icons.Rounded.Star else Icons.Outlined.StarBorder,
                                    contentDescription = if (item.isFavorite) "Remove from shortcuts" else "Pin to shortcuts",
                                    tint = if (item.isFavorite) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { onDelete(item.id) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete bookmark")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun HistoryScreen(
    history: List<HistoryEntity>,
    onOpenUrl: (String) -> Unit,
    onDeleteItem: (Long) -> Unit,
    onClearAll: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var confirmClear by remember { mutableStateOf(false) }

    SubScreenScaffold(
        title = "History",
        onBack = onBack,
        trailing = {
            if (history.isNotEmpty()) {
                TextButton(onClick = { confirmClear = true }) {
                    Text("Clear", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        modifier = modifier
    ) {
        if (history.isEmpty()) {
            EmptyMessage("No history", "Your local browsing history is empty.")
        } else {
            LazyColumn(
                contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(history, key = { it.id }) { item ->
                    EditorialCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenUrl(item.url) }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            DomainMonogram(title = item.title, sizeDp = 34)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(item.domain, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                            IconButton(onClick = { onDeleteItem(item.id) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete history entry")
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear history?", style = MaterialTheme.typography.headlineMedium) },
            text = { Text("All local browsing history records will be removed permanently.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClearAll()
                }) { Text("Clear all", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } }
        )
    }
}

@Composable
fun PrivacyScreen(
    preferences: BrowserPreferences,
    trackerRuleCount: Int,
    onSetTrackerBlocking: (Boolean) -> Unit,
    onSetThirdPartyCookies: (Boolean) -> Unit,
    onSetSafeBrowsing: (Boolean) -> Unit,
    onClearBrowsingData: (history: Boolean, cookies: Boolean, cache: Boolean, searches: Boolean) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var clearHistory by remember { mutableStateOf(true) }
    var clearCookies by remember { mutableStateOf(true) }
    var clearCache by remember { mutableStateOf(true) }
    var clearSearches by remember { mutableStateOf(false) }

    SubScreenScaffold(title = "Privacy controls", onBack = onBack, modifier = modifier) {
        LazyColumn(
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                EditorialCard {
                    SwitchSettingRow(
                        title = "Local tracker blocking",
                        subtitle = "$trackerRuleCount known analytics, pixel, and beacon domains",
                        checked = preferences.trackerBlockingEnabled,
                        onCheckedChange = onSetTrackerBlocking
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SwitchSettingRow(
                        title = "Block third-party cookies",
                        subtitle = "Allows first-party login sessions while blocking cross-site cookies",
                        checked = preferences.blockThirdPartyCookies,
                        onCheckedChange = onSetThirdPartyCookies
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SwitchSettingRow(
                        title = "Safe Browsing",
                        subtitle = "Use WebView threat warnings when supported by Android",
                        checked = preferences.safeBrowsingEnabled,
                        onCheckedChange = onSetSafeBrowsing
                    )
                }
            }

            item {
                EditorialCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SectionEyebrow("Clear browsing data")
                        CheckRow("Browsing history", clearHistory) { clearHistory = it }
                        CheckRow("Cookies & website storage", clearCookies) { clearCookies = it }
                        CheckRow("Cache", clearCache) { clearCache = it }
                        CheckRow("Search history", clearSearches) { clearSearches = it }
                        Spacer(modifier = Modifier.height(6.dp))
                        Button(
                            onClick = { onClearBrowsingData(clearHistory, clearCookies, clearCache, clearSearches) },
                            enabled = clearHistory || clearCookies || clearCache || clearSearches,
                            modifier = Modifier.fillMaxWidth().testTag("clear_browsing_data_button")
                        ) {
                            Text("Clear selected data")
                        }
                    }
                }
            }

            item {
                EditorialCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SectionEyebrow("Honest privacy notice")
                        Text(
                            text = "This browser contains no ad SDKs or third-party analytics SDKs. Network calls still occur for sites you visit, your selected search engine, Safe Browsing checks, and Google ML Kit language-model downloads/diagnostics. No browser makes you completely anonymous online.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(
    selectedCategory: SettingsCategory?,
    preferences: BrowserPreferences,
    downloadedModels: Set<String>,
    trackerRuleCount: Int,
    onSelectCategory: (SettingsCategory?) -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetWordmark: (String) -> Unit,
    onSetSearchEngine: (String) -> Unit,
    onSetTrackerBlocking: (Boolean) -> Unit,
    onSetThirdPartyCookies: (Boolean) -> Unit,
    onSetSafeBrowsing: (Boolean) -> Unit,
    onSetAutoTranslate: (Boolean) -> Unit,
    onSetWifiOnlyModels: (Boolean) -> Unit,
    onDeleteModel: (String) -> Unit,
    onSetClipboardClearSeconds: (Int) -> Unit,
    onSetAskBeforeDownload: (Boolean) -> Unit,
    onSetVideoDetection: (Boolean) -> Unit,
    onSetDesktopDefault: (Boolean) -> Unit,
    onSetRestoreTabs: (Boolean) -> Unit,
    onSetJavascriptEnabled: (Boolean) -> Unit,
    onSetConfirmBeforeExit: (Boolean) -> Unit = {},
    onSetClearTabsOnExit: (Boolean) -> Unit = {},
    onSetClearCrashLogsOnExit: (Boolean) -> Unit = {},
    onSetHttpsOnlyMode: (Boolean) -> Unit = {},
    onSetSendGpcAndDnt: (Boolean) -> Unit = {},
    onRemoveSiteOverride: (String) -> Unit = {},
    onOpenAbout: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    if (selectedCategory == null) {
        SubScreenScaffold(title = "Settings", onBack = onBack, modifier = modifier) {
            LazyColumn(
                contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(SettingsCategory.entries) { cat ->
                    EditorialCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (cat == SettingsCategory.ABOUT) onOpenAbout()
                                    else onSelectCategory(cat)
                                }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(cat.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    cat.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    } else {
        SubScreenScaffold(
            title = selectedCategory.title,
            onBack = { onSelectCategory(null) },
            modifier = modifier
        ) {
            LazyColumn(
                contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                when (selectedCategory) {
                    SettingsCategory.APPEARANCE -> item {
                        var wordmarkDraft by remember(preferences.wordmark) { mutableStateOf(preferences.wordmark) }
                        EditorialCard {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SectionEyebrow("Theme")
                                ThemeMode.entries.forEach { mode ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onSetThemeMode(mode) }
                                            .padding(vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        RadioButton(selected = preferences.themeMode == mode, onClick = { onSetThemeMode(mode) })
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(mode.label, style = MaterialTheme.typography.bodyLarge)
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        EditorialCard {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                SectionEyebrow("Configurable wordmark")
                                OutlinedTextField(
                                    value = wordmarkDraft,
                                    onValueChange = { wordmarkDraft = it },
                                    label = { Text("Home screen wordmark") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(onClick = { onSetWordmark(wordmarkDraft) }) {
                                    Text("Update wordmark")
                                }
                            }
                        }
                    }

                    SettingsCategory.SEARCH -> item {
                        val selected = SearchEngine.fromName(preferences.searchEngine)
                        EditorialCard {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                SectionEyebrow("Default search engine")
                                SearchEngine.entries.forEach { engine ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onSetSearchEngine(engine.displayName) }
                                            .padding(vertical = 6.dp)
                                            .testTag("search_engine_${engine.name.lowercase()}"),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        RadioButton(
                                            selected = selected == engine,
                                            onClick = { onSetSearchEngine(engine.displayName) }
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(engine.displayName, style = MaterialTheme.typography.bodyLarge)
                                    }
                                }
                                Text(
                                    "Address bar searches are sent directly to your selected engine. Bare domain names default to HTTPS; localhost defaults to HTTP.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    SettingsCategory.PRIVACY -> item {
                        EditorialCard {
                            SwitchSettingRow("Local tracker blocking", "$trackerRuleCount rules", preferences.trackerBlockingEnabled, onSetTrackerBlocking)
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            SwitchSettingRow("Block third-party cookies", "Keep first-party sessions working", preferences.blockThirdPartyCookies, onSetThirdPartyCookies)
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            SwitchSettingRow("Safe Browsing", "WebView warning protection", preferences.safeBrowsingEnabled, onSetSafeBrowsing)
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            SwitchSettingRow("HTTPS-only mode", "Block insecure http:// sites (allows localhost)", preferences.httpsOnlyMode, onSetHttpsOnlyMode)
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            SwitchSettingRow("Send GPC & DNT headers", "Request Sec-GPC: 1 and DNT: 1 on navigation", preferences.sendGpcAndDnt, onSetSendGpcAndDnt)
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        val overrides = preferences.allSiteOverrides()
                        EditorialCard {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SectionEyebrow("Per-site overrides")
                                if (overrides.isEmpty()) {
                                    Text(
                                        "No custom site rules yet. Open a website and tap Menu → Site settings to customize tracker blocking, JS, cookies, or desktop mode for that site.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    overrides.forEach { (domain, ov) ->
                                        val summary = buildList {
                                            ov.trackerBlocking?.let { add(if (it) "Trackers blocked" else "Trackers allowed") }
                                            ov.javascript?.let { add(if (it) "JS on" else "JS off") }
                                            ov.blockThirdPartyCookies?.let { add(if (it) "3P cookies blocked" else "3P cookies allowed") }
                                            ov.desktopMode?.let { add(if (it) "Desktop" else "Mobile") }
                                        }.joinToString(" · ")
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(domain, style = MaterialTheme.typography.titleSmall)
                                                Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            TextButton(onClick = { onRemoveSiteOverride(domain) }) {
                                                Text("Reset", color = MaterialTheme.colorScheme.error)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        EditorialCard {
                            SwitchSettingRow("Confirm before exit", "Ask before clearing data and closing", preferences.confirmBeforeExit, onSetConfirmBeforeExit)
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            SwitchSettingRow("Clear open tabs on exit", "Also close and wipe saved tabs", preferences.clearTabsOnExit, onSetClearTabsOnExit)
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            SwitchSettingRow("Clear crash logs on exit", "Remove local diagnostic reports", preferences.clearCrashLogsOnExit, onSetClearCrashLogsOnExit)
                        }
                    }

                    SettingsCategory.TRANSLATION -> item {
                        EditorialCard {
                            SwitchSettingRow("Auto-translate to English", "Uses on-device Google ML Kit models", preferences.autoTranslateEnabled, onSetAutoTranslate)
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            SwitchSettingRow("Download models on Wi-Fi only", "Avoid mobile data usage for language packs", preferences.wifiOnlyTranslationModels, onSetWifiOnlyModels)
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        EditorialCard {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SectionEyebrow("Downloaded on-device models")
                                if (downloadedModels.isEmpty()) {
                                    Text(
                                        "No offline language models downloaded yet. Models download automatically when you visit a non-English page.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    downloadedModels.sorted().forEach { code ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(code.uppercase(), style = MaterialTheme.typography.titleSmall)
                                            TextButton(onClick = { onDeleteModel(code) }) {
                                                Text("Remove", color = MaterialTheme.colorScheme.error)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SettingsCategory.PASSWORDS -> item {
                        EditorialCard {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Hardware-backed biometric lock", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Always required (Class 3 / BIOMETRIC_STRONG with Keystore CryptoObject). Device PIN fallback is disabled to protect the encrypted vault key. Enrolling a new biometric invalidates the key for security.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Auto-clear clipboard", style = MaterialTheme.typography.titleMedium)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(15, 30, 60, 0).forEach { sec ->
                                        OutlinedButton(onClick = { onSetClipboardClearSeconds(sec) }) {
                                            Text(if (sec == 0) "Off" else "${sec}s")
                                        }
                                    }
                                }
                                Text(
                                    "Current: ${if (preferences.autoClearClipboardSeconds == 0) "Off" else "${preferences.autoClearClipboardSeconds}s"}. Note: Android limits clearing clipboard in the background on some OS versions.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("System Autofill service", style = MaterialTheme.typography.titleMedium)
                                OutlinedButton(onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE).apply {
                                                data = android.net.Uri.parse("package:${context.packageName}")
                                            }
                                        )
                                    }
                                }) {
                                    Text("Open Android Autofill Settings")
                                }
                            }
                        }
                    }

                    SettingsCategory.DOWNLOADS -> item {
                        EditorialCard {
                            SwitchSettingRow("Confirm before downloading", "Ask before enqueueing webpage file downloads", preferences.askBeforeDownload, onSetAskBeforeDownload)
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            SwitchSettingRow("Detect direct videos", "Passive detection for MP4, WebM, M4V, 3GP, M3U8", preferences.videoDetectionEnabled, onSetVideoDetection)
                        }
                    }

                    SettingsCategory.BROWSING -> item {
                        EditorialCard {
                            SwitchSettingRow("Desktop mode by default", "New tabs request desktop layout", preferences.desktopModeDefault, onSetDesktopDefault)
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            SwitchSettingRow("Restore tabs on startup", "Keep open tab URLs locally across restarts", preferences.restoreTabsOnStartup, onSetRestoreTabs)
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            SwitchSettingRow("Enable JavaScript", "Required by most modern sites and translation", preferences.javascriptEnabled, onSetJavascriptEnabled)
                        }
                    }

                    SettingsCategory.ABOUT -> Unit
                }
            }
        }
    }
}

@Composable
fun AboutScreen(
    wordmark: String,
    crashLogCount: Int = 0,
    onOpenCrashLogs: () -> Unit = {},
    onMessage: (String) -> Unit = {},
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val updater = remember(context) { GitHubUpdater(context.applicationContext) }
    var isCheckingUpdate by remember { mutableStateOf(false) }
    var isDownloadingUpdate by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var availableRelease by remember { mutableStateOf<ReleaseInfo?>(null) }

    SubScreenScaffold(title = "About", onBack = onBack, modifier = modifier) {
        LazyColumn(
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                EditorialCard {
                    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(wordmark, style = MaterialTheme.typography.displaySmall)
                        Text(
                            "Version ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text("Engine: Android System WebView", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Storage: Local Room & DataStore only", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Distribution: GitHub Releases APK", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item {
                EditorialCard {
                    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionEyebrow("Updates")
                        Text(
                            "Checks GitHub Releases (${AppConfig.GITHUB_REPO}) only when you tap below. Updates are verified with SHA-256 and signing certificate checks before installing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (isDownloadingUpdate) {
                            LinearProgressIndicator(
                                progress = { downloadProgress },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                "Downloading update… ${(downloadProgress * 100).toInt()}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Button(
                                enabled = !isCheckingUpdate,
                                modifier = Modifier.testTag("about_check_updates"),
                                onClick = {
                                    isCheckingUpdate = true
                                    scope.launch {
                                        when (val result = updater.checkForUpdate()) {
                                            is UpdateCheckResult.UpdateAvailable -> {
                                                availableRelease = result.release
                                            }
                                            is UpdateCheckResult.UpToDate -> {
                                                onMessage("You're up to date (v${result.currentVersion}).")
                                            }
                                            is UpdateCheckResult.Error -> {
                                                onMessage(result.message)
                                            }
                                        }
                                        isCheckingUpdate = false
                                    }
                                }
                            ) {
                                Text(if (isCheckingUpdate) "Checking…" else "Check for Updates")
                            }
                        }
                    }
                }
            }
            item {
                EditorialCard {
                    MoreRow(
                        icon = Icons.Outlined.BugReport,
                        title = "Crash logs",
                        subtitle = if (crashLogCount == 0) "No crashes recorded · Local only" else "$crashLogCount saved crash report(s)",
                        tag = "about_crash_logs",
                        onClick = onOpenCrashLogs
                    )
                }
            }
            item {
                EditorialCard {
                    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionEyebrow("Known limitations")
                        Text(
                            "• Translation runs on-device via ML Kit. Downloading language models and ML Kit diagnostics make network requests to Google services. Cross-origin iframes, canvas text, and text inside images cannot be translated automatically.\n" +
                                "• Video downloader supports direct formats (MP4, WebM, 3GP, M4V, MOV) and unencrypted HLS (M3U8) playlists by downloading and merging segments. Encrypted HLS (#EXT-X-KEY), DRM, and blob URLs are never bypassed.\n" +
                                "• Safe Browsing and your selected search engine also make network requests. First-party tracking and fingerprinting remain outside local tracker-blocking control.\n" +
                                "• Local crash logs redact URLs and email addresses before saving or sharing.\n" +
                                "• Background clipboard clearing is best-effort due to Android OS restrictions.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    availableRelease?.let { release ->
        val isLargeDownload = release.apkSizeBytes > 25L * 1024L * 1024L
        AlertDialog(
            onDismissRequest = { availableRelease = null },
            title = { Text("Update: v${BuildConfig.VERSION_NAME} → ${release.tagName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (release.apkSizeBytes > 0L) {
                        Text(
                            text = if (isLargeDownload) {
                                "Size: ${FileDownloadManager.formatBytes(release.apkSizeBytes)} · Wi-Fi recommended"
                            } else {
                                "Size: ${FileDownloadManager.formatBytes(release.apkSizeBytes)}"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        release.notes.take(1200),
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (release.htmlUrl.startsWith("https://")) {
                        TextButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, android.net.Uri.parse(release.htmlUrl))
                                    )
                                }
                            }
                        ) {
                            Text("Open release on GitHub")
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        availableRelease = null
                        if (!updater.canInstallPackages()) {
                            onMessage("Allow 'Install unknown apps' for $wordmark, then tap Check for Updates again.")
                            runCatching { context.startActivity(updater.createUnknownAppsSettingsIntent()) }
                        } else {
                            isDownloadingUpdate = true
                            downloadProgress = 0f
                            scope.launch {
                                updater.downloadAndVerifyApk(release) { p ->
                                    downloadProgress = p
                                }.onSuccess { apk ->
                                    isDownloadingUpdate = false
                                    runCatching {
                                        context.startActivity(updater.createInstallApkIntent(apk))
                                    }.onFailure {
                                        onMessage("Could not launch Android installer.")
                                    }
                                }.onFailure { err ->
                                    isDownloadingUpdate = false
                                    onMessage(err.message ?: "Update failed.")
                                }
                            }
                        }
                    }
                ) {
                    Text("Download & Install")
                }
            },
            dismissButton = {
                TextButton(onClick = { availableRelease = null }) {
                    Text("Later")
                }
            }
        )
    }
}

@Composable
private fun SubScreenScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {},
    content: @Composable () -> Unit
) {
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
            IconButton(onClick = onBack, modifier = Modifier.testTag("subscreen_back_button")) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
            }
            Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            trailing()
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Box(modifier = Modifier.fillMaxSize().widthIn(max = 600.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun SwitchSettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun EmptyMessage(title: String, body: String) {
    Box(modifier = Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Spacer(modifier = Modifier.height(6.dp))
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun PageSourceScreen(
    url: String,
    sourceText: String,
    isLoading: Boolean,
    onCopy: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    SubScreenScaffold(
        title = "Page source",
        onBack = onBack,
        modifier = modifier,
        trailing = {
            if (sourceText.isNotEmpty()) {
                TextButton(onClick = onCopy) {
                    Text("Copy")
                }
            }
        }
    ) {
        if (isLoading) {
            EmptyMessage("Loading source…", url.ifBlank { "Reading rendered HTML" })
        } else if (sourceText.isBlank()) {
            EmptyMessage("No source available", "Open a webpage first, then tap View page source.")
        } else {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Text(
                        text = url,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                item {
                    EditorialCard {
                        Text(
                            text = sourceText,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                            ),
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            }
        }
    }
}
