package com.extract.whatsappcollector.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.extract.whatsappcollector.core.Constants
import com.extract.whatsappcollector.domain.model.CapturedMessage
import java.util.UUID

@Entity(
    tableName = "captured_messages",
    indices = [
        Index(value = ["fingerprint"], unique = true),
        Index(value = ["clientMessageId"], unique = true),
        Index(value = ["sourceId"]),
        Index(value = ["groupName", "timestamp"]),
        Index(value = ["syncStatus"])
    ]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true)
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
    @ColumnInfo(name = "isSilentOrMuted")
    val isLowImportanceChannel: Boolean = false,
    val source: String = Constants.SOURCE_NOTIFICATION,
    val syncStatus: String = Constants.SYNC_PENDING,
    val remoteId: String? = null,
    val retryCount: Int = 0,
    val lastSyncAttemptAt: Long? = null,
    val lastSyncError: String? = null,
    val deletedAt: Long? = null
) {
    fun toDomain(): CapturedMessage = CapturedMessage(
        id = id,
        clientMessageId = clientMessageId,
        sourceId = sourceId,
        groupName = groupName,
        senderName = senderName,
        messageText = messageText,
        normalizedText = normalizedText,
        timestamp = timestamp,
        capturedAt = capturedAt,
        notificationKey = notificationKey,
        fingerprint = fingerprint,
        isLowImportanceChannel = isLowImportanceChannel,
        source = source,
        syncStatus = syncStatus,
        remoteId = remoteId,
        retryCount = retryCount,
        lastSyncAttemptAt = lastSyncAttemptAt,
        lastSyncError = lastSyncError,
        deletedAt = deletedAt
    )

    companion object {
        fun fromDomain(domain: CapturedMessage): MessageEntity = MessageEntity(
            id = domain.id,
            clientMessageId = domain.clientMessageId,
            sourceId = domain.sourceId,
            groupName = domain.groupName,
            senderName = domain.senderName,
            messageText = domain.messageText,
            normalizedText = domain.normalizedText,
            timestamp = domain.timestamp,
            capturedAt = domain.capturedAt,
            notificationKey = domain.notificationKey,
            fingerprint = domain.fingerprint,
            isLowImportanceChannel = domain.isLowImportanceChannel,
            source = domain.source,
            syncStatus = domain.syncStatus,
            remoteId = domain.remoteId,
            retryCount = domain.retryCount,
            lastSyncAttemptAt = domain.lastSyncAttemptAt,
            lastSyncError = domain.lastSyncError,
            deletedAt = domain.deletedAt
        )
    }
}
