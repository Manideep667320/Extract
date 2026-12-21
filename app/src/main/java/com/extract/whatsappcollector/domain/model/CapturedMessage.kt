package com.extract.whatsappcollector.domain.model

import com.extract.whatsappcollector.core.Constants
import java.util.UUID

data class CapturedMessage(
    val id: Long = 0,
    val clientMessageId: String = UUID.randomUUID().toString(),
    val sourceId: String = "",
    val groupName: String,
    val senderName: String,
    val messageText: String,
    val normalizedText: String = "",
    val timestamp: Long,
    val capturedAt: Long = timestamp,
    val notificationKey: String,
    val fingerprint: String,
    val isLowImportanceChannel: Boolean = false,
    val source: String = Constants.SOURCE_NOTIFICATION,
    val syncStatus: String = Constants.SYNC_PENDING,
    val remoteId: String? = null,
    val retryCount: Int = 0,
    val lastSyncAttemptAt: Long? = null,
    val lastSyncError: String? = null,
    val deletedAt: Long? = null
)
