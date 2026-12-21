package com.extract.whatsappcollector.data

import com.extract.whatsappcollector.core.Constants
import com.extract.whatsappcollector.data.local.dao.DiscoveredGroupDao
import com.extract.whatsappcollector.data.local.dao.MessageDao
import com.extract.whatsappcollector.data.local.dao.PendingDeletionDao
import com.extract.whatsappcollector.data.local.dao.TargetGroupDao
import com.extract.whatsappcollector.data.local.entity.DiscoveredGroupEntity
import com.extract.whatsappcollector.data.local.entity.MessageEntity
import com.extract.whatsappcollector.data.local.entity.PendingDeletionEntity
import com.extract.whatsappcollector.data.local.entity.TargetGroupEntity
import com.extract.whatsappcollector.data.repository.GroupRepositoryImpl
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupRepositoryImplTest {

    @Test
    fun addGroup_doesNotRecreateExistingGroupWithDifferentCase() = runBlocking {
        val groupDao = FakeTargetGroupDao()
        val messageDao = FakeMessageDao()
        val discoveredDao = FakeDiscoveredGroupDao()
        val repo = GroupRepositoryImpl(groupDao, messageDao, discoveredDao)

        repo.addGroup("dev team", isMonitored = false)
        repo.addGroup("Dev Team (3 messages)", isMonitored = true, preferCanonicalName = true)

        val groups = repo.getAllGroups().first()
        assertEquals(1, groups.size)
        assertEquals("Dev Team", groups.first().groupName)
        assertTrue(groups.first().isMonitored)
    }

    @Test
    fun getAllGroups_countsMessagesCaseInsensitively() = runBlocking {
        val groupDao = FakeTargetGroupDao()
        val messageDao = FakeMessageDao()
        val discoveredDao = FakeDiscoveredGroupDao()
        val repo = GroupRepositoryImpl(groupDao, messageDao, discoveredDao)

        repo.addGroup("Engineering Team", isMonitored = true)
        messageDao.insertMessage(
            MessageEntity(
                groupName = "engineering team",
                senderName = "Alice",
                messageText = "Hi",
                timestamp = 1000L,
                notificationKey = "k1",
                fingerprint = "f1"
            )
        )
        messageDao.insertMessage(
            MessageEntity(
                groupName = "Engineering Team",
                senderName = "Bob",
                messageText = "Hey",
                timestamp = 2000L,
                notificationKey = "k2",
                fingerprint = "f2"
            )
        )

        val groups = repo.getAllGroups().first()
        assertEquals(1, groups.size)
        assertEquals(2, groups.first().messageCount)
    }

    @Test
    fun deleteMessagesForGroup_removesOnlyTargetGroupMessages() = runBlocking {
        val messageDao = FakeMessageDao()

        messageDao.insertMessage(
            MessageEntity(
                groupName = "Engineering Team",
                senderName = "Alice",
                messageText = "Msg 1",
                timestamp = 1000L,
                notificationKey = "k1",
                fingerprint = "f1"
            )
        )
        messageDao.insertMessage(
            MessageEntity(
                groupName = "Other Group",
                senderName = "Bob",
                messageText = "Msg 2",
                timestamp = 2000L,
                notificationKey = "k2",
                fingerprint = "f2"
            )
        )

        messageDao.deleteMessagesForGroup("engineering team")

        val remaining = messageDao.getAllMessages().first()
        assertEquals(1, remaining.size)
        assertEquals("Other Group", remaining.first().groupName)
    }

    @Test
    fun setLlmProcessingAllowed_and_removeGroup_updateConsentAndRecordTombstone() = runBlocking {
        val groupDao = FakeTargetGroupDao()
        val messageDao = FakeMessageDao()
        val discoveredDao = FakeDiscoveredGroupDao()
        val deletionDao = FakePendingDeletionDao()
        val repo = GroupRepositoryImpl(
            groupDao = groupDao,
            messageDao = messageDao,
            discoveredGroupDao = discoveredDao,
            pendingDeletionDao = deletionDao
        )

        val added = repo.addGroup("Placements 2026", isMonitored = true)!!
        assertFalse(added.llmProcessingAllowed)

        repo.setLlmProcessingAllowed("placements 2026", true)
        val updated = repo.findGroup("Placements 2026")!!
        assertTrue(updated.llmProcessingAllowed)
        assertEquals(Constants.SYNC_PENDING, updated.syncStatus)

        repo.removeGroup("Placements 2026")
        assertTrue(repo.getAllGroups().first().isEmpty())

        val deletions = deletionDao.getAll()
        assertEquals(1, deletions.size)
        assertEquals(Constants.DELETION_SCOPE_SOURCE, deletions.first().scope)
        assertEquals(added.sourceId, deletions.first().clientResourceId)
    }

    private class FakeTargetGroupDao : TargetGroupDao {
        private val items = MutableStateFlow<List<TargetGroupEntity>>(emptyList())

        override fun getAllGroups(): Flow<List<TargetGroupEntity>> =
            items.map { list -> list.filter { it.deletedAt == null } }

        override suspend fun getAllGroupsForSync(): List<TargetGroupEntity> = items.value

        override suspend fun findGroupByNameIgnoreCase(groupName: String): TargetGroupEntity? {
            return items.value.firstOrNull {
                it.deletedAt == null && it.groupName.trim().equals(groupName.trim(), ignoreCase = true)
            }
        }

        override suspend fun isGroupMonitored(groupName: String): Boolean? {
            return findGroupByNameIgnoreCase(groupName)?.isMonitored
        }

        override suspend fun getMonitoredGroupNames(): List<String> {
            return items.value.filter { it.isMonitored && it.deletedAt == null }.map { it.groupName }
        }

        override suspend fun insertOrUpdate(group: TargetGroupEntity) {
            items.value = items.value.filterNot { it.groupName == group.groupName } + group
        }

        override suspend fun update(group: TargetGroupEntity) {
            insertOrUpdate(group)
        }

        override suspend fun updateMonitoredStatus(groupName: String, isMonitored: Boolean, updatedAt: Long) {
            items.value = items.value.map {
                if (it.groupName.trim().equals(groupName.trim(), ignoreCase = true)) {
                    it.copy(isMonitored = isMonitored, syncStatus = Constants.SYNC_PENDING, updatedAt = updatedAt)
                } else {
                    it
                }
            }
        }

        override suspend fun updateLlmProcessingAllowed(groupName: String, allowed: Boolean, updatedAt: Long) {
            items.value = items.value.map {
                if (it.groupName.trim().equals(groupName.trim(), ignoreCase = true)) {
                    it.copy(llmProcessingAllowed = allowed, syncStatus = Constants.SYNC_PENDING, updatedAt = updatedAt)
                } else {
                    it
                }
            }
        }

        override suspend fun renameAndSetMonitored(
            oldName: String,
            newName: String,
            isMonitored: Boolean,
            updatedAt: Long
        ) {
            items.value = items.value.map {
                if (it.groupName == oldName) {
                    it.copy(
                        groupName = newName,
                        isMonitored = isMonitored,
                        syncStatus = Constants.SYNC_PENDING,
                        updatedAt = updatedAt
                    )
                } else {
                    it
                }
            }
        }

        override suspend fun markSynced(sourceId: String, remoteId: String) {
            items.value = items.value.map {
                if (it.sourceId == sourceId) {
                    it.copy(syncStatus = Constants.SYNC_SYNCED, remoteId = remoteId)
                } else {
                    it
                }
            }
        }

        override suspend fun deleteGroup(groupName: String) {
            items.value = items.value.filterNot { it.groupName.trim().equals(groupName.trim(), ignoreCase = true) }
        }

        override fun getGroupCount(): Flow<Int> = items.map { list -> list.count { it.deletedAt == null } }
    }

    private class FakeMessageDao : MessageDao {
        private val items = MutableStateFlow<List<MessageEntity>>(emptyList())

        override fun getAllMessages(): Flow<List<MessageEntity>> =
            items.map { list -> list.filter { it.deletedAt == null } }

        override fun getMessagesForGroup(groupName: String): Flow<List<MessageEntity>> =
            items.map { list -> list.filter { it.groupName == groupName && it.deletedAt == null } }

        override suspend fun getById(id: Long): MessageEntity? =
            items.value.firstOrNull { it.id == id }

        override suspend fun insertMessage(message: MessageEntity): Long {
            if (items.value.any { it.fingerprint == message.fingerprint }) return -1L
            val id = (items.value.maxOfOrNull { it.id } ?: 0L) + 1L
            items.value = items.value + message.copy(id = id)
            return id
        }

        override suspend fun insertMessages(messages: List<MessageEntity>): List<Long> {
            return messages.map { insertMessage(it) }
        }

        override suspend fun hasFingerprint(fingerprint: String): Boolean {
            return items.value.any { it.fingerprint == fingerprint }
        }

        override fun getMessageCount(): Flow<Int> = items.map { list -> list.count { it.deletedAt == null } }

        override fun getMessageCountBySource(source: String): Flow<Int> =
            items.map { list -> list.count { it.source == source && it.deletedAt == null } }

        override fun getMessageCountBySyncStatus(syncStatus: String): Flow<Int> =
            items.map { list -> list.count { it.syncStatus == syncStatus && it.deletedAt == null } }

        override fun getMessageCountForGroup(groupName: String): Flow<Int> =
            items.map { list -> list.count { it.groupName == groupName && it.deletedAt == null } }

        override suspend fun updateGroupNameIgnoreCase(oldName: String, newName: String) {
            items.value = items.value.map {
                if (it.groupName.trim().equals(oldName.trim(), ignoreCase = true)) {
                    it.copy(groupName = newName)
                } else {
                    it
                }
            }
        }

        override suspend fun backfillSourceIdForGroup(groupName: String, sourceId: String) {
            items.value = items.value.map {
                if (it.groupName.trim().equals(groupName.trim(), ignoreCase = true) && it.sourceId.isEmpty()) {
                    it.copy(sourceId = sourceId)
                } else {
                    it
                }
            }
        }

        override suspend fun getPendingSyncBatch(limit: Int): List<MessageEntity> {
            return items.value
                .filter { it.syncStatus == Constants.SYNC_PENDING && it.deletedAt == null && it.sourceId.isNotEmpty() }
                .take(limit)
        }

        override suspend fun markSynced(clientMessageId: String, remoteId: String, attemptAt: Long) {
            items.value = items.value.map {
                if (it.clientMessageId == clientMessageId) {
                    it.copy(
                        syncStatus = Constants.SYNC_SYNCED,
                        remoteId = remoteId,
                        lastSyncAttemptAt = attemptAt,
                        lastSyncError = null
                    )
                } else {
                    it
                }
            }
        }

        override suspend fun markRetryAttempt(clientMessageId: String, attemptAt: Long, error: String?) {
            items.value = items.value.map {
                if (it.clientMessageId == clientMessageId) {
                    it.copy(
                        retryCount = it.retryCount + 1,
                        lastSyncAttemptAt = attemptAt,
                        lastSyncError = error
                    )
                } else {
                    it
                }
            }
        }

        override suspend fun markFailed(clientMessageId: String, attemptAt: Long, error: String?) {
            items.value = items.value.map {
                if (it.clientMessageId == clientMessageId) {
                    it.copy(
                        syncStatus = Constants.SYNC_FAILED,
                        lastSyncAttemptAt = attemptAt,
                        lastSyncError = error
                    )
                } else {
                    it
                }
            }
        }

        override suspend fun deleteByClientMessageId(clientMessageId: String) {
            items.value = items.value.filterNot { it.clientMessageId == clientMessageId }
        }

        override suspend fun deleteById(id: Long) {
            items.value = items.value.filterNot { it.id == id }
        }

        override suspend fun deleteMessagesForGroup(groupName: String) {
            items.value = items.value.filterNot {
                it.groupName.trim().equals(groupName.trim(), ignoreCase = true)
            }
        }

        override suspend fun deleteAll() {
            items.value = emptyList()
        }
    }

    private class FakeDiscoveredGroupDao : DiscoveredGroupDao {
        private val items = MutableStateFlow<List<DiscoveredGroupEntity>>(emptyList())
        override fun getAllDiscoveredGroups(): Flow<List<DiscoveredGroupEntity>> = items
        override suspend fun upsert(group: DiscoveredGroupEntity) {
            items.value = items.value.filterNot { it.normalizedName == group.normalizedName } + group
        }
        override suspend fun clearAll() {
            items.value = emptyList()
        }
    }

    private class FakePendingDeletionDao : PendingDeletionDao {
        private val items = MutableStateFlow<List<PendingDeletionEntity>>(emptyList())
        override suspend fun getAll(): List<PendingDeletionEntity> = items.value
        override fun getCount(): Flow<Int> = items.map { it.size }
        override suspend fun insert(deletion: PendingDeletionEntity): Long {
            val id = (items.value.maxOfOrNull { it.id } ?: 0L) + 1L
            items.value = items.value + deletion.copy(id = id)
            return id
        }
        override suspend fun deleteByIds(ids: List<Long>) {
            val idSet = ids.toSet()
            items.value = items.value.filterNot { it.id in idSet }
        }
        override suspend fun clearAll() {
            items.value = emptyList()
        }
    }
}
