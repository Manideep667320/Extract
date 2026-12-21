package com.extract.whatsappcollector.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.extract.whatsappcollector.data.local.entity.MessageEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MessageDao {

    @Query("SELECT * FROM captured_messages WHERE deletedAt IS NULL ORDER BY timestamp DESC")
    fun getAllMessages(): Flow<List<MessageEntity>>

    @Query("SELECT * FROM captured_messages WHERE groupName = :groupName AND deletedAt IS NULL ORDER BY timestamp DESC")
    fun getMessagesForGroup(groupName: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM captured_messages WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): MessageEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessage(message: MessageEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessages(messages: List<MessageEntity>): List<Long>

    @Query("SELECT COUNT(*) > 0 FROM captured_messages WHERE fingerprint = :fingerprint")
    suspend fun hasFingerprint(fingerprint: String): Boolean

    @Query("SELECT COUNT(*) FROM captured_messages WHERE deletedAt IS NULL")
    fun getMessageCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM captured_messages WHERE source = :source AND deletedAt IS NULL")
    fun getMessageCountBySource(source: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM captured_messages WHERE syncStatus = :syncStatus AND deletedAt IS NULL")
    fun getMessageCountBySyncStatus(syncStatus: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM captured_messages WHERE groupName = :groupName AND deletedAt IS NULL")
    fun getMessageCountForGroup(groupName: String): Flow<Int>

    @Query("UPDATE captured_messages SET groupName = :newName WHERE LOWER(TRIM(groupName)) = LOWER(TRIM(:oldName))")
    suspend fun updateGroupNameIgnoreCase(oldName: String, newName: String)

    @Query("UPDATE captured_messages SET sourceId = :sourceId WHERE LOWER(TRIM(groupName)) = LOWER(TRIM(:groupName)) AND sourceId = ''")
    suspend fun backfillSourceIdForGroup(groupName: String, sourceId: String)

    @Query(
        """
        SELECT * FROM captured_messages
        WHERE syncStatus = 'PENDING' AND deletedAt IS NULL AND sourceId != ''
        ORDER BY capturedAt ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getPendingSyncBatch(limit: Int = 100): List<MessageEntity>

    @Query(
        """
        UPDATE captured_messages
        SET syncStatus = 'SYNCED',
            remoteId = :remoteId,
            lastSyncAttemptAt = :attemptAt,
            lastSyncError = NULL
        WHERE clientMessageId = :clientMessageId
        """
    )
    suspend fun markSynced(clientMessageId: String, remoteId: String, attemptAt: Long)

    @Query(
        """
        UPDATE captured_messages
        SET retryCount = retryCount + 1,
            lastSyncAttemptAt = :attemptAt,
            lastSyncError = :error
        WHERE clientMessageId = :clientMessageId
        """
    )
    suspend fun markRetryAttempt(clientMessageId: String, attemptAt: Long, error: String?)

    @Query(
        """
        UPDATE captured_messages
        SET syncStatus = 'FAILED',
            lastSyncAttemptAt = :attemptAt,
            lastSyncError = :error
        WHERE clientMessageId = :clientMessageId
        """
    )
    suspend fun markFailed(clientMessageId: String, attemptAt: Long, error: String?)

    @Query("DELETE FROM captured_messages WHERE clientMessageId = :clientMessageId")
    suspend fun deleteByClientMessageId(clientMessageId: String)

    @Query("DELETE FROM captured_messages WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM captured_messages WHERE LOWER(TRIM(groupName)) = LOWER(TRIM(:groupName))")
    suspend fun deleteMessagesForGroup(groupName: String)

    @Query("DELETE FROM captured_messages")
    suspend fun deleteAll()
}
