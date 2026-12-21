package com.extract.whatsappcollector.core

object Constants {
    const val PACKAGE_WHATSAPP = "com.whatsapp"
    const val PACKAGE_WHATSAPP_BUSINESS = "com.whatsapp.w4b"

    val TARGET_PACKAGES = setOf(PACKAGE_WHATSAPP, PACKAGE_WHATSAPP_BUSINESS)

    // Message Sources
    const val SOURCE_NOTIFICATION = "NOTIFICATION"
    const val SOURCE_CHAT_EXPORT = "CHAT_EXPORT"
    const val SOURCE_SHARED = "SHARED"

    // Sync States (Room v3/v4 outbox)
    const val SYNC_PENDING = "PENDING"
    const val SYNC_SYNCED = "SYNCED"
    const val SYNC_FAILED = "FAILED"

    // Deletion Tombstone Scopes
    const val DELETION_SCOPE_MESSAGE = "MESSAGE"
    const val DELETION_SCOPE_SOURCE = "SOURCE"
    const val DELETION_SCOPE_WIPE_ALL = "WIPE_ALL"

    // Default Cloud Backend URL (overridable in SyncPreferences)
    const val DEFAULT_BACKEND_BASE_URL = "https://extract-5iz7.onrender.com/"

    // Diagnostic Event Types
    const val EVENT_MESSAGE_CAPTURED = "MESSAGE_CAPTURED"
    const val EVENT_CORPUS_IMPORTED = "CORPUS_IMPORTED"
    const val EVENT_DUPLICATE_DROPPED = "DUPLICATE_DROPPED"
    const val EVENT_UNSELECTED_REJECTED = "UNSELECTED_REJECTED"
    const val EVENT_NON_GROUP_REJECTED = "NON_GROUP_REJECTED"
    const val EVENT_LOW_IMPORTANCE_CHANNEL = "LOW_IMPORTANCE_CHANNEL"
    const val EVENT_SUMMARY_BYPASSED = "SUMMARY_NOTIFICATION_BYPASSED"
    const val EVENT_LISTENER_CONNECTED = "LISTENER_CONNECTED"
    const val EVENT_LISTENER_DISCONNECTED = "LISTENER_DISCONNECTED"
    const val EVENT_NOTIFICATION_REMOVED = "NOTIFICATION_REMOVED"
    const val EVENT_SYNC_COMPLETED = "SYNC_COMPLETED"
    const val EVENT_SYNC_FAILED = "SYNC_FAILED"
}
