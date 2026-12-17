package com.time_inside.desket_pocket

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayPlacementTest {
    private val area = OverlayArea(640, 960, 1f)
    private val center = OverlayPlacement(.5f, .5f)

    @Test fun pinchKeepsFocusOnTheSameCharacterPoint() {
        val before = area.frame(center)
        val after = area.frame(area.zoom(center, 1.5f, 60f, 100f))
        assertEquals(before.x + 60, after.x + 90)
        assertEquals(before.y + 100, after.y + 150)
        assertEquals(276, after.width)
        assertEquals(330, after.height)
    }

    @Test fun lockBlocksDragAndZoomUntilUnlocked() {
        val locked = center.copy(locked = true)
        assertEquals(locked, area.drag(locked, 70, -80))
        assertEquals(locked, area.zoom(locked, 1.5f, 50f, 40f))
        val moved = area.drag(locked.copy(locked = false), 70, -80)
        assertEquals(area.frame(center).x + 70, area.frame(moved).x)
    }

    @Test fun positionAndScaleStayReachableAfterRotation() {
        val corner = area.drag(center, 2000, 2000)
        val largest = area.zoom(corner, 12f, 92f, 110f)
        assertEquals(2f, largest.scale, .001f)
        assertEquals(.6f, area.zoom(corner, .1f, 92f, 110f).scale, .001f)
        for (screen in listOf(area, OverlayArea(880, 300, 2f), OverlayArea(330, 700, 3f))) {
            val frame = screen.frame(largest)
            assertTrue(frame.x >= 0 && frame.y >= 0)
            assertEquals(screen.width, frame.width + frame.x)
            assertEquals(screen.height, frame.height + frame.y)
        }
    }

    @Test fun visibleBoundsAllowSpriteToReachAllFourScreenEdges() {
        val bounds = OverlayVisibleBounds(left = 0.2f, top = 0.15f, right = 0.8f, bottom = 0.95f)
        val topLeft = area.frame(area.drag(center, -2000, -2000, bounds), bounds)
        assertEquals(0, (topLeft.x + topLeft.width * bounds.left).toInt())
        assertEquals(0, (topLeft.y + topLeft.height * bounds.top).toInt())
        val bottomRight = area.frame(area.drag(center, 2000, 2000, bounds), bounds)
        assertEquals(area.width, kotlin.math.round(bottomRight.x + bottomRight.width * bounds.right).toInt())
        assertEquals(area.height, kotlin.math.round(bottomRight.y + bottomRight.height * bounds.bottom).toInt())
    }
}
