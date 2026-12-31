package app.zenbrowser.android.downloads

import app.zenbrowser.android.browser.SearchHandler
import java.util.Locale

/**
 * Quality presets for videos resolved by the yt-dlp extractor. Each preset maps to a yt-dlp
 * format selector; MP4/M4A is preferred so the result plays everywhere without transcoding.
 */
enum class VideoQuality(
    val label: String,
    val formatSelector: String,
    val audioOnly: Boolean = false,
    val outputExt: String = "mp4",
    val mimeType: String = "video/mp4"
) {
    P480(
        "480p",
        "bv*[height<=480][ext=mp4]+ba[ext=m4a]/b[height<=480][ext=mp4]/bv*[height<=480]+ba/b[height<=480]/b"
    ),
    P720(
        "720p",
        "bv*[height<=720][ext=mp4]+ba[ext=m4a]/b[height<=720][ext=mp4]/bv*[height<=720]+ba/b[height<=720]/b"
    ),
    P1080(
        "1080p",
        "bv*[height<=1080][ext=mp4]+ba[ext=m4a]/b[height<=1080][ext=mp4]/bv*[height<=1080]+ba/b[height<=1080]/b"
    ),
    AUDIO_M4A("Audio (M4A)", "ba[ext=m4a]/ba/b", audioOnly = true, outputExt = "m4a", mimeType = "audio/mp4"),
    AUDIO_OPUS("Audio (Opus)", "ba[ext=opus]/ba[acodec=opus]/ba/b", audioOnly = true, outputExt = "opus", mimeType = "audio/ogg"),
    AUDIO_MP3("Audio (MP3)", "ba/b", audioOnly = true, outputExt = "mp3", mimeType = "audio/mpeg")
}

/**
 * Pure-JVM helpers for pages that need a site extractor (YouTube and additional sites defined
 * in `video_hosts.json`) instead of a direct media URL.
 */
object PlatformVideoSupport {

    const val PLATFORM_LABEL = "YouTube"

    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val YOUTUBE_HOSTS = setOf(
        "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com"
    )
    private const val SHORT_HOST = "youtu.be"
    private val ID_PATH_PREFIXES = setOf("shorts", "live", "embed", "v")

    /** Returns the 11-character video id for a single-video YouTube URL, or null. */
    fun videoId(url: String?): String? {
        val parsed = SearchHandler.parseHttpUrl(url) ?: return null
        val host = parsed.host.lowercase(Locale.ROOT)
        val segments = parsed.pathSegments.filter { it.isNotEmpty() }

        val candidate: String? = when {
            host == SHORT_HOST -> segments.firstOrNull()
            host in YOUTUBE_HOSTS -> when {
                segments.firstOrNull() == "watch" -> parsed.queryParameter("v")
                segments.size >= 2 && segments[0] in ID_PATH_PREFIXES -> segments[1]
                else -> null
            }
            else -> null
        }
        return candidate?.takeIf { VIDEO_ID.matches(it) }
    }

    fun platformLabel(url: String?): String? {
        if (videoId(url) != null) return PLATFORM_LABEL
        return VideoHosts.match(url)?.name
    }

    fun isSupportedPage(url: String?): Boolean = videoId(url) != null || VideoHosts.match(url) != null

    /**
     * Normalises YouTube URLs to `https://www.youtube.com/watch?v=<id>` (stripping tracking and
     * playlist params). For other supported single-video sites matched by [VideoHosts], returns
     * the sanitised http(s) URL without fragments.
     */
    fun canonicalUrl(url: String?): String? {
        videoId(url)?.let { return "https://www.youtube.com/watch?v=$it" }
        val safe = SearchHandler.sanitizeNavigationUrl(url) ?: return null
        return if (VideoHosts.match(safe) != null) safe.substringBefore('#') else null
    }

    /**
     * Extracts the total size from a yt-dlp progress line such as
     * `[download]  45.0% of ~  12.34MiB at  1.2MiB/s ETA 00:05`. Returns null when absent.
     */
    fun parseTotalBytes(line: String?): Long? {
        if (line.isNullOrBlank()) return null
        val match = Regex("""of\s*~?\s*([0-9]+(?:\.[0-9]+)?)\s*([KMG]i?B)""", RegexOption.IGNORE_CASE)
            .find(line) ?: return null
        val value = match.groupValues[1].toDoubleOrNull() ?: return null
        val multiplier = when (match.groupValues[2].uppercase(Locale.ROOT).first()) {
            'K' -> 1024.0
            'M' -> 1024.0 * 1024.0
            'G' -> 1024.0 * 1024.0 * 1024.0
            else -> return null
        }
        return (value * multiplier).toLong().takeIf { it > 0 }
    }
}
