package com.extract.whatsappcollector.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.extract.whatsappcollector.auth.AuthState
import com.extract.whatsappcollector.auth.AuthTokenProvider
import com.extract.whatsappcollector.core.DispatcherProvider
import com.extract.whatsappcollector.data.local.AppDatabase
import com.extract.whatsappcollector.data.local.InMemorySyncPreferences
import com.extract.whatsappcollector.data.local.SyncSettingsState
import com.extract.whatsappcollector.data.local.entity.MessageEntity
import com.extract.whatsappcollector.data.remote.AuthHeaderInterceptor
import com.extract.whatsappcollector.data.remote.DynamicBaseUrlInterceptor
import com.extract.whatsappcollector.data.remote.ExtractApiService
import com.extract.whatsappcollector.data.repository.KnowledgeRepositoryImpl
import com.extract.whatsappcollector.sync.DeadlineReminderScheduler
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KnowledgeRepositoryImplTest {

    private lateinit var server: MockWebServer
    private lateinit var db: AppDatabase
    private lateinit var authProvider: FakeAuthProvider
    private lateinit var reminderScheduler: RecordingReminderScheduler
    private lateinit var repo: KnowledgeRepositoryImpl

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()

        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        val syncPrefs = InMemorySyncPreferences(
            SyncSettingsState(
                clientDeviceId = "dev-1",
                backendBaseUrl = server.url("/").toString(),
                cloudSyncEnabled = true
            )
        )
        authProvider = FakeAuthProvider("test-jwt")
        reminderScheduler = RecordingReminderScheduler()

        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
        val client = OkHttpClient.Builder()
            .addInterceptor(DynamicBaseUrlInterceptor(syncPrefs))
            .addInterceptor(AuthHeaderInterceptor(syncPrefs, authProvider))
            .build()
        val api = Retrofit.Builder()
            .baseUrl("http://10.0.2.2:8000/")
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json; charset=UTF8".toMediaType()))
            .build()
            .create(ExtractApiService::class.java)

        val testDispatchers = object : DispatcherProvider {
            override val main: CoroutineDispatcher = Dispatchers.Unconfined
            override val io: CoroutineDispatcher = Dispatchers.Unconfined
            override val default: CoroutineDispatcher = Dispatchers.Unconfined
        }

        repo = KnowledgeRepositoryImpl(
            apiService = api,
            knowledgeItemDao = db.knowledgeItemDao(),
            messageDao = db.messageDao(),
            authTokenProvider = authProvider,
            syncPreferences = syncPrefs,
            reminderScheduler = reminderScheduler,
            dispatchers = testDispatchers
        )
    }

    @After
    fun tearDown() {
        db.close()
        server.shutdown()
    }

    @Test
    fun refreshFeed_detail_and_savedReminderLifecycle() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "items": [
                    {
                      "id": "ki-101",
                      "category": "JOB_INTERNSHIP",
                      "subcategory": "INTERNSHIP",
                      "title": "AI Intern at HorizonLabs",
                      "summary": "Summer AI internship with 20,000 stipend.",
                      "organization": "HorizonLabs",
                      "location": "Remote",
                      "deadline_at": "2026-12-30T23:59:00Z",
                      "url": "https://jobs.horizon.ai/ai-intern",
                      "status": "ACTIVE",
                      "validation_quality": "VERIFIED",
                      "category_attributes": {"compensation": "₹20,000/mo", "eligibility": "Final-year"},
                      "unknown_fields": [],
                      "extraction_version": "hybrid-v1",
                      "source_count": 2,
                      "source_names": ["AI Placements"],
                      "is_saved": false,
                      "created_at": "2026-12-10T10:00:00Z",
                      "updated_at": "2026-12-10T10:05:00Z"
                    }
                  ],
                  "next_cursor": null
                }
                """.trimIndent()
            )
        )

        val refreshRes = repo.refreshFeed()
        assertTrue(refreshRes.isSuccess)
        assertEquals(1, refreshRes.getOrNull())

        val feed = repo.observeFeed().first()
        assertEquals(1, feed.size)
        val item = feed.single()
        assertEquals("HorizonLabs", item.organization)
        assertEquals("₹20,000/mo", item.categoryAttributes["compensation"])
        assertEquals(2, item.sourceCount)

        // Fetch full provenance detail
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "id": "ki-101",
                  "category": "JOB_INTERNSHIP",
                  "title": "AI Intern at HorizonLabs",
                  "summary": "Summer AI internship with 20,000 stipend.",
                  "organization": "HorizonLabs",
                  "status": "ACTIVE",
                  "validation_quality": "VERIFIED",
                  "category_attributes": {"compensation": "₹20,000/mo"},
                  "unknown_fields": [],
                  "extraction_version": "hybrid-v1",
                  "source_count": 1,
                  "source_names": ["AI Placements"],
                  "is_saved": false,
                  "created_at": "2026-12-10T10:00:00Z",
                  "updated_at": "2026-12-10T10:05:00Z",
                  "update_history": [{"changed_at":"2026-12-10T10:05:00Z","field":"compensation","old_value":null,"new_value":"₹20,000/mo"}],
                  "sources": [
                    {
                      "message_id": "m-1",
                      "source_id": "s-1",
                      "source_name": "AI Placements",
                      "sender_name": "Coordinator",
                      "message_text": "Apply for AI Intern at HorizonLabs stipend 20,000",
                      "source_type": "NOTIFICATION",
                      "contribution_type": "PRIMARY",
                      "message_timestamp": "2026-12-10T10:00:00Z"
                    }
                  ]
                }
                """.trimIndent()
            )
        )
        val detail = repo.getDetail("ki-101").getOrThrow()
        assertEquals(1, detail.provenance.size)
        assertEquals("PRIMARY", detail.provenance.single().contributionType)
        assertEquals(1, detail.updateHistory.size)

        // Save with note + reminder schedules local alarm & sends PUT /api/v1/saved/ki-101
        val futureTs = System.currentTimeMillis() + 3_600_000L
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "knowledge_item_id": "ki-101",
                  "notes": "Prepare portfolio",
                  "reminder_at": "2026-12-11T09:00:00Z",
                  "saved_at": "2026-12-10T10:10:00Z",
                  "item": {
                    "id": "ki-101",
                    "category": "JOB_INTERNSHIP",
                    "title": "AI Intern at HorizonLabs",
                    "summary": "Summer AI internship with 20,000 stipend.",
                    "status": "ACTIVE",
                    "validation_quality": "VERIFIED",
                    "created_at": "2026-12-10T10:00:00Z",
                    "updated_at": "2026-12-10T10:05:00Z"
                  }
                }
                """.trimIndent()
            )
        )
        repo.setSaved(detail, saved = true, notes = "Prepare portfolio", reminderAt = futureTs)
        assertEquals(listOf("ki-101"), reminderScheduler.scheduledIds)

        val savedItems = repo.observeSavedItems().first()
        assertEquals(1, savedItems.size)
        assertEquals("Prepare portfolio", savedItems.single().savedNotes)

        // Unsave cancels local reminder
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        repo.setSaved(savedItems.single(), saved = false)
        assertEquals(listOf("ki-101"), reminderScheduler.cancelledIds)
        assertTrue(repo.observeSavedItems().first().isEmpty())
    }

    @Test
    fun offlineFallback_extractsLocalRulePreviewsAndSearchesLocally() = runBlocking {
        authProvider.token = null // offline / unauthenticated
        db.messageDao().insertMessage(
            MessageEntity(
                sourceId = "src-local",
                groupName = "Campus Internships",
                senderName = "Alice",
                messageText = "Backend Intern opening at DevFlow! Stipend ₹18,000/month. Apply at https://devflow.io/careers",
                normalizedText = "Backend Intern opening at DevFlow! Stipend ₹18,000/month. Apply at https://devflow.io/careers",
                timestamp = 1700000000000L,
                capturedAt = 1700000000000L,
                notificationKey = "k-devflow",
                fingerprint = "fp-devflow"
            )
        )

        val res = repo.refreshFeed()
        assertTrue(res.isSuccess)
        assertEquals(1, res.getOrNull())

        val feed = repo.observeFeed().first()
        assertEquals(1, feed.size)
        assertTrue(feed.single().isLocalFallback)
        assertEquals("JOB_INTERNSHIP", feed.single().category)
        assertEquals("https://devflow.io/careers", feed.single().url)
        assertNotNull(feed.single().categoryAttributes["compensation"])

        val search = repo.search("DevFlow", includeMessages = true)
        assertTrue(search.isOfflineFallback)
        assertEquals(1, search.items.size)
        assertEquals(1, search.matchingMessages.size)
        assertFalse(search.items.single().isSaved)
    }

    @Test
    fun categoryFilteredRefresh_preservesOtherCategories_and_setSavedFailureRevertsLocalState() = runBlocking {
        // Seed remote items from two categories
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "items": [
                    {
                      "id": "ki-job",
                      "category": "JOB_INTERNSHIP",
                      "title": "Job Item",
                      "summary": "Role summary",
                      "status": "ACTIVE",
                      "validation_quality": "VERIFIED",
                      "created_at": "2026-12-10T10:00:00Z",
                      "updated_at": "2026-12-10T10:05:00Z"
                    },
                    {
                      "id": "ki-hack",
                      "category": "HACKATHON_EVENT",
                      "title": "Hackathon Item",
                      "summary": "Hackathon summary",
                      "status": "ACTIVE",
                      "validation_quality": "VERIFIED",
                      "created_at": "2026-12-10T10:00:00Z",
                      "updated_at": "2026-12-10T10:06:00Z"
                    }
                  ],
                  "next_cursor": null
                }
                """.trimIndent()
            )
        )
        assertTrue(repo.refreshFeed().isSuccess)
        assertEquals(2, repo.observeFeed().first().size)

        // Category-filtered refresh must NOT wipe HACKATHON_EVENT from Room
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "items": [
                    {
                      "id": "ki-job-2",
                      "category": "JOB_INTERNSHIP",
                      "title": "Updated Job Item",
                      "summary": "New role summary",
                      "status": "ACTIVE",
                      "validation_quality": "VERIFIED",
                      "created_at": "2026-12-10T11:00:00Z",
                      "updated_at": "2026-12-10T11:05:00Z"
                    }
                  ],
                  "next_cursor": null
                }
                """.trimIndent()
            )
        )
        assertTrue(repo.refreshFeed(category = "JOB_INTERNSHIP").isSuccess)
        val afterFiltered = repo.observeFeed().first().associateBy { it.id }
        assertTrue(afterFiltered.containsKey("ki-hack"))
        assertTrue(afterFiltered.containsKey("ki-job-2"))
        assertFalse(afterFiltered.containsKey("ki-job"))

        // Remote save HTTP 500 reverts local bookmark & cancels reminder
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"detail":"err"}"""))
        val hackItem = afterFiltered.getValue("ki-hack")
        val saveRes = repo.setSaved(hackItem, saved = true, notes = "Check later", reminderAt = System.currentTimeMillis() + 60_000L)
        assertTrue(saveRes.isFailure)
        assertFalse(repo.getCachedItem("ki-hack")!!.isSaved)
        assertEquals(listOf("ki-hack"), reminderScheduler.cancelledIds)
    }

    @Test
    fun search_supportsMultiWordTokens_deadlineFilter_and_remoteEmptyLocalFallback() = runBlocking {
        // Remote search succeeds with empty results while local captured messages match
        db.messageDao().insertMessage(
            MessageEntity(
                sourceId = "src-1",
                groupName = "CSE Placements",
                senderName = "Coordinator",
                messageText = "Android Intern at AcmeCorp Bengaluru stipend ₹25,000/month. Apply at https://acme.jobs/android",
                normalizedText = "Android Intern at AcmeCorp Bengaluru stipend ₹25,000/month. Apply at https://acme.jobs/android",
                timestamp = System.currentTimeMillis(),
                capturedAt = System.currentTimeMillis(),
                notificationKey = "k-acme",
                fingerprint = "fp-acme"
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"items": [], "matching_messages": [], "next_cursor": null}"""
            )
        )

        val multiWordRes = repo.search(query = "AcmeCorp stipend", includeMessages = true)
        assertEquals(1, multiWordRes.items.size)
        assertEquals(1, multiWordRes.matchingMessages.size)
        assertFalse(multiWordRes.isOfflineFallback)

        // When offline, deadlineWithinDays must filter out items without upcoming deadlines
        authProvider.token = null
        val dueSoonRes = repo.search(query = "AcmeCorp", deadlineWithinDays = 7, includeMessages = false)
        assertTrue(dueSoonRes.isOfflineFallback)
        assertEquals(0, dueSoonRes.items.size)
    }

    private class FakeAuthProvider(var token: String?) : AuthTokenProvider {
        private val _state = MutableStateFlow<AuthState>(AuthState.SignedOut)
        override val authState: StateFlow<AuthState> = _state.asStateFlow()
        override suspend fun getFreshIdToken(forceRefresh: Boolean): String? = token
        override suspend fun signInWithGoogle(activityContext: Context): Result<AuthState.SignedIn> =
            Result.failure(UnsupportedOperationException())
        override suspend fun signOut(context: Context) = Unit
        override fun refreshAuthState() = Unit
    }

    private class RecordingReminderScheduler : DeadlineReminderScheduler {
        val scheduledIds = mutableListOf<String>()
        val cancelledIds = mutableListOf<String>()
        override fun scheduleReminder(itemId: String, title: String, organization: String?, triggerAtMillis: Long) {
            scheduledIds.add(itemId)
        }
        override fun cancelReminder(itemId: String) {
            cancelledIds.add(itemId)
        }
    }
}
