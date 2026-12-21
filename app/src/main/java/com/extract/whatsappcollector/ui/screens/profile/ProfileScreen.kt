package com.extract.whatsappcollector.ui.screens.profile

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.extract.whatsappcollector.auth.AuthState
import com.extract.whatsappcollector.ui.components.AuthEntryCard
import com.extract.whatsappcollector.ui.screens.diagnostics.DiagnosticsScreen
import com.extract.whatsappcollector.ui.screens.diagnostics.DiagnosticsUiState
import com.extract.whatsappcollector.ui.screens.diagnostics.DiagnosticsViewModel
import com.extract.whatsappcollector.ui.theme.AccentAmber
import com.extract.whatsappcollector.ui.theme.AccentRed
import com.extract.whatsappcollector.ui.theme.LocalExtractColors
import com.extract.whatsappcollector.ui.theme.WhatsAppBlue
import com.extract.whatsappcollector.ui.theme.WhatsAppGreenLight
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    diagnosticsViewModel: DiagnosticsViewModel,
    onNavigateToSources: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val state by diagnosticsViewModel.uiState.collectAsState()
    val semantic = LocalExtractColors.current

    var showPrivacyDisclosure by remember { mutableStateOf(false) }
    var showWipeAllDialog by remember { mutableStateOf(false) }
    var showDeleteAccountDialog by remember { mutableStateOf(false) }
    var showDiagnosticsSheet by remember { mutableStateOf(false) }
    var showAuthSheet by remember { mutableStateOf(false) }
    var showAdvancedSync by remember { mutableStateOf(false) }

    val postNotifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        diagnosticsViewModel.checkPermission(context)
    }

    LaunchedEffect(Unit) {
        diagnosticsViewModel.checkPermission(context)
        diagnosticsViewModel.refreshAuthState()
    }

    LaunchedEffect(state.authState) {
        if (state.authState is AuthState.SignedIn && showAuthSheet) {
            showAuthSheet = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Profile",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Account, permissions, cloud sync & privacy",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            val isListenerReady = state.isPermissionGranted && state.isServiceConnected
            Surface(
                shape = CircleShape,
                color = if (isListenerReady) semantic.verifiedBg else semantic.warningBg
            ) {
                Text(
                    text = if (isListenerReady) "Listener active" else "Setup needed",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isListenerReady) semantic.verifiedInk else semantic.warningInk,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Account Card
            item {
                AccountHeroCard(
                    authState = state.authState,
                    onOpenSignIn = {
                        diagnosticsViewModel.clearAuthStatusMessage()
                        showAuthSheet = true
                    },
                    onSignOut = { diagnosticsViewModel.signOut(context) }
                )
            }

            // 2. Permissions & Setup Card
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, semantic.hairlineBorder)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Permissions & setup",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(12.dp))

                        // Notification Listener Row
                        PermissionStatusRow(
                            title = "WhatsApp Notification Access",
                            subtitle = when {
                                state.isPermissionGranted && state.isServiceConnected ->
                                    "Active and listening for selected groups"
                                state.isPermissionGranted ->
                                    "Permission granted · Waiting for Android listener bind"
                                else ->
                                    "Required to detect & capture group messages"
                            },
                            isGranted = state.isPermissionGranted,
                            actionLabel = if (state.isPermissionGranted) "Settings" else "Enable",
                            onAction = { showPrivacyDisclosure = true }
                        )

                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            Spacer(modifier = Modifier.height(12.dp))
                            HorizontalDivider(thickness = 1.dp, color = semantic.hairlineBorder)
                            Spacer(modifier = Modifier.height(12.dp))

                            PermissionStatusRow(
                                title = "Deadline Reminder Alerts",
                                subtitle = if (state.isPostNotificationsGranted) {
                                    "Enabled for bookmarked opportunities"
                                } else {
                                    "Allow notifications to receive saved deadline alerts"
                                },
                                isGranted = state.isPostNotificationsGranted,
                                actionLabel = if (state.isPostNotificationsGranted) null else "Allow",
                                onAction = {
                                    postNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        HorizontalDivider(thickness = 1.dp, color = semantic.hairlineBorder)
                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onNavigateToSources,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Manage Groups", maxLines = 1)
                            }
                            TextButton(
                                onClick = { diagnosticsViewModel.reopenOnboarding() },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Run Setup Wizard", maxLines = 1)
                            }
                        }
                    }
                }
            }

            // 3. Clean Cloud Sync Card (with collapsed Advanced / Server Settings)
            item {
                UserFriendlyCloudSyncCard(
                    state = state,
                    showAdvanced = showAdvancedSync,
                    onToggleAdvanced = { showAdvancedSync = !showAdvancedSync },
                    onToggleCloudSync = { diagnosticsViewModel.setCloudSyncEnabled(it) },
                    onSaveBackendUrl = { diagnosticsViewModel.saveBackendBaseUrl(it) },
                    onSyncNow = { diagnosticsViewModel.syncNow() }
                )
            }

            // 4. Privacy & Data Controls Card
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, semantic.hairlineBorder)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Privacy & data",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Detect active WhatsApp groups",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Read group titles from active notifications so you can select them in Sources (message bodies are never stored without approval)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(
                                checked = state.isDiscoveryEnabled,
                                onCheckedChange = { diagnosticsViewModel.setDiscoveryEnabled(it) }
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        HorizontalDivider(thickness = 1.dp, color = semantic.hairlineBorder)
                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            text = "AI extraction is off by default for every group unless you turn on 'Allow AI Extraction' in Sources.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = { showWipeAllDialog = true },
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Clear Captured & Cached Data", maxLines = 1)
                        }

                        if (state.authState is AuthState.SignedIn) {
                            Spacer(modifier = Modifier.height(8.dp))
                            TextButton(
                                onClick = { showDeleteAccountDialog = true },
                                enabled = !state.isDeletingAccount,
                                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    if (state.isDeletingAccount) "Deleting Account..." else "Delete Account & All Cloud Data",
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            // 5. Collection Diagnostics Entry
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showDiagnosticsSheet = true },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, semantic.hairlineBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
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
                                    imageVector = Icons.Outlined.Assessment,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = "Collection diagnostics",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${state.totalCapturedCount} captured · ${state.duplicateDroppedCount} dedup · ${state.unselectedRejectedCount} ignored",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Icon(
                            imageVector = Icons.Outlined.ChevronRight,
                            contentDescription = "Inspect diagnostics",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    if (showAuthSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAuthSheet = false },
            containerColor = MaterialTheme.colorScheme.background,
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text(
                    text = "Account Sign In",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Sign in with email or Google to enable cloud extraction and multi-device backup.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(14.dp))
                AuthEntryCard(
                    authState = state.authState,
                    isBusy = state.isAuthBusy,
                    statusMessage = state.authStatusMessage,
                    onSignInWithEmail = { email, pwd -> diagnosticsViewModel.signInWithEmail(email, pwd) },
                    onSignUpWithEmail = { name, email, pwd -> diagnosticsViewModel.signUpWithEmail(name, email, pwd) },
                    onSendPasswordReset = { email -> diagnosticsViewModel.sendPasswordReset(email) },
                    onSignInWithGoogle = { diagnosticsViewModel.signInWithGoogle(context) }
                )
            }
        }
    }

    if (showDiagnosticsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showDiagnosticsSheet = false },
            containerColor = MaterialTheme.colorScheme.background,
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            DiagnosticsScreen(
                viewModel = diagnosticsViewModel,
                modifier = Modifier.fillMaxHeight(0.90f)
            )
        }
    }

    if (showPrivacyDisclosure) {
        AlertDialog(
            onDismissRequest = { showPrivacyDisclosure = false },
            icon = { Icon(Icons.Outlined.Security, contentDescription = null) },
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
                        showPrivacyDisclosure = false
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    },
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Continue to Settings")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPrivacyDisclosure = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showWipeAllDialog) {
        AlertDialog(
            onDismissRequest = { showWipeAllDialog = false },
            title = { Text("Clear all captured data?") },
            text = {
                Text(
                    "This permanently deletes all captured messages, cached opportunities, discovered suggestions, and diagnostic logs from this device, and queues a cloud wipe tombstone when Cloud Sync is enabled."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        diagnosticsViewModel.deleteAllLocalData()
                        showWipeAllDialog = false
                    }
                ) {
                    Text("Delete Everything", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showWipeAllDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showDeleteAccountDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteAccountDialog = false },
            title = { Text("Delete your Extract account?") },
            text = {
                Text(
                    "This permanently deletes your cloud account, synced groups, messages, and saved items from the server, clears all local data, and signs you out."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteAccountDialog = false
                        diagnosticsViewModel.deleteAccount(context)
                    }
                ) {
                    Text("Delete Account", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAccountDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun AccountHeroCard(
    authState: AuthState,
    onOpenSignIn: () -> Unit,
    onSignOut: () -> Unit
) {
    val semantic = LocalExtractColors.current

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, semantic.hairlineBorder)
    ) {
        when (authState) {
            is AuthState.SignedIn -> {
                val label = authState.displayName?.takeIf { it.isNotBlank() }
                    ?: authState.email?.substringBefore("@")
                    ?: "Extract User"
                val initials = label.split(" ")
                    .filter { it.isNotBlank() }
                    .take(2)
                    .joinToString("") { it.first().uppercaseChar().toString() }
                    .ifBlank { "E" }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = initials,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!authState.email.isNullOrBlank()) {
                            Text(
                                text = authState.email,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = onSignOut,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("Sign Out", maxLines = 1)
                    }
                }
            }

            AuthState.SignedOut, AuthState.NotConfigured -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(semantic.neutralTagBg),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PersonOutline,
                                contentDescription = null,
                                tint = semantic.neutralTagInk
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Offline Guest Mode",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (authState == AuthState.NotConfigured) {
                                    "Firebase not configured in app"
                                } else {
                                    "Sign in to sync & extract with cloud"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = onOpenSignIn,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text("Sign In", maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionStatusRow(
    title: String,
    subtitle: String,
    isGranted: Boolean,
    actionLabel: String?,
    onAction: () -> Unit
) {
    val semantic = LocalExtractColors.current

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isGranted) semantic.verifiedBg else semantic.warningBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isGranted) Icons.Outlined.CheckCircle else Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = if (isGranted) semantic.verifiedInk else semantic.warningInk,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (actionLabel != null) {
            Spacer(modifier = Modifier.width(8.dp))
            if (isGranted) {
                TextButton(onClick = onAction) {
                    Text(actionLabel, maxLines = 1)
                }
            } else {
                FilledTonalButton(
                    onClick = onAction,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(actionLabel, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun UserFriendlyCloudSyncCard(
    state: DiagnosticsUiState,
    showAdvanced: Boolean,
    onToggleAdvanced: () -> Unit,
    onToggleCloudSync: (Boolean) -> Unit,
    onSaveBackendUrl: (String) -> Unit,
    onSyncNow: () -> Unit
) {
    val semantic = LocalExtractColors.current
    var urlInput by remember(state.backendBaseUrl) { mutableStateOf(state.backendBaseUrl) }
    val dateFormatter = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, semantic.hairlineBorder)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(WhatsAppBlue.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CloudSync,
                            contentDescription = null,
                            tint = WhatsAppBlue,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Cloud Sync",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (state.isCloudSyncEnabled) {
                                "Automatically sync selected groups"
                            } else {
                                "Paused · Local-only mode"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = state.isCloudSyncEnabled,
                    onCheckedChange = onToggleCloudSync
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    val friendlyStatus = when {
                        state.isSyncingNow -> "Syncing now..."
                        state.pendingSyncCount > 0 -> "${state.pendingSyncCount} message(s) waiting to sync"
                        state.failedSyncCount > 0 -> "${state.failedSyncCount} item(s) could not sync"
                        state.lastSyncTimestamp > 0L -> "Synced · ${dateFormatter.format(Date(state.lastSyncTimestamp))}"
                        else -> "Ready to sync"
                    }
                    Text(
                        text = friendlyStatus,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val isFailedSummary = state.lastSyncSummary.startsWith("Timed out") ||
                        state.lastSyncSummary.startsWith("Cannot connect") ||
                        state.lastSyncSummary.startsWith("Unknown host") ||
                        state.lastSyncSummary.startsWith("Network error") ||
                        state.lastSyncSummary.startsWith("Sync ") ||
                        state.lastSyncSummary.startsWith("Partial sync")
                    val shownMessage = state.authStatusMessage ?: state.lastSyncSummary.takeIf { isFailedSummary }
                    shownMessage?.let { msg ->
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isFailedSummary && state.authStatusMessage == null) AccentRed else WhatsAppBlue
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                FilledTonalButton(
                    onClick = onSyncNow,
                    enabled = !state.isSyncingNow && state.isCloudSyncEnabled
                ) {
                    if (state.isSyncingNow) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Outlined.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Sync Now", maxLines = 1)
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleAdvanced)
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Developer & server settings",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Icon(
                    imageVector = if (showAdvanced) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (showAdvanced) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SyncMiniBadge("Pending", state.pendingSyncCount, semantic.warningBg, semantic.warningInk, Modifier.weight(1f))
                    SyncMiniBadge("Synced", state.syncedCount, semantic.verifiedBg, semantic.verifiedInk, Modifier.weight(1f))
                    SyncMiniBadge("Failed", state.failedSyncCount, semantic.urgentBg, semantic.urgentInk, Modifier.weight(1f))
                    SyncMiniBadge("Deletes", state.pendingDeletionCount, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, Modifier.weight(1f))
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        label = { Text("Server Base URL") },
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val usbUrl = "http://127.0.0.1:8000/"
                            urlInput = usbUrl
                            onSaveBackendUrl(usbUrl)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("USB (127.0.0.1)", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(
                        onClick = {
                            val emuUrl = "http://10.0.2.2:8000/"
                            urlInput = emuUrl
                            onSaveBackendUrl(emuUrl)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Emulator (10.0.2.2)", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (state.backendBaseUrl.contains("://10.0.2.2")) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "10.0.2.2 only works on emulators. On a real phone, tap USB (127.0.0.1) and run: adb reverse tcp:8000 tcp:8000",
                        style = MaterialTheme.typography.labelSmall,
                        color = AccentAmber
                    )
                }
            }
        }
    }
}

@Composable
private fun SyncMiniBadge(
    label: String,
    count: Int,
    bgColor: Color,
    inkColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bgColor)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = inkColor
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = inkColor.copy(alpha = 0.85f)
        )
    }
}
