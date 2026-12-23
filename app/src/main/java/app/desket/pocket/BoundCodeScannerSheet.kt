package app.desket.pocket

import android.content.pm.PackageManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.LuminanceSource
import com.google.zxing.Result
import com.google.zxing.qrcode.QRCodeReader
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.Decoder
import com.journeyapps.barcodescanner.DecoderFactory
import com.journeyapps.barcodescanner.camera.CameraSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val TorchIcon: ImageVector by lazy {
    ImageVector.Builder("Torch", 24.dp, 24.dp, 24f, 24f).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(13f, 2.5f)
            lineTo(5.5f, 13f)
            lineTo(11.5f, 13f)
            lineTo(10.5f, 21.5f)
            lineTo(18.5f, 11f)
            lineTo(12.5f, 11f)
            close()
        }
    }.build()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BoundCodeScannerSheet(
    onScanned: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val hasFlash = remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)
    }
    var torch by remember { mutableStateOf(false) }
    var matched by remember { mutableStateOf(false) }
    val currentOnScanned by rememberUpdatedState(onScanned)
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    fun closeSmoothly(result: String? = null) {
        scope.launch {
            if (result != null) delay(160)
            runCatching { sheetState.hide() }
            currentOnDismiss()
            if (result != null) currentOnScanned(result)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("扫码加入设备组", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = if (matched) "已识别，正在配对…" else "将另一台设备上的配对码对准圆框",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (hasFlash) {
                        val torchLabel = if (torch) "关闭手电筒" else "打开手电筒"
                        TooltipIconButton(
                            tooltip = torchLabel,
                            onClick = { torch = !torch },
                            style = TooltipIconStyle.FilledTonal,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = if (torch) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = if (torch) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        ) {
                            Icon(TorchIcon, contentDescription = torchLabel, modifier = Modifier.size(20.dp))
                        }
                    }
                    TooltipIconButton(
                        tooltip = "关闭扫码",
                        onClick = { closeSmoothly() },
                        style = TooltipIconStyle.FilledTonal,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "关闭扫码", modifier = Modifier.size(20.dp))
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xFF0E0F14)),
                contentAlignment = Alignment.Center,
            ) {
                BoundCodeCameraPreview(
                    torch = torch,
                    active = !matched,
                    onCode = { code ->
                        if (!matched) {
                            matched = true
                            torch = false
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            closeSmoothly(code)
                        }
                    },
                )
                CircularScanOverlay(matched = matched)
            }

            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Text(
                    text = "支持 Desket Bound Code 与兼容二维码，向下滑动关闭",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun BoundCodeCameraPreview(
    torch: Boolean,
    active: Boolean,
    onCode: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnCode by rememberUpdatedState(onCode)
    val currentActive by rememberUpdatedState(active)
    val barcodeView = remember(context) {
        BarcodeView(context).apply {
            isUseTextureView = true
            marginFraction = 0.05
            cameraSettings = CameraSettings().apply {
                isAutoFocusEnabled = true
                focusMode = CameraSettings.FocusMode.CONTINUOUS
            }
            decoderFactory = DecoderFactory {
                object : Decoder(QRCodeReader()) {
                    override fun decode(source: LuminanceSource): Result? {
                        val invite = DesketBoundCode.read(source)
                        if (invite != null) return Result(invite, null, emptyArray(), BarcodeFormat.QR_CODE)
                        return super.decode(source)
                    }
                }
            }
            decodeSingle { result ->
                result?.text?.trim()?.takeIf { it.isNotEmpty() }?.let { currentOnCode(it) }
            }
        }
    }

    DisposableEffect(lifecycleOwner, barcodeView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> if (currentActive) barcodeView.resume()
                Lifecycle.Event.ON_PAUSE -> {
                    barcodeView.setTorch(false)
                    barcodeView.pause()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && currentActive) {
            barcodeView.resume()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            barcodeView.setTorch(false)
            barcodeView.pause()
        }
    }

    AndroidView(
        factory = { barcodeView },
        modifier = Modifier.fillMaxSize(),
        update = { view ->
            view.setTorch(torch && active)
            if (!active) view.pause()
        },
    )
}

@Composable
private fun CircularScanOverlay(matched: Boolean) {
    val pulseTransition = rememberInfiniteTransition(label = "scan-ring-pulse")
    val haloAlpha by pulseTransition.animateFloat(
        initialValue = 0.14f,
        targetValue = 0.34f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = PocketMotion.Emphasized),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "halo-alpha",
    )
    val ringColor by animateColorAsState(
        targetValue = if (matched) Color(0xFF10B981) else Color.White,
        animationSpec = tween(durationMillis = PocketMotion.Short4),
        label = "ring-color",
    )

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
    ) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = minOf(size.width, size.height) * 0.40f

        // Dimmed surround with a clean circular aperture
        drawRect(color = Color.Black.copy(alpha = 0.50f))
        drawCircle(
            color = Color.Transparent,
            radius = radius,
            center = center,
            blendMode = BlendMode.Clear,
        )

        // Subtle soft outer halo for visual depth
        drawCircle(
            color = ringColor.copy(alpha = if (matched) 0.45f else haloAlpha),
            radius = radius + 4.dp.toPx(),
            center = center,
            style = Stroke(width = 1.5.dp.toPx()),
        )

        // Crisp white circular scan frame border
        drawCircle(
            color = ringColor,
            radius = radius,
            center = center,
            style = Stroke(width = 2.6.dp.toPx()),
        )
    }
}
