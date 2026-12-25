package dev.argos.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private const val APP_ID = "22222222-2222-4222-8222-222222222222"
private const val CHAT_ID = "11111111-1111-4111-8111-111111111111"

class BackupListsTest {
    private val general = Project("general", "Geral", "/root/work", 1)
    private val app = Project(APP_ID, "App", "/root/projects/app", 2)
    private val chat = ChatRecord(CHAT_ID, "Olá", Cli.CLAUDE.id, "default", APP_ID, 3, chat = true, tags = listOf("casa"))
    private val server = Server("s1", "Casa", "10.0.0.1", 22, "eu", true, true, false, "nota\nduas", Elevation.Ask, "su -")

    @Test
    fun comesBackAsItWent() {
        val read = BackupLists.read(BackupLists(listOf(general, app), listOf(chat), listOf(server)).write())!!
        assertEquals(listOf(general, app), read.projects)
        assertEquals(listOf(chat), read.chats)
        assertEquals(listOf(server), read.servers)
    }

    @Test
    fun leavesOutWhatArgosWouldNotHaveMade() {
        val read = BackupLists.read(
            BackupLists(
                listOf(
                    general.copy(path = "/root"), app.copy(path = "/root/projects/.."), app.copy(path = "/root/projects/a/b"),
                    app.copy(id = "x; rm"), app.copy(path = "/root/.argos/accounts"),
                ),
                listOf(chat, chat.copy(id = "\$(id)"), chat.copy(cliId = "outro")),
                listOf(server.copy(host = "-oProxyCommand=x"), server.copy(user = "a b"), server.copy(port = 0), server.copy(id = "")),
            ).write(),
        )!!
        assertEquals(0, read.projects.size)
        // Its project went, and it with it.
        assertEquals(0, read.chats.size)
        assertEquals(0, read.servers.size)
    }

    @Test
    fun knowsWhatIsNoBackup() {
        assertNull(BackupLists.read("{}"))
        assertNull(BackupLists.read("x"))
        assertNull(BackupLists.read("{\"format\":\"argos-android-backup\",\"version\":2}"))
    }
}
