package com.extract.whatsappcollector.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.extract.whatsappcollector.domain.model.DiscoveredGroup

@Entity(tableName = "discovered_groups")
data class DiscoveredGroupEntity(
    @PrimaryKey
    val normalizedName: String,
    val displayName: String,
    val sourcePackage: String,
    val lastSeenTimestamp: Long
) {
    fun toDomain(): DiscoveredGroup = DiscoveredGroup(
        groupName = displayName,
        sourcePackage = sourcePackage,
        lastSeenTimestamp = lastSeenTimestamp
    )
}
