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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.PersonRemove
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.extract.whatsappcollector.auth.AuthState
import com.extract.whatsappcollector.ui.components.AuthEntryCard
import com.extract.whatsappcollector.ui.screens.diagnostics.DiagnosticsScreen
import com.extract.whatsappcollector.ui.screens.diagnostics.DiagnosticsUiState
import com.extract.whatsappcollector.ui.screens.diagnostics.DiagnosticsViewModel
import com.extract.whatsappcollector.ui.theme.LocalExtractColors
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Calm, plain-English Profile & Settings hub featuring glanceable capture/sync
 * status tiles, grouped preference rows, friendly error copy, and tucked-away
 * destructive actions.
 */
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
    val numFmt = remember { NumberFormat.getIntegerInstance() }

    var showPrivacyDisclosure by remember { mutableStateOf(false) }
    var showWipeAllDialog by remember { mutableStateOf(false) }
    var showDeleteAccountDialog by remember { mutableStateOf(false) }
    var showDiagnosticsSheet by remember { mutableStateOf(false) }
    var showAuthSheet by remember { mutableStateOf(false) }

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

    val isCapturing = state.isPermissionGranted && state.isServiceConnected

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Profile",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )

            Surface(
                shape = CircleShape,
                color = if (isCapturing) semantic.verifiedBg else semantic.warningBg
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (isCapturing) semantic.verifiedInk else semantic.warningInk)
                    )
                    Text(
                        text = if (isCapturing) "Capturing" else "Needs setup",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isCapturing) semantic.verifiedInk else semantic.warningInk,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Account Card
            item(key = "account") {
                AccountHeroCard(
                    authState = state.authState,
                    onOpenSignIn = {
                        diagnosticsViewModel.clearAuthStatusMessage()
                        showAuthSheet = true
                    },
                    onSignOut = { diagnosticsViewModel.signOut(context) }
                )
            }

            // 2. Glanceable Status Strip
            item(key = "health_strip") {
                HealthSummaryStrip(
                    state = state,
                    isCapturing = isCapturing,
                    onTapCapture = { showPrivacyDisclosure = true },
                    onTapSync = {
                        if (state.isCloudSyncEnabled && !state.isSyncingNow) {
                            diagnosticsViewModel.syncNow()
                        }
                    }
                )
            }

            // 3. Setup & Permissions Group
            item(key = "setup_group") {
                SettingsSection(title = "SETUP") {
                    SettingsRowItem(
                        icon = Icons.Outlined.NotificationsActive,
                        iconBg = if (state.isPermissionGranted) semantic.verifiedBg else semantic.warningBg,
                        iconTint = if (state.isPermissionGranted) semantic.verifiedInk else semantic.warningInk,
                        title = "WhatsApp access",
                        subtitle = when {
                            isCapturing -> "Reading selected group alerts"
                            state.isPermissionGranted -> "Waiting for Android to reconnect"
                            else -> "Required to detect new group messages"
                        },
                        onClick = { showPrivacyDisclosure = true },
                        trailing = {
                            StatusPillAction(
                                label = if (state.isPermissionGranted) "Manage" else "Enable",
                                emphasized = !state.isPermissionGranted,
                                onClick = { showPrivacyDisclosure = true }
                            )
                        }
                    )

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        SettingsRowDivider()
                        SettingsRowItem(
                            icon = Icons.Outlined.NotificationsNone,
                            iconBg = if (state.isPostNotificationsGranted) semantic.verifiedBg else semantic.warningBg,
                            iconTint = if (state.isPostNotificationsGranted) semantic.verifiedInk else semantic.warningInk,
                            title = "Deadline reminders",
                            subtitle = if (state.isPostNotificationsGranted) {
                                "Alerts enabled for saved items"
                            } else {
                                "Allow notifications for due dates"
                            },
                            onClick = {
                                if (!state.isPostNotificationsGranted) {
                                    postNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            trailing = {
                                if (state.isPostNotificationsGranted) {
                                    Text(
                                        text = "On",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = semantic.verifiedInk
                                    )
                                } else {
                                    StatusPillAction(
                                        label = "Allow",
                                        emphasized = true,
                                        onClick = {
                                            postNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                    )
                                }
                            }
                        )
                    }

                    SettingsRowDivider()
                    SettingsRowItem(
                        icon = Icons.Outlined.AutoAwesome,
                        iconBg = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.primary,
                        title = "Quick start guide",
                        subtitle = "Replay onboarding walkthrough",
                        onClick = { diagnosticsViewModel.reopenOnboarding() },
                        trailing = {
                            Icon(
                                imageVector = Icons.Outlined.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    )
                }
            }

            // 4. Cloud & Privacy Group
            item(key = "cloud_privacy_group") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsSection(title = "CLOUD & PRIVACY") {
                        CloudSyncRow(
                            state = state,
                            onToggleCloudSync = { diagnosticsViewModel.setCloudSyncEnabled(it) },
                            onSyncNow = { diagnosticsViewModel.syncNow() }
                        )

                        SettingsRowDivider()
                        SettingsRowItem(
                            icon = Icons.Outlined.Visibility,
                            iconBg = semantic.neutralTagBg,
                            iconTint = MaterialTheme.colorScheme.onSurface,
                            title = "Suggest new groups",
                            subtitle = "Show group names from alerts without storing unselected chats",
                            trailing = {
                                Switch(
                                    checked = state.isDiscoveryEnabled,
                                    onCheckedChange = { diagnosticsViewModel.setDiscoveryEnabled(it) }
                                )
                            }
                        )
                    }

                    Text(
                        text = "AI extraction stays off for every group until you opt in under Sources. Phone numbers are redacted before processing.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )
                }
            }

            // 5. Activity & Groups Group
            item(key = "activity_group") {
                SettingsSection(title = "ACTIVITY") {
                    SettingsRowItem(
                        icon = Icons.Outlined.Forum,
                        iconBg = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.primary,
                        title = "Connected groups",
                        subtitle = "Choose which chats Extract monitors",
                        onClick = onNavigateToSources,
                        trailing = {
                            Icon(
                                imageVector = Icons.Outlined.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    )
                    SettingsRowDivider()
                    SettingsRowItem(
                        icon = Icons.Outlined.Assessment,
                        iconBg = semantic.neutralTagBg,
                        iconTint = MaterialTheme.colorScheme.onSurface,
                        title = "Capture activity & health",
                        subtitle = "${numFmt.format(state.totalCapturedCount)} saved · ${numFmt.format(state.duplicateDroppedCount)} duplicates skipped",
                        onClick = { showDiagnosticsSheet = true },
                        trailing = {
                            Icon(
                                imageVector = Icons.Outlined.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    )
                }
            }

            // 6. Calm Destructive Data Group
            item(key = "data_group") {
                SettingsSection(title = "DATA") {
                    SettingsRowItem(
                        icon = Icons.Outlined.DeleteOutline,
                        iconBg = semantic.urgentBg,
                        iconTint = semantic.urgentInk,
                        title = "Clear local messages & cache",
                        subtitle = "Removes captured data from this phone",
                        titleColor = MaterialTheme.colorScheme.error,
                        onClick = { showWipeAllDialog = true },
                        trailing = {
                            Icon(
                                imageVector = Icons.Outlined.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    )
                    if (state.authState is AuthState.SignedIn) {
                        SettingsRowDivider()
                        SettingsRowItem(
                            icon = Icons.Outlined.PersonRemove,
                            iconBg = semantic.urgentBg,
                            iconTint = semantic.urgentInk,
                            title = if (state.isDeletingAccount) "Deleting account..." else "Delete account",
                            subtitle = "Permanently erases your cloud backup & groups",
                            titleColor = MaterialTheme.colorScheme.error,
                            onClick = { if (!state.isDeletingAccount) showDeleteAccountDialog = true },
                            trailing = {
                                Icon(
                                    imageVector = Icons.Outlined.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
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
                    text = "Sign in to Extract",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Back up your groups and unlock cloud opportunity extraction.",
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
            title = { Text("WhatsApp notification access") },
            text = {
                Text(
                    "Extract only reads incoming notifications from groups you choose in Sources.\n\n" +
                        "• Direct 1-on-1 chats and unselected groups are ignored.\n" +
                        "• You control cloud sync and AI extraction individually per group."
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
                    Text("Open Settings")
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
            title = { Text("Clear local data?") },
            text = {
                Text(
                    "This deletes all captured messages, cached opportunities, and activity logs from this device. When Cloud Sync is on, a wipe request is also queued."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        diagnosticsViewModel.deleteAllLocalData()
                        showWipeAllDialog = false
                    }
                ) {
                    Text("Clear Data", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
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
            title = { Text("Delete your account?") },
            text = {
                Text(
                    "This permanently deletes your cloud account, synced groups, messages, and saved items, clears local data, and signs you out."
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
        shape = RoundedCornerShape(14.dp),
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
                            .size(50.dp)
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
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text("Sign out", maxLines = 1, style = MaterialTheme.typography.labelLarge)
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
                                .size(48.dp)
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
                                text = "Guest mode",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (authState == AuthState.NotConfigured) {
                                    "Cloud sign-in unavailable in this build"
                                } else {
                                    "Sign in to sync & extract opportunities"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = onOpenSignIn,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text("Sign in", maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun HealthSummaryStrip(
    state: DiagnosticsUiState,
    isCapturing: Boolean,
    onTapCapture: () -> Unit,
    onTapSync: () -> Unit
) {
    val semantic = LocalExtractColors.current
    val numFmt = remember { NumberFormat.getIntegerInstance() }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            onClick = onTapCapture,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, semantic.hairlineBorder)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = "CAPTURE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (isCapturing) "Active" else "Off",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (isCapturing) semantic.verifiedInk else semantic.warningInk
                )
                Text(
                    text = "${numFmt.format(state.totalCapturedCount)} messages saved",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        val syncHeadline = when {
            !state.isCloudSyncEnabled -> "Paused"
            state.isSyncingNow -> "Syncing..."
            state.pendingSyncCount > 0 -> "${numFmt.format(state.pendingSyncCount)} waiting"
            state.failedSyncCount > 0 -> "${state.failedSyncCount} need retry"
            else -> "Up to date"
        }
        val syncAccent = when {
            !state.isCloudSyncEnabled -> MaterialTheme.colorScheme.onSurfaceVariant
            state.failedSyncCount > 0 -> semantic.warningInk
            state.pendingSyncCount > 0 -> MaterialTheme.colorScheme.primary
            else -> semantic.verifiedInk
        }

        Surface(
            onClick = onTapSync,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, semantic.hairlineBorder)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = "CLOUD SYNC",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = syncHeadline,
                    style = MaterialTheme.typography.titleMedium,
                    color = syncAccent,
                    maxLines = 1
                )
                Text(
                    text = if (state.isCloudSyncEnabled) "Tap to sync now" else "Local only mode",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun CloudSyncRow(
    state: DiagnosticsUiState,
    onToggleCloudSync: (Boolean) -> Unit,
    onSyncNow: () -> Unit
) {
    val semantic = LocalExtractColors.current
    val dateFormatter = remember { SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()) }
    val friendlyError = remember(state.lastSyncSummary) {
        humanizeSyncMessage(state.lastSyncSummary)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.CloudSync,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Cloud backup & sync",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val statusText = when {
                    !state.isCloudSyncEnabled -> "Paused · kept on this device"
                    state.isSyncingNow -> "Uploading your latest messages..."
                    state.lastSyncTimestamp > 0L && friendlyError == null ->
                        "Last synced ${dateFormatter.format(Date(state.lastSyncTimestamp))}"
                    state.pendingSyncCount > 0 ->
                        "${state.pendingSyncCount} message(s) queued to upload"
                    else -> "Syncs automatically on internet"
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Switch(
                checked = state.isCloudSyncEnabled,
                onCheckedChange = onToggleCloudSync
            )
        }

        val bannerMsg = state.authStatusMessage ?: friendlyError
        if (state.isCloudSyncEnabled && (bannerMsg != null || state.pendingSyncCount > 0 || state.failedSyncCount > 0)) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (bannerMsg != null) {
                    Text(
                        text = bannerMsg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (friendlyError != null && state.authStatusMessage == null) {
                            semantic.warningInk
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }

                FilledTonalButton(
                    onClick = onSyncNow,
                    enabled = !state.isSyncingNow,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    if (state.isSyncingNow) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Outlined.Sync, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("Sync now", maxLines = 1, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    val semantic = LocalExtractColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp)
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, semantic.hairlineBorder)
        ) {
            Column(content = content)
        }
    }
}

@Composable
private fun SettingsRowItem(
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color,
    title: String,
    subtitle: String,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit
) {
    val rowMod = if (onClick != null) {
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    } else {
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp)
    }

    Row(
        modifier = rowMod,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(iconBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(19.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        trailing()
    }
}

@Composable
private fun SettingsRowDivider() {
    val semantic = LocalExtractColors.current
    HorizontalDivider(
        modifier = Modifier.padding(start = 64.dp),
        thickness = 1.dp,
        color = semantic.hairlineBorder
    )
}

@Composable
private fun StatusPillAction(
    label: String,
    emphasized: Boolean,
    onClick: () -> Unit
) {
    if (emphasized) {
        FilledTonalButton(
            onClick = onClick,
            shape = CircleShape,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
        ) {
            Text(label, maxLines = 1, style = MaterialTheme.typography.labelLarge)
        }
    } else {
        TextButton(
            onClick = onClick,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Text(label, maxLines = 1, style = MaterialTheme.typography.labelLarge)
        }
    }
}

private fun humanizeSyncMessage(raw: String): String? {
    if (raw.isBlank()) return null
    return when {
        raw.contains("HTTP 401") || raw.contains("auth", ignoreCase = true) ->
            "Sign in again to resume cloud sync."
        raw.contains("HTTP 5") ->
            "Extract server is waking up or busy — try again in a moment."
        raw.startsWith("Timed out") ->
            "Connection timed out. We'll retry automatically."
        raw.startsWith("Cannot connect") || raw.startsWith("Unknown host") || raw.startsWith("Network error") ->
            "Couldn't reach the cloud right now. Will retry when online."
        raw.startsWith("Sync ") || raw.startsWith("Partial sync") ->
            "Some messages couldn't upload yet — tap Sync now to retry."
        else -> null
    }
}
