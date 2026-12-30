package dev.accontrol.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingWritesTest {
    private val mac = "aabbcc000001"
    private val pow = setOf("Pow")
    private val p = PendingWrites()

    @Test fun failureRestoresTheOldValue() {
        val id = p.begin(mac, pow) { 0 }
        assertTrue(p.isPending(mac))
        assertEquals(mapOf("Pow" to 0), p.fail(mac, pow, id))
        assertFalse(p.isPending(mac))
    }

    @Test fun olderFailureKeepsTheNewerValue() {
        val on = p.begin(mac, pow) { 0 }
        val off = p.begin(mac, pow) { 1 }
        assertTrue(p.isSuperseded(mac, pow, on)); assertFalse(p.isSuperseded(mac, pow, off))
        assertTrue(p.fail(mac, pow, on).isEmpty())
        // The unconfirmed "on" must not come back either.
        assertEquals(mapOf("Pow" to 0), p.fail(mac, pow, off))
    }

    @Test fun failureAfterASuccessRestoresTheConfirmedValue() {
        p.begin(mac, pow) { 0 }
        val second = p.begin(mac, pow) { 1 }
        p.succeed(mac, mapOf("Pow" to 1))
        assertEquals(mapOf("Pow" to 1), p.fail(mac, pow, second))
    }

    @Test fun skippedChangeFinishingLastIsHarmless() {
        val first = p.begin(mac, pow) { 0 }
        p.begin(mac, pow) { 1 }
        p.succeed(mac, mapOf("Pow" to 0))
        assertTrue(p.isSuperseded(mac, pow, first))
        assertTrue(p.fail(mac, pow, first).isEmpty())
        assertFalse(p.isPending(mac))
    }

    @Test fun fieldsAndAcsAreIndependent() {
        val id = p.begin(mac, pow) { 0 }
        p.begin(mac, setOf("Mod")) { 1 }
        p.begin("aabbcc000002", pow) { 1 }
        assertFalse(p.isSuperseded(mac, pow, id))
        assertEquals(mapOf("Pow" to 0), p.fail(mac, pow, id))
    }
}
