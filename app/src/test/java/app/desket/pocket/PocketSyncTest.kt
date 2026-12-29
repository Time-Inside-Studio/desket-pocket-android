package app.desket.pocket

import java.io.File
import javax.net.ssl.SSLException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PocketSyncTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun localModelsUseHttpForSavedAndSyncedServices() {
        for (host in listOf("localhost", "127.0.0.8", "[::1]", "10.0.2.2", "172.16.0.1", "172.31.255.254", "192.168.1.1", "[fd00::1]", "[::ffff:10.0.0.1]")) {
            val base = modelBaseUrl("$host:8080/v1/")
            assertEquals("http://$host:8080/v1", base)
            val row = json("id" to "local", "baseUrl" to base, "enabled" to true, "model" to "chat", "memoryModel" to "")
            val config = JSONObject(row.toString()).put("activeProviderId", "local").put("providers", JSONArray().put(row))
            assertEquals(base, portableModel(config).getString("baseUrl"))
            row.put("baseUrl", "http://model.example.com")
            assertThrows(IllegalArgumentException::class.java) { portableModel(config) }
        }
        assertEquals(80, modelOrigin("http://localhost").port)
        assertEquals(443, modelOrigin("https://model.example.com").port)
        assertFalse(modelOrigin("http://localhost:443") == modelOrigin("https://localhost"))
        for (invalid in listOf("172.15.0.1", "172.32.0.1", "10.0.0.1.example.com", "[2001:db8::1]", "[::ffff:192.0.2.1]",
            "http://example.com", "ftp://localhost", "http://localhost?query", "http://localhost#fragment", "http://user@localhost")) {
            assertThrows(IllegalArgumentException::class.java) { modelBaseUrl(invalid) }
        }
    }

    @Test fun keysFollowMatchingProvidersOnlyAndDoNotRepeat() = runBlocking {
        val base = "https://example.test/v1"
        var version = ""
        var remoteVersion = "0"
        var writes = 0
        var reads = 0
        fun endpoint(remote: Boolean, request: JSONObject): JSONObject {
            val current = if (remote) remoteVersion else version
            return when (request.getString("op")) {
                "index" -> json("providers" to JSONArray().put(json("id" to "shared", "baseUrl" to base, "version" to current))
                    .put(json("id" to "other", "baseUrl" to if (remote) base else "https://other.example/v1", "version" to current)))
                "get" -> {
                    assertEquals("shared", request.getString("id"))
                    assertEquals(current, request.getString("version"))
                    reads++
                    if (reads == 3) json("clear" to true) else json("apiKey" to "fixture")
                }
                "put" -> {
                    assertEquals("shared", request.getString("id"))
                    assertEquals(current, request.getString("expected"))
                    assertEquals(reads == 3, request.optBoolean("clear"))
                    if (remote) remoteVersion = request.getString("version") else version = request.getString("version")
                    writes++
                    json("state" to "applied")
                }
                else -> error("unexpected operation")
            }
        }
        suspend fun sync() = reconcileModelKeys({ endpoint(false, it) }, { endpoint(true, it) })
        sync(); sync()
        assertEquals(1, writes)
        version = nextKeyVersion(version)
        sync()
        assertEquals(version, remoteVersion)
        remoteVersion = nextKeyVersion(version)
        sync(); sync()
        assertEquals(remoteVersion, version)
        assertEquals(3, writes)
        assertEquals(3, reads)
    }

    @Test fun modelProvidersKeepIdentityProtectValidServicesAndMergeIndependently() {
        fun row(id: String, name: String = id) = json("id" to id, "name" to name, "model" to "chat",
            "baseUrl" to "https://example.test/v1", "memoryModel" to "memory", "enabled" to true, "hasKey" to true, "apiKey" to "fixture")
        fun model(vararg rows: JSONObject) = portableModel(row("b").put("activeProviderId", "b").put("providers", JSONArray(rows.toList())))
        val one = model(row("b"))
        for (kind in modelRoutes.keys) {
            val exported = model(row("b").put("protocol", kind)).getJSONArray("providers").getJSONObject(0)
            assertEquals(kind, exported.optString("protocol", "chat"))
            assertEquals(kind != "chat", exported.has("protocol"))
        }
        assertThrows(IllegalArgumentException::class.java) { model(row("b").put("protocol", "unknown")) }
        assertEquals(1, one.getJSONArray("providers").length())
        assertFalse(one.toString().contains("Key"))
        val empty = json("baseUrl" to "", "model" to "chat", "memoryModel" to "", "enabled" to false)
        assertEquals(SyncDirection.PUSH, syncDirection("model", one, empty, syncHash(one)))
        assertEquals(SyncDirection.PULL, syncDirection("model", empty, one, syncHash(one)))
        val previous = fieldHashes(model(row("a"), row("b")))
        fun merge(left: JSONObject, right: JSONObject) = mergeSnapshot("model", left, right, previous, false)
        assertEquals(syncHash(model(row("b"), row("c"))), syncHash(merge(one, model(row("a"), row("b"), row("c")))!!))
        assertEquals("b", merge(model(row("a", "A"), row("b")), model(row("a"), row("b", "B")))!!.getString("activeProviderId"))
        assertEquals(null, merge(model(row("a", "A"), row("b")), model(row("a", "B"), row("b"))))
        assertThrows(IllegalArgumentException::class.java) { model(row("b"), row("b")) }
    }

    @Test fun eventsPreferLanAndDeduplicateAuthenticatedLinks() {
        val events = DeviceEvents()
        val lan = Any()
        val nearby = Any()
        val received = mutableListOf<String>()
        val frames = mutableListOf<JSONObject>()
        var fallback = 0
        var active = true
        events.onEvent = { peer, topic, body -> received.add("$peer/$topic/$body") }
        events.attach(nearby, "peer", nearby = true, active = { true }) { fallback++ }
        events.attach(lan, "peer", active = { active }) { frames.add(it) }
        check(events.send("peer", "gesture.wave", "你好", 5000))
        assertEquals(0, fallback)
        val frame = JSONObject(frames.single().toString())
        events.receive(Any(), frame)
        events.receive(lan, frame)
        events.receive(nearby, frame)
        events.receive(lan, JSONObject(frame.toString()).put("seq", 2).put("sentAt", 1))
        events.receive(lan, JSONObject(frame.toString()).put("seq", 3).put("topic", true))
        assertFalse(events.send("peer", "gesture.wave", "界".repeat(800), 1000))
        assertFalse(events.send("peer", "gesture.wave", "", 0))
        active = false
        events.receive(lan, JSONObject(frame.toString()).put("seq", 4))
        assertEquals(listOf("peer/gesture.wave/你好"), received)
        check(events.send("peer", "gesture.wave", "", 5000))
        assertEquals(1, fallback)
        events.detach(nearby)
        assertFalse(events.send("peer", "gesture.wave", "", 5000))
    }

    @Test fun memoryDeletionWinsConcurrentEditsInEitherDirection() {
        val left = json("rows" to JSONArray().put(json("id" to "a")), "deletedIds" to JSONArray().put("b"))
        val right = json("rows" to JSONArray().put(json("id" to "b")), "deletedIds" to JSONArray().put("a"))
        for ((local, remote) in listOf(left to right, right to left)) {
            val merged = checkNotNull(mergeSnapshot("memories", local, remote, null, initial = true))
            assertEquals(0, merged.getJSONArray("rows").length())
            assertEquals(2, merged.getJSONArray("deletedIds").length())
        }
    }

    @Test fun desktopProofBindsTheTargetAndNonce() {
        val vector = JSONObject(javaClass.getResourceAsStream("/group-proof.json")!!.bufferedReader().use { it.readText() })
        val caller = vector.getString("caller")
        val target = vector.getString("target")
        val nonce = vector.getString("nonce")
        verifyGroupProof(target, caller, target, nonce, vector)
        assertThrows(IllegalArgumentException::class.java) { verifyGroupProof(target, caller, caller, nonce, vector) }
        assertThrows(IllegalArgumentException::class.java) { verifyGroupProof(target, caller, target, nonce.reversed(), vector) }
    }

    @Test fun listenerUsesLanEvenWhenCellularAndVpnAreListedFirst() {
        val other = listOf("rmnet_data1" to "10.3.77.150", "tun0" to "10.8.0.1")
        val links = other + listOf("wlan0" to "10.31.0.62", "eth0" to "192.168.1.4")
        assertEquals(listOf("10.31.0.62", "192.168.1.4"), listenerAddresses(links, null))
        assertEquals(null, listenerAddress(other, null))
        assertEquals("10.31.0.62", listenerAddress(links, null))
        assertEquals("192.168.1.4", listenerAddress(links, "eth0"))
        assertEquals("172.20.10.1", listenerAddress(other + ("ap0" to "172.20.10.1"), null))
    }

    @Test fun standbyAndWorkersShareFreshnessAndOfflineBackoff() {
        val now = 10_000_000L
        val minute = 60_000L
        assertEquals(0L, syncWait(now, 0L, 0, 30))
        assertEquals(0L, syncWait(now, now + 1, 0, 15))
        assertEquals(0L, syncWait(now, now - 15 * minute, 0, 15))
        assertEquals(14 * minute, syncWait(now, now - minute, 0, 15))
        assertEquals(29 * minute, syncWait(now, now - minute, 0, 30))
        assertEquals(29 * minute, syncWait(now, now - minute, 1, 15))
        assertEquals(59 * minute, syncWait(now, now - minute, 3, 15))
        assertEquals(1_000L, syncWait(now, now, 1, 0))
        assertEquals(4 * minute, syncWait(now, now - minute, 0, 0))
    }

    @Test fun syncTimingOnlyDebouncesChangesToSharedData() {
        assertEquals(0L, syncDelay("package.install"))
        for (method in listOf("chat.send", "role.action")) assertEquals(0L, syncDelay(method))
        for (method in listOf("model.save", "character.preferences", "book.save", "book.settings", "book.delete")) {
            assertEquals(150L, syncDelay(method))
        }
        for (method in listOf("role.touch", "session.select", "book.entry", "sync.apply", "role.refresh")) assertEquals(null, syncDelay(method))
        assertEquals(listOf(1L, 3L, 10L, 60L, 300L, 300L), (1..6).map { retryDelay(it) / 1000 })
    }

    @Test fun alarmsKeepTheEarliestDeadlineAndPendingMutation() {
        val mutation = SyncAlarm(250, true)
        val discovery = SyncAlarm(50, false)
        assertEquals(SyncAlarm(50, true), mutation.merge(discovery))
        assertEquals(mutation.merge(discovery), discovery.merge(mutation))
        assertEquals(discovery, discovery.merge(SyncAlarm(3000, false)))
    }

    @Test fun inactiveIncomingGrantCanWakeButNeverReplaceAnOutgoingConnection() {
        assertEquals(true, needsMemberConnection(false, false, true, true))
        assertFalse(needsMemberConnection(false, true, true, true))
        assertFalse(needsMemberConnection(false, false, true, false))
        assertFalse(needsMemberConnection(true, false, false, true))
        assertEquals(true, needsMemberConnection(false, false, false, false))
    }

    @Test fun memberRetriesAreIndependentAndDiscoveryWakesOnlyTheMissingMember() {
        val now = 1_000_000L
        val phone = MemberCheck(now, 0)
        val pc = MemberCheck(now, 2)
        assertEquals(3000L, listOf(phone, pc).minOf { it.waitMs(now, 0) })
        assertFalse(phone.due(now + 3000L, periodic = true, forced = false, minutes = 0))
        assertEquals(true, pc.due(now + 3000L, true, false, 0))
        assertFalse(pc.due(now, false, false, 0))
        assertEquals(true, pc.due(now, true, true, 0))
        assertEquals(listOf("10.0.0.1:39761", "10.0.0.1:39763"),
            reconnectRoutes(listOf("10.0.0.1:39761", "10.0.0.1:9090"), false))
    }

    @Test fun mergeHandlesIndependentEditsAndAutoResolvesConflicts() {
        val before = fieldHashes(json("headwear" to "", "pose" to "sit"))
        val a = json("headwear" to "cap", "pose" to "sit")
        val b = json("headwear" to "", "pose" to "stand")
        val merged = mergeSnapshot("wardrobe", a, b, before, false)!!
        assertEquals("cap", merged.getString("headwear"))
        assertEquals("stand", merged.getString("pose"))
        val autoMerged = mergeSnapshot("wardrobe", a, b.put("headwear", "hat"), before, false, localTime = 100L, remoteTime = 200L)!!
        assertEquals("hat", autoMerged.getString("headwear"))
        assertEquals("stand", autoMerged.getString("pose"))
        fun rows(vararg ids: String) = json("rows" to org.json.JSONArray(ids.map { json("id" to it) }))
        assertEquals(syncHash(rows("b", "c")), syncHash(mergeSnapshot("events", rows("b"), rows("a", "c"), fieldHashes(rows("a")), false)!!))
        assertEquals(20, mergeSnapshot("care", json("at" to 10), json("at" to 20), null, true)!!.getInt("at"))
    }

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

    @Test fun invitationAcceptsLanTailnetAndIpv6EndpointsIncludingMultiRouteInvites() {
        val suffix = "#${"a".repeat(43)}.${"b".repeat(43)}"
        for (address in listOf("sync.example.org:443", "1.2.3.4:39761", "100.63.3.1:39761", "100.128.2.1:39761", "172.32.0.1:39761",
                "192.168.0.9:39761", "172.31.23.2:39761", "10.42.0.1:39761",
                "100.64.0.1:39761", "100.127.255.254:39761", "[fd7a:115c:a1e0::1]:39761",
                "[fd12:3456::9]:39761", "[240e:3b0::1234]:39761")) {
            assertEquals(address, PocketPeer.parse("$address$suffix").address)
        }
        val multi = PocketPeer.parse("192.168.0.9:39761,100.80.1.4:39761,[fd7a:115c:a1e0::1]:39761$suffix")
        assertEquals(listOf("192.168.0.9:39761", "100.80.1.4:39761", "[fd7a:115c:a1e0::1]:39761"), multi.endpoints)
        for (address in listOf("127.0.0.1:39761", "169.254.0.1:39761", "224.0.0.1:39761", "10.2.3.4:443", "10.2.3.4@evil.com:39761",
                "100.100.100.100:39761", "100.100.0.7:39761",
                "100.115.92.12:39761", "100.115.93.253:39761", "100.064.1.4:39761", "100.71.2.4:80",
                "10.1.2.999:39761", "10.1.2.003:39761", "localhost:39761",
                "[::1]:39761", "[fe80::1]:39761", "[fd7a:115c:a1e0::1]:443")) {
            assertThrows(IllegalArgumentException::class.java) { PocketPeer.parse(address + suffix) }
        }
    }

    @Test fun tailnetRequiresFullInvitationAndAnActiveVpn() {
        val address = "100.85.14.1:39761"
        val fingerprint = "a".repeat(43)
        val peer = PocketPeer.parse("$address#$fingerprint.${"b".repeat(43)}")
        assertThrows(IllegalArgumentException::class.java) { PocketPeer.discovered(address, fingerprint, "12345678") }
        assertThrows(IllegalStateException::class.java) { peer.pair() }
        assertThrows(IllegalStateException::class.java) { peer.request("hello", JSONObject()) }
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

    @Test fun modelMappingKeepsMultipleProvidersWithoutKeys() {
        val local = json("baseUrl" to "https://first.example/v1", "model" to "first", "memoryModel" to "first",
            "enabled" to true, "activeProviderId" to "first-id", "providers" to JSONArray(listOf(
                json("id" to "first-id", "name" to "主力", "baseUrl" to "https://first.example/v1", "model" to "first", "memoryModel" to "first", "enabled" to true),
                json("id" to "second-id", "name" to "轻量", "baseUrl" to "https://second.example/v1", "model" to "second", "memoryModel" to "", "enabled" to false),
            )), "apiKey" to "local-only")
        val value = portableModel(local)
        assertEquals(6, value.length())
        assertEquals(2, value.getJSONArray("providers").length())
        assertFalse(value.toString().contains("local-only"))
        assertEquals("first-id", value.getString("activeProviderId"))
    }

    @Test fun immediateReceiptTracksOnlySharedRowsAndSeparatesVersions() {
        val scope = json("characterId" to "test.role", "version" to "1.0.0")
        val key = messageBaselineKey(scope, "default")
        assertFalse(key == messageBaselineKey(scope.put("version", "2.0.0"), "default"))
        val rows = JSONArray((1..4).map { json("id" to "row$it") })
        val data = json("revision" to "4:row4", "rows" to rows)
        val partial = JSONObject(messageReceipt(null, data, "second"))
        assertEquals("", partial.getString("local"))
        assertEquals(listOf("row3", "row4"), partial.getJSONArray("ids").strings())
        val previous = json("ids" to JSONArray(listOf("row1", "row2")))
        val complete = JSONObject(messageReceipt(previous, data, "second"))
        assertEquals("second", complete.getString("remote"))
        assertEquals("4:row4", complete.getString("local"))
    }

    @Test fun groupOptionsAreSharedAndDoNotExpandLegacyAccess() {
        assertEquals(12, scopeSections.values.flatten().size)
        assertEquals(12, sharedSyncScopes(emptyList()).size)
        assertFalse("credentials" in allSyncScopes)
        assertEquals(setOf("model", "credentials"), syncGrants(setOf("model")))
        assertEquals(setOf("messages"), savedSyncScopes(setOf("model", "messages")))
        assertEquals(emptySet<String>(), savedSyncScopes(setOf("credentials")))
        assertEquals(setOf("care"), sharedSyncScopes(listOf(setOf("messages", "care"), setOf("care", "model"))))
        assertEquals(emptySet<String>(), sharedSyncScopes(listOf(emptySet())))
        val token = "a".repeat(43)
        assertEquals("192.168.1.2:39763", PocketPeer.parse("192.168.1.2:39763#$token.$token").address)
    }

    @Test(timeout = 30000) fun kotlinClientPinsDesktopCertificateAndRoundTripsModelsAndMessages() {
        val desktop = System.getenv("DESKET_TEST_DESKTOP")
        assumeNotNull(desktop)
        val script = File("../tools/verify-pairing.ts").canonicalFile
        val child = ProcessBuilder("bun", script.path, checkNotNull(desktop), folder.newFolder().path)
            .redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            val output = child.inputStream.bufferedReader(Charsets.UTF_8)
            val input = child.outputStream.bufferedWriter(Charsets.UTF_8)
            val boundCode = JSONArray(checkNotNull(output.readLine()))
            val invite = checkNotNull(DesketBoundCode.unpack(IntArray(boundCode.length()) { boundCode.getInt(it) }))
            val wrong = invite.substringBefore('#') + "#" + "a".repeat(43) + "." + invite.substringAfterLast('.')
            assertThrows(SSLException::class.java) { PocketPeer.parse(wrong, loopback = true).pair() }
            val invitation = PocketPeer.parse(invite, loopback = true)
            val peer = invitation.pair()
            val waiting = peer.request("hello", JSONObject())
            assertEquals(false, waiting.getBoolean("needsReview"))
            assertEquals(true, waiting.getBoolean("group"))
            assertEquals(syncGrants(allSyncScopes), waiting.getJSONArray("scopes").strings().toSet())
            input.write("confirm\n")
            input.flush()
            assertEquals("confirmed", output.readLine())
            runBlocking {
                val events = DeviceEvents()
                lateinit var socket: PocketPeer.RealtimeSocket
                var response = ""
                events.onEvent = { _, topic, body ->
                    response = "$topic/$body"
                    socket.close()
                }
                withTimeout(5000L) {
                    peer.watchSocket(onOpen = {
                        socket = it
                        it.sendJson(DeviceEvents.ready())
                    }, onEvent = { frame ->
                        if (frame.optString("type") == "events.ready") {
                            events.attach(socket, peer.fingerprint, active = { true }, write = socket::sendJson)
                            check(events.send(peer.fingerprint, "gesture.wave", "你好", 5000))
                        } else events.receive(socket, frame)
                    }, onClose = { events.detach(socket) })
                }
                assertEquals("gesture.reply/你好", response)
            }
            val cursor = peer.request("hello", JSONObject()).getString("cursor")
            assertThrows(IllegalStateException::class.java) { invitation.pair() }
            val scope = json("scope" to json("kind" to "model"))
            val revision = peer.request("revision", scope).getString("revision")
            val model = json("baseUrl" to modelBaseUrl("192.168.1.20:8080/v1"), "model" to "聊天", "memoryModel" to "memory", "enabled" to true)
            val pending = peer.request("push", json("scope" to scope.getJSONObject("scope"), "revision" to revision, "value" to model))
            assertEquals("pending", peer.request("status", pending).getString("state"))
            runBlocking {
                val changed = async { peer.waitForChange(cursor) }
                delay(100)
                input.write(pending.getString("id") + "\n")
                input.flush()
                checkNotNull(output.readLine())
                assertEquals(true, withTimeout(5000L) { changed.await() })
            }
            assertEquals("applied", peer.request("status", pending).getString("state"))
            val saved = peer.request("read", scope).getJSONObject("value")
            val current = peer.request("revision", scope).getString("revision")
            val same = peer.request("read", scope.put("knownRevision", current))
            assertEquals(true, same.getBoolean("unchanged"))
            assertFalse(same.has("value"))
            for (key in model.keys()) assertEquals(model.get(key), saved.get(key))
            val row = JSONObject(model.toString()).put("id", "legacy").put("name", "Demo").put("hasKey", true)
            val one = portableModel(JSONObject(model.toString()).put("activeProviderId", "legacy").put("providers", JSONArray().put(row)))
            val updated = peer.request("apply", json("scope" to scope.getJSONObject("scope"), "revision" to current, "value" to one))
            assertEquals("applied", updated.getString("state"))
            val roundTrip = peer.request("read", json("scope" to scope.getJSONObject("scope"))).getJSONObject("value")
            assertEquals(syncHash(one), syncHash(roundTrip))
            val keyScope = json("id" to one.getString("activeProviderId"), "baseUrl" to model.getString("baseUrl"))
            val initial = peer.request("modelkeys", json("op" to "index")).rows("providers").single()
            assertEquals("", initial.getString("version"))
            val version = nextKeyVersion("")
            val put = JSONObject(keyScope.toString()).put("op", "put").put("expected", "").put("version", version).put("apiKey", "fixture")
            assertEquals("applied", peer.request("modelkeys", put).getString("state"))
            assertEquals("fixture", peer.request("modelkeys", keyScope.put("op", "get").put("version", version)).getString("apiKey"))
            assertFalse(peer.request("read", json("scope" to scope.getJSONObject("scope"))).toString().contains("fixture"))
            val profiles = json("kind" to "summaries", "characterId" to "test.role", "version" to "1.0.0")
            val previous = peer.request("revision", json("scope" to profiles)).getString("revision")
            val summary = json("rows" to JSONArray().put(json("id" to "default", "summary" to "相约海边")))
            val update = json("scope" to profiles, "revision" to previous, "value" to summary)
            assertEquals("applied", peer.request("apply", update).getString("state"))
            assertThrows(IllegalStateException::class.java) { peer.request("apply", update) }
            assertEquals(syncHash(summary), syncHash(peer.request("read", json("scope" to profiles)).getJSONObject("value")))
            val people = listOf("test.role", "test.peer").map { json("characterId" to it, "version" to "1.0.0", "name" to it) }
            val record = json("id" to "test.group", "participants" to JSONArray(people), "topic" to "出游", "started" to 1,
                "ended" to 10, "status" to "completed", "lines" to JSONArray().put(json("id" to "line", "time" to 2,
                    "name" to "test.role", "kind" to "assistant", "speaker" to "test.role", "text" to "出发吧")))
            validateGroup(record)
            val append = json("op" to "append", "record" to record)
            assertEquals(true, peer.request("groups", append).getBoolean("added"))
            assertEquals(false, peer.request("groups", append).getBoolean("added"))
            val copy = peer.request("groups", json("op" to "read", "id" to "test.group")).getJSONObject("record")
            assertEquals(syncHash(record), syncHash(copy))
            val chat = json("kind" to "messages", "characterId" to "test.role", "version" to "1.0.0")
            val info = json("id" to "default", "title" to "手机", "memoryPolicy" to "timeline", "createdAt" to 1)
            val messages = List(24) { index -> json("role" to if (index % 2 == 0) "user" else "assistant",
                "id" to "mobile$index", "time" to index, "text" to "消息 $index") }.toMutableList()
            val ledger = mutableMapOf<String, String>()
            var applies = 0
            fun reconcile() = runBlocking {
                syncMessages(peer, chat, read = { target ->
                    val revision = "${messages.size}:${messages.last().getString("id")}"
                    if (target.has("sessionId")) json("revision" to revision, "info" to info, "rows" to JSONArray(messages))
                    else json("sessions" to JSONArray(listOf(json("id" to "default", "revision" to revision))))
                }, apply = { _, value, _ ->
                    applies++
                    messages.addAll(0, value.rows("rows"))
                    assertEquals(messages.map { it.getString("id") }, value.getJSONArray("ids").strings())
                }, load = ledger::get, save = { key, value -> ledger[key] = value })
            }
            reconcile()
            reconcile()
            assertEquals(1, applies)
            assertEquals(26, messages.size)
            assertEquals("电脑0", messages.first().getString("text"))
            val base = JSONObject(ledger.getValue(messageBaselineKey(chat, "default")))
            var remoteRevision = base.getString("remote")
            repeat(2) { round ->
                val turn = json("scope" to chat, "op" to "reserve", "id" to "default", "revision" to remoteRevision,
                    "turnId" to "android-test-turn-$round")
                assertEquals(turn.getString("turnId"), peer.request("messages", turn).getString("turnId"))
                val pair = listOf("user", "assistant").mapIndexed { index, role ->
                    json("id" to "turn$round-$index", "role" to role, "time" to 30 + round * 2 + index, "text" to role)
                }
                val receipt = peer.request("messages", turn.put("op", "append").put("info", info).put("rows", JSONArray(pair)))
                assertEquals(2, receipt.getInt("added"))
                remoteRevision = receipt.getString("revision")
            }
            input.write("clear\n")
            input.flush()
            assertEquals("cleared", output.readLine())
            reconcile()
            val remote = peer.request("messages", json("scope" to chat, "op" to "index")).rows("sessions").single()
            val cleared = peer.request("messages", remote.put("scope", chat).put("op", "read").put("known", JSONArray()))
            assertEquals(0, cleared.getJSONArray("ids").length())
            assertEquals(26, messages.size)

            // End-to-end binary streaming + HTTP Range download resume + X-Upload-Offset upload resume
            val cats = JSONArray(listOf("characters"))
            val resList = peer.request("resources", json("categories" to cats, "op" to "list", "offset" to 0))
            val resItem = resList.getJSONObject("item")
            val dl = peer.request("resources", json("categories" to cats, "op" to "download", "hash" to resItem.getString("hash")))
            assertEquals(true, dl.getBoolean("stream"))
            val dlSize = dl.getLong("size")
            val dlSha = dl.getString("archiveSha256")
            val fullFile = folder.newFile("full.petpkg")
            assertEquals(dlSize, peer.downloadFile(dl.getString("id"), fullFile, 0L, dlSha, dlSize))
            val fullBytes = fullFile.readBytes()
            assertEquals(dlSha, fullBytes.sha256())

            // The desktop advertises the framed v4 hash. Both transfers must produce the same local key.
            val hash = resItem.getString("hash")
            val plan = peer.request("resources", json("categories" to cats, "op" to "plan", "hash" to hash))
            val stage = folder.newFolder("objects")
            for ((key, file) in listOf("manifest" to "manifest.json", "files" to "files.json")) {
                stage.resolve(file).writeBytes(java.util.Base64.getDecoder().decode(plan.getString(key)))
            }
            assertEquals(hash, packageContentHash(stage))
            for (row in plan.rows("items")) {
                val dest = stage.resolve(row.getString("path"))
                peer.downloadObject(hash, row.getString("sha256"), row.getLong("bytes"), dest)
                assertEquals(row.getString("sha256"), dest.readBytes().sha256())
            }
            val packages = CharacterPackages(folder.newFolder())
            val preview = packages.previewFile(fullFile) { it.length() > 0 }
            assertEquals(hash, packageContentHash(preview.stage))
            assertEquals(preview.entry.key, (stage.resolve("manifest.json").readBytes() + stage.resolve("files.json").readBytes()).sha256())
            packages.discard(preview)

            // Simulate half-downloaded .part file and resume via HTTP Range 206
            val split = (dlSize / 2L).toInt()
            val partFile = folder.newFile("part.petpkg")
            partFile.writeBytes(fullBytes.copyOfRange(0, split))
            assertEquals(dlSize, peer.downloadFile(dl.getString("id"), partFile, split.toLong(), dlSha, dlSize))
            assertEquals(dlSha, partFile.readBytes().sha256())
            peer.request("resources", json("categories" to cats, "op" to "release", "id" to dl.getString("id")))

            // Simulate resumable binary PUT upload with X-Upload-Offset + 409 mismatch recovery
            val upInit = peer.request("resources", json("categories" to cats, "op" to "begin", "type" to "character", "size" to dlSize, "sha256" to dlSha))
            assertEquals(0L, upInit.getLong("written"))
            val upId = upInit.getString("id")
            val firstHalf = folder.newFile("up-half.bin").apply { writeBytes(fullBytes.copyOfRange(0, split)) }
            assertEquals(split.toLong(), peer.uploadFile(upId, firstHalf, 0L, split.toLong()))
            val resumedMeta = peer.request("resources", json("categories" to cats, "op" to "begin", "type" to "character", "size" to dlSize, "sha256" to dlSha))
            assertEquals(upId, resumedMeta.getString("id"))
            assertEquals(split.toLong(), resumedMeta.getLong("written"))
            val mismatch = assertThrows(PocketPeer.UploadOffsetMismatchException::class.java) {
                peer.uploadFile(upId, fullFile, 0L, dlSize)
            }
            assertEquals(split.toLong(), mismatch.serverWritten)
            assertEquals(dlSize, peer.uploadFile(upId, fullFile, mismatch.serverWritten, dlSize))
            peer.request("resources", json("categories" to cats, "op" to "finish", "id" to upId))
            peer.request("resources", json("categories" to cats, "op" to "commit"))

            input.write("quit\n")
            input.close()
            assertEquals(0, child.waitFor())
        } finally {
            child.destroyForcibly()
        }
    }
}
