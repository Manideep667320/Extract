package com.extract.whatsappcollector.data

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.extract.whatsappcollector.core.Constants
import com.extract.whatsappcollector.data.local.AppDatabase
import com.extract.whatsappcollector.data.local.entity.MessageEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppDatabaseMigrationTest {

    private val dbName = "migration_test_whatsapp_collector.db"
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        context.deleteDatabase(dbName)
    }

    @Test
    fun migrate1To4_preservesMessagesDeduplicatesGroupsAndBackfillsSyncIds() = runBlocking {
        // 1. Create a v1 database matching the original schema
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `captured_messages` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `groupName` TEXT NOT NULL,
                            `senderName` TEXT NOT NULL,
                            `messageText` TEXT NOT NULL,
                            `timestamp` INTEGER NOT NULL,
                            `notificationKey` TEXT NOT NULL,
                            `fingerprint` TEXT NOT NULL,
                            `isSilentOrMuted` INTEGER NOT NULL
                        )
                        """.trimIndent()
                    )
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_captured_messages_fingerprint` ON `captured_messages` (`fingerprint`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_captured_messages_groupName_timestamp` ON `captured_messages` (`groupName`, `timestamp`)")
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `target_groups` (
                            `groupName` TEXT NOT NULL,
                            `isMonitored` INTEGER NOT NULL,
                            `dateAdded` INTEGER NOT NULL,
                            PRIMARY KEY(`groupName`)
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `diagnostic_logs` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `timestamp` INTEGER NOT NULL,
                            `eventType` TEXT NOT NULL,
                            `sourcePackage` TEXT NOT NULL,
                            `groupOrSender` TEXT NOT NULL,
                            `details` TEXT NOT NULL,
                            `isAlert` INTEGER NOT NULL
                        )
                        """.trimIndent()
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_diagnostic_logs_eventType` ON `diagnostic_logs` (`eventType`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_diagnostic_logs_timestamp` ON `diagnostic_logs` (`timestamp`)")

                    // Seed v1 data (including duplicate-case target_groups)
                    db.execSQL(
                        """
                        INSERT INTO captured_messages
                        (id, groupName, senderName, messageText, timestamp, notificationKey, fingerprint, isSilentOrMuted)
                        VALUES (1, 'Dev Team', 'Alice', 'Hiring intern https://jobs.example.com', 1700000000000, 'k1', 'fp_v1_1', 1)
                        """.trimIndent()
                    )
                    db.execSQL("INSERT INTO target_groups (groupName, isMonitored, dateAdded) VALUES ('Dev Team', 1, 100)")
                    db.execSQL("INSERT INTO target_groups (groupName, isMonitored, dateAdded) VALUES ('dev team', 0, 200)")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        FrameworkSQLiteOpenHelperFactory().create(config).writableDatabase.close()

        // 2. Open with Room v4 and migrations 1->2, 2->3, 3->4
        val roomDb = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(
                AppDatabase.MIGRATION_1_2,
                AppDatabase.MIGRATION_2_3,
                AppDatabase.MIGRATION_3_4,
                AppDatabase.MIGRATION_4_5
            )
            .allowMainThreadQueries()
            .build()

        try {
            val messages = roomDb.messageDao().getAllMessages().first()
            assertEquals(1, messages.size)
            val msg = messages.first()
            assertEquals("Dev Team", msg.groupName)
            assertEquals("Hiring intern https://jobs.example.com", msg.messageText)
            assertEquals(1700000000000L, msg.capturedAt)
            assertEquals(Constants.SOURCE_NOTIFICATION, msg.source)
            assertEquals(Constants.SYNC_PENDING, msg.syncStatus)
            assertNull(msg.remoteId)
            assertEquals(true, msg.isLowImportanceChannel)
            assertEquals(36, msg.clientMessageId.length)

            val groups = roomDb.targetGroupDao().getAllGroups().first()
            assertEquals(1, groups.size)
            val group = groups.first()
            assertEquals("Dev Team", group.groupName)
            assertEquals(36, group.sourceId.length)
            assertEquals(group.sourceId, msg.sourceId)
            assertFalse(group.llmProcessingAllowed)
            assertEquals(100L, group.updatedAt)

            assertTrue(roomDb.pendingDeletionDao().getAll().isEmpty())
            assertTrue(roomDb.knowledgeItemDao().getAllItems().first().isEmpty())
        } finally {
            roomDb.close()
        }
    }

    @Test
    fun migrate3To4_backfillsUuidsAndPreservesOrphanedGroupSourceIds() = runBlocking {
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `captured_messages` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `groupName` TEXT NOT NULL,
                            `senderName` TEXT NOT NULL,
                            `messageText` TEXT NOT NULL,
                            `normalizedText` TEXT NOT NULL,
                            `timestamp` INTEGER NOT NULL,
                            `capturedAt` INTEGER NOT NULL,
                            `notificationKey` TEXT NOT NULL,
                            `fingerprint` TEXT NOT NULL,
                            `isSilentOrMuted` INTEGER NOT NULL,
                            `source` TEXT NOT NULL,
                            `syncStatus` TEXT NOT NULL,
                            `remoteId` TEXT
                        )
                        """.trimIndent()
                    )
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_captured_messages_fingerprint` ON `captured_messages` (`fingerprint`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_captured_messages_groupName_timestamp` ON `captured_messages` (`groupName`, `timestamp`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_captured_messages_syncStatus` ON `captured_messages` (`syncStatus`)")
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `target_groups` (
                            `groupName` TEXT NOT NULL,
                            `isMonitored` INTEGER NOT NULL,
                            `dateAdded` INTEGER NOT NULL,
                            PRIMARY KEY(`groupName`)
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `diagnostic_logs` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `timestamp` INTEGER NOT NULL,
                            `eventType` TEXT NOT NULL,
                            `sourcePackage` TEXT NOT NULL,
                            `groupOrSender` TEXT NOT NULL,
                            `details` TEXT NOT NULL,
                            `isAlert` INTEGER NOT NULL
                        )
                        """.trimIndent()
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_diagnostic_logs_eventType` ON `diagnostic_logs` (`eventType`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_diagnostic_logs_timestamp` ON `diagnostic_logs` (`timestamp`)")
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `discovered_groups` (
                            `normalizedName` TEXT NOT NULL,
                            `displayName` TEXT NOT NULL,
                            `sourcePackage` TEXT NOT NULL,
                            `lastSeenTimestamp` INTEGER NOT NULL,
                            PRIMARY KEY(`normalizedName`)
                        )
                        """.trimIndent()
                    )

                    db.execSQL("INSERT INTO target_groups (groupName, isMonitored, dateAdded) VALUES ('Active Group', 1, 500)")
                    db.execSQL(
                        """
                        INSERT INTO captured_messages
                        (id, groupName, senderName, messageText, normalizedText, timestamp, capturedAt, notificationKey, fingerprint, isSilentOrMuted, source, syncStatus, remoteId)
                        VALUES
                        (1, 'Active Group', 'Alice', 'Role A', 'Role A', 1000, 1001, 'k1', 'fp_a', 0, 'NOTIFICATION', 'PENDING', NULL),
                        (2, 'Orphaned Group', 'Bob', 'Role B', 'Role B', 2000, 2002, 'k2', 'fp_b', 0, 'CHAT_EXPORT', 'PENDING', NULL)
                        """.trimIndent()
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        FrameworkSQLiteOpenHelperFactory().create(config).writableDatabase.close()

        val roomDb = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(
                AppDatabase.MIGRATION_1_2,
                AppDatabase.MIGRATION_2_3,
                AppDatabase.MIGRATION_3_4,
                AppDatabase.MIGRATION_4_5
            )
            .allowMainThreadQueries()
            .build()

        try {
            val groups = roomDb.targetGroupDao().getAllGroupsForSync().associateBy { it.groupName }
            assertEquals(2, groups.size)
            val activeGroup = groups.getValue("Active Group")
            val orphanGroup = groups.getValue("Orphaned Group")
            assertTrue(activeGroup.isMonitored)
            assertFalse(orphanGroup.isMonitored)
            assertNotEquals(activeGroup.sourceId, orphanGroup.sourceId)

            val pending = roomDb.messageDao().getPendingSyncBatch(10).associateBy { it.fingerprint }
            assertEquals(2, pending.size)
            assertEquals(activeGroup.sourceId, pending.getValue("fp_a").sourceId)
            assertEquals(orphanGroup.sourceId, pending.getValue("fp_b").sourceId)

            // Verify new inserts work cleanly on v4 schema
            val inserted = roomDb.messageDao().insertMessage(
                MessageEntity(
                    sourceId = activeGroup.sourceId,
                    groupName = activeGroup.groupName,
                    senderName = "Carol",
                    messageText = "New v4 msg",
                    normalizedText = "New v4 msg",
                    timestamp = 3000L,
                    capturedAt = 3000L,
                    notificationKey = "k3",
                    fingerprint = "fp_c"
                )
            )
            assertTrue(inserted > 0)
        } finally {
            roomDb.close()
        }
    }
}
