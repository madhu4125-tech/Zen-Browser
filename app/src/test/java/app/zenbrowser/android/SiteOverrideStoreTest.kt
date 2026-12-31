package app.zenbrowser.android

import app.zenbrowser.android.data.BrowserPreferences
import app.zenbrowser.android.data.SiteOverrideStore
import app.zenbrowser.android.data.SitePrivacyOverride
import app.zenbrowser.android.privacy.PrivacyManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SiteOverrideStoreTest {

    @Test
    fun roundTripsAndNormalizesDomainOverrides() {
        var json = SiteOverrideStore.withOverride(
            "{}",
            "WWW.Example.COM.",
            SitePrivacyOverride(trackerBlocking = false, javascript = true, blockThirdPartyCookies = false, desktopMode = true)
        )
        val loaded = SiteOverrideStore.getForDomain(json, "example.com")
        assertNotNull(loaded)
        assertEquals(false, loaded!!.trackerBlocking)
        assertEquals(true, loaded.javascript)
        assertEquals(false, loaded.blockThirdPartyCookies)
        assertEquals(true, loaded.desktopMode)

        json = SiteOverrideStore.withoutOverride(json, "www.example.com")
        assertNull(SiteOverrideStore.getForDomain(json, "example.com"))
    }

    @Test
    fun emptyOverrideRemovesEntryAndMalformedJsonFallsBackSafely() {
        val withOne = SiteOverrideStore.withOverride(
            "{}",
            "news.example.org",
            SitePrivacyOverride(javascript = false)
        )
        val cleared = SiteOverrideStore.withOverride(withOne, "news.example.org", SitePrivacyOverride())
        assertTrue(SiteOverrideStore.parseAll(cleared).isEmpty())
        assertTrue(SiteOverrideStore.parseAll("{invalid-json").isEmpty())
    }

    @Test
    fun duckDuckGoLiteAndPrivacyHeadersWork() {
        assertEquals(SearchEngine.DUCKDUCKGO_LITE, SearchEngine.fromName("DuckDuckGo Lite"))
        assertTrue(SearchEngine.DUCKDUCKGO_LITE.urlTemplate.startsWith("https://lite.duckduckgo.com/"))

        val onHeaders = PrivacyManager.privacyHeaders(BrowserPreferences(sendGpcAndDnt = true))
        assertEquals("1", onHeaders["Sec-GPC"])
        assertEquals("1", onHeaders["DNT"])

        val offHeaders = PrivacyManager.privacyHeaders(BrowserPreferences(sendGpcAndDnt = false))
        assertFalse(offHeaders.isNotEmpty())
    }
}
