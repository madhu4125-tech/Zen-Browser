package app.zenbrowser.android.downloads

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.CookieManager
import androidx.core.content.FileProvider
import app.zenbrowser.android.browser.SearchHandler
import app.zenbrowser.android.data.BrowserRepository
import app.zenbrowser.android.data.DownloadEntity
import app.zenbrowser.android.data.DownloadKind
import app.zenbrowser.android.data.DownloadStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit

sealed interface HlsPlaylistParseResult {
    data class MasterPlaylist(val bestVariantUrl: String, val bandwidth: Long) : HlsPlaylistParseResult
    data class MediaPlaylist(
        val segmentUrls: List<String>,
        val initSegmentUrl: String? = null,
        val isFmp4: Boolean = false
    ) : HlsPlaylistParseResult
    data class Unsupported(val reason: String) : HlsPlaylistParseResult
}

/**
 * Lightweight downloader for unencrypted HLS (.m3u8) streams.
 * Strictly refuses encrypted (#EXT-X-KEY with METHOD != NONE) playlists and enforces
 * bounded segment/size limits before writing the merged video to Downloads.
 */
class HlsDownloader(
    private val context: Context,
    private val repository: BrowserRepository,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
) {
    private val cancelRequested: MutableSet<Long> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    fun cancel(rowId: Long): Boolean {
        return cancelRequested.add(rowId)
    }

    suspend fun downloadHlsStream(
        playlistUrl: String,
        suggestedFilename: String,
        referer: String? = null,
        includeCookies: Boolean = true,
        userAgent: String? = null
    ): Result<DownloadEntity> = withContext(Dispatchers.IO) {
        var entityId: Long? = null
        var pendingMediaUri: Uri? = null
        var legacyFile: File? = null
        var currentEntity: DownloadEntity? = null

        try {
            val safeUrl = SearchHandler.sanitizeNavigationUrl(playlistUrl)
                ?: return@withContext Result.failure(IllegalArgumentException("Only HTTP and HTTPS HLS URLs are supported."))

            val safeReferer = SearchHandler.sanitizeNavigationUrl(referer)
            val resolvedPlaylist = resolveMediaPlaylist(safeUrl, safeReferer, includeCookies, userAgent, depth = 0)
            val media = when (resolvedPlaylist) {
                is HlsPlaylistParseResult.MediaPlaylist -> resolvedPlaylist
                is HlsPlaylistParseResult.Unsupported ->
                    return@withContext Result.failure(IllegalStateException(resolvedPlaylist.reason))
                is HlsPlaylistParseResult.MasterPlaylist ->
                    return@withContext Result.failure(IllegalStateException("Too many nested HLS master playlists."))
            }

            if (media.segmentUrls.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("No downloadable video segments found in playlist."))
            }
            if (media.segmentUrls.size > MAX_SEGMENTS) {
                return@withContext Result.failure(IllegalStateException("Stream exceeds the $MAX_SEGMENTS-segment limit."))
            }

            val ext = if (media.isFmp4) "mp4" else "ts"
            val mime = if (media.isFmp4) "video/mp4" else "video/mp2t"
            val baseName = suggestedFilename.substringBeforeLast('.').ifBlank { "video_${System.currentTimeMillis()}" }
            val cleanName = FileDownloadManager.sanitizeFilename("$baseName.$ext", DownloadKind.VIDEO)

            val initial = DownloadEntity(
                systemDownloadId = 0L,
                filename = cleanName,
                url = safeUrl,
                sourceDomain = SearchHandler.extractDomain(safeUrl),
                mimeType = mime,
                kind = DownloadKind.VIDEO.name,
                status = DownloadStatus.DOWNLOADING.name
            )
            entityId = repository.insertDownload(initial)
            var activeEntity = initial.copy(id = entityId)
            currentEntity = activeEntity

            val allUrls = ArrayList<String>(media.segmentUrls.size + 1)
            if (media.initSegmentUrl != null) {
                allUrls.add(media.initSegmentUrl)
            }
            allUrls.addAll(media.segmentUrls)

            val (outStream, savedUriString) = openOutputTarget(cleanName, mime).also {
                pendingMediaUri = it.pendingUri
                legacyFile = it.legacyFile
            }.let { it.stream to it.uriString }

            var totalWritten = 0L
            var lastProgressEmit = 0L
            val buffer = ByteArray(16 * 1024)

            outStream.use { output ->
                for ((index, segmentUrl) in allUrls.withIndex()) {
                    if (entityId in cancelRequested) throw DownloadCancelledException()
                    val req = buildRequest(segmentUrl, safeReferer, includeCookies, userAgent)
                    client.newCall(req).execute().use { response ->
                        if (!response.isSuccessful) {
                            throw IllegalStateException("Segment ${index + 1}/${allUrls.size} failed (HTTP ${response.code}).")
                        }
                        val body = response.body ?: throw IllegalStateException("Empty segment response.")
                        body.byteStream().use { input ->
                            while (true) {
                                if (entityId in cancelRequested) throw DownloadCancelledException()
                                val read = input.read(buffer)
                                if (read == -1) break
                                totalWritten += read
                                if (totalWritten > MAX_TOTAL_BYTES) {
                                    throw IllegalStateException("Merged stream exceeds the 500 MB safety limit.")
                                }
                                output.write(buffer, 0, read)
                            }
                        }
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastProgressEmit > 350 || index == allUrls.lastIndex) {
                        lastProgressEmit = now
                        val estimatedTotal = if (index + 1 < allUrls.size) {
                            (totalWritten * allUrls.size) / (index + 1)
                        } else {
                            totalWritten
                        }
                        activeEntity = activeEntity.copy(
                            bytesDownloaded = totalWritten,
                            totalBytes = estimatedTotal
                        )
                        currentEntity = activeEntity
                        repository.updateDownload(activeEntity)
                    }
                }
                output.flush()
            }

            if (entityId in cancelRequested) throw DownloadCancelledException()
            finalizeOutputTarget(pendingMediaUri)
            pendingMediaUri = null

            val completed = activeEntity.copy(
                status = DownloadStatus.COMPLETED.name,
                bytesDownloaded = totalWritten,
                totalBytes = totalWritten,
                localUri = savedUriString,
                errorMessage = ""
            )
            currentEntity = completed
            repository.updateDownload(completed)
            Result.success(completed)
        } catch (t: Throwable) {
            pendingMediaUri?.let { uri ->
                runCatching { context.contentResolver.delete(uri, null, null) }
            }
            legacyFile?.let { f ->
                runCatching { if (f.exists()) f.delete() }
            }
            val wasCancelled = t is DownloadCancelledException || (entityId != null && entityId in cancelRequested)
            val msg = if (wasCancelled) "Cancelled" else (t.message?.takeIf { it.isNotBlank() } ?: "HLS stream download failed.")
            currentEntity?.let { entity ->
                runCatching {
                    repository.updateDownload(
                        entity.copy(
                            status = if (wasCancelled) DownloadStatus.CANCELLED.name else DownloadStatus.FAILED.name,
                            errorMessage = msg
                        )
                    )
                }
            }
            if (wasCancelled) {
                Result.failure(DownloadCancelledException())
            } else {
                Result.failure(IllegalStateException(msg, t))
            }
        } finally {
            if (entityId != null) cancelRequested.remove(entityId)
        }
    }

    private fun resolveMediaPlaylist(
        url: String,
        referer: String?,
        includeCookies: Boolean,
        userAgent: String? = null,
        depth: Int
    ): HlsPlaylistParseResult {
        if (depth > 2) {
            return HlsPlaylistParseResult.Unsupported("Too many nested HLS playlist redirects.")
        }
        val req = buildRequest(url, referer, includeCookies, userAgent)
        val bodyText = client.newCall(req).execute().use { response ->
            if (!response.isSuccessful) {
                return HlsPlaylistParseResult.Unsupported("Unable to fetch playlist (HTTP ${response.code}).")
            }
            val stream = response.body?.byteStream() ?: return HlsPlaylistParseResult.Unsupported("Empty playlist response.")
            val buffer = ByteArray(8192)
            val out = java.io.ByteArrayOutputStream()
            var total = 0
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                total += read
                if (total > MAX_PLAYLIST_BYTES) {
                    return HlsPlaylistParseResult.Unsupported("HLS playlist exceeds the 2 MB safety limit.")
                }
                out.write(buffer, 0, read)
            }
            out.toString(Charsets.UTF_8.name())
        }
        val parsed = parsePlaylist(url, bodyText)
        return if (parsed is HlsPlaylistParseResult.MasterPlaylist) {
            resolveMediaPlaylist(parsed.bestVariantUrl, referer, includeCookies, userAgent, depth + 1)
        } else {
            parsed
        }
    }

    private fun buildRequest(
        url: String,
        referer: String?,
        includeCookies: Boolean,
        userAgent: String? = null
    ): Request {
        val builder = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", userAgent?.takeIf { it.isNotBlank() } ?: USER_AGENT)
        if (!referer.isNullOrBlank()) {
            builder.header("Referer", referer)
        }
        if (includeCookies) {
            val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
            if (!cookie.isNullOrBlank()) {
                builder.header("Cookie", cookie)
            }
        }
        return builder.build()
    }

    private data class OutputTarget(
        val stream: OutputStream,
        val uriString: String,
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
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Could not create destination file in Downloads.")
            val stream = context.contentResolver.openOutputStream(uri)
                ?: throw IllegalStateException("Could not open output stream for Downloads file.")
            return OutputTarget(stream = stream, uriString = uri.toString(), pendingUri = uri)
        } else {
            @Suppress("DEPRECATION")
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, filename)
            val contentUri = runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }.getOrNull()?.toString().orEmpty()
            return OutputTarget(stream = FileOutputStream(file), uriString = contentUri, legacyFile = file)
        }
    }

    private fun finalizeOutputTarget(pendingUri: Uri?) {
        if (pendingUri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            context.contentResolver.update(pendingUri, values, null, null)
        }
    }

    companion object {
        private val USER_AGENT = "Mozilla/5.0 (Android) ZenBrowser/${app.zenbrowser.android.BuildConfig.VERSION_NAME}"
        const val MAX_PLAYLIST_BYTES = 2 * 1024 * 1024 // 2 MB
        const val MAX_SEGMENTS = 1000
        const val MAX_TOTAL_BYTES = 500L * 1024L * 1024L // 500 MB

        /**
         * Pure JVM parser for HLS master and media playlists.
         * Rejects encrypted playlists (#EXT-X-KEY with METHOD != NONE) and non-HTTP(S) URLs.
         */
        fun parsePlaylist(baseUrl: String, playlistText: String): HlsPlaylistParseResult {
            val baseHttpUrl = baseUrl.toHttpUrlOrNull()
                ?: return HlsPlaylistParseResult.Unsupported("Invalid HLS playlist URL.")

            val lines = playlistText
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toList()

            if (lines.none { it.startsWith("#EXTM3U") }) {
                return HlsPlaylistParseResult.Unsupported("Response is not a valid M3U8 playlist.")
            }

            var isMaster = false
            var pendingBandwidth = -1L
            val variants = mutableListOf<Pair<Long, String>>()
            val segments = mutableListOf<String>()
            var initSegmentUrl: String? = null
            var isFmp4 = false

            for (line in lines) {
                val upper = line.uppercase(Locale.ROOT)
                when {
                    upper.startsWith("#EXT-X-KEY:") -> {
                        val method = extractAttribute(line, "METHOD")?.uppercase(Locale.ROOT)
                        if (method != null && method != "NONE") {
                            return HlsPlaylistParseResult.Unsupported(
                                "Encrypted HLS streams ($method) are not supported."
                            )
                        }
                    }
                    upper.startsWith("#EXT-X-STREAM-INF:") -> {
                        isMaster = true
                        pendingBandwidth = extractAttribute(line, "BANDWIDTH")?.toLongOrNull() ?: 0L
                    }
                    upper.startsWith("#EXT-X-MAP:") -> {
                        val rawUri = extractAttribute(line, "URI")
                        val resolved = rawUri?.let { resolveHttpUrl(baseHttpUrl, it) }
                        if (resolved != null) {
                            initSegmentUrl = resolved
                            isFmp4 = true
                        }
                    }
                    line.startsWith("#") -> Unit
                    else -> {
                        val resolved = resolveHttpUrl(baseHttpUrl, line) ?: continue
                        if (isMaster && pendingBandwidth >= 0L) {
                            variants.add(pendingBandwidth to resolved)
                            pendingBandwidth = -1L
                        } else if (!isMaster) {
                            segments.add(resolved)
                        }
                    }
                }
            }

            if (isMaster) {
                val best = variants.maxByOrNull { it.first }
                    ?: return HlsPlaylistParseResult.Unsupported("No playable variants found in HLS master playlist.")
                return HlsPlaylistParseResult.MasterPlaylist(bestVariantUrl = best.second, bandwidth = best.first)
            }

            if (segments.isEmpty()) {
                return HlsPlaylistParseResult.Unsupported("Playlist contains no downloadable media segments.")
            }
            if (segments.size > MAX_SEGMENTS) {
                return HlsPlaylistParseResult.Unsupported("Playlist exceeds the $MAX_SEGMENTS-segment limit.")
            }

            return HlsPlaylistParseResult.MediaPlaylist(
                segmentUrls = segments,
                initSegmentUrl = initSegmentUrl,
                isFmp4 = isFmp4
            )
        }

        private fun resolveHttpUrl(base: HttpUrl, ref: String): String? {
            val resolved = base.resolve(ref) ?: return null
            if (resolved.scheme != "http" && resolved.scheme != "https") return null
            return resolved.toString()
        }

        private fun extractAttribute(line: String, name: String): String? {
            val attrs = line.substringAfter(':', "")
            val regex = Regex("(?:^|,)\\s*$name=(\"([^\"]*)\"|([^,\\s]*))", RegexOption.IGNORE_CASE)
            val match = regex.find(attrs) ?: return null
            return (match.groups[2]?.value ?: match.groups[3]?.value)?.trim()
        }
    }
}
