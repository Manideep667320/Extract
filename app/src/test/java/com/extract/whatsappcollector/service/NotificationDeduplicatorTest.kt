package com.extract.whatsappcollector.service

import com.extract.whatsappcollector.core.CryptoUtils
import com.extract.whatsappcollector.domain.model.CapturedMessage
import com.extract.whatsappcollector.domain.repository.MessageRepository
import com.extract.whatsappcollector.service.dedup.NotificationDeduplicator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationDeduplicatorTest {

    @Test
    fun testComputeFingerprint_identicalMessagesYieldSameHash() {
        val hash1 = CryptoUtils.computeFingerprint("GroupA", "Alice", "Hello World", 1700000000L)
        val hash2 = CryptoUtils.computeFingerprint("GroupA", "Alice", "Hello World", 1700000000L)
        assertEquals(hash1, hash2)
    }

    @Test
    fun testComputeFingerprint_differentTimestampsYieldDifferentHash() {
        val hash1 = CryptoUtils.computeFingerprint("GroupA", "Alice", "Hello World", 1700000000L)
        val hash2 = CryptoUtils.computeFingerprint("GroupA", "Alice", "Hello World", 1700000001L)
        assertNotEquals(hash1, hash2)
    }

    @Test
    fun testComputeFingerprint_differentSendersYieldDifferentHash() {
        val hash1 = CryptoUtils.computeFingerprint("GroupA", "Alice", "Hello World", 1700000000L)
        val hash2 = CryptoUtils.computeFingerprint("GroupA", "Bob", "Hello World", 1700000000L)
        assertNotEquals(hash1, hash2)
    }

    @Test
    fun tryAcquire_blocksDuplicatesAndRecoversOnException() = runBlocking {
        var shouldThrow = true
        val existing = mutableSetOf("already_in_db")
        val repo = object : MessageRepository {
            override fun getAllMessages(): Flow<List<CapturedMessage>> = flowOf(emptyList())
            override fun getMessagesForGroup(groupName: String): Flow<List<CapturedMessage>> = flowOf(emptyList())
            override suspend fun insertMessage(message: CapturedMessage): Long = 1L
            override suspend fun insertMessages(messages: List<CapturedMessage>): List<Long> = emptyList()
            override suspend fun hasMessageFingerprint(fingerprint: String): Boolean {
                if (shouldThrow) throw IllegalStateException("DB busy")
                return fingerprint in existing
            }
            override suspend fun deleteMessage(id: Long) {}
            override suspend fun deleteMessagesForGroup(groupName: String) {}
            override suspend fun clearAllMessages() {}
            override fun getMessageCount(): Flow<Int> = flowOf(0)
            override fun getMessageCountBySource(source: String): Flow<Int> = flowOf(0)
            override fun getSyncCountByStatus(syncStatus: String): Flow<Int> = flowOf(0)
            override fun getPendingDeletionCount(): Flow<Int> = flowOf(0)
        }

        val deduplicator = NotificationDeduplicator(repo, cacheCapacity = 10)

        var threw = false
        try {
            deduplicator.tryAcquire("fp_new")
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue(threw)

        shouldThrow = false
        assertTrue(deduplicator.tryAcquire("fp_new"))
        assertFalse(deduplicator.tryAcquire("fp_new"))
        assertFalse(deduplicator.tryAcquire("already_in_db"))
    }
}
