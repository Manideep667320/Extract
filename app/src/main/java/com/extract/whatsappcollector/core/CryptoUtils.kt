package com.extract.whatsappcollector.core

import java.security.MessageDigest

object CryptoUtils {
    /**
     * Generates a SHA-256 fingerprint for deduplicating incoming WhatsApp messages.
     * Incorporates Group Name, Sender Name, Message Text, and Timestamp.
     */
    fun computeFingerprint(
        groupName: String,
        senderName: String,
        messageText: String,
        timestamp: Long
    ): String {
        val raw = "$groupName|$senderName|$messageText|$timestamp"
        val bytes = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
