package app.desket.pocket

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.json.JSONArray

private val syncScopeLabels = linkedMapOf(
    "preferences" to "角色相处偏好",
    "worldbook" to "个人世界书",
    *profileScopes.toList().toTypedArray(),
    "messages" to "对话记录",
    "groups" to "多人文字记录",
    "model" to "模型配置",
    "characters" to "角色包",
    "collections" to "角色集合包",
)

private fun deviceTitle(rawLabel: String, platform: String): String = when (platform) {
    "PC" -> "电脑"
    "iOS" -> "iPhone / iPad"
    "Android" -> "Android 手机"
    else -> when {
        rawLabel.startsWith("PC") -> "电脑"
        rawLabel.startsWith("iOS") -> "iPhone / iPad"
        rawLabel.startsWith("Android") -> "Android 手机"
        rawLabel.contains(":") -> "组内设备"
        else -> rawLabel.substringBefore(" · ").ifBlank { "组内设备" }
    }
}

@Composable
internal fun PocketSyncPage(model: PocketViewModel) {
    val paired = model.syncPeer.isNotBlank()
    val receiver = model.receiver
    val enabled = model.foreground && !model.busy
    // Settings remain editable anytime, even while syncing in the background.
    val canEditSettings = enabled && !model.syncPending
    val ready = enabled && !model.syncRunning && !model.syncPending && receiver.preview.isEmpty()
    var advanced by rememberSaveable(paired) { mutableStateOf(false) }
    val review = model.syncNeedsReview
    val scopes = model.syncScopes
    val automatic = model.syncAutomatic
    var removeTarget by remember { mutableStateOf<Pair<String, String>?>(null) }

    fun save(next: Set<String> = scopes, auto: Boolean = automatic, confirm: Boolean = false) {
        model.command("sync.options", json("scopes" to JSONArray(next.toList()), "automatic" to auto, "confirm" to confirm))
    }

    DisposableEffect(model, model.foreground, scopes, automatic, review) {
        if (model.foreground && !review) receiver.start(scopes)
        onDispose {
            receiver.cancelInvitation()
            if (!automatic) receiver.stop()
        }
    }

    PageBody {
        PairDevices(model, canEditSettings && !review)

        if (model.hasSyncGroup) {
            val statusSummary = when {
                model.syncRunning -> "正在同步…"
                model.syncRealtime -> "实时长连接在线 ${model.syncOnlineCount}/${model.syncTotalCount} 台"
                model.syncOnlineCount > 0 -> "${model.syncOnlineCount}/${model.syncTotalCount} 台在线"
                !automatic -> "已暂停自动同步"
                else -> "等待设备上线"
            }
            Section("我的设备组", statusSummary) {
                for (peer in model.trustedPeers) key("out-" + peer.id) {
                    val online = model.memberOnline(peer.id)
                    val realtime = model.memberRealtime(peer.id)
                    val name = rememberDeviceName(peer.id)
                    val title = name.value.ifBlank { deviceTitle(peer.address, model.memberPlatform(peer.id)) }
                    DeviceMemberRow(
                        name = name,
                        title = title,
                        subtitle = if (peer.id == model.exchangingPeer) "正在同步…"
                        else if (model.modelConflict(peer.id)) "模型服务待确认"
                        else if (realtime || online) connectionName(peer.address)
                        else model.memberDetail(peer.id).ifEmpty { "等待上线" },
                        online = online,
                        enabled = canEditSettings,
                        onRemove = { removeTarget = "out:${peer.id}" to title },
                    )
                    if (!review && "model" in scopes && !model.syncPending &&
                        (model.modelConflict(peer.id) || model.selectedPeer == peer.id && model.syncPreview.isNotBlank())) {
                        if (model.selectedPeer != peer.id) {
                            TextButton(onClick = { model.command("sync.select", json("id" to peer.id)) },
                                enabled = ready && model.syncPreview.isBlank()) { Text("处理配置冲突") }
                        } else if (model.syncPreview.isNotBlank()) {
                            Text(model.syncPreview)
                            Button(onClick = { model.command("sync.apply") }, enabled = ready) { Text("确认使用对方配置") }
                            TextButton(onClick = { model.command("sync.cancel") }, enabled = enabled) { Text("取消") }
                        } else {
                            val params = json("kind" to "model", "address" to model.syncPeer)
                            OutlinedButton(onClick = { model.command("sync.pull", params) }, enabled = ready) { Text("查看对方配置") }
                            OutlinedButton(onClick = { model.command("sync.push", params) },
                                enabled = ready && model.modelSettings.optString("baseUrl").isNotEmpty()) { Text("发送本机配置供对方确认") }
                        }
                    }
                }
                for (id in model.uniqueIncomingDevices) key("in-" + id) {
                    val realtime = id in receiver.connectedDevices
                    val name = rememberDeviceName(id)
                    val title = name.value.ifBlank { deviceTitle(id, receiver.platform(id)) }
                    DeviceMemberRow(
                        name = name,
                        title = title,
                        subtitle = if (realtime) "对方发起连接" else "等待连接",
                        online = realtime,
                        enabled = canEditSettings,
                        onRemove = { removeTarget = "in:$id" to title },
                    )
                }
                if (!review) {
                    Text(
                        text = if (model.syncRunning) "正在同步变更…" else model.syncLast.ifEmpty { "加入后将自动保持实时同步，修改自动合并" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = { receiver.changed(); if (paired) model.command("sync.now") },
                        enabled = ready,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (model.syncRunning) "同步中…" else "立即同步") }
                }
            }
        }

        if (receiver.status.isNotBlank()) {
            Text(receiver.status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (receiver.preview.isNotBlank()) Section("收到确认请求") {
            Text(receiver.preview)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { receiver.decide(true) }) { Text("保存") }
                OutlinedButton(onClick = { receiver.decide(false) }) { Text("忽略") }
            }
        }
        if (model.syncMessage.isNotEmpty()) {
            Text(model.syncMessage, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (model.syncPending) {
            Section("等待对方确认", "请在对方设备的「设备同步」页面核对并确认") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { model.command("sync.status") }, enabled = enabled) { Text("查看结果") }
                    OutlinedButton(onClick = { model.command("sync.cancel") }, enabled = enabled) { Text("撤回") }
                }
            }
        }

        Section(
            title = "同步内容 ${scopes.size}/${allSyncScopes.size}",
            detail = "仅同步双方都已开启的项目",
            tip = "随时可调整且立即生效，同时修改的内容会自动合并",
            tipRich = true,
        ) {
            SwitchRow(
                title = "实时自动同步",
                subtitle = "前台即时同步，后台按计划核对",
                checked = automatic,
                enabled = canEditSettings,
                tip = "前台使用实时长连接即时同步，后台或待机时按当前省电档位定时自动同步",
            ) { save(auto = it) }
            SwitchRow(
                "全部同步",
                checked = scopes == allSyncScopes,
                enabled = canEditSettings,
            ) { save(if (it) allSyncScopes else emptySet()) }
            for ((title, kinds) in scopeSections) key(title) {
                var expanded by rememberSaveable { mutableStateOf(false) }
                TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
                    Text(title, Modifier.weight(1f))
                    Text("${kinds.count { it in scopes }}/${kinds.size}   " + if (expanded) "收起" else "展开")
                }
                if (expanded) for (kind in kinds) {
                    val detail = when (kind) {
                        "memories", "events", "summaries" -> "自动按条目合并，同时修改保留最新内容"
                        "wardrobe" -> "衣服、配件、姿态与表情，即时同步"
                        "care" -> "饱腹、精力、洁净，自动保留最新状态"
                        "preferences" -> "称呼、关系、口头禅和备注"
                        "groups" -> "自动补齐已结束的多人文字聊天"
                        "messages" -> "合并最近 500 条单聊，删除仅影响本机"
                        "model" -> "聊天与记忆使用的服务和模型"
                        "characters", "collections" -> "自动补齐角色包与合集包"
                        else -> "关键词和条目自动合并"
                    }
                    SwitchRow(syncScopeLabels.getValue(kind), detail, checked = kind in scopes, enabled = canEditSettings) { checked ->
                        save(if (checked) scopes + kind else scopes - kind)
                    }
                }
            }
            if (review) {
                Text("请核对同步内容，确认后即可开始自动同步")
                Button(onClick = { save(confirm = true) }, enabled = canEditSettings) { Text("确认同步设置") }
            }
        }

        if (paired && !review) {
            OutlinedButton(onClick = { advanced = !advanced }, modifier = Modifier.fillMaxWidth()) {
                Text(if (advanced) "收起网络与高级设置" else "网络与高级设置")
            }
            AnimatedVisibility(
                visible = advanced,
                enter = PocketMotion.expandReveal(),
                exit = PocketMotion.shrinkConceal(),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ConnectionSettings(model, ready)
                }
            }
        }
    }

    removeTarget?.let { (key, title) ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text("移出设备组？") },
            text = { Text("将「$title」移出设备组后将停止同步，已同步的角色与聊天记录会保留") },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (key.startsWith("in:")) {
                            model.forgetDevice(incomingId = key.removePrefix("in:"))
                        } else {
                            model.forgetDevice(outboundId = key.removePrefix("out:"))
                        }
                        removeTarget = null
                    },
                    enabled = canEditSettings,
                ) { Text("移出", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { removeTarget = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun rememberDeviceName(id: String): androidx.compose.runtime.MutableState<String> {
    val prefs = LocalContext.current.getSharedPreferences("sync-device-names", 0)
    val name = remember(id) { mutableStateOf(prefs.getString(id, "").orEmpty()) }
    LaunchedEffect(id, name.value) {
        if (name.value != prefs.getString(id, "").orEmpty()) prefs.edit().putString(id, name.value).apply()
    }
    return name
}

@Composable
private fun DeviceMemberRow(
    name: androidx.compose.runtime.MutableState<String>,
    title: String,
    subtitle: String,
    online: Boolean,
    enabled: Boolean,
    onRemove: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (online) Color(0xFF10B981) else MaterialTheme.colorScheme.outlineVariant),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            var draft by remember { mutableStateOf<String?>(null) }
            TextButton(onClick = { draft = name.value }, enabled = enabled) { Text("改名") }
            if (draft != null) AlertDialog(
                onDismissRequest = { draft = null },
                title = { Text("设备名称") },
                text = { EditorField("设备名称", draft.orEmpty(), { draft = it }, 48) },
                confirmButton = { TextButton(onClick = { name.value = draft.orEmpty().trim(); draft = null }) { Text("保存") } },
                dismissButton = { TextButton(onClick = { draft = null }) { Text("取消") } },
            )
            TooltipIconButton(tooltip = "移出 $title", onClick = onRemove, enabled = enabled) {
                Icon(Icons.Default.Delete, contentDescription = "移出 $title", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun BoundCodeDisplay(invite: String) {
    val marks = remember(invite) { DesketBoundCode.encodeMarks(invite) }
    var compatQr by remember(invite) { mutableStateOf(marks == null) }
    val showQr = compatQr || marks == null
    var qrBitmap by remember(invite) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(invite) {
        qrBitmap = withContext(Dispatchers.Default) {
            val size = 256
            val matrix = com.google.zxing.qrcode.QRCodeWriter().encode(invite, com.google.zxing.BarcodeFormat.QR_CODE, size, size)
            val pixels = IntArray(size * size) { if (matrix[it % size, it / size]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
            android.graphics.Bitmap.createBitmap(pixels, size, size, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
        }
    }
    val transition = rememberInfiniteTransition(label = "bound-code-spin")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(14000, easing = LinearEasing), RepeatMode.Restart),
        label = "ring-angle",
    )

    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showQr) {
            Surface(shape = RoundedCornerShape(20.dp), color = Color.White) {
                val code = qrBitmap
                if (code != null) {
                    Image(
                        bitmap = code,
                        contentDescription = "通用二维码",
                        modifier = Modifier.size(236.dp).padding(12.dp),
                        filterQuality = FilterQuality.None,
                    )
                } else {
                    Box(Modifier.size(236.dp), contentAlignment = Alignment.Center) {
                        androidx.compose.material3.CircularProgressIndicator(Modifier.size(28.dp))
                    }
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .size(264.dp)
                    .aspectRatio(1f)
                    .clip(CircleShape)
                    .background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val scale = size.minDimension / 392f
                    val center = Offset(size.width / 2f, size.height / 2f)

                    // Subtle orbital outer ring
                    rotate(angle, center) {
                        val r = 178f * scale
                        drawCircle(
                            color = Color(0xFF6552CE).copy(alpha = 0.85f),
                            radius = r,
                            center = center,
                            style = Stroke(
                                width = 3.8f * scale,
                                cap = StrokeCap.Round,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(90f * scale, 24f * scale, 32f * scale, 24f * scale), 0f),
                            ),
                        )
                    }

                    // Faint guide rings
                    for (r in DesketBoundCode.ringRadii) {
                        drawCircle(
                            color = Color(0xFF6552CE).copy(alpha = 0.06f),
                            radius = r * scale,
                            center = center,
                            style = Stroke(width = 1f * scale),
                        )
                    }

                    // Data arc marks
                    val markColor = Color(0xFF171832)
                    val markStroke = Stroke(width = 5.6f * scale, cap = StrokeCap.Round)
                    for (mark in marks) {
                        val r = mark.radius * scale
                        if (mark.startRad == mark.endRad) {
                            val px = center.x + r * cos(mark.startRad)
                            val py = center.y + r * sin(mark.startRad)
                            drawCircle(markColor, radius = 2.8f * scale, center = Offset(px, py))
                        } else {
                            val startDeg = (mark.startRad * 180.0 / PI).toFloat()
                            val sweepDeg = ((mark.endRad - mark.startRad) * 180.0 / PI).toFloat()
                            drawArc(
                                color = markColor,
                                startAngle = startDeg,
                                sweepAngle = sweepDeg,
                                useCenter = false,
                                topLeft = Offset(center.x - r, center.y - r),
                                size = Size(r * 2f, r * 2f),
                                style = markStroke,
                            )
                        }
                    }

                    // Outer calibration arc with 12-o'clock north notch & dot
                    val calR = 158f * scale
                    drawArc(
                        color = markColor,
                        startAngle = -82f,
                        sweepAngle = 344f,
                        useCenter = false,
                        topLeft = Offset(center.x - calR, center.y - calR),
                        size = Size(calR * 2f, calR * 2f),
                        style = Stroke(width = 6.4f * scale, cap = StrokeCap.Round),
                    )
                    drawCircle(markColor, radius = 4.6f * scale, center = Offset(center.x, center.y - calR))

                    // Center icon ring
                    drawCircle(Color.White, radius = 36f * scale, center = center)
                    drawCircle(markColor, radius = 36f * scale, center = center, style = Stroke(width = 5.2f * scale))
                }
                Image(
                    painter = painterResource(R.drawable.desket_icon),
                    contentDescription = "Desket Bound Code",
                    modifier = Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)),
                )
            }
        }
        Text(
            text = if (showQr) "通用二维码，请用另一台设备扫码" else "圆环配对码，请用另一台设备扫码",
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
        )
        if (marks != null) {
            TextButton(onClick = { compatQr = !compatQr }) {
                Text(if (compatQr) "切换为圆环配对码" else "切换为通用二维码")
            }
        }
    }
}

@Composable
private fun PairDevices(model: PocketViewModel, enabled: Boolean) {
    val receiver = model.receiver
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
    Section(
        title = "添加设备",
        detail = "扫码加入同一设备组",
        tip = "可通过局域网、私人网络或公网地址连接，扫码或粘贴完整邀请加入",
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        permissionDenied = false
                        showScanner = true
                    } else {
                        cameraPermission.launch(Manifest.permission.CAMERA)
                    }
                },
                enabled = enabled,
                modifier = Modifier.weight(1.2f),
            ) { Text("扫码加入") }
            OutlinedButton(
                onClick = { receiver.start(model.syncScopes, invite = true) },
                enabled = enabled,
                modifier = Modifier.weight(1f),
            ) { Text("展示配对码") }
        }
        var invitation by remember { mutableStateOf<String?>(null) }
        TextButton(enabled = enabled, onClick = { invitation = "" }) { Text("粘贴完整邀请") }
        if (invitation != null) AlertDialog(
            onDismissRequest = { invitation = null },
            title = { Text("加入设备组") },
            text = { EditorField("完整邀请", invitation.orEmpty(), { invitation = it }, 1400) },
            confirmButton = {
                TextButton(enabled = enabled && !invitation.isNullOrBlank(), onClick = {
                    if (model.command("sync.pair", json("invite" to invitation.orEmpty().trim()))) invitation = null
                }) { Text("加入") }
            },
            dismissButton = { TextButton(onClick = { invitation = null }) { Text("取消") } },
        )
        var network by remember { mutableStateOf(false) }
        TextButton(onClick = { network = !network }) { Text("连接方式与中继") }
        if (network) {
            var host by remember(receiver.relayHost) { mutableStateOf(receiver.relayHost) }
            var mode by remember(receiver.mode) { mutableStateOf(receiver.mode) }
            var mobile by remember(receiver.cellular) { mutableStateOf(receiver.cellular) }
            val relayHost = host.trim().lowercase()
            SwitchRow("允许跨网络连接", checked = mode != "lan", enabled = enabled) { mode = if (it) "auto" else "lan" }
            SwitchRow("允许使用移动数据", checked = mobile, enabled = enabled) { mobile = it }
            if (mode != "lan") SwitchRow("允许使用加密中继", checked = mode == "auto", enabled = enabled) { mode = if (it) "auto" else "direct" }
            if (mode == "auto") EditorField("自建中继域名（可选）", host, { host = it }, 54, placeholder = "relay.example.org")
            if (relayHost != receiver.relayHost || mode != receiver.mode || mobile != receiver.cellular) {
                TextButton(onClick = { model.configureSyncNetwork(relayHost, mode, mobile) }, enabled = enabled && (relayHost.isEmpty() ||
                    syncNetwork(relayHost) == SyncNetwork.PUBLIC && relayHost.last().isLetter())) { Text("保存") }
            }
        }
        if (permissionDenied) Text("请在系统设置中允许使用相机，或展示配对码让另一台手机扫码", color = MaterialTheme.colorScheme.error)
    }

    val invite = receiver.invitation
    if (invite.isNotBlank()) AlertDialog(
        onDismissRequest = receiver::cancelInvitation,
        title = { Text("展示配对码") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BoundCodeDisplay(invite)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Text(
                        "配对码 15 分钟内有效，用后或关闭即失效",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    InfoTip(
                        title = "配对码",
                        detail = "同一局域网默认通过 mDNS 自动发现设备，跨网络可通过 Tailscale 或手动地址连接",
                    )
                }
                if (receiver.endpoints.size > 1) {
                    var expanded by remember { mutableStateOf(false) }
                    val selected = receiver.selectedEndpoints
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(if (expanded) "收起网络地址选择" else "连不上？手动选择网络地址")
                    }
                    if (expanded) {
                        receiver.endpoints.forEach { address ->
                            val included = address in selected
                            SwitchRow(address, checked = included, enabled = if (included) selected.size > 1 else selected.size < 4) {
                                receiver.choose(if (it) selected + address else selected - address)
                            }
                        }
                        TextButton(onClick = { receiver.choose(emptyList()) }) { Text("恢复自动发现") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = receiver::cancelInvitation) { Text("关闭") } },
    )

    if (showScanner) {
        BoundCodeScannerSheet(
            onScanned = { scanned -> model.command("sync.pair", json("invite" to scanned.trim())) },
            onDismiss = { showScanner = false },
        )
    }
}

@Composable
private fun ConnectionSettings(model: PocketViewModel, ready: Boolean) {
    var address by remember(model.syncPeer) { mutableStateOf(model.syncPeer) }
    val link = connectionName(model.syncPeer)
    Section(
        title = "网络地址",
        detail = "当前通道：$link",
        tip = "通常会自动发现并择优连接，仅在切换网络连不上时手动填写",
    ) {
        EditorField("目标设备地址", address, { address = it }, 96, placeholder = "192.168.1.2:39761")
        OutlinedButton(
            onClick = { model.command("sync.endpoint", json("address" to address.trim())) },
            enabled = ready && address.isNotBlank(),
        ) { Text("验证并更新地址") }
    }
}
