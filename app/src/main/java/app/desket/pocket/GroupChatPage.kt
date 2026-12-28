package app.desket.pocket

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun GroupChatPage(model: PocketViewModel) {
    val chat = model.groupChat
    DisposableEffect(chat) { onDispose { if (chat.record?.optString("status") == "active") chat.stop() } }
    val record = chat.record
    val entries = remember(model.libraryEntries, model.currentCharacter) {
        model.libraryEntries.groupBy { it.id }.values.map { versions ->
            versions.find { it == model.currentCharacter } ?: versions.last()
        }
    }
    val entriesById = remember(entries) { entries.associateBy { it.id } }

    AnimatedContent(
        targetState = record,
        contentKey = { it?.optString("id") },
        transitionSpec = {
            val enteringConversation = targetState != null && initialState == null
            val leavingConversation = targetState == null && initialState != null
            when {
                enteringConversation -> PocketMotion.sharedAxisX(forward = true)
                leavingConversation -> PocketMotion.sharedAxisX(forward = false)
                else -> PocketMotion.fadeThrough()
            }
        },
        label = "group-chat-screen",
    ) { activeRecord ->
        if (activeRecord == null) {
            NewGroupPicker(model, chat, entries)
        } else {
            GroupConversationView(model, chat, activeRecord, entriesById)
        }
    }
}

@Composable
private fun NewGroupPicker(
    model: PocketViewModel,
    chat: GroupChat,
    entries: List<CharacterEntry>,
) {
    var selection by remember(entries) { mutableStateOf(emptyList<CharacterEntry>()) }
    var topic by rememberSaveable { mutableStateOf("") }
    val canStart = !chat.generating && selection.size in 2..4

    Column(Modifier.fillMaxSize()) {
        // Selected members strip
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "选择 2–4 位角色，模型会根据人设和话题安排发言",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "${selection.size} / 4",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selection.size >= 2) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                AnimatedVisibility(
                    visible = selection.isNotEmpty(),
                    enter = PocketMotion.expandReveal(),
                    exit = PocketMotion.shrinkConceal(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        selection.forEachIndexed { index, entry ->
                            InputChip(
                                selected = true,
                                onClick = { selection = selection - entry },
                                label = { Text("${index + 1}. ${entry.name}", maxLines = 1) },
                                avatar = {
                                    CharacterAvatar(model.characterAvatars[entry.key], entry.name, false, 22.dp, circular = true)
                                },
                                trailingIcon = {
                                    Icon(Icons.Default.Close, contentDescription = "移除", modifier = Modifier.size(16.dp))
                                },
                            )
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(entries, key = { it.id }, contentType = { "member" }) { entry ->
                val order = selection.indexOf(entry)
                val selected = order >= 0
                val rowEnabled = !chat.generating && (selected || selection.size < 4)
                Surface(
                    onClick = { selection = if (selected) selection - entry else selection + entry },
                    enabled = rowEnabled,
                    shape = MaterialTheme.shapes.large,
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    else MaterialTheme.colorScheme.surfaceContainerLow,
                    border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f))
                    else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CharacterAvatar(model.characterAvatars[entry.key], entry.name, selected, 44.dp, circular = true)
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = entry.name,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (entry.id == model.currentCharacter?.id) {
                                Text(
                                    text = "当前陪伴中",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surfaceContainerHighest,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Text(
                                    text = (order + 1).toString(),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            }
                        }
                    }
                }
            }

            if (chat.sessions.isNotEmpty()) {
                item(key = "history-header", contentType = "header") {
                    Spacer(Modifier.height(8.dp))
                    SectionLabel("历史群聊（${chat.sessions.size}）")
                }
                items(chat.sessions, key = { "hist:" + it.getString("id") }, contentType = { "history" }) { item ->
                    val names = item.rows("participants").joinToString("、") { it.getString("name") }
                    Surface(
                        onClick = { chat.open(item.getString("id")) },
                        enabled = !chat.generating,
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = item.getString("topic"),
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = names,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = formatImTimestamp(item.rows("lines").lastOrNull()?.optLong("time") ?: item.optLong("started")),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // Pinned bottom topic composer
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = topic,
                    onValueChange = { if (it.length <= 500) topic = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(stringResource(R.string.group_topic), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    maxLines = 3,
                    shape = RoundedCornerShape(24.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f),
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.85f),
                        unfocusedBorderColor = Color.Transparent,
                        focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (canStart) chat.start(selection, topic) }),
                )
                TooltipIconButton(
                    tooltip = "开始群聊",
                    onClick = { chat.start(selection, topic) },
                    enabled = canStart,
                    style = TooltipIconStyle.Filled,
                    modifier = Modifier.size(50.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "开始群聊", modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupConversationView(
    model: PocketViewModel,
    chat: GroupChat,
    record: JSONObject,
    entriesById: Map<String, CharacterEntry>,
) {
    val running = record.optString("status") == "active"
    val typing = running && !chat.waiting
    val lines = record.rows("lines")
    var text by rememberSaveable(chat.current) { mutableStateOf("") }
    var rename by rememberSaveable(chat.current) { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val scrollScope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val awayFromBottom by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 48 }
    }
    var followLatest by remember(listState) { mutableStateOf(true) }
    var memoryOpen by rememberSaveable(chat.current) { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var optionsOpen by remember { mutableStateOf(false) }

    // Index zero stays against the composer throughout IME and multiline input resizing.
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            followLatest = !scrolling && !awayFromBottom
        }
    }
    LaunchedEffect(chat.current, lines.lastOrNull()?.optString("id"), typing) {
        if (followLatest && (lines.isNotEmpty() || typing)) listState.scrollToItem(0)
    }
    fun send() {
        if (chat.send(text)) {
            text = ""
            followLatest = true
            scrollScope.launch { listState.scrollToItem(0) }
        }
    }

    if (memoryOpen) {
        ModalBottomSheet(
            onDismissRequest = { memoryOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.group_memory), style = MaterialTheme.typography.titleLarge)
                MemoryCandidate(chat, record)
            }
        }
    }

    rename?.let { name ->
        AlertDialog(
            onDismissRequest = { rename = null },
            title = { Text(stringResource(R.string.group_rename)) },
            text = { OutlinedTextField(value = name, onValueChange = { if (it.length <= 500) rename = it }) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && !chat.generating, onClick = { chat.rename(name); rename = null }) {
                    Text(stringResource(android.R.string.ok))
                }
            },
            dismissButton = { TextButton(onClick = { rename = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }

    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("删除本机共同记录？") },
            text = { Text("已确认的角色记忆和电脑记录将保留") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    chat.remove()
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("取消") } },
        )
    }

    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface),
        ) {
            val bubbleWidth = (maxWidth * 0.76f).coerceAtMost(540.dp)
            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.Top),
            ) {
                if (lines.isEmpty() && !typing) {
                    item(key = "empty", contentType = "empty") {
                        Box(
                            modifier = Modifier
                                .fillParentMaxWidth()
                                .padding(top = 48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.group_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (typing) {
                    item(key = "generating", contentType = "typing") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Spacer(Modifier.width(34.dp))
                            Surface(
                                shape = RoundedCornerShape(topStart = 6.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            ) {
                                Box(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                    if (chat.typing.isEmpty()) TypingDots()
                                    else Text(stringResource(R.string.group_typing, chat.typing))
                                }
                            }
                        }
                    }
                }
                itemsIndexed(lines.asReversed(), key = { _, row -> "message:" + row.getString("id") }, contentType = { _, row -> row.optString("kind") }) { reversedIndex, line ->
                    val index = lines.lastIndex - reversedIndex
                    val prev = lines.getOrNull(index - 1)
                    val fromUser = line.optString("kind") == "user"
                    val speakerId = line.optString("speaker")
                    val name = line.getString("name")
                    val lineTime = line.optLong("time")
                    val prevTime = prev?.optLong("time") ?: 0L
                    val showDivider = lineTime > 0L && (prev == null || prevTime <= 0L || lineTime - prevTime >= 5 * 60 * 1000L)
                    val sameCluster = !showDivider && prev != null &&
                        (prev.optString("kind") == "user") == fromUser &&
                        prev.optString("speaker") == speakerId &&
                        prev.optString("name") == name
                    val entry = entriesById[speakerId]
                    val bubbleShape = if (fromUser) {
                        RoundedCornerShape(
                            topStart = 20.dp,
                            topEnd = if (sameCluster) 20.dp else 6.dp,
                            bottomStart = 20.dp,
                            bottomEnd = 20.dp,
                        )
                    } else {
                        RoundedCornerShape(
                            topStart = if (sameCluster) 20.dp else 6.dp,
                            topEnd = 20.dp,
                            bottomStart = 20.dp,
                            bottomEnd = 20.dp,
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = if (index == 0 || sameCluster || showDivider) 0.dp else 8.dp),
                    ) {
                        if (showDivider) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp, bottom = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                    Text(
                                        text = formatImDividerTime(lineTime),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = if (fromUser) Arrangement.End else Arrangement.Start,
                            verticalAlignment = Alignment.Top,
                        ) {
                            if (!fromUser) {
                                if (!sameCluster) {
                                    CharacterAvatar(
                                        bitmap = entry?.let { model.characterAvatars[it.key] },
                                        name = name,
                                        active = false,
                                        size = 34.dp,
                                        circular = true,
                                    )
                                } else {
                                    Spacer(Modifier.width(34.dp))
                                }
                                Spacer(Modifier.width(8.dp))
                            }
                            Column(
                                horizontalAlignment = if (fromUser) Alignment.End else Alignment.Start,
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                if (!fromUser && !sameCluster) {
                                    Text(
                                        text = name,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(start = 4.dp),
                                    )
                                }
                                var menu by remember { mutableStateOf(false) }
                                Box {
                                    Surface(
                                        onClick = { menu = true },
                                        modifier = Modifier.widthIn(max = bubbleWidth),
                                        shape = bubbleShape,
                                        color = if (fromUser) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surfaceContainerHighest,
                                        contentColor = if (fromUser) MaterialTheme.colorScheme.onPrimaryContainer
                                        else MaterialTheme.colorScheme.onSurface,
                                    ) {
                                        SelectionContainer {
                                            Text(
                                                text = line.getString("text"),
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                                style = MaterialTheme.typography.bodyLarge,
                                            )
                                        }
                                    }
                                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                        val prefix = "「" + name + " · " + line.getString("text").substringAfterLast('\n').take(48) + "」\n"
                                        DropdownMenuItem(text = { Text(stringResource(R.string.group_quote)) },
                                            enabled = text.length + prefix.length <= 500,
                                            onClick = { text = prefix + text; menu = false })
                                        if (!fromUser) DropdownMenuItem(text = { Text("@" + name) },
                                            enabled = text.length + name.length + 2 <= 500,
                                            onClick = { text += "@" + name + " "; menu = false })
                                    }
                                }
                            }
                        }
                    }
                }

            }

            androidx.compose.animation.AnimatedVisibility(
                visible = awayFromBottom,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp),
                enter = PocketMotion.fabEnter(),
                exit = PocketMotion.fabExit(),
            ) {
                SmallFloatingActionButton(
                    onClick = {
                        scrollScope.launch { listState.animateScrollToItem(0) }
                    },
                ) {
                    Text(stringResource(R.string.im_latest), modifier = Modifier.padding(horizontal = 12.dp))
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Column {
                if (text.endsWith("@")) Row(Modifier.horizontalScroll(rememberScrollState())) {
                    record.rows("participants").forEach { person ->
                        val name = person.getString("name")
                        TextButton(enabled = text.length + name.length < 500, onClick = { text += name + " " }) { Text("@" + name) }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box {
                        val options = stringResource(R.string.group_options)
                        TooltipIconButton(tooltip = options, onClick = { optionsOpen = true }) {
                            Icon(Icons.Default.Add, contentDescription = options)
                        }
                        DropdownMenu(expanded = optionsOpen, onDismissRequest = { optionsOpen = false }) {
                            if (chat.generating) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.im_stop)) },
                                    onClick = { optionsOpen = false; chat.stop() })
                            } else {
                                if (record.optString("status") in setOf("failed", "interrupted", "cancelled")) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.im_retry)) },
                                        onClick = { optionsOpen = false; chat.retry() })
                                }
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.group_memory)) },
                                    leadingIcon = { Icon(PocketIcons.Memory, contentDescription = null) },
                                    enabled = lines.isNotEmpty(),
                                    onClick = { optionsOpen = false; focus.clearFocus(); memoryOpen = true },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.group_rename)) },
                                    leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                                    onClick = { optionsOpen = false; focus.clearFocus(); rename = record.getString("topic") },
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.group_delete), color = MaterialTheme.colorScheme.error) },
                                    leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                                    onClick = { optionsOpen = false; focus.clearFocus(); deleting = true },
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = text,
                        onValueChange = { if (it.length <= 500) text = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text(stringResource(R.string.group_message), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        maxLines = 4,
                        shape = RoundedCornerShape(24.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f),
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.85f),
                            unfocusedBorderColor = Color.Transparent,
                            focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send() }),
                    )
                    TooltipIconButton(
                        tooltip = stringResource(R.string.im_send),
                        onClick = ::send,
                        enabled = text.isNotBlank() && chat.canSend,
                        style = TooltipIconStyle.Filled,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.im_send), modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryCandidate(chat: GroupChat, record: JSONObject) {
    val confirmed = record.optJSONArray("confirmed").strings()
    var candidate by rememberSaveable(chat.current, record.optString("candidate")) {
        mutableStateOf(record.optString("candidate"))
    }
    var targets by remember(chat.current) { mutableStateOf(emptySet<String>()) }
    Text(
        text = "编辑摘要并选择写入目标，确认后分别保存到各自的长期记忆",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (confirmed.isEmpty()) {
        OutlinedButton(chat::summarize, enabled = !chat.generating) { Text("生成记忆候选") }
        EditorField("记忆内容", candidate, { candidate = it }, 500, multiline = true)
    } else {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(candidate, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp))
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (person in record.rows("participants")) {
            val id = person.getString("characterId")
            FilterChip(
                selected = id in targets || id in confirmed,
                onClick = { targets = if (id in targets) targets - id else targets + id },
                label = { Text(person.getString("name") + if (id in confirmed) "（已写入）" else "") },
                enabled = !chat.generating && id !in confirmed,
            )
        }
    }
    Button(
        onClick = { chat.remember(candidate, targets) },
        enabled = !chat.generating && candidate.isNotBlank() && (targets - confirmed.toSet()).isNotEmpty(),
    ) {
        Text("确认写入所选角色")
    }
}
