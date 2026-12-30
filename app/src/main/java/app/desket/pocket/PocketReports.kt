package app.desket.pocket

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
    var revision by remember { mutableIntStateOf(0) }
    var page by remember { mutableIntStateOf(0) }
    var warning by remember { mutableStateOf("") }
    LaunchedEffect(revision) {
        try {
            val (requests, unsaved) = withContext(Dispatchers.IO) { model.usageRequests() }
            rows = requests
            page = 0
            warning = if (unsaved) "部分请求暂存于内存，请检查存储空间" else ""
        } catch (_: java.io.IOException) { warning = "用量明细读取失败，请稍后刷新" }
    }
    val format = remember { NumberFormat.getIntegerInstance() }
    val date = remember { DateFormat.getDateTimeInstance() }
    val groups = remember(rows) { rows.groupBy { it.optString("provider") } }
    fun sum(field: String, items: List<JSONObject> = rows) = format.format(items.sumOf { it.optLong(field) })
    fun average(items: List<JSONObject>) = if (items.isEmpty()) "—" else format.format(items.sumOf { it.optLong("durationMs") } / items.size)
    PageBody {
        Section("${sum("total")} Token", "本机所有角色 / 按保留的请求明细统计") {
            Text("输入 ${sum("input")} / 输出 ${sum("output")} / ${rows.size} 次请求 / 平均 ${average(rows)} ms")
            Text("其中 ${rows.count { it.isNull("input") || it.isNull("output") }} 次缺少完整用量", style = MaterialTheme.typography.bodySmall)
            if (warning.isNotBlank()) Text(warning, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = { revision++ }) { Text("刷新用量") }
        }
        for ((provider, entries) in groups) {
            Section(provider, "${sum("total", entries)} Token") {
                for ((name, items) in entries.groupBy { it.optString("model") }) {
                    Text("$name / ${sum("total", items)} Token", style = MaterialTheme.typography.titleSmall)
                    Text("输入 ${sum("input", items)} / 输出 ${sum("output", items)} / ${items.size} 次请求 / 平均 ${average(items)} ms",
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
                Text("${row.optString("provider")} / ${date.format(Date(row.optLong("time")))} / $status / ${row.optLong("durationMs")} ms", style = MaterialTheme.typography.bodySmall)
                Text("输入 ${row.optInt("inputLength")} 字符 / 输出 ${row.optInt("outputLength")} 字符\n↑ ${tokens("input")} ↓ ${tokens("output")} / ${tokens("total")} Token", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun FeedbackPage(model: PocketViewModel) {
    val context = LocalContext.current
    var redact by rememberSaveable { mutableStateOf(true) }
    var copied by remember { mutableStateOf(false) }
    val settings = model.modelSettings
    val overlayPermission = Settings.canDrawOverlays(context)
    val serviceUrl = settings.optString("baseUrl").let {
        if (it.isBlank()) "未配置" else if (redact) "https://[已隐藏]" else it
    }
    val syncAddr = model.syncPeer.let {
        if (it.isBlank()) "无" else if (redact) "[已隐藏]" else it
    }
    val jsonlEvents = remember(redact, model.recentIssues, model.rawRecentIssues) {
        DiagnosticLogger.exportJsonl(redact = redact)
    }
    val runtime = model.runtimeReport()
    val logContent = remember(redact, jsonlEvents, runtime, model.hasSyncGroup, model.syncOnlineCount, model.syncTotalCount, model.syncMessage, model.state) {
        buildString {
            appendLine("Desket Pocket Diagnostics (desket-diagnostics v${DiagnosticLogger.SCHEMA_VERSION})")
            appendLine("app=${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("os=Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}")
            appendLine("core=${BuildConfig.DESKET_CORE}")
            appendLine(runtime)
            appendLine("redacted=$redact")
            appendLine("characters=${model.libraryEntries.size} collections=${model.collections.size} active=${model.state != null}")
            appendLine("chat_enabled=${settings.optBoolean("enabled")} streaming=${settings.optBoolean("streaming")} service=$serviceUrl")
            appendLine("overlay=${model.overlayEnabled} overlay_permission=$overlayPermission")
            appendLine("motion=${model.motionSettings.mode.title} active_motion=${model.motionMode.title}")
            appendLine("sync_group=${model.hasSyncGroup} online=${model.syncOnlineCount}/${model.syncTotalCount} endpoint=$syncAddr conflicts=${model.syncConflicts.size}")
            appendLine("logger_events=${DiagnosticLogger.totalCount()} errors=${DiagnosticLogger.errorCount()} warns=${DiagnosticLogger.warnCount()} disk_bytes=${DiagnosticLogger.diskUsageBytes()}")
            appendLine(CompanionStats.report())
            if (model.syncMessage.isNotBlank()) {
                appendLine("sync_message=${if (redact) "[已隐藏]" else model.syncMessage}")
            }
            appendLine()
            appendLine("events.jsonl (${DiagnosticLogger.totalCount()}):")
            if (jsonlEvents.isBlank()) appendLine("(无日志记录)")
            else appendLine(jsonlEvents)
        }.trimEnd()
    }
    val saveLog = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-ndjson")) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write((jsonlEvents + if (jsonlEvents.isNotEmpty()) "\n" else "").toByteArray(Charsets.UTF_8))
                }
            }
        }
    }
    PageBody {
        Section(
            "导出日志与诊断",
            if (redact) "已按字段白名单隐藏服务地址、设备地址、密钥与聊天内容"
            else "未开启脱敏，将包含服务地址、设备地址与原始错误信息，但仍不含访问密钥和聊天记录",
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("隐藏隐私信息（推荐）", style = MaterialTheme.typography.bodyLarge)
                Switch(checked = redact, onCheckedChange = { redact = it })
            }
            Text(
                "应用版本：${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) / 格式：desket-diagnostics v${DiagnosticLogger.SCHEMA_VERSION}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "结构化事件：${DiagnosticLogger.totalCount()} 条（错误 ${DiagnosticLogger.errorCount()} / 警告 ${DiagnosticLogger.warnCount()}）/ 本地日志：${android.text.format.Formatter.formatShortFileSize(context, DiagnosticLogger.diskUsageBytes())}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "历史运行：${DiagnosticLogger.historyRuns().size} 次 / 最近错误：${DiagnosticLogger.latestErrorSummary() ?: "无"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            DiagnosticLogger.writeFailure()?.let { failure ->
                Text(
                    "最近一次日志写入状态：$failure",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(Date())
                    saveLog.launch("desket-pocket-$stamp.jsonl")
                }) { Text("导出日志文件") }
                OutlinedButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("Desket Pocket Log", logContent))
                    copied = true
                }) { Text(if (copied) "已复制" else "复制日志") }
                OutlinedButton(onClick = {
                    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, logContent)
                    context.startActivity(Intent.createChooser(intent, "分享日志与诊断"))
                }) { Text("分享") }
                if (DiagnosticLogger.totalCount() > 0) {
                    TextButton(onClick = { model.clearRecentIssues() }) {
                        Text("清空本次记录", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        Section("日志预览") {
            Text(
                text = logContent,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
        }
    }
}
