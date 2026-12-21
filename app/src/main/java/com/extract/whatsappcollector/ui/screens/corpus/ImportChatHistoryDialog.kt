package com.extract.whatsappcollector.ui.screens.corpus

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.extract.whatsappcollector.ui.theme.WhatsAppGreenLight
import com.extract.whatsappcollector.ui.theme.WhatsAppGreenPrimary

@Composable
fun ImportChatHistoryDialog(
    viewModel: CorpusImportViewModel
) {
    val state by viewModel.uiState.collectAsState()
    if (!state.isVisible) return

    val context = LocalContext.current
    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.loadFromUri(context, uri)
        }
    }

    Dialog(
        onDismissRequest = { if (!state.isImporting) viewModel.dismissDialog() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 680.dp),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Provide Chat History to Corpus",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Import a WhatsApp .txt / .zip export or paste chat text",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = { viewModel.dismissDialog() },
                        enabled = !state.isImporting
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 1. File picker button
                    OutlinedButton(
                        onClick = {
                            filePickerLauncher.launch(
                                arrayOf("text/plain", "application/zip", "application/x-zip-compressed", "*/*")
                            )
                        },
                        enabled = !state.isImporting,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.UploadFile,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = state.fileName?.let { "Selected: $it" }
                                ?: "Choose WhatsApp Export (.txt or .zip)"
                        )
                    }

                    // 2. Attach to existing/detected group or enter name
                    if (state.knownGroups.isNotEmpty()) {
                        Text(
                            text = "Connect to existing WhatsApp group:",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(state.knownGroups) { group ->
                                val selected = state.groupName.trim().equals(group.trim(), ignoreCase = true)
                                FilterChip(
                                    selected = selected,
                                    onClick = { viewModel.updateGroupName(group) },
                                    label = { Text(group) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = WhatsAppGreenLight,
                                        selectedLabelColor = Color.Black
                                    )
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = state.groupName,
                        onValueChange = { viewModel.updateGroupName(it) },
                        label = { Text("WhatsApp Group Name") },
                        placeholder = { Text("e.g. Engineering Team") },
                        singleLine = true,
                        enabled = !state.isImporting,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // 3. Paste or inspect raw chat text
                    OutlinedTextField(
                        value = state.rawText,
                        onValueChange = { viewModel.updateRawText(it) },
                        label = { Text("Chat Export Content") },
                        placeholder = {
                            Text("Paste WhatsApp export lines, e.g.\n12/01/2026, 10:30 - Alice: Morning team!")
                        },
                        minLines = 4,
                        maxLines = 7,
                        enabled = !state.isImporting,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // 4. Monitor toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = state.alsoMonitorGroup,
                            onCheckedChange = { viewModel.setAlsoMonitorGroup(it) },
                            enabled = !state.isImporting
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Also monitor this group for future live notifications",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    // 5. Parse preview card
                    val preview = state.parsePreview
                    if (preview != null && state.rawText.isNotBlank()) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = "Parsed Preview",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "${preview.messages.size} message(s) ready for corpus" +
                                        if (preview.systemMessagesSkipped > 0) {
                                            " • ${preview.systemMessagesSkipped} system line(s) skipped"
                                        } else {
                                            ""
                                        },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    // 6. Error banner
                    if (state.errorMessage != null) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer
                            )
                        ) {
                            Text(
                                text = state.errorMessage.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    // 7. Import success banner
                    val result = state.importResult
                    if (result != null) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = WhatsAppGreenLight.copy(alpha = 0.2f)
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = WhatsAppGreenPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Added ${result.insertedCount} message(s) to '${result.groupName}' corpus " +
                                        "(${result.duplicateCount} duplicate(s) skipped).",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = { viewModel.dismissDialog() },
                        enabled = !state.isImporting
                    ) {
                        Text(if (state.importResult != null) "Done" else "Cancel")
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = { viewModel.importCorpus() },
                        enabled = !state.isImporting && state.rawText.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreenPrimary)
                    ) {
                        if (state.isImporting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Importing…")
                        } else {
                            Text("Import to Corpus")
                        }
                    }
                }
            }
        }
    }
}
