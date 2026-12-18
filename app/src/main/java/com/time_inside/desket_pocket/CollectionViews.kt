package com.time_inside.desket_pocket

import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal data class CollectionDetailsData(
    val nodes: List<JSONObject>, val edges: List<JSONObject>, val theme: JSONObject?, val scenes: List<JSONObject>,
)

internal fun buildCollectionDetails(packages: CharacterPackages, group: CollectionEntry, members: List<CharacterEntry>): CollectionDetailsData {
    val graph = packages.catalog.read(group)
    val nodes = graph.rows("nodes").toMutableList()
    val edges = graph.rows("edges").toMutableList()
    val profiles = members.associateWith { packages.roleText(it).getJSONObject("profile") }
    for (member in members) if (nodes.none { it.optString("characterId") == member.id }) {
        nodes.add(json("id" to "role:" + member.id, "characterId" to member.id, "name" to member.name))
    }
    for (node in nodes) {
        val member = members.find { it.id == node.optString("characterId") } ?: continue
        val entity = profiles.getValue(member).optJSONObject("identity")?.optString("entityId").orEmpty()
        if (entity.isNotBlank()) node.put("entityId", entity)
        if (node.optString("name") == member.id) node.put("name", member.name)
    }
    for (member in members) {
        val self = nodes.first { it.optString("characterId") == member.id }
        val profile = profiles.getValue(member)
        for (row in profile.rows("relationships")) {
            if (!group.spoilers && (row.optBoolean("spoiler") || row.optString("tier") == "story")) continue
            if (row.optJSONArray("conditions")?.length()?.let { it > 0 } == true) continue
            val peer = nodes.singleOrNull { node -> listOf("characterId", "entityId").any { key ->
                row.optString(key).isNotEmpty() && row.optString(key) == node.optString(key)
            } } ?: continue
            if (peer === self) continue
            edges.add(json("source" to self.getString("id"), "target" to peer.getString("id"),
                "label" to row.optString("relation", row.optString("role", "关联")), "text" to row.optString("attitude", row.optString("summary"))))
        }
    }
    return CollectionDetailsData(nodes, edges, packages.catalog.resource(group, "theme"),
        packages.catalog.resource(group, "scenes")?.rows("scenes").orEmpty())
}

@Composable
private fun details(model: PocketViewModel, group: CollectionEntry, members: List<CharacterEntry>): CollectionDetailsData? {
    val result by produceState<CollectionDetailsData?>(null, group, members) {
        value = null
        try { value = model.collectionDetails(group, members) }
        catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            model.overlayError("集合资料读取失败：" + group.name)
        }
    }
    return result
}

@Composable
private fun CollectionImage(model: PocketViewModel, group: CollectionEntry, path: String, modifier: Modifier) {
    val bitmap by produceState<ImageBitmap?>(null, group.key, path) {
        value = null
        value = model.collectionImage(group, path)
    }
    bitmap?.let { Image(it, null, modifier, contentScale = ContentScale.Crop) }
}

private fun JSONObject?.tint(key: String, default: Color): Color {
    val hex = this?.optJSONObject("tokens")?.optString(key).orEmpty()
    return if (Regex("#[0-9a-fA-F]{6}").matches(hex)) Color(android.graphics.Color.parseColor(hex)) else default
}

@Composable
internal fun CollectionDetails(model: PocketViewModel, group: CollectionEntry, onStart: (CharacterEntry) -> Unit) {
    val members = model.libraryEntries.filter { model.collections.resolve(it) == group }.distinctBy { it.id }
    val data = details(model, group, members) ?: return
    val theme = data.theme
    val art = theme?.optJSONObject("scene")?.optString("background")
    val file = art?.let { theme.optJSONObject("assets")?.optJSONObject(it)?.optString("file") }
    val colors = MaterialTheme.colorScheme
    MaterialTheme(colorScheme = colors.copy(primary = theme.tint("accent", colors.primary),
        surfaceContainerLow = theme.tint("background", colors.surfaceContainerLow), onSurface = theme.tint("foreground", colors.onSurface))) {
        Section(group.name, group.description, "v" + group.version) {
            if (!file.isNullOrEmpty()) {
                val order = theme.optJSONObject("scene")?.optJSONArray("layerOrder").strings()
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                    CollectionImage(model, group, "payload/" + file.removePrefix("payload/"), Modifier.matchParentSize())
                    for (member in members.sortedBy { order.indexOf(it.id) }.take(12)) {
                        val layer by produceState<ImageBitmap?>(null, member, group.key) {
                            value = null
                            value = model.collectionLayer(member, group)
                        }
                        layer?.let { Image(it, member.name, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
                    }
                }
            }
            Text("已安装 " + members.size + " 位角色 · " + data.edges.size + " 条关系 · " + data.scenes.size + " 个场景")
            val installed = members.map { it.id }.toSet()
            val missing = group.members.filterNot(installed::contains)
            if (missing.isNotEmpty()) Text("待安装：" + missing.joinToString("、"), style = MaterialTheme.typography.bodySmall)
            if (data.nodes.isEmpty()) return@Section
            var focus by remember(data) { mutableStateOf(data.nodes.first()) }
            val center = focus.getString("id")
            val nearby = data.edges.filter { it.optString("source") == center || it.optString("target") == center }
            val peers = nearby.mapNotNull { edge ->
                val other = if (edge.getString("source") == center) edge.getString("target") else edge.getString("source")
                data.nodes.find { it.getString("id") == other }
            }.distinctBy { it.getString("id") }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (node in data.nodes) FilterChip(node === focus, { focus = node }, { Text(node.optString("name")) })
            }
            if (peers.isNotEmpty()) RelationshipPreview(focus.optString("name"), peers.take(14), -1) { focus = peers[it] }
            for (edge in nearby) {
                fun name(key: String) = data.nodes.find { it.optString("id") == edge.optString(key) }?.optString("name").orEmpty()
                Text(name("source") + " → " + name("target") + " · " + edge.optString("label"))
                if (edge.optString("text").isNotEmpty()) Text(edge.getString("text"), style = MaterialTheme.typography.bodySmall)
            }
            members.find { it.id == focus.optString("characterId") }?.let { role ->
                FilledTonalButton(onClick = { onStart(role) }, enabled = !model.busy) { Text("陪伴 · " + role.name) }
            }
        }
    }
}

@Composable
internal fun CollectionBackdrop(model: PocketViewModel) {
    val group = model.currentCharacter?.let { model.collections.resolve(it) } ?: return
    val data = details(model, group, emptyList()) ?: return
    val scene = data.scenes.find { it.optString("id") == model.selectedScene(group.id) } ?: return
    val path = scene.getJSONObject("scenery").getString("background")
    CollectionImage(model, group, path, Modifier.fillMaxSize())
}

@Composable
internal fun CollectionScenePicker(model: PocketViewModel) {
    val group = model.currentCharacter?.let { model.collections.resolve(it) } ?: return
    val data = details(model, group, emptyList()) ?: return
    if (data.scenes.isEmpty()) return
    var selected by remember(group) { mutableStateOf(model.selectedScene(group.id)) }
    Section("情景背景", group.name) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (scene in listOf(json("id" to "", "name" to "默认")) + data.scenes) {
                val id = scene.getString("id")
                FilterChip(selected == id, { selected = id; model.selectScene(group.id, id) }, { Text(scene.optString("name", id)) })
            }
        }
    }
}
