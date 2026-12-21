package com.extract.whatsappcollector.ui.screens.onboarding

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.extract.whatsappcollector.auth.AuthState
import com.extract.whatsappcollector.ui.components.AuthEntryCard
import com.extract.whatsappcollector.ui.screens.diagnostics.DiagnosticsViewModel
import com.extract.whatsappcollector.ui.screens.groups.GroupManagementViewModel
import com.extract.whatsappcollector.ui.theme.LocalExtractColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class OnboardingStep(val stepNumber: Int, val label: String) {
    ACCOUNT(1, "Account"),
    PERMISSIONS(2, "Permissions"),
    GROUPS(3, "Groups")
}

@Composable
fun OnboardingScreen(
    diagnosticsViewModel: DiagnosticsViewModel,
    groupViewModel: GroupManagementViewModel,
    onOpenImportChat: () -> Unit,
    onCompleted: () -> Unit
) {
    val context = LocalContext.current
    val diagState by diagnosticsViewModel.uiState.collectAsState()
    val groupState by groupViewModel.uiState.collectAsState()
    val semantic = LocalExtractColors.current

    var currentStep by remember {
        mutableStateOf(
            when {
                diagState.authState !is AuthState.SignedIn -> OnboardingStep.ACCOUNT
                !diagState.isPermissionGranted -> OnboardingStep.PERMISSIONS
                else -> OnboardingStep.GROUPS
            }
        )
    }

    LaunchedEffect(Unit) {
        diagnosticsViewModel.checkPermission(context)
        diagnosticsViewModel.refreshAuthState()
    }

    // Automatically advance from Account -> Permissions once signed in
    LaunchedEffect(diagState.authState) {
        if (diagState.authState is AuthState.SignedIn && currentStep == OnboardingStep.ACCOUNT) {
            diagnosticsViewModel.clearAuthStatusMessage()
            currentStep = OnboardingStep.PERMISSIONS
        }
    }

    // Trigger notification scan whenever entering Permissions (if granted) or Groups step
    LaunchedEffect(currentStep, diagState.isPermissionGranted, groupState.isServiceActive) {
        if (currentStep == OnboardingStep.GROUPS && (diagState.isPermissionGranted || groupState.isServiceActive)) {
            groupViewModel.scanActiveNotifications()
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            // Top Brand & Progress Header
            Text(
                text = "Extract",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "Step ${currentStep.stepNumber} of 3 · ${currentStep.label}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OnboardingStep.entries.forEach { step ->
                    val active = step.stepNumber <= currentStep.stepNumber
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(
                                if (active) MaterialTheme.colorScheme.primary
                                else semantic.hairlineBorder
                            )
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            when (currentStep) {
                OnboardingStep.ACCOUNT -> {
                    AccountOnboardingStep(
                        authState = diagState.authState,
                        isBusy = diagState.isAuthBusy,
                        statusMessage = diagState.authStatusMessage,
                        onSignInWithEmail = { email, pwd -> diagnosticsViewModel.signInWithEmail(email, pwd) },
                        onSignUpWithEmail = { name, email, pwd -> diagnosticsViewModel.signUpWithEmail(name, email, pwd) },
                        onSendPasswordReset = { email -> diagnosticsViewModel.sendPasswordReset(email) },
                        onSignInWithGoogle = { diagnosticsViewModel.signInWithGoogle(context) },
                        onSkipToPermissions = {
                            diagnosticsViewModel.clearAuthStatusMessage()
                            currentStep = OnboardingStep.PERMISSIONS
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                OnboardingStep.PERMISSIONS -> {
                    PermissionsOnboardingStep(
                        isNotificationListenerGranted = diagState.isPermissionGranted,
                        isPostNotificationsGranted = diagState.isPostNotificationsGranted,
                        onCheckPermission = { diagnosticsViewModel.checkPermission(context) },
                        onBack = if (diagState.authState !is AuthState.SignedIn) {
                            { currentStep = OnboardingStep.ACCOUNT }
                        } else {
                            null
                        },
                        onContinue = { currentStep = OnboardingStep.GROUPS },
                        modifier = Modifier.weight(1f)
                    )
                }

                OnboardingStep.GROUPS -> {
                    GroupsOnboardingStep(
                        discoveredGroups = groupState.discoveredUnmonitoredGroups,
                        connectedGroupsCount = groupState.groups.size,
                        isServiceActive = groupState.isServiceActive || diagState.isPermissionGranted,
                        onRescan = { groupViewModel.scanActiveNotifications() },
                        onConnectSelected = { selectedNames ->
                            groupViewModel.connectGroupsBatch(selectedNames)
                            onCompleted()
                        },
                        onAddManualGroup = { name ->
                            groupViewModel.addGroup(name, preferCanonicalName = true)
                        },
                        onOpenImportChat = onOpenImportChat,
                        onBack = { currentStep = OnboardingStep.PERMISSIONS },
                        onFinish = onCompleted,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun AccountOnboardingStep(
    authState: AuthState,
    isBusy: Boolean,
    statusMessage: String?,
    onSignInWithEmail: (String, String) -> Unit,
    onSignUpWithEmail: (String, String, String) -> Unit,
    onSendPasswordReset: (String) -> Unit,
    onSignInWithGoogle: () -> Unit,
    onSkipToPermissions: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Text(
                text = "Sign in to Extract",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Create an account or sign in to sync your chosen WhatsApp groups, extracted opportunities, and bookmarks securely across devices.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(18.dp))

            AuthEntryCard(
                authState = authState,
                isBusy = isBusy,
                statusMessage = statusMessage,
                onSignInWithEmail = onSignInWithEmail,
                onSignUpWithEmail = onSignUpWithEmail,
                onSendPasswordReset = onSendPasswordReset,
                onSignInWithGoogle = onSignInWithGoogle
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        TextButton(
            onClick = onSkipToPermissions,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        ) {
            Text(
                text = "Continue without account (offline preview mode)",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PermissionsOnboardingStep(
    isNotificationListenerGranted: Boolean,
    isPostNotificationsGranted: Boolean,
    onCheckPermission: () -> Unit,
    onBack: (() -> Unit)?,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val semantic = LocalExtractColors.current
    var showPrivacyNotice by remember { mutableStateOf(false) }

    val postNotifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        onCheckPermission()
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
            Text(
                text = "Grant Required Permissions",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Extract only reads notifications from WhatsApp groups you explicitly connect. Personal 1-on-1 chats are never saved.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(18.dp))

            // 1. Notification Access Permission Card
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    1.dp,
                    if (isNotificationListenerGranted) MaterialTheme.colorScheme.primary else semantic.hairlineBorder
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isNotificationListenerGranted) semantic.verifiedBg else semantic.warningBg
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isNotificationListenerGranted) Icons.Default.CheckCircle else Icons.Outlined.NotificationsActive,
                                    contentDescription = null,
                                    tint = if (isNotificationListenerGranted) semantic.verifiedInk else semantic.warningInk
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = "Notification Access",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (isNotificationListenerGranted) "Granted" else "Required for group detection & capture",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isNotificationListenerGranted) semantic.verifiedInk else semantic.warningInk
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Allows Extract to detect active WhatsApp groups and capture messages exclusively from groups you select next.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (!isNotificationListenerGranted) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = { showPrivacyNotice = true },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Grant Notification Access")
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 2. Post Notifications Permission Card (Android 13+)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (isPostNotificationsGranted) MaterialTheme.colorScheme.primary else semantic.hairlineBorder
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isPostNotificationsGranted) semantic.verifiedBg else semantic.neutralTagBg
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isPostNotificationsGranted) Icons.Default.CheckCircle else Icons.Default.Notifications,
                                    contentDescription = null,
                                    tint = if (isPostNotificationsGranted) semantic.verifiedInk else semantic.neutralTagInk
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Deadline Alerts",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (isPostNotificationsGranted) "Allowed" else "Recommended for saved reminders",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isPostNotificationsGranted) semantic.verifiedInk else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (!isPostNotificationsGranted) {
                            Spacer(modifier = Modifier.height(12.dp))
                            OutlinedButton(
                                onClick = { postNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Allow Reminder Notifications")
                            }
                        }
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onContinue,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text(
                    text = if (isNotificationListenerGranted) "Continue to Group Selection" else "Continue Anyway (Import Only)",
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (onBack != null) {
                TextButton(
                    onClick = onBack,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text("Back to Sign In")
                }
            }
        }
    }

    if (showPrivacyNotice) {
        AlertDialog(
            onDismissRequest = { showPrivacyNotice = false },
            icon = { Icon(Icons.Outlined.Security, contentDescription = null) },
            title = { Text("Notification Access Privacy") },
            text = {
                Text(
                    "• Direct 1-on-1 chats are ignored immediately without saving message text.\n" +
                        "• Only groups you choose in the next step have their messages captured.\n" +
                        "• You can pause, revoke AI access, or delete any group anytime."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showPrivacyNotice = false
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                ) {
                    Text("Open Settings")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPrivacyNotice = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun GroupsOnboardingStep(
    discoveredGroups: List<com.extract.whatsappcollector.domain.model.DiscoveredGroup>,
    connectedGroupsCount: Int,
    isServiceActive: Boolean,
    onRescan: () -> Unit,
    onConnectSelected: (List<String>) -> Unit,
    onAddManualGroup: (String) -> Unit,
    onOpenImportChat: () -> Unit,
    onBack: () -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedMap = remember { mutableStateMapOf<String, Boolean>() }
    var manualName by remember { mutableStateOf("") }
    val semantic = LocalExtractColors.current
    val dateFormatter = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()) }

    val selectedCount = discoveredGroups.count { selectedMap[it.groupName.trim().lowercase()] == true }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Connect Relevant Groups",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Select which WhatsApp groups Extract should monitor.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (isServiceActive) {
                IconButton(onClick = onRescan) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Rescan active WhatsApp notifications",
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
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = Icons.Outlined.Lock,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Android does not allow any app to read WhatsApp's private chat list directly. Groups with active WhatsApp notifications appear below automatically; you can also add a group by exact name or import a chat export.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Quick manual add + import row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = manualName,
                onValueChange = { manualName = it },
                placeholder = { Text("Exact group name (optional)") },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f)
            )
            FilledTonalButton(
                onClick = {
                    if (manualName.isNotBlank()) {
                        onAddManualGroup(manualName)
                        manualName = ""
                    }
                },
                enabled = manualName.isNotBlank()
            ) {
                Text("Add")
            }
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
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = if (connectedGroupsCount > 0) {
                            "$connectedGroupsCount group(s) connected"
                        } else {
                            "No active WhatsApp group notifications right now"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Enter a group name above, import a chat export, or finish setup and connect groups in Sources as notifications arrive.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(onClick = onOpenImportChat) {
                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Import WhatsApp Chat (.txt / .zip)")
                    }
                }
            }
        } else {
            Text(
                text = "Detected from WhatsApp notifications (${discoveredGroups.size})",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(discoveredGroups, key = { it.groupName.trim().lowercase() }) { grp ->
                    val key = grp.groupName.trim().lowercase()
                    val checked = selectedMap[key] == true
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedMap[key] = !checked },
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
                                onCheckedChange = { selectedMap[key] = it }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = grp.groupName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Detected ${dateFormatter.format(Date(grp.lastSeenTimestamp))}",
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

        Button(
            onClick = {
                if (selectedCount > 0) {
                    val chosen = discoveredGroups
                        .filter { selectedMap[it.groupName.trim().lowercase()] == true }
                        .map { it.groupName }
                    onConnectSelected(chosen)
                } else {
                    onFinish()
                }
            },
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Text(
                text = when {
                    selectedCount > 0 -> "Connect $selectedCount Group(s) & Start"
                    connectedGroupsCount > 0 -> "Finish Setup ($connectedGroupsCount Connected)"
                    else -> "Finish Setup"
                },
                fontWeight = FontWeight.SemiBold
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = onBack) {
                Text("Back")
            }
            if (discoveredGroups.isNotEmpty()) {
                TextButton(onClick = onOpenImportChat) {
                    Text("Import Chat Instead")
                }
            }
        }
    }
}
