package app.zenbrowser.android.data

import app.zenbrowser.android.AppConfig
import app.zenbrowser.android.browser.SearchHandler
import kotlinx.coroutines.flow.Flow

class BrowserRepository(
    private val bookmarkDao: BookmarkDao,
    private val historyDao: HistoryDao,
    private val searchHistoryDao: SearchHistoryDao,
    private val downloadDao: DownloadDao,
    private val browserTabDao: BrowserTabDao
) {
    val bookmarks: Flow<List<BookmarkEntity>> = bookmarkDao.observeAll()
    val favorites: Flow<List<BookmarkEntity>> = bookmarkDao.observeFavorites(AppConfig.MAX_FAVORITE_SHORTCUTS)
    val history: Flow<List<HistoryEntity>> = historyDao.observeRecent(200)
    val searchHistory: Flow<List<SearchHistoryEntity>> = searchHistoryDao.observeRecent(30)
    val downloads: Flow<List<DownloadEntity>> = downloadDao.observeAll()

    suspend fun seedDefaultFavoritesIfEmpty() {
        if (bookmarkDao.count() == 0) {
            val defaults = listOf(
                BookmarkEntity(title = "Google", url = "https://www.google.com", domain = "google.com", isFavorite = true),
                BookmarkEntity(title = "Wikipedia", url = "https://en.wikipedia.org", domain = "en.wikipedia.org", isFavorite = true),
                BookmarkEntity(title = "GitHub", url = "https://github.com", domain = "github.com", isFavorite = true),
                BookmarkEntity(title = "Archive", url = "https://archive.org", domain = "archive.org", isFavorite = true)
            )
            defaults.forEach { bookmarkDao.upsert(it) }
        }
    }

    suspend fun toggleBookmark(title: String, url: String, isFavorite: Boolean = false): Boolean {
        val normalized = SearchHandler.sanitizeNavigationUrl(url) ?: return false
        val existing = bookmarkDao.findByUrl(normalized)
        return if (existing != null) {
            bookmarkDao.deleteById(existing.id)
            false
        } else {
            bookmarkDao.upsert(
                BookmarkEntity(
                    title = title.ifBlank { SearchHandler.extractDomain(normalized) },
                    url = normalized,
                    domain = SearchHandler.extractDomain(normalized),
                    isFavorite = isFavorite
                )
            )
            true
        }
    }

    suspend fun addFavorite(title: String, url: String): Boolean {
        val normalized = SearchHandler.resolveInputToUrl(url) ?: return false
        bookmarkDao.upsert(
            BookmarkEntity(
                title = title.trim().ifBlank { SearchHandler.extractDomain(normalized) },
                url = normalized,
                domain = SearchHandler.extractDomain(normalized),
                isFavorite = true
            )
        )
        return true
    }

    suspend fun toggleFavoriteFlag(bookmark: BookmarkEntity) {
        bookmarkDao.upsert(bookmark.copy(isFavorite = !bookmark.isFavorite))
    }

    suspend fun deleteBookmark(id: Long) = bookmarkDao.deleteById(id)

    suspend fun recordHistory(title: String, url: String) {
        val safeUrl = SearchHandler.sanitizeNavigationUrl(url) ?: return
        val domain = SearchHandler.extractDomain(safeUrl)
        historyDao.insert(
            HistoryEntity(
                title = title.ifBlank { domain },
                url = safeUrl,
                domain = domain,
                visitedAt = System.currentTimeMillis()
            )
        )
        historyDao.trimToMax(2000)
    }

    suspend fun deleteHistoryItem(id: Long) = historyDao.deleteById(id)

    suspend fun clearHistory() = historyDao.clearAll()

    suspend fun recordSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isNotEmpty()) {
            searchHistoryDao.upsert(
                SearchHistoryEntity(query = trimmed, searchedAt = System.currentTimeMillis())
            )
        }
    }

    suspend fun deleteSearchItem(id: Long) = searchHistoryDao.deleteById(id)

    suspend fun clearSearchHistory() = searchHistoryDao.clearAll()

    suspend fun saveTabs(tabs: List<BrowserTabEntity>) {
        browserTabDao.clearAll()
        if (tabs.isNotEmpty()) {
            browserTabDao.upsertAll(tabs)
        }
    }

    suspend fun loadSavedTabs(): List<BrowserTabEntity> = browserTabDao.getAllSnapshot()

    suspend fun insertDownload(entity: DownloadEntity): Long = downloadDao.insert(entity)

    suspend fun updateDownload(entity: DownloadEntity) = downloadDao.update(entity)

    suspend fun findDownloadBySystemId(systemId: Long): DownloadEntity? =
        downloadDao.findBySystemId(systemId)

    suspend fun getActiveSystemDownloads(): List<DownloadEntity> =
        downloadDao.getActiveSystemDownloads()

    suspend fun deleteDownload(id: Long) = downloadDao.deleteById(id)
}
