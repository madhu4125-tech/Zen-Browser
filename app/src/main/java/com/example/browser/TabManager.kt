package com.example.browser

import android.graphics.Bitmap
import com.example.data.BrowserTabEntity
import com.example.downloads.DetectedVideo
import com.example.translation.TranslationUiState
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
            updatedAt = entity.updatedAt
        )
    }
}

/**
 * Manages the vertical list of browser tabs, active tab selection, per-tab privacy counters,
 * detected media, and persistence snapshots.
 */
class TabManager(
    private val onTabsChanged: (List<BrowserTabEntity>) -> Unit = {},
    private val onTabClosed: (String) -> Unit = {}
) {
    private val _tabs = MutableStateFlow<List<BrowserTabState>>(listOf(BrowserTabState()))
    val tabs: StateFlow<List<BrowserTabState>> = _tabs.asStateFlow()

    private val _activeTabId = MutableStateFlow(_tabs.value.first().id)
    val activeTabId: StateFlow<String> = _activeTabId.asStateFlow()

    val activeTab: BrowserTabState?
        get() = _tabs.value.firstOrNull { it.id == _activeTabId.value } ?: _tabs.value.firstOrNull()

    fun restoreTabs(saved: List<BrowserTabEntity>) {
        if (saved.isEmpty()) return
        val restored = saved.map { BrowserTabState.fromEntity(it) }
        val active = saved.firstOrNull { it.isActive }?.id ?: restored.first().id
        _tabs.value = restored
        _activeTabId.value = active
    }

    fun createTab(url: String = "", desktopMode: Boolean = false, selectImmediately: Boolean = true): BrowserTabState {
        val safeUrl = url.takeIf { it.isNotBlank() }?.let { SearchHandler.sanitizeNavigationUrl(it) }.orEmpty()
        val domain = SearchHandler.extractDomain(safeUrl)
        val tab = BrowserTabState(
            url = safeUrl,
            domain = domain,
            title = domain.ifBlank { "New tab" },
            desktopMode = desktopMode
        )
        _tabs.update { it + tab }
        if (selectImmediately) {
            _activeTabId.value = tab.id
        }
        persist()
        return tab
    }

    fun selectTab(tabId: String) {
        if (_tabs.value.any { it.id == tabId }) {
            _activeTabId.value = tabId
            persist()
        }
    }

    fun closeTab(tabId: String) {
        val current = _tabs.value
        val index = current.indexOfFirst { it.id == tabId }
        if (index == -1) return
        onTabClosed(tabId)
        val remaining = current.filterNot { it.id == tabId }
        if (remaining.isEmpty()) {
            val fresh = BrowserTabState()
            _tabs.value = listOf(fresh)
            _activeTabId.value = fresh.id
        } else {
            _tabs.value = remaining
            if (_activeTabId.value == tabId) {
                val nextIndex = (index - 1).coerceAtLeast(0).coerceAtMost(remaining.lastIndex)
                _activeTabId.value = remaining[nextIndex].id
            }
        }
        persist()
    }

    fun closeAllTabs() {
        _tabs.value.forEach { onTabClosed(it.id) }
        val fresh = BrowserTabState()
        _tabs.value = listOf(fresh)
        _activeTabId.value = fresh.id
        persist()
    }

    fun updateTab(tabId: String, persistAfter: Boolean = false, transform: (BrowserTabState) -> BrowserTabState) {
        _tabs.update { list ->
            list.map { if (it.id == tabId) transform(it).copy(updatedAt = System.currentTimeMillis()) else it }
        }
        if (persistAfter) persist()
    }

    fun incrementBlockedTracker(tabId: String) {
        _tabs.update { list ->
            list.map {
                if (it.id == tabId) it.copy(blockedTrackerCount = it.blockedTrackerCount + 1) else it
            }
        }
    }

    fun addDetectedVideo(tabId: String, video: DetectedVideo) {
        _tabs.update { list ->
            list.map { tab ->
                if (tab.id != tabId) return@map tab
                if (tab.detectedVideos.any { it.url == video.url }) return@map tab
                tab.copy(detectedVideos = (tab.detectedVideos + video).take(12))
            }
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
