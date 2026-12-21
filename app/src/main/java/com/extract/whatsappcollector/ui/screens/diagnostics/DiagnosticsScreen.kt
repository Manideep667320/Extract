package com.extract.whatsappcollector.ui.screens.diagnostics

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.extract.whatsappcollector.auth.AuthState
import com.extract.whatsappcollector.core.Constants
import com.extract.whatsappcollector.domain.model.DiagnosticEvent
import com.extract.whatsappcollector.ui.theme.*
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(
    viewModel: DiagnosticsViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsState()
    var showPrivacyDisclosureDialog by remember { mutableStateOf(false) }
    var showWipeAllDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.checkPermission(context)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Diagnostics & Privacy", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Collection Health & Data Controls",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.clearLogs() }) {
                        Icon(
                            Icons.Default.DeleteSweep,
                            contentDescription = "Clear Logs",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        modifier = modifier
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Permission & Service Status Banner
            item {
                StatusCard(
                    isPermissionGranted = state.isPermissionGranted,
                    isServiceConnected = state.isServiceConnected,
                    onRequestSettings = { showPrivacyDisclosureDialog = true }
                )
            }

            // 2. Metrics Bento Grid
            item {
                MetricsSection(state = state)
            }

            // 3. Privacy & Data Controls
            item {
                PrivacyControlsCard(
                    isDiscoveryEnabled = state.isDiscoveryEnabled,
                    onToggleDiscovery = { viewModel.setDiscoveryEnabled(it) },
                    onDeleteAllData = { showWipeAllDialog = true }
                )
            }

            // 4. Cloud Sync & Account
            item {
                CloudSyncCard(
                    state = state,
                    onToggleCloudSync = { viewModel.setCloudSyncEnabled(it) },
                    onSignIn = { viewModel.signInWithGoogle(context) },
                    onSignOut = { viewModel.signOut(context) },
                    onSaveBackendUrl = { viewModel.saveBackendBaseUrl(it) },
                    onSyncNow = { viewModel.syncNow() }
                )
            }

            // 5. Android Edge Case Educational Guide
            item {
                AndroidEdgeCaseExplanationCard()
            }

            // 5. Live Event Log Filter Header
            item {
                Text(
                    text = "Live Diagnostic Events",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(8.dp))
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    item {
                        FilterChip(
                            selected = state.selectedFilter == null,
                            onClick = { viewModel.setFilter(null) },
                            label = { Text("All Events") }
                        )
                    }
                    item {
                        FilterChip(
                            selected = state.selectedFilter == Constants.EVENT_CORPUS_IMPORTED,
                            onClick = { viewModel.setFilter(Constants.EVENT_CORPUS_IMPORTED) },
                            label = { Text("Corpus Imported") }
                        )
                    }
                    item {
                        FilterChip(
                            selected = state.selectedFilter == Constants.EVENT_LOW_IMPORTANCE_CHANNEL,
                            onClick = { viewModel.setFilter(Constants.EVENT_LOW_IMPORTANCE_CHANNEL) },
                            label = { Text("Low-Importance") }
                        )
                    }
                    item {
                        FilterChip(
                            selected = state.selectedFilter == Constants.EVENT_DUPLICATE_DROPPED,
                            onClick = { viewModel.setFilter(Constants.EVENT_DUPLICATE_DROPPED) },
                            label = { Text("Duplicates") }
                        )
                    }
                    item {
                        FilterChip(
                            selected = state.selectedFilter == Constants.EVENT_UNSELECTED_REJECTED,
                            onClick = { viewModel.setFilter(Constants.EVENT_UNSELECTED_REJECTED) },
                            label = { Text("Unselected") }
                        )
                    }
                    item {
                        FilterChip(
                            selected = state.selectedFilter == Constants.EVENT_NOTIFICATION_REMOVED,
                            onClick = { viewModel.setFilter(Constants.EVENT_NOTIFICATION_REMOVED) },
                            label = { Text("Removed") }
                        )
                    }
                    item {
                        FilterChip(
                            selected = state.selectedFilter == Constants.EVENT_SYNC_COMPLETED,
                            onClick = { viewModel.setFilter(Constants.EVENT_SYNC_COMPLETED) },
                            label = { Text("Synced") }
                        )
                    }
                    item {
                        FilterChip(
                            selected = state.selectedFilter == Constants.EVENT_SYNC_FAILED,
                            onClick = { viewModel.setFilter(Constants.EVENT_SYNC_FAILED) },
                            label = { Text("Sync Errors") }
                        )
                    }
                }
            }

            // 6. Event Logs
            if (state.events.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No diagnostic events recorded yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(state.events, key = { it.id }) { event ->
                    DiagnosticLogItem(event = event)
                }
            }
        }
    }

    if (showPrivacyDisclosureDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDisclosureDialog = false },
            title = { Text("Notification Access Privacy Notice") },
            text = {
                Text(
                    "Extract uses Android Notification Access strictly to read incoming WhatsApp notifications.\n\n" +
                        "• Only messages from groups you explicitly authorize in 'Sources' are retained.\n" +
                        "• Direct 1-on-1 chats and unselected groups are rejected without storing bodies.\n" +
                        "• Cloud sync and external LLM extraction are controlled individually per source."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showPrivacyDisclosureDialog = false
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = WhatsAppGreenLight,
                        contentColor = Color.Black
                    )
                ) {
                    Text("Continue to Settings")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPrivacyDisclosureDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showWipeAllDialog) {
        AlertDialog(
            onDismissRequest = { showWipeAllDialog = false },
            title = { Text("Delete All Local Data?") },
            text = {
                Text(
                    "This permanently deletes all captured messages, discovered group suggestions, and diagnostic logs from this device, and queues a cloud wipe tombstone when Cloud Sync is enabled. Your monitored group list stays intact."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteAllLocalData()
                        showWipeAllDialog = false
                    }
                ) {
                    Text("Delete Everything", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showWipeAllDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
fun StatusCard(
    isPermissionGranted: Boolean,
    isServiceConnected: Boolean,
    onRequestSettings: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isPermissionGranted && isServiceConnected) WhatsAppGreenDark else SurfaceDark
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (isPermissionGranted) Icons.Default.CheckCircle else Icons.Default.Warning,
                        contentDescription = null,
                        tint = if (isPermissionGranted) WhatsAppGreenLight else AccentAmber,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (isPermissionGranted) "Notification Access Granted" else "Notification Access Required",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (isServiceConnected) WhatsAppGreenLight else AccentAmber)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = if (isServiceConnected) "Service Active" else "Disconnected",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.Black,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (!isPermissionGranted) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Android requires explicit user approval in System Settings for background notification listeners.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.85f)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = onRequestSettings,
                    colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreenLight, contentColor = Color.Black)
                ) {
                    Text("Review Privacy & Enable Access")
                }
            }
        }
    }
}

@Composable
fun PrivacyControlsCard(
    isDiscoveryEnabled: Boolean,
    onToggleDiscovery: (Boolean) -> Unit,
    onDeleteAllData: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = "Privacy & Data Controls",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Discover Unselected Group Titles",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Save group names seen in notifications for 1-tap connect (message text is never saved unless authorized).",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = isDiscoveryEnabled,
                    onCheckedChange = onToggleDiscovery,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = WhatsAppGreenLight
                    )
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = onDeleteAllData,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
            ) {
                Icon(Icons.Default.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Delete All Captured Data")
            }
        }
    }
}

@Composable
fun MetricsSection(state: DiagnosticsUiState) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MetricTile(
                title = "Total Corpus",
                count = state.totalCapturedCount,
                color = WhatsAppGreenLight,
                modifier = Modifier.weight(1f)
            )
            MetricTile(
                title = "History Imported",
                count = state.corpusImportedCount,
                color = WhatsAppGreenPrimary,
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MetricTile(
                title = "Duplicates Dropped",
                count = state.duplicateDroppedCount,
                color = WhatsAppBlue,
                modifier = Modifier.weight(1f)
            )
            MetricTile(
                title = "Unselected Rejected",
                count = state.unselectedRejectedCount,
                color = AccentRed,
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MetricTile(
                title = "Low-Importance",
                count = state.lowImportanceCount,
                color = AccentAmber,
                modifier = Modifier.weight(1f)
            )
            MetricTile(
                title = "Removed Events",
                count = state.removedCount,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
fun MetricTile(title: String, count: Int, color: Color, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.titleLarge,
                color = color,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
fun AndroidEdgeCaseExplanationCard() {
    var expanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Info, contentDescription = null, tint = WhatsAppBlue, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Android OS Notification Behaviors",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (expanded) {
                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "• Low-Importance Channel (IMPORTANCE_LOW / MIN):\n  Android flags silent channels as low-importance. Extract captures these messages and marks the OS channel flag, though WhatsApp's internal mute state is not directly exposed by Android.\n\n" +
                           "• Muted with 'Show Notifications' unchecked:\n  WhatsApp suppresses OS notification generation entirely. No onNotificationPosted event is fired; use Chat Export or Share to backfill.\n\n" +
                           "• App in Foreground (Chat Open):\n  WhatsApp renders active conversations directly in its UI and does not post a system notification.\n\n" +
                           "• Removed / Dismissed Notifications:\n  When cleared by the user or WhatsApp (e.g. read on linked device), Android invokes onNotificationRemoved with the removal reason code.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun CloudSyncCard(
    state: DiagnosticsUiState,
    onToggleCloudSync: (Boolean) -> Unit,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onSaveBackendUrl: (String) -> Unit,
    onSyncNow: () -> Unit
) {
    var urlInput by remember(state.backendBaseUrl) { mutableStateOf(state.backendBaseUrl) }
    val dateFormatter = remember { SimpleDateFormat("MMM dd, HH:mm:ss", Locale.getDefault()) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.CloudSync, contentDescription = null, tint = WhatsAppBlue)
                    Column {
                        Text("Cloud Sync & Account", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Offline-first Room outbox -> FastAPI & Neon",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = state.isCloudSyncEnabled,
                    onCheckedChange = onToggleCloudSync,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = WhatsAppGreenLight
                    )
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            when (val auth = state.authState) {
                AuthState.NotConfigured -> {
                    Text(
                        text = "Firebase Not Configured Yet",
                        style = MaterialTheme.typography.labelLarge,
                        color = AccentAmber,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Drop google-services.json into app/ and rebuild to enable Google Sign-In.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                AuthState.SignedOut -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Not signed in",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Sign in to sync captured groups with your Extract account.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = onSignIn,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = WhatsAppGreenLight,
                                contentColor = Color.Black
                            )
                        ) {
                            Text("Sign In")
                        }
                    }
                }
                is AuthState.SignedIn -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = auth.displayName ?: "Signed In",
                                style = MaterialTheme.typography.labelLarge,
                                color = WhatsAppGreenLight,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = auth.email ?: auth.uid,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(onClick = onSignOut) {
                            Text("Sign Out")
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SyncMetricPill(
                    label = "Pending",
                    count = state.pendingSyncCount,
                    accentColor = AccentAmber,
                    modifier = Modifier.weight(1f)
                )
                SyncMetricPill(
                    label = "Synced",
                    count = state.syncedCount,
                    accentColor = WhatsAppGreenLight,
                    modifier = Modifier.weight(1f)
                )
                SyncMetricPill(
                    label = "Failed",
                    count = state.failedSyncCount,
                    accentColor = AccentRed,
                    modifier = Modifier.weight(1f)
                )
                SyncMetricPill(
                    label = "Deletes",
                    count = state.pendingDeletionCount,
                    accentColor = WhatsAppBlue,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("Backend Base URL") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = { onSaveBackendUrl(urlInput) },
                    enabled = urlInput.isNotBlank() && urlInput.trim() != state.backendBaseUrl
                ) {
                    Text("Save")
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val cloudUrl = Constants.DEFAULT_BACKEND_BASE_URL
                        urlInput = cloudUrl
                        onSaveBackendUrl(cloudUrl)
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cloud", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(
                    onClick = {
                        val usbUrl = "http://127.0.0.1:8000/"
                        urlInput = usbUrl
                        onSaveBackendUrl(usbUrl)
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("USB Local", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(
                    onClick = {
                        val emuUrl = "http://10.0.2.2:8000/"
                        urlInput = emuUrl
                        onSaveBackendUrl(emuUrl)
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Emulator", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                }
            }
            if (state.backendBaseUrl.contains("://10.0.2.2")) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "10.0.2.2 only works on emulators. On a real phone, tap Cloud (or USB Local + adb reverse tcp:8000 tcp:8000)",
                    style = MaterialTheme.typography.labelSmall,
                    color = AccentAmber
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.lastSyncSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (state.lastSyncTimestamp > 0L) {
                        Text(
                            text = "Last attempt: ${dateFormatter.format(Date(state.lastSyncTimestamp))}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    state.authStatusMessage?.let { msg ->
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = WhatsAppBlue
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = onSyncNow,
                    enabled = !state.isSyncingNow && state.isCloudSyncEnabled,
                    colors = ButtonDefaults.buttonColors(containerColor = WhatsAppBlue)
                ) {
                    if (state.isSyncingNow) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                    } else {
                        Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Sync Now")
                    }
                }
            }
        }
    }
}

@Composable
private fun SyncMetricPill(
    label: String,
    count: Int,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(accentColor.copy(alpha = 0.14f))
            .padding(vertical = 8.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = accentColor
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun DiagnosticLogItem(event: DiagnosticEvent) {
    val dateFormatter = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()) }

    val badgeColor = when (event.eventType) {
        Constants.EVENT_MESSAGE_CAPTURED -> WhatsAppGreenLight
        Constants.EVENT_CORPUS_IMPORTED -> WhatsAppGreenPrimary
        Constants.EVENT_DUPLICATE_DROPPED -> WhatsAppBlue
        Constants.EVENT_UNSELECTED_REJECTED -> AccentRed
        Constants.EVENT_LOW_IMPORTANCE_CHANNEL -> AccentAmber
        Constants.EVENT_NOTIFICATION_REMOVED -> MaterialTheme.colorScheme.onSurfaceVariant
        Constants.EVENT_SYNC_COMPLETED -> WhatsAppGreenLight
        Constants.EVENT_SYNC_FAILED -> AccentRed
        else -> MaterialTheme.colorScheme.onSurface
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(badgeColor.copy(alpha = 0.2f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = event.eventType,
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = dateFormatter.format(Date(event.timestamp)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "${event.groupOrSender} — ${event.details}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
