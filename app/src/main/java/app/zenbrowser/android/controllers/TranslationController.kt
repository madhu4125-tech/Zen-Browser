package app.zenbrowser.android.controllers

import app.zenbrowser.android.browser.BrowserWebViewPool
import app.zenbrowser.android.browser.SearchHandler
import app.zenbrowser.android.browser.TabManager
import app.zenbrowser.android.data.BrowserPreferences
import app.zenbrowser.android.translation.PageTranslator
import app.zenbrowser.android.translation.ReaderArticle
import app.zenbrowser.android.translation.TranslationManager
import app.zenbrowser.android.translation.TranslationUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates per-tab on-device ML Kit translation jobs, language model management,
 * and Reading Mode article extraction.
 */
class TranslationController(
    private val scope: CoroutineScope,
    private val translationManager: TranslationManager,
    private val tabManager: TabManager,
    private val webViewPool: BrowserWebViewPool,
    private val preferencesProvider: () -> BrowserPreferences,
    private val onEmitMessage: (String) -> Unit
) {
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

    private val autoTranslateAttemptedUrls = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val translationJobsByTab = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private var readerExtractionJob: Job? = null
    @Volatile private var activeExtractionUrl: String? = null

    fun clearAttempted(tabId: String, url: String) {
        autoTranslateAttemptedUrls.remove("$tabId:$url")
    }

    fun cancelTabJob(tabId: String) {
        translationJobsByTab.remove(tabId)?.cancel()
        val prefix = "$tabId:"
        autoTranslateAttemptedUrls.removeIf { it.startsWith(prefix) }
    }

    fun cancelAll() {
        translationJobsByTab.values.forEach { it.cancel() }
        translationJobsByTab.clear()
        readerExtractionJob?.cancel()
        readerExtractionJob = null
        autoTranslateAttemptedUrls.clear()
    }

    fun maybeAutoTranslate(tabId: String, url: String) {
        if (!preferencesProvider().autoTranslateEnabled) return
        val key = "$tabId:$url"
        if (autoTranslateAttemptedUrls.add(key)) {
            triggerTranslationExtraction(tabId)
        }
    }

    fun triggerTranslationExtraction(tabId: String) {
        val wv = webViewPool.getExisting(tabId) ?: return
        tabManager.updateTab(tabId) { it.copy(translationState = TranslationUiState.Detecting) }
        wv.evaluateJavascript(PageTranslator.EXTRACT_TEXT_NODES_JS, null)
    }

    fun handleTranslationTextBatch(tabId: String, originUrl: String, jsonPayload: String) {
        // Track translation jobs per tab so translating tab B never cancels tab A.
        translationJobsByTab.remove(tabId)?.cancel()
        val job = scope.launch {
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
                wifiOnly = preferencesProvider().wifiOnlyTranslationModels
            )
            refreshDownloadedModels()

            val translator = translatorResult.getOrElse { err ->
                tabManager.updateTab(tabId) {
                    it.copy(
                        translationState = TranslationUiState.Error(
                            err.message ?: "Could not download $langName model."
                        )
                    )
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
        translationJobsByTab[tabId] = job
        job.invokeOnCompletion {
            translationJobsByTab.remove(tabId, job)
        }
    }

    fun viewOriginalPage(tabId: String) {
        val tab = tabManager.findTab(tabId) ?: return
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
        scope.launch {
            _downloadedModels.value = translationManager.getDownloadedLanguageCodes()
        }
    }

    fun deleteTranslationModel(code: String) {
        scope.launch {
            val ok = translationManager.deleteModel(code)
            refreshDownloadedModels()
            onEmitMessage(if (ok) "Removed language model." else "Could not remove model.")
        }
    }

    fun extractArticleForActiveTab() {
        readerExtractionJob?.cancel()
        readerExtractionJob = null
        val tab = tabManager.activeTab ?: return
        val wv = webViewPool.getExisting(tab.id)
        if (wv == null || tab.url.isBlank()) {
            activeExtractionUrl = null
            _readerArticle.value = null
            _isLoadingReader.value = false
            return
        }
        activeExtractionUrl = tab.url
        _isLoadingReader.value = true
        _readerTranslated.value = null
        _readerShowingTranslated.value = false
        _readerLanguageTag.value = null
        wv.evaluateJavascript(PageTranslator.EXTRACT_ARTICLE_JS, null)
    }

    fun handleExtractedArticle(originUrl: String, jsonPayload: String) {
        val expectedUrl = activeExtractionUrl
        if (expectedUrl != null && !SearchHandler.isExactOriginMatch(expectedUrl, originUrl)) {
            return
        }
        readerExtractionJob?.cancel()
        readerExtractionJob = scope.launch {
            val article = withContext(Dispatchers.Default) {
                PageTranslator.parseArticle(originUrl, jsonPayload)
            }
            if (activeExtractionUrl != expectedUrl) return@launch
            _readerArticle.value = article
            _isLoadingReader.value = false
            if (article != null && article.paragraphs.isNotEmpty()) {
                val sample = (listOf(article.title) + article.paragraphs.take(6).map { it.text }).joinToString(" ")
                val tag = translationManager.detectLanguage(sample)
                _readerLanguageTag.value = tag
                if (preferencesProvider().autoTranslateEnabled && tag != null && !translationManager.isEnglish(tag)) {
                    translateReaderArticle(article, tag)
                }
            }
        }
    }

    private suspend fun translateReaderArticle(article: ReaderArticle, languageTag: String) {
        val mlCode = translationManager.toTranslateLanguage(languageTag) ?: return
        val translator = translationManager.ensureModelDownloaded(
            mlCode,
            preferencesProvider().wifiOnlyTranslationModels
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
            scope.launch {
                val sample = (listOf(article.title) + article.paragraphs.take(6).map { it.text }).joinToString(" ")
                val tag = _readerLanguageTag.value ?: translationManager.detectLanguage(sample)
                if (tag != null && !translationManager.isEnglish(tag)) {
                    onEmitMessage("Translating article on device…")
                    translateReaderArticle(article, tag)
                } else {
                    onEmitMessage("Article is already in English.")
                }
            }
        }
    }
}
