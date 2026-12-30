package app.zenbrowser.android

import androidx.room.Room
import app.zenbrowser.android.data.BrowserDatabase
import app.zenbrowser.android.data.BookmarkEntity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Migration test scaffold for [BrowserDatabase].
 * Verifies the version 1 database opens cleanly with the registered [BrowserDatabase.MIGRATIONS]
 * and that exported schema JSON (`1.json`) is present for future migration tests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DatabaseMigrationTest {

    @Test
    fun version1DatabaseOpensAndRoundTripsWithConfiguredMigrations() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val dbName = "migration_scaffold_test.db"
        context.deleteDatabase(dbName)
        val db = Room.databaseBuilder(context, BrowserDatabase::class.java, dbName)
            .addMigrations(*BrowserDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            db.bookmarkDao().upsert(
                BookmarkEntity(title = "Example", url = "https://example.com", domain = "example.com")
            )
            assertEquals(1, db.bookmarkDao().count())
            assertEquals("https://example.com", db.bookmarkDao().findByUrl("https://example.com")?.url)
        } finally {
            db.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun exportedSchemaJsonExistsForVersion1() {
        val schemaFile = File("schemas/app.zenbrowser.android.data.BrowserDatabase/1.json")
        assertTrue(
            "Expected exported Room schema at ${schemaFile.absolutePath}",
            schemaFile.exists() && schemaFile.length() > 0L
        )
    }
}
