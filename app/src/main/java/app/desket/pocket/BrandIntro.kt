package app.desket.pocket

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.airbnb.lottie.LottieProperty
import com.airbnb.lottie.SimpleColorFilter
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.animateLottieCompositionAsState
import com.airbnb.lottie.compose.rememberLottieComposition
import com.airbnb.lottie.compose.rememberLottieDynamicProperties
import com.airbnb.lottie.compose.rememberLottieDynamicProperty
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

private const val BrandCompositionWidth = 1240f
private const val BrandMaxRenderedWidth = 460f
private const val BrandViewportGutter = 64f
private const val BrandLayerScale = 0.222814f
private const val BrandVerticalSlope = 0.1025f
private const val BrandPlayEndFrame = 118
private const val BrandLockupRevealFrame = 84f
private const val BrandHoldDurationMs = 320L
private const val BrandFinalFrame = 114f
private const val BrandTotalFrames = 118f
private val BrandExitEasing = CubicBezierEasing(0.76f, 0f, 0.24f, 1f)
private val BrandLockupEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

private enum class BrandIntroPhase { Playing, Holding, Exiting }

internal fun prepareBrandIntroJson(rawJson: String, viewportWidthDp: Float, viewportHeightDp: Float): String {
    val root = JSONObject(rawJson)
    root.put("op", BrandPlayEndFrame)
    val layers = root.optJSONArray("layers") ?: return root.toString()
    val renderedWidth = minOf(BrandMaxRenderedWidth, maxOf(1f, viewportWidthDp - BrandViewportGutter))
    val fitScale = renderedWidth / BrandCompositionWidth
    val visibleWidth = viewportWidthDp / fitScale
    val visibleHeight = viewportHeightDp / fitScale
    val horizontalTravel = visibleWidth / BrandLayerScale
    val verticalTravel = visibleHeight / BrandLayerScale

    fun findLayer(name: String): JSONObject? {
        for (i in 0 until layers.length()) {
            val layer = layers.optJSONObject(i) ?: continue
            if (layer.optString("nm") == name) return layer
        }
        return null
    }

    fun offsetLayerPaths(name: String, offsetX: Double, offsetY: Double) {
        val shapes = findLayer(name)?.optJSONArray("shapes") ?: return
        for (g in 0 until shapes.length()) {
            val items = shapes.optJSONObject(g)?.optJSONArray("it") ?: continue
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                if (item.optString("ty") != "sh") continue
                val ks = item.optJSONObject("ks") ?: continue
                if (ks.optInt("a") != 1) continue
                val firstKeyframe = ks.optJSONArray("k")?.optJSONObject(0) ?: continue
                val startShape = firstKeyframe.optJSONArray("s")?.optJSONObject(0) ?: continue
                val finalShape = firstKeyframe.optJSONArray("e")?.optJSONObject(0) ?: continue
                val finalVertices = finalShape.optJSONArray("v") ?: continue
                val shifted = JSONArray()
                for (v in 0 until finalVertices.length()) {
                    val point = finalVertices.optJSONArray(v) ?: continue
                    val x = point.optDouble(0, 0.0) + offsetX
                    val y = point.optDouble(1, 0.0) + offsetY
                    shifted.put(JSONArray().put(x).put(y))
                }
                startShape.put("v", shifted)
            }
        }
    }

    offsetLayerPaths("时-h", -horizontalTravel.toDouble(), 0.0)
    offsetLayerPaths("时-v", (verticalTravel * BrandVerticalSlope).toDouble(), -verticalTravel.toDouble())
    offsetLayerPaths("临-v", -(verticalTravel * BrandVerticalSlope).toDouble(), verticalTravel.toDouble())

    val linHorizontalPos = findLayer("临-h")?.optJSONObject("ks")?.optJSONObject("p")
    if (linHorizontalPos?.optInt("a") == 1) {
        val firstKeyframe = linHorizontalPos.optJSONArray("k")?.optJSONObject(0)
        firstKeyframe?.optJSONArray("s")?.put(0, visibleWidth.toDouble())
    }

    return root.toString()
}

@Composable
internal fun BrandIntroOverlay(
    targetIconBounds: Rect? = null,
    onFlyingChanged: (Boolean) -> Unit = {},
    onComplete: () -> Unit,
) {
    val context = LocalContext.current
    val reducedMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }

    DisposableEffect(Unit) {
        onDispose { onFlyingChanged(false) }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
    ) {
        val viewportWidthDp = maxWidth.value.coerceAtLeast(1f)
        val viewportHeightDp = maxHeight.value.coerceAtLeast(1f)
        val renderedWidthDp = minOf(BrandMaxRenderedWidth, maxOf(1f, viewportWidthDp - BrandViewportGutter)).dp

        val preparedJson by produceState<String?>(initialValue = null, viewportWidthDp, viewportHeightDp) {
            value = withContext(Dispatchers.Default) {
                runCatching {
                    val raw = context.assets.open("brand_intro.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
                    prepareBrandIntroJson(raw, viewportWidthDp, viewportHeightDp)
                }.getOrNull() ?: ""
            }
        }

        LaunchedEffect(preparedJson) {
            if (preparedJson == "") onComplete()
        }

        val readyJson = preparedJson?.takeIf { it.isNotEmpty() }
        if (readyJson == null) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
            return@BoxWithConstraints
        }

        BrandIntroPlayer(
            preparedJson = readyJson,
            renderedWidthDp = renderedWidthDp,
            reducedMotion = reducedMotion,
            targetIconBounds = targetIconBounds,
            onFlyingChanged = onFlyingChanged,
            onComplete = onComplete,
        )
    }
}

@Composable
private fun BrandIntroPlayer(
    preparedJson: String,
    renderedWidthDp: androidx.compose.ui.unit.Dp,
    reducedMotion: Boolean,
    targetIconBounds: Rect?,
    onFlyingChanged: (Boolean) -> Unit,
    onComplete: () -> Unit,
) {
    val compositionResult = rememberLottieComposition(
        spec = LottieCompositionSpec.JsonString(preparedJson),
    )
    val composition = compositionResult.value

    LaunchedEffect(compositionResult.isFailure) {
        if (compositionResult.isFailure) onComplete()
    }

    var phase by remember { mutableStateOf(BrandIntroPhase.Playing) }
    var sourceIconBounds by remember { mutableStateOf<Rect?>(null) }
    var flightStartBounds by remember { mutableStateOf<Rect?>(null) }
    var flightEndBounds by remember { mutableStateOf<Rect?>(null) }

    val animatedProgress by animateLottieCompositionAsState(
        composition = composition,
        isPlaying = composition != null && !reducedMotion && phase == BrandIntroPhase.Playing,
        iterations = 1,
    )

    val frameProgress = if (reducedMotion) BrandFinalFrame / BrandTotalFrames else animatedProgress
    val lockupVisible = reducedMotion || phase != BrandIntroPhase.Playing || frameProgress >= BrandLockupRevealFrame / BrandTotalFrames
    val lockupReveal by animateFloatAsState(
        targetValue = if (lockupVisible) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (reducedMotion) 0 else 440,
            easing = BrandLockupEasing,
        ),
        label = "brand-intro-lockup-reveal",
    )

    LaunchedEffect(composition, reducedMotion, animatedProgress) {
        if (composition == null || phase != BrandIntroPhase.Playing) return@LaunchedEffect
        if (reducedMotion || animatedProgress >= 0.999f) {
            phase = BrandIntroPhase.Holding
        }
    }

    val exitProgress = remember { Animatable(0f) }
    LaunchedEffect(phase) {
        when (phase) {
            BrandIntroPhase.Holding -> {
                delay(BrandHoldDurationMs)
                if (!reducedMotion) {
                    val from = sourceIconBounds
                    val to = targetIconBounds
                    if (from != null && to != null && from.width > 0f && to.width > 0f) {
                        flightStartBounds = from
                        flightEndBounds = to
                        onFlyingChanged(true)
                    }
                }
                phase = BrandIntroPhase.Exiting
            }
            BrandIntroPhase.Exiting -> {
                exitProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = if (reducedMotion) 180 else 900,
                        easing = if (reducedMotion) PocketMotion.EmphasizedDecelerate else BrandExitEasing,
                    ),
                )
                onFlyingChanged(false)
                onComplete()
            }
            BrandIntroPhase.Playing -> Unit
        }
    }

    val inkColor = MaterialTheme.colorScheme.onBackground
    val dynamicProperties = rememberLottieDynamicProperties(
        rememberLottieDynamicProperty(
            property = LottieProperty.COLOR_FILTER,
            value = SimpleColorFilter(inkColor.toArgb()),
            keyPath = arrayOf("**"),
        ),
    )

    val density = LocalDensity.current
    val isFlyingIcon = phase == BrandIntroPhase.Exiting && flightStartBounds != null && flightEndBounds != null

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = exitProgress.value
                    translationY = -size.height * 1.05f * p
                    alpha = if (p <= 0.28f) {
                        1f - 0.04f * (p / 0.28f)
                    } else {
                        0.96f * (1f - (p - 0.28f) / 0.72f)
                    }
                }
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                if (composition != null) {
                    LottieAnimation(
                        composition = composition,
                        progress = { frameProgress },
                        clipToCompositionBounds = false,
                        dynamicProperties = dynamicProperties,
                        modifier = Modifier
                            .width(renderedWidthDp)
                            .aspectRatio(31f / 10f),
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.graphicsLayer {
                        alpha = lockupReveal
                        translationY = with(density) { (10.dp * (1f - lockupReveal)).toPx() }
                    },
                ) {
                    Image(
                        painter = painterResource(R.drawable.desket_icon),
                        contentDescription = null,
                        modifier = Modifier
                            .size(40.dp)
                            .onGloballyPositioned { coords ->
                                if (phase != BrandIntroPhase.Exiting) {
                                    sourceIconBounds = coords.boundsInRoot()
                                }
                            }
                            .graphicsLayer { alpha = if (isFlyingIcon) 0f else 1f }
                            .clip(RoundedCornerShape(12.dp)),
                    )
                    Image(
                        painter = painterResource(R.drawable.desket_pocket_wordmark),
                        contentDescription = "Desket Pocket",
                        modifier = Modifier.height(20.dp),
                        contentScale = ContentScale.Fit,
                    )
                }
            }
        }

        if (isFlyingIcon) {
            val from = flightStartBounds!!
            val to = flightEndBounds!!
            val p = exitProgress.value
            val currentLeft = from.left + (to.left - from.left) * p
            val currentTop = from.top + (to.top - from.top) * p
            val currentWidth = with(density) { (from.width + (to.width - from.width) * p).toDp() }
            val currentHeight = with(density) { (from.height + (to.height - from.height) * p).toDp() }
            val currentRadius = lerp(12.dp, 10.dp, p)
            Image(
                painter = painterResource(R.drawable.desket_icon),
                contentDescription = null,
                modifier = Modifier
                    .offset { IntOffset(currentLeft.roundToInt(), currentTop.roundToInt()) }
                    .size(width = currentWidth, height = currentHeight)
                    .clip(RoundedCornerShape(currentRadius)),
            )
        }
    }
}
