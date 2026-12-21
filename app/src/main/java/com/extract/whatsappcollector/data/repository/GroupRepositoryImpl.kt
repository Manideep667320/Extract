package com.extract.whatsappcollector.data.repository

import com.extract.whatsappcollector.core.Constants
import com.extract.whatsappcollector.data.local.DiscoveryPreferences
import com.extract.whatsappcollector.data.local.InMemoryDiscoveryPreferences
import com.extract.whatsappcollector.data.local.dao.DiscoveredGroupDao
import com.extract.whatsappcollector.data.local.dao.MessageDao
import com.extract.whatsappcollector.data.local.dao.PendingDeletionDao
import com.extract.whatsappcollector.data.local.dao.TargetGroupDao
import com.extract.whatsappcollector.data.local.entity.DiscoveredGroupEntity
import com.extract.whatsappcollector.data.local.entity.PendingDeletionEntity
import com.extract.whatsappcollector.data.local.entity.TargetGroupEntity
import com.extract.whatsappcollector.domain.model.DiscoveredGroup
import com.extract.whatsappcollector.domain.model.TargetGroup
import com.extract.whatsappcollector.domain.repository.GroupRepository
import com.extract.whatsappcollector.service.parser.WhatsAppParser
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.util.UUID

class GroupRepositoryImpl(
    private val groupDao: TargetGroupDao,
    private val messageDao: MessageDao,
    private val discoveredGroupDao: DiscoveredGroupDao,
    private val discoveryPreferences: DiscoveryPreferences = InMemoryDiscoveryPreferences(),
    private val pendingDeletionDao: PendingDeletionDao? = null
) : GroupRepository {

    override fun getAllGroups(): Flow<List<TargetGroup>> {
        return combine(
            groupDao.getAllGroups(),
            messageDao.getAllMessages()
        ) { groups, messages ->
            val countsByGroup = messages
                .groupingBy { it.groupName.trim().lowercase() }
                .eachCount()
            groups.map { groupEntity ->
                groupEntity.toDomain(countsByGroup[groupEntity.groupName.trim().lowercase()] ?: 0)
            }
        }
    }

    override fun getDiscoveredGroups(): Flow<List<DiscoveredGroup>> {
        return discoveredGroupDao.getAllDiscoveredGroups().map { list ->
            list.map { it.toDomain() }
        }
    }

    override fun isDiscoveryEnabled(): Flow<Boolean> = discoveryPreferences.isDiscoveryEnabled

    override fun isDiscoveryEnabledSync(): Boolean = discoveryPreferences.isDiscoveryEnabledSync()

    override suspend fun setDiscoveryEnabled(enabled: Boolean) {
        discoveryPreferences.setDiscoveryEnabled(enabled)
        if (!enabled) {
            discoveredGroupDao.clearAll()
        }
    }

    override suspend fun clearDiscoveredGroups() {
        discoveredGroupDao.clearAll()
    }

    override suspend fun recordDiscoveredGroup(
        groupName: String,
        sourcePackage: String,
        timestamp: Long
    ) {
        if (!discoveryPreferences.isDiscoveryEnabledSync()) return
        val cleaned = WhatsAppParser.cleanGroupTitle(groupName)
        if (cleaned.isBlank()) return
        discoveredGroupDao.upsert(
            DiscoveredGroupEntity(
                normalizedName = cleaned.lowercase(),
                displayName = cleaned,
                sourcePackage = sourcePackage,
                lastSeenTimestamp = timestamp
            )
        )
    }

    override suspend fun isGroupMonitored(groupName: String): Boolean {
        val cleaned = WhatsAppParser.cleanGroupTitle(groupName)
        if (cleaned.isBlank()) return false
        return groupDao.isGroupMonitored(cleaned) ?: false
    }

    override suspend fun findGroup(groupName: String): TargetGroup? {
        val cleaned = WhatsAppParser.cleanGroupTitle(groupName)
        if (cleaned.isBlank()) return null
        return groupDao.findGroupByNameIgnoreCase(cleaned)?.toDomain()
    }

    override suspend fun addGroup(
        groupName: String,
        isMonitored: Boolean,
        preferCanonicalName: Boolean
    ): TargetGroup? {
        val cleaned = WhatsAppParser.cleanGroupTitle(groupName)
        if (cleaned.isBlank()) return null

        val now = System.currentTimeMillis()
        val existing = groupDao.findGroupByNameIgnoreCase(cleaned)
        if (existing != null) {
            if (preferCanonicalName && existing.groupName != cleaned) {
                groupDao.renameAndSetMonitored(existing.groupName, cleaned, isMonitored, now)
                messageDao.updateGroupNameIgnoreCase(existing.groupName, cleaned)
            } else {
                groupDao.updateMonitoredStatus(existing.groupName, isMonitored, now)
            }
            messageDao.backfillSourceIdForGroup(cleaned, existing.sourceId)
            return groupDao.findGroupByNameIgnoreCase(cleaned)?.toDomain()
        } else {
            val newSourceId = UUID.randomUUID().toString()
            val entity = TargetGroupEntity(
                groupName = cleaned,
                sourceId = newSourceId,
                isMonitored = isMonitored,
                llmProcessingAllowed = false,
                dateAdded = now,
                updatedAt = now,
                syncStatus = Constants.SYNC_PENDING
            )
            groupDao.insertOrUpdate(entity)
            messageDao.backfillSourceIdForGroup(cleaned, newSourceId)
            return entity.toDomain()
        }
    }

    override suspend fun setGroupMonitored(groupName: String, isMonitored: Boolean) {
        groupDao.updateMonitoredStatus(groupName, isMonitored, System.currentTimeMillis())
    }

    override suspend fun setLlmProcessingAllowed(groupName: String, allowed: Boolean) {
        groupDao.updateLlmProcessingAllowed(groupName, allowed, System.currentTimeMillis())
    }

    override suspend fun removeGroup(groupName: String) {
        val existing = groupDao.findGroupByNameIgnoreCase(groupName)
        if (existing != null) {
            pendingDeletionDao?.insert(
                PendingDeletionEntity(
                    scope = Constants.DELETION_SCOPE_SOURCE,
                    clientResourceId = existing.sourceId,
                    remoteId = existing.remoteId
                )
            )
        }
        groupDao.deleteGroup(groupName)
    }

    override suspend fun getMonitoredGroupNames(): Set<String> {
        return groupDao.getMonitoredGroupNames().toSet()
    }
}
