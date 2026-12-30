package dev.argos.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteTextTest {
    private fun sh(command: String, path: String? = null): String {
        val builder = ProcessBuilder("sh", "-c", command).redirectErrorStream(true)
        if (path != null) builder.environment()["PATH"] = path + ":" + builder.environment()["PATH"]
        val process = builder.start()
        return process.inputStream.bufferedReader().readText().also { process.waitFor() }
    }

    @Test
    fun readsTheStatusOfThisMachine() {
        // A real answer, of whatever Linux runs the tests.
        val status = RemoteText.status("Welcome!\r\n" + sh(RemoteText.statusCommand(listOf("nginx", "a;b"))).replace("\n", "\r\n"), listOf("nginx"))!!
        assertNotNull(status.load)
        assertTrue(status.memoryKb!! > status.memoryFreeKb!!)
        assertTrue(status.uptimeSec!! > 0)
        assertFalse(status.services.any { it.name == "a;b" })
    }

    @Test
    fun readsServicesAndWhatFailed() {
        val text = """
            @@argos disk
            Filesystem 1024-blocks Used Available Capacity Mounted on
            /dev/sda1 1000 400 600 40% /
            /dev/sdb1 1000 950 50 95% /mnt/my data
            @@argos failed
            ● backup.service loaded failed failed Nightly
            rc 0
            @@argos services
            unit nginx
            LoadState=loaded
            ActiveState=active
            unit crond
            LoadState=not-found
            ActiveState=inactive
            @@argos end
        """.trimIndent()
        val status = RemoteText.status(text, emptyList())!!
        assertEquals(listOf("/mnt/my data" to 95, "/" to 40), status.disks.map { it.mount to it.percent })
        assertEquals(listOf("backup.service"), status.failed)
        assertEquals(listOf(RemoteText.Service("nginx", "active")), status.services)
        assertEquals("not-found", RemoteText.status(text, listOf("crond"))!!.services.last().state)
        // Without its own word that it ran, "nothing failed" is not said.
        assertNull(RemoteText.status(text.replace("rc 0", "rc 1"), emptyList())!!.failed)
        assertNull(RemoteText.status("bash: sh: not found", emptyList()))
    }

    @Test
    fun readsContainers() {
        val listing = RemoteText.containers(
            "motd\n@@argos sudo docker\n" +
                "0123456789ab|web|nginx:1|0.0.0.0:8080->80/tcp, :::8080->80/tcp, 53/udp|shop|Up 3 hours (healthy)\r\n" +
                "abcdef012345|job|img||<no value>|Exited (0) 2 days ago\nabcdef012346|old|img|Up 1 minute\nWARNING: x|y|z|w\n",
        )!!.containers!!
        assertEquals(listOf("old", "web", "job"), listing.map { it.name })
        assertEquals(listOf("8080→80"), listing[1].ports)
        assertEquals("shop", listing[1].project)
        assertEquals("sudo -n docker stop 0123456789ab", RemoteText.act(listing[1], RemoteText.Act.Stop))
        assertTrue(RemoteText.shell(listing[1]).startsWith("sudo docker exec -it 0123456789ab "))
        val none = RemoteText.containers("@@argos none")!!
        assertNull(none.containers)
        assertTrue(none.refused.isEmpty())
        assertNull(RemoteText.containers("no"))
    }

    private val pctList = """
        perl: warning: Setting locale failed.
        VMID       Status     Lock         Name
        101        stopped                 old
        102        running                 web
        103        stopped    backup       db
        7          running                 x
    """.trimIndent()

    @Test
    fun readsTheContainersOfAProxmoxNode() {
        val docker = "@@argos list docker\n0123456789ab|app|nginx|Up 1 hour\n"
        val both = RemoteText.containers("$docker@@argos sudo /usr/sbin/pct\n$pctList\n".replace("\n", "\r\n"))!!
        assertEquals(listOf("app", "web", "db", "old"), both.containers!!.map { it.name })
        assertEquals(listOf("Up 1 hour", "running", "stopped · backup", "stopped"), both.containers!!.map { it.status })
        assertEquals(listOf(true, true, false, false), both.containers!!.map { it.running })
        assertEquals("docker stop 0123456789ab", RemoteText.act(both.containers!![0], RemoteText.Act.Stop))
        val web = both.containers!![1]
        assertEquals("LXC 102", web.image)
        assertEquals("sudo /usr/sbin/pct enter 102", RemoteText.shell(web))
        assertNull(RemoteText.logs(web))
        // Never `pct stop`, which pulls the plug.
        assertEquals("sudo -n /usr/sbin/pct shutdown 102 --timeout 60", RemoteText.act(web, RemoteText.Act.Stop))
        assertEquals("sudo -n /usr/sbin/pct reboot 102 --timeout 60", RemoteText.act(web, RemoteText.Act.Restart))
        assertThrows(IllegalArgumentException::class.java) { RemoteText.shell(web.copy(id = "102; reboot")) }

        // One that refuses does not hide the other, and a node with none is not a server without the program.
        val refused = RemoteText.containers("$docker@@argos failed /usr/sbin/pct\nplease run as root\n")!!
        assertEquals(listOf("app"), refused.containers!!.map { it.name })
        assertEquals(listOf(RemoteText.Refusal("/usr/sbin/pct", "please run as root")), refused.refused)
        assertEquals(4, RemoteText.containers("@@argos failed docker\ndenied\n@@argos list /usr/sbin/pct\n$pctList\n200 running y\n")!!.containers!!.size)
        assertTrue(RemoteText.containers("@@argos none\n@@argos list /usr/sbin/pct\n\n")!!.containers!!.isEmpty())
    }

    @Test
    fun theProxmoxPartOfTheScriptRuns() {
        val folder = java.nio.file.Files.createTempDirectory("pct").toFile()
        fun program(name: String, body: String) = java.io.File(folder, name).apply {
            writeText("#!/bin/sh\n$body\n")
            setExecutable(true)
        }
        // The path is a fixed one, so the script is given that of the stand-in, and its answer the real one back.
        fun ask() = RemoteText.containers(
            sh(RemoteText.containersCommand().replace(RemoteText.PCT, "${folder.path}/pct"), folder.path).replace("${folder.path}/pct", RemoteText.PCT),
        )!!
        try {
            program("docker", "echo '0123456789ab|app|img|Up 2 days'")
            program("sudo", "exit 1")
            program("pct", "echo '102 running web'")
            assertEquals(listOf("app" to false, "web" to false), ask().containers!!.map { it.name to it.program.sudo })
            program("pct", "echo 'ipcc_send_rec[1] failed: Unknown error -1'; echo please run as root; exit 1")
            assertEquals(listOf(RemoteText.Refusal(RemoteText.PCT, "please run as root")), ask().refused)
            assertEquals(listOf("app"), ask().containers!!.map { it.name })
            program("sudo", "[ \"\$1 \$3\" = '-n list' ] && echo '102 running web'")
            assertEquals(listOf("app" to false, "web" to true), ask().containers!!.map { it.name to it.program.sudo })
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun theContainersScriptRuns() {
        val folder = java.nio.file.Files.createTempDirectory("docker").toFile()
        try {
            // An old Docker, which does not know the longer form.
            java.io.File(folder, "docker").apply {
                writeText("#!/bin/sh\ncase \"\$4\" in *Label*) echo no such function; exit 1;; esac\necho '0123456789ab|a b|img|Up 2 days'\n")
                setExecutable(true)
            }
            val found = RemoteText.containers(sh(RemoteText.containersCommand(), folder.path))!!.containers!!.single()
            assertEquals("a b", found.name)
            assertFalse(found.program.sudo)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun tmuxIsAskedForOnlyWhereItIs() {
        assertEquals(
            "cd '/srv'; command -v tmux >/dev/null 2>&1 && exec tmux new-session -A -s argos-claude \"\$SHELL\" -lc 'claude'; exec \$SHELL -lc 'claude'",
            SshLine.remote("/srv", "claude", "argos-claude"),
        )
        assertEquals("command -v tmux >/dev/null 2>&1 && exec tmux new-session -A -s argos; exec \$SHELL -l", SshLine.remote("", null, "argos"))
    }
}
