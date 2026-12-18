package com.time_inside.desket_pocket

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat

internal enum class MotionMode(val title: String, val idleMs: Long, val gestureFps: Int, val actionFps: Int,
                              val speechFps: Int, val breathingFps: Int, val syncMinutes: Int) {
    Smooth("流畅优先", 60_000, 60, 30, 24, 10, 15),
    Balanced("均衡", 30_000, 60, 24, 16, 8, 15),
    Saver("省电", 10_000, 30, 15, 12, 6, 30),
}

internal data class PowerState(val unlocked: Boolean, val saving: Boolean, val charging: Boolean)

internal data class MotionSettings(val mode: MotionMode = MotionMode.Balanced, val followSaver: Boolean = true,
                                  val boostCharging: Boolean = false) {
    fun effective(power: PowerState) = when {
        followSaver && power.saving -> MotionMode.Saver
        boostCharging && power.charging -> MotionMode.Smooth
        else -> mode
    }
}

internal class CompanionPower(private val context: Context) : BroadcastReceiver() {
    private val power = context.getSystemService(PowerManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val battery = context.getSystemService(BatteryManager::class.java)
    private var update: ((PowerState, Boolean) -> Unit)? = null

    fun current() = PowerState(power.isInteractive && !keyguard.isKeyguardLocked, power.isPowerSaveMode, battery.isCharging)

    fun start(listener: (PowerState, Boolean) -> Unit) {
        update = listener
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(BatteryManager.ACTION_CHARGING)
            addAction(BatteryManager.ACTION_DISCHARGING)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, this, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        listener(current(), false)
    }

    override fun onReceive(context: Context, intent: Intent) {
        val state = current()
        update?.invoke(if (intent.action == Intent.ACTION_SCREEN_OFF) state.copy(unlocked = false) else state,
            intent.action == Intent.ACTION_TIME_CHANGED || intent.action == Intent.ACTION_TIMEZONE_CHANGED)
    }

    fun stop() {
        context.unregisterReceiver(this)
        update = null
    }
}

internal object CompanionStats {
    private val seconds = LongArray(60) { -1L }
    private val frames = IntArray(60)
    private var idleSince: Long? = null
    private var idleMs = 0L
    private var totalFrames = 0L
    private var idleFrames = 0L
    private var lockedFrames = 0L
    var animationWakes = 0L
    var syncAttempts = 0L
    var syncFailures = 0L
    var syncWorkers = 0L
    var careWorkers = 0L
    var cacheBytes = 0
    var peakBytes = 0

    fun idle(enabled: Boolean) {
        if (enabled == (idleSince != null)) return
        val now = SystemClock.elapsedRealtime()
        idleSince?.let { idleMs += now - it }
        idleSince = if (enabled) now else null
    }

    fun drawn(now: Long, unlocked: Boolean) {
        totalFrames++
        if (idleSince != null) idleFrames++
        if (!unlocked) lockedFrames++
        val second = now / 1000
        val slot = (second % seconds.size).toInt()
        if (seconds[slot] != second) {
            seconds[slot] = second
            frames[slot] = 0
        }
        frames[slot]++
    }

    fun report(): String {
        val now = SystemClock.elapsedRealtime()
        val recent = seconds.indices.sumOf { if (seconds[it] >= 0 && now / 1000 - seconds[it] in 0L..59L) frames[it] else 0 }
        val duration = idleMs + (idleSince?.let { now - it } ?: 0L)
        return "本次进程 · 悬浮绘制 $totalFrames 帧（近 60 秒 $recent 帧，锁屏/熄屏 $lockedFrames 帧）\n" +
            "深度待机 ${duration / 1000} 秒 / $idleFrames 帧 · 动画唤醒 $animationWakes 次\n" +
            "图层缓存 ${cacheBytes / 1024} KiB · 峰值 ${peakBytes / 1024} KiB\n" +
            "同步核对 $syncAttempts 次 · 失败 $syncFailures 次 · 系统任务启动：同步 $syncWorkers 次，关心 $careWorkers 次"
    }
}
