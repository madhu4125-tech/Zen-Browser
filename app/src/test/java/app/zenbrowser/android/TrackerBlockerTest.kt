package app.zenbrowser.android

import app.zenbrowser.android.privacy.TrackerBlocker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackerBlockerTest {

    private val blocker = TrackerBlocker.fromDomainSet(
        setOf(
            "google-analytics.com",
            "doubleclick.net",
            "connect.facebook.net"
        )
    )

    @Test
    fun blocksExactTrackerDomainAndSubdomains() {
        assertTrue(blocker.shouldBlock("https://google-analytics.com/collect", "https://example.org"))
        assertTrue(blocker.shouldBlock("https://www.google-analytics.com/analytics.js", "https://example.org"))
        assertTrue(blocker.shouldBlock("https://stats.g.doubleclick.net/pixel", "https://news.example.com"))
    }

    @Test
    fun doesNotBlockUnrelatedDomainsSharingSubstring() {
        assertFalse(blocker.shouldBlock("https://mygoogle-analytics.com/app.js", "https://example.org"))
        assertFalse(blocker.shouldBlock("https://notdoubleclick.net/image.png", "https://example.org"))
        assertFalse(blocker.shouldBlock("https://example-connect.facebook.net.evil.org/x", "https://example.org"))
    }

    @Test
    fun allowsFirstPartyHostEvenIfListed() {
        assertFalse(blocker.shouldBlock("https://google-analytics.com/docs", "https://google-analytics.com"))
        assertFalse(blocker.shouldBlock("https://sub.google-analytics.com/a", "https://google-analytics.com"))
    }

    @Test
    fun handlesBackslashSpoofUrlWhenExtractingHost() {
        val spoofedTracker = "https://google-analytics.com\\@safe.example.com/collect"
        assertTrue(blocker.shouldBlock(spoofedTracker, "https://safe.example.com/"))

        val spoofedPage = "https://evil.com\\@google.com/"
        assertTrue(blocker.shouldBlock("https://doubleclick.net/ad", spoofedPage))
        assertFalse(blocker.shouldBlock("https://doubleclick.net/ad", "https://doubleclick.net\\@google.com/"))
    }
}

