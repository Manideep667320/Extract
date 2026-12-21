package com.extract.whatsappcollector.domain.model

import com.extract.whatsappcollector.core.Constants
import java.util.UUID

data class TargetGroup(
    val groupName: String,
    val sourceId: String = UUID.randomUUID().toString(),
    val isMonitored: Boolean = true,
    val llmProcessingAllowed: Boolean = false,
    val dateAdded: Long = System.currentTimeMillis(),
    val updatedAt: Long = dateAdded,
    val remoteId: String? = null,
    val syncStatus: String = Constants.SYNC_PENDING,
    val deletedAt: Long? = null,
    val messageCount: Int = 0
)
