@file:OptIn(
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
)

package app.desket.pocket

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.cos
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun EditorField(
    label: String,
    value: String,
    update: (String) -> Unit,
    limit: Int,
    multiline: Boolean = false,
    secret: Boolean = false,
    placeholder: String = "",
    supporting: String = "",
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    var revealed by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= limit) update(it) },
        label = { Text(label) },
        placeholder = if (placeholder.isNotBlank()) ({ Text(placeholder) }) else null,
        supportingText = if (supporting.isNotBlank()) ({ Text(supporting) }) else null,
        trailingIcon = if (secret) {
            {
                val labelText = if (revealed) "隐藏密钥" else "显示密钥"
                TooltipIconButton(tooltip = labelText, onClick = { revealed = !revealed }) {
                    Icon(
                        imageVector = if (revealed) PocketIcons.Hide else PocketIcons.Visibility,
                        contentDescription = labelText,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        } else null,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        singleLine = !multiline,
        maxLines = if (multiline) 6 else 1,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        visualTransformation = if (secret && !revealed) PasswordVisualTransformation() else VisualTransformation.None,
    )
}

@Composable
private fun Toggle(label: String, value: Boolean, enabled: Boolean = true, tip: String? = null, tipRich: Boolean = false, update: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .clip(MaterialTheme.shapes.small)
            .toggleable(value = value, enabled = enabled, role = Role.Switch, onValueChange = update)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (tip.isNullOrBlank()) {
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        } else {
            Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f, fill = false))
                InfoTip(title = label, detail = tip, rich = tipRich)
            }
        }
        Switch(checked = value, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun DeleteDialog(label: String, selected: String?, dismiss: () -> Unit, confirm: (String) -> Unit) {
    if (selected == null) return
    AlertDialog(
        onDismissRequest = dismiss,
        icon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = { Text("删除$label？") },
        text = { Text("此操作会永久移除本机保存的该$label，无法撤销") },
        confirmButton = {
            TextButton(
                onClick = { confirm(selected) },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text("确认删除") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
    )
}

@Composable
internal fun SessionsPage(model: PocketViewModel, pocket: PocketState, onSelected: () -> Unit) {
    val enabled = model.foreground && !model.busy
    val active = pocket.details.optJSONObject("session")?.optString("id")
    val rows = pocket.details.rows("sessions").sortedWith(
        compareBy<JSONObject>(
            { it.optBoolean("archived") },
            { !it.optBoolean("pinned") },
            { -it.optLong("updatedAt", it.optLong("createdAt")) },
        ),
    )
    val zone = ZoneId.systemDefault()
    val today = java.time.LocalDate.now(zone)
    var createOpen by rememberSaveable { mutableStateOf(false) }
    var newTitle by rememberSaveable { mutableStateOf("") }
    var newTemporary by rememberSaveable { mutableStateOf(false) }
    var expandedId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameTitle by rememberSaveable { mutableStateOf("") }
    var renameSummary by rememberSaveable { mutableStateOf("") }
    var renameArchived by rememberSaveable { mutableStateOf(false) }
    var renamePolicy by rememberSaveable { mutableStateOf("timeline") }
    var renameMore by rememberSaveable { mutableStateOf(false) }
    var shareTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var delete by rememberSaveable { mutableStateOf<String?>(null) }
    val colors = MaterialTheme.colorScheme

    PageBody {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = {
                    newTitle = ""
                    newTemporary = false
                    createOpen = true
                },
                enabled = enabled,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("新建会话", maxLines = 1)
            }
            FilledTonalButton(
                onClick = {
                    if (model.command("session.create", json("title" to "", "memoryPolicy" to "isolated"))) {
                        onSelected()
                    }
                },
                enabled = enabled,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.memory_temporary), maxLines = 1)
            }
            InfoTip(
                title = stringResource(R.string.memory_temporary),
                detail = stringResource(R.string.memory_temporary_help),
            )
        }

        if (active != null) ChatFiles(model, pocket, active, enabled)

        val grouped = linkedMapOf<String, MutableList<JSONObject>>()
        for (session in rows) {
            val updated = Instant.ofEpochMilli(session.optLong("updatedAt", session.optLong("createdAt"))).atZone(zone)
            val date = updated.toLocalDate()
            val group = when {
                session.optBoolean("archived") -> "已归档"
                session.optBoolean("pinned") -> "置顶"
                date == today -> "今天"
                date == today.minusDays(1) -> "昨天"
                else -> "更早"
            }
            grouped.getOrPut(group) { mutableListOf() }.add(session)
        }

        for ((group, items) in grouped) {
            SectionLabel(group)
            GroupedSurface {
                items.forEachIndexed { index, session ->
                    if (index > 0) GroupedDivider()
                    val id = session.getString("id")
                    val title = session.getString("title")
                    val updated = Instant.ofEpochMilli(session.optLong("updatedAt", session.optLong("createdAt"))).atZone(zone)
                    val date = updated.toLocalDate()
                    val isCurrent = id == active
                    val isPinned = session.optBoolean("pinned")
                    val isArchived = session.optBoolean("archived")
                    val isIsolated = session.optString("memoryPolicy") == "isolated"
                    val actions = listOf(
                        SwipeActionItem(
                            label = stringResource(if (isPinned) R.string.inbox_unpin else R.string.inbox_pin),
                            containerColor = colors.primary,
                            contentColor = colors.onPrimary,
                            onClick = {
                                model.command(
                                    "session.update",
                                    json("id" to id, "patch" to json("pinned" to !isPinned)),
                                )
                            },
                        ),
                        SwipeActionItem(
                            label = "重命名",
                            containerColor = colors.secondaryContainer,
                            contentColor = colors.onSecondaryContainer,
                            onClick = {
                                renameId = id
                                renameTitle = title
                                renameSummary = session.optString("summary")
                                renameArchived = isArchived
                                renamePolicy = session.optString("memoryPolicy", "timeline")
                                renameMore = false
                            },
                        ),
                        SwipeActionItem(
                            label = "分享",
                            containerColor = colors.tertiaryContainer,
                            contentColor = colors.onTertiaryContainer,
                            onClick = { shareTarget = id to title },
                        ),
                        SwipeActionItem(
                            label = stringResource(R.string.inbox_delete),
                            containerColor = colors.error,
                            contentColor = colors.onError,
                            enabled = rows.size > 1,
                            onClick = { delete = id },
                        ),
                    )
                    SessionSwipeRow(
                        expanded = expandedId == id,
                        enabled = enabled,
                        highlighted = isCurrent,
                        actions = actions,
                        reveal = { open -> expandedId = if (open) id else if (expandedId == id) null else expandedId },
                        open = { if (enabled && model.command("session.select", json("id" to id))) onSelected() },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (isCurrent) {
                                        StatusPill(
                                            text = "当前",
                                            containerColor = colors.primaryContainer,
                                            contentColor = colors.onPrimaryContainer,
                                        )
                                    }
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = "${session.optInt("messageCount")} 条消息 / ${updated.format(DateTimeFormatter.ofPattern(if (date == today) "HH:mm" else "MM-dd"))}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant,
                                    )
                                    val storyKey = session.optString("storyKey")
                                    if (storyKey.isNotEmpty()) {
                                        val choiceName = pocket.storyChoices().find { it.key == storyKey }?.name ?: "故事进度"
                                        StatusPill(
                                            text = choiceName,
                                            containerColor = colors.secondaryContainer,
                                            contentColor = colors.onSecondaryContainer,
                                        )
                                    }
                                    if (isIsolated) {
                                        StatusPill(
                                            text = "独立记忆",
                                            containerColor = colors.surfaceContainerHighest,
                                            contentColor = colors.onSurfaceVariant,
                                        )
                                    }
                                    if (isPinned) {
                                        StatusPill(
                                            text = "置顶",
                                            containerColor = colors.primaryContainer.copy(alpha = 0.6f),
                                            contentColor = colors.onPrimaryContainer,
                                        )
                                    }
                                    if (isArchived) {
                                        StatusPill(
                                            text = "已归档",
                                            containerColor = colors.tertiaryContainer,
                                            contentColor = colors.onTertiaryContainer,
                                        )
                                    }
                                }
                            }
                            if (isCurrent) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = "当前会话",
                                    tint = colors.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        Text(
            text = "左滑或长按会话可置顶、重命名、分享或删除",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }

    if (createOpen) {
        AlertDialog(
            onDismissRequest = { createOpen = false },
            title = { Text("新建会话") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    EditorField("会话名称", newTitle, { newTitle = it }, 80, placeholder = "可留空，对话后可自动生成")
                    Toggle(
                        label = "设为临时对话",
                        value = newTemporary,
                        tip = stringResource(R.string.memory_temporary_help),
                    ) { newTemporary = it }
                }
            },
            confirmButton = {
                Button(
                    enabled = enabled,
                    onClick = {
                        val params = json("title" to newTitle)
                        if (newTemporary) params.put("memoryPolicy", "isolated")
                        if (model.command("session.create", params)) {
                            createOpen = false
                            newTitle = ""
                            onSelected()
                        }
                    },
                ) { Text("创建") }
            },
            dismissButton = { TextButton(onClick = { createOpen = false }) { Text("取消") } },
        )
    }

    renameId?.let { id ->
        val session = rows.firstOrNull { it.optString("id") == id }
        val messageCount = session?.optInt("messageCount") ?: 0
        val generating = model.generatingTitle == id
        val canGenerate = enabled && model.modelSettings.optBoolean("enabled") && model.generatingTitle == null && messageCount >= 2
        val policies = listOf("timeline" to "顺延", "isolated" to "独立", "global" to "互通")
        AlertDialog(
            onDismissRequest = { if (!generating) renameId = null },
            title = { Text("重命名会话") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    EditorField("会话名称", renameTitle, { renameTitle = it }, 80, placeholder = "输入会话名称")
                    OutlinedButton(
                        enabled = canGenerate,
                        onClick = {
                            model.regenerateTitle(id) { generated ->
                                renameTitle = generated
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        if (generating) {
                            androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("正在生成…")
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("生成标题")
                        }
                    }
                    if (!canGenerate && !generating) {
                        Text(
                            text = if (!model.modelSettings.optBoolean("enabled")) "开启在线聊天后可根据对话自动生成标题" else "完成一轮对话后可根据内容自动生成标题",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { renameMore = !renameMore }) {
                        Text(if (renameMore) "收起更多设置" else "更多会话设置")
                    }
                    AnimatedVisibility(visible = renameMore) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            EditorField("会话摘要", renameSummary, { renameSummary = it }, 2000, multiline = true)
                            Toggle("归档会话", renameArchived) { renameArchived = it }
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("记忆范围", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                                    InfoTip(
                                        title = "记忆范围",
                                        detail = "顺延（时间线）：仅参考此会话时间点之前的记忆；独立（隔离）：不读取其他会话的记忆，也不对外共享；互通（全局）：共享该角色的全部长期记忆",
                                        rich = true,
                                    )
                                }
                                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                    policies.forEachIndexed { index, (value, label) ->
                                        SegmentedButton(
                                            selected = value == renamePolicy,
                                            onClick = { renamePolicy = value },
                                            shape = SegmentedButtonDefaults.itemShape(index = index, count = policies.size),
                                            icon = {},
                                        ) { Text(label, style = MaterialTheme.typography.labelMedium) }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (model.command(
                                "session.update",
                                json(
                                    "id" to id,
                                    "patch" to json(
                                        "title" to renameTitle.trim(),
                                        "summary" to renameSummary,
                                        "archived" to renameArchived,
                                        "memoryPolicy" to renamePolicy,
                                    ),
                                ),
                            )
                        ) {
                            renameId = null
                        }
                    },
                    enabled = enabled && !generating && renameTitle.isNotBlank(),
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(enabled = !generating, onClick = { renameId = null }) { Text("取消") }
            },
        )
    }

    shareTarget?.let { (sessionId, sessionTitle) ->
        ChatShareSheet(
            model = model,
            pocket = pocket,
            sessionId = sessionId,
            sessionTitle = sessionTitle,
            enabled = enabled,
            onDismiss = { shareTarget = null },
        )
    }

    delete?.let { id ->
        var forget by rememberSaveable(id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { delete = null },
            title = { Text("删除会话") },
            text = {
                Column {
                    Text(stringResource(R.string.memory_delete_info))
                    Toggle(stringResource(R.string.memory_delete_related), forget) { forget = it }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = enabled,
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.error),
                    onClick = {
                        if (model.command("session.delete", json("id" to id, "forget" to forget))) delete = null
                    },
                ) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { delete = null }) { Text("取消") } },
        )
    }
}

@Composable
internal fun MemoryPage(model: PocketViewModel, pocket: PocketState) {
    val characterId = pocket.details.getJSONObject("character").getString("id")
    val memory = pocket.details.getJSONObject("memorySettings")
    var query by rememberSaveable(characterId) { mutableStateOf(memory.optString("query")) }
    var adding by rememberSaveable(characterId) { mutableStateOf(false) }
    var draft by rememberSaveable(characterId) { mutableStateOf("") }
    var pinned by rememberSaveable(characterId) { mutableStateOf(false) }
    var delete by rememberSaveable(characterId) { mutableStateOf<String?>(null) }
    var edit by rememberSaveable(characterId) { mutableStateOf<String?>(null) }
    var editedText by rememberSaveable(characterId) { mutableStateOf("") }
    var editedPinned by rememberSaveable(characterId) { mutableStateOf(false) }
    val enabled = model.foreground && !model.busy
    val rows = pocket.details.rows("memories")

    val page = memory.optInt("page")
    val pages = memory.optInt("pages", 1)
    val section = memory.optString("section")
    val groups = mapOf(
        "" to R.string.memory_all, "about" to R.string.memory_about, "recent" to R.string.memory_recent,
        "together" to R.string.memory_together, "relationship" to R.string.memory_relationship,
        "review" to R.string.memory_review, "history" to R.string.memory_history,
    )
    fun browse(target: Int = 0, group: String = section) {
        if (enabled) model.command("memory.list", json("query" to query.trim(), "page" to target, "section" to group))
    }

    Box(Modifier.fillMaxSize()) {
        PageBody(bottomPadding = 88.dp) {
            // Search & Recall Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = stringResource(R.string.memory_search),
                    limit = 2000,
                    modifier = Modifier.weight(1f),
                    onSearch = { browse() },
                )
                FilledTonalButton(
                    onClick = { browse() },
                    enabled = enabled,
                    shape = CircleShape,
                    modifier = Modifier.heightIn(min = 50.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                ) { Text("查找") }
            }

            // Auto Extract Settings Banner
            pocket.details.optJSONObject("memorySettings")?.let { settings ->
                val pending = settings.optInt("pending")
                GroupedSurface {
                    SwitchRow(
                        title = stringResource(R.string.memory_use), subtitle = stringResource(R.string.memory_use_help),
                        checked = settings.optBoolean("useMemories"), enabled = enabled, icon = PocketIcons.Memory,
                    ) { model.command("memory.settings", json("useMemories" to it)) }
                    GroupedDivider()
                    val available = settings.optBoolean("available")
                    SwitchRow(
                        title = stringResource(R.string.memory_allow),
                        subtitle = if (available) stringResource(R.string.memory_endpoint,
                            model.modelSettings.optString("baseUrl"), model.modelSettings.optString("memoryModel"))
                            else stringResource(R.string.memory_setup),
                        checked = settings.optBoolean("allowOnline"), enabled = enabled && available, icon = PocketIcons.Memory,
                    ) { model.command("memory.settings", json("allowOnline" to it)) }
                    GroupedDivider()
                    SwitchRow(
                        title = stringResource(R.string.memory_notices), subtitle = stringResource(R.string.memory_notice_help),
                        checked = settings.optBoolean("notices"), enabled = enabled, icon = PocketIcons.Memory,
                    ) { model.command("memory.settings", json("notices" to it)) }
                    GroupedDivider()
                    SwitchRow(
                        title = stringResource(R.string.memory_auto),
                        subtitle = stringResource(R.string.memory_pending, pending),
                        checked = settings.optBoolean("automatic"),
                        enabled = enabled,
                        icon = PocketIcons.Memory,
                    ) {
                        if (enabled) model.command("memory.settings", json("enabled" to it))
                    }
                    if (pending > 0) {
                        GroupedDivider()
                        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                            FilledTonalButton(
                                onClick = { model.command("memory.extract") },
                                enabled = enabled,
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.medium,
                            ) {
                                Text(if (settings.optBoolean("paused")) stringResource(R.string.memory_retry)
                                    else stringResource(R.string.memory_batch, minOf(pending, 6)))
                            }
                        }
                    }
                }
            }

            Text(stringResource(R.string.memory_guide), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                groups.forEach { (key, label) ->
                    FilterChip(selected = section == key, enabled = enabled, onClick = { browse(0, key) }, label = { Text(stringResource(label)) })
                }
            }
            SectionLabel(stringResource(R.string.memory_page, memory.optInt("total"), page + 1, pages))
            if (pages > 1) {
                Row {
                    TextButton(enabled = enabled && page > 0, onClick = { browse(page - 1) }) { Text(stringResource(R.string.memory_prev)) }
                    TextButton(enabled = enabled && page + 1 < pages, onClick = { browse(page + 1) }) { Text(stringResource(R.string.memory_next)) }
                }
            }
            if (rows.isEmpty()) {
                EmptyStateCard(
                    icon = PocketIcons.Memory,
                    title = "暂无长期记忆",
                    detail = "记录重要偏好或事实，聊天时伙伴会自动召回",
                )
            } else {
                for (row in rows) {
                    val isPinned = row.optBoolean("pinned")
                    val conflict = row.optBoolean("conflict")
                    val category = row.optString("categoryName")
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Column(
                            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = row.getString("text"),
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.weight(1f),
                                )
                                TooltipIconButton(
                                    tooltip = "编辑记忆",
                                    enabled = enabled,
                                    onClick = {
                                        edit = row.getString("id")
                                        editedText = row.getString("text")
                                        editedPinned = isPinned
                                    },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = "编辑记忆", modifier = Modifier.size(18.dp))
                                }
                                TooltipIconButton(
                                    tooltip = "忘记记忆",
                                    enabled = enabled,
                                    onClick = { delete = row.getString("id") },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "忘记记忆",
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                            val group = stringResource(groups.getValue(row.optString("group")))
                            val date = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(row.getLong("created")))
                            Text(listOf(group, row.optString("source"), date).filter { it.isNotEmpty() }.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall)
                            if (row.optBoolean("review")) {
                                TextButton(enabled = enabled, onClick = {
                                    model.command("memory.update", json("id" to row.getString("id"), "text" to row.getString("text")))
                                }) { Text(stringResource(R.string.memory_confirm)) }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (category.isNotBlank()) {
                                    StatusPill(
                                        text = category,
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (isPinned) {
                                    StatusPill(
                                        text = "已置顶",
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                                if (conflict) {
                                    StatusPill(
                                        text = "与其他记忆冲突",
                                        containerColor = MaterialTheme.colorScheme.errorContainer,
                                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        ExtendedFloatingActionButton(
            onClick = { if (enabled) adding = true },
            icon = { Icon(Icons.Default.Add, contentDescription = null) },
            text = { Text("记住一件事") },
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
        )
    }

    if (adding) {
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("记住一件事") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    EditorField("记忆内容", draft, { draft = it }, 600, multiline = true, placeholder = "例如：我平时喜欢喝无糖乌龙茶")
                    Toggle("置顶该记忆", pinned) { pinned = it }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (model.command("memory.add", json("text" to draft, "pinned" to pinned))) {
                            draft = ""
                            query = ""
                            pinned = false
                            adding = false
                        }
                    },
                    enabled = enabled && draft.isNotBlank(),
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("取消") } },
        )
    }

    edit?.let { id ->
        AlertDialog(
            onDismissRequest = { edit = null },
            title = { Text("编辑记忆") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    EditorField("记忆内容", editedText, { editedText = it }, 600, multiline = true)
                    Toggle("置顶该记忆", editedPinned) { editedPinned = it }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (model.command("memory.update", json("id" to id, "text" to editedText, "pinned" to editedPinned))) edit = null
                    },
                    enabled = enabled && editedText.isNotBlank(),
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { edit = null }) { Text("取消") } },
        )
    }

    DeleteDialog("记忆", delete, { delete = null }) { id ->
        if (model.command("memory.delete", json("id" to id))) delete = null
    }
}

@Composable
internal fun EventsPage(model: PocketViewModel, pocket: PocketState) {
    val context = LocalContext.current
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { model.refreshReminders() }
    var edit by rememberSaveable { mutableStateOf<String?>(null) }
    var title by rememberSaveable { mutableStateOf("") }
    var at by rememberSaveable { mutableStateOf("") }
    var lead by rememberSaveable { mutableStateOf("0") }
    var annual by rememberSaveable { mutableStateOf(false) }
    var active by rememberSaveable { mutableStateOf(true) }
    var delete by rememberSaveable { mutableStateOf<String?>(null) }
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    val enabled = model.foreground && !model.busy
    val formatter = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm") }

    fun parsedDateTime(): LocalDateTime = runCatching { LocalDateTime.parse(at, formatter) }
        .getOrElse { LocalDateTime.now(ZoneId.of("Asia/Shanghai")).plusHours(1) }

    fun load(row: JSONObject?) {
        title = row?.optString("title").orEmpty()
        at = row?.optString("when") ?: LocalDateTime.now(ZoneId.of("Asia/Shanghai")).plusHours(1).format(formatter)
        lead = (row?.optInt("remindMinutes") ?: 0).toString()
        annual = row?.optBoolean("annual") == true
        active = row?.optBoolean("enabled", true) ?: true
        edit = row?.getString("id") ?: ""
    }

    val events = pocket.details.rows("events").sortedBy { it.optString("when") }

    Box(Modifier.fillMaxSize()) {
        PageBody(bottomPadding = 88.dp) {
            if (!PocketNotices.allowed(context) && android.os.Build.VERSION.SDK_INT >= 33) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f),
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(Icons.Default.Notifications, contentDescription = null)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("未开启系统通知权限", style = MaterialTheme.typography.titleSmall)
                            Text("开启后才能准时收到重要事件提醒", style = MaterialTheme.typography.bodySmall)
                        }
                        FilledTonalButton(
                            onClick = { permissions.launch(android.Manifest.permission.POST_NOTIFICATIONS) },
                            enabled = enabled,
                        ) { Text("开启") }
                    }
                }
            }

            SectionLabel("重要事件（${events.size}）")
            if (events.isEmpty()) {
                EmptyStateCard(
                    icon = PocketIcons.Event,
                    title = "暂无重要日程",
                    detail = "记录生日、纪念日或约定时间，伙伴会按北京时间提醒你",
                )
            } else {
                for (event in events) {
                    val isEnabled = event.optBoolean("enabled", true)
                    val isAnnual = event.optBoolean("annual")
                    val remind = event.optInt("remindMinutes", 0)
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(event.getString("title"), style = MaterialTheme.typography.titleMedium)
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(
                                        PocketIcons.Clock,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = "${event.getString("when").replace('T', ' ')} 北京时间",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    StatusPill(
                                        text = if (isEnabled) "提醒已启" else "已暂停",
                                        containerColor = if (isEnabled) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                                        contentColor = if (isEnabled) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (isAnnual) StatusPill("每年重复")
                                    if (remind > 0) StatusPill("提前 $remind 分钟")
                                }
                            }
                            TooltipIconButton(tooltip = "编辑日程", enabled = enabled, onClick = { load(event) }) {
                                Icon(Icons.Default.Edit, contentDescription = "编辑日程")
                            }
                            TooltipIconButton(tooltip = "删除日程", enabled = enabled, onClick = { delete = event.getString("id") }) {
                                Icon(Icons.Default.Delete, contentDescription = "删除日程", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }

        ExtendedFloatingActionButton(
            onClick = { if (enabled) load(null) },
            icon = { Icon(Icons.Default.Add, contentDescription = null) },
            text = { Text("添加事件") },
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
        )
    }

    edit?.let { id ->
        val dt = parsedDateTime()
        val dateText = dt.toLocalDate().toString()
        val timeText = "%02d:%02d".format(dt.hour, dt.minute)

        AlertDialog(
            onDismissRequest = { edit = null },
            title = { Text(if (id.isEmpty()) "添加重要事件" else "编辑重要事件") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    EditorField("事件名称", title, { title = it }, 160, placeholder = "例如：朋友生日、项目发布")
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("事件时间（北京时间）", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = { pickDate = true },
                                modifier = Modifier.weight(1.25f),
                                shape = MaterialTheme.shapes.medium,
                            ) {
                                Icon(PocketIcons.Event, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(dateText, maxLines = 1)
                            }
                            FilledTonalButton(
                                onClick = { pickTime = true },
                                modifier = Modifier.weight(1f),
                                shape = MaterialTheme.shapes.medium,
                            ) {
                                Icon(PocketIcons.Clock, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(timeText, maxLines = 1)
                            }
                        }
                    }
                    EditorField(
                        label = "提前提醒（分钟）",
                        value = lead,
                        update = { lead = it.filter(Char::isDigit) },
                        limit = 5,
                        keyboardType = KeyboardType.Number,
                        supporting = "填 0 表示准点提醒",
                    )
                    Toggle("每年重复", annual) { annual = it }
                    Toggle("启用系统提醒", active) { active = it }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (model.command(
                                "event.save",
                                json(
                                    "id" to id,
                                    "title" to title,
                                    "when" to at,
                                    "annual" to annual,
                                    "remindMinutes" to lead.toIntOrNull(),
                                    "enabled" to active,
                                    "generate" to false,
                                ),
                            )
                        ) {
                            edit = null
                        }
                    },
                    enabled = enabled && title.isNotBlank() && at.length == 16 && lead.toIntOrNull() != null,
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { edit = null }) { Text("取消") } },
        )

        if (pickDate) {
            val initialMillis = dt.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
            DatePickerDialog(
                onDismissRequest = { pickDate = false },
                confirmButton = {
                    TextButton(onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            val picked = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                            at = LocalDateTime.of(picked, dt.toLocalTime()).format(formatter)
                        }
                        pickDate = false
                    }) { Text("确定") }
                },
                dismissButton = { TextButton(onClick = { pickDate = false }) { Text("取消") } },
            ) {
                DatePicker(state = pickerState)
            }
        }

        if (pickTime) {
            val timeState = rememberTimePickerState(initialHour = dt.hour, initialMinute = dt.minute, is24Hour = true)
            AlertDialog(
                onDismissRequest = { pickTime = false },
                title = { Text("选择时间") },
                text = {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        TimePicker(state = timeState)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        at = LocalDateTime.of(dt.toLocalDate(), LocalTime.of(timeState.hour, timeState.minute)).format(formatter)
                        pickTime = false
                    }) { Text("确定") }
                },
                dismissButton = { TextButton(onClick = { pickTime = false }) { Text("取消") } },
            )
        }
    }

    DeleteDialog("事件", delete, { delete = null }) { id ->
        if (model.command("event.delete", json("id" to id))) delete = null
    }
}

@Composable
internal fun WorldbookPage(model: PocketViewModel, pocket: PocketState) {
    val book = pocket.details.optJSONObject("book") ?: return
    val enabled = model.foreground && !model.busy
    var edit by rememberSaveable { mutableStateOf<String?>(null) }
    var loaded by rememberSaveable { mutableStateOf(false) }
    var title by rememberSaveable { mutableStateOf("") }
    var content by rememberSaveable { mutableStateOf("") }
    var keywords by rememberSaveable { mutableStateOf("") }
    var always by rememberSaveable { mutableStateOf(false) }
    var active by rememberSaveable { mutableStateOf(true) }
    var delete by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = pocket.details.optJSONObject("selectedEntry")

    if (selected != null && edit != null && edit == selected.optString("id") && !loaded) {
        LaunchedEffect(edit, selected) {
            title = selected.optString("title")
            content = selected.optString("content")
            keywords = selected.optJSONArray("keywords").strings().joinToString("，")
            always = selected.optBoolean("always")
            active = selected.optBoolean("enabled")
            loaded = true
        }
    }

    val entries = book.rows("entries")

    Box(Modifier.fillMaxSize()) {
        PageBody(bottomPadding = 88.dp) {
            GroupedSurface {
                SwitchRow(
                    title = "启用个人背景资料",
                    subtitle = "单次带入字数上限 ${book.optInt("budget")} 字",
                    checked = book.optBoolean("enabled"),
                    enabled = enabled,
                    icon = PocketIcons.Worldbook,
                    tip = "俗称「世界书」：勾选「始终生效」的条目每轮对话都会带入，其余条目在聊到关键词时按优先级触发。字数上限越高，参考设定越多，但也会增加模型单次输入用量",
                    tipRich = true,
                ) {
                    if (enabled) model.command("book.settings", json("enabled" to it))
                }
            }

            pocket.details.optString("collectionWarning").takeIf { it.isNotBlank() }?.let { Text(it) }
            pocket.details.optJSONObject("collection")?.let { group ->
                SectionLabel(group.getString("name") + " / 合集背景资料" + if (group.optBoolean("enabled")) "" else "（关闭）")
                for (entry in group.rows("entries")) Text(entry.getString("title"))
            }
            SectionLabel("词条列表（${entries.size}）")
            if (entries.isEmpty()) {
                EmptyStateCard(
                    icon = PocketIcons.Worldbook,
                    title = "暂无背景资料",
                    detail = "添加背景设定、人物约定或关键词触发的设定，丰富对话上下文",
                )
            } else {
                for (entry in entries) {
                    val isEnabled = entry.optBoolean("enabled")
                    val isAlways = entry.optBoolean("always")
                    val openEntry = {
                        val id = entry.getString("id")
                        if (enabled && model.command("book.entry", json("id" to id))) {
                            loaded = false
                            edit = id
                        }
                    }
                    Surface(
                        onClick = openEntry,
                        enabled = enabled,
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(entry.getString("title"), style = MaterialTheme.typography.titleMedium)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    StatusPill(
                                        text = if (isEnabled) "启用中" else "已停用",
                                        containerColor = if (isEnabled) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                                        contentColor = if (isEnabled) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (isAlways) StatusPill("始终生效")
                                }
                            }
                            TooltipIconButton(tooltip = "编辑条目", enabled = enabled, onClick = openEntry) {
                                Icon(Icons.Default.Edit, contentDescription = "编辑条目")
                            }
                            TooltipIconButton(tooltip = "删除条目", enabled = enabled, onClick = { delete = entry.getString("id") }) {
                                Icon(Icons.Default.Delete, contentDescription = "删除条目", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }

        ExtendedFloatingActionButton(
            onClick = {
                if (enabled) {
                    title = ""
                    content = ""
                    keywords = ""
                    always = false
                    active = true
                    edit = ""
                    loaded = true
                }
            },
            icon = { Icon(Icons.Default.Add, contentDescription = null) },
            text = { Text("新增条目") },
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
        )
    }

    edit?.let { id ->
        if (loaded) {
            AlertDialog(
                onDismissRequest = { edit = null },
                title = { Text(if (id.isEmpty()) "新增世界书条目" else "编辑世界书条目") },
                text = {
                    Column(
                        Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        EditorField("标题", title, { title = it }, 100)
                        EditorField("内容", content, { content = it }, 6000, multiline = true)
                        EditorField(
                            label = "触发关键词",
                            value = keywords,
                            update = { keywords = it },
                            limit = 2000,
                            placeholder = "多个关键词用逗号分隔",
                            supporting = if (always) "常驻条目会在每次对话中生效" else "非常驻条目至少填写一个关键词",
                        )
                        Toggle("常驻条目", always) { always = it }
                        Toggle("启用条目", active) { active = it }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val terms = keywords.split(',', '，').map(String::trim).filter(String::isNotEmpty)
                            if (model.command(
                                    "book.save",
                                    json(
                                        "id" to id,
                                        "title" to title,
                                        "content" to content,
                                        "keywords" to JSONArray(terms),
                                        "always" to always,
                                        "enabled" to active,
                                    ),
                                )
                            ) {
                                edit = null
                            }
                        },
                        enabled = enabled && title.isNotBlank() && content.isNotBlank() && (always || keywords.isNotBlank()),
                    ) { Text("保存") }
                },
                dismissButton = { TextButton(onClick = { edit = null }) { Text("取消") } },
            )
        }
    }

    DeleteDialog("条目", delete, { delete = null }) { id ->
        if (model.command("book.delete", json("id" to id))) delete = null
    }
}

@Composable
internal fun ArchivePage(model: PocketViewModel, pocket: PocketState, onPreferences: () -> Unit, onRelations: () -> Unit) {
    val character = pocket.details.optJSONObject("character") ?: return
    val identity = character.optJSONObject("identity") ?: JSONObject()
    var source by rememberSaveable { mutableStateOf(false) }

    PageBody {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = !source,
                onClick = { source = false },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                icon = {},
            ) { Text("当前有效资料") }
            SegmentedButton(
                selected = source,
                onClick = { source = true },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                icon = {},
            ) { Text("角色包原文") }
        }

        Section(
            title = identity.optString("name", pocket.name),
            detail = "角色档案",
            badge = character.optString("version"),
        ) {
            val summary = identity.optString("summary")
            if (summary.isNotBlank()) {
                Text(summary, style = MaterialTheme.typography.bodyMedium)
            }
            val aliases = identity.optJSONArray("aliases").strings()
            if (aliases.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (alias in aliases) {
                        StatusPill(
                            text = alias,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onPreferences, modifier = Modifier.weight(1f), shape = MaterialTheme.shapes.medium) {
                    Icon(PocketIcons.Tune, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("相处方式")
                }
                FilledTonalButton(onClick = onRelations, modifier = Modifier.weight(1f), shape = MaterialTheme.shapes.medium) {
                    Icon(PocketIcons.Relations, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("人物关系网")
                }
            }
        }

        val preferences = character.optJSONObject("preferences") ?: JSONObject()
        val personal = listOf("称呼" to "address", "相处关系" to "relationship", "口头禅" to "catchphrase", "备注" to "notes")
            .mapNotNull { (label, key) -> preferences.optString(key).takeIf { it.isNotBlank() }?.let { label to it } }
        AnimatedVisibility(
            visible = !source && personal.isNotEmpty(),
            enter = PocketMotion.expandReveal(),
            exit = PocketMotion.shrinkConceal(),
        ) {
            Section("个人设置") {
                personal.forEachIndexed { index, (label, value) ->
                    if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(value, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        val style = character.optJSONArray("styleRules").strings()
        if (style.isNotEmpty()) {
            Section("性格与表达") {
                style.forEach { BulletLine(it) }
            }
        }

        val facts = character.rows("facts")
        if (facts.isNotEmpty()) {
            Section("原作事实") {
                for (fact in facts) BulletLine(fact.optString("text"))
            }
        }

        if (model.archiveDocuments.isNotEmpty()) {
            Section("随包文档", "${model.archiveDocuments.size} 份资料") {
                var query by rememberSaveable { mutableStateOf("") }
                SearchField(query, { query = it }, "搜索随包文档", limit = 120)
                val filtered = model.archiveDocuments.filter { it.title.contains(query, true) || it.relative.contains(query, true) }
                if (filtered.isEmpty()) {
                    Text("没有匹配的随包资料", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (document in filtered) {
                            FilledTonalButton(
                                onClick = { model.command("archive.read", json("id" to document.id)) },
                                enabled = model.foreground && !model.busy,
                                shape = MaterialTheme.shapes.medium,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Icon(PocketIcons.Archive, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(document.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }

    model.archiveDocument?.let { (title, body) ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = model::closeDocument,
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = model::closeDocument) { Text("关闭") }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                SelectionContainer {
                    Text(
                        text = body,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 460.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                }
            }
        }
    }
}

@Composable
private fun BulletLine(text: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 8.dp)
                .size(6.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
        )
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

@Composable
internal fun RelationsPage(pocket: PocketState) {
    val character = pocket.details.optJSONObject("character") ?: return
    val rows = character.rows("relationships")
    var selected by rememberSaveable(pocket.name) { mutableIntStateOf(0) }

    PageBody {
        if (rows.isEmpty()) {
            EmptyStateCard(
                icon = PocketIcons.Relations,
                title = "暂无人物关系",
                detail = "当前角色包没有收录关联人物资料",
            )
            return@PageBody
        }

        Section(pocket.name, "点击节点或标签查看人物关系详情") {
            RelationshipPreview(
                centerName = pocket.name,
                rows = rows.take(14),
                selection = selected,
                select = { selected = it },
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for ((index, row) in rows.withIndex()) {
                    val name = row.optString("name", row.optString("id"))
                    FilterChip(
                        selected = selected == index,
                        onClick = { selected = index },
                        label = { Text(name) },
                    )
                }
            }
        }

        rows.getOrNull(selected)?.let { row ->
            val relationLabel = row.optString("relation", row.optString("relationship"))
            Section(
                title = row.optString("name"),
                badge = relationLabel,
            ) {
                val description = row.optString("summary", row.optString("description", row.optString("note")))
                Text(
                    text = description.ifBlank { "暂无更多关系描述" },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

private fun relationshipPoint(index: Int, count: Int, center: Offset): Offset {
    val radius = minOf(center.x, center.y) * .68f
    val angle = index * Math.PI * 2 / count - Math.PI / 2
    return center + Offset(cos(angle).toFloat() * radius, sin(angle).toFloat() * radius)
}

@Composable
internal fun RelationshipPreview(
    centerName: String,
    rows: List<JSONObject>,
    selection: Int,
    select: (Int) -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val accentContainer = MaterialTheme.colorScheme.primaryContainer
    val onAccent = MaterialTheme.colorScheme.onPrimary
    val muted = MaterialTheme.colorScheme.outline
    val guide = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurface
    val labelStyle = MaterialTheme.typography.labelSmall
    val textMeasurer = rememberTextMeasurer()
    val haptic = LocalHapticFeedback.current

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(230.dp)
            .pointerInput(rows.size) {
                detectTapGestures { tap ->
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val nearest = rows.indices.minByOrNull { (relationshipPoint(it, rows.size, center) - tap).getDistance() }
                    if (nearest != null && (relationshipPoint(nearest, rows.size, center) - tap).getDistance() <= 34.dp.toPx()) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        select(nearest)
                    }
                }
            },
    ) {
        val orbitRadius = minOf(center.x, center.y) * .68f
        drawCircle(
            color = guide.copy(alpha = 0.35f),
            radius = orbitRadius,
            center = center,
            style = Stroke(width = 1.dp.toPx()),
        )

        for (index in rows.indices) {
            val point = relationshipPoint(index, rows.size, center)
            val isSelected = index == selection
            drawLine(
                color = if (isSelected) accent else muted.copy(alpha = .35f),
                start = center,
                end = point,
                strokeWidth = if (isSelected) 2.5.dp.toPx() else 1.2.dp.toPx(),
            )
            if (isSelected) {
                drawCircle(accentContainer, 18.dp.toPx(), point)
            }
            drawCircle(if (isSelected) accent else muted.copy(alpha = 0.75f), if (isSelected) 12.dp.toPx() else 9.dp.toPx(), point)
            drawCircle(onAccent, 3.dp.toPx(), point)

            val shortName = rows[index].optString("name", rows[index].optString("id")).take(5)
            val measured = textMeasurer.measure(shortName, labelStyle)
            val labelX = (point.x - measured.size.width / 2f).coerceIn(4f, size.width - measured.size.width - 4f)
            val above = point.y < center.y
            val labelY = if (above) (point.y - 20.dp.toPx() - measured.size.height).coerceAtLeast(2f)
            else (point.y + 16.dp.toPx()).coerceAtMost(size.height - measured.size.height - 2f)
            drawText(
                textLayoutResult = measured,
                color = if (isSelected) accent else labelColor.copy(alpha = 0.78f),
                topLeft = Offset(labelX, labelY),
            )
        }

        drawCircle(accentContainer, 24.dp.toPx(), center)
        drawCircle(accent, 18.dp.toPx(), center)
        val centerInitial = textMeasurer.measure(centerName.take(1), labelStyle)
        drawText(
            textLayoutResult = centerInitial,
            color = onAccent,
            topLeft = Offset(center.x - centerInitial.size.width / 2f, center.y - centerInitial.size.height / 2f),
        )
    }
}

@Composable
internal fun PreferencesPage(model: PocketViewModel, pocket: PocketState) {
    val character = pocket.details.optJSONObject("character") ?: return
    val saved = character.optJSONObject("preferences") ?: JSONObject()
    val id = character.optString("id")
    var address by rememberSaveable(id) { mutableStateOf(saved.optString("address")) }
    var relationship by rememberSaveable(id) { mutableStateOf(saved.optString("relationship")) }
    var catchphrase by rememberSaveable(id) { mutableStateOf(saved.optString("catchphrase")) }
    var notes by rememberSaveable(id) { mutableStateOf(saved.optString("notes")) }
    var confirmPrivate by remember(id) { mutableStateOf(false) }
    val enabled = model.foreground && !model.busy
    fun setPrivacy(value: Boolean) = model.command("character.privacy", json("characterId" to id, "enabled" to value))

    if (confirmPrivate) {
        AlertDialog(
            onDismissRequest = { confirmPrivate = false },
            title = { Text("开启成人素材？") },
            text = { Text("仅限年满 18 岁的用户。${pocket.name} 的受限搭配将用于衣柜、对话和悬浮窗。使用在线模型时，可选搭配名称会发给模型服务") },
            confirmButton = {
                TextButton(enabled = enabled, onClick = {
                    if (setPrivacy(true)) confirmPrivate = false
                }) { Text("我已满 18 岁，开启") }
            },
            dismissButton = { TextButton(onClick = { confirmPrivate = false }) { Text("取消") } },
        )
    }

    PageBody {
        Section("相处方式与设定", "这些信息会融入 ${pocket.name} 与你的日常对话") {
            EditorField("称呼", address, { address = it }, 80, placeholder = "希望伙伴怎么称呼你")
            EditorField("相处关系", relationship, { relationship = it }, 200, placeholder = "例如：老朋友、搭档、室友")
            EditorField("口头禅", catchphrase, { catchphrase = it }, 120, placeholder = "希望伙伴偶尔带上的表达习惯")
            EditorField("备注", notes, { notes = it }, 600, multiline = true, placeholder = "补充其他相处注意事项")
        }
        Button(
            onClick = {
                model.command(
                    "character.preferences",
                    json("address" to address, "relationship" to relationship, "catchphrase" to catchphrase, "notes" to notes),
                )
            },
            enabled = model.foreground && !model.busy,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp),
            shape = MaterialTheme.shapes.medium,
        ) {
            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("保存")
        }
        RealitySettings(model, id, enabled)
        if (model.currentCharacter?.id == id) ProactiveSettings(model, enabled, numbered = false)
        Section("素材显示", "仅对本机的 ${pocket.name} 生效", tip = "可用搭配由角色包提供") {
            Toggle(
                label = "成人内容",
                value = pocket.details.optBoolean("adultMode"),
                enabled = enabled,
                tip = "开启后允许显示角色包内标记为成人向（NSFW）的素材，仅限已满 18 周岁使用",
            ) { checked ->
                if (checked) confirmPrivate = true else setPrivacy(false)
            }
        }
    }
}

@Composable
private fun ModelMenu(label: String, current: String, options: List<String>, enabled: Boolean, choose: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text("$label：$current")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEachIndexed { index, name ->
                DropdownMenuItem(text = { Text(name) }, onClick = { expanded = false; choose(index) })
            }
        }
    }
}

@Composable
internal fun ModelPage(model: PocketViewModel) {
    val saved = model.modelSettings
    val context = LocalContext.current
    var vendor by remember { mutableStateOf(JSONObject()) }
    LaunchedEffect(context) {
        vendor = withContext(Dispatchers.IO) {
            context.assets.open("vendor.json").bufferedReader().use { JSONObject(it.readText()) }
        }
    }
    val presets = vendor.rows("modelProviders")
    val protocols = vendor.optJSONObject("modelProtocols") ?: JSONObject()
    var protocol by rememberSaveable { mutableStateOf(saved.optString("protocol", "chat")) }
    var address by rememberSaveable { mutableStateOf(saved.optString("baseUrl")) }
    var name by rememberSaveable { mutableStateOf(saved.optString("model")) }
    var memoryModel by rememberSaveable { mutableStateOf(saved.optString("memoryModel")) }
    var key by remember { mutableStateOf("") }
    var active by rememberSaveable { mutableStateOf(saved.optBoolean("enabled")) }
    var streaming by rememberSaveable { mutableStateOf(saved.optBoolean("streaming", true)) }
    var clear by rememberSaveable { mutableStateOf(false) }
    var memory by rememberSaveable { mutableStateOf(false) }
    var test by rememberSaveable { mutableStateOf(false) }
    var showGuide by rememberSaveable { mutableStateOf(false) }
    var guideStep by rememberSaveable { mutableIntStateOf(0) }
    var guideMode by rememberSaveable { mutableStateOf("") }
    var guideSecondary by rememberSaveable { mutableStateOf("") }
    var providerId by rememberSaveable { mutableStateOf(saved.optString("activeProviderId")) }
    var providerName by rememberSaveable { mutableStateOf(saved.optString("providerName", "当前服务")) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var samplingDraft by rememberSaveable {
        mutableStateOf<List<String>>(samplingParameters.map { saved.optJSONObject("sampling")?.optString(it.name).orEmpty() })
    }
    fun samplingInput() = JSONObject().apply {
        samplingParameters.forEachIndexed { index, parameter -> put(parameter.name, samplingDraft[index]) }
    }
    val service = saved.optString("baseUrl")
    val providers = saved.rows("providers")
    val serviceSaved = service.isNotBlank() && service == address.trim().trimEnd('/') && key.isEmpty() && !clear &&
        saved.optString("protocol", "chat") == protocol && saved.optString("activeProviderId") == providerId
    val selected = saved.optString(if (memory) "memoryModel" else "model")
    val enabled = model.foreground && !model.busy

    LaunchedEffect(saved) {
        protocol = saved.optString("protocol", "chat")
        address = saved.optString("baseUrl")
        name = saved.optString("model")
        memoryModel = saved.optString("memoryModel")
        active = saved.optBoolean("enabled")
        streaming = saved.optBoolean("streaming", true)
        providerId = saved.optString("activeProviderId")
        providerName = saved.optString("providerName", "当前服务")
        samplingDraft = ArrayList(samplingParameters.map { saved.optJSONObject("sampling")?.optString(it.name).orEmpty() })
        key = ""
        clear = false
    }

    PageBody {
        Section(
            title = "模型服务提供商",
            detail = "可分别保存多个服务地址、模型和访问密钥，从下一轮聊天开始使用选中的服务",
        ) {
            if (providers.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (row in providers) {
                        val id = row.optString("id")
                        FilterChip(
                            selected = id == providerId,
                            onClick = { if (id != providerId) model.command("model.provider.select", json("id" to id)) },
                            enabled = enabled,
                            label = { Text(row.optString("name", "模型服务")) },
                        )
                    }
                }
            }
            OutlinedButton(
                onClick = {
                    providerId = ""
                    providerName = "新模型服务"
                    protocol = "chat"
                    address = ""
                    name = ""
                    memoryModel = ""
                    key = ""
                    clear = false
                    active = false
                },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("添加模型服务") }
        }
        Section(
            title = "1. 服务连接",
            detail = "密钥加密保存在本机",
            badge = if (serviceSaved) "已保存" else "待保存",
            tip = "选择提供商可新建服务并自动填写地址和接口类型，使用自定义地址时请核对服务商的接口说明",
            tipRich = true,
        ) {
            if (presets.isNotEmpty()) {
                val labels = presets.map { it.getString("name").let { name -> if (name == "custom") "自定义" else name } }
                val match = presets.indexOfFirst { it.getString("baseUrl") == address && it.getString("protocol") == protocol }
                ModelMenu("提供商", labels.getOrNull(match) ?: "自定义", labels, enabled) { index ->
                    providerId = ""
                    providerName = labels[index]
                    protocol = presets[index].getString("protocol")
                    address = presets[index].getString("baseUrl")
                    name = ""
                    memoryModel = ""
                    key = ""
                    clear = false
                    active = false
                }
                val types = modelRoutes.keys.toList()
                ModelMenu("接口类型", protocols.getString(protocol), types.map { protocols.getString(it) }, enabled) {
                    protocol = types[it]
                }
            }
            EditorField("服务名称", providerName, { providerName = it }, 80, placeholder = "例如：主力服务")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("服务地址", style = MaterialTheme.typography.labelLarge)
                InfoTip("服务地址", "公网服务使用 HTTPS，例如 https://api.example.com/v1。本机和局域网 IP 地址可使用 HTTP，省略协议时自动补全 http://")
            }
            EditorField("服务地址", address, { address = it }, 500, placeholder = "https://api.example.com/v1")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("访问密钥", style = MaterialTheme.typography.labelLarge)
                InfoTip("访问密钥", "访问密钥保存在系统安全凭据库，不会写入日志或诊断报告。开启自动同步后，访问密钥随模型配置同步到已配对设备")
            }
            EditorField(
                label = if (providerId.isNotEmpty() && saved.optBoolean("hasKey")) "访问密钥（已保存，留空则保持不变）" else "访问密钥",
                value = key,
                update = { key = it },
                limit = 4000,
                secret = true,
            )
            if (providerId.isNotEmpty() && saved.optBoolean("hasKey")) {
                Toggle("清除已保存密钥", clear) { clear = it }
            }
            Button(
                onClick = {
                    model.command(
                        "model.save",
                        json(
                            "baseUrl" to address,
                            "protocol" to protocol,
                            "model" to name,
                            "apiKey" to key,
                            "memoryModel" to memoryModel,
                            "enabled" to active,
                            "streaming" to streaming,
                            "sampling" to samplingInput(),
                            "providerId" to providerId,
                            "providerName" to providerName,
                            "clear" to clear,
                        ),
                    )
                },
                enabled = enabled && !(clear && key.isNotEmpty()),
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
            ) { Text("保存") }
        }

        Section(
            title = "2. 用途与模型配置",
            detail = if (serviceSaved) service else "请先在上方保存服务配置",
        ) {
            FilledTonalButton(
                onClick = {
                    guideStep = 0
                    guideMode = ""
                    showGuide = true
                },
                enabled = enabled && serviceSaved,
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
            ) { Text(stringResource(R.string.model_guide_title)) }

            Toggle("启用文字聊天模型", active) { active = it }

            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = !memory,
                    onClick = { memory = false },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    icon = {},
                ) { Text("文字聊天") }
                SegmentedButton(
                    selected = memory,
                    onClick = { memory = true },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    icon = {},
                ) { Text("记忆总结") }
            }

            AnimatedContent(
                targetState = memory,
                transitionSpec = { PocketMotion.tabSwitch(if (targetState) 1 else -1) },
                label = "model-purpose-tab",
            ) { isMemory ->
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (isMemory) {
                        EditorField("记忆整理模型", memoryModel, { memoryModel = it }, 500, placeholder = "输入或从下方选择模型 ID")
                    } else {
                        EditorField("文字聊天模型", name, { name = it }, 500, placeholder = "输入或从下方选择模型 ID")
                        Toggle(
                            label = "逐字显示回复",
                            value = streaming,
                            tip = "回复边生成边显示，减少等待感。底层启用流式传输（Streaming），若所选接口不支持可关闭",
                        ) { streaming = it }
                    }
                }
            }

            OutlinedButton(onClick = { advanced = !advanced }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (advanced) R.string.sampling_collapse else R.string.sampling_expand))
            }
            if (advanced) {
                Text(stringResource(R.string.sampling_help), style = MaterialTheme.typography.bodySmall)
                samplingParameters.forEachIndexed { index, parameter ->
                    val range = when (parameter.name) {
                        "temperature" -> "0–2"
                        "top_p" -> "0–1"
                        "top_k" -> "1+"
                        else -> "−2–2"
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = samplingDraft[index],
                            onValueChange = { value ->
                                if (value.length <= 32) samplingDraft = ArrayList(samplingDraft).apply { set(index, value) }
                            },
                            label = { Text(parameter.name + " (" + range + ")") },
                            placeholder = { Text(stringResource(R.string.sampling_default)) },
                            modifier = Modifier.weight(1f),
                            enabled = enabled,
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            keyboardOptions = KeyboardOptions(keyboardType = if (parameter.min >= 0) KeyboardType.Decimal else KeyboardType.Text),
                        )
                        InfoTip(parameter.name, stringResource(parameter.tip))
                    }
                }
                OutlinedButton(onClick = { samplingDraft = ArrayList(samplingParameters.map { "" }) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.sampling_reset))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = { model.command("model.list") },
                    enabled = enabled && serviceSaved,
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.medium,
                ) { Text("检索可用模型") }
                OutlinedButton(
                    onClick = { test = true },
                    enabled = enabled && serviceSaved && selected.isNotBlank() && selected == (if (memory) memoryModel else name).trim(),
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.medium,
                ) { Text("测试接口") }
            }

            Button(
                onClick = {
                    model.command(
                        "model.save",
                        json(
                            "baseUrl" to service,
                            "model" to name,
                            "apiKey" to "",
                            "memoryModel" to memoryModel,
                            "enabled" to active,
                            "streaming" to streaming,
                            "sampling" to samplingInput(),
                            "clear" to false,
                        ),
                    )
                },
                enabled = enabled && serviceSaved,
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
            ) { Text("保存") }
        }

        if (serviceSaved && model.availableModels.isNotEmpty()) {
            Section("可用模型", "点击快速填入当前用途", badge = "${model.availableModels.size} 个") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (value in model.availableModels) {
                        FilterChip(
                            selected = value == if (memory) memoryModel else name,
                            onClick = { if (memory) memoryModel = value else name = value },
                            enabled = enabled,
                            label = { Text(value) },
                        )
                    }
                }
            }
        }

        AssistSettings(model, enabled, serviceSaved)
        ProactiveSettings(model, enabled)
    }

    if (showGuide) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showGuide = false },
            sheetState = sheetState,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.model_guide_title), style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${guideStep + 1}/3",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                AnimatedContent(targetState = guideStep, label = "model-guide-step") { step ->
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        when (step) {
                            0 -> {
                                Text(
                                    stringResource(R.string.model_guide_detail),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                EditorField(stringResource(R.string.model_guide_primary), name, { name = it }, 500)
                                if (model.availableModels.isNotEmpty()) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        for (value in model.availableModels.take(12)) {
                                            FilterChip(
                                                selected = value == name,
                                                onClick = { name = value },
                                                enabled = enabled,
                                                label = { Text(value) },
                                            )
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    Button(
                                        onClick = { guideStep = 1 },
                                        enabled = enabled && name.isNotBlank(),
                                    ) { Text("下一步") }
                                }
                            }
                            1 -> {
                                Text(
                                    stringResource(R.string.model_guide_one_question),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    stringResource(R.string.model_guide_detail),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            guideMode = "two"
                                            guideStep = 2
                                        },
                                        enabled = enabled,
                                        modifier = Modifier.weight(1f),
                                    ) { Text(stringResource(R.string.model_guide_no)) }
                                    Button(
                                        onClick = {
                                            guideMode = "one"
                                            guideStep = 2
                                        },
                                        enabled = enabled,
                                        modifier = Modifier.weight(1f),
                                    ) { Text(stringResource(R.string.model_guide_yes)) }
                                }
                                TextButton(onClick = { guideStep = 0 }) { Text("上一步") }
                            }
                            else -> {
                                if (guideMode == "one") {
                                    Text(
                                        stringResource(R.string.model_guide_assist_question),
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    Text(
                                        stringResource(R.string.model_guide_single_help),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                showGuide = false
                                                model.command("model.guide", json(
                                                    "baseUrl" to service, "model" to name, "mode" to "one",
                                                    "providerId" to providerId, "providerName" to providerName,
                                                    "assistEnabled" to false, "assistModel" to "",
                                                ))
                                            },
                                            enabled = enabled && serviceSaved && name.isNotBlank(),
                                            modifier = Modifier.weight(1f),
                                        ) { Text(stringResource(R.string.model_guide_no)) }
                                        Button(
                                            onClick = {
                                                showGuide = false
                                                model.command("model.guide", json(
                                                    "baseUrl" to service, "model" to name, "mode" to "one",
                                                    "providerId" to providerId, "providerName" to providerName,
                                                    "assistEnabled" to true, "assistModel" to "",
                                                ))
                                            },
                                            enabled = enabled && serviceSaved && name.isNotBlank(),
                                            modifier = Modifier.weight(1f),
                                        ) { Text(stringResource(R.string.model_guide_yes)) }
                                    }
                                    TextButton(onClick = { guideStep = 1 }) { Text("上一步") }
                                } else {
                                    EditorField(
                                        stringResource(R.string.model_guide_secondary),
                                        guideSecondary,
                                        { guideSecondary = it },
                                        500,
                                        supporting = stringResource(R.string.model_guide_secondary_help),
                                    )
                                    if (model.availableModels.isNotEmpty()) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            for (value in model.availableModels.take(12)) {
                                                FilterChip(
                                                    selected = value == guideSecondary,
                                                    onClick = { guideSecondary = value },
                                                    enabled = enabled,
                                                    label = { Text(value) },
                                                )
                                            }
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        TextButton(onClick = { guideStep = 1 }) { Text("上一步") }
                                        Button(
                                            onClick = {
                                                showGuide = false
                                                model.command("model.guide", json(
                                                    "baseUrl" to service, "model" to name, "mode" to "two",
                                                    "providerId" to providerId, "providerName" to providerName,
                                                    "assistEnabled" to true, "assistModel" to guideSecondary,
                                                ))
                                            },
                                            enabled = enabled && serviceSaved && name.isNotBlank() && guideSecondary.isNotBlank(),
                                        ) { Text(stringResource(R.string.model_guide_save)) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (test) {
        AlertDialog(
            onDismissRequest = { test = false },
            title = { Text("测试模型接口？") },
            text = { Text("将向 $service 的 $selected 发送一条模拟测试消息，服务商可能按用量计费") },
            confirmButton = {
                Button(onClick = { test = false; model.command("model.test", json("memory" to memory)) }) { Text("开始测试") }
            },
            dismissButton = { TextButton(onClick = { test = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun AssistSettings(model: PocketViewModel, enabled: Boolean, serviceSaved: Boolean) {
    val saved = model.assistSettings
    val title = saved.optJSONObject("title") ?: JSONObject()
    val suggest = saved.optJSONObject("suggest") ?: JSONObject()
    val complete = saved.optJSONObject("complete") ?: JSONObject()
    var titleEnabled by rememberSaveable { mutableStateOf(title.optBoolean("enabled")) }
    var suggestEnabled by rememberSaveable { mutableStateOf(suggest.optBoolean("enabled")) }
    var completeEnabled by rememberSaveable { mutableStateOf(complete.optBoolean("enabled")) }
    var titleModel by rememberSaveable { mutableStateOf(title.optString("model")) }
    var suggestModel by rememberSaveable { mutableStateOf(suggest.optString("model")) }
    var completeModel by rememberSaveable { mutableStateOf(complete.optString("model")) }
    val characterKey = model.currentCharacter?.key
    val prompts = remember(characterKey, model.assistSettings) { model.assistPrompts }
    val globalPrompts = prompts.getJSONObject("global")
    val characterPrompts = prompts.getJSONObject("character")
    var titleGlobal by rememberSaveable { mutableStateOf(globalPrompts.optString("title")) }
    var suggestGlobal by rememberSaveable { mutableStateOf(globalPrompts.optString("suggest")) }
    var completeGlobal by rememberSaveable { mutableStateOf(globalPrompts.optString("complete")) }
    var titleCharacter by rememberSaveable(characterKey) { mutableStateOf(characterPrompts.optString("title")) }
    var suggestCharacter by rememberSaveable(characterKey) { mutableStateOf(characterPrompts.optString("suggest")) }
    var completeCharacter by rememberSaveable(characterKey) { mutableStateOf(characterPrompts.optString("complete")) }
    LaunchedEffect(saved) {
        titleEnabled = saved.optJSONObject("title")?.optBoolean("enabled") == true
        suggestEnabled = saved.optJSONObject("suggest")?.optBoolean("enabled") == true
        completeEnabled = saved.optJSONObject("complete")?.optBoolean("enabled") == true
        titleModel = saved.optJSONObject("title")?.optString("model").orEmpty()
        suggestModel = saved.optJSONObject("suggest")?.optString("model").orEmpty()
        completeModel = saved.optJSONObject("complete")?.optString("model").orEmpty()
    }

    Section(
        title = "3. 对话辅助",
        detail = "留空跟随聊天模型，回复补全会发送草稿",
        tip = "开启「回复补全」后，你正在输入但尚未发送的草稿会实时发给所选模型，且会产生额外用量",
        tipRich = true,
    ) {
        Text(stringResource(R.string.reply_speed_style), style = MaterialTheme.typography.titleSmall)
        val speeds = listOf("fast" to R.string.reply_fast, "slow" to R.string.reply_slow)
        for (group in listOf(false, true)) {
            Text(stringResource(if (group) R.string.reply_group else R.string.reply_direct), style = MaterialTheme.typography.titleSmall)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                speeds.forEachIndexed { index, (value, label) ->
                    SegmentedButton(
                        selected = value == if (group) model.groupSpeed else model.directSpeed,
                        onClick = { model.setReplySpeed(group, value) },
                        shape = SegmentedButtonDefaults.itemShape(index, speeds.size),
                        icon = {},
                    ) { Text(stringResource(label)) }
                }
            }
        }
        Text(stringResource(R.string.reply_speed_help), style = MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        AssistOption("自动生成标题", titleEnabled, { titleEnabled = it }, titleModel, { titleModel = it }, model.availableModels, enabled, titleGlobal, { titleGlobal = it }, titleCharacter, { titleCharacter = it }, characterKey != null)
        HorizontalDivider()
        AssistOption("回复推荐", suggestEnabled, { suggestEnabled = it }, suggestModel, { suggestModel = it }, model.availableModels, enabled, suggestGlobal, { suggestGlobal = it }, suggestCharacter, { suggestCharacter = it }, characterKey != null)
        HorizontalDivider()
        AssistOption("回复补全", completeEnabled, { completeEnabled = it }, completeModel, { completeModel = it }, model.availableModels, enabled, completeGlobal, { completeGlobal = it }, completeCharacter, { completeCharacter = it }, characterKey != null)
        FilledTonalButton(
            onClick = { model.command("model.list") },
            enabled = enabled && serviceSaved,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("检索可用模型") }
        Button(
            onClick = {
                model.saveAssistSettings(json(
                    "title" to json("enabled" to titleEnabled, "model" to titleModel.trim()),
                    "suggest" to json("enabled" to suggestEnabled, "model" to suggestModel.trim()),
                    "complete" to json("enabled" to completeEnabled, "model" to completeModel.trim()),
                ), json(
                    "global" to json("title" to titleGlobal, "suggest" to suggestGlobal, "complete" to completeGlobal),
                    "character" to json("title" to titleCharacter, "suggest" to suggestCharacter, "complete" to completeCharacter),
                ))
            },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("保存") }
    }
}

@Composable
private fun AssistOption(
    label: String,
    active: Boolean,
    setActive: (Boolean) -> Unit,
    selectedModel: String,
    setModel: (String) -> Unit,
    availableModels: List<String>,
    enabled: Boolean,
    globalPrompt: String,
    setGlobalPrompt: (String) -> Unit,
    characterPrompt: String,
    setCharacterPrompt: (String) -> Unit,
    hasCharacter: Boolean,
) {
    var promptsExpanded by rememberSaveable { mutableStateOf(false) }
    Toggle(label, active, enabled, update = setActive)
    EditorField("$label 模型", selectedModel, setModel, 500, placeholder = "留空跟随文字聊天模型")
    if (availableModels.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(selected = selectedModel.isEmpty(), onClick = { setModel("") }, label = { Text("跟随聊天模型") }, enabled = enabled)
            for (value in availableModels) {
                FilterChip(selected = selectedModel == value, onClick = { setModel(value) }, label = { Text(value) }, enabled = enabled)
            }
        }
    }
    TextButton(onClick = { promptsExpanded = !promptsExpanded }) {
        Text(if (promptsExpanded) "收起提示词" else "编辑提示词")
    }
    if (promptsExpanded) {
        Text("生成时先应用全局提示词，再叠加当前角色提示词", style = MaterialTheme.typography.bodySmall)
        EditorField("全局提示词", globalPrompt, setGlobalPrompt, 2000, multiline = true, supporting = "${globalPrompt.length}/2000")
        if (hasCharacter) {
            EditorField("当前角色提示词", characterPrompt, setCharacterPrompt, 2000, multiline = true, supporting = "${characterPrompt.length}/2000")
        }
    }
}

@Composable
private fun RealitySettings(model: PocketViewModel, id: String, enabled: Boolean) {
    val source = model.reality
    var selected by remember(id, model.foreground) { mutableStateOf<Set<RealityOption>>(source.options(id)) }
    var denied by rememberSaveable(id) { mutableStateOf(false) }
    var pending by rememberSaveable(id) { mutableStateOf<RealityOption?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        pending?.let { option ->
            source.update(id, option, granted)
            selected = source.options(id)
            denied = option !in selected
        }
        pending = null
    }
    Section(stringResource(R.string.reality_heading), stringResource(R.string.reality_summary),
        tip = stringResource(R.string.reality_tip)) {
        Text(stringResource(R.string.reality_intro), style = MaterialTheme.typography.bodySmall)
        for (option in RealityOption.entries) {
            val available = (option == RealityOption.TIME || RealityOption.TIME in selected) &&
                (option != RealityOption.WEATHER || RealityOption.CITY in selected)
            Toggle(stringResource(option.label), option in selected, enabled && available && pending == null) { checked ->
                denied = false
                if (checked && option.permission != null && !source.allowed(option)) {
                    pending = option
                    permission.launch(option.permission)
                } else {
                    source.update(id, option, checked)
                    selected = source.options(id)
                }
            }
        }
        if (denied) Text(stringResource(R.string.reality_denied), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ProactiveSettings(model: PocketViewModel, enabled: Boolean, numbered: Boolean = true) {
    val context = LocalContext.current
    var showPermissionHelp by rememberSaveable { mutableStateOf(false) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        showPermissionHelp = !granted || !PocketNotices.careAllowed(context)
        model.enableCareNotifications(!showPermissionHelp)
    }
    val characterKey = model.currentCharacter?.key
    val proactive = model.state?.details?.optJSONObject("proactive")
    val config = proactive?.optJSONObject("config") ?: JSONObject()
    var messagingEnabled by rememberSaveable(characterKey) { mutableStateOf(config.optBoolean("messagingEnabled", config.optBoolean("enabled"))) }
    var followupEnabled by rememberSaveable(characterKey) { mutableStateOf(config.optBoolean("followupEnabled", true)) }
    var checkInEnabled by rememberSaveable(characterKey) { mutableStateOf(config.optBoolean("checkInEnabled")) }
    var careEnabled by rememberSaveable(characterKey) { mutableStateOf(config.optBoolean("careEnabled", config.optBoolean("enabled"))) }
    var minHours by rememberSaveable(characterKey) { mutableStateOf(config.optDouble("minHours", 2.0).toString()) }
    var maxHours by rememberSaveable(characterKey) { mutableStateOf(config.optDouble("maxHours", 6.0).toString()) }
    var quietStart by rememberSaveable(characterKey) { mutableStateOf(config.optInt("quietStart", 23).toString()) }
    var quietEnd by rememberSaveable(characterKey) { mutableStateOf(config.optInt("quietEnd", 8).toString()) }
    var maxUnanswered by rememberSaveable(characterKey) { mutableStateOf(config.optInt("maxUnanswered", 2).toString()) }
    val minimum = minHours.toDoubleOrNull()
    val maximum = maxHours.toDoubleOrNull()
    val start = quietStart.toIntOrNull()
    val end = quietEnd.toIntOrNull()
    val unanswered = maxUnanswered.toIntOrNull()
    val valid = minimum != null && maximum != null && minimum in 0.5..24.0 && maximum in 0.5..24.0 && minimum <= maximum &&
        start != null && start in 0..23 && end != null && end in 0..23 && unanswered != null && unanswered in 1..100

    Section(
        title = if (numbered) "4. 主动消息发送" else stringResource(R.string.reality_messages),
        detail = "消耗聊天模型用量",
        tip = "由角色主动发起问候，消息会显示在陪伴页与悬浮窗，也可通过后台通知送达",
        tipRich = true,
    ) {
        val allowed = PocketNotices.careAllowed(context)
        Toggle("后台关心通知", model.careNotifications && allowed, enabled) { checked ->
            if (checked && android.os.Build.VERSION.SDK_INT >= 33 && !PocketNotices.allowed(context)) {
                permissions.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            } else {
                showPermissionHelp = checked && !allowed
                model.enableCareNotifications(checked && allowed)
            }
        }
        if (!allowed && (model.careNotifications || showPermissionHelp)) {
            Text("请在系统设置中允许 Desket Pocket 发送通知，并开启「主动关心」通知类别", style = MaterialTheme.typography.bodySmall)
        }
        if (characterKey == null || model.state == null) {
            Text("启动角色后可设置该角色的主动关心", style = MaterialTheme.typography.bodySmall)
        } else {
            Toggle("主动消息发送", messagingEnabled, enabled) { messagingEnabled = it }
            Toggle("对话后主动补充", followupEnabled, enabled && messagingEnabled) { followupEnabled = it }
            Toggle("长时间未回复时主动跟进", checkInEnabled, enabled && messagingEnabled) { checkInEnabled = it }
            Text("角色会根据话题在约半小时、一小时或三小时后考虑跟进，你回复后自动取消", style = MaterialTheme.typography.bodySmall)
            Toggle("日常主动关心", careEnabled, enabled && messagingEnabled) { careEnabled = it }
            val binding = proactive?.optJSONObject("activeSession")
            val sessions = model.state?.details?.rows("sessions").orEmpty()
            val labels = listOf("跟随最近使用的会话") + sessions.map { it.optString("title").ifBlank { "新会话" } }
            val selected = if (binding?.optString("mode") == "manual") {
                sessions.indexOfFirst { it.optString("id") == binding.optString("id") } + 1
            } else 0
            ModelMenu("主动消息会话", labels[selected], labels, enabled) { index ->
                val target = sessions.getOrNull(index - 1)
                val params = if (target == null) json("mode" to "last-used")
                    else json("mode" to "manual", "id" to target.getString("id"))
                model.command("session.active", params)
            }
            EditorField("日常关心最短间隔（小时）", minHours, { minHours = it }, 5, keyboardType = KeyboardType.Decimal, supporting = "0.5–24 小时")
            EditorField("日常关心最长间隔（小时）", maxHours, { maxHours = it }, 5, keyboardType = KeyboardType.Decimal, supporting = "0.5–24 小时，且不小于最短间隔")
            EditorField("免打扰开始（北京时间）", quietStart, { quietStart = it }, 2, keyboardType = KeyboardType.Number, supporting = "整点 0–23")
            EditorField("免打扰结束（北京时间）", quietEnd, { quietEnd = it }, 2, keyboardType = KeyboardType.Number, supporting = "整点 0–23，起止相同表示全天免打扰")
            EditorField("连续未回复上限", maxUnanswered, { maxUnanswered = it }, 3, keyboardType = KeyboardType.Number, supporting = "1–100 次")
            val next = proactive?.optLong("next", 0L) ?: 0L
            if (next > 0) {
                val nextTime = Instant.ofEpochMilli(next).atZone(ZoneId.of("Asia/Shanghai")).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                Text("下次检查：$nextTime（北京时间）", style = MaterialTheme.typography.bodySmall)
            }
            val reason = proactive?.optString("reason").orEmpty()
            val lastResult = proactive?.optString("lastResult").orEmpty()
            if (reason.isNotBlank()) Text("当前状态：$reason", style = MaterialTheme.typography.bodySmall)
            if (lastResult.isNotBlank()) Text("上次结果：$lastResult", style = MaterialTheme.typography.bodySmall)
            Button(
                onClick = { model.command("proactive.save", json("messagingEnabled" to messagingEnabled, "followupEnabled" to followupEnabled, "checkInEnabled" to checkInEnabled, "careEnabled" to careEnabled, "minHours" to minimum, "maxHours" to maximum, "quietStart" to start, "quietEnd" to end, "maxUnanswered" to unanswered)) },
                enabled = enabled && valid,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("保存") }
        }
    }
}
