package app.zenbrowser.android

import app.zenbrowser.android.browser.TabManager
import app.zenbrowser.android.data.BrowserTabEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabManagerTest {

    @Test
    fun keepsIncognitoTabsSeparateAndNeverPersistsThem() {
        var persistCalls = 0
        var lastPersisted: List<BrowserTabEntity> = emptyList()
        var lastIncognitoClosedCount = 0

        val manager = TabManager(
            onTabsChanged = {
                persistCalls++
                lastPersisted = it
            },
            onLastIncognitoTabClosed = { lastIncognitoClosedCount++ }
        )

        val standard = manager.createTab("https://example.com")
        val callsAfterStandard = persistCalls
        assertEquals(2, manager.tabs.value.size)

        val inc1 = manager.createIncognitoTab("https://private.example.org")
        val inc2 = manager.createIncognitoTab("https://secret.example.net")
        manager.updateTab(inc1.id, persistAfter = true) { it.copy(title = "Updated Private") }
        manager.selectTab(inc1.id)

        assertEquals(callsAfterStandard, persistCalls)
        assertTrue(lastPersisted.none { it.id == inc1.id || it.id == inc2.id })
        assertTrue(manager.isViewingIncognito.value)
        assertEquals(inc1.id, manager.activeTab?.id)
        assertEquals(2, manager.incognitoTabs.value.size)

        // Closing one incognito tab must not trigger last-incognito cleanup.
        manager.closeTab(inc1.id)
        assertEquals(0, lastIncognitoClosedCount)
        assertEquals(inc2.id, manager.activeTab?.id)

        // Closing the final incognito tab triggers cleanup and returns to standard view.
        manager.closeTab(inc2.id)
        assertEquals(1, lastIncognitoClosedCount)
        assertFalse(manager.isViewingIncognito.value)
        assertNull(manager.activeIncognitoTabId.value)
        assertEquals(standard.id, manager.activeTab?.id)
    }

    @Test
    fun closeAllIncognitoTabsClearsOnlyPrivateTabsAndFiresCleanupOnce() {
        var closedIds = mutableListOf<String>()
        var lastClosedCount = 0
        val manager = TabManager(
            onTabClosed = { closedIds.add(it) },
            onLastIncognitoTabClosed = { lastClosedCount++ }
        )

        val normal = manager.createTab("https://news.example.com")
        val inc1 = manager.createIncognitoTab("https://a.example.com")
        val inc2 = manager.createIncognitoTab("https://b.example.com")

        manager.closeAllIncognitoTabs()
        assertEquals(1, lastClosedCount)
        assertTrue(manager.incognitoTabs.value.isEmpty())
        assertTrue(closedIds.containsAll(listOf(inc1.id, inc2.id)))
        assertNotNull(manager.findTab(normal.id))
        assertFalse(manager.isViewingIncognito.value)

        // Calling again with no incognito tabs is a no-op.
        manager.closeAllIncognitoTabs()
        assertEquals(1, lastClosedCount)
    }

    @Test
    fun closeAllStandardTabsAlwaysLeavesOneFreshTab() {
        val manager = TabManager()
        manager.createTab("https://one.example.com")
        manager.createTab("https://two.example.com")
        manager.closeAllTabs()
        assertEquals(1, manager.tabs.value.size)
        assertTrue(manager.tabs.value.first().isBlank)
        assertFalse(manager.tabs.value.first().isIncognito)
    }

    @Test
    fun blocksDangerousSchemesWhenCreatingTabs() {
        val manager = TabManager()
        val tab = manager.createTab("javascript:alert(1)")
        assertEquals("", tab.url)
        assertEquals("", tab.domain)
    }
}
