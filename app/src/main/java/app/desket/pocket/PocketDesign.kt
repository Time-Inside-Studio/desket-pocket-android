package app.desket.pocket

import android.os.Build
import androidx.compose.runtime.remember
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal object PocketMotion {
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
    val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)
    val Emphasized = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)
    const val Short2 = 100
    const val Short3 = 150
    const val Short4 = 200
    const val Medium1 = 250
    const val Medium2 = 300
    const val Medium3 = 350

    /** Material 3 Shared X-Axis transition for hierarchical push/pop navigation. */
    fun sharedAxisX(forward: Boolean): ContentTransform {
        val enterOffset: (Int) -> Int = { width -> if (forward) (width * 0.16f).toInt() else -(width * 0.10f).toInt() }
        val exitOffset: (Int) -> Int = { width -> if (forward) -(width * 0.08f).toInt() else (width * 0.16f).toInt() }
        val enter = slideInHorizontally(
            animationSpec = tween(durationMillis = Medium2, easing = EmphasizedDecelerate),
            initialOffsetX = enterOffset,
        ) + fadeIn(
            animationSpec = tween(durationMillis = Medium1, delayMillis = 35, easing = EmphasizedDecelerate),
        )
        val exit = slideOutHorizontally(
            animationSpec = tween(durationMillis = Short4, easing = EmphasizedAccelerate),
            targetOffsetX = exitOffset,
        ) + fadeOut(
            animationSpec = tween(durationMillis = Short3, easing = EmphasizedAccelerate),
        )
        return ContentTransform(
            targetContentEnter = enter,
            initialContentExit = exit,
            targetContentZIndex = if (forward) 1f else 0f,
            sizeTransform = SizeTransform(clip = false),
        )
    }

    /** Material 3 lateral fade-through for bottom bar and segmented tab switches. */
    fun tabSwitch(direction: Int): ContentTransform {
        val sign = when {
            direction > 0 -> 1
            direction < 0 -> -1
            else -> 0
        }
        val enter = fadeIn(
            animationSpec = tween(durationMillis = Medium1, delayMillis = 30, easing = EmphasizedDecelerate),
        ) + scaleIn(
            initialScale = 0.985f,
            animationSpec = tween(durationMillis = Medium1, easing = EmphasizedDecelerate),
        ) + if (sign != 0) {
            slideInHorizontally(
                animationSpec = tween(durationMillis = Medium1, easing = EmphasizedDecelerate),
                initialOffsetX = { (it * 0.05f).toInt() * sign },
            )
        } else {
            EnterTransition.None
        }
        val exit = fadeOut(
            animationSpec = tween(durationMillis = Short3, easing = EmphasizedAccelerate),
        ) + if (sign != 0) {
            slideOutHorizontally(
                animationSpec = tween(durationMillis = Short3, easing = EmphasizedAccelerate),
                targetOffsetX = { -(it * 0.04f).toInt() * sign },
            )
        } else {
            ExitTransition.None
        }
        return ContentTransform(
            targetContentEnter = enter,
            initialContentExit = exit,
            sizeTransform = SizeTransform(clip = false),
        )
    }

    /** Immersive zoom + fade transition when entering or leaving the full-screen companion stage. */
    fun stageTransition(entering: Boolean): ContentTransform {
        val enter = fadeIn(
            animationSpec = tween(durationMillis = Medium2, easing = EmphasizedDecelerate),
        ) + scaleIn(
            initialScale = if (entering) 0.94f else 1.03f,
            animationSpec = tween(durationMillis = Medium2, easing = EmphasizedDecelerate),
        )
        val exit = fadeOut(
            animationSpec = tween(durationMillis = Short4, easing = EmphasizedAccelerate),
        ) + scaleOut(
            targetScale = if (entering) 1.03f else 0.94f,
            animationSpec = tween(durationMillis = Short4, easing = EmphasizedAccelerate),
        )
        return ContentTransform(
            targetContentEnter = enter,
            initialContentExit = exit,
            targetContentZIndex = if (entering) 1f else 0f,
            sizeTransform = SizeTransform(clip = false),
        )
    }

    /** Clean fade-through for in-place content swaps such as top bar titles and small state cards. */
    fun fadeThrough(): ContentTransform =
        (fadeIn(tween(durationMillis = Short4, delayMillis = 40, easing = EmphasizedDecelerate)) +
            scaleIn(initialScale = 0.96f, animationSpec = tween(durationMillis = Short4, easing = EmphasizedDecelerate))) togetherWith
            fadeOut(tween(durationMillis = Short2, easing = EmphasizedAccelerate))

    fun fabEnter(): EnterTransition =
        fadeIn(tween(durationMillis = Short4, easing = EmphasizedDecelerate)) +
            scaleIn(initialScale = 0.82f, animationSpec = tween(durationMillis = Medium1, easing = EmphasizedDecelerate))

    fun fabExit(): ExitTransition =
        fadeOut(tween(durationMillis = Short3, easing = EmphasizedAccelerate)) +
            scaleOut(targetScale = 0.82f, animationSpec = tween(durationMillis = Short3, easing = EmphasizedAccelerate))

    fun topBarEnter(): EnterTransition =
        slideInVertically(tween(durationMillis = Medium1, easing = EmphasizedDecelerate)) { -it } +
            expandVertically(tween(durationMillis = Medium1, easing = EmphasizedDecelerate), expandFrom = Alignment.Top) +
            fadeIn(tween(durationMillis = Short4, easing = EmphasizedDecelerate))

    fun topBarExit(): ExitTransition =
        slideOutVertically(tween(durationMillis = Short4, easing = EmphasizedAccelerate)) { -it } +
            shrinkVertically(tween(durationMillis = Short4, easing = EmphasizedAccelerate), shrinkTowards = Alignment.Top) +
            fadeOut(tween(durationMillis = Short3, easing = EmphasizedAccelerate))

    fun bottomBarEnter(): EnterTransition =
        slideInVertically(tween(durationMillis = Medium1, easing = EmphasizedDecelerate)) { it } +
            expandVertically(tween(durationMillis = Medium1, easing = EmphasizedDecelerate), expandFrom = Alignment.Bottom) +
            fadeIn(tween(durationMillis = Short4, easing = EmphasizedDecelerate))

    fun bottomBarExit(): ExitTransition =
        slideOutVertically(tween(durationMillis = Short4, easing = EmphasizedAccelerate)) { it } +
            shrinkVertically(tween(durationMillis = Short4, easing = EmphasizedAccelerate), shrinkTowards = Alignment.Bottom) +
            fadeOut(tween(durationMillis = Short3, easing = EmphasizedAccelerate))

    fun expandReveal(): EnterTransition =
        expandVertically(tween(durationMillis = Medium1, easing = EmphasizedDecelerate)) +
            fadeIn(tween(durationMillis = Short4, easing = EmphasizedDecelerate))

    fun shrinkConceal(): ExitTransition =
        shrinkVertically(tween(durationMillis = Short4, easing = EmphasizedAccelerate)) +
            fadeOut(tween(durationMillis = Short3, easing = EmphasizedAccelerate))
}

// Bespoke warm Material You fallback scheme for Android 9-11 (Android 12+ uses system dynamic color)
private val PocketLightFallback = lightColorScheme(
    primary = Color(0xFF4F5B92),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDDE1FF),
    onPrimaryContainer = Color(0xFF07164B),
    secondary = Color(0xFF5A5D72),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDFE1F9),
    onSecondaryContainer = Color(0xFF171B2C),
    tertiary = Color(0xFF76546E),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFD7F4),
    onTertiaryContainer = Color(0xFF2C1228),
    background = Color(0xFFFBF8FD),
    onBackground = Color(0xFF1B1B21),
    surface = Color(0xFFFBF8FD),
    onSurface = Color(0xFF1B1B21),
    surfaceVariant = Color(0xFFE3E1EC),
    onSurfaceVariant = Color(0xFF45464F),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF5F2F8),
    surfaceContainer = Color(0xFFEFEDF2),
    surfaceContainerHigh = Color(0xFFE9E7EC),
    surfaceContainerHighest = Color(0xFFE4E1E7),
    outline = Color(0xFF767680),
    outlineVariant = Color(0xFFC6C5D0),
)

private val PocketDarkFallback = darkColorScheme(
    primary = Color(0xFFB8C4FF),
    onPrimary = Color(0xFF1F2C61),
    primaryContainer = Color(0xFF374379),
    onPrimaryContainer = Color(0xFFDDE1FF),
    secondary = Color(0xFFC3C5DD),
    onSecondary = Color(0xFF2C2F42),
    secondaryContainer = Color(0xFF424659),
    onSecondaryContainer = Color(0xFFDFE1F9),
    tertiary = Color(0xFFE5BAD8),
    onTertiary = Color(0xFF44263E),
    tertiaryContainer = Color(0xFF5C3D55),
    onTertiaryContainer = Color(0xFFFFD7F4),
    background = Color(0xFF121318),
    onBackground = Color(0xFFE4E1E7),
    surface = Color(0xFF121318),
    onSurface = Color(0xFFE4E1E7),
    surfaceVariant = Color(0xFF45464F),
    onSurfaceVariant = Color(0xFFC6C5D0),
    surfaceContainerLowest = Color(0xFF0D0E13),
    surfaceContainerLow = Color(0xFF1B1B21),
    surfaceContainer = Color(0xFF1F1F25),
    surfaceContainerHigh = Color(0xFF29292F),
    surfaceContainerHighest = Color(0xFF34343A),
    outline = Color(0xFF90909A),
    outlineVariant = Color(0xFF45464F),
)

private val PocketTypography = Typography(
    headlineSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.1.sp,
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.15.sp,
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp,
        letterSpacing = 0.15.sp,
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.2.sp,
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.3.sp,
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.3.sp,
    ),
)

private val PocketShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
internal fun PocketTheme(
    palette: ConversationPalette? = null,
    themeAccent: ThemeAccentSettings? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val effectiveAccent = themeAccent ?: remember(context) {
        readThemeAccentSettings(context.getSharedPreferences("pocket-display", android.content.Context.MODE_PRIVATE))
    }
    val colors = resolveAppColorScheme(context, effectiveAccent, dark)
    MaterialTheme(
        colorScheme = palette?.applyTo(colors) ?: colors,
        typography = PocketTypography,
        shapes = PocketShapes,
        content = content,
    )
}

/**
 * Lightweight 24dp rounded Material-style vector icons without adding the multi-MB icons-extended artifact.
 */
internal object PocketIcons {
    private fun strokeIcon(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block,
            )
        }.build()

    val PublisherShield by lazy {
        strokeIcon("PublisherShield") {
            moveTo(12f, 2f)
            lineTo(20f, 5f)
            lineTo(20f, 11f)
            curveTo(20f, 16f, 16f, 20f, 12f, 22f)
            curveTo(8f, 20f, 4f, 16f, 4f, 11f)
            lineTo(4f, 5f)
            close()
            moveTo(12f, 2f)
            lineTo(12f, 22f)
            moveTo(4f, 11f)
            lineTo(20f, 11f)
        }
    }
    val UnknownPublisher by lazy {
        strokeIcon("UnknownPublisher") {
            moveTo(8f, 8f)
            curveTo(8f, 2f, 17f, 2f, 17f, 8f)
            curveTo(17f, 12f, 12f, 11f, 12f, 15f)
            moveTo(12f, 19f)
            lineTo(12f, 19.2f)
        }
    }

    val Chat: ImageVector by lazy {
        strokeIcon("Chat") {
            moveTo(20f, 11.5f)
            curveTo(20f, 15.64f, 16.42f, 19f, 12f, 19f)
            curveTo(10.68f, 19f, 9.43f, 18.7f, 8.33f, 18.17f)
            lineTo(4f, 19.5f)
            lineTo(5.26f, 15.65f)
            curveTo(4.46f, 14.46f, 4f, 13.03f, 4f, 11.5f)
            curveTo(4f, 7.36f, 7.58f, 4f, 12f, 4f)
            curveTo(16.42f, 4f, 20f, 7.36f, 20f, 11.5f)
            close()
            moveTo(9f, 11.5f); lineTo(9.01f, 11.5f)
            moveTo(12f, 11.5f); lineTo(12.01f, 11.5f)
            moveTo(15f, 11.5f); lineTo(15.01f, 11.5f)
        }
    }

    val Wardrobe: ImageVector by lazy {
        strokeIcon("Wardrobe") {
            moveTo(12f, 6.5f)
            curveTo(12f, 5.4f, 12.9f, 4.5f, 14f, 4.5f)
            curveTo(15.1f, 4.5f, 16f, 5.4f, 16f, 6.5f)
            curveTo(16f, 7.6f, 15.1f, 8.5f, 14f, 8.5f)
            lineTo(12f, 8.5f)
            lineTo(12f, 10.5f)
            moveTo(12f, 10.5f)
            lineTo(3.5f, 16.2f)
            curveTo(2.8f, 16.7f, 3.1f, 18f, 4.1f, 18f)
            lineTo(19.9f, 18f)
            curveTo(20.9f, 18f, 21.2f, 16.7f, 20.5f, 16.2f)
            lineTo(12f, 10.5f)
            close()
        }
    }

    val Feed: ImageVector by lazy {
        strokeIcon("Feed") {
            moveTo(4f, 12f)
            lineTo(20f, 12f)
            curveTo(20f, 16.4f, 16.6f, 19.5f, 12f, 19.5f)
            curveTo(7.4f, 19.5f, 4f, 16.4f, 4f, 12f)
            close()
            moveTo(9f, 19.5f); lineTo(15f, 19.5f)
            moveTo(9f, 8.5f); curveTo(9f, 7.3f, 9.8f, 6.8f, 9.8f, 5.5f)
            moveTo(12f, 8.5f); curveTo(12f, 7.3f, 12.8f, 6.8f, 12.8f, 5.5f)
            moveTo(15f, 8.5f); curveTo(15f, 7.3f, 15.8f, 6.8f, 15.8f, 5.5f)
        }
    }

    val Play: ImageVector by lazy {
        strokeIcon("Play") {
            moveTo(12f, 3.5f)
            lineTo(14.1f, 9.4f)
            lineTo(20f, 11.5f)
            lineTo(14.1f, 13.6f)
            lineTo(12f, 19.5f)
            lineTo(9.9f, 13.6f)
            lineTo(4f, 11.5f)
            lineTo(9.9f, 9.4f)
            close()
        }
    }

    val Sleep: ImageVector by lazy {
        strokeIcon("Sleep") {
            moveTo(19.5f, 14.5f)
            curveTo(18.3f, 15.1f, 17f, 15.4f, 15.6f, 15.4f)
            curveTo(11.3f, 15.4f, 7.8f, 11.9f, 7.8f, 7.6f)
            curveTo(7.8f, 6.2f, 8.2f, 4.9f, 8.8f, 3.8f)
            curveTo(5.6f, 4.9f, 3.5f, 8f, 3.5f, 11.6f)
            curveTo(3.5f, 16.2f, 7.3f, 20f, 12f, 20f)
            curveTo(15.6f, 20f, 18.6f, 17.7f, 19.5f, 14.5f)
            close()
        }
    }

    val Wake: ImageVector by lazy {
        strokeIcon("Wake") {
            moveTo(12f, 8f)
            curveTo(14.2f, 8f, 16f, 9.8f, 16f, 12f)
            curveTo(16f, 14.2f, 14.2f, 16f, 12f, 16f)
            curveTo(9.8f, 16f, 8f, 14.2f, 8f, 12f)
            curveTo(8f, 9.8f, 9.8f, 8f, 12f, 8f)
            close()
            moveTo(12f, 3f); lineTo(12f, 5f)
            moveTo(12f, 19f); lineTo(12f, 21f)
            moveTo(3f, 12f); lineTo(5f, 12f)
            moveTo(19f, 12f); lineTo(21f, 12f)
            moveTo(5.6f, 5.6f); lineTo(7.1f, 7.1f)
            moveTo(16.9f, 16.9f); lineTo(18.4f, 18.4f)
            moveTo(18.4f, 5.6f); lineTo(16.9f, 7.1f)
            moveTo(7.1f, 16.9f); lineTo(5.6f, 18.4f)
        }
    }

    val Floating: ImageVector by lazy {
        strokeIcon("Floating") {
            moveTo(4f, 6.5f)
            curveTo(4f, 5.4f, 4.9f, 4.5f, 6f, 4.5f)
            lineTo(18f, 4.5f)
            curveTo(19.1f, 4.5f, 20f, 5.4f, 20f, 6.5f)
            lineTo(20f, 17.5f)
            curveTo(20f, 18.6f, 19.1f, 19.5f, 18f, 19.5f)
            lineTo(6f, 19.5f)
            curveTo(4.9f, 19.5f, 4f, 18.6f, 4f, 17.5f)
            close()
            moveTo(12f, 11.5f)
            lineTo(17f, 11.5f)
            lineTo(17f, 16.5f)
            lineTo(12f, 16.5f)
            close()
        }
    }

    val Hide: ImageVector by lazy {
        strokeIcon("Hide") {
            moveTo(3f, 3f); lineTo(21f, 21f)
            moveTo(10.6f, 10.6f)
            curveTo(10.2f, 11f, 10f, 11.5f, 10f, 12f)
            curveTo(10f, 13.1f, 10.9f, 14f, 12f, 14f)
            curveTo(12.5f, 14f, 13f, 13.8f, 13.4f, 13.4f)
            moveTo(6.5f, 6.6f)
            curveTo(4.6f, 7.9f, 3.2f, 9.8f, 2.5f, 12f)
            curveTo(4f, 16f, 7.7f, 18.5f, 12f, 18.5f)
            curveTo(13.8f, 18.5f, 15.5f, 18f, 17f, 17.2f)
            moveTo(10.2f, 5.7f)
            curveTo(10.8f, 5.6f, 11.4f, 5.5f, 12f, 5.5f)
            curveTo(16.3f, 5.5f, 20f, 8f, 21.5f, 12f)
            curveTo(21f, 13.3f, 20.2f, 14.5f, 19.2f, 15.5f)
        }
    }

    val Visibility: ImageVector by lazy {
        strokeIcon("Visibility") {
            moveTo(2.5f, 12f)
            curveTo(4f, 8f, 7.7f, 5.5f, 12f, 5.5f)
            curveTo(16.3f, 5.5f, 20f, 8f, 21.5f, 12f)
            curveTo(20f, 16f, 16.3f, 18.5f, 12f, 18.5f)
            curveTo(7.7f, 18.5f, 4f, 16f, 2.5f, 12f)
            close()
            moveTo(12f, 9.5f)
            curveTo(13.4f, 9.5f, 14.5f, 10.6f, 14.5f, 12f)
            curveTo(14.5f, 13.4f, 13.4f, 14.5f, 12f, 14.5f)
            curveTo(10.6f, 14.5f, 9.5f, 13.4f, 9.5f, 12f)
            curveTo(9.5f, 10.6f, 10.6f, 9.5f, 12f, 9.5f)
            close()
        }
    }

    val Lock: ImageVector by lazy {
        strokeIcon("Lock") {
            moveTo(6.5f, 11f)
            lineTo(17.5f, 11f)
            curveTo(18.3f, 11f, 19f, 11.7f, 19f, 12.5f)
            lineTo(19f, 18.5f)
            curveTo(19f, 19.3f, 18.3f, 20f, 17.5f, 20f)
            lineTo(6.5f, 20f)
            curveTo(5.7f, 20f, 5f, 19.3f, 5f, 18.5f)
            lineTo(5f, 12.5f)
            curveTo(5f, 11.7f, 5.7f, 11f, 6.5f, 11f)
            close()
            moveTo(8.5f, 11f)
            lineTo(8.5f, 8f)
            curveTo(8.5f, 6.1f, 10.1f, 4.5f, 12f, 4.5f)
            curveTo(13.9f, 4.5f, 15.5f, 6.1f, 15.5f, 8f)
            lineTo(15.5f, 11f)
        }
    }

    val Unlock: ImageVector by lazy {
        strokeIcon("Unlock") {
            moveTo(6.5f, 11f)
            lineTo(17.5f, 11f)
            curveTo(18.3f, 11f, 19f, 11.7f, 19f, 12.5f)
            lineTo(19f, 18.5f)
            curveTo(19f, 19.3f, 18.3f, 20f, 17.5f, 20f)
            lineTo(6.5f, 20f)
            curveTo(5.7f, 20f, 5f, 19.3f, 5f, 18.5f)
            lineTo(5f, 12.5f)
            curveTo(5f, 11.7f, 5.7f, 11f, 6.5f, 11f)
            close()
            moveTo(8.5f, 11f)
            lineTo(8.5f, 8f)
            curveTo(8.5f, 6.1f, 10.1f, 4.5f, 12f, 4.5f)
            curveTo(13.5f, 4.5f, 14.8f, 5.4f, 15.3f, 6.8f)
        }
    }

    val Reset: ImageVector by lazy {
        strokeIcon("Reset") {
            moveTo(4.5f, 12f)
            curveTo(4.5f, 7.9f, 7.9f, 4.5f, 12f, 4.5f)
            curveTo(15.1f, 4.5f, 17.8f, 6.4f, 18.9f, 9.1f)
            moveTo(19.5f, 4.8f); lineTo(19.2f, 9.3f); lineTo(14.7f, 9f)
            moveTo(19.5f, 12f)
            curveTo(19.5f, 16.1f, 16.1f, 19.5f, 12f, 19.5f)
            curveTo(8.9f, 19.5f, 6.2f, 17.6f, 5.1f, 14.9f)
        }
    }

    val Power: ImageVector by lazy {
        strokeIcon("Power") {
            moveTo(12f, 3.5f); lineTo(12f, 11.5f)
            moveTo(16.9f, 6.3f)
            curveTo(18.8f, 7.7f, 20f, 10f, 20f, 12.5f)
            curveTo(20f, 16.9f, 16.4f, 20.5f, 12f, 20.5f)
            curveTo(7.6f, 20.5f, 4f, 16.9f, 4f, 12.5f)
            curveTo(4f, 10f, 5.2f, 7.7f, 7.1f, 6.3f)
        }
    }

    val OpenApp: ImageVector by lazy {
        strokeIcon("OpenApp") {
            moveTo(14f, 4.5f); lineTo(19.5f, 4.5f); lineTo(19.5f, 10f)
            moveTo(19.5f, 4.5f); lineTo(11.5f, 12.5f)
            moveTo(17.5f, 14f); lineTo(17.5f, 18f)
            curveTo(17.5f, 18.8f, 16.8f, 19.5f, 16f, 19.5f)
            lineTo(6f, 19.5f)
            curveTo(5.2f, 19.5f, 4.5f, 18.8f, 4.5f, 18f)
            lineTo(4.5f, 8f)
            curveTo(4.5f, 7.2f, 5.2f, 6.5f, 6f, 6.5f)
            lineTo(10f, 6.5f)
        }
    }

    val Memory: ImageVector by lazy {
        strokeIcon("Memory") {
            moveTo(9.5f, 4.5f)
            curveTo(7f, 4.5f, 5f, 6.5f, 5f, 9f)
            curveTo(5f, 10.1f, 5.4f, 11.1f, 6f, 11.8f)
            curveTo(5.1f, 12.7f, 4.5f, 13.9f, 4.5f, 15.2f)
            curveTo(4.5f, 17.6f, 6.4f, 19.5f, 8.8f, 19.5f)
            lineTo(12f, 19.5f); lineTo(12f, 4.5f); close()
            moveTo(14.5f, 4.5f)
            curveTo(17f, 4.5f, 19f, 6.5f, 19f, 9f)
            curveTo(19f, 10.1f, 18.6f, 11.1f, 18f, 11.8f)
            curveTo(18.9f, 12.7f, 19.5f, 13.9f, 19.5f, 15.2f)
            curveTo(19.5f, 17.6f, 17.6f, 19.5f, 15.2f, 19.5f)
            lineTo(12f, 19.5f)
        }
    }

    val Event: ImageVector by lazy {
        strokeIcon("Event") {
            moveTo(5.5f, 5.5f)
            lineTo(18.5f, 5.5f)
            curveTo(19.3f, 5.5f, 20f, 6.2f, 20f, 7f)
            lineTo(20f, 18.5f)
            curveTo(20f, 19.3f, 19.3f, 20f, 18.5f, 20f)
            lineTo(5.5f, 20f)
            curveTo(4.7f, 20f, 4f, 19.3f, 4f, 18.5f)
            lineTo(4f, 7f)
            curveTo(4f, 6.2f, 4.7f, 5.5f, 5.5f, 5.5f)
            close()
            moveTo(8f, 3.5f); lineTo(8f, 7f)
            moveTo(16f, 3.5f); lineTo(16f, 7f)
            moveTo(4f, 10f); lineTo(20f, 10f)
            moveTo(9f, 14.5f); lineTo(11f, 16.5f); lineTo(15f, 12.5f)
        }
    }

    val Worldbook: ImageVector by lazy {
        strokeIcon("Worldbook") {
            moveTo(4f, 6f)
            curveTo(6.5f, 5f, 9.5f, 5f, 12f, 6.5f)
            curveTo(14.5f, 5f, 17.5f, 5f, 20f, 6f)
            lineTo(20f, 18.5f)
            curveTo(17.5f, 17.5f, 14.5f, 17.5f, 12f, 19f)
            curveTo(9.5f, 17.5f, 6.5f, 17.5f, 4f, 18.5f)
            close()
            moveTo(12f, 6.5f); lineTo(12f, 19f)
        }
    }

    val Archive: ImageVector by lazy {
        strokeIcon("Archive") {
            moveTo(6f, 3.5f)
            lineTo(14.5f, 3.5f)
            lineTo(18.5f, 7.5f)
            lineTo(18.5f, 19f)
            curveTo(18.5f, 19.8f, 17.8f, 20.5f, 17f, 20.5f)
            lineTo(7f, 20.5f)
            curveTo(6.2f, 20.5f, 5.5f, 19.8f, 5.5f, 19f)
            lineTo(5.5f, 5f)
            curveTo(5.5f, 4.2f, 6.2f, 3.5f, 6f, 3.5f)
            close()
            moveTo(9f, 11.5f); lineTo(15f, 11.5f)
            moveTo(9f, 15.5f); lineTo(13.5f, 15.5f)
        }
    }

    val Relations: ImageVector by lazy {
        strokeIcon("Relations") {
            moveTo(12f, 5f)
            curveTo(13.4f, 5f, 14.5f, 6.1f, 14.5f, 7.5f)
            curveTo(14.5f, 8.9f, 13.4f, 10f, 12f, 10f)
            curveTo(10.6f, 10f, 9.5f, 8.9f, 9.5f, 7.5f)
            curveTo(9.5f, 6.1f, 10.6f, 5f, 12f, 5f)
            close()
            moveTo(6f, 14.5f)
            curveTo(7.1f, 14.5f, 8f, 15.4f, 8f, 16.5f)
            curveTo(8f, 17.6f, 7.1f, 18.5f, 6f, 18.5f)
            curveTo(4.9f, 18.5f, 4f, 17.6f, 4f, 16.5f)
            curveTo(4f, 15.4f, 4.9f, 14.5f, 6f, 14.5f)
            close()
            moveTo(18f, 14.5f)
            curveTo(19.1f, 14.5f, 20f, 15.4f, 20f, 16.5f)
            curveTo(20f, 17.6f, 19.1f, 18.5f, 18f, 18.5f)
            curveTo(16.9f, 18.5f, 16f, 17.6f, 16f, 16.5f)
            curveTo(16f, 15.4f, 16.9f, 14.5f, 18f, 14.5f)
            close()
            moveTo(10.6f, 9.6f); lineTo(7.3f, 14.8f)
            moveTo(13.4f, 9.6f); lineTo(16.7f, 14.8f)
            moveTo(8f, 16.5f); lineTo(16f, 16.5f)
        }
    }

    val Package: ImageVector by lazy {
        strokeIcon("Package") {
            moveTo(12f, 3.5f)
            lineTo(20f, 7.8f)
            lineTo(20f, 16.2f)
            lineTo(12f, 20.5f)
            lineTo(4f, 16.2f)
            lineTo(4f, 7.8f)
            close()
            moveTo(4f, 7.8f); lineTo(12f, 12f); lineTo(20f, 7.8f)
            moveTo(12f, 12f); lineTo(12f, 20.5f)
        }
    }

    val Link: ImageVector by lazy {
        strokeIcon("Link") {
            moveTo(10f, 14f)
            lineTo(14f, 10f)
            moveTo(8.5f, 11.5f)
            lineTo(6.5f, 13.5f)
            curveTo(5.1f, 14.9f, 5.1f, 17.1f, 6.5f, 18.5f)
            curveTo(7.9f, 19.9f, 10.1f, 19.9f, 11.5f, 18.5f)
            lineTo(13.5f, 16.5f)
            moveTo(15.5f, 12.5f)
            lineTo(17.5f, 10.5f)
            curveTo(18.9f, 9.1f, 18.9f, 6.9f, 17.5f, 5.5f)
            curveTo(16.1f, 4.1f, 13.9f, 4.1f, 12.5f, 5.5f)
            lineTo(10.5f, 7.5f)
        }
    }

    val Tune: ImageVector by lazy {
        strokeIcon("Tune") {
            moveTo(4f, 7f); lineTo(9f, 7f)
            moveTo(13f, 7f); lineTo(20f, 7f)
            moveTo(11f, 5f); lineTo(11f, 9f)
            moveTo(4f, 12f); lineTo(14f, 12f)
            moveTo(18f, 12f); lineTo(20f, 12f)
            moveTo(16f, 10f); lineTo(16f, 14f)
            moveTo(4f, 17f); lineTo(7f, 17f)
            moveTo(11f, 17f); lineTo(20f, 17f)
            moveTo(9f, 15f); lineTo(9f, 19f)
        }
    }

    val Sessions: ImageVector by lazy {
        strokeIcon("Sessions") {
            moveTo(4.5f, 6.5f); lineTo(19.5f, 6.5f)
            moveTo(4.5f, 12f); lineTo(15.5f, 12f)
            moveTo(4.5f, 17.5f); lineTo(12.5f, 17.5f)
        }
    }

    val Clock: ImageVector by lazy {
        strokeIcon("Clock") {
            moveTo(12f, 4f)
            curveTo(16.4f, 4f, 20f, 7.6f, 20f, 12f)
            curveTo(20f, 16.4f, 16.4f, 20f, 12f, 20f)
            curveTo(7.6f, 20f, 4f, 16.4f, 4f, 12f)
            curveTo(4f, 7.6f, 7.6f, 4f, 12f, 4f)
            close()
            moveTo(12f, 7.5f); lineTo(12f, 12f); lineTo(15f, 14f)
        }
    }
}

@Composable
internal fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(horizontal = 4.dp, vertical = 2.dp),
    )
}

@Composable
internal fun StatusPill(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    icon: ImageVector? = null,
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(13.dp))
            }
            Text(text, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun immersiveCardContainerColor(
    defaultColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
): Color {
    if (!LocalImmersiveBackdropActive.current) return defaultColor
    return if (isSystemInDarkTheme()) {
        MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.74f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.78f)
    }
}

@Composable
internal fun immersiveCardBorder(defaultBorder: BorderStroke? = null): BorderStroke? {
    if (!LocalImmersiveBackdropActive.current) return defaultBorder
    val borderColor = if (isSystemInDarkTheme()) {
        Color.White.copy(alpha = 0.09f)
    } else {
        Color.Black.copy(alpha = 0.06f)
    }
    return BorderStroke(1.dp, borderColor)
}

@Composable
internal fun GroupedSurface(
    modifier: Modifier = Modifier,
    containerColor: Color = immersiveCardContainerColor(),
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    border: BorderStroke? = immersiveCardBorder(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = containerColor,
        contentColor = contentColor,
        border = border,
    ) {
        Column(content = content)
    }
}

@Composable
internal fun GroupedDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
    )
}

@Composable
internal fun DestinationRow(
    title: String,
    detail: String = "",
    icon: ImageVector? = null,
    badge: String = "",
    enabled: Boolean = true,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val contentTint = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        destructive -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = if (icon != null) {
            {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                destructive -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
                                else -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                            }
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        } else null,
        headlineContent = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = contentTint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = if (detail.isBlank()) null else {
            {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (badge.isNotBlank()) {
                    StatusPill(
                        text = badge,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = if (destructive) MaterialTheme.colorScheme.error.copy(alpha = 0.7f) else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
    )
}

@Composable
internal fun SwitchRow(
    title: String,
    subtitle: String = "",
    checked: Boolean,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    tip: String? = null,
    tipRich: Boolean = false,
    onCheckedChange: (Boolean) -> Unit,
) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = if (icon != null) {
            {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }
        } else null,
        headlineContent = {
            if (tip.isNullOrBlank()) {
                Text(title, style = MaterialTheme.typography.titleSmall)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f, fill = false))
                    InfoTip(title = title, detail = tip, rich = tipRich)
                }
            }
        },
        supportingContent = if (subtitle.isBlank()) null else {
            { Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
    )
}

@Composable
internal fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    limit: Int = 120,
    onSearch: (() -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= limit) onValueChange(it) },
        modifier = modifier.fillMaxWidth(),
        placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(20.dp)) },
        trailingIcon = if (value.isNotEmpty()) {
            {
                TooltipIconButton(tooltip = "清除", onClick = { onValueChange("") }) {
                    Icon(Icons.Default.Close, contentDescription = "清除")
                }
            }
        } else null,
        singleLine = true,
        shape = CircleShape,
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedBorderColor = Color.Transparent,
            focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch?.invoke() }),
    )
}

@Composable
internal fun EmptyStateCard(
    icon: ImageVector,
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = immersiveCardContainerColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = immersiveCardBorder(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Text(
                text = detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (action != null) {
                Spacer(Modifier.height(4.dp))
                action()
            }
        }
    }
}
