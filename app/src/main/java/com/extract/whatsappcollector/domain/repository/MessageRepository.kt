package com.extract.whatsappcollector.domain.repository

import com.extract.whatsappcollector.domain.model.CapturedMessage
import kotlinx.coroutines.flow.Flow

interface MessageRepository {
    fun getAllMessages(): Flow<List<CapturedMessage>>
    fun getMessagesForGroup(groupName: String): Flow<List<CapturedMessage>>
    suspend fun insertMessage(message: CapturedMessage): Long
    suspend fun insertMessages(messages: List<CapturedMessage>): List<Long>
    suspend fun hasMessageFingerprint(fingerprint: String): Boolean
    suspend fun deleteMessage(id: Long)
    suspend fun deleteMessagesForGroup(groupName: String)
    suspend fun clearAllMessages()
    fun getMessageCount(): Flow<Int>
    fun getMessageCountBySource(source: String): Flow<Int>
    fun getSyncCountByStatus(syncStatus: String): Flow<Int>
    fun getPendingDeletionCount(): Flow<Int>
}
