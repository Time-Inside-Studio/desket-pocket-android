package app.desket.pocket

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayPlacementTest {
    @Test fun animatedPeekKeepsItsGeometryAtBothEndsAndCanReverse() {
        val original = OverlayFrame(0, 120, 184, 220)
        val tucked = OverlayFrame(-165, 160, 220, 184)
        val from = original.visual(null)
        val to = tucked.visual(OverlayEdge.LEFT)
        assertEquals(original, from.frame())
        assertEquals(tucked, to.frame())
        val middle = from.interpolate(to, .5f)
        assertEquals(45f, middle.angle, .001f)
        val envelope = middle.frame()
        assertTrue(envelope.width > 220 && envelope.height > 220)
        assertEquals(middle, middle.interpolate(from, 0f))
        assertEquals(from, middle.interpolate(from, 1f))
    }

    private val area = OverlayArea(640, 960, 1f)
    private val center = OverlayPlacement(.5f, .5f)

    @Test fun sideDragCountsOnlyOvershootAndFiltersInwardJitter() {
        val gesture = EdgeGesture(1f)
        val bounds = OverlayVisibleBounds()
        val atLeft = gesture.drag(area, center, -area.frame(center).x, 0, bounds)
        assertEquals(null, atLeft.edge)
        val peek = gesture.drag(area, atLeft, -48, 0, bounds)
        assertEquals(OverlayEdge.LEFT, peek.edge)
        val moved = gesture.drag(area, peek, 3, 30, bounds)
        assertEquals(OverlayEdge.LEFT, moved.edge)
        assertTrue(moved.vertical > peek.vertical)
        assertEquals(null, gesture.drag(area, moved, 9, 0, bounds).edge)
    }

    @Test fun bottomPushSitsAndDraggingUpKeepsTheSeatedPose() {
        val gesture = EdgeGesture(1f)
        val bounds = OverlayVisibleBounds()
        val bottom = gesture.drag(area, center, 0, area.frame(center).y, bounds)
        assertEquals(null, gesture.pose(false))
        gesture.drag(area, bottom, 0, 18, bounds)
        assertEquals("sitting", gesture.pose(false))
        gesture.reset()
        val raised = gesture.drag(area, bottom, 0, -27, bounds)
        assertEquals(null, gesture.pose(true))
        val moved = gesture.drag(area, raised, 0, -350, bounds)
        assertTrue(moved.vertical < raised.vertical)
        assertEquals(null, gesture.pose(true))
    }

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

    @Test fun sidePeekKeepsPartOfVisibleSpriteReachableAndPullingInRestoresIt() {
        val bounds = OverlayVisibleBounds(left = .2f, top = .1f, right = .8f, bottom = .9f)
        for (edge in OverlayEdge.entries) {
            val peek = center.copy(edge = edge)
            val frame = area.frame(peek, bounds)
            val left = frame.x + frame.width * bounds.left
            val right = frame.x + frame.width * bounds.right
            if (edge == OverlayEdge.LEFT) assertTrue(left < 0 && right > 0)
            else assertTrue(left < area.width && right > area.width)
            val inward = if (edge == OverlayEdge.LEFT) 20 else -20
            assertEquals(edge, area.drag(peek, -inward, 0, bounds).edge)
            assertEquals(null, area.drag(peek, inward, 0, bounds).edge)
            assertEquals(peek.copy(locked = true), area.drag(peek.copy(locked = true), inward, 0, bounds))
            val rotated = OverlayArea(880, 300, 2f).frame(peek, bounds)
            if (edge == OverlayEdge.LEFT) assertTrue(rotated.x + rotated.width * bounds.right > 0)
            else assertTrue(rotated.x + rotated.width * bounds.left < 880)
        }
    }

    @Test fun peekRotationAndHitTestingUseTheSameHeadAnchor() {
        val left = area.frame(center.copy(edge = OverlayEdge.LEFT))
        val right = area.frame(center.copy(edge = OverlayEdge.RIGHT))
        assertEquals(220, left.width)
        assertEquals(184, left.height)
        assertEquals(55, left.x + left.width)
        assertEquals(55, area.width - right.x)
        assertEquals(70f to 20f, OverlayEdge.LEFT.unrotate(200f, 70f, 220, 184))
        assertEquals(70f to 20f, OverlayEdge.RIGHT.unrotate(20f, 114f, 220, 184))
    }
}
