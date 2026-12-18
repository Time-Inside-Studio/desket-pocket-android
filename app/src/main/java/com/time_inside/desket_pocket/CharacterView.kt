package com.time_inside.desket_pocket

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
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

internal class CharacterView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bounds = RectF()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val sprite = SpritePlacement()
    private var images = emptyMap<String, ImageBitmap>()
    private var model: PocketViewModel? = null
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
        model = value
        originalSize = limitScale
        still = null
        isClickable = interactive
        contentDescription = value.state?.name
        invalidate()
    }

    fun preview(scene: Scene, textures: Map<String, ImageBitmap>) {
        model = null
        images = textures
        still = MotionFrame(scene, false, 0f, 0f, 1f, 1f, 0, false, scene.layers)
        isClickable = false
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val live = model
        if (live != null) {
            images = live.textures
            if (isShown && (live.foreground || live.floating)) postInvalidateDelayed(32L)
        }
        val frame = still ?: live?.player?.sample(SystemClock.elapsedRealtime()) ?: return
        canvas.save()
        val edge = peek
        if (edge == null) {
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
        canvas.translate(sprite.left, sprite.top)
        canvas.scale(sprite.scaleX, sprite.scaleY)
        canvas.clipRect(0f, 0f, frame.scene.width.toFloat(), frame.scene.height.toFloat())
        for (layer in frame.layers) {
            val bitmap = images[layer.assetAt(frame.elapsed)]?.asAndroidBitmap() ?: continue
            bounds.set(layer.left, layer.top, layer.left + layer.width, layer.top + layer.height)
            paint.alpha = (layer.opacity * 255).roundToInt().coerceIn(0, 255)
            canvas.save()
            canvas.rotate(layer.rotation, bounds.centerX(), bounds.centerY())
            canvas.scale(layer.scale, layer.scale, bounds.centerX(), bounds.centerY())
            canvas.drawBitmap(bitmap, null, bounds, paint)
            canvas.restore()
        }
        canvas.restore()
    }

    private fun hit(event: MotionEvent): Pair<Float, Float>? {
        val point = peek?.unrotate(event.x, event.y, width, height) ?: (event.x to event.y)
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
