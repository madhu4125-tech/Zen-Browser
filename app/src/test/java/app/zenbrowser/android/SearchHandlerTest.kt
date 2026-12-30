package app.zenbrowser.android

import app.zenbrowser.android.browser.SearchHandler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchHandlerTest {

    @Test
    fun resolvesSearchQueriesToGoogleSearch() {
        val url = SearchHandler.resolveInputToUrl("minimalist reading browser")
        assertEquals("https://www.google.com/search?q=minimalist+reading+browser", url)
    }

    @Test
    fun upgradesBareDomainToHttps() {
        val url = SearchHandler.resolveInputToUrl("en.wikipedia.org/wiki/Typography")
        assertEquals("https://en.wikipedia.org/wiki/Typography", url)
    }

    @Test
    fun blocksDangerousSchemes() {
        assertNull(SearchHandler.resolveInputToUrl("javascript:alert(1)"))
        assertNull(SearchHandler.resolveInputToUrl("file:///etc/passwd"))
        assertNull(SearchHandler.resolveInputToUrl("data:text/html,<h1>x</h1>"))
        assertNull(SearchHandler.sanitizeNavigationUrl("content://app.zenbrowser.android/secret"))
    }

    @Test
    fun enforcesStrictExactOriginMatch() {
        assertTrue(
            SearchHandler.isExactOriginMatch(
                "https://bank.example.com/login",
                "https://bank.example.com/settings"
            )
        )
        assertFalse(
            SearchHandler.isExactOriginMatch(
                "https://bank.example.com/login",
                "https://evil-bank.example.com/login"
            )
        )
        assertFalse(
            SearchHandler.isExactOriginMatch(
                "https://bank.example.com/login",
                "http://bank.example.com/login"
            )
        )
        assertFalse(
            SearchHandler.isExactOriginMatch(
                "https://bank.example.com/login",
                "https://bank.example.com.evil.org/login"
            )
        )
    }

    @Test
    fun supportsSafeSameSiteCredentialMatching() {
        // Common Google CSV differences (www., m., accounts., login., http -> https)
        assertEquals("example.com", SearchHandler.extractRegistrableDomain("www.example.com"))
        assertEquals("bank.co.in", SearchHandler.extractRegistrableDomain("https://login.bank.co.in/auth"))
        assertTrue(SearchHandler.isSafeCredentialOriginMatch("https://example.com/login", "https://www.example.com"))
        assertTrue(SearchHandler.isSafeCredentialOriginMatch("https://accounts.google.com/signin", "https://www.google.com"))
        assertTrue(SearchHandler.isSafeCredentialOriginMatch("https://m.example.com", "https://example.com"))
        assertTrue(SearchHandler.isSafeCredentialOriginMatch("https://example.com/login", "http://example.com"))

        // Reject HTTPS -> HTTP downgrade, lookalikes, and different ports/IPs
        assertFalse(SearchHandler.isSafeCredentialOriginMatch("http://example.com/login", "https://example.com"))
        assertFalse(SearchHandler.isSafeCredentialOriginMatch("https://evil-example.com/login", "https://example.com"))
        assertFalse(SearchHandler.isSafeCredentialOriginMatch("https://example.com.evil.org/login", "https://example.com"))
        assertFalse(SearchHandler.isSafeCredentialOriginMatch("http://127.0.0.1:8080", "http://127.0.0.1:3000"))
    }

    @Test
    fun recognizesMagnetIntentAndOtherExternalAppSchemes() {
        val magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Sample"
        assertTrue(SearchHandler.isExternalScheme(magnet))
        assertEquals("torrent app", SearchHandler.externalSchemeLabel(magnet))

        assertTrue(SearchHandler.isExternalScheme("intent://scan/#Intent;scheme=zxing;package=app.zenbrowser.android;end"))
        assertTrue(SearchHandler.isExternalScheme("mailto:hello@example.com"))
        assertEquals("email app", SearchHandler.externalSchemeLabel("mailto:hello@example.com"))
        assertTrue(SearchHandler.isExternalScheme("tel:+15551234567"))
        assertEquals("phone app", SearchHandler.externalSchemeLabel("tel:+15551234567"))
        assertTrue(SearchHandler.isExternalScheme("sms:+15551234567"))
        assertTrue(SearchHandler.isExternalScheme("smsto:+15551234567"))
        assertEquals("messaging app", SearchHandler.externalSchemeLabel("smsto:+15551234567"))
        assertTrue(SearchHandler.isExternalScheme("geo:37.7749,-122.4194"))
        assertTrue(SearchHandler.isExternalScheme("market://details?id=org.videolan.vlc"))
        assertTrue(SearchHandler.isExternalScheme("whatsapp://send?text=hi"))
        assertTrue(SearchHandler.isExternalScheme("tg://resolve?domain=example"))
        assertTrue(SearchHandler.isExternalScheme("upi://pay?pa=test@bank"))
    }

    @Test
    fun rejectsUnsafeWebAndEmptySchemesAsExternal() {
        assertFalse(SearchHandler.isExternalScheme("https://example.com"))
        assertFalse(SearchHandler.isExternalScheme("http://example.com"))
        assertFalse(SearchHandler.isExternalScheme("javascript:alert(1)"))
        assertFalse(SearchHandler.isExternalScheme("data:text/html,hi"))
        assertFalse(SearchHandler.isExternalScheme("file:///etc/passwd"))
        assertFalse(SearchHandler.isExternalScheme("content://app.zenbrowser.android/data"))
        assertFalse(SearchHandler.isExternalScheme("vbscript:msgbox(1)"))
        assertFalse(SearchHandler.isExternalScheme("blob:https://example.com/123"))
        assertFalse(SearchHandler.isExternalScheme("magnet:"))
        assertFalse(SearchHandler.isExternalScheme("tel:"))
        assertFalse(SearchHandler.isExternalScheme("plain search query"))
    }

    @Test
    fun crashLogManagerWritesReportAndPrunesOldFiles() {
        val tempDir = java.nio.file.Files.createTempDirectory("zen_crash_test").toFile()
        try {
            val saved = app.zenbrowser.android.diagnostics.CrashLogManager.writeCrashToDir(
                dir = tempDir,
                threadName = "main",
                throwable = IllegalStateException("boom"),
                appVersion = "1.2.1 (1002001)",
                deviceInfo = "Motorola Edge 60 Fusion",
                androidInfo = "Android 15 (API 35)",
                timestampMs = 1_700_000_000_000L
            )
            assertTrue(saved != null && saved.exists())
            val content = saved!!.readText()
            assertTrue(content.contains("IllegalStateException: boom"))
            assertTrue(content.contains("Thread: main"))
            assertTrue(content.contains("Zen Browser Crash Report"))

            repeat(24) { i ->
                app.zenbrowser.android.diagnostics.CrashLogManager.writeCrashToDir(
                    dir = tempDir,
                    threadName = "worker-$i",
                    throwable = RuntimeException("err-$i"),
                    appVersion = "1.2.1",
                    deviceInfo = "Test",
                    androidInfo = "API 35",
                    timestampMs = 1_700_000_000_000L + (i + 1) * 1000L
                )
            }
            val remaining = tempDir.listFiles { f -> f.name.endsWith(".log") }?.size ?: 0
            assertEquals(20, remaining)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun handlesBackslashSpoofUrlsSafely() {
        val spoofed = "https://evil.com\\@google.com/"
        assertEquals("https://evil.com", SearchHandler.extractOrigin(spoofed))
        assertEquals("evil.com", SearchHandler.extractDomain(spoofed))
        assertFalse(SearchHandler.isExactOriginMatch(spoofed, "https://google.com/"))
        assertTrue(SearchHandler.isExactOriginMatch(spoofed, "https://evil.com/login"))
    }

    @Test
    fun supportsLocalhostUrlsWithOptionalPort() {
        assertEquals("http://localhost/", SearchHandler.resolveInputToUrl("localhost"))
        assertEquals("http://localhost:8080/api", SearchHandler.resolveInputToUrl("localhost:8080/api"))
        assertEquals("http://localhost:3000", SearchHandler.extractOrigin("http://localhost:3000/dashboard"))
        assertEquals("localhost", SearchHandler.extractDomain("http://localhost:3000/dashboard"))
        assertTrue(SearchHandler.isLikelyUrl("localhost:5173"))
    }

    @Test
    fun treatsBareFilenamesAsSearchQueriesNotDomains() {
        assertFalse(SearchHandler.isLikelyUrl("file.txt"))
        assertFalse(SearchHandler.isLikelyUrl("node.js"))
        assertFalse(SearchHandler.isLikelyUrl("notes.md"))
        assertEquals(
            "https://duckduckgo.com/?q=file.txt",
            SearchHandler.resolveInputToUrl("file.txt", app.zenbrowser.android.SearchEngine.DUCKDUCKGO)
        )
        assertEquals(
            "https://search.brave.com/search?q=node.js",
            SearchHandler.resolveInputToUrl("node.js", app.zenbrowser.android.SearchEngine.BRAVE)
        )
    }

    @Test
    fun supportsAllSelectableSearchEngines() {
        val query = "privacy browser"
        assertEquals(
            "https://duckduckgo.com/?q=privacy+browser",
            SearchHandler.resolveInputToUrl(query, app.zenbrowser.android.SearchEngine.DUCKDUCKGO)
        )
        assertEquals(
            "https://search.brave.com/search?q=privacy+browser",
            SearchHandler.resolveInputToUrl(query, app.zenbrowser.android.SearchEngine.BRAVE)
        )
        assertEquals(
            "https://www.startpage.com/sp/search?query=privacy+browser",
            SearchHandler.resolveInputToUrl(query, app.zenbrowser.android.SearchEngine.STARTPAGE)
        )
        assertEquals(
            "https://www.google.com/search?q=privacy+browser",
            SearchHandler.resolveInputToUrl(query, app.zenbrowser.android.SearchEngine.GOOGLE)
        )
    }
}

