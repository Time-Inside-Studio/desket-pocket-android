package com.time_inside.desket_pocket

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal enum class ImmersiveBackgroundMode(val label: String, val detail: String) {
    Off("关闭", "使用纯色系统主题背景"),
    Recent("跟随角色", "优先使用当前角色所属合集背景，单角色自动回退立绘光晕"),
    Collection("指定合集", "固定使用某个已安装合集的主题背景"),
    Image("自定义图片", "从相册导入一张图片作为沉浸背景"),
}

internal enum class ImmersiveBackgroundScope(val label: String) {
    Home("仅我的空间"),
    All("全局页面"),
}

internal enum class ImmersiveBackgroundIntensity(val label: String, val factor: Float) {
    Soft("柔和", 0.72f),
    Standard("标准", 1.0f),
}

internal data class ImmersiveBackgroundSettings(
    val mode: ImmersiveBackgroundMode = ImmersiveBackgroundMode.Recent,
    val scope: ImmersiveBackgroundScope = ImmersiveBackgroundScope.Home,
    val intensity: ImmersiveBackgroundIntensity = ImmersiveBackgroundIntensity.Standard,
    val collectionId: String = "",
    val customImageStamp: Long = 0L,
)

internal data class ImmersiveBackdropArt(
    val sourceKey: String,
    val tint: ImageBitmap,
    val depth: ImageBitmap,
)

internal val LocalImmersiveBackdropActive = compositionLocalOf { false }

internal fun immersiveCustomImageFile(context: Context): File =
    File(File(context.filesDir, "immersive-background"), "custom.jpg")

internal fun saveImmersiveCustomImage(context: Context, uri: Uri): File {
    val maxInputBytes = 16 * 1024 * 1024
    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
        val buffer = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(chunk)
            if (read <= 0) break
            total += read
            require(total <= maxInputBytes) { "请选择 16 MB 以内的图片" }
            buffer.write(chunk, 0, read)
        }
        buffer.toByteArray()
    } ?: error("无法读取所选图片")

    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "所选文件不是有效图片" }

    val maxDim = 1080
    val longest = max(bounds.outWidth, bounds.outHeight)
    val sample = generateSequence(1) { it * 2 }.first { longest / it <= maxDim }
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }) ?: error("图片解码失败")

    val scaled = if (max(decoded.width, decoded.height) > maxDim) {
        val ratio = maxDim.toFloat() / max(decoded.width, decoded.height).toFloat()
        val targetW = (decoded.width * ratio).roundToInt().coerceAtLeast(1)
        val targetH = (decoded.height * ratio).roundToInt().coerceAtLeast(1)
        Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
            if (it !== decoded) decoded.recycle()
        }
    } else {
        decoded
    }

    val target = immersiveCustomImageFile(context)
    target.parentFile?.mkdirs()
    val temp = File(target.parentFile, "custom.tmp")
    try {
        FileOutputStream(temp).use { out ->
            check(scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)) { "保存背景图片失败" }
        }
        if (target.exists()) target.delete()
        check(temp.renameTo(target)) { "替换背景图片失败" }
    } finally {
        scaled.recycle()
        if (temp.exists()) temp.delete()
    }
    return target
}

internal fun buildImmersiveBackdropArt(file: File, sourceKey: String): ImmersiveBackdropArt? = runCatching {
    if (!file.isFile || file.length() !in 1L..16L * 1024 * 1024) return@runCatching null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth < 1 || bounds.outHeight < 1) return@runCatching null

    val targetLongEdge = 160
    val longest = max(bounds.outWidth, bounds.outHeight)
    val sample = generateSequence(1) { it * 2 }.first { longest / it <= targetLongEdge * 2 }
    val raw = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }) ?: return@runCatching null

    val ratio = targetLongEdge.toFloat() / max(raw.width, raw.height).toFloat()
    val w = (raw.width * ratio).roundToInt().coerceIn(24, targetLongEdge)
    val h = (raw.height * ratio).roundToInt().coerceIn(24, targetLongEdge)
    val base = if (raw.width == w && raw.height == h) raw else {
        Bitmap.createScaledBitmap(raw, w, h, true).also { raw.recycle() }
    }

    val depthBitmap = boxBlurBitmap(base, radius = 9, passes = 3)
    val tintBitmap = boxBlurBitmap(base, radius = 16, passes = 3)
    base.recycle()

    ImmersiveBackdropArt(
        sourceKey = sourceKey,
        tint = tintBitmap.asImageBitmap(),
        depth = depthBitmap.asImageBitmap(),
    )
}.getOrNull()

/**
 * Fast, allocation-light 3-pass separable box blur (Gaussian approximation) that works identically
 * across API 28..36 without requiring RenderEffect.
 */
private fun boxBlurBitmap(source: Bitmap, radius: Int, passes: Int): Bitmap {
    val w = source.width
    val h = source.height
    val r = radius.coerceIn(1, max(1, min(w, h) / 2))
    val pixels = IntArray(w * h)
    val temp = IntArray(w * h)
    source.getPixels(pixels, 0, w, 0, 0, w, h)

    // Compute weighted average of opaque pixels so transparent areas of character cutouts
    // adopt the artwork's own dominant tone instead of diluting into gray/black halos.
    var sumR = 0L
    var sumG = 0L
    var sumB = 0L
    var sumA = 0L
    for (c in pixels) {
        val a = (c ushr 24) and 0xFF
        if (a > 16) {
            sumR += ((c ushr 16) and 0xFF) * a
            sumG += ((c ushr 8) and 0xFF) * a
            sumB += (c and 0xFF) * a
            sumA += a
        }
    }
    val fillR = if (sumA > 0) (sumR / sumA).toInt() else 128
    val fillG = if (sumA > 0) (sumG / sumA).toInt() else 128
    val fillB = if (sumA > 0) (sumB / sumA).toInt() else 128
    for (i in pixels.indices) {
        val c = pixels[i]
        val a = (c ushr 24) and 0xFF
        if (a < 255) {
            val inv = 255 - a
            val red = (((c ushr 16) and 0xFF) * a + fillR * inv) / 255
            val green = (((c ushr 8) and 0xFF) * a + fillG * inv) / 255
            val blue = ((c and 0xFF) * a + fillB * inv) / 255
            pixels[i] = (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
        }
    }

    val div = 2 * r + 1
    repeat(passes) {
        // Horizontal pass
        for (y in 0 until h) {
            val row = y * w
            var rSum = 0
            var gSum = 0
            var bSum = 0
            for (k in -r..r) {
                val c = pixels[row + k.coerceIn(0, w - 1)]
                rSum += (c ushr 16) and 0xFF
                gSum += (c ushr 8) and 0xFF
                bSum += c and 0xFF
            }
            for (x in 0 until w) {
                temp[row + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                val outC = pixels[row + (x - r).coerceIn(0, w - 1)]
                val inC = pixels[row + (x + r + 1).coerceIn(0, w - 1)]
                rSum += ((inC ushr 16) and 0xFF) - ((outC ushr 16) and 0xFF)
                gSum += ((inC ushr 8) and 0xFF) - ((outC ushr 8) and 0xFF)
                bSum += (inC and 0xFF) - (outC and 0xFF)
            }
        }
        // Vertical pass
        for (x in 0 until w) {
            var rSum = 0
            var gSum = 0
            var bSum = 0
            for (k in -r..r) {
                val c = temp[k.coerceIn(0, h - 1) * w + x]
                rSum += (c ushr 16) and 0xFF
                gSum += (c ushr 8) and 0xFF
                bSum += c and 0xFF
            }
            for (y in 0 until h) {
                pixels[y * w + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                val outC = temp[(y - r).coerceIn(0, h - 1) * w + x]
                val inC = temp[(y + r + 1).coerceIn(0, h - 1) * w + x]
                rSum += ((inC ushr 16) and 0xFF) - ((outC ushr 16) and 0xFF)
                gSum += ((inC ushr 8) and 0xFF) - ((outC ushr 8) and 0xFF)
                bSum += (inC and 0xFF) - (outC and 0xFF)
            }
        }
    }

    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, w, 0, 0, w, h)
    }
}

private fun saturationBrightnessFilter(saturation: Float, brightness: Float = 1f): ColorFilter {
    val matrix = ColorMatrix().apply { setToSaturation(saturation) }
    if (brightness != 1f) {
        val scale = ColorMatrix(
            floatArrayOf(
                brightness, 0f, 0f, 0f, 0f,
                0f, brightness, 0f, 0f, 0f,
                0f, 0f, brightness, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            )
        )
        matrix.timesAssign(scale)
    }
    return ColorFilter.colorMatrix(matrix)
}

@Composable
internal fun ImmersiveBackdropLayer(
    art: ImmersiveBackdropArt?,
    intensity: ImmersiveBackgroundIntensity,
    dimmed: Boolean,
    modifier: Modifier = Modifier,
) {
    val dark = isSystemInDarkTheme()
    val surface = MaterialTheme.colorScheme.surface
    val strength = intensity.factor * if (dimmed) 0.55f else 1f

    val lightTintFilter = remember { saturationBrightnessFilter(1.85f) }
    val lightDepthFilter = remember { saturationBrightnessFilter(1.15f) }
    val darkTintFilter = remember { saturationBrightnessFilter(1.35f, 0.48f) }
    val darkDepthFilter = remember { saturationBrightnessFilter(1.20f) }

    Crossfade(
        targetState = art,
        animationSpec = tween(durationMillis = 420),
        modifier = modifier.fillMaxSize(),
        label = "immersive-backdrop",
    ) { current ->
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
        ) {
            drawRect(color = surface)
            if (current == null || size.width <= 0f || size.height <= 0f) return@Canvas

            val imgW = current.tint.width.toFloat().coerceAtLeast(1f)
            val imgH = current.tint.height.toFloat().coerceAtLeast(1f)
            // Cover + 1.12x overscan just like PC's scale(1.12) to keep edges clean
            val coverScale = max(size.width / imgW, size.height / imgH) * 1.12f
            val dstW = (imgW * coverScale).roundToInt().coerceAtLeast(1)
            val dstH = (imgH * coverScale).roundToInt().coerceAtLeast(1)
            val dstOffset = IntOffset(
                x = ((size.width - dstW) / 2f).roundToInt(),
                y = ((size.height - dstH) / 2f).roundToInt(),
            )
            val dstSize = IntSize(dstW, dstH)

            if (dark) {
                drawImage(
                    image = current.tint,
                    dstOffset = dstOffset,
                    dstSize = dstSize,
                    alpha = (0.58f * strength).coerceIn(0f, 1f),
                    colorFilter = darkTintFilter,
                    blendMode = BlendMode.Screen,
                )
                drawImage(
                    image = current.depth,
                    dstOffset = dstOffset,
                    dstSize = dstSize,
                    alpha = (0.42f * strength).coerceIn(0f, 1f),
                    colorFilter = darkDepthFilter,
                    blendMode = BlendMode.Softlight,
                )
                drawRect(
                    brush = Brush.verticalGradient(
                        0.0f to Color(0xFF121218).copy(alpha = 0.14f),
                        0.42f to surface.copy(alpha = 0.36f),
                        0.82f to surface.copy(alpha = 0.74f),
                        1.0f to surface.copy(alpha = 0.90f),
                    )
                )
            } else {
                drawImage(
                    image = current.tint,
                    dstOffset = dstOffset,
                    dstSize = dstSize,
                    alpha = (0.68f * strength).coerceIn(0f, 1f),
                    colorFilter = lightTintFilter,
                    blendMode = BlendMode.Color,
                )
                drawImage(
                    image = current.depth,
                    dstOffset = dstOffset,
                    dstSize = dstSize,
                    alpha = (0.65f * strength).coerceIn(0f, 1f),
                    colorFilter = lightDepthFilter,
                    blendMode = BlendMode.Softlight,
                )
                drawRect(
                    brush = Brush.verticalGradient(
                        0.0f to Color.White.copy(alpha = 0.22f),
                        0.38f to Color.Transparent,
                        0.78f to surface.copy(alpha = 0.68f),
                        1.0f to surface.copy(alpha = 0.88f),
                    )
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ImmersiveBackgroundSettingsCard(
    model: PocketViewModel,
    onChooseImage: () -> Unit,
) {
    val settings = model.immersiveBackground
    val activeCollections = remember(model.collections) { model.collections.filter { it.active } }
    val hasCustomImage = remember(settings.customImageStamp) { model.hasCustomImmersiveImage() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("沉浸背景", style = MaterialTheme.typography.titleSmall)
            StatusPill(
                text = settings.mode.label,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
        Text(
            text = settings.mode.detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ImmersiveBackgroundMode.entries.forEach { mode ->
                FilterChip(
                    selected = settings.mode == mode,
                    onClick = {
                        val nextCollection = if (mode == ImmersiveBackgroundMode.Collection && settings.collectionId.isBlank()) {
                            activeCollections.firstOrNull()?.id.orEmpty()
                        } else {
                            settings.collectionId
                        }
                        model.updateImmersiveBackground(settings.copy(mode = mode, collectionId = nextCollection))
                    },
                    label = { Text(mode.label) },
                )
            }
        }

        AnimatedVisibility(
            visible = settings.mode == ImmersiveBackgroundMode.Collection,
            enter = PocketMotion.expandReveal(),
            exit = PocketMotion.shrinkConceal(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("选择合集", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (activeCollections.isEmpty()) {
                    Text(
                        text = "暂无已安装的合集包，可先在资源包页面导入合集，或切换为「跟随角色」。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        activeCollections.forEach { group ->
                            FilterChip(
                                selected = settings.collectionId == group.id,
                                onClick = {
                                    model.updateImmersiveBackground(settings.copy(collectionId = group.id))
                                },
                                label = { Text(group.name) },
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = settings.mode == ImmersiveBackgroundMode.Image,
            enter = PocketMotion.expandReveal(),
            exit = PocketMotion.shrinkConceal(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FilledTonalButton(onClick = onChooseImage) {
                    Text(if (hasCustomImage) "更换图片" else "选择背景图片")
                }
                Text(
                    text = if (hasCustomImage) "已导入自定义图片" else "尚未选择图片",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }

        AnimatedVisibility(
            visible = settings.mode != ImmersiveBackgroundMode.Off,
            enter = PocketMotion.expandReveal(),
            exit = PocketMotion.shrinkConceal(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GroupedDivider()
                Text("作用范围", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    ImmersiveBackgroundScope.entries.forEachIndexed { index, scope ->
                        SegmentedButton(
                            selected = settings.scope == scope,
                            onClick = { model.updateImmersiveBackground(settings.copy(scope = scope)) },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = ImmersiveBackgroundScope.entries.size),
                        ) {
                            Text(scope.label)
                        }
                    }
                }
                Text("氛围浓度", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    ImmersiveBackgroundIntensity.entries.forEachIndexed { index, level ->
                        SegmentedButton(
                            selected = settings.intensity == level,
                            onClick = { model.updateImmersiveBackground(settings.copy(intensity = level)) },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = ImmersiveBackgroundIntensity.entries.size),
                        ) {
                            Text(level.label)
                        }
                    }
                }
            }
        }
    }
}
