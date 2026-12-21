package com.extract.whatsappcollector.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class RegisterDeviceRequestDto(
    @SerialName("client_device_id") val clientDeviceId: String,
    @SerialName("device_name") val deviceName: String? = null,
    @SerialName("os_version") val osVersion: String? = null,
    @SerialName("app_version") val appVersion: String? = null,
    @SerialName("fcm_token") val fcmToken: String? = null
)

@Serializable
data class DeviceResponseDto(
    val id: String,
    @SerialName("client_device_id") val clientDeviceId: String,
    @SerialName("device_name") val deviceName: String? = null,
    @SerialName("os_version") val osVersion: String? = null,
    @SerialName("app_version") val appVersion: String? = null,
    @SerialName("is_revoked") val isRevoked: Boolean,
    @SerialName("last_seen_at") val lastSeenAt: String
)

@Serializable
data class SourceSyncItemDto(
    @SerialName("client_source_id") val clientSourceId: String,
    val platform: String = "WHATSAPP",
    @SerialName("display_name") val displayName: String,
    @SerialName("is_monitored") val isMonitored: Boolean = true,
    @SerialName("notification_capture_allowed") val notificationCaptureAllowed: Boolean = true,
    @SerialName("import_allowed") val importAllowed: Boolean = true,
    @SerialName("llm_processing_allowed") val llmProcessingAllowed: Boolean = false,
    @SerialName("consent_version") val consentVersion: String = "v1",
    @SerialName("deleted_at") val deletedAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null
)

@Serializable
data class SourceSyncRequestDto(
    val sources: List<SourceSyncItemDto>
)

@Serializable
data class SourceResponseDto(
    @SerialName("remote_id") val remoteId: String,
    @SerialName("client_source_id") val clientSourceId: String,
    val platform: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("normalized_name") val normalizedName: String,
    @SerialName("is_monitored") val isMonitored: Boolean,
    @SerialName("notification_capture_allowed") val notificationCaptureAllowed: Boolean,
    @SerialName("import_allowed") val importAllowed: Boolean,
    @SerialName("llm_processing_allowed") val llmProcessingAllowed: Boolean,
    @SerialName("deleted_at") val deletedAt: String? = null,
    @SerialName("updated_at") val updatedAt: String
)

@Serializable
data class SourceSyncResponseDto(
    val sources: List<SourceResponseDto>
)

@Serializable
data class BatchMessageItemDto(
    @SerialName("client_message_id") val clientMessageId: String,
    @SerialName("client_source_id") val clientSourceId: String,
    @SerialName("sender_name") val senderName: String,
    @SerialName("message_text") val messageText: String,
    @SerialName("normalized_text") val normalizedText: String,
    @SerialName("source_type") val sourceType: String,
    @SerialName("source_package") val sourcePackage: String? = null,
    @SerialName("is_low_importance_channel") val isLowImportanceChannel: Boolean = false,
    @SerialName("message_timestamp") val messageTimestamp: String,
    @SerialName("captured_at") val capturedAt: String,
    @SerialName("client_fingerprint") val clientFingerprint: String
)

@Serializable
data class BatchUploadRequestDto(
    @SerialName("batch_id") val batchId: String,
    val items: List<BatchMessageItemDto>
)

@Serializable
data class BatchItemResultDto(
    @SerialName("client_message_id") val clientMessageId: String? = null,
    val status: String,
    @SerialName("remote_id") val remoteId: String? = null,
    @SerialName("error_code") val errorCode: String? = null
)

@Serializable
data class BatchUploadResponseDto(
    @SerialName("batch_id") val batchId: String,
    @SerialName("server_time") val serverTime: String,
    val results: List<BatchItemResultDto>
)

@Serializable
data class MessageDeletionRequestDto(
    @SerialName("message_ids") val messageIds: List<String> = emptyList(),
    @SerialName("source_wipes") val sourceWipes: List<String> = emptyList(),
    @SerialName("wipe_all_before") val wipeAllBefore: String? = null
)

@Serializable
data class MessageDeletionItemResultDto(
    @SerialName("client_message_id") val clientMessageId: String,
    val status: String
)

@Serializable
data class MessageDeletionResponseDto(
    val results: List<MessageDeletionItemResultDto> = emptyList(),
    @SerialName("deleted_count") val deletedCount: Int,
    @SerialName("provenance_recompute_queued") val provenanceRecomputeQueued: Boolean
)

@Serializable
data class KnowledgeSummaryDto(
    val id: String,
    val category: String,
    val subcategory: String? = null,
    val title: String,
    val summary: String,
    val organization: String? = null,
    val location: String? = null,
    @SerialName("deadline_at") val deadlineAt: String? = null,
    val url: String? = null,
    val status: String = "ACTIVE",
    @SerialName("validation_quality") val validationQuality: String = "PARTIAL",
    @SerialName("category_attributes") val categoryAttributes: JsonObject = JsonObject(emptyMap()),
    @SerialName("unknown_fields") val unknownFields: List<String> = emptyList(),
    @SerialName("extraction_version") val extractionVersion: String = "rules-v1",
    @SerialName("source_count") val sourceCount: Int = 0,
    @SerialName("source_names") val sourceNames: List<String> = emptyList(),
    @SerialName("is_saved") val isSaved: Boolean = false,
    @SerialName("saved_notes") val savedNotes: String? = null,
    @SerialName("reminder_at") val reminderAt: String? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String
)

@Serializable
data class KnowledgeFeedResponseDto(
    val items: List<KnowledgeSummaryDto> = emptyList(),
    @SerialName("next_cursor") val nextCursor: String? = null
)

@Serializable
data class ProvenanceRefDto(
    @SerialName("message_id") val messageId: String,
    @SerialName("source_id") val sourceId: String,
    @SerialName("source_name") val sourceName: String,
    @SerialName("sender_name") val senderName: String,
    @SerialName("message_text") val messageText: String,
    @SerialName("source_type") val sourceType: String,
    @SerialName("contribution_type") val contributionType: String,
    @SerialName("message_timestamp") val messageTimestamp: String
)

@Serializable
data class KnowledgeDetailResponseDto(
    val id: String,
    val category: String,
    val subcategory: String? = null,
    val title: String,
    val summary: String,
    val organization: String? = null,
    val location: String? = null,
    @SerialName("deadline_at") val deadlineAt: String? = null,
    val url: String? = null,
    val status: String = "ACTIVE",
    @SerialName("validation_quality") val validationQuality: String = "PARTIAL",
    @SerialName("category_attributes") val categoryAttributes: JsonObject = JsonObject(emptyMap()),
    @SerialName("unknown_fields") val unknownFields: List<String> = emptyList(),
    @SerialName("extraction_version") val extractionVersion: String = "rules-v1",
    @SerialName("source_count") val sourceCount: Int = 0,
    @SerialName("source_names") val sourceNames: List<String> = emptyList(),
    @SerialName("is_saved") val isSaved: Boolean = false,
    @SerialName("saved_notes") val savedNotes: String? = null,
    @SerialName("reminder_at") val reminderAt: String? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("update_history") val updateHistory: List<JsonObject> = emptyList(),
    val sources: List<ProvenanceRefDto> = emptyList()
)

@Serializable
data class MatchingMessageSnippetDto(
    @SerialName("message_id") val messageId: String,
    @SerialName("source_id") val sourceId: String,
    @SerialName("source_name") val sourceName: String,
    @SerialName("sender_name") val senderName: String,
    @SerialName("message_text") val messageText: String,
    @SerialName("message_timestamp") val messageTimestamp: String
)

@Serializable
data class KnowledgeSearchResponseDto(
    val items: List<KnowledgeSummaryDto> = emptyList(),
    @SerialName("matching_messages") val matchingMessages: List<MatchingMessageSnippetDto> = emptyList(),
    @SerialName("next_cursor") val nextCursor: String? = null
)

@Serializable
data class SaveItemRequestDto(
    val notes: String? = null,
    @SerialName("reminder_at") val reminderAt: String? = null
)

@Serializable
data class SavedItemResponseDto(
    @SerialName("knowledge_item_id") val knowledgeItemId: String,
    val notes: String? = null,
    @SerialName("reminder_at") val reminderAt: String? = null,
    @SerialName("saved_at") val savedAt: String,
    val item: KnowledgeSummaryDto
)

@Serializable
data class SavedListResponseDto(
    val items: List<SavedItemResponseDto> = emptyList(),
    @SerialName("next_cursor") val nextCursor: String? = null
)

@Serializable
data class FeedbackRequestDto(
    @SerialName("feedback_type") val feedbackType: String,
    val details: JsonObject = JsonObject(emptyMap())
)

@Serializable
data class FeedbackEntryResponseDto(
    val id: String,
    @SerialName("feedback_type") val feedbackType: String,
    @SerialName("created_at") val createdAt: String
)
