package com.extract.whatsappcollector.ui.screens.feed

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.extract.whatsappcollector.domain.model.CapturedMessage
import com.extract.whatsappcollector.domain.repository.MessageRepository
import com.extract.whatsappcollector.sync.SyncScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class MessageFeedUiState(
    val messages: List<CapturedMessage> = emptyList(),
    val selectedGroupFilter: String? = null,
    val availableGroups: List<String> = emptyList(),
    val totalCount: Int = 0
)

@HiltViewModel
class MessageFeedViewModel @Inject constructor(
    private val messageRepository: MessageRepository,
    private val syncScheduler: SyncScheduler
) : ViewModel() {

    private val selectedGroup = MutableStateFlow<String?>(null)

    val uiState: StateFlow<MessageFeedUiState> = combine(
        messageRepository.getAllMessages(),
        selectedGroup
    ) { allMessages, filter ->
        val groups = allMessages
            .map { it.groupName.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }
        val filtered = if (filter == null) {
            allMessages
        } else {
            allMessages.filter { it.groupName.trim().equals(filter.trim(), ignoreCase = true) }
        }
        MessageFeedUiState(
            messages = filtered,
            selectedGroupFilter = filter,
            availableGroups = groups,
            totalCount = allMessages.size
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = MessageFeedUiState()
    )

    fun selectGroupFilter(group: String?) {
        selectedGroup.value = group
    }

    fun deleteMessage(id: Long) {
        viewModelScope.launch {
            messageRepository.deleteMessage(id)
            syncScheduler.enqueueImmediateSync()
        }
    }

    fun clearAllMessages() {
        viewModelScope.launch {
            messageRepository.clearAllMessages()
            syncScheduler.enqueueImmediateSync()
        }
    }
}
