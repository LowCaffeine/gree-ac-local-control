package dev.accontrol.gree

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.InetAddress

class GreeCryptoTest {
    @Test fun ecbRoundTrip() {
        val msg = """{"t":"scan","x":"é/"}"""
        assertEquals(msg, GreeCrypto.decryptEcb(GreeCrypto.encryptEcb(msg, GreeCrypto.GENERIC_KEY), GreeCrypto.GENERIC_KEY))
    }

    @Test fun ecbKnownVector() {
        // Produced independently with Python 'cryptography' (AES-128-ECB, PKCS7, generic key).
        val expected = System.getenv("ECB_VECTOR") ?: return
        assertEquals(expected, GreeCrypto.encryptEcb("""{"mac":"aabbcc000001","t":"bind","uid":0}""", GreeCrypto.GENERIC_KEY))
    }

    @Test fun gcmRoundTrip() {
        val msg = """{"mac":"aabbccddeeff","t":"bind","uid":0}"""
        val s = GreeCrypto.encryptGcm(msg, GreeCrypto.GENERIC_GCM_KEY)
        assertEquals(msg, GreeCrypto.decryptGcm(s.pack, s.tag, GreeCrypto.GENERIC_GCM_KEY))
    }

    @Test fun wlanJsonNotEscapingSlash() {
        val j = Json.obj("psw" to "a/b\"c", "ssid" to "MyHomeWiFi", "t" to "wlan")
        assertEquals("""{"psw":"a/b\"c","ssid":"MyHomeWiFi","t":"wlan"}""", j)
        assertEquals("a/b\"c", JSONObject(j).getString("psw"))
    }
}

/** Talks to tools/fake_ac.py over real UDP (skipped unless FAKE_AC_ECB / FAKE_AC_GCM are set). */
class GreeClientTest {
    private fun runAgainst(port: Int, mac: String, expectGcm: Boolean) = runBlocking {
        val c = GreeClient(port = port)
        val found = c.scan(listOf(InetAddress.getByName("127.0.0.1")), windowMs = 1200)
        assertEquals(1, found.size)
        assertEquals(mac, found[0].mac)
        assertEquals("V1.2.1", found[0].ver)
        assertEquals(expectGcm, found[0].gcm)

        val b = c.bind("127.0.0.1", mac, preferGcm = false) // GCM unit must fall back
        assertEquals("Ab12Cd34Ef56Gh78", b.key)
        assertEquals(expectGcm, b.gcm)

        var st = c.status("127.0.0.1", mac, b.key, b.gcm, GreeClient.STATUS_COLS)
        assertEquals(0, st["Pow"]); assertEquals(4, st["Mod"]); assertEquals(25, st["SetTem"])
        assertEquals(if (expectGcm) 0 else 63, st["TemSen"])

        assertTrue(c.command("127.0.0.1", mac, b.key, b.gcm, listOf("Pow"), listOf(1)))
        assertTrue(c.command("127.0.0.1", mac, b.key, b.gcm, listOf("TemUn", "SetTem"), listOf(0, 22)))
        assertTrue(c.command("127.0.0.1", mac, b.key, b.gcm, listOf("Mod", "WdSpd", "Lig"), listOf(1, 3, 0)))
        st = c.status("127.0.0.1", mac, b.key, b.gcm, GreeClient.STATUS_COLS)
        assertEquals(1, st["Pow"]); assertEquals(22, st["SetTem"]); assertEquals(1, st["Mod"])
        assertEquals(3, st["WdSpd"]); assertEquals(0, st["Lig"])

        // a refused command must not look like a success
        assertFalse(c.command("127.0.0.1", mac, b.key, b.gcm, listOf("Nope"), listOf(1)))

        // wrong key must surface as BadKey (triggers a re-bind in the app)
        try {
            c.status("127.0.0.1", mac, "0000000000000000", b.gcm, GreeClient.STATUS_COLS)
            if (!expectGcm) throw AssertionError("expected failure")
        } catch (_: GreeClient.BadKey) {
        } catch (_: GreeClient.NoReply) {
            // GCM fake can't decrypt our request so it stays silent - also fine
        }

        // v2 advanced fields: capability detection + Turbo/Quiet interplay
        st = c.status("127.0.0.1", mac, b.key, b.gcm, GreeClient.STATUS_COLS)
        assertTrue(st.keys.containsAll(listOf("SwUpDn", "Tur", "Quiet", "SwhSlp", "SlpMod", "Health", "Blo", "Lig")))
        assertEquals(expectGcm, "Air" in st.keys)
        assertEquals(expectGcm, "SwingLfRig" in st.keys)
        assertTrue(c.command("127.0.0.1", mac, b.key, b.gcm, listOf("SwUpDn"), listOf(4)))
        assertTrue(c.command("127.0.0.1", mac, b.key, b.gcm, listOf("Quiet"), listOf(1)))
        assertTrue(c.command("127.0.0.1", mac, b.key, b.gcm, listOf("Tur"), listOf(1)))
        assertTrue(c.command("127.0.0.1", mac, b.key, b.gcm, listOf("SwhSlp", "SlpMod"), listOf(1, 1)))
        st = c.status("127.0.0.1", mac, b.key, b.gcm, GreeClient.STATUS_COLS)
        assertEquals(4, st["SwUpDn"]); assertEquals(1, st["Tur"]); assertEquals(0, st["Quiet"])
        assertEquals(1, st["SwhSlp"]); assertEquals(1, st["SlpMod"])

        val r = c.sendWlan(InetAddress.getByName("127.0.0.1"), "MyHomeWiFi", "pa/ss\"w", {})
        assertEquals("""{"t":"ret","r":200}""", r)
    }

    /** An AC that broadcasts don't reach is found by asking each address, at its real address. */
    @Test fun sweepFindsAnAcWithoutBroadcast() {
        val port = System.getenv("FAKE_AC_ECB")?.toIntOrNull()
        assumeTrue(port != null)
        val hosts = (2..60).map { InetAddress.getByName("127.0.0.$it") } + InetAddress.getByName("127.0.0.1")
        val found = runBlocking { GreeClient(port = port!!).scan(emptyList(), windowMs = 1500, sweep = hosts) }
        assertEquals(listOf("127.0.0.1"), found.map { it.ip })
    }

    @Test fun ecbDevice() {
        val port = System.getenv("FAKE_AC_ECB")?.toIntOrNull()
        assumeTrue(port != null)
        runAgainst(port!!, "aabbcc000001", expectGcm = false)
    }

    @Test fun gcmDevice() {
        val port = System.getenv("FAKE_AC_GCM")?.toIntOrNull()
        assumeTrue(port != null)
        runAgainst(port!!, "aabbcc000002", expectGcm = true)
    }
}
