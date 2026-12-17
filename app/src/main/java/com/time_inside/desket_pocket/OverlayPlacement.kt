package com.time_inside.desket_pocket

import kotlin.math.roundToInt

internal data class OverlayPlacement(
    val horizontal: Float = .08f,
    val vertical: Float = .18f,
    val scale: Float = 1f,
    val locked: Boolean = false,
)

internal data class OverlayVisibleBounds(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
)

internal data class OverlayFrame(val x: Int, val y: Int, val width: Int, val height: Int)

internal class OverlayArea(val width: Int, val height: Int, density: Float) {
    private val baseWidth = 184 * density
    private val baseHeight = 220 * density
    private val maxScale = minOf(2f, width / baseWidth, height / baseHeight)

    private data class Limits(val minX: Float, val maxX: Float, val minY: Float, val maxY: Float, val wide: Int, val tall: Int)

    private fun limits(position: OverlayPlacement, bounds: OverlayVisibleBounds): Limits {
        val scale = position.scale.coerceAtMost(maxScale)
        val wide = (baseWidth * scale).roundToInt()
        val tall = (baseHeight * scale).roundToInt()
        val minX = -wide * bounds.left
        val maxX = width - wide * bounds.right
        val minY = -tall * bounds.top
        val maxY = height - tall * bounds.bottom
        return Limits(minX, maxX, minY, maxY, wide, tall)
    }

    fun frame(position: OverlayPlacement, bounds: OverlayVisibleBounds = OverlayVisibleBounds()): OverlayFrame {
        val l = limits(position, bounds)
        val x = if (l.maxX >= l.minX) (l.minX + (l.maxX - l.minX) * position.horizontal).roundToInt()
        else ((l.minX + l.maxX) / 2f).roundToInt()
        val y = if (l.maxY >= l.minY) (l.minY + (l.maxY - l.minY) * position.vertical).roundToInt()
        else ((l.minY + l.maxY) / 2f).roundToInt()
        return OverlayFrame(x, y, l.wide, l.tall)
    }

    private fun place(position: OverlayPlacement, left: Float, top: Float, bounds: OverlayVisibleBounds): OverlayPlacement {
        val l = limits(position, bounds)
        val spanX = (l.maxX - l.minX).coerceAtLeast(1f)
        val spanY = (l.maxY - l.minY).coerceAtLeast(1f)
        return position.copy(
            horizontal = ((left - l.minX) / spanX).coerceIn(0f, 1f),
            vertical = ((top - l.minY) / spanY).coerceIn(0f, 1f),
        )
    }

    fun drag(position: OverlayPlacement, dx: Int, dy: Int, bounds: OverlayVisibleBounds = OverlayVisibleBounds()): OverlayPlacement {
        if (position.locked) return position
        val frame = frame(position, bounds)
        return place(position, (frame.x + dx).toFloat(), (frame.y + dy).toFloat(), bounds)
    }

    fun zoom(
        position: OverlayPlacement,
        factor: Float,
        focusX: Float,
        focusY: Float,
        bounds: OverlayVisibleBounds = OverlayVisibleBounds(),
    ): OverlayPlacement {
        if (position.locked || !factor.isFinite() || factor <= 0f) return position
        val current = position.scale.coerceAtMost(maxScale)
        val scale = (current * factor).coerceIn(minOf(.6f, maxScale), maxScale)
        val frame = frame(position, bounds)
        val offset = 1f - scale / current
        return place(position.copy(scale = scale), frame.x + focusX * offset, frame.y + focusY * offset, bounds)
    }
}
