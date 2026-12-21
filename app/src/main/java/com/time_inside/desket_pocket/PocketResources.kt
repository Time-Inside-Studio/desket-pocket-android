package com.time_inside.desket_pocket

import android.content.Context
import android.graphics.BitmapFactory
import java.io.File
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.Base64
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONArray

private const val resourceChunk = 512 * 1024
private const val resourceLimit = 512L * 1024 * 1024
private data class LocalResource(val folder: File, val type: String, val id: String, val version: String)
private fun resourceKey(type: String, id: String, version: String) = "$type:$id:$version"
private fun category(type: String) = when (type) { "character" -> "characters"; "collection" -> "collections"; else -> "" }

private fun supportsVersion(version: String, range: String): Boolean {
    if (range == "*") return true
    val parsed = Regex("(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)").matchEntire(version) ?: return false
    val actual = parsed.groupValues.drop(1).map { it.toLongOrNull() ?: return false }
    return range.split("||").any { alternative ->
        val parts = alternative.trim().split(Regex("\\s+"))
        parts.isNotEmpty() && parts.all { part ->
            val match = Regex("(>=|<=|>|<|=|\\^|~)?(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)").matchEntire(part)
            if (match == null) false else {
                val expected = match.groupValues.drop(2).map { it.toLongOrNull() ?: return false }
                val comparison = actual.zip(expected).firstOrNull { it.first != it.second }?.let { it.first.compareTo(it.second) } ?: 0
                when (match.groupValues[1]) {
                    ">=" -> comparison >= 0; "<=" -> comparison <= 0; ">" -> comparison > 0; "<" -> comparison < 0
                    "^" -> comparison >= 0 && if (expected[0] > 0) actual[0] == expected[0] else if (expected[1] > 0) actual[0] == 0L && actual[1] == expected[1] else actual == expected
                    "~" -> comparison >= 0 && actual[0] == expected[0] && actual[1] == expected[1]
                    else -> comparison == 0
                }
            }
        }
    }
}

internal fun packageContentHash(folder: File): String {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { output ->
        output.writeBytes("pet-platform-package-v4\u0000")
        for (name in listOf("manifest.json", "files.json")) {
            val file = File(folder, name)
            output.writeLong(file.length())
            file.inputStream().use { it.copyTo(output) }
        }
    }
    return bytes.toByteArray().sha256()
}

private fun validateDependencies(folders: List<File>, incoming: List<File>) {
    val manifests = folders.map { JSONObject(File(it, "manifest.json").readText(Charsets.UTF_8)) }
    for (manifest in incoming.map { JSONObject(File(it, "manifest.json").readText(Charsets.UTF_8)) }) {
        val dependencies = manifest.getJSONArray("dependencies")
        for (index in 0 until dependencies.length()) {
            val dependency = dependencies.getJSONObject(index)
            if (dependency.optBoolean("optional")) continue
            check(manifests.indices.any { index ->
                val candidate = manifests[index]
                candidate.getString("packageType") == dependency.getString("packageType") &&
                candidate.getString("packageId") == dependency.getString("packageId") &&
                (!dependency.has("publisherId") || candidate.getString("publisherId") == dependency.getString("publisherId")) &&
                supportsVersion(candidate.getString("version"), dependency.getString("range")) &&
                (!dependency.has("sha256") || packageContentHash(folders[index]) == dependency.getString("sha256")) }) { "缺少资源包必需的角色依赖" }
        }
    }
}

private fun localResources(root: File, enabled: Set<String>): List<LocalResource> = root.listFiles().orEmpty().mapNotNull { folder ->
    if (!folder.isDirectory || !folder.name.matches(Regex("[a-f0-9]{64}"))) return@mapNotNull null
    runCatching {
        val manifest = JSONObject(File(folder, "manifest.json").readText(Charsets.UTF_8))
        val type = manifest.getString("packageType")
        check(category(type) in enabled)
        LocalResource(folder, type, manifest.getString("packageId"), manifest.getString("version"))
    }.getOrNull()
}

private suspend fun archiveResource(resource: LocalResource, target: File) {
    ZipOutputStream(target.outputStream().buffered()).use { zip ->
        val files = resource.folder.walkTopDown().filter { it.isFile }.toList()
        check(files.size <= 10_003)
        var total = 0L
        for (file in files) {
            currentCoroutineContext().ensureActive()
            check(!java.nio.file.Files.isSymbolicLink(file.toPath()))
            val name = file.relativeTo(resource.folder).invariantSeparatorsPath
            check(name in setOf("manifest.json", "files.json", "signature.json") || name.startsWith("payload/"))
            total += file.length(); check(total <= resourceLimit)
            zip.putNextEntry(ZipEntry(name))
            file.inputStream().use { input ->
                val buffer = ByteArray(32768)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer); if (count < 0) break
                    zip.write(buffer, 0, count)
                }
            }
            zip.closeEntry()
        }
    }
    check(target.length() in 1..resourceLimit)
}

internal suspend fun syncResources(
    context: Context,
    peer: PocketPeer,
    enabled: Set<String>,
    store: PeerStore,
    manual: Boolean,
    onProgress: (label: String, percent: Int) -> Unit = { _, _ -> },
): Int = withContext(Dispatchers.IO) {
    require(enabled.isNotEmpty() && enabled.all { it in setOf("characters", "collections") })
    val root = File(context.filesDir, "character-library").apply { mkdirs() }
    fun request(body: JSONObject) = peer.request("resources", body.put("categories", JSONArray(enabled.toList())))
    val packages = CharacterPackages(root)
    val inventory = localResources(root, enabled)
    val key = "packages." + enabled.sorted().joinToString(".")
    val localHash = inventory.map { it.folder.name }.sorted().joinToString().toByteArray().sha256()
    val first = json("op" to "list", "offset" to 0)
    if (!manual) store.revision(key, localHash)?.let { first.put("knownRevision", it) }
    val listing = request(first)
    val advertised = listing.getJSONArray("categories")
    val shared = (0 until advertised.length()).map { advertised.getString(it) }.toSet()
    check(shared.all { it in enabled })
    if (shared.isEmpty() || listing.optBoolean("unchanged")) return@withContext 0
    request(json("op" to "abort"))
    val local = inventory.filter { category(it.type) in shared }
    val localKeys = local.map { resourceKey(it.type, it.id, it.version) }.toMutableSet()
    val remoteKeys = mutableSetOf<String>()
    val previews = mutableListOf<PackagePreview>()
    val temporary = File(context.cacheDir, "pocket-resources-${UUID.randomUUID()}").apply { check(mkdir()) }
    var added = 0
    try {
        var offset = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val result = if (offset == 0) listing else request(json("op" to "list", "offset" to offset))
            val item = result.optJSONObject("item") ?: break
            check(result.getInt("next") == offset + 1 && offset < 2048)
            offset++
            val type = item.getString("type"); check(category(type) in shared)
            val packageId = item.getString("id")
            val version = item.getString("version")
            val key = resourceKey(type, packageId, version)
            remoteKeys.add(key)
            if (key in localKeys || packages.removed(type, packageId, version)) continue
            val transfer = request(json("op" to "download", "hash" to item.getString("hash")))
            val transferId = transfer.getString("id"); val size = transfer.getLong("size")
            check(size in 1..resourceLimit)
            val file = File(temporary, "download-$offset.petpkg")
            try {
                file.outputStream().buffered().use { output ->
                    var position = 0L
                    onProgress("下载资源包 · $packageId", 0)
                    while (position < size) {
                        currentCoroutineContext().ensureActive()
                        val data = Base64.getDecoder().decode(request(json("op" to "read", "id" to transferId, "offset" to position)).getString("data"))
                        check(data.size.toLong() == minOf(resourceChunk.toLong(), size - position))
                        output.write(data); position += data.size
                        onProgress("下载资源包 · $packageId", ((position * 100L) / size).toInt().coerceIn(0, 100))
                    }
                }
            } finally { request(json("op" to "release", "id" to transferId)) }
            val coroutine = currentCoroutineContext()
            val preview = file.inputStream().use { input -> packages.preview(input, type, { coroutine.ensureActive() }) { image ->
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(image.path, bounds); bounds.outWidth > 0 && bounds.outHeight > 0
            } }
            previews.add(preview)
            file.delete()
            check(packageContentHash(preview.stage) == item.getString("hash")) { "资源包与电脑清单不匹配" }
            val manifest = JSONObject(File(preview.stage, "manifest.json").readText(Charsets.UTF_8))
            check(resourceKey(type, manifest.getString("packageId"), manifest.getString("version")) == key)
            localKeys.add(key)
        }
        validateDependencies(localResources(root, setOf("characters", "collections")).map { it.folder } + previews.map { it.stage }, previews.map { it.stage })
        for (resource in local) {
            currentCoroutineContext().ensureActive()
            if (resourceKey(resource.type, resource.id, resource.version) in remoteKeys) continue
            val file = File(temporary, "upload-${UUID.randomUUID()}.petpkg")
            archiveResource(resource, file)
            val totalSize = file.length().coerceAtLeast(1L)
            val transfer = request(json("op" to "begin", "type" to resource.type, "size" to totalSize))
            val id = transfer.getString("id")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(resourceChunk); var position = 0L
                onProgress("上传资源包 · ${resource.id}", 0)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer); if (count < 0) break
                    val data = Base64.getEncoder().encodeToString(buffer.copyOf(count))
                    val response = request(json("op" to "write", "id" to id, "offset" to position, "data" to data))
                    position += count; check(response.getLong("written") == position)
                    onProgress("上传资源包 · ${resource.id}", ((position * 100L) / totalSize).toInt().coerceIn(0, 100))
                }
            }
            request(json("op" to "finish", "id" to id)); file.delete()
        }
        if (local.any { resourceKey(it.type, it.id, it.version) !in remoteKeys }) {
            added += request(json("op" to "commit")).getInt("added")
        }
        for (preview in previews) { currentCoroutineContext().ensureActive(); packages.install(preview); added++ }
        previews.clear()
        if (added == 0 && shared == enabled && listing.has("revision")) store.remember(key, localHash, listing.getString("revision"))
        added
    } finally {
        previews.forEach(packages::discard)
        temporary.deleteRecursively()
        runCatching { request(json("op" to "abort")) }
    }
}
