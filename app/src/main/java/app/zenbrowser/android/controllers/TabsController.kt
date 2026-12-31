package app.zenbrowser.android.controllers

import android.content.Context
import android.graphics.Bitmap
import app.zenbrowser.android.SearchEngine
import app.zenbrowser.android.browser.BrowserTabState
import app.zenbrowser.android.browser.BrowserWebViewPool
import app.zenbrowser.android.browser.SearchHandler
import app.zenbrowser.android.browser.TabManager
import app.zenbrowser.android.data.BrowserPreferences
import app.zenbrowser.android.data.BrowserRepository
import app.zenbrowser.android.downloads.DetectedVideo
import app.zenbrowser.android.downloads.VideoDetector
import app.zenbrowser.android.privacy.PrivacyManager
import app.zenbrowser.android.translation.TranslationUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates standard (persisted) and private/incognito (ephemeral) tabs,
 * WebView pool lifecycle, navigation, and history suppression for private tabs.
 */
class TabsController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val browserRepo: BrowserRepository,
    private val preferencesProvider: () -> BrowserPreferences,
    val webViewPool: BrowserWebViewPool,
    private val onTabClosedExtra: (tabId: String) -> Unit,
    private val onEmitMessage: (String) -> Unit
) {
    val tabManager = TabManager(
        onTabsChanged = { entities ->
            if (preferencesProvider().restoreTabsOnStartup) {
                scope.launch(Dispatchers.IO) {
                    browserRepo.saveTabs(entities)
                }
            }
        },
        onTabClosed = { tabId ->
            onTabClosedExtra(tabId)
            webViewPool.discard(tabId, preserveState = false)
        },
        onLastIncognitoTabClosed = {
            PrivacyManager.clearIncognitoData(context) { isolated ->
                if (isolated) {
                    onEmitMessage("Private session closed. Private cookies and site storage cleared.")
                } else {
                    onEmitMessage("Private session closed. Cookies and site storage cleared (shared WebView profile).")
                }
            }
        }
    )

    val tabs: StateFlow<List<BrowserTabState>> = tabManager.tabs
    val activeTabId: StateFlow<String> = tabManager.activeTabId
    val incognitoTabs: StateFlow<List<BrowserTabState>> = tabManager.incognitoTabs
    val activeIncognitoTabId: StateFlow<String?> = tabManager.activeIncognitoTabId
    val isViewingIncognito: StateFlow<Boolean> = tabManager.isViewingIncognito

    val activeTab: BrowserTabState?
        get() = tabManager.activeTab

    fun restorePersistedTabs() {
        scope.launch {
            if (preferencesProvider().restoreTabsOnStartup) {
                val saved = withContext(Dispatchers.IO) { browserRepo.loadSavedTabs() }
                if (saved.isNotEmpty()) {
                    tabManager.restoreTabs(saved)
                }
            }
        }
    }

    fun navigateToInput(rawInput: String, openInNewTab: Boolean, incognito: Boolean = false): String? {
        val engine = SearchEngine.fromName(preferencesProvider().searchEngine)
        val url = SearchHandler.resolveInputToUrl(rawInput, engine) ?: return null
        val activeIsIncognito = incognito || tabManager.isViewingIncognito.value

        if (!activeIsIncognito && !SearchHandler.isLikelyUrl(rawInput)) {
            scope.launch(Dispatchers.IO) {
                browserRepo.recordSearch(rawInput)
            }
        }

        if (openInNewTab) {
            tabManager.createTab(
                url = url,
                desktopMode = preferencesProvider().desktopModeDefault,
                incognito = activeIsIncognito
            )
        } else {
            val current = tabManager.activeTab
            if (current == null) {
                tabManager.createTab(
                    url = url,
                    desktopMode = preferencesProvider().desktopModeDefault,
                    incognito = activeIsIncognito
                )
            } else {
                tabManager.updateTab(current.id, persistAfter = !current.isIncognito) {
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
                val headers = PrivacyManager.privacyHeaders(preferencesProvider())
                webViewPool.getExisting(current.id)?.let { wv ->
                    if (headers.isNotEmpty()) wv.loadUrl(url, headers) else wv.loadUrl(url)
                }
            }
        }
        return url
    }

    fun createNewTab(incognito: Boolean = false): BrowserTabState {
        return tabManager.createTab(
            desktopMode = preferencesProvider().desktopModeDefault,
            incognito = incognito
        )
    }

    fun selectTab(tabId: String): BrowserTabState? {
        tabManager.selectTab(tabId)
        return tabManager.activeTab
    }

    fun switchToIncognito(enabled: Boolean) {
        tabManager.switchToIncognito(enabled)
    }

    fun closeTab(tabId: String) = tabManager.closeTab(tabId)

    fun closeAllTabs() = tabManager.closeAllTabs()

    fun closeAllIncognitoTabs() = tabManager.closeAllIncognitoTabs()

    fun goBack() {
        val tab = tabManager.activeTab ?: return
        webViewPool.getExisting(tab.id)?.let { if (it.canGoBack()) it.goBack() }
    }

    fun goForward() {
        val tab = tabManager.activeTab ?: return
        webViewPool.getExisting(tab.id)?.let { if (it.canGoForward()) it.goForward() }
    }

    fun reload(onReloadBlankUrl: (String) -> Unit) {
        val tab = tabManager.activeTab ?: return
        tabManager.updateTab(tab.id) {
            it.copy(errorMessage = null, isSslError = false, blockedTrackerCount = 0)
        }
        webViewPool.getExisting(tab.id)?.reload() ?: run {
            if (tab.url.isNotBlank()) onReloadBlankUrl(tab.url)
        }
    }

    fun toggleDesktopMode() {
        val tab = tabManager.activeTab ?: return
        val next = !tab.desktopMode
        tabManager.updateTab(tab.id, persistAfter = !tab.isIncognito) { it.copy(desktopMode = next) }
        webViewPool.getExisting(tab.id)?.let { wv ->
            PrivacyManager.applyUserAgent(wv.settings, next)
            wv.reload()
        }
        onEmitMessage(if (next) "Desktop site enabled" else "Mobile site enabled")
    }

    fun onPageStarted(tabId: String, url: String) {
        tabManager.updateTab(tabId) {
            val newDomain = SearchHandler.extractDomain(url)
            it.copy(
                url = url,
                domain = newDomain,
                isLoading = true,
                progress = 8,
                errorMessage = null,
                isSslError = false,
                detectedVideos = if (it.domain != newDomain) emptyList() else it.detectedVideos,
                translationState = TranslationUiState.Idle
            )
        }
    }

    fun onPageFinished(
        tabId: String,
        url: String,
        title: String,
        canBack: Boolean,
        canForward: Boolean,
        onMaybeAutoTranslate: (tabId: String, url: String) -> Unit
    ) {
        val domain = SearchHandler.extractDomain(url)
        val cleanTitle = title.ifBlank { domain }
        val isIncognito = tabManager.findTab(tabId)?.isIncognito == true
        tabManager.updateTab(tabId, persistAfter = !isIncognito) {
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
        // Strictly suppress browsing history writes for private/incognito tabs.
        if (!isIncognito) {
            scope.launch(Dispatchers.IO) {
                browserRepo.recordHistory(cleanTitle, url)
            }
        }
        onMaybeAutoTranslate(tabId, url)
    }

    fun onProgressChanged(tabId: String, progress: Int) {
        tabManager.updateTab(tabId) { it.copy(progress = progress, isLoading = progress < 100) }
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
        // YouTube is a single-page app: this callback also fires when the user opens another
        // video without a full page load, which is why detection lives here and not in onPageFinished.
        val platformVideo = if (preferencesProvider().videoDetectionEnabled) {
            VideoDetector.detectPlatformPage(url)
        } else {
            null
        }
        tabManager.syncPlatformVideo(tabId, platformVideo)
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

    fun trimMemory() = webViewPool.trimMemory()

    fun detachActivityContexts() = webViewPool.detachAllActivityContexts()

    fun destroyAll() = webViewPool.destroyAll()
}
