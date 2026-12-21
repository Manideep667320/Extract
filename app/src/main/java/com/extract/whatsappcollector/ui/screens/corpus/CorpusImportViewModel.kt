package com.extract.whatsappcollector.ui.screens.corpus

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.extract.whatsappcollector.core.Constants
import com.extract.whatsappcollector.domain.model.ChatImportResult
import com.extract.whatsappcollector.domain.repository.GroupRepository
import com.extract.whatsappcollector.domain.usecase.CorpusImporter
import com.extract.whatsappcollector.service.parser.ChatExportParseResult
import com.extract.whatsappcollector.service.parser.WhatsAppChatExportParser
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class CorpusImportUiState(
    val isVisible: Boolean = false,
    val rawText: String = "",
    val fileName: String? = null,
    val groupName: String = "",
    val alsoMonitorGroup: Boolean = true,
    val knownGroups: List<String> = emptyList(),
    val parsePreview: ChatExportParseResult? = null,
    val isImporting: Boolean = false,
    val importResult: ChatImportResult? = null,
    val errorMessage: String? = null
)

@HiltViewModel
class CorpusImportViewModel @Inject constructor(
    private val corpusImporter: CorpusImporter,
    groupRepository: GroupRepository
) : ViewModel() {

    private data class DraftState(
        val isVisible: Boolean = false,
        val rawText: String = "",
        val fileName: String? = null,
        val groupName: String = "",
        val alsoMonitorGroup: Boolean = true,
        val sourceType: String = Constants.SOURCE_CHAT_EXPORT,
        val parsePreview: ChatExportParseResult? = null,
        val isImporting: Boolean = false,
        val importResult: ChatImportResult? = null,
        val errorMessage: String? = null
    )

    private val draft = MutableStateFlow(DraftState())

    private val knownGroupsFlow = combine(
        groupRepository.getAllGroups(),
        groupRepository.getDiscoveredGroups()
    ) { targetGroups, discovered ->
        (targetGroups.map { it.groupName } + discovered.map { it.groupName })
            .distinctBy { it.trim().lowercase() }
            .sortedBy { it.lowercase() }
    }

    val uiState: StateFlow<CorpusImportUiState> = combine(
        draft,
        knownGroupsFlow
    ) { d, known ->
        CorpusImportUiState(
            isVisible = d.isVisible,
            rawText = d.rawText,
            fileName = d.fileName,
            groupName = d.groupName,
            alsoMonitorGroup = d.alsoMonitorGroup,
            knownGroups = known,
            parsePreview = d.parsePreview,
            isImporting = d.isImporting,
            importResult = d.importResult,
            errorMessage = d.errorMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = CorpusImportUiState()
    )

    fun openDialog(preselectedGroup: String? = null) {
        draft.update {
            DraftState(
                isVisible = true,
                groupName = preselectedGroup.orEmpty()
            )
        }
    }

    fun dismissDialog() {
        draft.update { DraftState(isVisible = false) }
    }

    fun updateRawText(text: String) {
        val currentFileName = draft.value.fileName
        val parsed = if (text.isNotBlank()) {
            WhatsAppChatExportParser.parse(text, currentFileName)
        } else {
            null
        }
        draft.update { state ->
            val suggestedGroup = state.groupName.ifBlank { parsed?.detectedGroupName.orEmpty() }
            state.copy(
                rawText = text,
                groupName = suggestedGroup,
                parsePreview = parsed,
                importResult = null,
                errorMessage = null
            )
        }
    }

    fun updateGroupName(name: String) {
        draft.update { it.copy(groupName = name, errorMessage = null) }
    }

    fun setAlsoMonitorGroup(enabled: Boolean) {
        draft.update { it.copy(alsoMonitorGroup = enabled) }
    }

    fun loadFromSharedText(text: String, subject: String? = null) {
        val parsed = WhatsAppChatExportParser.parseSharedSnippet(text, subject)
        val groupFromSubject = subject?.let { WhatsAppChatExportParser.extractGroupNameFromFileName(it) }
        draft.update {
            DraftState(
                isVisible = true,
                rawText = text,
                fileName = subject,
                groupName = parsed.detectedGroupName ?: groupFromSubject.orEmpty(),
                alsoMonitorGroup = true,
                sourceType = Constants.SOURCE_SHARED,
                parsePreview = parsed
            )
        }
    }

    fun loadFromUri(context: Context, uri: Uri) {
        draft.update {
            it.copy(
                isVisible = true,
                isImporting = true,
                errorMessage = null,
                importResult = null
            )
        }
        viewModelScope.launch {
            try {
                val contentResolver = context.contentResolver
                val displayName = resolveDisplayName(context, uri)
                val mimeType = contentResolver.getType(uri)
                val (text, detectedFromFile) = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        WhatsAppChatExportParser.readExportStream(stream, displayName, mimeType)
                    } ?: throw IllegalStateException("Unable to open selected file.")
                }

                if (text.isBlank()) {
                    draft.update {
                        it.copy(
                            isImporting = false,
                            fileName = displayName,
                            errorMessage = "The selected file is empty or does not contain a .txt chat export."
                        )
                    }
                    return@launch
                }

                val parsed = withContext(Dispatchers.Default) {
                    WhatsAppChatExportParser.parse(text, displayName)
                }

                draft.update { state ->
                    val resolvedGroup = state.groupName.ifBlank {
                        parsed.detectedGroupName ?: detectedFromFile.orEmpty()
                    }
                    state.copy(
                        isImporting = false,
                        rawText = text,
                        fileName = displayName,
                        groupName = resolvedGroup,
                        parsePreview = parsed,
                        errorMessage = null
                    )
                }
            } catch (e: Exception) {
                draft.update {
                    it.copy(
                        isImporting = false,
                        errorMessage = e.message ?: "Failed to read chat export file."
                    )
                }
            }
        }
    }

    fun importCorpus() {
        val snapshot = draft.value
        val targetGroup = snapshot.groupName.trim()
        if (targetGroup.isBlank()) {
            draft.update { it.copy(errorMessage = "Please select or enter the WhatsApp group name.") }
            return
        }
        val parseResult = snapshot.parsePreview ?: WhatsAppChatExportParser.parse(snapshot.rawText, snapshot.fileName)
        if (parseResult.messages.isEmpty()) {
            draft.update {
                it.copy(
                    errorMessage = "No WhatsApp chat messages were detected. Use a standard WhatsApp export (.txt / .zip) or lines like '12/01/2026, 10:30 - Alice: Hello'."
                )
            }
            return
        }

        draft.update { it.copy(isImporting = true, errorMessage = null) }
        viewModelScope.launch {
            try {
                val result = corpusImporter.importParsed(
                    groupName = targetGroup,
                    parseResult = parseResult,
                    alsoMonitorGroup = snapshot.alsoMonitorGroup,
                    sourceType = snapshot.sourceType
                )
                draft.update {
                    it.copy(
                        isImporting = false,
                        importResult = result,
                        errorMessage = null
                    )
                }
            } catch (e: Exception) {
                draft.update {
                    it.copy(
                        isImporting = false,
                        errorMessage = e.message ?: "Failed to import chat history."
                    )
                }
            }
        }
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment
    }
}
