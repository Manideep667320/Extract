package com.extract.whatsappcollector.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.extract.whatsappcollector.data.local.entity.PendingDeletionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PendingDeletionDao {

    @Query("SELECT * FROM pending_deletions ORDER BY createdAt ASC, id ASC")
    suspend fun getAll(): List<PendingDeletionEntity>

    @Query("SELECT COUNT(*) FROM pending_deletions")
    fun getCount(): Flow<Int>

    @Insert
    suspend fun insert(deletion: PendingDeletionEntity): Long

    @Query("DELETE FROM pending_deletions WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM pending_deletions")
    suspend fun clearAll()
}
