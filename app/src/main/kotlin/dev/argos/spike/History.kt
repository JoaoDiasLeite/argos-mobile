package dev.argos.spike

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject

/**
 * A chat the user had: enough to list it and to ask its CLI to pick it up again.
 * The conversation itself stays with the CLI; Argos keeps the name and where it ran.
 */
data class ChatRecord(
    val id: String,
    val title: String,
    val cliId: String,
    val accountId: String,
    val projectId: String,
    val lastUsed: Long,
    /** True for a conversation in chat form, false for one in its CLI's terminal. */
    val chat: Boolean = false,
    /** The CLI's own name for the conversation, where it is not the id and Argos could learn it: Codex's and Antigravity's. */
    val conversation: String? = null,
    /** See [Tags]. */
    val tags: List<String> = emptyList(),
    /** Where it ran, when that is not the folder of its project. */
    val folder: String? = null,
)

object History {
    const val LIMIT = 400
    private const val GONE = 2_000

    val list = mutableStateListOf<ChatRecord>()

    fun load(ctx: Context) {
        if (list.isNotEmpty()) return
        try {
            val array = JSONArray(prefs(ctx).getString("chats", "[]"))
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                list += ChatRecord(
                    o.getString("id"), o.getString("title"), o.getString("cli"),
                    o.getString("account"), o.getString("project"), o.optLong("lastUsed"), o.optBoolean("chat"),
                    o.optString("conversation").ifEmpty { null },
                    o.optJSONArray("tags")?.let { tags -> (0 until tags.length()).map(tags::optString) }.orEmpty(),
                    o.optString("folder").ifEmpty { null },
                )
            }
        } catch (_: Exception) {
            list.clear()
        }
    }

    /** Adds the chat, or moves it to the top with its new name and time. The tags it had stay. */
    fun record(ctx: Context, record: ChatRecord) {
        val tags = list.firstOrNull { it.id == record.id }?.tags.orEmpty()
        keepGone(ctx, gone(ctx) - setOfNotNull(record.id, record.conversation))
        list.removeAll { it.id == record.id }
        list.add(0, if (record.tags.isEmpty()) record.copy(tags = tags) else record)
        while (list.size > LIMIT) Chats.forget(ctx, list.removeAt(list.size - 1).id)
        save(ctx)
    }

    /** Adds the chats of a backup that are not here, by age, and answers with the ids of those that fit. */
    fun restore(ctx: Context, records: List<ChatRecord>): Set<String> {
        // A conversation that was found before it was brought is one all the same, and not a terminal.
        val brought = records.filter { it.chat }.map { it.id }.toSet()
        list.removeAll { !it.chat && it.id in brought }
        val have = list.map { it.id }.toSet()
        // What is here is not pushed out by what comes back.
        val added = records.filter { it.id !in have }.sortedByDescending { it.lastUsed }.take((LIMIT - list.size).coerceAtLeast(0))
        val all = (list + added).sortedByDescending { it.lastUsed }
        list.clear()
        list += all
        save(ctx)
        return added.map { it.id }.toSet()
    }

    fun tag(ctx: Context, id: String, tags: List<String>) {
        val index = list.indexOfFirst { it.id == id }
        if (index < 0) return
        list[index] = list[index].copy(tags = Tags.clean(tags))
        save(ctx)
    }

    /** Puts in the list what the CLIs have and it has not. */
    fun found(ctx: Context, found: List<Transcripts.Found>, live: List<Transcripts.Live>, claimed: Set<String>) {
        val all = Transcripts.merge(list.toList(), found, gone(ctx).toSet(), claimed, live, Projects.list.toList(), LIMIT)
        if (all == list.toList()) return
        list.clear()
        list += all
        save(ctx)
    }

    /** What was taken off the list, and would come back with the next look at what the CLIs have. */
    private fun gone(ctx: Context): List<String> = prefs(ctx).getString("gone", "").orEmpty().split(' ').filter { it.isNotEmpty() }

    private fun keepGone(ctx: Context, ids: List<String>) {
        val text = ids.takeLast(GONE).joinToString(" ")
        if (text != prefs(ctx).getString("gone", "")) prefs(ctx).edit().putString("gone", text).apply()
    }

    fun remove(ctx: Context, id: String) {
        keepGone(ctx, (gone(ctx) + listOfNotNull(id, list.firstOrNull { it.id == id }?.conversation)).distinct())
        list.removeAll { it.id == id }
        Chats.forget(ctx, id)
        Attention.clear(ctx, id)
        save(ctx)
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("history", Context.MODE_PRIVATE)

    private fun save(ctx: Context) {
        val array = JSONArray()
        list.forEach {
            array.put(
                JSONObject().put("id", it.id).put("title", it.title).put("cli", it.cliId)
                    .put("account", it.accountId).put("project", it.projectId).put("lastUsed", it.lastUsed)
                    .put("chat", it.chat).put("conversation", it.conversation.orEmpty())
                    .put("tags", JSONArray(it.tags)).put("folder", it.folder.orEmpty()),
            )
        }
        prefs(ctx).edit().putString("chats", array.toString()).apply()
    }
}
