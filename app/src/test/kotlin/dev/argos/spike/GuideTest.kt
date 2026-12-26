package dev.argos.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GuideTest {
    @Test
    fun saysWhyTheInstallationStopped() {
        val network = listOf(
            "java.net.UnknownHostException: Unable to resolve host \"dl-cdn.alpinelinux.org\": No address associated with hostname",
            "WARNING: fetching https://dl-cdn.alpinelinux.org/alpine/v3.24/main: temporary error (try again later)",
            "TypeError: fetch failed\n  [cause]: Error: getaddrinfo EAI_AGAIN registry.npmjs.org",
            "npm error code ENOTFOUND",
        )
        network.forEach { assertEquals(it, R.string.onb_why_network, whyStopped(it)) }
        listOf("ENOSPC: no space left on device, write", "tar: write error: No space left on device")
            .forEach { assertEquals(it, R.string.onb_why_space, whyStopped(it)) }
        assertNull(whyStopped("integrity does not match the registry"))
        assertNull(whyStopped("claude: Segmentation fault"))
    }
}
