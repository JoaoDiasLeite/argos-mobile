package dev.argos.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class ReportTest {
    @Test
    fun whatIsPrivateIsTakenOut() {
        val hidden = listOf(
            "sk-ant-api03-AbCdEf0123456789_xyz" to "key sk-ant-api03-AbCdEf0123456789_xyz here",
            "ghp_0123456789abcdefghijABCDEFGHIJ012345" to "ghp_0123456789abcdefghijABCDEFGHIJ012345",
            "hunter2" to "git clone https://ana:hunter2@example.com/x.git",
            "ana" to "ssh ana@192.168.1.20 refused",
            "192.168.1.20" to "connect to 192.168.1.20 port 22",
            "shhh" to "password=shhh",
            "s3cr3t" to "{\"access_token\": \"s3cr3t\"}",
            "eyJhbGciOi" to "Authorization: Bearer eyJhbGciOi.abc",
            "loja" to "no such file /root/projects/loja/src/a.ts",
            "MIIEow" to "-----BEGIN RSA PRIVATE KEY-----\nMIIEow\n-----END RSA PRIVATE KEY-----",
            "0f3a9b" to "id 0f3a9b7c1d2e3f4a5b6c7d8e9f0a1b2c3d4e5f6a",
        )
        hidden.forEach { (secret, text) -> assertFalse(Report.clean(text), secret in Report.clean(text)) }
    }

    @Test
    fun whatTellsOfTheErrorStays() {
        val trace = """
            Fatal: Antigravity CLI requires a glibc-based Linux distribution; exit code: 1
            java.lang.IllegalStateException: closed
                at dev.argos.spike.HomeWidget${'$'}Companion.updateEverythingThatIsOnTheScreen2(HomeWidget.kt:42)
                at androidx.compose.runtime.internal.ComposableLambdaImpl.invoke(ComposableLambda.kt:121)
            /data/user/0/io.github.joaodiasleite.argos/files/rootfs/bin/busybox
        """.trimIndent()
        assertEquals(trace, Report.clean(trace))
    }

    @Test
    fun theAddressHoldsBothAndIsNeverTooLong() {
        fun body(url: String) = URLDecoder.decode(url.substringAfter("&body="), "UTF-8")
        val short = Report.address("It closes & stops\nwhen I tap", "Argos 1.0")
        assertEquals("It closes & stops", URLDecoder.decode(short.substringAfter("?title=").substringBefore("&body="), "UTF-8"))
        assertEquals("It closes & stops\nwhen I tap\n\n```\nArgos 1.0\n```\n", body(short))
        val long = Report.address("Não abre 😀".repeat(20), "linha com acentos é\n".repeat(900))
        assertTrue(long.length <= 6000 && body(long).startsWith("Não abre 😀") && body(long).endsWith("```\n"))
        assertTrue(Report.address("😀é".repeat(4000), "x".repeat(9000)).length <= 6000)
    }
}
