package dev.argos.spike

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalNetTest {
    @Test
    fun `private addresses and local names are local`() {
        listOf("192.168.1.10", "10.0.0.12", "172.16.0.1", "172.31.9.9", "169.254.3.4", "nas", "nas.local", "fe80::1", "fd00::2", "[fd00::2]")
            .forEach { assertTrue(it, LocalNet.isLocal(it)) }
    }

    @Test
    fun `public addresses and names are not`() {
        listOf("example.com", "8.8.8.8", "172.32.0.1", "192.169.1.1", "2001:db8::1", "localhost", "", "10.example.com")
            .forEach { assertFalse(it, LocalNet.isLocal(it)) }
    }
}
