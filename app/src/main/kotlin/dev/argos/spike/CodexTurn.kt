package dev.argos.spike

import org.json.JSONObject

/**
 * One message to Codex, by its non-interactive mode. Unlike Claude Code it cannot
 * ask on the way: what it may do is settled before the turn starts, by its sandbox.
 * Checked with Codex 0.180.0.
 */
object CodexTurn {
    /** [thread] is Codex's own name for the conversation, once it has one. The message goes in by the input. */
    fun command(choice: TalkChoice, thread: String?): String = buildString {
        append("codex exec --json --skip-git-repo-check --config 'approval_policy=\"never\"' --sandbox ")
        append(if (choice.mode == TalkMode.All) "danger-full-access" else "read-only")
        if (thread != null && BackupFile.CHAT_ID.matches(thread)) append(" resume ").append(thread)
        append(" -")
    }

    /** Whether Codex no longer has the conversation it was asked to go on with. */
    fun refused(line: String, event: JSONObject?): Boolean = event == null && "no rollout found for thread" in line

    /** One line of its output, turned into what the screen shows. */
    fun apply(talk: Talk, event: JSONObject) {
        when (event.optString("type")) {
            "thread.started" -> {
                talk.thread = event.optString("thread_id").ifEmpty { null }
                talk.started = talk.thread != null
            }
            // A command is shown when it starts, for some take long; the rest when it is whole.
            "item.started" -> event.optJSONObject("item")?.let { if (it.optString("type") == "command_execution") talk.messages += Msg(Role.Tool, line(it)) }
            "item.completed" -> {
                val item = event.optJSONObject("item") ?: return
                when (item.optString("type")) {
                    "agent_message" -> item.optString("text").takeIf { it.isNotBlank() }?.let { talk.messages += Msg(Role.Assistant, it) }
                    "file_change", "mcp_tool_call", "web_search" -> talk.messages += Msg(Role.Tool, line(item))
                }
            }
            // "error" alone also says that it is trying again; this one is the end.
            "turn.failed" -> talk.messages += Msg(Role.Error, event.optJSONObject("error")?.optString("message").orEmpty().ifBlank { "turn failed" })
        }
    }

    private val SHELL = Regex("^\\S*/(?:ba|z)?sh -l?c ")

    private fun line(item: JSONObject): String = when (item.optString("type")) {
        "command_execution" -> "Bash " + item.optString("command").replace(SHELL, "").removeSurrounding("'").lineSequence().first().take(120)
        "file_change" -> "Edit " + ServerText.objects(item.optJSONArray("changes")).joinToString(" ") { it.optString("path").substringAfterLast('/') }.take(120)
        "mcp_tool_call" -> item.optString("server") + " " + item.optString("tool")
        else -> "WebSearch " + item.optString("query").take(120)
    }
}
