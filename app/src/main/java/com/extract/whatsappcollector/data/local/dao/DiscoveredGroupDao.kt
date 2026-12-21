package com.extract.whatsappcollector.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.extract.whatsappcollector.data.local.entity.DiscoveredGroupEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DiscoveredGroupDao {

    @Query("SELECT * FROM discovered_groups ORDER BY lastSeenTimestamp DESC")
    fun getAllDiscoveredGroups(): Flow<List<DiscoveredGroupEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(group: DiscoveredGroupEntity)

    @Query("DELETE FROM discovered_groups")
    suspend fun clearAll()
}
