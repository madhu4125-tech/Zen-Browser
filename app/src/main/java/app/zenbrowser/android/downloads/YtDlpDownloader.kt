package app.zenbrowser.android.downloads

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import app.zenbrowser.android.data.BrowserRepository
import app.zenbrowser.android.data.DownloadEntity
import app.zenbrowser.android.data.DownloadKind
import app.zenbrowser.android.data.DownloadStatus
import app.zenbrowser.android.diagnostics.CrashLogManager
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/** Thrown (and reported as a failed Result) when the user cancels a running download. */
class DownloadCancelledException : IllegalStateException("Download cancelled.")

/**
 * Classifies yt-dlp failures inspired by Maglev's `ReaderFailure.kt`.
 * `youtubedl-android` wraps `ProcessBuilder.start`'s IOException in `YoutubeDLException`.
 */
enum class VideoEngineFailure {
    LAUNCH_FAILED,
    SITE_OR_NETWORK,
    CANCELLED
}

/**
 * Resolves and downloads supported single-video pages (YouTube, Instagram Reels, X, TikTok, etc.)
 * through the bundled yt-dlp engine (youtubedl-android). This is the ONLY class that touches the
 * yt-dlp library, so a library upgrade or API change stays contained here.
 *
 * No cookies or sign-in data from the browser are ever passed to yt-dlp, so private tabs
 * leak nothing to it.
 */
class YtDlpDownloader(
    context: Context,
    private val repository: BrowserRepository
) {
    private val appContext: Context = context.applicationContext
    private val initMutex = Mutex()
    /** Prevents updating the yt-dlp binary while another download/info read is running. */
    private val engineLock = ReentrantReadWriteLock()

    @Volatile private var initialized = false
    @Volatile private var engineUpdateAttempted = false

    /** Downloads currently running, keyed by Room row id -> yt-dlp process id. */
    private val activeProcesses = ConcurrentHashMap<Long, String>()
    private val cancelRequested: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    /** Live yt-dlp percentage (0..100) keyed by Room row id for in-app progress bars. */
    private val _liveProgress = MutableStateFlow<Map<Long, Int>>(emptyMap())
    val liveProgress: StateFlow<Map<Long, Int>> = _liveProgress.asStateFlow()

    private fun processIdFor(rowId: Long) = "zen-ytdlp-$rowId"

    companion object {
        fun classifyFailure(error: Throwable): VideoEngineFailure = when {
            error is DownloadCancelledException || error is CancellationException ->
                VideoEngineFailure.CANCELLED
            error is YoutubeDLException && error.cause is IOException ->
                VideoEngineFailure.LAUNCH_FAILED
            else ->
                VideoEngineFailure.SITE_OR_NETWORK
        }
    }

    /**
     * Cancels a running download. Safe to call at any point, including before yt-dlp has started:
     * the request is remembered and checked again before the process launches.
     * Returns false only when no such download is active.
     */
    fun cancel(rowId: Long): Boolean {
        val processId = activeProcesses[rowId] ?: return false
        cancelRequested.add(rowId)
        try {
            YoutubeDL.getInstance().destroyProcessById(processId)
        } catch (_: Throwable) {
            // Process may not have started yet; the cancel flag is checked before it does.
        }
        return true
    }

    private suspend fun ensureReady() {
        if (initialized) return
        initMutex.withLock {
            if (initialized) return
            withContext(Dispatchers.IO) {
                YoutubeDL.getInstance().init(appContext)
                FFmpeg.getInstance().init(appContext)
            }
            initialized = true
        }
    }

    /**
     * Updates the yt-dlp engine safely under a write lock so no concurrent read/download races
     * with the binary swap. Called at most once per process after a download failure.
     */
    private suspend fun updateEngineOnce(): Boolean = withContext(Dispatchers.IO) {
        if (engineUpdateAttempted) return@withContext false
        engineUpdateAttempted = true
        try {
            engineLock.write {
                YoutubeDL.getInstance().updateYoutubeDL(appContext)
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
    }

    /** Best-effort title lookup for the inspect screen. Returns null on any failure. */
    suspend fun fetchTitle(url: String): String? {
        val canonical = PlatformVideoSupport.canonicalUrl(url) ?: return null
        return try {
            ensureReady()
            val title: String? = withContext(Dispatchers.IO) {
                engineLock.read {
                    YoutubeDL.getInstance().getInfo(canonical).title
                }
            }
            if (title.isNullOrBlank()) null else title
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            runCatching { CrashLogManager.logNonFatal(appContext, "yt-dlp title lookup", t) }
            null
        }
    }

    /**
     * @param onStarted called once with the Room row id as soon as the download is recorded,
     *        which is the id [cancel] expects.
     * @param onProgress called with yt-dlp's percent (0-100) on every progress line.
     */
    suspend fun download(
        video: DetectedVideo,
        onStarted: ((Long) -> Unit)? = null,
        onProgress: ((Float) -> Unit)? = null
    ): Result<DownloadEntity> = withContext(Dispatchers.IO) {
        val canonical = PlatformVideoSupport.canonicalUrl(video.url)
            ?: return@withContext Result.failure(
                IllegalArgumentException("Only supported single-video links are allowed.")
            )

        var entity: DownloadEntity? = null
        var workDir: File? = null
        var pendingUri: Uri? = null
        var legacyFile: File? = null
        var trackedRowId = -1L

        try {
            // Record the download first so it is visible immediately and any later failure
            // (including the engine failing to start) is attached to this row with its message.
            val initial = DownloadEntity(
                systemDownloadId = 0L,
                filename = FileDownloadManager.sanitizeFilename(video.filename, DownloadKind.VIDEO),
                url = canonical,
                sourceDomain = video.sourceDomain.ifBlank { "youtube.com" },
                mimeType = video.quality.mimeType,
                kind = DownloadKind.VIDEO.name,
                status = DownloadStatus.DOWNLOADING.name
            )
            val rowId = repository.insertDownload(initial)
            var active = initial.copy(id = rowId)
            entity = active
            trackedRowId = rowId
            activeProcesses[rowId] = processIdFor(rowId)
            onStarted?.invoke(rowId)

            ensureReady()
            val dir = File(appContext.cacheDir, "ytdlp/${System.nanoTime()}").also { it.mkdirs() }
            workDir = dir

            var lastEmit = 0L
            var pendingDbUpdate: kotlinx.coroutines.Job? = null
            val onProgressLine: (Float, String) -> Unit = { percent, line ->
                if (percent >= 0f) {
                    val pct = percent.toInt().coerceIn(0, 100)
                    _liveProgress.update { current ->
                        if (current[rowId] == pct) current else current + (rowId to pct)
                    }
                    onProgress?.invoke(percent)
                }
                val now = System.currentTimeMillis()
                if (percent >= 0f && now - lastEmit > 700) {
                    lastEmit = now
                    val total = PlatformVideoSupport.parseTotalBytes(line) ?: active.totalBytes
                    val done = if (total > 0) (total * (percent / 100f)).toLong() else active.bytesDownloaded
                    val snapshot = active.copy(bytesDownloaded = done, totalBytes = total)
                    active = snapshot
                    entity = snapshot
                    if (pendingDbUpdate?.isActive != true) {
                        pendingDbUpdate = kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                            runCatching { repository.updateDownload(snapshot) }
                        }
                    }
                }
            }

            if (rowId in cancelRequested) throw DownloadCancelledException()

            try {
                runYtDlp(canonical, video.quality, dir, rowId, onProgressLine)
            } catch (first: CancellationException) {
                throw first
            } catch (first: DownloadCancelledException) {
                throw first
            } catch (first: Exception) {
                if (rowId in cancelRequested) throw DownloadCancelledException()
                // Most failures are YouTube-side changes. Update yt-dlp once and retry once.
                if (updateEngineOnce()) {
                    if (rowId in cancelRequested) throw DownloadCancelledException()
                    runYtDlp(canonical, video.quality, dir, rowId, onProgressLine)
                } else {
                    throw first
                }
            }
            // A cancelled process can exit without an exception; never publish a partial file.
            if (rowId in cancelRequested) throw DownloadCancelledException()
            pendingDbUpdate?.cancel()

            val produced = dir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") && !it.name.endsWith(".temp") }
                ?.maxByOrNull { it.length() }
                ?: throw IllegalStateException("yt-dlp finished but produced no file.")

            val finalName = FileDownloadManager.sanitizeFilename(produced.name, DownloadKind.VIDEO)
            val mime = FileDownloadManager.guessMimeFromFilename(finalName) ?: "application/octet-stream"

            val target = openOutputTarget(finalName, mime)
            pendingUri = target.pendingUri
            legacyFile = target.legacyFile
            target.stream.use { out -> produced.inputStream().use { it.copyTo(out) } }
            finalizeOutputTarget(pendingUri)
            pendingUri = null

            val completed = active.copy(
                filename = target.displayName,
                mimeType = mime,
                status = DownloadStatus.COMPLETED.name,
                bytesDownloaded = produced.length(),
                totalBytes = produced.length(),
                localUri = target.uriString,
                errorMessage = ""
            )
            entity = completed
            repository.updateDownload(completed)
            Result.success(completed)
        } catch (e: CancellationException) {
            cleanupPartial(pendingUri, legacyFile)
            entity?.let { runCatching { repository.updateDownload(it.copy(status = DownloadStatus.CANCELLED.name)) } }
            throw e
        } catch (t: Throwable) {
            cleanupPartial(pendingUri, legacyFile)
            val wasCancelled = t is DownloadCancelledException ||
                (trackedRowId >= 0 && trackedRowId in cancelRequested)
            if (wasCancelled) {
                entity?.let {
                    runCatching {
                        repository.updateDownload(
                            it.copy(status = DownloadStatus.CANCELLED.name, errorMessage = "Cancelled")
                        )
                    }
                }
                return@withContext Result.failure(DownloadCancelledException())
            }
            runCatching { CrashLogManager.logNonFatal(appContext, "yt-dlp download", t) }
            val message = friendlyError(t)
            entity?.let {
                runCatching {
                    repository.updateDownload(
                        it.copy(status = DownloadStatus.FAILED.name, errorMessage = message)
                    )
                }
            }
            Result.failure(IllegalStateException(message, t))
        } finally {
            if (trackedRowId >= 0) {
                activeProcesses.remove(trackedRowId)
                cancelRequested.remove(trackedRowId)
                _liveProgress.update { current -> current - trackedRowId }
            }
            workDir?.let { runCatching { it.deleteRecursively() } }
        }
    }

    private fun runYtDlp(
        url: String,
        quality: VideoQuality,
        workDir: File,
        rowId: Long,
        onProgress: (Float, String) -> Unit
    ) {
        val request = YoutubeDLRequest(url).apply {
            addOption("--no-playlist")
            addOption("--no-mtime")
            addOption("-o", "${workDir.absolutePath}/%(title).100s [%(id)s].%(ext)s")
            addOption("-f", quality.formatSelector)
            if (quality.audioOnly) {
                if (quality.outputExt == "mp3") {
                    addOption("-x")
                    addOption("--audio-format", "mp3")
                    addOption("--audio-quality", "0")
                } else {
                    addOption("-x")
                    addOption("--audio-format", quality.outputExt)
                }
            } else {
                addOption("--merge-output-format", "mp4")
            }
        }
        engineLock.read {
            YoutubeDL.getInstance().execute(request, processIdFor(rowId)) { progress, _, line ->
                onProgress(progress, line)
            }
        }
    }

    // --- Output storage (same approach as HlsDownloader: MediaStore on Q+, FileProvider below) ---

    private data class OutputTarget(
        val stream: java.io.OutputStream,
        val uriString: String,
        val displayName: String,
        val pendingUri: Uri? = null,
        val legacyFile: File? = null
    )

    private fun openOutputTarget(filename: String, mimeType: String): OutputTarget {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, filename)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = appContext.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Could not create destination file in Downloads.")
            val stream = appContext.contentResolver.openOutputStream(uri)
                ?: throw IllegalStateException("Could not open output stream for Downloads file.")
            return OutputTarget(stream, uri.toString(), filename, pendingUri = uri)
        }
        val dir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: appContext.filesDir
        if (!dir.exists()) dir.mkdirs()
        var file = File(dir, filename)
        if (file.exists()) {
            val base = filename.substringBeforeLast('.', filename)
            val ext = filename.substringAfterLast('.', "")
            file = File(dir, "$base-${System.currentTimeMillis()}${if (ext.isNotEmpty()) ".$ext" else ""}")
        }
        val contentUri = runCatching {
            FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file)
        }.getOrNull()?.toString().orEmpty()
        return OutputTarget(file.outputStream(), contentUri, file.name, legacyFile = file)
    }

    private fun finalizeOutputTarget(pendingUri: Uri?) {
        if (pendingUri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            appContext.contentResolver.update(pendingUri, values, null, null)
        }
    }

    private fun cleanupPartial(pendingUri: Uri?, legacyFile: File?) {
        pendingUri?.let { runCatching { appContext.contentResolver.delete(it, null, null) } }
        legacyFile?.let { runCatching { if (it.exists()) it.delete() } }
    }

    private fun friendlyError(t: Throwable): String {
        if (classifyFailure(t) == VideoEngineFailure.LAUNCH_FAILED) {
            return "Video engine failed to launch. Try clearing app cache or reinstalling."
        }
        // Walk the cause chain so a wrapped library error still yields a useful message.
        val chain = generateSequence(t) { it.cause }.take(5).toList()
        val raw = chain.firstNotNullOfOrNull { it.message?.takeIf { m -> m.isNotBlank() } }.orEmpty()
        val line = raw.lineSequence().firstOrNull { it.contains("ERROR", ignoreCase = true) }
            ?: raw.lineSequence().firstOrNull { it.isNotBlank() }
        val text = line?.removePrefix("ERROR:")?.trim().orEmpty()
        // Never show a bare "failed": name the exception type when there is no message.
        return text.ifBlank { "Failed: ${t.javaClass.simpleName}" }.take(300)
    }
}
