package dev.argos.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The texts are what OpenSSH 9.6 wrote on a terminal. */
class SshWatchTest {
    private val unknown = "\rThe authenticity of host '[10.0.0.1]:2201 ([10.0.0.1]:2201)' can't be established.\r\n" +
        "ED25519 key fingerprint is SHA256:jbSS8IY+E2ZRulCoFaaEI4AnAW5evUQfP3q6fD2x1ds.\r\n" +
        "This key is not known by any other names.\r\nAre you sure you want to continue connecting (yes/no/[fingerprint])? "

    private fun watch(vararg pieces: String) = SshWatch().apply { pieces.forEach { output(it) } }

    @Test
    fun readsTheKeyWhileItIsAskedAbout() {
        val watch = watch(*unknown.chunked(37).toTypedArray())
        val question = watch.question()!!
        assertEquals("[10.0.0.1]:2201 ([10.0.0.1]:2201)", question.host)
        assertEquals("ED25519", question.type)
        assertEquals("SHA256:jbSS8IY+E2ZRulCoFaaEI4AnAW5evUQfP3q6fD2x1ds", question.fingerprint)
        watch.output("yes\r\n")
        assertNull(watch.question())
        // The form of OpenSSH 10, with a colon.
        assertEquals("SHA256:abc", watch(unknown.replace("fingerprint is SHA256:jbSS8IY+E2ZRulCoFaaEI4AnAW5evUQfP3q6fD2x1ds", "fingerprint is: SHA256:abc")).question()?.fingerprint)
    }

    @Test
    fun saysWhyItEnded() {
        fun why(text: String, status: Int = 255) = watch(text).problem(status)
        assertEquals(SshWatch.Problem.NotTrusted, why(unknown + "no\r\nHost key verification failed.\r\r\n"))
        assertEquals(SshWatch.Problem.KeyDenied, why("tester@10.0.0.1: Permission denied (publickey,password,keyboard-interactive).\r\r\n"))
        val wrong = "\rtester@10.0.0.1's password: \r\nPermission denied, please try again.\r\r\n"
        assertEquals(SshWatch.Problem.PasswordDenied, why(wrong + wrong + "tester@10.0.0.1: Permission denied (publickey,password).\r\r\n"))
        assertEquals(SshWatch.Problem.Refused, why("ssh: connect to host 10.0.0.1 port 2299: Connection refused\r\r\n"))
        assertEquals(SshWatch.Problem.Name, why("ssh: Could not resolve hostname nope.invalid: Name or service not known\r\r\n"))
        assertEquals(SshWatch.Problem.Timeout, why("ssh: connect to host 10.0.0.1 port 22: Operation timed out\r\r\n"))
        assertEquals(SshWatch.Problem.NoCli, why("bash: claude: command not found", 127))
        // A shell that ended by itself is no problem of the connection.
        assertNull(why("Connection refused\r\nlogout\r\n", 1))
        assertNull(why("logout", 0))
    }

    @Test
    fun aChangedKeyShowsTheNewOne() {
        val watch = watch(
            "@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@@\r\n@    WARNING: REMOTE HOST IDENTIFICATION HAS CHANGED!     @\r\n",
            "IT IS POSSIBLE THAT SOMEONE IS DOING SOMETHING NASTY!\r\nThe fingerprint for the ED25519 key sent by the remote host is\r\nSHA256:jbSS8IY+E2ZRulCoFaaEI4AnAW5evUQfP3q6fD2x1ds.\r\n",
            "Host key for [10.0.0.1]:2201 has changed and you have requested strict checking.\r\nHost key verification failed.\r\n",
        )
        assertEquals(SshWatch.Problem.KeyChanged, watch.problem(255))
        assertEquals("SHA256:jbSS8IY+E2ZRulCoFaaEI4AnAW5evUQfP3q6fD2x1ds", watch.shownKey)
    }
}
