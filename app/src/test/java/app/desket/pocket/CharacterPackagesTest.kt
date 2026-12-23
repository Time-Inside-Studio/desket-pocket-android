package app.desket.pocket

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CharacterPackagesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun collectionSelectionUsesExplicitIdentityAndUniqueMembership() {
        val root = folder.newFolder()
        val catalog = CollectionCatalog(root)
        val role = CharacterEntry("key", "test.alpha", "甲", "1.0")
        val group = CollectionEntry("old", "岛", "1.2", listOf(role.id), "demo.island", "")
        val next = group.copy(key = "new", version = "1.10")
        val other = group.copy(key = "other", id = "demo.city")
        assertEquals("new", catalog.active(listOf(group, next)).resolve(role)?.key)
        assertEquals(null, catalog.active(listOf(group, other)).resolve(role))
        assertEquals(other.id, catalog.active(listOf(group, other)).resolve(role.copy(collectionId = other.id))?.id)
        catalog.configure(group, json("spoilers" to true))
        val selected = CollectionCatalog(root).active(listOf(group, next)).single { it.active }
        assertTrue(selected.spoilers)
        assertEquals("old", selected.key)
        assertFalse(catalog.active(listOf(other)).single().spoilers)
    }

    @Test
    fun emptyLibraryHasNoImplicitCharacter() {
        val packages = CharacterPackages(folder.newFolder())
        assertTrue(packages.entries().isEmpty())
    }

    @Test fun uninstallIsScopedToOneInstalledVersionAndPreservesTheProfile() {
        val root = folder.newFolder("character-library")
        val profile = folder.newFile("pocket-profile-demo.role.json").apply { writeText("saved", Charsets.UTF_8) }
        val packages = CharacterPackages(root)
        fun install(version: String): String {
            val key = version.toByteArray().sha256()
            val target = File(root, key).apply { mkdir() }
            val manifest = json("packageType" to "character", "packageId" to "demo.role", "version" to version)
            File(target, "manifest.json").writeText(manifest.toString(), Charsets.UTF_8)
            File(target, "payload").mkdir()
            File(target, "payload/art").writeText("art", Charsets.UTF_8)
            return key
        }
        val first = install("1.0.0")
        val second = install("2.0.0")
        assertThrows(IllegalArgumentException::class.java) { packages.uninstall("../$first") }
        assertThrows(IllegalArgumentException::class.java) { packages.uninstall(".preview-$first") }
        packages.uninstall(first)
        assertThrows(IllegalStateException::class.java) { packages.uninstall(first) }
        assertFalse(File(root, first).exists())
        assertTrue(File(root, "$second/payload/art").isFile)
        assertEquals("saved", profile.readText(Charsets.UTF_8))
        val reopened = CharacterPackages(root)
        assertTrue(reopened.removed("character", "demo.role", "1.0.0"))
        assertFalse(reopened.removed("character", "demo.role", "2.0.0"))
        assertFalse(reopened.removed("collection", "demo.role", "1.0.0"))
    }

    @Test fun localReimportRestoresCollectionAndCharacterIndependently() {
        val directory = System.getenv("DESKET_TEST_PACKS")
        val collectionFile = System.getenv("DESKET_TEST_COLLECTION")
        assumeNotNull(directory, collectionFile)
        val root = folder.newFolder()
        val packages = CharacterPackages(root)
        val archive = File(checkNotNull(directory)).listFiles().orEmpty().first {
            it.extension == "petpkg" && it.canonicalFile != File(checkNotNull(collectionFile)).canonicalFile
        }
        fun install(file: File) = packages.preview(file.inputStream()) { it.length() > 0 }.let { packages.install(it, it.token) }
        val entry = install(archive)
        val collection = install(File(checkNotNull(collectionFile)))
        val installed = packages.collections().single()
        assertEquals(collection.key, installed.key)
        if (packages.collections().resolve(entry) != null) {
            val assets = packages.load(entry.key)
            assertEquals(installed.id, assets.pack.getJSONObject("collection").getString("id"))
            assertEquals(entry.id, packages.roleText(entry).getString("characterId"))
            val details = buildCollectionDetails(packages, installed, listOf(entry))
            assertTrue(details.nodes.any { it.optString("characterId") == entry.id })
        }
        packages.uninstall(installed.key)
        assertTrue(packages.collections().isEmpty())
        assertEquals(entry, packages.entries().single())
        assertTrue(packages.removed("collection", collection.id, collection.version))
        assertEquals(collection, install(File(collectionFile)))
        assertFalse(packages.removed("collection", collection.id, collection.version))
        packages.uninstall(entry.key)
        assertTrue(packages.entries().isEmpty())
        assertEquals(installed, packages.collections().single())
        assertTrue(packages.removed("character", entry.id, entry.version))
        assertEquals(entry, install(archive))
        assertFalse(packages.removed("character", entry.id, entry.version))
    }

    @Test fun desktopCollectionKeepsItsMembersSeparateFromLaunchableCharacters() {
        val archive = System.getenv("DESKET_TEST_COLLECTION")
        assumeNotNull(archive)
        val packages = CharacterPackages(folder.newFolder())
        val preview = packages.preview(File(checkNotNull(archive)).inputStream(), "collection") { false }
        val hash = packageContentHash(preview.stage)
        assertEquals(64, hash.length)
        val installed = packages.install(preview, preview.token)
        val repeated = packages.preview(File(archive).inputStream(), "collection") { false }
        assertEquals(installed, packages.install(repeated, repeated.token))
        assertTrue(!repeated.stage.exists())
        val conflict = packages.preview(File(archive).inputStream(), "collection") { false }
        try {
            val changed = conflict.copy(entry = conflict.entry.copy(key = "0".repeat(64)))
            assertTrue(runCatching { packages.install(changed, changed.token) }.exceptionOrNull() is IllegalStateException)
        } finally { packages.discard(conflict) }
        assertTrue(packages.entries().isEmpty())
        val collection = packages.collections().single()
        assertTrue(collection.name.isNotBlank())
        assertTrue(collection.members.isNotEmpty())
    }

    @Test
    fun desktopPackagesStartAndProduceDrawableScenes() {
        val directory = System.getenv("DESKET_TEST_PACKS")
        assumeNotNull(directory)
        val collection = System.getenv("DESKET_TEST_COLLECTION")?.let { File(it).canonicalFile }
        val archives = File(checkNotNull(directory)).listFiles().orEmpty().filter { it.extension == "petpkg" && it.canonicalFile != collection }
        assertTrue(archives.isNotEmpty())
        val packages = CharacterPackages(folder.newFolder())
        val script = File("../tools/verify-start.ts").canonicalFile
        for (archive in archives) {
            val preview = packages.preview(archive.inputStream()) { file -> file.length() > 0 }
            val installed = packages.install(preview, preview.token)
            assertTrue(installed in packages.entries())
            val assets = packages.load(installed.key)
            if (assets.pack.getJSONObject("manifest").optJSONObject("presentation")?.has("voice") == true) {
                assertTrue(checkNotNull(assets.voice).isFile)
            }
            val input = folder.newFile("${installed.key}.json")
            input.writeText(assets.pack.toString(), Charsets.UTF_8)
            val process = ProcessBuilder("bun", script.path, input.path).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            assertEquals(output, 0, process.waitFor())
            val result = JSONObject(output)
            assertEquals(installed.name, result.getString("name"))
            val player = PresentationPlayer()
            val files = assets.pack.getJSONObject("appearance").getJSONObject("composition").getJSONObject("assets")
            for (event in result.rows("events")) {
                assertTrue(player.receive(event, 0))
                val frame = checkNotNull(player.sample(0))
                assertTrue(frame.layers.isNotEmpty())
                for (layer in frame.layers) assertTrue(files.has(layer.asset))
            }
            assertTrue(player.sample(0) != null)
        }
    }
}
