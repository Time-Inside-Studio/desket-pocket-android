package app.desket.pocket

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import kotlin.math.roundToInt

internal enum class GuideTask(val id: String, val label: String) {
    Home("home", "首页引导"),
    Companion("companion", "陪伴页引导"),
    Story("story", "互动与剧情引导"),
    Settings("settings", "设置页引导"),
}

internal data class GuideStep(
    val targetId: String,
    val title: String,
    val body: String,
)

@Stable
internal class GuideController(context: Context) {
    private val prefs = context.getSharedPreferences("pocket-guide", Context.MODE_PRIVATE)
    var skipped by mutableStateOf(prefs.getBoolean("skipped", false))
        private set
    var dismissed by mutableStateOf(prefs.getStringSet("dismissed", emptySet()).orEmpty().toSet())
        private set

    var activeTask by mutableStateOf<GuideTask?>(null)
        private set
    var activeSteps by mutableStateOf<List<GuideStep>>(emptyList())
        private set
    var stepIndex by mutableIntStateOf(0)
        private set

    val targets = mutableStateMapOf<String, Rect>()

    fun isEligible(task: GuideTask): Boolean = !skipped && task.id !in dismissed

    fun registerTarget(id: String, rect: Rect) {
        if (rect.width > 0f && rect.height > 0f) {
            targets[id] = rect
        }
    }

    fun unregisterTarget(id: String) {
        targets.remove(id)
    }

    fun startIfEligible(task: GuideTask, steps: List<GuideStep>) {
        if (steps.isEmpty() || !isEligible(task)) return
        if (activeTask != null && activeTask != task) return
        if (activeTask == task) return
        activeTask = task
        activeSteps = steps
        stepIndex = 0
    }

    fun cancelIfTask(task: GuideTask) {
        if (activeTask == task) {
            activeTask = null
            activeSteps = emptyList()
            stepIndex = 0
        }
    }

    fun next() {
        val task = activeTask ?: return
        if (stepIndex + 1 < activeSteps.size) {
            stepIndex++
        } else {
            dismissTask(task)
        }
    }

    fun previous() {
        if (stepIndex > 0) stepIndex--
    }

    fun dismissCurrent() {
        activeTask?.let(::dismissTask)
    }

    private fun dismissTask(task: GuideTask) {
        val next = dismissed + task.id
        dismissed = next
        prefs.edit { putStringSet("dismissed", next) }
        activeTask = null
        activeSteps = emptyList()
        stepIndex = 0
    }

    fun skipAll() {
        skipped = true
        prefs.edit { putBoolean("skipped", true) }
        activeTask = null
        activeSteps = emptyList()
        stepIndex = 0
    }

    fun replayAll() {
        skipped = false
        dismissed = emptySet()
        prefs.edit {
            putBoolean("skipped", false)
            putStringSet("dismissed", emptySet())
        }
        activeTask = null
        activeSteps = emptyList()
        stepIndex = 0
    }

    fun setTaskVisible(task: GuideTask, visible: Boolean) {
        if (visible) {
            val base = if (skipped) GuideTask.entries.map { it.id }.toSet() else dismissed
            val next = base - task.id
            skipped = false
            dismissed = next
            prefs.edit {
                putBoolean("skipped", false)
                putStringSet("dismissed", next)
            }
        } else {
            val next = dismissed + task.id
            dismissed = next
            prefs.edit { putStringSet("dismissed", next) }
            cancelIfTask(task)
        }
    }
}

internal val LocalGuideController = compositionLocalOf<GuideController?> { null }

internal fun Modifier.guideTarget(id: String): Modifier = composed {
    val controller = LocalGuideController.current ?: return@composed this
    DisposableEffect(controller, id) {
        onDispose { controller.unregisterTarget(id) }
    }
    onGloballyPositioned { coords ->
        val bounds = coords.boundsInRoot()
        if (bounds.width > 0f && bounds.height > 0f) {
            controller.registerTarget(id, bounds)
        }
    }
}

@Composable
internal fun GuideHost(
    suppressed: Boolean,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val controller = remember(context) { GuideController(context.applicationContext) }
    CompositionLocalProvider(LocalGuideController provides controller) {
        Box(Modifier.fillMaxSize()) {
            content()
            val currentStep = controller.activeSteps.getOrNull(controller.stepIndex)
            val anchor = currentStep?.let { controller.targets[it.targetId] }
            val visible = !suppressed && controller.activeTask != null && currentStep != null && anchor != null
            if (visible) {
                BackHandler(onBack = controller::dismissCurrent)
            }
            AnimatedVisibility(
                visible = visible,
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(140)),
            ) {
                if (currentStep != null && anchor != null) {
                    GuideSpotlightOverlay(
                        step = currentStep,
                        index = controller.stepIndex,
                        total = controller.activeSteps.size,
                        anchor = anchor,
                        onPrevious = controller::previous,
                        onNext = controller::next,
                        onDismiss = controller::dismissCurrent,
                        onSkipAll = controller::skipAll,
                    )
                }
            }
        }
    }
}

@Composable
private fun GuideSpotlightOverlay(
    step: GuideStep,
    index: Int,
    total: Int,
    anchor: Rect,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onDismiss: () -> Unit,
    onSkipAll: () -> Unit,
) {
    val density = LocalDensity.current
    val primary = MaterialTheme.colorScheme.primary
    val surfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val outlineColor = MaterialTheme.colorScheme.outlineVariant

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
    ) {
        val rootWidthPx = with(density) { maxWidth.toPx() }
        val rootHeightPx = with(density) { maxHeight.toPx() }
        val padPx = with(density) { 6.dp.toPx() }
        val radiusPx = with(density) { 16.dp.toPx() }
        val ringStrokePx = with(density) { 2.dp.toPx() }
        val haloStrokePx = with(density) { 4.dp.toPx() }

        val holeLeft = (anchor.left - padPx).coerceAtLeast(4f)
        val holeTop = (anchor.top - padPx).coerceAtLeast(4f)
        val holeRight = (anchor.right + padPx).coerceAtMost(rootWidthPx - 4f)
        val holeBottom = (anchor.bottom + padPx).coerceAtMost(rootHeightPx - 4f)
        val holeWidth = (holeRight - holeLeft).coerceAtLeast(1f)
        val holeHeight = (holeBottom - holeTop).coerceAtLeast(1f)

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
        ) {
            drawRect(Color(0xA3030712))
            drawRoundRect(
                color = Color.Transparent,
                topLeft = Offset(holeLeft, holeTop),
                size = Size(holeWidth, holeHeight),
                cornerRadius = CornerRadius(radiusPx, radiusPx),
                blendMode = BlendMode.Clear,
            )
            drawRoundRect(
                color = primary.copy(alpha = 0.72f),
                topLeft = Offset(holeLeft - haloStrokePx / 2f, holeTop - haloStrokePx / 2f),
                size = Size(holeWidth + haloStrokePx, holeHeight + haloStrokePx),
                cornerRadius = CornerRadius(radiusPx + haloStrokePx / 2f, radiusPx + haloStrokePx / 2f),
                style = Stroke(width = haloStrokePx),
            )
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(holeLeft, holeTop),
                size = Size(holeWidth, holeHeight),
                cornerRadius = CornerRadius(radiusPx, radiusPx),
                style = Stroke(width = ringStrokePx),
            )
        }

        val spaceBelow = rootHeightPx - holeBottom
        val spaceAbove = holeTop
        val placeBelow = spaceBelow >= spaceAbove || spaceBelow >= with(density) { 220.dp.toPx() }
        val marginPx = with(density) { 16.dp.toPx() }
        val gapPx = with(density) { 14.dp.toPx() }
        val maxCardWidthDp = (maxWidth - 32.dp).coerceAtMost(360.dp)
        val cardWidthPx = with(density) { maxCardWidthDp.toPx() }
        val targetCenterX = (holeLeft + holeRight) / 2f
        val cardLeftPx = (targetCenterX - cardWidthPx / 2f).coerceIn(marginPx, (rootWidthPx - cardWidthPx - marginPx).coerceAtLeast(marginPx))
        val arrowOffsetPx = (targetCenterX - cardLeftPx).coerceIn(with(density) { 24.dp.toPx() }, (cardWidthPx - with(density) { 24.dp.toPx() }).coerceAtLeast(with(density) { 24.dp.toPx() }))

        val cardModifier = if (placeBelow) {
            Modifier
                .align(Alignment.TopStart)
                .offset { IntOffset(cardLeftPx.roundToInt(), (holeBottom + gapPx).roundToInt().coerceAtMost((rootHeightPx * 0.65f).roundToInt())) }
                .navigationBarsPadding()
        } else {
            Modifier
                .align(Alignment.BottomStart)
                .offset { IntOffset(cardLeftPx.roundToInt(), -((rootHeightPx - holeTop + gapPx).roundToInt().coerceAtMost((rootHeightPx * 0.65f).roundToInt()))) }
                .statusBarsPadding()
        }

        Column(
            modifier = cardModifier
                .widthIn(max = maxCardWidthDp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
        ) {
            if (placeBelow) {
                GuideArrow(
                    pointingUp = true,
                    arrowCenterX = arrowOffsetPx,
                    fill = surfaceColor,
                    border = outlineColor,
                )
            }
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = surfaceColor,
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(1.dp, outlineColor.copy(alpha = 0.65f)),
                tonalElevation = 6.dp,
                shadowElevation = 10.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .padding(start = 16.dp, top = 12.dp, end = 10.dp, bottom = 12.dp)
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StatusPill(
                            text = "${index + 1} / $total",
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text(
                            text = step.title,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TooltipIconButton(
                            tooltip = "关闭这条提示",
                            onClick = onDismiss,
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "关闭这条提示", modifier = Modifier.size(18.dp))
                        }
                    }

                    Text(
                        text = step.body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 6.dp),
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        if (index > 0) {
                            TextButton(onClick = onPrevious) { Text("上一步") }
                        } else {
                            TextButton(onClick = onSkipAll) { Text("跳过引导") }
                        }
                        Button(
                            onClick = onNext,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            Text(if (index + 1 < total) "下一步" else "完成引导")
                        }
                    }
                }
            }
            if (!placeBelow) {
                GuideArrow(
                    pointingUp = false,
                    arrowCenterX = arrowOffsetPx,
                    fill = surfaceColor,
                    border = outlineColor,
                )
            }
        }
    }
}

@Composable
private fun GuideArrow(
    pointingUp: Boolean,
    arrowCenterX: Float,
    fill: Color,
    border: Color,
) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .size(width = 1.dp, height = 8.dp),
    ) {
        val half = 8.dp.toPx()
        val tipY = if (pointingUp) 0f else size.height
        val baseY = if (pointingUp) size.height else 0f
        val path = Path().apply {
            moveTo(arrowCenterX, tipY)
            lineTo(arrowCenterX - half, baseY)
            lineTo(arrowCenterX + half, baseY)
            close()
        }
        drawPath(path, color = fill)
        drawLine(border.copy(alpha = 0.65f), Offset(arrowCenterX, tipY), Offset(arrowCenterX - half, baseY), strokeWidth = 1.dp.toPx())
        drawLine(border.copy(alpha = 0.65f), Offset(arrowCenterX, tipY), Offset(arrowCenterX + half, baseY), strokeWidth = 1.dp.toPx())
    }
}

@Composable
internal fun GuideHelpRow(
    onReplay: () -> Unit,
) {
    val controller = LocalGuideController.current ?: return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("操作引导", style = MaterialTheme.typography.titleSmall)
            Text(
                text = "重新查看首页、陪伴画布、故事进度与设置引导，保留已安装资源与记录",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!controller.skipped) {
                TextButton(onClick = controller::skipAll) {
                    Text("跳过全部引导")
                }
            }
            Button(
                onClick = {
                    controller.replayAll()
                    onReplay()
                },
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text("重新查看操作引导")
            }
        }
    }
}
