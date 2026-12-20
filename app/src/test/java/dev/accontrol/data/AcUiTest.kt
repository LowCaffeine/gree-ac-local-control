package dev.accontrol.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AcUiTest {
    private val base = AcUi(mac = "aabbccddeeff", ip = "1.2.3.4", key = "k", gcm = false, name = "Test")

    @Test fun withMapsCoreAndExtras() {
        val d = base.with(mapOf("Pow" to 1, "Mod" to 2, "Lig" to 0, "Tur" to 1, "SwUpDn" to 3, "TemUn" to 0))
        assertEquals(1, d.pow); assertEquals(2, d.mod); assertEquals(0, d.lig)
        assertEquals(1, d.value("Tur")); assertEquals(3, d.value("SwUpDn"))
        assertFalse(d.extras.containsKey("TemUn"))
    }

    @Test fun revertRestoresPrevious() {
        val d = base.with(mapOf("Quiet" to 0, "Pow" to 0))
        val before = listOf("Quiet", "Pow").associateWith { d.value(it) }
        val changed = d.with(mapOf("Quiet" to 1, "Pow" to 1))
        val reverted = changed.with(before)
        assertEquals(0, reverted.value("Quiet")); assertEquals(0, reverted.pow)
    }

    @Test fun supports() {
        val d = base.copy(supported = setOf("Tur", "Lig"))
        assertTrue(d.supports("Tur")); assertFalse(d.supports("Air"))
    }
}
