package com.extract.whatsappcollector.service.parser

data class NotificationPayload(
    val groupName: String,
    val senderName: String,
    val messageText: String,
    val timestamp: Long,
    val notificationKey: String,
    val isGroupConversation: Boolean,
    val isSummary: Boolean,
    val isLowImportanceChannel: Boolean,
    val importance: Int
)
