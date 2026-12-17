package com.time_inside.desket_pocket

import java.io.File
import javax.net.ssl.SSLException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PocketSyncTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun backgroundReconcilePreservesConflictsAcrossRestartsAndJsonOrdering() {
        fun model(name: String) = json("baseUrl" to if (name.isBlank()) "" else "https://example.test", "enabled" to false,
            "memoryModel" to "", "model" to name)
        val base = model("old")
        val other = json("model" to "old", "enabled" to false, "baseUrl" to "https://example.test", "memoryModel" to "")
        assertEquals(SyncDirection.SAME, syncDirection("model", other, base, null))
        assertEquals(SyncDirection.PULL, syncDirection("model", model(""), base, null))
        assertEquals(SyncDirection.PUSH, syncDirection("model", model("new"), other, syncHash(base)))
        assertEquals(SyncDirection.CONFLICT, syncDirection("model", model("new"), base, null))
        assertEquals(SyncDirection.CONFLICT, syncDirection("model", model("new"), model("different"), syncHash(base)))
    }

    @Test fun invitationAcceptsOnlyPrivateIpv4AndTheSyncPort() {
        val suffix = "#${"a".repeat(43)}.${"b".repeat(43)}"
        for (address in listOf("192.168.0.9", "172.31.23.2", "10.42.0.1")) {
            assertEquals("$address:39761", PocketPeer.parse("$address:39761$suffix").address)
        }
        for (address in listOf("127.0.0.1:39761", "1.2.3.4:39761", "10.2.3.4:443", "10.2.3.4@evil.com:39761",
                "172.32.0.1:39761", "10.1.2.999:39761", "10.1.2.003:39761", "localhost:39761")) {
            assertThrows(IllegalArgumentException::class.java) { PocketPeer.parse(address + suffix) }
        }
    }

    @Test fun modelMappingIncludesOnlyPortableFields() {
        val local = json("baseUrl" to "https://llm.example/v1", "model" to "chat", "memoryModel" to "summary",
            "enabled" to true, "hasKey" to true, "apiKey" to "local-only")
        val value = portableModel(local)
        assertEquals(4, value.length())
        assertFalse(value.toString().contains("local-only"))
        assertThrows(IllegalArgumentException::class.java) { syncSummary(json("kind" to "model"), value, local) }
        assertThrows(IllegalArgumentException::class.java) { portableModel(local.put("baseUrl", "https://llm.example/v1?key=local-only")) }
    }

    @Test(timeout = 30000) fun kotlinClientPinsDesktopCertificateAndRoundTripsModels() {
        val desktop = System.getenv("DESKET_TEST_DESKTOP")
        assumeNotNull(desktop)
        val script = File("../tools/verify-pairing.ts").canonicalFile
        val child = ProcessBuilder("bun", script.path, checkNotNull(desktop), folder.newFolder().path)
            .redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            val output = child.inputStream.bufferedReader(Charsets.UTF_8)
            val input = child.outputStream.bufferedWriter(Charsets.UTF_8)
            val invite = checkNotNull(output.readLine())
            val wrong = invite.substringBefore('#') + "#" + "a".repeat(43) + "." + invite.substringAfterLast('.')
            assertThrows(SSLException::class.java) { PocketPeer.parse(wrong, loopback = true).pair() }
            val invitation = PocketPeer.parse(invite, loopback = true)
            val peer = invitation.pair()
            assertThrows(IllegalStateException::class.java) { invitation.pair() }
            val scope = json("scope" to json("kind" to "model"))
            val revision = peer.request("revision", scope).getString("revision")
            val model = json("baseUrl" to "https://llm.example/v1", "model" to "聊天", "memoryModel" to "memory", "enabled" to true)
            val pending = peer.request("push", json("scope" to scope.getJSONObject("scope"), "revision" to revision, "value" to model))
            assertEquals("pending", peer.request("status", pending).getString("state"))
            input.write(pending.getString("id") + "\n")
            input.flush()
            checkNotNull(output.readLine())
            assertEquals("applied", peer.request("status", pending).getString("state"))
            val saved = peer.request("read", scope).getJSONObject("value")
            for (key in model.keys()) assertEquals(model.get(key), saved.get(key))
            input.write("quit\n")
            input.close()
            assertEquals(0, child.waitFor())
        } finally {
            child.destroyForcibly()
        }
    }
}
