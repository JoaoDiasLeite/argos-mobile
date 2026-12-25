package dev.argos.spike

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EnvelopeTest {
    /** Closed by Node, as the desktop app does. */
    private val sealed = JSONObject(
        """{"kdf":"scrypt","salt":"AAECAwQFBgcICQoLDA0ODw==","iv":"EBESExQVFhcYGRob","tag":"GaXDbfSzAt6IWkQ8Rz4ycA==","data":"p3Tirmhfy3EOkWeY6OZ4VTlMtmBi29CYAPoTQ4mkPsEZ4IEaTnd0YHmG9kNCKsZqlK3dgayslSRJdAeR0yox+h69G57fG46bBsFazkmRj30qiHGkDEtoI2YzvzbFnWFqAshIRlPGRTzN00cxSujk+kJNHzzD"}""",
    )

    @Test
    fun makesTheKeyOfTheStandard() {
        // The second of the examples in RFC 7914, its first half.
        val key = Envelope.scrypt("password".toByteArray(), "NaCl".toByteArray(), 1024, 8, 16, 32)
        assertEquals("fdbabe1c9d3472007856e7190d01e9fe7c6ad7cbc8237830e77376634b373162", key.joinToString("") { "%02x".format(it) })
    }

    @Test
    fun opensWithThePassphraseAlone() {
        val found = Envelope.open(sealed, "olá mundo")!!
        assertEquals(setOf("h1", "c1"), found.keys)
        // A password may begin and end with a space on purpose.
        assertEquals(" p w ", found["h1"]!!.login)
        assertEquals("root", found["h1"]!!.elevation)
        assertNull(Envelope.open(sealed, "ola mundo"))
        assertNull(Envelope.open(sealed, ""))
        assertNull(Envelope.open(JSONObject(), "olá mundo"))
    }
}
