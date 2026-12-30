package app.zenbrowser.android

import app.zenbrowser.android.updater.GitHubUpdater
import app.zenbrowser.android.updater.VersionComparator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubUpdaterTest {

    @Test
    fun versionComparator_comparesSemverTags() {
        assertTrue(VersionComparator.isNewerVersion("v1.2.0", "1.1.9"))
        assertTrue(VersionComparator.isNewerVersion("1.1.10", "1.1.9"))
        assertFalse(VersionComparator.isNewerVersion("v1.1.9", "1.1.9"))
        assertFalse(VersionComparator.isNewerVersion("v1.1.8", "1.1.9"))
        assertFalse(VersionComparator.isNewerVersion("", "1.1.9"))
        assertEquals(listOf(1, 2, 0), VersionComparator.parseParts("v1.2.0-rc1"))
    }

    @Test
    fun parseSha256Hex_acceptsValidSha256sumOutput() {
        val hash = "a".repeat(64)
        assertEquals(hash, GitHubUpdater.parseSha256Hex("$hash  zen-browser-v1.1.9.apk\n"))
        assertEquals(hash, GitHubUpdater.parseSha256Hex(hash.uppercase()))
        assertNull(GitHubUpdater.parseSha256Hex("not-a-hash"))
        assertNull(GitHubUpdater.parseSha256Hex(null))
    }

    @Test
    fun verifySha256FailClosed_rejectsMismatchAndMissing() {
        val expected = "0123456789abcdef".repeat(4)
        val wrong = "fedcba9876543210".repeat(4)
        assertTrue(GitHubUpdater.verifySha256FailClosed(expected, expected).isSuccess)
        assertTrue(GitHubUpdater.verifySha256FailClosed(wrong, expected).isFailure)
        assertTrue(GitHubUpdater.verifySha256FailClosed(expected, null).isFailure)
    }

    @Test
    fun verifyApkMetadata_enforcesPackageVersionAndCert() {
        val cert = setOf("a".repeat(64))
        val otherCert = setOf("b".repeat(64))
        assertTrue(
            GitHubUpdater.verifyApkMetadata(
                expectedPackage = "app.zenbrowser.android",
                installedVersionCode = 1001009L,
                installedCertDigests = cert,
                archivePackage = "app.zenbrowser.android",
                archiveVersionCode = 1001010L,
                archiveCertDigests = cert
            ).isSuccess
        )
        assertTrue(
            GitHubUpdater.verifyApkMetadata(
                expectedPackage = "app.zenbrowser.android",
                installedVersionCode = 1001009L,
                installedCertDigests = cert,
                archivePackage = "com.evil.browser",
                archiveVersionCode = 1001010L,
                archiveCertDigests = cert
            ).isFailure
        )
        assertTrue(
            GitHubUpdater.verifyApkMetadata(
                expectedPackage = "app.zenbrowser.android",
                installedVersionCode = 1001009L,
                installedCertDigests = cert,
                archivePackage = "app.zenbrowser.android",
                archiveVersionCode = 1001009L,
                archiveCertDigests = cert
            ).isFailure
        )
        assertTrue(
            GitHubUpdater.verifyApkMetadata(
                expectedPackage = "app.zenbrowser.android",
                installedVersionCode = 1001009L,
                installedCertDigests = cert,
                archivePackage = "app.zenbrowser.android",
                archiveVersionCode = 1001010L,
                archiveCertDigests = otherCert
            ).isFailure
        )
    }
}
