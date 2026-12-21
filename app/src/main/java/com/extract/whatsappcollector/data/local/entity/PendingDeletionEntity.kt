package com.extract.whatsappcollector.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "pending_deletions")
data class PendingDeletionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val scope: String, // MESSAGE | SOURCE | WIPE_ALL
    val clientResourceId: String? = null,
    val remoteId: String? = null,
    val wipeBeforeTimestamp: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
)
