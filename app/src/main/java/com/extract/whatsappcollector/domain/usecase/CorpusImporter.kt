package com.extract.whatsappcollector.domain.usecase

import com.extract.whatsappcollector.core.Constants
import com.extract.whatsappcollector.core.DispatcherProvider
import com.extract.whatsappcollector.core.TextNormalizer
import com.extract.whatsappcollector.domain.model.CapturedMessage
import com.extract.whatsappcollector.domain.model.ChatImportResult
import com.extract.whatsappcollector.domain.repository.DiagnosticRepository
import com.extract.whatsappcollector.domain.repository.GroupRepository
import com.extract.whatsappcollector.domain.repository.MessageRepository
import com.extract.whatsappcollector.service.dedup.NotificationDeduplicator
import com.extract.whatsappcollector.service.parser.ChatExportParseResult
import com.extract.whatsappcollector.service.parser.WhatsAppChatExportParser
import com.extract.whatsappcollector.service.parser.WhatsAppParser
import com.extract.whatsappcollector.sync.SyncScheduler
import kotlinx.coroutines.withContext
import java.util.UUID

class CorpusImporter(
    private val messageRepository: MessageRepository,
    private val groupRepository: GroupRepository,
    private val diagnosticRepository: DiagnosticRepository,
    private val deduplicator: NotificationDeduplicator,
    private val dispatchers: DispatcherProvider,
    private val syncScheduler: SyncScheduler? = null
) {

    suspend fun importRawText(
        groupName: String,
        rawText: String,
        hintFileName: String? = null,
        alsoMonitorGroup: Boolean = true
    ): ChatImportResult = withContext(dispatchers.io) {
        val parseResult = WhatsAppChatExportParser.parse(rawText, hintFileName)
        importParsed(
            groupName = groupName,
            parseResult = parseResult,
            alsoMonitorGroup = alsoMonitorGroup
        )
    }

    suspend fun importParsed(
        groupName: String,
        parseResult: ChatExportParseResult,
        alsoMonitorGroup: Boolean = true,
        sourceType: String = Constants.SOURCE_CHAT_EXPORT
    ): ChatImportResult = withContext(dispatchers.io) {
        val cleanedInput = WhatsAppParser.cleanGroupTitle(groupName)
        require(cleanedInput.isNotBlank()) { "Group name cannot be empty." }

        val existingGroup = groupRepository.findGroup(cleanedInput)
        val canonicalGroup = if (alsoMonitorGroup) {
            groupRepository.addGroup(
                groupName = existingGroup?.groupName ?: cleanedInput,
                isMonitored = true,
                preferCanonicalName = false
            )
        } else {
            existingGroup ?: groupRepository.addGroup(
                groupName = cleanedInput,
                isMonitored = false,
                preferCanonicalName = false
            )
        }
        val canonicalGroupName = canonicalGroup?.groupName ?: existingGroup?.groupName ?: cleanedInput
        val resolvedSourceId = canonicalGroup?.sourceId ?: existingGroup?.sourceId.orEmpty()

        groupRepository.recordDiscoveredGroup(
            groupName = canonicalGroupName,
            sourcePackage = Constants.PACKAGE_WHATSAPP
        )

        val now = System.currentTimeMillis()
        val candidates = parseResult.messages.map { parsed ->
            val fingerprint = deduplicator.computeFingerprint(
                groupName = canonicalGroupName,
                senderName = parsed.senderName,
                messageText = parsed.messageText,
                timestamp = parsed.timestamp
            )
            CapturedMessage(
                clientMessageId = UUID.randomUUID().toString(),
                sourceId = resolvedSourceId,
                groupName = canonicalGroupName,
                senderName = parsed.senderName,
                messageText = parsed.messageText,
                normalizedText = TextNormalizer.normalize(parsed.messageText),
                timestamp = parsed.timestamp,
                capturedAt = now,
                notificationKey = sourceType,
                fingerprint = fingerprint,
                isLowImportanceChannel = false,
                source = sourceType,
                syncStatus = Constants.SYNC_PENDING
            )
        }

        val uniqueBatch = candidates.distinctBy { it.fingerprint }
        val insertResults = if (uniqueBatch.isNotEmpty()) {
            messageRepository.insertMessages(uniqueBatch)
        } else {
            emptyList()
        }

        var insertedCount = 0
        uniqueBatch.forEachIndexed { index, message ->
            val rowId = insertResults.getOrElse(index) { -1L }
            if (rowId > 0L) {
                insertedCount++
                deduplicator.recordInMemory(message.fingerprint)
            }
        }

        val duplicateCount = parseResult.messages.size - insertedCount

        diagnosticRepository.logEvent(
            eventType = Constants.EVENT_CORPUS_IMPORTED,
            sourcePackage = Constants.PACKAGE_WHATSAPP,
            groupOrSender = canonicalGroupName,
            details = "Imported $insertedCount message(s) to corpus ($duplicateCount duplicates skipped, ${parseResult.systemMessagesSkipped} system notices skipped)."
        )

        if (insertedCount > 0) {
            syncScheduler?.enqueueImmediateSync()
        }

        ChatImportResult(
            groupName = canonicalGroupName,
            totalParsed = parseResult.messages.size,
            insertedCount = insertedCount,
            duplicateCount = duplicateCount,
            systemMessagesSkipped = parseResult.systemMessagesSkipped
        )
    }
}
