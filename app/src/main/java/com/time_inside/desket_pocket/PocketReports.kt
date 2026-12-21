package com.time_inside.desket_pocket

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
internal fun UsagePage(model: PocketViewModel) {
    var rows by remember { mutableStateOf(emptyList<JSONObject>()) }
    var revision by remember { mutableStateOf(0) }
    var page by remember { mutableStateOf(0) }
    var warning by remember { mutableStateOf("") }
    LaunchedEffect(revision) {
        try {
            val (requests, unsaved) = withContext(Dispatchers.IO) { model.usageRequests() }
            rows = requests
            page = 0
            warning = if (unsaved) "部分请求暂存于内存，请检查存储空间。" else ""
        } catch (_: java.io.IOException) { warning = "用量明细读取失败，请稍后刷新。" }
    }
    val format = remember { NumberFormat.getIntegerInstance() }
    val date = remember { DateFormat.getDateTimeInstance() }
    val groups = remember(rows) { rows.groupBy { it.optString("provider") } }
    fun sum(field: String, items: List<JSONObject> = rows) = format.format(items.sumOf { it.optLong(field) })
    fun average(items: List<JSONObject>) = if (items.isEmpty()) "—" else format.format(items.sumOf { it.optLong("durationMs") } / items.size)
    PageBody {
        Section("${sum("total")} Token", "本机所有角色 · 按保留的请求明细统计") {
            Text("输入 ${sum("input")} · 输出 ${sum("output")} · ${rows.size} 次请求 · 平均 ${average(rows)} ms")
            Text("其中 ${rows.count { it.isNull("input") || it.isNull("output") }} 次缺少完整用量", style = MaterialTheme.typography.bodySmall)
            if (warning.isNotBlank()) Text(warning, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = { revision++ }) { Text("刷新用量") }
        }
        for ((provider, entries) in groups) {
            Section(provider, "${sum("total", entries)} Token") {
                for ((name, items) in entries.groupBy { it.optString("model") }) {
                    Text("$name · ${sum("total", items)} Token", style = MaterialTheme.typography.titleSmall)
                    Text("输入 ${sum("input", items)} · 输出 ${sum("output", items)} · ${items.size} 次请求 · 平均 ${average(items)} ms",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (rows.isNotEmpty()) Section("请求明细", "角色 / 功能 / 模型") {
            val size = 20
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { page-- }, enabled = page > 0) { Text("上一页") }
                OutlinedButton(onClick = { page++ }, enabled = (page + 1) * size < rows.size) { Text("下一页") }
            }
            for (row in rows.drop(page * size).take(size)) {
                fun tokens(key: String) = if (row.isNull(key)) "—" else format.format(row.optLong(key))
                val feature = when (val kind = row.optString("feature")) {
                    "chat.send" -> "对话"
                    "memory.extract", "memory.remember" -> "记忆整理"
                    "title" -> "标题总结"
                    "suggest" -> "回复推荐"
                    "complete" -> "输入补全"
                    "care" -> "主动关心"
                    "model.test" -> "连接测试"
                    else -> kind
                }
                val status = when (row.optString("status")) { "success" -> "成功"; "cancelled" -> "已取消"; else -> "失败" }
                Text("${row.optString("character").ifBlank { "全局" }} / $feature / ${row.optString("model")}", style = MaterialTheme.typography.titleSmall)
                Text("${row.optString("provider")} · ${date.format(Date(row.optLong("time")))} · $status · ${row.optLong("durationMs")} ms", style = MaterialTheme.typography.bodySmall)
                Text("输入 ${row.optInt("inputLength")} 字符 · 输出 ${row.optInt("outputLength")} 字符\n↑ ${tokens("input")} ↓ ${tokens("output")} · ${tokens("total")} Token", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun FeedbackPage(model: PocketViewModel) {
    val context = LocalContext.current
    var topic by rememberSaveable { mutableStateOf("对话与模型") }
    var frequency by rememberSaveable { mutableStateOf("偶尔") }
    var details by rememberSaveable { mutableStateOf("") }
    var diagnostics by rememberSaveable { mutableStateOf("") }
    PageBody {
        Section("快速调查", "选择遇到问题的功能，检查本机状态并生成反馈报告。") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (item in listOf("对话与模型", "悬浮窗", "耗电与动作", "设备同步", "资源与立绘", "其他")) {
                    FilterChip(topic == item, { topic = item; diagnostics = "" }, { Text(item) })
                }
            }
            Text("出现频率", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (item in listOf("首次", "偶尔", "每次")) {
                    FilterChip(frequency == item, { frequency = item }, { Text(item) })
                }
            }
            OutlinedTextField(details, { details = it.take(1200) }, Modifier.fillMaxWidth(), minLines = 3,
                label = { Text("操作步骤、实际表现和预期结果") })
            Button(onClick = {
                val settings = model.modelSettings
                val overlayPermission = Settings.canDrawOverlays(context)
                val suggestions = when (topic) {
                    "对话与模型" -> when {
                        settings.optString("baseUrl").isBlank() -> "在「链接与模型」保存 API 服务和用途配置。"
                        !settings.optBoolean("enabled") -> "在「用途与模型配置」启用文字聊天。"
                        else -> "在「链接与模型」测试聊天接口，核对返回状态。"
                    }
                    "悬浮窗" -> when {
                        !overlayPermission -> "在系统设置中授权「在其他应用上层显示」。"
                        !model.overlayEnabled -> "在「设置 → 陪伴」开启悬浮窗陪伴。"
                        model.state == null -> "从角色库启动角色，再切换至其他应用。"
                        model.overlayHidden -> "从常驻通知恢复已隐藏的悬浮窗。"
                        else -> "切换到桌面并检查系统后台运行权限。"
                    }
                    "耗电与动作" -> "在「省电与动作表现设置」选择省电档，让悬浮窗静置一分钟后重新调查，对比深度待机帧数和同步次数。"
                    "设备同步" -> when {
                        model.syncPeer.isBlank() && model.receiver.devices.isEmpty() -> "在「设备同步」中展码或扫码加入设备组。"
                        model.syncConflicts.isNotEmpty() -> "在「设备同步」核对冲突并选择保留的版本。"
                        else -> "核对两端的同步范围，在手机点「立即同步」。"
                    }
                    "资源与立绘" -> "在「资源包管理」核对已安装的版本与角色库中选择的版本。"
                    else -> "记录触发问题的操作和时间，核对近期问题。"
                }
                diagnostics = buildString {
                    appendLine("Desket Pocket ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}")
                    appendLine("Core ${BuildConfig.DESKET_CORE}")
                    appendLine("角色：${if (model.state == null) "待启动" else "运行中"}")
                    appendLine("在线对话：${if (settings.optBoolean("enabled")) "开启" else "关闭"} · 流式：${if (settings.optBoolean("streaming")) "开启" else "关闭"}")
                    appendLine("悬浮窗：${if (model.overlayEnabled) "开启" else "关闭"} · 权限：${if (overlayPermission) "已授权" else "待授权"}")
                    appendLine("设备同步：${if (model.syncPeer.isBlank() && model.receiver.devices.isEmpty()) "未加入设备组" else "已加入设备组"} · 冲突 ${model.syncConflicts.size} 项")
                    appendLine("动作表现：${model.motionSettings.mode.title} · 当前生效：${model.motionMode.title}")
                    appendLine(CompanionStats.report())
                    appendLine("建议：$suggestions")
                    if (model.recentIssues.isNotEmpty()) append(model.recentIssues.joinToString("\n", "本次运行的近期问题：\n"))
                }.trim()
            }) { Text(if (diagnostics.isEmpty()) "开始调查" else "重新调查") }
        }
        AnimatedVisibility(
            visible = diagnostics.isNotEmpty(),
            enter = PocketMotion.expandReveal(),
            exit = PocketMotion.shrinkConceal(),
        ) {
            val report = "$topic · $frequency\n${details.trim()}\n$diagnostics"
            Section("报告预览", "请核对描述中的个人信息，确认后复制或分享给开发者。") {
                Text(report, style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Desket Pocket", report))
                    }) { Text("复制报告") }
                    Button(onClick = {
                        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
                        context.startActivity(Intent.createChooser(intent, "分享反馈报告"))
                    }) { Text("分享报告") }
                }
            }
        }
    }
}
