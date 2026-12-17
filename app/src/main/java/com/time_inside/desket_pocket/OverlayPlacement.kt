package com.time_inside.desket_pocket

import kotlin.math.roundToInt

internal data class OverlayPlacement(
    val horizontal: Float = .08f,
    val vertical: Float = .18f,
    val scale: Float = 1f,
    val locked: Boolean = false,
)

internal data class OverlayFrame(val x: Int, val y: Int, val width: Int, val height: Int)

internal class OverlayArea(val width: Int, val height: Int, density: Float) {
    private val baseWidth = 184 * density
    private val baseHeight = 220 * density
    private val maxScale = minOf(2f, width / baseWidth, height / baseHeight)

    fun frame(position: OverlayPlacement): OverlayFrame {
        val scale = position.scale.coerceAtMost(maxScale)
        val wide = (baseWidth * scale).roundToInt()
        val tall = (baseHeight * scale).roundToInt()
        return OverlayFrame(((width - wide) * position.horizontal).roundToInt(),
            ((height - tall) * position.vertical).roundToInt(), wide, tall)
    }

    private fun place(position: OverlayPlacement, left: Float, top: Float): OverlayPlacement {
        val frame = frame(position)
        return position.copy(horizontal = (left / (width - frame.width).coerceAtLeast(1)).coerceIn(0f, 1f),
            vertical = (top / (height - frame.height).coerceAtLeast(1)).coerceIn(0f, 1f))
    }

    fun drag(position: OverlayPlacement, dx: Int, dy: Int): OverlayPlacement {
        if (position.locked) return position
        val frame = frame(position)
        return place(position, (frame.x + dx).toFloat(), (frame.y + dy).toFloat())
    }

    fun zoom(position: OverlayPlacement, factor: Float, focusX: Float, focusY: Float): OverlayPlacement {
        if (position.locked || !factor.isFinite() || factor <= 0f) return position
        val current = position.scale.coerceAtMost(maxScale)
        val scale = (current * factor).coerceIn(minOf(.6f, maxScale), maxScale)
        val frame = frame(position)
        val offset = 1f - scale / current
        return place(position.copy(scale = scale), frame.x + focusX * offset, frame.y + focusY * offset)
    }
}
