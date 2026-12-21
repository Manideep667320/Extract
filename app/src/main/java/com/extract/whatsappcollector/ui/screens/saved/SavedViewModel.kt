package com.extract.whatsappcollector.ui.screens.saved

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

data class SavedUiState(
    val items: List<KnowledgeItem> = emptyList(),
    val isRefreshing: Boolean = false
)

@HiltViewModel
class SavedViewModel @Inject constructor(
    private val knowledgeRepository: KnowledgeRepository
) : ViewModel() {

    private val isRefreshingFlow = MutableStateFlow(false)

    val uiState: StateFlow<SavedUiState> = combine(
        knowledgeRepository.observeSavedItems(),
        isRefreshingFlow
    ) { saved, refreshing ->
        SavedUiState(
            items = saved,
            isRefreshing = refreshing
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SavedUiState()
    )

    init {
        refresh()
    }

    fun refresh() {
        if (isRefreshingFlow.value) return
        viewModelScope.launch {
            isRefreshingFlow.value = true
            knowledgeRepository.refreshSaved()
            isRefreshingFlow.value = false
        }
    }

    fun removeSaved(item: KnowledgeItem) {
        viewModelScope.launch {
            knowledgeRepository.setSaved(item = item, saved = false)
        }
    }
}
