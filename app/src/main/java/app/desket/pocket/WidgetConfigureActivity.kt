package app.desket.pocket

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.edit

@OptIn(ExperimentalMaterial3Api::class)
class WidgetConfigureActivity : ComponentActivity() {
    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var showMeters by mutableStateOf(true)
    private var avatarMode by mutableStateOf(WidgetAvatarMode.BUST)
    private var tapAction by mutableStateOf(WidgetTapAction.QUICK_CHAT)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }
        val display = getSharedPreferences("pocket-display", MODE_PRIVATE)
        val widget = getSharedPreferences("pocket-widget", MODE_PRIVATE)
        showMeters = widget.getBoolean("showMeters", display.getBoolean("widgetShowMeters", true))
        avatarMode = WidgetAvatarMode.fromKey(widget.getString("avatarMode", display.getString("widgetAvatarMode", null)))
        tapAction = WidgetTapAction.fromKey(widget.getString("tapAction", display.getString("widgetTapAction", null)))
        setContent {
            MaterialTheme {
                Scaffold(topBar = { TopAppBar(title = { Text("编辑小组件") }) }) { padding ->
                    Column(
                        Modifier.padding(padding).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        Text("角色取景", style = MaterialTheme.typography.titleMedium)
                        ChoiceRow(WidgetAvatarMode.entries, avatarMode, { it.label }) { avatarMode = it }
                        Text("显示养成状态", style = MaterialTheme.typography.titleMedium)
                        ChoiceRow(listOf(true, false), showMeters, { if (it) "显示" else "隐藏" }) { showMeters = it }
                        Text("点击小组件后", style = MaterialTheme.typography.titleMedium)
                        ChoiceRow(WidgetTapAction.entries, tapAction, { it.label }) { tapAction = it }
                        Button(onClick = ::save, modifier = Modifier.fillMaxWidth()) { Text("完成") }
                    }
                }
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun <T> ChoiceRow(values: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            values.forEach { value ->
                FilterChip(
                    selected = value == selected,
                    onClick = { onSelect(value) },
                    label = { Text(label(value)) },
                )
            }
        }
    }

    private fun save() {
        getSharedPreferences("pocket-display", MODE_PRIVATE).edit {
            putBoolean("widgetShowMeters", showMeters)
            putString("widgetAvatarMode", avatarMode.key)
            putString("widgetTapAction", tapAction.key)
        }
        CompanionWidget.applyConfiguration(this, showMeters, avatarMode, tapAction)
        setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        finish()
    }
}
