package com.example

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.webkit.WebView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.browser.BrowserTabState
import com.example.browser.BrowserWebViewPool
import com.example.browser.PendingDownloadPrompt
import com.example.browser.SearchHandler
import com.example.browser.TabManager
import com.example.data.BookmarkEntity
import com.example.data.BrowserPreferences
import com.example.data.DownloadEntity
import com.example.data.DownloadKind
import com.example.data.HistoryEntity
import com.example.data.SearchHistoryEntity
import com.example.data.ThemeMode
import com.example.diagnostics.CrashLogEntry
import com.example.diagnostics.CrashLogManager
import com.example.downloads.DetectedVideo
import com.example.downloads.VideoInspectResult
import com.example.passwords.ChromeCsvImporter
import com.example.passwords.ChromeImportSummary
import com.example.passwords.DuplicateAction
import com.example.passwords.ParsedChromeCredential
import com.example.passwords.PasswordMeta
import com.example.privacy.PrivacyManager
import com.example.translation.PageTranslator
import com.example.translation.ReaderArticle
import com.example.translation.TranslationUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class PrimaryDestination(val label: String) {
    HOME("Home"),
    BROWSE("Browse"),
    TABS("Tabs"),
    DOWNLOADS("Downloads"),
    MORE("More")
}

enum class SecondaryScreen {
    NONE,
    READING_MODE,
    PASSWORD_VAULT,
    BOOKMARKS,
    HISTORY,
    PRIVACY,
    SETTINGS,
    VIDEO_DOWNLOADER,
    CRASH_LOGS,
    ABOUT
}

enum class SettingsCategory(val title: String, val subtitle: String) {
    APPEARANCE("Appearance", "Theme, wordmark, and visual tone"),
    SEARCH("Search", "Google Search and address bar behavior"),
    PRIVACY("Privacy", "Trackers, third-party cookies, Safe Browsing"),
    TRANSLATION("Translation", "On-device ML Kit models and auto-translate"),
    PASSWORDS("Password Manager", "Biometrics, clipboard timer, autofill"),
    DOWNLOADS("Downloads", "Confirmation and video media detection"),
    BROWSING("Browsing", "Desktop mode, tab restoration, JavaScript"),
    ABOUT("About", "Engine info, limitations, and release notes")
}

sealed interface VaultEvent {
    data class Toast(val message: String) : VaultEvent
}

class BrowserViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as BrowserApplication
    val prefsRepo = app.preferencesRepository
    val browserRepo = app.browserRepository
    val passwordRepo = app.passwordRepository
    val trackerBlocker = app.trackerBlocker
    val translationManager = app.translationManager
    val fileDownloadManager = app.fileDownloadManager
    val videoDownloadManager = app.videoDownloadManager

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

    val tabManager = TabManager(
        onTabsChanged = { entities ->
            if (preferences.value.restoreTabsOnStartup) {
                viewModelScope.launch(Dispatchers.IO) {
                    browserRepo.saveTabs(entities)
                }
            }
        },
        onTabClosed = { tabId ->
            webViewPool.discard(tabId)
        }
    )

    val tabs: StateFlow<List<BrowserTabState>> = tabManager.tabs
    val activeTabId: StateFlow<String> = tabManager.activeTabId

    private val _currentDestination = MutableStateFlow(PrimaryDestination.HOME)
    val currentDestination: StateFlow<PrimaryDestination> = _currentDestination.asStateFlow()

    private val _secondaryScreen = MutableStateFlow(SecondaryScreen.NONE)
    val secondaryScreen: StateFlow<SecondaryScreen> = _secondaryScreen.asStateFlow()

    private val _selectedSettingsCategory = MutableStateFlow<SettingsCategory?>(null)
    val selectedSettingsCategory: StateFlow<SettingsCategory?> = _selectedSettingsCategory.asStateFlow()

    private val _pendingDownloadPrompt = MutableStateFlow<PendingDownloadPrompt?>(null)
    val pendingDownloadPrompt: StateFlow<PendingDownloadPrompt?> = _pendingDownloadPrompt.asStateFlow()

    private val _showDetectedVideosSheet = MutableStateFlow(false)
    val showDetectedVideosSheet: StateFlow<Boolean> = _showDetectedVideosSheet.asStateFlow()

    private val _readerArticle = MutableStateFlow<ReaderArticle?>(null)
    val readerArticle: StateFlow<ReaderArticle?> = _readerArticle.asStateFlow()

    private val _readerTranslated = MutableStateFlow<ReaderArticle?>(null)
    val readerTranslated: StateFlow<ReaderArticle?> = _readerTranslated.asStateFlow()

    private val _readerShowingTranslated = MutableStateFlow(false)
    val readerShowingTranslated: StateFlow<Boolean> = _readerShowingTranslated.asStateFlow()

    private val _readerLanguageTag = MutableStateFlow<String?>(null)
    val readerLanguageTag: StateFlow<String?> = _readerLanguageTag.asStateFlow()

    private val _isLoadingReader = MutableStateFlow(false)
    val isLoadingReader: StateFlow<Boolean> = _isLoadingReader.asStateFlow()

    private val _downloadedModels = MutableStateFlow<Set<String>>(emptySet())
    val downloadedModels: StateFlow<Set<String>> = _downloadedModels.asStateFlow()

    // Password reveal state — cleared strictly when app backgrounds or dialog closes.
    private val _revealedCredentialId = MutableStateFlow<Long?>(null)
    val revealedCredentialId: StateFlow<Long?> = _revealedCredentialId.asStateFlow()

    private val _revealedPasswordText = MutableStateFlow<String?>(null)
    val revealedPasswordText: StateFlow<String?> = _revealedPasswordText.asStateFlow()

    // Chrome CSV Import preview state
    private val _csvPreviewItems = MutableStateFlow<List<ParsedChromeCredential>>(emptyList())
    val csvPreviewItems: StateFlow<List<ParsedChromeCredential>> = _csvPreviewItems.asStateFlow()

    private val _videoInspectState = MutableStateFlow<VideoInspectResult?>(null)
    val videoInspectState: StateFlow<VideoInspectResult?> = _videoInspectState.asStateFlow()

    private val _isInspectingVideo = MutableStateFlow(false)
    val isInspectingVideo: StateFlow<Boolean> = _isInspectingVideo.asStateFlow()

    private val _pendingVaultPrefill = MutableStateFlow<Pair<String, String>?>(null)
    val pendingVaultPrefill: StateFlow<Pair<String, String>?> = _pendingVaultPrefill.asStateFlow()

    private val _crashLogs = MutableStateFlow<List<CrashLogEntry>>(emptyList())
    val crashLogs: StateFlow<List<CrashLogEntry>> = _crashLogs.asStateFlow()

    private val _events = MutableSharedFlow<VaultEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<VaultEvent> = _events.asSharedFlow()

    private var clipboardClearJob: Job? = null
    private var downloadPollJob: Job? = null
    private val autoTranslateAttemptedUrls = mutableSetOf<String>()
    private var activeTranslationJob: Job? = null

    init {
        PrivacyManager.applyGlobalWebViewPolicy(preferences.value)
        viewModelScope.launch {
            browserRepo.seedDefaultFavoritesIfEmpty()
            if (preferences.value.restoreTabsOnStartup) {
                val saved = withContext(Dispatchers.IO) { browserRepo.loadSavedTabs() }
                if (saved.isNotEmpty()) {
                    tabManager.restoreTabs(saved)
                }
            }
            refreshDownloadedModels()
            refreshCrashLogs()
        }
        startDownloadPolling()
    }

    private fun startDownloadPolling() {
        downloadPollJob?.cancel()
        downloadPollJob = viewModelScope.launch {
            while (isActive) {
                withContext(Dispatchers.IO) {
                    fileDownloadManager.refreshActiveDownloads()
                }
                delay(1500L)
            }
        }
    }

    fun emitMessage(message: String) {
        _events.tryEmit(VaultEvent.Toast(message))
    }

    // Navigation
    fun navigatePrimary(destination: PrimaryDestination) {
        _secondaryScreen.value = SecondaryScreen.NONE
        _selectedSettingsCategory.value = null
        _currentDestination.value = destination
        if (destination == PrimaryDestination.DOWNLOADS) {
            viewModelScope.launch(Dispatchers.IO) { fileDownloadManager.refreshActiveDownloads() }
        }
    }

    fun openSecondary(screen: SecondaryScreen) {
        _selectedSettingsCategory.value = null
        _secondaryScreen.value = screen
        if (screen == SecondaryScreen.READING_MODE) {
            extractArticleForActiveTab()
        } else if (screen == SecondaryScreen.CRASH_LOGS) {
            refreshCrashLogs()
        }
    }

    fun openVaultWithPrefill(name: String, url: String) {
        _pendingVaultPrefill.value = name.trim() to url.trim()
        openSecondary(SecondaryScreen.PASSWORD_VAULT)
    }

    fun consumeVaultPrefill() {
        _pendingVaultPrefill.value = null
    }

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
                lockVaultMemory()
            }
            _secondaryScreen.value = SecondaryScreen.NONE
            return true
        }
        if (_currentDestination.value == PrimaryDestination.BROWSE) {
            val activeId = activeTabId.value
            val wv = webViewPool.getExisting(activeId)
            if (wv != null && wv.canGoBack()) {
                wv.goBack()
                return true
            }
            _currentDestination.value = PrimaryDestination.HOME
            return true
        }
        if (_currentDestination.value != PrimaryDestination.HOME) {
            _currentDestination.value = PrimaryDestination.HOME
            return true
        }
        return false
    }

    // Omnibox & Browsing
    fun submitInput(rawInput: String, openInNewTab: Boolean = false) {
        val trimmed = rawInput.trim()
        if (SearchHandler.isExternalScheme(trimmed)) {
            onExternalUrl(Uri.parse(trimmed))
            return
        }
        val url = SearchHandler.resolveInputToUrl(trimmed)
        if (url == null) {
            emitMessage("Blocked unsupported or invalid address.")
            return
        }
        if (!SearchHandler.isLikelyUrl(rawInput)) {
            viewModelScope.launch(Dispatchers.IO) {
                browserRepo.recordSearch(rawInput)
            }
        }
        if (openInNewTab) {
            tabManager.createTab(url = url, desktopMode = preferences.value.desktopModeDefault)
        } else {
            val currentId = activeTabId.value
            autoTranslateAttemptedUrls.remove("$currentId:$url")
            tabManager.updateTab(currentId, persistAfter = true) {
                it.copy(
                    url = url,
                    domain = SearchHandler.extractDomain(url),
                    title = SearchHandler.extractDomain(url),
                    errorMessage = null,
                    isSslError = false,
                    blockedTrackerCount = 0,
                    detectedVideos = emptyList(),
                    translationState = TranslationUiState.Idle
                )
            }
            webViewPool.getExisting(currentId)?.loadUrl(url)
        }
        _secondaryScreen.value = SecondaryScreen.NONE
        _currentDestination.value = PrimaryDestination.BROWSE
    }

    fun openUrlFromShortcut(url: String) {
        submitInput(url, openInNewTab = false)
    }

    fun createNewTab(openHome: Boolean = true) {
        tabManager.createTab(desktopMode = preferences.value.desktopModeDefault)
        _secondaryScreen.value = SecondaryScreen.NONE
        _currentDestination.value = if (openHome) PrimaryDestination.HOME else PrimaryDestination.BROWSE
    }

    fun selectTab(tabId: String) {
        tabManager.selectTab(tabId)
        val tab = tabManager.activeTab
        _secondaryScreen.value = SecondaryScreen.NONE
        _currentDestination.value = if (tab?.isBlank == true) PrimaryDestination.HOME else PrimaryDestination.BROWSE
    }

    fun closeTab(tabId: String) = tabManager.closeTab(tabId)

    fun closeAllTabs() = tabManager.closeAllTabs()

    fun goBack() {
        webViewPool.getExisting(activeTabId.value)?.let { if (it.canGoBack()) it.goBack() }
    }

    fun goForward() {
        webViewPool.getExisting(activeTabId.value)?.let { if (it.canGoForward()) it.goForward() }
    }

    fun reload() {
        val tab = tabManager.activeTab ?: return
        autoTranslateAttemptedUrls.remove("${tab.id}:${tab.url}")
        tabManager.updateTab(tab.id) { it.copy(errorMessage = null, isSslError = false, blockedTrackerCount = 0) }
        webViewPool.getExisting(tab.id)?.reload() ?: run {
            if (tab.url.isNotBlank()) submitInput(tab.url)
        }
    }

    fun toggleDesktopMode() {
        val tab = tabManager.activeTab ?: return
        val next = !tab.desktopMode
        tabManager.updateTab(tab.id, persistAfter = true) { it.copy(desktopMode = next) }
        webViewPool.getExisting(tab.id)?.let { wv ->
            PrivacyManager.applyUserAgent(wv.settings, next)
            wv.reload()
        }
        emitMessage(if (next) "Desktop site enabled" else "Mobile site enabled")
    }

    // WebView Callbacks
    fun onPageStarted(tabId: String, url: String) {
        tabManager.updateTab(tabId) {
            it.copy(
                url = url,
                domain = SearchHandler.extractDomain(url),
                isLoading = true,
                progress = 8,
                errorMessage = null,
                isSslError = false,
                detectedVideos = if (it.domain != SearchHandler.extractDomain(url)) emptyList() else it.detectedVideos,
                translationState = TranslationUiState.Idle
            )
        }
    }

    fun onPageFinished(tabId: String, url: String, title: String, canBack: Boolean, canForward: Boolean) {
        val domain = SearchHandler.extractDomain(url)
        val cleanTitle = title.ifBlank { domain }
        tabManager.updateTab(tabId, persistAfter = true) {
            it.copy(
                url = url,
                domain = domain,
                title = cleanTitle,
                isLoading = false,
                progress = 100,
                canGoBack = canBack,
                canGoForward = canForward
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            browserRepo.recordHistory(cleanTitle, url)
        }
        // Trigger automatic on-device translation check once per page load
        if (preferences.value.autoTranslateEnabled) {
            val key = "$tabId:$url"
            if (autoTranslateAttemptedUrls.add(key)) {
                triggerTranslationExtraction(tabId)
            }
        }
    }

    fun onProgressChanged(tabId: String, progress: Int) {
        tabManager.updateTab(tabId) {
            it.copy(progress = progress, isLoading = progress < 100)
        }
    }

    fun onTitleChanged(tabId: String, title: String) {
        tabManager.updateTab(tabId) { it.copy(title = title) }
    }

    fun onHistoryUpdated(tabId: String, url: String, canBack: Boolean, canForward: Boolean) {
        tabManager.updateTab(tabId) {
            it.copy(
                url = url,
                domain = SearchHandler.extractDomain(url),
                canGoBack = canBack,
                canGoForward = canForward
            )
        }
    }

    fun onFaviconChanged(tabId: String, icon: Bitmap?) {
        if (icon != null) {
            tabManager.updateTab(tabId) { it.copy(favicon = icon) }
        }
    }

    fun onTrackerBlocked(tabId: String) = tabManager.incrementBlockedTracker(tabId)

    fun onVideoDetected(tabId: String, video: DetectedVideo) = tabManager.addDetectedVideo(tabId, video)

    fun onPageError(tabId: String, message: String, isSsl: Boolean) {
        tabManager.updateTab(tabId) {
            it.copy(isLoading = false, errorMessage = message, isSslError = isSsl)
        }
    }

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

    // Local Crash Logs
    fun refreshCrashLogs() {
        viewModelScope.launch(Dispatchers.IO) {
            _crashLogs.value = CrashLogManager.listLogs(app)
        }
    }

    fun copyCrashLog(entry: CrashLogEntry) {
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Zen Browser crash log", entry.fullReport))
        emitMessage("Crash log copied to clipboard.")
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

    // Translation
    fun triggerTranslationExtraction(tabId: String = activeTabId.value) {
        val wv = webViewPool.getExisting(tabId) ?: return
        tabManager.updateTab(tabId) { it.copy(translationState = TranslationUiState.Detecting) }
        wv.evaluateJavascript(PageTranslator.EXTRACT_TEXT_NODES_JS, null)
    }

    fun handleTranslationTextBatch(tabId: String, originUrl: String, jsonPayload: String) {
        activeTranslationJob?.cancel()
        activeTranslationJob = viewModelScope.launch {
            val (sample, items) = withContext(Dispatchers.Default) {
                runCatching { PageTranslator.parseTextBatch(jsonPayload) }.getOrDefault("" to emptyList())
            }
            if (items.isEmpty()) {
                tabManager.updateTab(tabId) { it.copy(translationState = TranslationUiState.Idle) }
                return@launch
            }
            val detected = translationManager.detectLanguage(sample)
            if (detected == null) {
                tabManager.updateTab(tabId) { it.copy(translationState = TranslationUiState.Idle) }
                return@launch
            }
            if (translationManager.isEnglish(detected)) {
                tabManager.updateTab(tabId) { it.copy(translationState = TranslationUiState.AlreadyEnglish(detected)) }
                return@launch
            }
            val mlKitCode = translationManager.toTranslateLanguage(detected)
            val langName = translationManager.displayLanguageName(detected)
            if (mlKitCode == null) {
                tabManager.updateTab(tabId) { it.copy(translationState = TranslationUiState.Unsupported(langName)) }
                return@launch
            }

            tabManager.updateTab(tabId) {
                it.copy(translationState = TranslationUiState.DownloadingModel(mlKitCode, langName))
            }
            val translatorResult = translationManager.ensureModelDownloaded(
                sourceLanguageCode = mlKitCode,
                wifiOnly = preferences.value.wifiOnlyTranslationModels
            )
            refreshDownloadedModels()

            val translator = translatorResult.getOrElse { err ->
                tabManager.updateTab(tabId) {
                    it.copy(translationState = TranslationUiState.Error(err.message ?: "Could not download $langName model."))
                }
                return@launch
            }

            tabManager.updateTab(tabId) {
                it.copy(translationState = TranslationUiState.Translating(mlKitCode, langName))
            }
            val translatedTexts = translationManager.translateBatch(translator, items.map { it.second })
            val pairs = items.mapIndexed { idx, pair -> pair.first to translatedTexts[idx] }
            val applyJs = PageTranslator.buildApplyTranslationsJs(pairs)

            withContext(Dispatchers.Main) {
                val wv = webViewPool.getExisting(tabId)
                if (wv != null && SearchHandler.isExactOriginMatch(wv.url, originUrl)) {
                    wv.evaluateJavascript(applyJs, null)
                    wv.evaluateJavascript(PageTranslator.OBSERVE_DYNAMIC_CONTENT_JS, null)
                    tabManager.updateTab(tabId) {
                        it.copy(
                            translationState = TranslationUiState.Translated(
                                sourceLanguageCode = mlKitCode,
                                sourceLanguageName = langName,
                                translatedBlocks = pairs.size
                            )
                        )
                    }
                }
            }
        }
    }

    fun viewOriginalPage(tabId: String = activeTabId.value) {
        val tab = tabs.value.firstOrNull { it.id == tabId } ?: return
        val currentState = tab.translationState
        val code = if (currentState is TranslationUiState.Translated) currentState.sourceLanguageCode else ""
        val name = if (currentState is TranslationUiState.Translated) currentState.sourceLanguageName else "Original"
        webViewPool.getExisting(tabId)?.let { wv ->
            wv.evaluateJavascript(PageTranslator.DISABLE_DYNAMIC_OBSERVER_JS, null)
            wv.evaluateJavascript(PageTranslator.RESTORE_ORIGINAL_JS, null)
        }
        tabManager.updateTab(tabId) {
            it.copy(translationState = TranslationUiState.ShowingOriginal(code, name))
        }
    }

    fun refreshDownloadedModels() {
        viewModelScope.launch {
            _downloadedModels.value = translationManager.getDownloadedLanguageCodes()
        }
    }

    fun deleteTranslationModel(code: String) {
        viewModelScope.launch {
            val ok = translationManager.deleteModel(code)
            refreshDownloadedModels()
            emitMessage(if (ok) "Removed language model." else "Could not remove model.")
        }
    }

    // Reading Mode
    fun extractArticleForActiveTab() {
        val tab = tabManager.activeTab ?: return
        val wv = webViewPool.getExisting(tab.id)
        if (wv == null || tab.url.isBlank()) {
            _readerArticle.value = null
            _isLoadingReader.value = false
            return
        }
        _isLoadingReader.value = true
        _readerTranslated.value = null
        _readerShowingTranslated.value = false
        _readerLanguageTag.value = null
        wv.evaluateJavascript(PageTranslator.EXTRACT_ARTICLE_JS, null)
    }

    fun handleExtractedArticle(originUrl: String, jsonPayload: String) {
        viewModelScope.launch {
            val article = withContext(Dispatchers.Default) {
                PageTranslator.parseArticle(originUrl, jsonPayload)
            }
            _readerArticle.value = article
            _isLoadingReader.value = false
            if (article != null && article.paragraphs.isNotEmpty()) {
                val sample = (listOf(article.title) + article.paragraphs.take(6).map { it.text }).joinToString(" ")
                val tag = translationManager.detectLanguage(sample)
                _readerLanguageTag.value = tag
                if (preferences.value.autoTranslateEnabled && tag != null && !translationManager.isEnglish(tag)) {
                    translateReaderArticle(article, tag)
                }
            }
        }
    }

    private suspend fun translateReaderArticle(article: ReaderArticle, languageTag: String) {
        val mlCode = translationManager.toTranslateLanguage(languageTag) ?: return
        val translator = translationManager.ensureModelDownloaded(
            mlCode,
            preferences.value.wifiOnlyTranslationModels
        ).getOrNull() ?: return
        val translatedTitle = translationManager.translateBatch(translator, listOf(article.title)).firstOrNull() ?: article.title
        val translatedTexts = translationManager.translateBatch(translator, article.paragraphs.map { it.text })
        _readerTranslated.value = article.copy(
            title = translatedTitle,
            paragraphs = article.paragraphs.mapIndexed { idx, block -> block.copy(text = translatedTexts[idx]) }
        )
        _readerShowingTranslated.value = true
    }

    fun toggleReaderTranslation() {
        val article = _readerArticle.value ?: return
        if (_readerTranslated.value != null) {
            _readerShowingTranslated.value = !_readerShowingTranslated.value
        } else {
            viewModelScope.launch {
                val sample = (listOf(article.title) + article.paragraphs.take(6).map { it.text }).joinToString(" ")
                val tag = _readerLanguageTag.value ?: translationManager.detectLanguage(sample)
                if (tag != null && !translationManager.isEnglish(tag)) {
                    emitMessage("Translating article on device…")
                    translateReaderArticle(article, tag)
                } else {
                    emitMessage("Article is already in English.")
                }
            }
        }
    }

    // Bookmarks & History
    fun toggleBookmarkForActiveTab() {
        val tab = tabManager.activeTab ?: return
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

    // Downloads & Video Downloader
    fun onDownloadRequest(prompt: PendingDownloadPrompt) {
        if (preferences.value.askBeforeDownload) {
            _pendingDownloadPrompt.value = prompt
        } else {
            confirmPendingDownload(prompt)
        }
    }

    fun dismissDownloadPrompt() {
        _pendingDownloadPrompt.value = null
    }

    fun confirmPendingDownload(prompt: PendingDownloadPrompt) {
        _pendingDownloadPrompt.value = null
        viewModelScope.launch {
            val res = fileDownloadManager.enqueueDownload(
                url = prompt.url,
                mimeType = prompt.mimeType,
                contentDisposition = prompt.contentDisposition,
                kind = DownloadKind.FILE,
                userAgent = prompt.userAgent
            )
            emitMessage(
                res.fold(
                    onSuccess = { "Started downloading ${it.filename}" },
                    onFailure = { it.message ?: "Download failed." }
                )
            )
        }
    }

    fun setShowDetectedVideosSheet(show: Boolean) {
        _showDetectedVideosSheet.value = show
    }

    fun downloadVideo(video: DetectedVideo) {
        viewModelScope.launch {
            val res = videoDownloadManager.startVideoDownload(video)
            emitMessage(
                res.fold(
                    onSuccess = { "Downloading video ${it.filename}" },
                    onFailure = { it.message ?: "Video download failed." }
                )
            )
        }
    }

    fun inspectManualVideoUrl(rawUrl: String) {
        viewModelScope.launch {
            _isInspectingVideo.value = true
            _videoInspectState.value = videoDownloadManager.inspectVideoUrl(rawUrl)
            _isInspectingVideo.value = false
        }
    }

    fun clearVideoInspect() {
        _videoInspectState.value = null
    }

    fun openDownloadFile(item: DownloadEntity) {
        if (!fileDownloadManager.openDownloadedFile(item)) {
            emitMessage("No app available to open this file.")
        }
    }

    fun shareDownloadFile(item: DownloadEntity) {
        if (!fileDownloadManager.shareDownloadedFile(item)) {
            emitMessage("No app available to share this file.")
        }
    }

    fun retryDownload(item: DownloadEntity) {
        viewModelScope.launch {
            val kind = runCatching { DownloadKind.valueOf(item.kind) }.getOrDefault(DownloadKind.FILE)
            val res = fileDownloadManager.enqueueDownload(
                url = item.url,
                suggestedFilename = item.filename,
                mimeType = item.mimeType.takeIf { it.isNotBlank() },
                kind = kind
            )
            emitMessage(
                res.fold(
                    onSuccess = {
                        withContext(Dispatchers.IO) { fileDownloadManager.removeRecord(item) }
                        "Retrying ${it.filename}"
                    },
                    onFailure = { it.message ?: "Retry failed." }
                )
            )
        }
    }

    fun removeDownloadRecord(item: DownloadEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            fileDownloadManager.removeRecord(item)
        }
    }

    // Password Vault & Security
    fun lockVaultMemory() {
        _revealedCredentialId.value = null
        _revealedPasswordText.value = null
    }

    fun onAppBackgrounded() {
        // Strict auto-lock whenever app leaves foreground.
        lockVaultMemory()
        clearCsvPreview()
    }

    fun revealCredentialAfterAuth(id: Long) {
        viewModelScope.launch {
            val plain = withContext(Dispatchers.IO) { passwordRepo.decryptPasswordById(id) }
            if (plain != null) {
                _revealedCredentialId.value = id
                _revealedPasswordText.value = plain
            } else {
                emitMessage("Could not decrypt credential.")
            }
        }
    }

    fun copyPasswordAfterAuth(id: Long, label: String) {
        viewModelScope.launch {
            val plain = withContext(Dispatchers.IO) { passwordRepo.decryptPasswordById(id) }
            if (plain == null) {
                emitMessage("Could not decrypt password.")
                return@launch
            }
            copySensitiveText(label, plain)
        }
    }

    fun autofillActiveTabAfterAuth(meta: PasswordMeta) {
        viewModelScope.launch {
            val activeTab = tabManager.activeTab ?: return@launch
            if (!SearchHandler.isExactOriginMatch(activeTab.url, meta.origin)) {
                emitMessage("Blocked autofill: page origin does not match saved site.")
                return@launch
            }
            val plain = withContext(Dispatchers.IO) { passwordRepo.decryptPasswordById(meta.id) }
            if (plain == null) {
                emitMessage("Could not decrypt credential.")
                return@launch
            }
            val wv = webViewPool.getExisting(activeTab.id) ?: return@launch
            BrowserWebViewPool.fillCredentialsSafely(wv, meta.origin, meta.username, plain)
            emitMessage("Filled login for ${meta.username}")
        }
    }

    fun copyPlainText(label: String, text: String) {
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        emitMessage("Link copied to clipboard.")
    }

    fun copySensitiveText(label: String, secret: String) {
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(label, secret)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        clipboard.setPrimaryClip(clip)

        val clearSec = preferences.value.autoClearClipboardSeconds
        if (clearSec > 0) {
            clipboardClearJob?.cancel()
            clipboardClearJob = viewModelScope.launch {
                delay(clearSec * 1000L)
                // Only clear if the clipboard still holds the secret we copied.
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
            emitMessage("Copied. Auto-clearing clipboard in ${clearSec}s.")
        } else {
            emitMessage("Copied to clipboard.")
        }
    }

    fun saveCredential(id: Long, name: String, url: String, username: String, password: String, notes: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                if (id > 0L && password.isEmpty()) {
                    passwordRepo.updateCredentialMetadata(id, name, url, username, notes)
                } else {
                    passwordRepo.saveCredential(id, name, url, username, password, notes)
                }
            }
            emitMessage(
                res.fold(
                    onSuccess = { if (id == 0L) "Credential encrypted & saved." else "Credential updated." },
                    onFailure = { it.message ?: "Could not save credential." }
                )
            )
        }
    }

    fun deleteCredential(id: Long) {
        if (_revealedCredentialId.value == id) lockVaultMemory()
        viewModelScope.launch(Dispatchers.IO) {
            passwordRepo.deleteById(id)
            emitMessage("Credential removed.")
        }
    }

    suspend fun findMatchingCredentialsForActiveTab(): List<PasswordMeta> {
        val url = tabManager.activeTab?.url.orEmpty()
        if (url.isBlank()) return emptyList()
        return withContext(Dispatchers.IO) { passwordRepo.findMatchesForUrl(url) }
    }

    // Chrome CSV Import
    fun loadChromeCsvFromUri(uri: Uri) {
        viewModelScope.launch {
            val csvText = withContext(Dispatchers.IO) {
                runCatching {
                    val maxBytes = 10 * 1024 * 1024 // 10 MB safety limit
                    app.contentResolver.openInputStream(uri)?.use { stream ->
                        val buffer = ByteArray(8192)
                        val out = java.io.ByteArrayOutputStream()
                        var total = 0
                        while (true) {
                            val read = stream.read(buffer)
                            if (read <= 0) break
                            total += read
                            if (total > maxBytes) {
                                throw IllegalArgumentException("CSV file is too large (max 10 MB).")
                            }
                            out.write(buffer, 0, read)
                        }
                        out.toString(Charsets.UTF_8.name())
                    }
                }.getOrElse { err ->
                    emitMessage(err.message ?: "Could not read selected CSV file.")
                    return@withContext null
                }
            }
            if (csvText.isNullOrBlank()) {
                return@launch
            }
            val existing = withContext(Dispatchers.IO) {
                passwordRepo.getAllSnapshot().associate { (it.origin to it.username) to it.id }
            }
            val parsed = ChromeCsvImporter.parseCsv(csvText, existing)
            parsed.fold(
                onSuccess = { items ->
                    if (items.isEmpty()) {
                        emitMessage("No valid password entries found in CSV.")
                    } else {
                        _csvPreviewItems.value = items
                    }
                },
                onFailure = { emitMessage(it.message ?: "Invalid CSV file.") }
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

    fun commitCsvImport(onDone: (ChromeImportSummary) -> Unit = {}) {
        val items = _csvPreviewItems.value
        if (items.isEmpty()) return
        viewModelScope.launch {
            val summary = withContext(Dispatchers.IO) {
                ChromeCsvImporter.commitImport(items, passwordRepo)
            }
            _csvPreviewItems.value = emptyList()
            emitMessage(
                "Imported ${summary.importedCount}, replaced ${summary.replacedCount}, skipped ${summary.skippedCount}. Delete your exported CSV file now."
            )
            onDone(summary)
        }
    }

    fun clearCsvPreview() {
        _csvPreviewItems.value.forEach { it.wipe() }
        _csvPreviewItems.value = emptyList()
    }

    // Encrypted Backup Export / Import
    fun exportEncryptedBackupToUri(uri: Uri, passphrase: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                passwordRepo.exportEncryptedBackup(passphrase.toCharArray())
            }
            res.fold(
                onSuccess = { envelope ->
                    val written = withContext(Dispatchers.IO) {
                        runCatching {
                            app.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                                it.write(envelope)
                            }
                        }.isSuccess
                    }
                    emitMessage(if (written) "Encrypted backup saved." else "Could not write backup file.")
                },
                onFailure = { emitMessage(it.message ?: "Export failed.") }
            )
        }
    }

    fun importEncryptedBackupFromUri(uri: Uri, passphrase: String) {
        viewModelScope.launch {
            val envelope = withContext(Dispatchers.IO) {
                runCatching {
                    app.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
            }
            if (envelope.isNullOrBlank()) {
                emitMessage("Could not read backup file.")
                return@launch
            }
            val res = withContext(Dispatchers.IO) {
                passwordRepo.importEncryptedBackup(envelope, passphrase.toCharArray())
            }
            emitMessage(
                res.fold(
                    onSuccess = { "Restored $it encrypted credentials." },
                    onFailure = { "Invalid passphrase or corrupted backup." }
                )
            )
        }
    }

    // Preferences Setters
    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { prefsRepo.setThemeMode(mode) }
    fun setWordmark(wordmark: String) = viewModelScope.launch { prefsRepo.setWordmark(wordmark) }
    fun setTrackerBlocking(v: Boolean) = viewModelScope.launch { prefsRepo.setTrackerBlocking(v) }
    fun setBlockThirdPartyCookies(v: Boolean) = viewModelScope.launch { prefsRepo.setBlockThirdPartyCookies(v) }
    fun setSafeBrowsing(v: Boolean) = viewModelScope.launch { prefsRepo.setSafeBrowsing(v) }
    fun setAutoTranslate(v: Boolean) = viewModelScope.launch { prefsRepo.setAutoTranslate(v) }
    fun setWifiOnlyModels(v: Boolean) = viewModelScope.launch { prefsRepo.setWifiOnlyModels(v) }
    fun setDesktopModeDefault(v: Boolean) = viewModelScope.launch { prefsRepo.setDesktopModeDefault(v) }
    fun setReadingFontSize(v: Float) = viewModelScope.launch { prefsRepo.setReadingFontSize(v) }
    fun setReadingLineHeight(v: Float) = viewModelScope.launch { prefsRepo.setReadingLineHeight(v) }
    fun setReadingWarmPaper(v: Boolean) = viewModelScope.launch { prefsRepo.setReadingWarmPaper(v) }
    fun setAllowDeviceCredentialFallback(v: Boolean) = viewModelScope.launch { prefsRepo.setAllowDeviceCredentialFallback(v) }
    fun setAutoClearClipboardSeconds(v: Int) = viewModelScope.launch { prefsRepo.setAutoClearClipboardSeconds(v) }
    fun setAskBeforeDownload(v: Boolean) = viewModelScope.launch { prefsRepo.setAskBeforeDownload(v) }
    fun setVideoDetection(v: Boolean) = viewModelScope.launch { prefsRepo.setVideoDetection(v) }
    fun setRestoreTabs(v: Boolean) = viewModelScope.launch { prefsRepo.setRestoreTabs(v) }
    fun setJavascriptEnabled(v: Boolean) = viewModelScope.launch { prefsRepo.setJavascriptEnabled(v) }

    fun trimWebViewMemory() = webViewPool.trimMemory()

    override fun onCleared() {
        super.onCleared()
        downloadPollJob?.cancel()
        clipboardClearJob?.cancel()
        activeTranslationJob?.cancel()
        lockVaultMemory()
        clearCsvPreview()
        webViewPool.destroyAll()
    }
}
