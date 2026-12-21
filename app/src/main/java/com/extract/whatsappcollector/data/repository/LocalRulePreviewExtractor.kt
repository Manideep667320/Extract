package com.extract.whatsappcollector.data.repository

import com.extract.whatsappcollector.data.local.entity.MessageEntity
import com.extract.whatsappcollector.domain.model.KnowledgeItem
import com.extract.whatsappcollector.domain.model.KnowledgeProvenanceRef

/**
 * Lightweight on-device fallback extractor so offline / pre-sync users still see
 * opportunity candidates extracted from local Room messages rather than an empty feed.
 */
object LocalRulePreviewExtractor {

    private val urlRegex = Regex("""https?://[^\s<>"'\])]+""", RegexOption.IGNORE_CASE)
    private val stipendRegex = Regex(
        """(?:₹|rs\.?|inr|\$)\s*\d[\d,]*(?:\.\d+)?(?:\s*(?:k|lpa|/month|/mo|per month))?""",
        RegexOption.IGNORE_CASE
    )

    private val jobKeywords = listOf(
        "intern", "internship", "hiring", "opening", "software engineer", "sde",
        "developer", "job", "placement", "referral", "fresher", "stipend", "lpa"
    )
    private val eventKeywords = listOf(
        "hackathon", "makeathon", "ideathon", "workshop", "conference", "summit", "competition", "bootcamp"
    )
    private val scholarshipKeywords = listOf(
        "scholarship", "fellowship", "grant", "mentorship program"
    )
    private val learningKeywords = listOf(
        "course", "tutorial", "roadmap", "github.com", "documentation", "playlist", "open-source"
    )

    fun extractFromMessages(
        messages: List<MessageEntity>,
        existingSavedMap: Map<String, KnowledgeItem> = emptyMap()
    ): List<KnowledgeItem> {
        return messages.mapNotNull { msg ->
            if (msg.deletedAt != null) return@mapNotNull null
            val text = msg.messageText.trim()
            if (text.length < 15) return@mapNotNull null
            val lowered = text.lowercase()

            val category = when {
                lowered.contains("referral") -> "REFERRAL_PLACEMENT"
                jobKeywords.any { lowered.contains(it) } -> "JOB_INTERNSHIP"
                eventKeywords.any { lowered.contains(it) } -> "HACKATHON_EVENT"
                scholarshipKeywords.any { lowered.contains(it) } -> "SCHOLARSHIP_PROGRAM"
                learningKeywords.any { lowered.contains(it) } -> "LEARNING_RESOURCE"
                else -> null
            } ?: return@mapNotNull null

            val url = urlRegex.find(text)?.value?.trimEnd('.', ',', ';', ')', '!')
            val stipend = stipendRegex.find(text)?.value?.trim()
            val hasActionCue = listOf("apply", "register", "deadline", "last date", "closes", "stipend", "open")
                .any { lowered.contains(it) }

            if (url == null && !hasActionCue) return@mapNotNull null

            val itemId = "local_${msg.clientMessageId}"
            val preserved = existingSavedMap[itemId]
            val firstLine = text.lineSequence().firstOrNull()?.trim().orEmpty().ifBlank { text }
            val title = firstLine.take(120)

            val attrs = buildMap {
                if (stipend != null) put("compensation", stipend)
                if (lowered.contains("remote")) put("location", "Remote")
                if (lowered.contains("final year") || lowered.contains("final-year")) {
                    put("eligibility", "Final-year students")
                }
            }

            KnowledgeItem(
                id = itemId,
                category = category,
                subcategory = null,
                title = title,
                summary = text.take(400),
                organization = null,
                location = attrs["location"],
                deadlineAt = null,
                url = url,
                status = "ACTIVE",
                validationQuality = "PARTIAL",
                categoryAttributes = attrs,
                unknownFields = listOf("deadline", "organization"),
                extractionVersion = "local-rules-preview",
                sourceCount = 1,
                sourceNames = listOf(msg.groupName),
                isSaved = preserved?.isSaved ?: false,
                savedNotes = preserved?.savedNotes,
                reminderAt = preserved?.reminderAt,
                createdAt = msg.capturedAt,
                updatedAt = msg.timestamp,
                isLocalFallback = true,
                provenance = listOf(
                    KnowledgeProvenanceRef(
                        messageId = msg.clientMessageId,
                        sourceId = msg.sourceId,
                        sourceName = msg.groupName,
                        senderName = msg.senderName,
                        messageText = msg.messageText,
                        sourceType = msg.source,
                        contributionType = "PRIMARY",
                        messageTimestamp = msg.timestamp
                    )
                )
            )
        }
    }
}
