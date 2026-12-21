# WhatsApp Notification Collector PoC (Milestone 1)

A production-grade Android proof of concept built with **Kotlin**, **Jetpack Compose (Material 3)**, and **Room (SQLite)** for capturing, filtering, and deduplicating WhatsApp group notifications.

---

## Milestone 1 Objectives & Technical Implementation

| Requirement | How It Is Solved in Code |
| :--- | :--- |
| **Detects incoming WhatsApp notifications** | `WhatsAppNotificationListener` (`NotificationListenerService`) detects notifications from `com.whatsapp` and `com.whatsapp.w4b`. |
| **Identifies selected group notifications** | `WhatsAppParser` extracts `MessagingStyle.isGroupConversation` and `conversationTitle`. Verified against `target_groups` table in Room. |
| **Rejects unselected sources** | Messages from unmonitored groups or direct 1-on-1 chats are dropped and logged to `diagnostic_logs` table (`UNSELECTED_REJECTED` / `NON_GROUP_REJECTED`). |
| **Stores captured messages locally** | Jetpack Room database (`captured_messages` table) with reactive `Flow` feeds to Jetpack Compose UI. |
| **Handles duplicate notifications** | In-memory `LruCache` + SHA-256 fingerprint (`group\|sender\|text\|timestamp`) + `UNIQUE` DB index prevents duplicate child and re-posted summary notifications. |
| **Demonstrates muted, hidden, interrupted notifications** | Dedicated **Diagnostics Screen** with live metrics and log stream for `MUTED_OR_SILENT`, `NOTIFICATION_INTERRUPTED`, `SUMMARY_BYPASSED`. |

---

## Architecture

```
[Android System StatusBar]
        │
        ▼ (onNotificationPosted)
[WhatsAppNotificationListener]
        │
        ├─► [WhatsAppParser] ── (Extracts group, sender, text, importance)
        │
        ├─► [Group Filtering] ── (Rejects unselected groups or 1-on-1s)
        │
        ├─► [NotificationDeduplicator] ── (SHA-256 Fingerprint + LRU Cache)
        │
        ├─► [Room Database (AppDatabase)] ── (Stores captured messages & diagnostic events)
        │
        ▼ (Flow reactive stream)
[Jetpack Compose UI]
   ├── Tab 1: Messages (Feed with group filter chips)
   ├── Tab 2: Groups (Whitelist manager: add, pause, remove)
   └── Tab 3: Diagnostics (Edge case inspector & permissions)
```

---

## Edge Case Explanations (Muted, Hidden, Interrupted)

1. **Muted with "Show Notifications" enabled in WhatsApp**:
   * WhatsApp posts the notification to Android's status bar, but sets priority to `IMPORTANCE_LOW` (or silent).
   * The listener captures the message, persists it, and flags it as `isSilentOrMuted = true` (logged as `MUTED_OR_SILENT`).
2. **Muted with "Show Notifications" disabled in WhatsApp**:
   * WhatsApp suppresses notification generation entirely.
   * **OS Behavior**: Android's `NotificationListenerService` never receives an event. This is documented and demonstrated in the app's Diagnostics view.
3. **App in Foreground (Active Group Chat Open on Screen)**:
   * When the user is actively inside the WhatsApp chat screen, WhatsApp does not post a system notification.
4. **Interrupted / Dismissed Notifications**:
   * When a notification is dismissed by the user or read, Android invokes `onNotificationRemoved()`.
   * Logged in diagnostics as `NOTIFICATION_INTERRUPTED`.

---

## How to Run & Verify

1. Open project in **Android Studio** (Hedgehog, Iguana, Koala, or Ladybug).
2. Sync Gradle dependencies.
3. Deploy to an Android device or emulator running **Android 8.0 (API 26) through Android 14 (API 34)**.
4. On first launch, navigate to **Diagnostics** tab and tap **"Open Notification Settings"** to grant notification access.
5. In the **Groups** tab, add your target WhatsApp group name (e.g. `Dev Team`).
6. Send test messages to that group in WhatsApp to observe real-time capture and deduplication.
