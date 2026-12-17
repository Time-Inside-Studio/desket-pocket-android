package com.time_inside.desket_pocket

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay

@Composable
internal fun PocketScreen(model: PocketViewModel) {
    PocketTheme { PocketWorkspace(model) }
}

@Composable
internal fun ChatPage(model: PocketViewModel, pocket: PocketState, onSessions: () -> Unit) {
    var draft by rememberSaveable { mutableStateOf("") }
    val history = rememberLazyListState()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val enabled = model.foreground && !model.busy
    val send = { if (draft.isNotBlank() && model.send(draft)) draft = "" }
    val older = pocket.details.optJSONArray("historyPage")
    val rows = if (older == null) pocket.messages else List(older.length()) { index ->
        val row = older.getJSONObject(index)
        ChatLine(row.getString("id"), row.getString("role") == "user", row.getString("text"))
    }
    var offset by rememberSaveable(pocket.details.optJSONObject("session")?.optString("id")) { mutableStateOf(0) }
    val total = pocket.details.optInt("historyTotal", pocket.details.optJSONObject("session")?.optInt("messageCount") ?: 0)
    val hasEarlier = rows.size + (if (older == null) 0 else offset) < total
    val hasNewer = older != null && offset > 0

    // Interactive chat sheet height fraction: 0f = full character interaction, 0.50f = split companion chat, 0.88f = reading mode
    var targetFraction by rememberSaveable { mutableFloatStateOf(0.50f) }
    var dragFraction by remember { mutableFloatStateOf(0.50f) }
    var isDragging by remember { mutableStateOf(false) }
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = PocketMotion.Medium1, easing = PocketMotion.Emphasized),
        label = "chat-sheet-fraction",
    )
    val sheetFraction = if (isDragging) dragFraction else animatedFraction

    // Live reaction bubble when touching the character while chat drawer is collapsed
    var showTouchReply by remember { mutableStateOf(false) }
    val reply = pocket.details.optString("replyId")
    LaunchedEffect(reply) {
        showTouchReply = reply.isNotEmpty() && pocket.status.isNotBlank()
        if (showTouchReply) {
            delay((2000L + pocket.status.length * 220L).coerceIn(4200L, 12000L))
            showTouchReply = false
        }
    }

    LaunchedEffect(rows.lastOrNull()?.id, model.busy, targetFraction > 0.15f) {
        if (rows.isNotEmpty() && targetFraction > 0.15f) {
            val target = (rows.size - 1 + if (model.busy) 1 else 0).coerceAtLeast(0)
            history.animateScrollToItem(target)
        }
    }

    val stageGlow = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.24f)
    val stageBg = MaterialTheme.colorScheme.surface

    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Brush.radialGradient(colors = listOf(stageGlow, stageBg), radius = 860f)),
        ) {
            val handleHeight = 48.dp
            val expandableHeight = (maxHeight - handleHeight).coerceAtLeast(1.dp)
            val expandablePx = with(density) { expandableHeight.toPx() }.coerceAtLeast(1f)
            val sheetHeight = handleHeight + expandableHeight * sheetFraction.coerceIn(0f, 0.92f)
            val collapsed = sheetFraction < 0.12f

            // Background Live Interactive Character Stage
            LiveCharacter(
                model = model,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 8.dp, bottom = handleHeight + 6.dp),
                interactive = true,
            )

            // Floating speech bubble when user interacts with the character in collapsed mode
            androidx.compose.animation.AnimatedVisibility(
                visible = collapsed && showTouchReply && pocket.status.isNotBlank(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp)
                    .padding(bottom = handleHeight + 12.dp),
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
                        text = pocket.status,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .heightIn(max = 120.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 11.dp),
                    )
                }
            }

            // Draggable & Toggleable Translucent Chat Sheet
            val sheetAlpha = (0.82f + sheetFraction * 0.14f).coerceIn(0.82f, 0.96f)
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(sheetHeight),
                shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = sheetAlpha),
                tonalElevation = 3.dp,
                shadowElevation = 6.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            ) {
                Column(Modifier.fillMaxSize()) {
                    // Drag Handle + Interactive Mode Buttons Bar
                    val draggableState = rememberDraggableState { delta ->
                        dragFraction = (dragFraction - delta / expandablePx).coerceIn(0f, 0.90f)
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(handleHeight)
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
                                        velocity < -900f -> if (dragFraction < 0.45f) 0.50f else 0.88f
                                        velocity > 900f -> if (dragFraction > 0.55f) 0.50f else 0f
                                        dragFraction < 0.22f -> 0f
                                        dragFraction < 0.70f -> 0.50f
                                        else -> 0.88f
                                    }
                                    if (next != targetFraction) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    targetFraction = next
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
                            Text(
                                text = when {
                                    collapsed -> "轻触上方立绘互动"
                                    sheetFraction > 0.72f -> "阅读模式 · 下拉互动"
                                    else -> "轻触上方互动"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (!collapsed) {
                                    Surface(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            targetFraction = if (targetFraction > 0.72f) 0.50f else 0.88f
                                        },
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    ) {
                                        Text(
                                            text = if (targetFraction > 0.72f) "半屏" else "全屏",
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        )
                                    }
                                }
                                Surface(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        targetFraction = if (collapsed) 0.50f else 0f
                                    },
                                    shape = CircleShape,
                                    color = if (collapsed) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = if (collapsed) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                                ) {
                                    Text(
                                        text = if (collapsed) "展开对话" else "互动模式",
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                    )
                                }
                            }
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
                            AnimatedVisibility(visible = hasEarlier || hasNewer) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (hasEarlier) {
                                        FilledTonalButton(
                                            enabled = enabled,
                                            onClick = {
                                                if (older == null) offset = 0
                                                offset += rows.size
                                                model.command("session.history", json("offset" to offset))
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
                                                offset = (offset - 24).coerceAtLeast(0)
                                                model.command("session.history", json("offset" to offset))
                                            },
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                            modifier = Modifier.heightIn(min = 34.dp),
                                        ) {
                                            Text("查看较新消息", style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                            }

                            if (rows.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .padding(horizontal = 24.dp, vertical = 12.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = "和 ${pocket.name} 聊聊吧",
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                        Text(
                                            text = "可以直接轻触上方立绘互动，或在下方输入消息。",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        FilledTonalButton(onClick = onSessions) {
                                            Icon(PocketIcons.Sessions, null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("管理会话")
                                        }
                                    }
                                }
                            } else {
                                LazyColumn(
                                    state = history,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth(),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    items(rows, key = { it.id }) { line ->
                                        val bubbleShape = if (line.fromUser) {
                                            RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
                                        } else {
                                            RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 20.dp)
                                        }
                                        Box(
                                            modifier = Modifier.fillMaxWidth(),
                                            contentAlignment = if (line.fromUser) Alignment.CenterEnd else Alignment.CenterStart,
                                        ) {
                                            Surface(
                                                modifier = Modifier.widthIn(max = 312.dp),
                                                shape = bubbleShape,
                                                color = if (line.fromUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                                                contentColor = if (line.fromUser) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                            ) {
                                                Text(
                                                    text = line.text,
                                                    modifier = Modifier.padding(horizontal = 15.dp, vertical = 10.dp),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                )
                                            }
                                        }
                                    }
                                    if (model.busy) {
                                        item(key = "typing") {
                                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                                                Surface(
                                                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 20.dp),
                                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                                ) {
                                                    Text(
                                                        text = "${pocket.name} 正在回应…",
                                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                                        style = MaterialTheme.typography.bodySmall,
                                                    )
                                                }
                                            }
                                        }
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
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= 1000) draft = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("和 ${pocket.name} 说句话…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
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
                FilledIconButton(
                    onClick = send,
                    enabled = enabled && draft.isNotBlank(),
                    modifier = Modifier.size(50.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送", modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CompanionScene(
    model: PocketViewModel,
    pocket: PocketState,
    back: () -> Unit,
    chat: () -> Unit,
    wardrobe: () -> Unit,
    menuDestinations: @Composable (dismiss: () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val enabled = model.foreground && !model.busy
    var menu by rememberSaveable { mutableStateOf(false) }
    var request by rememberSaveable { mutableStateOf(false) }
    var showReply by remember { mutableStateOf(false) }
    val reply = pocket.details.optString("replyId")

    LaunchedEffect(reply) {
        showReply = reply.isNotEmpty() && pocket.status.isNotBlank()
        if (showReply) {
            delay((2000L + pocket.status.length * 220L).coerceIn(4200L, 15000L))
            showReply = false
        }
    }

    fun startOverlay() {
        try {
            context.startForegroundService(Intent(context, CompanionOverlay::class.java))
        } catch (failure: RuntimeException) {
            model.overlayError("悬浮窗启动失败：${failure.localizedMessage}")
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Settings.canDrawOverlays(context)) startOverlay()
        else model.overlayError("开启悬浮窗需要允许在其他应用上层显示。")
    }

    val topPadding by animateDpAsState(
        targetValue = if (model.showMeters) 136.dp else 68.dp,
        animationSpec = tween(durationMillis = PocketMotion.Medium1, easing = PocketMotion.Emphasized),
        label = "stage-top-padding",
    )

    val stageGlow = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
    val stageBg = MaterialTheme.colorScheme.surface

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
        // Live Character Stage
        LiveCharacter(
            model = model,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topPadding, bottom = 88.dp),
            interactive = true,
        )

        // Floating Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FilledTonalIconButton(onClick = back) {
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
            FilledTonalIconButton(onClick = { menu = true }) {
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

        // Bottom Speech Bubble + Thumb-Zone Floating Action Dock
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AnimatedVisibility(
                visible = showReply,
                enter = fadeIn(tween(PocketMotion.Medium1, easing = PocketMotion.EmphasizedDecelerate)) +
                    slideInVertically(tween(PocketMotion.Medium1, easing = PocketMotion.EmphasizedDecelerate)) { it / 3 } +
                    scaleIn(initialScale = 0.94f, animationSpec = tween(PocketMotion.Medium1, easing = PocketMotion.EmphasizedDecelerate)),
                exit = fadeOut(tween(PocketMotion.Short3, easing = PocketMotion.EmphasizedAccelerate)) +
                    slideOutVertically(tween(PocketMotion.Short3, easing = PocketMotion.EmphasizedAccelerate)) { it / 4 } +
                    scaleOut(targetScale = 0.95f, animationSpec = tween(PocketMotion.Short3, easing = PocketMotion.EmphasizedAccelerate)),
            ) {
                Surface(
                    onClick = { showReply = false },
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    tonalElevation = 4.dp,
                    shadowElevation = 4.dp,
                    modifier = Modifier.widthIn(max = 420.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = pocket.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "轻触收起",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.65f),
                            )
                        }
                        Text(
                            text = pocket.status,
                            modifier = Modifier
                                .heightIn(max = 132.dp)
                                .verticalScroll(rememberScrollState()),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }

            if (model.overlayHidden) {
                Surface(
                    onClick = { model.setHidden(false) },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    tonalElevation = 2.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(PocketIcons.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("恢复悬浮角色", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            // Floating Pill Action Dock
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 4.dp,
                shadowElevation = 4.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = chat,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                        modifier = Modifier.heightIn(min = 44.dp),
                    ) {
                        Icon(PocketIcons.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("对话")
                    }
                    FilledTonalButton(
                        onClick = wardrobe,
                        enabled = enabled,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        modifier = Modifier.heightIn(min = 44.dp),
                    ) {
                        Icon(PocketIcons.Wardrobe, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("衣柜")
                    }
                    FilledTonalButton(
                        onClick = {
                            if (model.floating) context.stopService(Intent(context, CompanionOverlay::class.java))
                            else if (Settings.canDrawOverlays(context)) startOverlay()
                            else request = true
                        },
                        enabled = enabled,
                        shape = CircleShape,
                        colors = if (model.floating) ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ) else ButtonDefaults.filledTonalButtonColors(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        modifier = Modifier.heightIn(min = 44.dp),
                    ) {
                        Icon(PocketIcons.Floating, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (model.floating) "关闭悬浮" else "悬浮窗")
                    }
                }
            }
        }
    }

    // Companion Menu Bottom Sheet
    if (menu) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { menu = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(pocket.name, style = MaterialTheme.typography.titleLarge)
                    StatusPill(
                        text = if (pocket.sleeping) "休息中" else "正在陪伴",
                        containerColor = if (pocket.sleeping) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.primaryContainer,
                        contentColor = if (pocket.sleeping) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }

                // 3-Column Expressive Care Grid
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CareActionCard(
                        icon = PocketIcons.Feed,
                        label = "喂食",
                        enabled = enabled,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            menu = false
                            model.action("feed")
                        },
                    )
                    CareActionCard(
                        icon = PocketIcons.Play,
                        label = "玩耍",
                        enabled = enabled,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            menu = false
                            model.action("play")
                        },
                    )
                    CareActionCard(
                        icon = if (pocket.sleeping) PocketIcons.Wake else PocketIcons.Sleep,
                        label = if (pocket.sleeping) "唤醒" else "休息",
                        enabled = enabled,
                        highlighted = pocket.sleeping,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            menu = false
                            model.action("rest")
                        },
                    )
                }

                GroupedSurface {
                    MeterSwitch(model)
                }

                menuDestinations { menu = false }
            }
        }
    }

    if (request) {
        AlertDialog(
            onDismissRequest = { request = false },
            icon = { Icon(PocketIcons.Floating, contentDescription = null) },
            title = { Text("开启悬浮陪伴？") },
            text = {
                Text("允许在其他应用上层显示后，切到桌面或其他应用时：\n• 轻触角色互动，单指拖动，双指缩放\n• 长按角色打开快捷菜单，可对话、换装、锁定或隐藏")
            },
            confirmButton = {
                Button(onClick = {
                    request = false
                    try {
                        permission.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                    } catch (_: RuntimeException) {
                        model.overlayError("请在系统设置中为 Desket Pocket 开启悬浮窗权限。")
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
internal fun LiveCharacter(model: PocketViewModel, modifier: Modifier, interactive: Boolean = false) {
    val visible = model.foreground
    AndroidView(factory = { CharacterView(it) }, modifier = modifier, update = { it.bind(model, interactive && visible) })
}

@Composable
internal fun MeterSwitch(model: PocketViewModel) {
    SwitchRow(
        title = "显示状态条",
        subtitle = "在陪伴页、悬浮菜单与桌面小组件显示饱腹、精力与洁净",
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
