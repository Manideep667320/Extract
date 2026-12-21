package com.extract.whatsappcollector.ui.screens.diagnostics

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.extract.whatsappcollector.auth.AuthState
import com.extract.whatsappcollector.auth.AuthTokenProvider
import com.extract.whatsappcollector.core.Constants
import com.extract.whatsappcollector.core.DispatcherProvider
import com.extract.whatsappcollector.data.local.SyncPreferences
import com.extract.whatsappcollector.data.local.SyncSettingsState
import com.extract.whatsappcollector.data.remote.ExtractApiService
import com.extract.whatsappcollector.domain.model.DiagnosticEvent
import com.extract.whatsappcollector.domain.repository.DiagnosticRepository
import com.extract.whatsappcollector.domain.repository.GroupRepository
import com.extract.whatsappcollector.domain.repository.KnowledgeRepository
import com.extract.whatsappcollector.domain.repository.MessageRepository
import com.extract.whatsappcollector.service.WhatsAppNotificationListener
import com.extract.whatsappcollector.service.dedup.NotificationDeduplicator
import com.extract.whatsappcollector.sync.SyncEngine
import com.extract.whatsappcollector.sync.SyncOutcome
import com.extract.whatsappcollector.sync.SyncScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class DiagnosticsUiState(
    val isPermissionGranted: Boolean = false,
    val isPostNotificationsGranted: Boolean = true,
    val isServiceConnected: Boolean = false,
    val isDiscoveryEnabled: Boolean = true,
    val lastConnectedTime: Long = 0L,
    val totalCapturedCount: Int = 0,
    val corpusImportedCount: Int = 0,
    val duplicateDroppedCount: Int = 0,
    val unselectedRejectedCount: Int = 0,
    val lowImportanceCount: Int = 0,
    val removedCount: Int = 0,
    val events: List<DiagnosticEvent> = emptyList(),
    val selectedFilter: String? = null,
    val pendingSyncCount: Int = 0,
    val syncedCount: Int = 0,
    val failedSyncCount: Int = 0,
    val pendingDeletionCount: Int = 0,
    val isCloudSyncEnabled: Boolean = true,
    val onboardingCompleted: Boolean = false,
    val backendBaseUrl: String = Constants.DEFAULT_BACKEND_BASE_URL,
    val lastSyncTimestamp: Long = 0L,
    val lastSyncSummary: String = "Not synced yet",
    val isSyncingNow: Boolean = false,
    val isAuthBusy: Boolean = false,
    val isDeletingAccount: Boolean = false,
    val authState: AuthState = AuthState.NotConfigured,
    val authStatusMessage: String? = null
)

private data class DiagnosticCounts(
    val totalMessages: Int,
    val corpusImported: Int,
    val duplicateDropped: Int,
    val unselectedRejected: Int,
    val lowImportance: Int,
    val removed: Int
)

private data class ServiceAndPrivacyStatus(
    val isConnected: Boolean,
    val lastConnectedTime: Long,
    val isDiscoveryEnabled: Boolean,
    val isPostNotificationsGranted: Boolean
)

private data class SyncStatusSnapshot(
    val pendingSyncCount: Int,
    val syncedCount: Int,
    val failedSyncCount: Int,
    val pendingDeletionCount: Int,
    val settings: SyncSettingsState,
    val authState: AuthState,
    val isSyncingNow: Boolean,
    val isAuthBusy: Boolean,
    val isDeletingAccount: Boolean,
    val authStatusMessage: String?
)

@HiltViewModel
class DiagnosticsViewModel @Inject constructor(
    private val diagnosticRepository: DiagnosticRepository,
    private val messageRepository: MessageRepository,
    private val groupRepository: GroupRepository,
    private val knowledgeRepository: KnowledgeRepository,
    private val deduplicator: NotificationDeduplicator,
    private val syncPreferences: SyncPreferences,
    private val authTokenProvider: AuthTokenProvider,
    private val apiService: ExtractApiService,
    private val syncEngine: SyncEngine,
    private val syncScheduler: SyncScheduler,
    private val dispatchers: DispatcherProvider
) : ViewModel() {

    private val isPermissionGrantedFlow = MutableStateFlow(false)
    private val isPostNotificationsGrantedFlow = MutableStateFlow(true)
    private val filterFlow = MutableStateFlow<String?>(null)
    private val isSyncingNowFlow = MutableStateFlow(false)
    private val isAuthBusyFlow = MutableStateFlow(false)
    private val isDeletingAccountFlow = MutableStateFlow(false)
    private val authStatusMessageFlow = MutableStateFlow<String?>(null)

    private val serviceAndPrivacyFlow = combine(
        WhatsAppNotificationListener.isServiceActive,
        WhatsAppNotificationListener.lastConnectedTime,
        groupRepository.isDiscoveryEnabled(),
        isPostNotificationsGrantedFlow
    ) { connected, lastConn, discoveryEnabled, postNotifGranted ->
        ServiceAndPrivacyStatus(
            isConnected = connected,
            lastConnectedTime = lastConn,
            isDiscoveryEnabled = discoveryEnabled,
            isPostNotificationsGranted = postNotifGranted
        )
    }

    private val countsFlow = combine(
        messageRepository.getMessageCount(),
        messageRepository.getMessageCountBySource(Constants.SOURCE_CHAT_EXPORT),
        diagnosticRepository.getEventCountByType(Constants.EVENT_DUPLICATE_DROPPED),
        diagnosticRepository.getEventCountByType(Constants.EVENT_UNSELECTED_REJECTED),
        diagnosticRepository.getEventCountByType(Constants.EVENT_LOW_IMPORTANCE_CHANNEL),
        diagnosticRepository.getEventCountByType(Constants.EVENT_NOTIFICATION_REMOVED)
    ) { values ->
        DiagnosticCounts(
            totalMessages = values[0],
            corpusImported = values[1],
            duplicateDropped = values[2],
            unselectedRejected = values[3],
            lowImportance = values[4],
            removed = values[5]
        )
    }

    private val syncCountsFlow = combine(
        messageRepository.getSyncCountByStatus(Constants.SYNC_PENDING),
        messageRepository.getSyncCountByStatus(Constants.SYNC_SYNCED),
        messageRepository.getSyncCountByStatus(Constants.SYNC_FAILED),
        messageRepository.getPendingDeletionCount()
    ) { pending, synced, failed, deletions ->
        intArrayOf(pending, synced, failed, deletions)
    }

    private val busyAndAuthStateFlow = combine(
        authTokenProvider.authState,
        isSyncingNowFlow,
        isAuthBusyFlow,
        isDeletingAccountFlow,
        authStatusMessageFlow
    ) { authState, syncing, authBusy, deletingAccount, statusMsg ->
        arrayOf<Any?>(authState, syncing, authBusy, deletingAccount, statusMsg)
    }

    private val syncAndAuthFlow = combine(
        syncCountsFlow,
        syncPreferences.state,
        busyAndAuthStateFlow
    ) { counts, settings, extra ->
        SyncStatusSnapshot(
            pendingSyncCount = counts[0],
            syncedCount = counts[1],
            failedSyncCount = counts[2],
            pendingDeletionCount = counts[3],
            settings = settings,
            authState = extra[0] as AuthState,
            isSyncingNow = extra[1] as Boolean,
            isAuthBusy = extra[2] as Boolean,
            isDeletingAccount = extra[3] as Boolean,
            authStatusMessage = extra[4] as String?
        )
    }

    private val baseUiFlow = combine(
        diagnosticRepository.getAllEvents(),
        isPermissionGrantedFlow,
        serviceAndPrivacyFlow,
        countsFlow,
        filterFlow
    ) { events, permission, status, counts, filter ->
        val filteredEvents = if (filter == null) events else events.filter { it.eventType == filter }
        DiagnosticsUiState(
            isPermissionGranted = permission,
            isPostNotificationsGranted = status.isPostNotificationsGranted,
            isServiceConnected = status.isConnected,
            isDiscoveryEnabled = status.isDiscoveryEnabled,
            lastConnectedTime = status.lastConnectedTime,
            totalCapturedCount = counts.totalMessages,
            corpusImportedCount = counts.corpusImported,
            duplicateDroppedCount = counts.duplicateDropped,
            unselectedRejectedCount = counts.unselectedRejected,
            lowImportanceCount = counts.lowImportance,
            removedCount = counts.removed,
            events = filteredEvents,
            selectedFilter = filter
        )
    }

    val uiState: StateFlow<DiagnosticsUiState> = combine(
        baseUiFlow,
        syncAndAuthFlow
    ) { base, sync ->
        base.copy(
            pendingSyncCount = sync.pendingSyncCount,
            syncedCount = sync.syncedCount,
            failedSyncCount = sync.failedSyncCount,
            pendingDeletionCount = sync.pendingDeletionCount,
            isCloudSyncEnabled = sync.settings.cloudSyncEnabled,
            onboardingCompleted = sync.settings.onboardingCompleted,
            backendBaseUrl = sync.settings.backendBaseUrl,
            lastSyncTimestamp = sync.settings.lastSyncTimestamp,
            lastSyncSummary = sync.settings.lastSyncSummary,
            isSyncingNow = sync.isSyncingNow,
            isAuthBusy = sync.isAuthBusy,
            isDeletingAccount = sync.isDeletingAccount,
            authState = sync.authState,
            authStatusMessage = sync.authStatusMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DiagnosticsUiState(
            onboardingCompleted = syncPreferences.current().onboardingCompleted
        )
    )

    fun checkPermission(context: Context) {
        val cn = ComponentName(context, WhatsAppNotificationListener::class.java)
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        val isGranted = flat != null && flat.contains(cn.flattenToString())
        isPermissionGrantedFlow.value = isGranted
        if (isGranted) {
            WhatsAppNotificationListener.refreshActiveWhatsAppGroups()
        }

        isPostNotificationsGrantedFlow.value = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun refreshAuthState() {
        authTokenProvider.refreshAuthState()
    }

    fun clearAuthStatusMessage() {
        authStatusMessageFlow.value = null
    }

    fun completeOnboarding() {
        syncPreferences.setOnboardingCompleted(true)
    }

    fun reopenOnboarding() {
        syncPreferences.setOnboardingCompleted(false)
    }

    fun setDiscoveryEnabled(enabled: Boolean) {
        viewModelScope.launch {
            groupRepository.setDiscoveryEnabled(enabled)
        }
    }

    fun setCloudSyncEnabled(enabled: Boolean) {
        syncPreferences.setCloudSyncEnabled(enabled)
        if (enabled) {
            syncScheduler.enqueueImmediateSync()
        }
    }

    fun saveBackendBaseUrl(url: String) {
        syncPreferences.setBackendBaseUrl(url)
        authStatusMessageFlow.value = "Server URL saved."
    }

    fun syncNow() {
        if (isSyncingNowFlow.value) return
        viewModelScope.launch {
            isSyncingNowFlow.value = true
            try {
                val outcome = withContext(dispatchers.io) {
                    syncEngine.syncNow()
                }
                if (outcome is SyncOutcome.Success) {
                    knowledgeRepository.refreshFeed(status = "ACTIVE")
                    knowledgeRepository.refreshSaved()
                } else {
                    knowledgeRepository.refreshLocalPreviewsFromMessages()
                }
                authStatusMessageFlow.value = when (outcome) {
                    SyncOutcome.Disabled -> "Cloud sync is paused."
                    SyncOutcome.NotAuthenticated -> when (authTokenProvider.authState.value) {
                        AuthState.NotConfigured ->
                            "Firebase is not configured yet (add google-services.json and rebuild)."
                        else -> "Sign in first to sync with cloud."
                    }
                    is SyncOutcome.Success ->
                        "Synced: ${outcome.uploadedCount} new, ${outcome.duplicateCount} matched, ${outcome.deletedCount} removed."
                    is SyncOutcome.RetryableFailure -> "Sync deferred: ${outcome.reason}"
                    is SyncOutcome.PermanentFailure -> "Sync failed: ${outcome.reason}"
                }
            } finally {
                isSyncingNowFlow.value = false
            }
        }
    }

    fun signInWithGoogle(activityContext: Context) {
        if (isAuthBusyFlow.value) return
        viewModelScope.launch {
            isAuthBusyFlow.value = true
            authStatusMessageFlow.value = null
            try {
                val result = authTokenProvider.signInWithGoogle(activityContext)
                result.onSuccess { signedIn ->
                    val label = signedIn.email ?: signedIn.displayName ?: signedIn.uid
                    authStatusMessageFlow.value = "Signed in as $label"
                    if (syncPreferences.current().cloudSyncEnabled) {
                        syncScheduler.enqueueImmediateSync()
                    }
                }.onFailure { err ->
                    authStatusMessageFlow.value = err.message ?: "Google Sign-In failed."
                }
            } finally {
                isAuthBusyFlow.value = false
            }
        }
    }

    fun signInWithEmail(email: String, password: String) {
        if (isAuthBusyFlow.value) return
        viewModelScope.launch {
            isAuthBusyFlow.value = true
            authStatusMessageFlow.value = null
            try {
                val result = authTokenProvider.signInWithEmail(email, password)
                result.onSuccess { signedIn ->
                    val label = signedIn.email ?: signedIn.displayName ?: signedIn.uid
                    authStatusMessageFlow.value = "Signed in as $label"
                    if (syncPreferences.current().cloudSyncEnabled) {
                        syncScheduler.enqueueImmediateSync()
                    }
                }.onFailure { err ->
                    authStatusMessageFlow.value = err.message ?: "Email sign-in failed."
                }
            } finally {
                isAuthBusyFlow.value = false
            }
        }
    }

    fun signUpWithEmail(displayName: String, email: String, password: String) {
        if (isAuthBusyFlow.value) return
        viewModelScope.launch {
            isAuthBusyFlow.value = true
            authStatusMessageFlow.value = null
            try {
                val result = authTokenProvider.signUpWithEmail(displayName, email, password)
                result.onSuccess { signedIn ->
                    val label = signedIn.displayName?.takeIf { it.isNotBlank() } ?: signedIn.email ?: signedIn.uid
                    authStatusMessageFlow.value = "Account created for $label"
                    if (syncPreferences.current().cloudSyncEnabled) {
                        syncScheduler.enqueueImmediateSync()
                    }
                }.onFailure { err ->
                    authStatusMessageFlow.value = err.message ?: "Could not create account."
                }
            } finally {
                isAuthBusyFlow.value = false
            }
        }
    }

    fun sendPasswordReset(email: String) {
        if (isAuthBusyFlow.value) return
        viewModelScope.launch {
            isAuthBusyFlow.value = true
            try {
                val result = authTokenProvider.sendPasswordReset(email)
                authStatusMessageFlow.value = result.fold(
                    onSuccess = { "Password reset email sent to ${email.trim()}." },
                    onFailure = { it.message ?: "Failed to send password reset email." }
                )
            } finally {
                isAuthBusyFlow.value = false
            }
        }
    }

    fun signOut(context: Context) {
        viewModelScope.launch {
            authTokenProvider.signOut(context)
            authStatusMessageFlow.value = "Signed out."
        }
    }

    fun deleteAllLocalData() {
        viewModelScope.launch {
            messageRepository.clearAllMessages()
            groupRepository.clearDiscoveredGroups()
            diagnosticRepository.clearLogs()
            deduplicator.clearCache()
            syncScheduler.enqueueImmediateSync()
        }
    }

    fun deleteAccount(context: Context) {
        if (isDeletingAccountFlow.value) return
        viewModelScope.launch {
            isDeletingAccountFlow.value = true
            try {
                val remoteOk = withContext(dispatchers.io) {
                    runCatching { apiService.deleteAccount().isSuccessful }.getOrDefault(false)
                }
                messageRepository.clearAllMessages()
                groupRepository.clearDiscoveredGroups()
                diagnosticRepository.clearLogs()
                deduplicator.clearCache()
                authTokenProvider.signOut(context)
                syncPreferences.setOnboardingCompleted(false)
                authStatusMessageFlow.value = if (remoteOk) {
                    "Account and cloud data deleted."
                } else {
                    "Local data cleared and signed out. (Cloud account delete will require server connectivity.)"
                }
            } finally {
                isDeletingAccountFlow.value = false
            }
        }
    }

    fun setFilter(eventType: String?) {
        filterFlow.value = eventType
    }

    fun clearLogs() {
        viewModelScope.launch {
            diagnosticRepository.clearLogs()
        }
    }
}
