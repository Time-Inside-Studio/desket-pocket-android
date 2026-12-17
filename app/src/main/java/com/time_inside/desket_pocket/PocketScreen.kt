package com.time_inside.desket_pocket

import android.os.Build
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
internal fun PocketScreen(model: PocketViewModel) {
    PocketTheme { PocketWorkspace(model) }
}

@Composable
internal fun PocketTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val colors = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && dark -> dynamicDarkColorScheme(context)
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = colors, content = content)
}

@Composable
internal fun ChatPage(model: PocketViewModel, pocket: PocketState, onSessions: () -> Unit) {
    var draft by rememberSaveable { mutableStateOf("") }
    val history = rememberLazyListState()
    val enabled = model.foreground && !model.busy
    val send = { if (draft.isNotBlank() && model.send(draft)) draft = "" }
    val older = pocket.details.optJSONArray("historyPage")
    val rows = if (older == null) pocket.messages else List(older.length()) { index ->
        val row = older.getJSONObject(index)
        ChatLine(row.getString("id"), row.getString("role") == "user", row.getString("text"))
    }
    var offset by rememberSaveable(pocket.details.optJSONObject("session")?.optString("id")) { mutableStateOf(0) }
    LaunchedEffect(rows.lastOrNull()?.id) { if (rows.isNotEmpty()) history.scrollToItem(rows.size) }
    Column(Modifier.fillMaxSize().imePadding()) {
        LazyColumn(state = history, modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "session") {
                Column {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(pocket.details.optJSONObject("session")?.optString("title").orEmpty(),
                            Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        OutlinedButton(onClick = onSessions) { Text("会话") }
                    }
                    val total = pocket.details.optInt("historyTotal", pocket.details.optJSONObject("session")?.optInt("messageCount") ?: 0)
                    if (rows.size + (if (older == null) 0 else offset) < total) OutlinedButton(enabled = enabled, onClick = {
                        if (older == null) offset = 0
                        offset += rows.size
                        model.command("session.history", json("offset" to offset))
                    }) { Text("查看更早消息") }
                    if (older != null && offset > 0) OutlinedButton(enabled = enabled, onClick = {
                        offset = (offset - 24).coerceAtLeast(0)
                        model.command("session.history", json("offset" to offset))
                    }) { Text("查看较新消息") }
                    HorizontalDivider()
                }
            }
            items(rows, key = { it.id }) { line ->
                Box(Modifier.fillMaxWidth().padding(bottom = 4.dp),
                    contentAlignment = if (line.fromUser) Alignment.CenterEnd else Alignment.CenterStart) {
                    Surface(shape = MaterialTheme.shapes.large,
                        color = if (line.fromUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Text(line.text, Modifier.padding(horizontal = 14.dp, vertical = 9.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = draft, onValueChange = { if (it.length <= 1000) draft = it },
                modifier = Modifier.weight(1f), label = { Text("和伙伴说句话") }, maxLines = 3,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() }))
            Button(onClick = send, enabled = enabled && draft.isNotBlank()) { Text("发送") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun CompanionScene(model: PocketViewModel, pocket: PocketState, back: () -> Unit, chat: () -> Unit,
                            wardrobe: () -> Unit, destinations: @Composable () -> Unit) {
    val context = LocalContext.current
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
        try { context.startForegroundService(Intent(context, CompanionOverlay::class.java)) }
        catch (failure: RuntimeException) { model.overlayError("悬浮窗启动失败：${failure.localizedMessage}") }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Settings.canDrawOverlays(context)) startOverlay() else model.overlayError("开启悬浮窗需要允许在其他应用上层显示。")
    }
    Box(Modifier.fillMaxSize()) {
        LiveCharacter(model, Modifier.fillMaxSize().padding(top = if (model.showMeters) 120.dp else 52.dp, bottom = 56.dp), interactive = true)
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            Text(pocket.name, modifier = Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.titleLarge, maxLines = 1)
            FilledTonalIconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "陪伴菜单") }
        }
        if (model.showMeters) Surface(Modifier.align(Alignment.TopCenter).padding(top = 60.dp).padding(horizontal = 16.dp),
            shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Meter("饱腹", pocket.hunger, Modifier.weight(1f))
                Meter("精力", pocket.energy, Modifier.weight(1f))
                Meter("洁净", pocket.cleanliness, Modifier.weight(1f))
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showReply) Surface(onClick = { showReply = false }, shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.widthIn(max = 440.dp)) {
                Text(pocket.status, Modifier.heightIn(max = 132.dp).verticalScroll(rememberScrollState()).padding(16.dp),
                    style = MaterialTheme.typography.bodyLarge)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                Button(onClick = chat) { Text("对话") }
                OutlinedButton(onClick = wardrobe, enabled = enabled) { Text("衣柜") }
                if (model.overlayHidden) OutlinedButton(onClick = { model.setHidden(false) }) { Text("恢复悬浮") }
                OutlinedButton(onClick = {
                    if (model.floating) context.stopService(Intent(context, CompanionOverlay::class.java))
                    else if (Settings.canDrawOverlays(context)) startOverlay() else request = true
                }, enabled = enabled) { Text(if (model.floating) "关闭悬浮" else "悬浮窗") }
            }
        }
    }
    if (menu) ModalBottomSheet(onDismissRequest = { menu = false }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                for ((id, label) in listOf("feed" to "喂食", "play" to "玩耍", "rest" to if (pocket.sleeping) "唤醒" else "休息")) {
                    OutlinedButton(onClick = { menu = false; model.action(id) }, enabled = enabled) { Text(label) }
                }
            }
            MeterSwitch(model)
            destinations()
        }
    }
    if (request) AlertDialog(onDismissRequest = { request = false }, title = { Text("开启悬浮陪伴？") },
        text = { Text("允许在其他应用上层显示后，轻触角色互动，拖动调整位置，双指缩放。长按角色打开快捷菜单，可锁定、隐藏或关闭悬浮窗。") },
        confirmButton = { TextButton(onClick = {
            request = false
            try { permission.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))) }
            catch (_: RuntimeException) { model.overlayError("请在系统设置中为 Desket Pocket 开启悬浮窗权限。") }
        }) { Text("前往设置") } }, dismissButton = { TextButton(onClick = { request = false }) { Text("取消") } })
}

@Composable
internal fun LiveCharacter(model: PocketViewModel, modifier: Modifier, interactive: Boolean = false) {
    val visible = model.foreground
    AndroidView(factory = { CharacterView(it) }, modifier = modifier, update = { it.bind(model, interactive && visible) })
}

@Composable
internal fun MeterSwitch(model: PocketViewModel) {
    ListItem(headlineContent = { Text("显示状态条") }, supportingContent = { Text("饱腹、精力和洁净") },
        trailingContent = { Switch(checked = model.showMeters, onCheckedChange = null) },
        modifier = Modifier.toggleable(model.showMeters, role = Role.Switch, onValueChange = model::displayMeters))
}

@Composable
private fun Meter(name: String, value: Int, modifier: Modifier) {
    Column(modifier.padding(horizontal = 3.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text("$name $value", style = MaterialTheme.typography.labelMedium)
        LinearProgressIndicator(progress = { value.coerceIn(0, 100) / 100f }, modifier = Modifier.fillMaxWidth())
    }
}

