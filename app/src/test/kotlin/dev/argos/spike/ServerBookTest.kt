package dev.argos.spike

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerBookTest {
    private fun server(id: String, user: String = "joao") =
        Server(id, id, "$id.example.com", 22, user, useKey = true, favourite = false, production = false, notes = "")

    private val login = SharedLogin("l1", "Deploy", "deploy", useKey = false)

    @Test
    fun aLoginComesFromWhereTheServerSays() {
        val own = server("own")
        val shared = server("shared", "").copy(source = LoginSource.Shared, loginId = "l1")
        val group = server("grouped", "").copy(source = LoginSource.Group, groupId = "g1")
        val book = ServerBook(listOf(own, shared, group), listOf(login), listOf(ServerGroup("g1", "Client", "l1", "own")))
        assertEquals("joao", book.effective(own)?.user)
        assertEquals("deploy", book.effective(shared)?.user)
        assertFalse(book.effective(group)!!.useKey)
        assertEquals("l1", book.secretsId(group))
        assertEquals("own", book.secretsId(own))
        assertEquals(listOf("shared", "grouped"), book.using("l1").map { it.id })
        // One whose login is gone has none, and not another's.
        assertNull(book.effective(shared.copy(loginId = "gone")))
        assertNull(book.effective(group.copy(groupId = "")))
    }

    @Test
    fun theGatewayFollowsTheGroupUnlessToldOtherwise() {
        val gate = server("gate")
        val a = server("a").copy(groupId = "g1")
        val book = ServerBook(listOf(gate, a), emptyList(), listOf(ServerGroup("g1", "Client", gatewayId = "gate")))
        assertEquals("gate", book.gateway(a)?.id)
        assertNull(book.gateway(a.copy(gatewayId = "")))
        // The gateway may be in the group itself: it does not go through itself.
        assertNull(book.gateway(gate.copy(groupId = "g1")))
        assertTrue(book.gatewayGone(a.copy(gatewayId = "lost")))
        assertFalse(book.gatewayGone(a))
    }

    @Test
    fun theCommandLineIsWhole() {
        val a = server("a")
        assertTrue(SshLine.to(a, null).startsWith("ssh -o StrictHostKeyChecking=ask "))
        assertTrue(SshLine.to(a, null, "-t").endsWith(" -p 22 -i /root/.ssh/id_ed25519 -t joao@a.example.com"))
        val through = SshLine.to(a, server("gate").copy(port = 2201, useKey = false, user = "g"))
        assertTrue(through, " -o 'ProxyCommand=ssh -o Strict" in through && " -p 2201 -W [%h]:%p g@gate.example.com' joao@a" in through)
        assertTrue("BatchMode=yes" in SshLine.to(a, null, batch = true))
        assertNull(SshLine.remote("", null))
        assertEquals("exec \$SHELL -lc 'claude'", SshLine.remote("", "claude"))
        assertEquals("cd ~/'a b'; exec \$SHELL -l", SshLine.remote("~/a b", null))
        assertEquals("'/x; rm -rf /'", SshLine.place("/x; rm -rf /"))
    }

    @Test
    fun aServerComesBackAsItWas() {
        val whole = server("a").copy(
            groupId = "g", source = LoginSource.Shared, loginId = "l1", gatewayId = "", folder = "/srv", elevation = Elevation.Other,
            clis = mapOf("claude" to "/opt/claude"), services = listOf("nginx"), forwards = listOf(Forward(8080, "localhost", 80, "web")),
        )
        assertEquals(whole, ServerText.server(ServerText.write(whole)))
        assertEquals(server("b"), ServerText.server(ServerText.write(server("b"))))
        assertEquals(login, ServerText.login(ServerText.write(login)))
        // As 0.6.0 and earlier kept them.
        val old = ServerText.server(JSONObject("""{"id":"x","name":"X","host":"h","port":22,"user":"u","useKey":true}"""))!!
        assertEquals(LoginSource.Own, old.source)
        assertNull(old.gatewayId)
    }

    @Test
    fun whatCannotGoOnACommandLineIsLeftOut() {
        fun read(change: JSONObject.() -> Unit) = ServerText.server(ServerText.write(server("a")).apply(change))
        assertNull(read { put("host", "a b") })
        assertNull(read { put("user", "-oProxyCommand=x") })
        assertNull(read { put("user", "") })
        assertEquals(emptyList<String>(), read { put("services", org.json.JSONArray(listOf("a;b", "-x"))) }!!.services)
        assertNull(ServerText.forward(JSONObject("""{"localPort":80,"host":"h","port":80}""")))
        assertNull(ServerText.forward(JSONObject("""{"localPort":8080,"host":"h h","port":80}""")))
    }

    @Test
    fun readsWhatTheDesktopWrites() {
        val s = ServerText.desktopServer(
            JSONObject(
                """{"id":"h","name":"Web","host":"10.0.0.1","port":2222,"groupId":"g","authSource":"group","username":"","authType":"password",
                "remotePath":"/srv","claudePath":"/opt/claude","favorite":true,"jumpHostId":"gate","forwards":[{"id":"f","name":"db","localPort":15432,"remoteHost":"db","remotePort":5432}]}""",
            ),
        )!!
        assertEquals(LoginSource.Group, s.source)
        assertEquals("gate", s.gatewayId)
        assertEquals("/srv", s.folder)
        assertEquals("/opt/claude", s.clis["claude"])
        assertEquals(listOf(Forward(15432, "db", 5432, "db")), s.forwards)
        // Saved before the desktop had groups: the link alone says it.
        val linked = ServerText.desktopServer(JSONObject("""{"id":"h","host":"a","credentialId":"c"}"""))!!
        assertEquals(LoginSource.Shared, linked.source)
        assertNull(linked.gatewayId)
        assertNull(ServerText.desktopServer(JSONObject("""{"id":"h","host":"a"}""")))
        assertEquals("deploy", ServerText.desktopLogin(JSONObject("""{"id":"c","name":"D","username":"deploy","authType":"agent"}"""))?.user)
    }

    @Test
    fun readsAndForgetsKnownKeys() {
        // The fingerprint is the one ssh-keygen gives for this key.
        val key = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIEbL6tlYYRYVYqk54ZhPPnDlMsSesVLxgOBJDPOpCZWg"
        val text = "# mine\n[127.0.0.1]:2201 $key\na.example.com,10.0.0.1 $key x\n"
        val known = KnownHosts.read(text)
        assertEquals(listOf("[127.0.0.1]:2201"), known.first().names)
        assertEquals("ED25519", known.first().type)
        assertEquals("SHA256:yCVmMxnwULnkd23335LnztAXPpNMFbo1N4eyaJtlO+Q", known.first().fingerprint)
        assertEquals("# mine\na.example.com,10.0.0.1 $key x\n", KnownHosts.without(text, KnownHosts.name("127.0.0.1", 2201)))
        assertEquals("# mine\n[127.0.0.1]:2201 $key\n10.0.0.1 $key x\n", KnownHosts.without(text, "a.example.com"))
    }
}
