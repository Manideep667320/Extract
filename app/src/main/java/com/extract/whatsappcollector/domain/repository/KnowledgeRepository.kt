package com.extract.whatsappcollector.domain.repository

import com.extract.whatsappcollector.domain.model.KnowledgeItem
import com.extract.whatsappcollector.domain.model.SearchCorpusResult
import kotlinx.coroutines.flow.Flow

interface KnowledgeRepository {
    fun observeFeed(category: String? = null, status: String? = "ACTIVE"): Flow<List<KnowledgeItem>>
    fun observeSavedItems(): Flow<List<KnowledgeItem>>
    suspend fun getCachedItem(itemId: String): KnowledgeItem?
    suspend fun refreshFeed(
        category: String? = null,
        status: String? = "ACTIVE",
        deadlineWithinDays: Int? = null
    ): Result<Int>
    suspend fun refreshSaved(): Result<Int>
    suspend fun search(
        query: String,
        category: String? = null,
        status: String? = null,
        sourceId: String? = null,
        deadlineWithinDays: Int? = null,
        includeMessages: Boolean = true
    ): SearchCorpusResult
    suspend fun getDetail(itemId: String): Result<KnowledgeItem>
    suspend fun setSaved(
        item: KnowledgeItem,
        saved: Boolean,
        notes: String? = null,
        reminderAt: Long? = null
    ): Result<KnowledgeItem>
    suspend fun submitFeedback(
        itemId: String,
        feedbackType: String,
        details: Map<String, String> = emptyMap()
    ): Result<Unit>
    suspend fun refreshLocalPreviewsFromMessages(): Int
}
