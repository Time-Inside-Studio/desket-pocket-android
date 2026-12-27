package app.desket.pocket

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.graphics.createBitmap
import kotlin.math.roundToInt

/** Renders the same sampled presentation frame that the companion view is showing. */
internal object WidgetAvatarRenderer {
    private const val outputSize = 512

    fun render(frame: MotionFrame, textures: Map<String, ImageBitmap>): Bitmap? {
        if (frame.scene.width <= 0 || frame.scene.height <= 0 || textures.isEmpty()) return null
        val output = createBitmap(outputSize, outputSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val placement = SpritePlacement().apply { place(frame, outputSize, outputSize) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.save()
        canvas.translate(placement.left, placement.top)
        canvas.scale(placement.scaleX, placement.scaleY)
        canvas.clipRect(0f, 0f, frame.scene.width.toFloat(), frame.scene.height.toFloat())
        var drawn = false
        for (layer in frame.layers) {
            val id = layer.assetAt(frame.elapsed) ?: continue
            val bitmap = textures[id]?.asAndroidBitmap() ?: continue
            if (layer.width <= 0f || layer.height <= 0f || layer.scale == 0f || layer.opacity <= 0f) continue
            val bounds = RectF(layer.left, layer.top, layer.left + layer.width, layer.top + layer.height)
            paint.alpha = (layer.opacity * 255).roundToInt().coerceIn(0, 255)
            canvas.save()
            canvas.rotate(layer.rotation, bounds.centerX(), bounds.centerY())
            canvas.scale(layer.scale, layer.scale, bounds.centerX(), bounds.centerY())
            canvas.drawBitmap(bitmap, null, bounds, paint)
            canvas.restore()
            drawn = true
        }
        canvas.restore()
        if (!drawn) {
            output.recycle()
            return null
        }
        return output
    }
}
