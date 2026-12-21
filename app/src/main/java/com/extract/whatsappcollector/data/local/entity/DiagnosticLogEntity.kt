package com.extract.whatsappcollector.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.extract.whatsappcollector.domain.model.DiagnosticEvent

@Entity(
    tableName = "diagnostic_logs",
    indices = [
        Index(value = ["eventType"]),
        Index(value = ["timestamp"])
    ]
)
data class DiagnosticLogEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val eventType: String,
    val sourcePackage: String,
    val groupOrSender: String,
    val details: String,
    val isAlert: Boolean = false
) {
    fun toDomain(): DiagnosticEvent = DiagnosticEvent(
        id = id,
        timestamp = timestamp,
        eventType = eventType,
        sourcePackage = sourcePackage,
        groupOrSender = groupOrSender,
        details = details,
        isAlert = isAlert
    )
}
