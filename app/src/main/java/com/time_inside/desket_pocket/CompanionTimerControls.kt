package com.time_inside.desket_pocket

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import java.util.Date

@Composable
internal fun CompanionTimerControls(model: PocketViewModel) {
    val context = LocalContext.current
    val entry = model.currentCharacter
    val timer = model.companionTimer
    val deadline = timer.deadline
    var choosing by rememberSaveable { mutableStateOf(false) }
    var permissionHelp by rememberSaveable { mutableStateOf(false) }
    var pendingMinutes by rememberSaveable { mutableIntStateOf(0) }
    var pendingKey by rememberSaveable { mutableStateOf<String?>(null) }

    fun start() {
        if (entry == null || entry.key != pendingKey || pendingMinutes == 0) return
        if (!timer.allowed()) permissionHelp = true
        else try {
            timer.start(entry, pendingMinutes, model.conversationPalette?.accent?.toArgb())
        } catch (failure: RuntimeException) {
            model.overlayError(failure.localizedMessage ?: "无法开始限时陪伴。")
        }
        pendingMinutes = 0
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { start() }
    SectionLabel("实时活动")
    GroupedSurface {
        if (deadline != null) {
            val time = DateFormat.getTimeFormat(context).format(Date(deadline))
            DestinationRow("结束计时", "限时陪伴 · 结束时间 $time", Icons.Default.Favorite, destructive = true) { timer.end() }
        } else {
            DestinationRow("开始限时陪伴", if (entry == null) "启动角色后可开始限时陪伴" else "在状态栏实时更新和锁屏显示倒计时，轻点回到对话。",
                Icons.Default.Favorite, enabled = entry != null && model.foreground && !model.busy) { choosing = true }
        }
        if (timer.supportsPromotion() && !timer.canPostPromoted()) {
            DestinationRow("开启实时更新显示", "允许通知提升至状态栏胶囊/岛（若系统支持）。", Icons.Default.Favorite) {
                val intent = if (Build.VERSION.SDK_INT >= 36) {
                    Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                } else {
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                }
                try {
                    context.startActivity(intent)
                } catch (_: RuntimeException) {
                    val fallback = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    try { context.startActivity(fallback) } catch (_: RuntimeException) { model.overlayError("请手动打开系统通知设置。") }
                }
            }
        }
    }
    if (choosing && entry != null) {
        AlertDialog(onDismissRequest = { choosing = false }, title = { Text("选择陪伴时长") }, text = {
            Column {
                for (minutes in listOf(30, 60)) {
                    TextButton(modifier = Modifier.fillMaxWidth(), onClick = {
                        choosing = false
                        pendingKey = entry.key
                        pendingMinutes = minutes
                        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else start()
                    }) { Text("$minutes 分钟") }
                }
            }
        }, confirmButton = { TextButton(onClick = { choosing = false }) { Text("取消") } })
    }
    if (permissionHelp) {
        AlertDialog(onDismissRequest = { permissionHelp = false }, title = { Text("需要允许通知") },
            text = { Text("请在系统设置中允许 Desket Pocket 发送通知，并开启「限时陪伴」通知，然后重新选择时长。") },
            confirmButton = {
                TextButton(onClick = {
                    permissionHelp = false
                    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    try { context.startActivity(intent) } catch (_: RuntimeException) { model.overlayError("请手动打开系统通知设置。") }
                }) { Text("前往设置") }
            }, dismissButton = { TextButton(onClick = { permissionHelp = false }) { Text("取消") } })
    }
}
