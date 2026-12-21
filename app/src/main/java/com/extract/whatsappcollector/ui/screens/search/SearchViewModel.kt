package com.extract.whatsappcollector.ui.screens.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.extract.whatsappcollector.domain.model.KnowledgeItem
import com.extract.whatsappcollector.domain.model.MatchingMessageSnippet
import com.extract.whatsappcollector.domain.repository.KnowledgeRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SearchUiState(
    val query: String = "",
    val selectedCategory: String = "ALL",
    val selectedStatus: String = "ALL",
    val dueWithin7Days: Boolean = false,
    val includeMessages: Boolean = true,
    val isSearching: Boolean = false,
    val isOfflineFallback: Boolean = false,
    val items: List<KnowledgeItem> = emptyList(),
    val matchingMessages: List<MatchingMessageSnippet> = emptyList()
)

private data class SearchParams(
    val query: String,
    val category: String,
    val status: String,
    val dueWithin7Days: Boolean,
    val includeMessages: Boolean
)

@OptIn(FlowPreview::class)
@HiltViewModel
class SearchViewModel @Inject constructor(
    private val knowledgeRepository: KnowledgeRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    private val queryFlow = MutableStateFlow("")
    private val categoryFlow = MutableStateFlow("ALL")
    private val statusFlow = MutableStateFlow("ALL")
    private val dueFlow = MutableStateFlow(false)
    private val includeMsgFlow = MutableStateFlow(true)
    private val refreshTickFlow = MutableStateFlow(0)

    init {
        viewModelScope.launch {
            combine(
                queryFlow,
                categoryFlow,
                statusFlow,
                dueFlow,
                includeMsgFlow
            ) { q, cat, st, due, incMsg ->
                SearchParams(q.trim(), cat, st, due, incMsg)
            }
                .combine(refreshTickFlow) { params, tick -> params to tick }
                .debounce(220)
                .distinctUntilChanged()
                .collectLatest { (params, _) ->
                    executeSearch(params)
                }
        }
    }

    fun refreshNow() {
        refreshTickFlow.value += 1
    }

    private suspend fun executeSearch(params: SearchParams) {
        _uiState.update { it.copy(isSearching = true) }
        val result = knowledgeRepository.search(
            query = params.query,
            category = params.category.takeIf { it != "ALL" },
            status = params.status.takeIf { it != "ALL" },
            deadlineWithinDays = if (params.dueWithin7Days) 7 else null,
            includeMessages = params.includeMessages
        )
        _uiState.update {
            it.copy(
                isSearching = false,
                isOfflineFallback = result.isOfflineFallback,
                items = result.items,
                matchingMessages = result.matchingMessages
            )
        }
    }

    fun onQueryChanged(value: String) {
        queryFlow.value = value
        _uiState.update { it.copy(query = value) }
    }

    fun selectCategory(category: String) {
        categoryFlow.value = category
        _uiState.update { it.copy(selectedCategory = category) }
    }

    fun selectStatus(status: String) {
        statusFlow.value = status
        _uiState.update { it.copy(selectedStatus = status) }
    }

    fun toggleDueWithin7Days() {
        val next = !dueFlow.value
        dueFlow.value = next
        _uiState.update { it.copy(dueWithin7Days = next) }
    }

    fun toggleIncludeMessages() {
        val next = !includeMsgFlow.value
        includeMsgFlow.value = next
        _uiState.update { it.copy(includeMessages = next) }
    }

    fun toggleSaved(item: KnowledgeItem) {
        viewModelScope.launch {
            val res = knowledgeRepository.setSaved(
                item = item,
                saved = !item.isSaved,
                notes = item.savedNotes,
                reminderAt = item.reminderAt
            )
            res.onSuccess { updated ->
                _uiState.update { state ->
                    state.copy(items = state.items.map { if (it.id == updated.id) updated else it })
                }
            }
        }
    }
}
