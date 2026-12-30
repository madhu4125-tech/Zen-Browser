package app.zenbrowser.android

import app.zenbrowser.android.diagnostics.CrashLogManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class CrashLogRedactionTest {

    @Test
    fun redactsUrlsAndEmailsInText() {
        val raw = "Failed loading https://user:pass@secret.example.com/account?token=abc for alice.smith+test@example.org via http://internal.local:8080/x"
        val redacted = CrashLogManager.redactSensitiveText(raw)
        assertFalse(redacted.contains("secret.example.com"))
        assertFalse(redacted.contains("token=abc"))
        assertFalse(redacted.contains("alice.smith+test@example.org"))
        assertFalse(redacted.contains("internal.local"))
        assertTrue(redacted.contains("[REDACTED_URL]"))
        assertTrue(redacted.contains("[REDACTED_EMAIL]"))
    }

    @Test
    fun writeCrashToDirRedactsMessageAndNestedCauseStackTrace() {
        val tempDir = Files.createTempDirectory("zen_redact_test").toFile()
        try {
            val cause = IllegalArgumentException("bad redirect magnet:?xt=urn:btih:0123456789abcdef sent to bob@company.co")
            val top = RuntimeException("Crash at https://private.bank.example/reset?code=99999", cause)
            val file = CrashLogManager.writeCrashToDir(
                dir = tempDir,
                threadName = "worker-alice@example.com",
                throwable = top,
                appVersion = "1.2.1 (1002001)",
                deviceInfo = "Pixel",
                androidInfo = "Android 15",
                timestampMs = 1_700_000_000_000L
            )
            assertTrue(file != null && file.exists())
            val report = file!!.readText()
            assertFalse(report.contains("private.bank.example"))
            assertFalse(report.contains("code=99999"))
            assertFalse(report.contains("magnet:?xt="))
            assertFalse(report.contains("bob@company.co"))
            assertFalse(report.contains("alice@example.com"))
            assertTrue(report.contains("[REDACTED_URL]"))
            assertTrue(report.contains("[REDACTED_EMAIL]"))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
