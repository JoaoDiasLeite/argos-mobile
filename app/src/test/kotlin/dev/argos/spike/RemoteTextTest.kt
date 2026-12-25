package dev.argos.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        ) as RemoteText.Listing.Found
        assertEquals(listOf("old", "web", "job"), listing.containers.map { it.name })
        assertEquals(listOf("8080→80"), listing.containers[1].ports)
        assertEquals("shop", listing.containers[1].project)
        assertEquals("sudo -n docker stop 0123456789ab", RemoteText.act(listing, listing.containers[1], RemoteText.Act.Stop))
        assertTrue(RemoteText.shell(listing, listing.containers[1]).startsWith("sudo docker exec -it 0123456789ab "))
        assertEquals(RemoteText.Listing.None, RemoteText.containers("@@argos none"))
        assertNull(RemoteText.containers("no"))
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
            val found = RemoteText.containers(sh(RemoteText.containersCommand(), folder.path)) as RemoteText.Listing.Found
            assertEquals("a b", found.containers.single().name)
            assertFalse(found.sudo)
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
