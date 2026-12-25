package dev.argos.spike

import dev.argos.spike.SecretPrompt.Kind
import dev.argos.spike.SecretResponder.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val LOGIN = "joao@10.0.0.5's password: "
private const val SUDO = "[sudo] password for joao: "

class SecretPromptTest {
    private fun kind(tail: String) = SecretPrompt.match(tail, "joao", "10.0.0.5")?.kind

    @Test
    fun knowsThePrompts() {
        listOf(LOGIN, "(joao@10.0.0.5) Password: ", "JOAO@10.0.0.5's password:").forEach { assertEquals(it, Kind.Login, kind("x\r\n$it")) }
        listOf(SUDO, "[sudo] palavra-passe para joao: ", "Password: ", "Senha:  ").forEach { assertEquals(it, Kind.Sudo, kind("x\r\n$it")) }
        assertTrue(SecretPrompt.match("Password: ", "joao", "10.0.0.5")!!.ambiguous)
    }

    @Test
    fun leavesTheRestAlone() {
        listOf(
            "joao@web:~$ ", "New password: ", "Retype new password: ", "(current) UNIX password: ",
            "echo [sudo] password for joao: done", "Password", "", "$SUDO\r\n",
            // An ssh to another machine, or as another user, made inside the session.
            "joao@10.0.0.6's password: ", "root@10.0.0.5's password: ", "(joao@db) Password: ",
        ).forEach { assertNull(it, kind("x\r\n$it")) }
    }

    @Test
    fun readsThroughEscapes() {
        val split = SecretPrompt.append(SecretPrompt.append("", "\u001B[?2004l$SUDO\u001B[3"), "1m")
        assertEquals(Kind.Sudo, kind(split))
        assertEquals(Kind.Sudo, kind(SecretPrompt.append("", "\u001B]0;title\u0007spinner\r$SUDO")))
        assertEquals(SecretPrompt.TAIL_MAX, SecretPrompt.append("old", "y".repeat(50_000)).length)
        assertEquals(Kind.Login, SecretPrompt.match("joao@[::1]:2222's password: ", "joao", "::1")?.kind)
    }
}

class SecretResponderTest {
    private val written = mutableListOf<String>()
    private var clock = 1_000_000L
    private var hint: Kind? = null
    private var login: String? = "login-pw"
    private var elevation: String? = "sudo-pw"
    private val source = object : SecretSource {
        override fun login() = login
        override fun elevation() = elevation
        override fun elevateCommand() = "sudo -i"
    }

    private fun terminal(loginOnly: Boolean = false) =
        SecretResponder("joao", "10.0.0.5", loginOnly, source, { written += it }, { hint = it }, { clock })

    @Test
    fun theGatewayAndTheServerEachGetTheirOwn() {
        val t = SecretResponder(
            "joao", "10.0.0.5", false, source, { written += it }, { hint = it }, { clock },
            SecretResponder.Gateway("g", "gate") { "gate-pw" },
        )
        t.output("\rg@gate's password: ")
        assertEquals(listOf("gate-pw\r"), written)
        clock += 2_000
        t.output("\r\n" + LOGIN)
        assertEquals(listOf("gate-pw\r", "login-pw\r"), written)
        // A third machine gets neither.
        clock += 2_000
        t.output("\r\nroot@other's password: ")
        assertEquals(2, written.size)
        assertNull(t.asking())
    }

    @Test
    fun signsInByItselfOnce() {
        val t = terminal()
        t.output(LOGIN)
        assertEquals(listOf("login-pw\r"), written)
        // Refused: the saved one is wrong, so it is not sent again, not even by the button.
        t.output("\r\nPermission denied, please try again.\r\n$LOGIN")
        assertEquals(1, written.size)
        assertEquals(Kind.Login, hint)
        clock += 2_000
        assertEquals(Outcome.NoSecret, t.send())
        t.sendTyped("right")
        assertEquals("right\r", written.last())
        assertNull(hint)
    }

    @Test
    fun waitsForATapOnAFirstConnection() {
        val t = terminal()
        t.output("Warning: Permanently added '10.0.0.5' (ED25519) to the list of known hosts.\r\n")
        t.output("banner ".repeat(200) + "\r\n")
        t.output(LOGIN)
        assertTrue(written.isEmpty())
        assertEquals(Kind.Login, hint)
        assertEquals(Outcome.Sent, t.send())
        assertEquals(listOf("login-pw\r"), written)
    }

    @Test
    fun doesNotSignInLateOrOnceTheUserTyped() {
        terminal().also { it.userTyped() }.output(LOGIN)
        val late = terminal()
        clock += SecretResponder.LOGIN_WINDOW_MS + 1
        late.output(LOGIN)
        terminal().output("root@10.0.0.9's password: ")
        assertTrue(written.isEmpty())
    }

    @Test
    fun neverAnswersSudoWithoutATap() {
        val t = terminal()
        t.output("$ cat notes\r\n$SUDO")
        assertTrue(written.isEmpty())
        assertEquals(Kind.Sudo, hint)
        assertEquals(Outcome.Sent, t.send())
        assertEquals(Outcome.Ignored, t.send())
        assertEquals(listOf("sudo-pw\r"), written)
    }

    @Test
    fun elevatesAndAnswersOnce() {
        val t = terminal()
        t.output("joao@web:~$ ")
        assertEquals(Outcome.Sent, t.elevate())
        t.output("sudo -i\r\n$SUDO")
        assertEquals(listOf("sudo -i\r", "sudo-pw\r"), written)
        t.output("\r\nSorry, try again.\r\n$SUDO")
        assertEquals(2, written.size)
        clock += 2_000
        assertEquals(Outcome.NoSecret, t.send())
    }

    @Test
    fun elevateStopsWhenLateTypedOverOrAlreadyAsked() {
        val late = terminal()
        late.elevate()
        clock += SecretResponder.ELEVATE_WINDOW_MS + 1
        late.output(SUDO)
        val typed = terminal()
        typed.elevate()
        typed.userTyped()
        typed.output(SUDO)
        assertEquals(listOf("sudo -i\r", "sudo -i\r"), written)
        // The command must not be typed as the password.
        clock += 2_000
        assertEquals(Outcome.Ignored, typed.elevate())
    }

    @Test
    fun typesWithoutAPromptOnlyWhenConfirmedAndWithoutEnter() {
        val t = terminal()
        t.output("joao@web:~$ ")
        assertEquals(Outcome.NoPrompt, t.send(force = true))
        assertEquals(Outcome.NoPrompt, t.send(force = true))
        assertEquals(Outcome.NoPrompt, t.send())
        assertEquals(Outcome.Sent, t.send(force = true))
        assertEquals(listOf("sudo-pw"), written)
    }

    @Test
    fun aBarePasswordPromptNeedsAYesToo() {
        val t = terminal()
        t.output("$ su -\r\nPassword: ")
        assertNull(hint)
        assertEquals(Outcome.NoPrompt, t.send())
        t.sendTyped("root-pw")
        assertEquals(listOf("root-pw"), written)
    }

    @Test
    fun aCliOnTheServerGetsOnlyTheLogin() {
        val t = terminal(loginOnly = true)
        t.output(LOGIN)
        clock += 2_000
        t.output("\r\n$SUDO")
        assertEquals(Outcome.Ignored, t.send())
        assertEquals(Outcome.Ignored, t.elevate())
        assertNull(hint)
        assertEquals(listOf("login-pw\r"), written)
    }

    @Test
    fun withNothingSavedTheButtonAsks() {
        login = null
        elevation = null
        val t = terminal()
        t.output(LOGIN)
        assertEquals(Kind.Login, hint)
        assertEquals(Outcome.NoSecret, t.send())
    }

    /** What a pty received from OpenSSH 8.9 to an Alpine 3.24 server with sudo 1.9.17, as it came. */
    @Test
    fun holdsAgainstARecordedServer() {
        fun recorded(command: String) = object : SecretSource {
            override fun login() = "login-pw"
            override fun elevation() = "sudo-pw"
            override fun elevateCommand() = command
        }
        val shell = "\u001B[?2004hweb:~$ "
        fun on(command: String) = SecretResponder("joao", "127.0.0.1", false, recorded(command), { written += it }, { hint = it }, { clock })

        val first = on("sudo -i")
        first.output("Warning: Permanently added '[127.0.0.1]:2222' (ED25519) to the list of known hosts.\r\r\n")
        first.output("\rjoao@127.0.0.1's password: ")
        assertTrue(written.isEmpty())
        assertEquals(Outcome.Sent, first.send())
        first.output("\r\n")
        first.output(shell)
        clock += 2_000
        assertEquals(Outcome.Sent, first.elevate())
        first.output("sudo -i\r\n\u001B[?2004l\r")
        first.output(
            "\r\nWe trust you have received the usual lecture from the local System\r\nAdministrator.\r\n\r\n" +
                "For security reasons, the password you type will not be visible.\r\n\r\n[sudo] password for joao: ",
        )
        first.output("\r\n")
        first.output("web:~# \u001B[6n")
        assertEquals(listOf("login-pw\r", "sudo -i\r", "sudo-pw\r"), written)
        assertNull(hint)

        written.clear()
        val again = on("su -")
        again.output("\rjoao@127.0.0.1's password: ")
        again.output("\r\n")
        again.output("Permission denied, please try again.\r\r\n\rjoao@127.0.0.1's password: ")
        assertEquals(listOf("login-pw\r"), written)
        assertEquals(Kind.Login, hint)
        clock += 2_000
        assertEquals(Outcome.NoSecret, again.send())
        again.sendTyped("right")
        again.output("\r\n$shell")
        clock += 2_000
        assertEquals(Outcome.Sent, again.elevate())
        again.output("su -\r\n\u001B[?2004l\r")
        again.output("Password: ")
        assertEquals(listOf("login-pw\r", "right\r", "su -\r", "sudo-pw\r"), written)
    }

    // What tmux 3.4 sent around a sudo prompt, recorded; only the lines above it are cut short.
    private val e = "\u001B"
    private val prompt = "[sudo] password for joao: "
    private val asks = listOf(
        "$e[1;23r$e[23;1H\n$e[22;9Hsudo -k; sudo -i\r\n$e[K$e[1;24r$e[23;1H",
        prompt,
        "$e[?7727h$e(B$e[m$e[?12l$e[?25h$e[?1006l$e[?1000l$e[?1002l$e[?1003l$e[1;1H$e[1;24r$e[23;27H",
    )
    private val repaint = "$e[?25l$e[21;1H40$e[K\r\nweb:~$ sudo -k; sudo -i$e[K\r\n$prompt$e[K$e[30m$e[42m\r\n" +
        "[0] 0:sudo*          \"web\" 18:37 24-Dec-26$e(B$e[m$e[?12l$e[?25h$e[23;27H"
    private val status = "$e[?25l$e[30m$e[42m$e[24;1H[0] 0:sudo*          \"web\" 18:38 24-Dec-26$e(B$e[m$e[?12l$e[?25h$e[23;27H"

    // The same line painted from where the cursor is, one row down: what it does when only the clock changed.
    private val clockTick = "$e[?25l$e[30m$e[42m\r\n[0] 0:sudo*          \"web\" 18:39 24-Dec-26$e(B$e[m$e[?12l$e[?25h$e[23;27H"

    @Test
    fun aPromptOutlivesWhatTmuxPaintsAroundIt() {
        val t = terminal()
        (asks + clockTick + repaint + status + clockTick).forEach {
            t.output(it)
            clock += 15_000
        }
        assertEquals(Kind.Sudo, hint)
        // The same in pieces, and all at once.
        repaint.chunked(40).forEach(t::output)
        assertEquals(Kind.Sudo, hint)
        assertEquals(Outcome.Sent, t.send())
        assertEquals(listOf("sudo-pw\r"), written)
        // Painted again before sudo answered: it is the prompt just answered.
        t.output(repaint)
        assertNull(hint)
        val once = terminal()
        clock += 5_000
        once.output(asks.joinToString("") + repaint)
        assertEquals(Kind.Sudo, once.asking())
    }

    @Test
    fun aPromptEndsWhenTmuxShowsSomethingElse() {
        val window = "$e[?25l$e[H$e[K\r\n$e[K\r\n$e[K$e[30m$e[42m\r\n[0] 0:sudo- 1:bash*$e(B$e[m$e[?12l$e[?25h$e[1;1H"
        val root = "$e[?25l$e[22;1Hweb:~$ sudo -k; sudo -i$e[6X\r\n$prompt$e[3X$e[23;30H$e[1K$e[?12l$e[?25h\r"
        val pane = "$e[?25l$e[24;1H[0] 0:bash*$e[?25h$e[23;40H"
        listOf(window, root, pane, "\r\nweb:~$ ").forEach { next ->
            val t = terminal()
            (asks + repaint).forEach(t::output)
            assertEquals(Kind.Sudo, t.asking())
            t.output(next)
            assertNull(next, t.asking())
        }
        // A redraw that never ends is not trusted for long.
        val t = terminal()
        (asks + "$e[?25l$e[H").forEach(t::output)
        clock += 2_000
        assertNull(t.asking())
    }

    @Test
    fun elevatesInsideTmux() {
        val t = terminal()
        assertEquals(Outcome.Sent, t.elevate())
        clock += 1_500
        (asks + repaint).forEach(t::output)
        assertEquals(listOf("sudo -i\r", "sudo-pw\r"), written)
    }
}
