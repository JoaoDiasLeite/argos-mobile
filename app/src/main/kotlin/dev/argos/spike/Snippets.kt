package dev.argos.spike

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** A command the user keeps to put in a terminal with one tap. */
data class Snippet(val id: String, val text: String)

/** The saved commands. They stay on the phone, in the app's own storage. */
object Snippets {
    val list = mutableStateListOf<Snippet>()
    private var loaded = false

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        try {
            val array = JSONArray(prefs(ctx).getString("list", "[]"))
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                list += Snippet(o.getString("id"), o.getString("text"))
            }
        } catch (_: Exception) {
            list.clear()
        }
    }

    /** Adds a command, or changes the one with [id]. */
    fun save(ctx: Context, id: String?, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val at = list.indexOfFirst { it.id == id }
        if (at >= 0) list[at] = Snippet(list[at].id, clean) else list.add(0, Snippet(UUID.randomUUID().toString(), clean))
        store(ctx)
    }

    fun remove(ctx: Context, id: String) {
        list.removeAll { it.id == id }
        store(ctx)
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("snippets", Context.MODE_PRIVATE)

    private fun store(ctx: Context) {
        val array = JSONArray()
        list.forEach { array.put(JSONObject().put("id", it.id).put("text", it.text)) }
        prefs(ctx).edit().putString("list", array.toString()).apply()
    }
}
