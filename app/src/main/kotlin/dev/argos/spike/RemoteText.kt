package dev.argos.spike

/**
 * What is asked of a server behind the screen, and the reading of its answers.
 * It only looks: nothing is written there and nothing runs with rights that
 * would need a password. Taken from the desktop, tools and forms that old
 * servers have included. Every section fails on its own.
 */
object RemoteText {
    private const val MARK = "@@argos"

    /** What a server with no list of its own is checked for; those it does not have are left out. */
    val USUAL = listOf("sshd", "crond", "nginx", "postgresql", "docker")

    const val DISK_WARN = 80
    const val DISK_ALERT = 90

    data class Load(val one: Double, val cpus: Int?)
    data class Disk(val mount: String, val sizeKb: Long, val percent: Int)
    data class Service(val name: String, val state: String)

    /** Null is what the server did not say. */
    data class Status(
        val load: Load?,
        val uptimeSec: Long?,
        val memoryKb: Long?,
        val memoryFreeKb: Long?,
        val disks: List<Disk>,
        val failed: List<String>?,
        val services: List<Service>,
    )

    fun statusCommand(services: List<String>): String {
        val names = services.filter(Servers::validService).ifEmpty { USUAL }
        fun mark(name: String) = "echo '$MARK $name'"
        val script = listOf(
            "echo", "export LC_ALL=C",
            // df and systemctl can hang, on a disk that is gone or a system that is stuck.
            "T=''; command -v timeout >/dev/null 2>&1 && T='timeout 5'",
            mark("load"), "cat /proc/loadavg 2>/dev/null",
            mark("cpus"), "grep -c '^processor' /proc/cpuinfo 2>/dev/null",
            mark("uptime"), "cat /proc/uptime 2>/dev/null",
            mark("mem"), "grep -E '^(MemTotal|MemAvailable|MemFree|Buffers|Cached):' /proc/meminfo 2>/dev/null",
            mark("disk"), "\$T df -P -k -l -x tmpfs -x devtmpfs -x overlay -x squashfs 2>/dev/null",
            mark("failed"),
            // Its own word that it ran: an empty list alone could be one that did not answer.
            "command -v systemctl >/dev/null 2>&1 && { \$T systemctl --failed --no-legend --plain --no-pager 2>/dev/null; echo \"rc \$?\"; }",
            mark("services"),
            "command -v systemctl >/dev/null 2>&1 && for u in ${names.joinToString(" ") { Guest.quote(it) }}; do " +
                "echo \"unit \$u\"; \$T systemctl show -p LoadState -p ActiveState \"\$u\" 2>/dev/null; done",
            mark("end"),
        ).joinToString("\n")
        return "sh -c " + Guest.quote(script)
    }

    /** Null when the answer is none at all. */
    fun status(text: String, wanted: List<String>): Status? {
        val sections = mutableMapOf<String, MutableList<String>>()
        var now: MutableList<String>? = null
        text.replace("\r", "").lines().forEach { line ->
            if (line.startsWith("$MARK ")) now = sections.getOrPut(line.substringAfter(' ')) { mutableListOf() } else now?.add(line.trim())
        }
        if (sections.isEmpty()) return null
        fun first(name: String) = sections[name]?.firstOrNull { it.isNotEmpty() }
        val memory = sections["mem"].orEmpty().mapNotNull { MEMORY.find(it) }.associate { it.groupValues[1] to it.groupValues[2].toLong() }
        val services = mutableListOf<Service>()
        var unit: String? = null
        val said = mutableMapOf<String, String>()
        fun done() {
            val name = unit ?: return
            val missing = said["LoadState"] == "not-found"
            // One that was asked for by name is said to be missing; the usual ones just are not there.
            if (!missing || name in wanted) services += Service(name, if (missing) "not-found" else said["ActiveState"] ?: "unknown")
            said.clear()
        }
        sections["services"].orEmpty().forEach { line ->
            if (line.startsWith("unit ")) {
                done()
                unit = line.drop(5)
            } else if ('=' in line) {
                said[line.substringBefore('=')] = line.substringAfter('=')
            }
        }
        done()
        val failed = sections["failed"].orEmpty().filter { it.isNotEmpty() }
        return Status(
            first("load")?.substringBefore(' ')?.toDoubleOrNull()?.let { Load(it, first("cpus")?.toIntOrNull()?.takeIf { n -> n > 0 }) },
            first("uptime")?.substringBefore('.')?.toLongOrNull(),
            memory["MemTotal"]?.takeIf { it > 0 },
            // Before Linux 3.14 there is no MemAvailable: what is free, and what the cache can give back.
            memory["MemAvailable"] ?: memory["MemFree"]?.let { it + (memory["Buffers"] ?: 0) + (memory["Cached"] ?: 0) },
            sections["disk"].orEmpty().mapNotNull { DISK.find(it) }
                .map { Disk(it.groupValues[3], it.groupValues[1].toLong(), it.groupValues[2].toInt()) }
                .filter { it.sizeKb > 0 }.sortedByDescending { it.percent },
            // A dot or a cross may come before the name, by version.
            if ("rc 0" in failed) failed.filter { !it.startsWith("rc ") }.mapNotNull { UNIT.find(it)?.value } else null,
            services,
        )
    }

    private val MEMORY = Regex("^(\\w+):\\s+(\\d+)")
    private val DISK = Regex("^\\S+\\s+(\\d+)\\s+\\d+\\s+\\d+\\s+(\\d+)%\\s+(.+)$")
    private val UNIT = Regex("[A-Za-z0-9_][A-Za-z0-9_.@:\\\\-]+")

    // Containers.

    data class Container(
        val id: String,
        val name: String,
        val image: String,
        val status: String,
        val project: String = "",
        val ports: List<String> = emptyList(),
    ) {
        val running: Boolean get() = status.startsWith("Up", ignoreCase = true)
    }

    sealed interface Listing {
        class Found(val program: String, val sudo: Boolean, val containers: List<Container>) : Listing

        /** Neither Docker nor Podman is there. */
        data object None : Listing
        class Failed(val program: String, val why: String) : Listing
    }

    private const val FULL = "{{.ID}}|{{.Names}}|{{.Image}}|{{.Ports}}|{{.Label \"com.docker.compose.project\"}}|{{.Status}}"
    private const val BASIC = "{{.ID}}|{{.Names}}|{{.Image}}|{{.Status}}"

    /** Where the user may not speak to Docker, sudo is tried in the form that never asks. */
    fun containersCommand(): String = "sh -c " + Guest.quote(
        listOf(
            "echo", "F=${Guest.quote(FULL)}", "B=${Guest.quote(BASIC)}",
            "for p in docker podman; do",
            "  command -v \$p >/dev/null 2>&1 || continue",
            "  if o=\$(\$p ps -a --format \"\$F\" 2>&1) || o=\$(\$p ps -a --format \"\$B\" 2>&1); then echo \"$MARK list \$p\"; echo \"\$o\"; exit 0; fi",
            "  if s=\$(sudo -n \$p ps -a --format \"\$F\" 2>/dev/null) || s=\$(sudo -n \$p ps -a --format \"\$B\" 2>/dev/null); then echo \"$MARK sudo \$p\"; echo \"\$s\"; exit 0; fi",
            "  echo \"$MARK failed \$p\"; echo \"\$o\" | head -n 3; exit 0",
            "done",
            "echo '$MARK none'",
        ).joinToString("\n"),
    )

    fun containers(text: String): Listing? {
        val lines = text.replace("\r", "").lines()
        val at = lines.indexOfFirst { it.startsWith("$MARK ") }
        if (at < 0) return null
        val head = lines[at].split(' ')
        val rest = lines.drop(at + 1)
        val program = head.getOrNull(2)?.takeIf { it == "docker" || it == "podman" }
        return when (head[1]) {
            "none" -> Listing.None
            "failed" -> Listing.Failed(program ?: return null, rest.filter { it.isNotBlank() }.joinToString("\n"))
            else -> Listing.Found(
                program ?: return null, head[1] == "sudo",
                rest.mapNotNull(::container).sortedWith(compareBy({ !it.running }, { it.project }, { it.name })),
            )
        }
    }

    private val ID = Regex("^[0-9a-f]{12,64}$")
    private val PORT = Regex("(\\d+(?:-\\d+)?)->(\\d+(?:-\\d+)?)/(\\w+)")

    private fun container(line: String): Container? {
        val parts = line.trim().split('|')
        if (parts.size < 4 || !ID.matches(parts[0])) return null
        if (parts.size < 6) return Container(parts[0], parts[1], parts[2], parts.drop(3).joinToString("|"))
        val ports = PORT.findAll(parts[3]).map { it.groupValues[1] + "→" + it.groupValues[2] + if (it.groupValues[3] == "tcp") "" else "/" + it.groupValues[3] }
        return Container(
            parts[0], parts[1], parts[2], parts.drop(5).joinToString("|"),
            parts[4].takeIf { it != "<no value>" }.orEmpty(), ports.distinct().toList(),
        )
    }

    enum class Act(val word: String) { Start("start"), Stop("stop"), Restart("restart") }

    /** Only the id goes in a command, and only one that is one: names are whatever the server says. */
    private fun on(found: Listing.Found, container: Container, ask: Boolean): String {
        require(ID.matches(container.id))
        return if (!found.sudo) found.program else if (ask) "sudo ${found.program}" else "sudo -n ${found.program}"
    }

    fun shell(found: Listing.Found, container: Container): String =
        "${on(found, container, true)} exec -it ${container.id} sh -c 'command -v bash >/dev/null 2>&1 && exec bash || exec sh'"

    fun logs(found: Listing.Found, container: Container): String = "${on(found, container, true)} logs --tail 200 -f ${container.id}"

    fun act(found: Listing.Found, container: Container, act: Act): String = "${on(found, container, false)} ${act.word} ${container.id}"
}
