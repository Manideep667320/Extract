package com.extract.whatsappcollector.ui.screens.saved

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.extract.whatsappcollector.domain.model.KnowledgeItem
import com.extract.whatsappcollector.ui.components.EditorialEmptyState
import com.extract.whatsappcollector.ui.components.KnowledgeUiMapper
import com.extract.whatsappcollector.ui.theme.LocalExtractColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

private enum class SavedFilter(val label: String) {
    ALL("All"),
    ALERTS("Alerts"),
    NOTES("With notes"),
    DUE_SOON("Due 7d")
}

/**
 * Editorial bookmark and deadline tracker screen unifying saved cards,
 * active reminders, and personal notes inside a scannable layout.
 */
@Composable
fun SavedScreen(
    viewModel: SavedViewModel,
    onOpenItem: (KnowledgeItem) -> Unit,
    onNavigateToDiscover: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsState()
    val semantic = LocalExtractColors.current
    val fmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
    var selectedFilter by rememberSaveable { mutableStateOf(SavedFilter.ALL) }

    val nowMillis = remember(state.items) { System.currentTimeMillis() }
    val sevenDaysLater = nowMillis + TimeUnit.DAYS.toMillis(7)

    val activeAlertsCount = remember(state.items, nowMillis) {
        state.items.count { it.reminderAt != null && it.reminderAt > nowMillis }
    }

    val filteredItems = remember(state.items, selectedFilter, nowMillis) {
        when (selectedFilter) {
            SavedFilter.ALL -> state.items
            SavedFilter.ALERTS -> state.items.filter { it.reminderAt != null && it.reminderAt > nowMillis }
            SavedFilter.NOTES -> state.items.filter { !it.savedNotes.isNullOrBlank() }
            SavedFilter.DUE_SOON -> state.items.filter { it.deadlineAt != null && it.deadlineAt in nowMillis..sevenDaysLater }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item(key = "header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Saved",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    val subtitle = when {
                        state.items.isEmpty() -> "Track deadlines, notes & reminders"
                        activeAlertsCount > 0 -> "${state.items.size} bookmarked · $activeAlertsCount alert active"
                        else -> "${state.items.size} bookmarked opportunities"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Surface(
                    onClick = { if (!state.isRefreshing) viewModel.refresh() },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, semantic.hairlineBorder),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (state.isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "Refresh saved bookmarks",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        if (state.items.isNotEmpty()) {
            item(key = "filter_strip") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(SavedFilter.entries, key = { it.name }) { filter ->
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

        if (filteredItems.isEmpty()) {
            item(key = "empty") {
                Box(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                    if (state.items.isNotEmpty() && selectedFilter != SavedFilter.ALL) {
                        EditorialEmptyState(
                            title = "No bookmarks match '${selectedFilter.label}'",
                            body = "Switch back to All to inspect every saved opportunity and note.",
                            actionLabel = "Show all saved",
                            onAction = { selectedFilter = SavedFilter.ALL }
                        )
                    } else {
                        EditorialEmptyState(
                            title = "No bookmarked items",
                            body = "Save opportunities, hackathons, or technical resources from Discover or Search to track deadlines and keep notes.",
                            actionLabel = "Browse Discover",
                            onAction = onNavigateToDiscover
                        )
                    }
                }
            }
        } else {
            item(key = "list_spacer") {
                Spacer(modifier = Modifier.height(8.dp))
            }
            items(filteredItems, key = { it.id }) { item ->
                Box(modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
                    SavedBookmarkCard(
                        item = item,
                        nowMillis = nowMillis,
                        dateFormatter = fmt,
                        onClick = { onOpenItem(item) },
                        onRemoveBookmark = { viewModel.removeSaved(item) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SavedBookmarkCard(
    item: KnowledgeItem,
    nowMillis: Long,
    dateFormatter: SimpleDateFormat,
    onClick: () -> Unit,
    onRemoveBookmark: () -> Unit
) {
    val semantic = LocalExtractColors.current
    val deadline = remember(item.deadlineAt, item.status, nowMillis) {
        KnowledgeUiMapper.formatDeadlineLabel(item.deadlineAt, item.status, nowMillis)
    }
    val keyFacts = remember(item.categoryAttributes, item.location) {
        KnowledgeUiMapper.buildKeyFactSummary(item)
    }
    val isUrgent = deadline == "Due today" || deadline?.endsWith("d left") == true
    val activeReminder = item.reminderAt?.takeIf { it > nowMillis }
    val savedNote = item.savedNotes?.takeIf { it.isNotBlank() }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, semantic.hairlineBorder)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Top badge row + remove bookmark button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(semantic.neutralTagBg)
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = KnowledgeUiMapper.categoryLabel(item.category),
                            style = MaterialTheme.typography.labelSmall,
                            color = semantic.neutralTagInk,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                    if (deadline != null) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (isUrgent) semantic.urgentBg else semantic.neutralTagBg)
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = deadline,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isUrgent) semantic.urgentInk else semantic.neutralTagInk,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onRemoveBookmark,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Bookmark,
                        contentDescription = "Remove bookmark",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, lineHeight = 21.sp),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            val metaLine = listOfNotNull(
                item.organization?.takeIf { it.isNotBlank() },
                item.sourceNames.firstOrNull()?.takeIf { it.isNotBlank() },
                keyFacts
            ).joinToString(" · ")
            if (metaLine.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = metaLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (activeReminder != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.NotificationsActive,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "Alert · ${dateFormatter.format(Date(activeReminder))}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            if (savedNote != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.StickyNote2,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(top = 1.dp)
                                .size(14.dp)
                        )
                        Text(
                            text = savedNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
