package app.zenbrowser.android

import app.zenbrowser.android.passwords.ChromeCsvImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChromeCsvImporterTest {

    @Test
    fun parsesQuotedFieldsAndDetectsDuplicatesByOriginAndUsername() {
        val csv = "\uFEFFname,url,username,password,note\n" +
            "\"Example, Inc.\",https://example.com/login,alice@example.com,\"p\"\"ass,word!\",primary\n" +
            "GitHub,https://github.com/login,alice,secret123,\n"

        val existing = mapOf(("https://github.com" to "alice") to 42L)
        val result = ChromeCsvImporter.parseCsv(csv, existing)
        assertTrue(result.isSuccess)

        val items = result.getOrThrow()
        assertEquals(2, items.size)

        assertEquals("Example, Inc.", items[0].name)
        assertEquals("p\"ass,word!", String(items[0].passwordCopy()))
        assertFalse(items[0].isDuplicate)

        assertTrue(items[1].isDuplicate)
        assertEquals(42L, items[1].existingId)

        // Verify wiping clears in-memory plaintext password buffer
        items[0].wipe()
        assertTrue(items[0].passwordCopy().all { it == '\u0000' })
    }

    @Test
    fun rejectsMalformedHeader() {
        val res = ChromeCsvImporter.parseCsv("foo,bar,baz\n1,2,3\n")
        assertTrue(res.isFailure)
    }

    @Test
    fun tracksSkippedAndroidAppEntriesAndInvalidRows() {
        val csv = "name,url,username,password,note\n" +
            "Example,https://example.com/login,alice,secret123,\n" +
            "Some App,android://abc123==@com.example.app/,bob,apppass,\n" +
            "Another App,android://def456==@com.other.app/,carol,apppass2,\n" +
            "Missing Pass,https://broken.example.com,dave,,\n"
        val res = ChromeCsvImporter.parseCsvWithStats(csv).getOrThrow()
        assertEquals(1, res.items.size)
        assertEquals(2, res.skippedAndroidAppCount)
        assertEquals(1, res.skippedOtherCount)
        res.items.forEach { it.wipe() }
    }
}
