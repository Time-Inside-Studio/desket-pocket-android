package com.time_inside.desket_pocket

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.json.JSONObject

private val hexColor = Regex("#[0-9a-fA-F]{6}")

internal fun JSONObject?.tint(key: String): Color? {
    val value = this?.optJSONObject("tokens")?.optString(key).orEmpty()
    return if (hexColor.matches(value)) Color(0xff000000L or value.substring(1).toLong(16)) else null
}

internal fun JSONObject.conversationPalette(): ConversationPalette? {
    val palette = ConversationPalette(tint("accent"), tint("background"), tint("foreground"), tint("muted"))
    return palette.takeUnless { it == ConversationPalette() }
}

private fun Color.readableOn(background: Color, ratio: Float): Color {
    val a = luminance()
    val b = background.luminance()
    if ((maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f) >= ratio) return this
    return if (b > 0.179f) Color.Black else Color.White
}

internal data class ConversationPalette(
    val accent: Color? = null,
    val background: Color? = null,
    val foreground: Color? = null,
    val muted: Color? = null,
) {
    fun applyTo(base: ColorScheme): ColorScheme {
        val surface = background ?: base.surfaceContainerLow
        val ink = (foreground ?: base.onSurface).readableOn(surface, 4.5f)
        val primary = (accent ?: base.primary).readableOn(surface, 3f)
        val secondary = (muted ?: base.onSurfaceVariant).readableOn(surface, 3f)
        return base.copy(
            primary = primary,
            onPrimary = base.onPrimary.readableOn(primary, 4.5f),
            surfaceContainerLow = surface,
            surfaceContainerHigh = background ?: base.surfaceContainerHigh,
            onSurface = ink,
            onSurfaceVariant = secondary,
            outline = secondary,
            outlineVariant = secondary.copy(alpha = 0.36f),
        )
    }
}
