package com.time_inside.desket_pocket

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.text.Normalizer
import java.util.UUID
import java.util.zip.ZipInputStream
import org.json.JSONObject

internal fun ByteArray.sha256(): String = MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }

private val identifier = Regex("[a-z][a-z0-9]*(?:[.-][a-z0-9]+)+")
private val versionPattern = Regex("[0-9A-Za-z.\\-+]{1,80}")
private val resourceKeys = setOf("appearance", "profile", "persona", "behavior", "interactionRules", "appearanceRules", "presets", "wardrobe", "clothing",
    "relationship", "canonRules", "dialogue", "facts", "canonContext", "interactionDialogue", "layeredDialogue", "archive")
private val required = setOf("appearance", "profile", "persona", "behavior", "interactionRules", "appearanceRules")
private const val maxMetadata = 8 * 1024 * 1024
private const val maxPackage = 512L * 1024 * 1024
private const val maxFile = 64L * 1024 * 1024

internal data class CharacterEntry(val key: String, val id: String, val name: String, val version: String, val collectionId: String = "")
internal data class CollectionEntry(val key: String, val name: String, val version: String, val members: List<String>,
    val id: String, val description: String, val active: Boolean = false, val spoilers: Boolean = false, val enabled: Boolean = true)
internal data class PackagePreview(val entry: CharacterEntry, val stage: File, val publisher: String, val files: Int, val signed: Boolean)
internal data class ArchiveDocument(val id: String, val title: String, val relative: String, val path: String)
internal data class CharacterAssets(
    val entry: CharacterEntry, val revision: String, val pack: JSONObject, val documents: List<ArchiveDocument>,
    val voice: File?,
    val readDocument: (ArchiveDocument) -> String, val texture: (String, Long) -> ImageBitmap?,
)

internal class CharacterLibrary(private val context: Context) {
    val packages = CharacterPackages(File(context.filesDir, "character-library"))
    private val prefs = context.getSharedPreferences("pocket-character", Context.MODE_PRIVATE)

    fun selected(): String? = prefs.getString("active", null)

    fun select(key: String?) { check(prefs.edit().putString("active", key).commit()) { "保存当前角色失败" } }

    fun preview(uri: Uri): PackagePreview {
        val source = requireNotNull(context.contentResolver.openInputStream(uri)) { "无法打开所选文件" }
        return source.use { packages.preview(it) { file ->
            val bounds = imageBounds(file)
            bounds.outWidth > 0 && bounds.outHeight > 0
        } }
    }
}

internal class CharacterPackages(private val root: File) {
    private companion object { val installLock = Any() }

    init { root.mkdirs() }

    fun entries(): List<CharacterEntry> = root.listFiles().orEmpty().filter { it.isDirectory && it.name.matches(Regex("[a-f0-9]{64}")) }
        .mapNotNull { folder -> runCatching {
            val outer = descriptor(folder)
            check(outer.getString("packageType") == "character")
            val data = JSONObject(File(folder, relativePath(outer.getString("contentManifest"))).readText(Charsets.UTF_8))
            entry(folder.name, outer).copy(id = data.getString("characterId"), name = data.getString("name"), version = data.getString("packageVersion"),
                collectionId = data.optJSONObject("presentation")?.optString("collectionId").orEmpty())
        }.getOrNull() }
        .sortedWith(compareBy(CharacterEntry::name, CharacterEntry::version))

    val catalog = CollectionCatalog(root)

    fun collections(): List<CollectionEntry> = catalog.active(root.listFiles().orEmpty().mapNotNull { folder ->
        if (!folder.isDirectory || !folder.name.matches(Regex("[a-f0-9]{64}"))) return@mapNotNull null
        runCatching {
            val outer = descriptor(folder)
            if (outer.optString("packageType") != "collection") return@mapNotNull null
            val data = JSONObject(File(folder, relativePath(outer.getString("contentManifest"))).readText(Charsets.UTF_8))
            CollectionEntry(folder.name, data.getString("name"), outer.getString("version"), data.rows("members").map { it.getString("characterId") },
                data.getString("collectionId"), data.optString("description"))
        }.getOrNull()
    }.sortedBy { it.name })

    fun load(key: String): CharacterAssets {
        require(key.matches(Regex("[a-f0-9]{64}")))
        val folder = File(root, key)
        val manifestPath = descriptor(folder).getString("contentManifest").substringAfter("payload/")
        val assets = read(entry(key, descriptor(folder)), key, { filename ->
            val file = File(folder, "payload/$filename")
            check(file.isFile && file.length() <= maxMetadata) { "角色包资料缺失或大小超限" }
            file.readBytes()
        }, manifestPath) { filename, pixels ->
            decodeBitmap(File(folder, "payload/$filename"), pixels)
        }
        val group = collections().resolve(assets.entry)
        if (group != null) assets.pack.put("collection", catalog.read(group))
        return assets
    }

    fun roleText(entry: CharacterEntry): JSONObject {
        require(entry.key.matches(Regex("[a-f0-9]{64}")))
        val folder = File(root, entry.key)
        val path = relativePath(descriptor(folder).getString("contentManifest"))
        val manifest = JSONObject(File(folder, path).readText(Charsets.UTF_8))
        require(manifest.getString("characterId") == entry.id && manifest.getString("packageVersion") == entry.version)
        fun data(kind: String): JSONObject {
            val file = File(folder, path.substringBeforeLast('/') + "/" + relativePath(manifest.getJSONObject("entrypoints").getString(kind)))
            require(file.length() in 1..maxMetadata.toLong())
            return JSONObject(file.readText(Charsets.UTF_8))
        }
        return json("characterId" to entry.id, "name" to entry.name, "version" to entry.version,
            "profile" to data("profile"), "persona" to data("persona"))
    }

    fun collectionLayer(entry: CharacterEntry, group: CollectionEntry) = runCatching {
        require(entry.key.matches(Regex("[a-f0-9]{64}")))
        val folder = File(root, entry.key)
        val manifest = File(folder, relativePath(descriptor(folder).getString("contentManifest")))
        val data = JSONObject(manifest.readText(Charsets.UTF_8))
        val themePath = relativePath(data.getJSONObject("presentation").getString("ui"))
        val themeFile = File(manifest.parentFile, themePath)
        require(themeFile.length() in 1..maxMetadata.toLong())
        val theme = JSONObject(themeFile.readText(Charsets.UTF_8))
        val scope = theme.getJSONObject("scope")
        require(scope.getString("characterId") == entry.id && scope.getString("collectionId") == group.id)
        val id = theme.getJSONObject("collectionLayer").getString("asset")
        val path = relativePath(theme.getJSONObject("assets").getJSONObject(id).getString("file"))
        decodeBitmap(File(manifest.parentFile, path), 500_000L)
    }.getOrNull()

    fun avatar(key: String): ImageBitmap? = avatarBitmap(key, 512)?.asImageBitmap()

    fun avatarBitmap(key: String, maxDimension: Int): Bitmap? = runCatching {
        val file = avatarFile(key) ?: return@runCatching null
        decodeRawBitmap(file, maxDimension.toLong() * maxDimension, maxDimension)
    }.getOrNull()

    fun avatarFile(key: String): File? = runCatching {
        require(key.matches(Regex("[a-f0-9]{64}")))
        val folder = File(root, key)
        val outer = descriptor(folder)
        val manifestPath = relativePath(outer.getString("contentManifest")).substringAfter("payload/")
        val base = manifestPath.substringBeforeLast('/', "")
        fun scoped(name: String) = if (base.isEmpty()) relativePath(name) else "$base/${relativePath(name)}"
        val manifest = JSONObject(File(folder, "payload/$manifestPath").readText(Charsets.UTF_8))
        val avatarRelative = manifest.optJSONObject("presentation")?.optString("avatar").orEmpty()
        if (avatarRelative.isBlank()) return@runCatching null
        val file = File(folder, "payload/${scoped(avatarRelative)}")
        file.takeIf { it.isFile && it.length() in 1L..2L * 1024 * 1024 }
    }.getOrNull()

    fun portraitFile(key: String): File? = avatarFile(key) ?: runCatching {
        require(key.matches(Regex("[a-f0-9]{64}")))
        val folder = File(root, key)
        val outer = descriptor(folder)
        val manifestPath = relativePath(outer.getString("contentManifest")).substringAfter("payload/")
        val base = manifestPath.substringBeforeLast('/', "")
        fun scoped(name: String) = if (base.isEmpty()) relativePath(name) else "$base/${relativePath(name)}"
        val manifest = JSONObject(File(folder, "payload/$manifestPath").readText(Charsets.UTF_8))
        val entrypoints = manifest.getJSONObject("entrypoints")
        val appearance = JSONObject(File(folder, "payload/${scoped(entrypoints.getString("appearance"))}").readText(Charsets.UTF_8))
        val rules = JSONObject(File(folder, "payload/${scoped(entrypoints.getString("appearanceRules"))}").readText(Charsets.UTF_8))
        val composition = appearance.getJSONObject("composition")
        val defaults = rules.getJSONObject("defaults")
        val pose = composition.getJSONObject("poses").getJSONObject(defaults.getString("pose"))
        val bodyId = pose.getJSONObject("bodies").getJSONObject(defaults.getString("outfit")).getString("default")
        val bodyPath = composition.getJSONObject("assets").getJSONObject(bodyId).getString("file")
        val file = File(folder, "payload/${scoped(bodyPath)}")
        file.takeIf { it.isFile && it.length() in 1L..16L * 1024 * 1024 }
    }.getOrNull()

    fun preview(source: InputStream, expectedType: String? = null, checkpoint: () -> Unit = {}, validImage: (File) -> Boolean): PackagePreview {
        val stage = File(root, ".preview-${UUID.randomUUID()}").apply { check(mkdir()) }
        try {
            val paths = mutableSetOf<String>()
            var bytes = 0L
            ZipInputStream(source.buffered()).use { archive ->
                val buffer = ByteArray(32 * 1024)
                val foldedPaths = mutableSetOf<String>()
                while (true) {
                    checkpoint()
                    val item = archive.nextEntry ?: break
                    val name = relativePath(item.name.trimEnd('/'))
                    if (item.isDirectory) continue
                    check(paths.add(name) && foldedPaths.add(name.lowercase(java.util.Locale.ROOT)) && paths.size <= 10_003) { "归档包含重复路径或文件数量超限" }
                    check(name in setOf("manifest.json", "files.json", "signature.json") || name.startsWith("payload/")) { "归档包含未知文件" }
                    val target = File(stage, name)
                    target.parentFile?.mkdirs()
                    target.outputStream().use { output ->
                        var length = 0L
                        while (true) {
                            checkpoint()
                            val count = archive.read(buffer)
                            if (count == -1) break
                            length += count
                            bytes += count
                            check(length <= (if (name.startsWith("payload/")) maxFile else maxMetadata.toLong()) && bytes <= maxPackage) { "角色包大小超限" }
                            output.write(buffer, 0, count)
                        }
                    }
                }
            }
            val manifest = descriptor(stage)
            val type = manifest.getString("packageType")
            check(type in setOf("character", "collection") && manifest.getInt("packageFormatVersion") == 4 && (expectedType == null || type == expectedType) &&
                manifest.getString("contentKind") == type) { "请选择 v4 角色或集合内容包" }
            val dependencies = manifest.getJSONArray("dependencies")
            check((0 until dependencies.length()).all { dependency ->
                val item = dependencies.getJSONObject(dependency)
                item.optBoolean("optional") || type == "collection" && item.optString("packageType") == "character"
            }) { "该资源包包含不支持的依赖" }
            val fileIndex = File(stage, "files.json").readBytes()
            val indexMetadata = manifest.getJSONObject("fileIndex")
            check(indexMetadata.getString("path") == "files.json" && indexMetadata.getString("sha256") == fileIndex.sha256()) { "文件索引摘要不匹配" }
            val files = org.json.JSONArray(String(fileIndex, Charsets.UTF_8))
            val indexed = mutableSetOf<String>()
            for (index in 0 until files.length()) {
                checkpoint()
                val row = files.getJSONObject(index)
                val path = relativePath(row.getString("path"))
                check(path.startsWith("payload/") && indexed.add(path)) { "文件索引包含重复或无效路径" }
                val file = File(stage, path)
                check(file.isFile && file.length() == row.getLong("bytes") && file.inputStream().use { digest(it, checkpoint) } == row.getString("sha256")) { "内容文件摘要不匹配：$path" }
            }
            check(indexed == paths.filter { it.startsWith("payload/") }.toSet()) { "归档与文件索引不一致" }
            val key = (File(stage, "manifest.json").readBytes() + fileIndex).sha256()
            val character = entry(key, manifest)
            val target = relativePath(manifest.getString("contentManifest"))
            check(target.startsWith("payload/") && target in indexed) { "角色清单缺失" }
            if (type == "collection") {
                check(File(stage, target).length() <= maxMetadata)
                val content = JSONObject(File(stage, target).readText(Charsets.UTF_8))
                check(content.getString("format") == "desket-collection-package" && content.getInt("version") == 1 &&
                    content.getString("collectionId").matches(Regex("[a-z][a-z0-9]*(?:[.-][a-z0-9]+)*")) && content.getJSONArray("members").length() in 1..512) { "集合资料格式无效" }
                val entrypoints = content.getJSONObject("entrypoints")
                val members = content.getJSONArray("members")
                val memberIds = mutableSetOf<String>()
                for (index in 0 until members.length()) {
                    val id = members.getJSONObject(index).getString("characterId")
                    check(id.matches(identifier) && memberIds.add(id)) { "集合成员标识无效或重复" }
                }
                check(entrypoints.length() in 1..16)
                check(content.getString("name").isNotBlank() && content.getString("collectionId") != "ungrouped")
                for (name in entrypoints.keys()) {
                    check(name in setOf("relations", "worldbook", "timeline", "theme", "ui", "scenes", "archive"))
                    val filename = relativePath(entrypoints.getString(name))
                    check(filename in indexed) { "集合资料缺失" }
                }
                catalog.validate(stage, content)
                return PackagePreview(character, stage, manifest.getString("publisherId"), files.length(), "signature.json" in paths)
            }
            val candidate = read(character, key, { filename ->
                val path = "payload/$filename"
                check(path in indexed && File(stage, path).length() <= maxMetadata) { "角色包资料缺失或大小超限" }
                File(stage, path).readBytes()
            }, target.substringAfter("payload/"), { _, _ -> null })
            val assets = candidate.pack.getJSONObject("appearance").getJSONObject("composition").getJSONObject("assets")
            for (id in assets.keys()) {
                val path = "${target.substringBeforeLast('/')}/${relativePath(assets.getJSONObject(id).getString("file"))}"
                check(path in indexed) { "缺少图层素材：$path" }
                check(validImage(File(stage, path))) { "图层素材格式无效：$path" }
            }
            for (document in candidate.documents) check("payload/${document.path}" in indexed) { "包内档案文档缺失" }
            return PackagePreview(candidate.entry, stage, manifest.getString("publisherId"), files.length(), "signature.json" in paths)
        } catch (error: Exception) {
            stage.deleteRecursively()
            throw error
        }
    }

    fun install(preview: PackagePreview): CharacterEntry = synchronized(installLock) {
        val incoming = descriptor(preview.stage)
        for (folder in root.listFiles().orEmpty()) {
            if (!folder.isDirectory || !folder.name.matches(Regex("[a-f0-9]{64}"))) continue
            val existing = runCatching { descriptor(folder) }.getOrNull() ?: continue
            if (existing.optString("packageType") != incoming.getString("packageType") ||
                existing.optString("packageId") != incoming.getString("packageId") ||
                existing.optString("version") != incoming.getString("version")) continue
            check(folder.name == preview.entry.key) { "同版本已安装且内容有差异，请核对资源版本" }
            discard(preview)
            return@synchronized preview.entry
        }
        val target = File(root, preview.entry.key)
        check(preview.stage.renameTo(target)) { "角色包安装失败" }
        removalMarker(incoming.getString("packageType"), incoming.getString("packageId"), incoming.getString("version")).delete()
        preview.entry
    }

    private fun removalMarker(type: String, id: String, version: String): File {
        val identity = "$type:$id:$version".toByteArray(Charsets.UTF_8).sha256()
        return File(root, ".removed-$identity")
    }

    fun removed(type: String, id: String, version: String): Boolean = removalMarker(type, id, version).exists()

    fun uninstall(key: String) = synchronized(installLock) {
        require(key.matches(Regex("[a-f0-9]{64}"))) { "资源包标识无效" }
        val folder = File(root.canonicalFile, key)
        check(folder.isDirectory && folder.canonicalFile == folder) { "资源包已移除或路径无效" }
        val manifest = descriptor(folder)
        val type = manifest.getString("packageType")
        check(type == "character" || type == "collection") { "资源包类型无效" }
        val marker = removalMarker(type, manifest.getString("packageId"), manifest.getString("version"))
        check(folder.renameTo(marker)) { "资源包卸载失败" }
        check(marker.listFiles()?.all { it.deleteRecursively() } == true) { "已卸载，部分资源文件清理失败" }
    }

    fun discard(preview: PackagePreview) { preview.stage.deleteRecursively() }

    private fun descriptor(folder: File) = JSONObject(File(folder, "manifest.json").readText(Charsets.UTF_8))

    private fun entry(key: String, manifest: JSONObject): CharacterEntry {
        val id = manifest.getString("packageId")
        val version = manifest.getString("version")
        check(id.matches(identifier) && id.length <= 100 && version.matches(versionPattern)) { "角色包标识或版本无效" }
        return CharacterEntry(key, id, manifest.getString("name"), version)
    }

    private fun read(entry: CharacterEntry, revision: String, file: (String) -> ByteArray, manifestPath: String,
                     bitmap: (String, Long) -> ImageBitmap?): CharacterAssets {
        fun document(name: String) = JSONObject(file(relativePath(name)).toString(Charsets.UTF_8))
        val manifest = document(manifestPath)
        val id = manifest.getString("characterId")
        val version = manifest.getString("packageVersion")
        check(manifest.getInt("formatVersion") == 2 && manifest.getString("packageType") == "character" &&
            id.matches(identifier) && id.length <= 100 && version.matches(versionPattern) && manifest.getString("name").isNotBlank()) { "角色资料格式无效" }
        val adapter = manifest.getJSONObject("runtime").getString("adapter")
        check(adapter in setOf("layered-v1", "bunji-v1")) { "角色运行时类型不受支持" }
        val paths = manifest.getJSONObject("entrypoints")
        val documents = json("manifest" to manifest)
        val base = manifestPath.substringBeforeLast('/', "")
        fun scoped(name: String) = if (base.isEmpty()) relativePath(name) else "$base/${relativePath(name)}"
        for (key in resourceKeys) if (paths.has(key)) documents.put(key, document(scoped(paths.getString(key))))
        val needs = if (adapter == "bunji-v1") required + setOf("dialogue", "canonContext", "facts", "presets",
            "interactionDialogue", "layeredDialogue", "relationship", "canonRules") else required
        check(needs.all(documents::has)) { "角色包缺少运行所需资料" }
        val composition = documents.getJSONObject("appearance").getJSONObject("composition")
        val assets = composition.getJSONObject("assets")
        val defaults = documents.getJSONObject("appearanceRules").getJSONObject("defaults")
        val pose = composition.getJSONObject("poses").getJSONObject(defaults.getString("pose"))
        val body = pose.getJSONObject("bodies").getJSONObject(defaults.getString("outfit")).getString("default")
        check(assets.has(body)) { "角色包缺少默认立绘" }
        val archive = documents.optJSONObject("archive")?.rows("files").orEmpty().map { row ->
            val path = scoped(row.getString("file"))
            check(path.substringAfterLast('.').lowercase() in setOf("md", "txt", "json")) { "角色档案文档格式不受支持" }
            ArchiveDocument(row.getString("id"), row.optString("title", row.getString("relative")), row.getString("relative"), path)
        }
        check(archive.size <= 500 && archive.map { it.id }.distinct().size == archive.size) { "档案文档索引超限或 ID 重复" }
        documents.remove("archive")
        val voice = manifest.optJSONObject("presentation")?.optString("voice")?.takeIf { it.isNotBlank() }?.let {
            File(root, "$revision/payload/${scoped(it)}")
        }
        return CharacterAssets(entry.copy(id = id, name = manifest.getString("name"), version = version,
            collectionId = manifest.optJSONObject("presentation")?.optString("collectionId").orEmpty()), revision, documents, archive, voice,
            { item -> file(item.path).also { check(it.size <= 1024 * 1024) { "档案文档超过 1 MiB" } }.toString(Charsets.UTF_8) }) { id, pixels ->
            assets.optJSONObject(id)?.let { bitmap(scoped(it.getString("file")), pixels) }
        }
    }
}

internal fun relativePath(name: String): String {
    check(name.length in 1..240 && Normalizer.isNormalized(name, Normalizer.Form.NFC) && name.split('/').all { segment ->
        segment.isNotBlank() && segment !in setOf(".", "..") && !segment.endsWith('.') && !segment.endsWith(' ') &&
            segment.none { it < ' ' || it in "\\:<>\"|?*" }
    }) { "归档相对路径无效" }
    return name
}

private fun digest(input: InputStream, checkpoint: () -> Unit = {}): String {
    val hash = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(32768)
    while (true) {
        checkpoint()
        val read = input.read(buffer)
        if (read < 0) break
        hash.update(buffer, 0, read)
    }
    return hash.digest().joinToString("") { "%02x".format(it) }
}

private fun imageBounds(file: File): BitmapFactory.Options {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    return bounds
}

private fun decodeRawBitmap(file: File, pixels: Long, maxDimension: Int): Bitmap? {
    val bounds = imageBounds(file)
    if (bounds.outWidth < 1 || bounds.outHeight < 1) return null
    val maxSize = maxOf(bounds.outWidth, bounds.outHeight)
    val sample = generateSequence(1) { previous -> previous * 2 }.first {
        maxSize / it <= maxDimension && (bounds.outWidth.toLong() / it) * (bounds.outHeight / it) <= pixels
    }
    val options = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
        inScaled = false
    }
    return BitmapFactory.decodeFile(file.path, options)?.also { it.setHasMipMap(true) }
}

internal fun decodeBitmap(file: File, pixels: Long): ImageBitmap? {
    val maxDimension = when {
        pixels >= 1_000_000L -> 2048
        pixels >= 300_000L -> 1024
        else -> 512
    }
    return decodeRawBitmap(file, pixels, maxDimension)?.asImageBitmap()
}
