package com.extract.whatsappcollector.service.dedup

import com.extract.whatsappcollector.core.CryptoUtils
import com.extract.whatsappcollector.domain.repository.MessageRepository

class NotificationDeduplicator(
    private val messageRepository: MessageRepository,
    cacheCapacity: Int = 1000
) {
    // Thread-safe in-memory LRU cache to catch high-frequency re-posts atomically
    private val memoryCache = object : LinkedHashMap<String, Long>(cacheCapacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean {
            return size > cacheCapacity
        }
    }

    /**
     * Atomically checks if [fingerprint] is new (both in-memory and in Room SQLite)
     * and reserves it in the in-memory cache to prevent concurrent coroutine races.
     *
     * @return true if this is a brand-new message that should be inserted; false if duplicate.
     */
    suspend fun tryAcquire(fingerprint: String): Boolean {
        synchronized(memoryCache) {
            if (memoryCache.containsKey(fingerprint)) {
                return false
            }
            memoryCache[fingerprint] = System.currentTimeMillis()
        }
        return try {
            !messageRepository.hasMessageFingerprint(fingerprint)
        } catch (t: Throwable) {
            releaseFromMemory(fingerprint)
            throw t
        }
    }

    /**
     * Legacy check helper: checks memory cache then DB without modifying cache.
     */
    suspend fun isDuplicate(fingerprint: String): Boolean {
        synchronized(memoryCache) {
            if (memoryCache.containsKey(fingerprint)) {
                return true
            }
        }
        return messageRepository.hasMessageFingerprint(fingerprint)
    }

    fun recordInMemory(fingerprint: String) {
        synchronized(memoryCache) {
            memoryCache[fingerprint] = System.currentTimeMillis()
        }
    }

    fun releaseFromMemory(fingerprint: String) {
        synchronized(memoryCache) {
            memoryCache.remove(fingerprint)
        }
    }

    fun computeFingerprint(
        groupName: String,
        senderName: String,
        messageText: String,
        timestamp: Long
    ): String {
        return CryptoUtils.computeFingerprint(groupName, senderName, messageText, timestamp)
    }

    fun clearCache() {
        synchronized(memoryCache) {
            memoryCache.clear()
        }
    }
}
