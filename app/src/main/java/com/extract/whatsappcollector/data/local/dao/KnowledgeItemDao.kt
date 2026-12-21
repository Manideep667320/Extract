package com.extract.whatsappcollector.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.extract.whatsappcollector.data.local.entity.KnowledgeItemEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface KnowledgeItemDao {

    @Query("SELECT * FROM knowledge_items ORDER BY updatedAt DESC")
    fun getAllItems(): Flow<List<KnowledgeItemEntity>>

    @Query("SELECT * FROM knowledge_items WHERE isSaved = 1 ORDER BY updatedAt DESC")
    fun getSavedItems(): Flow<List<KnowledgeItemEntity>>

    @Query("SELECT * FROM knowledge_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): KnowledgeItemEntity?

    @Query(
        """
        SELECT * FROM knowledge_items
        WHERE (LOWER(title) LIKE '%' || LOWER(:query) || '%'
           OR LOWER(summary) LIKE '%' || LOWER(:query) || '%'
           OR LOWER(COALESCE(organization, '')) LIKE '%' || LOWER(:query) || '%'
           OR LOWER(category) LIKE '%' || LOWER(:query) || '%')
        ORDER BY updatedAt DESC
        LIMIT 50
        """
    )
    suspend fun searchLocal(query: String): List<KnowledgeItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<KnowledgeItemEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: KnowledgeItemEntity)

    @Query("DELETE FROM knowledge_items WHERE isLocalFallback = 1 AND isSaved = 0")
    suspend fun clearLocalFallbacks()

    @Query("DELETE FROM knowledge_items WHERE isLocalFallback = 0 AND isSaved = 0")
    suspend fun clearNonSavedRemote()

    @Query("DELETE FROM knowledge_items WHERE isLocalFallback = 0 AND isSaved = 0 AND category = :category")
    suspend fun clearNonSavedRemoteByCategory(category: String)

    @Query("DELETE FROM knowledge_items")
    suspend fun clearAll()
}
