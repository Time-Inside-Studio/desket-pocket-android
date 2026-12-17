package com.time_inside.desket_pocket

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import org.json.JSONArray

private val syncScopeLabels = linkedMapOf(
    "preferences" to "角色相处偏好",
    "worldbook" to "个人世界书",
    "model" to "模型连接设置",
    "characters" to "角色包",
    "collections" to "角色集合包",
    "credentials" to "模型密钥（默认关闭）",
)

@Composable
internal fun PocketSyncPage(model: PocketViewModel) {
    var invite by remember { mutableStateOf("") }
    var manual by remember { mutableStateOf(false) }
    var address by remember(model.syncPeer) { mutableStateOf(model.syncPeer) }
    var kind by remember { mutableStateOf("model") }
    var confirmPush by remember { mutableStateOf(false) }
    var confirmForget by remember { mutableStateOf(false) }
    var apiKey by remember { mutableStateOf("") }
    var confirmCredentials by remember { mutableStateOf(false) }
    val pins = remember { mutableStateMapOf<String, String>() }
    val enabled = model.foreground && !model.busy
    val paired = model.syncPeer.isNotBlank()
    val ready = enabled && paired && address.isNotBlank() && model.syncPreview.isBlank() && !model.syncPending
    val kindLabel = when (kind) {
        "preferences" -> "角色设置"
        "worldbook" -> "个人世界书"
        else -> "模型设置"
    }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { scanned ->
            if (model.command("sync.pair", json("invite" to scanned.trim()))) invite = ""
        }
    }

    DisposableEffect(model, model.foreground, paired) {
        model.discoverPeers(model.foreground && !paired)
        onDispose { model.discoverPeers(false) }
    }

    PageBody {
        Section("连接电脑", "自动同步会接收单端变更，两端同时修改时可手动选择方向。") {
            if (!paired) {
                if (model.syncDiscovered.length() == 0) {
                    Text("正在发现局域网内的 Desket 电脑…")
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        for (index in 0 until model.syncDiscovered.length()) {
                            val peer = model.syncDiscovered.optJSONObject(index) ?: continue
                            val peerAddress = peer.optString("address")
                            val fingerprint = peer.optString("fingerprint")
                            if (peerAddress.isBlank() || fingerprint.isBlank()) continue
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(peerAddress, style = MaterialTheme.typography.titleSmall)
                                Text("设备指纹：${fingerprint.take(10)} · 请与电脑端核对前 10 位", style = MaterialTheme.typography.bodySmall)
                                EditorField("电脑临时码", pins[peerAddress].orEmpty(), { pins[peerAddress] = it.filter(Char::isDigit).take(8) }, 8,
                                    secret = true, placeholder = "输入电脑显示的 8 位临时码")
                                Button(
                                    onClick = {
                                        model.command("sync.pair", json("address" to peerAddress, "fingerprint" to fingerprint,
                                            "pin" to pins[peerAddress].orEmpty()))
                                    },
                                    enabled = enabled && pins[peerAddress]?.length == 8,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.medium,
                                ) { Text("核对指纹并配对") }
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("扫描电脑端配对二维码").setBeepEnabled(false)) },
                        enabled = enabled,
                        modifier = Modifier.weight(1f),
                    ) { Text("扫描配对二维码") }
                    OutlinedButton(onClick = { model.discoverPeers(true) }, enabled = enabled, modifier = Modifier.weight(1f)) {
                        Text("重新发现")
                    }
                }
                TextButton(onClick = { manual = !manual }) { Text(if (manual) "收起手动配对" else "手动配对（备用）") }
                if (manual) {
                    EditorField("一次性邀请", invite, { invite = it }, 256, secret = true, placeholder = "粘贴电脑显示的完整邀请")
                    Button(onClick = { if (model.command("sync.pair", json("invite" to invite.trim()))) invite = "" },
                        enabled = enabled && invite.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("使用邀请配对") }
                }
            } else {
                EditorField("电脑地址", address, { address = it }, 500, placeholder = "192.168.1.2:39761")
                Text("局域网 IP 变化时可在这里修改地址。", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { confirmForget = true }, enabled = enabled) { Text("解除本机配对") }
            }
        }

        Section("同步范围", "双方启用范围的交集会参与同步。") {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                syncScopeLabels.forEach { (scope, label) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = scope in model.syncScopes,
                            enabled = enabled,
                            onCheckedChange = { checked ->
                                val scopes = model.syncScopes.toMutableSet().apply {
                                    if (checked) add(scope) else remove(scope)
                                }
                                model.command("sync.options", json("scopes" to JSONArray(scopes.toList()), "automatic" to model.syncAutomatic))
                            },
                        )
                        Text(label)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = model.syncAutomatic,
                        enabled = enabled,
                        onCheckedChange = { automatic ->
                            model.command("sync.options", json("scopes" to JSONArray(model.syncScopes.toList()), "automatic" to automatic))
                        },
                    )
                    Text("后台自动同步")
                }
            }
        }

        if (model.syncMessage.isNotBlank()) {
            Section("同步状态") { Text(model.syncMessage) }
        }

        if (paired && "credentials" in model.syncScopes) {
            Section("模型密钥") {
                val credentialsReady = model.modelSettings.optString("baseUrl").startsWith("https://")
                if (credentialsReady) {
                    Text("密钥连接地址：${model.modelSettings.optString("baseUrl")}。需与电脑端设置为相同 HTTPS 地址。", style = MaterialTheme.typography.bodySmall)
                    EditorField("本次输入的新模型密钥", apiKey, { apiKey = it }, 2000, secret = true,
                        placeholder = "仅提交本次输入的密钥")
                    Button(onClick = { confirmCredentials = true }, enabled = ready && apiKey.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                        Text("保存到两端")
                    }
                } else Text("先在「链接与模型」配置两端共用的 HTTPS 地址。")
            }
        }

        if (model.syncLast.isNotBlank()) {
            Section("上次同步") { Text(model.syncLast) }
        }

        if (model.syncPreview.isNotBlank()) {
            Section("接收预览", "确认后将替换手机上所选类别的数据。") {
                Text(model.syncPreview, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { model.command("sync.apply") }, enabled = enabled) { Text("确认接收") }
                    OutlinedButton(onClick = { model.command("sync.cancel") }, enabled = enabled) { Text("取消") }
                }
            }
        }

        if (model.syncPending) {
            Section("等待电脑确认", "请在电脑端确认接收，然后查询同步状态。") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { model.command("sync.status", json("address" to address.trim())) }, enabled = enabled) { Text("查询状态") }
                    OutlinedButton(onClick = { model.command("sync.cancel", json("address" to address.trim())) }, enabled = enabled) { Text("撤回发送") }
                }
            }
        }

        if (paired) {
            Section("选择同步内容", "接收会替换所选类别；个人世界书按整本替换。") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("model" to "模型设置", "preferences" to "角色设置", "worldbook" to "个人世界书").forEach { (value, label) ->
                        if (kind == value) {
                            FilledTonalButton(onClick = { kind = value }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp)) { Text(label) }
                        } else {
                            OutlinedButton(onClick = { kind = value }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp)) { Text(label) }
                        }
                    }
                }
                if (kind != "model") Text(model.currentCharacter?.let { "当前角色：${it.name} · ${it.version}" } ?: "请先在手机上启动目标角色")
                Text(
                    "同步同一 HTTPS Chat Completions 服务的地址、聊天模型、记忆模型和开关。密钥保留在各设备本机。角色设置和个人世界书要求两端安装相同 ID 与版本的角色，并在手机上启动。电脑接收前需先停止桌宠。",
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(
                    onClick = { model.command("sync.pull", json("address" to address.trim(), "kind" to kind)) },
                    enabled = ready && (kind == "model" || model.currentCharacter != null),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("从电脑拉取预览") }
                OutlinedButton(
                    onClick = { confirmPush = true },
                    enabled = ready && (kind == "model" || model.currentCharacter != null),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("发送到电脑") }
                OutlinedButton(
                    onClick = { model.command("sync.now") },
                    enabled = enabled && paired,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("立即同步所有资源与类别") }
            }
        }
    }

    if (confirmCredentials) {
        AlertDialog(
            onDismissRequest = { confirmCredentials = false },
            title = { Text("保存模型密钥到两端") },
            text = { Text("电脑收到请求后，手机立即换用新密钥。电脑确认后再替换相同 HTTPS 地址的连接密钥。撤回请求只影响电脑。") },
            confirmButton = {
                TextButton(onClick = {
                    if (model.command("sync.credentials", json("apiKey" to apiKey))) apiKey = ""
                    confirmCredentials = false
                }, enabled = enabled && apiKey.isNotBlank()) { Text("确认保存") }
            },
            dismissButton = { TextButton(onClick = { confirmCredentials = false }) { Text("取消") } },
        )
    }
    if (confirmPush) {
        AlertDialog(
            onDismissRequest = { confirmPush = false },
            title = { Text("发送$kindLabel") },
            text = { Text("电脑确认接收后，将替换电脑上的$kindLabel。个人世界书按整本替换。") },
            confirmButton = {
                TextButton(onClick = {
                    model.command("sync.push", json("address" to address.trim(), "kind" to kind))
                    confirmPush = false
                }, enabled = ready) { Text("确认发送") }
            },
            dismissButton = { TextButton(onClick = { confirmPush = false }) { Text("取消") } },
        )
    }
    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text("解除本机配对") },
            text = { Text("解除手机上的配对信息。电脑端的配对需要单独解除。") },
            confirmButton = {
                TextButton(onClick = {
                    model.command("sync.forget")
                    confirmForget = false
                }, enabled = enabled) { Text("解除配对") }
            },
            dismissButton = { TextButton(onClick = { confirmForget = false }) { Text("取消") } },
        )
    }
}
