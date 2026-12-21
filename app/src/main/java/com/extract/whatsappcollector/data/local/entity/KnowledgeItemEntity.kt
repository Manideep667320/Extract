package com.extract.whatsappcollector.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.extract.whatsappcollector.domain.model.KnowledgeItem
import com.extract.whatsappcollector.domain.model.KnowledgeProvenanceRef
import com.extract.whatsappcollector.domain.model.KnowledgeUpdateDiff
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class CachedProvenanceDto(
    val messageId: String,
    val sourceId: String,
    val sourceName: String,
    val senderName: String,
    val messageText: String,
    val sourceType: String,
    val contributionType: String,
    val messageTimestamp: Long
)

@Serializable
data class CachedUpdateDiffDto(
    val changedAt: String,
    val field: String,
    val oldValue: String? = null,
    val newValue: String? = null,
    val actor: String? = null
)

@Entity(
    tableName = "knowledge_items",
    indices = [
        Index(value = ["category"]),
        Index(value = ["status"]),
        Index(value = ["isSaved"]),
        Index(value = ["updatedAt"])
    ]
)
data class KnowledgeItemEntity(
    @PrimaryKey
    val id: String,
    val category: String,
    val subcategory: String? = null,
    val title: String,
    val summary: String,
    val organization: String? = null,
    val location: String? = null,
    val deadlineAt: Long? = null,
    val url: String? = null,
    val status: String = "ACTIVE",
    val validationQuality: String = "PARTIAL",
    val categoryAttributesJson: String = "{}",
    val unknownFieldsJson: String = "[]",
    val extractionVersion: String = "rules-v1",
    val sourceCount: Int = 0,
    val sourceNamesJson: String = "[]",
    val isSaved: Boolean = false,
    val savedNotes: String? = null,
    val reminderAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val isLocalFallback: Boolean = false,
    val provenanceJson: String = "[]",
    val updateHistoryJson: String = "[]"
) {
    fun toDomain(json: Json = DEFAULT_JSON): KnowledgeItem {
        val attrs = runCatching { json.decodeFromString<Map<String, String>>(categoryAttributesJson) }.getOrDefault(emptyMap())
        val unknowns = runCatching { json.decodeFromString<List<String>>(unknownFieldsJson) }.getOrDefault(emptyList())
        val srcNames = runCatching { json.decodeFromString<List<String>>(sourceNamesJson) }.getOrDefault(emptyList())
        val provs = runCatching {
            json.decodeFromString<List<CachedProvenanceDto>>(provenanceJson).map {
                KnowledgeProvenanceRef(
                    messageId = it.messageId,
                    sourceId = it.sourceId,
                    sourceName = it.sourceName,
                    senderName = it.senderName,
                    messageText = it.messageText,
                    sourceType = it.sourceType,
                    contributionType = it.contributionType,
                    messageTimestamp = it.messageTimestamp
                )
            }
        }.getOrDefault(emptyList())
        val history = runCatching {
            json.decodeFromString<List<CachedUpdateDiffDto>>(updateHistoryJson).map {
                KnowledgeUpdateDiff(
                    changedAt = it.changedAt,
                    field = it.field,
                    oldValue = it.oldValue,
                    newValue = it.newValue,
                    actor = it.actor
                )
            }
        }.getOrDefault(emptyList())

        return KnowledgeItem(
            id = id,
            category = category,
            subcategory = subcategory,
            title = title,
            summary = summary,
            organization = organization,
            location = location,
            deadlineAt = deadlineAt,
            url = url,
            status = status,
            validationQuality = validationQuality,
            categoryAttributes = attrs,
            unknownFields = unknowns,
            extractionVersion = extractionVersion,
            sourceCount = sourceCount,
            sourceNames = srcNames,
            isSaved = isSaved,
            savedNotes = savedNotes,
            reminderAt = reminderAt,
            createdAt = createdAt,
            updatedAt = updatedAt,
            isLocalFallback = isLocalFallback,
            provenance = provs,
            updateHistory = history
        )
    }

    companion object {
        private val DEFAULT_JSON = Json { ignoreUnknownKeys = true }

        fun fromDomain(item: KnowledgeItem, json: Json = DEFAULT_JSON): KnowledgeItemEntity {
            val provDtos = item.provenance.map {
                CachedProvenanceDto(
                    messageId = it.messageId,
                    sourceId = it.sourceId,
                    sourceName = it.sourceName,
                    senderName = it.senderName,
                    messageText = it.messageText,
                    sourceType = it.sourceType,
                    contributionType = it.contributionType,
                    messageTimestamp = it.messageTimestamp
                )
            }
            val historyDtos = item.updateHistory.map {
                CachedUpdateDiffDto(
                    changedAt = it.changedAt,
                    field = it.field,
                    oldValue = it.oldValue,
                    newValue = it.newValue,
                    actor = it.actor
                )
            }
            return KnowledgeItemEntity(
                id = item.id,
                category = item.category,
                subcategory = item.subcategory,
                title = item.title,
                summary = item.summary,
                organization = item.organization,
                location = item.location,
                deadlineAt = item.deadlineAt,
                url = item.url,
                status = item.status,
                validationQuality = item.validationQuality,
                categoryAttributesJson = json.encodeToString(item.categoryAttributes),
                unknownFieldsJson = json.encodeToString(item.unknownFields),
                extractionVersion = item.extractionVersion,
                sourceCount = item.sourceCount,
                sourceNamesJson = json.encodeToString(item.sourceNames),
                isSaved = item.isSaved,
                savedNotes = item.savedNotes,
                reminderAt = item.reminderAt,
                createdAt = item.createdAt,
                updatedAt = item.updatedAt,
                isLocalFallback = item.isLocalFallback,
                provenanceJson = json.encodeToString(provDtos),
                updateHistoryJson = json.encodeToString(historyDtos)
            )
        }
    }
}
