package app.zenbrowser.android.updater

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import app.zenbrowser.android.AppConfig
import app.zenbrowser.android.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

data class ReleaseInfo(
    val tagName: String,
    val notes: String,
    val apkName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val sha256DownloadUrl: String,
    val htmlUrl: String = ""
)

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val release: ReleaseInfo) : UpdateCheckResult
    data class UpToDate(val currentVersion: String) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

/**
 * Strictly user-initiated GitHub Releases updater modeled after SMART-SMS-Plus.
 * Never runs in the background, verifies SHA-256 fail-closed, and confirms package name,
 * strictly newer versionCode, and matching signing certificate before launching the installer.
 */
class GitHubUpdater(private val context: Context) {

    suspend fun checkForUpdate(
        repo: String = AppConfig.GITHUB_REPO,
        currentVersion: String = BuildConfig.VERSION_NAME
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val url = URL("https://api.github.com/repos/$repo/releases/latest")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Zen-Browser/${BuildConfig.VERSION_NAME}")
        }

        try {
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                return@withContext UpdateCheckResult.Error(
                    "No public release found (repository may be private or have no releases yet)."
                )
            }
            if (code !in 200..299) {
                return@withContext UpdateCheckResult.Error("GitHub returned HTTP $code")
            }

            val body = readStreamBounded(conn.inputStream, MAX_METADATA_BYTES)
                ?: return@withContext UpdateCheckResult.Error("Release response exceeded size limit.")
            val json = JSONObject(body)
            val tagName = json.optString("tag_name").trim()
            val notes = json.optString("body").trim().ifEmpty { "Bug fixes and improvements." }
            val htmlUrl = json.optString("html_url").trim()

            if (!VersionComparator.isNewerVersion(tagName, currentVersion)) {
                return@withContext UpdateCheckResult.UpToDate(currentVersion)
            }

            val assets = json.optJSONArray("assets")
            var apkName: String? = null
            var apkUrl: String? = null
            var apkSize = 0L
            var shaUrl: String? = null

            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val name = asset.optString("name")
                    val downloadUrl = asset.optString("browser_download_url")
                    when {
                        name.endsWith(".apk", ignoreCase = true) &&
                            !name.contains("unsigned", ignoreCase = true) -> {
                            apkName = name
                            apkUrl = downloadUrl
                            apkSize = asset.optLong("size", 0L)
                        }
                        name.endsWith(".sha256", ignoreCase = true) -> {
                            shaUrl = downloadUrl
                        }
                    }
                }
            }

            if (apkName == null || apkUrl == null) {
                return@withContext UpdateCheckResult.Error("Release $tagName has no signed APK yet.")
            }
            if (shaUrl.isNullOrBlank()) {
                return@withContext UpdateCheckResult.Error("Release $tagName is missing its SHA-256 checksum.")
            }

            UpdateCheckResult.UpdateAvailable(
                ReleaseInfo(
                    tagName = tagName,
                    notes = notes,
                    apkName = File(apkName).name,
                    apkDownloadUrl = apkUrl,
                    apkSizeBytes = apkSize,
                    sha256DownloadUrl = shaUrl,
                    htmlUrl = htmlUrl
                )
            )
        } catch (e: Exception) {
            UpdateCheckResult.Error(e.message ?: "Could not check for updates")
        } finally {
            conn.disconnect()
        }
    }

    suspend fun downloadAndVerifyApk(
        release: ReleaseInfo,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = File(release.apkName).name
            require(safeName.endsWith(".apk", ignoreCase = true)) {
                "Invalid APK asset name — update aborted."
            }
            require(release.sha256DownloadUrl.startsWith("https://")) {
                "Insecure checksum URL — update aborted."
            }
            require(release.apkDownloadUrl.startsWith("https://")) {
                "Insecure APK download URL — update aborted."
            }

            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            updatesDir.listFiles()?.forEach { it.delete() }
            val targetFile = File(updatesDir, safeName)

            val conn = (URL(release.apkDownloadUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Zen-Browser/${BuildConfig.VERSION_NAME}")
            }

            try {
                val code = conn.responseCode
                check(code in 200..299) { "Download failed (HTTP $code)" }
                val totalBytes = if (conn.contentLengthLong > 0) conn.contentLengthLong else release.apkSizeBytes
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L

                conn.inputStream.use { input ->
                    targetFile.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            downloaded += read
                            if (downloaded > MAX_APK_BYTES) {
                                error("Update APK exceeds maximum allowed size — update aborted.")
                            }
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            if (totalBytes > 0) {
                                onProgress((downloaded.toFloat() / totalBytes).coerceIn(0f, 1f))
                            }
                        }
                    }
                }

                val expectedHex = fetchExpectedSha256(release.sha256DownloadUrl)
                val actualHex = digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
                verifySha256FailClosed(actualHex, expectedHex).getOrThrow()
                verifyDownloadedApkPackage(targetFile).getOrThrow()

                onProgress(1f)
                targetFile
            } catch (e: Throwable) {
                targetFile.delete()
                throw e
            } finally {
                conn.disconnect()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun verifyDownloadedApkPackage(apkFile: File): Result<Unit> = runCatching {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }

        val installedInfo = pm.getPackageInfo(context.packageName, flags)
        val archiveInfo = pm.getPackageArchiveInfo(apkFile.path, flags)
            ?: error("Downloaded file is not a valid Android APK — update aborted.")

        val installedVersion = PackageInfoCompat.getLongVersionCode(installedInfo)
        val archiveVersion = PackageInfoCompat.getLongVersionCode(archiveInfo)
        val installedCerts = extractSigningCertDigests(installedInfo)
        val archiveCerts = extractSigningCertDigests(archiveInfo)

        verifyApkMetadata(
            expectedPackage = context.packageName,
            installedVersionCode = installedVersion,
            installedCertDigests = installedCerts,
            archivePackage = archiveInfo.packageName,
            archiveVersionCode = archiveVersion,
            archiveCertDigests = archiveCerts
        ).getOrThrow()
    }

    @Suppress("DEPRECATION")
    private fun extractSigningCertDigests(pkgInfo: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = pkgInfo.signingInfo ?: return emptySet()
            if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners
            else signingInfo.signingCertificateHistory
        } else {
            pkgInfo.signatures
        } ?: return emptySet()

        return signatures.mapNotNull { sig ->
            runCatching {
                MessageDigest.getInstance("SHA-256")
                    .digest(sig.toByteArray())
                    .joinToString("") { "%02x".format(Locale.US, it) }
            }.getOrNull()
        }.toSet()
    }

    private fun fetchExpectedSha256(shaUrl: String): String? = runCatching {
        val conn = (URL(shaUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 10_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Zen-Browser/${BuildConfig.VERSION_NAME}")
        }
        try {
            if (conn.responseCode !in 200..299) return null
            val text = readStreamBounded(conn.inputStream, MAX_CHECKSUM_BYTES) ?: return null
            parseSha256Hex(text)
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    fun canInstallPackages(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun createUnknownAppsSettingsIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
        }
    }

    fun createInstallApkIntent(apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK
        }
    }

    companion object {
        private const val MAX_METADATA_BYTES = 1 * 1024 * 1024 // 1 MB
        private const val MAX_CHECKSUM_BYTES = 64 * 1024 // 64 KB
        private const val MAX_APK_BYTES = 200L * 1024L * 1024L // 200 MB

        /** Deletes stale downloaded update APKs from cacheDir/updates to reclaim storage. */
        fun cleanStaleUpdateApks(context: Context) {
            runCatching {
                val updatesDir = File(context.cacheDir, "updates")
                if (updatesDir.exists()) {
                    updatesDir.listFiles()?.forEach { file ->
                        if (file.isFile) file.delete()
                    }
                }
            }
        }

        private val sha256HexRegex = Regex("^[0-9a-fA-F]{64}$")

        private fun readStreamBounded(input: InputStream, maxBytes: Int): String? {
            return input.use { stream ->
                val buffer = ByteArray(8192)
                val out = ByteArrayOutputStream()
                var total = 0
                while (true) {
                    val read = stream.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) return null
                    out.write(buffer, 0, read)
                }
                out.toString(Charsets.UTF_8.name())
            }
        }

        fun parseSha256Hex(raw: String?): String? {
            val token = raw?.trim()?.split(Regex("\\s+"))?.firstOrNull() ?: return null
            return token.takeIf { sha256HexRegex.matches(it) }?.lowercase(Locale.ROOT)
        }

        fun verifySha256FailClosed(actualHex: String, expectedHex: String?): Result<Unit> {
            val normalizedExpected = parseSha256Hex(expectedHex)
                ?: return Result.failure(IllegalStateException("Could not verify SHA-256 checksum — download aborted."))
            val normalizedActual = parseSha256Hex(actualHex)
                ?: return Result.failure(IllegalStateException("Computed SHA-256 checksum is invalid — download aborted."))
            return if (normalizedActual == normalizedExpected) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException("SHA-256 checksum mismatch — download aborted."))
            }
        }

        fun verifyApkMetadata(
            expectedPackage: String,
            installedVersionCode: Long,
            installedCertDigests: Set<String>,
            archivePackage: String?,
            archiveVersionCode: Long,
            archiveCertDigests: Set<String>
        ): Result<Unit> {
            if (archivePackage.isNullOrBlank() || archivePackage != expectedPackage) {
                return Result.failure(
                    IllegalStateException("Update package name mismatch — install aborted.")
                )
            }
            if (archiveVersionCode <= installedVersionCode) {
                return Result.failure(
                    IllegalStateException("Update version code is not newer than installed app — install aborted.")
                )
            }
            if (installedCertDigests.isEmpty() || archiveCertDigests.isEmpty()) {
                return Result.failure(
                    IllegalStateException("Could not verify signing certificate — install aborted.")
                )
            }
            if (installedCertDigests != archiveCertDigests) {
                return Result.failure(
                    IllegalStateException("Update signing certificate mismatch — install aborted.")
                )
            }
            return Result.success(Unit)
        }
    }
}
