package app.zenbrowser.android.downloads

import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import app.zenbrowser.android.browser.SearchHandler
import app.zenbrowser.android.data.BrowserRepository
import app.zenbrowser.android.data.DownloadEntity
import app.zenbrowser.android.data.DownloadKind
import app.zenbrowser.android.data.DownloadStatus
import java.io.File

/**
 * Wraps Android DownloadManager with scoped storage Downloads directory integration,
 * filename sanitization, Cookie/Referer forwarding for authenticated downloads,
 * progress inspection, and safe content-URI file opening.
 */
class FileDownloadManager(
    private val context: Context,
    private val repository: BrowserRepository
) {
    private val systemManager: DownloadManager =
        context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    suspend fun enqueueDownload(
        url: String,
        suggestedFilename: String? = null,
        mimeType: String? = null,
        contentDisposition: String? = null,
        kind: DownloadKind = DownloadKind.FILE,
        userAgent: String? = null,
        referer: String? = null,
        includeCookies: Boolean = true
    ): Result<DownloadEntity> {
        return runCatching {
            val safeUrl = SearchHandler.sanitizeNavigationUrl(url)
                ?: throw IllegalArgumentException("Only HTTP and HTTPS download URLs are supported.")

            val guessedName = suggestedFilename?.takeIf { it.isNotBlank() }
                ?: URLUtil.guessFileName(safeUrl, contentDisposition, mimeType)
            val cleanName = sanitizeFilename(guessedName, kind)
            val resolvedMime = mimeType?.takeIf { it.isNotBlank() }
                ?: guessMimeFromFilename(cleanName)
                ?: "application/octet-stream"

            val safeReferer = SearchHandler.sanitizeNavigationUrl(referer)
            val cookies = if (includeCookies) {
                runCatching { CookieManager.getInstance().getCookie(safeUrl) }.getOrNull()
            } else {
                null
            }

            val request = DownloadManager.Request(Uri.parse(safeUrl)).apply {
                setTitle(cleanName)
                setDescription(SearchHandler.extractDomain(safeUrl))
                setMimeType(resolvedMime)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, cleanName)
                if (!userAgent.isNullOrBlank()) {
                    addRequestHeader("User-Agent", userAgent)
                }
                if (!cookies.isNullOrBlank()) {
                    addRequestHeader("Cookie", cookies)
                }
                if (!safeReferer.isNullOrBlank()) {
                    addRequestHeader("Referer", safeReferer)
                }
                setAllowedOverMetered(true)
                setAllowedOverRoaming(true)
            }

            val systemId = systemManager.enqueue(request)
            val entity = DownloadEntity(
                systemDownloadId = systemId,
                filename = cleanName,
                url = safeUrl,
                sourceDomain = SearchHandler.extractDomain(safeUrl),
                mimeType = resolvedMime,
                kind = kind.name,
                status = DownloadStatus.DOWNLOADING.name
            )
            val rowId = repository.insertDownload(entity)
            entity.copy(id = rowId)
        }
    }

    suspend fun refreshActiveDownloads() {
        val active = repository.getActiveSystemDownloads()
        for (item in active) {
            val query = DownloadManager.Query().setFilterById(item.systemDownloadId)
            var cursor: Cursor? = null
            try {
                cursor = systemManager.query(query)
                if (cursor != null && cursor.moveToFirst()) {
                    val statusIdx = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                    val downloadedIdx = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                    val totalIdx = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                    val localUriIdx = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                    val reasonIdx = cursor.getColumnIndex(DownloadManager.COLUMN_REASON)

                    val rawStatus = if (statusIdx >= 0) cursor.getInt(statusIdx) else DownloadManager.STATUS_PENDING
                    val downloaded = if (downloadedIdx >= 0) cursor.getLong(downloadedIdx) else 0L
                    val total = if (totalIdx >= 0) cursor.getLong(totalIdx) else -1L
                    val localUri = if (localUriIdx >= 0) cursor.getString(localUriIdx).orEmpty() else ""
                    val reason = if (reasonIdx >= 0) cursor.getInt(reasonIdx) else 0

                    val mappedStatus = when (rawStatus) {
                        DownloadManager.STATUS_SUCCESSFUL -> DownloadStatus.COMPLETED
                        DownloadManager.STATUS_FAILED -> DownloadStatus.FAILED
                        DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PAUSED -> DownloadStatus.DOWNLOADING
                        else -> DownloadStatus.QUEUED
                    }

                    val errorMsg = if (mappedStatus == DownloadStatus.FAILED) {
                        mapFailureReason(reason)
                    } else ""

                    repository.updateDownload(
                        item.copy(
                            status = mappedStatus.name,
                            bytesDownloaded = downloaded,
                            totalBytes = total,
                            localUri = localUri,
                            errorMessage = errorMsg
                        )
                    )
                } else {
                    repository.updateDownload(
                        item.copy(
                            status = DownloadStatus.CANCELLED.name,
                            errorMessage = "Removed from Downloads manager"
                        )
                    )
                }
            } finally {
                cursor?.close()
            }
        }
    }

    private fun resolveContentUri(item: DownloadEntity): Uri? {
        val systemUri = if (item.systemDownloadId > 0) {
            runCatching { systemManager.getUriForDownloadedFile(item.systemDownloadId) }.getOrNull()
        } else {
            null
        }
        val candidate = systemUri ?: item.localUri.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
        // Never fall back to file:// URIs (avoids FileUriExposedException and enforces scoped access).
        return candidate?.takeIf { it.scheme.equals("content", ignoreCase = true) }
    }

    fun openDownloadedFile(item: DownloadEntity): Boolean {
        val uri = resolveContentUri(item) ?: return false

        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, item.mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    fun shareDownloadedFile(item: DownloadEntity): Boolean {
        val uri = resolveContentUri(item) ?: return false
        val mime = item.mimeType.ifBlank { "*/*" }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, item.filename)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "Share ${item.filename}").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(chooser)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    suspend fun removeRecord(item: DownloadEntity, deleteSystemEntry: Boolean = false) {
        if (deleteSystemEntry && item.systemDownloadId > 0) {
            runCatching { systemManager.remove(item.systemDownloadId) }
        }
        repository.deleteDownload(item.id)
    }

    suspend fun cancelDownload(item: DownloadEntity): Boolean {
        if (item.systemDownloadId <= 0) return false
        runCatching { systemManager.remove(item.systemDownloadId) }
        repository.updateDownload(item.copy(status = DownloadStatus.CANCELLED.name, errorMessage = "Cancelled"))
        return true
    }

    companion object {
        fun sanitizeFilename(raw: String, kind: DownloadKind): String {
            val base = File(raw).name
                .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
                .trim('.', ' ')
            val fallbackExt = if (kind == DownloadKind.VIDEO) ".mp4" else ".bin"
            val result = if (base.isBlank()) "download_${System.currentTimeMillis()}$fallbackExt" else base
            return result.take(120)
        }

        fun guessMimeFromFilename(filename: String): String? {
            val ext = filename.substringAfterLast('.', "").lowercase()
            if (ext.isEmpty()) return null
            return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        }

        fun formatBytes(bytes: Long): String {
            if (bytes < 0) return "Unknown size"
            if (bytes < 1024) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024) return String.format(java.util.Locale.US, "%.1f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024) return String.format(java.util.Locale.US, "%.1f MB", mb)
            val gb = mb / 1024.0
            return String.format(java.util.Locale.US, "%.2f GB", gb)
        }

        private fun mapFailureReason(reason: Int): String = when (reason) {
            DownloadManager.ERROR_CANNOT_RESUME -> "Download cannot be resumed"
            DownloadManager.ERROR_DEVICE_NOT_FOUND -> "Storage unavailable"
            DownloadManager.ERROR_FILE_ALREADY_EXISTS -> "File already exists"
            DownloadManager.ERROR_HTTP_DATA_ERROR -> "Network transfer error"
            DownloadManager.ERROR_INSUFFICIENT_SPACE -> "Not enough storage space"
            DownloadManager.ERROR_TOO_MANY_REDIRECTS -> "Too many redirects"
            else -> "Download failed (code $reason)"
        }
    }
}
