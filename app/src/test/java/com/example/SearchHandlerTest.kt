package com.example

import com.example.browser.SearchHandler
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
        assertNull(SearchHandler.sanitizeNavigationUrl("content://com.example/secret"))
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
}
