package com.extract.whatsappcollector.service

import com.extract.whatsappcollector.service.parser.WhatsAppChatExportParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class WhatsAppChatExportParserTest {

    @Test
    fun parse_handlesStandardMultilineAndSystemMessages() {
        val export = """
            18/03/2026, 09:15 - Messages and calls are end-to-end encrypted.
            18/03/2026, 09:16 - Alice created group "Engineering Sync"
            18/03/2026, 09:17 - Alice: Morning everyone!
            Let's check the release checklist.
            18/03/2026, 09:18 - Bob: Looks good to me.
        """.trimIndent()

        val result = WhatsAppChatExportParser.parse(export, zoneId = ZoneOffset.UTC)

        assertEquals("Engineering Sync", result.detectedGroupName)
        assertEquals(2, result.systemMessagesSkipped)
        assertEquals(2, result.messages.size)
        assertEquals("Alice", result.messages[0].senderName)
        assertEquals("Morning everyone!\nLet's check the release checklist.", result.messages[0].messageText)
        assertEquals("Bob", result.messages[1].senderName)
        assertEquals("Looks good to me.", result.messages[1].messageText)
        assertTrue(result.messages[1].timestamp > result.messages[0].timestamp)
    }

    @Test
    fun parse_handles12HourNarrowNbspAndBracketedFormats() {
        val export = """
            [1/24/2026, 2:05:10${'\u202F'}PM] ${'\u200E'}Carol: Deployed v2.1
            1/24/2026, 2:06${'\u202F'}pm - Dave: Verified in staging
        """.trimIndent()

        val result = WhatsAppChatExportParser.parse(
            rawText = export,
            hintFileName = "WhatsApp Chat with Product Ops.txt",
            zoneId = ZoneOffset.UTC
        )

        assertEquals("Product Ops", result.detectedGroupName)
        assertEquals(2, result.messages.size)
        assertEquals("Carol", result.messages[0].senderName)
        assertEquals("Deployed v2.1", result.messages[0].messageText)
        assertEquals("Dave", result.messages[1].senderName)
        assertEquals("Verified in staging", result.messages[1].messageText)
    }

    @Test
    fun readExportStream_extractsTxtFromZipArchive() {
        val chatContent = "12/01/2026, 10:30 - Alice: Hello from zip"
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zip ->
            zip.putNextEntry(ZipEntry("_chat.txt"))
            zip.write(chatContent.toByteArray(StandardCharsets.UTF_8))
            zip.closeEntry()
        }

        val (extractedText, detectedGroup) = WhatsAppChatExportParser.readExportStream(
            inputStream = ByteArrayInputStream(baos.toByteArray()),
            fileName = "WhatsApp Chat with Design Team.zip",
            mimeType = "application/zip"
        )

        assertEquals(chatContent, extractedText)
        assertEquals("Design Team", detectedGroup)
    }

    @Test
    fun parseSharedSnippet_parsesSenderPrefixAndSubject() {
        val result = WhatsAppChatExportParser.parseSharedSnippet(
            rawText = "Recruiter: Backend Intern role open https://jobs.example.com/123",
            subject = "Placements Group"
        )

        assertEquals("Placements Group", result.detectedGroupName)
        assertEquals(1, result.messages.size)
        assertEquals("Recruiter", result.messages[0].senderName)
        assertEquals("Backend Intern role open https://jobs.example.com/123", result.messages[0].messageText)
    }

    @Test
    fun parseSharedSnippet_handlesUrlOnlyAndTimestampedFallback() {
        val plainUrlResult = WhatsAppChatExportParser.parseSharedSnippet(
            rawText = "https://hackathon.example.org/register"
        )
        assertEquals(1, plainUrlResult.messages.size)
        assertEquals("Shared Message", plainUrlResult.messages[0].senderName)
        assertEquals("https://hackathon.example.org/register", plainUrlResult.messages[0].messageText)

        val formattedResult = WhatsAppChatExportParser.parseSharedSnippet(
            rawText = "18/03/2026, 09:17 - Alice: Summer Internship open!",
            subject = null
        )
        assertEquals(1, formattedResult.messages.size)
        assertEquals("Alice", formattedResult.messages[0].senderName)
        assertEquals("Summer Internship open!", formattedResult.messages[0].messageText)
    }
}
