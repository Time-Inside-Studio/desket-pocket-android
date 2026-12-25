package app.desket.pocket

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal data class StoryChoice(
    val id: String,
    val key: String,
    val label: String,
    val route: String,
    val name: String,
    val related: Boolean,
    val highlight: String,
)

internal fun formatStoryLabel(raw: String): String = raw.replace(" · ", " / ")

internal fun PocketState.storyChoices(): List<StoryChoice> = details.rows("storyChoices").map { row ->
    StoryChoice(
        id = row.optString("id"),
        key = row.optString("key"),
        label = formatStoryLabel(row.optString("label")),
        route = row.optString("route"),
        name = row.optString("name"),
        related = row.optBoolean("related"),
        highlight = row.optString("highlight"),
    )
}

internal fun PocketState.storyError(): String = details.optString("storyError")

internal fun PocketState.activeStoryKey(): String? =
    details.optJSONObject("session")?.optString("storyKey")?.takeIf { it.isNotBlank() }

@Composable
internal fun StoryTimelineStrip(
    pocket: PocketState,
    enabled: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val choices = remember(pocket.details) { pocket.storyChoices() }
    val storyError = pocket.storyError()
    val selectedKey = pocket.activeStoryKey()
    val current = choices.find { it.key == selectedKey }
    val unavailable = storyError.isNotEmpty() || (selectedKey != null && current == null)
    if (choices.isEmpty() && !unavailable) return

    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "story-chevron",
    )

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                onClick = onToggle,
                enabled = enabled,
                shape = CircleShape,
                color = if (current != null) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                } else if (unavailable) {
                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                contentColor = if (current != null) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else if (unavailable) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                border = BorderStroke(
                    1.dp,
                    if (current != null) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                ),
                modifier = Modifier.guideTarget("story-timeline-pill"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = if (current != null) Icons.Default.Place else PocketIcons.Clock,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = current?.name ?: if (unavailable) "故事进度不可用" else "日常陪伴",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 160.dp),
                    )
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = if (expanded) "收起故事进度" else "展开故事进度",
                        modifier = Modifier
                            .size(16.dp)
                            .rotate(chevronRotation),
                    )
                }
            }

            Text(
                text = when {
                    unavailable -> storyError.ifEmpty { "请检查角色包与合集包" }
                    current != null -> current.route
                    else -> "故事进度"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (unavailable) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            InfoTip(
                title = "故事进度",
                detail = "选择对话所处的原作剧情阶段，角色只会知道当前所选进度之前发生的事，避免剧透或人设错位。剧情对话与日常长期记忆互相隔离",
                rich = true,
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            StoryTimelineRail(
                roleName = pocket.name,
                choices = choices,
                selectedKey = selectedKey,
                unavailable = unavailable,
                storyError = storyError,
                enabled = enabled,
                onSelect = onSelect,
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
    }
}

@Composable
private fun StoryTimelineRail(
    roleName: String,
    choices: List<StoryChoice>,
    selectedKey: String?,
    unavailable: Boolean,
    storyError: String,
    enabled: Boolean,
    onSelect: (String?) -> Unit,
) {
    val hasRelated = remember(choices) { choices.any { it.related } }
    var showAll by rememberSaveable(roleName, hasRelated) { mutableStateOf(!hasRelated) }
    val effectiveAll = !hasRelated || showAll
    val visible = remember(choices, effectiveAll) {
        if (effectiveAll) choices else choices.filter { it.related }
    }
    val current = choices.find { it.key == selectedKey }
    val selectedIndex = visible.indexOfFirst { it.key == selectedKey }
    val listState = rememberLazyListState()

    LaunchedEffect(effectiveAll, selectedIndex) {
        if (selectedIndex >= 0) {
            listState.animateScrollToItem(selectedIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.85f))
            .padding(bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (hasRelated) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.weight(1f)) {
                    SegmentedButton(
                        selected = !effectiveAll,
                        onClick = { showAll = false },
                        shape = SegmentedButtonDefaults.itemShape(0, 2),
                    ) {
                        Text("${roleName}线", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    SegmentedButton(
                        selected = effectiveAll,
                        onClick = { showAll = true },
                        shape = SegmentedButtonDefaults.itemShape(1, 2),
                    ) {
                        Text("全部", maxLines = 1)
                    }
                }
            } else {
                Text(
                    text = "故事进度",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
            }

            FilterChip(
                selected = selectedKey == null,
                enabled = enabled,
                onClick = { if (selectedKey != null) onSelect(null) },
                label = { Text("日常陪伴") },
            )
        }

        if (visible.isNotEmpty()) {
            LazyRow(
                state = listState,
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                itemsIndexed(visible, key = { _, item -> item.key }) { index, item ->
                    val isSelected = item.key == selectedKey
                    val isPassed = selectedIndex >= 0 && index < selectedIndex
                    Surface(
                        onClick = { if (enabled && !isSelected) onSelect(item.key) },
                        enabled = enabled,
                        shape = RoundedCornerShape(14.dp),
                        color = when {
                            isSelected -> MaterialTheme.colorScheme.primaryContainer
                            isPassed -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
                            else -> MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        contentColor = when {
                            isSelected -> MaterialTheme.colorScheme.onPrimaryContainer
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        ),
                        modifier = Modifier.widthIn(min = 104.dp, max = 180.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(if (isSelected) 9.dp else 7.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                isSelected -> MaterialTheme.colorScheme.primary
                                                isPassed -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                                else -> MaterialTheme.colorScheme.outlineVariant
                                            },
                                        ),
                                )
                                Text(
                                    text = item.route,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = item.name,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            when {
                unavailable -> {
                    Text(
                        text = storyError.ifEmpty { "故事进度暂不可用，请检查角色包与合集包" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    if (selectedKey != null) {
                        TextButton(enabled = enabled, onClick = { onSelect(null) }) {
                            Text("切回日常陪伴")
                        }
                    }
                }
                current != null -> {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = current.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (current.highlight.isNotEmpty()) {
                            Text(
                                text = current.highlight,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (!effectiveAll && !current.related) {
                        TextButton(onClick = { showAll = true }) {
                            Text("查看全部进度")
                        }
                    }
                }
                else -> {
                    Text(
                        text = "日常陪伴：不受原作剧情阶段限制，按当前日常相处状态自由聊天",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
