package app.desket.pocket

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun InboxSwipe(
    expanded: Boolean, enabled: Boolean, pinned: Boolean, trash: Boolean,
    reveal: (Boolean) -> Unit, open: () -> Unit, primary: () -> Unit, delete: () -> Unit,
    rename: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val width = if (rename == null) 176.dp else 240.dp
    val limit = with(LocalDensity.current) { width.toPx() }
    var drag by remember { mutableStateOf<Float?>(null) }
    val position by animateFloatAsState(
        targetValue = drag ?: if (expanded) -limit else 0f,
        animationSpec = if (drag == null) tween(170) else snap(), label = "inbox-reveal",
    )
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().clipToBounds().draggable(
        state = rememberDraggableState { delta -> drag = ((drag ?: position) + delta).coerceIn(-limit, 0f) },
        orientation = Orientation.Horizontal, enabled = enabled,
        onDragStarted = { drag = position },
        onDragStopped = { speed ->
            val distance = -(drag ?: position)
            reveal(when {
                speed < -limit -> true
                speed > limit -> false
                else -> distance > limit * (if (expanded) 0.7f else 0.3f)
            })
            drag = null
        },
    )) {
        Box(Modifier.fillMaxWidth().offset { IntOffset(position.roundToInt(), 0) }
            .background(if (pinned) colors.primaryContainer.copy(alpha = 0.35f) else colors.surface)
            .combinedClickable(enabled = enabled, onLongClickLabel = stringResource(R.string.inbox_actions),
                onLongClick = { reveal(!expanded) }, onClick = { if (expanded) reveal(false) else open() })) {
            content()
        }
        if (position < 0f || expanded) {
            Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
                Row(Modifier.width(width).fillMaxHeight().offset { IntOffset((limit + position).roundToInt(), 0) }) {
                    Box(Modifier.weight(1f).fillMaxHeight().background(colors.primary)
                        .clickable(enabled = enabled && expanded, onClick = primary), contentAlignment = Alignment.Center) {
                        Text(stringResource(when {
                            trash -> R.string.inbox_restore
                            pinned -> R.string.inbox_unpin
                            else -> R.string.inbox_pin
                        }), color = colors.onPrimary, textAlign = TextAlign.Center)
                    }
                    if (rename != null) {
                        Box(Modifier.weight(1f).fillMaxHeight().background(colors.secondaryContainer)
                            .clickable(enabled = enabled && expanded, onClick = rename), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.group_rename), color = colors.onSecondaryContainer, textAlign = TextAlign.Center)
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxHeight().background(colors.error)
                        .clickable(enabled = enabled && expanded, onClick = delete), contentAlignment = Alignment.Center) {
                        Text(stringResource(if (trash) R.string.inbox_purge else R.string.inbox_delete),
                            color = colors.onError, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

internal data class SwipeActionItem(
    val label: String,
    val containerColor: androidx.compose.ui.graphics.Color,
    val contentColor: androidx.compose.ui.graphics.Color,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SessionSwipeRow(
    expanded: Boolean,
    enabled: Boolean,
    highlighted: Boolean,
    actions: List<SwipeActionItem>,
    reveal: (Boolean) -> Unit,
    open: () -> Unit,
    content: @Composable () -> Unit,
) {
    val actionWidth = 64.dp
    val totalWidth = actionWidth * actions.size
    val limit = with(LocalDensity.current) { totalWidth.toPx() }
    var drag by remember { mutableStateOf<Float?>(null) }
    val position by animateFloatAsState(
        targetValue = drag ?: if (expanded) -limit else 0f,
        animationSpec = if (drag == null) tween(170) else snap(),
        label = "session-reveal",
    )
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .fillMaxWidth()
            .clipToBounds()
            .draggable(
                state = rememberDraggableState { delta -> drag = ((drag ?: position) + delta).coerceIn(-limit, 0f) },
                orientation = Orientation.Horizontal,
                enabled = enabled && actions.isNotEmpty(),
                onDragStarted = { drag = position },
                onDragStopped = { speed ->
                    val distance = -(drag ?: position)
                    reveal(
                        when {
                            speed < -limit -> true
                            speed > limit -> false
                            else -> distance > limit * (if (expanded) 0.7f else 0.3f)
                        },
                    )
                    drag = null
                },
            ),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .offset { IntOffset(position.roundToInt(), 0) }
                .background(if (highlighted) colors.primaryContainer.copy(alpha = 0.28f) else colors.surfaceContainerLow)
                .combinedClickable(
                    enabled = enabled,
                    onLongClickLabel = stringResource(R.string.inbox_actions),
                    onLongClick = { reveal(!expanded) },
                    onClick = { if (expanded) reveal(false) else open() },
                ),
        ) {
            content()
        }
        if ((position < 0f || expanded) && actions.isNotEmpty()) {
            Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
                Row(
                    Modifier
                        .width(totalWidth)
                        .fillMaxHeight()
                        .offset { IntOffset((limit + position).roundToInt(), 0) },
                ) {
                    actions.forEach { action ->
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(
                                    if (action.enabled) action.containerColor
                                    else colors.surfaceContainerHighest,
                                )
                                .clickable(enabled = enabled && expanded && action.enabled) {
                                    reveal(false)
                                    action.onClick()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = action.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (action.enabled) action.contentColor else colors.onSurface.copy(alpha = 0.38f),
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}
