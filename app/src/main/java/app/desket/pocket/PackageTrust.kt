package app.desket.pocket

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.json.JSONArray
import org.json.JSONObject

private val keyIdPattern = Regex("[a-z][a-z0-9]*(?:[.-][a-z0-9]+)+")
private fun identifier(value: String): String = value.also {
    check(it.length <= 100 && keyIdPattern.matches(it)) { "发布者或密钥标识无效" }
}

// Validate the original UTF-8 JSON before org.json can coerce values or merge duplicate names.
internal fun strictMetadata(bytes: ByteArray): String {
    check(bytes.size in 1..1024 * 1024) { "资源包元数据大小超限" }
    val text = bytes.decodeToString(throwOnInvalidSequence = true)
    check(!text.startsWith('\uFEFF'))
    JsonReader(text.reader()).use { reader ->
        reader.strictness = Strictness.STRICT
        fun read(depth: Int) {
            check(depth <= 64) { "资源包元数据嵌套过深" }
            when (reader.peek()) {
                JsonToken.BEGIN_OBJECT -> {
                    val names = mutableSetOf<String>()
                    reader.beginObject()
                    while (reader.hasNext()) {
                        check(names.add(reader.nextName())) { "资源包元数据字段重复" }
                        read(depth + 1)
                    }
                    reader.endObject()
                }
                JsonToken.BEGIN_ARRAY -> {
                    reader.beginArray()
                    while (reader.hasNext()) read(depth + 1)
                    reader.endArray()
                }
                JsonToken.STRING, JsonToken.NUMBER, JsonToken.BOOLEAN, JsonToken.NULL -> reader.skipValue()
                else -> error("资源包元数据无效")
            }
        }
        read(0)
        check(reader.peek() == JsonToken.END_DOCUMENT)
    }
    return text
}

private fun base64(text: String, size: Int): ByteArray {
    val bytes = Base64.getDecoder().decode(text)
    check(bytes.size == size && Base64.getEncoder().encodeToString(bytes) == text) { "签名或公钥格式无效" }
    return bytes
}

// Ed25519 SubjectPublicKeyInfo (RFC 8410) followed by the 32-byte raw public key.
private val spkiHeader = byteArrayOf(0x30, 0x2a, 0x30, 5, 6, 3, 0x2b, 0x65, 0x70, 3, 0x21, 0)
private fun spki(pem: String): ByteArray {
    val lines = pem.trim().lines()
    check(lines.size == 3 && lines.first() == "-----BEGIN PUBLIC KEY-----" && lines.last() == "-----END PUBLIC KEY-----") {
        "请选择 Ed25519 公钥"
    }
    val der = base64(lines[1], 44)
    check(der.copyOfRange(0, spkiHeader.size).contentEquals(spkiHeader)) { "公钥类型无效" }
    return der
}

private fun verify(pem: String, payload: ByteArray, signature: ByteArray) {
    val verifier = Ed25519Signer()
    verifier.init(false, Ed25519PublicKeyParameters(spki(pem), spkiHeader.size))
    verifier.update(payload, 0, payload.size)
    check(verifier.verifySignature(signature)) { "签名校验失败，请重新获取资源包" }
}

internal data class PublisherKey(val publisherId: String, val keyId: String, val publicKey: String) {
    val fingerprint = spki(publicKey).sha256()
    init { identifier(publisherId); identifier(keyId) }

    fun descriptor() = json("publisherId" to publisherId, "keyId" to keyId, "publicKey" to publicKey)

    companion object {
        fun parse(value: JSONObject) = PublisherKey(value.getString("publisherId"), value.getString("keyId"), value.getString("publicKey"))
    }
}

internal enum class SignatureStatus { Verified, Signed, MissingKey, Unsigned, Invalid }
internal data class PackageTrust(val status: SignatureStatus, val keyId: String? = null, val key: PublisherKey? = null)
internal data class SignedDirectory(val keyId: String, val payload: ByteArray, val signature: String)

// Release provisioning supplies roots. A GitHub/API adapter supplies the snapshot and revision floor.
internal class PublisherSource(
    val roots: Map<String, String> = emptyMap(),
    val minimumRevision: Long = 0,
    val read: () -> SignedDirectory? = { null },
) {
    fun checkInstalled(folder: File) {
        if (!File(folder, "signature.json").exists()) return
        val store = PackagePublishers(checkNotNull(folder.parentFile), this)
        check(store.inspect(folder).status == SignatureStatus.Verified) { "请在资源包中核对发布者公钥并重新导入" }
    }
}

internal class PackagePublishers(private val root: File, private val source: PublisherSource = PublisherSource()) {
    private val file = File(root, ".publisher-trust.json")
    private val local = linkedMapOf<String, PublisherKey>()
    private val directory = mutableMapOf<String, PublisherKey>()
    private val contentKeys = mutableSetOf<String>()
    private val revoked = mutableSetOf<String>()
    private val blocked = mutableSetOf<String>()

    init {
        source.read()?.let { catalog ->
            val anchor = checkNotNull(source.roots[catalog.keyId]) { "发布者目录签名来源未知" }
            verify(anchor, catalog.payload, base64(catalog.signature, 64))
            val data = JSONObject(strictMetadata(catalog.payload))
            check(data.getString("format") == "desket-publisher-directory" && data.getInt("version") == 1 &&
                data.getLong("revision") >= source.minimumRevision && data.getLong("expiresAt") > System.currentTimeMillis()) {
                "发布者目录已过期或版本无效"
            }
            val entries = data.getJSONArray("keys")
            for (i in 0 until entries.length()) {
                val entry = entries.getJSONObject(i)
                val key = PublisherKey.parse(entry)
                check(directory.put(key.keyId, key) == null)
                val scopes = entry.getJSONArray("scopes")
                check(scopes.length() > 0)
                for (index in 0 until scopes.length()) {
                    when (scopes.getString(index)) {
                        "content" -> contentKeys.add(key.keyId)
                        "plugin" -> Unit
                        else -> error("发布者用途无效")
                    }
                }
            }
            readRevocations(data, blocked)
        }
        if (file.exists()) {
            val data = JSONObject(strictMetadata(file.readBytes()))
            check(data.getString("format") == "pet-package-manager-trust" && data.getInt("version") == 1)
            val entries = data.getJSONArray("keys")
            for (i in 0 until entries.length()) {
                val entry = entries.getJSONObject(i)
                val key = PublisherKey.parse(entry)
                check(directory[key.keyId]?.let { it.publisherId == key.publisherId && it.fingerprint == key.fingerprint } != false) { "发布者密钥冲突" }
                check(local.put(key.keyId, key) == null)
            }
            readRevocations(data, revoked)
        }
    }

    private fun readRevocations(data: JSONObject, output: MutableSet<String>) {
        val ids = data.getJSONArray("revoked")
        for (index in 0 until ids.length()) output.add(identifier(ids.getString(index)))
    }

    fun active() = (local + directory).values.filter { it.keyId !in revoked && it.keyId !in blocked &&
        (it.keyId !in directory || it.keyId in contentKeys) }

    fun inspect(folder: File, supplied: PublisherKey? = null): PackageTrust {
        val manifest = File(folder, "manifest.json").readBytes()
        val publisher = identifier(JSONObject(strictMetadata(manifest)).getString("publisherId"))
        val file = File(folder, "signature.json")
        if (!file.exists()) return PackageTrust(SignatureStatus.Unsigned)
        val sig = JSONObject(strictMetadata(file.readBytes()))
        check(sig.keys().asSequence().all { it in setOf("schemaVersion", "algorithm", "keyId", "signature", "publicKey") } &&
            sig.get("schemaVersion") == 1 && sig.getString("algorithm") == "ed25519") { "签名格式无效" }
        check(sig.get("signature") is String && sig.get("keyId") is String) { "签名格式无效" }
        val signature = base64(sig.getString("signature"), 64)
        val id = identifier(sig.getString("keyId"))
        check(id !in revoked && id !in blocked) { "发布者密钥已撤销" }
        check(id !in directory || id in contentKeys) { "该密钥未获资源签名授权" }
        val trusted = directory[id] ?: local[id]
        val embedded = if (sig.has("publicKey")) PublisherKey(publisher, id, sig.getString("publicKey")) else null
        val key = trusted ?: supplied ?: embedded ?: return PackageTrust(SignatureStatus.MissingKey, id)
        check(key.keyId == id && key.publisherId == publisher && (embedded == null || key.fingerprint == embedded.fingerprint)) {
            "发布者或公钥指纹冲突"
        }
        checkAllowed(key)
        verify(key.publicKey, packageSignedBytes(manifest, File(folder, "files.json").readBytes()), signature)
        return PackageTrust(if (trusted == null) SignatureStatus.Signed else SignatureStatus.Verified, id, key)
    }

    private fun checkAllowed(key: PublisherKey) {
        check((revoked + blocked).none { it == key.keyId || (directory[it] ?: local[it])?.fingerprint == key.fingerprint }) {
            "发布者密钥已撤销"
        }
    }

    fun trust(key: PublisherKey) {
        checkAllowed(key)
        val previous = directory[key.keyId] ?: local[key.keyId]
        if (previous != null) {
            check(previous.publisherId == key.publisherId && previous.fingerprint == key.fingerprint) { "发布者密钥冲突" }
            return
        }
        local[key.keyId] = key
        save()
    }

    fun revoke(id: String) {
        check(id in local || id in directory)
        revoked.add(id)
        save()
    }

    private fun save() {
        val data = json("format" to "pet-package-manager-trust", "version" to 1,
            "keys" to JSONArray(local.values.map { it.descriptor() }), "revoked" to JSONArray(revoked))
        val bytes = data.toString().toByteArray(Charsets.UTF_8)
        check(bytes.size <= 1024 * 1024) { "信任列表已满" }
        val temp = File.createTempFile(".trust-", ".tmp", root)
        try {
            FileOutputStream(temp).use { it.write(bytes); it.fd.sync() }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temp.delete() }
    }
}
