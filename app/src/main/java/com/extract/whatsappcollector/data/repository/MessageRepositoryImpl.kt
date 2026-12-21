package com.extract.whatsappcollector.data.repository

import com.extract.whatsappcollector.core.Constants
import com.extract.whatsappcollector.data.local.dao.KnowledgeItemDao
import com.extract.whatsappcollector.data.local.dao.MessageDao
import com.extract.whatsappcollector.data.local.dao.PendingDeletionDao
import com.extract.whatsappcollector.data.local.dao.TargetGroupDao
import com.extract.whatsappcollector.data.local.entity.MessageEntity
import com.extract.whatsappcollector.data.local.entity.PendingDeletionEntity
import com.extract.whatsappcollector.domain.model.CapturedMessage
import com.extract.whatsappcollector.domain.repository.MessageRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

class MessageRepositoryImpl(
    private val messageDao: MessageDao,
    private val pendingDeletionDao: PendingDeletionDao? = null,
    private val targetGroupDao: TargetGroupDao? = null,
    private val knowledgeItemDao: KnowledgeItemDao? = null
) : MessageRepository {

    override fun getAllMessages(): Flow<List<CapturedMessage>> {
        return messageDao.getAllMessages().map { list -> list.map { it.toDomain() } }
    }

    override fun getMessagesForGroup(groupName: String): Flow<List<CapturedMessage>> {
        return messageDao.getMessagesForGroup(groupName).map { list -> list.map { it.toDomain() } }
    }

    override suspend fun insertMessage(message: CapturedMessage): Long {
        return messageDao.insertMessage(MessageEntity.fromDomain(message))
    }

    override suspend fun insertMessages(messages: List<CapturedMessage>): List<Long> {
        return messageDao.insertMessages(messages.map { MessageEntity.fromDomain(it) })
    }

    override suspend fun hasMessageFingerprint(fingerprint: String): Boolean {
        return messageDao.hasFingerprint(fingerprint)
    }

    override suspend fun deleteMessage(id: Long) {
        val existing = messageDao.getById(id)
        if (existing != null && (existing.remoteId != null || existing.syncStatus == Constants.SYNC_SYNCED)) {
            pendingDeletionDao?.insert(
                PendingDeletionEntity(
                    scope = Constants.DELETION_SCOPE_MESSAGE,
                    clientResourceId = existing.clientMessageId,
                    remoteId = existing.remoteId
                )
            )
        }
        messageDao.deleteById(id)
    }

    override suspend fun deleteMessagesForGroup(groupName: String) {
        val group = targetGroupDao?.findGroupByNameIgnoreCase(groupName)
        if (group != null) {
            pendingDeletionDao?.insert(
                PendingDeletionEntity(
                    scope = Constants.DELETION_SCOPE_SOURCE,
                    clientResourceId = group.sourceId,
                    remoteId = group.remoteId
                )
            )
        }
        messageDao.deleteMessagesForGroup(groupName)
    }

    override suspend fun clearAllMessages() {
        pendingDeletionDao?.insert(
            PendingDeletionEntity(
                scope = Constants.DELETION_SCOPE_WIPE_ALL,
                wipeBeforeTimestamp = System.currentTimeMillis()
            )
        )
        messageDao.deleteAll()
        knowledgeItemDao?.clearAll()
    }

    override fun getMessageCount(): Flow<Int> {
        return messageDao.getMessageCount()
    }

    override fun getMessageCountBySource(source: String): Flow<Int> {
        return messageDao.getMessageCountBySource(source)
    }

    override fun getSyncCountByStatus(syncStatus: String): Flow<Int> {
        return messageDao.getMessageCountBySyncStatus(syncStatus)
    }

    override fun getPendingDeletionCount(): Flow<Int> {
        return pendingDeletionDao?.getCount() ?: flowOf(0)
    }
}
