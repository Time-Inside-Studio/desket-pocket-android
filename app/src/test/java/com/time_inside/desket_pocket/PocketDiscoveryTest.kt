package com.time_inside.desket_pocket

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PocketDiscoveryTest {
    private val fingerprint = "a".repeat(43)
    private val valid = """{"protocol":"desket-pocket-v1","fingerprint":"$fingerprint"}"""

    @Test fun acceptsPrivateAnnouncementAndUsesSourceAddress() {
        assertEquals("192.168.4.8:39761" to fingerprint, discoveryAnnouncement("192.168.4.8", valid))
        assertEquals("172.16.0.1:39761" to fingerprint, discoveryAnnouncement("172.16.0.1", valid))
    }

    @Test fun rejectsUntrustedOrMalformedAnnouncements() {
        assertNull(discoveryAnnouncement("100.82.3.4", valid))
        assertNull(discoveryAnnouncement("8.8.8.8", valid))
        assertNull(discoveryAnnouncement("172.32.0.1", valid))
        assertNull(discoveryAnnouncement("127.0.0.1", valid))
        assertNull(discoveryAnnouncement("10.1.2.3", "{}"))
        assertNull(discoveryAnnouncement("10.1.2.3", "not json"))
        assertNull(discoveryAnnouncement("10.1.2.3", valid.replace("desket-pocket-v1", "other")))
        assertNull(discoveryAnnouncement("10.1.2.3", valid.replace(fingerprint, "invalid")))
    }

    @Test fun routesRequireVpnAndSurviveTemporaryTailnetDisconnection() {
        val lan = "192.168.33.42:39761"
        val vpn = "100.88.1.5:39761"
        val cached = cachedRoutes(lan, listOf(lan, "100.100.100.100:39761", "8.8.8.8:39761"), listOf(vpn))
        assertEquals(setOf(lan, vpn), cached)
        assertEquals(listOf(lan), routeCandidates(cached.toList(), vpn = false))
        assertEquals(cached, routeCandidates(cached.toList(), vpn = true).toSet())
        val updated = "100.77.1.2:39761"
        assertEquals(setOf(lan, updated), cachedRoutes(lan, listOf(updated), cached.toList()))
        assertEquals(emptyList<String>(), routeCandidates(listOf("100.89.1.4:443:39761", "100.99.3.4:80"), vpn = true))
    }

    @Test fun routesSupportIpv6AndPrioritizeTailnetWhenOffLan() {
        val lan = "192.168.33.42:39761"
        val vpn = "100.88.1.5:39761"
        val vpnV6 = "[fd7a:115c:a1e0::5]:39761"
        val globalV6 = "[240e:3b0::12]:39761"
        val cached = cachedRoutes(lan, listOf(lan, globalV6, vpnV6, "100.100.100.100:39761", "8.8.8.8:39761"), listOf(vpn))
        assertEquals(setOf(lan, vpn, vpnV6, globalV6), cached)
        assertEquals(setOf(lan, globalV6), routeCandidates(cached.toList(), vpn = false).toSet())
        assertEquals(cached, routeCandidates(cached.toList(), vpn = true).toSet())
        assertEquals(
            listOf(vpn, vpnV6, lan, globalV6),
            orderPairingEndpoints(listOf(lan, globalV6, vpn, vpnV6), vpn = true) { false },
        )
        assertEquals(
            listOf(lan, vpn, vpnV6, globalV6),
            orderPairingEndpoints(listOf(lan, globalV6, vpn, vpnV6), vpn = true) { it == lan },
        )
    }

    @Test fun directLanSkipsVpnAndFailedLanFallsBackToFastestRoute() = runBlocking {
        val lan = "192.168.3.4:39761"
        val vpn = "100.80.2.1:39761"
        val candidates = listOf(vpn, lan, "10.0.4.1:39761")
        assertEquals(lan, selectRoute(candidates, { it == lan }) { endpoint ->
            assertEquals(lan, endpoint)
            15L
        })
        assertEquals(vpn, selectRoute(candidates, { it == lan }) { endpoint ->
            when (endpoint) { lan -> null; vpn -> 23L; else -> 70L }
        })
    }
}
