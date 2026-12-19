package com.time_inside.desket_pocket

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConversationPaletteTest {
    @Test
    fun darkCollectionKeepsTextReadableInLightMode() {
        val theme = JSONObject("""{"tokens":{"background":"#161616","foreground":"#161616","accent":"#ffaacc","muted":"invalid"}}""")
        val palette = requireNotNull(theme.conversationPalette())
        assertNull(palette.muted)
        val colors = palette.applyTo(lightColorScheme())
        assertEquals(Color(0xff161616), colors.surfaceContainerLow)
        assertEquals(colors.surfaceContainerLow, colors.surfaceContainerHigh)
        assertEquals(Color.White, colors.onSurface)
        assertEquals(Color(0xffffaacc), colors.primary)
    }

    @Test
    fun absentOrMalformedColorsKeepThePlatformTheme() {
        assertNull(JSONObject().conversationPalette())
        assertNull(JSONObject("""{"tokens":{"accent":"#abc","background":"red","font":"title"}}""").conversationPalette())
    }
}
