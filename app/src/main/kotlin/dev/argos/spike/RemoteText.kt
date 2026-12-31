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

    // Containers: Docker's or Podman's, and beside them a Proxmox node's own (LXC).

    /** What answers for a container, and whether it did so only through sudo. */
    data class Program(val name: String, val sudo: Boolean)

    data class Container(
        val program: Program,
        val id: String,
        val name: String,
        val image: String,
        val status: String,
        val project: String = "",
        val ports: List<String> = emptyList(),
    ) {
        val lxc: Boolean get() = program.name == PCT
        val running: Boolean get() = status.startsWith(if (lxc) "running" else "Up", ignoreCase = true)
    }

    /** A program that is there and would not list its containers. */
    data class Refusal(val program: String, val why: String)

    /** [containers] is null when nothing listed any: with no [refused] either, the server has no program for them. */
    class Listing(val containers: List<Container>?, val refused: List<Refusal>)

    /** By its path: it is often missing from the PATH of a user who is not root, and a rule of sudo names it so. */
    const val PCT = "/usr/sbin/pct"

    private const val FULL = "{{.ID}}|{{.Names}}|{{.Image}}|{{.Ports}}|{{.Label \"com.docker.compose.project\"}}|{{.Status}}"
    private const val BASIC = "{{.ID}}|{{.Names}}|{{.Image}}|{{.Status}}"

    /** Where the user may not speak to Docker, or to pct, sudo is tried in the form that never asks. */
    fun containersCommand(): String = "sh -c " + Guest.quote(
        listOf(
            "echo", "F=${Guest.quote(FULL)}", "B=${Guest.quote(BASIC)}",
            "engines() {",
            "for p in docker podman; do",
            "  command -v \$p >/dev/null 2>&1 || continue",
            "  if o=\$(\$p ps -a --format \"\$F\" 2>&1) || o=\$(\$p ps -a --format \"\$B\" 2>&1); then echo \"$MARK list \$p\"; echo \"\$o\"; return; fi",
            "  if s=\$(sudo -n \$p ps -a --format \"\$F\" 2>/dev/null) || s=\$(sudo -n \$p ps -a --format \"\$B\" 2>/dev/null); then echo \"$MARK sudo \$p\"; echo \"\$s\"; return; fi",
            "  echo \"$MARK failed \$p\"; echo \"\$o\" | head -n 3; return",
            "done",
            "echo '$MARK none'",
            "}",
            "engines",
            "if [ -x $PCT ]; then",
            // It can hang, on a cluster that is stuck, and Docker's answer must not be lost with it.
            "  T=''; command -v timeout >/dev/null 2>&1 && T='timeout 10'",
            "  if o=\$(\$T $PCT list 2>&1); then echo '$MARK list $PCT'; echo \"\$o\"",
            "  elif s=\$(\$T sudo -n $PCT list 2>/dev/null); then echo '$MARK sudo $PCT'; echo \"\$s\"",
            // Without root these lines come before the one that says so.
            "  else echo '$MARK failed $PCT'; echo \"\$o\" | grep -v '^ipcc_send_rec' | head -n 3; fi",
            "fi",
        ).joinToString("\n"),
    )

    /** Null when the answer is none at all. */
    fun containers(text: String): Listing? {
        val lines = text.replace("\r", "").lines()
        var found: List<Container>? = null
        val refused = mutableListOf<Refusal>()
        var answered = false
        lines.forEachIndexed { at, line ->
            if (!line.startsWith("$MARK ")) return@forEachIndexed
            val head = line.trim().split(' ')
            if (head[1] == "none") answered = true
            val name = head.getOrNull(2)?.takeIf { it == "docker" || it == "podman" || it == PCT } ?: return@forEachIndexed
            val rest = lines.drop(at + 1).takeWhile { !it.startsWith("$MARK ") }
            answered = true
            if (head[1] == "failed") {
                refused += Refusal(name, rest.filter { it.isNotBlank() }.joinToString("\n"))
            } else {
                val program = Program(name, head[1] == "sudo")
                found = found.orEmpty() + rest.mapNotNull { if (name == PCT) lxc(program, it) else container(program, it) }
                    .sortedWith(compareBy({ !it.running }, { it.project }, { it.name }))
            }
        }
        return if (answered) Listing(found, refused) else null
    }

    private val ID = Regex("^[0-9a-f]{12,64}$")
    private val PORT = Regex("(\\d+(?:-\\d+)?)->(\\d+(?:-\\d+)?)/(\\w+)")

    /** A Proxmox id goes from 100 to 999999999. */
    private val VMID = Regex("^[1-9]\\d{2,8}$")

    /** `VMID Status Lock Name`, with nothing under Lock most of the time. */
    private val LXC = Regex("^(\\d+)\\s+(\\S+)\\s+(?:(\\S+)\\s+)?(\\S+)$")

    private fun lxc(program: Program, line: String): Container? {
        val (id, status, lock, name) = LXC.find(line.trim())?.destructured ?: return null
        if (!VMID.matches(id)) return null
        return Container(program, id, name, "LXC $id", if (lock.isEmpty()) status else "$status · $lock")
    }

    private fun container(program: Program, line: String): Container? {
        val parts = line.trim().split('|')
        if (parts.size < 4 || !ID.matches(parts[0])) return null
        if (parts.size < 6) return Container(program, parts[0], parts[1], parts[2], parts.drop(3).joinToString("|"))
        val ports = PORT.findAll(parts[3]).map { it.groupValues[1] + "→" + it.groupValues[2] + if (it.groupValues[3] == "tcp") "" else "/" + it.groupValues[3] }
        return Container(
            program, parts[0], parts[1], parts[2], parts.drop(5).joinToString("|"),
            parts[4].takeIf { it != "<no value>" }.orEmpty(), ports.distinct().toList(),
        )
    }

    enum class Act(val word: String) { Start("start"), Stop("stop"), Restart("restart") }

    /** Only the id goes in a command, and only one that is one: names are whatever the server says. */
    private fun on(container: Container, ask: Boolean): String {
        require((if (container.lxc) VMID else ID).matches(container.id))
        val program = container.program
        return if (!program.sudo) program.name else if (ask) "sudo ${program.name}" else "sudo -n ${program.name}"
    }

    fun shell(container: Container): String =
        if (container.lxc) "${on(container, true)} enter ${container.id}"
        else "${on(container, true)} exec -it ${container.id} sh -c 'command -v bash >/dev/null 2>&1 && exec bash || exec sh'"

    /** Null for a Proxmox container: pct keeps no log of one. */
    fun logs(container: Container): String? =
        if (container.lxc) null else "${on(container, true)} logs --tail 200 -f ${container.id}"

    /** A Proxmox container is asked to shut down, and pct says so when it does not: its `stop` pulls the plug. */
    fun act(container: Container, act: Act): String = on(container, false) + if (!container.lxc) " ${act.word} ${container.id}" else when (act) {
        Act.Start -> " start ${container.id}"
        Act.Stop -> " shutdown ${container.id} --timeout 60"
        Act.Restart -> " reboot ${container.id} --timeout 60"
    }

    /** Longer than what is asked takes to give up by itself, so that its own reason is the one shown. */
    fun actSeconds(container: Container, act: Act): Long = if (container.lxc && act == Act.Restart) 120 else 90

    /** A project of Docker Compose, by the label its containers carry. */
    data class Project(val name: String, val containers: List<Container>) {
        val running: Int get() = containers.count { it.running }
    }

    /** Those with something running first, then by name. What is in none, and a Proxmox node's own, is left out. */
    fun projects(containers: List<Container>): List<Project> =
        containers.filter { !it.lxc && it.project.isNotEmpty() }.groupBy { it.project }.map { (name, its) -> Project(name, its) }
            .sortedWith(compareBy({ it.running == 0 }, { it.name }))

    /** What Compose lets a project be called. */
    private val PROJECT = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")

    /**
     * Compose knows which container waits for which, and finds the project by its labels, with no
     * file. Without it, and with Podman, whose own needs the file, they are named one by one.
     */
    fun act(project: Project, act: Act): String {
        require(project.containers.isNotEmpty() && project.containers.none { it.lxc })
        val program = on(project.containers.first(), false)
        val each = "$program ${act.word} " + project.containers.joinToString(" ") { it.id.also { id -> require(ID.matches(id)) } }
        if (project.containers.first().program.name != "docker" || !PROJECT.matches(project.name)) return each
        return "sh -c " + Guest.quote("if $program compose version >/dev/null 2>&1; then $program compose -p ${project.name} ${act.word}; else $each; fi")
    }

    /** One container after the other may take its time to stop. */
    fun actSeconds(project: Project): Long = 90L * project.containers.size.coerceIn(1, 5)

    /** What a running container uses. [cpu] is a share of one processor, and goes past 100 on several. Null is what was not said. */
    data class Usage(val cpu: Double?, val memory: String?, val memoryPercent: Double?) {
        val most: Double get() = maxOf(cpu ?: 0.0, memoryPercent ?: 0.0)
    }

    const val USAGE_WARN = 80
    const val USAGE_ALERT = 95

    /** How long [usageCommand] is listened to. It ends by itself before, should the server not see the phone go. */
    const val USAGE_SECONDS = 3600L

    /**
     * What Docker's or Podman's running containers use, again and again over one connection: it is
     * read by [UsageFeed]. Each round takes about two seconds, as the program itself measures.
     */
    fun usageCommand(program: Program): String {
        require(program.name == "docker" || program.name == "podman")
        val run = (if (program.sudo) "sudo -n " else "") + program.name
        return "sh -c " + Guest.quote(
            "n=0; while [ \$n -lt 600 ] && o=\$($run stats --no-stream --format '{{.ID}}|{{.CPUPerc}}|{{.MemUsage}}|{{.MemPerc}}' 2>/dev/null); do " +
                "echo; echo '$MARK usage'; echo \"\$o\"; echo '$MARK end' || break; n=\$((n+1)); sleep 3; done",
        )
    }

    /** Puts the pieces of [usageCommand]'s answer together. */
    class UsageFeed {
        private val text = StringBuilder()

        /** The newest whole round, by the id of the container, or null while there is none. */
        fun take(piece: String): Map<String, Usage>? {
            text.append(piece.replace("\r", ""))
            val end = text.lastIndexOf("$MARK end\n")
            if (end < 0) {
                // Not an answer, whatever it is.
                if (text.length > 256 * 1024) text.setLength(0)
                return null
            }
            val round = text.substring(0, end).substringAfterLast("$MARK usage\n")
            text.delete(0, end + "$MARK end\n".length)
            return round.lines().mapNotNull(::usage).toMap()
        }
    }

    private val PERCENT = Regex("^(\\d+(?:\\.\\d+)?)%$")
    private val MEMORY_USE = Regex("^[0-9.]+ ?[A-Za-z]{1,3} / [0-9.]+ ?[A-Za-z]{1,3}$")

    private fun usage(line: String): Pair<String, Usage>? {
        val parts = line.split('|').map { it.trim() }
        if (parts.size != 4 || !ID.matches(parts[0])) return null
        fun percent(text: String) = PERCENT.find(text)?.groupValues?.get(1)?.toDoubleOrNull()
        return parts[0] to Usage(percent(parts[1]), parts[2].takeIf { MEMORY_USE.matches(it) }, percent(parts[3]))
    }

    /** Either of the two lists may have cut the id short. */
    fun usage(all: Map<String, Usage>, container: Container): Usage? =
        if (container.lxc) null else all[container.id] ?: all.entries.firstOrNull { it.key.startsWith(container.id) || container.id.startsWith(it.key) }?.value
}
