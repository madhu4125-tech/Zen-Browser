package app.zenbrowser.android

import app.zenbrowser.android.downloads.HlsDownloader
import app.zenbrowser.android.downloads.HlsPlaylistParseResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsPlaylistParserTest {

    @Test
    fun parsesMediaPlaylistAndResolvesRelativeSegmentUrls() {
        val m3u8 = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXTINF:6.0,
            seg_000.ts
            #EXTINF:6.0,
            sub/seg_001.ts
            #EXTINF:6.0,
            https://cdn.example.com/abs/seg_002.ts
            #EXT-X-ENDLIST
        """.trimIndent()

        val result = HlsDownloader.parsePlaylist("https://media.example.com/stream/index.m3u8", m3u8)
        assertTrue(result is HlsPlaylistParseResult.MediaPlaylist)
        val media = result as HlsPlaylistParseResult.MediaPlaylist
        assertFalse(media.isFmp4)
        assertNull(media.initSegmentUrl)
        assertEquals(
            listOf(
                "https://media.example.com/stream/seg_000.ts",
                "https://media.example.com/stream/sub/seg_001.ts",
                "https://cdn.example.com/abs/seg_002.ts"
            ),
            media.segmentUrls
        )
    }

    @Test
    fun picksHighestBandwidthVariantFromMasterPlaylist() {
        val m3u8 = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            low/prog.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=3500000,RESOLUTION=1920x1080
            high/prog.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=1500000,RESOLUTION=1280x720
            mid/prog.m3u8
        """.trimIndent()

        val result = HlsDownloader.parsePlaylist("https://cdn.example.com/live/master.m3u8", m3u8)
        assertTrue(result is HlsPlaylistParseResult.MasterPlaylist)
        val master = result as HlsPlaylistParseResult.MasterPlaylist
        assertEquals(3500000L, master.bandwidth)
        assertEquals("https://cdn.example.com/live/high/prog.m3u8", master.bestVariantUrl)
    }

    @Test
    fun parsesFmp4InitSegmentFromExtXMap() {
        val m3u8 = """
            #EXTM3U
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:4.0,
            part_1.m4s
            #EXTINF:4.0,
            part_2.m4s
        """.trimIndent()

        val result = HlsDownloader.parsePlaylist("https://cdn.example.com/v/list.m3u8", m3u8)
        val media = result as HlsPlaylistParseResult.MediaPlaylist
        assertTrue(media.isFmp4)
        assertEquals("https://cdn.example.com/v/init.mp4", media.initSegmentUrl)
        assertEquals(2, media.segmentUrls.size)
    }

    @Test
    fun refusesEncryptedPlaylistsAndAllowsMethodNone() {
        val aes = """
            #EXTM3U
            #EXT-X-KEY:METHOD=AES-128,URI="https://cdn.example.com/key"
            #EXTINF:5.0,
            seg_0.ts
        """.trimIndent()
        assertTrue(HlsDownloader.parsePlaylist("https://cdn.example.com/a.m3u8", aes) is HlsPlaylistParseResult.Unsupported)

        val sampleAes = """
            #EXTM3U
            #EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://key"
            #EXTINF:5.0,
            seg_0.ts
        """.trimIndent()
        assertTrue(HlsDownloader.parsePlaylist("https://cdn.example.com/a.m3u8", sampleAes) is HlsPlaylistParseResult.Unsupported)

        val unencrypted = """
            #EXTM3U
            #EXT-X-KEY:METHOD=NONE
            #EXTINF:5.0,
            seg_0.ts
        """.trimIndent()
        assertTrue(HlsDownloader.parsePlaylist("https://cdn.example.com/a.m3u8", unencrypted) is HlsPlaylistParseResult.MediaPlaylist)
    }

    @Test
    fun rejectsNonM3u8AndOversizedSegmentLists() {
        assertTrue(HlsDownloader.parsePlaylist("https://cdn.example.com/a.m3u8", "<html>not m3u8</html>") is HlsPlaylistParseResult.Unsupported)

        val tooMany = buildString {
            appendLine("#EXTM3U")
            repeat(HlsDownloader.MAX_SEGMENTS + 1) { idx ->
                appendLine("#EXTINF:2.0,")
                appendLine("seg_$idx.ts")
            }
        }
        assertTrue(HlsDownloader.parsePlaylist("https://cdn.example.com/big.m3u8", tooMany) is HlsPlaylistParseResult.Unsupported)
    }
}
