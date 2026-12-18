package com.time_inside.desket_pocket

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CharacterPackagesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun emptyLibraryHasNoImplicitCharacter() {
        val packages = CharacterPackages(folder.newFolder())
        assertTrue(packages.entries().isEmpty())
    }

    @Test fun desktopCollectionKeepsItsMembersSeparateFromLaunchableCharacters() {
        val archive = System.getenv("DESKET_TEST_COLLECTION")
        assumeNotNull(archive)
        val packages = CharacterPackages(folder.newFolder())
        val preview = packages.preview(File(checkNotNull(archive)).inputStream(), "collection") { false }
        val hash = packageContentHash(preview.stage)
        assertEquals(64, hash.length)
        val installed = packages.install(preview)
        val repeated = packages.preview(File(archive).inputStream(), "collection") { false }
        assertEquals(installed, packages.install(repeated))
        assertTrue(!repeated.stage.exists())
        val conflict = packages.preview(File(archive).inputStream(), "collection") { false }
        try {
            val changed = conflict.copy(entry = conflict.entry.copy(key = "0".repeat(64)))
            assertTrue(runCatching { packages.install(changed) }.exceptionOrNull() is IllegalStateException)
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
        val archives = File(checkNotNull(directory)).listFiles().orEmpty().filter { it.extension == "petpkg" }
        assertTrue(archives.isNotEmpty())
        val packages = CharacterPackages(folder.newFolder())
        val script = File("../tools/verify-start.ts").canonicalFile
        for (archive in archives) {
            val preview = packages.preview(archive.inputStream()) { file -> file.length() > 0 }
            val installed = packages.install(preview)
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
