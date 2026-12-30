package app.zenbrowser.android

import androidx.room.Room
import app.zenbrowser.android.data.BrowserDatabase
import app.zenbrowser.android.passwords.EncryptionManager
import app.zenbrowser.android.passwords.PasswordRepository
import app.zenbrowser.android.passwords.VaultSession
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PasswordRepositoryTest {

    private lateinit var db: BrowserDatabase
    private lateinit var encryptionManager: EncryptionManager
    private lateinit var repository: PasswordRepository

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, BrowserDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        encryptionManager = EncryptionManager()
        repository = PasswordRepository(db.passwordDao(), encryptionManager)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun testSession(): VaultSession = VaultSession(ByteArray(32) { (it + 11).toByte() })

    @Test
    fun rejectsDuplicateOriginAndUsernameWithoutDeletingExistingRow() = runTest {
        testSession().use { session ->
            val firstId = repository.saveCredential(
                name = "Account A",
                url = "https://example.com/login",
                username = "alice@example.com",
                plaintextPassword = "FirstPassword!1",
                session = session
            ).getOrThrow()

            val secondId = repository.saveCredential(
                name = "Account B",
                url = "https://example.com/login",
                username = "bob@example.com",
                plaintextPassword = "SecondPassword!2",
                session = session
            ).getOrThrow()

            // Creating a duplicate (origin, username) must fail.
            val dupCreate = repository.saveCredential(
                id = 0L,
                name = "Duplicate",
                url = "https://example.com/settings",
                username = "alice@example.com",
                plaintextPassword = "OverwritePassword!3",
                session = session
            )
            assertTrue(dupCreate.isFailure)

            // Editing Account B to collide with Account A's username must also fail and keep both rows intact.
            val dupEdit = repository.saveCredential(
                id = secondId,
                name = "Account B Edited",
                url = "https://example.com/login",
                username = "alice@example.com",
                plaintextPassword = "SecondPassword!2",
                session = session
            )
            assertTrue(dupEdit.isFailure)

            val all = repository.getAllSnapshot()
            assertEquals(2, all.size)
            assertEquals("FirstPassword!1", repository.decryptPasswordById(firstId, session))
            assertEquals("SecondPassword!2", repository.decryptPasswordById(secondId, session))
        }
    }

    @Test
    fun preservesCreatedAtAcrossSaveUpdateMetadataAndImportedUpdates() = runTest {
        testSession().use { session ->
            val id = repository.saveCredential(
                name = "Original",
                url = "https://bank.example.org/login",
                username = "user1",
                plaintextPassword = "OldPassword!1",
                session = session
            ).getOrThrow()
            val originalCreatedAt = repository.findById(id)!!.createdAt

            Thread.sleep(15)
            repository.saveCredential(
                id = id,
                name = "Updated Password",
                url = "https://bank.example.org/login",
                username = "user1",
                plaintextPassword = "NewPassword!2",
                session = session
            ).getOrThrow()
            assertEquals(originalCreatedAt, repository.findById(id)!!.createdAt)

            Thread.sleep(15)
            repository.updateCredentialMetadata(
                id = id,
                name = "Updated Meta",
                url = "https://bank.example.org/login",
                username = "user1",
                notes = "note"
            ).getOrThrow()
            val afterMeta = repository.findById(id)!!
            assertEquals(originalCreatedAt, afterMeta.createdAt)
            assertEquals("NewPassword!2", repository.decryptPasswordById(id, session))

            Thread.sleep(15)
            repository.saveImportedCredential(
                name = "Imported Update",
                url = "https://bank.example.org/login",
                origin = "https://bank.example.org",
                username = "user1",
                plaintextPassword = "ImportedPassword!3".toCharArray(),
                existingId = id,
                session = session
            )
            val afterImport = repository.findById(id)!!
            assertEquals(originalCreatedAt, afterImport.createdAt)
            assertEquals("ImportedPassword!3", repository.decryptPasswordById(id, session))
        }
    }

    @Test
    fun importEncryptedBackupDerivesOriginFromSanitizedUrlAndIgnoresJsonOrigin() = runTest {
        testSession().use { session ->
            val entries = JSONArray().apply {
                put(
                    JSONObject().apply {
                        put("name", "Spoofed Entry")
                        put("url", "https://real.example.com/signin")
                        put("origin", "https://trusted-bank.example.org")
                        put("username", "mallory")
                        put("password", "SecretPass!99")
                        put("notes", "should keep real origin")
                    }
                )
                put(
                    JSONObject().apply {
                        put("name", "Invalid Scheme")
                        put("url", "javascript:alert(1)")
                        put("origin", "https://example.com")
                        put("username", "bad")
                        put("password", "Ignored!1")
                    }
                )
            }
            val payload = JSONObject().apply {
                put("format", "zen-browser-vault")
                put("version", 1)
                put("entries", entries)
            }.toString()

            val passphrase = "strong-backup-passphrase"
            val envelope = encryptionManager.encryptBackup(payload, passphrase.toCharArray())
            val count = repository.importEncryptedBackup(envelope, passphrase.toCharArray(), session).getOrThrow()

            assertEquals(1, count)
            val all = repository.getAllSnapshot()
            assertEquals(1, all.size)
            assertEquals("https://real.example.com", all.first().origin)
            assertNotNull(repository.findExact("https://real.example.com", "mallory"))
            assertTrue(repository.findMatchesForUrl("https://trusted-bank.example.org/login").isEmpty())
        }
    }

    @Test
    fun findMatchesForUrlPrioritizesExactAndIncludesSafeSubdomainFallback() = runTest {
        testSession().use { session ->
            repository.saveCredential(
                name = "Exact",
                url = "https://accounts.example.com/login",
                username = "exact@example.com",
                plaintextPassword = "PassExact!1",
                session = session
            ).getOrThrow()
            repository.saveCredential(
                name = "Main WWW",
                url = "https://www.example.com",
                username = "www@example.com",
                plaintextPassword = "PassWww!2",
                session = session
            ).getOrThrow()
            repository.saveCredential(
                name = "Evil Lookalike",
                url = "https://evil-example.com",
                username = "evil@example.com",
                plaintextPassword = "PassEvil!3",
                session = session
            ).getOrThrow()

            val matches = repository.findMatchesForUrl("https://accounts.example.com/signin")
            assertEquals(listOf("exact@example.com", "www@example.com"), matches.map { it.username })

            // HTTPS credential must not match an HTTP page
            val httpMatches = repository.findMatchesForUrl("http://accounts.example.com/signin")
            assertTrue(httpMatches.isEmpty())
        }
    }
}
