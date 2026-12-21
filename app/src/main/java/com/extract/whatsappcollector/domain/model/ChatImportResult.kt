package com.extract.whatsappcollector.domain.model

data class ChatImportResult(
    val groupName: String,
    val totalParsed: Int,
    val insertedCount: Int,
    val duplicateCount: Int,
    val systemMessagesSkipped: Int
)
