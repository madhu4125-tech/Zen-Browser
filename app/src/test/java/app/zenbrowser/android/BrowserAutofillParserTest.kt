package app.zenbrowser.android

import android.text.InputType
import android.view.View
import app.zenbrowser.android.passwords.AutofillNodeDescriptor
import app.zenbrowser.android.passwords.BrowserAutofillService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserAutofillParserTest {

    @Test
    fun allowlistAcceptsKnownBrowsersAndRejectsUnknownPackages() {
        assertTrue(BrowserAutofillService.isAllowedBrowserPackage("app.zenbrowser.android"))
        assertTrue(BrowserAutofillService.isAllowedBrowserPackage("com.android.chrome"))
        assertTrue(BrowserAutofillService.isAllowedBrowserPackage("org.mozilla.firefox"))
        assertTrue(BrowserAutofillService.isAllowedBrowserPackage("com.brave.browser"))
        assertFalse(BrowserAutofillService.isAllowedBrowserPackage("com.evil.phishingapp"))
        assertFalse(BrowserAutofillService.isAllowedBrowserPackage(""))
        assertFalse(BrowserAutofillService.isAllowedBrowserPackage(null))
    }

    @Test
    fun rejectsRawBitMasksThatAreNotRealPasswordInputTypes() {
        // 0x80 alone has class == 0 (not TYPE_CLASS_TEXT or TYPE_CLASS_NUMBER).
        assertFalse(BrowserAutofillService.isPasswordInputType(0x80))
        // 0x10 alone has class == 0.
        assertFalse(BrowserAutofillService.isPasswordInputType(0x10))
        // TYPE_CLASS_DATETIME (4) with variation 0x10 is DATE, not password.
        assertFalse(BrowserAutofillService.isPasswordInputType(InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE))
        // TYPE_CLASS_TEXT with TYPE_TEXT_VARIATION_EMAIL_SUBJECT (0x30) or URI (0x10) must not match password.
        assertFalse(BrowserAutofillService.isPasswordInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI))
        assertFalse(BrowserAutofillService.isPasswordInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_NORMAL))

        // Valid masked password types:
        assertTrue(BrowserAutofillService.isPasswordInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD))
        assertTrue(BrowserAutofillService.isPasswordInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD))
        assertTrue(BrowserAutofillService.isPasswordInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD))
        assertTrue(BrowserAutofillService.isPasswordInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD))

        // Valid username/email types:
        assertTrue(BrowserAutofillService.isUsernameInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
        assertTrue(BrowserAutofillService.isUsernameInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS))
        assertFalse(BrowserAutofillService.isUsernameInputType(0x20))
    }

    @Test
    fun detectsPasswordFromHtmlInfoAndFirstMatchWins() {
        val nodes = listOf(
            AutofillNodeDescriptor(id = "root", webScheme = "https", webDomain = "accounts.example.com"),
            AutofillNodeDescriptor(
                id = "user1",
                htmlTag = "input",
                htmlAttributes = mapOf("type" to "email", "autocomplete" to "username")
            ),
            AutofillNodeDescriptor(
                id = "user2",
                htmlTag = "input",
                htmlAttributes = mapOf("type" to "text")
            ),
            AutofillNodeDescriptor(
                id = "pass1",
                htmlTag = "input",
                htmlAttributes = mapOf("type" to "password")
            ),
            AutofillNodeDescriptor(
                id = "pass2",
                htmlTag = "input",
                htmlAttributes = mapOf("type" to "password")
            )
        )

        val parsed = BrowserAutofillService.parseDescriptors(nodes)
        assertNotNull(parsed)
        assertEquals("https", parsed?.webScheme)
        assertEquals("accounts.example.com", parsed?.webDomain)
        assertEquals("user1", parsed?.usernameId)
        assertEquals("pass1", parsed?.passwordId)
    }

    @Test
    fun detectsPasswordFromAutofillHintsAndProperInputType() {
        val byHint = BrowserAutofillService.parseDescriptors(
            listOf(
                AutofillNodeDescriptor(id = "web", webDomain = "login.example.org"),
                AutofillNodeDescriptor(id = "u", autofillHints = listOf("username")),
                AutofillNodeDescriptor(id = "p", autofillHints = listOf("newPassword"))
            )
        )
        assertEquals("u", byHint?.usernameId)
        assertEquals("p", byHint?.passwordId)

        val byType = BrowserAutofillService.parseDescriptors(
            listOf(
                AutofillNodeDescriptor(id = "web", webDomain = "pin.example.org"),
                AutofillNodeDescriptor(
                    id = "pin",
                    inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                )
            )
        )
        assertNull(byType?.usernameId)
        assertEquals("pin", byType?.passwordId)
    }

    @Test
    fun ignoresRawUnmaskedBitsAndRejectsInvalidDomains() {
        val noRealPassword = BrowserAutofillService.parseDescriptors(
            listOf(
                AutofillNodeDescriptor(id = "web", webDomain = "example.com"),
                AutofillNodeDescriptor(id = "raw80", inputType = 0x80, className = "android.widget.EditText"),
                AutofillNodeDescriptor(id = "raw10", inputType = 0x10, className = "android.widget.EditText")
            )
        )
        assertNull(noRealPassword)

        val badDomain = BrowserAutofillService.parseDescriptors(
            listOf(
                AutofillNodeDescriptor(id = "web", webDomain = "evil.com\\@google.com"),
                AutofillNodeDescriptor(
                    id = "p",
                    htmlTag = "input",
                    htmlAttributes = mapOf("type" to "password")
                )
            )
        )
        assertNull(badDomain)

        val nonTextPasswordIgnored = BrowserAutofillService.parseDescriptors(
            listOf(
                AutofillNodeDescriptor(id = "web", webDomain = "example.com"),
                AutofillNodeDescriptor(
                    id = "p",
                    autofillType = View.AUTOFILL_TYPE_TOGGLE,
                    htmlTag = "input",
                    htmlAttributes = mapOf("type" to "password")
                )
            )
        )
        assertNull(nonTextPasswordIgnored)
    }
}
