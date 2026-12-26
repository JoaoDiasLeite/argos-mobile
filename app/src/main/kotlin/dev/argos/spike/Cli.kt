package dev.argos.spike

/**
 * The command-line tools Argos can run. Each is the vendor's own program,
 * installed on the phone from the vendor's npm package; Argos only starts it.
 */
enum class Cli(
    val id: String,
    val label: String,
    val command: String,
    /** The npm package for [Setup.installCli]; null for Claude Code, which has its own installer. */
    val npmPackage: String?,
    val installedMb: Int,
    val loginCommand: String?,
    val statusCommand: String?,
    val logoutCommand: String?,
    val resumeCommand: String?,
) {
    CLAUDE(
        "claude", "Claude Code", "claude", null, 330,
        "claude auth login", "claude auth status", "claude auth logout", "claude --resume",
    ),
    CODEX(
        "codex", "Codex", "codex", "@openai/codex", 420,
        // The device code needs no browser on this side and no long link to copy.
        "codex login --device-auth || codex login", "codex login status", "codex logout", "codex resume",
    ),

    // Antigravity, Google's agentic CLI for Gemini models, comes from Google's own
    // servers. It signs in from inside its own screen; `agy usage` tells whether it did.
    // The id stays "gemini", as in the desktop app.
    GEMINI("gemini", "Antigravity", "agy", null, 340, null, "agy usage --json", null, null),
    ;

    /** How it is installed. Claude Code has steps of its own in [Setup]; [script] is there when this runs. scripts/check-cli.sh tries the same every day. */
    val installer: String?
        get() = when (this) {
            CLAUDE -> null
            GEMINI -> "rm -rf $home/bin $home/lib && node /root/$script"
            else -> "apk add npm && npm install --global --no-fund --no-audit --prefix $home $npmPackage@latest" +
                " && npm cache clean --force"
        }

    /** The app's own script that installs it, for the one whose vendor's installer refuses Alpine. */
    val script: String? get() = if (this == GEMINI) "install-antigravity.mjs" else null

    /** Where it lives in the guest. */
    val home: String get() = "/opt/argos/cli/$id"

    /** The folders its program can be in, first on PATH. */
    val path: String get() = "$home/bin:$home/.local/bin:${Guest.GUEST_PATH}"

    /** Whether a first message can ride on the command line; if not, it waits in the message box. */
    val takesPrompt: Boolean get() = this != GEMINI

    /**
     * The command for a chat. A first message rides along as the CLI's own
     * argument, so the user never has to type a command. The "--" keeps
     * one that starts with a dash from being read as an option.
     */
    fun chatCommand(prompt: String, sessionId: String?): String {
        val parts = mutableListOf(command)
        if (this == CLAUDE && sessionId != null) parts += "--session-id $sessionId"
        if (prompt.isNotBlank() && takesPrompt) parts += "-- " + Guest.quote(prompt.trim())
        return parts.joinToString(" ")
    }

    /** The command that picks a chat up again: the exact one where the CLI can, else its own list. */
    fun resumeCommandFor(sessionId: String?, conversation: String? = null): String? = when {
        // A chat that never got a message has nothing to resume: when resuming fails
        // at once, the same chat simply starts.
        this == CLAUDE && sessionId != null ->
            "s=\$(date +%s); claude --resume $sessionId; c=\$?; " +
                "if [ \$c -ne 0 ] && [ \$(( \$(date +%s) - s )) -lt 8 ]; then claude --session-id $sessionId; else exit \$c; fi"
        // Antigravity names its conversations itself. Where Argos learned the name of
        // a chat's own (see Sessions.learnConversation) it asks for that one; else
        // "-c" continues the latest in the chat's folder. As above, a resume that
        // fails at once starts a plain chat.
        this == GEMINI ->
            "s=\$(date +%s); agy ${if (conversation != null) "--conversation " + Guest.quote(conversation) else "-c"}; c=\$?; " +
                "if [ \$c -ne 0 ] && [ \$(( \$(date +%s) - s )) -lt 8 ]; then agy; else exit \$c; fi"
        this == CODEX && conversation != null -> "codex resume " + Guest.quote(conversation)
        else -> resumeCommand
    }

    companion object {
        fun byId(id: String): Cli? = entries.firstOrNull { it.id == id }
    }
}
