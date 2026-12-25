package dev.argos.spike

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri

/**
 * What a long press on the app's icon offers: a new chat, the two projects used
 * last and a favourite server. Made in code and not in a file of the app, since
 * they change, and since the development app has another name.
 */
object Shortcuts {
    fun update(ctx: Context) {
        val manager = ctx.getSystemService(ShortcutManager::class.java) ?: return
        val projects = Projects.recent.filter { it.lastUsed > 0 }.take(2)
        val server = Servers.list.firstOrNull { it.favourite }
        val wanted = buildList {
            add(make(ctx, "new", null, ctx.getString(R.string.chat_new)))
            projects.forEach { add(make(ctx, "project", it.id, it.name)) }
            server?.let { add(make(ctx, "server", it.id, it.name)) }
        }
        try {
            manager.dynamicShortcuts = wanted
        } catch (_: Exception) {
            // Too many changes in a short time, or none allowed here: the last ones stay.
        }
    }

    private fun make(ctx: Context, what: String, id: String?, label: String): ShortcutInfo {
        val address = Uri.Builder().scheme("argos").authority(what).apply { if (id != null) appendPath(id) }.build()
        return ShortcutInfo.Builder(ctx, "$what-${id.orEmpty()}")
            .setShortLabel(label.ifBlank { what })
            .setIcon(Icon.createWithResource(ctx, R.mipmap.ic_launcher))
            .setIntent(
                Intent(Intent.ACTION_VIEW, address, ctx, AppActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
            .build()
    }

    /** Goes where a shortcut points. A server's opens its page and connects to nothing: any app can send the same address. */
    fun follow(intent: Intent) {
        val address = intent.data?.takeIf { it.scheme == "argos" } ?: return
        val id = address.lastPathSegment
        Nav.start()
        when (address.authority) {
            "new" -> Nav.go(Nav.HOME)
            "project" -> if (Projects.list.any { it.id == id }) {
                Nav.go(Nav.PROJECTS)
                Nav.push(Route.ProjectDetail(id.orEmpty()))
            }
            "server" -> if (Servers.byId(id) != null) {
                Nav.go(Nav.SERVERS)
                Nav.push(Route.ServerDetail(id.orEmpty()))
            }
        }
    }
}
