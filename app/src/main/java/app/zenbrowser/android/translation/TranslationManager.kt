package app.zenbrowser.android.translation

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import java.util.Locale

sealed interface TranslationUiState {
    data object Idle : TranslationUiState
    data object Detecting : TranslationUiState
    data class AlreadyEnglish(val languageTag: String = "en") : TranslationUiState
    data class DownloadingModel(val languageCode: String, val languageName: String) : TranslationUiState
    data class Translating(val languageCode: String, val languageName: String) : TranslationUiState
    data class Translated(
        val sourceLanguageCode: String,
        val sourceLanguageName: String,
        val translatedBlocks: Int
    ) : TranslationUiState
    data class ShowingOriginal(
        val sourceLanguageCode: String,
        val sourceLanguageName: String
    ) : TranslationUiState
    data class Unsupported(val languageTag: String) : TranslationUiState
    data class Error(val message: String) : TranslationUiState
}

/**
 * On-device language identification and translation manager powered by Google ML Kit.
 * Page text never leaves the device for cloud translation services.
 */
class TranslationManager {

    private val languageIdentifier by lazy {
        LanguageIdentification.getClient(
            LanguageIdentificationOptions.Builder()
                .setConfidenceThreshold(0.55f)
                .build()
        )
    }

    private val translatorCache = mutableMapOf<String, Translator>()
    private val cacheMutex = Mutex()
    private val modelManager by lazy { RemoteModelManager.getInstance() }

    suspend fun detectLanguage(sampleText: String): String? {
        val cleaned = sampleText.trim().take(1500)
        if (cleaned.length < 18) return null
        return runCatching {
            val tag = languageIdentifier.identifyLanguage(cleaned).await()
            if (tag == "und" || tag.isBlank()) null else tag.lowercase(Locale.ROOT)
        }.getOrNull()
    }

    fun isEnglish(languageTag: String?): Boolean {
        if (languageTag.isNullOrBlank()) return true
        return languageTag.lowercase(Locale.ROOT).substringBefore('-') == "en"
    }

    fun toTranslateLanguage(bcp47Tag: String): String? {
        val primary = bcp47Tag.lowercase(Locale.ROOT).substringBefore('-')
        return TranslateLanguage.fromLanguageTag(primary)
    }

    fun displayLanguageName(code: String): String {
        return Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH)
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ENGLISH) else it.toString() }
            .ifBlank { code.uppercase(Locale.ROOT) }
    }

    suspend fun getDownloadedLanguageCodes(): Set<String> {
        return runCatching {
            modelManager.getDownloadedModels(TranslateRemoteModel::class.java)
                .await()
                .map { it.language }
                .toSet()
        }.getOrDefault(emptySet())
    }

    suspend fun deleteModel(languageCode: String): Boolean {
        return runCatching {
            val model = TranslateRemoteModel.Builder(languageCode).build()
            modelManager.deleteDownloadedModel(model).await()
            cacheMutex.withLock {
                translatorCache.remove(languageCode)?.close()
            }
            true
        }.getOrDefault(false)
    }

    suspend fun ensureModelDownloaded(
        sourceLanguageCode: String,
        wifiOnly: Boolean
    ): Result<Translator> {
        return runCatching {
            val translator = cacheMutex.withLock {
                translatorCache.getOrPut(sourceLanguageCode) {
                    val options = TranslatorOptions.Builder()
                        .setSourceLanguage(sourceLanguageCode)
                        .setTargetLanguage(TranslateLanguage.ENGLISH)
                        .build()
                    Translation.getClient(options)
                }
            }
            val conditionsBuilder = DownloadConditions.Builder()
            if (wifiOnly) {
                conditionsBuilder.requireWifi()
            }
            translator.downloadModelIfNeeded(conditionsBuilder.build()).await()
            translator
        }
    }

    suspend fun translateBatch(
        translator: Translator,
        texts: List<String>
    ): List<String> {
        val results = ArrayList<String>(texts.size)
        for (text in texts) {
            if (text.isBlank()) {
                results.add(text)
            } else {
                val translated = runCatching { translator.translate(text).await() }.getOrDefault(text)
                results.add(translated)
            }
        }
        return results
    }

    suspend fun translateSingleText(
        text: String,
        wifiOnly: Boolean
    ): Pair<String?, String> {
        val detected = detectLanguage(text) ?: return null to text
        if (isEnglish(detected)) return detected to text
        val mlKitCode = toTranslateLanguage(detected) ?: return detected to text
        val translator = ensureModelDownloaded(mlKitCode, wifiOnly).getOrNull() ?: return detected to text
        val translated = runCatching { translator.translate(text).await() }.getOrDefault(text)
        return detected to translated
    }

    fun close() {
        runCatching { languageIdentifier.close() }
        translatorCache.values.forEach { runCatching { it.close() } }
        translatorCache.clear()
    }
}
