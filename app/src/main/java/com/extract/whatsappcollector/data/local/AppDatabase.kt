package com.extract.whatsappcollector.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.extract.whatsappcollector.data.local.dao.DiagnosticDao
import com.extract.whatsappcollector.data.local.dao.DiscoveredGroupDao
import com.extract.whatsappcollector.data.local.dao.KnowledgeItemDao
import com.extract.whatsappcollector.data.local.dao.MessageDao
import com.extract.whatsappcollector.data.local.dao.PendingDeletionDao
import com.extract.whatsappcollector.data.local.dao.TargetGroupDao
import com.extract.whatsappcollector.data.local.entity.DiagnosticLogEntity
import com.extract.whatsappcollector.data.local.entity.DiscoveredGroupEntity
import com.extract.whatsappcollector.data.local.entity.KnowledgeItemEntity
import com.extract.whatsappcollector.data.local.entity.MessageEntity
import com.extract.whatsappcollector.data.local.entity.PendingDeletionEntity
import com.extract.whatsappcollector.data.local.entity.TargetGroupEntity

@Database(
    entities = [
        MessageEntity::class,
        TargetGroupEntity::class,
        DiagnosticLogEntity::class,
        DiscoveredGroupEntity::class,
        PendingDeletionEntity::class,
        KnowledgeItemEntity::class
    ],
    version = 5,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun messageDao(): MessageDao
    abstract fun targetGroupDao(): TargetGroupDao
    abstract fun diagnosticDao(): DiagnosticDao
    abstract fun discoveredGroupDao(): DiscoveredGroupDao
    abstract fun pendingDeletionDao(): PendingDeletionDao
    abstract fun knowledgeItemDao(): KnowledgeItemDao

    companion object {
        private const val DATABASE_NAME = "whatsapp_collector.db"

        @Volatile
        private var INSTANCE: AppDatabase? = null

        private const val SQLITE_RANDOM_UUID_V4 = """
            lower(
                hex(randomblob(4)) || '-' ||
                hex(randomblob(2)) || '-4' ||
                substr(hex(randomblob(2)), 2) || '-' ||
                substr('89ab', abs(random()) % 4 + 1, 1) ||
                substr(hex(randomblob(2)), 2) || '-' ||
                hex(randomblob(6))
            )
        """

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE captured_messages ADD COLUMN source TEXT NOT NULL DEFAULT 'NOTIFICATION'"
                )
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
                db.execSQL(
                    """
                    DELETE FROM target_groups
                    WHERE rowid NOT IN (
                        SELECT MIN(rowid) FROM target_groups GROUP BY LOWER(TRIM(groupName))
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE captured_messages ADD COLUMN normalizedText TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE captured_messages ADD COLUMN capturedAt INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "UPDATE captured_messages SET capturedAt = timestamp WHERE capturedAt = 0"
                )
                db.execSQL(
                    "ALTER TABLE captured_messages ADD COLUMN syncStatus TEXT NOT NULL DEFAULT 'PENDING'"
                )
                db.execSQL(
                    "ALTER TABLE captured_messages ADD COLUMN remoteId TEXT DEFAULT NULL"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_captured_messages_syncStatus` ON `captured_messages` (`syncStatus`)"
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 1. Extend target_groups with sync UUIDs and consent flags
                db.execSQL("ALTER TABLE target_groups ADD COLUMN sourceId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE target_groups ADD COLUMN llmProcessingAllowed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE target_groups ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE target_groups ADD COLUMN remoteId TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE target_groups ADD COLUMN syncStatus TEXT NOT NULL DEFAULT 'PENDING'")
                db.execSQL("ALTER TABLE target_groups ADD COLUMN deletedAt INTEGER DEFAULT NULL")

                db.execSQL("UPDATE target_groups SET sourceId = ($SQLITE_RANDOM_UUID_V4) WHERE sourceId = ''")
                db.execSQL("UPDATE target_groups SET updatedAt = dateAdded WHERE updatedAt = 0")

                // 2. Extend captured_messages with clientMessageId, sourceId, retry & tombstone fields
                db.execSQL("ALTER TABLE captured_messages ADD COLUMN clientMessageId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE captured_messages ADD COLUMN sourceId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE captured_messages ADD COLUMN retryCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE captured_messages ADD COLUMN lastSyncAttemptAt INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE captured_messages ADD COLUMN lastSyncError TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE captured_messages ADD COLUMN deletedAt INTEGER DEFAULT NULL")

                db.execSQL("UPDATE captured_messages SET clientMessageId = ($SQLITE_RANDOM_UUID_V4) WHERE clientMessageId = ''")

                // Ensure any orphaned messages whose group was previously deleted get an unmonitored target_groups row
                db.execSQL(
                    """
                    INSERT OR IGNORE INTO target_groups (groupName, sourceId, isMonitored, llmProcessingAllowed, dateAdded, updatedAt, syncStatus)
                    SELECT DISTINCT TRIM(cm.groupName), ($SQLITE_RANDOM_UUID_V4), 0, 0, cm.capturedAt, cm.capturedAt, 'PENDING'
                    FROM captured_messages cm
                    WHERE TRIM(cm.groupName) != ''
                      AND NOT EXISTS (
                          SELECT 1 FROM target_groups tg
                          WHERE LOWER(TRIM(tg.groupName)) = LOWER(TRIM(cm.groupName))
                      )
                    """.trimIndent()
                )

                // Backfill captured_messages.sourceId deterministically from target_groups
                db.execSQL(
                    """
                    UPDATE captured_messages
                    SET sourceId = COALESCE(
                        (
                            SELECT tg.sourceId FROM target_groups tg
                            WHERE LOWER(TRIM(tg.groupName)) = LOWER(TRIM(captured_messages.groupName))
                            LIMIT 1
                        ),
                        ''
                    )
                    WHERE sourceId = ''
                    """.trimIndent()
                )

                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_target_groups_sourceId` ON `target_groups` (`sourceId`)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_captured_messages_clientMessageId` ON `captured_messages` (`clientMessageId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_captured_messages_sourceId` ON `captured_messages` (`sourceId`)"
                )

                // 3. Create pending_deletions tombstone table
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `pending_deletions` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `scope` TEXT NOT NULL,
                        `clientResourceId` TEXT,
                        `remoteId` TEXT,
                        `wipeBeforeTimestamp` INTEGER,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `knowledge_items` (
                        `id` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `subcategory` TEXT,
                        `title` TEXT NOT NULL,
                        `summary` TEXT NOT NULL,
                        `organization` TEXT,
                        `location` TEXT,
                        `deadlineAt` INTEGER,
                        `url` TEXT,
                        `status` TEXT NOT NULL,
                        `validationQuality` TEXT NOT NULL,
                        `categoryAttributesJson` TEXT NOT NULL,
                        `unknownFieldsJson` TEXT NOT NULL,
                        `extractionVersion` TEXT NOT NULL,
                        `sourceCount` INTEGER NOT NULL,
                        `sourceNamesJson` TEXT NOT NULL,
                        `isSaved` INTEGER NOT NULL,
                        `savedNotes` TEXT,
                        `reminderAt` INTEGER,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        `isLocalFallback` INTEGER NOT NULL,
                        `provenanceJson` TEXT NOT NULL,
                        `updateHistoryJson` TEXT NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_knowledge_items_category` ON `knowledge_items` (`category`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_knowledge_items_status` ON `knowledge_items` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_knowledge_items_isSaved` ON `knowledge_items` (`isSaved`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_knowledge_items_updatedAt` ON `knowledge_items` (`updatedAt`)")
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
