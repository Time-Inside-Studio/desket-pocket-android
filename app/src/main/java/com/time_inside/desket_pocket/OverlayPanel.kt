package com.time_inside.desket_pocket

import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

internal class OverlayPanel(context: Context) : FrameLayout(context) {
    private lateinit var dismiss: () -> Unit

    fun bind(owner: SavedStateRegistryOwner, onDismiss: () -> Unit, content: @Composable () -> Unit) {
        dismiss = onDismiss
        setViewTreeLifecycleOwner(owner)
        setViewTreeSavedStateRegistryOwner(owner)
        addView(ComposeView(context).apply {
            setContent {
                PocketTheme {
                    Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp, content = content)
                }
            }
        }, LayoutParams(-1, -2))
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_OUTSIDE) return super.dispatchTouchEvent(event)
        dismiss()
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_UP) dismiss()
        return true
    }
}

internal enum class Shortcut { Feed, Play, Rest, Chat, Wardrobe, Hide, Lock, Reset, Close }

@Composable
internal fun OverlayMenu(model: PocketViewModel, locked: Boolean, select: (Shortcut) -> Unit) {
    val actions = listOf(Shortcut.Feed to "喂食", Shortcut.Play to "玩耍",
        Shortcut.Rest to if (model.state?.sleeping == true) "唤醒" else "休息",
        Shortcut.Chat to "对话", Shortcut.Wardrobe to "衣柜", Shortcut.Hide to "隐藏",
        Shortcut.Lock to if (locked) "解锁" else "锁定", Shortcut.Reset to "复原", Shortcut.Close to "关闭")
    Column(Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
        for (group in actions.chunked(3)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((action, label) in group) {
                    val enabled = when (action) {
                        Shortcut.Lock, Shortcut.Close, Shortcut.Hide -> true
                        Shortcut.Reset -> !locked
                        else -> !model.busy
                    }
                    val modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    if (action == Shortcut.Close) TextButton(onClick = { select(action) }, modifier = modifier) {
                        Text(label, color = MaterialTheme.colorScheme.error)
                    } else FilledTonalButton(onClick = { select(action) }, enabled = enabled, modifier = modifier,
                        contentPadding = PaddingValues(horizontal = 4.dp)) { Text(label) }
                }
            }
        }
    }
}

@Composable
internal fun OverlayComposer(model: PocketViewModel, dismiss: () -> Unit) {
    var draft by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val send = { if (draft.isNotBlank() && model.send(draft)) dismiss() }
    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        OutlinedTextField(value = draft, onValueChange = { if (it.length <= 1000) draft = it },
            modifier = Modifier.fillMaxWidth().focusRequester(focus), label = { Text("和${model.state?.name.orEmpty()}说句话") },
            maxLines = 3, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }))
        Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = dismiss) { Text("取消") }
            Button(onClick = send, enabled = !model.busy && draft.isNotBlank()) { Text("发送") }
        }
    }
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) {
        if (focused) {
            focus.requestFocus()
            keyboard?.show()
        }
    }
}

@Composable
internal fun OverlayReply(message: String) {
    Text(message, Modifier.fillMaxWidth().heightIn(max = 144.dp).verticalScroll(rememberScrollState()).padding(14.dp),
        style = MaterialTheme.typography.bodyMedium)
}
