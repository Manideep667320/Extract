package com.extract.whatsappcollector.sync

import android.os.Build
import com.extract.whatsappcollector.BuildConfig
import com.extract.whatsappcollector.auth.AuthTokenProvider
import com.extract.whatsappcollector.core.Constants
import com.extract.whatsappcollector.core.TextNormalizer
import com.extract.whatsappcollector.data.local.SyncPreferences
import com.extract.whatsappcollector.data.local.dao.DiagnosticDao
import com.extract.whatsappcollector.data.local.dao.MessageDao
import com.extract.whatsappcollector.data.local.dao.PendingDeletionDao
import com.extract.whatsappcollector.data.local.dao.TargetGroupDao
import com.extract.whatsappcollector.data.local.entity.DiagnosticLogEntity
import com.extract.whatsappcollector.data.remote.BatchMessageItemDto
import com.extract.whatsappcollector.data.remote.BatchUploadRequestDto
import com.extract.whatsappcollector.data.remote.ExtractApiService
import com.extract.whatsappcollector.data.remote.MessageDeletionRequestDto
import com.extract.whatsappcollector.data.remote.RegisterDeviceRequestDto
import com.extract.whatsappcollector.data.remote.SourceSyncItemDto
import com.extract.whatsappcollector.data.remote.SourceSyncRequestDto
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Instant
import java.util.UUID

sealed interface SyncOutcome {
    data object Disabled : SyncOutcome
    data object NotAuthenticated : SyncOutcome
    data class Success(val uploadedCount: Int, val duplicateCount: Int, val deletedCount: Int) : SyncOutcome
    data class RetryableFailure(val reason: String) : SyncOutcome
    data class PermanentFailure(val reason: String) : SyncOutcome
}

class SyncEngine(
    private val apiService: ExtractApiService,
    private val messageDao: MessageDao,
    private val targetGroupDao: TargetGroupDao,
    private val pendingDeletionDao: PendingDeletionDao,
    private val diagnosticDao: DiagnosticDao,
    private val syncPreferences: SyncPreferences,
    private val authTokenProvider: AuthTokenProvider
) {

    /**
     * Executes the TDD 4-step synchronization sequence:
     * 1. PUT /api/v1/devices/me
     * 2. POST /api/v1/sources/sync
     * 3. POST /api/v1/messages/deletions
     * 4. POST /api/v1/messages/batch (up to 100 items per batch; strict server ACK before SYNCED)
     */
    suspend fun syncNow(): SyncOutcome {
        val prefs = syncPreferences.current()
        if (!prefs.cloudSyncEnabled) {
            return SyncOutcome.Disabled
        }

        val token = authTokenProvider.getFreshIdToken(forceRefresh = false)
        if (token.isNullOrBlank()) {
            return SyncOutcome.NotAuthenticated
        }

        val now = System.currentTimeMillis()
        return try {
            // Step 1: Register / refresh device
            val devResp = apiService.registerDevice(
                RegisterDeviceRequestDto(
                    clientDeviceId = prefs.clientDeviceId,
                    deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                    osVersion = Build.VERSION.RELEASE,
                    appVersion = BuildConfig.VERSION_NAME
                )
            )
            if (!devResp.isSuccessful) {
                return handleHttpFailure("Device registration", devResp.code(), now)
            }
            if (devResp.body()?.isRevoked == true) {
                return failPermanently("Device revoked on backend.", now)
            }

            // Step 2: Sync sources & capture consent
            val allGroups = targetGroupDao.getAllGroupsForSync()
            if (allGroups.isNotEmpty()) {
                val syncItems = allGroups.map { grp ->
                    SourceSyncItemDto(
                        clientSourceId = grp.sourceId,
                        platform = "WHATSAPP",
                        displayName = grp.groupName,
                        isMonitored = grp.isMonitored,
                        notificationCaptureAllowed = true,
                        importAllowed = true,
                        llmProcessingAllowed = grp.llmProcessingAllowed,
                        deletedAt = grp.deletedAt?.let { Instant.ofEpochMilli(it).toString() },
                        updatedAt = Instant.ofEpochMilli(grp.updatedAt).toString()
                    )
                }
                val srcResp = apiService.syncSources(SourceSyncRequestDto(syncItems))
                if (!srcResp.isSuccessful) {
                    return handleHttpFailure("Source sync", srcResp.code(), now)
                }
                srcResp.body()?.sources?.forEach { remoteSrc ->
                    targetGroupDao.markSynced(remoteSrc.clientSourceId, remoteSrc.remoteId)
                }
            }

            // Step 3: Process local deletion tombstones before uploading pending batches
            var totalDeleted = 0
            val pendingDeletions = pendingDeletionDao.getAll()
            if (pendingDeletions.isNotEmpty()) {
                val msgIdChunks = pendingDeletions
                    .filter { it.scope == Constants.DELETION_SCOPE_MESSAGE && !it.clientResourceId.isNullOrBlank() }
                    .mapNotNull { it.clientResourceId }
                    .chunked(500)
                val sourceWipeChunks = pendingDeletions
                    .filter { it.scope == Constants.DELETION_SCOPE_SOURCE && !it.clientResourceId.isNullOrBlank() }
                    .mapNotNull { it.clientResourceId }
                    .chunked(100)
                val wipeAllBefore = pendingDeletions
                    .filter { it.scope == Constants.DELETION_SCOPE_WIPE_ALL && it.wipeBeforeTimestamp != null }
                    .maxOfOrNull { it.wipeBeforeTimestamp!! }
                    ?.let { Instant.ofEpochMilli(it).toString() }

                val callCount = maxOf(1, msgIdChunks.size, sourceWipeChunks.size)
                for (i in 0 until callCount) {
                    val delResp = apiService.sendDeletions(
                        MessageDeletionRequestDto(
                            messageIds = msgIdChunks.getOrElse(i) { emptyList() },
                            sourceWipes = sourceWipeChunks.getOrElse(i) { emptyList() },
                            wipeAllBefore = if (i == 0) wipeAllBefore else null
                        )
                    )
                    if (!delResp.isSuccessful) {
                        return handleHttpFailure("Deletion sync", delResp.code(), now)
                    }
                    totalDeleted += delResp.body()?.deletedCount ?: 0
                }
                pendingDeletionDao.deleteByIds(pendingDeletions.map { it.id })
            }

            // Step 4: Upload pending messages in batches of 100
            var totalCreated = 0
            var totalDuplicate = 0
            var anyRetryable = false

            while (true) {
                val batch = messageDao.getPendingSyncBatch(limit = 100)
                if (batch.isEmpty()) break

                val batchId = UUID.randomUUID().toString()
                val dtoItems = batch.map { msg ->
                    val normalized = msg.normalizedText.ifBlank { TextNormalizer.normalize(msg.messageText) }
                    BatchMessageItemDto(
                        clientMessageId = msg.clientMessageId,
                        clientSourceId = msg.sourceId,
                        senderName = msg.senderName.ifBlank { "Unknown" },
                        messageText = msg.messageText.take(16_384),
                        normalizedText = normalized.take(16_384),
                        sourceType = msg.source,
                        sourcePackage = Constants.PACKAGE_WHATSAPP,
                        isLowImportanceChannel = msg.isLowImportanceChannel,
                        messageTimestamp = Instant.ofEpochMilli(msg.timestamp).toString(),
                        capturedAt = Instant.ofEpochMilli(msg.capturedAt).toString(),
                        clientFingerprint = msg.fingerprint
                    )
                }

                val uploadResp = apiService.uploadMessageBatch(
                    idempotencyKey = batchId,
                    body = BatchUploadRequestDto(batchId = batchId, items = dtoItems)
                )
                if (!uploadResp.isSuccessful) {
                    return handleHttpFailure("Message batch upload", uploadResp.code(), now)
                }

                val results = uploadResp.body()?.results.orEmpty()
                val attemptAt = System.currentTimeMillis()
                var batchProgressed = false

                for (res in results) {
                    val cmId = res.clientMessageId ?: continue
                    when (res.status) {
                        "CREATED" -> {
                            val remoteId = res.remoteId
                            if (!remoteId.isNullOrBlank()) {
                                messageDao.markSynced(cmId, remoteId, attemptAt)
                                totalCreated++
                                batchProgressed = true
                            } else {
                                messageDao.markRetryAttempt(cmId, attemptAt, "MISSING_REMOTE_ID")
                                anyRetryable = true
                            }
                        }
                        "DUPLICATE" -> {
                            val remoteId = res.remoteId
                            if (!remoteId.isNullOrBlank()) {
                                messageDao.markSynced(cmId, remoteId, attemptAt)
                                totalDuplicate++
                                batchProgressed = true
                            } else {
                                messageDao.markRetryAttempt(cmId, attemptAt, "MISSING_REMOTE_ID")
                                anyRetryable = true
                            }
                        }
                        "REJECTED_SOURCE_DELETED" -> {
                            messageDao.deleteByClientMessageId(cmId)
                            batchProgressed = true
                        }
                        "REJECTED_UNAUTHORIZED_SOURCE", "VALIDATION_ERROR" -> {
                            messageDao.markFailed(cmId, attemptAt, res.errorCode ?: res.status)
                            batchProgressed = true
                        }
                        "RETRYABLE_ERROR" -> {
                            messageDao.markRetryAttempt(cmId, attemptAt, res.errorCode ?: "RETRYABLE_ERROR")
                            anyRetryable = true
                        }
                    }
                }

                if (!batchProgressed || anyRetryable) {
                    break
                }
            }

            if (anyRetryable) {
                val summary = "Partial sync ($totalCreated uploaded, retries pending)"
                syncPreferences.recordSyncResult(now, summary)
                SyncOutcome.RetryableFailure(summary)
            } else {
                val summary = "Synced: $totalCreated new, $totalDuplicate dedup, $totalDeleted deleted"
                syncPreferences.recordSyncResult(now, summary)
                if (totalCreated > 0 || totalDuplicate > 0 || totalDeleted > 0) {
                    diagnosticDao.insertLog(
                        DiagnosticLogEntity(
                            eventType = Constants.EVENT_SYNC_COMPLETED,
                            sourcePackage = BuildConfig.APPLICATION_ID,
                            groupOrSender = "Cloud Sync",
                            details = summary
                        )
                    )
                }
                SyncOutcome.Success(totalCreated, totalDuplicate, totalDeleted)
            }
        } catch (io: IOException) {
            val reason = formatNetworkError(io, prefs.backendBaseUrl)
            recordFailure(reason, now)
            SyncOutcome.RetryableFailure(reason)
        } catch (e: Exception) {
            val reason = "Sync error: ${e.javaClass.simpleName}"
            recordFailure(reason, now)
            SyncOutcome.RetryableFailure(reason)
        }
    }

    private fun formatNetworkError(io: IOException, backendUrl: String): String {
        val isEmulatorHost = backendUrl.contains("://10.0.2.2")
        return when (io) {
            is SocketTimeoutException -> {
                if (isEmulatorHost) {
                    "Timed out reaching $backendUrl (emulator-only address). On a phone, run 'adb reverse tcp:8000 tcp:8000' and set URL to http://127.0.0.1:8000/, or use your PC LAN IP."
                } else {
                    "Timed out reaching $backendUrl. Check that the backend is running and reachable from this device."
                }
            }
            is ConnectException -> {
                "Cannot connect to $backendUrl. Verify the backend server is running and port forwarding/LAN IP is set."
            }
            is UnknownHostException -> {
                "Unknown host for $backendUrl. Check the server URL and internet connection."
            }
            else -> "Network error: ${io.javaClass.simpleName} ($backendUrl)"
        }
    }

    private suspend fun handleHttpFailure(stage: String, code: Int, now: Long): SyncOutcome {
        val reason = "$stage failed (HTTP $code)"
        return if (code == 401 || code == 403 || code == 400 || code == 422) {
            failPermanently(reason, now)
        } else {
            recordFailure(reason, now)
            SyncOutcome.RetryableFailure(reason)
        }
    }

    private suspend fun failPermanently(reason: String, now: Long): SyncOutcome {
        recordFailure(reason, now)
        return SyncOutcome.PermanentFailure(reason)
    }

    private suspend fun recordFailure(reason: String, now: Long) {
        syncPreferences.recordSyncResult(now, reason)
        diagnosticDao.insertLog(
            DiagnosticLogEntity(
                eventType = Constants.EVENT_SYNC_FAILED,
                sourcePackage = BuildConfig.APPLICATION_ID,
                groupOrSender = "Cloud Sync",
                details = reason,
                isAlert = true
            )
        )
    }
}
