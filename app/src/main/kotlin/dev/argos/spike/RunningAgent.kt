package dev.argos.spike

import java.io.File

/**
 * Tells which CLI has a terminal of this phone, when it was started by hand in a
 * shell. The system knows which group of processes the terminal's keys go to, and
 * says so in /proc; a CLI is known by the name it was started with. What runs on a
 * server, or inside tmux, is not among those processes and is not found.
 */
object RunningAgent {
    /** The CLI in front on the terminal that [pid] was started on, or null. */
    fun of(pid: Int, proc: File = File("/proc")): Cli? {
        val front = read(File(proc, "$pid/stat"))?.let(::front) ?: return null
        val others = proc.list() ?: return null
        return others.asSequence()
            .filter { name -> name.all(Char::isDigit) }
            .filter { read(File(proc, "$it/stat"))?.let(::group) == front }
            .firstNotNullOfOrNull { read(File(proc, "$it/cmdline"))?.let(::named) }
    }

    /** A process may end between being listed and being read. */
    private fun read(file: File): String? = try {
        file.readText()
    } catch (_: Exception) {
        null
    }

    // "pid (name) state parent group session terminal front ...": the name may hold spaces and brackets.
    private fun fields(stat: String): List<String> = stat.substringAfterLast(')').trim().split(' ')

    /** The group of a process, off its line in /proc. */
    internal fun group(stat: String): Int? = fields(stat).getOrNull(2)?.toIntOrNull()

    /** The group in front on the process's terminal; null when there is none. */
    internal fun front(stat: String): Int? = fields(stat).getOrNull(5)?.toIntOrNull()?.takeIf { it > 0 }

    /** The CLI a command line starts: by its own name, or as a script given to node. */
    internal fun named(cmdline: String): Cli? {
        val words = cmdline.split('\u0000')
        val program = words[0].substringAfterLast('/')
        val name = if (program == "node") words.getOrNull(1).orEmpty().substringAfterLast('/') else program
        return Cli.entries.firstOrNull { it.command == name }
    }
}
