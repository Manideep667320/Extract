package com.extract.whatsappcollector.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Business
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.extract.whatsappcollector.domain.model.KnowledgeItem
import com.extract.whatsappcollector.domain.model.KnowledgeProvenanceRef
import com.extract.whatsappcollector.ui.theme.LocalExtractColors
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Structured detail modal sheet presenting verified facts, deadline alerts,
 * personal notes, WhatsApp message provenance, and quality feedback.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OpportunityDetailSheet(
    viewModel: OpportunityDetailViewModel
) {
    val state by viewModel.uiState.collectAsState()
    val item = state.item ?: return

    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val semantic = LocalExtractColors.current
    val dateFormatter = remember { SimpleDateFormat("MMM d, yyyy · HH:mm", Locale.getDefault()) }

    var noteDraft by remember(item.id, item.savedNotes) { mutableStateOf(item.savedNotes.orEmpty()) }
    var pendingReminderMillis by remember { mutableStateOf<Long?>(null) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val triggerAt = pendingReminderMillis
        pendingReminderMillis = null
        if (granted && triggerAt != null) {
            viewModel.saveBookmarkAndReminder(
                saved = true,
                notes = noteDraft,
                reminderAt = triggerAt,
                confirmationText = "Reminder scheduled"
            )
        } else if (triggerAt != null) {
            // Persist bookmark and reminder timestamp cleanly even if notification permission declined
            viewModel.saveBookmarkAndReminder(
                saved = true,
                notes = noteDraft,
                reminderAt = triggerAt,
                confirmationText = "Reminder saved (enable notifications in Settings to alert)"
            )
        }
    }

    fun requestScheduleReminder(triggerAtMillis: Long) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                pendingReminderMillis = triggerAtMillis
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        viewModel.saveBookmarkAndReminder(
            saved = true,
            notes = noteDraft,
            reminderAt = triggerAtMillis,
            confirmationText = "Reminder scheduled"
        )
    }

    ModalBottomSheet(
        onDismissRequest = { viewModel.dismiss() },
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp)
        ) {
            // 1. Metadata strip + circular close button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(semantic.neutralTagBg)
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = KnowledgeUiMapper.categoryLabel(item.category),
                            style = MaterialTheme.typography.labelSmall,
                            color = semantic.neutralTagInk,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    val (qBg, qInk, qText) = when {
                        item.isLocalFallback -> Triple(semantic.warningBg, semantic.warningInk, "Local preview")
                        item.validationQuality == "VERIFIED" -> Triple(semantic.verifiedBg, semantic.verifiedInk, "Verified")
                        item.validationQuality == "PARTIAL" -> Triple(semantic.warningBg, semantic.warningInk, "Partial")
                        else -> Triple(semantic.urgentBg, semantic.urgentInk, "Unverified")
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(qBg)
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = qText,
                            style = MaterialTheme.typography.labelSmall,
                            color = qInk,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Surface(
                    onClick = { viewModel.dismiss() },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(32.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Close detail",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 2. Hero headline, organization & summary
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            val org = item.organization?.takeIf { it.isNotBlank() }
            val deadlineChip = KnowledgeUiMapper.formatDeadlineLabel(item.deadlineAt, item.status)
            if (org != null || deadlineChip != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (org != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Business,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = org,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    if (deadlineChip != null) {
                        val isUrgent = deadlineChip == "Due today" || deadlineChip.endsWith("d left")
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (isUrgent) semantic.urgentBg else semantic.neutralTagBg)
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = deadlineChip,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isUrgent) semantic.urgentInk else semantic.neutralTagInk,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = item.summary,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // 3. Primary Actions
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!item.url.isNullOrBlank()) {
                    Button(
                        onClick = { runCatching { uriHandler.openUri(item.url) } },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Icon(
                            Icons.AutoMirrored.Outlined.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Open Link", maxLines = 1)
                    }
                }

                if (item.isSaved) {
                    FilledTonalButton(
                        onClick = {
                            viewModel.saveBookmarkAndReminder(
                                saved = false,
                                notes = noteDraft,
                                reminderAt = item.reminderAt
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Filled.Bookmark, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Saved", maxLines = 1)
                    }
                } else {
                    OutlinedButton(
                        onClick = {
                            viewModel.saveBookmarkAndReminder(
                                saved = true,
                                notes = noteDraft,
                                reminderAt = item.reminderAt
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Outlined.BookmarkBorder, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save", maxLines = 1)
                    }
                }
            }

            state.statusMessage?.let { msg ->
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            // 4. Extracted Details Bento Surface
            Spacer(modifier = Modifier.height(18.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.background,
                border = BorderStroke(1.dp, semantic.hairlineBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Extracted details",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    val factPairs = buildDetailFacts(item, dateFormatter)
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        factPairs.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                pair.forEach { (label, value) ->
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = label.uppercase(Locale.getDefault()),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = value ?: "Not stated",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                            fontWeight = if (value != null) FontWeight.Medium else FontWeight.Normal
                                        )
                                    }
                                }
                                if (pair.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }

            // 5. Reminder & Personal Note Card
            Spacer(modifier = Modifier.height(14.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.background,
                border = BorderStroke(1.dp, semantic.hairlineBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Reminder & note",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (item.reminderAt != null && item.reminderAt > System.currentTimeMillis()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.NotificationsActive,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = dateFormatter.format(Date(item.reminderAt)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val now = System.currentTimeMillis()
                        FilterChip(
                            selected = false,
                            onClick = { requestScheduleReminder(computeTomorrowNineAmMillis()) },
                            label = { Text("Tomorrow 9 AM") },
                            leadingIcon = { Icon(Icons.Outlined.Schedule, null, Modifier.size(15.dp)) },
                            shape = RoundedCornerShape(8.dp)
                        )
                        FilterChip(
                            selected = false,
                            onClick = { requestScheduleReminder(now + TimeUnit.HOURS.toMillis(6)) },
                            label = { Text("In 6 hours") },
                            shape = RoundedCornerShape(8.dp)
                        )
                        val dl = item.deadlineAt
                        if (dl != null && dl - TimeUnit.DAYS.toMillis(1) > now) {
                            FilterChip(
                                selected = false,
                                onClick = { requestScheduleReminder(dl - TimeUnit.DAYS.toMillis(1)) },
                                label = { Text("1d before deadline") },
                                shape = RoundedCornerShape(8.dp)
                            )
                        }
                        if (item.reminderAt != null) {
                            FilterChip(
                                selected = false,
                                onClick = {
                                    viewModel.saveBookmarkAndReminder(
                                        saved = item.isSaved,
                                        notes = noteDraft,
                                        reminderAt = null,
                                        confirmationText = "Reminder cleared"
                                    )
                                },
                                label = { Text("Clear reminder") },
                                shape = RoundedCornerShape(8.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = noteDraft,
                        onValueChange = { noteDraft = it },
                        label = { Text("Personal note") },
                        placeholder = { Text("Add application status, referral contact, or prep note") },
                        maxLines = 3,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        FilledTonalButton(
                            onClick = {
                                viewModel.saveBookmarkAndReminder(
                                    saved = true,
                                    notes = noteDraft,
                                    reminderAt = item.reminderAt,
                                    confirmationText = "Note saved"
                                )
                            },
                            enabled = !state.isSavingAction,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Save Note")
                        }
                    }
                }
            }

            // 6. Provenance & Supporting WhatsApp Messages
            Spacer(modifier = Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Source provenance",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (state.isLoadingDetail) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))

            if (item.provenance.isEmpty()) {
                Text(
                    text = if (state.isLoadingDetail) {
                        "Loading supporting messages..."
                    } else {
                        "Attributed to ${item.sourceNames.joinToString(", ").ifBlank { "authorized source" }} (${item.sourceCount} message ref)."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item.provenance.forEach { ref ->
                        ProvenanceMessageBlock(ref = ref, dateFormatter = dateFormatter)
                    }
                }
            }

            if (item.updateHistory.isNotEmpty()) {
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "Update timeline",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item.updateHistory.forEach { diff ->
                        Text(
                            text = "• ${diff.field}: ${diff.oldValue ?: "unset"} -> ${diff.newValue ?: "updated"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (!item.isLocalFallback) {
                Spacer(modifier = Modifier.height(18.dp))
                Text(
                    text = "Report extraction quality",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val feedbackOptions = listOf(
                        "USEFUL" to "Useful",
                        "EXPIRED" to "Mark Expired",
                        "INCORRECT_FIELD" to "Incorrect Field",
                        "DUPLICATE" to "Duplicate",
                        "IRRELEVANT" to "Irrelevant"
                    )
                    feedbackOptions.forEach { (code, label) ->
                        OutlinedButton(
                            onClick = { viewModel.submitFeedback(code) },
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(label, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProvenanceMessageBlock(
    ref: KnowledgeProvenanceRef,
    dateFormatter: SimpleDateFormat
) {
    val semantic = LocalExtractColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.background,
        border = BorderStroke(1.dp, semantic.hairlineBorder)
    ) {
        Row(modifier = Modifier.padding(12.dp)) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(44.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.primary)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${ref.sourceName} · ${ref.senderName}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = ref.contributionType.lowercase().replace('_', ' '),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = ref.messageText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (ref.messageTimestamp > 0L) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = dateFormatter.format(Date(ref.messageTimestamp)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

private fun buildDetailFacts(
    item: KnowledgeItem,
    dateFormatter: SimpleDateFormat
): List<Pair<String, String?>> {
    val attrs = item.categoryAttributes
    return buildList {
        add("Deadline" to item.deadlineAt?.let { dateFormatter.format(Date(it)) })
        add("Location" to (item.location ?: attrs["location_or_mode"]))
        attrs["compensation"]?.let { add("Compensation" to it) } ?: run {
            if (item.category in listOf("JOB_INTERNSHIP", "REFERRAL_PLACEMENT")) {
                add("Compensation" to null)
            }
        }
        attrs["eligibility"]?.let { add("Eligibility" to it) } ?: run {
            if (item.category in listOf("JOB_INTERNSHIP", "HACKATHON_EVENT", "SCHOLARSHIP_PROGRAM")) {
                add("Eligibility" to null)
            }
        }
        attrs["role"]?.let { add("Role" to it) }
        attrs["cost"]?.let { add("Cost" to it) }
        attrs["skills"]?.let { add("Skills" to it) }
        add("Status" to item.status)
    }
}

private fun computeTomorrowNineAmMillis(): Long {
    val cal = Calendar.getInstance()
    cal.add(Calendar.DAY_OF_YEAR, 1)
    cal.set(Calendar.HOUR_OF_DAY, 9)
    cal.set(Calendar.MINUTE, 0)
    cal.set(Calendar.SECOND, 0)
    cal.set(Calendar.MILLISECOND, 0)
    return cal.timeInMillis
}
