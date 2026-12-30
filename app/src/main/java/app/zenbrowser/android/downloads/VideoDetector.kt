package app.zenbrowser.android.downloads

import app.zenbrowser.android.browser.SearchHandler
import java.util.Locale

data class DetectedVideo(
    val url: String,
    val filename: String,
    val formatLabel: String,
    val mimeType: String,
    val sourceDomain: String,
    val contentLengthBytes: Long = -1L,
    val isStreamPlaylist: Boolean = false,
    val note: String = "",
    /** True for page URLs (e.g. YouTube) that must be resolved by the yt-dlp extractor. */
    val requiresExtractor: Boolean = false,
    val quality: VideoQuality = VideoQuality.P720
)

/**
 * Identifies supported direct video resources and unencrypted HLS playlists while strictly
 * avoiding DRM circumvention, blob URLs, or authentication bypasses.
 */
object VideoDetector {

    private val DIRECT_EXTENSIONS = mapOf(
        "mp4" to ("MP4" to "video/mp4"),
        "webm" to ("WebM" to "video/webm"),
        "3gp" to ("3GP" to "video/3gpp"),
        "m4v" to ("M4V" to "video/x-m4v"),
        "mov" to ("MOV" to "video/quicktime")
    )

    private val STREAM_PLAYLIST_EXTENSIONS = mapOf(
        "m3u8" to ("HLS (M3U8)" to "application/vnd.apple.mpegurl")
    )

    private val BLOCKED_HINTS = listOf(
        "widevine", "playready", "fairplay", "drm", "license", "segment_", "chunk_"
    )

    fun detect(url: String?, mimeType: String? = null, sourceDomain: String = ""): DetectedVideo? {
        if (url.isNullOrBlank()) return null
        val trimmed = url.trim()

        if (trimmed.startsWith("blob:", ignoreCase = true) ||
            (!trimmed.startsWith("https://", ignoreCase = true) &&
                !trimmed.startsWith("http://", ignoreCase = true))
        ) {
            return null
        }

        val lowerUrl = trimmed.lowercase(Locale.ROOT)
        if (BLOCKED_HINTS.any { lowerUrl.contains(it) }) {
            return null
        }

        val parsed = SearchHandler.parseHttpUrl(trimmed) ?: return null
        val pathPart = parsed.encodedPath.lowercase(Locale.ROOT)
        val extension = pathPart.substringAfterLast('/', "").substringAfterLast('.', "")
        val resolvedDomain = sourceDomain.ifBlank { SearchHandler.extractDomain(trimmed) }

        val directMatch = DIRECT_EXTENSIONS[extension]
        if (directMatch != null) {
            val filename = deriveFilename(trimmed, directMatch.first.lowercase(Locale.ROOT))
            return DetectedVideo(
                url = trimmed,
                filename = filename,
                formatLabel = directMatch.first,
                mimeType = directMatch.second,
                sourceDomain = resolvedDomain
            )
        }

        val playlistMatch = STREAM_PLAYLIST_EXTENSIONS[extension]
        if (playlistMatch != null) {
            val filename = deriveFilename(trimmed, "ts").substringBeforeLast('.') + ".ts"
            return DetectedVideo(
                url = trimmed,
                filename = filename,
                formatLabel = playlistMatch.first,
                mimeType = playlistMatch.second,
                sourceDomain = resolvedDomain,
                isStreamPlaylist = true,
                note = "Unencrypted HLS stream. Segments will be downloaded and merged into a single video file."
            )
        }

        val lowerMime = mimeType?.lowercase(Locale.ROOT).orEmpty()
        if (lowerMime.startsWith("video/") && !lowerMime.contains("dash")) {
            val format = when {
                lowerMime.contains("webm") -> "WebM"
                lowerMime.contains("3gpp") -> "3GP"
                lowerMime.contains("m4v") -> "M4V"
                lowerMime.contains("quicktime") -> "MOV"
                else -> "MP4"
            }
            val filename = deriveFilename(trimmed, format.lowercase(Locale.ROOT))
            return DetectedVideo(
                url = trimmed,
                filename = filename,
                formatLabel = format,
                mimeType = lowerMime,
                sourceDomain = resolvedDomain
            )
        }

        return null
    }

    /**
     * Recognises a single-video page on a supported platform (YouTube). These pages have no
     * direct media URL, so the result is flagged [DetectedVideo.requiresExtractor] and is
     * resolved later by the yt-dlp extractor. Playlists, channels and search pages are ignored.
     */
    fun detectPlatformPage(url: String?, title: String? = null): DetectedVideo? {
        val canonical = PlatformVideoSupport.canonicalUrl(url) ?: return null
        val id = PlatformVideoSupport.videoId(canonical) ?: return null
        val displayName = title?.takeIf { it.isNotBlank() }
            ?.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_")?.trim()?.take(80)
            ?: "youtube_$id"
        return DetectedVideo(
            url = canonical,
            filename = "$displayName.mp4",
            formatLabel = PlatformVideoSupport.PLATFORM_LABEL,
            mimeType = "video/mp4",
            sourceDomain = "youtube.com",
            requiresExtractor = true,
            note = "Resolved with yt-dlp when you start the download. Choose a quality below. " +
                "Only save videos you own or have permission to download."
        )
    }

    fun isBlobUrl(url: String): Boolean = url.trim().startsWith("blob:", ignoreCase = true)

    fun deriveFilename(url: String, fallbackExt: String): String {
        val raw = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9._-]"), "_").trim('_', '.')
        if (cleaned.isNotBlank() && cleaned.contains('.')) {
            return cleaned.take(100)
        }
        return "video_${System.currentTimeMillis()}.$fallbackExt"
    }
}
