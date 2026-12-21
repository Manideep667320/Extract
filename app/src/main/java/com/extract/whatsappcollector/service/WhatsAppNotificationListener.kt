package com.extract.whatsappcollector.service

import android.app.Notification
import android.app.NotificationManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.extract.whatsappcollector.core.Constants
import com.extract.whatsappcollector.core.DispatcherProvider
import com.extract.whatsappcollector.core.TextNormalizer
import com.extract.whatsappcollector.domain.model.CapturedMessage
import com.extract.whatsappcollector.domain.repository.DiagnosticRepository
import com.extract.whatsappcollector.domain.repository.GroupRepository
import com.extract.whatsappcollector.domain.repository.MessageRepository
import com.extract.whatsappcollector.service.dedup.NotificationDeduplicator
import com.extract.whatsappcollector.service.parser.NotificationListenerRankingHelper
import com.extract.whatsappcollector.service.parser.WhatsAppParser
import com.extract.whatsappcollector.sync.SyncScheduler
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.util.UUID
import javax.inject.Inject

@AndroidEntryPoint
class WhatsAppNotificationListener : NotificationListenerService() {

    @Inject
    lateinit var dispatchers: DispatcherProvider

    @Inject
    lateinit var diagnosticRepository: DiagnosticRepository

    @Inject
    lateinit var groupRepository: GroupRepository

    @Inject
    lateinit var messageRepository: MessageRepository

    @Inject
    lateinit var deduplicator: NotificationDeduplicator

    @Inject
    lateinit var syncScheduler: SyncScheduler

    private val job = SupervisorJob()
    private val scope by lazy {
        CoroutineScope(dispatchers.io + job)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance = WeakReference(this)
        _isServiceActive.value = true
        _lastConnectedTime.value = System.currentTimeMillis()
        Log.i(TAG, "NotificationListenerService connected.")

        scope.launch {
            diagnosticRepository.logEvent(
                eventType = Constants.EVENT_LISTENER_CONNECTED,
                sourcePackage = packageName,
                groupOrSender = "System",
                details = "NotificationListenerService bound and actively listening."
            )
            scanActiveNotificationsInternal()
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        activeInstance = null
        _isServiceActive.value = false
        Log.w(TAG, "NotificationListenerService disconnected.")

        scope.launch {
            diagnosticRepository.logEvent(
                eventType = Constants.EVENT_LISTENER_DISCONNECTED,
                sourcePackage = packageName,
                groupOrSender = "System",
                details = "NotificationListenerService unbound by system.",
                isAlert = true
            )
        }
    }

    fun scanActiveNotifications() {
        scope.launch {
            scanActiveNotificationsInternal()
        }
    }

    private suspend fun scanActiveNotificationsInternal() {
        val active = try {
            activeNotifications
        } catch (e: SecurityException) {
            Log.w(TAG, "Unable to read active notifications: ${e.javaClass.simpleName}")
            return
        } catch (e: Exception) {
            Log.w(TAG, "Error reading active notifications: ${e.javaClass.simpleName}")
            return
        } ?: return

        for (sbn in active) {
            val pkgName = sbn.packageName ?: continue
            if (!Constants.TARGET_PACKAGES.contains(pkgName)) continue
            val payloads = WhatsAppParser.parseAll(sbn)
            for (payload in payloads) {
                if (payload.isGroupConversation && payload.groupName.isNotBlank()) {
                    groupRepository.recordDiscoveredGroup(
                        groupName = payload.groupName,
                        sourcePackage = pkgName,
                        timestamp = payload.timestamp
                    )
                }
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        sbn ?: return

        val pkgName = sbn.packageName ?: return

        // 1. Package verification: Reject non-WhatsApp sources
        if (!Constants.TARGET_PACKAGES.contains(pkgName)) {
            return
        }

        val notification = sbn.notification ?: return
        val isSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0

        val rankingHelper = object : NotificationListenerRankingHelper {
            override fun getImportance(key: String): Int {
                val ranking = Ranking()
                return if (currentRanking?.getRanking(key, ranking) == true) {
                    ranking.importance
                } else {
                    NotificationManager.IMPORTANCE_DEFAULT
                }
            }
        }

        // 2. Parse all messages inside the notification (handles multi-message MessagingStyle bursts)
        val payloads = WhatsAppParser.parseAll(sbn, rankingHelper)
        if (payloads.isEmpty()) return

        scope.launch {
            // 3. Summary check: Avoid redundant ingestion of WhatsApp's aggregate bundle
            if (isSummary) {
                val label = payloads.firstOrNull()?.groupName?.ifEmpty { "WhatsApp Summary" } ?: "WhatsApp Summary"
                diagnosticRepository.logEvent(
                    eventType = Constants.EVENT_SUMMARY_BYPASSED,
                    sourcePackage = pkgName,
                    groupOrSender = label,
                    details = "Bypassed parent group summary notification to avoid duplicate child entries."
                )
                return@launch
            }

            var anyInserted = false
            for (payload in payloads) {
                // 4. Reject non-group conversations without retaining personal sender names or message bodies
                if (!payload.isGroupConversation || payload.groupName.isBlank()) {
                    diagnosticRepository.logEvent(
                        eventType = Constants.EVENT_NON_GROUP_REJECTED,
                        sourcePackage = pkgName,
                        groupOrSender = "Direct Chat",
                        details = "Direct 1-on-1 WhatsApp notification rejected (only authorized groups are collected)."
                    )
                    continue
                }

                // Always record seen WhatsApp group title (if discovery enabled) so user can connect with 1 tap
                groupRepository.recordDiscoveredGroup(
                    groupName = payload.groupName,
                    sourcePackage = pkgName,
                    timestamp = payload.timestamp
                )

                // 5. Group Filter: Verify if group is in monitored whitelist (case-insensitive)
                val matchedGroup = groupRepository.findGroup(payload.groupName)
                if (matchedGroup == null || !matchedGroup.isMonitored) {
                    diagnosticRepository.logEvent(
                        eventType = Constants.EVENT_UNSELECTED_REJECTED,
                        sourcePackage = pkgName,
                        groupOrSender = payload.groupName,
                        details = "Rejected notification for '${payload.groupName}': Group is not authorized/active."
                    )
                    continue
                }

                // Ensure canonical real WhatsApp group name is preserved without creating a duplicate group
                if (matchedGroup.groupName != payload.groupName) {
                    groupRepository.addGroup(
                        groupName = payload.groupName,
                        isMonitored = true,
                        preferCanonicalName = true
                    )
                }

                // 6. Atomic deduplication check (In-memory LRU + DB Fingerprint check)
                val fingerprint = deduplicator.computeFingerprint(
                    groupName = payload.groupName,
                    senderName = payload.senderName,
                    messageText = payload.messageText,
                    timestamp = payload.timestamp
                )

                if (!deduplicator.tryAcquire(fingerprint)) {
                    diagnosticRepository.logEvent(
                        eventType = Constants.EVENT_DUPLICATE_DROPPED,
                        sourcePackage = pkgName,
                        groupOrSender = payload.groupName,
                        details = "Duplicate notification skipped for '${payload.groupName}' (Hash ${fingerprint.take(12)})."
                    )
                    continue
                }

                // 7. Detect low-importance OS channel (e.g., silent / muted notification channel)
                if (payload.isLowImportanceChannel) {
                    diagnosticRepository.logEvent(
                        eventType = Constants.EVENT_LOW_IMPORTANCE_CHANNEL,
                        sourcePackage = pkgName,
                        groupOrSender = payload.groupName,
                        details = "Captured via low-importance OS notification channel (Importance=${payload.importance})."
                    )
                }

                // 8. Store original message + normalized derivative locally
                val now = System.currentTimeMillis()
                val sourceId = matchedGroup.sourceId.ifBlank { UUID.randomUUID().toString() }
                val capturedMessage = CapturedMessage(
                    clientMessageId = UUID.randomUUID().toString(),
                    sourceId = sourceId,
                    groupName = payload.groupName,
                    senderName = payload.senderName,
                    messageText = payload.messageText,
                    normalizedText = TextNormalizer.normalize(payload.messageText),
                    timestamp = payload.timestamp,
                    capturedAt = now,
                    notificationKey = payload.notificationKey,
                    fingerprint = fingerprint,
                    isLowImportanceChannel = payload.isLowImportanceChannel,
                    source = Constants.SOURCE_NOTIFICATION,
                    syncStatus = Constants.SYNC_PENDING
                )

                val insertedId = try {
                    messageRepository.insertMessage(capturedMessage)
                } catch (t: Throwable) {
                    deduplicator.releaseFromMemory(fingerprint)
                    throw t
                }

                if (insertedId > 0) {
                    anyInserted = true
                    diagnosticRepository.logEvent(
                        eventType = Constants.EVENT_MESSAGE_CAPTURED,
                        sourcePackage = pkgName,
                        groupOrSender = payload.groupName,
                        details = "Captured message in '${payload.groupName}' (Hash ${fingerprint.take(12)})."
                    )
                } else {
                    diagnosticRepository.logEvent(
                        eventType = Constants.EVENT_DUPLICATE_DROPPED,
                        sourcePackage = pkgName,
                        groupOrSender = payload.groupName,
                        details = "Duplicate message blocked by database unique index in '${payload.groupName}'."
                    )
                }
            }

            if (anyInserted) {
                syncScheduler.enqueueImmediateSync()
            }
        }
    }

    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
        reason: Int
    ) {
        super.onNotificationRemoved(sbn, rankingMap, reason)
        sbn ?: return

        val pkgName = sbn.packageName ?: return
        if (!Constants.TARGET_PACKAGES.contains(pkgName)) return

        val isSummary = (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        if (isSummary) return

        val parsedGroup = WhatsAppParser.parseAll(sbn)
            .firstOrNull { it.isGroupConversation && it.groupName.isNotBlank() }
            ?.groupName ?: "WhatsApp Notification"

        val reasonDescription = describeRemovalReason(reason)

        scope.launch {
            diagnosticRepository.logEvent(
                eventType = Constants.EVENT_NOTIFICATION_REMOVED,
                sourcePackage = pkgName,
                groupOrSender = parsedGroup,
                details = reasonDescription
            )
        }
    }

    private fun describeRemovalReason(reason: Int): String = when (reason) {
        REASON_CLICK -> "Notification opened by user (REASON_CLICK)."
        REASON_CANCEL -> "Notification dismissed by user (REASON_CANCEL)."
        REASON_CANCEL_ALL -> "All notifications cleared by user (REASON_CANCEL_ALL)."
        REASON_APP_CANCEL, REASON_APP_CANCEL_ALL ->
            "Notification cleared by WhatsApp, e.g. conversation opened or read on linked device."
        REASON_GROUP_SUMMARY_CANCELED, REASON_GROUP_OPTIMIZATION ->
            "Notification removed due to Android notification group bundling."
        REASON_TIMEOUT -> "Notification timed out by system (REASON_TIMEOUT)."
        else -> "Notification removed by Android OS (reason=$reason)."
    }

    override fun onDestroy() {
        super.onDestroy()
        activeInstance = null
        _isServiceActive.value = false
        job.cancel()
    }

    companion object {
        private const val TAG = "WhatsAppListener"

        @Volatile
        private var activeInstance: WeakReference<WhatsAppNotificationListener>? = null

        private val _isServiceActive = MutableStateFlow(false)
        val isServiceActive: StateFlow<Boolean> = _isServiceActive.asStateFlow()

        private val _lastConnectedTime = MutableStateFlow(0L)
        val lastConnectedTime: StateFlow<Long> = _lastConnectedTime.asStateFlow()

        fun refreshActiveWhatsAppGroups() {
            activeInstance?.get()?.scanActiveNotifications()
        }
    }
}
