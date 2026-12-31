package app.zenbrowser.android.downloads

import app.zenbrowser.android.browser.SearchHandler
import app.zenbrowser.android.data.DownloadEntity
import app.zenbrowser.android.data.DownloadKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

sealed interface VideoInspectResult {
    data class Supported(val video: DetectedVideo) : VideoInspectResult
    data class Unsupported(val reason: String) : VideoInspectResult
}

/**
 * Inspects user-provided or page-detected video URLs using safe HEAD/Range requests,
 * delegates direct files to [FileDownloadManager], and routes unencrypted HLS (.m3u8)
 * playlists to [HlsDownloader] for segment download & merge.
 */
class VideoDownloadManager(
    private val fileDownloadManager: FileDownloadManager,
    private val hlsDownloader: HlsDownloader? = null,
    private val platformDownloader: YtDlpDownloader? = null
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun inspectVideoUrl(rawUrl: String): VideoInspectResult = withContext(Dispatchers.IO) {
        val trimmed = rawUrl.trim()
        if (VideoDetector.isBlobUrl(trimmed)) {
            return@withContext VideoInspectResult.Unsupported(
                "Blob URLs are generated temporarily in memory and cannot be downloaded directly."
            )
        }

        val safeUrl = SearchHandler.sanitizeNavigationUrl(trimmed)
            ?: return@withContext VideoInspectResult.Unsupported(
                "Please enter a valid http:// or https:// video URL."
            )

        // Pages such as YouTube have no direct media URL; they are resolved by the yt-dlp extractor.
        VideoDetector.detectPlatformPage(safeUrl)?.let { platformPage ->
            if (platformDownloader == null) {
                return@withContext VideoInspectResult.Unsupported(
                    "Site extraction is not available in this build."
                )
            }
            val title = platformDownloader.fetchTitle(platformPage.url)
            val named = VideoDetector.detectPlatformPage(platformPage.url, title) ?: platformPage
            return@withContext VideoInspectResult.Supported(
                named.copy(
                    note = if (title == null) {
                        "Title could not be read now; the file will be named when the download starts. ${platformPage.note}"
                    } else {
                        platformPage.note
                    }
                )
            )
        }

        val quickMatch = VideoDetector.detect(safeUrl)
        val userAgent = "Mozilla/5.0 (Android) ZenBrowser/${app.zenbrowser.android.BuildConfig.VERSION_NAME}"
        val headRequest = Request.Builder()
            .url(safeUrl)
            .head()
            .header("User-Agent", userAgent)
            .build()

        val inspected = runCatching {
            val headOutcome = client.newCall(headRequest).execute().use { response ->
                when {
                    response.isSuccessful -> {
                        val contentType = response.header("Content-Type")?.substringBefore(';')?.trim()
                        val contentLength = response.header("Content-Length")?.toLongOrNull() ?: -1L
                        val detected = VideoDetector.detect(
                            url = response.request.url.toString(),
                            mimeType = contentType,
                            sourceDomain = SearchHandler.extractDomain(safeUrl)
                        ) ?: quickMatch
                        detected?.copy(contentLengthBytes = contentLength) to false
                    }
                    response.code == 403 || response.code == 405 -> null to true
                    else -> quickMatch?.copy(
                        note = "Server returned HTTP ${response.code}. Access may require authentication."
                    ) to false
                }
            }

            if (headOutcome.second) {
                val rangeRequest = Request.Builder()
                    .url(safeUrl)
                    .get()
                    .header("User-Agent", userAgent)
                    .header("Range", "bytes=0-0")
                    .build()
                client.newCall(rangeRequest).execute().use { response ->
                    if (!response.isSuccessful && response.code != 206) {
                        return@use quickMatch?.copy(
                            note = "Server returned HTTP ${response.code}. Access may require authentication."
                        )
                    }
                    val contentType = response.header("Content-Type")?.substringBefore(';')?.trim()
                    val totalSize = parseContentRangeTotal(response.header("Content-Range"))
                        ?: response.header("Content-Length")?.toLongOrNull()
                        ?: -1L
                    val detected = VideoDetector.detect(
                        url = response.request.url.toString(),
                        mimeType = contentType,
                        sourceDomain = SearchHandler.extractDomain(safeUrl)
                    ) ?: quickMatch
                    detected?.copy(contentLengthBytes = totalSize)
                }
            } else {
                headOutcome.first
            }
        }.getOrNull() ?: quickMatch

        if (inspected == null) {
            VideoInspectResult.Unsupported(
                "No supported video found. Supported: YouTube, Instagram Reels, X, TikTok, Vimeo, Twitch clips, Reddit, Dailymotion, Facebook, direct MP4/WebM/3GP/M4V/MOV files, and unencrypted M3U8 streams."
            )
        } else {
            VideoInspectResult.Supported(inspected)
        }
    }

    internal fun parseContentRangeTotal(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val slashPart = header.substringAfter('/', "").trim()
        if (slashPart == "*" || slashPart.isEmpty()) return null
        return slashPart.toLongOrNull()
    }

    suspend fun startVideoDownload(
        video: DetectedVideo,
        referer: String? = null,
        includeCookies: Boolean = true
    ): Result<DownloadEntity> {
        if (video.requiresExtractor) {
            val downloader = platformDownloader
                ?: return Result.failure(IllegalStateException("Site extraction is not available in this build."))
            return downloader.download(video)
        }
        val effectiveReferer = video.referer?.takeIf { it.isNotBlank() } ?: referer
        if (video.isStreamPlaylist && hlsDownloader != null) {
            return hlsDownloader.downloadHlsStream(
                playlistUrl = video.url,
                suggestedFilename = video.filename,
                referer = effectiveReferer,
                includeCookies = includeCookies,
                userAgent = video.userAgent
            )
        }
        return fileDownloadManager.enqueueDownload(
            url = video.url,
            suggestedFilename = video.filename,
            mimeType = video.mimeType,
            kind = DownloadKind.VIDEO,
            userAgent = video.userAgent,
            referer = effectiveReferer,
            includeCookies = includeCookies
        )
    }
}
