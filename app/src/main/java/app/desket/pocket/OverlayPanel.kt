package app.desket.pocket

import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

internal class OverlayPanel(context: Context) : FrameLayout(context) {
    private lateinit var dismiss: () -> Unit

    fun bind(
        owner: SavedStateRegistryOwner,
        onDismiss: () -> Unit,
        anchorAbove: Boolean = false,
        palette: () -> ConversationPalette?,
        maxHeightDp: Int? = null,
        content: @Composable () -> Unit,
    ) {
        dismiss = onDismiss
        setViewTreeLifecycleOwner(owner)
        setViewTreeSavedStateRegistryOwner(owner)
        addView(ComposeView(context).apply {
            setContent {
                PocketTheme(palette()) {
                    val visibleState = remember { MutableTransitionState(false).apply { targetState = true } }
                    Box(Modifier.padding(4.dp)) {
                        AnimatedVisibility(
                            visibleState = visibleState,
                            enter = fadeIn(
                                animationSpec = tween(
                                    durationMillis = PocketMotion.Short4,
                                    easing = PocketMotion.EmphasizedDecelerate,
                                )
                            ) + scaleIn(
                                initialScale = 0.90f,
                                transformOrigin = TransformOrigin(0.5f, if (anchorAbove) 1f else 0f),
                                animationSpec = tween(
                                    durationMillis = PocketMotion.Medium1,
                                    easing = PocketMotion.EmphasizedDecelerate,
                                ),
                            ),
                        ) {
                            Surface(
                                modifier = if (maxHeightDp != null) Modifier.heightIn(max = maxHeightDp.dp) else Modifier,
                                shape = when {
                                    maxHeightDp == null -> RoundedCornerShape(24.dp)
                                    anchorAbove -> RoundedCornerShape(22.dp, 22.dp, 22.dp, 6.dp)
                                    else -> RoundedCornerShape(6.dp, 22.dp, 22.dp, 22.dp)
                                },
                                color = if (maxHeightDp == null) MaterialTheme.colorScheme.surfaceContainerHigh
                                    else MaterialTheme.colorScheme.surfaceContainerLow,
                                tonalElevation = 6.dp,
                                shadowElevation = 8.dp,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.let { it.copy(alpha = it.alpha * 0.5f) }),
                                content = content,
                            )
                        }
                    }
                }
            }
        }, LayoutParams(-1, -2))
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_OUTSIDE) return super.dispatchTouchEvent(event)
        dismiss()
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_UP) dismiss()
        return true
    }
}

internal enum class Shortcut { Feed, Rest, Chat, Wardrobe, Hide, Lock, Reset, Close, OpenApp }

@Composable
internal fun OverlayMenu(
    model: PocketViewModel,
    locked: Boolean,
    onDismiss: () -> Unit,
    select: (Shortcut) -> Unit,
) {
    val state = model.state
    val sleeping = state?.sleeping == true
    val interactiveEnabled = !model.busy
    val haptic = LocalHapticFeedback.current

    fun trigger(action: Shortcut) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        select(action)
    }

    Column(
        modifier = Modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Compact Companion Header Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = state?.name.orEmpty().ifBlank { "Desket Pocket" },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                StatusPill(
                    text = if (sleeping) "休息中" else "陪伴中",
                    containerColor = if (sleeping) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.primaryContainer,
                    contentColor = if (sleeping) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                )
                if (locked) {
                    Icon(
                        PocketIcons.Lock,
                        contentDescription = "已锁定",
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Surface(
                onClick = { trigger(Shortcut.OpenApp) },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(PocketIcons.OpenApp, contentDescription = "打开应用", modifier = Modifier.size(13.dp))
                    Text("应用", style = MaterialTheme.typography.labelSmall)
                }
            }
            TooltipIconButton(
                tooltip = "收起菜单",
                onClick = onDismiss,
                modifier = Modifier.size(32.dp),
            ) {
                Icon(Icons.Default.Close, contentDescription = "收起菜单", modifier = Modifier.size(18.dp))
            }
        }

        // Compact Status Meters (honors user's showMeters preference)
        if (model.showMeters && state != null) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OverlayMiniMeter("饱腹", state.hunger, Modifier.weight(1f))
                    OverlayMiniMeter("精力", state.energy, Modifier.weight(1f))
                    OverlayMiniMeter("洁净", state.cleanliness, Modifier.weight(1f))
                }
            }
        }

        // Compact 2x2 Companion Action Grid (all >= 48dp touch height)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = { trigger(Shortcut.Chat) },
                enabled = interactiveEnabled,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
            ) {
                Icon(PocketIcons.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("对话", style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
            FilledTonalButton(
                onClick = { trigger(Shortcut.Wardrobe) },
                enabled = interactiveEnabled,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
            ) {
                Icon(PocketIcons.Wardrobe, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("衣柜", style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(
                onClick = { trigger(Shortcut.Feed) },
                enabled = interactiveEnabled,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
            ) {
                Icon(PocketIcons.Feed, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("喂食", style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
            FilledTonalButton(
                onClick = { trigger(Shortcut.Rest) },
                enabled = interactiveEnabled,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
                shape = RoundedCornerShape(16.dp),
                colors = if (sleeping) ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                ) else ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
            ) {
                Icon(if (sleeping) PocketIcons.Wake else PocketIcons.Sleep, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (sleeping) "唤醒" else "休息", style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

        // Compact 1x4 Window Utility Controls (all >= 48dp touch height)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OverlayUtilityTile(
                icon = if (locked) PocketIcons.Unlock else PocketIcons.Lock,
                label = if (locked) "解锁" else "锁定",
                enabled = true,
                active = locked,
                modifier = Modifier.weight(1f),
                onClick = { trigger(Shortcut.Lock) },
            )
            OverlayUtilityTile(
                icon = PocketIcons.Reset,
                label = "复原",
                enabled = !locked,
                modifier = Modifier.weight(1f),
                onClick = { trigger(Shortcut.Reset) },
            )
            OverlayUtilityTile(
                icon = PocketIcons.Hide,
                label = "隐藏",
                enabled = true,
                modifier = Modifier.weight(1f),
                onClick = { trigger(Shortcut.Hide) },
            )
            OverlayUtilityTile(
                icon = PocketIcons.Power,
                label = "关闭",
                enabled = true,
                destructive = true,
                modifier = Modifier.weight(1f),
                onClick = { trigger(Shortcut.Close) },
            )
        }
    }
}

@Composable
private fun OverlayMiniMeter(label: String, value: Int, modifier: Modifier = Modifier) {
    val fraction = value.coerceIn(0, 100) / 100f
    val indicatorColor = if (value < 25) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("$value", style = MaterialTheme.typography.labelSmall, color = indicatorColor)
        }
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(CircleShape),
            color = indicatorColor,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            strokeCap = StrokeCap.Round,
        )
    }
}

@Composable
private fun OverlayUtilityTile(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val container = when {
        !enabled -> Color.Transparent
        destructive -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
        active -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val content = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.34f)
        destructive -> MaterialTheme.colorScheme.error
        active -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(14.dp),
        color = container,
        contentColor = content,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

@Composable
internal fun OverlayComposer(model: PocketViewModel, dismiss: () -> Unit) {
    var draft by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val name = model.state?.name.orEmpty().ifBlank { "伙伴" }
    val send = { if (model.send(ChatDraft(draft), fromOverlay = true)) dismiss() }

    Column(
        modifier = Modifier.animateContentSize().padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(
                    PocketIcons.Chat,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "和 $name 对话",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TooltipIconButton(tooltip = "取消", onClick = dismiss, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.Close, contentDescription = "取消", modifier = Modifier.size(18.dp))
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { if (it.length <= 1000) draft = it },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focus),
                placeholder = { Text("说点什么…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                maxLines = 3,
                shape = RoundedCornerShape(18.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
            )
            TooltipIconButton(
                tooltip = "发送",
                onClick = send,
                enabled = !model.busy && draft.isNotBlank(),
                style = TooltipIconStyle.Filled,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送", modifier = Modifier.size(20.dp))
            }
        }
    }
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) {
        if (focused) {
            focus.requestFocus()
            keyboard?.show()
        }
    }
}

@Composable
internal fun OverlayReply(
    name: String,
    message: String,
    compact: Boolean,
    onReply: () -> Unit,
    onDismiss: () -> Unit,
) {
    var expanded by remember { mutableStateOf(!compact) }
    var overflow by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { if (!expanded && overflow) expanded = true else onDismiss() }
            .animateContentSize()
            .padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val primary = MaterialTheme.colorScheme.primary
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(color = primary, fontWeight = FontWeight.SemiBold)) {
                    append(name.ifBlank { "伙伴" })
                    append("：")
                }
                append(if (expanded) message else message.replace('\n', ' '))
            },
            modifier = Modifier.weight(1f).padding(vertical = 8.dp).heightIn(max = 144.dp).verticalScroll(rememberScrollState()),
            maxLines = if (expanded) Int.MAX_VALUE else 1,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { overflow = it.hasVisualOverflow || it.isLineEllipsized(0) },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        TooltipIconButton(tooltip = "回复", onClick = onReply) {
            Icon(PocketIcons.Chat, contentDescription = "回复", tint = primary, modifier = Modifier.size(20.dp))
        }
    }
}
