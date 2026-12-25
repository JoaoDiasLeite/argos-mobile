package dev.argos.spike

import org.json.JSONArray
import org.json.JSONObject

/** How much a conversation may do before it asks: [flag] is the CLI's own name for it. */
enum class TalkMode(val flag: String) {
    /** It reads, and asks before anything else. */
    Ask("default"),

    /** It also changes files in the project without asking. */
    Edit("acceptEdits"),

    /** It changes nothing: it studies the matter and answers with a plan to approve. */
    Plan("plan"),

    /** Anything at all, and nothing is asked. Codex alone has it here, for it cannot ask in a conversation. */
    All("default"),
}

/** What the user chose for a conversation's next messages. "" leaves [model] and [effort] to the CLI. */
data class TalkChoice(val mode: TalkMode = TalkMode.Ask, val model: String = "", val effort: String = "") {
    companion object {
        /** The CLI's short names, which always lead to the latest of each. */
        val MODELS = listOf("fable", "opus", "sonnet", "haiku")
        val EFFORTS = listOf("low", "medium", "high", "xhigh", "max")
    }
}

/** One message to the CLI: the command that carries it, and what the CLI says when it will not take it. */
object TalkTurn {
    /**
     * The command for one message. The message itself goes in by the input, as
     * [message] writes it, and the input stays open for what the CLI asks on the
     * way: "stdio" is its name for asking there and not on a terminal.
     */
    fun command(id: String, choice: TalkChoice, resume: Boolean): String = buildString {
        append("claude -p --output-format stream-json --input-format stream-json --verbose --include-partial-messages")
        append(" --permission-prompt-tool stdio --permission-mode ").append(choice.mode.flag)
        if (choice.model in TalkChoice.MODELS) append(" --model ").append(choice.model)
        if (choice.effort in TalkChoice.EFFORTS) append(" --effort ").append(choice.effort)
        append(if (resume) " --resume " else " --session-id ").append(id)
    }

    /** The user's message, as one line of the CLI's input. */
    fun message(prompt: String): String =
        JSONObject().put("type", "user").put("message", JSONObject().put("role", "user").put("content", prompt)).toString()

    /** The answer to a request this app does not know. */
    fun unknown(request: JSONObject): String = JSONObject().put("type", "control_response").put(
        "response",
        JSONObject().put("subtype", "error").put("request_id", request.optString("request_id")).put("error", "Not supported"),
    ).toString()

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
class TalkCopy(
    val started: Boolean,
    val messages: List<Pair<Role, String>>,
    val choice: TalkChoice = TalkChoice(),
    /** Written while the CLI was busy, and not sent yet. */
    val queue: List<String> = emptyList(),
    /** The CLI's own name for the conversation, where Argos cannot choose it. */
    val thread: String? = null,
) {
    fun write(): String {
        val array = JSONArray()
        messages.takeLast(LIMIT).forEach { (role, text) -> array.put(JSONObject().put("r", role.name).put("t", text)) }
        return JSONObject().put("started", started).put("messages", array)
            .put("mode", choice.mode.name).put("model", choice.model).put("effort", choice.effort)
            .put("queue", JSONArray(queue)).put("thread", thread).toString()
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
            val choice = TalkChoice(
                TalkMode.entries.firstOrNull { it.name == whole?.optString("mode") } ?: TalkMode.Ask,
                whole?.optString("model").orEmpty(),
                whole?.optString("effort").orEmpty(),
            )
            val queue = whole?.optJSONArray("queue")?.let { q -> (0 until q.length()).map { q.optString(it) } }.orEmpty()
            return TalkCopy(whole?.optBoolean("started") ?: messages.any { it.first == Role.Assistant }, messages, choice, queue, whole?.optString("thread")?.ifEmpty { null })
        }
    }
}
