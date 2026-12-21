package com.extract.whatsappcollector.sync

import android.content.Context
import com.extract.whatsappcollector.auth.AuthState
import com.extract.whatsappcollector.auth.AuthTokenProvider
import com.extract.whatsappcollector.core.Constants
import com.extract.whatsappcollector.data.local.InMemorySyncPreferences
import com.extract.whatsappcollector.data.local.SyncSettingsState
import com.extract.whatsappcollector.data.local.dao.DiagnosticDao
import com.extract.whatsappcollector.data.local.dao.MessageDao
import com.extract.whatsappcollector.data.local.dao.PendingDeletionDao
import com.extract.whatsappcollector.data.local.dao.TargetGroupDao
import com.extract.whatsappcollector.data.local.entity.DiagnosticLogEntity
import com.extract.whatsappcollector.data.local.entity.MessageEntity
import com.extract.whatsappcollector.data.local.entity.PendingDeletionEntity
import com.extract.whatsappcollector.data.local.entity.TargetGroupEntity
import com.extract.whatsappcollector.data.remote.AuthHeaderInterceptor
import com.extract.whatsappcollector.data.remote.DynamicBaseUrlInterceptor
import com.extract.whatsappcollector.data.remote.ExtractApiService
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit

class SyncEngineTest {

    private lateinit var server: MockWebServer
    private lateinit var syncPreferences: InMemorySyncPreferences
    private lateinit var authProvider: FakeAuthTokenProvider
    private lateinit var messageDao: FakeMessageDao
    private lateinit var groupDao: FakeTargetGroupDao
    private lateinit var deletionDao: FakePendingDeletionDao
    private lateinit var diagnosticDao: FakeDiagnosticDao
    private lateinit var engine: SyncEngine

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()

        syncPreferences = InMemorySyncPreferences(
            SyncSettingsState(
                clientDeviceId = "device-uuid-123",
                backendBaseUrl = server.url("/").toString(),
                cloudSyncEnabled = true
            )
        )
        authProvider = FakeAuthTokenProvider(token = "test-firebase-jwt")
        messageDao = FakeMessageDao()
        groupDao = FakeTargetGroupDao()
        deletionDao = FakePendingDeletionDao()
        diagnosticDao = FakeDiagnosticDao()

        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }
        val client = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(250, TimeUnit.MILLISECONDS)
            .writeTimeout(2, TimeUnit.SECONDS)
            .addInterceptor(DynamicBaseUrlInterceptor(syncPreferences))
            .addInterceptor(AuthHeaderInterceptor(syncPreferences, authProvider))
            .build()

        val retrofit = Retrofit.Builder()
            .baseUrl("http://10.0.2.2:8000/")
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json; charset=UTF8".toMediaType()))
            .build()

        engine = SyncEngine(
            apiService = retrofit.create(ExtractApiService::class.java),
            messageDao = messageDao,
            targetGroupDao = groupDao,
            pendingDeletionDao = deletionDao,
            diagnosticDao = diagnosticDao,
            syncPreferences = syncPreferences,
            authTokenProvider = authProvider
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun syncNow_returnsNotAuthenticatedWithoutSendingHttpRequests() = runBlocking {
        authProvider.token = null
        val outcome = engine.syncNow()

        assertEquals(SyncOutcome.NotAuthenticated, outcome)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun syncNow_runsFourStepPipelineAndMarksSyncedOnlyAfterServerAck() = runBlocking {
        val group = TargetGroupEntity(
            groupName = "Placements 2026",
            sourceId = "11111111-1111-4111-8111-111111111111",
            isMonitored = true,
            llmProcessingAllowed = true,
            dateAdded = 1000L,
            updatedAt = 2000L
        )
        groupDao.insertOrUpdate(group)

        deletionDao.insert(
            PendingDeletionEntity(
                scope = Constants.DELETION_SCOPE_MESSAGE,
                clientResourceId = "99999999-9999-4999-8999-999999999999"
            )
        )

        messageDao.insertMessage(
            MessageEntity(
                clientMessageId = "22222222-2222-4222-8222-222222222222",
                sourceId = group.sourceId,
                groupName = group.groupName,
                senderName = "Alice",
                messageText = "SDE Intern deadline tomorrow",
                normalizedText = "SDE Intern deadline tomorrow",
                timestamp = 1700000000000L,
                capturedAt = 1700000001000L,
                notificationKey = "k1",
                fingerprint = "fp-1"
            )
        )
        messageDao.insertMessage(
            MessageEntity(
                clientMessageId = "33333333-3333-4333-8333-333333333333",
                sourceId = group.sourceId,
                groupName = group.groupName,
                senderName = "Bob",
                messageText = "Same internship forwarded",
                normalizedText = "Same internship forwarded",
                timestamp = 1700000002000L,
                capturedAt = 1700000003000L,
                notificationKey = "k2",
                fingerprint = "fp-2"
            )
        )

        enqueueDeviceResponse()
        enqueueSourcesResponse(group.sourceId, "remote-src-1")
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"results":[{"client_message_id":"99999999-9999-4999-8999-999999999999","status":"DELETED"}],"deleted_count":1,"provenance_recompute_queued":false}"""
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "batch_id": "b1",
                  "server_time": "2026-12-10T10:00:00Z",
                  "results": [
                    {"client_message_id":"22222222-2222-4222-8222-222222222222","status":"CREATED","remote_id":"rem-msg-1"},
                    {"client_message_id":"33333333-3333-4333-8333-333333333333","status":"DUPLICATE","remote_id":"rem-msg-1"}
                  ]
                }
                """.trimIndent()
            )
        )

        val outcome = engine.syncNow()
        assertEquals(SyncOutcome.Success(uploadedCount = 1, duplicateCount = 1, deletedCount = 1), outcome)

        // Verify strict endpoint order + dynamic URL override + headers
        val r1 = server.takeRequest()
        val r2 = server.takeRequest()
        val r3 = server.takeRequest()
        val r4 = server.takeRequest()

        assertEquals("PUT", r1.method)
        assertEquals("/api/v1/devices/me", r1.path)
        assertEquals("Bearer test-firebase-jwt", r1.getHeader("Authorization"))
        assertEquals("device-uuid-123", r1.getHeader("X-Device-Id"))

        assertEquals("POST", r2.method)
        assertEquals("/api/v1/sources/sync", r2.path)

        assertEquals("POST", r3.method)
        assertEquals("/api/v1/messages/deletions", r3.path)

        assertEquals("POST", r4.method)
        assertEquals("/api/v1/messages/batch", r4.path)
        assertTrue(!r4.getHeader("Idempotency-Key").isNullOrBlank())

        // Verify state mutations
        assertTrue(deletionDao.getAll().isEmpty())
        val syncedGroup = groupDao.findGroupByNameIgnoreCase("Placements 2026")!!
        assertEquals(Constants.SYNC_SYNCED, syncedGroup.syncStatus)
        assertEquals("remote-src-1", syncedGroup.remoteId)

        val msgs = messageDao.snapshot().associateBy { it.clientMessageId }
        assertEquals(Constants.SYNC_SYNCED, msgs.getValue("22222222-2222-4222-8222-222222222222").syncStatus)
        assertEquals("rem-msg-1", msgs.getValue("22222222-2222-4222-8222-222222222222").remoteId)
        assertEquals(Constants.SYNC_SYNCED, msgs.getValue("33333333-3333-4333-8333-333333333333").syncStatus)
    }

    @Test
    fun syncNow_timeoutBeforeAckLeavesPendingAndNextRetrySucceedsAsDuplicate() = runBlocking {
        val group = TargetGroupEntity(
            groupName = "AI Jobs",
            sourceId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
            isMonitored = true
        )
        groupDao.insertOrUpdate(group)
        messageDao.insertMessage(
            MessageEntity(
                clientMessageId = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
                sourceId = group.sourceId,
                groupName = group.groupName,
                senderName = "Carol",
                messageText = "ML Engineer opening",
                normalizedText = "ML Engineer opening",
                timestamp = 1700000010000L,
                capturedAt = 1700000010000L,
                notificationKey = "k3",
                fingerprint = "fp-timeout"
            )
        )

        // First attempt: device & source succeed, batch times out before client gets ACK
        enqueueDeviceResponse()
        enqueueSourcesResponse(group.sourceId, "remote-src-ai")
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))

        val firstOutcome = engine.syncNow()
        assertTrue(firstOutcome is SyncOutcome.RetryableFailure)

        val afterTimeout = messageDao.snapshot().single()
        assertEquals(Constants.SYNC_PENDING, afterTimeout.syncStatus)
        assertNull(afterTimeout.remoteId)

        // Retry: backend already stored message from first attempt and returns DUPLICATE
        enqueueDeviceResponse()
        enqueueSourcesResponse(group.sourceId, "remote-src-ai")
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "batch_id": "b-retry",
                  "server_time": "2026-12-10T10:01:00Z",
                  "results": [
                    {"client_message_id":"bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb","status":"DUPLICATE","remote_id":"rem-msg-dup"}
                  ]
                }
                """.trimIndent()
            )
        )

        val secondOutcome = engine.syncNow()
        assertEquals(SyncOutcome.Success(uploadedCount = 0, duplicateCount = 1, deletedCount = 0), secondOutcome)

        val afterRetry = messageDao.snapshot().single()
        assertEquals(Constants.SYNC_SYNCED, afterRetry.syncStatus)
        assertEquals("rem-msg-dup", afterRetry.remoteId)
    }

    @Test
    fun syncNow_handlesPartialBatchFailuresDeletedSourceAndRetryableItems() = runBlocking {
        val group = TargetGroupEntity(groupName = "Campus", sourceId = "cccccccc-cccc-4ccc-8ccc-cccccccccccc")
        groupDao.insertOrUpdate(group)

        listOf("m1" to "fp1", "m2" to "fp2", "m3" to "fp3", "m4" to "fp4").forEach { (cmId, fp) ->
            messageDao.insertMessage(
                MessageEntity(
                    clientMessageId = cmId,
                    sourceId = group.sourceId,
                    groupName = group.groupName,
                    senderName = "Sender",
                    messageText = "Msg $cmId",
                    normalizedText = "Msg $cmId",
                    timestamp = 1700000020000L,
                    capturedAt = 1700000020000L,
                    notificationKey = cmId,
                    fingerprint = fp
                )
            )
        }

        enqueueDeviceResponse()
        enqueueSourcesResponse(group.sourceId, "remote-src-campus")
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "batch_id": "b-mixed",
                  "server_time": "2026-12-10T10:02:00Z",
                  "results": [
                    {"client_message_id":"m1","status":"CREATED","remote_id":"rem-m1"},
                    {"client_message_id":"m2","status":"REJECTED_SOURCE_DELETED"},
                    {"client_message_id":"m3","status":"REJECTED_UNAUTHORIZED_SOURCE","error_code":"SOURCE_PAUSED"},
                    {"client_message_id":"m4","status":"RETRYABLE_ERROR","error_code":"OUTBOX_TEMP"}
                  ]
                }
                """.trimIndent()
            )
        )

        val outcome = engine.syncNow()
        assertTrue(outcome is SyncOutcome.RetryableFailure)

        val byId = messageDao.snapshot().associateBy { it.clientMessageId }
        assertEquals(Constants.SYNC_SYNCED, byId.getValue("m1").syncStatus)
        assertEquals("rem-m1", byId.getValue("m1").remoteId)
        assertNull(byId["m2"]) // removed because backend source was deleted
        assertEquals(Constants.SYNC_FAILED, byId.getValue("m3").syncStatus)
        assertEquals("SOURCE_PAUSED", byId.getValue("m3").lastSyncError)

        val retryMsg = byId.getValue("m4")
        assertEquals(Constants.SYNC_PENDING, retryMsg.syncStatus)
        assertEquals(1, retryMsg.retryCount)
        assertNotNull(retryMsg.lastSyncAttemptAt)
    }

    @Test
    fun syncNow_chunksLargeMessageDeletionsUnder500Limit() = runBlocking {
        repeat(505) { idx ->
            deletionDao.insert(
                PendingDeletionEntity(
                    scope = Constants.DELETION_SCOPE_MESSAGE,
                    clientResourceId = "00000000-0000-4000-8000-%012d".format(idx)
                )
            )
        }

        enqueueDeviceResponse()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"results":[],"deleted_count":500,"provenance_recompute_queued":false}"""
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"results":[],"deleted_count":5,"provenance_recompute_queued":false}"""
            )
        )

        val outcome = engine.syncNow()
        assertEquals(SyncOutcome.Success(uploadedCount = 0, duplicateCount = 0, deletedCount = 505), outcome)
        assertTrue(deletionDao.getAll().isEmpty())
        assertEquals(3, server.requestCount)
    }

    private fun enqueueDeviceResponse() {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"id":"dev-1","client_device_id":"device-uuid-123","is_revoked":false,"last_seen_at":"2026-12-10T10:00:00Z"}"""
            )
        )
    }

    private fun enqueueSourcesResponse(clientSourceId: String, remoteId: String) {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "sources": [
                    {
                      "remote_id": "$remoteId",
                      "client_source_id": "$clientSourceId",
                      "platform": "WHATSAPP",
                      "display_name": "Group",
                      "normalized_name": "group",
                      "is_monitored": true,
                      "notification_capture_allowed": true,
                      "import_allowed": true,
                      "llm_processing_allowed": true,
                      "updated_at": "2026-12-10T10:00:00Z"
                    }
                  ]
                }
                """.trimIndent()
            )
        )
    }

    private class FakeAuthTokenProvider(var token: String?) : AuthTokenProvider {
        private val _state = MutableStateFlow<AuthState>(AuthState.SignedOut)
        override val authState: StateFlow<AuthState> = _state.asStateFlow()
        override suspend fun getFreshIdToken(forceRefresh: Boolean): String? = token
        override suspend fun signInWithGoogle(activityContext: Context): Result<AuthState.SignedIn> {
            return Result.failure(UnsupportedOperationException())
        }
        override suspend fun signOut(context: Context) {
            token = null
        }
        override fun refreshAuthState() = Unit
    }

    private class FakeTargetGroupDao : TargetGroupDao {
        private val items = MutableStateFlow<List<TargetGroupEntity>>(emptyList())
        override fun getAllGroups(): Flow<List<TargetGroupEntity>> = items
        override suspend fun getAllGroupsForSync(): List<TargetGroupEntity> = items.value
        override suspend fun findGroupByNameIgnoreCase(groupName: String): TargetGroupEntity? =
            items.value.firstOrNull { it.groupName.equals(groupName, ignoreCase = true) }
        override suspend fun isGroupMonitored(groupName: String): Boolean? =
            findGroupByNameIgnoreCase(groupName)?.isMonitored
        override suspend fun getMonitoredGroupNames(): List<String> =
            items.value.filter { it.isMonitored }.map { it.groupName }
        override suspend fun insertOrUpdate(group: TargetGroupEntity) {
            items.value = items.value.filterNot { it.groupName == group.groupName } + group
        }
        override suspend fun update(group: TargetGroupEntity) = insertOrUpdate(group)
        override suspend fun updateMonitoredStatus(groupName: String, isMonitored: Boolean, updatedAt: Long) = Unit
        override suspend fun updateLlmProcessingAllowed(groupName: String, allowed: Boolean, updatedAt: Long) = Unit
        override suspend fun renameAndSetMonitored(oldName: String, newName: String, isMonitored: Boolean, updatedAt: Long) = Unit
        override suspend fun markSynced(sourceId: String, remoteId: String) {
            items.value = items.value.map {
                if (it.sourceId == sourceId) it.copy(syncStatus = Constants.SYNC_SYNCED, remoteId = remoteId) else it
            }
        }
        override suspend fun deleteGroup(groupName: String) {
            items.value = items.value.filterNot { it.groupName == groupName }
        }
        override fun getGroupCount(): Flow<Int> = items.map { it.size }
    }

    private class FakeMessageDao : MessageDao {
        private val items = MutableStateFlow<List<MessageEntity>>(emptyList())
        fun snapshot(): List<MessageEntity> = items.value
        override fun getAllMessages(): Flow<List<MessageEntity>> = items
        override fun getMessagesForGroup(groupName: String): Flow<List<MessageEntity>> =
            items.map { list -> list.filter { it.groupName == groupName } }
        override suspend fun getById(id: Long): MessageEntity? = items.value.firstOrNull { it.id == id }
        override suspend fun insertMessage(message: MessageEntity): Long {
            val id = (items.value.maxOfOrNull { it.id } ?: 0L) + 1L
            items.value = items.value + message.copy(id = id)
            return id
        }
        override suspend fun insertMessages(messages: List<MessageEntity>): List<Long> = messages.map { insertMessage(it) }
        override suspend fun hasFingerprint(fingerprint: String): Boolean = items.value.any { it.fingerprint == fingerprint }
        override fun getMessageCount(): Flow<Int> = items.map { it.size }
        override fun getMessageCountBySource(source: String): Flow<Int> = items.map { list -> list.count { it.source == source } }
        override fun getMessageCountBySyncStatus(syncStatus: String): Flow<Int> =
            items.map { list -> list.count { it.syncStatus == syncStatus } }
        override fun getMessageCountForGroup(groupName: String): Flow<Int> =
            items.map { list -> list.count { it.groupName == groupName } }
        override suspend fun updateGroupNameIgnoreCase(oldName: String, newName: String) = Unit
        override suspend fun backfillSourceIdForGroup(groupName: String, sourceId: String) = Unit
        override suspend fun getPendingSyncBatch(limit: Int): List<MessageEntity> =
            items.value.filter { it.syncStatus == Constants.SYNC_PENDING && it.sourceId.isNotEmpty() }.take(limit)
        override suspend fun markSynced(clientMessageId: String, remoteId: String, attemptAt: Long) {
            items.value = items.value.map {
                if (it.clientMessageId == clientMessageId) {
                    it.copy(syncStatus = Constants.SYNC_SYNCED, remoteId = remoteId, lastSyncAttemptAt = attemptAt, lastSyncError = null)
                } else {
                    it
                }
            }
        }
        override suspend fun markRetryAttempt(clientMessageId: String, attemptAt: Long, error: String?) {
            items.value = items.value.map {
                if (it.clientMessageId == clientMessageId) {
                    it.copy(retryCount = it.retryCount + 1, lastSyncAttemptAt = attemptAt, lastSyncError = error)
                } else {
                    it
                }
            }
        }
        override suspend fun markFailed(clientMessageId: String, attemptAt: Long, error: String?) {
            items.value = items.value.map {
                if (it.clientMessageId == clientMessageId) {
                    it.copy(syncStatus = Constants.SYNC_FAILED, lastSyncAttemptAt = attemptAt, lastSyncError = error)
                } else {
                    it
                }
            }
        }
        override suspend fun deleteByClientMessageId(clientMessageId: String) {
            items.value = items.value.filterNot { it.clientMessageId == clientMessageId }
        }
        override suspend fun deleteById(id: Long) {
            items.value = items.value.filterNot { it.id == id }
        }
        override suspend fun deleteMessagesForGroup(groupName: String) = Unit
        override suspend fun deleteAll() {
            items.value = emptyList()
        }
    }

    private class FakePendingDeletionDao : PendingDeletionDao {
        private val items = MutableStateFlow<List<PendingDeletionEntity>>(emptyList())
        override suspend fun getAll(): List<PendingDeletionEntity> = items.value
        override fun getCount(): Flow<Int> = items.map { it.size }
        override suspend fun insert(deletion: PendingDeletionEntity): Long {
            val id = (items.value.maxOfOrNull { it.id } ?: 0L) + 1L
            items.value = items.value + deletion.copy(id = id)
            return id
        }
        override suspend fun deleteByIds(ids: List<Long>) {
            val set = ids.toSet()
            items.value = items.value.filterNot { it.id in set }
        }
        override suspend fun clearAll() {
            items.value = emptyList()
        }
    }

    private class FakeDiagnosticDao : DiagnosticDao {
        private val logs = MutableStateFlow<List<DiagnosticLogEntity>>(emptyList())
        override fun getAllLogs(): Flow<List<DiagnosticLogEntity>> = logs
        override suspend fun insertLog(log: DiagnosticLogEntity): Long {
            val id = (logs.value.maxOfOrNull { it.id } ?: 0L) + 1L
            logs.value = logs.value + log.copy(id = id)
            return id
        }
        override fun getCountByEventType(eventType: String): Flow<Int> = logs.map { list -> list.count { it.eventType == eventType } }
        override suspend fun clearAll() {
            logs.value = emptyList()
        }
    }
}
