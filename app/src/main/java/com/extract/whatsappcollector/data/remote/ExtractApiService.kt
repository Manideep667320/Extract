package com.extract.whatsappcollector.data.remote

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

interface ExtractApiService {

    @PUT("api/v1/devices/me")
    suspend fun registerDevice(
        @Body body: RegisterDeviceRequestDto
    ): Response<DeviceResponseDto>

    @POST("api/v1/sources/sync")
    suspend fun syncSources(
        @Body body: SourceSyncRequestDto
    ): Response<SourceSyncResponseDto>

    @POST("api/v1/messages/deletions")
    suspend fun sendDeletions(
        @Body body: MessageDeletionRequestDto
    ): Response<MessageDeletionResponseDto>

    @POST("api/v1/messages/batch")
    suspend fun uploadMessageBatch(
        @Header("Idempotency-Key") idempotencyKey: String,
        @Body body: BatchUploadRequestDto
    ): Response<BatchUploadResponseDto>

    @DELETE("api/v1/sources/{clientSourceId}")
    suspend fun deleteSource(
        @Path("clientSourceId") clientSourceId: String
    ): Response<Unit>

    @DELETE("api/v1/account")
    suspend fun deleteAccount(): Response<Unit>

    @GET("api/v1/knowledge/feed")
    suspend fun getKnowledgeFeed(
        @Query("limit") limit: Int = 40,
        @Query("cursor") cursor: String? = null,
        @Query("category") category: String? = null,
        @Query("status") status: String? = "ACTIVE",
        @Query("deadline_within_days") deadlineWithinDays: Int? = null
    ): Response<KnowledgeFeedResponseDto>

    @GET("api/v1/search")
    suspend fun searchKnowledge(
        @Query("q") query: String? = null,
        @Query("category") category: String? = null,
        @Query("status") status: String? = null,
        @Query("source_id") sourceId: String? = null,
        @Query("deadline_within_days") deadlineWithinDays: Int? = null,
        @Query("include_messages") includeMessages: Boolean = true,
        @Query("limit") limit: Int = 30
    ): Response<KnowledgeSearchResponseDto>

    @GET("api/v1/knowledge/{knowledgeItemId}")
    suspend fun getKnowledgeDetail(
        @Path("knowledgeItemId") knowledgeItemId: String
    ): Response<KnowledgeDetailResponseDto>

    @GET("api/v1/saved")
    suspend fun getSavedItems(
        @Query("limit") limit: Int = 50
    ): Response<SavedListResponseDto>

    @PUT("api/v1/saved/{knowledgeItemId}")
    suspend fun saveKnowledgeItem(
        @Path("knowledgeItemId") knowledgeItemId: String,
        @Body body: SaveItemRequestDto
    ): Response<SavedItemResponseDto>

    @DELETE("api/v1/saved/{knowledgeItemId}")
    suspend fun removeSavedItem(
        @Path("knowledgeItemId") knowledgeItemId: String
    ): Response<Unit>

    @POST("api/v1/knowledge/{knowledgeItemId}/feedback")
    suspend fun submitFeedback(
        @Path("knowledgeItemId") knowledgeItemId: String,
        @Body body: FeedbackRequestDto
    ): Response<FeedbackEntryResponseDto>
}
