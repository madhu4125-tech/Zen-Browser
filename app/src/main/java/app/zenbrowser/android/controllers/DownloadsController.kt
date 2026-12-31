package app.zenbrowser.android.controllers

import app.zenbrowser.android.browser.PendingDownloadPrompt
import app.zenbrowser.android.browser.TabManager
import app.zenbrowser.android.data.BrowserPreferences
import app.zenbrowser.android.data.DownloadEntity
import app.zenbrowser.android.data.DownloadKind
import app.zenbrowser.android.downloads.DetectedVideo
import app.zenbrowser.android.downloads.FileDownloadManager
import app.zenbrowser.android.downloads.VideoDownloadManager
import app.zenbrowser.android.downloads.VideoInspectResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates file downloads, Cookie/Referer forwarding (suppressed in private tabs),
 * HLS segment downloads, polling, and video URL inspection.
 */
class DownloadsController(
    private val scope: CoroutineScope,
    private val fileDownloadManager: FileDownloadManager,
    private val videoDownloadManager: VideoDownloadManager,
    private val tabManager: TabManager,
    private val preferencesProvider: () -> BrowserPreferences,
    private val onEmitMessage: (String) -> Unit,
    /**
     * Starts an extractor-based (YouTube) download in the foreground service so it survives
     * the app going to the background and can be cancelled from its notification.
     * When null, the download runs in-process and is tied to the ViewModel's lifetime.
     */
    private val platformDownloadLauncher: ((DetectedVideo) -> Unit)? = null
) {
    private val _pendingDownloadPrompt = MutableStateFlow<PendingDownloadPrompt?>(null)
    val pendingDownloadPrompt: StateFlow<PendingDownloadPrompt?> = _pendingDownloadPrompt.asStateFlow()

    private val _showDetectedVideosSheet = MutableStateFlow(false)
    val showDetectedVideosSheet: StateFlow<Boolean> = _showDetectedVideosSheet.asStateFlow()

    private val _videoInspectState = MutableStateFlow<VideoInspectResult?>(null)
    val videoInspectState: StateFlow<VideoInspectResult?> = _videoInspectState.asStateFlow()

    private val _isInspectingVideo = MutableStateFlow(false)
    val isInspectingVideo: StateFlow<Boolean> = _isInspectingVideo.asStateFlow()

    private var downloadPollJob: Job? = null

    fun startPolling() {
        downloadPollJob?.cancel()
        downloadPollJob = scope.launch {
            while (isActive) {
                withContext(Dispatchers.IO) {
                    fileDownloadManager.refreshActiveDownloads()
                }
                delay(1500L)
            }
        }
    }

    fun refreshNow() {
        scope.launch(Dispatchers.IO) {
            fileDownloadManager.refreshActiveDownloads()
        }
    }

    fun stopPolling() {
        downloadPollJob?.cancel()
    }

    fun onDownloadRequest(prompt: PendingDownloadPrompt) {
        if (preferencesProvider().askBeforeDownload) {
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
        scope.launch {
            val res = fileDownloadManager.enqueueDownload(
                url = prompt.url,
                mimeType = prompt.mimeType,
                contentDisposition = prompt.contentDisposition,
                kind = DownloadKind.FILE,
                userAgent = prompt.userAgent,
                referer = prompt.referer,
                includeCookies = prompt.includeCookies
            )
            onEmitMessage(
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
        val active = tabManager.activeTab
        val includeCookies = active?.isIncognito != true
        val referer = if (includeCookies) active?.url?.takeIf { it.isNotBlank() } else null
        val launcher = platformDownloadLauncher
        if (video.requiresExtractor && launcher != null) {
            val started = runCatching { launcher(video) }.isSuccess
            onEmitMessage(
                if (started) {
                    "${video.quality.label} download started. Track or cancel it in Downloads."
                } else {
                    "Could not start the download service. Keep the app open and try again."
                }
            )
            return
        }
        if (video.requiresExtractor) {
            onEmitMessage("Preparing ${video.quality.label} download. Progress is shown in Downloads.")
        }
        scope.launch {
            val res = videoDownloadManager.startVideoDownload(
                video = video,
                referer = referer,
                includeCookies = includeCookies
            )
            onEmitMessage(
                res.fold(
                    onSuccess = {
                        if (video.isStreamPlaylist || video.requiresExtractor) "Saved ${it.filename}"
                        else "Downloading video ${it.filename}"
                    },
                    onFailure = { it.message ?: "Video download failed." }
                )
            )
        }
    }

    fun inspectManualVideoUrl(rawUrl: String) {
        scope.launch {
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
            onEmitMessage("Cannot open file securely (no content URI or compatible app).")
        }
    }

    fun shareDownloadFile(item: DownloadEntity) {
        if (!fileDownloadManager.shareDownloadedFile(item)) {
            onEmitMessage("Cannot share file securely (no content URI or compatible app).")
        }
    }

    fun retryDownload(item: DownloadEntity) {
        val isExtractorVideo = item.kind == DownloadKind.VIDEO.name &&
            app.zenbrowser.android.downloads.PlatformVideoSupport.isSupportedPage(item.url)
        val isHls = item.kind == DownloadKind.VIDEO.name &&
            item.url.substringBefore('?').substringBefore('#').endsWith(".m3u8", ignoreCase = true)
        if (isExtractorVideo || isHls) {
            scope.launch(Dispatchers.IO) { fileDownloadManager.removeRecord(item) }
            downloadVideo(
                DetectedVideo(
                    url = item.url,
                    filename = item.filename,
                    mimeType = item.mimeType.ifBlank { if (isHls) "application/vnd.apple.mpegurl" else "video/mp4" },
                    sourceDomain = item.sourceDomain,
                    formatLabel = if (isHls) "HLS" else "Video",
                    isStreamPlaylist = isHls,
                    requiresExtractor = isExtractorVideo
                )
            )
            return
        }
        val active = tabManager.activeTab
        val includeCookies = active?.isIncognito != true
        scope.launch {
            val kind = runCatching { DownloadKind.valueOf(item.kind) }.getOrDefault(DownloadKind.FILE)
            val res = fileDownloadManager.enqueueDownload(
                url = item.url,
                suggestedFilename = item.filename,
                mimeType = item.mimeType.takeIf { it.isNotBlank() },
                kind = kind,
                includeCookies = includeCookies
            )
            onEmitMessage(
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

    fun cancelDownload(item: DownloadEntity) {
        scope.launch(Dispatchers.IO) {
            if (fileDownloadManager.cancelDownload(item)) {
                onEmitMessage("Cancelled ${item.filename}")
            }
        }
    }

    fun removeDownloadRecord(item: DownloadEntity) {
        scope.launch(Dispatchers.IO) {
            val isActive = item.status == app.zenbrowser.android.data.DownloadStatus.DOWNLOADING.name ||
                item.status == app.zenbrowser.android.data.DownloadStatus.QUEUED.name
            fileDownloadManager.removeRecord(item, deleteSystemEntry = isActive)
        }
    }
}
