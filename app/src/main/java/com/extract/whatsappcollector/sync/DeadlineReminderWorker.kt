package com.extract.whatsappcollector.sync

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.extract.whatsappcollector.R
import com.extract.whatsappcollector.ui.MainActivity
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

interface DeadlineReminderScheduler {
    fun scheduleReminder(itemId: String, title: String, organization: String?, triggerAtMillis: Long)
    fun cancelReminder(itemId: String)
}

class NoOpDeadlineReminderScheduler : DeadlineReminderScheduler {
    override fun scheduleReminder(itemId: String, title: String, organization: String?, triggerAtMillis: Long) = Unit
    override fun cancelReminder(itemId: String) = Unit
}

class WorkManagerDeadlineReminderScheduler(private val context: Context) : DeadlineReminderScheduler {

    override fun scheduleReminder(
        itemId: String,
        title: String,
        organization: String?,
        triggerAtMillis: Long
    ) {
        val delayMs = (triggerAtMillis - System.currentTimeMillis()).coerceAtLeast(1_000L)
        val input = Data.Builder()
            .putString(KEY_ITEM_ID, itemId)
            .putString(KEY_TITLE, title)
            .putString(KEY_ORG, organization)
            .build()

        val request = OneTimeWorkRequestBuilder<DeadlineReminderWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setInputData(input)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            uniqueName(itemId),
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    override fun cancelReminder(itemId: String) {
        WorkManager.getInstance(context).cancelUniqueWork(uniqueName(itemId))
    }

    companion object {
        const val KEY_ITEM_ID = "knowledge_item_id"
        const val KEY_TITLE = "reminder_title"
        const val KEY_ORG = "reminder_org"
        const val EXTRA_KNOWLEDGE_ITEM_ID = "extra_knowledge_item_id"

        private fun uniqueName(itemId: String): String = "extract_deadline_reminder_$itemId"
    }
}

@HiltWorker
class DeadlineReminderWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val itemId = inputData.getString(WorkManagerDeadlineReminderScheduler.KEY_ITEM_ID) ?: return Result.success()
        val title = inputData.getString(WorkManagerDeadlineReminderScheduler.KEY_TITLE) ?: "Opportunity deadline reminder"
        val org = inputData.getString(WorkManagerDeadlineReminderScheduler.KEY_ORG)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return Result.success()
        }

        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return Result.success()

        val channel = NotificationChannel(
            CHANNEL_ID,
            "Opportunity Deadline Reminders",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Scheduled reminders for saved opportunities and application deadlines."
        }
        nm.createNotificationChannel(channel)

        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(WorkManagerDeadlineReminderScheduler.EXTRA_KNOWLEDGE_ITEM_ID, itemId)
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            itemId.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val bodyText = if (!org.isNullOrBlank()) {
            "Reminder for $org — tap to review application details."
        } else {
            "Saved opportunity deadline approaching — tap to review."
        }

        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(bodyText)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        nm.notify(itemId.hashCode(), notification)
        return Result.success()
    }

    companion object {
        private const val CHANNEL_ID = "extract_deadline_reminders"
    }
}
