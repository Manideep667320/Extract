package com.extract.whatsappcollector.data.repository

import com.extract.whatsappcollector.data.local.dao.DiagnosticDao
import com.extract.whatsappcollector.data.local.entity.DiagnosticLogEntity
import com.extract.whatsappcollector.domain.model.DiagnosticEvent
import com.extract.whatsappcollector.domain.repository.DiagnosticRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class DiagnosticRepositoryImpl(
    private val diagnosticDao: DiagnosticDao
) : DiagnosticRepository {

    override fun getAllEvents(): Flow<List<DiagnosticEvent>> {
        return diagnosticDao.getAllLogs().map { list -> list.map { it.toDomain() } }
    }

    override suspend fun logEvent(
        eventType: String,
        sourcePackage: String,
        groupOrSender: String,
        details: String,
        isAlert: Boolean
    ) {
        val entity = DiagnosticLogEntity(
            eventType = eventType,
            sourcePackage = sourcePackage,
            groupOrSender = groupOrSender,
            details = details,
            isAlert = isAlert
        )
        diagnosticDao.insertLog(entity)
    }

    override suspend fun clearLogs() {
        diagnosticDao.clearAll()
    }

    override fun getEventCountByType(eventType: String): Flow<Int> {
        return diagnosticDao.getCountByEventType(eventType)
    }
}
