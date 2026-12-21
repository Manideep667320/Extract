package com.extract.whatsappcollector.di

import android.content.Context
import com.extract.whatsappcollector.auth.AuthTokenProvider
import com.extract.whatsappcollector.auth.FirebaseAuthManager
import com.extract.whatsappcollector.core.Constants
import com.extract.whatsappcollector.core.DefaultDispatcherProvider
import com.extract.whatsappcollector.core.DispatcherProvider
import com.extract.whatsappcollector.data.local.AppDatabase
import com.extract.whatsappcollector.data.local.DiscoveryPreferences
import com.extract.whatsappcollector.data.local.SharedPrefsDiscoveryPreferences
import com.extract.whatsappcollector.data.local.SharedPrefsSyncPreferences
import com.extract.whatsappcollector.data.local.SyncPreferences
import com.extract.whatsappcollector.data.local.dao.DiagnosticDao
import com.extract.whatsappcollector.data.local.dao.DiscoveredGroupDao
import com.extract.whatsappcollector.data.local.dao.KnowledgeItemDao
import com.extract.whatsappcollector.data.local.dao.MessageDao
import com.extract.whatsappcollector.data.local.dao.PendingDeletionDao
import com.extract.whatsappcollector.data.local.dao.TargetGroupDao
import com.extract.whatsappcollector.data.remote.AuthHeaderInterceptor
import com.extract.whatsappcollector.data.remote.DynamicBaseUrlInterceptor
import com.extract.whatsappcollector.data.remote.ExtractApiService
import com.extract.whatsappcollector.data.remote.FirebaseTokenAuthenticator
import com.extract.whatsappcollector.data.repository.DiagnosticRepositoryImpl
import com.extract.whatsappcollector.data.repository.GroupRepositoryImpl
import com.extract.whatsappcollector.data.repository.KnowledgeRepositoryImpl
import com.extract.whatsappcollector.data.repository.MessageRepositoryImpl
import com.extract.whatsappcollector.domain.repository.DiagnosticRepository
import com.extract.whatsappcollector.domain.repository.GroupRepository
import com.extract.whatsappcollector.domain.repository.KnowledgeRepository
import com.extract.whatsappcollector.domain.repository.MessageRepository
import com.extract.whatsappcollector.domain.usecase.CorpusImporter
import com.extract.whatsappcollector.service.dedup.NotificationDeduplicator
import com.extract.whatsappcollector.sync.DeadlineReminderScheduler
import com.extract.whatsappcollector.sync.SyncEngine
import com.extract.whatsappcollector.sync.SyncScheduler
import com.extract.whatsappcollector.sync.WorkManagerDeadlineReminderScheduler
import com.extract.whatsappcollector.sync.WorkManagerSyncScheduler
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase {
        return AppDatabase.getInstance(context)
    }

    @Provides
    fun provideMessageDao(database: AppDatabase): MessageDao = database.messageDao()

    @Provides
    fun provideTargetGroupDao(database: AppDatabase): TargetGroupDao = database.targetGroupDao()

    @Provides
    fun provideDiagnosticDao(database: AppDatabase): DiagnosticDao = database.diagnosticDao()

    @Provides
    fun provideDiscoveredGroupDao(database: AppDatabase): DiscoveredGroupDao = database.discoveredGroupDao()

    @Provides
    fun providePendingDeletionDao(database: AppDatabase): PendingDeletionDao = database.pendingDeletionDao()

    @Provides
    fun provideKnowledgeItemDao(database: AppDatabase): KnowledgeItemDao = database.knowledgeItemDao()

    @Provides
    @Singleton
    fun provideDiscoveryPreferences(@ApplicationContext context: Context): DiscoveryPreferences {
        return SharedPrefsDiscoveryPreferences(context)
    }

    @Provides
    @Singleton
    fun provideSyncPreferences(@ApplicationContext context: Context): SyncPreferences {
        return SharedPrefsSyncPreferences(context)
    }

    @Provides
    @Singleton
    fun provideAuthTokenProvider(@ApplicationContext context: Context): AuthTokenProvider {
        return FirebaseAuthManager(context)
    }

    @Provides
    @Singleton
    fun provideDispatcherProvider(): DispatcherProvider = DefaultDispatcherProvider()

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(
        syncPreferences: SyncPreferences,
        authTokenProvider: AuthTokenProvider
    ): OkHttpClient {
        return OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(DynamicBaseUrlInterceptor(syncPreferences))
            .addInterceptor(AuthHeaderInterceptor(syncPreferences, authTokenProvider))
            .authenticator(FirebaseTokenAuthenticator(authTokenProvider))
            .build()
    }

    @Provides
    @Singleton
    fun provideRetrofit(okHttpClient: OkHttpClient, json: Json): Retrofit {
        return Retrofit.Builder()
            .baseUrl(Constants.DEFAULT_BACKEND_BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(json.asConverterFactory("application/json; charset=UTF8".toMediaType()))
            .build()
    }

    @Provides
    @Singleton
    fun provideExtractApiService(retrofit: Retrofit): ExtractApiService {
        return retrofit.create(ExtractApiService::class.java)
    }

    @Provides
    @Singleton
    fun provideMessageRepository(
        messageDao: MessageDao,
        pendingDeletionDao: PendingDeletionDao,
        targetGroupDao: TargetGroupDao,
        knowledgeItemDao: KnowledgeItemDao
    ): MessageRepository {
        return MessageRepositoryImpl(messageDao, pendingDeletionDao, targetGroupDao, knowledgeItemDao)
    }

    @Provides
    @Singleton
    fun provideDeadlineReminderScheduler(@ApplicationContext context: Context): DeadlineReminderScheduler {
        return WorkManagerDeadlineReminderScheduler(context)
    }

    @Provides
    @Singleton
    fun provideKnowledgeRepository(
        apiService: ExtractApiService,
        knowledgeItemDao: KnowledgeItemDao,
        messageDao: MessageDao,
        authTokenProvider: AuthTokenProvider,
        syncPreferences: SyncPreferences,
        reminderScheduler: DeadlineReminderScheduler,
        dispatchers: DispatcherProvider
    ): KnowledgeRepository {
        return KnowledgeRepositoryImpl(
            apiService = apiService,
            knowledgeItemDao = knowledgeItemDao,
            messageDao = messageDao,
            authTokenProvider = authTokenProvider,
            syncPreferences = syncPreferences,
            reminderScheduler = reminderScheduler,
            dispatchers = dispatchers
        )
    }

    @Provides
    @Singleton
    fun provideGroupRepository(
        groupDao: TargetGroupDao,
        messageDao: MessageDao,
        discoveredGroupDao: DiscoveredGroupDao,
        discoveryPreferences: DiscoveryPreferences,
        pendingDeletionDao: PendingDeletionDao
    ): GroupRepository {
        return GroupRepositoryImpl(
            groupDao = groupDao,
            messageDao = messageDao,
            discoveredGroupDao = discoveredGroupDao,
            discoveryPreferences = discoveryPreferences,
            pendingDeletionDao = pendingDeletionDao
        )
    }

    @Provides
    @Singleton
    fun provideDiagnosticRepository(diagnosticDao: DiagnosticDao): DiagnosticRepository {
        return DiagnosticRepositoryImpl(diagnosticDao)
    }

    @Provides
    @Singleton
    fun provideNotificationDeduplicator(messageRepository: MessageRepository): NotificationDeduplicator {
        return NotificationDeduplicator(messageRepository)
    }

    @Provides
    @Singleton
    fun provideSyncScheduler(@ApplicationContext context: Context): SyncScheduler {
        return WorkManagerSyncScheduler(context)
    }

    @Provides
    @Singleton
    fun provideSyncEngine(
        apiService: ExtractApiService,
        messageDao: MessageDao,
        targetGroupDao: TargetGroupDao,
        pendingDeletionDao: PendingDeletionDao,
        diagnosticDao: DiagnosticDao,
        syncPreferences: SyncPreferences,
        authTokenProvider: AuthTokenProvider
    ): SyncEngine {
        return SyncEngine(
            apiService = apiService,
            messageDao = messageDao,
            targetGroupDao = targetGroupDao,
            pendingDeletionDao = pendingDeletionDao,
            diagnosticDao = diagnosticDao,
            syncPreferences = syncPreferences,
            authTokenProvider = authTokenProvider
        )
    }

    @Provides
    @Singleton
    fun provideCorpusImporter(
        messageRepository: MessageRepository,
        groupRepository: GroupRepository,
        diagnosticRepository: DiagnosticRepository,
        deduplicator: NotificationDeduplicator,
        dispatchers: DispatcherProvider,
        syncScheduler: SyncScheduler
    ): CorpusImporter {
        return CorpusImporter(
            messageRepository = messageRepository,
            groupRepository = groupRepository,
            diagnosticRepository = diagnosticRepository,
            deduplicator = deduplicator,
            dispatchers = dispatchers,
            syncScheduler = syncScheduler
        )
    }
}
