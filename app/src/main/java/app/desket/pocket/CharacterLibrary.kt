package app.desket.pocket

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
    "relationship", "canonRules", "dialogue", "facts", "canonContext", "interactionDialogue", "layeredDialogue", "storyStates", "archive")
private val required = setOf("appearance", "profile", "persona", "behavior", "interactionRules", "appearanceRules")
private const val maxMetadata = 8 * 1024 * 1024
private const val maxPackage = 512L * 1024 * 1024
private const val maxFile = 64L * 1024 * 1024

internal data class CharacterEntry(val key: String, val id: String, val name: String, val version: String, val collectionId: String = "")
internal data class CollectionEntry(val key: String, val name: String, val version: String, val members: List<String>,
    val id: String, val description: String, val active: Boolean = false, val spoilers: Boolean = false, val enabled: Boolean = true)
internal data class PackagePreview(val entry: CharacterEntry, val stage: File, val publisher: String, val files: Int, val trust: PackageTrust,
    val type: String, val token: String = UUID.randomUUID().toString())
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

    fun preview(uri: Uri): PackagePreview = previewStream(requireNotNull(context.contentResolver.openInputStream(uri)) { "无法打开所选文件" })

    fun pending(key: String): PackagePreview = previewStream(packages.pendingFile(key).inputStream())

    private fun previewStream(source: InputStream): PackagePreview {
        return source.use { packages.preview(it) { file ->
            val bounds = imageBounds(file)
            bounds.outWidth > 0 && bounds.outHeight > 0
        } }
    }
}

internal class CharacterPackages(private val root: File, private val publisherSource: PublisherSource = PublisherSource()) {
    private fun publishers() = PackagePublishers(root, publisherSource)
    fun trustedPublishers() = publishers().active()
    fun pendingFile(key: String): File {
        require(key.matches(Regex("[a-f0-9]{64}")))
        return File(root, ".pending-$key.petpkg")
    }
    fun pendingKeys() = root.listFiles().orEmpty().filter { it.name.matches(Regex("[.]pending-[a-f0-9]{64}[.]petpkg")) }
        .sortedBy { it.lastModified() }.map { it.name.removePrefix(".pending-").removeSuffix(".petpkg") }

    fun queueReview(preview: PackagePreview, archive: File) = synchronized(installLock) {
        val target = pendingFile(preview.entry.key)
        if (target.exists()) return@synchronized
        val queued = pendingKeys()
        check(queued.size < 64 && queued.sumOf { pendingFile(it).length() } + archive.length() <= maxPackage) { "请先处理资源包中的待确认项目" }
        check(archive.renameTo(target)) { "保存待确认资源包失败" }
    }
    fun trustPublisher(key: PublisherKey) = synchronized(installLock) { publishers().trust(key) }
    fun revokePublisher(keyId: String) = synchronized(installLock) { publishers().revoke(keyId) }
    fun signatureStatuses(keys: List<String>): Map<String, SignatureStatus> {
        val store = publishers()
        return keys.associateWith { id ->
            runCatching { store.inspect(File(root, id)).status }.getOrDefault(SignatureStatus.Invalid)
        }
    }
    fun supplyKey(preview: PackagePreview, key: PublisherKey): PackagePreview {
        check(preview.trust.status == SignatureStatus.MissingKey)
        return preview.copy(trust = publishers().inspect(preview.stage, key), token = UUID.randomUUID().toString())
    }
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

    val catalog = CollectionCatalog(root, publisherSource)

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
        publisherSource.checkInstalled(folder)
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
        publisherSource.checkInstalled(folder)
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

    fun collectionLayerData(entry: CharacterEntry, group: CollectionEntry): Pair<ImageBitmap, ByteArray?>? = runCatching {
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
        val layerObj = theme.getJSONObject("collectionLayer")
        val id = layerObj.getString("asset")
        val path = relativePath(theme.getJSONObject("assets").getJSONObject(id).getString("file"))
        val bitmap = decodeBitmap(File(manifest.parentFile, path), 500_000L) ?: return@runCatching null
        val maskB64 = layerObj.optString("mask")
        val mask = if (maskB64.isNotEmpty()) {
            runCatching { android.util.Base64.decode(maskB64, android.util.Base64.DEFAULT) }
                .getOrNull()?.takeIf { it.size == 4050 }
        } else null
        bitmap to mask
    }.getOrNull()

    fun collectionLayer(entry: CharacterEntry, group: CollectionEntry) = collectionLayerData(entry, group)?.first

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

    fun previewFile(archiveFile: File, expectedType: String? = null, checkpoint: () -> Unit = {}, validImage: (File) -> Boolean): PackagePreview {
        val stage = File(root, ".preview-${UUID.randomUUID()}").apply { check(mkdir()) }
        try {
            val paths = mutableSetOf<String>()
            var bytes = 0L
            // Use ZipFile (Central Directory) so STORED entries with data descriptors (e.g. from yazl) extract cleanly.
            java.util.zip.ZipFile(archiveFile).use { zip ->
                val buffer = ByteArray(32 * 1024)
                val foldedPaths = mutableSetOf<String>()
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    checkpoint()
                    val item = entries.nextElement()
                    val name = relativePath(item.name.trimEnd('/'))
                    check(foldedPaths.add(name.lowercase(java.util.Locale.ROOT)) && foldedPaths.size <= 90_004) { "归档路径重复或过多" }
                    if (item.isDirectory) {
                        check(name == "payload" || name.startsWith("payload/")) { "归档目录无效" }
                        continue
                    }
                    check(paths.add(name) && paths.size <= 10_003) { "归档包含重复路径或文件数量超限" }
                    check(name in setOf("manifest.json", "files.json", "signature.json") || name.startsWith("payload/")) { "归档包含未知文件" }
                    val target = File(stage, name)
                    target.parentFile?.mkdirs()
                    zip.getInputStream(item).use { input ->
                        target.outputStream().use { output ->
                            var length = 0L
                            while (true) {
                                checkpoint()
                                val count = input.read(buffer)
                                if (count == -1) break
                                length += count
                                bytes += count
                                check(length <= (if (name.startsWith("payload/")) maxFile else 1024L * 1024) && bytes <= maxPackage) { "角色包大小超限" }
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                }
            }
            return finalizePreview(stage, paths, expectedType, checkpoint, validImage)
        } catch (error: Exception) {
            stage.deleteRecursively()
            throw error
        }
    }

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
                    check(foldedPaths.add(name.lowercase(java.util.Locale.ROOT)) && foldedPaths.size <= 90_004) { "归档路径重复或过多" }
                    if (item.isDirectory) {
                        check((name == "payload" || name.startsWith("payload/")) && archive.read() == -1) { "归档目录无效" }
                        continue
                    }
                    check(paths.add(name) && paths.size <= 10_003) { "归档包含重复路径或文件数量超限" }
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
                            check(length <= (if (name.startsWith("payload/")) maxFile else 1024L * 1024) && bytes <= maxPackage) { "角色包大小超限" }
                            output.write(buffer, 0, count)
                        }
                    }
                }
            }
            return finalizePreview(stage, paths, expectedType, checkpoint, validImage)
        } catch (error: Exception) {
            stage.deleteRecursively()
            throw error
        }
    }

    private fun finalizePreview(
        stage: File,
        paths: Set<String>,
        expectedType: String?,
        checkpoint: () -> Unit,
        validImage: (File) -> Boolean,
    ): PackagePreview {
        try {
            val manifest = JSONObject(strictMetadata(File(stage, "manifest.json").readBytes()))
            val type = manifest.getString("packageType")
            check(type in setOf("character", "collection") && manifest.get("packageFormatVersion") == 4 && (expectedType == null || type == expectedType) &&
                manifest.getString("contentKind") == type) { "请选择 v4 角色或集合内容包" }
            validateContentManifest(manifest)
            val dependencies = manifest.getJSONArray("dependencies")
            check(dependencies.length() <= 64) { "依赖数量超限" }
            check((0 until dependencies.length()).all { dependency ->
                val item = dependencies.getJSONObject(dependency)
                item.optBoolean("optional") || type == "collection" && item.optString("packageType") == "character"
            }) { "该资源包包含不支持的依赖" }
            val fileIndex = File(stage, "files.json").readBytes()
            val indexMetadata = manifest.getJSONObject("fileIndex")
            check(indexMetadata.length() == 2 && indexMetadata.getString("path") == "files.json" && indexMetadata.getString("sha256") == fileIndex.sha256()) { "文件索引摘要不匹配" }
            val files = org.json.JSONArray(strictMetadata(fileIndex))
            check(files.length() in 1..10_000) { "资源包文件数量无效" }
            val indexed = mutableSetOf<String>()
            for (index in 0 until files.length()) {
                checkpoint()
                val row = files.getJSONObject(index)
                val path = relativePath(row.getString("path"))
                check(path.startsWith("payload/") && indexed.add(path)) { "文件索引包含重复或无效路径" }
                val file = File(stage, path)
                check(row.length() == 3 && (row.get("bytes") is Int || row.get("bytes") is Long) &&
                    (type != "collection" || file.length() <= 32L * 1024 * 1024)) { "文件索引或文件大小无效" }
                check(file.isFile && file.length() == row.getLong("bytes") && file.inputStream().use { digest(it, checkpoint) } == row.getString("sha256")) { "内容文件摘要不匹配：$path" }
            }
            check(indexed == paths.filter { it.startsWith("payload/") }.toSet()) { "归档与文件索引不一致" }
            val key = (File(stage, "manifest.json").readBytes() + fileIndex).sha256()
            val trust = publishers().inspect(stage)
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
                return PackagePreview(character, stage, manifest.getString("publisherId"), files.length(), trust, type)
            }
            val candidate = read(character, key, { filename ->
                val path = "payload/$filename"
                check(path in indexed && File(stage, path).length() <= maxMetadata) { "角色包资料缺失或大小超限" }
                File(stage, path).readBytes()
            }, target.substringAfter("payload/"), { _, _ -> null })
            check(candidate.entry.id == character.id && candidate.entry.version == character.version) { "角色标识或版本与资源包不符" }
            val assets = candidate.pack.getJSONObject("appearance").getJSONObject("composition").getJSONObject("assets")
            for (id in assets.keys()) {
                val path = "${target.substringBeforeLast('/')}/${relativePath(assets.getJSONObject(id).getString("file"))}"
                check(path in indexed) { "缺少图层素材：$path" }
                check(validImage(File(stage, path))) { "图层素材格式无效：$path" }
            }
            for (document in candidate.documents) check("payload/${document.path}" in indexed) { "包内档案文档缺失" }
            return PackagePreview(candidate.entry, stage, manifest.getString("publisherId"), files.length(), trust, type)
        } catch (error: Exception) {
            stage.deleteRecursively()
            throw error
        }
    }

    fun install(preview: PackagePreview, approval: String? = null, trustedSync: Boolean = false): CharacterEntry = synchronized(installLock) {
        val stage = preview.stage
        check(stage.parentFile == root && stage.name.startsWith(".preview-"))
        val store = publishers()
        val trust = store.inspect(stage, preview.trust.key)
        if (!trustedSync) {
            check(trust == preview.trust && trust.status != SignatureStatus.MissingKey) { "签名状态已变化，请重新预览" }
            check(trust.status == SignatureStatus.Verified || approval == preview.token) { "请再次确认信任和安装风险" }
        }
        val incoming = descriptor(stage)
        val index = File(stage, "files.json").readBytes()
        check((File(stage, "manifest.json").readBytes() + index).sha256() == preview.entry.key) { "预览内容已变化" }
        val rows = org.json.JSONArray(strictMetadata(index))
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            val file = File(stage, relativePath(row.getString("path")))
            check(file.isFile && file.inputStream().use { digest(it) } == row.getString("sha256")) { "资源包内容已变化" }
        }
        for (folder in root.listFiles().orEmpty()) {
            if (!folder.isDirectory || !folder.name.matches(Regex("[a-f0-9]{64}"))) continue
            val existing = runCatching { descriptor(folder) }.getOrNull() ?: continue
            if (existing.optString("packageType") != incoming.getString("packageType") ||
                existing.optString("packageId") != incoming.getString("packageId")) continue
            check(existing.optString("publisherId") == incoming.getString("publisherId")) { "已安装包的发布者不同" }
            if (existing.optString("version") != incoming.getString("version")) continue
            check(folder.name == preview.entry.key) { "同版本已安装且内容有差异，请核对资源版本" }
            if (!trustedSync && trust.status == SignatureStatus.Signed) store.trust(checkNotNull(trust.key))
            pendingFile(preview.entry.key).delete()
            discard(preview)
            return@synchronized preview.entry
        }
        if (incoming.getJSONArray("dependencies").length() > 0) {
            val folders = root.listFiles().orEmpty().filter { it.isDirectory && it.name.matches(Regex("[a-f0-9]{64}")) }
            validateDependencies(folders, listOf(stage))
        }
        val target = File(root, preview.entry.key)
        check(preview.stage.renameTo(target)) { "角色包安装失败" }
        try {
            if (!trustedSync && trust.status == SignatureStatus.Signed) store.trust(checkNotNull(trust.key))
        } catch (failure: Exception) {
            check(target.renameTo(stage)) { "信任记录写入失败，请检查资源库" }
            throw failure
        }
        pendingFile(preview.entry.key).delete()
        removalMarker(incoming.getString("packageType"), incoming.getString("packageId"), incoming.getString("version")).delete()
        preview.entry
    }

    fun installStagedObjects(stage: File, expectedType: String, expectedContentHash: String): CharacterEntry {
        // The protocol uses framed v4 metadata. finalizePreview retains the local directory key.
        check(packageContentHash(stage) == expectedContentHash) { "资源包清单摘要不匹配" }
        val previewDir = File(root, ".preview-${UUID.randomUUID()}")
        try {
            if (!stage.renameTo(previewDir)) {
                check(stage.copyRecursively(previewDir)) { "资源包暂存失败" }
                stage.deleteRecursively()
            }
            val paths = previewDir.walkTopDown().filter { it.isFile }
                .map { it.relativeTo(previewDir).invariantSeparatorsPath }.toSet()
            val preview = finalizePreview(previewDir, paths, expectedType, {}) { image ->
                val bounds = imageBounds(image)
                bounds.outWidth > 0 && bounds.outHeight > 0
            }
            return install(preview, trustedSync = true)
        } finally {
            previewDir.deleteRecursively()
        }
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

private val reservedName = Regex("(?i)(?:con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\\..*)?")
private val contentFields = setOf("packageFormatVersion", "packageType", "packageId", "publisherId", "version", "name",
    "description", "license", "host", "sdk", "arch", "fileIndex", "dependencies", "contentKind", "contentManifest", "data")
private val packageVersion = Regex("""(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(?:-[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?""")
private fun validateContentManifest(manifest: JSONObject) {
    check(manifest.keys().asSequence().all { it in contentFields } && manifest.optString("arch", "any") == "any") { "内容包声明或目标平台无效" }
    fun requireText(name: String, limit: Int) {
        check(manifest.get(name) is String && manifest.getString(name).length in 1..limit) { "资源包字段无效：$name" }
    }
    requireText("name", 80)
    requireText("license", 200)
    requireText("host", 160)
    requireText("publisherId", 100)
    requireText("packageId", 100)
    requireText("version", 80)
    if (manifest.has("description")) requireText("description", 1000)
    check(packageVersion.matches(manifest.getString("version"))) { "资源包版本无效" }
    val seen = mutableSetOf(manifest.getString("packageType") to manifest.getString("packageId"))
    val dependencies = manifest.getJSONArray("dependencies")
    for (i in 0 until dependencies.length()) {
        val item = dependencies.getJSONObject(i)
        val id = item.getString("packageId")
        check(item.get("optional") is Boolean && id.length <= 100 && identifier.matches(id) &&
            item.getString("range").length in 1..160 && seen.add(item.getString("packageType") to id)) { "资源包依赖无效或重复" }
    }
}

internal fun relativePath(name: String): String {
    check(name.length in 1..240 && Normalizer.isNormalized(name, Normalizer.Form.NFC) && name.split('/').all { segment ->
        segment.isNotBlank() && !reservedName.matches(segment) && segment !in setOf(".", "..") && !segment.endsWith('.') && !segment.endsWith(' ') &&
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
