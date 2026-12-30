package dev.accontrol.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkJsonTest {
    private val ac = AcSnapshot(
        mac = "aabbcc000001", name = "Room 1", online = true, pow = 1, mod = 4, setTem = 25, wdSpd = 0,
        temSen = 23, caps = setOf("Pow", "Tur", "SwUpDn"), extras = mapOf("Tur" to 1, "Lig" to 0),
    )

    @Test fun listRoundTrip() {
        val b = LinkJson.listReply("r1", listOf(ac, ac.copy(mac = "x", temSen = null)))
        assertEquals("r1", LinkJson.id(b))
        val back = LinkJson.parseList(b)!!
        assertEquals(ac, back[0])
        assertNull(back[1].temSen)
    }

    @Test fun setRoundTripAndFilter() {
        val r = SetRequest("a", "aabbcc000001", "SetTem", 22)
        assertEquals(r, LinkJson.parseSet(LinkJson.setRequest(r)))
        assertNull(LinkJson.parseSet(LinkJson.setRequest(r.copy(opt = "Firmware"))))
    }

    @Test fun statusAndWith() {
        assertEquals(ac, LinkJson.parseStatus(LinkJson.status(null, ac)))
        assertEquals(0, ac.with("Tur", 0).value("Tur"))
        assertEquals(18, ac.with("SetTem", 18).setTem)
    }
}
