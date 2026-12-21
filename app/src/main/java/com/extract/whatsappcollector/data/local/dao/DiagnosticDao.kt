package com.extract.whatsappcollector.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.extract.whatsappcollector.data.local.entity.DiagnosticLogEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DiagnosticDao {

    @Query("SELECT * FROM diagnostic_logs ORDER BY timestamp DESC LIMIT 200")
    fun getAllLogs(): Flow<List<DiagnosticLogEntity>>

    @Insert
    suspend fun insertLog(log: DiagnosticLogEntity): Long

    @Query("SELECT COUNT(*) FROM diagnostic_logs WHERE eventType = :eventType")
    fun getCountByEventType(eventType: String): Flow<Int>

    @Query("DELETE FROM diagnostic_logs")
    suspend fun clearAll()
}
