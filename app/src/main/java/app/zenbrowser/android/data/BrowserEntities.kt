package app.zenbrowser.android.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "bookmarks",
    indices = [Index(value = ["url"], unique = true)]
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val url: String,
    val domain: String,
    val isFavorite: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "history",
    indices = [Index(value = ["visitedAt"])]
)
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val url: String,
    val domain: String,
    val visitedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "search_history",
    indices = [Index(value = ["query"], unique = true)]
)
data class SearchHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val query: String,
    val searchedAt: Long = System.currentTimeMillis()
)

/**
 * Stores encrypted credentials only.
 * Never store plaintext passwords in this entity.
 */
@Entity(
    tableName = "passwords",
    indices = [Index(value = ["origin", "username"], unique = true)]
)
data class PasswordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val url: String,
    val origin: String,
    val username: String,
    val encryptedPasswordBase64: String,
    val ivBase64: String,
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

enum class DownloadKind {
    FILE,
    VIDEO
}

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    COMPLETED,
    FAILED,
    CANCELLED
}

@Entity(
    tableName = "downloads",
    indices = [Index(value = ["createdAt"])]
)
data class DownloadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val systemDownloadId: Long = -1L,
    val filename: String,
    val url: String,
    val sourceDomain: String,
    val mimeType: String = "",
    val kind: String = DownloadKind.FILE.name,
    val status: String = DownloadStatus.QUEUED.name,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = -1L,
    val localUri: String = "",
    val errorMessage: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "browser_tabs",
    indices = [Index(value = ["position"])]
)
data class BrowserTabEntity(
    @PrimaryKey val id: String,
    val title: String,
    val url: String,
    val domain: String,
    val isActive: Boolean = false,
    val desktopMode: Boolean = false,
    val position: Int = 0,
    val updatedAt: Long = System.currentTimeMillis()
)
