package app.zenbrowser.android

import app.zenbrowser.android.downloads.VideoDetector
import app.zenbrowser.android.passwords.EncryptionManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.KeyGenerator

class EncryptionAndVideoTest {

    @Test
    fun aesGcmRoundTripsWithDistinctRandomIvs() {
        val keyGen = KeyGenerator.getInstance("AES").apply { init(256) }
        val key = keyGen.generateKey()

        val first = EncryptionManager.encryptWithKey(key, "SuperSecret#2026".toCharArray())
        val second = EncryptionManager.encryptWithKey(key, "SuperSecret#2026".toCharArray())

        assertNotEquals(first.ivBase64, second.ivBase64)
        assertNotEquals(first.ciphertextBase64, second.ciphertextBase64)
        assertEquals("SuperSecret#2026", EncryptionManager.decryptWithKey(key, first))
        assertEquals("SuperSecret#2026", EncryptionManager.decryptWithKey(key, second))
    }

    @Test
    fun strongPasswordGeneratorRespectsLengthAndComplexity() {
        val generated = EncryptionManager.generateStrongPassword(
            length = 24,
            includeUppercase = true,
            includeDigits = true,
            includeSymbols = true
        )
        assertEquals(24, generated.length)
        assertTrue(generated.any { it.isUpperCase() })
        assertTrue(generated.any { it.isLowerCase() })
        assertTrue(generated.any { it.isDigit() })
    }

    @Test
    fun videoDetectorAllowsDirectAndFlagsHlsWhileBlockingBlobAndDrm() {
        val mp4 = VideoDetector.detect("https://cdn.example.org/clips/talk.mp4")
        assertNotNull(mp4)
        assertEquals("MP4", mp4?.formatLabel)

        val hls = VideoDetector.detect("https://cdn.example.org/stream/index.m3u8")
        assertNotNull(hls)
        assertTrue(hls?.isStreamPlaylist == true)

        assertNull(VideoDetector.detect("blob:https://example.org/1234-5678"))
        assertNull(VideoDetector.detect("https://cdn.example.org/drm/license.mp4"))
        assertNull(VideoDetector.detect("javascript:void(0)"))
    }

    @Test
    fun backupKeyDerivationRejectsUnsafeIterationCounts() {
        val salt = ByteArray(16) { it.toByte() }
        val rejectedLow = runCatching {
            EncryptionManager.deriveKeyFromPassphrase("testpassphrase".toCharArray(), salt, iterations = 10)
        }
        val rejectedHigh = runCatching {
            EncryptionManager.deriveKeyFromPassphrase("testpassphrase".toCharArray(), salt, iterations = 5_000_000)
        }
        assertTrue(rejectedLow.isFailure)
        assertTrue(rejectedHigh.isFailure)
    }

    @Test
    fun sanitizeFilenameStripsPathTraversalAndIllegalCharacters() {
        val cleaned = app.zenbrowser.android.downloads.FileDownloadManager.sanitizeFilename(
            "../../secret:file*name?.pdf",
            app.zenbrowser.android.data.DownloadKind.FILE
        )
        assertTrue(!cleaned.contains(".."))
        assertTrue(!cleaned.contains('/'))
        assertTrue(!cleaned.contains(':'))
        assertTrue(!cleaned.contains('*'))
        assertTrue(!cleaned.contains('?'))
        assertTrue(cleaned.endsWith(".pdf"))
    }

    @Test
    fun passwordGeneratorClampsLengthAndOmitsSymbolsWhenDisabled() {
        val generated = EncryptionManager.generateStrongPassword(
            length = 4,
            includeUppercase = true,
            includeDigits = true,
            includeSymbols = false
        )
        assertEquals(8, generated.length)
        assertTrue(generated.all { it.isLetterOrDigit() })
    }
}
