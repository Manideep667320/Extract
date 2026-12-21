package com.extract.whatsappcollector.service

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.UserHandle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.test.core.app.ApplicationProvider
import com.extract.whatsappcollector.core.Constants
import com.extract.whatsappcollector.service.parser.NotificationListenerRankingHelper
import com.extract.whatsappcollector.service.parser.WhatsAppParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WhatsAppParserTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun testCleanGroupTitle_removesMessageCountSuffix() {
        assertEquals("Tech Lead Chat", WhatsAppParser.cleanGroupTitle("Tech Lead Chat (3 messages)"))
        assertEquals("Tech Lead Chat", WhatsAppParser.cleanGroupTitle("Tech Lead Chat (1 message)"))
        assertEquals("Tech Lead Chat", WhatsAppParser.cleanGroupTitle("Tech Lead Chat (2 unread messages)"))
        assertEquals("Marketing Team", WhatsAppParser.cleanGroupTitle("Marketing Team [4]"))
        assertEquals("Family Group", WhatsAppParser.cleanGroupTitle("Family Group"))
    }

    @Test
    fun testCleanGroupTitle_stripsDirectionalMarkers() {
        assertEquals("Engineering Team", WhatsAppParser.cleanGroupTitle("\u200EEngineering Team\u200F (5 messages)"))
        assertEquals("Design Sync", WhatsAppParser.cleanGroupTitle("\u202ADesign Sync\u202C"))
    }

    @Test
    fun parseAll_extractsMultiMessageGroupBurstFromMessagingStyle() {
        val me = Person.Builder().setName("Me").build()
        val alice = Person.Builder().setName("Alice").build()
        val bob = Person.Builder().setName("Bob").build()

        val style = NotificationCompat.MessagingStyle(me)
            .setGroupConversation(true)
            .setConversationTitle("Engineering Team (2 messages)")
            .addMessage("First internship link", 1700000001000L, alice)
            .addMessage("Second referral update", 1700000002000L, bob)

        val notification = NotificationCompat.Builder(context, "whatsapp_groups")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setStyle(style)
            .build()

        val sbn = buildSbn(notification, key = "0|com.whatsapp|1|tag|0")
        val payloads = WhatsAppParser.parseAll(sbn)

        assertEquals(2, payloads.size)
        assertTrue(payloads.all { it.isGroupConversation })
        assertEquals("Engineering Team", payloads[0].groupName)
        assertEquals("Alice", payloads[0].senderName)
        assertEquals("First internship link", payloads[0].messageText)
        assertEquals("Bob", payloads[1].senderName)
        assertEquals("Second referral update", payloads[1].messageText)
        assertFalse(payloads[0].isLowImportanceChannel)
    }

    @Test
    fun parseAll_flagsLowImportanceChannelAndSummary() {
        val me = Person.Builder().setName("Me").build()
        val alice = Person.Builder().setName("Alice").build()

        val style = NotificationCompat.MessagingStyle(me)
            .setGroupConversation(true)
            .setConversationTitle("Placements 2026")
            .addMessage("Apply before Friday", 1700000003000L, alice)

        val notification = NotificationCompat.Builder(context, "whatsapp_silent")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setStyle(style)
            .setGroupSummary(true)
            .build()

        val sbn = buildSbn(notification, key = "0|com.whatsapp|2|summary|0")
        val rankingHelper = object : NotificationListenerRankingHelper {
            override fun getImportance(key: String): Int = NotificationManager.IMPORTANCE_LOW
        }

        val payloads = WhatsAppParser.parseAll(sbn, rankingHelper)

        assertEquals(1, payloads.size)
        assertTrue(payloads[0].isSummary)
        assertTrue(payloads[0].isLowImportanceChannel)
        assertEquals(NotificationManager.IMPORTANCE_LOW, payloads[0].importance)
    }

    @Test
    fun parseAll_marksDirectOneOnOneAsNonGroup() {
        val me = Person.Builder().setName("Me").build()
        val sender = Person.Builder().setName("Charlie").build()

        val style = NotificationCompat.MessagingStyle(me)
            .setGroupConversation(false)
            .addMessage("Hey there", 1700000004000L, sender)

        val notification = NotificationCompat.Builder(context, "whatsapp_direct")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Charlie")
            .setStyle(style)
            .build()

        val sbn = buildSbn(notification, key = "0|com.whatsapp|3|direct|0")
        val payloads = WhatsAppParser.parseAll(sbn)

        assertEquals(1, payloads.size)
        assertFalse(payloads[0].isGroupConversation)
        assertEquals("", payloads[0].groupName)
    }

    @Test
    fun parseAll_ignoresOngoingServiceNotifications() {
        val notification = NotificationCompat.Builder(context, "whatsapp_service")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Backing up messages")
            .setOngoing(true)
            .build()

        val sbn = buildSbn(notification, key = "0|com.whatsapp|4|ongoing|0")
        val payloads = WhatsAppParser.parseAll(sbn)

        assertTrue(payloads.isEmpty())
    }

    @Suppress("DEPRECATION")
    private fun buildSbn(notification: Notification, key: String): StatusBarNotification {
        val userHandle = UserHandle.getUserHandleForUid(0)
        return StatusBarNotification(
            Constants.PACKAGE_WHATSAPP,
            Constants.PACKAGE_WHATSAPP,
            1,
            key,
            0,
            0,
            0,
            notification,
            userHandle,
            1700000000000L
        )
    }
}
