package app.desket.pocket

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.RichTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

internal enum class TooltipIconStyle {
    Standard,
    Filled,
    FilledTonal,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TooltipIconButton(
    tooltip: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: TooltipIconStyle = TooltipIconStyle.Standard,
    colors: IconButtonColors? = null,
    content: @Composable () -> Unit,
) {
    val state = rememberTooltipState()
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(tooltip) } },
        state = state,
    ) {
        when (style) {
            TooltipIconStyle.Standard -> IconButton(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                colors = colors ?: IconButtonDefaults.iconButtonColors(),
                content = content,
            )
            TooltipIconStyle.Filled -> FilledIconButton(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                colors = colors ?: IconButtonDefaults.filledIconButtonColors(),
                content = content,
            )
            TooltipIconStyle.FilledTonal -> FilledTonalIconButton(
                onClick = onClick,
                modifier = modifier,
                enabled = enabled,
                colors = colors ?: IconButtonDefaults.filledTonalIconButtonColors(),
                content = content,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InfoTip(
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    rich: Boolean = false,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val state = rememberTooltipState(isPersistent = true)
    val scope = rememberCoroutineScope()
    TooltipBox(
        positionProvider = if (rich) {
            TooltipDefaults.rememberRichTooltipPositionProvider()
        } else {
            TooltipDefaults.rememberPlainTooltipPositionProvider()
        },
        tooltip = {
            if (rich) {
                RichTooltip(title = { Text(title) }) { Text(detail) }
            } else {
                PlainTooltip { Text(detail) }
            }
        },
        state = state,
        modifier = modifier,
    ) {
        IconButton(
            onClick = { scope.launch { state.show() } },
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = "查看${title}说明",
                modifier = Modifier.size(18.dp),
                tint = tint,
            )
        }
    }
}
