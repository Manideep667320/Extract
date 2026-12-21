package com.extract.whatsappcollector.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.extract.whatsappcollector.domain.repository.KnowledgeRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val syncEngine: SyncEngine,
    private val knowledgeRepository: KnowledgeRepository
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        return when (syncEngine.syncNow()) {
            is SyncOutcome.Success -> {
                runCatching {
                    knowledgeRepository.refreshFeed(category = null, status = "ACTIVE")
                    knowledgeRepository.refreshSaved()
                }
                Result.success()
            }
            SyncOutcome.Disabled,
            SyncOutcome.NotAuthenticated -> Result.success()
            is SyncOutcome.RetryableFailure -> Result.retry()
            is SyncOutcome.PermanentFailure -> Result.failure()
        }
    }
}
