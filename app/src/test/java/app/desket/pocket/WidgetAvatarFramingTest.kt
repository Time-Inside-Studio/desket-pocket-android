package app.desket.pocket

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetAvatarFramingTest {
    private fun canvas(width: Int, height: Int, alpha: (Int, Int) -> Int): (Int, Int) -> Int = { x, y ->
        require(x in 0 until width && y in 0 until height)
        alpha(x, y)
    }

    @Test fun opaqueSquareUsesFullBleedLeadingCover() {
        val crop = WidgetAvatarFraming.analyze(100, 100, canvas(100, 100) { _, _ -> 255 })
        assertTrue(crop.opaque)
        assertEquals(WidgetAvatarPlacement.COVER_LEADING, crop.placement)
        assertEquals(0, crop.left)
        assertEquals(0, crop.top)
        assertEquals(99, crop.right)
        assertEquals(99, crop.bottom)
    }

    @Test fun bottomCroppedCutoutTrimsTransparentMarginAndCentersAtBottom() {
        val crop = WidgetAvatarFraming.analyze(100, 100, canvas(100, 100) { x, y ->
            if (x in 20..79 && y in 25..91) 255 else 0
        })
        assertFalse(crop.opaque)
        // Flat edge at all sides inside the image rectangle is detected as cropped.
        // Test a tapered-side cutout with only the bottom flat-cropped.
        val bust = WidgetAvatarFraming.analyze(100, 100, canvas(100, 100) { x, y ->
            when {
                y !in 20..91 -> 0
                y == 91 && x in 25..74 -> 255
                y in 20..90 && x in 48..51 -> 255
                y == 55 && (x == 18 || x == 81) -> 255 // intact shoulder tips
                else -> 0
            }
        })
        assertEquals(91, bust.bottom)
        assertEquals(20, bust.top)
        assertTrue(bust.bottomCropped)
        assertFalse(bust.leftCropped)
        assertFalse(bust.rightCropped)
        assertEquals(WidgetAvatarPlacement.BOTTOM_CENTER_LEADING, bust.placement)
        // Ensure transparent bottom padding was trimmed from the first test case too.
        assertEquals(91, crop.bottom)
    }

    @Test fun leftCroppedCutoutAnchorsBottomLeading() {
        val crop = WidgetAvatarFraming.analyze(100, 100, canvas(100, 100) { x, y ->
            when {
                y !in 18..95 -> 0
                x == 6 && y in 50..95 -> 255 // flat left crop with slight outer padding
                y == 95 && x in 6..62 -> 255
                y == 50 && x == 70 -> 255 // narrow right reach
                else -> 0
            }
        })
        assertTrue(crop.leftCropped)
        assertFalse(crop.rightCropped)
        assertTrue(crop.bottomCropped)
        assertEquals(6, crop.left)
        assertEquals(95, crop.bottom)
        assertEquals(WidgetAvatarPlacement.BOTTOM_LEADING, crop.placement)
    }

    @Test fun rightCroppedCutoutAnchorsBottomTrailing() {
        val crop = WidgetAvatarFraming.analyze(100, 100, canvas(100, 100) { x, y ->
            when {
                y !in 18..95 -> 0
                x == 93 && y in 50..95 -> 255 // flat right crop with slight outer padding
                y == 95 && x in 38..93 -> 255
                y == 50 && x == 30 -> 255 // narrow left reach
                else -> 0
            }
        })
        assertTrue(crop.rightCropped)
        assertFalse(crop.leftCropped)
        assertTrue(crop.bottomCropped)
        assertEquals(93, crop.right)
        assertEquals(95, crop.bottom)
        assertEquals(WidgetAvatarPlacement.BOTTOM_TRAILING, crop.placement)
    }

    @Test fun tallPortraitCropsToUpperBodyAndFlushesBottom() {
        val crop = WidgetAvatarFraming.analyze(100, 300, canvas(100, 300) { x, y ->
            if (x in 15..84 && y in 10..289) 255 else 0
        })
        assertFalse(crop.opaque)
        assertEquals(10, crop.top)
        assertTrue(crop.bottomCropped)
        assertTrue(crop.bottom < 120)
        assertEquals(88, crop.height) // 70 * 1.25 rounded
    }

    @Test fun explicitAvatarModesChooseLargeBustOrFullHeight() {
        val alpha = canvas(100, 300) { x, y -> if (x in 15..84 && y in 10..289) 255 else 0 }
        val large = WidgetAvatarFraming.analyze(100, 300, WidgetAvatarMode.LARGE, alpha)
        val bust = WidgetAvatarFraming.analyze(100, 300, WidgetAvatarMode.BUST, alpha)
        val full = WidgetAvatarFraming.analyze(100, 300, WidgetAvatarMode.FULL, alpha)
        assertTrue(large.height < bust.height)
        assertEquals(88, bust.height)
        assertEquals(280, full.height)
        assertEquals(289, full.bottom)
    }

    @Test fun coverSourceRectPreservesTopOnTallImages() {
        val rect = WidgetAvatarFraming.coverSourceRect(100, 200, 1.0f)
        assertEquals(0, rect[0])
        assertEquals(0, rect[1])
        assertEquals(100, rect[2])
        assertEquals(100, rect[3])

        val wide = WidgetAvatarFraming.coverSourceRect(200, 100, 1.0f)
        assertEquals(50, wide[0])
        assertEquals(0, wide[1])
        assertEquals(150, wide[2])
        assertEquals(100, wide[3])
    }
}
