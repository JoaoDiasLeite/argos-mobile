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
        "codex login", "codex login status", "codex logout", "codex resume",
    ),

    // Gemini CLI signs in and out from inside its own screen and has no command
    // that reports the state.
    GEMINI("gemini", "Gemini CLI", "gemini", "@google/gemini-cli", 100, null, null, null, null),
    ;

    companion object {
        fun byId(id: String): Cli? = entries.firstOrNull { it.id == id }
    }
}
