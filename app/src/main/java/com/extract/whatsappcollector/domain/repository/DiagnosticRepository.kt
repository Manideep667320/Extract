package com.extract.whatsappcollector.domain.repository

import com.extract.whatsappcollector.domain.model.DiagnosticEvent
import kotlinx.coroutines.flow.Flow

interface DiagnosticRepository {
    fun getAllEvents(): Flow<List<DiagnosticEvent>>
    suspend fun logEvent(
        eventType: String,
        sourcePackage: String,
        groupOrSender: String,
        details: String,
        isAlert: Boolean = false
    )
    suspend fun clearLogs()
    fun getEventCountByType(eventType: String): Flow<Int>
}
