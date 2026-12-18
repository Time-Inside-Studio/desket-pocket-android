package com.time_inside.desket_pocket

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

@Composable
internal fun GroupChatPage(model: PocketViewModel) {
    val chat = model.groupChat
    DisposableEffect(chat) { onDispose { if (chat.record?.optString("status") == "active") chat.stop() } }
    val record = chat.record
    val entries = model.libraryEntries.groupBy { it.id }.values.map { versions ->
        versions.find { it == model.currentCharacter } ?: versions.last()
    }
    val scroll = rememberScrollState()
    LaunchedEffect(chat.current, record?.rows("lines")?.size) {
        if (chat.generating) scroll.animateScrollTo(scroll.maxValue) else scroll.scrollTo(0)
    }
    PageBody(scroll = scroll) {
        if (record == null) {
            var selection by remember(entries) { mutableStateOf(emptyList<CharacterEntry>()) }
            var topic by rememberSaveable { mutableStateOf("") }
            Section("新建共同聊天", "选择 2–4 位已安装角色。按选择顺序轮流发言，共 8 次。") {
                for (entry in entries) {
                    val selected = entry in selection
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Checkbox(selected, { selection = if (it) selection + entry else selection - entry },
                            enabled = !chat.generating && (selected || selection.size < 4))
                        CharacterAvatar(model.characterAvatars[entry.key], entry.name, selected, 40.dp)
                        Text(entry.name, Modifier.weight(1f))
                        if (selected) Text((selection.indexOf(entry) + 1).toString())
                    }
                }
                EditorField("话题", topic, { topic = it }, 500, multiline = true)
                Button({ chat.start(selection, topic) }, enabled = !chat.generating && topic.isNotBlank() && selection.size in 2..4) { Text("开始聊天") }
            }
            SectionLabel("共同记录（" + chat.sessions.size + "）")
            for (item in chat.sessions) {
                OutlinedButton({ chat.open(item.getString("id")) }, modifier = Modifier.fillMaxWidth(), enabled = !chat.generating) {
                    Text(item.getString("topic") + " · " + item.rows("participants").joinToString("、") { it.getString("name") })
                }
            }
        } else {
            val running = record.optString("status") == "active"
            val lines = record.rows("lines")
            Section(record.getString("topic"), record.rows("participants").joinToString("、") { it.getString("name") },
                if (running) "进行中" else if (record.optString("status") == "completed") "已结束" else "已中断") {
                if (!running) TextButton({ chat.open("") }, enabled = !chat.generating) { Text("返回共同记录") }
                for (line in lines) {
                    val entry = entries.find { it.id == line.optString("speaker") }
                    val name = line.getString("name")
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CharacterAvatar(entry?.let { model.characterAvatars[it.key] }, name, false, 36.dp)
                        Column {
                            Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            Text(line.getString("text"))
                        }
                    }
                }
                if (chat.generating) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (running) {
                    var text by rememberSaveable { mutableStateOf("") }
                    if (chat.waiting.isNotEmpty()) Text("等待插话：" + chat.waiting)
                    EditorField("下一句后加入", text, { text = it }, 500)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ chat.interject(text); text = "" }, enabled = text.isNotBlank() && chat.waiting.isEmpty()) { Text("插话") }
                        OutlinedButton(chat::stop) { Text("停止聊天") }
                    }
                }
            }
            if (!running && lines.isNotEmpty()) MemoryCandidate(chat, record)
            if (!running) {
                var deleting by remember { mutableStateOf(false) }
                TextButton({ deleting = true }, enabled = !chat.generating) { Text("删除本机记录") }
                if (deleting) AlertDialog(onDismissRequest = { deleting = false }, title = { Text("删除本机共同记录？") },
                    text = { Text("已确认的角色记忆和电脑记录将保留。") },
                    confirmButton = { TextButton({ deleting = false; chat.remove() }) { Text("删除") } },
                    dismissButton = { TextButton({ deleting = false }) { Text("取消") } })
            }
        }
    }
}

@Composable
private fun MemoryCandidate(chat: GroupChat, record: JSONObject) {
    val confirmed = record.optJSONArray("confirmed").strings()
    var candidate by rememberSaveable(chat.current, record.optString("candidate")) { mutableStateOf(record.optString("candidate")) }
    var targets by remember(chat.current) { mutableStateOf(emptySet<String>()) }
    Section("共同记忆", "编辑摘要并选择写入目标，确认后分别保存到各自的长期记忆。") {
        if (confirmed.isEmpty()) {
            OutlinedButton(chat::summarize, enabled = !chat.generating) { Text("生成记忆候选") }
            EditorField("记忆内容", candidate, { candidate = it }, 500, multiline = true)
        } else Text(candidate)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (person in record.rows("participants")) {
                val id = person.getString("characterId")
                FilterChip(id in targets || id in confirmed, { targets = if (id in targets) targets - id else targets + id },
                    { Text(person.getString("name") + if (id in confirmed) " · 已写入" else "") }, enabled = !chat.generating && id !in confirmed)
            }
        }
        Button({ chat.remember(candidate, targets) }, enabled = !chat.generating && candidate.isNotBlank() && (targets - confirmed.toSet()).isNotEmpty()) {
            Text("确认写入所选角色")
        }
    }
}
