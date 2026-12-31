package app.zenbrowser.android

import app.zenbrowser.android.downloads.PlatformVideoSupport
import app.zenbrowser.android.downloads.VideoDetector
import app.zenbrowser.android.downloads.VideoQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatformVideoSupportTest {

    private val id = "dQw4w9WgXcQ"
    private val canonical = "https://www.youtube.com/watch?v=$id"

    @Test
    fun canonicalizesAllSupportedYouTubeUrlForms() {
        listOf(
            "https://www.youtube.com/watch?v=$id",
            "https://www.youtube.com/watch?v=$id&list=PLabc&t=42s",
            "https://m.youtube.com/watch?v=$id",
            "https://music.youtube.com/watch?v=$id",
            "https://youtu.be/$id?si=tracking",
            "https://www.youtube.com/shorts/$id",
            "https://www.youtube.com/live/$id",
            "https://www.youtube.com/embed/$id"
        ).forEach { url ->
            assertEquals(url, canonical, PlatformVideoSupport.canonicalUrl(url))
        }
    }

    @Test
    fun rejectsNonVideoPagesLookalikeHostsAndBadSchemes() {
        listOf(
            "https://www.youtube.com/",
            "https://www.youtube.com/playlist?list=PLabc",
            "https://www.youtube.com/@someone",
            "https://www.youtube.com/results?search_query=test",
            "https://www.youtube.com/watch?v=short",
            "https://youtube.com.evil.example/watch?v=$id",
            "https://vimeo.com/watch?v=$id",
            "javascript:alert(1)",
            "blob:https://www.youtube.com/$id",
            ""
        ).forEach { url ->
            assertFalse(url, PlatformVideoSupport.isSupportedPage(url))
        }
        assertFalse(PlatformVideoSupport.isSupportedPage(null))
    }

    @Test
    fun parsesTotalSizeFromYtDlpProgressLines() {
        assertEquals(
            12L * 1024 * 1024,
            PlatformVideoSupport.parseTotalBytes("[download]  45.0% of ~  12.00MiB at  1.2MiB/s ETA 00:05")
        )
        assertEquals(512L * 1024, PlatformVideoSupport.parseTotalBytes("[download] 10% of 512.00KiB"))
        assertNull(PlatformVideoSupport.parseTotalBytes("[Merger] Merging formats into out.mp4"))
        assertNull(PlatformVideoSupport.parseTotalBytes(""))
        assertNull(PlatformVideoSupport.parseTotalBytes(null))
    }

    @Test
    fun detectorFlagsYouTubePagesAsExtractorBackedWithoutTouchingDirectDetection() {
        val page = VideoDetector.detectPlatformPage("https://youtu.be/$id?list=x")
        assertNotNull(page)
        assertTrue(page!!.requiresExtractor)
        assertEquals(canonical, page.url)
        assertEquals(VideoQuality.P720, page.quality)
        assertEquals("youtube_$id.mp4", page.filename)

        val named = VideoDetector.detectPlatformPage(canonical, "My Talk: Q&A / 2026?")
        assertEquals("My Talk_ Q_A _ 2026_.mp4", named?.filename)

        assertNull(VideoDetector.detectPlatformPage("https://example.org/page"))

        // A YouTube page is never mistaken for a direct file, and direct detection is unchanged.
        assertNull(VideoDetector.detect(canonical))
        assertFalse(VideoDetector.detect("https://cdn.example.org/clips/talk.mp4")!!.requiresExtractor)
        assertNull(VideoDetector.detect("blob:https://example.org/1234"))
    }

    @Test
    fun everyQualityPresetHasASelectorAndOnlyAudioIsAudioOnly() {
        assertTrue(VideoQuality.entries.all { it.formatSelector.isNotBlank() })
        assertTrue(VideoQuality.AUDIO_MP3.audioOnly)
        assertTrue(VideoQuality.AUDIO_M4A.audioOnly)
        assertTrue(VideoQuality.AUDIO_OPUS.audioOnly)
        assertEquals(
            setOf(VideoQuality.AUDIO_M4A, VideoQuality.AUDIO_OPUS, VideoQuality.AUDIO_MP3),
            VideoQuality.entries.filter { it.audioOnly }.toSet()
        )
    }
}
