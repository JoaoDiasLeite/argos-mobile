package dev.argos.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RunningAgentTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun process(pid: Int, group: Int, front: Int, vararg words: String) {
        val home = File(folder.root, "$pid").apply { mkdirs() }
        File(home, "stat").writeText("$pid (a (b) c) S 1 $group 100 34816 $front 4194304 0")
        File(home, "cmdline").writeText(words.joinToString("") { it + "\u0000" })
    }

    private fun found() = RunningAgent.of(100, folder.root)

    @Test
    fun followsWhatIsInFront() {
        process(100, 100, 101, "proot", "-r", "/rootfs", "sh", "-c", "bash -l")
        process(101, 101, 101, "bash", "-l")
        assertNull(found())
        process(100, 100, 102, "proot")
        process(102, 102, 102, "claude")
        assertEquals(Cli.CLAUDE, found())
        // Stopped with ctrl+z it is still there, but the shell has the keys.
        process(100, 100, 101, "proot")
        assertNull(found())
    }

    @Test
    fun findsItBehindAScript() {
        process(100, 100, 100, "proot", "sh", "-c", "s=1; agy -c")
        process(103, 100, 100, "/opt/argos/cli/gemini/.local/bin/agy", "-c")
        assertEquals(Cli.GEMINI, found())
    }

    @Test
    fun readsTheNameItWasStartedWith() {
        assertEquals(Cli.CODEX, RunningAgent.named("node\u0000/opt/argos/cli/codex/bin/codex\u0000resume\u0000"))
        assertNull(RunningAgent.named("vim\u0000claude\u0000"))
        assertNull(RunningAgent.named(""))
    }

    @Test
    fun nothingWhenTheTerminalIsGone() {
        assertNull(found())
        process(100, 100, -1, "claude")
        assertNull(found())
    }
}
