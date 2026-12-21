package com.extract.whatsappcollector.ui.screens.groups

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.extract.whatsappcollector.domain.model.DiscoveredGroup
import com.extract.whatsappcollector.domain.model.TargetGroup
import com.extract.whatsappcollector.ui.theme.LocalExtractColors
import com.extract.whatsappcollector.ui.theme.WhatsAppBlue
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class SourceFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    PAUSED("Paused"),
    AI_ON("AI on")
}

/**
 * Clean, user-friendly WhatsApp group management hub featuring compact scannable rows,
 * filter pills, a smart group discovery banner, and a dedicated per-group settings sheet
 * so destructive actions and AI privacy toggles never clutter the main list.
 */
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
    val semantic = LocalExtractColors.current
    val numFmt = remember { NumberFormat.getIntegerInstance() }

    var showConnectDialog by remember { mutableStateOf(false) }
    var showGroupPickerSheet by remember { mutableStateOf(false) }
    var selectedFilter by rememberSaveable { mutableStateOf(SourceFilter.ALL) }
    var selectedGroupKey by remember { mutableStateOf<String?>(null) }
    var groupNameInput by remember { mutableStateOf("") }
    var groupPendingDelete by remember { mutableStateOf<TargetGroup?>(null) }

    androidx.compose.runtime.LaunchedEffect(state.isServiceActive) {
        if (state.isServiceActive) {
            viewModel.scanActiveNotifications()
        }
    }

    val filteredGroups = remember(state.groups, selectedFilter) {
        when (selectedFilter) {
            SourceFilter.ALL -> state.groups
            SourceFilter.ACTIVE -> state.groups.filter { it.isMonitored }
            SourceFilter.PAUSED -> state.groups.filter { !it.isMonitored }
            SourceFilter.AI_ON -> state.groups.filter { it.llmProcessingAllowed }
        }
    }

    val selectedGroup = remember(state.groups, selectedGroupKey) {
        selectedGroupKey?.let { key ->
            state.groups.firstOrNull { it.groupName.lowercase() == key }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            if (state.groups.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = { showConnectDialog = true },
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text("Add group") },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shape = RoundedCornerShape(14.dp)
                )
            }
        },
        modifier = modifier
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Header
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
                    val subtitle = if (state.groups.isEmpty()) {
                        "Choose WhatsApp groups to track"
                    } else {
                        "${state.totalMonitoredCount} active · ${numFmt.format(capturedMessageCount)} messages"
                    }
                    Text(
                        text = subtitle,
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
                                        contentDescription = "View captured messages",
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
                                contentDescription = "Import chat history",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
            }

            if (state.groups.isEmpty()) {
                SourcesEmptyState(
                    detectedCount = state.discoveredUnmonitoredGroups.size,
                    onScan = {
                        if (state.isServiceActive) viewModel.scanActiveNotifications()
                        showGroupPickerSheet = true
                    },
                    onAddByName = { showConnectDialog = true },
                    onImport = { onOpenImportChat(null) }
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 92.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item(key = "finder_banner") {
                        GroupFinderBanner(
                            detectedCount = state.discoveredUnmonitoredGroups.size,
                            isServiceActive = state.isServiceActive,
                            onOpenPicker = {
                                if (state.isServiceActive) viewModel.scanActiveNotifications()
                                showGroupPickerSheet = true
                            }
                        )
                    }

                    if (state.groups.size >= 2) {
                        item(key = "filter_strip") {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(SourceFilter.entries, key = { it.name }) { filter ->
                                    val selected = selectedFilter == filter
                                    Surface(
                                        onClick = { selectedFilter = filter },
                                        shape = CircleShape,
                                        color = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surface,
                                        border = if (selected) null else BorderStroke(1.dp, semantic.hairlineBorder)
                                    ) {
                                        Text(
                                            text = filter.label,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (selected) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    item(key = "section_label") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "YOUR GROUPS (${filteredGroups.size})",
                                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "Tap a group for AI & data options",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (filteredGroups.isEmpty()) {
                        item(key = "filtered_empty") {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, semantic.hairlineBorder)
                            ) {
                                Column(
                                    modifier = Modifier.padding(20.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "No groups match '${selectedFilter.label}'",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    TextButton(
                                        onClick = { selectedFilter = SourceFilter.ALL },
                                        contentPadding = PaddingValues(0.dp)
                                    ) {
                                        Text("Show all groups")
                                    }
                                }
                            }
                        }
                    } else {
                        item(key = "groups_card") {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, semantic.hairlineBorder)
                            ) {
                                Column {
                                    filteredGroups.forEachIndexed { idx, group ->
                                        if (idx > 0) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(start = 70.dp),
                                                thickness = 1.dp,
                                                color = semantic.hairlineBorder
                                            )
                                        }
                                        GroupListRow(
                                            group = group,
                                            onOpenSettings = { selectedGroupKey = group.groupName.lowercase() },
                                            onToggleMonitored = {
                                                viewModel.toggleGroupMonitored(group.groupName, group.isMonitored)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    selectedGroup?.let { group ->
        GroupSettingsBottomSheet(
            group = group,
            onToggleMonitored = { viewModel.toggleGroupMonitored(group.groupName, group.isMonitored) },
            onToggleLlmAllowed = {
                viewModel.setLlmProcessingAllowed(group.groupName, !group.llmProcessingAllowed)
            },
            onImportHistory = {
                selectedGroupKey = null
                onOpenImportChat(group.groupName)
            },
            onPurgeMessages = {
                viewModel.purgeMessagesForGroup(group.groupName)
                selectedGroupKey = null
            },
            onDelete = {
                selectedGroupKey = null
                groupPendingDelete = group
            },
            onDismiss = { selectedGroupKey = null }
        )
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
            title = { Text("Add WhatsApp group") },
            text = {
                Column {
                    if (suggestedGroups.isNotEmpty()) {
                        Text(
                            text = "Quick pick:",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(suggestedGroups) { suggestion ->
                                FilterChip(
                                    selected = groupNameInput.trim().equals(suggestion.trim(), ignoreCase = true),
                                    onClick = { groupNameInput = suggestion },
                                    label = { Text(suggestion, maxLines = 1) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    Text(
                        text = "Enter the exact group title from WhatsApp:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = groupNameInput,
                        onValueChange = { groupNameInput = it },
                        placeholder = { Text("e.g. Placements 2026") },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(6.dp))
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
                        Text("Import chat export (.txt / .zip)")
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
                    Text("Add group")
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
            title = { Text("Remove '${target.groupName}'?") },
            text = {
                Text(
                    if (target.messageCount > 0) {
                        "This group has ${target.messageCount} saved message(s). Removing deletes its local and cloud messages, or you can pause it to keep history."
                    } else {
                        "Stop tracking '${target.groupName}'? Future notifications from it will be ignored."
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
                        if (target.messageCount > 0) "Remove & Delete" else "Remove",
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
                            Text("Pause instead")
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
private fun SourcesEmptyState(
    detectedCount: Int,
    onScan: () -> Unit,
    onAddByName: () -> Unit,
    onImport: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Group,
                contentDescription = null,
                modifier = Modifier.size(30.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(modifier = Modifier.height(18.dp))
        Text(
            text = "Connect your first group",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Pick the WhatsApp groups where jobs, internships, or hackathons get shared. Personal chats are always ignored.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(22.dp))
        Button(
            onClick = onScan,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                if (detectedCount > 0) "Review $detectedCount detected groups" else "Scan active notifications"
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onAddByName,
                shape = CircleShape,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Add by name", maxLines = 1)
            }
            OutlinedButton(
                onClick = onImport,
                shape = CircleShape,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Import chat", maxLines = 1)
            }
        }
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
        shape = RoundedCornerShape(14.dp),
        color = if (detectedCount > 0) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (detectedCount > 0) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f) else semantic.hairlineBorder
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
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
                            "$detectedCount new group${if (detectedCount == 1) "" else "s"} ready"
                        } else {
                            "Find more groups"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (isServiceActive) {
                            "Scan unread WhatsApp notifications"
                        } else {
                            "Add manually or import a chat export"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            FilledTonalButton(
                onClick = onOpenPicker,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(if (detectedCount > 0) "Review" else "Scan", maxLines = 1)
            }
        }
    }
}

@Composable
private fun GroupListRow(
    group: TargetGroup,
    onOpenSettings: () -> Unit,
    onToggleMonitored: () -> Unit
) {
    val semantic = LocalExtractColors.current
    val initial = group.groupName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "G"
    val statusParts = buildList {
        add(if (group.isMonitored) "Active" else "Paused")
        add("${group.messageCount} msg${if (group.messageCount == 1) "" else "s"}")
        if (group.llmProcessingAllowed) add("AI on")
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenSettings)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.size(44.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(12.dp))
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
            if (group.llmProcessingAllowed) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 3.dp, y = 3.dp)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(WhatsAppBlue),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = "AI extraction enabled",
                        tint = Color.White,
                        modifier = Modifier.size(10.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = group.groupName,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = statusParts.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = if (group.llmProcessingAllowed) WhatsAppBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Switch(
            checked = group.isMonitored,
            onCheckedChange = { onToggleMonitored() }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupSettingsBottomSheet(
    group: TargetGroup,
    onToggleMonitored: () -> Unit,
    onToggleLlmAllowed: () -> Unit,
    onImportHistory: () -> Unit,
    onPurgeMessages: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val semantic = LocalExtractColors.current
    val initial = group.groupName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "G"
    val isCloudSynced = !group.remoteId.isNullOrBlank()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.background,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Sheet Header
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (group.isMonitored) MaterialTheme.colorScheme.primaryContainer
                            else semantic.neutralTagBg
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = initial,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (group.isMonitored) MaterialTheme.colorScheme.onPrimaryContainer else semantic.neutralTagInk
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = group.groupName,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${if (isCloudSynced) "Synced to cloud" else "Stored on device"} · ${group.messageCount} messages",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Toggle Controls
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, semantic.hairlineBorder)
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Capture new messages",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Save incoming notifications from this group",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(checked = group.isMonitored, onCheckedChange = { onToggleMonitored() })
                    }

                    HorizontalDivider(thickness = 1.dp, color = semantic.hairlineBorder)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "AI smart summaries",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Extracts deadlines, stipends & links. Phone numbers are redacted first.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(checked = group.llmProcessingAllowed, onCheckedChange = { onToggleLlmAllowed() })
                    }
                }
            }

            // Group Actions
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, semantic.hairlineBorder)
            ) {
                Column {
                    SheetActionRow(
                        icon = Icons.Outlined.UploadFile,
                        iconBg = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.primary,
                        title = "Import chat history",
                        subtitle = "Backfill older messages (.txt or .zip)",
                        onClick = onImportHistory
                    )
                    if (group.messageCount > 0) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 62.dp),
                            thickness = 1.dp,
                            color = semantic.hairlineBorder
                        )
                        SheetActionRow(
                            icon = Icons.Outlined.DeleteSweep,
                            iconBg = semantic.warningBg,
                            iconTint = semantic.warningInk,
                            title = "Clear saved messages",
                            subtitle = "Deletes messages while keeping this group connected",
                            onClick = onPurgeMessages
                        )
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 62.dp),
                        thickness = 1.dp,
                        color = semantic.hairlineBorder
                    )
                    SheetActionRow(
                        icon = Icons.Outlined.Delete,
                        iconBg = semantic.urgentBg,
                        iconTint = semantic.urgentInk,
                        title = "Remove group",
                        subtitle = "Stop tracking this WhatsApp group",
                        titleColor = MaterialTheme.colorScheme.error,
                        onClick = onDelete
                    )
                }
            }
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color,
    title: String,
    subtitle: String,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(iconBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, color = titleColor)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            imageVector = Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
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
    val dateFormatter = remember { SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()) }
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
                        text = "Select WhatsApp groups",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Found from active WhatsApp notifications",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (isServiceActive) {
                    IconButton(onClick = onScan) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Rescan notifications",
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
                    text = "Only groups with unread WhatsApp alerts appear here. For quiet groups, add by name or import a chat export below.",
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
                                "No unread group alerts right now"
                            } else {
                                "Notification access is off"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (isServiceActive) {
                                "Tap Refresh once a group message arrives, or add a group directly below."
                            } else {
                                "Turn on WhatsApp access in Profile, or add a group manually below."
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
                        text = "${discoveredGroups.size} found",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(onClick = {
                        selectedNames.clear()
                        onClearDetected()
                    }) {
                        Text("Clear list")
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
                            shape = RoundedCornerShape(12.dp),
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
                                        text = "Last active ${dateFormatter.format(Date(group.lastSeenTimestamp))}",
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
                    shape = CircleShape,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Add by name", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onImportChat,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Import chat", maxLines = 1)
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
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 20.dp)
                    .height(48.dp)
            ) {
                Text(
                    if (selectedCount > 0) "Connect $selectedCount group${if (selectedCount == 1) "" else "s"}"
                    else "Select groups above"
                )
            }
        }
    }
}
