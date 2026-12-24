package app.desket.pocket

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PackageTrustTest {
    @get:Rule val folder = TemporaryFolder()
    private val pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val pem = "-----BEGIN PUBLIC KEY-----\n" + Base64.getEncoder().encodeToString(pair.public.encoded) + "\n-----END PUBLIC KEY-----\n"
    private val signer = PublisherKey("example.author", "example.key", pem)

    private fun sign(bytes: ByteArray) = Base64.getEncoder().encodeToString(Signature.getInstance("Ed25519").run {
        initSign(pair.private)
        update(bytes)
        sign()
    })

    private fun archive(signed: Boolean = true, attachKey: Boolean = true, corrupted: Boolean = false): ByteArrayInputStream {
        val payload = linkedMapOf(
            "payload/collection.json" to json("format" to "desket-collection-package", "version" to 1,
                "collectionId" to "example.group", "name" to "Example",
                "members" to JSONArray().put(json("characterId" to "example.role")),
                "entrypoints" to json("relations" to "payload/relations.json")).toString().toByteArray(),
            "payload/relations.json" to json("collectionId" to "example.group").toString().toByteArray(),
        )
        val files = JSONArray(payload.map { (path, data) ->
            json("path" to path, "bytes" to data.size, "sha256" to data.sha256())
        }).toString().toByteArray()
        val manifest = json("packageFormatVersion" to 4, "packageType" to "collection", "contentKind" to "collection",
            "name" to "Example", "version" to "1.0.0", "publisherId" to signer.publisherId, "packageId" to "example.group",
            "license" to "MIT", "host" to "*", "contentManifest" to "payload/collection.json", "dependencies" to JSONArray(),
            "fileIndex" to json("path" to "files.json", "sha256" to files.sha256())).toString().toByteArray()
        payload["manifest.json"] = manifest
        payload["files.json"] = files
        if (signed) {
            val signature = sign(packageSignedBytes(manifest, files))
            val data = json("algorithm" to "ed25519", "schemaVersion" to 1, "keyId" to signer.keyId,
                "signature" to if (corrupted) sign(files) else signature)
            if (attachKey) data.put("publicKey", pem)
            payload["signature.json"] = data.toString().toByteArray()
        }
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((name, data) in payload) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return bytes.toByteArray().inputStream()
    }

    @Test fun objectSyncUsesV4HashAndPreservesTheArchiveInstallationKey() {
        val root = folder.newFolder()
        val library = CharacterPackages(root)
        val fixture = archive(signed = false).readBytes()
        fun stage() = library.preview(fixture.inputStream()) { false }
        val first = stage()
        val hash = packageContentHash(first.stage)
        assertThrows(IllegalStateException::class.java) {
            library.installStagedObjects(first.stage, "collection", first.entry.key)
        }
        val installed = library.installStagedObjects(first.stage, "collection", hash)
        assertEquals(first.entry.key, installed.key)
        assertEquals(hash, packageContentHash(root.resolve(installed.key)))
        assertEquals(installed, library.installStagedObjects(stage().stage, "collection", hash))
        val broken = stage()
        broken.stage.resolve("payload/relations.json").writeText("{}")
        assertThrows(IllegalStateException::class.java) {
            library.installStagedObjects(broken.stage, "collection", hash)
        }
        assertEquals(1, library.collections().size)
        assertTrue(root.listFiles().orEmpty().none { it.name.startsWith(".preview-") })
    }

    @Test fun approvalPinsTheVerifiedKeyAndRevocationSurvivesReopen() {
        val root = folder.newFolder()
        val library = CharacterPackages(root)
        val plan = library.preview(archive()) { false }
        assertEquals(SignatureStatus.Signed, plan.trust.status)
        assertEquals(pair.public.encoded.sha256(), plan.trust.key?.fingerprint)
        assertThrows(IllegalStateException::class.java) { library.install(plan) }
        assertTrue(library.trustedPublishers().isEmpty())
        library.install(plan, plan.token)
        val reopened = CharacterPackages(root)
        val verified = reopened.preview(archive(attachKey = false)) { false }
        assertEquals(SignatureStatus.Verified, verified.trust.status)
        val group = reopened.collections().single()
        assertEquals(group.id, reopened.catalog.read(group).getString("id"))
        reopened.revokePublisher(signer.keyId)
        assertThrows(IllegalStateException::class.java) { library.catalog.read(group) }
        assertThrows(IllegalStateException::class.java) { reopened.install(verified) }
        assertThrows(IllegalStateException::class.java) { library.preview(archive()) { false } }
    }

    @Test fun legacyKeyAndUnsignedConsentAreBoundToTheReviewedPreview() {
        val library = CharacterPackages(folder.newFolder())
        val legacy = library.preview(archive(attachKey = false)) { false }
        assertEquals(SignatureStatus.MissingKey, legacy.trust.status)
        assertThrows(IllegalStateException::class.java) { library.install(legacy, legacy.token) }
        val supplied = library.supplyKey(legacy, signer)
        assertEquals(SignatureStatus.Signed, supplied.trust.status)
        library.discard(supplied)
        val plan = library.preview(archive(signed = false)) { false }
        assertEquals(SignatureStatus.Unsigned, plan.trust.status)
        assertThrows(IllegalStateException::class.java) { library.install(plan, legacy.token) }
        library.install(plan, plan.token)
        assertTrue(library.trustedPublishers().isEmpty())
    }

    @Test fun malformedOrInvalidSignaturesCannotBeApproved() {
        val library = CharacterPackages(folder.newFolder())
        assertThrows(IllegalStateException::class.java) { library.preview(archive(corrupted = true)) { false } }
        assertThrows(IllegalStateException::class.java) { strictMetadata("""{"keyId":"a","keyId":"b"}""".toByteArray()) }
        val plan = library.preview(archive()) { false }
        plan.stage.resolve("payload/relations.json").appendText(" ", Charsets.UTF_8)
        assertThrows(IllegalStateException::class.java) { library.install(plan, plan.token) }
        assertTrue(library.trustedPublishers().isEmpty())
    }

    @Test fun delegatedDirectoryRequiresRootAndCurrentRevision() {
        val entry = signer.descriptor().put("scopes", JSONArray().put("content"))
        val bytes = json("format" to "desket-publisher-directory", "version" to 1, "revision" to 2,
            "expiresAt" to System.currentTimeMillis() + 60_000, "keys" to JSONArray().put(entry), "revoked" to JSONArray())
            .toString().toByteArray()
        val directory = SignedDirectory("example.root", bytes, sign(bytes))
        val roots = mapOf(directory.keyId to pem)
        val library = CharacterPackages(folder.newFolder(), PublisherSource(roots, 2) { directory })
        val plan = library.preview(archive(attachKey = false)) { false }
        assertEquals(SignatureStatus.Verified, plan.trust.status)
        library.install(plan)
        assertThrows(IllegalStateException::class.java) { PackagePublishers(folder.newFolder(), PublisherSource(roots, 3) { directory }) }
        assertThrows(IllegalStateException::class.java) { PackagePublishers(folder.newFolder(), PublisherSource { directory }) }
    }
}
