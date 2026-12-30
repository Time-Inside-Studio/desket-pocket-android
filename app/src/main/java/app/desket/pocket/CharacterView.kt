package app.desket.pocket

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.LruCache
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun Layer.assetAt(elapsed: Long): String? = if (frames.isEmpty()) asset
    else frames[(elapsed * fps / 1000 % frames.size).toInt()]

internal class SpritePlacement {
    private var frame: MotionFrame? = null
    var scaleX = 0f
        private set
    var scaleY = 0f
        private set
    var left = 0f
        private set
    var top = 0f
        private set

    fun clear() {
        frame = null
    }

    fun place(next: MotionFrame, width: Int, height: Int, maxUnit: Float = Float.MAX_VALUE) {
        frame = next
        val unit = (min(width.toFloat() / next.scene.width, height.toFloat() / next.scene.height) * .96f).coerceAtMost(maxUnit)
        scaleX = unit * next.scaleX * if (next.mirror) -1f else 1f
        scaleY = unit * next.scaleY
        left = (width - next.scene.width * scaleX) / 2 + next.x * unit
        top = (height + next.scene.height * unit) / 2 - next.scene.height * scaleY + next.y * unit
        if (unit == maxUnit && next.x == 0f && next.y == 0f) {
            left = left.roundToInt().toFloat()
            if (next.scaleY == 1f) top = top.roundToInt().toFloat()
        }
    }

    fun hit(screenX: Float, screenY: Float, alpha: (String, Float, Float) -> Int): Pair<Float, Float>? {
        val frame = frame ?: return null
        if (scaleX == 0f || scaleY == 0f) return null
        val localX = (screenX - left) / scaleX
        val localY = (screenY - top) / scaleY
        if (localX < 0 || localY < 0 || localX >= frame.scene.width || localY >= frame.scene.height) return null
        var opacity = 0f
        for (layer in frame.layers.asReversed()) {
            val id = layer.assetAt(frame.elapsed) ?: continue
            if (layer.scale == 0f || layer.width <= 0 || layer.height <= 0 || layer.opacity <= 0) continue
            val deltaX = localX - layer.left - layer.width / 2
            val deltaY = localY - layer.top - layer.height / 2
            val radians = Math.toRadians(layer.rotation.toDouble())
            val cosine = cos(radians).toFloat()
            val sine = sin(radians).toFloat()
            val horizontal = .5f + (deltaX * cosine + deltaY * sine) / (layer.scale * layer.width)
            val vertical = .5f + (deltaY * cosine - deltaX * sine) / (layer.scale * layer.height)
            if (horizontal < 0 || horizontal >= 1 || vertical < 0 || vertical >= 1) continue
            opacity += (1 - opacity) * layer.opacity * alpha(id, horizontal, vertical) / 255f
            if (opacity * 255 > 20) return localX / frame.scene.width to localY / frame.scene.height
        }
        return null
    }
}

internal class CharacterView @JvmOverloads constructor(context: Context, private val overlay: Boolean = false) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bounds = RectF()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val sprite = SpritePlacement()
    private val fadingSprite = SpritePlacement()
    private var images = emptyMap<String, ImageBitmap>()
    private var model: PocketViewModel? = null
    private var watching: Job? = null
    private var visible = false
    private val redraw = Runnable {
        if (visible && model?.rendering(overlay) == true) {
            if (overlay) CompanionStats.animationWakes++
            invalidate()
        }
    }
    private val cache = if (overlay) object : LruCache<List<Layer>, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: List<Layer>, value: Bitmap) = value.allocationByteCount
    } else null
    private var cacheScene: Scene? = null
    private var still: MotionFrame? = null
    private var originalSize = false
    private var downX = 0f
    private var downY = 0f
    private enum class Gesture { Idle, Pressed, Dragging, Consumed }
    private var gesture = Gesture.Idle
    private var pressedPoint: Pair<Float, Float>? = null
    var moveWindow: ((Int, Int) -> Unit)? = null
    var zoomWindow: ((Float, Float, Float) -> Unit)? = null
    var finishGesture: (() -> Unit)? = null
    var peek: OverlayEdge? = null
    var overlayVisual: OverlayVisual? = null
        set(value) {
            if (field?.width != value?.width || field?.height != value?.height) clearCache()
            field = value
        }
    private var lastFrame: MotionFrame? = null
    private var lastPose = ""
    private var fadingFrame: MotionFrame? = null
    private var fadeStarted = 0L
    private val longPress = Runnable {
        if (gesture == Gesture.Pressed && isShown && performLongClick()) {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            gesture = Gesture.Consumed
        }
    }
    private val pinch by lazy {
        ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                zoomWindow?.invoke(detector.scaleFactor, detector.focusX, detector.focusY)
                return true
            }
        }).apply {
            isQuickScaleEnabled = false
            isStylusScaleEnabled = false
        }
    }

    fun bind(value: PocketViewModel, interactive: Boolean, limitScale: Boolean = false) {
        val changed = model !== value
        model = value
        if (changed && isAttachedToWindow) observePlayer()
        originalSize = limitScale
        still = null
        isClickable = interactive
        contentDescription = value.state?.name
        invalidate()
    }

    fun preview(scene: Scene, textures: Map<String, ImageBitmap>) {
        watching?.cancel()
        removeCallbacks(redraw)
        model = null
        images = textures
        still = MotionFrame(scene, false, 0f, 0f, 1f, 1f, 0, false, scene.layers)
        isClickable = false
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        observePlayer()
    }

    private fun observePlayer() {
        watching?.cancel()
        val live = model ?: return
        watching = CoroutineScope(Dispatchers.Main.immediate).launch {
            snapshotFlow {
                if (live.rendering(overlay)) listOf(live.player, live.player.revision, live.motionMode, live.deepIdle) else null
            }.collect { signal ->
                removeCallbacks(redraw)
                if (signal != null && visible) invalidate() else {
                    images = emptyMap()
                    clearCache()
                }
            }
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visible = isVisible
        if (isVisible) invalidate() else {
            lastFrame = null
            sprite.clear()
            fadingSprite.clear()
            fadingFrame = null
            lastPose = ""
            removeCallbacks(redraw)
            removeCallbacks(longPress)
            gesture = Gesture.Idle
            clearCache()
        }
    }

    private fun clearCache() {
        cache?.evictAll() ?: return
        cacheScene = null
        CompanionStats.cacheBytes = 0
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (overlayVisual == null) clearCache()
    }

    override fun onDraw(canvas: Canvas) {
        val live = model
        val now = SystemClock.elapsedRealtime()
        val deep = overlay && live?.deepIdle == true
        removeCallbacks(redraw)
        if (live != null) {
            if (!visible || !live.rendering(overlay)) return
            if (images !== live.textures) clearCache()
            images = live.textures
        }
        val frame = still ?: live?.player?.sample(now, deep) ?: return
        val pose = live?.player?.pose.orEmpty()
        if (lastPose.isNotEmpty() && pose != lastPose && lastFrame != null) {
            fadingFrame = lastFrame
            fadeStarted = now
        }
        lastPose = pose
        lastFrame = frame
        if (live != null) {
            if (overlay) CompanionStats.drawn(now, live.unlocked)
            live.player.nextFrameDelay(frame, live.motionMode, deep, gesture == Gesture.Pressed || gesture == Gesture.Dragging)?.let { wait ->
                postOnAnimationDelayed(redraw, wait)
            }
        }
        canvas.save()
        val edge = peek
        val visual = overlayVisual
        if (visual != null) {
            canvas.translate(visual.centerX, visual.centerY)
            canvas.rotate(visual.angle)
            canvas.translate(-visual.width / 2f, -visual.height / 2f)
            sprite.place(frame, visual.width, visual.height)
        } else if (edge == null) {
            val base = if (originalSize) frame.scene.layers.maxByOrNull { it.width * it.height } else null
            val image = base?.let { images[it.asset] }
            val maxUnit = if (base != null && image != null && base.width > 0 && base.height > 0) {
                min(image.width / base.width, image.height / base.height)
            } else Float.MAX_VALUE
            sprite.place(frame, width, height, maxUnit)
        } else {
            sprite.place(frame, height, width)
            if (edge == OverlayEdge.LEFT) {
                canvas.translate(width.toFloat(), 0f)
                canvas.rotate(90f)
            } else {
                canvas.translate(0f, height.toFloat())
                canvas.rotate(-90f)
            }
        }
        val progress = ((now - fadeStarted) / 180f).coerceIn(0f, 1f)
        val previous = fadingFrame
        if (previous != null && progress < 1f) {
            fadingSprite.place(previous, visual?.width ?: width, visual?.height ?: height)
            val layer = canvas.saveLayerAlpha(null, ((1f - progress) * 255).roundToInt())
            canvas.translate(fadingSprite.left, fadingSprite.top)
            canvas.scale(fadingSprite.scaleX, fadingSprite.scaleY)
            drawLayers(canvas, previous.layers, previous.elapsed)
            canvas.restoreToCount(layer)
            postOnAnimation(redraw)
        } else if (previous != null) {
            fadingFrame = null
            fadingSprite.clear()
        }
        val layer = if (fadingFrame != null) canvas.saveLayerAlpha(null, (progress * 255).roundToInt()) else canvas.save()
        canvas.translate(sprite.left, sprite.top)
        canvas.scale(sprite.scaleX, sprite.scaleY)
        canvas.clipRect(0f, 0f, frame.scene.width.toFloat(), frame.scene.height.toFloat())
        if (cache != null && gesture != Gesture.Consumed && (frame.layers === frame.scene.layers || frame.layers === frame.scene.blink ||
                frame.scene.gaze.any { it === frame.layers })) drawCached(canvas, frame)
        else drawLayers(canvas, frame.layers, frame.elapsed)
        canvas.restoreToCount(layer)
        canvas.restore()
    }

    private fun drawCached(canvas: Canvas, frame: MotionFrame) {
        val entries = cache ?: return
        val scene = frame.scene
        if (cacheScene !== scene) {
            clearCache()
            cacheScene = scene
        }
        val unit = overlayVisual?.let { min(it.width.toFloat() / scene.width, it.height.toFloat() / scene.height) }
            ?: if (peek == null) min(width.toFloat() / scene.width, height.toFloat() / scene.height)
            else min(height.toFloat() / scene.width, width.toFloat() / scene.height)
        val pixelsX = (scene.width * unit * .96f).roundToInt().coerceAtLeast(1)
        val pixelsY = (scene.height * unit * .96f).roundToInt().coerceAtLeast(1)
        val layers = frame.layers
        val bytes = pixelsX.toLong() * pixelsY * 4
        var budget = entries.maxSize() / 2L
        var start = 0
        while (start < layers.size) {
            var end = start
            while (end < layers.size && layers[end].frames.size < 2) end++
            if (end == start) end++
            val group = if (start == 0 && end == layers.size) layers else layers.subList(start, end)
            start = end
            if (group.size < 2 || bytes > budget) {
                drawLayers(canvas, group, frame.elapsed)
                continue
            }
            budget -= bytes
            val bitmap = entries.get(group) ?: createBitmap(pixelsX, pixelsY).also { image ->
                val buffer = Canvas(image)
                buffer.scale(pixelsX.toFloat() / scene.width, pixelsY.toFloat() / scene.height)
                drawLayers(buffer, group, frame.elapsed)
                entries.put(group, image)
                CompanionStats.cacheBytes = entries.size()
                CompanionStats.peakBytes = maxOf(CompanionStats.peakBytes, entries.size())
            }
            bounds.set(0f, 0f, scene.width.toFloat(), scene.height.toFloat())
            paint.alpha = 255
            canvas.drawBitmap(bitmap, null, bounds, paint)
        }
    }

    private fun drawLayers(canvas: Canvas, layers: List<Layer>, elapsed: Long) {
        for (layer in layers) {
            val bitmap = images[layer.assetAt(elapsed)]?.asAndroidBitmap() ?: continue
            bounds.set(layer.left, layer.top, layer.left + layer.width, layer.top + layer.height)
            paint.alpha = (layer.opacity * 255).roundToInt().coerceIn(0, 255)
            canvas.save()
            canvas.rotate(layer.rotation, bounds.centerX(), bounds.centerY())
            canvas.scale(layer.scale, layer.scale, bounds.centerX(), bounds.centerY())
            canvas.drawBitmap(bitmap, null, bounds, paint)
            canvas.restore()
        }
    }

    private fun hit(event: MotionEvent): Pair<Float, Float>? {
        val point = overlayVisual?.let { visual ->
            val radians = Math.toRadians(visual.angle.toDouble())
            val dx = event.x - visual.centerX
            val dy = event.y - visual.centerY
            (dx * cos(radians).toFloat() + dy * sin(radians).toFloat() + visual.width / 2f) to
                (-dx * sin(radians).toFloat() + dy * cos(radians).toFloat() + visual.height / 2f)
        } ?: peek?.unrotate(event.x, event.y, width, height) ?: (event.x to event.y)
        return sprite.hit(point.first, point.second) { id, horizontal, vertical ->
            val bitmap = images[id]?.asAndroidBitmap()
            if (bitmap == null) 0 else bitmap.getPixel((horizontal * bitmap.width).toInt().coerceAtMost(bitmap.width - 1),
                (vertical * bitmap.height).toInt().coerceAtMost(bitmap.height - 1)) ushr 24
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isClickable) return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN && hit(event) == null) return false
        if (zoomWindow != null) pinch.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (overlay) model?.overlayInteraction()
                invalidate()
                downX = event.rawX
                downY = event.rawY
                gesture = Gesture.Pressed
                if (isLongClickable) postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                if (gesture == Gesture.Consumed || gesture == Gesture.Idle) return true
                val deltaX = event.rawX - downX
                val deltaY = event.rawY - downY
                if (gesture == Gesture.Dragging || abs(deltaX) > slop || abs(deltaY) > slop) {
                    removeCallbacks(longPress)
                    gesture = Gesture.Dragging
                    moveWindow?.invoke(deltaX.roundToInt(), deltaY.roundToInt())
                    downX = event.rawX
                    downY = event.rawY
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                removeCallbacks(longPress)
                gesture = Gesture.Consumed
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (overlay) model?.overlayInteraction()
                invalidate()
                removeCallbacks(longPress)
                val tap = gesture == Gesture.Pressed && event.actionMasked == MotionEvent.ACTION_UP
                gesture = Gesture.Idle
                if (tap) {
                    pressedPoint = hit(event) ?: return true
                    performClick()
                    pressedPoint = null
                } else finishGesture?.invoke()
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        watching?.cancel()
        watching = null
        removeCallbacks(redraw)
        clearCache()
        removeCallbacks(longPress)
        gesture = Gesture.Idle
        super.onDetachedFromWindow()
    }

    override fun performClick(): Boolean {
        super.performClick()
        val point = pressedPoint ?: (.5f to .5f)
        return model?.touch(point.first, point.second) == true
    }
}
