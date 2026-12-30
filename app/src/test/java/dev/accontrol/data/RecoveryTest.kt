package dev.accontrol.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryTest {
    private val known = setOf("aabbcc000001", "aabbcc000002")

    @Test fun knownAcCanBeAddedAgain() =
        assertEquals("aabbcc000001", joinedAc(listOf("aabbcc000002", "aabbcc000001"), known, "cc000001"))

    @Test fun otherKnownAcsAreNotMistakenForTheNewOne() {
        assertNull(joinedAc(listOf("aabbcc000002"), known, "cc000001"))
        assertNull(joinedAc(listOf("aabbcc000001", "aabbcc000002"), known, null))
    }

    @Test fun newAcIsFoundWithOrWithoutHint() {
        assertEquals("aabbcc000003", joinedAc(listOf("aabbcc000001", "aabbcc000003"), known, "0003"))
        assertEquals("aabbcc000003", joinedAc(listOf("aabbcc000001", "aabbcc000003"), known, null))
    }

    @Test fun rebindKeepsRetryingWithPauses() {
        assertFalse(rebindDue(1, Long.MAX_VALUE))
        assertTrue(rebindDue(2, 10_000)); assertFalse(rebindDue(2, 9_999))
        assertFalse(rebindDue(4, 20_000)); assertTrue(rebindDue(4, 30_000))
        assertTrue(rebindDue(5_000, 60_000))
    }

    @Test fun suggestedNetworkAvoids5GhzAndOldNames() {
        assertEquals("Home", suggestedSsid("Home", "Old", null))
        assertEquals("Home", suggestedSsid("Home_5G", "Home", null))
        assertEquals("Home_5G", suggestedSsid("Home_5G", null, null))
        assertEquals("Seen", suggestedSsid(null, null, "Seen"))
    }

    @Test fun setupFailureNamesTheStep() {
        assertTrue("didn't return" in setupFailure("Home", "a1b2c3d4", false, true, null))
        assertTrue("didn't reply" in setupFailure("Home", "a1b2c3d4", true, false, true))
        assertTrue("couldn't join" in setupFailure("Home", "a1b2c3d4", true, true, true))
        assertTrue("can't reach it" in setupFailure("Home", "a1b2c3d4", true, true, false))
    }

    @Test fun hostsCoverTheNetworkWithoutThePhone() {
        fun ip(vararg p: Int) = p.map { it.toByte() }.toByteArray()
        val h = hostsIn(ip(192, 168, 1, 50), 24).map { a -> a.joinToString(".") { (it.toInt() and 0xff).toString() } }
        assertEquals(253, h.size)
        assertEquals("192.168.1.1", h.first()); assertEquals("192.168.1.254", h.last())
        assertFalse("192.168.1.50" in h)
        assertTrue(hostsIn(ip(10, 0, 0, 5), 8).isEmpty())
    }

    @Test fun footerSaysOnlyWhatIsKnown() {
        assertEquals("Local control · Home", ControlPath.Local("Home").label)
        assertEquals("Local control · Wi‑Fi", ControlPath.Local(null).label)
        assertEquals("On Cafe · your ACs aren't reachable here", ControlPath.Local("Cafe", reachable = false).label)
    }

    @Test fun removedAcsReturnOnlyWhenAllowed() {
        val answered = listOf("aabbcc000001", "aabbcc000002", "aabbcc000003")
        val removed = setOf("aabbcc000001", "aabbcc000002", "aabbcc000009")
        assertTrue(returningAcs(answered, removed, null).isEmpty()) // background search
        assertEquals(setOf("aabbcc000001", "aabbcc000002"), returningAcs(answered, removed) { true })
        assertEquals(setOf("aabbcc000002"), returningAcs(answered, removed) { it.endsWith("0002") })
    }
}
