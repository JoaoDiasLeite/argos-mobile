package dev.argos.spike

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** A folder inside the phone's Linux system. Every chat starts in the folder of its project. */
data class Project(val id: String, val name: String, val path: String, val lastUsed: Long) {
    /** The path as the user reads it: "~/projects/argos". */
    val shortPath: String get() = shortPath(path)
}

fun shortPath(path: String): String = if (path == "/root" || path.startsWith("/root/")) "~" + path.removePrefix("/root") else path

object Projects {
    const val GENERAL_ID = "general"

    val list = mutableStateListOf<Project>()

    fun load(ctx: Context, generalName: String) {
        if (list.isNotEmpty()) return
        try {
            val array = JSONArray(prefs(ctx).getString("projects", "[]"))
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                list += Project(o.getString("id"), o.getString("name"), o.getString("path"), o.optLong("lastUsed"))
            }
        } catch (_: Exception) {
            list.clear()
        }
        // The folder the first builds worked in stays, as the project for everything else.
        if (list.none { it.id == GENERAL_ID }) {
            list.add(0, Project(GENERAL_ID, generalName, "/root/work", 0))
            save(ctx)
        }
    }

    fun byId(id: String?): Project = list.firstOrNull { it.id == id } ?: list.first()

    val general: Project get() = byId(GENERAL_ID)

    /** Most recently used first. */
    val recent: List<Project> get() = list.sortedByDescending { it.lastUsed }

    fun add(ctx: Context, name: String): Project {
        val clean = name.trim()
        val base = slug(clean)
        var folder = base
        var n = 2
        while (list.any { it.path == "/root/projects/$folder" }) folder = "$base-${n++}"
        val project = Project(UUID.randomUUID().toString(), clean, "/root/projects/$folder", System.currentTimeMillis())
        list += project
        save(ctx)
        return project
    }

    /** The project a backup calls [project]: the one with the same folder, or [project] itself, added. */
    fun restore(ctx: Context, project: Project): Project {
        list.firstOrNull { it.path == project.path }?.let { return it }
        val added = if (list.none { it.id == project.id }) project else project.copy(id = UUID.randomUUID().toString())
        list += added
        save(ctx)
        return added
    }

    fun rename(ctx: Context, project: Project, name: String) {
        val index = list.indexOfFirst { it.id == project.id }
        if (index < 0 || name.isBlank()) return
        list[index] = project.copy(name = name.trim())
        save(ctx)
    }

    /** Forgets the project. Its folder and files stay where they are. */
    fun remove(ctx: Context, project: Project) {
        if (project.id == GENERAL_ID) return
        list.removeAll { it.id == project.id }
        save(ctx)
    }

    fun touch(ctx: Context, project: Project) {
        val index = list.indexOfFirst { it.id == project.id }
        if (index < 0) return
        list[index] = list[index].copy(lastUsed = System.currentTimeMillis())
        save(ctx)
    }

    /** A folder name from a project name: lower case, digits and dashes only. */
    fun slug(name: String): String {
        val s = name.lowercase().map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }
            .joinToString("").trim('-').replace(Regex("-+"), "-")
        return s.ifEmpty { "project" }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("projects", Context.MODE_PRIVATE)

    private fun save(ctx: Context) {
        val array = JSONArray()
        list.forEach {
            array.put(JSONObject().put("id", it.id).put("name", it.name).put("path", it.path).put("lastUsed", it.lastUsed))
        }
        prefs(ctx).edit().putString("projects", array.toString()).apply()
    }
}
