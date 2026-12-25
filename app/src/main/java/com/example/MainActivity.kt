package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.DownloadStatus
import com.example.passwords.BiometricAuthManager
import com.example.ui.AboutScreen
import com.example.ui.BookmarksScreen
import com.example.ui.BrowserScreen
import com.example.ui.CrashLogsScreen
import com.example.ui.DownloadsScreen
import com.example.ui.FloatingBottomNavBar
import com.example.ui.HistoryScreen
import com.example.ui.HomeScreen
import com.example.ui.MoreScreen
import com.example.ui.PasswordVaultScreen
import com.example.ui.PrivacyScreen
import com.example.ui.ReadingScreen
import com.example.ui.SettingsScreen
import com.example.ui.TabScreen
import com.example.ui.VideoDownloaderScreen
import com.example.ui.theme.BrowserTheme

class MainActivity : FragmentActivity() {

    private val viewModel: BrowserViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingViewIntent(intent)

        setContent {
            val preferences by viewModel.preferences.collectAsStateWithLifecycle()
            val primary by viewModel.currentDestination.collectAsStateWithLifecycle()
            val secondary by viewModel.secondaryScreen.collectAsStateWithLifecycle()
            val settingsCategory by viewModel.selectedSettingsCategory.collectAsStateWithLifecycle()
            val tabs by viewModel.tabs.collectAsStateWithLifecycle()
            val activeTabId by viewModel.activeTabId.collectAsStateWithLifecycle()
            val favorites by viewModel.favorites.collectAsStateWithLifecycle()
            val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
            val history by viewModel.history.collectAsStateWithLifecycle()
            val searchHistory by viewModel.searchHistory.collectAsStateWithLifecycle()
            val downloads by viewModel.downloads.collectAsStateWithLifecycle()
            val passwordMetas by viewModel.passwordMetas.collectAsStateWithLifecycle()
            val revealedId by viewModel.revealedCredentialId.collectAsStateWithLifecycle()
            val revealedPass by viewModel.revealedPasswordText.collectAsStateWithLifecycle()
            val csvPreview by viewModel.csvPreviewItems.collectAsStateWithLifecycle()
            val pendingDownload by viewModel.pendingDownloadPrompt.collectAsStateWithLifecycle()
            val showVideosSheet by viewModel.showDetectedVideosSheet.collectAsStateWithLifecycle()
            val readerArticle by viewModel.readerArticle.collectAsStateWithLifecycle()
            val readerTranslated by viewModel.readerTranslated.collectAsStateWithLifecycle()
            val readerShowingTranslated by viewModel.readerShowingTranslated.collectAsStateWithLifecycle()
            val readerLang by viewModel.readerLanguageTag.collectAsStateWithLifecycle()
            val isLoadingReader by viewModel.isLoadingReader.collectAsStateWithLifecycle()
            val downloadedModels by viewModel.downloadedModels.collectAsStateWithLifecycle()
            val videoInspectState by viewModel.videoInspectState.collectAsStateWithLifecycle()
            val isInspectingVideo by viewModel.isInspectingVideo.collectAsStateWithLifecycle()
            val pendingVaultPrefill by viewModel.pendingVaultPrefill.collectAsStateWithLifecycle()
            val crashLogs by viewModel.crashLogs.collectAsStateWithLifecycle()

            // Block screenshots, screen recording, and recents previews while Password Vault is open.
            DisposableEffect(secondary) {
                if (secondary == SecondaryScreen.PASSWORD_VAULT) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
                onDispose {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            val activeTab = tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()
            val isBookmarked = remember(bookmarks, activeTab.url) {
                activeTab.url.isNotBlank() && bookmarks.any { it.url == activeTab.url }
            }
            val activeDownloadCount = remember(downloads) {
                downloads.count { it.status == DownloadStatus.DOWNLOADING.name || it.status == DownloadStatus.QUEUED.name }
            }

            val snackbarHostState = remember { SnackbarHostState() }

            // Request notification permission gracefully on Android 13+ for download status alerts
            val notificationLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { /* Handled gracefully regardless of grant */ }

            LaunchedEffect(Unit) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val granted = ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!granted) {
                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }

            LaunchedEffect(Unit) {
                viewModel.events.collect { event ->
                    when (event) {
                        is VaultEvent.Toast -> snackbarHostState.showSnackbar(event.message)
                    }
                }
            }

            BackHandler(
                enabled = secondary != SecondaryScreen.NONE ||
                    settingsCategory != null ||
                    primary != PrimaryDestination.HOME
            ) {
                viewModel.navigateBack()
            }

            BrowserTheme(themeMode = preferences.themeMode) {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    containerColor = MaterialTheme.colorScheme.background,
                    snackbarHost = {
                        SnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.padding(bottom = 84.dp)
                        )
                    }
                ) { _ ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                    ) {
                        if (secondary != SecondaryScreen.NONE) {
                            when (secondary) {
                                SecondaryScreen.READING_MODE -> ReadingScreen(
                                    article = readerArticle,
                                    translatedArticle = readerTranslated,
                                    showingTranslated = readerShowingTranslated,
                                    languageTag = readerLang,
                                    isLoading = isLoadingReader,
                                    preferences = preferences,
                                    onToggleTranslation = viewModel::toggleReaderTranslation,
                                    onFontSizeChange = viewModel::setReadingFontSize,
                                    onLineHeightChange = viewModel::setReadingLineHeight,
                                    onWarmPaperToggle = viewModel::setReadingWarmPaper,
                                    onBack = { viewModel.navigateBack() }
                                )

                                SecondaryScreen.PASSWORD_VAULT -> PasswordVaultScreen(
                                    entries = passwordMetas,
                                    revealedId = revealedId,
                                    revealedPassword = revealedPass,
                                    csvPreviewItems = csvPreview,
                                    initialPrefillName = pendingVaultPrefill?.first.orEmpty(),
                                    initialPrefillUrl = pendingVaultPrefill?.second.orEmpty(),
                                    onConsumePrefill = viewModel::consumeVaultPrefill,
                                    onRequestBiometric = { title, subtitle, onSuccess ->
                                        BiometricAuthManager.authenticateForAccess(
                                            activity = this@MainActivity,
                                            title = title,
                                            subtitle = subtitle,
                                            allowDeviceCredentialFallback = preferences.allowDeviceCredentialFallback,
                                            onSuccess = onSuccess,
                                            onFailure = { msg -> viewModel.emitMessage(msg) }
                                        )
                                    },
                                    onRevealPassword = viewModel::revealCredentialAfterAuth,
                                    onHidePassword = viewModel::lockVaultMemory,
                                    onCopyPassword = viewModel::copyPasswordAfterAuth,
                                    onSaveCredential = viewModel::saveCredential,
                                    onDeleteCredential = viewModel::deleteCredential,
                                    onImportChromeCsvUri = viewModel::loadChromeCsvFromUri,
                                    onUpdateCsvAction = viewModel::updateCsvDuplicateAction,
                                    onSetAllCsvDuplicates = viewModel::setAllCsvDuplicatesAction,
                                    onCommitCsvImport = { viewModel.commitCsvImport() },
                                    onCancelCsvImport = viewModel::clearCsvPreview,
                                    onExportEncryptedBackup = viewModel::exportEncryptedBackupToUri,
                                    onImportEncryptedBackup = viewModel::importEncryptedBackupFromUri,
                                    onBack = { viewModel.navigateBack() }
                                )

                                SecondaryScreen.BOOKMARKS -> BookmarksScreen(
                                    bookmarks = bookmarks,
                                    onOpenUrl = viewModel::openUrlFromShortcut,
                                    onToggleFavorite = viewModel::toggleFavoriteFlag,
                                    onDelete = viewModel::deleteBookmark,
                                    onBack = { viewModel.navigateBack() }
                                )

                                SecondaryScreen.HISTORY -> HistoryScreen(
                                    history = history,
                                    onOpenUrl = viewModel::openUrlFromShortcut,
                                    onDeleteItem = viewModel::deleteHistoryItem,
                                    onClearAll = { viewModel.clearBrowsingData(history = true, cookiesAndSiteData = false, cache = false, searches = false) },
                                    onBack = { viewModel.navigateBack() }
                                )

                                SecondaryScreen.PRIVACY -> PrivacyScreen(
                                    preferences = preferences,
                                    trackerRuleCount = viewModel.trackerBlocker.ruleCount,
                                    onSetTrackerBlocking = viewModel::setTrackerBlocking,
                                    onSetThirdPartyCookies = viewModel::setBlockThirdPartyCookies,
                                    onSetSafeBrowsing = viewModel::setSafeBrowsing,
                                    onClearBrowsingData = viewModel::clearBrowsingData,
                                    onBack = { viewModel.navigateBack() }
                                )

                                SecondaryScreen.SETTINGS -> SettingsScreen(
                                    selectedCategory = settingsCategory,
                                    preferences = preferences,
                                    downloadedModels = downloadedModels,
                                    trackerRuleCount = viewModel.trackerBlocker.ruleCount,
                                    onSelectCategory = viewModel::openSettingsCategory,
                                    onSetThemeMode = viewModel::setThemeMode,
                                    onSetWordmark = viewModel::setWordmark,
                                    onSetTrackerBlocking = viewModel::setTrackerBlocking,
                                    onSetThirdPartyCookies = viewModel::setBlockThirdPartyCookies,
                                    onSetSafeBrowsing = viewModel::setSafeBrowsing,
                                    onSetAutoTranslate = viewModel::setAutoTranslate,
                                    onSetWifiOnlyModels = viewModel::setWifiOnlyModels,
                                    onDeleteModel = viewModel::deleteTranslationModel,
                                    onSetDeviceCredentialFallback = viewModel::setAllowDeviceCredentialFallback,
                                    onSetClipboardClearSeconds = viewModel::setAutoClearClipboardSeconds,
                                    onSetAskBeforeDownload = viewModel::setAskBeforeDownload,
                                    onSetVideoDetection = viewModel::setVideoDetection,
                                    onSetDesktopDefault = viewModel::setDesktopModeDefault,
                                    onSetRestoreTabs = viewModel::setRestoreTabs,
                                    onSetJavascriptEnabled = viewModel::setJavascriptEnabled,
                                    onOpenAbout = { viewModel.openSecondary(SecondaryScreen.ABOUT) },
                                    onBack = { viewModel.navigateBack() }
                                )

                                SecondaryScreen.VIDEO_DOWNLOADER -> VideoDownloaderScreen(
                                    inspectState = videoInspectState,
                                    isInspecting = isInspectingVideo,
                                    onInspectUrl = viewModel::inspectManualVideoUrl,
                                    onDownload = { video ->
                                        viewModel.downloadVideo(video)
                                        viewModel.clearVideoInspect()
                                        viewModel.navigatePrimary(PrimaryDestination.DOWNLOADS)
                                    },
                                    onBack = {
                                        viewModel.clearVideoInspect()
                                        viewModel.navigateBack()
                                    }
                                )

                                SecondaryScreen.CRASH_LOGS -> CrashLogsScreen(
                                    logs = crashLogs,
                                    onCopyLog = viewModel::copyCrashLog,
                                    onShareLog = viewModel::shareCrashLog,
                                    onDeleteLog = viewModel::deleteCrashLog,
                                    onClearAll = viewModel::clearAllCrashLogs,
                                    onBack = { viewModel.navigateBack() }
                                )

                                SecondaryScreen.ABOUT -> AboutScreen(
                                    wordmark = preferences.wordmark,
                                    crashLogCount = crashLogs.size,
                                    onOpenCrashLogs = { viewModel.openSecondary(SecondaryScreen.CRASH_LOGS) },
                                    onBack = { viewModel.navigateBack() }
                                )

                                SecondaryScreen.NONE -> Unit
                            }
                        } else {
                            Crossfade(targetState = primary, label = "primary_nav") { dest ->
                                when (dest) {
                                    PrimaryDestination.HOME -> HomeScreen(
                                        preferences = preferences,
                                        trackerRuleCount = viewModel.trackerBlocker.ruleCount,
                                        favorites = favorites,
                                        recentHistory = history,
                                        searchHistory = searchHistory,
                                        onSubmitQuery = { viewModel.submitInput(it) },
                                        onOpenUrl = viewModel::openUrlFromShortcut,
                                        onAddShortcut = viewModel::addFavoriteShortcut,
                                        onPrivacyClick = { viewModel.openSecondary(SecondaryScreen.PRIVACY) },
                                        onViewAllHistory = { viewModel.openSecondary(SecondaryScreen.HISTORY) }
                                    )

                                    PrimaryDestination.BROWSE -> BrowserScreen(
                                        viewModel = viewModel,
                                        tab = activeTab,
                                        preferences = preferences,
                                        isBookmarked = isBookmarked,
                                        pendingDownload = pendingDownload,
                                        showVideosSheet = showVideosSheet,
                                        onGoHome = { viewModel.navigatePrimary(PrimaryDestination.HOME) },
                                        onOpenReader = { viewModel.openSecondary(SecondaryScreen.READING_MODE) },
                                        onRequestAutofill = { matches ->
                                            val chosen = matches.firstOrNull() ?: return@BrowserScreen
                                            BiometricAuthManager.authenticateForAccess(
                                                activity = this@MainActivity,
                                                title = "Autofill password",
                                                subtitle = "Confirm identity for ${chosen.name}",
                                                allowDeviceCredentialFallback = preferences.allowDeviceCredentialFallback,
                                                onSuccess = { viewModel.autofillActiveTabAfterAuth(chosen) },
                                                onFailure = { msg -> viewModel.emitMessage(msg) }
                                            )
                                        }
                                    )

                                    PrimaryDestination.TABS -> TabScreen(
                                        tabs = tabs,
                                        activeTabId = activeTabId,
                                        onSelectTab = viewModel::selectTab,
                                        onCreateTab = { viewModel.createNewTab(openHome = true) },
                                        onCloseTab = viewModel::closeTab,
                                        onCloseAllTabs = viewModel::closeAllTabs
                                    )

                                    PrimaryDestination.DOWNLOADS -> DownloadsScreen(
                                        downloads = downloads,
                                        onOpenFile = viewModel::openDownloadFile,
                                        onShareFile = viewModel::shareDownloadFile,
                                        onRetryDownload = viewModel::retryDownload,
                                        onRemoveRecord = viewModel::removeDownloadRecord,
                                        onOpenVideoUrlDownloader = { viewModel.openSecondary(SecondaryScreen.VIDEO_DOWNLOADER) }
                                    )

                                    PrimaryDestination.MORE -> MoreScreen(
                                        bookmarkCount = bookmarks.size,
                                        historyCount = history.size,
                                        vaultCount = passwordMetas.size,
                                        trackerRuleCount = viewModel.trackerBlocker.ruleCount,
                                        crashLogCount = crashLogs.size,
                                        onOpen = viewModel::openSecondary
                                    )
                                }
                            }

                            // Minimal floating bottom navigation bar
                            FloatingBottomNavBar(
                                current = primary,
                                tabCount = tabs.size,
                                activeDownloadCount = activeDownloadCount,
                                onSelect = viewModel::navigatePrimary,
                                modifier = Modifier.align(Alignment.BottomCenter)
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingViewIntent(intent)
    }

    override fun onStop() {
        super.onStop()
        // Auto-lock vault secrets immediately whenever app leaves foreground.
        viewModel.onAppBackgrounded()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            viewModel.trimWebViewMemory()
        }
    }

    private fun handleIncomingViewIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            val url = intent.data?.toString() ?: return
            viewModel.submitInput(url, openInNewTab = true)
        }
    }
}
