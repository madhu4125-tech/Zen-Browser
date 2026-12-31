package app.zenbrowser.android.ui

import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GppBad
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.zenbrowser.android.BrowserViewModel
import app.zenbrowser.android.SearchEngine
import app.zenbrowser.android.browser.BrowserTabState
import app.zenbrowser.android.browser.PendingDownloadPrompt
import app.zenbrowser.android.browser.SearchHandler
import app.zenbrowser.android.controllers.UnlockedAutofillState
import app.zenbrowser.android.data.BrowserPreferences
import app.zenbrowser.android.downloads.DetectedVideo
import app.zenbrowser.android.downloads.FileDownloadManager
import app.zenbrowser.android.passwords.PasswordMeta
import app.zenbrowser.android.translation.TranslationUiState
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel,
    tab: BrowserTabState,
    preferences: BrowserPreferences,
    isBookmarked: Boolean,
    pendingDownload: PendingDownloadPrompt?,
    showVideosSheet: Boolean,
    unlockedAutofill: UnlockedAutofillState? = null,
    tabCount: Int = 1,
    onOpenTabs: () -> Unit = {},
    onGoHome: () -> Unit,
    onOpenReader: () -> Unit,
    onShowFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams) -> Boolean = { _, _ -> false },
    onShowCustomView: (View, WebChromeClient.CustomViewCallback) -> Unit = { _, cb -> cb.onCustomViewHidden() },
    onHideCustomView: () -> Unit = {},
    onRequestAutofill: (List<PasswordMeta>) -> Unit,
    modifier: Modifier = Modifier
) {
    var editingUrl by remember(tab.id) { mutableStateOf(false) }
    var urlInput by remember(tab.id, tab.url) { mutableStateOf(tab.url) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showAutofillDialog by remember { mutableStateOf(false) }
    var autofillMatches by remember { mutableStateOf<List<PasswordMeta>>(emptyList()) }
    var pageAutofillMatches by remember(tab.id) { mutableStateOf<List<PasswordMeta>>(emptyList()) }
    var dismissedAutofillDomain by remember(tab.id) { mutableStateOf<String?>(null) }
    var showFindBar by remember(tab.id) { mutableStateOf(false) }
    var findQuery by remember(tab.id) { mutableStateOf("") }
    var findActiveIndex by remember(tab.id) { mutableStateOf(0) }
    var findTotalMatches by remember(tab.id) { mutableStateOf(0) }
    var showSiteSettingsDialog by remember(tab.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val searchEngineName = SearchEngine.fromName(preferences.searchEngine).displayName
    val activeUnlocked = unlockedAutofill?.takeIf {
        it.tabId == tab.id &&
            !tab.isIncognito &&
            !tab.isSslError &&
            SearchHandler.isSafeCredentialOriginMatch(tab.url, it.meta.origin)
    }

    LaunchedEffect(tab.id, tab.url, unlockedAutofill?.meta?.origin) {
        val unlocked = unlockedAutofill
        if (unlocked != null && unlocked.tabId == tab.id &&
            !SearchHandler.isSafeCredentialOriginMatch(tab.url, unlocked.meta.origin)
        ) {
            viewModel.clearUnlockedAutofill(tab.id)
        }
    }

    LaunchedEffect(tab.id, tab.url, tab.isLoading, tab.isSslError, tab.isIncognito) {
        if (tab.isBlank || tab.isIncognito || tab.isSslError || tab.isLoading) {
            if (tab.isBlank || tab.isSslError) {
                pageAutofillMatches = emptyList()
            }
            return@LaunchedEffect
        }
        val matches = viewModel.findMatchingCredentialsForActiveTab()
        pageAutofillMatches = matches
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        Surface(
            color = if (tab.isIncognito) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(
                1.dp,
                if (tab.isIncognito) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
            )
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (editingUrl) {
                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = { urlInput = it },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("browser_url_input"),
                            singleLine = true,
                            placeholder = { Text("Search $searchEngineName or enter URL") },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                imeAction = ImeAction.Go
                            ),
                            keyboardActions = KeyboardActions(
                                onGo = {
                                    viewModel.submitInput(urlInput)
                                    editingUrl = false
                                }
                            ),
                            shape = RoundedCornerShape(14.dp)
                        )
                        TextButton(onClick = { editingUrl = false }) {
                            Text("Cancel")
                        }
                    } else {
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    urlInput = tab.url
                                    editingUrl = true
                                }
                                .testTag("browser_address_bar"),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (tab.isIncognito) {
                                    Icon(
                                        imageVector = Icons.Outlined.VisibilityOff,
                                        contentDescription = "Private tab",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                }
                                Icon(
                                    imageVector = when {
                                        tab.isSslError -> Icons.Rounded.GppBad
                                        tab.url.startsWith("https://") -> Icons.Rounded.Lock
                                        else -> Icons.Outlined.Lock
                                    },
                                    contentDescription = if (tab.url.startsWith("https://")) "Secure HTTPS" else "Connection info",
                                    tint = when {
                                        tab.isSslError -> MaterialTheme.colorScheme.error
                                        tab.url.startsWith("https://") -> MaterialTheme.colorScheme.tertiary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = tab.domain.ifBlank { if (tab.isIncognito) "Private tab" else "New tab" },
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (tab.title.isNotBlank() && tab.title != tab.domain) {
                                        Text(
                                            text = tab.title,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (tab.blockedTrackerCount > 0) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(MaterialTheme.colorScheme.tertiaryContainer)
                                            .padding(horizontal = 7.dp, vertical = 2.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Shield,
                                            contentDescription = "${tab.blockedTrackerCount} trackers blocked",
                                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                            modifier = Modifier.size(11.dp)
                                        )
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Text(
                                            text = "${tab.blockedTrackerCount}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                TabCountBadge(
                                    count = tabCount,
                                    isIncognito = tab.isIncognito,
                                    onClick = onOpenTabs,
                                    modifier = Modifier.testTag("browser_tabs_button")
                                )
                            }
                        }

                        if (tab.isIncognito) {
                            IconButton(
                                onClick = { viewModel.burnIncognitoSession() },
                                modifier = Modifier.testTag("browser_burn_incognito_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteSweep,
                                    contentDescription = "Burn private session",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }

                        IconButton(
                            onClick = onOpenReader,
                            modifier = Modifier.testTag("browser_reader_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.MenuBook,
                                contentDescription = "Reading mode",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        Box {
                            IconButton(
                                onClick = { showOverflowMenu = true },
                                modifier = Modifier.testTag("browser_menu_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.MoreVert,
                                    contentDescription = "Page options",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false }
                            ) {
                                if (!tab.isIncognito) {
                                    DropdownMenuItem(
                                        text = { Text(if (isBookmarked) "Remove bookmark" else "Bookmark page") },
                                        leadingIcon = {
                                            Icon(
                                                if (isBookmarked) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
                                                contentDescription = null
                                            )
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            viewModel.toggleBookmarkForActiveTab()
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Find in page") },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.Search, contentDescription = null)
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        showFindBar = true
                                    }
                                )
                                if (!tab.isBlank && tab.domain.isNotBlank()) {
                                    DropdownMenuItem(
                                        text = { Text("Site settings") },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.Shield, contentDescription = null)
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            showSiteSettingsDialog = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("View page source") },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.Code, contentDescription = null)
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            viewModel.viewPageSourceForActiveTab()
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(if (tab.desktopMode) "Mobile site" else "Desktop site") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.DesktopWindows, contentDescription = null)
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        viewModel.toggleDesktopMode()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Translate page") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Translate, contentDescription = null)
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        viewModel.triggerTranslationExtraction(tab.id)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Autofill password") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Key, contentDescription = null)
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        if (activeUnlocked != null) {
                                            viewModel.fillWithUnlockedAutofill()
                                        } else {
                                            scope.launch {
                                                val matches = viewModel.findMatchingCredentialsForActiveTab()
                                                autofillMatches = matches
                                                if (matches.isEmpty()) {
                                                    viewModel.emitMessage("No saved logins match ${tab.domain}.")
                                                } else if (matches.size == 1) {
                                                    onRequestAutofill(matches)
                                                } else {
                                                    showAutofillDialog = true
                                                }
                                            }
                                        }
                                    }
                                )
                                if (!tab.isBlank && !tab.isIncognito) {
                                    DropdownMenuItem(
                                        text = { Text("Save login") },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.Lock, contentDescription = null)
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            viewModel.openVaultWithPrefill(
                                                name = tab.title.ifBlank { tab.domain },
                                                url = tab.url
                                            )
                                        }
                                    )
                                }
                                if (tab.detectedVideos.isNotEmpty()) {
                                    DropdownMenuItem(
                                        text = { Text("Detected videos (${tab.detectedVideos.size})") },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.VideoLibrary, contentDescription = null)
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            viewModel.setShowDetectedVideosSheet(true)
                                        }
                                    )
                                }
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text("Copy link") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.ContentCopy, contentDescription = null)
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        viewModel.copyPlainText("Page URL", tab.url)
                                    }
                                )
                            }
                        }
                    }
                }

                if (tab.isLoading) {
                    LinearProgressIndicator(
                        progress = { (tab.progress / 100f).coerceIn(0.05f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = MaterialTheme.colorScheme.tertiary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerLow
                    )
                }
            }
        }

        if (showFindBar) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .testTag("browser_find_bar"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DisposableEffect(showFindBar, tab.id) {
                        val wv = viewModel.webViewPool.getExisting(tab.id)
                        wv?.setFindListener { activeOrdinal, numberOfMatches, _ ->
                            findActiveIndex = if (numberOfMatches > 0) activeOrdinal + 1 else 0
                            findTotalMatches = numberOfMatches
                        }
                        onDispose {
                            wv?.setFindListener(null)
                            wv?.clearMatches()
                        }
                    }
                    OutlinedTextField(
                        value = findQuery,
                        onValueChange = { query ->
                            findQuery = query
                            val wv = viewModel.webViewPool.getExisting(tab.id)
                            if (wv != null) {
                                if (query.isEmpty()) {
                                    wv.clearMatches()
                                    findActiveIndex = 0
                                    findTotalMatches = 0
                                } else {
                                    wv.findAllAsync(query)
                                }
                            }
                        },
                        placeholder = { Text("Find in page", style = MaterialTheme.typography.bodySmall) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            viewModel.webViewPool.getExisting(tab.id)?.findNext(true)
                        })
                    )
                    if (findQuery.isNotEmpty()) {
                        Text(
                            text = "$findActiveIndex/$findTotalMatches",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp)
                        )
                    }
                    IconButton(
                        onClick = { viewModel.webViewPool.getExisting(tab.id)?.findNext(false) },
                        enabled = findTotalMatches > 0,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Previous match", modifier = Modifier.size(20.dp))
                    }
                    IconButton(
                        onClick = { viewModel.webViewPool.getExisting(tab.id)?.findNext(true) },
                        enabled = findTotalMatches > 0,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Next match", modifier = Modifier.size(20.dp))
                    }
                    IconButton(
                        onClick = {
                            viewModel.webViewPool.getExisting(tab.id)?.clearMatches()
                            findQuery = ""
                            findActiveIndex = 0
                            findTotalMatches = 0
                            showFindBar = false
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close find bar", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        TranslationStatusBanner(
            state = tab.translationState,
            onViewOriginal = { viewModel.viewOriginalPage(tab.id) },
            onTranslateAgain = { viewModel.triggerTranslationExtraction(tab.id) }
        )

        AnimatedVisibility(visible = tab.detectedVideos.isNotEmpty() && !tab.isBlank) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { viewModel.setShowDetectedVideosSheet(true) }
                    .testTag("video_detected_banner"),
                color = MaterialTheme.colorScheme.secondaryContainer
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.VideoLibrary,
                        contentDescription = "Video detected",
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${tab.detectedVideos.size} downloadable video${if (tab.detectedVideos.size > 1) "s" else ""} detected",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "Review",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                tab.isBlank -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = if (tab.isIncognito) "Private tab ready" else "Ready to browse",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Enter an address above or return home to start.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(onClick = onGoHome) {
                            Text("Go Home")
                        }
                    }
                }

                tab.errorMessage != null -> {
                    PageErrorCard(
                        message = tab.errorMessage,
                        isSslError = tab.isSslError,
                        onRetry = { viewModel.reload() },
                        onGoHome = onGoHome
                    )
                }

                else -> {
                    key(tab.id) {
                        AndroidView(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("browser_webview"),
                            factory = { ctx ->
                                viewModel.webViewPool.getOrCreate(
                                    context = ctx,
                                    tab = tab,
                                    preferencesProvider = { viewModel.preferences.value },
                                    trackerBlocker = viewModel.trackerBlocker,
                                    onPageStarted = viewModel::onPageStarted,
                                    onPageFinished = viewModel::onPageFinished,
                                    onProgressChanged = viewModel::onProgressChanged,
                                    onTitleChanged = viewModel::onTitleChanged,
                                    onFaviconChanged = viewModel::onFaviconChanged,
                                    onTrackerBlocked = viewModel::onTrackerBlocked,
                                    onVideoDetected = viewModel::onVideoDetected,
                                    onError = viewModel::onPageError,
                                    onDownloadRequest = viewModel::onDownloadRequest,
                                    onTextBatchForTranslation = viewModel::handleTranslationTextBatch,
                                    onArticleExtracted = { _, origin, json ->
                                        viewModel.handleExtractedArticle(origin, json)
                                    },
                                    onExternalUrl = viewModel::onExternalUrl,
                                    onHistoryUpdated = viewModel::onHistoryUpdated,
                                    onShowFileChooser = onShowFileChooser,
                                    onShowCustomView = onShowCustomView,
                                    onHideCustomView = onHideCustomView
                                ).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                }
                            },
                            update = { _ -> }
                        )
                    }
                }
            }
        }

        val showLockedAutofillBanner = pageAutofillMatches.isNotEmpty() && dismissedAutofillDomain != tab.domain
        if ((activeUnlocked != null || showLockedAutofillBanner) && !editingUrl && !tab.isIncognito && !tab.isSslError) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                        .testTag("browser_autofill_banner"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Key,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    if (activeUnlocked != null) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (activeUnlocked.lastFillResult == "username") {
                                    "Fill password"
                                } else {
                                    "Autofill ready · ${activeUnlocked.meta.username}"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (activeUnlocked.revealPassword) activeUnlocked.password else "••••••••",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = if (activeUnlocked.revealPassword) FontFamily.Monospace else null
                                ),
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("browser_autofill_banner_password")
                            )
                        }
                        IconButton(
                            onClick = { viewModel.toggleUnlockedAutofillPasswordVisibility() },
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("browser_autofill_toggle_password")
                        ) {
                            Icon(
                                imageVector = if (activeUnlocked.revealPassword) {
                                    Icons.Outlined.VisibilityOff
                                } else {
                                    Icons.Outlined.Visibility
                                },
                                contentDescription = if (activeUnlocked.revealPassword) "Hide password" else "Show password",
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        TextButton(
                            onClick = { viewModel.fillWithUnlockedAutofill() },
                            modifier = Modifier.testTag("browser_autofill_banner_fill")
                        ) {
                            Text("Fill")
                        }
                        IconButton(
                            onClick = {
                                dismissedAutofillDomain = tab.domain
                                viewModel.clearUnlockedAutofill(tab.id)
                            },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss unlocked autofill",
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    } else {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (pageAutofillMatches.size == 1) {
                                    "Autofill saved login"
                                } else {
                                    "${pageAutofillMatches.size} saved logins available"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (pageAutofillMatches.size == 1) {
                                    pageAutofillMatches.first().username
                                } else {
                                    "Tap Fill to choose an account"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(
                            onClick = {
                                autofillMatches = pageAutofillMatches
                                if (pageAutofillMatches.size == 1) {
                                    onRequestAutofill(pageAutofillMatches)
                                } else {
                                    showAutofillDialog = true
                                }
                            },
                            modifier = Modifier.testTag("browser_autofill_banner_fill")
                        ) {
                            Text("Fill")
                        }
                        IconButton(
                            onClick = { dismissedAutofillDomain = tab.domain },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss autofill suggestion",
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { viewModel.goBack() },
                    enabled = tab.canGoBack,
                    modifier = Modifier.testTag("browser_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = if (tab.canGoBack) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant
                    )
                }
                IconButton(
                    onClick = { viewModel.goForward() },
                    enabled = tab.canGoForward,
                    modifier = Modifier.testTag("browser_forward_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = "Forward",
                        tint = if (tab.canGoForward) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant
                    )
                }
                IconButton(
                    onClick = { viewModel.reload() },
                    modifier = Modifier.testTag("browser_refresh_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "Refresh",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                IconButton(
                    onClick = onGoHome,
                    modifier = Modifier.testTag("browser_home_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Home,
                        contentDescription = "Home",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(76.dp))
    }

    if (pendingDownload != null) {
        val guessed = android.webkit.URLUtil.guessFileName(
            pendingDownload.url,
            pendingDownload.contentDisposition,
            pendingDownload.mimeType
        )
        AlertDialog(
            onDismissRequest = { viewModel.dismissDownloadPrompt() },
            title = { Text("Download file?", style = MaterialTheme.typography.headlineMedium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(guessed, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = if (pendingDownload.contentLength > 0) {
                            FileDownloadManager.formatBytes(pendingDownload.contentLength)
                        } else "Unknown size",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmPendingDownload(pendingDownload) }) {
                    Text("Download")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissDownloadPrompt() }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showVideosSheet) {
        ModalBottomSheet(onDismissRequest = { viewModel.setShowDetectedVideosSheet(false) }) {
            DetectedVideosSheetContent(
                videos = tab.detectedVideos,
                onDownload = { video ->
                    viewModel.downloadVideo(video)
                    viewModel.setShowDetectedVideosSheet(false)
                }
            )
        }
    }

    if (showSiteSettingsDialog && tab.domain.isNotBlank()) {
        val currentOverride = preferences.siteOverrideFor(tab.domain)
        var trackerBlocked by remember(tab.domain, currentOverride, preferences.trackerBlockingEnabled) {
            mutableStateOf(currentOverride?.trackerBlocking ?: preferences.trackerBlockingEnabled)
        }
        var jsEnabled by remember(tab.domain, currentOverride, preferences.javascriptEnabled) {
            mutableStateOf(currentOverride?.javascript ?: preferences.javascriptEnabled)
        }
        var block3pCookies by remember(tab.domain, currentOverride, preferences.blockThirdPartyCookies) {
            mutableStateOf(currentOverride?.blockThirdPartyCookies ?: preferences.blockThirdPartyCookies)
        }
        var desktopSite by remember(tab.domain, currentOverride, tab.desktopMode) {
            mutableStateOf(currentOverride?.desktopMode ?: tab.desktopMode)
        }

        AlertDialog(
            onDismissRequest = { showSiteSettingsDialog = false },
            title = { Text("Site settings · ${tab.domain}", style = MaterialTheme.typography.titleLarge) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { trackerBlocked = !trackerBlocked },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Block trackers", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        androidx.compose.material3.Switch(checked = trackerBlocked, onCheckedChange = { trackerBlocked = it })
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { jsEnabled = !jsEnabled },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("JavaScript", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        androidx.compose.material3.Switch(checked = jsEnabled, onCheckedChange = { jsEnabled = it })
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { block3pCookies = !block3pCookies },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Block 3P cookies", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        androidx.compose.material3.Switch(checked = block3pCookies, onCheckedChange = { block3pCookies = it })
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { desktopSite = !desktopSite },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Desktop site", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        androidx.compose.material3.Switch(checked = desktopSite, onCheckedChange = { desktopSite = it })
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showSiteSettingsDialog = false
                        viewModel.setSiteOverride(
                            tab.domain,
                            app.zenbrowser.android.data.SitePrivacyOverride(
                                trackerBlocking = if (trackerBlocked != preferences.trackerBlockingEnabled) trackerBlocked else null,
                                javascript = if (jsEnabled != preferences.javascriptEnabled) jsEnabled else null,
                                blockThirdPartyCookies = if (block3pCookies != preferences.blockThirdPartyCookies) block3pCookies else null,
                                desktopMode = if (desktopSite != tab.desktopMode) desktopSite else null
                            )
                        )
                    }
                ) {
                    Text("Save & Reload")
                }
            },
            dismissButton = {
                Row {
                    if (currentOverride != null) {
                        TextButton(
                            onClick = {
                                showSiteSettingsDialog = false
                                viewModel.removeSiteOverride(tab.domain)
                            }
                        ) {
                            Text("Reset", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    TextButton(onClick = { showSiteSettingsDialog = false }) {
                        Text("Cancel")
                    }
                }
            }
        )
    }

    if (showAutofillDialog && autofillMatches.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showAutofillDialog = false },
            title = { Text("Select login", style = MaterialTheme.typography.headlineMedium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Biometric verification is required before filling ${tab.domain}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    autofillMatches.forEach { meta ->
                        EditorialCard(
                            modifier = Modifier.clickable {
                                showAutofillDialog = false
                                onRequestAutofill(listOf(meta))
                            }
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(meta.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    meta.username,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showAutofillDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun TranslationStatusBanner(
    state: TranslationUiState,
    onViewOriginal: () -> Unit,
    onTranslateAgain: () -> Unit
) {
    val show = when (state) {
        is TranslationUiState.Idle, is TranslationUiState.AlreadyEnglish -> false
        else -> true
    }
    AnimatedVisibility(visible = show) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.primaryContainer
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Translate,
                    contentDescription = "Translation status",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                val message = when (state) {
                    TranslationUiState.Detecting -> "Detecting page language…"
                    is TranslationUiState.DownloadingModel -> "Downloading ${state.languageName} model (on-device)…"
                    is TranslationUiState.Translating -> "Translating from ${state.languageName}…"
                    is TranslationUiState.Translated -> "Translated from ${state.sourceLanguageName} · On-device"
                    is TranslationUiState.ShowingOriginal -> "Showing original (${state.sourceLanguageName})"
                    is TranslationUiState.Unsupported -> "${state.languageTag} translation unavailable offline"
                    is TranslationUiState.Error -> state.message
                    else -> ""
                }
                Text(
                    text = message,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                when (state) {
                    is TranslationUiState.Translated -> TextButton(onClick = onViewOriginal) {
                        Text("Original")
                    }
                    is TranslationUiState.ShowingOriginal, is TranslationUiState.Error -> TextButton(onClick = onTranslateAgain) {
                        Text("Translate")
                    }
                    else -> Unit
                }
            }
        }
    }
}

@Composable
private fun PageErrorCard(
    message: String,
    isSslError: Boolean,
    onRetry: () -> Unit,
    onGoHome: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = if (isSslError) Icons.Rounded.GppBad else Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(44.dp)
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = if (isSslError) "Connection not private" else "Page could not load",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (isSslError) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "For your security, certificate errors cannot be bypassed in this browser.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!isSslError) {
                Button(onClick = onRetry) { Text("Try again") }
            }
            TextButton(onClick = onGoHome) { Text("Return home") }
        }
    }
}

@Composable
private fun DetectedVideosSheetContent(
    videos: List<DetectedVideo>,
    onDownload: (DetectedVideo) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Detected media", style = MaterialTheme.typography.headlineMedium)
        Text(
            text = "YouTube pages and unencrypted, directly accessible video files are listed. DRM-protected streams are never bypassed.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        videos.forEach { video ->
            EditorialCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            video.filename,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "${video.formatLabel} · ${video.sourceDomain}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (video.note.isNotBlank()) {
                            Text(
                                video.note,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                    if (!video.requiresExtractor) {
                        TextButton(onClick = { onDownload(video) }) {
                            Text("Download")
                        }
                    }
                }
                if (video.requiresExtractor) {
                    var selectedQuality by remember(video.url) { mutableStateOf(video.quality) }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        VideoQualityChips(
                            selected = selectedQuality,
                            onSelect = { selectedQuality = it }
                        )
                        Button(
                            onClick = { onDownload(video.copy(quality = selectedQuality)) },
                            modifier = Modifier.testTag("sheet_platform_download_button")
                        ) {
                            Text(if (selectedQuality.audioOnly) "Download audio" else "Download video")
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(20.dp))
    }
}
