package app.zenbrowser.android

import app.zenbrowser.android.downloads.PlatformVideoSupport
import app.zenbrowser.android.downloads.VideoDetector
import app.zenbrowser.android.downloads.VideoEngineFailure
import app.zenbrowser.android.downloads.VideoHosts
import app.zenbrowser.android.downloads.VideoQuality
import app.zenbrowser.android.downloads.YtDlpDownloader
import com.yausername.youtubedl_android.YoutubeDLException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VideoHostsTest {

    @Test
    fun matchesSingleVideoPagesAndRejectsProfilesOrFeeds() {
        assertEquals("Instagram", VideoHosts.match("https://www.instagram.com/reel/ABC123xyz/")?.name)
        assertEquals("X", VideoHosts.match("https://x.com/example/status/1234567890")?.name)
        assertEquals("TikTok", VideoHosts.match("https://www.tiktok.com/@user/video/1234567890")?.name)
        assertEquals("Vimeo", VideoHosts.match("https://vimeo.com/12345678")?.name)
        assertEquals("Twitch Clip", VideoHosts.match("https://clips.twitch.tv/FunClipName")?.name)
        assertEquals("Reddit", VideoHosts.match("https://www.reddit.com/r/videos/comments/abc123/title/")?.name)

        // Profiles, channels, and feeds must NOT match.
        assertNull(VideoHosts.match("https://www.instagram.com/someuser/"))
        assertNull(VideoHosts.match("https://x.com/someuser"))
        assertNull(VideoHosts.match("https://www.youtube.com/@somechannel"))
        assertNull(VideoHosts.match("https://www.youtube.com/results?search_query=cats"))
    }

    @Test
    fun capturesUserAgentAndRefererOnDetectedVideo() {
        val detected = VideoDetector.detect(
            url = "https://cdn.example.com/stream/master.m3u8",
            sourceDomain = "example.com",
            userAgent = "CustomUA/1.0",
            referer = "https://example.com/watch/1"
        )
        assertNotNull(detected)
        assertEquals("CustomUA/1.0", detected!!.userAgent)
        assertEquals("https://example.com/watch/1", detected.referer)
        assertTrue(detected.isStreamPlaylist)
    }

    @Test
    fun supportsMultiSitePlatformPageAndAudioPresets() {
        val reel = VideoDetector.detectPlatformPage("https://www.instagram.com/reel/ABC123/", "Cool Reel")
        assertNotNull(reel)
        assertEquals("Instagram", reel!!.formatLabel)
        assertTrue(reel.requiresExtractor)

        assertTrue(PlatformVideoSupport.isSupportedPage("https://vimeo.com/987654"))
        assertFalse(PlatformVideoSupport.isSupportedPage("https://example.com/page"))

        assertEquals("m4a", VideoQuality.AUDIO_M4A.outputExt)
        assertEquals("audio/mp4", VideoQuality.AUDIO_M4A.mimeType)
        assertEquals("opus", VideoQuality.AUDIO_OPUS.outputExt)
        assertEquals("audio/ogg", VideoQuality.AUDIO_OPUS.mimeType)
        assertEquals("mp3", VideoQuality.AUDIO_MP3.outputExt)
    }

    @Test
    fun classifiesLaunchFailureVsSiteError() {
        val launchErr = YoutubeDLException("exec failed", IOException("Permission denied"))
        assertEquals(VideoEngineFailure.LAUNCH_FAILED, YtDlpDownloader.classifyFailure(launchErr))

        val siteErr = YoutubeDLException("ERROR: Video unavailable")
        assertEquals(VideoEngineFailure.SITE_OR_NETWORK, YtDlpDownloader.classifyFailure(siteErr))
    }
}
