package app.desket.pocket

import android.content.Context
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private const val resourceChunk = 512 * 1024
private const val resourceLimit = 512L * 1024 * 1024
private const val resumeTtlMs = 24L * 60 * 60 * 1000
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

internal fun packageSignedBytes(manifest: ByteArray, index: ByteArray): ByteArray {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { output ->
        output.writeBytes("pet-platform-package-v4\u0000")
        for (data in listOf(manifest, index)) {
            output.writeLong(data.size.toLong())
            output.write(data)
        }
    }
    return bytes.toByteArray()
}

internal fun packageContentHash(folder: File): String = packageSignedBytes(
    File(folder, "manifest.json").readBytes(), File(folder, "files.json").readBytes(),
).sha256()

private fun fileSha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

internal fun validateDependencies(folders: List<File>, incoming: List<File>) {
    val manifests = folders.map { JSONObject(File(it, "manifest.json").readText(Charsets.UTF_8)) }
    for (manifest in incoming.map { JSONObject(File(it, "manifest.json").readText(Charsets.UTF_8)) }) {
        val dependencies = manifest.getJSONArray("dependencies")
        for (index in 0 until dependencies.length()) {
            val dependency = dependencies.getJSONObject(index)
            if (dependency.optBoolean("optional")) continue
            check(manifests.indices.any { idx ->
                val candidate = manifests[idx]
                candidate.getString("packageType") == dependency.getString("packageType") &&
                candidate.getString("packageId") == dependency.getString("packageId") &&
                (!dependency.has("publisherId") || candidate.getString("publisherId") == dependency.getString("publisherId")) &&
                supportsVersion(candidate.getString("version"), dependency.getString("range")) &&
                (!dependency.has("sha256") || packageContentHash(folders[idx]) == dependency.getString("sha256"))
            }) { "缺少资源包必需的角色依赖" }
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
    val tmp = File(target.parentFile, "${target.name}.tmp")
    ZipOutputStream(tmp.outputStream().buffered(256 * 1024)).use { zip ->
        zip.setLevel(java.util.zip.Deflater.BEST_SPEED)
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
    check(tmp.length() in 1..resourceLimit)
    if (target.exists()) target.delete()
    check(tmp.renameTo(target)) { "暂存上传资源包失败" }
}

private fun pruneStaleCache(dir: File) {
    val cutoff = System.currentTimeMillis() - resumeTtlMs
    dir.listFiles().orEmpty().forEach { file ->
        if (file.lastModified() < cutoff) file.deleteRecursively()
    }
}

private fun localBlobMap(root: File, enabled: Set<String>): Map<String, File> {
    val map = HashMap<String, File>()
    for (resource in localResources(root, enabled)) {
        val indexFile = File(resource.folder, "files.json")
        if (!indexFile.isFile) continue
        val rows = runCatching { JSONArray(indexFile.readText(Charsets.UTF_8)) }.getOrNull() ?: continue
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val sha = row.optString("sha256")
            val rel = row.optString("path")
            if (sha.length == 64 && rel.startsWith("payload/") && sha !in map) {
                val f = File(resource.folder, rel)
                if (f.isFile) map[sha] = f
            }
        }
    }
    return map
}

private fun safePayloadPath(raw: String): String {
    val norm = raw.replace('\\', '/')
    require(
        norm.startsWith("payload/") && !norm.startsWith("/") && !norm.contains('\u0000') &&
            norm.split('/').none { it.isEmpty() || it == "." || it == ".." },
    ) { "资源路径无效" }
    return norm
}

// Request only objects from the index covered by the advertised v4 content hash.
private fun objectIndex(manifest: ByteArray, files: ByteArray, type: String, hash: String): JSONArray {
    check(packageSignedBytes(manifest, files).sha256() == hash) { "资源包清单摘要不匹配" }
    val metadata = JSONObject(strictMetadata(manifest))
    check(metadata.getString("packageType") == type) { "资源包类型不匹配" }
    check(metadata.getJSONObject("fileIndex").getString("sha256") == files.sha256()) { "文件索引摘要不匹配" }
    val rows = JSONArray(strictMetadata(files))
    check(rows.length() in 1..10_000) { "资源包文件数量无效" }
    var total = 0L
    val paths = mutableSetOf<String>()
    val shaPattern = Regex("[a-f0-9]{64}")
    for (i in 0 until rows.length()) {
        val row = rows.getJSONObject(i)
        val bytes = row.getLong("bytes")
        check(paths.add(safePayloadPath(row.getString("path")).lowercase()) && row.getString("sha256").matches(shaPattern) &&
            bytes in 0..64L * 1024 * 1024 && total + bytes <= resourceLimit) { "文件索引或文件大小无效" }
        total += bytes
    }
    return rows
}

private suspend fun syncResourcesByObjects(
    root: File,
    packages: CharacterPackages,
    peer: PocketPeer,
    shared: Set<String>,
    local: List<LocalResource>,
    localKeys: MutableSet<String>,
    remoteItems: List<JSONObject>,
    remoteKeys: Set<String>,
    request: (JSONObject) -> JSONObject,
    onProgress: (label: String, percent: Int) -> Unit,
): Int {
    val coroutine = currentCoroutineContext()
    var added = 0
    val localBlobs = localBlobMap(root, setOf("characters", "collections")).toMutableMap()
    val sem = Semaphore(4)

    for (item in remoteItems.sortedBy { it.getString("type") }) {
        coroutine.ensureActive()
        val type = item.getString("type")
        val packageId = item.getString("id")
        val version = item.getString("version")
        val contentHash = item.getString("hash")
        val itemKey = resourceKey(type, packageId, version)
        if (category(type) !in shared || itemKey in localKeys || packages.removed(type, packageId, version)) continue
        val plan = request(json("op" to "plan", "hash" to contentHash))
        val manifestBytes = Base64.getDecoder().decode(plan.getString("manifest"))
        val filesBytes = Base64.getDecoder().decode(plan.getString("files"))
        val rows = objectIndex(manifestBytes, filesBytes, type, contentHash)
        val sigBytes = plan.optString("signature", "").takeIf { it.isNotEmpty() }?.let { Base64.getDecoder().decode(it) }
        val stage = File(root, ".sync-obj-$contentHash-${java.util.UUID.randomUUID()}")
        stage.mkdirs()
        try {
            File(stage, "manifest.json").writeBytes(manifestBytes)
            File(stage, "files.json").writeBytes(filesBytes)
            if (sigBytes != null) File(stage, "signature.json").writeBytes(sigBytes)
            val pathsBySha = linkedMapOf<String, MutableList<String>>()
            val bytesBySha = HashMap<String, Long>()
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val rel = safePayloadPath(row.getString("path"))
                val sha = row.getString("sha256")
                val bytes = row.getLong("bytes")
                pathsBySha.getOrPut(sha) { mutableListOf() }.add(rel)
                bytesBySha[sha] = bytes
            }
            val missing = mutableListOf<String>()
            for ((sha, rels) in pathsBySha) {
                val existing = localBlobs[sha]
                if (existing != null && existing.isFile) {
                    for (rel in rels) {
                        val dest = File(stage, rel)
                        dest.parentFile?.mkdirs()
                        existing.copyTo(dest, overwrite = true)
                    }
                } else {
                    missing.add(sha)
                }
            }
            val done = java.util.concurrent.atomic.AtomicInteger(0)
            val total = missing.size.coerceAtLeast(1)
            if (missing.isNotEmpty()) {
                coroutineScope {
                    missing.map { sha ->
                        async(Dispatchers.IO) {
                            sem.withPermit {
                                coroutine.ensureActive()
                                val rels = pathsBySha.getValue(sha)
                                val firstDest = File(stage, rels.first())
                                peer.downloadObject(contentHash, sha, bytesBySha.getValue(sha), firstDest)
                                for (rel in rels.drop(1)) {
                                    val dup = File(stage, rel)
                                    dup.parentFile?.mkdirs()
                                    firstDest.copyTo(dup, overwrite = true)
                                }
                                onProgress("下载资源 $packageId", (done.incrementAndGet() * 100) / total)
                            }
                        }
                    }.awaitAll()
                }
            }
            packages.installStagedObjects(stage, type, contentHash)
            localKeys.add(itemKey)
            added++
        } catch (err: Exception) {
            stage.deleteRecursively()
            throw err
        }
    }

    for (resource in local.sortedBy { it.type }) {
        coroutine.ensureActive()
        if (resourceKey(resource.type, resource.id, resource.version) in remoteKeys) continue
        val manifestBytes = File(resource.folder, "manifest.json").readBytes()
        val filesBytes = File(resource.folder, "files.json").readBytes()
        val sigFile = File(resource.folder, "signature.json")
        val contentHash = packageContentHash(resource.folder)
        val prepReq = json(
            "op" to "missing",
            "type" to resource.type,
            "hash" to contentHash,
            "manifest" to Base64.getEncoder().encodeToString(manifestBytes),
            "files" to Base64.getEncoder().encodeToString(filesBytes),
        )
        if (sigFile.isFile) prepReq.put("signature", Base64.getEncoder().encodeToString(sigFile.readBytes()))
        val prep = request(prepReq)
        val transferId = prep.getString("id")
        val missing = prep.getJSONArray("missing").strings()
        if (missing.isNotEmpty()) {
            val rows = JSONArray(filesBytes.toString(Charsets.UTF_8))
            val fileBySha = HashMap<String, Pair<File, Long>>()
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val sha = row.getString("sha256")
                if (sha !in fileBySha) {
                    fileBySha[sha] = File(resource.folder, safePayloadPath(row.getString("path"))) to row.getLong("bytes")
                }
            }
            val done = java.util.concurrent.atomic.AtomicInteger(0)
            val total = missing.size.coerceAtLeast(1)
            coroutineScope {
                missing.map { sha ->
                    async(Dispatchers.IO) {
                        sem.withPermit {
                            coroutine.ensureActive()
                            val (file, size) = fileBySha.getValue(sha)
                            peer.uploadObject(transferId, sha, file, size)
                            onProgress("上传资源 ${resource.id}", (done.incrementAndGet() * 100) / total)
                        }
                    }
                }.awaitAll()
            }
        }
        val commit = request(json("op" to "commit-objects", "id" to transferId))
        added += commit.optInt("added", 0)
    }
    return added
}

internal suspend fun syncResources(
    context: Context,
    peer: PocketPeer,
    enabled: Set<String>,
    store: PeerStore,
    manual: Boolean,
    supportsObjects: Boolean = false,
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

    val local = inventory.filter { category(it.type) in shared }
    val localKeys = local.map { resourceKey(it.type, it.id, it.version) }.toMutableSet()
    val remoteKeys = mutableSetOf<String>()
    val previews = mutableListOf<PackagePreview>()
    val pendingArchives = mutableMapOf<String, File>()
    val resumeDir = File(context.cacheDir, "pocket-resources-resume/" + peer.fingerprint).apply { mkdirs(); pruneStaleCache(this) }
    var added = 0
    val coroutine = currentCoroutineContext()

    try {
        if (supportsObjects) {
            val remoteItems = mutableListOf<JSONObject>()
            var off = 0
            while (true) {
                coroutine.ensureActive()
                val res = if (off == 0) listing else request(json("op" to "list", "offset" to off))
                val item = res.optJSONObject("item") ?: break
                check(res.getInt("next") == off + 1 && off < 2048)
                off++
                val type = item.getString("type"); check(category(type) in shared)
                val packageId = item.getString("id")
                val version = item.getString("version")
                val contentHash = item.getString("hash")
                require(contentHash.matches(Regex("[a-f0-9]{64}"))) { "资源摘要无效" }
                val itemKey = resourceKey(type, packageId, version)
                val installed = local.firstOrNull { resourceKey(it.type, it.id, it.version) == itemKey }
                if (installed != null) check(packageContentHash(installed.folder) == contentHash) { "同版本资源内容不同，请核对 $packageId" }
                remoteKeys.add(itemKey)
                remoteItems.add(item)
            }
            val count = syncResourcesByObjects(
                root = root,
                packages = packages,
                peer = peer,
                shared = shared,
                local = local,
                localKeys = localKeys,
                remoteItems = remoteItems,
                remoteKeys = remoteKeys,
                request = ::request,
                onProgress = onProgress,
            )
            if (count == 0 && shared == enabled && listing.has("revision")) {
                store.remember(key, localHash, listing.getString("revision"))
            }
            return@withContext count
        }
        // 1. Download missing packages with binary HTTP Range resume (fallback to legacy chunked read)
        var offset = 0
        while (true) {
            coroutine.ensureActive()
            val result = if (offset == 0) listing else request(json("op" to "list", "offset" to offset))
            val item = result.optJSONObject("item") ?: break
            check(result.getInt("next") == offset + 1 && offset < 2048)
            offset++
            val type = item.getString("type"); check(category(type) in shared)
            val packageId = item.getString("id")
            val version = item.getString("version")
            val contentHash = item.getString("hash")
            require(contentHash.matches(Regex("[a-f0-9]{64}"))) { "资源摘要无效" }
            val itemKey = resourceKey(type, packageId, version)
            val installed = local.firstOrNull { resourceKey(it.type, it.id, it.version) == itemKey }
            if (installed != null) check(packageContentHash(installed.folder) == contentHash) { "同版本资源内容不同，请核对 $packageId" }
            remoteKeys.add(itemKey)
            if (itemKey in localKeys || packages.removed(type, packageId, version)) continue

            val transfer = request(json("op" to "download", "hash" to contentHash))
            val transferId = transfer.getString("id")
            val size = transfer.getLong("size")
            val archiveSha = transfer.optString("archiveSha256", "").takeIf { it.length == 64 }
            val supportsStream = transfer.optBoolean("stream", false)
            check(size in 1..resourceLimit)

            val partFile = File(resumeDir, "dl-$contentHash.petpkg.part")
            val metaFile = File(resumeDir, "dl-$contentHash.meta")
            val expectedMeta = "${archiveSha.orEmpty()}:$size"
            var resumeOffset = 0L
            if (partFile.exists() && metaFile.exists() && metaFile.readText(Charsets.UTF_8) == expectedMeta) {
                val existingLen = partFile.length()
                if (existingLen in 1..size) resumeOffset = existingLen
            }
            if (resumeOffset == 0L) {
                if (partFile.exists()) partFile.delete()
                metaFile.writeText(expectedMeta, Charsets.UTF_8)
            }

            if (supportsStream) {
                val alreadyComplete = resumeOffset == size && (archiveSha == null || fileSha256(partFile) == archiveSha)
                if (!alreadyComplete) {
                    if (resumeOffset == size) {
                        partFile.delete()
                        resumeOffset = 0L
                    }
                    val finalLen = peer.downloadFile(
                        id = transferId,
                        target = partFile,
                        offset = resumeOffset,
                        expectedEtag = archiveSha,
                        totalSize = size,
                        onCheckActive = { coroutine.ensureActive() },
                        onProgress = { bytes ->
                            onProgress("下载资源包 $packageId", ((bytes * 100L) / size).toInt().coerceIn(0, 100))
                        },
                    )
                    check(finalLen == size) { "资源包下载未完成，稍后将继续续传" }
                }
                if (archiveSha != null && fileSha256(partFile) != archiveSha) {
                    partFile.delete()
                    metaFile.delete()
                    error("下载的资源包校验不匹配，请重试")
                }
            } else {
                // Legacy JSON Base64 chunked download with block-aligned resume
                val aligned = (resumeOffset / resourceChunk) * resourceChunk
                if (partFile.exists() && partFile.length() != aligned) {
                    RandomAccessFile(partFile, "rw").use { it.setLength(aligned) }
                }
                FileOutputStream(partFile, aligned > 0L).buffered().use { output ->
                    var position = aligned
                    onProgress("下载资源包 $packageId", ((position * 100L) / size).toInt().coerceIn(0, 100))
                    while (position < size) {
                        coroutine.ensureActive()
                        val data = Base64.getDecoder().decode(
                            request(json("op" to "read", "id" to transferId, "offset" to position)).getString("data")
                        )
                        check(data.size.toLong() == minOf(resourceChunk.toLong(), size - position))
                        output.write(data)
                        position += data.size
                        onProgress("下载资源包 $packageId", ((position * 100L) / size).toInt().coerceIn(0, 100))
                    }
                }
            }

            val preview = packages.previewFile(partFile, type, { coroutine.ensureActive() }) { image ->
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(image.path, bounds); bounds.outWidth > 0 && bounds.outHeight > 0
            }
            previews.add(preview)
            metaFile.delete()
            runCatching { request(json("op" to "release", "id" to transferId)) }
            check(packageContentHash(preview.stage) == contentHash) { "资源包与电脑清单不匹配" }
            val manifest = JSONObject(File(preview.stage, "manifest.json").readText(Charsets.UTF_8))
            check(resourceKey(type, manifest.getString("packageId"), manifest.getString("version")) == itemKey)
            pendingArchives[preview.entry.key] = partFile
            localKeys.add(itemKey)
        }

        validateDependencies(
            localResources(root, setOf("characters", "collections")).map { it.folder } + previews.map { it.stage },
            previews.map { it.stage },
        )

        // 2. Upload local packages missing on desktop with binary PUT + X-Upload-Offset resume
        var uploadedAny = false
        for (resource in local) {
            coroutine.ensureActive()
            if (resourceKey(resource.type, resource.id, resource.version) in remoteKeys) continue
            val archiveFile = File(resumeDir, "up-${resource.folder.name}.petpkg")
            val shaFile = File(resumeDir, "up-${resource.folder.name}.sha256")
            if (!archiveFile.exists() || !shaFile.exists() || archiveFile.length() <= 0L) {
                archiveResource(resource, archiveFile)
                shaFile.writeText(fileSha256(archiveFile), Charsets.UTF_8)
            }
            val totalSize = archiveFile.length().coerceAtLeast(1L)
            val archiveSha = shaFile.readText(Charsets.UTF_8).trim()
            val transfer = request(json("op" to "begin", "type" to resource.type, "size" to totalSize, "sha256" to archiveSha))
            val id = transfer.getString("id")
            var serverWritten = transfer.optLong("written", 0L).coerceIn(0L, totalSize)
            val supportsStream = transfer.optBoolean("stream", false)

            if (serverWritten < totalSize) {
                if (supportsStream) {
                    var attempts = 0
                    while (serverWritten < totalSize) {
                        attempts++
                        try {
                            serverWritten = peer.uploadFile(
                                id = id,
                                source = archiveFile,
                                offset = serverWritten,
                                totalSize = totalSize,
                                onCheckActive = { coroutine.ensureActive() },
                                onProgress = { bytes ->
                                    onProgress("上传资源包 ${resource.id}", ((bytes * 100L) / totalSize).toInt().coerceIn(0, 100))
                                },
                            )
                        } catch (mismatch: PocketPeer.UploadOffsetMismatchException) {
                            if (attempts >= 2) throw mismatch
                            serverWritten = mismatch.serverWritten.coerceIn(0L, totalSize)
                        }
                    }
                } else {
                    // Legacy JSON Base64 chunked upload from serverWritten offset
                    archiveFile.inputStream().use { input ->
                        if (serverWritten > 0L) input.channel.position(serverWritten)
                        val buffer = ByteArray(resourceChunk)
                        var position = serverWritten
                        onProgress("上传资源包 ${resource.id}", ((position * 100L) / totalSize).toInt().coerceIn(0, 100))
                        while (position < totalSize) {
                            coroutine.ensureActive()
                            val count = input.read(buffer); if (count < 0) break
                            val data = Base64.getEncoder().encodeToString(buffer.copyOf(count))
                            val response = request(json("op" to "write", "id" to id, "offset" to position, "data" to data))
                            position += count; check(response.getLong("written") == position)
                            onProgress("上传资源包 ${resource.id}", ((position * 100L) / totalSize).toInt().coerceIn(0, 100))
                        }
                    }
                }
            }
            request(json("op" to "finish", "id" to id))
            archiveFile.delete()
            shaFile.delete()
            uploadedAny = true
        }
        if (uploadedAny) {
            added += request(json("op" to "commit")).getInt("added")
        }
        for (preview in previews.sortedBy { it.type }) {
            coroutine.ensureActive()
            val archive = pendingArchives.getValue(preview.entry.key)
            packages.install(preview, trustedSync = true)
            archive.delete()
            added++
        }
        previews.clear()
        if (added == 0 && shared == enabled && listing.has("revision")) {
            store.remember(key, localHash, listing.getString("revision"))
        }
        added
    } finally {
        previews.forEach(packages::discard)
    }
}

internal class ReceivingPackages(context: Context) {
    private data class Transfer(val file: File, val type: String, val size: Long, val sha: String, var preview: PackagePreview? = null)
    private data class ObjectTransfer(
        val id: String,
        val hash: String,
        val type: String,
        val dir: File,
        val expectedBySha: Map<String, Long>,
        val pathsBySha: Map<String, List<String>>,
        val present: MutableSet<String>,
    )
    private val mutex = Mutex()
    private val root = File(context.filesDir, "character-library").apply { mkdirs() }
    private val library = CharacterPackages(root)
    private val directory = File(context.cacheDir, "receiving-" + java.util.UUID.randomUUID()).apply { mkdirs() }
    private val uploads = mutableMapOf<String, Transfer>()
    private val downloads = mutableMapOf<String, Transfer>()
    private val objectUploads = java.util.concurrent.ConcurrentHashMap<String, ObjectTransfer>()

    suspend fun close() = mutex.withLock {
        uploads.values.forEach { it.preview?.let(library::discard) }
        objectUploads.values.forEach { it.dir.deleteRecursively() }
        objectUploads.clear()
        directory.deleteRecursively()
    }

    suspend fun request(body: JSONObject, allowed: Set<String>): JSONObject = mutex.withLock {
        currentCoroutineContext().ensureActive()
        val scopes = allowed.intersect(body.getJSONArray("categories").strings().toSet())
        val id = body.optString("id")
        when (body.getString("op")) {
            "plan" -> {
                val hash = body.getString("hash")
                val item = localResources(root, scopes).first { packageContentHash(it.folder) == hash }
                val manifestBytes = File(item.folder, "manifest.json").readBytes()
                val filesBytes = File(item.folder, "files.json").readBytes()
                val sigFile = File(item.folder, "signature.json")
                val rows = JSONArray(filesBytes.toString(Charsets.UTF_8))
                val out = json(
                    "hash" to hash,
                    "type" to item.type,
                    "manifest" to Base64.getEncoder().encodeToString(manifestBytes),
                    "files" to Base64.getEncoder().encodeToString(filesBytes),
                    "items" to rows,
                )
                if (sigFile.isFile) out.put("signature", Base64.getEncoder().encodeToString(sigFile.readBytes()))
                out
            }
            "missing" -> {
                val type = body.getString("type")
                val hash = body.getString("hash")
                require(category(type) in scopes && hash.matches(Regex("[a-f0-9]{64}")))
                val manifestBytes = Base64.getDecoder().decode(body.getString("manifest"))
                val filesBytes = Base64.getDecoder().decode(body.getString("files"))
                require(manifestBytes.size <= 1024 * 1024 && filesBytes.size <= 1024 * 1024)
                val rows = objectIndex(manifestBytes, filesBytes, type, hash)
                val tid = java.util.UUID.randomUUID().toString()
                val dir = File(directory, "obj-$tid").apply { mkdirs() }
                File(dir, "manifest.json").writeBytes(manifestBytes)
                File(dir, "files.json").writeBytes(filesBytes)
                body.optString("signature", "").takeIf { it.isNotEmpty() }?.let {
                    File(dir, "signature.json").writeBytes(Base64.getDecoder().decode(it))
                }
                val expectedBySha = HashMap<String, Long>()
                val pathsBySha = linkedMapOf<String, MutableList<String>>()
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    val rel = safePayloadPath(row.getString("path"))
                    val sha = row.getString("sha256")
                    val bytes = row.getLong("bytes")
                    expectedBySha[sha] = bytes
                    pathsBySha.getOrPut(sha) { mutableListOf() }.add(rel)
                }
                val existing = localBlobMap(root, setOf("characters", "collections"))
                val present = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
                val missing = JSONArray()
                for ((sha, rels) in pathsBySha) {
                    val localFile = existing[sha]
                    if (localFile != null && localFile.isFile) {
                        for (rel in rels) {
                            val dst = File(dir, rel)
                            dst.parentFile?.mkdirs()
                            localFile.copyTo(dst, overwrite = true)
                        }
                        present.add(sha)
                    } else {
                        missing.put(sha)
                    }
                }
                objectUploads[tid] = ObjectTransfer(tid, hash, type, dir, expectedBySha, pathsBySha, present)
                json("id" to tid, "missing" to missing)
            }
            "commit-objects" -> {
                val transfer = objectUploads[id] ?: error("对象传输会话无效")
                require(category(transfer.type) in scopes)
                check(transfer.present.size == transfer.expectedBySha.size) { "仍有未完成的文件对象" }
                objectUploads.remove(id)
                try {
                    val manifest = JSONObject(File(transfer.dir, "manifest.json").readText(Charsets.UTF_8))
                    if (library.removed(transfer.type, manifest.getString("packageId"), manifest.getString("version"))) {
                        transfer.dir.deleteRecursively()
                        return@withLock json("added" to 0, "pending" to 0)
                    }
                    library.installStagedObjects(transfer.dir, transfer.type, transfer.hash)
                    json("added" to 1, "pending" to 0)
                } catch (err: Exception) {
                    transfer.dir.deleteRecursively()
                    throw err
                }
            }
            "list" -> {
                val items = localResources(root, scopes).sortedBy { it.folder.name }
                val offset = body.getInt("offset")
                require(offset in 0..2048)
                val revision = items.joinToString { it.folder.name }.toByteArray().sha256()
                val result = json("categories" to JSONArray(scopes.toList()), "revision" to revision)
                if (offset == 0 && revision == body.optString("knownRevision")) return@withLock result.put("unchanged", true)
                items.getOrNull(offset)?.let { item ->
                    result.put("item", json("id" to item.id, "type" to item.type, "version" to item.version, "hash" to packageContentHash(item.folder)))
                    result.put("next", offset + 1)
                }
                result
            }
            "download" -> {
                val item = localResources(root, scopes).first { packageContentHash(it.folder) == body.getString("hash") }
                val key = java.util.UUID.randomUUID().toString()
                val file = File(directory, key)
                downloads.values.forEach { it.file.delete() }
                downloads.clear()
                archiveResource(item, file)
                val sha = fileSha256(file)
                downloads[key] = Transfer(file, item.type, file.length(), sha)
                json("id" to key, "size" to file.length(), "stream" to true, "archiveSha256" to sha)
            }
            "release" -> { downloads.remove(id)?.file?.delete(); json("ok" to true) }
            "begin" -> {
                val size = body.getLong("size")
                val type = body.getString("type")
                val sha = body.getString("sha256")
                require(category(type) in scopes && size in 1..resourceLimit && sha.matches(Regex("[a-f0-9]{64}")))
                val previous = uploads.entries.firstOrNull { it.value.sha == sha && it.value.size == size && it.value.type == type }
                val key = previous?.key ?: java.util.UUID.randomUUID().toString()
                if (previous == null) {
                    require(uploads.size < 64 && uploads.values.sumOf { it.size } + size <= resourceLimit)
                    uploads[key] = Transfer(File(directory, key), type, size, sha)
                }
                json("id" to key, "written" to uploads.getValue(key).file.length(), "size" to size, "stream" to true)
            }
            "finish" -> {
                val item = uploads.getValue(id)
                require(category(item.type) in scopes && item.file.length() == item.size)
                if (fileSha256(item.file) != item.sha) {
                    item.file.delete()
                    error("资源校验失败")
                }
                val job = currentCoroutineContext()
                if (item.preview == null) item.preview = library.previewFile(item.file, item.type, { job.ensureActive() }) { image ->
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(image.path, bounds)
                    bounds.outWidth > 0 && bounds.outHeight > 0
                }
                json("ok" to true)
            }
            "commit" -> {
                val batch = uploads.filterValues { category(it.type) in scopes && it.preview != null }
                val stages = batch.values.map { checkNotNull(it.preview).stage }
                validateDependencies(localResources(root, setOf("characters", "collections")).map { it.folder } + stages, stages)
                var added = 0
                for ((key, item) in batch.entries.sortedBy { it.value.type }) {
                    val preview = checkNotNull(item.preview)
                    val manifest = JSONObject(File(preview.stage, "manifest.json").readText(Charsets.UTF_8))
                    currentCoroutineContext().ensureActive()
                    if (library.removed(item.type, manifest.getString("packageId"), manifest.getString("version"))) library.discard(preview)
                    else { library.install(preview, trustedSync = true); added++ }
                    item.file.delete()
                    uploads.remove(key)
                }
                json("added" to added, "pending" to 0)
            }
            else -> error("无效的资源操作")
        }
    }

    /** Serves or receives a single content-addressed blob concurrently without holding a global lock. */
    suspend fun streamObject(
        query: Map<String, String>,
        method: String,
        headers: Map<String, String>,
        input: java.io.InputStream,
        output: java.io.OutputStream,
        allowed: Set<String>,
    ): JSONObject? {
        val sha = query["sha"].orEmpty()
        require(sha.matches(Regex("[a-f0-9]{64}"))) { "对象摘要无效" }
        if (method == "GET") {
            val hash = query["hash"].orEmpty()
            require(hash.matches(Regex("[a-f0-9]{64}"))) { "资源包标识无效" }
            val item = localResources(root, allowed).first { packageContentHash(it.folder) == hash }
            val rows = JSONArray(File(item.folder, "files.json").readText(Charsets.UTF_8))
            var target: File? = null
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                if (row.optString("sha256") == sha) {
                    target = File(item.folder, safePayloadPath(row.getString("path")))
                    break
                }
            }
            val file = checkNotNull(target?.takeIf { it.isFile }) { "文件对象缺失" }
            val head = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: ${file.length()}\r\nConnection: close\r\nETag: \"$sha\"\r\n\r\n"
            output.write(head.toByteArray())
            file.inputStream().use { it.copyTo(output, 256 * 1024) }
            output.flush()
            return null
        }
        val id = query["id"].orEmpty()
        val transfer = objectUploads[id] ?: error("对象传输会话无效")
        require(category(transfer.type) in allowed)
        val expectedBytes = transfer.expectedBySha[sha] ?: error("未知的文件对象")
        val rels = transfer.pathsBySha[sha] ?: error("未知的文件对象")
        val contentLength = headers["content-length"]?.toLongOrNull() ?: error("缺少长度头")
        require(contentLength == expectedBytes) { "对象长度不匹配" }
        val tmp = File(transfer.dir, ".blob-$sha-${java.util.UUID.randomUUID()}")
        val md = MessageDigest.getInstance("SHA-256")
        try {
            FileOutputStream(tmp).buffered(256 * 1024).use { out ->
                val buffer = ByteArray(256 * 1024)
                var remaining = expectedBytes
                while (remaining > 0) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    check(count > 0)
                    md.update(buffer, 0, count)
                    out.write(buffer, 0, count)
                    remaining -= count
                }
            }
            val actual = md.digest().joinToString("") { "%02x".format(it) }
            check(actual == sha) { "对象校验失败" }
            val firstDest = File(transfer.dir, rels.first())
            firstDest.parentFile?.mkdirs()
            if (firstDest.exists()) firstDest.delete()
            check(tmp.renameTo(firstDest))
            for (rel in rels.drop(1)) {
                val dup = File(transfer.dir, rel)
                dup.parentFile?.mkdirs()
                firstDest.copyTo(dup, overwrite = true)
            }
            transfer.present.add(sha)
            return json("sha256" to sha, "bytes" to expectedBytes, "complete" to true)
        } catch (err: Exception) {
            tmp.delete()
            throw err
        }
    }

    suspend fun stream(id: String, method: String, headers: Map<String, String>, input: java.io.InputStream,
        output: java.io.OutputStream): JSONObject? = mutex.withLock {
        if (method == "GET") {
            val item = downloads.getValue(id)
            val offset = headers["range"]?.removePrefix("bytes=")?.removeSuffix("-")?.toLong() ?: 0L
            require(offset in 0 until item.size)
            val response = if (offset > 0) "206 Partial Content\r\nContent-Range: bytes $offset-" + (item.size - 1) + "/" + item.size else "200 OK"
            val head = "HTTP/1.1 $response\r\nContent-Type: application/octet-stream\r\nContent-Length: " + (item.size - offset) +
                "\r\nConnection: close\r\nAccept-Ranges: bytes\r\nETag: \"" + item.sha + "\"\r\n\r\n"
            output.write(head.toByteArray())
            item.file.inputStream().use { file ->
                file.channel.position(offset)
                file.copyTo(output, 256 * 1024)
            }
            output.flush()
            return@withLock null
        }
        val item = uploads.getValue(id)
        val offset = headers.getValue("x-upload-offset").toLong()
        require(method == "PUT" && headers["content-type"] == "application/octet-stream" && item.preview == null)
        require(offset == item.file.length() && headers.getValue("content-length").toLong() == item.size - offset)
        FileOutputStream(item.file, true).buffered(256 * 1024).use { file ->
            val buffer = ByteArray(128 * 1024)
            var remaining = item.size - offset
            while (remaining > 0) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                check(count > 0)
                file.write(buffer, 0, count)
                remaining -= count
            }
        }
        json("written" to item.file.length(), "complete" to true)
    }
}
