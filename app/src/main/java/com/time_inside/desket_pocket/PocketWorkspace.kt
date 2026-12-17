package com.time_inside.desket_pocket

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

internal fun JSONObject.rows(name: String): List<JSONObject> = optJSONArray(name)?.let { rows ->
    (0 until rows.length()).mapNotNull(rows::optJSONObject)
}.orEmpty()

internal fun JSONArray?.strings(): List<String> = this?.let { rows -> (0 until rows.length()).map { rows.optString(it) } }.orEmpty()

private enum class Page(val title: String) {
    Home("我的空间"), Characters("角色库"), Companion("陪伴"), Relations("人物关系网"), Resources("资源包"), Settings("设置"),
    Archive("角色档案"), Chat("对话记录"), Sessions("会话管理"), Wardrobe("衣柜"), Memory("记忆总结"),
    Events("重要事件"), Worldbook("个人世界书"), Model("链接"), Preferences("角色设置"), Extras("更多"),
}

private val destinations = mapOf(Page.Home to Icons.Default.Home, Page.Characters to Icons.Default.Person,
    Page.Companion to Icons.Default.Favorite, Page.Extras to Icons.Default.MoreVert)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PocketWorkspace(model: PocketViewModel) {
    var page by rememberSaveable { mutableStateOf(Page.Home) }
    var trail by rememberSaveable { mutableStateOf(emptyArray<String>()) }
    var starting by rememberSaveable { mutableStateOf<String?>(null) }
    var inspectTarget by rememberSaveable { mutableStateOf<Page?>(null) }
    var highlighted by rememberSaveable { mutableStateOf("") }
    var discard by rememberSaveable { mutableStateOf(false) }
    val messages = remember { SnackbarHostState() }
    val enabled = model.foreground && !model.busy
    val pocket = model.state
    val profile = model.inspected ?: pocket
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(model::preview) }
    val choosePackage = { picker.launch(arrayOf("*/*")) }

    fun open(target: Page) {
        if (page == target) return
        if (target == Page.Wardrobe && !model.command("wardrobe.open")) return
        trail += page.name
        page = target
    }
    fun root(target: Page) {
        model.clearInspection()
        trail = emptyArray()
        page = target
    }
    fun leave() {
        if (page == Page.Wardrobe && !model.command("wardrobe.close")) return
        page = trail.lastOrNull()?.let(Page::valueOf) ?: Page.Home
        trail = trail.dropLast(1).toTypedArray()
        if (page in destinations) model.clearInspection()
    }
    fun back() {
        if (page == Page.Wardrobe && pocket?.details?.optJSONObject("wardrobe")?.optJSONObject("draft")?.optBoolean("dirty") == true) {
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
    val topLevel = page in destinations
    val stage = page == Page.Companion && pocket != null
    Scaffold(snackbarHost = { SnackbarHost(messages) }, topBar = {
        if (!stage) TopAppBar(title = { Text(page.title) }, navigationIcon = {
            if (trail.isNotEmpty() || !topLevel) IconButton(onClick = ::back) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
            } else if (page == Page.Home) Image(painterResource(R.drawable.desket_icon), null,
                Modifier.padding(start = 12.dp, end = 8.dp).size(32.dp))
        })
    }, bottomBar = {
        if (topLevel && !stage) NavigationBar {
            destinations.forEach { (target, icon) ->
                NavigationBarItem(selected = target == page, onClick = { root(target) },
                    enabled = starting == null && inspectTarget == null,
                    icon = { Icon(icon, null) }, label = { Text(target.title) })
            }
        }
    }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            when (page) {
                Page.Home -> PageBody {
                    when {
                        pocket != null -> Section(pocket.name, if (pocket.sleeping) "休息中" else "正在陪伴") {
                            Button(onClick = { open(Page.Companion) }) { Text("继续陪伴") }
                            Action("打开对话", enabled) { open(Page.Chat) }
                        }
                        model.libraryEntries.isNotEmpty() -> LibraryPrompt { open(Page.Characters) }
                        !model.busy -> ImportPrompt(enabled, choosePackage)
                    }
                    Destination("角色库", "已安装 ${model.libraryEntries.distinctBy { it.id }.size} 个角色") { open(Page.Characters) }
                    Destination("资源包", "导入与管理 .petpkg") { open(Page.Resources) }
                    Destination("设置", "链接与模型配置") { open(Page.Settings) }
                }
                Page.Characters -> CharacterList(model, highlighted, choosePackage, onStart = { entry ->
                    if (model.currentCharacter == entry) root(Page.Companion)
                    else if (model.selectCharacter(entry.key)) starting = entry.key
                }, onInspect = { entry, target ->
                    if (model.currentCharacter == entry) open(target)
                    else if (model.inspectCharacter(entry.key)) inspectTarget = target
                })
                Page.Resources -> PageBody {
                    Button(onClick = choosePackage, enabled = enabled) { Text("导入资源包") }
                    for (entry in model.libraryEntries) Destination(entry.name, "角色包 · ${entry.version}") { showCharacter(entry) }
                }
                Page.Settings -> PageBody {
                    MeterSwitch(model)
                    Destination("链接", "模型服务和用途配置") { open(Page.Model) }
                }
                Page.Extras -> PageBody {
                    Destination("人物关系网") { open(Page.Relations) }
                    Destination("资源包") { open(Page.Resources) }
                    Destination("设置") { open(Page.Settings) }
                }
                Page.Model -> ModelPage(model)
                Page.Archive -> profile?.let { ArchivePage(model, it, { open(Page.Preferences) }, { open(Page.Relations) }) }
                Page.Preferences -> profile?.let { PreferencesPage(model, it) }
                Page.Relations -> profile?.let { RelationsPage(it) }
                Page.Companion -> if (pocket != null) CompanionScene(model, pocket, ::back,
                    chat = { open(Page.Chat) }, wardrobe = { open(Page.Wardrobe) }) {
                    Destination("对话记录") { open(Page.Chat) }
                    Destination("衣柜", enabled = enabled) { open(Page.Wardrobe) }
                    Destination("角色档案") { open(Page.Archive) }
                    Destination("角色设置") { open(Page.Preferences) }
                    Destination("记忆总结") { open(Page.Memory) }
                    Destination("重要事件") { open(Page.Events) }
                    Destination("个人世界书") { open(Page.Worldbook) }
                    Destination("保存并停止", enabled = enabled) { model.command("character.stop") }
                }
                Page.Chat -> pocket?.let { ChatPage(model, it) { open(Page.Sessions) } }
                Page.Sessions -> pocket?.let { SessionsPage(model, it, ::leave) }
                Page.Wardrobe -> pocket?.let { WardrobePage(model, it) }
                Page.Memory -> pocket?.let { MemoryPage(model, it) }
                Page.Events -> pocket?.let { EventsPage(model, it) }
                Page.Worldbook -> pocket?.let { WorldbookPage(model, it) }
            }
            if (profile == null && !model.busy && page !in setOf(Page.Home, Page.Characters, Page.Extras, Page.Model, Page.Settings, Page.Resources)) {
                PageBody { LibraryPrompt { root(Page.Characters) } }
            }
            if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
    model.packagePreview?.let { preview ->
        AlertDialog(onDismissRequest = { model.command("package.cancel") }, title = { Text(preview.entry.name) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("角色包 · ${preview.entry.version}\n发布者 ${preview.publisher}\n${preview.files} 个文件 · 摘要完整")
                Text(if (preview.signed) "本地来源 · 发布者签名待核验" else "本地来源 · 未签名")
                model.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = { TextButton(onClick = { model.command("package.install") }, enabled = enabled) { Text("确认安装") } },
            dismissButton = { TextButton(onClick = { model.command("package.cancel") }, enabled = enabled) { Text("取消") } })
    }
    model.installed?.let { entry ->
        AlertDialog(onDismissRequest = model::dismissInstallation, title = { Text("安装完成") },
            text = { Text("${entry.name} · ${entry.version} 已加入角色库。") },
            confirmButton = { TextButton(onClick = { model.dismissInstallation(); showCharacter(entry) }) { Text("查看角色") } },
            dismissButton = { TextButton(onClick = model::dismissInstallation) { Text("完成") } })
    }
    if (model.packagePreview == null) model.error?.let { error ->
        AlertDialog(onDismissRequest = model::dismissError, title = { Text("操作失败") },
            text = { Text(error, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = model::dismissError) { Text("知道了") } })
    }
    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text("放弃当前搭配？") },
        text = { Text("离开衣柜将放弃尚未应用的调整。") }, confirmButton = {
            TextButton(onClick = { discard = false; leave() }, enabled = enabled) { Text("放弃调整") }
        }, dismissButton = { TextButton(onClick = { discard = false }) { Text("继续调整") } })
}

@Composable
private fun CharacterList(model: PocketViewModel, highlighted: String, choosePackage: () -> Unit,
                          onStart: (CharacterEntry) -> Unit, onInspect: (CharacterEntry, Page) -> Unit) {
    val enabled = model.foreground && !model.busy
    var search by rememberSaveable(highlighted) { mutableStateOf("") }
    val entries = model.libraryEntries.filter { it.name.contains(search.trim(), true) || it.id.contains(search.trim(), true) }
        .sortedByDescending { it.key == highlighted }.groupBy { it.id }
    PageBody {
        if (model.libraryEntries.isEmpty()) {
            if (!model.busy) ImportPrompt(enabled, choosePackage)
            return@PageBody
        }
        EditorField("搜索角色名称或 ID", search, { search = it }, 100)
        if (entries.isEmpty()) Action("清除筛选") { search = "" }
        for ((id, versions) in entries) {
            val preferred = versions.firstOrNull { it.key == highlighted } ?: versions.firstOrNull { it == model.currentCharacter } ?: versions.last()
            var key by rememberSaveable(id, highlighted) { mutableStateOf(preferred.key) }
            val entry = versions.firstOrNull { it.key == key } ?: preferred
            val active = model.currentCharacter == entry
            val status = when {
                model.opening == entry.key -> "启动中…"
                active -> "正在陪伴"
                else -> "已安装"
            }
            Section(entry.name, "$status · ${entry.version}") {
                if (versions.size > 1) {
                    Text("资源版本", style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (version in versions) FilterChip(entry == version, { key = version.key }, { Text(version.version) }, enabled = enabled)
                    }
                }
                Button(onClick = { onStart(entry) }, enabled = enabled) { Text(if (active) "继续陪伴" else "启动角色") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { onInspect(entry, Page.Preferences) }, enabled = enabled) { Text("角色设置") }
                    TextButton(onClick = { onInspect(entry, Page.Archive) }, enabled = enabled) { Text("角色档案") }
                }
            }
        }
        Action("导入资源包", enabled, choosePackage)
    }
}

@Composable
private fun ImportPrompt(enabled: Boolean, choosePackage: () -> Unit) {
    Section("添加第一个角色", "选择 .petpkg 角色包，预览并确认安装后，从角色库启动。") {
        Button(onClick = choosePackage, enabled = enabled) { Text("选择资源包") }
    }
}

@Composable
private fun LibraryPrompt(onBrowse: () -> Unit) {
    Section("从角色库启动", "选择角色，按需调整角色设置，然后开始陪伴。") {
        Button(onClick = onBrowse) { Text("浏览角色库") }
    }
}

@Composable
private fun Destination(title: String, detail: String = "", enabled: Boolean = true, open: () -> Unit) {
    ListItem(headlineContent = { Text(title) }, supportingContent = if (detail.isBlank()) null else ({ Text(detail) }),
        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
        modifier = Modifier.clickable(enabled = enabled, onClick = open))
}

@Composable
internal fun PageBody(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
internal fun Section(title: String, detail: String = "", content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

@Composable
internal fun Action(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled) { Text(label) }
}

@Composable
private fun WardrobePage(model: PocketViewModel, pocket: PocketState) {
    val wardrobe = pocket.details.optJSONObject("wardrobe")
    LaunchedEffect(wardrobe == null, model.busy) {
        if (wardrobe == null && !model.busy && model.error == null) model.command("wardrobe.open")
    }
    if (wardrobe == null) return
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val preview = wardrobe.getJSONObject("preview")
    val stage: @Composable (Modifier) -> Unit = { modifier ->
        Surface(modifier, shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Box {
                if (pressed) LiveCharacter(model, Modifier.fillMaxSize())
                else OutfitPreview(model, preview, false, Modifier.fillMaxSize())
                Text(if (pressed) "当前搭配" else "试穿预览", Modifier.padding(12.dp), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (maxWidth > maxHeight) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            stage(Modifier.weight(.4f).fillMaxHeight())
            WardrobeChoices(model, wardrobe, source, Modifier.weight(.6f).fillMaxHeight())
        } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            stage(Modifier.weight(.42f).fillMaxWidth())
            WardrobeChoices(model, wardrobe, source, Modifier.weight(.58f).fillMaxWidth())
        }
    }
}

@Composable
private fun WardrobeChoices(model: PocketViewModel, wardrobe: JSONObject, source: MutableInteractionSource, modifier: Modifier) {
    val enabled = model.foreground && !model.busy
    val tab = wardrobe.getString("tab")
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((id, title) in listOf("outfit" to "衣服", "headwear" to "配件", "pose" to "姿态", "expression" to "表情")) {
                FilterChip(selected = tab == id, onClick = { model.command("wardrobe.tab", json("tab" to id)) },
                    enabled = enabled, label = { Text(title) })
            }
        }
        val cards = wardrobe.rows("cards")
        androidx.compose.runtime.key(tab) {
            LazyVerticalGrid(columns = GridCells.Adaptive(92.dp), modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(cards, key = { it.getString("id") }) { card ->
                    val selected = card.optBoolean("selected")
                    val available = card.optBoolean("enabled")
                    Surface(selected = selected, enabled = enabled && available,
                        onClick = { model.command("wardrobe.select", json("id" to card.getString("id"))) },
                        shape = MaterialTheme.shapes.medium,
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
                        Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            val thumbnail = card.optJSONObject("thumbnail")
                            if (thumbnail != null) OutfitPreview(model, thumbnail, true, Modifier.fillMaxWidth().height(76.dp))
                            else Box(Modifier.height(76.dp), contentAlignment = Alignment.Center) {
                                Text("不可用", style = MaterialTheme.typography.labelSmall)
                            }
                            Text(card.getString("label"), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
                            if (selected || card.optBoolean("applied")) Text(if (card.optBoolean("applied")) "已应用" else "已选择",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {}, interactionSource = source, enabled = enabled, modifier = Modifier.weight(1f)) { Text("按住对比") }
            Button(onClick = { model.command("wardrobe.confirm") }, modifier = Modifier.weight(1f),
                enabled = enabled && wardrobe.optJSONObject("draft")?.optBoolean("dirty") == true) { Text("应用搭配") }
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
