package app.desket.pocket

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class ExternalCompanionTest {
    private val entry = CharacterEntry("pack-a", "example.a", "小白", "1")

    @Test fun snapshotOnlyReflectsSharedFields() {
        val state = PocketState(hunger = 101, energy = 42, cleanliness = -2)
        val snapshot = CompanionSnapshot(entry, state)
        assertEquals(CompanionSnapshot(entry.key, entry.name, 100, 42, 0), snapshot)
        assertEquals(snapshot, CompanionSnapshot(entry, state.copy(status = "私密内容", sleeping = true,
            messages = listOf(ChatLine("id", true, "对话")))))
        assertEquals(40, CompanionSnapshot(entry.copy(name = "长".repeat(55)), state).name.length)
    }

    @Test fun snapshotCarriesAppearanceAndIndependentMeterVisibility() {
        val state = PocketState(details = JSONObject("{\"settings\":{\"outfit\":\"casual\",\"pose\":\"sitting\",\"expression\":\"happy\"}}"))
        val snapshot = CompanionSnapshot(entry, state, showMeters = false)
        assertEquals("casual", snapshot.outfit)
        assertEquals("sitting", snapshot.pose)
        assertEquals("happy", snapshot.expression)
        assertFalse(snapshot.showMeters)
        assertEquals(WidgetAvatarMode.BUST, snapshot.avatarMode)
        assertEquals(WidgetAvatarMode.FULL, CompanionSnapshot(entry, state, avatarMode = WidgetAvatarMode.FULL).avatarMode)
    }

    @Test fun widgetTapActionDefaultsToQuickChat() {
        assertEquals(WidgetTapAction.QUICK_CHAT, WidgetTapAction.fromKey(null))
        assertEquals(WidgetTapAction.WARDROBE, WidgetTapAction.fromKey("wardrobe"))
    }

    @Test fun refreshOnChangeOrAfterFifteenMinutes() {
        val snapshot = CompanionSnapshot(entry, PocketState())
        assertTrue(snapshot.needsUpdate(null, 0, 1))
        assertFalse(snapshot.needsUpdate(snapshot, 1000, 900999))
        assertTrue(snapshot.needsUpdate(snapshot, 1000, 901000))
        assertTrue(snapshot.needsUpdate(snapshot, 1000, 999))
        assertTrue(snapshot.needsUpdate(snapshot.copy(energy = 1), 1000, 1001))
        assertTrue(snapshot.needsUpdate(snapshot.copy(key = "pack-b"), 1000, 1001))
        assertTrue(snapshot.needsUpdate(snapshot.copy(appearanceRevision = 1), 1000, 1001))
    }

    @Test fun timerOnlyRestoresForSamePackageBeforeExpiry() {
        for (minutes in listOf(30, 60)) {
            val timer = TimerSession.start(entry.key, minutes, 500)
            val end = 500L + minutes * 60_000L
            assertEquals(minutes * 60_000L, timer.remaining(entry.key, 500))
            assertNull(timer.remaining("other-version", 501))
            assertEquals(1L, timer.remaining(entry.key, end - 1))
            assertNull(timer.remaining(entry.key, end))
            assertNull(timer.remaining(entry.key, end + 1))
        }
        assertThrows(IllegalArgumentException::class.java) { TimerSession.start(entry.key, 31, 0) }
    }
}
