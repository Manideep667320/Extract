package com.extract.whatsappcollector.ui.screens.discover

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.extract.whatsappcollector.domain.model.KnowledgeItem
import com.extract.whatsappcollector.domain.repository.KnowledgeRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DiscoverUiState(
    val items: List<KnowledgeItem> = emptyList(),
    val selectedCategory: String = "ALL",
    val dueSoonOnly: Boolean = false,
    val includeExpired: Boolean = false,
    val isRefreshing: Boolean = false,
    val isOfflinePreviewOnly: Boolean = false,
    val statusNote: String? = null
)

@HiltViewModel
class DiscoverViewModel @Inject constructor(
    private val knowledgeRepository: KnowledgeRepository
) : ViewModel() {

    private val selectedCategoryFlow = MutableStateFlow("ALL")
    private val dueSoonOnlyFlow = MutableStateFlow(false)
    private val includeExpiredFlow = MutableStateFlow(false)
    private val isRefreshingFlow = MutableStateFlow(false)
    private val statusNoteFlow = MutableStateFlow<String?>(null)

    private val filterFlow = combine(
        selectedCategoryFlow,
        dueSoonOnlyFlow,
        includeExpiredFlow
    ) { cat, dueSoon, includeExp ->
        Triple(cat, dueSoon, includeExp)
    }

    val uiState: StateFlow<DiscoverUiState> = combine(
        knowledgeRepository.observeFeed(category = null, status = "ALL"),
        filterFlow,
        isRefreshingFlow,
        statusNoteFlow
    ) { allItems, filters, refreshing, note ->
        val (cat, dueSoon, includeExp) = filters
        val now = System.currentTimeMillis()
        val sevenDaysLater = now + 7L * 24 * 60 * 60 * 1000L

        val filtered = allItems.filter { item ->
            val catOk = cat == "ALL" || item.category == cat
            val statusOk = includeExp || item.status != "EXPIRED"
            val dueOk = !dueSoon || (item.deadlineAt != null && item.deadlineAt in now..sevenDaysLater)
            catOk && statusOk && dueOk
        }.sortedWith(
            compareBy<KnowledgeItem> { item ->
                // Sort active items with upcoming deadlines closest first, then newest updatedAt
                if (item.deadlineAt != null && item.deadlineAt >= now && item.status == "ACTIVE") 0 else 1
            }.thenBy { item ->
                if (item.deadlineAt != null && item.deadlineAt >= now) item.deadlineAt else Long.MAX_VALUE
            }.thenByDescending { it.updatedAt }
        )

        DiscoverUiState(
            items = filtered,
            selectedCategory = cat,
            dueSoonOnly = dueSoon,
            includeExpired = includeExp,
            isRefreshing = refreshing,
            isOfflinePreviewOnly = filtered.isNotEmpty() && filtered.all { it.isLocalFallback },
            statusNote = note
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DiscoverUiState()
    )

    init {
        refresh()
    }

    fun selectCategory(category: String) {
        selectedCategoryFlow.value = category
    }

    fun toggleDueSoon() {
        dueSoonOnlyFlow.value = !dueSoonOnlyFlow.value
    }

    fun toggleIncludeExpired() {
        includeExpiredFlow.value = !includeExpiredFlow.value
        refresh()
    }

    fun refresh() {
        if (isRefreshingFlow.value) return
        viewModelScope.launch {
            isRefreshingFlow.value = true
            val statusArg = if (includeExpiredFlow.value) "ALL" else "ACTIVE"
            val res = knowledgeRepository.refreshFeed(
                category = null,
                status = statusArg
            )
            statusNoteFlow.value = res.fold(
                onSuccess = { null },
                onFailure = { "Showing locally cached items (${it.message ?: "offline"})" }
            )
            isRefreshingFlow.value = false
        }
    }

    fun toggleSaved(item: KnowledgeItem) {
        viewModelScope.launch {
            knowledgeRepository.setSaved(
                item = item,
                saved = !item.isSaved,
                notes = item.savedNotes,
                reminderAt = item.reminderAt
            ).onFailure { err ->
                statusNoteFlow.value = err.message ?: "Failed to update bookmark"
            }
        }
    }
}
