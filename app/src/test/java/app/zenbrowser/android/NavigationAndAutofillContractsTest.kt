package app.zenbrowser.android

import app.zenbrowser.android.controllers.UnlockedAutofillState
import app.zenbrowser.android.passwords.PasswordMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationAndAutofillContractsTest {

    @Test
    fun primaryDestinationsContainUnifiedHomeDownloadsMore() {
        assertEquals(
            listOf(PrimaryDestination.HOME, PrimaryDestination.DOWNLOADS, PrimaryDestination.MORE),
            PrimaryDestination.entries
        )
    }

    @Test
    fun secondaryScreensExcludeRemovedVideoDownloaderAndIncludeTabs() {
        assertTrue(SecondaryScreen.entries.contains(SecondaryScreen.TABS))
        assertFalse(SecondaryScreen.entries.any { it.name == "VIDEO_DOWNLOADER" })
    }

    @Test
    fun settingsCategoriesExcludeRemovedPasswordsCategory() {
        assertFalse(SettingsCategory.entries.any { it.name == "PASSWORDS" })
    }

    @Test
    fun unlockedAutofillDefaultsToHiddenPassword() {
        val meta = PasswordMeta(
            id = 42L,
            name = "Example",
            url = "https://example.com/login",
            origin = "https://example.com",
            username = "alice",
            notes = "",
            updatedAt = 0L
        )
        val state = UnlockedAutofillState(
            tabId = "tab-1",
            meta = meta,
            password = "secret-password",
            lastFillResult = "username"
        )
        assertFalse(state.revealPassword)
        assertTrue(state.copy(revealPassword = true).revealPassword)
        assertEquals("secret-password", state.copy(lastFillResult = "password").password)
    }
}
