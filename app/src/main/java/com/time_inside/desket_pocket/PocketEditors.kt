@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.time_inside.desket_pocket

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.cos
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun EditorField(label: String, value: String, update: (String) -> Unit, limit: Int, multiline: Boolean = false, secret: Boolean = false) {
    OutlinedTextField(value, { if (it.length <= limit) update(it) }, label = { Text(label) }, modifier = Modifier.fillMaxWidth(),
        singleLine = !multiline, maxLines = if (multiline) 6 else 1,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None)
}

@Composable
private fun Toggle(label: String, value: Boolean, update: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value, role = Role.Checkbox, onValueChange = update),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Checkbox(checked = value, onCheckedChange = null)
        Text(label)
    }
}

@Composable
private fun DeleteDialog(label: String, selected: String?, dismiss: () -> Unit, confirm: (String) -> Unit) {
    if (selected == null) return
    AlertDialog(onDismissRequest = dismiss, title = { Text("删除$label？") }, text = { Text("此操作会移除本机保存的$label。") },
        confirmButton = { TextButton(onClick = { confirm(selected) }) { Text("确认删除") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } })
}

@Composable
internal fun SessionsPage(model: PocketViewModel, pocket: PocketState, onSelected: () -> Unit) {
    val enabled = model.foreground && !model.busy
    val active = pocket.details.optJSONObject("session")?.optString("id")
    val rows = pocket.details.rows("sessions")
    var title by rememberSaveable { mutableStateOf("") }
    var edit by rememberSaveable { mutableStateOf<String?>(null) }
    var delete by rememberSaveable { mutableStateOf<String?>(null) }
    var summary by rememberSaveable { mutableStateOf("") }
    var pinned by rememberSaveable { mutableStateOf(false) }
    var archived by rememberSaveable { mutableStateOf(false) }
    var policy by rememberSaveable { mutableStateOf("timeline") }
    PageBody {
        EditorField("新会话名称", title, { title = it }, 80)
        Button(onClick = { if (model.command("session.create", json("title" to title))) { title = ""; onSelected() } }, enabled = enabled) { Text("新建会话") }
        for (session in rows) {
            val id = session.getString("id")
            val states = buildList {
                add("${session.optInt("messageCount")} 条消息")
                if (id == active) add("当前")
                if (session.optBoolean("pinned")) add("置顶")
                if (session.optBoolean("archived")) add("已归档")
            }
            Section(session.getString("title"), states.joinToString(" · ")) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action("打开", enabled) { if (model.command("session.select", json("id" to id))) onSelected() }
                    Action("设置", enabled) {
                        edit = id
                        title = session.getString("title")
                        summary = session.optString("summary")
                        pinned = session.optBoolean("pinned")
                        archived = session.optBoolean("archived")
                        policy = session.optString("memoryPolicy", "timeline")
                    }
                    Action("删除", enabled && rows.size > 1) { delete = id }
                }
            }
        }
    }
    edit?.let { id ->
        AlertDialog(onDismissRequest = { edit = null; title = "" }, title = { Text("会话设置") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                EditorField("会话名称", title, { title = it }, 80)
                EditorField("会话摘要", summary, { summary = it }, 2000, multiline = true)
                Toggle("置顶", pinned) { pinned = it }
                Toggle("归档", archived) { archived = it }
                Text("记忆范围")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((value, label) in listOf("timeline" to "时间线", "isolated" to "隔离", "global" to "全局")) {
                        FilterChip(selected = value == policy, onClick = { policy = value }, label = { Text(label) })
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = {
            if (model.command("session.update", json("id" to id, "patch" to json("title" to title, "summary" to summary,
                    "pinned" to pinned, "archived" to archived, "memoryPolicy" to policy)))) { edit = null; title = "" }
        }, enabled = enabled && title.isNotBlank()) { Text("保存") } }, dismissButton = { TextButton(onClick = { edit = null; title = "" }) { Text("取消") } })
    }
    DeleteDialog("会话", delete, { delete = null }) { id -> if (model.command("session.delete", json("id" to id))) delete = null }
}

@Composable
internal fun MemoryPage(model: PocketViewModel, pocket: PocketState) {
    var query by rememberSaveable { mutableStateOf("") }
    var draft by rememberSaveable { mutableStateOf("") }
    var pinned by rememberSaveable { mutableStateOf(false) }
    var delete by rememberSaveable { mutableStateOf<String?>(null) }
    var edit by rememberSaveable { mutableStateOf<String?>(null) }
    var editedText by rememberSaveable { mutableStateOf("") }
    var editedPinned by rememberSaveable { mutableStateOf(false) }
    val enabled = model.foreground && !model.busy
    PageBody {
        pocket.details.optJSONObject("memorySettings")?.let { settings ->
            Section("自动整理", "${settings.optInt("pending")} 条待整理消息") {
                Toggle("记录待整理内容", settings.optBoolean("automatic")) {
                    if (enabled) model.command("memory.settings", json("enabled" to it))
                }
                Action("整理待处理记忆", enabled && settings.optInt("pending") > 0) { model.command("memory.extract") }
            }
        }
        Section("召回预览") {
            EditorField("输入关键词或一句话", query, { query = it }, 2000)
            Action("查找记忆", enabled) { model.command("memory.list", json("query" to query.trim())) }
        }
        Section("记住一件事") {
            EditorField("记忆内容", draft, { draft = it }, 2000, multiline = true)
            Toggle("置顶", pinned) { pinned = it }
            Button(onClick = {
                if (model.command("memory.add", json("text" to draft, "pinned" to pinned))) { draft = ""; pinned = false }
            }, enabled = enabled && draft.isNotBlank()) { Text("保存记忆") }
        }
        val rows = pocket.details.rows("memories")
        if (rows.isEmpty()) Text("暂无匹配的长期记忆")
        for (row in rows) Section(row.getString("text"), row.optString("categoryName") + if (row.optBoolean("pinned")) " · 已置顶" else "") {
            if (row.optBoolean("conflict")) Text("与其他记忆存在冲突", color = MaterialTheme.colorScheme.error)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("编辑", enabled) {
                    edit = row.getString("id")
                    editedText = row.getString("text")
                    editedPinned = row.optBoolean("pinned")
                }
                Action("忘记", enabled) { delete = row.getString("id") }
            }
        }
    }
    edit?.let { id -> AlertDialog(onDismissRequest = { edit = null }, title = { Text("编辑记忆") }, text = {
        Column {
            EditorField("记忆内容", editedText, { editedText = it }, 600, multiline = true)
            Toggle("置顶", editedPinned) { editedPinned = it }
        }
    }, confirmButton = { TextButton(onClick = {
        if (model.command("memory.update", json("id" to id, "text" to editedText, "pinned" to editedPinned))) edit = null
    }, enabled = enabled && editedText.isNotBlank()) { Text("保存") } },
        dismissButton = { TextButton(onClick = { edit = null }) { Text("取消") } }) }
    DeleteDialog("记忆", delete, { delete = null }) { id -> if (model.command("memory.delete", json("id" to id))) delete = null }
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
    val enabled = model.foreground && !model.busy
    fun load(row: JSONObject?) {
        title = row?.optString("title").orEmpty()
        at = row?.optString("when") ?: LocalDateTime.now(ZoneId.of("Asia/Shanghai")).plusHours(1).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"))
        lead = (row?.optInt("remindMinutes") ?: 0).toString()
        annual = row?.optBoolean("annual") == true
        active = row?.optBoolean("enabled", true) ?: true
        edit = row?.getString("id") ?: ""
    }
    PageBody {
        if (!PocketNotices.allowed(context) && android.os.Build.VERSION.SDK_INT >= 33) {
            Action("开启系统通知", enabled) { permissions.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
        }
        Button(onClick = { load(null) }, enabled = enabled) { Text("添加事件") }
        val events = pocket.details.rows("events")
        if (events.isEmpty()) Text("暂无重要事件")
        for (event in events.sortedBy { it.optString("when") }) Section(event.getString("title"),
            "${event.getString("when").replace('T', ' ')} · 北京时间" + if (event.optBoolean("annual")) " · 每年" else "") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("编辑", enabled) { load(event) }
                Action("删除", enabled) { delete = event.getString("id") }
            }
        }
    }
    edit?.let { id ->
        AlertDialog(onDismissRequest = { edit = null }, title = { Text("重要事件") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                EditorField("事件名称", title, { title = it }, 160)
                EditorField("日期时间 · YYYY-MM-DDTHH:mm", at, { at = it }, 16)
                EditorField("提前提醒（分钟）", lead, { lead = it }, 5)
                Toggle("每年重复", annual) { annual = it }
                Toggle("启用提醒", active) { active = it }
            }
        }, confirmButton = { TextButton(onClick = {
            if (model.command("event.save", json("id" to id, "title" to title, "when" to at, "annual" to annual,
                    "remindMinutes" to lead.toIntOrNull(), "enabled" to active, "generate" to false))) edit = null
        }, enabled = enabled && title.isNotBlank() && at.length == 16 && lead.toIntOrNull() != null) { Text("保存") } },
            dismissButton = { TextButton(onClick = { edit = null }) { Text("取消") } })
    }
    DeleteDialog("事件", delete, { delete = null }) { id -> if (model.command("event.delete", json("id" to id))) delete = null }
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
        androidx.compose.runtime.LaunchedEffect(edit, selected) {
            title = selected.optString("title")
            content = selected.optString("content")
            keywords = selected.optJSONArray("keywords").strings().joinToString("，")
            always = selected.optBoolean("always")
            active = selected.optBoolean("enabled")
            loaded = true
        }
    }
    PageBody {
        Section("个人世界书", "当前上下文预算 ${book.optInt("budget")} 字") {
            Toggle("启用个人世界书", book.optBoolean("enabled")) { if (enabled) model.command("book.settings", json("enabled" to it)) }
        }
        Button(onClick = { title = ""; content = ""; keywords = ""; always = false; active = true; edit = ""; loaded = true }, enabled = enabled) {
            Text("新增条目")
        }
        for (entry in book.rows("entries")) Section(entry.getString("title"), if (entry.optBoolean("enabled")) "启用" else "停用") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("编辑", enabled) {
                    val id = entry.getString("id")
                    if (model.command("book.entry", json("id" to id))) { loaded = false; edit = id }
                }
                Action("删除", enabled) { delete = entry.getString("id") }
            }
        }
    }
    edit?.let { id ->
        if (loaded) AlertDialog(onDismissRequest = { edit = null }, title = { Text("世界书条目") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                EditorField("标题", title, { title = it }, 100)
                EditorField("内容", content, { content = it }, 6000, multiline = true)
                EditorField("关键词 · 用逗号分隔", keywords, { keywords = it }, 2000)
                Toggle("常驻条目", always) { always = it }
                Toggle("启用条目", active) { active = it }
            }
        }, confirmButton = { TextButton(onClick = {
            val terms = keywords.split(',', '，').map(String::trim).filter(String::isNotEmpty)
            if (model.command("book.save", json("id" to id, "title" to title, "content" to content,
                    "keywords" to JSONArray(terms), "always" to always, "enabled" to active))) edit = null
        }, enabled = enabled && title.isNotBlank() && content.isNotBlank() && (always || keywords.isNotBlank())) { Text("保存") } },
            dismissButton = { TextButton(onClick = { edit = null }) { Text("取消") } })
    }
    DeleteDialog("条目", delete, { delete = null }) { id -> if (model.command("book.delete", json("id" to id))) delete = null }
}

@Composable
internal fun ArchivePage(model: PocketViewModel, pocket: PocketState, onPreferences: () -> Unit, onRelations: () -> Unit) {
    val character = pocket.details.optJSONObject("character") ?: return
    val identity = character.optJSONObject("identity") ?: JSONObject()
    var source by rememberSaveable { mutableStateOf(false) }
    PageBody {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Action("当前有效资料", source) { source = false }
            Action("角色包原文", !source) { source = true }
        }
        Section(identity.optString("name", pocket.name), character.optString("version")) {
            Text(identity.optString("summary"))
            val aliases = identity.optJSONArray("aliases").strings()
            if (aliases.isNotEmpty()) Text(aliases.joinToString("、"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("相处方式", onClick = onPreferences)
                Action("人物关系网", onClick = onRelations)
            }
        }
        if (!source) {
            val preferences = character.optJSONObject("preferences") ?: JSONObject()
            val personal = listOf("称呼" to "address", "相处关系" to "relationship", "口头禅" to "catchphrase", "备注" to "notes")
                .mapNotNull { (label, key) -> preferences.optString(key).takeIf { it.isNotBlank() }?.let { "$label · $it" } }
            if (personal.isNotEmpty()) Section("个人设置") { personal.forEach { Text(it) } }
        }
        val style = character.optJSONArray("styleRules").strings()
        if (style.isNotEmpty()) Section("性格与表达") { style.forEach { Text(it) } }
        val facts = character.rows("facts")
        if (facts.isNotEmpty()) Section("原作事实") {
            for (fact in facts) Text(fact.optString("text"))
        }
        if (model.archiveDocuments.isNotEmpty()) Section("随包文档") {
            var query by rememberSaveable { mutableStateOf("") }
            EditorField("搜索文档", query, { query = it }, 120)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (document in model.archiveDocuments.filter { it.title.contains(query, true) || it.relative.contains(query, true) }) {
                    Action(document.title, model.foreground && !model.busy) { model.command("archive.read", json("id" to document.id)) }
                }
            }
        }
    }
    model.archiveDocument?.let { (title, body) -> AlertDialog(onDismissRequest = model::closeDocument, title = { Text(title) },
        text = { SelectionContainer { Text(body, Modifier.verticalScroll(rememberScrollState())) } },
        confirmButton = { TextButton(onClick = model::closeDocument) { Text("关闭") } }) }
}

@Composable
internal fun RelationsPage(pocket: PocketState) {
    val character = pocket.details.optJSONObject("character") ?: return
    val rows = character.rows("relationships")
    var selected by rememberSaveable(pocket.name) { mutableStateOf(0) }
    PageBody {
        Section(pocket.name) {
            if (rows.isEmpty()) Text("当前角色包暂无已收录的关系")
            if (rows.isNotEmpty()) RelationshipPreview(rows.take(14), selected) { selected = it }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((index, row) in rows.withIndex()) {
                    val name = row.optString("name", row.optString("id"))
                    FilterChip(selected = selected == index, onClick = { selected = index }, label = { Text(name) })
                }
            }
        }
        rows.getOrNull(selected)?.let { row ->
            Section(row.optString("name"), row.optString("relation", row.optString("relationship"))) {
                Text(row.optString("summary", row.optString("description", row.optString("note"))))
            }
        }
    }
}

private fun relationshipPoint(index: Int, count: Int, center: Offset): Offset {
    val radius = minOf(center.x, center.y) * .75f
    val angle = index * Math.PI * 2 / count - Math.PI / 2
    return center + Offset(cos(angle).toFloat() * radius, sin(angle).toFloat() * radius)
}

@Composable
private fun RelationshipPreview(rows: List<JSONObject>, selection: Int, select: (Int) -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.outline
    val dot = MaterialTheme.colorScheme.surface
    Canvas(Modifier.fillMaxWidth().height(180.dp).pointerInput(rows.size) {
        detectTapGestures { tap ->
            val center = Offset(size.width / 2f, size.height / 2f)
            val nearest = rows.indices.minByOrNull { (relationshipPoint(it, rows.size, center) - tap).getDistance() }
            if (nearest != null && (relationshipPoint(nearest, rows.size, center) - tap).getDistance() <= 30.dp.toPx()) select(nearest)
        }
    }) {
        for (index in rows.indices) {
            val point = relationshipPoint(index, rows.size, center)
            drawLine(if (index == selection) accent else muted.copy(alpha = .45f), center, point, if (index == selection) 3.dp.toPx() else 1.dp.toPx())
            drawCircle(if (index == selection) accent else muted, 11.dp.toPx(), point)
            drawCircle(dot, 3.dp.toPx(), point)
        }
        drawCircle(accent, 16.dp.toPx(), center)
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
    PageBody {
        EditorField("称呼", address, { address = it }, 80)
        EditorField("相处关系", relationship, { relationship = it }, 200)
        EditorField("口头禅", catchphrase, { catchphrase = it }, 120)
        EditorField("备注", notes, { notes = it }, 600, multiline = true)
        Button(onClick = { model.command("character.preferences", json("address" to address, "relationship" to relationship,
            "catchphrase" to catchphrase, "notes" to notes)) }, enabled = model.foreground && !model.busy) { Text("保存角色设置") }
    }
}

@Composable
internal fun ModelPage(model: PocketViewModel) {
    val saved = model.modelSettings
    var address by rememberSaveable { mutableStateOf(saved.optString("baseUrl")) }
    var name by rememberSaveable { mutableStateOf(saved.optString("model")) }
    var memoryModel by rememberSaveable { mutableStateOf(saved.optString("memoryModel")) }
    var key by androidx.compose.runtime.remember { mutableStateOf("") }
    var active by rememberSaveable { mutableStateOf(saved.optBoolean("enabled")) }
    var clear by rememberSaveable { mutableStateOf(false) }
    var memory by rememberSaveable { mutableStateOf(false) }
    var test by rememberSaveable { mutableStateOf(false) }
    val service = saved.optString("baseUrl")
    val serviceSaved = service.isNotBlank() && service == address.trim().trimEnd('/') && key.isEmpty() && !clear
    val selected = saved.optString(if (memory) "memoryModel" else "model")
    val enabled = model.foreground && !model.busy
    androidx.compose.runtime.LaunchedEffect(saved) {
        key = ""
        clear = false
    }
    PageBody {
        Section("API 服务", "OpenAI 兼容 Chat Completions") {
            EditorField("API 地址", address, { address = it }, 500)
            EditorField(if (saved.optBoolean("hasKey")) "API Key · 已保存" else "API Key", key, { key = it }, 4000, secret = true)
            if (saved.optBoolean("hasKey")) Toggle("清除已保存密钥", clear) { clear = it }
            Button(onClick = { model.command("model.save", json("baseUrl" to address, "model" to saved.optString("model"),
                "apiKey" to key, "memoryModel" to saved.optString("memoryModel"), "enabled" to saved.optBoolean("enabled"),
                "clear" to clear)) }, enabled = enabled && !(clear && key.isNotEmpty())) { Text("保存服务") }
        }
        Section("用途配置", if (serviceSaved) service else "请先保存 API 服务") {
            Toggle("启用文字聊天模型", active) { active = it }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!memory, { memory = false }, { Text("文字聊天") })
                FilterChip(memory, { memory = true }, { Text("记忆总结") })
            }
            if (memory) EditorField("记忆总结模型", memoryModel, { memoryModel = it }, 500)
            else EditorField("文字聊天模型", name, { name = it }, 500)
            Action("检索可用模型", enabled && serviceSaved) { model.command("model.list") }
            Button(onClick = { model.command("model.save", json("baseUrl" to service, "model" to name, "apiKey" to "",
                "memoryModel" to memoryModel, "enabled" to active, "clear" to false)) }, enabled = enabled && serviceSaved) { Text("保存用途配置") }
            Action("测试接口", enabled && serviceSaved && selected.isNotBlank() && selected == (if (memory) memoryModel else name).trim()) { test = true }
        }
        if (serviceSaved && model.availableModels.isNotEmpty()) Section("可用模型") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (value in model.availableModels) {
                    FilterChip(selected = value == if (memory) memoryModel else name,
                        onClick = { if (memory) memoryModel = value else name = value },
                        enabled = enabled, label = { Text(value) })
                }
            }
        }
    }
    if (test) AlertDialog(onDismissRequest = { test = false }, title = { Text("测试接口？") },
        text = { Text("向 $service 的 $selected 发送一条模拟消息。服务商可能按用量计费。") },
        confirmButton = { TextButton(onClick = { test = false; model.command("model.test", json("memory" to memory)) }) { Text("开始测试") } },
        dismissButton = { TextButton(onClick = { test = false }) { Text("取消") } })
}
