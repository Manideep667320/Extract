package com.extract.whatsappcollector.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.extract.whatsappcollector.core.Constants
import com.extract.whatsappcollector.data.local.AppDatabase
import com.extract.whatsappcollector.data.local.entity.TargetGroupEntity
import com.extract.whatsappcollector.data.repository.MessageRepositoryImpl
import com.extract.whatsappcollector.domain.model.CapturedMessage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessageRepositoryImplTest {

    private lateinit var db: AppDatabase
    private lateinit var repo: MessageRepositoryImpl

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = MessageRepositoryImpl(
            messageDao = db.messageDao(),
            pendingDeletionDao = db.pendingDeletionDao(),
            targetGroupDao = db.targetGroupDao()
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun deleteMessage_recordsTombstoneOnlyWhenSyncedOrHasRemoteId() = runBlocking {
        val pendingId = repo.insertMessage(
            CapturedMessage(
                clientMessageId = "local-only-uuid",
                sourceId = "src-1",
                groupName = "Jobs",
                senderName = "Alice",
                messageText = "Local unsynced msg",
                normalizedText = "Local unsynced msg",
                timestamp = 1000L,
                notificationKey = "k1",
                fingerprint = "fp1",
                syncStatus = Constants.SYNC_PENDING
            )
        )
        repo.deleteMessage(pendingId)
        assertTrue(db.pendingDeletionDao().getAll().isEmpty())

        val syncedId = repo.insertMessage(
            CapturedMessage(
                clientMessageId = "synced-uuid",
                sourceId = "src-1",
                groupName = "Jobs",
                senderName = "Bob",
                messageText = "Synced msg",
                normalizedText = "Synced msg",
                timestamp = 2000L,
                notificationKey = "k2",
                fingerprint = "fp2",
                syncStatus = Constants.SYNC_SYNCED,
                remoteId = "remote-msg-uuid"
            )
        )
        repo.deleteMessage(syncedId)

        val deletions = db.pendingDeletionDao().getAll()
        assertEquals(1, deletions.size)
        assertEquals(Constants.DELETION_SCOPE_MESSAGE, deletions.single().scope)
        assertEquals("synced-uuid", deletions.single().clientResourceId)
        assertEquals("remote-msg-uuid", deletions.single().remoteId)
        assertEquals(1, repo.getPendingDeletionCount().first())
    }

    @Test
    fun deleteMessagesForGroup_and_clearAllMessages_recordSourceAndWipeAllTombstones() = runBlocking {
        db.targetGroupDao().insertOrUpdate(
            TargetGroupEntity(
                groupName = "Hackathons",
                sourceId = "src-hack-1",
                isMonitored = true
            )
        )
        repo.insertMessage(
            CapturedMessage(
                clientMessageId = "m-hack-1",
                sourceId = "src-hack-1",
                groupName = "Hackathons",
                senderName = "Eve",
                messageText = "Hackathon open",
                normalizedText = "Hackathon open",
                timestamp = 3000L,
                notificationKey = "k3",
                fingerprint = "fp3"
            )
        )

        repo.deleteMessagesForGroup("hackathons")
        val afterGroupDelete = db.pendingDeletionDao().getAll()
        assertEquals(1, afterGroupDelete.size)
        assertEquals(Constants.DELETION_SCOPE_SOURCE, afterGroupDelete[0].scope)
        assertEquals("src-hack-1", afterGroupDelete[0].clientResourceId)

        repo.clearAllMessages()
        val afterWipeAll = db.pendingDeletionDao().getAll()
        assertEquals(2, afterWipeAll.size)
        assertEquals(Constants.DELETION_SCOPE_WIPE_ALL, afterWipeAll[1].scope)
        assertTrue((afterWipeAll[1].wipeBeforeTimestamp ?: 0L) > 0L)
    }
}
