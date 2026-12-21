package com.extract.whatsappcollector.ui.components

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.extract.whatsappcollector.domain.model.KnowledgeItem
import com.extract.whatsappcollector.domain.repository.KnowledgeRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class OpportunityDetailUiState(
    val item: KnowledgeItem? = null,
    val isLoadingDetail: Boolean = false,
    val isSavingAction: Boolean = false,
    val statusMessage: String? = null
)

@HiltViewModel
class OpportunityDetailViewModel @Inject constructor(
    private val knowledgeRepository: KnowledgeRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(OpportunityDetailUiState())
    val uiState: StateFlow<OpportunityDetailUiState> = _uiState.asStateFlow()

    fun openItem(item: KnowledgeItem) {
        _uiState.value = OpportunityDetailUiState(
            item = item,
            isLoadingDetail = !item.isLocalFallback,
            statusMessage = null
        )
        if (!item.isLocalFallback) {
            fetchDetail(item.id)
        }
    }

    fun openItemById(itemId: String) {
        viewModelScope.launch {
            val cached = knowledgeRepository.getCachedItem(itemId)
            _uiState.value = OpportunityDetailUiState(
                item = cached,
                isLoadingDetail = true,
                statusMessage = null
            )
            fetchDetail(itemId)
        }
    }

    private fun fetchDetail(itemId: String) {
        viewModelScope.launch {
            val res = knowledgeRepository.getDetail(itemId)
            res.onSuccess { detailed ->
                _uiState.update { state ->
                    if (state.item == null || state.item.id == detailed.id) {
                        state.copy(item = detailed, isLoadingDetail = false)
                    } else {
                        state
                    }
                }
            }.onFailure {
                _uiState.update { it.copy(isLoadingDetail = false) }
            }
        }
    }

    fun dismiss() {
        _uiState.value = OpportunityDetailUiState()
    }

    fun saveBookmarkAndReminder(
        saved: Boolean,
        notes: String?,
        reminderAt: Long?,
        confirmationText: String? = null
    ) {
        val current = _uiState.value.item ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingAction = true) }
            val res = knowledgeRepository.setSaved(
                item = current,
                saved = saved,
                notes = notes?.trim()?.takeIf { it.isNotEmpty() },
                reminderAt = reminderAt
            )
            res.onSuccess { updated ->
                _uiState.update {
                    it.copy(
                        item = updated,
                        isSavingAction = false,
                        statusMessage = confirmationText ?: if (saved) "Saved" else "Removed from Saved"
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isSavingAction = false,
                        statusMessage = err.message ?: "Action failed"
                    )
                }
            }
        }
    }

    fun submitFeedback(feedbackType: String) {
        val current = _uiState.value.item ?: return
        viewModelScope.launch {
            val res = knowledgeRepository.submitFeedback(current.id, feedbackType)
            res.onSuccess {
                val updated = if (feedbackType == "EXPIRED") current.copy(status = "EXPIRED") else current
                val label = when (feedbackType) {
                    "USEFUL" -> "Marked useful"
                    "EXPIRED" -> "Marked expired"
                    "INCORRECT_FIELD" -> "Flagged field issue"
                    "DUPLICATE" -> "Flagged duplicate"
                    else -> "Feedback recorded"
                }
                _uiState.update { it.copy(item = updated, statusMessage = label) }
            }.onFailure {
                _uiState.update { it.copy(statusMessage = "Feedback saved offline or failed to upload") }
            }
        }
    }
}
