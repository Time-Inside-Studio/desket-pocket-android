package app.desket.pocket

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private enum class ChangelogKind(val label: Int) {
    Added(R.string.changelog_added),
    Improved(R.string.changelog_improved),
    Removed(R.string.changelog_removed),
    Fixed(R.string.changelog_fixed),
}

private data class ChangelogItem(val kind: ChangelogKind, val text: Int)

private val CHANGELOG_ITEMS = listOf(
    ChangelogItem(ChangelogKind.Added, R.string.changelog_entry_model_service),
    ChangelogItem(ChangelogKind.Added, R.string.changelog_entry_adult),
    ChangelogItem(ChangelogKind.Added, R.string.changelog_entry_reply_speed),
    ChangelogItem(ChangelogKind.Added, R.string.changelog_entry_sessions),
    ChangelogItem(ChangelogKind.Added, R.string.changelog_entry_inbox),
    ChangelogItem(ChangelogKind.Added, R.string.changelog_entry_reality),
    ChangelogItem(ChangelogKind.Added, R.string.changelog_entry_tokens),
    ChangelogItem(ChangelogKind.Improved, R.string.changelog_entry_intro),
    ChangelogItem(ChangelogKind.Improved, R.string.changelog_entry_notifications),
    ChangelogItem(ChangelogKind.Improved, R.string.changelog_entry_theme),
    ChangelogItem(ChangelogKind.Improved, R.string.changelog_entry_widget_settings),
    ChangelogItem(ChangelogKind.Removed, R.string.changelog_entry_timed_companion),
    ChangelogItem(ChangelogKind.Fixed, R.string.changelog_entry_adult_review),
)

@Composable
internal fun ChangelogPageContent() {
    PageBody {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(stringResource(R.string.changelog_current), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.changelog_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.changelog_range), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        GroupedSurface {
            CHANGELOG_ITEMS.forEach { item ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val kindColor = when (item.kind) {
                        ChangelogKind.Added -> MaterialTheme.colorScheme.tertiary
                        ChangelogKind.Improved -> MaterialTheme.colorScheme.primary
                        ChangelogKind.Removed -> MaterialTheme.colorScheme.error
                        ChangelogKind.Fixed -> MaterialTheme.colorScheme.secondary
                    }
                    Text(stringResource(item.kind.label), color = kindColor, fontWeight = FontWeight.Medium)
                    Text(stringResource(item.text), modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}
