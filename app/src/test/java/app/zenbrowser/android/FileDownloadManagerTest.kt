package app.zenbrowser.android

import app.zenbrowser.android.data.DownloadKind
import app.zenbrowser.android.downloads.FileDownloadManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileDownloadManagerTest {

    @Test
    fun stripsDirectoryTraversalAndPathSeparators() {
        assertEquals("passwd", FileDownloadManager.sanitizeFilename("../../etc/passwd", DownloadKind.FILE))
        assertEquals("video.mp4", FileDownloadManager.sanitizeFilename("/storage/emulated/0/Download/video.mp4", DownloadKind.VIDEO))
    }

    @Test
    fun replacesIllegalAndControlCharacters() {
        val cleaned = FileDownloadManager.sanitizeFilename("my:report*2026?.pdf\u0000\n", DownloadKind.FILE)
        assertFalse(cleaned.contains(':'))
        assertFalse(cleaned.contains('*'))
        assertFalse(cleaned.contains('?'))
        assertFalse(cleaned.contains('\u0000'))
        assertFalse(cleaned.contains('\n'))
        assertTrue(cleaned.contains("report"))
        assertTrue(cleaned.contains("pdf"))
    }

    @Test
    fun trimsLeadingAndTrailingDotsAndSpaces() {
        assertEquals("hidden", FileDownloadManager.sanitizeFilename("...hidden...", DownloadKind.FILE))
        assertEquals("clip.mp4", FileDownloadManager.sanitizeFilename("   clip.mp4   ", DownloadKind.VIDEO))
    }

    @Test
    fun fallsBackToTimestampedNameWhenBlank() {
        val fileFallback = FileDownloadManager.sanitizeFilename("   ...   ", DownloadKind.FILE)
        val videoFallback = FileDownloadManager.sanitizeFilename("", DownloadKind.VIDEO)
        assertTrue(fileFallback.startsWith("download_") && fileFallback.endsWith(".bin"))
        assertTrue(videoFallback.startsWith("download_") && videoFallback.endsWith(".mp4"))
    }

    @Test
    fun truncatesOverlongFilenames() {
        val longName = "a".repeat(200) + ".mp4"
        val cleaned = FileDownloadManager.sanitizeFilename(longName, DownloadKind.VIDEO)
        assertEquals(120, cleaned.length)
    }

    @Test
    fun formatsByteSizesReadably() {
        assertEquals("Unknown size", FileDownloadManager.formatBytes(-1))
        assertEquals("512 B", FileDownloadManager.formatBytes(512))
        assertTrue(FileDownloadManager.formatBytes(2048).endsWith("KB"))
        assertTrue(FileDownloadManager.formatBytes(5 * 1024 * 1024).endsWith("MB"))
        assertTrue(FileDownloadManager.formatBytes(2L * 1024 * 1024 * 1024).endsWith("GB"))
    }
}
