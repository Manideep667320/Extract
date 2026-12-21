package com.extract.whatsappcollector.data.repository

import com.extract.whatsappcollector.auth.AuthTokenProvider
import com.extract.whatsappcollector.core.DispatcherProvider
import com.extract.whatsappcollector.data.local.SyncPreferences
import com.extract.whatsappcollector.data.local.dao.KnowledgeItemDao
import com.extract.whatsappcollector.data.local.dao.MessageDao
import com.extract.whatsappcollector.data.local.entity.KnowledgeItemEntity
import com.extract.whatsappcollector.data.remote.ExtractApiService
import com.extract.whatsappcollector.data.remote.FeedbackRequestDto
import com.extract.whatsappcollector.data.remote.KnowledgeDetailResponseDto
import com.extract.whatsappcollector.data.remote.KnowledgeSummaryDto
import com.extract.whatsappcollector.data.remote.SaveItemRequestDto
import com.extract.whatsappcollector.domain.model.KnowledgeItem
import com.extract.whatsappcollector.domain.model.KnowledgeProvenanceRef
import com.extract.whatsappcollector.domain.model.KnowledgeUpdateDiff
import com.extract.whatsappcollector.domain.model.MatchingMessageSnippet
import com.extract.whatsappcollector.domain.model.SearchCorpusResult
import com.extract.whatsappcollector.domain.repository.KnowledgeRepository
import com.extract.whatsappcollector.sync.DeadlineReminderScheduler
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant

class KnowledgeRepositoryImpl(
    private val apiService: ExtractApiService,
    private val knowledgeItemDao: KnowledgeItemDao,
    private val messageDao: MessageDao,
    private val authTokenProvider: AuthTokenProvider,
    private val syncPreferences: SyncPreferences,
    private val reminderScheduler: DeadlineReminderScheduler,
    private val dispatchers: DispatcherProvider
) : KnowledgeRepository {

    override fun observeFeed(category: String?, status: String?): Flow<List<KnowledgeItem>> {
        return knowledgeItemDao.getAllItems().map { entities ->
            val items = entities.map { it.toDomain() }
            val hasRemoteItems = items.any { !it.isLocalFallback }
            val visible = if (hasRemoteItems) items.filter { !it.isLocalFallback } else items
            visible.filter { item ->
                (category.isNullOrBlank() || category == "ALL" || item.category == category) &&
                    (status.isNullOrBlank() || status == "ALL" || item.status == status)
            }
        }
    }

    override fun observeSavedItems(): Flow<List<KnowledgeItem>> {
        return knowledgeItemDao.getSavedItems().map { entities ->
            entities.map { it.toDomain() }
        }
    }

    override suspend fun getCachedItem(itemId: String): KnowledgeItem? = withContext(dispatchers.io) {
        knowledgeItemDao.getById(itemId)?.toDomain()
    }

    override suspend fun refreshFeed(
        category: String?,
        status: String?,
        deadlineWithinDays: Int?
    ): Result<Int> = withContext(dispatchers.io) {
        if (!canQueryRemote()) {
            val count = refreshLocalPreviewsFromMessages()
            return@withContext Result.success(count)
        }
        return@withContext try {
            val resp = apiService.getKnowledgeFeed(
                limit = 50,
                category = category?.takeIf { it != "ALL" },
                status = status ?: "ACTIVE",
                deadlineWithinDays = deadlineWithinDays
            )
            if (!resp.isSuccessful) {
                refreshLocalPreviewsFromMessages()
                return@withContext Result.failure(IllegalStateException("Feed fetch HTTP ${resp.code()}"))
            }
            val dtos = resp.body()?.items.orEmpty()
            val mapped = dtos.map { dto ->
                val existing = knowledgeItemDao.getById(dto.id)?.toDomain()
                dto.toDomain(
                    existingProvenance = existing?.provenance.orEmpty(),
                    existingHistory = existing?.updateHistory.orEmpty()
                )
            }
            if (deadlineWithinDays == null) {
                val normalizedCategory = category?.takeIf { it != "ALL" && it.isNotBlank() }
                if (normalizedCategory != null) {
                    knowledgeItemDao.clearNonSavedRemoteByCategory(normalizedCategory)
                } else {
                    knowledgeItemDao.clearNonSavedRemote()
                }
            }
            knowledgeItemDao.upsertAll(mapped.map { KnowledgeItemEntity.fromDomain(it) })
            Result.success(mapped.size)
        } catch (e: Exception) {
            refreshLocalPreviewsFromMessages()
            Result.failure(e)
        }
    }

    override suspend fun refreshSaved(): Result<Int> = withContext(dispatchers.io) {
        if (!canQueryRemote()) {
            return@withContext Result.success(0)
        }
        return@withContext try {
            val resp = apiService.getSavedItems(limit = 50)
            if (!resp.isSuccessful) {
                return@withContext Result.failure(IllegalStateException("Saved fetch HTTP ${resp.code()}"))
            }
            val items = resp.body()?.items.orEmpty().map { entry ->
                val existing = knowledgeItemDao.getById(entry.knowledgeItemId)?.toDomain()
                entry.item.toDomain(
                    existingProvenance = existing?.provenance.orEmpty(),
                    existingHistory = existing?.updateHistory.orEmpty()
                ).copy(
                    isSaved = true,
                    savedNotes = entry.notes,
                    reminderAt = parseIsoMillis(entry.reminderAt)
                )
            }
            knowledgeItemDao.upsertAll(items.map { KnowledgeItemEntity.fromDomain(it) })
            Result.success(items.size)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun search(
        query: String,
        category: String?,
        status: String?,
        sourceId: String?,
        deadlineWithinDays: Int?,
        includeMessages: Boolean
    ): SearchCorpusResult = withContext(dispatchers.io) {
        val trimmedQuery = query.trim()
        var remoteSucceededEmpty = false
        if (canQueryRemote()) {
            try {
                val resp = apiService.searchKnowledge(
                    query = trimmedQuery.takeIf { it.isNotBlank() },
                    category = category?.takeIf { it != "ALL" },
                    status = status?.takeIf { it != "ALL" },
                    sourceId = sourceId,
                    deadlineWithinDays = deadlineWithinDays,
                    includeMessages = includeMessages
                )
                if (resp.isSuccessful && resp.body() != null) {
                    val body = resp.body()!!
                    val mappedItems = body.items.map { dto ->
                        val existing = knowledgeItemDao.getById(dto.id)?.toDomain()
                        dto.toDomain(
                            existingProvenance = existing?.provenance.orEmpty(),
                            existingHistory = existing?.updateHistory.orEmpty()
                        )
                    }
                    if (mappedItems.isNotEmpty()) {
                        knowledgeItemDao.upsertAll(mappedItems.map { KnowledgeItemEntity.fromDomain(it) })
                    }
                    val snippets = body.matchingMessages.map { s ->
                        MatchingMessageSnippet(
                            messageId = s.messageId,
                            sourceId = s.sourceId,
                            sourceName = s.sourceName,
                            senderName = s.senderName,
                            messageText = s.messageText,
                            messageTimestamp = parseIsoMillis(s.messageTimestamp) ?: 0L
                        )
                    }
                    if (mappedItems.isNotEmpty() || snippets.isNotEmpty()) {
                        return@withContext SearchCorpusResult(
                            items = mappedItems,
                            matchingMessages = snippets,
                            isOfflineFallback = false
                        )
                    }
                    // Remote has zero records for this query (e.g., pending local sync/extraction);
                    // check local corpus before showing empty results.
                    remoteSucceededEmpty = true
                }
            } catch (_: Exception) {
                // Fall back seamlessly to local Room search
            }
        }

        refreshLocalPreviewsFromMessages()
        val allCached = knowledgeItemDao.getAllItems().first().map { it.toDomain() }
        val hasRemoteCached = allCached.any { !it.isLocalFallback }
        val visiblePool = if (hasRemoteCached) {
            allCached.filter { !it.isLocalFallback }
        } else {
            allCached
        }

        val tokens = trimmedQuery.split(Regex("\\s+")).filter { it.isNotBlank() }
        val nowMillis = System.currentTimeMillis()
        val deadlineUpperMillis = deadlineWithinDays?.let { nowMillis + it.toLong() * 86_400_000L }

        val cachedMatches = visiblePool.filter { item ->
            val catOk = category.isNullOrBlank() || category == "ALL" || item.category == category
            val statusOk = status.isNullOrBlank() || status == "ALL" || item.status == status
            val dueOk = deadlineUpperMillis == null || (
                item.deadlineAt != null && item.deadlineAt in nowMillis..deadlineUpperMillis
                )
            val queryOk = tokens.isEmpty() || tokens.all { token -> itemMatchesToken(item, token) }
            catOk && statusOk && dueOk && queryOk
        }

        val msgSnippets = if (includeMessages && tokens.isNotEmpty()) {
            messageDao.getAllMessages().first()
                .filter { msg ->
                    tokens.all { token ->
                        msg.messageText.contains(token, ignoreCase = true) ||
                            msg.groupName.contains(token, ignoreCase = true) ||
                            msg.senderName.contains(token, ignoreCase = true)
                    }
                }
                .take(15)
                .map { m ->
                    MatchingMessageSnippet(
                        messageId = m.clientMessageId,
                        sourceId = m.sourceId,
                        sourceName = m.groupName,
                        senderName = m.senderName,
                        messageText = m.messageText.take(260),
                        messageTimestamp = m.timestamp
                    )
                }
        } else {
            emptyList()
        }

        SearchCorpusResult(
            items = cachedMatches,
            matchingMessages = msgSnippets,
            isOfflineFallback = !remoteSucceededEmpty
        )
    }

    private fun itemMatchesToken(item: KnowledgeItem, token: String): Boolean {
        return item.title.contains(token, ignoreCase = true) ||
            item.summary.contains(token, ignoreCase = true) ||
            (item.organization?.contains(token, ignoreCase = true) == true) ||
            (item.location?.contains(token, ignoreCase = true) == true) ||
            (item.subcategory?.contains(token, ignoreCase = true) == true) ||
            item.category.contains(token, ignoreCase = true) ||
            (item.url?.contains(token, ignoreCase = true) == true) ||
            item.sourceNames.any { it.contains(token, ignoreCase = true) } ||
            item.categoryAttributes.values.any { it.contains(token, ignoreCase = true) }
    }

    override suspend fun getDetail(itemId: String): Result<KnowledgeItem> = withContext(dispatchers.io) {
        val cached = knowledgeItemDao.getById(itemId)?.toDomain()
        if (itemId.startsWith("local_") || !canQueryRemote()) {
            return@withContext if (cached != null) {
                Result.success(cached)
            } else {
                Result.failure(NoSuchElementException("Item not found locally"))
            }
        }
        return@withContext try {
            val resp = apiService.getKnowledgeDetail(itemId)
            if (!resp.isSuccessful || resp.body() == null) {
                if (cached != null) Result.success(cached)
                else Result.failure(IllegalStateException("Detail HTTP ${resp.code()}"))
            } else {
                val item = resp.body()!!.toDomain()
                knowledgeItemDao.upsert(KnowledgeItemEntity.fromDomain(item))
                Result.success(item)
            }
        } catch (e: Exception) {
            if (cached != null) Result.success(cached) else Result.failure(e)
        }
    }

    override suspend fun setSaved(
        item: KnowledgeItem,
        saved: Boolean,
        notes: String?,
        reminderAt: Long?
    ): Result<KnowledgeItem> = withContext(dispatchers.io) {
        val updatedLocal = item.copy(
            isSaved = saved,
            savedNotes = if (saved) notes else null,
            reminderAt = if (saved) reminderAt else null,
            updatedAt = System.currentTimeMillis()
        )
        knowledgeItemDao.upsert(KnowledgeItemEntity.fromDomain(updatedLocal))

        if (saved && reminderAt != null && reminderAt > System.currentTimeMillis()) {
            reminderScheduler.scheduleReminder(
                itemId = item.id,
                title = item.title,
                organization = item.organization,
                triggerAtMillis = reminderAt
            )
        } else {
            reminderScheduler.cancelReminder(item.id)
        }

        if (!item.isLocalFallback && canQueryRemote()) {
            try {
                val resp = if (saved) {
                    val isoReminder = reminderAt?.let { Instant.ofEpochMilli(it).toString() }
                    apiService.saveKnowledgeItem(
                        item.id,
                        SaveItemRequestDto(notes = notes, reminderAt = isoReminder)
                    )
                } else {
                    apiService.removeSavedItem(item.id)
                }
                if (!resp.isSuccessful) {
                    revertLocalBookmark(item)
                    return@withContext Result.failure(
                        IllegalStateException("Save sync HTTP ${resp.code()}")
                    )
                }
            } catch (e: Exception) {
                revertLocalBookmark(item)
                return@withContext Result.failure(e)
            }
        }

        Result.success(updatedLocal)
    }

    private suspend fun revertLocalBookmark(original: KnowledgeItem) {
        knowledgeItemDao.upsert(KnowledgeItemEntity.fromDomain(original))
        val prevReminder = original.reminderAt
        if (original.isSaved && prevReminder != null && prevReminder > System.currentTimeMillis()) {
            reminderScheduler.scheduleReminder(
                itemId = original.id,
                title = original.title,
                organization = original.organization,
                triggerAtMillis = prevReminder
            )
        } else {
            reminderScheduler.cancelReminder(original.id)
        }
    }

    override suspend fun submitFeedback(
        itemId: String,
        feedbackType: String,
        details: Map<String, String>
    ): Result<Unit> = withContext(dispatchers.io) {
        val existing = knowledgeItemDao.getById(itemId)?.toDomain()
        if (feedbackType == "EXPIRED" && existing != null) {
            knowledgeItemDao.upsert(
                KnowledgeItemEntity.fromDomain(existing.copy(status = "EXPIRED", updatedAt = System.currentTimeMillis()))
            )
        }

        if (!itemId.startsWith("local_") && canQueryRemote()) {
            return@withContext try {
                val jsonDetails = buildJsonObject {
                    details.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
                }
                val resp = apiService.submitFeedback(
                    itemId,
                    FeedbackRequestDto(feedbackType = feedbackType, details = jsonDetails)
                )
                if (resp.isSuccessful) Result.success(Unit)
                else Result.failure(IllegalStateException("Feedback HTTP ${resp.code()}"))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
        Result.success(Unit)
    }

    override suspend fun refreshLocalPreviewsFromMessages(): Int = withContext(dispatchers.io) {
        val msgs = messageDao.getAllMessages().first()
        val existingSaved = knowledgeItemDao.getSavedItems().first()
            .associate { it.id to it.toDomain() }
        val previews = LocalRulePreviewExtractor.extractFromMessages(msgs, existingSaved)
        val nonSavedIdsToRemove = knowledgeItemDao.getAllItems().first()
            .filter { it.isLocalFallback && !it.isSaved }
        if (nonSavedIdsToRemove.isNotEmpty()) {
            knowledgeItemDao.clearLocalFallbacks()
        }
        val toInsert = previews.map { item ->
            val savedPreserved = existingSaved[item.id]
            KnowledgeItemEntity.fromDomain(
                if (savedPreserved != null) {
                    item.copy(
                        isSaved = true,
                        savedNotes = savedPreserved.savedNotes,
                        reminderAt = savedPreserved.reminderAt
                    )
                } else {
                    item
                }
            )
        }
        if (toInsert.isNotEmpty()) {
            knowledgeItemDao.upsertAll(toInsert)
        }
        toInsert.size
    }

    private suspend fun canQueryRemote(): Boolean {
        if (!syncPreferences.current().cloudSyncEnabled) return false
        return !authTokenProvider.getFreshIdToken(false).isNullOrBlank()
    }

    private fun parseAttributes(obj: JsonObject): Map<String, String> {
        val out = linkedMapOf<String, String>()
        obj.forEach { (k, v) ->
            when (v) {
                is JsonPrimitive -> v.contentOrNull?.takeIf { it.isNotBlank() && it != "UNKNOWN" }?.let { out[k] = it }
                is JsonArray -> {
                    val joined = v.mapNotNull { it.jsonPrimitive.contentOrNull }.joinToString(", ")
                    if (joined.isNotBlank()) out[k] = joined
                }
                else -> Unit
            }
        }
        return out
    }

    private fun KnowledgeSummaryDto.toDomain(
        existingProvenance: List<KnowledgeProvenanceRef> = emptyList(),
        existingHistory: List<KnowledgeUpdateDiff> = emptyList()
    ): KnowledgeItem = KnowledgeItem(
        id = id,
        category = category,
        subcategory = subcategory,
        title = title,
        summary = summary,
        organization = organization,
        location = location,
        deadlineAt = parseIsoMillis(deadlineAt),
        url = url,
        status = status,
        validationQuality = validationQuality,
        categoryAttributes = parseAttributes(categoryAttributes),
        unknownFields = unknownFields,
        extractionVersion = extractionVersion,
        sourceCount = sourceCount,
        sourceNames = sourceNames,
        isSaved = isSaved,
        savedNotes = savedNotes,
        reminderAt = parseIsoMillis(reminderAt),
        createdAt = parseIsoMillis(createdAt) ?: System.currentTimeMillis(),
        updatedAt = parseIsoMillis(updatedAt) ?: System.currentTimeMillis(),
        isLocalFallback = false,
        provenance = existingProvenance,
        updateHistory = existingHistory
    )

    private fun KnowledgeDetailResponseDto.toDomain(): KnowledgeItem {
        val provs = sources.map { s ->
            KnowledgeProvenanceRef(
                messageId = s.messageId,
                sourceId = s.sourceId,
                sourceName = s.sourceName,
                senderName = s.senderName,
                messageText = s.messageText,
                sourceType = s.sourceType,
                contributionType = s.contributionType,
                messageTimestamp = parseIsoMillis(s.messageTimestamp) ?: 0L
            )
        }
        val diffs = updateHistory.mapNotNull { obj ->
            val field = obj["field"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            KnowledgeUpdateDiff(
                changedAt = obj["changed_at"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                field = field,
                oldValue = obj["old_value"]?.jsonPrimitive?.contentOrNull,
                newValue = obj["new_value"]?.jsonPrimitive?.contentOrNull,
                actor = obj["actor"]?.jsonPrimitive?.contentOrNull
            )
        }
        return KnowledgeItem(
            id = id,
            category = category,
            subcategory = subcategory,
            title = title,
            summary = summary,
            organization = organization,
            location = location,
            deadlineAt = parseIsoMillis(deadlineAt),
            url = url,
            status = status,
            validationQuality = validationQuality,
            categoryAttributes = parseAttributes(categoryAttributes),
            unknownFields = unknownFields,
            extractionVersion = extractionVersion,
            sourceCount = sourceCount,
            sourceNames = sourceNames,
            isSaved = isSaved,
            savedNotes = savedNotes,
            reminderAt = parseIsoMillis(reminderAt),
            createdAt = parseIsoMillis(createdAt) ?: System.currentTimeMillis(),
            updatedAt = parseIsoMillis(updatedAt) ?: System.currentTimeMillis(),
            isLocalFallback = false,
            provenance = provs,
            updateHistory = diffs
        )
    }

    private fun parseIsoMillis(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        return runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
    }
}
