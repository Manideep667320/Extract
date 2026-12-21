package com.extract.whatsappcollector.service.parser

import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat

object WhatsAppParser {

    private val BIDI_MARKERS_REGEX = Regex("[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]")
    private val UNREAD_SUFFIX_REGEX = Regex("\\s*\\(\\d+\\s+(?:unread\\s+)?messages?\\)$", RegexOption.IGNORE_CASE)
    private val BRACKET_COUNT_REGEX = Regex("\\s*\\[\\d+\\]$")

    /**
     * Parses a StatusBarNotification from WhatsApp into the latest NotificationPayload.
     * Prefer [parseAll] to ensure burst messages inside MessagingStyle are not skipped.
     */
    fun parse(
        sbn: StatusBarNotification,
        rankingMap: NotificationListenerRankingHelper? = null
    ): NotificationPayload? {
        return parseAll(sbn, rankingMap).lastOrNull()
    }

    /**
     * Extracts all message payloads from a WhatsApp StatusBarNotification.
     * When MessagingStyle contains multiple unread messages, each item is emitted so
     * the downstream deduplicator can safely ingest only newly arrived messages.
     */
    fun parseAll(
        sbn: StatusBarNotification,
        rankingMap: NotificationListenerRankingHelper? = null
    ): List<NotificationPayload> {
        val notification = sbn.notification ?: return emptyList()
        val extras = notification.extras ?: return emptyList()

        // Ignore ongoing service/backup/call-in-progress notifications
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) {
            return emptyList()
        }

        val isSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val importance = rankingMap?.getImportance(sbn.key) ?: NotificationManager.IMPORTANCE_DEFAULT
        val isLowImportanceChannel = importance <= NotificationManager.IMPORTANCE_LOW
        val fallbackTimestamp = notification.`when`.takeIf { it > 0 } ?: sbn.postTime

        val messagingStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        if (messagingStyle != null) {
            val isGroup = messagingStyle.isGroupConversation
            val rawGroupTitle = messagingStyle.conversationTitle?.toString()
                ?: extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
            val groupTitle = rawGroupTitle?.let { cleanGroupTitle(it) }.orEmpty()

            if (isGroup && groupTitle.isNotEmpty()) {
                val messages = messagingStyle.messages
                if (messages.isEmpty()) {
                    val fallbackText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
                    if (fallbackText.isEmpty() && !isSummary) return emptyList()
                    val fallbackSender = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                        ?.let { extractSenderFromTitle(it) } ?: "Unknown"
                    return listOf(
                        NotificationPayload(
                            groupName = groupTitle,
                            senderName = fallbackSender,
                            messageText = fallbackText,
                            timestamp = fallbackTimestamp,
                            notificationKey = sbn.key,
                            isGroupConversation = true,
                            isSummary = isSummary,
                            isLowImportanceChannel = isLowImportanceChannel,
                            importance = importance
                        )
                    )
                }

                return messages.mapNotNull { msg ->
                    val text = msg.text?.toString()?.trim().orEmpty()
                    if (text.isEmpty()) return@mapNotNull null
                    val sender = msg.person?.name?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                        ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                            ?.let { extractSenderFromTitle(it) }
                        ?: "Unknown"
                    val timestamp = if (msg.timestamp > 0) msg.timestamp else fallbackTimestamp
                    NotificationPayload(
                        groupName = groupTitle,
                        senderName = sender,
                        messageText = text,
                        timestamp = timestamp,
                        notificationKey = sbn.key,
                        isGroupConversation = true,
                        isSummary = isSummary,
                        isLowImportanceChannel = isLowImportanceChannel,
                        importance = importance
                    )
                }
            } else if (!isGroup) {
                val senderName = messagingStyle.conversationTitle?.toString()
                    ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                    ?: "Direct Contact"
                val latestMessage = messagingStyle.messages.lastOrNull()
                val messageText = latestMessage?.text?.toString().orEmpty()

                return listOf(
                    NotificationPayload(
                        groupName = "",
                        senderName = cleanGroupTitle(senderName),
                        messageText = messageText,
                        timestamp = latestMessage?.timestamp?.takeIf { it > 0 } ?: fallbackTimestamp,
                        notificationKey = sbn.key,
                        isGroupConversation = false,
                        isSummary = isSummary,
                        isLowImportanceChannel = isLowImportanceChannel,
                        importance = importance
                    )
                )
            }
        }

        // Fallback for notifications without MessagingStyle
        val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: return emptyList()
        val rawText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val hasGroupExtra = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        } else {
            false
        }

        val (group, sender, text, detectedGroup) = parseTitleAndText(rawTitle, rawText, hasGroupExtra)

        return listOf(
            NotificationPayload(
                groupName = if (detectedGroup) cleanGroupTitle(group) else "",
                senderName = sender,
                messageText = text,
                timestamp = fallbackTimestamp,
                notificationKey = sbn.key,
                isGroupConversation = detectedGroup,
                isSummary = isSummary,
                isLowImportanceChannel = isLowImportanceChannel,
                importance = importance
            )
        )
    }

    /**
     * Strips Unicode directional formatting characters, "(3 messages)", "(2 unread messages)",
     * and "[4]" suffixes from WhatsApp group titles.
     */
    fun cleanGroupTitle(title: String): String {
        return title
            .replace(BIDI_MARKERS_REGEX, "")
            .replace(UNREAD_SUFFIX_REGEX, "")
            .replace(BRACKET_COUNT_REGEX, "")
            .trim()
    }

    private fun extractSenderFromTitle(title: String): String {
        val cleaned = title.replace(BIDI_MARKERS_REGEX, "")
        val parts = cleaned.split(":")
        return if (parts.size > 1) parts[0].trim() else cleaned.trim()
    }

    private data class FallbackParse(
        val group: String,
        val sender: String,
        val text: String,
        val isGroup: Boolean
    )

    private fun parseTitleAndText(title: String, text: String, hasGroupExtra: Boolean): FallbackParse {
        val colonIndex = text.indexOf(':')
        return if (colonIndex in 1..39) {
            val sender = text.substring(0, colonIndex).trim()
            val message = text.substring(colonIndex + 1).trim()
            FallbackParse(title, sender, message, isGroup = true)
        } else if (hasGroupExtra) {
            FallbackParse(title, "Unknown", text, isGroup = true)
        } else {
            FallbackParse("", title, text, isGroup = false)
        }
    }
}

interface NotificationListenerRankingHelper {
    fun getImportance(key: String): Int
}
