package dev.accontrol.gree

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Gree local-protocol crypto.
 *  - V1 (most modules, incl. FW 1.2.1): AES-128-ECB, PKCS7 padding, Base64.
 *  - V2 (some newer modules): AES-128-GCM with a fixed nonce and AAD; the
 *    16-byte tag travels next to "pack" as a separate Base64 "tag" field.
 */
object GreeCrypto {
    const val GENERIC_KEY = "a3K8Bx%2r8Y7#xDh"
    const val GENERIC_GCM_KEY = "{yxAHAY_Lm6pbC/<"

    private val GCM_NONCE = byteArrayOf(
        0x54, 0x40, 0x78, 0x44, 0x49, 0x67, 0x5a, 0x51, 0x6c, 0x5e, 0x63, 0x13
    )
    private val GCM_AAD = "qualcomm-test".toByteArray(Charsets.US_ASCII)

    private fun key(k: String) = SecretKeySpec(k.toByteArray(Charsets.UTF_8), "AES")
    private val b64Enc get() = Base64.getEncoder()
    // MIME decoder ignores stray newlines/whitespace some firmwares add.
    private val b64Dec get() = Base64.getMimeDecoder()

    fun encryptEcb(plain: String, k: String): String {
        val c = Cipher.getInstance("AES/ECB/PKCS5Padding") // PKCS5 == PKCS7 for 16-byte blocks
        c.init(Cipher.ENCRYPT_MODE, key(k))
        return b64Enc.encodeToString(c.doFinal(plain.toByteArray(Charsets.UTF_8)))
    }

    /** Decrypts without trusting the padding: everything after the last '}' is dropped. */
    fun decryptEcb(b64: String, k: String): String {
        val c = Cipher.getInstance("AES/ECB/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(k))
        return trimJson(String(c.doFinal(b64Dec.decode(b64)), Charsets.UTF_8))
    }

    class Sealed(val pack: String, val tag: String)

    fun encryptGcm(plain: String, k: String): Sealed {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(k), GCMParameterSpec(128, GCM_NONCE))
        c.updateAAD(GCM_AAD)
        val out = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        val ct = out.copyOfRange(0, out.size - 16)
        val tag = out.copyOfRange(out.size - 16, out.size)
        return Sealed(b64Enc.encodeToString(ct), b64Enc.encodeToString(tag))
    }

    fun decryptGcm(b64: String, tagB64: String, k: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(k), GCMParameterSpec(128, GCM_NONCE))
        c.updateAAD(GCM_AAD)
        val plain = c.doFinal(b64Dec.decode(b64) + b64Dec.decode(tagB64))
        return trimJson(String(plain, Charsets.UTF_8))
    }

    private fun trimJson(s: String): String {
        val end = s.lastIndexOf('}')
        require(end >= 0) { "not JSON" }
        val start = s.indexOf('{')
        require(start in 0..end) { "not JSON" }
        return s.substring(start, end + 1)
    }
}
