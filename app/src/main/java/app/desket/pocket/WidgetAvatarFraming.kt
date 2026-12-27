package app.desket.pocket

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal enum class WidgetAvatarMode(val key: String, val label: String) {
    LARGE("large", "大头像"),
    BUST("bust", "上半身"),
    FULL("full", "全身");

    companion object {
        fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: BUST
    }
}

internal enum class WidgetAvatarPlacement {
    /** Full-bleed cover panel on the leading edge (opaque / edge-to-edge image). */
    COVER_LEADING,
    /** Transparent cutout anchored flush to the bottom-leading edges. */
    BOTTOM_LEADING,
    /** Transparent cutout anchored flush to the bottom-trailing edges. */
    BOTTOM_TRAILING,
    /** Transparent cutout anchored flush to the bottom edge inside the leading slot. */
    BOTTOM_CENTER_LEADING,
}

internal data class WidgetAvatarCrop(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val placement: WidgetAvatarPlacement,
    val topCropped: Boolean,
    val bottomCropped: Boolean,
    val leftCropped: Boolean,
    val rightCropped: Boolean,
    val opaque: Boolean,
) {
    val width: Int get() = right - left + 1
    val height: Int get() = bottom - top + 1
}

internal object WidgetAvatarFraming {
    private const val ALPHA_THRESHOLD = 16
    private const val EDGE_COVERAGE_THRESHOLD = 0.12f
    private const val OPAQUE_BORDER_THRESHOLD = 0.90f
    private const val TALL_ASPECT_THRESHOLD = 1.45f
    private const val UPPER_BODY_ASPECT = 1.25f

    fun analyze(width: Int, height: Int, alphaAt: (x: Int, y: Int) -> Int): WidgetAvatarCrop =
        analyze(width, height, WidgetAvatarMode.BUST, alphaAt)

    fun analyze(
        width: Int,
        height: Int,
        mode: WidgetAvatarMode,
        alphaAt: (x: Int, y: Int) -> Int,
    ): WidgetAvatarCrop {
        require(width > 0 && height > 0) { "Avatar dimensions must be positive" }

        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (alphaAt(x, y) > ALPHA_THRESHOLD) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }

        if (maxX < minX || maxY < minY) {
            return WidgetAvatarCrop(
                left = 0, top = 0, right = width - 1, bottom = height - 1,
                placement = WidgetAvatarPlacement.BOTTOM_CENTER_LEADING,
                topCropped = false, bottomCropped = false, leftCropped = false, rightCropped = false,
                opaque = false,
            )
        }

        var borderPixels = 0
        var opaqueBorderPixels = 0
        for (x in 0 until width) {
            borderPixels += 2
            if (alphaAt(x, 0) > ALPHA_THRESHOLD) opaqueBorderPixels++
            if (alphaAt(x, height - 1) > ALPHA_THRESHOLD) opaqueBorderPixels++
        }
        for (y in 1 until height - 1) {
            borderPixels += 2
            if (alphaAt(0, y) > ALPHA_THRESHOLD) opaqueBorderPixels++
            if (alphaAt(width - 1, y) > ALPHA_THRESHOLD) opaqueBorderPixels++
        }
        val opaque = borderPixels > 0 && opaqueBorderPixels.toFloat() / borderPixels >= OPAQUE_BORDER_THRESHOLD

        val rawW = maxX - minX + 1
        val rawH = maxY - minY + 1
        var cropBottom = maxY
        var forcedBottomCut = false
        val shouldCrop = when (mode) {
            WidgetAvatarMode.LARGE -> rawH.toFloat() / rawW > 1f
            WidgetAvatarMode.BUST -> rawH.toFloat() / rawW > TALL_ASPECT_THRESHOLD
            WidgetAvatarMode.FULL -> false
        }
        if (shouldCrop) {
            val targetH = max(1, (rawW * if (mode == WidgetAvatarMode.LARGE) 0.85f else UPPER_BODY_ASPECT).roundToInt())
            if (minY + targetH - 1 < maxY) {
                cropBottom = min(maxY, minY + targetH - 1)
                forcedBottomCut = true
            }
        }

        val cropH = cropBottom - minY + 1
        fun rowCoverage(row: Int): Float {
            var count = 0
            for (x in minX..maxX) if (alphaAt(x, row) > ALPHA_THRESHOLD) count++
            return count.toFloat() / rawW
        }
        fun colCoverage(col: Int): Float {
            var count = 0
            for (y in minY..cropBottom) if (alphaAt(col, y) > ALPHA_THRESHOLD) count++
            return count.toFloat() / cropH
        }
        val topCov = max(rowCoverage(minY), rowCoverage(min(cropBottom, minY + 1)))
        val bottomCov = max(rowCoverage(cropBottom), rowCoverage(max(minY, cropBottom - 1)))
        val leftCov = max(colCoverage(minX), colCoverage(min(maxX, minX + 1)))
        val rightCov = max(colCoverage(maxX), colCoverage(max(minX, maxX - 1)))

        val topCropped = opaque || topCov >= EDGE_COVERAGE_THRESHOLD
        val bottomCropped = opaque || forcedBottomCut || bottomCov >= EDGE_COVERAGE_THRESHOLD
        val leftCropped = opaque || leftCov >= EDGE_COVERAGE_THRESHOLD
        val rightCropped = opaque || rightCov >= EDGE_COVERAGE_THRESHOLD

        val placement = when {
            opaque -> WidgetAvatarPlacement.COVER_LEADING
            rightCropped && !leftCropped -> WidgetAvatarPlacement.BOTTOM_TRAILING
            leftCropped -> WidgetAvatarPlacement.BOTTOM_LEADING
            else -> WidgetAvatarPlacement.BOTTOM_CENTER_LEADING
        }

        return WidgetAvatarCrop(
            left = minX,
            top = minY,
            right = maxX,
            bottom = cropBottom,
            placement = placement,
            topCropped = topCropped,
            bottomCropped = bottomCropped,
            leftCropped = leftCropped,
            rightCropped = rightCropped,
            opaque = opaque,
        )
    }

    /** Computes the top-anchored source rectangle for cover-filling a target aspect ratio. */
    fun coverSourceRect(
        srcWidth: Int,
        srcHeight: Int,
        targetAspect: Float,
    ): IntArray {
        val srcAspect = srcWidth.toFloat() / srcHeight
        return if (srcAspect > targetAspect) {
            val w = max(1, (srcHeight * targetAspect).roundToInt())
            val x = (srcWidth - w) / 2
            intArrayOf(x, 0, x + w, srcHeight)
        } else {
            val h = max(1, (srcWidth / targetAspect).roundToInt())
            // Keep top/upper-body framed rather than cropping off the head.
            intArrayOf(0, 0, srcWidth, min(srcHeight, h))
        }
    }
}
