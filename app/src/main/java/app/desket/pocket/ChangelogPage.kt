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

private data class ChangelogRelease(
    val version: String,
    val range: String,
    val date: String,
    val items: List<ChangelogItem>,
)

private val CHANGELOG_RELEASES = listOf(
    ChangelogRelease(
        version = "0.2.0-beta",
        range = "v0.1.4-dev → v0.2.0-beta",
        date = "2026-12-30",
        items = listOf(
            ChangelogItem(ChangelogKind.Added, R.string.changelog_entry_020_github_updates),
            ChangelogItem(ChangelogKind.Added, R.string.changelog_entry_020_about_data_credits),
            ChangelogItem(ChangelogKind.Added, R.string.changelog_entry_020_relay_sync),
            ChangelogItem(ChangelogKind.Added, R.string.changelog_entry_020_logging),
            ChangelogItem(ChangelogKind.Improved, R.string.changelog_entry_020_multiversion_changelog),
            ChangelogItem(ChangelogKind.Improved, R.string.changelog_entry_020_settings_prompts),
            ChangelogItem(ChangelogKind.Fixed, R.string.changelog_entry_020_chat_memory_compat),
            ChangelogItem(ChangelogKind.Fixed, R.string.changelog_entry_020_startup_crash),
        ),
    ),
    ChangelogRelease(
        version = "0.1.4-dev",
        range = "v0.1.3-dev → v0.1.4-dev",
        date = "2026-12-28",
        items = listOf(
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
        ),
    ),
    ChangelogRelease(
        version = "0.1.3-dev",
        range = "v0.1.2-dev → v0.1.3-dev",
        date = "2026-12-28",
        items = listOf(
            ChangelogItem(ChangelogKind.Added, R.string.changelog_entry_013_changelog),
            ChangelogItem(ChangelogKind.Added, R.string.changelog_entry_013_model_params),
            ChangelogItem(ChangelogKind.Added, R.string.changelog_entry_013_proactive),
            ChangelogItem(ChangelogKind.Added, R.string.changelog_entry_013_widget_config),
            ChangelogItem(ChangelogKind.Improved, R.string.changelog_entry_013_group_sync),
            ChangelogItem(ChangelogKind.Improved, R.string.changelog_entry_013_branding),
            ChangelogItem(ChangelogKind.Fixed, R.string.changelog_entry_013_stream_bubble_drag),
        ),
    ),
)

@Composable
internal fun ChangelogPageContent() {
    PageBody {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                stringResource(R.string.changelog_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        GroupedSurface {
            CHANGELOG_RELEASES.forEachIndexed { index, release ->
                if (index > 0) GroupedDivider()
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = release.version,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "${release.range} · ${release.date}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        release.items.forEach { item ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                val kindColor = when (item.kind) {
                                    ChangelogKind.Added -> MaterialTheme.colorScheme.tertiary
                                    ChangelogKind.Improved -> MaterialTheme.colorScheme.primary
                                    ChangelogKind.Removed -> MaterialTheme.colorScheme.error
                                    ChangelogKind.Fixed -> MaterialTheme.colorScheme.secondary
                                }
                                Text(
                                    text = stringResource(item.kind.label),
                                    color = kindColor,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = stringResource(item.text),
                                    modifier = Modifier.weight(1f),
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
