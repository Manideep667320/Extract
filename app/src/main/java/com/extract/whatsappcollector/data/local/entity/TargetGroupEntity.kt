package com.extract.whatsappcollector.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.extract.whatsappcollector.core.Constants
import com.extract.whatsappcollector.domain.model.TargetGroup
import java.util.UUID

@Entity(
    tableName = "target_groups",
    indices = [
        Index(value = ["sourceId"], unique = true)
    ]
)
data class TargetGroupEntity(
    @PrimaryKey
    val groupName: String,
    val sourceId: String = UUID.randomUUID().toString(),
    val isMonitored: Boolean = true,
    val llmProcessingAllowed: Boolean = false,
    val dateAdded: Long = System.currentTimeMillis(),
    val updatedAt: Long = dateAdded,
    val remoteId: String? = null,
    val syncStatus: String = Constants.SYNC_PENDING,
    val deletedAt: Long? = null
) {
    fun toDomain(messageCount: Int = 0): TargetGroup = TargetGroup(
        groupName = groupName,
        sourceId = sourceId,
        isMonitored = isMonitored,
        llmProcessingAllowed = llmProcessingAllowed,
        dateAdded = dateAdded,
        updatedAt = updatedAt,
        remoteId = remoteId,
        syncStatus = syncStatus,
        deletedAt = deletedAt,
        messageCount = messageCount
    )

    companion object {
        fun fromDomain(domain: TargetGroup): TargetGroupEntity = TargetGroupEntity(
            groupName = domain.groupName,
            sourceId = domain.sourceId,
            isMonitored = domain.isMonitored,
            llmProcessingAllowed = domain.llmProcessingAllowed,
            dateAdded = domain.dateAdded,
            updatedAt = domain.updatedAt,
            remoteId = domain.remoteId,
            syncStatus = domain.syncStatus,
            deletedAt = domain.deletedAt
        )
    }
}
