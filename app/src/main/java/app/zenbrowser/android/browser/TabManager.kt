package app.zenbrowser.android.browser

import android.graphics.Bitmap
import app.zenbrowser.android.data.BrowserTabEntity
import app.zenbrowser.android.downloads.DetectedVideo
import app.zenbrowser.android.translation.TranslationUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

data class BrowserTabState(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "New tab",
    val url: String = "",
    val domain: String = "",
    val desktopMode: Boolean = false,
    val isIncognito: Boolean = false,
    val progress: Int = 0,
    val isLoading: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val errorMessage: String? = null,
    val isSslError: Boolean = false,
    val blockedTrackerCount: Int = 0,
    val detectedVideos: List<DetectedVideo> = emptyList(),
    val favicon: Bitmap? = null,
    val translationState: TranslationUiState = TranslationUiState.Idle,
    val updatedAt: Long = System.currentTimeMillis()
) {
    val isBlank: Boolean get() = url.isBlank()

    fun toEntity(position: Int, isActive: Boolean): BrowserTabEntity = BrowserTabEntity(
        id = id,
        title = title,
        url = url,
        domain = domain,
        isActive = isActive,
        desktopMode = desktopMode,
        position = position,
        updatedAt = updatedAt
    )

    companion object {
        fun fromEntity(entity: BrowserTabEntity): BrowserTabState = BrowserTabState(
            id = entity.id,
            title = entity.title.ifBlank { entity.domain.ifBlank { "New tab" } },
            url = entity.url,
            domain = entity.domain,
            desktopMode = entity.desktopMode,
            isIncognito = false,
            updatedAt = entity.updatedAt
        )
    }
}

/**
 * Manages separate standard (persisted) and private/incognito (strictly non-persisted) tab lists,
 * active tab selection, per-tab privacy counters, and detected media.
 */
class TabManager(
    private val onTabsChanged: (List<BrowserTabEntity>) -> Unit = {},
    private val onTabClosed: (String) -> Unit = {},
    private val onLastIncognitoTabClosed: () -> Unit = {}
) {
    private val _tabs = MutableStateFlow<List<BrowserTabState>>(listOf(BrowserTabState()))
    val tabs: StateFlow<List<BrowserTabState>> = _tabs.asStateFlow()

    private val _activeTabId = MutableStateFlow(_tabs.value.first().id)
    val activeTabId: StateFlow<String> = _activeTabId.asStateFlow()

    private val _incognitoTabs = MutableStateFlow<List<BrowserTabState>>(emptyList())
    val incognitoTabs: StateFlow<List<BrowserTabState>> = _incognitoTabs.asStateFlow()

    private val _activeIncognitoTabId = MutableStateFlow<String?>(null)
    val activeIncognitoTabId: StateFlow<String?> = _activeIncognitoTabId.asStateFlow()

    private val _isViewingIncognito = MutableStateFlow(false)
    val isViewingIncognito: StateFlow<Boolean> = _isViewingIncognito.asStateFlow()

    val activeTab: BrowserTabState?
        get() = if (_isViewingIncognito.value) {
            val inc = _incognitoTabs.value
            inc.firstOrNull { it.id == _activeIncognitoTabId.value } ?: inc.firstOrNull()
        } else {
            _tabs.value.firstOrNull { it.id == _activeTabId.value } ?: _tabs.value.firstOrNull()
        }

    fun allTabs(): List<BrowserTabState> = _tabs.value + _incognitoTabs.value

    fun findTab(tabId: String): BrowserTabState? =
        _tabs.value.firstOrNull { it.id == tabId } ?: _incognitoTabs.value.firstOrNull { it.id == tabId }

    fun restoreTabs(saved: List<BrowserTabEntity>) {
        if (saved.isEmpty()) return
        val restored = saved.map { BrowserTabState.fromEntity(it) }
        val active = saved.firstOrNull { it.isActive }?.id ?: restored.first().id
        _tabs.value = restored
        _activeTabId.value = active
        _isViewingIncognito.value = false
    }

    fun switchToIncognito(enabled: Boolean) {
        if (enabled && _incognitoTabs.value.isEmpty()) {
            createIncognitoTab()
            return
        }
        _isViewingIncognito.value = enabled
    }

    fun createTab(
        url: String = "",
        desktopMode: Boolean = false,
        selectImmediately: Boolean = true,
        incognito: Boolean = false
    ): BrowserTabState {
        if (incognito) {
            return createIncognitoTab(url = url, desktopMode = desktopMode, selectImmediately = selectImmediately)
        }
        val safeUrl = url.takeIf { it.isNotBlank() }?.let { SearchHandler.sanitizeNavigationUrl(it) }.orEmpty()
        val domain = SearchHandler.extractDomain(safeUrl)
        val tab = BrowserTabState(
            url = safeUrl,
            domain = domain,
            title = domain.ifBlank { "New tab" },
            desktopMode = desktopMode,
            isIncognito = false
        )
        _tabs.update { it + tab }
        if (selectImmediately) {
            _activeTabId.value = tab.id
            _isViewingIncognito.value = false
        }
        persist()
        return tab
    }

    fun createIncognitoTab(
        url: String = "",
        desktopMode: Boolean = false,
        selectImmediately: Boolean = true
    ): BrowserTabState {
        val safeUrl = url.takeIf { it.isNotBlank() }?.let { SearchHandler.sanitizeNavigationUrl(it) }.orEmpty()
        val domain = SearchHandler.extractDomain(safeUrl)
        val tab = BrowserTabState(
            url = safeUrl,
            domain = domain,
            title = domain.ifBlank { "Private tab" },
            desktopMode = desktopMode,
            isIncognito = true
        )
        _incognitoTabs.update { it + tab }
        if (selectImmediately) {
            _activeIncognitoTabId.value = tab.id
            _isViewingIncognito.value = true
        }
        return tab
    }

    fun selectTab(tabId: String) {
        if (_tabs.value.any { it.id == tabId }) {
            _activeTabId.value = tabId
            _isViewingIncognito.value = false
            persist()
            return
        }
        if (_incognitoTabs.value.any { it.id == tabId }) {
            _activeIncognitoTabId.value = tabId
            _isViewingIncognito.value = true
        }
    }

    fun closeTab(tabId: String) {
        val normalIndex = _tabs.value.indexOfFirst { it.id == tabId }
        if (normalIndex != -1) {
            onTabClosed(tabId)
            val remaining = _tabs.value.filterNot { it.id == tabId }
            if (remaining.isEmpty()) {
                val fresh = BrowserTabState()
                _tabs.value = listOf(fresh)
                _activeTabId.value = fresh.id
            } else {
                _tabs.value = remaining
                if (_activeTabId.value == tabId) {
                    val nextIndex = (normalIndex - 1).coerceAtLeast(0).coerceAtMost(remaining.lastIndex)
                    _activeTabId.value = remaining[nextIndex].id
                }
            }
            persist()
            return
        }

        val incIndex = _incognitoTabs.value.indexOfFirst { it.id == tabId }
        if (incIndex != -1) {
            onTabClosed(tabId)
            val remaining = _incognitoTabs.value.filterNot { it.id == tabId }
            _incognitoTabs.value = remaining
            if (remaining.isEmpty()) {
                _activeIncognitoTabId.value = null
                _isViewingIncognito.value = false
                onLastIncognitoTabClosed()
            } else if (_activeIncognitoTabId.value == tabId) {
                val nextIndex = (incIndex - 1).coerceAtLeast(0).coerceAtMost(remaining.lastIndex)
                _activeIncognitoTabId.value = remaining[nextIndex].id
            }
        }
    }

    fun closeAllTabs() {
        _tabs.value.forEach { onTabClosed(it.id) }
        val fresh = BrowserTabState()
        _tabs.value = listOf(fresh)
        _activeTabId.value = fresh.id
        _isViewingIncognito.value = false
        persist()
    }

    fun closeAllIncognitoTabs() {
        val existing = _incognitoTabs.value
        if (existing.isEmpty()) return
        existing.forEach { onTabClosed(it.id) }
        _incognitoTabs.value = emptyList()
        _activeIncognitoTabId.value = null
        _isViewingIncognito.value = false
        onLastIncognitoTabClosed()
    }

    fun updateTab(tabId: String, persistAfter: Boolean = false, transform: (BrowserTabState) -> BrowserTabState) {
        var updatedNormal = false
        _tabs.update { list ->
            list.map {
                if (it.id == tabId) {
                    updatedNormal = true
                    transform(it).copy(updatedAt = System.currentTimeMillis())
                } else {
                    it
                }
            }
        }
        if (updatedNormal) {
            if (persistAfter) persist()
            return
        }
        // Incognito tabs are NEVER persisted to Room.
        _incognitoTabs.update { list ->
            list.map {
                if (it.id == tabId) transform(it).copy(updatedAt = System.currentTimeMillis()) else it
            }
        }
    }

    fun incrementBlockedTracker(tabId: String) {
        updateTab(tabId, persistAfter = false) {
            it.copy(blockedTrackerCount = it.blockedTrackerCount + 1)
        }
    }

    fun addDetectedVideo(tabId: String, video: DetectedVideo) {
        updateTab(tabId, persistAfter = false) { tab ->
            if (tab.detectedVideos.any { it.url == video.url }) {
                tab
            } else {
                tab.copy(detectedVideos = (tab.detectedVideos + video).take(12))
            }
        }
    }

    /**
     * Keeps exactly one extractor-based entry (the YouTube page the tab is currently on).
     * Pass null when the tab is no longer on a supported video page so a stale entry from a
     * previous video disappears. Direct-file detections are left untouched.
     */
    fun syncPlatformVideo(tabId: String, video: DetectedVideo?) {
        updateTab(tabId, persistAfter = false) { tab ->
            val direct = tab.detectedVideos.filterNot { it.requiresExtractor }
            val next = if (video == null) direct else (listOf(video) + direct).take(12)
            val unchanged = next.size == tab.detectedVideos.size &&
                next.zip(tab.detectedVideos).all { (a, b) -> a.url == b.url }
            if (unchanged) tab else tab.copy(detectedVideos = next)
        }
    }

    private fun persist() {
        val activeId = _activeTabId.value
        val entities = _tabs.value.mapIndexed { index, tab ->
            tab.toEntity(position = index, isActive = tab.id == activeId)
        }
        onTabsChanged(entities)
    }
}
