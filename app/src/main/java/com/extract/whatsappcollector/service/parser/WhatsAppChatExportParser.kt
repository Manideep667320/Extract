package com.extract.whatsappcollector.service.parser

import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.zip.ZipInputStream

data class ParsedExportMessage(
    val senderName: String,
    val messageText: String,
    val timestamp: Long
)

data class ChatExportParseResult(
    val detectedGroupName: String?,
    val messages: List<ParsedExportMessage>,
    val systemMessagesSkipped: Int
)

object WhatsAppChatExportParser {

    private val BIDI_MARKERS_REGEX = Regex("[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]")
    private val NBSP_REGEX = Regex("[\\u00A0\\u202F]")

    // Matches: "12/01/2026, 10:30 - body", "1/12/26, 10:30:45 PM - body", "2026-01-12, 10:30 – body"
    private val STANDARD_LINE_REGEX = Regex(
        """^(\d{1,4}[./-]\d{1,2}[./-]\d{2,4}),?\s+(\d{1,2}:\d{2}(?::\d{2})?(?:\s*[ap]\.?m\.?)?)\s+[-–]\s+(.*)$""",
        RegexOption.IGNORE_CASE
    )

    // Matches: "[12/01/2026, 10:30:45] body" or "[1/12/26, 10:30:45 PM] body"
    private val BRACKET_LINE_REGEX = Regex(
        """^\[(\d{1,4}[./-]\d{1,2}[./-]\d{2,4}),?\s+(\d{1,2}:\d{2}(?::\d{2})?(?:\s*[ap]\.?m\.?)?)]\s+(.*)$""",
        RegexOption.IGNORE_CASE
    )

    private val FILE_GROUP_REGEX = Regex(
        """^WhatsApp\s+Chat\s+(?:with|-)\s+(.+?)(?:\.(?:txt|zip))?$""",
        RegexOption.IGNORE_CASE
    )

    private val CREATED_GROUP_REGEX = Regex(
        """created\s+group\s+[“"](.+?)[”"]""",
        RegexOption.IGNORE_CASE
    )

    private val CHANGED_SUBJECT_REGEX = Regex(
        """changed\s+the\s+(?:subject|group\s+name)(?:\s+from\s+[“"].+?[”"])?\s+to\s+[“"](.+?)[”"]""",
        RegexOption.IGNORE_CASE
    )

    private enum class DateOrder { DAY_FIRST, MONTH_FIRST, YEAR_FIRST }

    fun extractGroupNameFromFileName(fileName: String?): String? {
        if (fileName.isNullOrBlank()) return null
        val baseName = fileName.substringAfterLast('/').substringAfterLast('\\').trim()
        val match = FILE_GROUP_REGEX.find(baseName) ?: return null
        return WhatsAppParser.cleanGroupTitle(match.groupValues[1]).takeIf { it.isNotBlank() }
    }

    fun readExportStream(
        inputStream: InputStream,
        fileName: String? = null,
        mimeType: String? = null
    ): Pair<String, String?> {
        val isZip = fileName?.endsWith(".zip", ignoreCase = true) == true ||
            mimeType?.contains("zip", ignoreCase = true) == true

        if (isZip) {
            ZipInputStream(inputStream).use { zip ->
                var entry = zip.nextEntry
                var fallbackEntryName: String? = null
                while (entry != null) {
                    if (!entry.isDirectory && entry.name.endsWith(".txt", ignoreCase = true)) {
                        val content = zip.readBytes().toString(StandardCharsets.UTF_8)
                        val detectedFromEntry = extractGroupNameFromFileName(entry.name)
                        val detectedFromZip = extractGroupNameFromFileName(fileName)
                        return content to (detectedFromEntry ?: detectedFromZip)
                    }
                    if (fallbackEntryName == null) {
                        fallbackEntryName = entry.name
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
            return "" to extractGroupNameFromFileName(fileName)
        }

        val content = inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        return content to extractGroupNameFromFileName(fileName)
    }

    fun parse(
        rawText: String,
        hintFileName: String? = null,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): ChatExportParseResult {
        if (rawText.isBlank()) {
            return ChatExportParseResult(
                detectedGroupName = extractGroupNameFromFileName(hintFileName),
                messages = emptyList(),
                systemMessagesSkipped = 0
            )
        }

        val normalizedLines = rawText
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .split('\n')

        val dateOrder = inferDateOrder(normalizedLines)
        val parsedMessages = mutableListOf<ParsedExportMessage>()
        var systemSkipped = 0
        var detectedGroupName: String? = extractGroupNameFromFileName(hintFileName)

        var currentSender: String? = null
        var currentBody: StringBuilder? = null
        var currentTimestamp = 0L

        fun flushCurrent() {
            val sender = currentSender
            val body = currentBody?.toString()?.trim()
            if (!sender.isNullOrBlank() && !body.isNullOrEmpty()) {
                parsedMessages.add(
                    ParsedExportMessage(
                        senderName = sender,
                        messageText = body,
                        timestamp = currentTimestamp
                    )
                )
            }
            currentSender = null
            currentBody = null
        }

        for (rawLine in normalizedLines) {
            val line = cleanLine(rawLine)
            val match = STANDARD_LINE_REGEX.matchEntire(line) ?: BRACKET_LINE_REGEX.matchEntire(line)

            if (match != null) {
                flushCurrent()

                val datePart = match.groupValues[1].trim()
                val timePart = match.groupValues[2].trim()
                val payload = match.groupValues[3]

                val timestamp = parseDateTime(datePart, timePart, dateOrder, zoneId)
                val colonIndex = payload.indexOf(':')

                if (colonIndex > 0) {
                    val sender = payload.substring(0, colonIndex).trim()
                    val message = payload.substring(colonIndex + 1).trimStart()
                    if (sender.isNotEmpty()) {
                        currentSender = sender
                        currentBody = StringBuilder(message)
                        currentTimestamp = timestamp
                    } else {
                        systemSkipped++
                    }
                } else {
                    systemSkipped++
                    val subjectMatch = CHANGED_SUBJECT_REGEX.find(payload) ?: CREATED_GROUP_REGEX.find(payload)
                    if (subjectMatch != null) {
                        val extracted = WhatsAppParser.cleanGroupTitle(subjectMatch.groupValues[1])
                        if (extracted.isNotBlank()) {
                            detectedGroupName = extracted
                        }
                    }
                }
            } else if (currentSender != null) {
                currentBody?.append('\n')?.append(line)
            }
        }

        flushCurrent()

        return ChatExportParseResult(
            detectedGroupName = detectedGroupName,
            messages = parsedMessages,
            systemMessagesSkipped = systemSkipped
        )
    }

    /**
     * Fallback parser for single copied messages forwarded via Android ACTION_SEND without
     * timestamped WhatsApp export headers.
     */
    fun parseSharedSnippet(
        rawText: String,
        subject: String? = null,
        nowMillis: Long = System.currentTimeMillis()
    ): ChatExportParseResult {
        val cleanedText = cleanLine(rawText).trim()
        if (cleanedText.isBlank()) {
            return ChatExportParseResult(
                detectedGroupName = extractGroupNameFromFileName(subject),
                messages = emptyList(),
                systemMessagesSkipped = 0
            )
        }

        val standard = parse(rawText, subject)
        if (standard.messages.isNotEmpty()) {
            return standard
        }

        val colonIdx = cleanedText.indexOf(':')
        val (sender, body) = if (colonIdx in 1..39 && !cleanedText.substring(0, colonIdx).contains("http", ignoreCase = true)) {
            cleanedText.substring(0, colonIdx).trim() to cleanedText.substring(colonIdx + 1).trim()
        } else {
            "Shared Message" to cleanedText
        }

        val detectedGroup = subject?.let { extractGroupNameFromFileName(it) ?: WhatsAppParser.cleanGroupTitle(it) }
            ?.takeIf { it.isNotBlank() }

        return ChatExportParseResult(
            detectedGroupName = detectedGroup,
            messages = listOf(
                ParsedExportMessage(
                    senderName = sender.ifBlank { "Shared Message" },
                    messageText = body.ifBlank { cleanedText },
                    timestamp = nowMillis
                )
            ),
            systemMessagesSkipped = 0
        )
    }

    private fun cleanLine(rawLine: String): String {
        return rawLine
            .replace(BIDI_MARKERS_REGEX, "")
            .replace(NBSP_REGEX, " ")
            .trimEnd()
    }

    private fun inferDateOrder(lines: List<String>): DateOrder {
        for (rawLine in lines.take(200)) {
            val line = cleanLine(rawLine)
            val match = STANDARD_LINE_REGEX.matchEntire(line) ?: BRACKET_LINE_REGEX.matchEntire(line) ?: continue
            val parts = match.groupValues[1].split('.', '/', '-')
            if (parts.size != 3) continue
            val p0 = parts[0].toIntOrNull() ?: continue
            val p1 = parts[1].toIntOrNull() ?: continue
            if (parts[0].length == 4) return DateOrder.YEAR_FIRST
            if (p0 > 12) return DateOrder.DAY_FIRST
            if (p1 > 12) return DateOrder.MONTH_FIRST
        }
        return DateOrder.DAY_FIRST
    }

    private fun parseDateTime(
        dateStr: String,
        timeStr: String,
        dateOrder: DateOrder,
        zoneId: ZoneId
    ): Long {
        return try {
            val dateParts = dateStr.split('.', '/', '-').mapNotNull { it.toIntOrNull() }
            if (dateParts.size != 3) return System.currentTimeMillis()

            val (year, month, day) = when (dateOrder) {
                DateOrder.YEAR_FIRST -> Triple(normalizeYear(dateParts[0]), dateParts[1], dateParts[2])
                DateOrder.MONTH_FIRST -> Triple(normalizeYear(dateParts[2]), dateParts[0], dateParts[1])
                DateOrder.DAY_FIRST -> Triple(normalizeYear(dateParts[2]), dateParts[1], dateParts[0])
            }

            val localDate = LocalDate.of(year, month.coerceIn(1, 12), day.coerceIn(1, 31))
            val localTime = parseTime(timeStr)
            LocalDateTime.of(localDate, localTime).atZone(zoneId).toInstant().toEpochMilli()
        } catch (_: Exception) {
            System.currentTimeMillis()
        }
    }

    private fun normalizeYear(rawYear: Int): Int {
        return if (rawYear < 100) 2000 + rawYear else rawYear
    }

    private fun parseTime(rawTime: String): LocalTime {
        val cleaned = rawTime.trim().lowercase().replace(".", "")
        val isPm = cleaned.endsWith("pm")
        val isAm = cleaned.endsWith("am")
        val numericPart = cleaned.removeSuffix("pm").removeSuffix("am").trim()
        val parts = numericPart.split(':').mapNotNull { it.toIntOrNull() }
        var hour = parts.getOrElse(0) { 0 }
        val minute = parts.getOrElse(1) { 0 }
        val second = parts.getOrElse(2) { 0 }

        if (isPm && hour < 12) hour += 12
        if (isAm && hour == 12) hour = 0

        return LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59), second.coerceIn(0, 59))
    }
}
