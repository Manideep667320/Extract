package com.extract.whatsappcollector.domain.repository

import com.extract.whatsappcollector.domain.model.DiscoveredGroup
import com.extract.whatsappcollector.domain.model.TargetGroup
import kotlinx.coroutines.flow.Flow

interface GroupRepository {
    fun getAllGroups(): Flow<List<TargetGroup>>
    fun getDiscoveredGroups(): Flow<List<DiscoveredGroup>>
    fun isDiscoveryEnabled(): Flow<Boolean>
    fun isDiscoveryEnabledSync(): Boolean
    suspend fun setDiscoveryEnabled(enabled: Boolean)
    suspend fun clearDiscoveredGroups()
    suspend fun recordDiscoveredGroup(groupName: String, sourcePackage: String, timestamp: Long = System.currentTimeMillis())
    suspend fun isGroupMonitored(groupName: String): Boolean
    suspend fun findGroup(groupName: String): TargetGroup?
    suspend fun addGroup(groupName: String, isMonitored: Boolean = true, preferCanonicalName: Boolean = false): TargetGroup?
    suspend fun setGroupMonitored(groupName: String, isMonitored: Boolean)
    suspend fun setLlmProcessingAllowed(groupName: String, allowed: Boolean)
    suspend fun removeGroup(groupName: String)
    suspend fun getMonitoredGroupNames(): Set<String>
}
