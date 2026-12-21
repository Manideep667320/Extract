package com.extract.whatsappcollector.ui.screens.discover

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.WorkOutline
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.extract.whatsappcollector.domain.model.KnowledgeItem
import com.extract.whatsappcollector.ui.components.EditorialEmptyState
import com.extract.whatsappcollector.ui.components.KnowledgeUiMapper
import com.extract.whatsappcollector.ui.theme.LocalExtractColors
import com.extract.whatsappcollector.ui.theme.UrgentSolid
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

private data class CommunitySpotlight(
    val name: String,
    val totalCount: Int,
    val dueSoonCount: Int,
    val leadCategory: String
)

private data class CategoryTileVisual(
    val icon: ImageVector,
    val containerColor: Color,
    val contentColor: Color
)

private val SpotlightPalettes = listOf(
    Color(0xFF1A2923) to Color(0xFF284237),
    Color(0xFF232530) to Color(0xFF34394D),
    Color(0xFF2B241E) to Color(0xFF47392E),
    Color(0xFF1E262C) to Color(0xFF2D3B46)
)

/**
 * Primary opportunity and community feed following the compact list + horizontal
 * community spotlight layout while preserving Extract's Stone/Charcoal theme tokens.
 */
@Composable
fun DiscoverScreen(
    viewModel: DiscoverViewModel,
    onOpenItem: (KnowledgeItem) -> Unit,
    onNavigateToSources: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsState()
    val semantic = LocalExtractColors.current
    var selectedGroupFilter by rememberSaveable { mutableStateOf<String?>(null) }

    val now = remember(state.items) { System.currentTimeMillis() }
    val sevenDaysLater = now + TimeUnit.DAYS.toMillis(7)

    val dueSoonCount = remember(state.items, now) {
        state.items.count { item ->
            item.deadlineAt != null && item.deadlineAt in now..sevenDaysLater
        }
    }

    val communitySpotlights = remember(state.items, now) {
        buildCommunitySpotlights(state.items, now, sevenDaysLater)
    }

    val displayItems = remember(state.items, selectedGroupFilter) {
        val group = selectedGroupFilter
        if (group == null) {
            state.items
        } else {
            state.items.filter { item -> item.sourceNames.any { it == group } }
        }
    }

    // Clear stale local group filter if that group disappears after refresh/filter changes
    if (selectedGroupFilter != null && state.items.none { item -> item.sourceNames.any { it == selectedGroupFilter } }) {
        selectedGroupFilter = null
    }

    val topBatch = remember(displayItems, communitySpotlights) {
        if (communitySpotlights.size >= 2 && selectedGroupFilter == null) {
            displayItems.take(4)
        } else {
            displayItems
        }
    }
    val remainingBatch = remember(displayItems, topBatch) {
        if (topBatch.size < displayItems.size) {
            displayItems.drop(topBatch.size)
        } else {
            emptyList()
        }
    }

    val hasActiveFilter = state.selectedCategory != "ALL" || state.dueSoonOnly || selectedGroupFilter != null

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item(key = "header") {
            DiscoverHeader(
                dueSoonCount = dueSoonCount,
                dueSoonOnly = state.dueSoonOnly,
                isRefreshing = state.isRefreshing,
                subtitle = when {
                    selectedGroupFilter != null -> "Filtered by $selectedGroupFilter"
                    state.isOfflinePreviewOnly -> "${displayItems.size} local previews"
                    displayItems.isNotEmpty() -> "${displayItems.size} opportunities from groups"
                    else -> "Opportunities from authorized groups"
                },
                onToggleDueSoon = { viewModel.toggleDueSoon() },
                onRefresh = { viewModel.refresh() }
            )
        }

        item(key = "filters") {
            DiscoverFilterStrip(
                selectedCategory = state.selectedCategory,
                selectedGroupFilter = selectedGroupFilter,
                onSelectCategory = { viewModel.selectCategory(it) },
                onClearGroupFilter = { selectedGroupFilter = null }
            )
        }

        if (state.statusNote != null) {
            item(key = "status_note") {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, semantic.hairlineBorder)
                ) {
                    Text(
                        text = state.statusNote.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        }

        if (state.isRefreshing && displayItems.isEmpty()) {
            item(key = "skeleton") {
                Spacer(modifier = Modifier.height(8.dp))
                DiscoverRowSkeletonList(count = 5)
            }
        } else if (displayItems.isEmpty()) {
            item(key = "empty") {
                Box(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                    if (hasActiveFilter) {
                        EditorialEmptyState(
                            title = "No matching opportunities",
                            body = "Try clearing your active category, deadline, or community filter to view all collected items.",
                            actionLabel = "Clear filters",
                            onAction = {
                                selectedGroupFilter = null
                                if (state.dueSoonOnly) viewModel.toggleDueSoon()
                                if (state.selectedCategory != "ALL") viewModel.selectCategory("ALL")
                            }
                        )
                    } else {
                        EditorialEmptyState(
                            title = "No extracted opportunities yet",
                            body = "Connect an active WhatsApp group or import a chat export in Sources. Extract organizes internships, hackathons, scholarships, and technical resources here automatically.",
                            actionLabel = "Manage Sources",
                            onAction = onNavigateToSources
                        )
                    }
                }
            }
        } else {
            item(key = "top_spacer") {
                Spacer(modifier = Modifier.height(8.dp))
            }

            items(topBatch, key = { "top_${it.id}" }) { item ->
                DiscoverEventRow(
                    item = item,
                    nowMillis = now,
                    onClick = { onOpenItem(item) },
                    onToggleSave = { viewModel.toggleSaved(item) }
                )
            }

            if (communitySpotlights.size >= 2 && selectedGroupFilter == null) {
                item(key = "community_carousel") {
                    CommunitySpotlightSection(
                        spotlights = communitySpotlights,
                        selectedGroupFilter = selectedGroupFilter,
                        onToggleGroupFilter = { groupName ->
                            selectedGroupFilter = if (selectedGroupFilter == groupName) null else groupName
                        }
                    )
                }
            }

            if (remainingBatch.isNotEmpty()) {
                item(key = "more_header") {
                    Text(
                        text = "More opportunities",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 6.dp)
                    )
                }
                items(remainingBatch, key = { "rest_${it.id}" }) { item ->
                    DiscoverEventRow(
                        item = item,
                        nowMillis = now,
                        onClick = { onOpenItem(item) },
                        onToggleSave = { viewModel.toggleSaved(item) }
                    )
                }
            }
        }
    }
}

@Composable
private fun DiscoverHeader(
    dueSoonCount: Int,
    dueSoonOnly: Boolean,
    isRefreshing: Boolean,
    subtitle: String,
    onToggleDueSoon: () -> Unit,
    onRefresh: () -> Unit
) {
    val semantic = LocalExtractColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Discover",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                Surface(
                    onClick = onToggleDueSoon,
                    shape = CircleShape,
                    color = if (dueSoonOnly) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    border = BorderStroke(
                        1.dp,
                        if (dueSoonOnly) MaterialTheme.colorScheme.primary else semantic.hairlineBorder
                    ),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.NotificationsNone,
                            contentDescription = "Toggle due in 7 days filter",
                            tint = if (dueSoonOnly) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                if (dueSoonCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 2.dp, y = (-2).dp)
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(UrgentSolid),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (dueSoonCount > 9) "9+" else dueSoonCount.toString(),
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 10.sp
                        )
                    }
                }
            }

            Surface(
                onClick = { if (!isRefreshing) onRefresh() },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, semantic.hairlineBorder),
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "Refresh feed",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverFilterStrip(
    selectedCategory: String,
    selectedGroupFilter: String?,
    onSelectCategory: (String) -> Unit,
    onClearGroupFilter: () -> Unit
) {
    val semantic = LocalExtractColors.current
    LazyRow(
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (selectedGroupFilter != null) {
            item(key = "active_group") {
                Surface(
                    onClick = onClearGroupFilter,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = selectedGroupFilter,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1
                        )
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Clear community filter",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }

        items(KnowledgeUiMapper.filterCategories, key = { it.first }) { (code, label) ->
            val selected = selectedCategory == code
            Surface(
                onClick = { onSelectCategory(code) },
                shape = CircleShape,
                color = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surface,
                border = if (selected) null else BorderStroke(1.dp, semantic.hairlineBorder)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
        }
    }
}

@Composable
private fun DiscoverEventRow(
    item: KnowledgeItem,
    nowMillis: Long,
    onClick: () -> Unit,
    onToggleSave: () -> Unit
) {
    val semantic = LocalExtractColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.988f else 1f,
        animationSpec = tween(durationMillis = 100),
        label = "row_press"
    )

    val tileVisual = categoryTileVisual(item.category)
    val deadlineChip = remember(item.deadlineAt, item.status, nowMillis) {
        KnowledgeUiMapper.formatDeadlineLabel(item.deadlineAt, item.status, nowMillis)
    }
    val isUrgent = deadlineChip == "Due today" || deadlineChip?.endsWith("d left") == true
    val dateLine = remember(item.deadlineAt, item.status, item.updatedAt, nowMillis) {
        formatCompactEventDate(item, deadlineChip, nowMillis)
    }
    val sourceLine = remember(item.organization, item.sourceNames, item.sourceCount) {
        buildSourceVenueLine(item)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left rounded-square category artwork tile (DICE row thumbnail)
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(tileVisual.containerColor),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = tileVisual.icon,
                contentDescription = KnowledgeUiMapper.categoryLabel(item.category),
                tint = tileVisual.contentColor,
                modifier = Modifier.size(24.dp)
            )
            if (isUrgent) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(UrgentSolid)
                )
            }
        }

        Spacer(modifier = Modifier.width(14.dp))

        // Center 3-line stack: Title -> Date/Deadline -> Source/Venue
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, lineHeight = 20.sp),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = dateLine,
                style = MaterialTheme.typography.bodyMedium,
                color = if (isUrgent) semantic.urgentInk else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = sourceLine,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(6.dp))

        // Trailing reminder indicator + bookmark action
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (item.reminderAt != null && item.reminderAt > nowMillis) {
                Icon(
                    imageVector = Icons.Outlined.NotificationsActive,
                    contentDescription = "Reminder set",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(end = 2.dp)
                        .size(15.dp)
                )
            }
            IconButton(
                onClick = onToggleSave,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = if (item.isSaved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                    contentDescription = if (item.isSaved) "Remove bookmark" else "Save opportunity",
                    tint = if (item.isSaved) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(21.dp)
                )
            }
        }
    }
}

@Composable
private fun CommunitySpotlightSection(
    spotlights: List<CommunitySpotlight>,
    selectedGroupFilter: String?,
    onToggleGroupFilter: (String) -> Unit
) {
    Column(modifier = Modifier.padding(top = 22.dp, bottom = 6.dp)) {
        Column(modifier = Modifier.padding(horizontal = 20.dp)) {
            Text(
                text = "Active communities",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Groups sharing opportunities right now",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(spotlights, key = { it.name }) { group ->
                val isSelected = selectedGroupFilter == group.name
                val palette = SpotlightPalettes[abs(group.name.hashCode()) % SpotlightPalettes.size]
                val visual = categoryTileVisual(group.leadCategory)

                Box(
                    modifier = Modifier
                        .width(172.dp)
                        .height(176.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(palette.second, palette.first)
                            )
                        )
                        .clickable { onToggleGroupFilter(group.name) }
                        .padding(14.dp)
                ) {
                    // Subtle category motif at top-left
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .size(34.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(Color.White.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = visual.icon,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.9f),
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    if (group.dueSoonCount > 0) {
                        Surface(
                            modifier = Modifier.align(Alignment.TopEnd),
                            shape = CircleShape,
                            color = UrgentSolid.copy(alpha = 0.92f)
                        ) {
                            Text(
                                text = "${group.dueSoonCount} due",
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Column(modifier = Modifier.align(Alignment.BottomStart)) {
                        Text(
                            text = group.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = if (group.totalCount == 1) "1 opportunity" else "${group.totalCount} opportunities",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.72f),
                            maxLines = 1
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Surface(
                            shape = CircleShape,
                            color = if (isSelected) Color.White else Color.White.copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = if (isSelected) "FILTERED" else "FILTER",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp,
                                color = if (isSelected) palette.first else Color.White,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverRowSkeletonList(count: Int) {
    val semantic = LocalExtractColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        repeat(count) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(semantic.neutralTagBg)
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.78f)
                            .height(15.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(semantic.neutralTagBg)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.45f)
                            .height(12.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(semantic.neutralTagBg)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.60f)
                            .height(12.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(semantic.neutralTagBg)
                    )
                }
            }
        }
    }
}

@Composable
private fun categoryTileVisual(category: String): CategoryTileVisual {
    val semantic = LocalExtractColors.current
    return when (category) {
        "JOB_INTERNSHIP" -> CategoryTileVisual(
            icon = Icons.Outlined.WorkOutline,
            containerColor = semantic.verifiedBg,
            contentColor = semantic.verifiedInk
        )
        "REFERRAL_PLACEMENT" -> CategoryTileVisual(
            icon = Icons.Outlined.GroupAdd,
            containerColor = semantic.warningBg,
            contentColor = semantic.warningInk
        )
        "HACKATHON_EVENT" -> CategoryTileVisual(
            icon = Icons.Outlined.EmojiEvents,
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.primary
        )
        "SCHOLARSHIP_PROGRAM" -> CategoryTileVisual(
            icon = Icons.Outlined.School,
            containerColor = semantic.verifiedBg,
            contentColor = semantic.verifiedInk
        )
        "LEARNING_RESOURCE" -> CategoryTileVisual(
            icon = Icons.AutoMirrored.Outlined.MenuBook,
            containerColor = semantic.neutralTagBg,
            contentColor = MaterialTheme.colorScheme.secondary
        )
        "TECH_KNOWLEDGE" -> CategoryTileVisual(
            icon = Icons.Outlined.Code,
            containerColor = semantic.neutralTagBg,
            contentColor = MaterialTheme.colorScheme.onSurface
        )
        else -> CategoryTileVisual(
            icon = Icons.Outlined.AutoAwesome,
            containerColor = semantic.neutralTagBg,
            contentColor = semantic.neutralTagInk
        )
    }
}

private fun formatCompactEventDate(
    item: KnowledgeItem,
    deadlineChip: String?,
    nowMillis: Long
): String {
    if (item.deadlineAt != null) {
        val formattedDate = SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(Date(item.deadlineAt))
        return when {
            item.status == "EXPIRED" || item.deadlineAt <= nowMillis -> "Ended · $formattedDate"
            deadlineChip == "Due today" || deadlineChip?.endsWith("d left") == true -> "$formattedDate · $deadlineChip"
            else -> "Due $formattedDate"
        }
    }
    val updated = SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(Date(item.updatedAt))
    return "Shared $updated"
}

private fun buildSourceVenueLine(item: KnowledgeItem): String {
    val org = item.organization?.takeIf { it.isNotBlank() }
    val group = item.sourceNames.firstOrNull()?.takeIf { it.isNotBlank() }
    val extraSuffix = if (item.sourceCount > 1) " (+${item.sourceCount - 1})" else ""
    return when {
        org != null && group != null -> "$org · $group$extraSuffix"
        group != null -> "$group$extraSuffix"
        org != null -> org
        else -> "Authorized group"
    }
}

private fun buildCommunitySpotlights(
    items: List<KnowledgeItem>,
    nowMillis: Long,
    sevenDaysLater: Long
): List<CommunitySpotlight> {
    return items
        .mapNotNull { item ->
            val groupName = item.sourceNames.firstOrNull()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            groupName to item
        }
        .groupBy({ it.first }, { it.second })
        .map { (groupName, groupItems) ->
            val dueSoon = groupItems.count { it.deadlineAt != null && it.deadlineAt in nowMillis..sevenDaysLater }
            val topCategory = groupItems.groupingBy { it.category }.eachCount().maxByOrNull { it.value }?.key ?: "GENERAL"
            CommunitySpotlight(
                name = groupName,
                totalCount = groupItems.size,
                dueSoonCount = dueSoon,
                leadCategory = topCategory
            )
        }
        .sortedWith(compareByDescending<CommunitySpotlight> { it.dueSoonCount }.thenByDescending { it.totalCount })
        .take(8)
}
