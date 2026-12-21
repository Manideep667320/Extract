package com.extract.whatsappcollector.ui.screens.groups

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.extract.whatsappcollector.domain.model.DiscoveredGroup
import com.extract.whatsappcollector.domain.model.TargetGroup
import com.extract.whatsappcollector.ui.theme.*
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupManagementScreen(
    viewModel: GroupManagementViewModel,
    onOpenImportChat: (String?) -> Unit,
    capturedMessageCount: Int = 0,
    onOpenCorpus: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsState()
    var showConnectDialog by remember { mutableStateOf(false) }
    var showGroupPickerSheet by remember { mutableStateOf(false) }
    var groupNameInput by remember { mutableStateOf("") }
    var groupPendingDelete by remember { mutableStateOf<TargetGroup?>(null) }

    LaunchedEffect(state.isServiceActive) {
        if (state.isServiceActive) {
            viewModel.scanActiveNotifications()
        }
    }

    val semantic = LocalExtractColors.current

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showConnectDialog = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add WhatsApp Group")
            }
        },
        modifier = modifier
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Editorial Left-Aligned Header matching Discover & Saved
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Sources",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "${state.totalMonitoredCount} active · ${state.groups.size} connected",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onOpenCorpus != null) {
                        Box {
                            Surface(
                                onClick = onOpenCorpus,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, semantic.hairlineBorder),
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Outlined.Forum,
                                        contentDescription = "Captured Corpus",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                            if (capturedMessageCount > 0) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 3.dp, y = (-2).dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary)
                                        .padding(horizontal = 5.dp, vertical = 1.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (capturedMessageCount > 99) "99+" else capturedMessageCount.toString(),
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        lineHeight = 10.sp
                                    )
                                }
                            }
                        }
                    }

                    Surface(
                        onClick = { onOpenImportChat(null) },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, semantic.hairlineBorder),
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.UploadFile,
                                contentDescription = "Import Chat History",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
            }
            if (state.groups.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.Group,
                            contentDescription = null,
                            modifier = Modifier.size(60.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "No WhatsApp Groups Connected",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Scan active WhatsApp notifications to select relevant groups, enter an exact group name, or import a WhatsApp chat export.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(20.dp))
                        Button(
                            onClick = {
                                if (state.isServiceActive) viewModel.scanActiveNotifications()
                                showGroupPickerSheet = true
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            val countLabel = if (state.discoveredUnmonitoredGroups.isNotEmpty()) {
                                "Select Detected Groups (${state.discoveredUnmonitoredGroups.size})"
                            } else {
                                "Find WhatsApp Groups"
                            }
                            Text(countLabel)
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { showConnectDialog = true },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Add by Name", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { onOpenImportChat(null) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Import Chat", maxLines = 1)
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Compact discovery review entry instead of inline streaming cards
                    item {
                        GroupFinderBanner(
                            detectedCount = state.discoveredUnmonitoredGroups.size,
                            isServiceActive = state.isServiceActive,
                            onOpenPicker = {
                                if (state.isServiceActive) viewModel.scanActiveNotifications()
                                showGroupPickerSheet = true
                            }
                        )
                    }

                    item {
                        Text(
                            text = "Connected Groups (${state.groups.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    items(state.groups, key = { it.groupName.lowercase() }) { group ->
                        GroupItemCard(
                            group = group,
                            onToggleMonitored = { viewModel.toggleGroupMonitored(group.groupName, group.isMonitored) },
                            onToggleLlmAllowed = {
                                viewModel.setLlmProcessingAllowed(group.groupName, !group.llmProcessingAllowed)
                            },
                            onImportHistory = { onOpenImportChat(group.groupName) },
                            onPurgeMessages = { viewModel.purgeMessagesForGroup(group.groupName) },
                            onDelete = { groupPendingDelete = group }
                        )
                    }
                }
            }
        }
    }

    if (showGroupPickerSheet) {
        GroupPickerBottomSheet(
            discoveredGroups = state.discoveredUnmonitoredGroups,
            isServiceActive = state.isServiceActive,
            onScan = { viewModel.scanActiveNotifications() },
            onConnectSelected = { selectedNames ->
                viewModel.connectGroupsBatch(selectedNames)
                showGroupPickerSheet = false
            },
            onClearDetected = { viewModel.clearDiscoveredGroups() },
            onAddManually = {
                showGroupPickerSheet = false
                showConnectDialog = true
            },
            onImportChat = {
                showGroupPickerSheet = false
                onOpenImportChat(null)
            },
            onDismiss = { showGroupPickerSheet = false }
        )
    }

    if (showConnectDialog) {
        val pausedGroups = state.groups.filter { !it.isMonitored }
        val suggestedGroups = (state.discoveredUnmonitoredGroups.map { it.groupName } + pausedGroups.map { it.groupName })
            .distinctBy { it.trim().lowercase() }

        AlertDialog(
            onDismissRequest = {
                showConnectDialog = false
                groupNameInput = ""
            },
            title = { Text("Connect WhatsApp Group") },
            text = {
                Column {
                    if (suggestedGroups.isNotEmpty()) {
                        Text(
                            text = "Tap a detected or paused group:",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(suggestedGroups) { suggestion ->
                                FilterChip(
                                    selected = groupNameInput.trim().equals(suggestion.trim(), ignoreCase = true),
                                    onClick = { groupNameInput = suggestion },
                                    label = { Text(suggestion) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                    }

                    Text(
                        text = "Enter the exact WhatsApp group title (matched case-insensitively without duplicates):",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = groupNameInput,
                        onValueChange = { groupNameInput = it },
                        placeholder = { Text("e.g. Placements 2026") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    TextButton(
                        onClick = {
                            val prefill = groupNameInput.trim().takeIf { it.isNotEmpty() }
                            showConnectDialog = false
                            groupNameInput = ""
                            onOpenImportChat(prefill)
                        },
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Or import WhatsApp chat history (.txt / .zip)")
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (groupNameInput.isNotBlank()) {
                            viewModel.addGroup(groupNameInput, preferCanonicalName = true)
                            groupNameInput = ""
                            showConnectDialog = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) {
                    Text("Connect")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showConnectDialog = false
                    groupNameInput = ""
                }) {
                    Text("Cancel")
                }
            }
        )
    }

    groupPendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { groupPendingDelete = null },
            title = { Text("Delete '${target.groupName}'?") },
            text = {
                Text(
                    if (target.messageCount > 0) {
                        "This group has ${target.messageCount} stored message(s). Deleting removes the group and its local & cloud messages, or you can pause monitoring to keep data intact."
                    } else {
                        "Remove '${target.groupName}' from connected sources? Future notifications from this group will no longer be captured."
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.removeGroup(target.groupName, deleteCapturedMessages = true)
                        groupPendingDelete = null
                    }
                ) {
                    Text(
                        if (target.messageCount > 0) "Delete Group & Data" else "Delete Group",
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                Row {
                    if (target.messageCount > 0) {
                        TextButton(
                            onClick = {
                                viewModel.removeGroup(target.groupName, deleteCapturedMessages = false)
                                groupPendingDelete = null
                            }
                        ) {
                            Text("Pause Instead")
                        }
                    }
                    TextButton(onClick = { groupPendingDelete = null }) {
                        Text("Cancel")
                    }
                }
            }
        )
    }
}

@Composable
private fun GroupFinderBanner(
    detectedCount: Int,
    isServiceActive: Boolean,
    onOpenPicker: () -> Unit
) {
    val semantic = LocalExtractColors.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenPicker),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, semantic.hairlineBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.NotificationsActive,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = if (detectedCount > 0) {
                            "$detectedCount WhatsApp group(s) ready to connect"
                        } else {
                            "Find & Connect WhatsApp Groups"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (isServiceActive) {
                            "Tap to scan active notifications and choose relevant groups"
                        } else {
                            "Tap to connect groups manually or import chat exports"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            FilledTonalButton(
                onClick = onOpenPicker,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(if (detectedCount > 0) "Select" else "Scan")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupPickerBottomSheet(
    discoveredGroups: List<DiscoveredGroup>,
    isServiceActive: Boolean,
    onScan: () -> Unit,
    onConnectSelected: (List<String>) -> Unit,
    onClearDetected: () -> Unit,
    onAddManually: () -> Unit,
    onImportChat: () -> Unit,
    onDismiss: () -> Unit
) {
    val selectedNames = remember { mutableStateMapOf<String, Boolean>() }
    val dateFormatter = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()) }
    val semantic = LocalExtractColors.current

    val selectedCount = discoveredGroups.count { selectedNames[it.groupName.trim().lowercase()] == true }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.background,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.82f)
                .padding(horizontal = 20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Select WhatsApp Groups",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Detected from active & recent WhatsApp notifications",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (isServiceActive) {
                    IconButton(onClick = onScan) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Rescan Notifications",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Android privacy prevents apps from reading WhatsApp's private database directly. Extract detects groups that currently have unread/active WhatsApp notifications. For quiet groups, tap 'Add by Name' or 'Import Chat'.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (discoveredGroups.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.Group,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = if (isServiceActive) {
                                "No unread WhatsApp group notifications right now"
                            } else {
                                "Notification Access is not active yet"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (isServiceActive) {
                                "Keep notifications enabled in WhatsApp, tap Refresh above when a group message arrives, or add a group directly below."
                            } else {
                                "Grant Notification Access in Profile, or add a group manually / import a chat export."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${discoveredGroups.size} group(s) found",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(onClick = {
                        selectedNames.clear()
                        onClearDetected()
                    }) {
                        Text("Clear List")
                    }
                }

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(discoveredGroups, key = { it.groupName.trim().lowercase() }) { group ->
                        val key = group.groupName.trim().lowercase()
                        val checked = selectedNames[key] == true
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedNames[key] = !checked },
                            shape = RoundedCornerShape(10.dp),
                            color = if (checked) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                            border = BorderStroke(
                                1.dp,
                                if (checked) MaterialTheme.colorScheme.primary else semantic.hairlineBorder
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { selectedNames[key] = it }
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = group.groupName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Last seen ${dateFormatter.format(Date(group.lastSeenTimestamp))}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onAddManually,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Add by Name", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onImportChat,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Import Chat", maxLines = 1)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = {
                    val chosen = discoveredGroups
                        .filter { selectedNames[it.groupName.trim().lowercase()] == true }
                        .map { it.groupName }
                    onConnectSelected(chosen)
                },
                enabled = selectedCount > 0,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 20.dp)
            ) {
                Text(
                    if (selectedCount > 0) "Connect Selected ($selectedCount)"
                    else "Select Groups Above to Connect"
                )
            }
        }
    }
}

@Composable
fun GroupItemCard(
    group: TargetGroup,
    onToggleMonitored: () -> Unit,
    onToggleLlmAllowed: () -> Unit,
    onImportHistory: () -> Unit,
    onPurgeMessages: () -> Unit = {},
    onDelete: () -> Unit
) {
    val semantic = LocalExtractColors.current

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, semantic.hairlineBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val initial = group.groupName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "G"
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (group.isMonitored) MaterialTheme.colorScheme.primaryContainer
                            else semantic.neutralTagBg
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = initial,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (group.isMonitored) MaterialTheme.colorScheme.onPrimaryContainer else semantic.neutralTagInk
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = group.groupName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(5.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(
                                    if (group.isMonitored) semantic.verifiedBg
                                    else semantic.neutralTagBg
                                )
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = if (group.isMonitored) "Monitoring" else "Paused",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (group.isMonitored) semantic.verifiedInk else semantic.neutralTagInk,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        val isCloudSynced = !group.remoteId.isNullOrBlank()
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(
                                    if (isCloudSynced) WhatsAppBlue.copy(alpha = 0.14f)
                                    else semantic.neutralTagBg
                                )
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = if (isCloudSynced) "Synced" else "Local",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isCloudSynced) WhatsAppBlue else semantic.neutralTagInk
                            )
                        }
                        Text(
                            text = "${group.messageCount} msgs",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = group.isMonitored,
                    onCheckedChange = { onToggleMonitored() },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = MaterialTheme.colorScheme.primary
                    )
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(9.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = WhatsAppBlue
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Allow AI Extraction",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Opt in to cloud LLM extraction",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = group.llmProcessingAllowed,
                        onCheckedChange = { onToggleLlmAllowed() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = WhatsAppBlue
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = onImportHistory,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Import", maxLines = 1)
                    }
                    if (group.messageCount > 0) {
                        TextButton(
                            onClick = onPurgeMessages,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Outlined.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Clear Msgs", maxLines = 1)
                        }
                    }
                }

                TextButton(
                    onClick = onDelete,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Outlined.Delete, contentDescription = "Delete group", modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Delete", fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }
}
