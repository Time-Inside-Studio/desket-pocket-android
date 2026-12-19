package com.time_inside.desket_pocket

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import org.json.JSONArray

private val syncScopeLabels = linkedMapOf(
    "preferences" to "角色相处偏好",
    "worldbook" to "个人世界书",
    *profileScopes.toList().toTypedArray(),
    "messages" to "对话记录",
    "groups" to "多人文字记录",
    "model" to "模型设置",
    "characters" to "角色包",
    "collections" to "角色集合包",
    "credentials" to "模型密钥",
)

private val manualKinds = listOf("preferences", "worldbook", "model") + profileScopes.keys

@Composable
internal fun PocketSyncPage(model: PocketViewModel) {
    val paired = model.syncPeer.isNotBlank()
    val enabled = model.foreground && !model.busy
    val ready = enabled && !model.syncRunning && !model.syncPending && model.syncPreview.isEmpty()
    var advanced by rememberSaveable(paired) { mutableStateOf(false) }
    val review = model.syncNeedsReview
    var scopes by remember(paired, review, model.syncScopes) { mutableStateOf(model.syncScopes) }
    var automatic by remember(paired, review, model.syncAutomatic) { mutableStateOf(model.syncAutomatic) }
    val dirty = scopes != model.syncScopes || automatic != model.syncAutomatic
    var confirmForget by remember { mutableStateOf(false) }

    DisposableEffect(model, paired) {
        model.discoverPeers(!paired)
        onDispose { model.discoverPeers(false) }
    }

    PageBody {
        AnimatedContent(
            targetState = when {
                review -> 0
                paired -> 1
                else -> 2
            },
            transitionSpec = { PocketMotion.fadeThrough() },
            label = "sync-header-state",
        ) { state ->
            when (state) {
                0 -> Section("确认同步范围", "已连接电脑。请核对下方选项，点击「完成配对」后生效。") {}
                1 -> Section("已配对电脑", if (model.syncRunning) "正在同步…" else model.syncLast.ifEmpty { "等待第一次同步" }) {
                    Button(onClick = { model.command("sync.now") }, enabled = ready, modifier = Modifier.fillMaxWidth()) {
                        Text("立即同步")
                    }
                }
                else -> PairComputer(model, enabled)
            }
        }

        if (model.syncMessage.isNotEmpty()) Text(model.syncMessage, style = MaterialTheme.typography.bodyMedium)
        if (model.syncPreview.isNotEmpty()) {
            Section("使用电脑上的内容？", "确认后会替换手机上的这份内容。") {
                Text(model.syncPreview)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { model.command("sync.apply") }, enabled = enabled) { Text("确认替换") }
                    OutlinedButton(onClick = { model.command("sync.cancel") }, enabled = enabled) { Text("取消") }
                }
            }
        } else if (model.syncPending) {
            Section("等待电脑确认", "请在电脑的「设备同步」中确认，再回来查看结果。") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { model.command("sync.status") }, enabled = enabled) { Text("查看结果") }
                    OutlinedButton(onClick = { model.command("sync.cancel") }, enabled = enabled) { Text("撤回") }
                }
            }
        } else if (paired && model.syncConflicts.isNotEmpty()) {
            for (kind in model.syncConflicts) key(kind) {
                Section("${syncScopeLabels[kind]} · 保留哪一份？", "两边都改过，已保留各自的内容。") {
                    ChooseCopy(model, kind, ready)
                }
            }
        }

        if (paired) Section("同步设置") {
            SwitchRow("自动同步", "两台设备都开启后，修改会自动同步到另一台。",
                checked = automatic, enabled = ready) {
                automatic = it
            }
            Text("只同步手机和电脑都选中的内容。角色资料跟随手机当前陪伴的角色。", style = MaterialTheme.typography.bodySmall)
            for ((kind, label) in syncScopeLabels) {
                val detail = when (kind) {
                    "memories", "events", "summaries" -> "按当前角色整组同步，双方修改时选择保留的版本。摘要需对应会话已同步。"
                    "wardrobe" -> "衣服、配件、姿态与表情，素材权限由本机管理"
                    "care" -> "饱腹、精力、洁净，首次差异由你选择"
                    "preferences" -> "称呼、关系、口头禅和备注"
                    "groups" -> "双向补齐已结束的 2–4 人文字聊天。记忆候选和确认选择保留在本机。"
                    "messages" -> "合并当前角色的单人文字对话。手机每个会话保留最近 500 条，删除只影响本机。"
                    "model" -> "用于聊天和整理记忆的服务与模型"
                    "characters", "collections" -> "自动补齐缺少的包，可能消耗较多流量"
                    "credentials" -> "在高级设置中输入新密钥，再到电脑确认。已有密钥只保存在原设备。"
                    else -> "关键词和条目会一起同步"
                }
                SwitchRow(label, detail, checked = kind in scopes, enabled = ready) { checked ->
                    scopes = if (checked) scopes + kind else scopes - kind
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    model.command("sync.options", json("scopes" to JSONArray(scopes.toList()), "automatic" to automatic))
                }, enabled = ready && (review || dirty)) { Text(if (review) "完成配对" else "保存") }
                if (dirty) OutlinedButton(onClick = {
                    scopes = model.syncScopes
                    automatic = model.syncAutomatic
                }, enabled = ready) { Text("重置") }
            }
        }
        if (paired) {
            Button(onClick = { confirmForget = true }, enabled = enabled, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)) {
                Text("解除配对")
            }
        }
        if (!review) OutlinedButton(onClick = { advanced = !advanced }, modifier = Modifier.fillMaxWidth()) {
            Text(if (advanced) "收起高级设置" else "高级设置")
        }
        AnimatedVisibility(
            visible = !review && advanced,
            enter = PocketMotion.expandReveal(),
            exit = PocketMotion.shrinkConceal(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (paired) {
                    ConnectionSettings(model, ready)
                    if ("credentials" in model.syncScopes) ShareKey(model, ready)
                    if (model.syncConflicts.isEmpty() && model.syncPreview.isEmpty() && !model.syncPending) {
                        val choices = manualKinds.filter { it in model.syncScopes }
                        if (choices.isNotEmpty()) {
                            var kind by remember(choices) { mutableStateOf(choices.first()) }
                            Section("手动替换", "仅在需要指定保留哪一份时使用。") {
                                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (item in choices) {
                                        FilterChip(selected = kind == item, onClick = { kind = item }, label = { Text(syncScopeLabels.getValue(item)) })
                                    }
                                }
                                ChooseCopy(model, kind, ready)
                            }
                        }
                    }
                } else {
                    var invite by remember { mutableStateOf("") }
                    Section("其他配对方式", "跨网络时，在两台设备上打开 Tailscale 后直接扫码即可自动连接，也可以粘贴电脑提供的完整邀请。") {
                        EditorField("配对邀请", invite, { invite = it }, 256, secret = true)
                        Button(onClick = { if (model.command("sync.pair", json("invite" to invite.trim()))) invite = "" },
                            enabled = enabled && invite.isNotBlank()) { Text("使用邀请配对") }
                    }
                }
            }
        }
    }
    if (confirmForget) AlertDialog(
        onDismissRequest = { confirmForget = false },
        title = { Text("解除配对？") },
        text = { Text("手机将停止同步并清除配对信息。请同时在电脑上解除配对，以后可以重新扫码连接。") },
        confirmButton = { TextButton(onClick = { model.command("sync.forget"); confirmForget = false }, enabled = enabled) { Text("解除配对", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmForget = false }) { Text("取消") } },
    )
}

@Composable
private fun PairComputer(model: PocketViewModel, enabled: Boolean) {
    val context = LocalContext.current
    var showScanner by remember { mutableStateOf(false) }
    var permissionDenied by remember { mutableStateOf(false) }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            permissionDenied = false
            showScanner = true
        } else {
            permissionDenied = true
        }
    }
    Section("连接电脑", "让两台设备连上同一个 Wi-Fi。在电脑的「设备同步」中开启同步，再扫描 Desket Bound Code 或兼容二维码。") {
        Button(onClick = {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                permissionDenied = false
                showScanner = true
            } else {
                cameraPermission.launch(Manifest.permission.CAMERA)
            }
        }, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text("扫码连接电脑") }
        if (permissionDenied) {
            Text(
                "需要相机权限才能扫码，请授予权限或在高级设置中粘贴完整邀请。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        val peers = json("rows" to model.syncDiscovered).rows("rows").distinctBy { it.optString("fingerprint") }
        if (peers.isEmpty()) Text("正在查找附近的电脑…", style = MaterialTheme.typography.bodySmall)
        for (peer in peers) {
            val fingerprint = peer.getString("fingerprint")
            key(fingerprint) {
                var pin by remember { mutableStateOf("") }
                var expanded by remember { mutableStateOf(false) }
                TextButton(onClick = { expanded = !expanded }) { Text("附近的电脑 · ${fingerprint.take(10)}") }
                AnimatedVisibility(
                    visible = expanded,
                    enter = PocketMotion.expandReveal(),
                    exit = PocketMotion.shrinkConceal(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("请先核对电脑上的识别码，再输入配对码。")
                        EditorField("8 位配对码", pin, { pin = it.filter(Char::isDigit) }, 8, secret = true, keyboardType = KeyboardType.NumberPassword)
                        Button(enabled = enabled && pin.length == 8, onClick = {
                            model.command("sync.pair", json("address" to peer.getString("address"), "fingerprint" to fingerprint, "pin" to pin))
                            pin = ""
                        }) { Text("配对") }
                    }
                }
            }
        }
    }
    if (showScanner) {
        BoundCodeScannerSheet(
            onScanned = { invite -> model.command("sync.pair", json("invite" to invite.trim())) },
            onDismiss = { showScanner = false },
        )
    }
}

@Composable
private fun ConnectionSettings(model: PocketViewModel, ready: Boolean) {
    var address by remember(model.syncPeer) { mutableStateOf(model.syncPeer) }
    val link = when (syncNetwork(splitEndpoint(model.syncPeer)?.first.orEmpty())) {
        SyncNetwork.TAILSCALE -> "Tailscale"
        SyncNetwork.IPV6 -> "IPv6"
        else -> "局域网"
    }
    Section("连接方式", "上次连接：$link。配对后会自动交换局域网、Tailscale 和 IPv6 地址并择优连接，换网络后也可手动验证新地址。") {
        EditorField("电脑地址", address, { address = it }, 96, placeholder = "192.168.1.2:39761")
        OutlinedButton(onClick = { model.command("sync.endpoint", json("address" to address.trim())) },
            enabled = ready && address.isNotBlank()) { Text("验证并保存地址") }
    }
}

@Composable
private fun ChooseCopy(model: PocketViewModel, kind: String, ready: Boolean) {
    var confirm by remember(kind, model.currentCharacter) { mutableStateOf(false) }
    val label = syncScopeLabels.getValue(kind)
    val enabled = ready && (kind == "model" || model.currentCharacter != null)
    if (kind != "model") Text(model.currentCharacter?.let { "当前角色：${it.name} · ${it.version}" } ?: "请先在手机上启动角色")
    if (kind == "worldbook") Text("确认后会替换整本个人世界书。", style = MaterialTheme.typography.bodySmall)
    fun execute(method: String) = model.command(method, json("address" to model.syncPeer, "kind" to kind))
    Button(onClick = { execute("sync.pull") }, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text("先看看电脑上的内容") }
    OutlinedButton(onClick = { confirm = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text("保留手机上的内容") }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("使用手机上的$label？") },
        text = { Text("电脑确认后，将用手机上的内容替换电脑上的$label。请先在电脑上保存并停止角色。") },
        confirmButton = { TextButton(onClick = { execute("sync.push"); confirm = false }, enabled = enabled) { Text("发送到电脑") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
    )
}

@Composable
private fun ShareKey(model: PocketViewModel, ready: Boolean) {
    var apiKey by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    val endpoint = model.modelSettings.optString("baseUrl")
    Section("共享新模型密钥", "两台设备需使用同一个聊天服务。") {
        if (endpoint.startsWith("https://")) {
            Text(endpoint, style = MaterialTheme.typography.bodySmall)
            EditorField("新密钥", apiKey, { apiKey = it }, 2000, secret = true)
            Button(onClick = { confirm = true }, enabled = ready && apiKey.isNotBlank()) { Text("保存到两台设备") }
        } else Text("请先在「链接与模型」设置聊天服务。")
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("使用新密钥？") },
        text = { Text("手机发送后立即使用新密钥，电脑确认后才会替换。撤回只影响电脑。") },
        confirmButton = { TextButton(onClick = {
            if (model.command("sync.credentials", json("apiKey" to apiKey))) apiKey = ""
            confirm = false
        }, enabled = ready && apiKey.isNotBlank()) { Text("确认保存") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
    )
}
