package com.time_inside.desket_pocket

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
        assertNull(discoveryAnnouncement("8.8.8.8", valid))
        assertNull(discoveryAnnouncement("172.32.0.1", valid))
        assertNull(discoveryAnnouncement("127.0.0.1", valid))
        assertNull(discoveryAnnouncement("10.1.2.3", "{}"))
        assertNull(discoveryAnnouncement("10.1.2.3", "not json"))
        assertNull(discoveryAnnouncement("10.1.2.3", valid.replace("desket-pocket-v1", "other")))
        assertNull(discoveryAnnouncement("10.1.2.3", valid.replace(fingerprint, "invalid")))
    }
}
