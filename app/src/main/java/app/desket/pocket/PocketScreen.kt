package app.desket.pocket

import androidx.compose.ui.res.stringResource
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun PocketScreen(model: PocketViewModel, showBetaNotice: Boolean, dismissBetaNotice: () -> Unit, announcements: MutableStateFlow<GithubAnnouncement?>) {
    val announcement by announcements.collectAsState()
    PocketTheme(themeAccent = model.themeAccent) {
        androidx.compose.material3.Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            var brandIconTargetBounds by remember { mutableStateOf<Rect?>(null) }
            var hideTopBarBrandIcon by remember { mutableStateOf(false) }
            Box(Modifier.fillMaxSize()) {
                GuideHost(suppressed = model.showBrandIntro || showBetaNotice) {
                    PocketWorkspace(
                        model = model,
                        hideBrandIcon = hideTopBarBrandIcon,
                        onBrandIconBoundsChanged = { brandIconTargetBounds = it },
                    )
                }
                if (model.showBrandIntro) {
                    BrandIntroOverlay(
                        targetIconBounds = brandIconTargetBounds,
                        onFlyingChanged = { hideTopBarBrandIcon = it },
                        onComplete = {
                            hideTopBarBrandIcon = false
                            model.markBrandIntroSeen()
                        },
                    )
                }
            }
        }
        if (showBetaNotice && !model.showBrandIntro) {
            AlertDialog(
                onDismissRequest = dismissBetaNotice,
                title = { Text(stringResource(R.string.beta_notice_title)) },
                text = { Text(stringResource(R.string.beta_notice_description), Modifier.verticalScroll(rememberScrollState())) },
                confirmButton = {
                    TextButton(onClick = dismissBetaNotice) { Text(stringResource(R.string.beta_notice_confirm)) }
                },
            )
        }
        val currentAnnouncement = announcement
        if (currentAnnouncement != null && !model.showBrandIntro && !showBetaNotice) {
            AlertDialog(onDismissRequest = { announcements.value = null }, title = { Text(currentAnnouncement.title) }, text = { Text(currentAnnouncement.body) }, confirmButton = {
                TextButton(onClick = { announcements.value = null }) { Text(stringResource(R.string.beta_notice_confirm)) }
            })
        }
    }
}

internal enum class ChatSize(val fraction: Float, val nextLabel: String) {
    Compact(0f, "展开对话"), Half(.5f, "全屏"), Full(1f, "收起")
}

@Composable
internal fun TypingDots(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "typing-dots")
    Row(
        modifier = modifier.height(20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        for (index in 0..2) {
            val alpha by transition.animateFloat(
                initialValue = 0.3f,
                targetValue = 0.95f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 540, delayMillis = index * 140),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "dot-$index",
            )
            Box(
                Modifier
                    .size(6.dp)
                    .graphicsLayer { this.alpha = alpha }
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant),
            )
        }
    }
}

@Composable
internal fun ChatDrawer(
    model: PocketViewModel, pocket: PocketState, drawer: ChatSize, resize: (ChatSize) -> Unit,
    onSessions: () -> Unit, standalone: Boolean = false,
) {
    val sessionId = pocket.details.getJSONObject("session").getString("id")
    DisposableEffect(model, drawer != ChatSize.Compact && model.foreground) {
        val visible = drawer != ChatSize.Compact && model.foreground
        if (visible) model.assistVisible(true)
        onDispose { if (visible) model.assistVisible(false) }
    }
    val pending = model.pendingChat.takeIf { standalone == model.pendingStandalone }
    val streaming by remember(model) { derivedStateOf { model.pendingReply.isNotEmpty() } }
    var actionVisible by rememberSaveable(sessionId) { mutableStateOf(false) }
    var timelineOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var rememberLine by remember(sessionId) { mutableStateOf<ChatLine?>(null) }
    var shareOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    val guide = LocalGuideController.current
    val hasTimeline = remember(pocket.details) {
        pocket.storyChoices().isNotEmpty() || pocket.storyError().isNotEmpty() || pocket.activeStoryKey() != null
    }
    LaunchedEffect(hasTimeline, standalone, drawer, guide?.skipped, guide?.dismissed) {
        val visible = hasTimeline && (standalone || drawer != ChatSize.Compact)
        if (visible && guide != null && guide.isEligible(GuideTask.Story)) {
            delay(360)
            guide.startIfEligible(
                GuideTask.Story,
                listOf(
                    GuideStep(
                        targetId = "story-timeline-pill",
                        title = "选择故事进度",
                        body = "点这里可以展开原作故事进度并切换到指定剧情节点，也可以随时切回「日常陪伴」。剧情对话与日常长期记忆互相隔离，避免剧透或串线",
                    ),
                ),
            )
        }
    }
    val history = remember(sessionId) { LazyListState() }
    val scrollScope = rememberCoroutineScope()
    val awayFromBottom by remember(history) { derivedStateOf {
        history.firstVisibleItemIndex > 0 || history.firstVisibleItemScrollOffset > 48
    } }
    var returnToLatest by remember(sessionId) { mutableStateOf(false) }
    var followLatest by remember(sessionId) { mutableStateOf(true) }
    LaunchedEffect(history) {
        snapshotFlow { history.isScrollInProgress }.collect { scrolling ->
            followLatest = !scrolling && !awayFromBottom
        }
    }
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val enabled = model.foreground && !model.busy
    val older = pocket.details.optJSONArray("historyPage")
    val page = if (older == null || pending != null) pocket.messages else List(older.length()) { index ->
        chatLineFromJson(older.getJSONObject(index))
    }
    var debugLine by remember { mutableStateOf<ChatLine?>(null) }
    val rows = if (pending == null) page else page + model.outgoing + ChatLine("typing", false, "")
    val offset = pocket.details.optInt("historyOffset")
    val total = pocket.details.optInt("historyTotal", pocket.details.optJSONObject("session")?.optInt("messageCount") ?: 0)
    val hasEarlier = pending == null && page.size + offset < total
    val hasNewer = pending == null && offset > 0

    val focus = LocalFocusManager.current
    LaunchedEffect(drawer) {
        if (drawer == ChatSize.Compact) focus.clearFocus()
    }
    val send: () -> Unit = {
        if (model.foreground && model.canSendMessage(standalone) && model.send()) {
            returnToLatest = true
            actionVisible = false
            if (drawer == ChatSize.Compact) resize(ChatSize.Half)
        }
    }
    debugLine?.let { line ->
        val context = LocalContext.current
        AlertDialog(
            onDismissRequest = { debugLine = null },
            title = { Text("消息调试信息") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("格式化内容", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(line.text, modifier = Modifier.padding(10.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                    Text("原始数据与模型返回", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            line.rawJson.ifBlank { "(无原始记录)" },
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    context.getSystemService(android.content.ClipboardManager::class.java)
                        ?.setPrimaryClip(android.content.ClipData.newPlainText("Message Debug", line.rawJson.ifBlank { line.text }))
                }) { Text("复制原始") }
            },
            dismissButton = {
                TextButton(onClick = { debugLine = null }) { Text("关闭") }
            },
        )
    }
    rememberLine?.let { line ->
        AlertDialog(
            onDismissRequest = { rememberLine = null },
            title = { Text("记住这条消息？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(line.text, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    Text("将这条消息交给记忆模型整理，会产生一次请求", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(enabled = enabled, onClick = {
                if (model.command("memory.remember", json("sessionId" to sessionId, "sourceId" to line.id))) rememberLine = null
            }) { Text("整理记忆") } },
            dismissButton = { TextButton(onClick = { rememberLine = null }) { Text("取消") } },
        )
    }
    var dragFraction by remember { mutableFloatStateOf(0.50f) }
    var isDragging by remember { mutableStateOf(false) }
    val animatedFraction by animateFloatAsState(
        targetValue = if (isDragging) dragFraction else drawer.fraction,
        animationSpec = tween(durationMillis = if (isDragging) 0 else PocketMotion.Medium1, easing = PocketMotion.Emphasized),
        label = "chat-sheet-fraction",
    )
    val sheetFraction = if (isDragging) dragFraction else animatedFraction

    var showTouchReply by remember { mutableStateOf(false) }
    val reply = pocket.details.optString("replyId")
    val lastMessage = pocket.messages.lastOrNull()?.id
    var previousReply by remember { mutableStateOf(reply) }
    var previousMessage by remember { mutableStateOf(lastMessage) }
    // The committed reply is visible immediately, before the dismissal timer starts.
    val arrivingReply = reply != previousReply && reply.isNotEmpty() && pocket.status.isNotBlank() &&
        (drawer == ChatSize.Compact || previousMessage == lastMessage)
    LaunchedEffect(reply, lastMessage) {
        showTouchReply = arrivingReply
        previousReply = reply
        previousMessage = lastMessage
        if (showTouchReply) {
            delay((2000L + pocket.status.length * 220L).coerceIn(4200L, 12000L))
            showTouchReply = false
        }
    }

    LaunchedEffect(sessionId, rows.lastOrNull()?.id, pending != null, offset, returnToLatest) {
        if (rows.isNotEmpty() && !hasNewer && (returnToLatest || followLatest)) {
            history.scrollToItem(0)
            returnToLatest = false
        }
    }

    val sheetAlpha = if (standalone) 1f else model.drawerOpacity / 100f
    Column(if (standalone) Modifier.fillMaxSize() else Modifier.fillMaxSize().imePadding().padding(top = 68.dp)) {
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            val handleHeight = if (standalone) 0.dp else 56.dp
            val bubbleWidth = (maxWidth * 0.78f).coerceAtMost(560.dp)
            val expandableHeight = (maxHeight - handleHeight).coerceAtLeast(1.dp)
            val expandablePx = with(density) { expandableHeight.toPx() }.coerceAtLeast(1f)
            val sheetHeight = handleHeight + expandableHeight * sheetFraction

            androidx.compose.animation.AnimatedVisibility(
                visible = drawer == ChatSize.Compact && pending != null && streaming ||
                    sheetFraction < .72f && (arrivingReply || showTouchReply) && pending == null && pocket.status.isNotBlank(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp)
                    .padding(bottom = sheetHeight + 12.dp),
                enter = fadeIn(tween(PocketMotion.Medium1, easing = PocketMotion.EmphasizedDecelerate)) +
                    slideInVertically(tween(PocketMotion.Medium1, easing = PocketMotion.EmphasizedDecelerate)) { it / 3 } +
                    scaleIn(initialScale = 0.94f, animationSpec = tween(PocketMotion.Medium1, easing = PocketMotion.EmphasizedDecelerate)),
                exit = fadeOut(tween(PocketMotion.Short3, easing = PocketMotion.EmphasizedAccelerate)) +
                    scaleOut(targetScale = 0.95f, animationSpec = tween(PocketMotion.Short3, easing = PocketMotion.EmphasizedAccelerate)),
            ) {
                Surface(
                    onClick = { showTouchReply = false },
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.96f),
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    tonalElevation = 4.dp,
                    shadowElevation = 4.dp,
                    modifier = Modifier.widthIn(max = 400.dp),
                ) {
                    Text(
                        text = if (pending != null) model.pendingReply.ifEmpty { pocket.status } else pocket.status,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .heightIn(max = 120.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 11.dp),
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(sheetHeight),
                shape = if (standalone) RoundedCornerShape(0.dp) else RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
                color = if (standalone) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = sheetAlpha),
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = if (standalone) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            ) {
                Column(Modifier.fillMaxSize()) {
                    // Drag Handle + Interactive Mode Buttons Bar
                    val draggableState = rememberDraggableState { delta ->
                        dragFraction = (dragFraction - delta / expandablePx).coerceIn(0f, 1f)
                    }
                    if (!standalone) Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(handleHeight)
                            .guideTarget("companion-drawer-handle")
                            .draggable(
                                state = draggableState,
                                orientation = Orientation.Vertical,
                                onDragStarted = {
                                    dragFraction = sheetFraction
                                    isDragging = true
                                },
                                onDragStopped = { velocity ->
                                    isDragging = false
                                    val next = when {
                                        velocity < -900f -> if (dragFraction < .45f) ChatSize.Half else ChatSize.Full
                                        velocity > 900f -> if (dragFraction > .55f) ChatSize.Half else ChatSize.Compact
                                        dragFraction < .25f -> ChatSize.Compact
                                        dragFraction < .75f -> ChatSize.Half
                                        else -> ChatSize.Full
                                    }
                                    if (next != drawer) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    resize(next)
                                },
                            )
                            .padding(horizontal = 14.dp),
                    ) {
                        // Top Drag Pill Indicator
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 6.dp)
                                .size(width = 36.dp, height = 4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.outlineVariant),
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            TooltipIconButton(tooltip = "管理会话", onClick = onSessions) {
                                Icon(PocketIcons.Sessions, contentDescription = "管理会话")
                            }
                            Text(
                                modifier = Modifier.weight(1f),
                                text = pocket.details.getJSONObject("session").getString("title"),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )

                            FilledTonalButton(onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                resize(ChatSize.entries[(drawer.ordinal + 1) % ChatSize.entries.size])
                            }, contentPadding = PaddingValues(horizontal = 16.dp)) { Text(drawer.nextLabel) }
                        }
                    }

                    // Chat Messages Area
                    if (sheetFraction > 0.04f) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .graphicsLayer { alpha = (sheetFraction / 0.18f).coerceIn(0f, 1f) },
                        ) {
                            if (hasTimeline) {
                                StoryTimelineStrip(
                                    pocket = pocket,
                                    enabled = enabled,
                                    expanded = timelineOpen,
                                    onToggle = { timelineOpen = !timelineOpen },
                                    onSelect = { key -> model.selectStory(sessionId, key) },
                                )
                            }
                            pocket.details.optJSONObject("memorySettings")?.optJSONObject("change")?.let { change ->
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp)) {
                                    val label = when {
                                        change.optBoolean("review") -> R.string.memory_candidate
                                        change.optBoolean("updated") -> R.string.memory_updated
                                        else -> R.string.memory_added
                                    }
                                    Text(stringResource(label), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                    TextButton(enabled = !model.busy, onClick = {
                                        model.command("memory.undo", json("id" to change.getString("id")))
                                    }) { Text(stringResource(R.string.memory_undo)) }
                                }
                            }
                            val chatAvatar = model.chatCharacter?.key?.let { model.characterAvatars[it] }
                            if (rows.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .padding(horizontal = 24.dp, vertical = 12.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Column(
                                        modifier = Modifier.verticalScroll(rememberScrollState()),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        if (standalone) {
                                            CharacterAvatar(chatAvatar, pocket.name, false, 64.dp, circular = true)
                                        }
                                        Text(
                                            text = "和 ${pocket.name} 聊聊吧",
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                        Text(
                                            text = if (standalone) "发句话即可开始对话，点 + 可添加附加动作" else "拖动抽屉上沿调整高度，点 + 可添加附加动作",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            } else {
                                val reversed = remember(rows) { rows.asReversed() }
                                Box(Modifier.weight(1f).fillMaxWidth()) {
                                LazyColumn(
                                    state = history,
                                    reverseLayout = true,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(horizontal = if (standalone) 12.dp else 16.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(if (standalone) 4.dp else 10.dp),
                                ) {
                                    itemsIndexed(reversed, key = { _, it -> it.id }, contentType = { _, it -> it.fromUser }) { index, line ->
                                        val typing = pending != null && index == 0
                                        val prev = reversed.getOrNull(index + 1)
                                        val showStoryDivider = line.id != "sending" &&
                                            if (prev == null) line.storyKey.isNotEmpty() else line.storyKey != prev.storyKey
                                        val showDivider = standalone && line.time > 0L &&
                                            (prev == null || prev.time <= 0L || line.time - prev.time >= 5 * 60 * 1000L)
                                        val sameCluster = standalone && !showDivider && !showStoryDivider && prev != null && prev.fromUser == line.fromUser
                                        val bubbleShape = if (standalone) {
                                            if (line.fromUser) {
                                                RoundedCornerShape(
                                                    topStart = 20.dp,
                                                    topEnd = if (sameCluster) 20.dp else 6.dp,
                                                    bottomStart = 20.dp,
                                                    bottomEnd = 20.dp,
                                                )
                                            } else {
                                                RoundedCornerShape(
                                                    topStart = if (sameCluster) 20.dp else 6.dp,
                                                    topEnd = 20.dp,
                                                    bottomStart = 20.dp,
                                                    bottomEnd = 20.dp,
                                                )
                                            }
                                        } else if (line.fromUser) {
                                            RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
                                        } else {
                                            RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 20.dp)
                                        }
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = if (!standalone || sameCluster || showDivider || showStoryDivider) 0.dp else 8.dp),
                                        ) {
                                            if (showStoryDivider) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(top = 8.dp, bottom = 6.dp),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Surface(
                                                        shape = CircleShape,
                                                        color = if (line.storyKey.isNotEmpty()) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f) else MaterialTheme.colorScheme.surfaceContainerHigh,
                                                    ) {
                                                        Text(
                                                            text = line.storyLabel.ifEmpty { "日常陪伴" },
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = if (line.storyKey.isNotEmpty()) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                                        )
                                                    }
                                                }
                                            }
                                            if (showDivider) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(top = 8.dp, bottom = 10.dp),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Surface(
                                                        shape = CircleShape,
                                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                    ) {
                                                        Text(
                                                            text = formatImDividerTime(line.time),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                                        )
                                                    }
                                                }
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = if (line.fromUser) Arrangement.End else Arrangement.Start,
                                                verticalAlignment = Alignment.Bottom,
                                            ) {
                                                val canRemember = line.fromUser && line.id != "sending" && line.storyKey.isEmpty() &&
                                                    pocket.details.optJSONObject("memorySettings")?.optBoolean("allowOnline") == true &&
                                                    pocket.details.getJSONObject("session").optString("memoryPolicy") != "isolated"
                                                val ctx = LocalContext.current
                                                var menuOpen by remember(line.id) { mutableStateOf(false) }
                                                Box {
                                                    @OptIn(ExperimentalFoundationApi::class)
                                                    Surface(
                                                        modifier = Modifier
                                                            .widthIn(max = bubbleWidth)
                                                            .combinedClickable(
                                                                enabled = !typing,
                                                                onClick = {},
                                                                onLongClick = {
                                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                    menuOpen = true
                                                                },
                                                            ),
                                                        shape = bubbleShape,
                                                        color = if (line.fromUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                                                        contentColor = if (line.fromUser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                                    ) {
                                                        val body = if (typing) model.pendingReply else line.text
                                                        if (typing && body.isEmpty()) {
                                                            Box(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                                                TypingDots()
                                                            }
                                                        } else Text(
                                                            text = body,
                                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                                            style = MaterialTheme.typography.bodyLarge,
                                                        )
                                                    }
                                                    androidx.compose.material3.DropdownMenu(
                                                        expanded = menuOpen,
                                                        onDismissRequest = { menuOpen = false },
                                                    ) {
                                                        if (canRemember) {
                                                            androidx.compose.material3.DropdownMenuItem(
                                                                text = { Text("整理为记忆") },
                                                                onClick = {
                                                                    menuOpen = false
                                                                    rememberLine = line
                                                                },
                                                            )
                                                        }
                                                        androidx.compose.material3.DropdownMenuItem(
                                                            text = { Text("复制") },
                                                            onClick = {
                                                                menuOpen = false
                                                                ctx.getSystemService(android.content.ClipboardManager::class.java)
                                                                    ?.setPrimaryClip(android.content.ClipData.newPlainText("Message", line.text))
                                                            },
                                                        )
                                                        androidx.compose.material3.DropdownMenuItem(
                                                            text = { Text("显示调试信息") },
                                                            onClick = {
                                                                menuOpen = false
                                                                debugLine = line
                                                            },
                                                        )
                                                    }
                                                }
                                            }
                                            if (model.showChatDebugInfo && (line.durationMs != null || line.inputTokens != null || line.outputTokens != null || line.totalTokens != null)) {
                                                FlowRow(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(top = 2.dp, start = 6.dp, end = 6.dp),
                                                    horizontalArrangement = if (line.fromUser) Arrangement.spacedBy(8.dp, Alignment.End) else Arrangement.spacedBy(8.dp, Alignment.Start),
                                                ) {
                                                    line.durationMs?.let { ms ->
                                                        val label = if (ms >= 1000L) String.format(java.util.Locale.US, "%.1fs", ms / 1000.0) else "${ms}ms"
                                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(11.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
                                                            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
                                                        }
                                                    }
                                                    line.inputTokens?.let { TokenMetric(it, Icons.Default.KeyboardArrowUp) }
                                                    line.outputTokens?.let { TokenMetric(it, Icons.Default.KeyboardArrowDown) }
                                                    line.totalTokens?.let { TokenMetric(it, null) }
                                                }
                                            }
                                        }
                                    }
                                    if (hasEarlier || hasNewer) {
                                        item(key = "history-paging", contentType = "paging") {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                if (hasEarlier) {
                                                    FilledTonalButton(
                                                        enabled = enabled,
                                                        onClick = {
                                                            model.command("session.history", json("offset" to offset + rows.size))
                                                        },
                                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                                        modifier = Modifier.heightIn(min = 34.dp),
                                                    ) {
                                                        Text("查看更早消息", style = MaterialTheme.typography.labelMedium)
                                                    }
                                                }
                                                if (hasNewer) {
                                                    FilledTonalButton(
                                                        enabled = enabled,
                                                        onClick = {
                                                            model.command("session.history", json("offset" to (offset - 24).coerceAtLeast(0)))
                                                        },
                                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                                        modifier = Modifier.heightIn(min = 34.dp),
                                                    ) {
                                                        Text("查看较新消息", style = MaterialTheme.typography.labelMedium)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = awayFromBottom || hasNewer,
                                    modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
                                    enter = PocketMotion.fabEnter(),
                                    exit = PocketMotion.fabExit(),
                                ) {
                                    SmallFloatingActionButton(
                                        onClick = {
                                            if (hasNewer) {
                                                returnToLatest = model.command("session.history", json("offset" to 0))
                                            } else scrollScope.launch { history.animateScrollToItem(0) }
                                        },
                                    ) { Text("↓ 回到底部", modifier = Modifier.padding(horizontal = 12.dp)) }
                                }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Material You Composer Bar
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = sheetAlpha),
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                val unanswered = page.lastOrNull()?.takeIf { it.fromUser && !it.incomplete && it.storyKey == pocket.activeStoryKey().orEmpty() }
                ChatComposer(
                    model = model,
                    name = pocket.name,
                    enabled = model.foreground && model.canSendMessage(standalone),
                    actionVisible = actionVisible,
                    canGenerateTitle = total >= 2,
                    retry = if (enabled && unanswered != null && !hasNewer) {
                        { model.send(ChatDraft(unanswered.text), retryId = unanswered.id) }
                    } else null,
                    showAction = { actionVisible = it },
                    expand = { if (drawer == ChatSize.Compact) resize(ChatSize.Half) },
                    onShare = { shareOpen = true },
                    send = send,
                )
            }
        }
    }

    if (shareOpen) {
        ChatShareSheet(
            model = model,
            pocket = pocket,
            sessionId = sessionId,
            sessionTitle = pocket.details.getJSONObject("session").optString("title"),
            enabled = enabled,
            onDismiss = { shareOpen = false },
        )
    }
}

internal fun formatChatTokens(count: Long): String {
    if (count < 10_000) return String.format(java.util.Locale.US, "%,d", count)
    // Round in tenths and promote 1000k or 1000m to the next unit.
    val suffixes = "kmb"
    var step = 100.0
    var unit = 0
    while (Math.round(count / step) >= 10_000 && unit < suffixes.lastIndex) {
        unit++
        step *= 1_000
    }
    val tenths = Math.round(count / step)
    val fraction = if (tenths % 10 == 0L) "" else ".${tenths % 10}"
    return "${tenths / 10}$fraction${suffixes[unit]}"
}

@Composable
private fun TokenMetric(count: Long, icon: ImageVector?) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
    val style = MaterialTheme.typography.labelSmall
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        if (icon == null) Text("Σ", style = style, color = color)
        else Icon(icon, contentDescription = null, modifier = Modifier.size(11.dp), tint = color)
        Text(remember(count) { formatChatTokens(count) }, style = style, color = color)
    }
}

@Composable
private fun ChatComposer(
    model: PocketViewModel,
    name: String,
    enabled: Boolean,
    actionVisible: Boolean,
    canGenerateTitle: Boolean,
    retry: (() -> Unit)?,
    showAction: (Boolean) -> Unit,
    expand: () -> Unit,
    onShare: () -> Unit,
    send: () -> Unit,
) {
    val draft = model.draft
    var editor by remember(model.chatCharacter?.key, model.chatState?.details?.optJSONObject("session")?.optString("id")) {
        mutableStateOf(TextFieldValue(draft.dialogue, TextRange(draft.dialogue.length)))
    }
    val field = if (editor.text == draft.dialogue) editor else TextFieldValue(draft.dialogue, TextRange(draft.dialogue.length))
    LaunchedEffect(model.chatCharacter?.key, model.chatState?.details?.optJSONObject("session")?.optString("id")) {
        model.completionReady = false
    }
    LaunchedEffect(field) { if (editor.text != field.text) editor = field }
    AnimatedVisibility(
        visible = model.suggestions.isNotEmpty(),
        enter = PocketMotion.expandReveal(),
        exit = PocketMotion.shrinkConceal(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (suggestion in model.suggestions) {
                FilterChip(
                    selected = false,
                    enabled = enabled,
                    onClick = {
                        if (suggestion in model.suggestions && model.send(ChatDraft(suggestion))) {
                            showAction(false)
                            expand()
                        }
                    },
                    label = { Text(suggestion, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                )
            }
        }
    }
    AnimatedVisibility(
        visible = model.completion.isNotEmpty(),
        enter = PocketMotion.expandReveal(),
        exit = PocketMotion.shrinkConceal(),
    ) {
        TextButton(
            onClick = { model.acceptCompletion() },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        ) {
            Text("补全：${model.completion}", maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    AnimatedVisibility(
        visible = actionVisible || draft.action.isNotEmpty(),
        enter = PocketMotion.expandReveal(),
        exit = PocketMotion.shrinkConceal(),
    ) {
        OutlinedTextField(
            value = draft.action,
            onValueChange = { if (it.length <= 2000) model.draft = model.draft.copy(action = it) },
            label = { Text("附加动作") },
            placeholder = { Text("例如：递给对方一杯热茶") },
            trailingIcon = {
                TooltipIconButton(
                    tooltip = "清除并收起附加动作",
                    onClick = { model.draft = model.draft.copy(action = ""); showAction(false) },
                ) {
                    Icon(Icons.Default.Close, contentDescription = "清除并收起附加动作")
                }
            },
            maxLines = 3,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 8.dp).onFocusChanged { if (it.isFocused) expand() },
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        var plusMenuOpen by remember { mutableStateOf(false) }
        Box {
            TooltipIconButton(tooltip = "对话选项", onClick = { plusMenuOpen = true }, enabled = enabled) {
                Icon(Icons.Default.Add, contentDescription = "对话选项")
            }
            androidx.compose.material3.DropdownMenu(
                expanded = plusMenuOpen,
                onDismissRequest = { plusMenuOpen = false },
            ) {
                if (retry != null) {
                    androidx.compose.material3.DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        text = { Text(androidx.compose.ui.res.stringResource(R.string.im_retry)) },
                        onClick = { plusMenuOpen = false; retry() },
                    )
                }
                androidx.compose.material3.DropdownMenuItem(
                    leadingIcon = { Icon(Icons.Default.Create, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    text = { Text(if (actionVisible || draft.action.isNotEmpty()) "收起附加动作" else "添加附加动作") },
                    onClick = {
                        plusMenuOpen = false
                        val next = !(actionVisible || draft.action.isNotEmpty())
                        showAction(next)
                        if (next) expand()
                    },
                )
                androidx.compose.material3.DropdownMenuItem(
                    leadingIcon = { Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    text = { Text(androidx.compose.ui.res.stringResource(R.string.chat_files_title)) },
                    onClick = {
                        plusMenuOpen = false
                        onShare()
                    },
                )
                if (model.modelSettings.optBoolean("enabled")) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    androidx.compose.material3.DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        text = { Text("生成会话标题") },
                        enabled = canGenerateTitle && model.generatingTitle == null,
                        onClick = {
                            plusMenuOpen = false
                            model.requestManualAssist("title")
                        },
                    )
                    androidx.compose.material3.DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        text = { Text("推荐回复") },
                        enabled = draft.empty,
                        onClick = {
                            plusMenuOpen = false
                            model.requestManualAssist("suggest")
                        },
                    )
                    androidx.compose.material3.DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Default.Create, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        text = { Text("补全草稿") },
                        enabled = draft.dialogue.isNotBlank() && draft.dialogue.length < 2000,
                        onClick = {
                            plusMenuOpen = false
                            model.requestManualAssist("complete")
                        },
                    )
                }
            }
        }
        OutlinedTextField(
            value = field,
            onValueChange = { value ->
                if (value.text.length <= 2000) {
                    editor = value
                    model.completionReady = value.composition == null && value.selection == TextRange(value.text.length)
                    model.draft = model.draft.copy(dialogue = value.text)
                }
            },
            modifier = Modifier.weight(1f).onFocusChanged { if (it.isFocused) expand() }.onPreviewKeyEvent { event ->
                if (event.key == Key.Tab && event.type == KeyEventType.KeyDown && model.completion.isNotEmpty()) {
                    model.acceptCompletion()
                    true
                } else false
            },
            placeholder = { Text("和 $name 说句话…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            maxLines = 4,
            shape = RoundedCornerShape(24.dp),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f),
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.85f),
                unfocusedBorderColor = Color.Transparent,
                focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
        )
        TooltipIconButton(
            tooltip = "发送",
            onClick = send,
            enabled = enabled && !draft.empty,
            style = TooltipIconStyle.Filled,
            modifier = Modifier.size(50.dp),
        ) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送", modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
internal fun CompanionScene(
    model: PocketViewModel,
    pocket: PocketState,
    back: () -> Unit,
    drawer: ChatSize,
    resize: (ChatSize) -> Unit,
    sessions: () -> Unit,
    openMenu: () -> Unit,
) {
    val topPadding by animateDpAsState(
        targetValue = if (model.showMeters) 136.dp else 68.dp,
        animationSpec = tween(durationMillis = PocketMotion.Medium1, easing = PocketMotion.Emphasized),
        label = "stage-top-padding",
    )

    val stageGlow = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
    val stageBg = MaterialTheme.colorScheme.surface
    val guide = LocalGuideController.current
    LaunchedEffect(guide?.skipped, guide?.dismissed, pocket.name) {
        if (guide != null && guide.isEligible(GuideTask.Companion)) {
            delay(420)
            guide.startIfEligible(
                GuideTask.Companion,
                listOf(
                    GuideStep(
                        targetId = "companion-stage",
                        title = "轻触角色互动",
                        body = "点击角色不同部位可以触发动作与台词回应，离线也能使用角色包内置台词",
                    ),
                    GuideStep(
                        targetId = "companion-drawer-handle",
                        title = "展开对话抽屉",
                        body = "向上拖动或点击右侧按钮展开完整对话，也可以在这里管理会话或切换故事进度",
                    ),
                    GuideStep(
                        targetId = "companion-menu-btn",
                        title = "陪伴菜单",
                        body = "点击右上角随时打开衣柜换装、切换陪伴背景、管理长期记忆与单角色「角色设置」",
                    ),
                ),
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(stageGlow, stageBg),
                    radius = 900f,
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        CollectionBackdrop(model)
        // Live Character Stage
        LiveCharacter(
            model = model,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topPadding, bottom = 128.dp)
                .guideTarget("companion-stage"),
            interactive = true,
            limitScale = model.limitArtworkScale,
        )

        // Floating Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TooltipIconButton(tooltip = "返回", onClick = back, style = TooltipIconStyle.FilledTonal) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = pocket.name,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusPill(
                        text = if (pocket.sleeping) "休息中" else "陪伴中",
                        containerColor = if (pocket.sleeping) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.primaryContainer,
                        contentColor = if (pocket.sleeping) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    if (model.floating) {
                        StatusPill(
                            text = if (model.overlayHidden) "悬浮已隐藏" else "悬浮已开启",
                            icon = PocketIcons.Floating,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }
            TooltipIconButton(
                tooltip = "陪伴菜单",
                onClick = openMenu,
                style = TooltipIconStyle.FilledTonal,
                modifier = Modifier.guideTarget("companion-menu-btn"),
            ) {
                Icon(Icons.Default.MoreVert, contentDescription = "陪伴菜单")
            }
        }

        // Animated Status Meters Pill Card
        AnimatedVisibility(
            visible = model.showMeters,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 68.dp)
                .padding(horizontal = 16.dp),
            enter = fadeIn(tween(PocketMotion.Medium1, easing = PocketMotion.EmphasizedDecelerate)) +
                expandVertically(tween(PocketMotion.Medium1, easing = PocketMotion.EmphasizedDecelerate)),
            exit = fadeOut(tween(PocketMotion.Short4, easing = PocketMotion.EmphasizedAccelerate)) +
                shrinkVertically(tween(PocketMotion.Short4, easing = PocketMotion.EmphasizedAccelerate)),
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                tonalElevation = 3.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
            ) {
                CompanionMetersRow(
                    pocket = pocket,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }

        ChatDrawer(model, pocket, drawer, resize, sessions)
    }
}

@Composable
internal fun CompanionControls(model: PocketViewModel, pocket: PocketState, returnToStage: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val enabled = model.foreground && !model.busy
    fun perform(action: String) {
        if (model.action(action)) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            returnToStage()
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(pocket.name, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        StatusPill(if (pocket.sleeping) "休息中" else "正在陪伴")
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CareActionCard(PocketIcons.Feed, "喂食", enabled, Modifier.weight(1f)) { perform("feed") }
        CareActionCard(PocketIcons.Play, "玩耍", enabled, Modifier.weight(1f)) { perform("play") }
        CareActionCard(
            icon = if (pocket.sleeping) PocketIcons.Wake else PocketIcons.Sleep,
            label = if (pocket.sleeping) "唤醒" else "休息",
            enabled = enabled,
            highlighted = pocket.sleeping,
            modifier = Modifier.weight(1f),
        ) { perform("rest") }
    }
    GroupedSurface { MeterSwitch(model) }
}

@Composable
internal fun OverlayLifecycle(model: PocketViewModel) {
    val context = LocalContext.current
    LaunchedEffect(model.foreground, model.overlayEnabled, model.currentCharacter?.key) {
        val service = Intent(context, CompanionOverlay::class.java)
        if (!model.overlayEnabled) {
            if (model.floating) context.stopService(service)
        } else if (model.foreground) {
            if (!Settings.canDrawOverlays(context)) {
                model.enableOverlay(false)
            } else if (model.currentCharacter != null && !model.floating) {
                try {
                    context.startForegroundService(service)
                } catch (failure: RuntimeException) {
                    model.enableOverlay(false)
                    model.overlayError("悬浮窗启动失败：${failure.localizedMessage}")
                }
            }
        }
    }
}

@Composable
internal fun OverlaySwitch(model: PocketViewModel) {
    val context = LocalContext.current
    var request by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Settings.canDrawOverlays(context)) model.enableOverlay(true)
        else model.overlayError("开启悬浮窗需要允许在其他应用上层显示")
    }
    SwitchRow(
        title = "悬浮窗陪伴",
        subtitle = "切到其他应用时继续陪伴",
        checked = model.overlayEnabled,
        icon = PocketIcons.Floating,
        tip = "需授予「在其他应用上层显示」权限；支持拖动、双指缩放与长按打开菜单",
    ) { enabled ->
        if (enabled && !Settings.canDrawOverlays(context)) request = true else model.enableOverlay(enabled)
    }
    if (model.overlayHidden) {
        TextButton(
            onClick = { model.setHidden(false) },
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        ) {
            Icon(PocketIcons.Visibility, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("恢复显示悬浮角色")
        }
    }
    if (request) {
        AlertDialog(
            onDismissRequest = { request = false },
            icon = { Icon(PocketIcons.Floating, contentDescription = null) },
            title = { Text("开启悬浮陪伴？") },
            text = {
                Text("允许在其他应用上层显示后，切到桌面或其他应用时：\n• 轻触互动，单指拖动，双指缩放\n• 推向侧边探头，拖到底部继续下推可坐下\n• 长按打开快捷菜单，可对话、换装、锁定或隐藏")
            },
            confirmButton = {
                Button(onClick = {
                    request = false
                    try {
                        permission.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                    } catch (_: RuntimeException) {
                        model.overlayError("请在系统设置中为 Desket Pocket 开启悬浮窗权限")
                    }
                }) { Text("前往设置") }
            },
            dismissButton = {
                TextButton(onClick = { request = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun CareActionCard(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val container = when {
        !enabled -> MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.5f)
        highlighted -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.78f)
    }
    val content = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        highlighted -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onSecondaryContainer
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 68.dp),
        shape = MaterialTheme.shapes.medium,
        color = container,
        contentColor = content,
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun LiveCharacter(model: PocketViewModel, modifier: Modifier, interactive: Boolean = false, limitScale: Boolean = false) {
    val visible = model.foreground
    AndroidView(factory = { CharacterView(it) }, modifier = modifier, update = { it.bind(model, interactive && visible, limitScale) })
}

@Composable
internal fun MeterSwitch(model: PocketViewModel) {
    SwitchRow(
        title = "显示状态条",
        subtitle = "显示饱腹、精力与洁净状态",
        checked = model.showMeters,
        icon = PocketIcons.Tune,
        onCheckedChange = model::displayMeters,
    )
}

@Composable
internal fun CompanionMetersRow(pocket: PocketState, modifier: Modifier = Modifier) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Meter("饱腹", pocket.hunger, Modifier.weight(1f))
        Meter("精力", pocket.energy, Modifier.weight(1f))
        Meter("洁净", pocket.cleanliness, Modifier.weight(1f))
    }
}

@Composable
private fun Meter(name: String, value: Int, modifier: Modifier) {
    val progress by animateFloatAsState(
        targetValue = value.coerceIn(0, 100) / 100f,
        animationSpec = tween(durationMillis = PocketMotion.Medium1, easing = PocketMotion.Emphasized),
        label = "meter-$name",
    )
    val indicatorColor = if (value < 25) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("$value", style = MaterialTheme.typography.labelMedium, color = indicatorColor)
        }
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape),
            color = indicatorColor,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            strokeCap = StrokeCap.Round,
        )
    }
}
