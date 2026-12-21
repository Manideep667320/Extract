package com.extract.whatsappcollector.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.extract.whatsappcollector.data.local.entity.TargetGroupEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TargetGroupDao {

    @Query("SELECT * FROM target_groups WHERE deletedAt IS NULL ORDER BY groupName COLLATE NOCASE ASC")
    fun getAllGroups(): Flow<List<TargetGroupEntity>>

    @Query("SELECT * FROM target_groups ORDER BY dateAdded ASC")
    suspend fun getAllGroupsForSync(): List<TargetGroupEntity>

    @Query("SELECT * FROM target_groups WHERE LOWER(TRIM(groupName)) = LOWER(TRIM(:groupName)) AND deletedAt IS NULL LIMIT 1")
    suspend fun findGroupByNameIgnoreCase(groupName: String): TargetGroupEntity?

    @Query("SELECT isMonitored FROM target_groups WHERE LOWER(TRIM(groupName)) = LOWER(TRIM(:groupName)) AND deletedAt IS NULL LIMIT 1")
    suspend fun isGroupMonitored(groupName: String): Boolean?

    @Query("SELECT groupName FROM target_groups WHERE isMonitored = 1 AND deletedAt IS NULL")
    suspend fun getMonitoredGroupNames(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdate(group: TargetGroupEntity)

    @Update
    suspend fun update(group: TargetGroupEntity)

    @Query(
        """
        UPDATE target_groups
        SET isMonitored = :isMonitored,
            syncStatus = 'PENDING',
            updatedAt = :updatedAt
        WHERE LOWER(TRIM(groupName)) = LOWER(TRIM(:groupName))
        """
    )
    suspend fun updateMonitoredStatus(groupName: String, isMonitored: Boolean, updatedAt: Long = System.currentTimeMillis())

    @Query(
        """
        UPDATE target_groups
        SET llmProcessingAllowed = :allowed,
            syncStatus = 'PENDING',
            updatedAt = :updatedAt
        WHERE LOWER(TRIM(groupName)) = LOWER(TRIM(:groupName))
        """
    )
    suspend fun updateLlmProcessingAllowed(groupName: String, allowed: Boolean, updatedAt: Long = System.currentTimeMillis())

    @Query(
        """
        UPDATE target_groups
        SET groupName = :newName,
            isMonitored = :isMonitored,
            syncStatus = 'PENDING',
            updatedAt = :updatedAt
        WHERE groupName = :oldName
        """
    )
    suspend fun renameAndSetMonitored(
        oldName: String,
        newName: String,
        isMonitored: Boolean,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query(
        """
        UPDATE target_groups
        SET syncStatus = 'SYNCED',
            remoteId = :remoteId
        WHERE sourceId = :sourceId
        """
    )
    suspend fun markSynced(sourceId: String, remoteId: String)

    @Query("DELETE FROM target_groups WHERE LOWER(TRIM(groupName)) = LOWER(TRIM(:groupName))")
    suspend fun deleteGroup(groupName: String)

    @Query("SELECT COUNT(*) FROM target_groups WHERE deletedAt IS NULL")
    fun getGroupCount(): Flow<Int>
}
