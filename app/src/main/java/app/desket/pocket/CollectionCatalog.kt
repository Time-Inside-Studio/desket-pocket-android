package app.desket.pocket

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal fun List<CollectionEntry>.resolve(entry: CharacterEntry): CollectionEntry? = singleOrNull {
    it.active && if (entry.collectionId.isNotEmpty()) it.id == entry.collectionId else entry.id in it.members
}

internal class CollectionCatalog(private val root: File, private val publisherSource: PublisherSource = PublisherSource()) {
    private fun options(id: String) = File(root, ".group-" + id.toByteArray().sha256())

    fun configure(group: CollectionEntry, params: JSONObject) {
        val value = json("key" to group.key, "enabled" to params.optBoolean("enabled", group.enabled),
            "spoilers" to params.optBoolean("spoilers", group.spoilers))
        val target = options(group.id)
        val temp = File.createTempFile(".group", null, root)
        try {
            temp.writeText(value.toString(), Charsets.UTF_8)
            java.nio.file.Files.move(temp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally { temp.delete() }
    }

    fun active(entries: List<CollectionEntry>) = entries.groupBy { it.id }.flatMap { (id, versions) ->
        val prefs = options(id).takeIf { it.exists() }?.let { JSONObject(it.readText(Charsets.UTF_8)) } ?: JSONObject()
        val selected = versions.find { it.key == prefs.optString("key") } ?: versions.maxWith(compareBy<CollectionEntry> {
            it.version.replace(Regex("[0-9]+")) { number -> number.value.padStart(12, '0') }
        }.thenBy { it.key })
        versions.map { it.copy(active = it == selected, enabled = prefs.optBoolean("enabled", true), spoilers = prefs.optBoolean("spoilers")) }
    }

    private fun document(folder: File, path: String): JSONObject {
        require(path.startsWith("payload/"))
        val file = File(folder, relativePath(path))
        require(file.length() in 1..16L * 1024 * 1024) { "集合资料大小无效" }
        return JSONObject(file.readText(Charsets.UTF_8))
    }

    fun content(group: CollectionEntry): JSONObject {
        val folder = File(root, group.key)
        publisherSource.checkInstalled(folder)
        val outer = JSONObject(File(folder, "manifest.json").readText(Charsets.UTF_8))
        return document(folder, outer.getString("contentManifest"))
    }

    fun resource(group: CollectionEntry, kind: String): JSONObject? {
        return resource(group, content(group), kind)
    }

    private fun resource(group: CollectionEntry, manifest: JSONObject, kind: String): JSONObject? {
        val path = manifest.getJSONObject("entrypoints").optString(kind)
        return if (path.isEmpty()) null else document(File(root, group.key), path).also {
            require(it.getString("collectionId") == group.id) { "集合资料归属不符" }
        }
    }

    fun validate(folder: File, content: JSONObject) {
        val paths = content.getJSONObject("entrypoints")
        for (kind in paths.keys()) {
            if (kind == "archive") continue
            val data = document(folder, paths.getString(kind))
            require(data.getString("collectionId") == content.getString("collectionId")) { "集合资料归属不符" }
            when (kind) {
                "worldbook" -> {
                    val entries = data.rows("entries")
                    require(entries.size <= 200 && entries.map { it.getString("id") }.distinct().size == entries.size)
                    require(entries.all { it.getString("title").isNotBlank() && it.getString("content").isNotBlank() })
                }
                "scenes" -> {
                    val scenes = data.rows("scenes")
                    require(scenes.size in 1..128 && scenes.distinctBy { it.getString("id") }.size == scenes.size)
                    for (scene in scenes) {
                        val path = relativePath(scene.getJSONObject("scenery").getString("background"))
                        require(path.startsWith("payload/") && File(folder, path).isFile) { "场景背景缺失" }
                    }
                }
                "relations" -> {
                    val ids = data.rows("nodes").map { it.getString("id") }
                    require(ids.size <= 300 && ids.distinct().size == ids.size)
                    require(data.rows("edges").size <= 2000 && data.rows("edges").all {
                        it.getString("source") in ids && it.getString("target") in ids && it.getString("label").isNotBlank()
                    }) { "集合关系引用无效" }
                }
            }
        }
    }

    fun image(group: CollectionEntry, path: String) = runCatching {
        require(path.startsWith("payload/"))
        publisherSource.checkInstalled(File(root, group.key))
        decodeBitmap(File(root, group.key + "/" + relativePath(path)), 1_500_000L)
    }.getOrNull()

    fun themeBackgroundFile(group: CollectionEntry): File? = runCatching {
        val theme = resource(group, "theme")
        val art = theme?.optJSONObject("scene")?.optString("background").orEmpty()
        val themeFile = art.takeIf { it.isNotEmpty() }
            ?.let { theme?.optJSONObject("assets")?.optJSONObject(it)?.optString("file").orEmpty() }
            ?.takeIf { it.isNotEmpty() }
            ?.let { "payload/" + it.removePrefix("payload/") }
        val candidate = themeFile ?: resource(group, "scenes")?.rows("scenes")?.firstOrNull()
            ?.optJSONObject("scenery")?.optString("background")?.takeIf { it.isNotEmpty() }
        if (candidate.isNullOrEmpty() || !candidate.startsWith("payload/")) return@runCatching null
        val file = File(root, group.key + "/" + relativePath(candidate))
        file.takeIf { it.isFile && it.length() in 1L..16L * 1024 * 1024 }
    }.getOrNull()

    fun read(group: CollectionEntry): JSONObject {
        val manifest = content(group)
        val members = manifest.rows("members")
        val entities = members.filter { it.has("entityId") }.groupBy { it.getString("entityId") }
        val graph = resource(group, manifest, "relations") ?: JSONObject()
        val nodes = graph.rows("nodes").onEach { node ->
            val member = entities[node.optString("entityId")]?.singleOrNull()
            if (member != null && !node.has("characterId")) node.put("characterId", member.getString("characterId"))
        }
        val combined = nodes.toMutableList()
        for (member in members) {
            val id = member.getString("characterId")
            val entity = member.optString("entityId", id)
            val match = nodes.singleOrNull { it.optString("characterId") == id || it.optString("entityId") == entity }
            if (match != null) {
                if (!match.has("characterId")) match.put("characterId", id)
                if (!match.has("entityId")) match.put("entityId", entity)
            } else if (nodes.none { it.optString("characterId") == id }) {
                combined.add(json("id" to "member:$id", "name" to member.optString("displayName", id),
                    "characterId" to id, "entityId" to entity))
            }
        }
        return json("id" to group.id, "name" to group.name, "revision" to group.key, "enabled" to group.enabled,
            "spoilers" to group.spoilers, "worldbook" to resource(group, manifest, "worldbook"),
            "timeline" to resource(group, manifest, "timeline"), "members" to JSONArray(members),
            "nodes" to JSONArray(combined),
            "edges" to JSONArray(graph.rows("edges").filter { group.spoilers || !it.optBoolean("spoiler") }))
    }
}
