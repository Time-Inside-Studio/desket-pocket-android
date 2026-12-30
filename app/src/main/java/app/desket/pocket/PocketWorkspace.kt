package app.desket.pocket

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONArray
import org.json.JSONObject

internal fun JSONObject.rows(name: String): List<JSONObject> = optJSONArray(name)?.let { rows ->
    (0 until rows.length()).mapNotNull(rows::optJSONObject)
}.orEmpty()

internal fun JSONArray?.strings(): List<String> = this?.let { rows -> (0 until rows.length()).map { rows.optString(it) } }.orEmpty()

private enum class Page(private val label: String = "") {
    Home("我的空间"),
    Companion("陪伴"),
    Chats("聊天"),
    Direct("聊天"),
    CompanionMenu("陪伴菜单"),
    Characters("角色库"),
    Extras("管理"),
    Relations("人物关系"),
    Resources("资源包"),
    Settings("设置"),
    Theme("主题与颜色"),
    Backdrop("应用背景"),
    Floating("悬浮窗陪伴"),
    Display("画面与流畅度"),
    Sound("声音与提醒"),
    Widgets("桌面小组件"),
    Power("省电与流畅度"),
    Usage("使用统计"),
    Feedback("日志与诊断"),
    Changelog("更新日志"),
    About("关于 Desket Pocket"),
    DataUsage,
    Sync("设备同步"),
    Archive("角色档案"),
    Groups("群聊"),
    Sessions("会话管理"),
    Wardrobe("衣柜"),
    Memory("长期记忆"),
    Events("重要日程"),
    Worldbook("背景资料"),
    Model("AI 聊天服务"),
    Preferences("角色设置");

    val title: String
        @Composable get() = if (this == DataUsage) stringResource(R.string.data_usage_title) else label
}

private val destinations = listOf(
    Page.Home to Icons.Default.Home,
    Page.Companion to Icons.Default.Favorite,
    Page.Chats to PocketIcons.Chat,
    Page.Characters to Icons.Default.Person,
    Page.Extras to Icons.Default.MoreVert,
)
private val topLevelPages = destinations.map { it.first }.toSet()

private sealed interface NavMotion {
    data object Forward : NavMotion
    data object Back : NavMotion
    data class Tab(val direction: Int) : NavMotion
    data object StageEnter : NavMotion
    data object StageExit : NavMotion
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PocketWorkspace(
    model: PocketViewModel,
    hideBrandIcon: Boolean = false,
    onBrandIconBoundsChanged: (Rect) -> Unit = {},
) {
    OverlayLifecycle(model)
    var page by rememberSaveable { mutableStateOf(Page.Home) }
    var navMotion by remember { mutableStateOf<NavMotion>(NavMotion.Forward) }
    var drawer by rememberSaveable(model.currentCharacter?.key) { mutableStateOf(ChatSize.Compact) }
    var trail by rememberSaveable { mutableStateOf(emptyArray<String>()) }
    var starting by rememberSaveable { mutableStateOf<String?>(null) }
    var openingChat by rememberSaveable { mutableStateOf<String?>(null) }
    var inspectTarget by rememberSaveable { mutableStateOf<Page?>(null) }
    var highlighted by rememberSaveable { mutableStateOf("") }
    var discard by rememberSaveable { mutableStateOf(false) }
    var confirmStop by rememberSaveable { mutableStateOf(false) }
    val menuScroll = rememberScrollState()
    val messages = remember { SnackbarHostState() }
    val enabled = model.foreground && !model.busy
    val pocket = model.state
    val profile = model.inspected ?: pocket
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(model::preview) }
    val choosePackage = { picker.launch(arrayOf("*/*")) }
    val backgroundImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(model::importImmersiveBackgroundImage)
    }
    val chooseBackgroundImage = {
        backgroundImagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    fun open(target: Page) {
        if (page == target) return
        if (target == Page.Wardrobe && !model.command("wardrobe.open")) return
        navMotion = if (target == Page.Companion && pocket != null) NavMotion.StageEnter else NavMotion.Forward
        trail += page.name
        page = target
    }

    fun root(target: Page) {
        if (page == Page.Direct || Page.Direct.name in trail) model.leaveChat()
        model.clearInspection()
        if (target == Page.Companion) drawer = ChatSize.Compact
        if (page != target) {
            val wasStage = page == Page.Companion && pocket != null
            val willStage = target == Page.Companion && pocket != null
            navMotion = when {
                willStage && !wasStage -> NavMotion.StageEnter
                wasStage && !willStage -> NavMotion.StageExit
                page in topLevelPages && target in topLevelPages -> {
                    val fromIdx = destinations.indexOfFirst { it.first == page }
                    val toIdx = destinations.indexOfFirst { it.first == target }
                    NavMotion.Tab(toIdx.compareTo(fromIdx))
                }
                else -> NavMotion.Back
            }
        }
        trail = emptyArray()
        page = target
    }

    fun leave() {
        if (page == Page.Direct) model.leaveChat()
        if (page == Page.Wardrobe && !model.command("wardrobe.close")) return
        val previous = trail.lastOrNull()?.let(Page::valueOf) ?: Page.Home
        navMotion = when {
            page == Page.Companion && pocket != null -> NavMotion.StageExit
            previous == Page.Companion && pocket != null -> NavMotion.StageEnter
            else -> NavMotion.Back
        }
        page = previous
        trail = trail.dropLast(1).toTypedArray()
        if (page in topLevelPages) model.clearInspection()
    }

    fun back() {
        if (openingChat != null) {
            openingChat = null
            model.leaveChat()
        } else if (page == Page.Companion && drawer != ChatSize.Compact) {
            drawer = ChatSize.Compact
        } else if (page == Page.Wardrobe && pocket?.details?.optJSONObject("wardrobe")?.optJSONObject("draft")?.optBoolean("dirty") == true) {
            discard = true
        } else leave()
    }

    fun showCharacter(entry: CharacterEntry) {
        highlighted = entry.key
        root(Page.Characters)
    }

    BackHandler(page != Page.Home || trail.isNotEmpty()) { if (starting == null && inspectTarget == null) back() }

    LaunchedEffect(model.wardrobeRequested, enabled) {
        if (model.wardrobeRequested && enabled) {
            model.wardrobeRequested = false
            if (pocket != null && page != Page.Wardrobe) {
                root(Page.Companion)
                open(Page.Wardrobe)
            }
        }
    }

    LaunchedEffect(model.busy, openingChat) {
        if (model.busy || openingChat == null) return@LaunchedEffect
        if (page == Page.Chats && model.conversation?.key == openingChat) open(Page.Direct)
        else model.leaveChat()
        openingChat = null
    }
    LaunchedEffect(page, model.conversation, model.busy) {
        if (!model.busy && model.conversation == null && (page == Page.Direct || Page.Direct.name in trail)) root(Page.Chats)
    }

    LaunchedEffect(model.busy, starting, inspectTarget) {
        if (model.busy) return@LaunchedEffect
        if (starting != null && starting == model.currentCharacter?.key) root(Page.Companion)
        if (model.inspected != null) inspectTarget?.let(::open)
        starting = null
        inspectTarget = null
    }

    LaunchedEffect(model.notice) {
        if (model.notice.isNotBlank()) {
            messages.showSnackbar(model.notice, withDismissAction = true)
            model.dismissNotice()
        }
    }

    val topLevel = page in topLevelPages
    val stage = page == Page.Companion && pocket != null
    LaunchedEffect(stage) { model.careStage = stage }
    LaunchedEffect(model.openCare, model.openCompanion, model.openStage, model.openWardrobe, model.openSettings, model.openGroups, model.openSync, enabled) {
        if (!enabled || (!model.openCompanion && !model.openStage && !model.openWardrobe && !model.openSettings && !model.openGroups && !model.openSync && model.openCare == null)) return@LaunchedEffect
        when {
            model.openSettings -> root(Page.Settings)
            model.openWardrobe && pocket != null -> {
                root(Page.Companion)
                open(Page.Wardrobe)
            }
            model.openGroups -> {
                root(Page.Groups)
                if (!model.groupChat.generating) model.liveUpdates.dismiss(LiveActivityKind.GROUP)
            }
            model.openSync -> {
                root(Page.Sync)
                if (!model.syncRunning) model.liveUpdates.dismiss(LiveActivityKind.SYNC)
            }
            model.openStage && pocket == null -> root(Page.Home)
            model.openStage -> root(Page.Companion)
            model.openCompanion || model.openCare == model.currentCharacter?.id -> {
                root(Page.Companion)
                drawer = ChatSize.Half
            }
        }
        model.openCare = null
        model.openCompanion = false
        model.openStage = false
        model.openWardrobe = false
        model.openSettings = false
        model.openGroups = false
        model.openSync = false
    }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val modelSaved = model.modelSettings
    val modelBadge = when {
        modelSaved.optBoolean("enabled") && modelSaved.optString("baseUrl").isNotBlank() -> "已启用"
        modelSaved.optString("baseUrl").isNotBlank() -> "已配置"
        else -> "本地台词"
    }

    val bgSettings = model.immersiveBackground
    val bgArt = model.immersiveBackdropArt
    val showImmersiveBackdrop = !stage && bgSettings.mode != ImmersiveBackgroundMode.Off && bgArt != null &&
        (bgSettings.scope == ImmersiveBackgroundScope.All || page == Page.Home)
    val dimImmersiveBackdrop = page == Page.Direct || page == Page.Groups || page == Page.Settings ||
        page == Page.Model || page == Page.Preferences || page == Page.Power || page == Page.Changelog ||
        page == Page.DataUsage

    CompositionLocalProvider(LocalImmersiveBackdropActive provides showImmersiveBackdrop) {
    Box(Modifier.fillMaxSize()) {
        if (!stage) {
            ImmersiveBackdropLayer(
                art = if (showImmersiveBackdrop) bgArt else null,
                intensity = bgSettings.intensity,
                dimmed = dimImmersiveBackdrop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    Scaffold(
        modifier = if (stage) Modifier else Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        snackbarHost = { SnackbarHost(messages) },
        containerColor = if (showImmersiveBackdrop) Color.Transparent else MaterialTheme.colorScheme.surface,
        topBar = {
            AnimatedVisibility(
                visible = !stage,
                enter = PocketMotion.topBarEnter(),
                exit = PocketMotion.topBarExit(),
            ) {
                TopAppBar(
                    scrollBehavior = scrollBehavior,
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = if (showImmersiveBackdrop) Color.Transparent else MaterialTheme.colorScheme.surface,
                        scrolledContainerColor = if (showImmersiveBackdrop) {
                            MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                    ),
                    title = {
                        AnimatedContent(
                            targetState = page,
                            transitionSpec = { PocketMotion.fadeThrough() },
                            label = "top-bar-title",
                        ) { titlePage ->
                            when (titlePage) {
                                Page.Direct -> {
                                    val chat = model.chatState
                                    val entry = model.conversation
                                    val activeSession = chat?.details?.optJSONObject("session")?.optString("title").orEmpty()
                                    val replying = model.pendingChat != null && model.pendingStandalone
                                    val isCompanion = entry != null && entry.id == model.currentCharacter?.id
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Box {
                                            CharacterAvatar(
                                                bitmap = entry?.let { model.characterAvatars[it.key] },
                                                name = chat?.name ?: entry?.name ?: titlePage.title,
                                                active = false,
                                                size = 36.dp,
                                                circular = true,
                                            )
                                            if (isCompanion) {
                                                Box(
                                                    Modifier
                                                        .align(Alignment.BottomEnd)
                                                        .size(10.dp)
                                                        .clip(CircleShape)
                                                        .background(MaterialTheme.colorScheme.primary)
                                                        .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape),
                                                )
                                            }
                                        }
                                        Column(Modifier.weight(1f, fill = false)) {
                                            Text(
                                                text = chat?.name ?: entry?.name ?: titlePage.title,
                                                style = MaterialTheme.typography.titleMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            val subtitle = when {
                                                replying -> "正在输入…"
                                                activeSession.isNotBlank() -> activeSession
                                                isCompanion -> "陪伴中"
                                                else -> ""
                                            }
                                            if (subtitle.isNotBlank()) {
                                                Text(
                                                    text = subtitle,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = if (replying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                }
                                Page.Groups -> {
                                    val groupRecord = model.groupChat.record
                                    if (groupRecord != null) {
                                        val participants = groupRecord.rows("participants")
                                        val running = groupRecord.optString("status") == "active"
                                        val entriesById = remember(model.libraryEntries, model.currentCharacter) {
                                            model.libraryEntries.groupBy { it.id }.mapValues { (_, versions) ->
                                                versions.find { it == model.currentCharacter } ?: versions.last()
                                            }
                                        }
                                        val memberVisuals = participants.map { p ->
                                            val pName = p.getString("name")
                                            val pEntry = entriesById[p.optString("characterId")]
                                            pName to pEntry?.let { model.characterAvatars[it.key] }
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            GroupAvatarMosaic(memberVisuals, 36.dp)
                                            Column(Modifier.weight(1f, fill = false)) {
                                                Text(
                                                    text = groupRecord.getString("topic"),
                                                    style = MaterialTheme.typography.titleMedium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                val stateText = if (model.groupChat.typing.isNotBlank())
                                                    androidx.compose.ui.res.stringResource(R.string.group_typing, model.groupChat.typing)
                                                else androidx.compose.ui.res.stringResource(R.string.group_members, participants.size)
                                                Text(
                                                    text = stateText,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    } else {
                                        Text("发起群聊", style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                else -> {
                                    Text(titlePage.title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    },
                    navigationIcon = {
                        val navIconState = when {
                            trail.isNotEmpty() || !topLevel -> 1
                            page == Page.Home -> 2
                            else -> 0
                        }
                        AnimatedContent(
                            targetState = navIconState,
                            transitionSpec = { PocketMotion.fadeThrough() },
                            label = "top-bar-nav-icon",
                        ) { state ->
                            when (state) {
                                1 -> TooltipIconButton(tooltip = "返回", onClick = ::back) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                                }
                                2 -> Image(
                                    painter = painterResource(R.drawable.desket_icon),
                                    contentDescription = null,
                                    modifier = Modifier
                                        .padding(start = 14.dp, end = 6.dp)
                                        .size(32.dp)
                                        .onGloballyPositioned { coords ->
                                            onBrandIconBoundsChanged(coords.boundsInRoot())
                                        }
                                        .graphicsLayer { alpha = if (hideBrandIcon) 0f else 1f }
                                        .clip(RoundedCornerShape(10.dp)),
                                )
                                else -> Spacer(Modifier.width(0.dp))
                            }
                        }
                    },
                    actions = {
                        val uniqueCount = remember(model.libraryEntries) { model.libraryEntries.map { it.id }.toSet().size }
                        AnimatedVisibility(
                            visible = page == Page.Chats && uniqueCount >= 2,
                            enter = PocketMotion.fabEnter(),
                            exit = PocketMotion.fabExit(),
                        ) {
                            TooltipIconButton(
                                tooltip = "发起群聊",
                                onClick = {
                                    model.groupChat.open("")
                                    open(Page.Groups)
                                },
                                enabled = enabled && !model.groupChat.generating,
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "发起群聊")
                            }
                        }
                        AnimatedVisibility(
                            visible = page == Page.Direct,
                            enter = PocketMotion.fabEnter(),
                            exit = PocketMotion.fabExit(),
                        ) {
                            TooltipIconButton(tooltip = "管理会话", onClick = { open(Page.Sessions) }, enabled = enabled) {
                                Icon(PocketIcons.Sessions, contentDescription = "管理会话")
                            }
                        }
                        AnimatedVisibility(
                            visible = topLevel && page != Page.Settings,
                            enter = PocketMotion.fabEnter(),
                            exit = PocketMotion.fabExit(),
                        ) {
                            TooltipIconButton(
                                tooltip = "设置",
                                onClick = { open(Page.Settings) },
                                modifier = Modifier.guideTarget("top-settings-btn"),
                            ) {
                                Icon(Icons.Default.Settings, contentDescription = "设置")
                            }
                        }
                    },
                )
            }
        },
        bottomBar = {
            AnimatedVisibility(
                visible = topLevel && !stage,
                enter = PocketMotion.bottomBarEnter(),
                exit = PocketMotion.bottomBarExit(),
            ) {
                Column {
                    if (showImmersiveBackdrop) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                        )
                    }
                    NavigationBar(
                        containerColor = if (showImmersiveBackdrop) {
                            MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.88f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                    ) {
                        destinations.forEach { (target, icon) ->
                            NavigationBarItem(
                                selected = target == page,
                                onClick = { root(target) },
                                enabled = starting == null && inspectTarget == null && openingChat == null,
                                icon = { Icon(icon, contentDescription = null) },
                                label = { Text(target.title, maxLines = 1) },
                            )
                        }
                    }
                }
            }
        },
        floatingActionButton = {
            val fabKind = when {
                page == Page.Characters && model.libraryEntries.isNotEmpty() -> 1
                page == Page.Resources -> 2
                else -> 0
            }
            AnimatedContent(
                targetState = fabKind,
                transitionSpec = { PocketMotion.fabEnter() togetherWith PocketMotion.fabExit() },
                label = "workspace-fab",
            ) { kind ->
                when (kind) {
                    1 -> ExtendedFloatingActionButton(
                        onClick = { if (enabled) choosePackage() },
                        icon = { Icon(Icons.Default.Add, contentDescription = null) },
                        text = { Text("导入角色包") },
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    2 -> ExtendedFloatingActionButton(
                        onClick = { if (enabled) choosePackage() },
                        icon = { Icon(Icons.Default.Add, contentDescription = null) },
                        text = { Text("导入 .petpkg") },
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    else -> Spacer(Modifier.size(0.dp))
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = page,
                transitionSpec = {
                    when (val motion = navMotion) {
                        NavMotion.Forward -> PocketMotion.sharedAxisX(forward = true)
                        NavMotion.Back -> PocketMotion.sharedAxisX(forward = false)
                        is NavMotion.Tab -> PocketMotion.tabSwitch(motion.direction)
                        NavMotion.StageEnter -> PocketMotion.stageTransition(entering = true)
                        NavMotion.StageExit -> PocketMotion.stageTransition(entering = false)
                    }
                },
                label = "workspace-page",
            ) { currentPage ->
                val isStagePage = currentPage == Page.Companion && pocket != null
                val pageModifier = if (isStagePage) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .consumeWindowInsets(padding)
                        .imePadding()
                }
                Box(pageModifier) {
                when (currentPage) {
                    Page.Home -> HomePage(
                        model = model,
                        pocket = pocket,
                        enabled = enabled,
                        modelBadge = modelBadge,
                        onOpen = ::open,
                        onRoot = ::root,
                        onChat = { root(Page.Companion); drawer = ChatSize.Half },
                        onImport = choosePackage,
                    )
                    Page.Characters -> CharacterList(
                        model = model,
                        highlighted = highlighted,
                        choosePackage = choosePackage,
                        onConnectDevice = { open(Page.Sync) },
                        onStart = { entry ->
                            if (model.currentCharacter == entry) root(Page.Companion)
                            else if (model.selectCharacter(entry.key)) starting = entry.key
                        },
                        onInspect = { entry, target ->
                            if (model.currentCharacter == entry) open(target)
                            else if (model.inspectCharacter(entry.key)) inspectTarget = target
                        },
                    )
                    Page.Chats -> ConversationList(model, enabled, onDirect = { entry ->
                        if (model.openChat(entry.key)) openingChat = entry.key
                    }, onGroup = { id ->
                        model.groupChat.open(id)
                        open(Page.Groups)
                    }, onImport = choosePackage, onConnectDevice = { open(Page.Sync) })
                    Page.Direct -> model.conversation?.let {
                        model.chatState?.let { chat ->
                            ChatDrawer(model, chat, ChatSize.Full, resize = {}, onSessions = { open(Page.Sessions) }, standalone = true)
                        }
                    }
                    Page.Groups -> GroupChatPage(model)
                    Page.Resources -> ResourcesPage(model, enabled, choosePackage, { open(Page.Sync) }, ::showCharacter)
                    Page.Settings -> PageBody {
                        val guide = LocalGuideController.current
                        LaunchedEffect(guide?.skipped, guide?.dismissed) {
                            if (guide != null && guide.isEligible(GuideTask.Settings)) {
                                kotlinx.coroutines.delay(320)
                                guide.startIfEligible(
                                    GuideTask.Settings,
                                    listOf(
                                        GuideStep(
                                            targetId = "settings-global-group",
                                            title = "全局设置与角色设置分工",
                                            body = "这里的「设置」对整个应用生效（外观、悬浮陪伴、AI 服务与设备同步）；单个角色的称呼、主动关心与背景资料请在角色的「角色设置」中单独调整",
                                        ),
                                    ),
                                )
                            }
                        }
                        SectionLabel("外观与显示")
                        GroupedSurface(modifier = Modifier.guideTarget("settings-global-group")) {
                            DestinationRow(
                                title = Page.Theme.title,
                                detail = "主题色与深浅配色方案",
                                icon = PocketIcons.Wardrobe,
                                onClick = { open(Page.Theme) },
                            )
                            GroupedDivider()
                            DestinationRow(
                                title = Page.Backdrop.title,
                                detail = "跟随角色、指定合集或自定义背景图",
                                icon = PocketIcons.Visibility,
                                onClick = { open(Page.Backdrop) },
                            )
                        }
                        SectionLabel("陪伴与交互")
                        GroupedSurface {
                            DestinationRow(
                                title = Page.Floating.title,
                                detail = if (model.overlayEnabled) "已开启，切到其他应用时继续陪伴" else "切到其他应用时在屏幕顶层陪伴",
                                icon = PocketIcons.Floating,
                                onClick = { open(Page.Floating) },
                            )
                            GroupedDivider()
                            DestinationRow(
                                title = Page.Display.title,
                                detail = "当前：${model.motionMode.title}，状态条与画质保护",
                                icon = PocketIcons.Visibility,
                                onClick = { open(Page.Display) },
                            )
                            GroupedDivider()
                            DestinationRow(
                                title = Page.Sound.title,
                                detail = if (model.voiceEnabled) "角色短语音已开启，音量 ${model.voiceVolume}%" else "角色短语音与提醒偏好",
                                icon = PocketIcons.Chat,
                                onClick = { open(Page.Sound) },
                            )
                            GroupedDivider()
                            DestinationRow(
                                title = Page.Widgets.title,
                                detail = "桌面小组件的显示与操作",
                                icon = Icons.Default.Home,
                                onClick = { open(Page.Widgets) },
                            )
                        }
                        SectionLabel("聊天与智能")
                        GroupedSurface {
                            DestinationRow(
                                title = Page.Model.title,
                                detail = "配置服务地址、密钥与模型",
                                icon = PocketIcons.Link,
                                badge = modelBadge,
                                onClick = { open(Page.Model) },
                            )
                            GroupedDivider()
                            DestinationRow(
                                title = Page.Usage.title,
                                detail = "查看本机调用次数与用量",
                                icon = PocketIcons.Memory,
                                onClick = { open(Page.Usage) },
                            )
                            GroupedDivider()
                            SwitchRow(
                                title = "显示聊天调试信息",
                                subtitle = "在消息下方显示耗时与 token 图标",
                                checked = model.showChatDebugInfo,
                                onCheckedChange = model::updateShowChatDebugInfo,
                            )
                        }
                        SectionLabel("内容与多设备")
                        GroupedSurface {
                            DestinationRow(
                                title = Page.Sync.title,
                                detail = if (model.hasSyncGroup) "管理我的设备与自动同步" else "扫码或展示配对码加入我的设备",
                                icon = PocketIcons.Link,
                                badge = if (!model.hasSyncGroup) "" else when {
                                    model.syncPending -> "待确认"
                                    model.syncRunning -> "同步中"
                                    model.syncRealtime || model.syncOnlineCount > 0 -> "已连接"
                                    !model.syncAutomatic -> "已暂停"
                                    else -> "未连接"
                                },
                                onClick = { open(Page.Sync) },
                            )
                            GroupedDivider()
                            DestinationRow(
                                title = "资源包与来源验证",
                                detail = "管理已安装角色包、合集包与受信任的发布者",
                                icon = PocketIcons.Package,
                                badge = "${model.libraryEntries.size + model.collections.size} 个",
                                onClick = { open(Page.Resources) },
                            )
                        }
                        SectionLabel("帮助与关于")
                        GroupedSurface {
                            GuideHelpRow(onReplay = { root(Page.Home) })
                            GroupedDivider()
                            DestinationRow(Page.Feedback.title, "快速自查、近期问题与诊断报告预览", PocketIcons.Chat) { open(Page.Feedback) }
                            GroupedDivider()
                            DestinationRow(Page.Changelog.title, stringResource(R.string.changelog_nav_detail), Icons.Default.Info) { open(Page.Changelog) }
                            GroupedDivider()
                            DestinationRow(Page.About.title, "${BuildConfig.VERSION_NAME} 构建号 ${BuildConfig.VERSION_CODE}", Icons.Default.Info) {
                                open(Page.About)
                            }
                        }
                        if (BuildConfig.DEBUG) {
                            SectionLabel("DevTools")
                            GroupedSurface {
                                DestinationRow(
                                    title = "播放 Brand Intro",
                                    detail = "返回首页并完整重播启动品牌动画",
                                    icon = PocketIcons.Play,
                                    onClick = {
                                        root(Page.Home)
                                        model.replayBrandIntro()
                                    },
                                )
                                GroupedDivider()
                                SwitchRow(
                                    title = "下次启动播放 Brand Intro",
                                    subtitle = "清除已观看标记，冷启动时重新展示",
                                    checked = !model.brandIntroSeen,
                                    onCheckedChange = { playOnLaunch ->
                                        model.updateBrandIntroSeen(!playOnLaunch)
                                    },
                                )
                                if (guide != null) {
                                    GuideTask.entries.forEach { task ->
                                        GroupedDivider()
                                        SwitchRow(
                                            title = task.label,
                                            subtitle = if (guide.isEligible(task)) "进入对应页面时显示" else "已隐藏",
                                            checked = guide.isEligible(task),
                                            onCheckedChange = { visible ->
                                                guide.setTaskVisible(task, visible)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Page.Theme -> PageBody {
                        GroupedSurface {
                            ThemeAccentSettingsCard(model = model)
                        }
                    }
                    Page.Backdrop -> PageBody {
                        GroupedSurface {
                            ImmersiveBackgroundSettingsCard(
                                model = model,
                                onChooseImage = chooseBackgroundImage,
                            )
                        }
                    }
                    Page.Floating -> PageBody {
                        GroupedSurface {
                            OverlaySwitch(model)
                        }
                    }
                    Page.Display -> PageBody {
                        GroupedSurface {
                            DestinationRow(Page.Power.title, "当前：${model.motionMode.title}，自动待机与动作流畅度", PocketIcons.Visibility) {
                                open(Page.Power)
                            }
                            GroupedDivider()
                            MeterSwitch(model)
                            GroupedDivider()
                            SwitchRow(
                                title = "防止立绘模糊放大",
                                subtitle = "避免低分辨率立绘拉大发糊",
                                checked = model.limitArtworkScale,
                                icon = PocketIcons.Visibility,
                                tip = "最高按原图 1:1 像素显示，画面更清晰，但部分立绘尺寸可能偏小",
                                onCheckedChange = model::useOriginalSize,
                            )
                            GroupedDivider()
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                DisposableEffect(model) { onDispose { model.saveChatOpacity() } }
                                Text("对话背景不透明度 ${model.drawerOpacity}%", style = MaterialTheme.typography.labelLarge)
                                Slider(
                                    value = model.drawerOpacity.toFloat(),
                                    valueRange = 0f..100f,
                                    modifier = Modifier.weight(1f),
                                    onValueChange = { model.previewChatOpacity(it.toInt()) },
                                    onValueChangeFinished = model::saveChatOpacity,
                                )
                            }
                        }
                    }
                    Page.Sound -> PageBody {
                        GroupedSurface {
                            SwitchRow(
                                title = "角色短语音",
                                subtitle = "互动和聊天时播放角色包提供的声音",
                                checked = model.voiceEnabled,
                                icon = PocketIcons.Chat,
                                onCheckedChange = { model.voiceSettings(it, model.voiceVolume) },
                            )
                            AnimatedVisibility(
                                visible = model.voiceEnabled,
                                enter = PocketMotion.expandReveal(),
                                exit = PocketMotion.shrinkConceal(),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    DisposableEffect(model) { onDispose { model.saveVoiceVolume() } }
                                    Text("音量 ${model.voiceVolume}%", style = MaterialTheme.typography.labelLarge)
                                    Slider(
                                        value = model.voiceVolume.toFloat(),
                                        valueRange = 0f..100f,
                                        modifier = Modifier.weight(1f),
                                        onValueChange = { model.previewVoiceVolume(it.toInt()) },
                                        onValueChangeFinished = model::saveVoiceVolume,
                                    )
                                }
                            }
                        }
                    }
                    Page.Widgets -> PageBody {
                        SectionLabel("桌面小组件")
                        GroupedSurface {
                            SwitchRow(
                                title = "显示养成状态",
                                subtitle = "只控制小组件上的饱腹、精力与洁净，不影响互动",
                                checked = model.widgetShowMeters,
                                icon = PocketIcons.Visibility,
                                onCheckedChange = model::showWidgetMeters,
                            )
                            GroupedDivider()
                            Text("点击小组件后", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                            WidgetTapAction.entries.forEach { action ->
                                FilterChip(
                                    selected = model.widgetTapAction == action,
                                    onClick = { model.updateWidgetTapAction(action) },
                                    label = { Text(action.label) },
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 3.dp),
                                )
                            }
                            GroupedDivider()
                            Text("角色取景", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                            WidgetAvatarMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = model.widgetAvatarMode == mode,
                                    onClick = { model.updateWidgetAvatarMode(mode) },
                                    label = { Text(mode.label) },
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                    Page.Power -> PowerSettingsPage(model)
                    Page.About -> AboutPageContent { open(Page.DataUsage) }
                    Page.DataUsage -> DataUsagePageContent()
                    Page.Extras -> PageBody {
                        Text(
                            text = "角色工具",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "管理角色资料、关系与已安装资源",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (profile == null) {
                            GroupedSurface {
                                DestinationRow(
                                    title = "浏览角色库",
                                    detail = if (model.libraryEntries.isEmpty()) "导入或选择角色，开始你的陪伴" else "已安装 ${model.libraryEntries.size} 个角色",
                                    icon = Icons.Default.Person,
                                    onClick = { root(Page.Characters) },
                                )
                            }
                        }
                        SectionLabel("角色与内容")
                        GroupedSurface {
                            DestinationRow("群聊", "选择 2–4 位角色，查看群聊记录与共同记忆", PocketIcons.Chat) { open(Page.Groups) }
                            GroupedDivider()
                            DestinationRow(
                                title = "人物关系",
                                detail = if (profile != null) "浏览 ${profile.name} 的人物关系" else "启动或查看角色后可用",
                                icon = PocketIcons.Relations,
                                enabled = profile != null,
                                onClick = { open(Page.Relations) },
                            )
                        }
                        if (profile != null) {
                            SectionLabel(profile.name)
                            GroupedSurface {
                                DestinationRow("角色档案", "查看角色资料与基本信息", Icons.Default.Person) { open(Page.Archive) }
                                GroupedDivider()
                                DestinationRow("角色设置", "相处设定、作息与主动关心", Icons.Default.Settings) { open(Page.Preferences) }
                                GroupedDivider()
                                DestinationRow("会话管理", "新建、切换与整理会话", PocketIcons.Sessions, enabled = pocket != null) { open(Page.Sessions) }
                                GroupedDivider()
                                DestinationRow("长期记忆", "管理长期记忆与自动记录", PocketIcons.Memory, enabled = pocket != null) { open(Page.Memory) }
                                GroupedDivider()
                                DestinationRow("重要日程", "查看与管理重要日程", PocketIcons.Event, enabled = pocket != null) { open(Page.Events) }
                                GroupedDivider()
                                DestinationRow("背景资料", "浏览世界观与背景设定", PocketIcons.Worldbook, enabled = pocket != null) { open(Page.Worldbook) }
                            }
                        }
                    }
                    Page.Model -> ModelPage(model)
                    Page.Usage -> UsagePage(model)
                    Page.Feedback -> FeedbackPage(model)
                    Page.Changelog -> ChangelogPageContent()
                    Page.Sync -> PocketSyncPage(model)
                    Page.Archive -> profile?.let { ArchivePage(model, it, { open(Page.Preferences) }, { open(Page.Relations) }) }
                    Page.Preferences -> profile?.let { PreferencesPage(model, it) }
                    Page.Relations -> profile?.let { RelationsPage(it) }
                    Page.Companion -> if (pocket != null) {
                        CompanionScene(
                            model = model,
                            pocket = pocket,
                            back = ::back,
                            drawer = drawer,
                            resize = { drawer = it },
                            sessions = { open(Page.Sessions) },
                            openMenu = { open(Page.CompanionMenu) },
                        )
                    }
                    Page.CompanionMenu -> if (pocket != null) {
                        PageBody(scroll = menuScroll) {
                            CompanionControls(model, pocket, ::leave)
                            CollectionScenePicker(model)
                            SectionLabel("互动与装扮")
                            GroupedSurface {
                                DestinationRow("会话管理", "新建、切换与整理会话", PocketIcons.Sessions) {
                                    open(Page.Sessions)
                                }
                                GroupedDivider()
                                DestinationRow("衣柜", "试穿衣服、配件、姿态与表情", PocketIcons.Wardrobe, enabled = enabled) {
                                    open(Page.Wardrobe)
                                }
                            }
                            SectionLabel("记忆与日程")
                            GroupedSurface {
                                DestinationRow("长期记忆", "管理长期记忆与自动记录", PocketIcons.Memory) {
                                    open(Page.Memory)
                                }
                                GroupedDivider()
                                DestinationRow("重要日程", "设置生日、纪念日与提醒", PocketIcons.Event) {
                                    open(Page.Events)
                                }
                                GroupedDivider()
                                DestinationRow("背景资料", "补充背景设定与关键词词条", PocketIcons.Worldbook) {
                                    open(Page.Worldbook)
                                }
                            }
                            SectionLabel("角色资料")
                            GroupedSurface {
                                DestinationRow("角色档案", "查看角色设定与随包资料", PocketIcons.Archive) {
                                    open(Page.Archive)
                                }
                                GroupedDivider()
                                DestinationRow("角色设置", "称呼、相处设定与备注", PocketIcons.Tune) {
                                    open(Page.Preferences)
                                }
                                GroupedDivider()
                                DestinationRow("人物关系", "浏览角色关联人物", PocketIcons.Relations) {
                                    open(Page.Relations)
                                }
                                GroupedDivider()
                                DestinationRow("应用设置", "悬浮窗、对话背景、声音和设备同步", Icons.Default.Settings) {
                                    open(Page.Settings)
                                }
                            }
                            GroupedSurface(
                                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f),
                            ) {
                                DestinationRow(
                                    title = "保存并停止陪伴",
                                    detail = "保存进度并退出当前陪伴状态",
                                    icon = PocketIcons.Power,
                                    enabled = enabled,
                                    destructive = true,
                                ) {
                                    confirmStop = true
                                }
                            }
                        }
                    }
                    Page.Sessions -> model.chatState?.let { SessionsPage(model, it) {
                        if (drawer == ChatSize.Compact) drawer = ChatSize.Half
                        leave()
                        if (page == Page.CompanionMenu) leave()
                    } }
                    Page.Wardrobe -> pocket?.let { WardrobePage(model, it) }
                    Page.Memory -> pocket?.let { MemoryPage(model, it) }
                    Page.Events -> pocket?.let { EventsPage(model, it) }
                    Page.Worldbook -> pocket?.let { WorldbookPage(model, it) }
                }

                val needsActiveCompanion = currentPage == Page.Companion && pocket == null
                if ((needsActiveCompanion || (profile == null && currentPage !in setOf(Page.Home, Page.Chats, Page.Direct, Page.Sessions, Page.Characters, Page.Extras, Page.Model, Page.Settings, Page.Theme, Page.Backdrop, Page.Floating, Page.Display, Page.Sound, Page.Widgets, Page.Power, Page.About, Page.DataUsage, Page.Changelog, Page.Sync, Page.Resources, Page.Groups, Page.Usage, Page.Feedback))) && !model.busy) {
                    Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                        LibraryPrompt { root(Page.Characters) }
                    }
                }
                }
            }

            AnimatedVisibility(
                visible = model.busy,
                modifier = Modifier.align(Alignment.TopCenter),
                enter = fadeIn(tween(PocketMotion.Short3)),
                exit = fadeOut(tween(PocketMotion.Short3)),
            ) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
    }
    }

    model.packagePreview?.let { preview -> PackageReview(model, preview, enabled) }

    // Installed Confirmation Dialog
    model.installed?.let { entry ->
        val collection = model.collections.any { it.key == entry.key }
        AlertDialog(
            onDismissRequest = model::dismissInstallation,
            icon = { Icon(Icons.Default.Check, contentDescription = null) },
            title = { Text("安装完成") },
            text = { Text(if (collection) "${entry.name}（${entry.version}）已加入资源包，可查看集合成员"
                else "${entry.name}（${entry.version}）已加入角色库，前往角色库即可启动陪伴") },
            confirmButton = {
                Button(onClick = {
                    model.dismissInstallation()
                    if (collection) open(Page.Resources) else showCharacter(entry)
                }) { Text(if (collection) "查看集合" else "查看角色") }
            },
            dismissButton = {
                TextButton(onClick = model::dismissInstallation) { Text("完成") }
            },
        )
    }

    // Error Dialog
    if (model.packagePreview == null) {
        model.error?.let { error ->
            AlertDialog(
                onDismissRequest = model::dismissError,
                title = { Text("操作未能完成") },
                text = { Text(error, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodyMedium) },
                confirmButton = { Button(onClick = model::dismissError) { Text("知道了") } },
                dismissButton = { TextButton(onClick = {
                    model.dismissError()
                    open(Page.Feedback)
                }) { Text("快速调查") } },
            )
        }
    }

    // Wardrobe Discard Dialog
    if (discard) {
        AlertDialog(
            onDismissRequest = { discard = false },
            title = { Text("放弃当前搭配？") },
            text = { Text("离开衣柜将放弃尚未应用的试穿调整") },
            confirmButton = {
                TextButton(
                    onClick = { discard = false; leave() },
                    enabled = enabled,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("放弃调整") }
            },
            dismissButton = {
                Button(onClick = { discard = false }) { Text("继续调整") }
            },
        )
    }

    // Stop Companion Confirmation Dialog
    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            icon = { Icon(PocketIcons.Power, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("保存并停止陪伴？") },
            text = { Text("当前角色状态与聊天记录会自动保存，稍后可随时在角色库中重新启动") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmStop = false
                        if (model.command("character.stop")) root(Page.Home)
                    },
                    enabled = enabled,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("确认停止") }
            },
            dismissButton = {
                Button(onClick = { confirmStop = false }) { Text("继续陪伴") }
            },
        )
    }
}

@Composable
private fun HomePage(
    model: PocketViewModel,
    pocket: PocketState?,
    enabled: Boolean,
    modelBadge: String,
    onOpen: (Page) -> Unit,
    onRoot: (Page) -> Unit,
    onChat: () -> Unit,
    onImport: () -> Unit,
) {
    val uniqueCount = model.libraryEntries.distinctBy { it.id }.size
    val guide = LocalGuideController.current
    LaunchedEffect(guide?.skipped, guide?.dismissed, pocket != null, uniqueCount) {
        if (guide != null && guide.isEligible(GuideTask.Home)) {
            kotlinx.coroutines.delay(380)
            val firstStep = when {
                pocket != null -> GuideStep(
                    targetId = "home-primary",
                    title = "当前陪伴状态",
                    body = "从这里可以一键进入全屏陪伴画布或打开对话，随时互动与换装",
                )
                uniqueCount > 0 -> GuideStep(
                    targetId = "home-primary",
                    title = "启动一位角色",
                    body = "前往角色库选择已安装的角色包即可开始陪伴，离线也能互动与换装",
                )
                else -> GuideStep(
                    targetId = "home-primary",
                    title = "导入或同步角色",
                    body = "导入 .petpkg 角色包，或通过设备同步从电脑无线传过来，随时在手机上陪伴与聊天",
                )
            }
            guide.startIfEligible(
                GuideTask.Home,
                listOf(
                    firstStep,
                    GuideStep(
                        targetId = "top-settings-btn",
                        title = "AI 聊天与设备同步",
                        body = "点右上角进入「设置」，配置 AI 聊天服务、主题配色与多设备同步。随时可在「帮助与关于」重看引导",
                    ),
                ),
            )
        }
    }
    PageBody {
        when {
            pocket != null -> {
                // Hero Active Companion Hub Card
                val immersive = LocalImmersiveBackdropActive.current
                val dark = isSystemInDarkTheme()
                val glowTint = if (pocket.sleeping) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
                Surface(
                    modifier = Modifier.fillMaxWidth().guideTarget("home-primary"),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = immersiveCardContainerColor(),
                    border = immersiveCardBorder(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))),
                ) {
                    Column(
                        modifier = Modifier
                            .then(
                                if (immersive) {
                                    Modifier.background(
                                        Brush.radialGradient(
                                            colors = listOf(
                                                glowTint.copy(alpha = if (dark) 0.18f else 0.13f),
                                                Color.Transparent,
                                            ),
                                            center = Offset(0f, 0f),
                                            radius = 720f,
                                        )
                                    )
                                } else {
                                    Modifier
                                }
                            )
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                modifier = Modifier.size(width = 88.dp, height = 108.dp),
                                shape = MaterialTheme.shapes.large,
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                            ) {
                                LiveCharacter(model, Modifier.fillMaxSize().padding(4.dp), interactive = false)
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = pocket.name,
                                    style = MaterialTheme.typography.headlineSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    StatusPill(
                                        text = if (pocket.sleeping) "休息中" else "正在陪伴",
                                        containerColor = if (pocket.sleeping) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = if (pocket.sleeping) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                    if (model.floating) {
                                        StatusPill(
                                            text = if (model.overlayHidden) "悬浮隐藏" else "悬浮中",
                                            icon = PocketIcons.Floating,
                                        )
                                    }
                                }
                                if (pocket.status.isNotBlank()) {
                                    Text(
                                        text = pocket.status,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = model.showMeters,
                            enter = PocketMotion.expandReveal(),
                            exit = PocketMotion.shrinkConceal(),
                        ) {
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f),
                            ) {
                                CompanionMetersRow(
                                    pocket = pocket,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = { onRoot(Page.Companion) },
                                modifier = Modifier
                                    .weight(1.25f)
                                    .heightIn(min = 46.dp),
                                shape = MaterialTheme.shapes.medium,
                            ) {
                                Icon(Icons.Default.Favorite, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("进入陪伴")
                            }
                            FilledTonalButton(
                                onClick = onChat,
                                enabled = enabled,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 46.dp),
                                shape = MaterialTheme.shapes.medium,
                            ) {
                                Icon(PocketIcons.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("对话")
                            }
                        }
                    }
                }

                // Quick Companion Shortcuts (2x2 Grid)
                SectionLabel("快捷陪伴")
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        QuickHubCard(
                            icon = PocketIcons.Wardrobe,
                            title = "衣柜试穿",
                            subtitle = "搭配与表情",
                            tint = Color(0xFFEC4899),
                            enabled = enabled,
                            modifier = Modifier.weight(1f),
                            onClick = { onOpen(Page.Wardrobe) },
                        )
                        QuickHubCard(
                            icon = PocketIcons.Memory,
                            title = "长期记忆",
                            subtitle = "长期记忆库",
                            tint = Color(0xFFA855F7),
                            enabled = true,
                            modifier = Modifier.weight(1f),
                            onClick = { onOpen(Page.Memory) },
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        QuickHubCard(
                            icon = PocketIcons.Event,
                            title = "重要日程",
                            subtitle = "日程与提醒",
                            tint = Color(0xFFF97316),
                            enabled = true,
                            modifier = Modifier.weight(1f),
                            onClick = { onOpen(Page.Events) },
                        )
                        QuickHubCard(
                            icon = PocketIcons.Worldbook,
                            title = "背景资料",
                            subtitle = "背景设定词条",
                            tint = Color(0xFF14B8A6),
                            enabled = true,
                            modifier = Modifier.weight(1f),
                            onClick = { onOpen(Page.Worldbook) },
                        )
                    }
                }
            }
            model.libraryEntries.isNotEmpty() -> {
                LibraryPrompt { onRoot(Page.Characters) }
            }
            !model.busy -> {
                ImportPrompt(enabled = enabled, choosePackage = onImport, onConnectDevice = { onOpen(Page.Sync) })
            }
        }

        if (model.hasSyncGroup) {
            val statusColor = when {
                model.syncPending || model.syncNeedsReview -> MaterialTheme.colorScheme.tertiary
                model.syncRunning -> MaterialTheme.colorScheme.primary
                model.syncRealtime || model.syncOnlineCount > 0 -> Color(0xFF10B981)
                else -> MaterialTheme.colorScheme.outlineVariant
            }
            val badgeText = when {
                model.syncPending || model.syncNeedsReview -> "待确认"
                model.syncRunning -> "同步中"
                model.syncRealtime || model.syncOnlineCount > 0 -> "已连接"
                !model.syncAutomatic -> "已暂停"
                else -> "未连接"
            }
            val syncSubtitle = when {
                model.syncPending || model.syncNeedsReview -> "有变更等待确认"
                model.syncRunning -> "正在同步最新内容"
                model.syncRealtime || model.syncOnlineCount > 0 -> "已连接，修改会自动同步"
                !model.syncAutomatic -> "自动同步已暂停"
                else -> model.syncLast.ifEmpty { "等待其他设备上线" }.let {
                    if (model.syncLast.isEmpty()) it else "上次同步 $it"
                }
            }
            Surface(
                onClick = { onOpen(Page.Sync) },
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = immersiveCardContainerColor(),
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = immersiveCardBorder(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(statusColor),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "设备同步",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = syncSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    StatusPill(text = badgeText)
                }
            }
        }

        if (pocket == null && model.libraryEntries.isEmpty()) return@PageBody

        SectionLabel("空间管理")
        GroupedSurface {
            DestinationRow(
                title = "角色库",
                detail = if (uniqueCount > 0) "已安装 $uniqueCount 个角色，支持版本切换" else "导入并管理本地角色",
                icon = Icons.Default.Person,
                badge = if (uniqueCount > 0) "$uniqueCount" else "",
                onClick = { onRoot(Page.Characters) },
            )
            GroupedDivider()
            DestinationRow(
                title = "资源包",
                detail = "导入与管理 .petpkg 角色包",
                icon = PocketIcons.Package,
                onClick = { onOpen(Page.Resources) },
            )
            GroupedDivider()
            DestinationRow(
                title = "AI 聊天服务",
                detail = "文字聊天与记忆总结接口配置",
                icon = PocketIcons.Link,
                badge = modelBadge,
                onClick = { onOpen(Page.Model) },
            )
            GroupedDivider()
            DestinationRow(
                title = "设置",
                detail = "显示、声音、模型与设备同步",
                icon = PocketIcons.Tune,
                onClick = { onOpen(Page.Settings) },
            )
        }
    }
}

@Composable
private fun QuickHubCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tint: Color,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = immersiveCardContainerColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = immersiveCardBorder(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(tint.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = tint)
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun UninstallButton(model: PocketViewModel, key: String, name: String, version: String, collection: Boolean = false) {
    var confirming by rememberSaveable(key) { mutableStateOf(false) }
    val enabled = model.foreground && !model.busy
    val active = key == model.currentCharacter?.key
    val uninstallLabel = "卸载 $name v$version"
    TooltipIconButton(tooltip = uninstallLabel, onClick = { confirming = true }, enabled = enabled) {
        Icon(Icons.Default.Delete, contentDescription = uninstallLabel)
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("卸载 $name v$version？") },
            text = { Text(buildString {
                if (active) append("将先保存进度并停止当前陪伴\n")
                append(if (collection) "仅移除本机的合集包，保留成员角色包\n" else "仅移除本机的这个版本，保留角色存档、聊天记录和其他版本\n")
                append("设备同步会跳过此版本，可通过导入 .petpkg 重新安装")
            }) },
            confirmButton = {
                TextButton(enabled = enabled, onClick = {
                    if (model.command("package.uninstall", json("key" to key))) confirming = false
                }) { Text(if (active) "保存并卸载" else "卸载", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun ResourcesPage(
    model: PocketViewModel,
    enabled: Boolean,
    choosePackage: () -> Unit,
    onConnectDevice: () -> Unit,
    onShowCharacter: (CharacterEntry) -> Unit,
) {
    PageBody(bottomPadding = 88.dp) {
        PublisherSettings(model, enabled)
        if (model.collections.isNotEmpty()) {
            SectionLabel("角色集合包（${model.collections.size}）")
            val installed = model.libraryEntries.associateBy { it.id }
            for (collection in model.collections) {
                val available = collection.members.mapNotNull(installed::get)
                Section(collection.name, "v${collection.version} / 已安装 ${available.size} / ${collection.members.size} 位成员") {
                    model.signatures[collection.key]?.let { SignatureBadge(it) }
                    fun configure(field: String, value: Boolean) {
                        model.command("package.collection", json("key" to collection.key, field to value))
                    }
                    if (collection.active) {
                        Text("当前版本")
                        TextButton(onClick = { configure("enabled", !collection.enabled) }, enabled = enabled) {
                            Text(if (collection.enabled) "关闭集合世界书" else "启用集合世界书")
                        }
                        TextButton(onClick = { configure("spoilers", !collection.spoilers) }, enabled = enabled) {
                            Text(if (collection.spoilers) "隐藏剧透资料" else "允许剧透资料")
                        }
                    } else TextButton(onClick = { configure("active", true) }, enabled = enabled) { Text("使用此版本") }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (member in available) {
                                FilledTonalButton(onClick = { onShowCharacter(member) }, enabled = enabled) { Text(member.name) }
                            }
                        }
                        UninstallButton(model, collection.key, collection.name, collection.version, collection = true)
                    }
                }
            }
        }
        if (model.libraryEntries.isEmpty()) {
            EmptyStateCard(
                icon = PocketIcons.Package,
                title = "还没有已安装的资源包",
                detail = "从本地选择资源包，或连接其他设备同步已有角色",
                action = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = choosePackage,
                            enabled = enabled,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("选择资源包")
                        }
                        OutlinedButton(
                            onClick = onConnectDevice,
                            enabled = enabled,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Icon(PocketIcons.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("设备同步")
                        }
                    }
                },
            )
        } else {
            SectionLabel("已安装的角色包（${model.libraryEntries.size}）")
            GroupedSurface {
                model.libraryEntries.forEachIndexed { index, entry ->
                    if (index > 0) GroupedDivider()
                    val avatar = model.characterAvatars[entry.key]
                    Surface(
                        onClick = { onShowCharacter(entry) },
                        color = androidx.compose.ui.graphics.Color.Transparent,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CharacterAvatar(
                                bitmap = avatar,
                                name = entry.name,
                                active = model.currentCharacter == entry,
                                size = 44.dp,
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(entry.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    text = "${entry.id} / v${entry.version}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            model.signatures[entry.key]?.let { SignatureBadge(it, compact = true) }
                            UninstallButton(model, entry.key, entry.name, entry.version)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CharacterList(
    model: PocketViewModel,
    highlighted: String,
    choosePackage: () -> Unit,
    onConnectDevice: () -> Unit,
    onStart: (CharacterEntry) -> Unit,
    onInspect: (CharacterEntry, Page) -> Unit,
) {
    val enabled = model.foreground && !model.busy
    var search by rememberSaveable(highlighted) { mutableStateOf("") }
    var filter by rememberSaveable(highlighted) { mutableStateOf("") }
    val groups = model.collections.filter { it.active }
    val selected = groups.find { it.id == filter }
    val entries = model.libraryEntries
        .filter { selected == null || groups.resolve(it) == selected }
        .filter { it.name.contains(search.trim(), true) || it.id.contains(search.trim(), true) }
        .sortedByDescending { it.key == highlighted }
        .groupBy { it.id }

    PageBody(bottomPadding = 88.dp) {
        if (model.libraryEntries.isEmpty()) {
            if (!model.busy) {
                EmptyStateCard(
                    icon = Icons.Default.Person,
                    title = "还没有角色",
                    detail = "从本地选择资源包，或连接其他设备同步已有角色",
                    action = {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = choosePackage,
                                enabled = enabled,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                                shape = MaterialTheme.shapes.medium,
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("选择资源包")
                            }
                            OutlinedButton(
                                onClick = onConnectDevice,
                                enabled = enabled,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                                shape = MaterialTheme.shapes.medium,
                            ) {
                                Icon(PocketIcons.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("设备同步")
                            }
                        }
                    },
                )
            }
            return@PageBody
        }

        SearchField(
            value = search,
            onValueChange = { search = it },
            placeholder = "搜索角色名称或 ID",
            limit = 100,
        )
        if (groups.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { filter = "" }, enabled = selected != null) { Text("全部作品") }
                for (group in groups) FilledTonalButton(onClick = { filter = group.id }, enabled = group != selected) { Text(group.name) }
            }
            if (selected != null) {
                CollectionDetails(model, selected, onStart)
            } else {
                for (group in groups) {
                    val members = model.libraryEntries.filter { groups.resolve(it) == group }.distinctBy { it.id }
                    if (members.isNotEmpty()) {
                        SectionLabel(group.name)
                        CollectionHeroBanner(model, group, members, onStart)
                    }
                }
            }
        }

        if (entries.isEmpty()) {
            EmptyStateCard(
                icon = Icons.Default.Person,
                title = "没有匹配的角色",
                detail = "换个关键词试试，或清除当前筛选",
                action = {
                    FilledTonalButton(onClick = { search = ""; filter = "" }) { Text("清除筛选") }
                },
            )
            return@PageBody
        }

        for ((id, versions) in entries) {
            val preferred = versions.firstOrNull { it.key == highlighted }
                ?: versions.firstOrNull { it == model.currentCharacter }
                ?: versions.last()
            var key by rememberSaveable(id, highlighted) { mutableStateOf(preferred.key) }
            val entry = versions.firstOrNull { it.key == key } ?: preferred
            val active = model.currentCharacter == entry
            val opening = model.opening == entry.key
            val statusText = when {
                opening -> "启动中…"
                active -> "正在陪伴"
                else -> "已安装"
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = if (active) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)) else null,
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CharacterAvatar(
                            bitmap = model.characterAvatars[entry.key],
                            name = entry.name,
                            active = active,
                            size = 54.dp,
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = entry.name,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "版本 ${entry.version} / ${entry.id}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        StatusPill(
                            text = statusText,
                            containerColor = when {
                                active -> MaterialTheme.colorScheme.primaryContainer
                                opening -> MaterialTheme.colorScheme.tertiaryContainer
                                else -> MaterialTheme.colorScheme.surfaceContainerHighest
                            },
                            contentColor = when {
                                active -> MaterialTheme.colorScheme.onPrimaryContainer
                                opening -> MaterialTheme.colorScheme.onTertiaryContainer
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        UninstallButton(model, entry.key, entry.name, entry.version)
                    }

                    if (versions.size > 1) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("选择资源版本", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                for (version in versions) {
                                    FilterChip(
                                        selected = entry == version,
                                        onClick = { key = version.key },
                                        label = { Text(version.version) },
                                        enabled = enabled,
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = { onStart(entry) },
                            enabled = enabled,
                            modifier = Modifier.weight(1f),
                            shape = MaterialTheme.shapes.medium,
                        ) {
                            Text(if (active) "继续陪伴" else "启动角色")
                        }
                        FilledTonalButton(
                            onClick = { onInspect(entry, Page.Archive) },
                            enabled = enabled,
                            shape = MaterialTheme.shapes.medium,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text("档案")
                        }
                        FilledTonalButton(
                            onClick = { onInspect(entry, Page.Preferences) },
                            enabled = enabled,
                            shape = MaterialTheme.shapes.medium,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text("设置")
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CharacterAvatar(
    bitmap: ImageBitmap?,
    name: String,
    active: Boolean,
    size: androidx.compose.ui.unit.Dp,
    circular: Boolean = false,
) {
    Surface(
        modifier = Modifier.size(size),
        shape = if (circular) CircleShape else RoundedCornerShape(16.dp),
        color = if (active) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        else MaterialTheme.colorScheme.surfaceContainerHighest,
        border = if (active) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = name.take(1),
                    style = if (size < 40.dp) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                    color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun GroupAvatarMosaic(
    members: List<Pair<String, ImageBitmap?>>,
    size: androidx.compose.ui.unit.Dp,
) {
    val tiles = members.take(4)
    val corner = if (size < 42.dp) 10.dp else 16.dp
    Surface(
        modifier = Modifier.size(size),
        shape = RoundedCornerShape(corner),
        color = MaterialTheme.colorScheme.secondaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        if (tiles.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    PocketIcons.Chat,
                    contentDescription = "群聊",
                    modifier = Modifier.size(size * 0.46f),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        } else if (tiles.size <= 2) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                tiles.forEach { (name, bitmap) ->
                    MosaicTile(name, bitmap, Modifier.weight(1f).fillMaxHeight())
                }
            }
        } else {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                    MosaicTile(tiles[0].first, tiles[0].second, Modifier.weight(1f).fillMaxHeight())
                    MosaicTile(tiles[1].first, tiles[1].second, Modifier.weight(1f).fillMaxHeight())
                }
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                    MosaicTile(tiles[2].first, tiles[2].second, Modifier.weight(1f).fillMaxHeight())
                    if (tiles.size >= 4) {
                        MosaicTile(tiles[3].first, tiles[3].second, Modifier.weight(1f).fillMaxHeight())
                    } else {
                        Box(Modifier.weight(1f).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerHigh))
                    }
                }
            }
        }
    }
}

@Composable
private fun MosaicTile(name: String, bitmap: ImageBitmap?, modifier: Modifier) {
    if (bitmap != null) {
        Image(bitmap = bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
    } else {
        Box(modifier.background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
            Text(
                text = name.take(1),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

private enum class ConversationFilter(val label: String) { All("全部"), Direct("单聊"), Group("群聊") }

private data class ConversationRow(
    val id: String,
    val name: String,
    val preview: String,
    val draft: String,
    val time: Long,
    val active: Boolean,
    val character: CharacterEntry? = null,
    val group: String? = null,
    val members: List<Pair<String, ImageBitmap?>> = emptyList(),
)

internal fun formatImTimestamp(time: Long): String {
    if (time <= 0L) return ""
    val locale = java.util.Locale.getDefault()
    if (android.text.format.DateUtils.isToday(time)) {
        return java.text.SimpleDateFormat("HH:mm", locale).format(time)
    }
    if (android.text.format.DateUtils.isToday(time + android.text.format.DateUtils.DAY_IN_MILLIS)) {
        return "昨天"
    }
    return java.text.SimpleDateFormat("M/d", locale).format(time)
}

internal fun formatImDividerTime(time: Long): String {
    if (time <= 0L) return ""
    val locale = java.util.Locale.getDefault()
    val clock = java.text.SimpleDateFormat("HH:mm", locale).format(time)
    if (android.text.format.DateUtils.isToday(time)) return clock
    if (android.text.format.DateUtils.isToday(time + android.text.format.DateUtils.DAY_IN_MILLIS)) return "昨天 $clock"
    return java.text.SimpleDateFormat("M月d日 HH:mm", locale).format(time)
}

@Composable
private fun ConversationList(
    model: PocketViewModel, enabled: Boolean, onDirect: (CharacterEntry) -> Unit,
    onGroup: (String) -> Unit, onImport: () -> Unit, onConnectDevice: () -> Unit,
) {
    val entries = remember(model.libraryEntries, model.currentCharacter) {
        model.libraryEntries.groupBy { it.id }.values.map { versions ->
            versions.find { it == model.currentCharacter } ?: versions.last()
        }
    }
    val entriesById = remember(entries) { entries.associateBy { it.id } }
    val previews by produceState(emptyMap<String, Pair<String, Long>>(), entries, model.busy) {
        if (!model.busy) value = model.messagePreviews(entries)
    }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(ConversationFilter.All) }
    val sessions = model.groupChat.sessions
    val allRows = remember(entries, previews, sessions, model.currentCharacter, model.characterAvatars.size) {
        val direct = entries.map { entry ->
            val latest = previews[entry.id]
            ConversationRow(
                id = "role:" + entry.id,
                name = entry.name,
                preview = latest?.first ?: "开始对话",
                draft = model.draftPreview(entry.id),
                time = latest?.second ?: 0L,
                active = entry.id == model.currentCharacter?.id,
                character = entry,
            )
        }
        val groups = sessions.map { record ->
            val last = record.rows("lines").lastOrNull()
            val participants = record.rows("participants")
            val preview = if (last == null) participants.joinToString("、") { it.getString("name") }
            else last.optString("name") + "：" + last.optString("text")
            val memberVisuals = participants.map { p ->
                val pEntry = entriesById[p.optString("characterId")]
                p.getString("name") to pEntry?.let { model.characterAvatars[it.key] }
            }
            ConversationRow(
                id = "group:" + record.getString("id"),
                name = record.getString("topic"),
                preview = preview,
                draft = "",
                time = last?.optLong("time") ?: record.optLong("started"),
                active = record.optString("status") == "active",
                group = record.getString("id"),
                members = memberVisuals,
            )
        }
        (direct + groups).sortedWith(compareByDescending<ConversationRow> { it.group != null && it.active }.thenByDescending { it.time })
    }
    val hasGroups = sessions.isNotEmpty()
    val effectiveFilter = if (hasGroups) filter else ConversationFilter.All
    val trimmed = query.trim()
    val rows = remember(allRows, trimmed, effectiveFilter) {
        allRows.filter { row ->
            val kindMatch = when (effectiveFilter) {
                ConversationFilter.All -> true
                ConversationFilter.Direct -> row.character != null
                ConversationFilter.Group -> row.group != null
            }
            val textMatch = trimmed.isEmpty() ||
                row.name.contains(trimmed, ignoreCase = true) ||
                row.preview.contains(trimmed, ignoreCase = true) ||
                row.draft.contains(trimmed, ignoreCase = true)
            kindMatch && textMatch
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        if (entries.isEmpty()) {
            item(key = "import", contentType = "prompt") {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    EmptyStateCard(
                        icon = PocketIcons.Chat,
                        title = "还没有角色",
                        detail = "导入角色包，或连接其他设备同步已有角色",
                        action = {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Button(
                                    onClick = onImport,
                                    enabled = enabled,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp),
                                    shape = MaterialTheme.shapes.medium,
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("导入角色包")
                                }
                                OutlinedButton(
                                    onClick = onConnectDevice,
                                    enabled = enabled,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp),
                                    shape = MaterialTheme.shapes.medium,
                                ) {
                                    Icon(PocketIcons.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("连接设备同步角色")
                                }
                            }
                        },
                    )
                }
            }
        } else {
            item(key = "search", contentType = "search") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SearchField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = "搜索联系人或群聊…",
                    )
                    if (hasGroups) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ConversationFilter.entries.forEach { option ->
                                FilterChip(
                                    selected = effectiveFilter == option,
                                    onClick = { filter = option },
                                    label = { Text(option.label) },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (entries.isNotEmpty() && rows.isEmpty()) {
            item(key = "empty-filter", contentType = "empty") {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
                    EmptyStateCard(
                        icon = PocketIcons.Chat,
                        title = "没有找到匹配的会话",
                        detail = "换个关键词试试，或清除筛选查看全部聊天",
                        action = {
                            OutlinedButton(onClick = { query = ""; filter = ConversationFilter.All }) {
                                Text("清除筛选")
                            }
                        },
                    )
                }
            }
        }

        items(rows, key = { it.id }, contentType = { if (it.character != null) "direct" else "group" }) { row ->
            val entry = row.character
            val rowEnabled = enabled && (entry != null || !model.groupChat.generating)
            Column(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = rowEnabled) {
                            if (entry != null) onDirect(entry) else onGroup(checkNotNull(row.group))
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box {
                        if (entry != null) {
                            CharacterAvatar(
                                bitmap = model.characterAvatars[entry.key],
                                name = entry.name,
                                active = false,
                                size = 52.dp,
                                circular = true,
                            )
                        } else {
                            GroupAvatarMosaic(row.members, 52.dp)
                        }
                        if (row.active) {
                            Box(
                                Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                                    .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape),
                            )
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = row.name,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (row.group != null) {
                                StatusPill(
                                    text = if (row.active) "进行中" else "群聊",
                                    containerColor = if (row.active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                                    contentColor = if (row.active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else if (row.active) {
                                StatusPill(
                                    text = "陪伴中",
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                            if (row.time > 0L) {
                                Text(
                                    text = formatImTimestamp(row.time),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (row.draft.isNotEmpty()) {
                                Text(
                                    text = "[草稿]",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            Text(
                                text = row.draft.ifEmpty { row.preview },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                HorizontalDivider(
                    modifier = Modifier.padding(start = 82.dp, end = 16.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.38f),
                )
            }
        }
    }
}

@Composable
private fun ImportPrompt(
    enabled: Boolean,
    choosePackage: () -> Unit,
    onConnectDevice: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Box(
            modifier = Modifier.size(128.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(128.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                accent.copy(alpha = 0.22f),
                                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.08f),
                                Color.Transparent,
                            ),
                        ),
                    ),
            )
            Image(
                painter = painterResource(R.drawable.desket_icon),
                contentDescription = null,
                modifier = Modifier
                    .size(84.dp)
                    .clip(RoundedCornerShape(22.dp)),
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "欢迎来到",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Image(
                painter = painterResource(R.drawable.desket_pocket_wordmark),
                contentDescription = "Desket Pocket",
                modifier = Modifier.height(26.dp),
                contentScale = ContentScale.Fit,
            )
            Text(
                text = "导入角色包，或连接其他设备同步已有角色，随时在手机上聊天、互动与换装",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = immersiveCardContainerColor(),
            border = immersiveCardBorder(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OnboardingStepRow("1", "导入或同步角色包", "支持从本地选取角色包，或连接其他设备自动补齐")
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                OnboardingStepRow("2", "启动角色开始陪伴", "轻触立绘互动、换装试穿，离线也能使用包内本地台词")
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                OnboardingStepRow("3", "按需接入模型与同步", "配置 AI 聊天服务解锁逐字回复、主动关心与长期记忆")
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = choosePackage,
                enabled = enabled,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .guideTarget("home-primary"),
                shape = MaterialTheme.shapes.medium,
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("导入角色包")
            }
            OutlinedButton(
                onClick = onConnectDevice,
                enabled = enabled,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = MaterialTheme.shapes.medium,
            ) {
                Icon(PocketIcons.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("连接设备同步角色")
            }
        }
    }
}

@Composable
private fun OnboardingStepRow(step: String, title: String, detail: String) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Text(step, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimary)
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LibraryPrompt(onBrowse: () -> Unit) {
    EmptyStateCard(
        icon = Icons.Default.Favorite,
        title = "选择一位伙伴",
        detail = "从角色库选择伙伴，继续上次的陪伴与对话",
        action = {
            Button(
                onClick = onBrowse,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.guideTarget("home-primary"),
            ) {
                Text("打开角色库")
            }
        },
    )
}

@Composable
internal fun PageBody(
    bottomPadding: androidx.compose.ui.unit.Dp = 24.dp,
    scroll: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        content = content,
    )
}

@Composable
internal fun Section(
    title: String,
    detail: String = "",
    badge: String = "",
    tip: String? = null,
    tipRich: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (tip.isNullOrBlank()) {
                        Text(title, style = MaterialTheme.typography.titleMedium)
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f, fill = false))
                            InfoTip(title = title, detail = tip, rich = tipRich)
                        }
                    }
                    if (detail.isNotBlank()) {
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (badge.isNotBlank()) {
                    StatusPill(badge)
                }
            }
            content()
        }
    }
}

@Composable
internal fun Action(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
    ) { Text(label) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WardrobePage(model: PocketViewModel, pocket: PocketState) {
    val wardrobe = pocket.details.optJSONObject("wardrobe")
    LaunchedEffect(wardrobe == null, model.busy) {
        if (wardrobe == null && !model.busy && model.error == null) model.command("wardrobe.open")
    }
    if (wardrobe == null) return
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(pressed) {
        if (pressed) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    val preview = wardrobe.getJSONObject("preview")
    val badgeBg by animateColorAsState(
        targetValue = if (pressed) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer,
        animationSpec = tween(PocketMotion.Short4, easing = PocketMotion.Emphasized),
        label = "wardrobe-badge-bg",
    )
    val badgeContent by animateColorAsState(
        targetValue = if (pressed) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSecondaryContainer,
        animationSpec = tween(PocketMotion.Short4, easing = PocketMotion.Emphasized),
        label = "wardrobe-badge-fg",
    )

    val stage: @Composable (Modifier) -> Unit = { modifier ->
        Surface(
            modifier = modifier,
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.16f),
                                MaterialTheme.colorScheme.surfaceContainerLow,
                            )
                        )
                    )
            ) {
                val comparison = wardrobe.optJSONObject("comparison")
                if (pressed && comparison == null) LiveCharacter(model, Modifier.fillMaxSize().padding(10.dp))
                else OutfitPreview(model, if (pressed) comparison ?: preview else preview, false, Modifier.fillMaxSize().padding(10.dp))

                StatusPill(
                    text = if (pressed) "当前搭配" else "试穿预览",
                    containerColor = badgeBg,
                    contentColor = badgeContent,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp),
                )
            }
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        if (maxWidth > maxHeight) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                stage(Modifier.weight(.42f).fillMaxHeight())
                WardrobeChoices(model, wardrobe, source, Modifier.weight(.58f).fillMaxHeight())
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                stage(Modifier.weight(.42f).fillMaxWidth())
                WardrobeChoices(model, wardrobe, source, Modifier.weight(.58f).fillMaxWidth())
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PowerSettingsPage(model: PocketViewModel) {
    val settings = model.motionSettings
    val current = model.motionMode
    val mode = settings.mode
    PageBody {
        Section(
            title = "省电与流畅度",
            detail = "当前生效：${current.title}",
            tip = "即时生效，适用于本机所有角色。${mode.title}：交互目标 ${mode.gestureFps} 帧/秒，动作 ${mode.actionFps} 帧/秒，待机呼吸 ${mode.breathingFps} 帧/秒；悬浮陪伴闲置 ${mode.idleMs / 1000} 秒后进入深度待机（保留眨眼、眼神和角色包动画），自动同步约每 ${mode.syncMinutes} 分钟核对一次，触摸角色即可恢复",
            tipRich = true,
        ) {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                MotionMode.entries.forEachIndexed { index, option ->
                    SegmentedButton(
                        selected = settings.mode == option,
                        onClick = { model.saveMotion(settings.copy(mode = option)) },
                        shape = SegmentedButtonDefaults.itemShape(index, MotionMode.entries.size),
                        icon = {},
                    ) { Text(option.title, style = MaterialTheme.typography.labelLarge) }
                }
            }
            Text(
                "交互 ${mode.gestureFps} 帧/秒，闲置 ${mode.idleMs / 1000} 秒进入深度待机",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SectionLabel("自动调整")
        GroupedSurface {
            SwitchRow("跟随系统省电", "系统省电时优先使用省电档", settings.followSaver,
                onCheckedChange = { model.saveMotion(settings.copy(followSaver = it)) })
            GroupedDivider()
            SwitchRow(
                title = "充电时提升流畅度",
                subtitle = "充电时自动切到流畅优先",
                checked = settings.boostCharging,
                tip = "充电时自动切换到流畅优先，拔电后恢复为上方所选档位",
                onCheckedChange = { model.saveMotion(settings.copy(boostCharging = it)) },
            )
        }
    }
}

@Composable
private fun WardrobeChoices(
    model: PocketViewModel,
    wardrobe: JSONObject,
    source: MutableInteractionSource,
    modifier: Modifier,
) {
    val enabled = model.foreground && !model.busy
    val tab = wardrobe.getString("tab")
    val tabs = listOf("outfit" to "衣服", "headwear" to "配件", "pose" to "姿态", "expression" to "表情")
    val dirty = wardrobe.optJSONObject("draft")?.optBoolean("dirty") == true

    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            tabs.forEachIndexed { index, (id, title) ->
                SegmentedButton(
                    selected = tab == id,
                    onClick = { model.command("wardrobe.tab", json("tab" to id)) },
                    enabled = enabled,
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = tabs.size),
                    icon = {},
                ) {
                    Text(title, maxLines = 1, style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        val sections = remember(wardrobe) { wardrobe.rows("cards").groupBy { it.getString("section") } }
        AnimatedContent(
            targetState = tab to sections,
            modifier = Modifier.weight(1f),
            contentKey = { it.first },
            transitionSpec = {
                val from = tabs.indexOfFirst { it.first == initialState.first }
                val to = tabs.indexOfFirst { it.first == targetState.first }
                PocketMotion.tabSwitch(to.compareTo(from))
            },
            label = "wardrobe-tab",
        ) { (_, tabSections) ->
            LazyVerticalGrid(
                columns = GridCells.Adaptive(96.dp),
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 4.dp),
            ) {
                tabSections.forEach { (section, cards) ->
                    if (tabSections.size > 1) {
                        item(key = "heading:$section", span = { GridItemSpan(maxLineSpan) }) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(section, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
                            }
                        }
                    }
                    items(cards, key = { it.getString("id") }) { card ->
                        WardrobeCard(model, card, enabled)
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = {},
                interactionSource = source,
                enabled = enabled,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 46.dp),
            ) {
                Text("按住对比")
            }
            Button(
                onClick = { model.command("wardrobe.confirm") },
                enabled = enabled && dirty,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .weight(1.25f)
                    .heightIn(min = 46.dp),
            ) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("应用搭配")
            }
        }
    }
}

@Composable
private fun WardrobeCard(model: PocketViewModel, card: JSONObject, enabled: Boolean) {
    val selected = card.optBoolean("selected")
    val applied = card.optBoolean("applied")
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().height(144.dp),
        selected = selected,
        enabled = enabled && card.optBoolean("enabled"),
        onClick = { model.command("wardrobe.select", json("id" to card.getString("id"))) },
        shape = MaterialTheme.shapes.medium,
        color = if (selected) colors.primaryContainer.copy(alpha = 0.85f) else colors.surfaceContainerLow,
        border = when {
            selected -> BorderStroke(2.dp, colors.primary)
            applied -> BorderStroke(1.dp, colors.outlineVariant)
            else -> null
        },
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val thumbnail = card.optJSONObject("thumbnail")
                if (thumbnail != null) OutfitPreview(model, thumbnail, true, Modifier.fillMaxSize())
                else Text("不可用", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
            Text(card.getString("label"), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.height(24.dp), contentAlignment = Alignment.Center) {
                if (selected || applied) {
                    StatusPill(
                        text = if (applied) "当前" else "待应用",
                        containerColor = if (applied) colors.surfaceContainerHighest else colors.primary,
                        contentColor = if (applied) colors.onSurfaceVariant else colors.onPrimary,
                    )
                }
            }
        }
    }
}

@Composable
private fun OutfitPreview(model: PocketViewModel, description: JSONObject, thumbnail: Boolean, modifier: Modifier) {
    val scene = remember(description) { decodeScene(description) }
    val images by produceState(emptyMap<String, ImageBitmap>(), model.currentCharacter, scene, thumbnail) {
        value = model.previewTextures(scene, thumbnail)
    }
    AndroidView(factory = { CharacterView(it) }, modifier = modifier, update = { it.preview(scene, images) })
}
