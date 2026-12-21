package com.extract.whatsappcollector.domain.model

data class KnowledgeProvenanceRef(
    val messageId: String,
    val sourceId: String,
    val sourceName: String,
    val senderName: String,
    val messageText: String,
    val sourceType: String,
    val contributionType: String,
    val messageTimestamp: Long
)

data class KnowledgeUpdateDiff(
    val changedAt: String,
    val field: String,
    val oldValue: String?,
    val newValue: String?,
    val actor: String? = null
)

data class KnowledgeItem(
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
    val categoryAttributes: Map<String, String> = emptyMap(),
    val unknownFields: List<String> = emptyList(),
    val extractionVersion: String = "rules-v1",
    val sourceCount: Int = 0,
    val sourceNames: List<String> = emptyList(),
    val isSaved: Boolean = false,
    val savedNotes: String? = null,
    val reminderAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val isLocalFallback: Boolean = false,
    val provenance: List<KnowledgeProvenanceRef> = emptyList(),
    val updateHistory: List<KnowledgeUpdateDiff> = emptyList()
)

data class MatchingMessageSnippet(
    val messageId: String,
    val sourceId: String,
    val sourceName: String,
    val senderName: String,
    val messageText: String,
    val messageTimestamp: Long
)

data class SearchCorpusResult(
    val items: List<KnowledgeItem>,
    val matchingMessages: List<MatchingMessageSnippet> = emptyList(),
    val isOfflineFallback: Boolean = false
)
