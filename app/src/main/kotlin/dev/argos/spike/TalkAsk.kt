package dev.argos.spike

import org.json.JSONArray
import org.json.JSONObject

/**
 * One thing the CLI wants to do and may not without the user: a line of its
 * output that waits for a line of its input. The shapes are those Claude Code
 * 2.1.358 uses between itself and a program that hosts it, tried against it.
 */
class TalkAsk(
    val id: String,
    val tool: String,
    val input: JSONObject,
    /** In a few words, what the CLI says it is for. */
    val about: String,
    private val suggestions: JSONArray?,
) {
    enum class Kind { Command, Edit, Question, Plan, Other }

    class Choice(val label: String, val detail: String)

    class Question(val text: String, val many: Boolean, val choices: List<Choice>)

    val kind: Kind = when (tool) {
        "Bash" -> Kind.Command
        "Write", "Edit", "MultiEdit", "NotebookEdit" -> Kind.Edit
        "AskUserQuestion" -> Kind.Question
        "ExitPlanMode" -> Kind.Plan
        else -> Kind.Other
    }

    /** What would be done, to be read before saying yes. Never shortened: what is cut could be what matters. */
    val detail: String = when (kind) {
        Kind.Command -> input.optString("command")
        Kind.Plan -> input.optString("plan")
        Kind.Question -> ""
        Kind.Edit -> listOf(input.optString("file_path").ifEmpty { input.optString("notebook_path") }, change())
            .filter { it.isNotEmpty() }.joinToString("\n\n")
        Kind.Other -> input.keys().asSequence().joinToString("\n") { "$it: ${input.opt(it)}" }
    }

    private fun change(): String {
        val edits = input.optJSONArray("edits")
        if (edits != null) return (0 until edits.length()).mapNotNull { edits.optJSONObject(it) }.joinToString("\n\n") { swap(it) }
        if (input.has("old_string")) return swap(input)
        return input.optString("content").ifEmpty { input.optString("new_source") }.lines().joinToString("\n") { "+ $it" }
    }

    private fun swap(edit: JSONObject): String =
        (edit.optString("old_string").lines().map { "- $it" } + edit.optString("new_string").lines().map { "+ $it" })
            .filter { it.length > 2 }.joinToString("\n")

    val questions: List<Question> = if (kind != Kind.Question) emptyList() else {
        val all = input.optJSONArray("questions") ?: JSONArray()
        (0 until all.length()).mapNotNull { all.optJSONObject(it) }.map { q ->
            val options = q.optJSONArray("options") ?: JSONArray()
            Question(
                q.optString("question"),
                q.optBoolean("multiSelect"),
                (0 until options.length()).mapNotNull { options.optJSONObject(it) }.map { Choice(it.optString("label"), it.optString("description")) },
            )
        }
    }

    /**
     * What a "yes, and do not ask again" covers, by the CLI's own suggestion: the
     * exact commands or tools it names. Empty when it suggests none, and then
     * there is only yes and no.
     */
    val rules: List<String> = buildList {
        val all = suggestions ?: JSONArray()
        for (i in 0 until all.length()) {
            val one = all.optJSONObject(i) ?: continue
            if (one.optString("type") != "addRules" || one.optString("behavior") != "allow") continue
            val named = one.optJSONArray("rules") ?: continue
            for (j in 0 until named.length()) {
                val rule = named.optJSONObject(j) ?: continue
                val content = rule.optString("ruleContent")
                add(rule.optString("toolName") + if (content.isEmpty()) "" else "($content)")
            }
        }
    }

    /** Yes. [answers] are those of its questions, by the question's text. */
    fun allow(answers: Map<String, String> = emptyMap(), mode: TalkMode? = null): String {
        val with = JSONObject(input.toString())
        if (kind == Kind.Question) with.put("answers", JSONObject(answers))
        val yes = JSONObject().put("behavior", "allow").put("updatedInput", with)
        // For the rest of this turn. The next ones are started in the mode the conversation then has.
        if (mode != null) {
            yes.put(
                "updatedPermissions",
                JSONArray().put(JSONObject().put("type", "setMode").put("mode", mode.flag).put("destination", "session")),
            )
        }
        return reply(yes)
    }

    /** No, with what the CLI is told in place of the result. */
    fun refuse(why: String): String = reply(JSONObject().put("behavior", "deny").put("message", why.ifBlank { REFUSED }))

    private fun reply(answer: JSONObject): String = JSONObject().put("type", "control_response")
        .put("response", JSONObject().put("subtype", "success").put("request_id", id).put("response", answer)).toString()

    companion object {
        private const val REFUSED = "The user refused this step. Do not try it another way: say what it was for, and wait."

        /** The question in a line of the CLI's output, or null for any other line. */
        fun read(event: JSONObject): TalkAsk? {
            if (event.optString("type") != "control_request") return null
            val request = event.optJSONObject("request") ?: return null
            if (request.optString("subtype") != "can_use_tool") return null
            return TalkAsk(
                event.optString("request_id"),
                request.optString("tool_name"),
                request.optJSONObject("input") ?: JSONObject(),
                request.optString("description"),
                request.optJSONArray("permission_suggestions"),
            )
        }

        /** The question the CLI takes back, answered or not. */
        fun withdrawn(event: JSONObject): String? =
            if (event.optString("type") == "control_cancel_request") event.optString("request_id") else null
    }
}
