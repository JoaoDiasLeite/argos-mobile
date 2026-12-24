package dev.argos.spike

import org.json.JSONArray
import org.json.JSONObject

/** One message to the CLI: the command that carries it, and what the CLI says when it will not take it. */
object TalkTurn {
    /**
     * The command for one message. The "--" ends the options: without it a
     * message that starts with a dash, as a list does, is refused as an option.
     */
    fun command(id: String, prompt: String, canEdit: Boolean, resume: Boolean): String = buildString {
        append("claude -p --output-format stream-json --verbose --include-partial-messages")
        append(" --permission-mode ").append(if (canEdit) "acceptEdits" else "default")
        append(if (resume) " --resume " else " --session-id ").append(id)
        append(" -- ").append(Guest.quote(prompt))
    }

    /** One line of the output as an event; null for what the CLI prints outside of its JSON. */
    fun event(line: String): JSONObject? = if (line.startsWith("{")) {
        try {
            JSONObject(line)
        } catch (_: Exception) {
            null
        }
    } else {
        null
    }

    /**
     * Whether the CLI refused the turn because the conversation was asked for the
     * wrong way round: as a new one when it has it already (a first turn that was
     * cut short leaves it behind), or as an earlier one when it has it no more.
     * An answer that merely quotes these words is not a refusal.
     */
    fun refused(line: String, event: JSONObject?, resume: Boolean): Boolean {
        val said = when {
            event == null -> line
            event.optString("type") == "result" && event.optBoolean("is_error") -> event.optJSONArray("errors")?.toString().orEmpty()
            else -> return false
        }
        return if (resume) {
            "No conversation found with session ID" in said
        } else {
            "Session ID" in said && "is already in use" in said
        }
    }
}

/** What the screen showed of a conversation, as it is kept in its file. */
class TalkCopy(val started: Boolean, val messages: List<Pair<Role, String>>) {
    fun write(): String {
        val array = JSONArray()
        messages.takeLast(LIMIT).forEach { (role, text) -> array.put(JSONObject().put("r", role.name).put("t", text)) }
        return JSONObject().put("started", started).put("messages", array).toString()
    }

    companion object {
        private const val LIMIT = 300

        /** Reads a copy. Up to 0.5.11 the file held the messages alone. */
        fun read(text: String): TalkCopy {
            val whole = if (text.trimStart().startsWith("[")) null else JSONObject(text)
            val array = whole?.optJSONArray("messages") ?: if (whole == null) JSONArray(text) else JSONArray()
            val messages = (0 until array.length()).mapNotNull { i ->
                val o = array.getJSONObject(i)
                Role.entries.firstOrNull { it.name == o.optString("r") }?.let { it to o.optString("t") }
            }
            return TalkCopy(whole?.optBoolean("started") ?: messages.any { it.first == Role.Assistant }, messages)
        }
    }
}
