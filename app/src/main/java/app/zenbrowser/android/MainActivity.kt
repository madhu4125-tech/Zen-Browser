package app.zenbrowser.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.widget.FrameLayout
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zenbrowser.android.data.DownloadStatus
import app.zenbrowser.android.passwords.BiometricAuthManager
import app.zenbrowser.android.ui.AboutScreen
import app.zenbrowser.android.ui.BookmarksScreen
import app.zenbrowser.android.ui.BrowserScreen
import app.zenbrowser.android.ui.CrashLogsScreen
import app.zenbrowser.android.ui.DownloadsScreen
import app.zenbrowser.android.ui.FloatingBottomNavBar
import app.zenbrowser.android.ui.HistoryScreen
import app.zenbrowser.android.ui.HomeScreen
import app.zenbrowser.android.ui.MoreScreen
import app.zenbrowser.android.ui.PasswordVaultScreen
import app.zenbrowser.android.ui.PrivacyScreen
import app.zenbrowser.android.ui.ReadingScreen
import app.zenbrowser.android.ui.SettingsScreen
import app.zenbrowser.android.ui.TabScreen
import app.zenbrowser.android.ui.VideoDownloaderScreen
import app.zenbrowser.android.ui.theme.BrowserTheme

class MainActivity : FragmentActivity() {

    private val viewModel: BrowserViewModel by viewModels()
    private var pendingFileChooserCallback: ValueCallback<Array<Uri>>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            handleIncomingViewIntent(intent)
        }

        setContent {
            val preferences by viewModel.preferences.collectAsStateWithLifecycle()
            val primary by viewModel.currentDestination.collectAsStateWithLifecycle()
            val secondary by viewModel.secondaryScreen.collectAsStateWithLifecycle()
            val settingsCategory by viewModel.selectedSettingsCategory.collectAsStateWithLifecycle()
            val tabs by viewModel.tabs.collectAsStateWithLifecycle()
            val activeTabId by viewModel.activeTabId.collectAsStateWithLifecycle()
            val incognitoTabs by viewModel.incognitoTabs.collectAsStateWithLifecycle()
            val activeIncognitoTabId by viewModel.activeIncognitoTabId.collectAsStateWithLifecycle()
            val isViewingIncognito by viewModel.isViewingIncognito.collectAsStateWithLifecycle()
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
            val pageSourceText by viewModel.pageSourceText.collectAsStateWithLifecycle()
            val pageSourceUrl by viewModel.pageSourceUrl.collectAsStateWithLifecycle()
            val isLoadingPageSource by viewModel.isLoadingPageSource.collectAsStateWithLifecycle()
            val unlockedAutofill by viewModel.unlockedAutofill.collectAsStateWithLifecycle()
            val showHomeOverlay by viewModel.showHomeOverlay.collectAsStateWithLifecycle()
            val liveVideoProgress by viewModel.liveVideoProgress.collectAsStateWithLifecycle()

            var customFullscreenView by remember { mutableStateOf<View?>(null) }
            var customViewCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
            var showExitDialog by remember { mutableStateOf(false) }

            val exitFullscreen: () -> Unit = remember {
                {
                    customViewCallback?.onCustomViewHidden()
                    customViewCallback = null
                    customFullscreenView = null
                }
            }

            // Toggle immersive system bars when HTML5 fullscreen video is shown
            DisposableEffect(customFullscreenView) {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                if (customFullscreenView != null) {
                    controller.systemBarsBehavior =
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    controller.hide(WindowInsetsCompat.Type.systemBars())
                } else {
                    controller.show(WindowInsetsCompat.Type.systemBars())
                }
                onDispose {
                    controller.show(WindowInsetsCompat.Type.systemBars())
                }
            }

            // File chooser launcher for <input type="file"> using system pickers (zero storage perms)
            val fileChooserLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult()
            ) { result ->
                val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
                pendingFileChooserCallback?.onReceiveValue(uris)
                pendingFileChooserCallback = null
            }

            val onShowFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams) -> Boolean =
                remember {
                    { callback, params ->
                        pendingFileChooserCallback?.onReceiveValue(null)
                        pendingFileChooserCallback = callback
                        val launched = runCatching {
                            fileChooserLauncher.launch(params.createIntent())
                        }.isSuccess
                        if (!launched) {
                            pendingFileChooserCallback?.onReceiveValue(null)
                            pendingFileChooserCallback = null
                            viewModel.emitMessage("No app available to pick files.")
                        }
                        launched
                    }
                }

            // Block screenshots, screen recording, and recents previews while Password Vault,
            // Private mode, or a revealed autofill password is visible.
            DisposableEffect(secondary, isViewingIncognito, unlockedAutofill?.revealPassword) {
                if (secondary == SecondaryScreen.PASSWORD_VAULT ||
                    isViewingIncognito ||
                    unlockedAutofill?.revealPassword == true
                ) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
                onDispose {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            val activeTab = if (isViewingIncognito && incognitoTabs.isNotEmpty()) {
                incognitoTabs.firstOrNull { it.id == activeIncognitoTabId } ?: incognitoTabs.first()
            } else {
                tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()
            }
            val totalTabCount = tabs.size + incognitoTabs.size

            val isBookmarked = remember(bookmarks, activeTab.url) {
                activeTab.url.isNotBlank() && bookmarks.any { it.url == activeTab.url }
            }
            val activeDownloadCount = remember(downloads) {
                downloads.count { it.status == DownloadStatus.DOWNLOADING.name || it.status == DownloadStatus.QUEUED.name }
            }

            val snackbarHostState = remember { SnackbarHostState() }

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
                enabled = customFullscreenView != null ||
                    secondary != SecondaryScreen.NONE ||
                    settingsCategory != null ||
                    primary != PrimaryDestination.HOME ||
                    (!showHomeOverlay && !activeTab.isBlank)
            ) {
                if (customFullscreenView != null) {
                    exitFullscreen()
                } else {
                    viewModel.navigateBack()
                }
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
                                SecondaryScreen.TABS -> TabScreen(
                                    tabs = tabs,
                                    activeTabId = activeTabId,
                                    incognitoTabs = incognitoTabs,
                                    activeIncognitoTabId = activeIncognitoTabId,
                                    isViewingIncognito = isViewingIncognito,
                                    onSwitchMode = viewModel::switchToIncognito,
                                    onSelectTab = viewModel::selectTab,
                                    onCreateTab = { viewModel.createNewTab(openHome = true, incognito = false) },
                                    onCreateIncognitoTab = { viewModel.createNewTab(openHome = true, incognito = true) },
                                    onCloseTab = viewModel::closeTab,
                                    onCloseAllTabs = viewModel::closeAllTabs,
                                    onCloseAllIncognitoTabs = viewModel::closeAllIncognitoTabs,
                                    onBack = { viewModel.navigateBack() }
                                )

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
                                    onRequestVaultSession = { title, subtitle, onUnlocked ->
                                        BiometricAuthManager.authenticateVault(
                                            activity = this@MainActivity,
                                            encryptionManager = viewModel.encryptionManager,
                                            title = title,
                                            subtitle = subtitle,
                                            onUnlocked = onUnlocked,
                                            onFailure = { msg -> viewModel.emitMessage(msg) }
                                        )
                                    },
                                    onRevealPassword = viewModel::revealCredentialAfterAuth,
                                    onHidePassword = viewModel::lockVaultMemory,
                                    onCopyPassword = viewModel::copyPasswordAfterAuth,
                                    onSaveCredential = viewModel::saveCredential,
                                    onUpdateCredentialMetadata = viewModel::updateCredentialMetadata,
                                    onDeleteCredential = viewModel::deleteCredential,
                                    onImportChromeCsvUri = viewModel::loadChromeCsvFromUri,
                                    onUpdateCsvAction = viewModel::updateCsvDuplicateAction,
                                    onSetAllCsvDuplicates = viewModel::setAllCsvDuplicatesAction,
                                    onCommitCsvImport = viewModel::commitCsvImport,
                                    onCancelCsvImport = viewModel::clearCsvPreview,
                                    onExportEncryptedBackup = viewModel::exportEncryptedBackupToUri,
                                    onImportEncryptedBackup = viewModel::importEncryptedBackupFromUri,
                                    clipboardClearSeconds = preferences.autoClearClipboardSeconds,
                                    onSetClipboardClearSeconds = viewModel::setAutoClearClipboardSeconds,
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
                                    onSetSearchEngine = viewModel::setSearchEngine,
                                    onSetTrackerBlocking = viewModel::setTrackerBlocking,
                                    onSetThirdPartyCookies = viewModel::setBlockThirdPartyCookies,
                                    onSetSafeBrowsing = viewModel::setSafeBrowsing,
                                    onSetAutoTranslate = viewModel::setAutoTranslate,
                                    onSetWifiOnlyModels = viewModel::setWifiOnlyModels,
                                    onDeleteModel = viewModel::deleteTranslationModel,
                                    onSetAskBeforeDownload = viewModel::setAskBeforeDownload,
                                    onSetVideoDetection = viewModel::setVideoDetection,
                                    onSetDesktopDefault = viewModel::setDesktopModeDefault,
                                    onSetRestoreTabs = viewModel::setRestoreTabs,
                                    onSetJavascriptEnabled = viewModel::setJavascriptEnabled,
                                    onSetConfirmBeforeExit = viewModel::setConfirmBeforeExit,
                                    onSetClearTabsOnExit = viewModel::setClearTabsOnExit,
                                    onSetClearCrashLogsOnExit = viewModel::setClearCrashLogsOnExit,
                                    onSetHttpsOnlyMode = viewModel::setHttpsOnlyMode,
                                    onSetSendGpcAndDnt = viewModel::setSendGpcAndDnt,
                                    onRemoveSiteOverride = viewModel::removeSiteOverride,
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

                                SecondaryScreen.VIEW_SOURCE -> app.zenbrowser.android.ui.PageSourceScreen(
                                    url = pageSourceUrl,
                                    sourceText = pageSourceText,
                                    isLoading = isLoadingPageSource,
                                    onCopy = viewModel::copyPageSource,
                                    onBack = { viewModel.navigateBack() }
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
                                    onMessage = viewModel::emitMessage,
                                    onBack = { viewModel.navigateBack() }
                                )

                                SecondaryScreen.NONE -> Unit
                            }
                        } else {
                            Crossfade(targetState = primary, label = "primary_nav") { dest ->
                                when (dest) {
                                    PrimaryDestination.HOME -> {
                                        if (activeTab.isBlank || showHomeOverlay) {
                                            HomeScreen(
                                                preferences = preferences,
                                                isIncognito = isViewingIncognito,
                                                trackerRuleCount = viewModel.trackerBlocker.ruleCount,
                                                favorites = favorites,
                                                recentHistory = history,
                                                searchHistory = searchHistory,
                                                tabCount = totalTabCount,
                                                onOpenTabs = viewModel::openTabs,
                                                onSubmitQuery = { viewModel.submitInput(it) },
                                                onOpenUrl = viewModel::openUrlFromShortcut,
                                                onAddShortcut = viewModel::addFavoriteShortcut,
                                                onPrivacyClick = { viewModel.openSecondary(SecondaryScreen.PRIVACY) },
                                                onViewAllHistory = { viewModel.openSecondary(SecondaryScreen.HISTORY) }
                                            )
                                        } else {
                                            BrowserScreen(
                                                viewModel = viewModel,
                                                tab = activeTab,
                                                preferences = preferences,
                                                isBookmarked = isBookmarked,
                                                pendingDownload = pendingDownload,
                                                showVideosSheet = showVideosSheet,
                                                unlockedAutofill = unlockedAutofill,
                                                tabCount = totalTabCount,
                                                onOpenTabs = viewModel::openTabs,
                                                onGoHome = viewModel::showHomeDashboard,
                                                onOpenReader = { viewModel.openSecondary(SecondaryScreen.READING_MODE) },
                                                onShowFileChooser = onShowFileChooser,
                                                onShowCustomView = { view, callback ->
                                                    customFullscreenView = view
                                                    customViewCallback = callback
                                                },
                                                onHideCustomView = {
                                                    customFullscreenView = null
                                                    customViewCallback = null
                                                },
                                                onRequestAutofill = { matches ->
                                                    val chosen = matches.firstOrNull() ?: return@BrowserScreen
                                                    BiometricAuthManager.authenticateVault(
                                                        activity = this@MainActivity,
                                                        encryptionManager = viewModel.encryptionManager,
                                                        title = "Autofill password",
                                                        subtitle = "Confirm identity for ${chosen.name}",
                                                        onUnlocked = { session ->
                                                            viewModel.autofillActiveTabAfterAuth(chosen, session)
                                                        },
                                                        onFailure = { msg -> viewModel.emitMessage(msg) }
                                                    )
                                                }
                                            )
                                        }
                                    }

                                    PrimaryDestination.DOWNLOADS -> DownloadsScreen(
                                        downloads = downloads,
                                        liveProgress = liveVideoProgress,
                                        videoInspectState = videoInspectState,
                                        isInspectingVideo = isInspectingVideo,
                                        onInspectVideoUrl = viewModel::inspectManualVideoUrl,
                                        onStartVideoDownload = { video ->
                                            viewModel.downloadVideo(video)
                                            viewModel.clearVideoInspect()
                                        },
                                        onClearVideoInspect = viewModel::clearVideoInspect,
                                        onOpenFile = viewModel::openDownloadFile,
                                        onShareFile = viewModel::shareDownloadFile,
                                        onCancelDownload = viewModel::cancelDownload,
                                        onRetryDownload = viewModel::retryDownload,
                                        onRemoveRecord = viewModel::removeDownloadRecord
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

                            FloatingBottomNavBar(
                                current = primary,
                                activeDownloadCount = activeDownloadCount,
                                onSelect = viewModel::navigatePrimary,
                                onExit = {
                                    if (preferences.confirmBeforeExit) {
                                        showExitDialog = true
                                    } else {
                                        viewModel.clearAllAndExit { finishAndRemoveTask() }
                                    }
                                },
                                modifier = Modifier.align(Alignment.BottomCenter)
                            )

                            if (showExitDialog) {
                                androidx.compose.material3.AlertDialog(
                                    onDismissRequest = { showExitDialog = false },
                                    title = { androidx.compose.material3.Text("Clear everything & exit?") },
                                    text = {
                                        androidx.compose.material3.Text(
                                            "This clears browsing history, search history, cookies, site storage, cache, and closes all open tabs before exiting. Bookmarks, downloads, and saved passwords are kept."
                                        )
                                    },
                                    confirmButton = {
                                        androidx.compose.material3.Button(
                                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                                containerColor = MaterialTheme.colorScheme.error,
                                                contentColor = MaterialTheme.colorScheme.onError
                                            ),
                                            onClick = {
                                                showExitDialog = false
                                                viewModel.clearAllAndExit { finishAndRemoveTask() }
                                            }
                                        ) {
                                            androidx.compose.material3.Text("Clear & Exit")
                                        }
                                    },
                                    dismissButton = {
                                        androidx.compose.material3.TextButton(
                                            onClick = { showExitDialog = false }
                                        ) {
                                            androidx.compose.material3.Text("Cancel")
                                        }
                                    }
                                )
                            }
                        }

                        // Fullscreen HTML5 video / custom view overlay
                        customFullscreenView?.let { fsView ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black)
                            ) {
                                AndroidView(
                                    modifier = Modifier.fillMaxSize(),
                                    factory = { ctx ->
                                        FrameLayout(ctx).apply {
                                            (fsView.parent as? ViewGroup)?.removeView(fsView)
                                            addView(
                                                fsView,
                                                FrameLayout.LayoutParams(
                                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                                    ViewGroup.LayoutParams.MATCH_PARENT
                                                )
                                            )
                                        }
                                    }
                                )
                            }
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
        viewModel.onAppBackgrounded()
    }

    override fun onDestroy() {
        pendingFileChooserCallback?.onReceiveValue(null)
        pendingFileChooserCallback = null
        viewModel.detachWebViewActivityContexts()
        super.onDestroy()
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
