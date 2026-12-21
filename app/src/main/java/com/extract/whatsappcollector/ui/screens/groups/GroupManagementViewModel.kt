package com.extract.whatsappcollector.ui.screens.groups

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.extract.whatsappcollector.domain.model.DiscoveredGroup
import com.extract.whatsappcollector.domain.model.TargetGroup
import com.extract.whatsappcollector.domain.repository.GroupRepository
import com.extract.whatsappcollector.domain.repository.MessageRepository
import com.extract.whatsappcollector.service.WhatsAppNotificationListener
import com.extract.whatsappcollector.sync.SyncScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class GroupManagementUiState(
    val groups: List<TargetGroup> = emptyList(),
    val discoveredUnmonitoredGroups: List<DiscoveredGroup> = emptyList(),
    val isServiceActive: Boolean = false,
    val isDiscoveryEnabled: Boolean = true,
    val totalMonitoredCount: Int = 0
)

@HiltViewModel
class GroupManagementViewModel @Inject constructor(
    private val groupRepository: GroupRepository,
    private val messageRepository: MessageRepository,
    private val syncScheduler: SyncScheduler
) : ViewModel() {

    val uiState: StateFlow<GroupManagementUiState> = combine(
        groupRepository.getAllGroups(),
        groupRepository.getDiscoveredGroups(),
        WhatsAppNotificationListener.isServiceActive,
        groupRepository.isDiscoveryEnabled()
    ) { groups, discovered, serviceActive, discoveryEnabled ->
        val existingNormalized = groups.map { it.groupName.trim().lowercase() }.toSet()
        val unmonitoredDiscovered = discovered.filter {
            it.groupName.trim().lowercase() !in existingNormalized
        }
        GroupManagementUiState(
            groups = groups,
            discoveredUnmonitoredGroups = unmonitoredDiscovered,
            isServiceActive = serviceActive,
            isDiscoveryEnabled = discoveryEnabled,
            totalMonitoredCount = groups.count { it.isMonitored }
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = GroupManagementUiState()
    )

    fun addGroup(name: String, preferCanonicalName: Boolean = false) {
        val trimmed = name.trim()
        if (trimmed.isNotBlank()) {
            viewModelScope.launch {
                groupRepository.addGroup(
                    groupName = trimmed,
                    isMonitored = true,
                    preferCanonicalName = preferCanonicalName
                )
                syncScheduler.enqueueImmediateSync()
            }
        }
    }

    fun connectDiscoveredGroup(group: DiscoveredGroup) {
        addGroup(group.groupName, preferCanonicalName = true)
    }

    fun connectGroupsBatch(groupNames: List<String>) {
        val uniqueNames = groupNames
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
        if (uniqueNames.isEmpty()) return
        viewModelScope.launch {
            uniqueNames.forEach { name ->
                groupRepository.addGroup(
                    groupName = name,
                    isMonitored = true,
                    preferCanonicalName = true
                )
            }
            syncScheduler.enqueueImmediateSync()
        }
    }

    fun clearDiscoveredGroups() {
        viewModelScope.launch {
            groupRepository.clearDiscoveredGroups()
        }
    }

    fun scanActiveNotifications() {
        WhatsAppNotificationListener.refreshActiveWhatsAppGroups()
    }

    fun toggleGroupMonitored(groupName: String, currentStatus: Boolean) {
        viewModelScope.launch {
            groupRepository.setGroupMonitored(groupName, !currentStatus)
            syncScheduler.enqueueImmediateSync()
        }
    }

    fun setLlmProcessingAllowed(groupName: String, allowed: Boolean) {
        viewModelScope.launch {
            groupRepository.setLlmProcessingAllowed(groupName, allowed)
            syncScheduler.enqueueImmediateSync()
        }
    }

    fun removeGroup(groupName: String, deleteCapturedMessages: Boolean = false) {
        viewModelScope.launch {
            if (deleteCapturedMessages) {
                groupRepository.removeGroup(groupName)
                messageRepository.deleteMessagesForGroup(groupName)
            } else {
                groupRepository.setGroupMonitored(groupName, false)
            }
            syncScheduler.enqueueImmediateSync()
        }
    }

    fun purgeMessagesForGroup(groupName: String) {
        viewModelScope.launch {
            messageRepository.deleteMessagesForGroup(groupName)
            syncScheduler.enqueueImmediateSync()
        }
    }
}
