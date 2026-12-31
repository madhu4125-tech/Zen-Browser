package app.zenbrowser.android

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.zenbrowser.android.browser.BrowserTabState
import app.zenbrowser.android.browser.BrowserWebViewPool
import app.zenbrowser.android.browser.PendingDownloadPrompt
import app.zenbrowser.android.browser.SearchHandler
import app.zenbrowser.android.controllers.DownloadsController
import app.zenbrowser.android.controllers.TabsController
import app.zenbrowser.android.controllers.TranslationController
import app.zenbrowser.android.controllers.UnlockedAutofillState
import app.zenbrowser.android.controllers.VaultController
import app.zenbrowser.android.data.BookmarkEntity
import app.zenbrowser.android.data.BrowserPreferences
import app.zenbrowser.android.data.DownloadEntity
import app.zenbrowser.android.data.HistoryEntity
import app.zenbrowser.android.data.SearchHistoryEntity
import app.zenbrowser.android.data.SiteOverrideStore
import app.zenbrowser.android.data.SitePrivacyOverride
import app.zenbrowser.android.data.ThemeMode
import app.zenbrowser.android.diagnostics.CrashLogEntry
import app.zenbrowser.android.diagnostics.CrashLogManager
import app.zenbrowser.android.downloads.DetectedVideo
import app.zenbrowser.android.downloads.VideoDownloadService
import app.zenbrowser.android.downloads.VideoInspectResult
import app.zenbrowser.android.passwords.DuplicateAction
import app.zenbrowser.android.passwords.ParsedChromeCredential
import app.zenbrowser.android.passwords.PasswordMeta
import app.zenbrowser.android.passwords.VaultSession
import app.zenbrowser.android.privacy.PrivacyManager
import app.zenbrowser.android.translation.ReaderArticle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class PrimaryDestination(val label: String) {
    HOME("Home"),
    DOWNLOADS("Downloads"),
    MORE("More")
}

enum class SecondaryScreen {
    NONE,
    TABS,
    READING_MODE,
    PASSWORD_VAULT,
    BOOKMARKS,
    HISTORY,
    PRIVACY,
    SETTINGS,
    VIEW_SOURCE,
    CRASH_LOGS,
    ABOUT
}

enum class SettingsCategory(val title: String, val subtitle: String) {
    APPEARANCE("Appearance", "Theme, wordmark, and visual tone"),
    SEARCH("Search", "Choose default search engine"),
    PRIVACY("Privacy", "Trackers, third-party cookies, Safe Browsing"),
    TRANSLATION("Translation", "On-device ML Kit models and auto-translate"),
    DOWNLOADS("Downloads", "Confirmation and video media detection"),
    BROWSING("Browsing", "Desktop mode, tab restoration, JavaScript"),
    ABOUT("About", "Engine info, limitations, and release notes")
}

sealed interface VaultEvent {
    data class Toast(val message: String) : VaultEvent
}

/**
 * Thin coordinator ViewModel delegating domain logic to focused controllers:
 * [TabsController], [TranslationController], [DownloadsController], and [VaultController].
 */
class BrowserViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as BrowserApplication
    val prefsRepo = app.preferencesRepository
    val browserRepo = app.browserRepository
    val passwordRepo = app.passwordRepository
    val encryptionManager = app.encryptionManager
    val trackerBlocker = app.trackerBlocker
    val webViewPool = BrowserWebViewPool(maxLiveViews = 4)

    val preferences: StateFlow<BrowserPreferences> = prefsRepo.preferences.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = BrowserPreferences()
    )

    val favorites: StateFlow<List<BookmarkEntity>> = browserRepo.favorites.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val bookmarks: StateFlow<List<BookmarkEntity>> = browserRepo.bookmarks.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val history: StateFlow<List<HistoryEntity>> = browserRepo.history.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val searchHistory: StateFlow<List<SearchHistoryEntity>> = browserRepo.searchHistory.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val downloads: StateFlow<List<DownloadEntity>> = browserRepo.downloads.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val passwordMetas: StateFlow<List<PasswordMeta>> = passwordRepo.entries.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _events = MutableSharedFlow<VaultEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<VaultEvent> = _events.asSharedFlow()

    private val _currentDestination = MutableStateFlow(PrimaryDestination.HOME)
    val currentDestination: StateFlow<PrimaryDestination> = _currentDestination.asStateFlow()

    private val _showHomeOverlay = MutableStateFlow(false)
    val showHomeOverlay: StateFlow<Boolean> = _showHomeOverlay.asStateFlow()

    private val _secondaryScreen = MutableStateFlow(SecondaryScreen.NONE)
    val secondaryScreen: StateFlow<SecondaryScreen> = _secondaryScreen.asStateFlow()

    private val _selectedSettingsCategory = MutableStateFlow<SettingsCategory?>(null)
    val selectedSettingsCategory: StateFlow<SettingsCategory?> = _selectedSettingsCategory.asStateFlow()

    private val _crashLogs = MutableStateFlow<List<CrashLogEntry>>(emptyList())
    val crashLogs: StateFlow<List<CrashLogEntry>> = _crashLogs.asStateFlow()

    private lateinit var translationControllerRef: TranslationController

    val tabsController: TabsController = TabsController(
        context = app,
        scope = viewModelScope,
        browserRepo = browserRepo,
        preferencesProvider = { preferences.value },
        webViewPool = webViewPool,
        onTabClosedExtra = { tabId ->
            if (::translationControllerRef.isInitialized) {
                translationControllerRef.cancelTabJob(tabId)
            }
            vaultController.clearUnlockedAutofill(tabId)
        },
        onEmitMessage = ::emitMessage
    )

    val translationController: TranslationController = TranslationController(
        scope = viewModelScope,
        translationManager = app.translationManager,
        tabManager = tabsController.tabManager,
        webViewPool = webViewPool,
        preferencesProvider = { preferences.value },
        onEmitMessage = ::emitMessage
    ).also { translationControllerRef = it }

    val downloadsController: DownloadsController = DownloadsController(
        scope = viewModelScope,
        fileDownloadManager = app.fileDownloadManager,
        videoDownloadManager = app.videoDownloadManager,
        tabManager = tabsController.tabManager,
        preferencesProvider = { preferences.value },
        onEmitMessage = ::emitMessage,
        platformDownloadLauncher = { video -> VideoDownloadService.start(app, video) }
    )

    val vaultController: VaultController = VaultController(
        context = app,
        scope = viewModelScope,
        passwordRepo = passwordRepo,
        tabManager = tabsController.tabManager,
        webViewPool = webViewPool,
        preferencesProvider = { preferences.value },
        onEmitMessage = ::emitMessage
    )

    // Exposed StateFlows from controllers
    val tabs: StateFlow<List<BrowserTabState>> = tabsController.tabs
    val activeTabId: StateFlow<String> = tabsController.activeTabId
    val incognitoTabs: StateFlow<List<BrowserTabState>> = tabsController.incognitoTabs
    val activeIncognitoTabId: StateFlow<String?> = tabsController.activeIncognitoTabId
    val isViewingIncognito: StateFlow<Boolean> = tabsController.isViewingIncognito

    val pendingDownloadPrompt: StateFlow<PendingDownloadPrompt?> = downloadsController.pendingDownloadPrompt
    val showDetectedVideosSheet: StateFlow<Boolean> = downloadsController.showDetectedVideosSheet
    val videoInspectState: StateFlow<VideoInspectResult?> = downloadsController.videoInspectState
    val isInspectingVideo: StateFlow<Boolean> = downloadsController.isInspectingVideo

    val readerArticle: StateFlow<ReaderArticle?> = translationController.readerArticle
    val readerTranslated: StateFlow<ReaderArticle?> = translationController.readerTranslated
    val readerShowingTranslated: StateFlow<Boolean> = translationController.readerShowingTranslated
    val readerLanguageTag: StateFlow<String?> = translationController.readerLanguageTag
    val isLoadingReader: StateFlow<Boolean> = translationController.isLoadingReader
    val downloadedModels: StateFlow<Set<String>> = translationController.downloadedModels

    val revealedCredentialId: StateFlow<Long?> = vaultController.revealedCredentialId
    val revealedPasswordText: StateFlow<String?> = vaultController.revealedPasswordText
    val csvPreviewItems: StateFlow<List<ParsedChromeCredential>> = vaultController.csvPreviewItems
    val pendingVaultPrefill: StateFlow<Pair<String, String>?> = vaultController.pendingVaultPrefill

    init {
        PrivacyManager.applyGlobalWebViewPolicy(preferences.value)
        viewModelScope.launch {
            browserRepo.seedDefaultFavoritesIfEmpty()
            tabsController.restorePersistedTabs()
            translationController.refreshDownloadedModels()
            refreshCrashLogs()
        }
        downloadsController.startPolling()
    }

    fun emitMessage(message: String) {
        _events.tryEmit(VaultEvent.Toast(message))
    }

    // Navigation
    fun navigatePrimary(destination: PrimaryDestination) {
        val wasSecondary = _secondaryScreen.value != SecondaryScreen.NONE
        val wasDifferentPrimary = _currentDestination.value != destination
        _secondaryScreen.value = SecondaryScreen.NONE
        _selectedSettingsCategory.value = null
        _currentDestination.value = destination
        if (destination == PrimaryDestination.HOME) {
            if (wasDifferentPrimary && tabsController.activeTab?.isBlank == false) {
                _showHomeOverlay.value = false
            } else if (!wasSecondary && !wasDifferentPrimary && tabsController.activeTab?.isBlank == false) {
                // Tapping Home while already browsing toggles between the loaded page and Home dashboard
                _showHomeOverlay.value = !_showHomeOverlay.value
            }
        } else if (destination == PrimaryDestination.DOWNLOADS) {
            downloadsController.refreshNow()
        }
    }

    fun showHomeDashboard() {
        _secondaryScreen.value = SecondaryScreen.NONE
        _selectedSettingsCategory.value = null
        _currentDestination.value = PrimaryDestination.HOME
        _showHomeOverlay.value = true
    }

    fun openTabs() {
        openSecondary(SecondaryScreen.TABS)
    }

    fun openSecondary(screen: SecondaryScreen) {
        _selectedSettingsCategory.value = null
        _secondaryScreen.value = screen
        if (screen == SecondaryScreen.READING_MODE) {
            translationController.extractArticleForActiveTab()
        } else if (screen == SecondaryScreen.CRASH_LOGS) {
            refreshCrashLogs()
        }
    }

    fun openVaultWithPrefill(name: String, url: String) {
        vaultController.setPrefill(name, url)
        openSecondary(SecondaryScreen.PASSWORD_VAULT)
    }

    fun consumeVaultPrefill() = vaultController.consumePrefill()

    fun openSettingsCategory(category: SettingsCategory?) {
        _selectedSettingsCategory.value = category
    }

    fun navigateBack(): Boolean {
        if (_selectedSettingsCategory.value != null) {
            _selectedSettingsCategory.value = null
            return true
        }
        if (_secondaryScreen.value != SecondaryScreen.NONE) {
            if (_secondaryScreen.value == SecondaryScreen.PASSWORD_VAULT) {
                vaultController.lockMemory()
            }
            _secondaryScreen.value = SecondaryScreen.NONE
            return true
        }
        if (_currentDestination.value == PrimaryDestination.HOME) {
            val active = tabsController.activeTab
            if (_showHomeOverlay.value || active?.isBlank != false) {
                return false
            }
            val wv = webViewPool.getExisting(active.id)
            if (wv != null && wv.canGoBack()) {
                wv.goBack()
                return true
            }
            _showHomeOverlay.value = true
            return true
        }
        _currentDestination.value = PrimaryDestination.HOME
        return true
    }

    // Omnibox & Tabs
    fun submitInput(rawInput: String, openInNewTab: Boolean = false, incognito: Boolean = false) {
        val trimmed = rawInput.trim()
        if (SearchHandler.isExternalScheme(trimmed)) {
            onExternalUrl(Uri.parse(trimmed))
            return
        }
        val activeBefore = tabsController.activeTab
        val url = tabsController.navigateToInput(trimmed, openInNewTab, incognito)
        if (url == null) {
            emitMessage("Blocked unsupported or invalid address.")
            return
        }
        if (!openInNewTab && activeBefore != null) {
            translationController.clearAttempted(activeBefore.id, url)
        }
        _secondaryScreen.value = SecondaryScreen.NONE
        _showHomeOverlay.value = false
        _currentDestination.value = PrimaryDestination.HOME
    }

    fun openUrlFromShortcut(url: String) = submitInput(url, openInNewTab = false)

    fun createNewTab(openHome: Boolean = true, incognito: Boolean = false) {
        tabsController.createNewTab(incognito = incognito)
        _secondaryScreen.value = SecondaryScreen.NONE
        _showHomeOverlay.value = openHome
        _currentDestination.value = PrimaryDestination.HOME
    }

    fun switchToIncognito(enabled: Boolean) {
        tabsController.switchToIncognito(enabled)
    }

    fun selectTab(tabId: String) {
        val tab = tabsController.selectTab(tabId)
        _secondaryScreen.value = SecondaryScreen.NONE
        _showHomeOverlay.value = tab?.isBlank == true
        _currentDestination.value = PrimaryDestination.HOME
    }

    fun closeTab(tabId: String) = tabsController.closeTab(tabId)
    fun closeAllTabs() = tabsController.closeAllTabs()
    fun closeAllIncognitoTabs() = tabsController.closeAllIncognitoTabs()
    fun goBack() = tabsController.goBack()
    fun goForward() = tabsController.goForward()
    fun reload() {
        val tab = tabsController.activeTab ?: return
        translationController.clearAttempted(tab.id, tab.url)
        tabsController.reload(onReloadBlankUrl = { submitInput(it) })
    }
    fun toggleDesktopMode() = tabsController.toggleDesktopMode()

    // WebView Callbacks
    fun onPageStarted(tabId: String, url: String) = tabsController.onPageStarted(tabId, url)
    fun onPageFinished(tabId: String, url: String, title: String, canBack: Boolean, canForward: Boolean) {
        tabsController.onPageFinished(tabId, url, title, canBack, canForward) { id, loadedUrl ->
            translationController.maybeAutoTranslate(id, loadedUrl)
        }
    }
    fun onProgressChanged(tabId: String, progress: Int) = tabsController.onProgressChanged(tabId, progress)
    fun onTitleChanged(tabId: String, title: String) = tabsController.onTitleChanged(tabId, title)
    fun onHistoryUpdated(tabId: String, url: String, canBack: Boolean, canForward: Boolean) =
        tabsController.onHistoryUpdated(tabId, url, canBack, canForward)
    fun onFaviconChanged(tabId: String, icon: Bitmap?) = tabsController.onFaviconChanged(tabId, icon)
    fun onTrackerBlocked(tabId: String) = tabsController.onTrackerBlocked(tabId)
    fun onVideoDetected(tabId: String, video: DetectedVideo) = tabsController.onVideoDetected(tabId, video)
    fun onPageError(tabId: String, message: String, isSsl: Boolean) = tabsController.onPageError(tabId, message, isSsl)

    fun onExternalUrl(uri: Uri) {
        val result = BrowserWebViewPool.openExternalIntent(
            context = app,
            uri = uri,
            onFallbackUrl = { fallbackUrl -> submitInput(fallbackUrl) }
        )
        when (result) {
            BrowserWebViewPool.Companion.ExternalOpenResult.OPENED,
            BrowserWebViewPool.Companion.ExternalOpenResult.FALLBACK_LOADED -> Unit
            BrowserWebViewPool.Companion.ExternalOpenResult.BLOCKED ->
                emitMessage("Blocked unsafe external link.")
            BrowserWebViewPool.Companion.ExternalOpenResult.NO_APP_FOUND -> {
                val target = SearchHandler.externalSchemeLabel(uri.toString())
                emitMessage("No $target found to open this link.")
            }
        }
    }

    // Translation & Reading Mode
    fun triggerTranslationExtraction(tabId: String) = translationController.triggerTranslationExtraction(tabId)
    fun handleTranslationTextBatch(tabId: String, originUrl: String, jsonPayload: String) =
        translationController.handleTranslationTextBatch(tabId, originUrl, jsonPayload)
    fun viewOriginalPage(tabId: String) = translationController.viewOriginalPage(tabId)
    fun deleteTranslationModel(code: String) = translationController.deleteTranslationModel(code)
    fun handleExtractedArticle(originUrl: String, jsonPayload: String) =
        translationController.handleExtractedArticle(originUrl, jsonPayload)
    fun toggleReaderTranslation() = translationController.toggleReaderTranslation()

    // Downloads
    val liveVideoProgress: StateFlow<Map<Long, Int>> = app.ytDlpDownloader.liveProgress
    fun onDownloadRequest(prompt: PendingDownloadPrompt) = downloadsController.onDownloadRequest(prompt)
    fun dismissDownloadPrompt() = downloadsController.dismissDownloadPrompt()
    fun confirmPendingDownload(prompt: PendingDownloadPrompt) = downloadsController.confirmPendingDownload(prompt)
    fun setShowDetectedVideosSheet(show: Boolean) = downloadsController.setShowDetectedVideosSheet(show)
    fun downloadVideo(video: DetectedVideo) = downloadsController.downloadVideo(video)
    fun inspectManualVideoUrl(rawUrl: String) = downloadsController.inspectManualVideoUrl(rawUrl)
    fun clearVideoInspect() = downloadsController.clearVideoInspect()
    fun openDownloadFile(item: DownloadEntity) = downloadsController.openDownloadFile(item)
    fun shareDownloadFile(item: DownloadEntity) = downloadsController.shareDownloadFile(item)
    fun cancelDownload(item: DownloadEntity) {
        if (app.ytDlpDownloader.cancel(item.id) || app.hlsDownloader.cancel(item.id)) {
            emitMessage("Cancelling ${item.filename}…")
        } else {
            downloadsController.cancelDownload(item)
        }
    }
    fun retryDownload(item: DownloadEntity) = downloadsController.retryDownload(item)
    fun removeDownloadRecord(item: DownloadEntity) {
        val isActive = item.status == app.zenbrowser.android.data.DownloadStatus.DOWNLOADING.name ||
            item.status == app.zenbrowser.android.data.DownloadStatus.QUEUED.name
        if (isActive) {
            app.ytDlpDownloader.cancel(item.id)
            app.hlsDownloader.cancel(item.id)
        }
        downloadsController.removeDownloadRecord(item)
    }

    // Vault
    val unlockedAutofill: StateFlow<UnlockedAutofillState?> =
        vaultController.unlockedAutofill
    fun lockVaultMemory() = vaultController.lockMemory()
    fun fillWithUnlockedAutofill(): Boolean = vaultController.fillWithUnlockedAutofill()
    fun toggleUnlockedAutofillPasswordVisibility() = vaultController.toggleUnlockedAutofillPasswordVisibility()
    fun clearUnlockedAutofill(tabId: String? = null) = vaultController.clearUnlockedAutofill(tabId)
    fun revealCredentialAfterAuth(id: Long, session: VaultSession) = vaultController.revealCredential(id, session)
    fun copyPasswordAfterAuth(id: Long, label: String, session: VaultSession) = vaultController.copyPassword(id, label, session)
    fun autofillActiveTabAfterAuth(meta: PasswordMeta, session: VaultSession) = vaultController.autofillActiveTab(meta, session)
    fun copyPlainText(label: String, text: String) = vaultController.copyPlainText(label, text)
    fun saveCredential(id: Long, name: String, url: String, username: String, password: String, notes: String, session: VaultSession) =
        vaultController.saveCredential(id, name, url, username, password, notes, session)
    fun updateCredentialMetadata(id: Long, name: String, url: String, username: String, notes: String) =
        vaultController.updateCredentialMetadata(id, name, url, username, notes)
    fun deleteCredential(id: Long) = vaultController.deleteCredential(id)
    suspend fun findMatchingCredentialsForActiveTab(): List<PasswordMeta> =
        vaultController.findMatchingCredentialsForActiveTab()
    fun loadChromeCsvFromUri(uri: Uri) = vaultController.loadChromeCsvFromUri(uri)
    fun updateCsvDuplicateAction(index: Int, action: DuplicateAction) = vaultController.updateCsvDuplicateAction(index, action)
    fun setAllCsvDuplicatesAction(action: DuplicateAction) = vaultController.setAllCsvDuplicatesAction(action)
    fun commitCsvImport(session: VaultSession) = vaultController.commitCsvImport(session)
    fun clearCsvPreview() = vaultController.clearCsvPreview()
    fun exportEncryptedBackupToUri(uri: Uri, passphrase: String, session: VaultSession) =
        vaultController.exportEncryptedBackupToUri(uri, passphrase, session)
    fun importEncryptedBackupFromUri(uri: Uri, passphrase: String, session: VaultSession) =
        vaultController.importEncryptedBackupFromUri(uri, passphrase, session)

    // Local Crash Logs
    fun refreshCrashLogs() {
        viewModelScope.launch(Dispatchers.IO) {
            _crashLogs.value = CrashLogManager.listLogs(app)
        }
    }

    fun copyCrashLog(entry: CrashLogEntry) {
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Zen Browser crash log", entry.fullReport))
        emitMessage("Redacted crash log copied to clipboard.")
    }

    fun shareCrashLog(entry: CrashLogEntry) {
        if (!CrashLogManager.shareLog(app, entry)) {
            emitMessage("No app available to share crash log.")
        }
    }

    fun deleteCrashLog(entry: CrashLogEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            CrashLogManager.deleteLog(app, entry.id)
            _crashLogs.value = CrashLogManager.listLogs(app)
            emitMessage("Crash log deleted.")
        }
    }

    fun clearAllCrashLogs() {
        viewModelScope.launch(Dispatchers.IO) {
            CrashLogManager.clearAll(app)
            _crashLogs.value = emptyList()
            emitMessage("All crash logs cleared.")
        }
    }

    // Bookmarks & History
    fun toggleBookmarkForActiveTab() {
        val tab = tabsController.activeTab ?: return
        if (tab.url.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val added = browserRepo.toggleBookmark(tab.title, tab.url, isFavorite = false)
            emitMessage(if (added) "Bookmark saved" else "Bookmark removed")
        }
    }

    fun addFavoriteShortcut(title: String, url: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = browserRepo.addFavorite(title, url)
            emitMessage(if (ok) "Shortcut added" else "Enter a valid website address.")
        }
    }

    fun toggleFavoriteFlag(bookmark: BookmarkEntity) {
        viewModelScope.launch(Dispatchers.IO) { browserRepo.toggleFavoriteFlag(bookmark) }
    }

    fun deleteBookmark(id: Long) {
        viewModelScope.launch(Dispatchers.IO) { browserRepo.deleteBookmark(id) }
    }

    fun deleteHistoryItem(id: Long) {
        viewModelScope.launch(Dispatchers.IO) { browserRepo.deleteHistoryItem(id) }
    }

    fun clearBrowsingData(history: Boolean, cookiesAndSiteData: Boolean, cache: Boolean, searches: Boolean) {
        viewModelScope.launch {
            if (history) withContext(Dispatchers.IO) { browserRepo.clearHistory() }
            if (searches) withContext(Dispatchers.IO) { browserRepo.clearSearchHistory() }
            if (cookiesAndSiteData) {
                PrivacyManager.clearCookiesAndWebsiteData(app) {
                    emitMessage("Browsing data cleared locally.")
                }
            } else {
                if (cache) PrivacyManager.clearCacheOnly(app)
                emitMessage("Selected data cleared locally.")
            }
        }
    }

    /**
     * Clears all browsing data (history, search history, cookies, site storage, cache,
     * incognito profile, and all open tabs) and locks in-memory vault state before exiting.
     * Bookmarks, downloaded files, and encrypted saved passwords are preserved.
     */
    fun clearAllAndExit(onFinished: () -> Unit) {
        val prefs = preferences.value
        viewModelScope.launch {
            downloadsController.stopPolling()
            translationController.cancelAll()
            vaultController.clear()
            tabsController.closeAllIncognitoTabs()
            if (prefs.clearTabsOnExit) {
                tabsController.closeAllTabs()
                withContext(Dispatchers.IO) {
                    browserRepo.saveTabs(emptyList())
                }
            }
            tabsController.destroyAll()
            withContext(Dispatchers.IO) {
                browserRepo.clearHistory()
                browserRepo.clearSearchHistory()
                if (prefs.clearCrashLogsOnExit) {
                    CrashLogManager.clearAll(app)
                }
            }
            PrivacyManager.clearIncognitoData(app) {
                PrivacyManager.clearCookiesAndWebsiteData(app) {
                    onFinished()
                }
            }
        }
    }

    fun burnIncognitoSession() {
        tabsController.closeAllIncognitoTabs()
        _currentDestination.value = PrimaryDestination.HOME
    }

    // Preferences Setters
    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { prefsRepo.setThemeMode(mode) }
    fun setWordmark(wordmark: String) = viewModelScope.launch { prefsRepo.setWordmark(wordmark) }
    fun setSearchEngine(engineName: String) = viewModelScope.launch { prefsRepo.setSearchEngine(engineName) }
    fun setTrackerBlocking(v: Boolean) = viewModelScope.launch { prefsRepo.setTrackerBlocking(v) }
    fun setBlockThirdPartyCookies(v: Boolean) = viewModelScope.launch { prefsRepo.setBlockThirdPartyCookies(v) }
    fun setSafeBrowsing(v: Boolean) = viewModelScope.launch { prefsRepo.setSafeBrowsing(v) }
    fun setAutoTranslate(v: Boolean) = viewModelScope.launch { prefsRepo.setAutoTranslate(v) }
    fun setWifiOnlyModels(v: Boolean) = viewModelScope.launch { prefsRepo.setWifiOnlyModels(v) }
    fun setDesktopModeDefault(v: Boolean) = viewModelScope.launch { prefsRepo.setDesktopModeDefault(v) }
    fun setReadingFontSize(v: Float) = viewModelScope.launch { prefsRepo.setReadingFontSize(v) }
    fun setReadingLineHeight(v: Float) = viewModelScope.launch { prefsRepo.setReadingLineHeight(v) }
    fun setReadingWarmPaper(v: Boolean) = viewModelScope.launch { prefsRepo.setReadingWarmPaper(v) }
    fun setAutoClearClipboardSeconds(v: Int) = viewModelScope.launch { prefsRepo.setAutoClearClipboardSeconds(v) }
    fun setAskBeforeDownload(v: Boolean) = viewModelScope.launch { prefsRepo.setAskBeforeDownload(v) }
    fun setVideoDetection(v: Boolean) = viewModelScope.launch { prefsRepo.setVideoDetection(v) }
    fun setRestoreTabs(v: Boolean) = viewModelScope.launch { prefsRepo.setRestoreTabs(v) }
    fun setJavascriptEnabled(v: Boolean) = viewModelScope.launch { prefsRepo.setJavascriptEnabled(v) }
    private val _pageSourceText = MutableStateFlow("")
    val pageSourceText: StateFlow<String> = _pageSourceText.asStateFlow()

    private val _pageSourceUrl = MutableStateFlow("")
    val pageSourceUrl: StateFlow<String> = _pageSourceUrl.asStateFlow()

    private val _isLoadingPageSource = MutableStateFlow(false)
    val isLoadingPageSource: StateFlow<Boolean> = _isLoadingPageSource.asStateFlow()

    fun viewPageSourceForActiveTab() {
        val tab = tabsController.activeTab ?: return
        val wv = webViewPool.getExisting(tab.id)
        if (wv == null || tab.url.isBlank()) {
            emitMessage("Open a webpage first to view its source.")
            return
        }
        _pageSourceUrl.value = tab.url
        _pageSourceText.value = ""
        _isLoadingPageSource.value = true
        _secondaryScreen.value = SecondaryScreen.VIEW_SOURCE
        wv.evaluateJavascript("document.documentElement ? document.documentElement.outerHTML : ''") { raw ->
            val decoded = runCatching {
                org.json.JSONTokener(raw).nextValue() as? String
            }.getOrNull().orEmpty()
            val maxChars = 500_000
            _pageSourceText.value = if (decoded.length > maxChars) {
                decoded.take(maxChars) + "\n\n<!-- Truncated at 500 KB -->"
            } else {
                decoded
            }
            _isLoadingPageSource.value = false
        }
    }

    fun copyPageSource() {
        val source = _pageSourceText.value
        if (source.isNotEmpty()) {
            vaultController.copyPlainText("Page source", source.take(250_000), toastMessage = "Page source copied.")
        }
    }

    fun setHttpsOnlyMode(v: Boolean) = viewModelScope.launch { prefsRepo.setHttpsOnlyMode(v) }
    fun setSendGpcAndDnt(v: Boolean) = viewModelScope.launch { prefsRepo.setSendGpcAndDnt(v) }

    fun setSiteOverride(domain: String, override: SitePrivacyOverride) {
        viewModelScope.launch {
            prefsRepo.setSiteOverride(domain, override)
            val active = tabsController.activeTab
            if (active != null && active.domain.equals(domain.removePrefix("www."), ignoreCase = true)) {
                webViewPool.getExisting(active.id)?.let { wv ->
                    val updatedPrefs = preferences.value.copy(
                        siteOverridesJson = SiteOverrideStore.withOverride(
                            preferences.value.siteOverridesJson,
                            domain,
                            override
                        )
                    )
                    PrivacyManager.applyToWebView(
                        wv,
                        updatedPrefs,
                        active.desktopMode,
                        active.isIncognito,
                        siteOverride = if (override.isEmpty) null else override
                    )
                    wv.reload()
                }
            }
            emitMessage(if (override.isEmpty) "Reset site settings for $domain." else "Saved site settings for $domain.")
        }
    }

    fun removeSiteOverride(domain: String) {
        viewModelScope.launch {
            prefsRepo.removeSiteOverride(domain)
            val active = tabsController.activeTab
            if (active != null && active.domain.equals(domain.removePrefix("www."), ignoreCase = true)) {
                webViewPool.getExisting(active.id)?.let { wv ->
                    val updatedPrefs = preferences.value.copy(
                        siteOverridesJson = SiteOverrideStore.withoutOverride(
                            preferences.value.siteOverridesJson,
                            domain
                        )
                    )
                    PrivacyManager.applyToWebView(wv, updatedPrefs, active.desktopMode, active.isIncognito, siteOverride = null)
                    wv.reload()
                }
            }
            emitMessage("Removed site override for $domain.")
        }
    }

    fun setConfirmBeforeExit(v: Boolean) = viewModelScope.launch { prefsRepo.setConfirmBeforeExit(v) }
    fun setClearTabsOnExit(v: Boolean) = viewModelScope.launch { prefsRepo.setClearTabsOnExit(v) }
    fun setClearCrashLogsOnExit(v: Boolean) = viewModelScope.launch { prefsRepo.setClearCrashLogsOnExit(v) }

    // Lifecycle
    fun onAppBackgrounded() {
        vaultController.lockMemory()
        vaultController.clearCsvPreview()
    }

    fun detachWebViewActivityContexts() = tabsController.detachActivityContexts()

    fun trimWebViewMemory() = tabsController.trimMemory()

    override fun onCleared() {
        super.onCleared()
        downloadsController.stopPolling()
        translationController.cancelAll()
        vaultController.clear()
        tabsController.destroyAll()
    }
}
