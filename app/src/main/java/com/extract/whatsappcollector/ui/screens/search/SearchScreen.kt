package com.extract.whatsappcollector.ui.screens.search

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.WorkOutline
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.extract.whatsappcollector.domain.model.KnowledgeItem
import com.extract.whatsappcollector.domain.model.MatchingMessageSnippet
import com.extract.whatsappcollector.ui.components.EditorialEmptyState
import com.extract.whatsappcollector.ui.components.KnowledgeUiMapper
import com.extract.whatsappcollector.ui.components.OpportunitySkeletonList
import com.extract.whatsappcollector.ui.theme.LocalExtractColors
import com.extract.whatsappcollector.ui.theme.UrgentSolid
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class TopicVisual(
    val icon: ImageVector,
    val bg: Color,
    val ink: Color
)

/**
 * Search and topic-discovery screen following the Imprint Explore layout:
 * bold header, prominent rounded search input, multi-row icon-tagged category chips,
 * horizontal highlight cards with outlined category pills, and scannable result rows.
 */
@Composable
fun SearchScreen(
    viewModel: SearchViewModel,
    onOpenItem: (KnowledgeItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsState()
    val semantic = LocalExtractColors.current
    val isBrowsing = state.query.isBlank()
    val nowMillis = remember(state.items) { System.currentTimeMillis() }

    val spotlightItems = remember(state.items, isBrowsing) {
        if (isBrowsing && state.items.size >= 3) state.items.take(6) else emptyList()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Pinned header + SearchInputBar outside LazyColumn so keyboard & cursor stay focused while typing
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 12.dp)
        ) {
            Text(
                text = "Search",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(modifier = Modifier.height(14.dp))
            SearchInputBar(
                query = state.query,
                onQueryChanged = { viewModel.onQueryChanged(it) },
                onSubmitSearch = { viewModel.refreshNow() }
            )
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {

        if (isBrowsing) {
            item(key = "topic_discovery") {
                CategoryDiscoveryCluster(
                    selectedCategory = state.selectedCategory,
                    dueWithin7Days = state.dueWithin7Days,
                    includeMessages = state.includeMessages,
                    onSelectCategory = { viewModel.selectCategory(it) },
                    onToggleDueWithin7Days = { viewModel.toggleDueWithin7Days() },
                    onToggleIncludeMessages = { viewModel.toggleIncludeMessages() }
                )
            }
        } else {
            item(key = "compact_filters") {
                CompactSearchFilters(
                    selectedCategory = state.selectedCategory,
                    dueWithin7Days = state.dueWithin7Days,
                    includeMessages = state.includeMessages,
                    onSelectCategory = { viewModel.selectCategory(it) },
                    onToggleDueWithin7Days = { viewModel.toggleDueWithin7Days() },
                    onToggleIncludeMessages = { viewModel.toggleIncludeMessages() }
                )
            }
        }

        if (spotlightItems.isNotEmpty()) {
            item(key = "spotlight_carousel") {
                SearchHighlightsCarousel(
                    items = spotlightItems,
                    nowMillis = nowMillis,
                    onOpenItem = onOpenItem
                )
            }
        }

        item(key = "results_header") {
            val summary = buildString {
                append(if (isBrowsing) "All indexed (${state.items.size})" else "${state.items.size} extracted")
                if (state.includeMessages && state.query.isNotBlank()) {
                    append(" · ${state.matchingMessages.size} source messages")
                }
                if (state.isOfflineFallback) {
                    append(" · Local index")
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isBrowsing) "Browse directory" else "Results",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = summary,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (state.isSearching && state.items.isEmpty()) {
            item(key = "skeleton") {
                Box(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    OpportunitySkeletonList(count = 3)
                }
            }
        } else if (state.items.isEmpty() && state.matchingMessages.isEmpty()) {
            item(key = "empty") {
                Box(modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
                    val hasFilter = state.selectedCategory != "ALL" || state.dueWithin7Days || state.query.isNotBlank()
                    EditorialEmptyState(
                        title = "No matching records",
                        body = if (state.query.isBlank()) {
                            "Enter a keyword like internship, stipend, hackathon, or a company name to search extracted intelligence."
                        } else {
                            "Try fewer filters or a broader keyword across your authorized sources."
                        },
                        actionLabel = if (hasFilter) "Reset search & filters" else null,
                        onAction = if (hasFilter) {
                            {
                                viewModel.onQueryChanged("")
                                viewModel.selectCategory("ALL")
                                if (state.dueWithin7Days) viewModel.toggleDueWithin7Days()
                            }
                        } else {
                            null
                        }
                    )
                }
            }
        } else {
            items(state.items, key = { it.id }) { item ->
                SearchResultRow(
                    item = item,
                    nowMillis = nowMillis,
                    onClick = { onOpenItem(item) },
                    onToggleSave = { viewModel.toggleSaved(item) }
                )
            }

            if (state.matchingMessages.isNotEmpty()) {
                item(key = "raw_msg_header") {
                    Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                        Spacer(modifier = Modifier.height(10.dp))
                        HorizontalDivider(thickness = 1.dp, color = semantic.hairlineBorder)
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "Matching source messages",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
                items(state.matchingMessages, key = { it.messageId }) { snippet ->
                    Box(modifier = Modifier.padding(horizontal = 20.dp, vertical = 5.dp)) {
                        MatchingMessageCard(snippet = snippet)
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun SearchInputBar(
    query: String,
    onQueryChanged: (String) -> Unit,
    onSubmitSearch: () -> Unit
) {
    val semantic = LocalExtractColors.current
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clickable { focusRequester.requestFocus() },
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, semantic.hairlineBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(19.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = "Search roles, hackathons, links, or skills",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChanged,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            onSubmitSearch()
                            focusManager.clearFocus()
                        }
                    ),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChanged("") },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Clear search",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CategoryDiscoveryCluster(
    selectedCategory: String,
    dueWithin7Days: Boolean,
    includeMessages: Boolean,
    onSelectCategory: (String) -> Unit,
    onToggleDueWithin7Days: () -> Unit,
    onToggleIncludeMessages: () -> Unit
) {
    val rowOneCategories = KnowledgeUiMapper.filterCategories.take(4)
    val rowTwoCategories = KnowledgeUiMapper.filterCategories.drop(4)

    Column(modifier = Modifier.padding(top = 4.dp)) {
        Text(
            text = "Browse by category",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(horizontal = 20.dp)
        )
        Spacer(modifier = Modifier.height(10.dp))

        // Row 1: Category topic chips
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            rowOneCategories.forEach { (code, label) ->
                TopicPillChip(
                    label = label,
                    visual = topicVisual(code),
                    selected = selectedCategory == code,
                    onClick = { onSelectCategory(code) }
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Row 2: Remaining categories + scope toggles (staggered Imprint rhythm)
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val semantic = LocalExtractColors.current
            TopicPillChip(
                label = "Due 7d",
                visual = TopicVisual(Icons.Outlined.Schedule, semantic.urgentBg, semantic.urgentInk),
                selected = dueWithin7Days,
                onClick = onToggleDueWithin7Days
            )
            rowTwoCategories.forEach { (code, label) ->
                TopicPillChip(
                    label = label,
                    visual = topicVisual(code),
                    selected = selectedCategory == code,
                    onClick = { onSelectCategory(code) }
                )
            }
            TopicPillChip(
                label = "Raw messages",
                visual = TopicVisual(Icons.Outlined.Forum, semantic.neutralTagBg, MaterialTheme.colorScheme.primary),
                selected = includeMessages,
                onClick = onToggleIncludeMessages
            )
        }
    }
}

@Composable
private fun CompactSearchFilters(
    selectedCategory: String,
    dueWithin7Days: Boolean,
    includeMessages: Boolean,
    onSelectCategory: (String) -> Unit,
    onToggleDueWithin7Days: () -> Unit,
    onToggleIncludeMessages: () -> Unit
) {
    val semantic = LocalExtractColors.current
    LazyRow(
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            TopicPillChip(
                label = "Due 7d",
                visual = TopicVisual(Icons.Outlined.Schedule, semantic.urgentBg, semantic.urgentInk),
                selected = dueWithin7Days,
                onClick = onToggleDueWithin7Days
            )
        }
        item {
            TopicPillChip(
                label = "Raw messages",
                visual = TopicVisual(Icons.Outlined.Forum, semantic.neutralTagBg, MaterialTheme.colorScheme.primary),
                selected = includeMessages,
                onClick = onToggleIncludeMessages
            )
        }
        items(KnowledgeUiMapper.filterCategories, key = { it.first }) { (code, label) ->
            TopicPillChip(
                label = label,
                visual = topicVisual(code),
                selected = selectedCategory == code,
                onClick = { onSelectCategory(code) }
            )
        }
    }
}

@Composable
private fun TopicPillChip(
    label: String,
    visual: TopicVisual,
    selected: Boolean,
    onClick: () -> Unit
) {
    val semantic = LocalExtractColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.onBackground else semantic.hairlineBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Icon(
                imageVector = visual.icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.background else visual.ink,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun SearchHighlightsCarousel(
    items: List<KnowledgeItem>,
    nowMillis: Long,
    onOpenItem: (KnowledgeItem) -> Unit
) {
    val semantic = LocalExtractColors.current
    Column(modifier = Modifier.padding(top = 22.dp)) {
        Text(
            text = "Recent & upcoming",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(horizontal = 20.dp)
        )
        Spacer(modifier = Modifier.height(10.dp))

        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(items, key = { "hl_${it.id}" }) { item ->
                val visual = topicVisual(item.category)
                val deadline = KnowledgeUiMapper.formatDeadlineLabel(item.deadlineAt, item.status, nowMillis)
                val isUrgent = deadline == "Due today" || deadline?.endsWith("d left") == true

                Surface(
                    onClick = { onOpenItem(item) },
                    modifier = Modifier.width(168.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, semantic.hairlineBorder)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        // Top visual tile mimicking Imprint card cover
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(82.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(visual.bg)
                                .padding(10.dp)
                        ) {
                            Icon(
                                imageVector = visual.icon,
                                contentDescription = null,
                                tint = visual.ink,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .size(24.dp)
                            )
                            if (deadline != null) {
                                Surface(
                                    modifier = Modifier.align(Alignment.BottomStart),
                                    shape = CircleShape,
                                    color = if (isUrgent) UrgentSolid else MaterialTheme.colorScheme.surface
                                ) {
                                    Text(
                                        text = deadline,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isUrgent) Color.White else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.height(38.dp)
                        )

                        Spacer(modifier = Modifier.height(2.dp))

                        Text(
                            text = item.organization?.takeIf { it.isNotBlank() }
                                ?: item.sourceNames.firstOrNull()
                                ?: item.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        // Thin outlined single-word category badge (Imprint detail)
                        Surface(
                            shape = CircleShape,
                            color = Color.Transparent,
                            border = BorderStroke(1.dp, visual.ink.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = KnowledgeUiMapper.categoryLabel(item.category),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                color = visual.ink,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultRow(
    item: KnowledgeItem,
    nowMillis: Long,
    onClick: () -> Unit,
    onToggleSave: () -> Unit
) {
    val semantic = LocalExtractColors.current
    val visual = topicVisual(item.category)
    val deadline = remember(item.deadlineAt, item.status, nowMillis) {
        KnowledgeUiMapper.formatDeadlineLabel(item.deadlineAt, item.status, nowMillis)
    }
    val isUrgent = deadline == "Due today" || deadline?.endsWith("d left") == true

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(visual.bg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = visual.icon,
                contentDescription = KnowledgeUiMapper.categoryLabel(item.category),
                tint = visual.ink,
                modifier = Modifier.size(21.dp)
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, lineHeight = 20.sp),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            val meta = listOfNotNull(
                item.organization?.takeIf { it.isNotBlank() },
                deadline,
                item.sourceNames.firstOrNull()?.takeIf { it.isNotBlank() }
            ).joinToString(" · ")
            Text(
                text = meta.ifBlank { item.summary },
                style = MaterialTheme.typography.bodySmall,
                color = if (isUrgent) semantic.urgentInk else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        IconButton(
            onClick = onToggleSave,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                imageVector = if (item.isSaved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                contentDescription = if (item.isSaved) "Remove bookmark" else "Save opportunity",
                tint = if (item.isSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun MatchingMessageCard(snippet: MatchingMessageSnippet) {
    val semantic = LocalExtractColors.current
    val fmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, semantic.hairlineBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${snippet.sourceName} · ${snippet.senderName}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (snippet.messageTimestamp > 0L) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = fmt.format(Date(snippet.messageTimestamp)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = snippet.messageText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun topicVisual(category: String): TopicVisual {
    val semantic = LocalExtractColors.current
    return when (category) {
        "JOB_INTERNSHIP" -> TopicVisual(Icons.Outlined.WorkOutline, semantic.verifiedBg, semantic.verifiedInk)
        "REFERRAL_PLACEMENT" -> TopicVisual(Icons.Outlined.GroupAdd, semantic.warningBg, semantic.warningInk)
        "HACKATHON_EVENT" -> TopicVisual(Icons.Outlined.EmojiEvents, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.primary)
        "SCHOLARSHIP_PROGRAM" -> TopicVisual(Icons.Outlined.School, semantic.verifiedBg, semantic.verifiedInk)
        "LEARNING_RESOURCE" -> TopicVisual(Icons.AutoMirrored.Outlined.MenuBook, semantic.neutralTagBg, MaterialTheme.colorScheme.secondary)
        "TECH_KNOWLEDGE" -> TopicVisual(Icons.Outlined.Code, semantic.neutralTagBg, MaterialTheme.colorScheme.onSurface)
        else -> TopicVisual(Icons.Outlined.AutoAwesome, semantic.neutralTagBg, semantic.neutralTagInk)
    }
}
