package com.time_inside.desket_pocket

import kotlin.math.roundToInt

internal data class OverlayPlacement(
    val horizontal: Float = .08f,
    val vertical: Float = .18f,
    val scale: Float = 1f,
    val locked: Boolean = false,
    val edge: OverlayEdge? = null,
)

internal enum class OverlayEdge {
    LEFT, RIGHT;

    fun unrotate(horizontal: Float, vertical: Float, width: Int, height: Int): Pair<Float, Float> =
        if (this == LEFT) vertical to width - horizontal else height - vertical to horizontal

    fun rotated(bounds: OverlayVisibleBounds): OverlayVisibleBounds = if (this == LEFT)
        OverlayVisibleBounds(1f - bounds.bottom, bounds.left, 1f - bounds.top, bounds.right)
    else OverlayVisibleBounds(bounds.top, 1f - bounds.right, bounds.bottom, 1f - bounds.left)
}

internal data class OverlayVisibleBounds(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
)

internal data class OverlayFrame(val x: Int, val y: Int, val width: Int, val height: Int)

internal data class OverlayVisual(val centerX: Float, val centerY: Float, val width: Int, val height: Int, val angle: Float) {
    fun interpolate(to: OverlayVisual, fraction: Float) = OverlayVisual(
        centerX + (to.centerX - centerX) * fraction, centerY + (to.centerY - centerY) * fraction,
        (width + (to.width - width) * fraction).roundToInt(),
        (height + (to.height - height) * fraction).roundToInt(), angle + (to.angle - angle) * fraction,
    )

    fun frame(): OverlayFrame {
        val radians = Math.toRadians(angle.toDouble())
        val cosine = kotlin.math.abs(kotlin.math.cos(radians))
        val sine = kotlin.math.abs(kotlin.math.sin(radians))
        val wide = kotlin.math.ceil(width * cosine + height * sine - .0001).toInt()
        val tall = kotlin.math.ceil(height * cosine + width * sine - .0001).toInt()
        return OverlayFrame((centerX - wide / 2f).roundToInt(), (centerY - tall / 2f).roundToInt(), wide, tall)
    }
}

internal fun OverlayFrame.visual(edge: OverlayEdge?) = OverlayVisual(
    x + width / 2f, y + height / 2f, if (edge == null) width else height,
    if (edge == null) height else width, when (edge) { OverlayEdge.LEFT -> 90f; OverlayEdge.RIGHT -> -90f; null -> 0f },
)

internal class EdgeGesture(private val density: Float) {
    private var horizontal = 0
    private var vertical = 0

    fun reset() {
        horizontal = 0
        vertical = 0
    }

    fun drag(area: OverlayArea, position: OverlayPlacement, dx: Int, dy: Int, bounds: OverlayVisibleBounds): OverlayPlacement {
        if (position.locked) return position
        val edge = position.edge
        if (edge != null) {
            vertical = 0
            val inward = if (edge == OverlayEdge.LEFT) dx else -dx
            horizontal = (horizontal + inward).coerceAtLeast(0)
            if (horizontal < 12 * density) return area.drag(position, 0, dy, bounds)
            reset()
            return area.drag(position, dx, dy, bounds)
        }
        val next = area.drag(position, dx, dy, bounds)
        val before = area.frame(position, bounds)
        val after = area.frame(next, bounds)
        horizontal = when (next.horizontal) {
            0f -> horizontal.coerceAtMost(0) + dx - (after.x - before.x)
            1f -> horizontal.coerceAtLeast(0) + dx - (after.x - before.x)
            else -> 0
        }
        vertical = when {
            next.vertical == 1f -> vertical.coerceAtLeast(0) + dy - (after.y - before.y)
            dy <= 0 -> vertical.coerceAtMost(0) + dy
            else -> 0
        }
        if (kotlin.math.abs(horizontal) < 48 * density) return next
        val peek = if (horizontal < 0) OverlayEdge.LEFT else OverlayEdge.RIGHT
        reset()
        return next.copy(edge = peek)
    }

    fun pose(sitting: Boolean): String? = when {
        !sitting && vertical >= 18 * density -> "sitting"
        sitting && vertical <= -28 * density -> "standing"
        else -> null
    }
}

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
        val edge = position.edge ?: return OverlayFrame(x, y, l.wide, l.tall)
        val rotated = edge.rotated(bounds)
        val head = (rotated.right - rotated.left) * .25f
        val edgeX = if (edge == OverlayEdge.LEFT) -l.tall * (rotated.right - head)
            else width - l.tall * (rotated.left + head)
        val edgeY = -rotated.top * l.wide + (height - (rotated.bottom - rotated.top) * l.wide) * position.vertical
        return OverlayFrame(edgeX.roundToInt(), edgeY.roundToInt(), l.tall, l.wide)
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
        if (position.edge != null) {
            val inward = if (position.edge == OverlayEdge.LEFT) dx > 0 else dx < 0
            val restored = position.copy(edge = null, horizontal = if (position.edge == OverlayEdge.LEFT) 0f else 1f)
            if (inward) return drag(restored, dx, dy, bounds)
            val span = (height - frame(position, bounds).height * (bounds.right - bounds.left)).coerceAtLeast(1f)
            return position.copy(vertical = (position.vertical + dy / span).coerceIn(0f, 1f))
        }
        val frame = frame(position.copy(edge = null), bounds)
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
        if (position.edge != null) return position.copy(scale = scale)
        val frame = frame(position, bounds)
        val offset = 1f - scale / current
        return place(position.copy(scale = scale), frame.x + focusX * offset, frame.y + focusY * offset, bounds)
    }
}
