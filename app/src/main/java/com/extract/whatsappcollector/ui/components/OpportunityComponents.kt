package com.extract.whatsappcollector.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.extract.whatsappcollector.domain.model.KnowledgeItem
import com.extract.whatsappcollector.ui.theme.LocalExtractColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object KnowledgeUiMapper {
    val filterCategories: List<Pair<String, String>> = listOf(
        "ALL" to "All",
        "JOB_INTERNSHIP" to "Jobs & Intern",
        "REFERRAL_PLACEMENT" to "Referrals",
        "HACKATHON_EVENT" to "Hackathons",
        "SCHOLARSHIP_PROGRAM" to "Scholarships",
        "LEARNING_RESOURCE" to "Learning",
        "TECH_KNOWLEDGE" to "Tech Notes"
    )

    fun categoryLabel(raw: String): String = when (raw) {
        "JOB_INTERNSHIP" -> "JOB · INTERN"
        "REFERRAL_PLACEMENT" -> "REFERRAL"
        "HACKATHON_EVENT" -> "EVENT · HACK"
        "SCHOLARSHIP_PROGRAM" -> "SCHOLARSHIP"
        "LEARNING_RESOURCE" -> "LEARNING"
        "TECH_KNOWLEDGE" -> "TECH NOTE"
        else -> "GENERAL"
    }

    fun formatDeadlineLabel(deadlineAt: Long?, status: String, nowMillis: Long = System.currentTimeMillis()): String? {
        if (status == "EXPIRED") return "Expired"
        if (deadlineAt == null) return null
        val diff = deadlineAt - nowMillis
        if (diff <= 0L) return "Expired"
        val hours = TimeUnit.MILLISECONDS.toHours(diff)
        val days = TimeUnit.MILLISECONDS.toDays(diff)
        return when {
            hours < 24 -> "Due today"
            days <= 6 -> "${days + 1}d left"
            else -> SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(deadlineAt))
        }
    }

    fun buildKeyFactSummary(item: KnowledgeItem): String? {
        val attrs = item.categoryAttributes
        val parts = buildList {
            attrs["compensation"]?.let { add(it) }
            attrs["cost"]?.let { add(it) }
            attrs["eligibility"]?.let { add(it) }
            item.location?.takeIf { it.isNotBlank() }?.let { add(it) }
            attrs["employment_type"]?.takeIf { it != "UNKNOWN" && it != "INTERNSHIP" }?.let { add(it.replace('_', ' ').lowercase()) }
        }.distinct()
        return parts.take(3).joinToString(" · ").takeIf { it.isNotBlank() }
    }
}

@Composable
fun OpportunityCard(
    item: KnowledgeItem,
    onClick: () -> Unit,
    onToggleSave: () -> Unit,
    modifier: Modifier = Modifier
) {
    val semantic = LocalExtractColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.985f else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "card_press"
    )

    val deadlineLabel = remember(item.deadlineAt, item.status) {
        KnowledgeUiMapper.formatDeadlineLabel(item.deadlineAt, item.status)
    }
    val keyFacts = remember(item.categoryAttributes, item.location) {
        KnowledgeUiMapper.buildKeyFactSummary(item)
    }

    val isUrgent = deadlineLabel == "Due today" || deadlineLabel?.endsWith("d left") == true
    val isExpired = item.status == "EXPIRED" || deadlineLabel == "Expired"

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, semantic.hairlineBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            // Row 1: Category pill + Organization | Deadline / Validation tag
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    val catBg: Color
                    val catInk: Color
                    if (isExpired) {
                        catBg = semantic.neutralTagBg
                        catInk = semantic.neutralTagInk
                    } else if (item.validationQuality == "VERIFIED") {
                        catBg = semantic.verifiedBg
                        catInk = semantic.verifiedInk
                    } else {
                        catBg = semantic.neutralTagBg
                        catInk = semantic.neutralTagInk
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(catBg)
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = KnowledgeUiMapper.categoryLabel(item.category),
                            style = MaterialTheme.typography.labelSmall,
                            color = catInk,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    val orgLabel = item.organization?.takeIf { it.isNotBlank() }
                    if (orgLabel != null) {
                        Text(
                            text = orgLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                when {
                    deadlineLabel != null -> {
                        val (bg, ink) = when {
                            isExpired -> semantic.neutralTagBg to semantic.neutralTagInk
                            isUrgent -> semantic.urgentBg to semantic.urgentInk
                            else -> semantic.warningBg to semantic.warningInk
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(bg)
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = deadlineLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = ink,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    item.isLocalFallback -> {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(semantic.warningBg)
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "Local match",
                                style = MaterialTheme.typography.labelSmall,
                                color = semantic.warningInk
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Headline
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(4.dp))

            // Factual summary
            Text(
                text = item.summary,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            if (keyFacts != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = keyFacts,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(thickness = 1.dp, color = semantic.hairlineBorder)
            Spacer(modifier = Modifier.height(8.dp))

            // Footer: Source attribution + reminder indicator + Bookmark toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val srcText = when {
                    item.sourceNames.isNotEmpty() -> {
                        val extra = item.sourceCount - 1
                        if (extra > 0) "${item.sourceNames.first()} · +$extra msgs"
                        else item.sourceNames.first()
                    }
                    else -> "Authorized group"
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = srcText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (item.reminderAt != null && item.reminderAt > System.currentTimeMillis()) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Outlined.NotificationsActive,
                            contentDescription = "Reminder active",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }

                IconButton(
                    onClick = onToggleSave,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = if (item.isSaved) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                        contentDescription = if (item.isSaved) "Remove bookmark" else "Save opportunity",
                        tint = if (item.isSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun OpportunitySkeletonList(count: Int = 3) {
    val semantic = LocalExtractColors.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        repeat(count) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, semantic.hairlineBorder)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Box(
                        modifier = Modifier
                            .width(96.dp)
                            .height(16.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(semantic.neutralTagBg)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.85f)
                            .height(18.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(semantic.neutralTagBg)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.65f)
                            .height(14.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(semantic.neutralTagBg)
                    )
                }
            }
        }
    }
}

@Composable
fun EditorialEmptyState(
    title: String,
    body: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val semantic = LocalExtractColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, semantic.hairlineBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (actionLabel != null && onAction != null) {
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = onAction,
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Text(actionLabel, maxLines = 1)
                }
            }
        }
    }
}
