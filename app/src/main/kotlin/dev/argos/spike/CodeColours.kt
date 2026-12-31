package dev.argos.spike

/**
 * What to colour in a piece of code: the comments, the texts, the numbers and the
 * words of the language, by rules most languages share; and the lines of a diff.
 * A block with no language that is known stays in one colour.
 */
object CodeColours {
    enum class Kind { Comment, Text, Number, Word, Added, Removed }

    data class Mark(val from: Int, val to: Int, val kind: Kind)

    private val C_LIKE = setOf(
        "js", "javascript", "jsx", "ts", "typescript", "tsx", "kotlin", "kt", "java", "c", "cpp", "c++", "h", "cs", "csharp", "go", "rust", "rs",
        "swift", "php", "scala", "dart", "css", "scss", "json", "jsonc", "groovy", "gradle",
    )
    private val HASH = setOf("py", "python", "sh", "bash", "zsh", "shell", "console", "rb", "ruby", "yaml", "yml", "toml", "ini", "dockerfile", "make", "makefile", "perl", "r")
    private val WORDS = (
        "as async await break case catch class const continue def default do done elif else enum esac export extends false fi final finally fn for from " +
            "fun func function if impl implements import in interface is let match mod mut new nil None not null object of or and package pass private " +
            "protected pub public raise return self static struct super switch then this throw trait True False true try type typeof undefined use val " +
            "var void when while with yield"
        ).split(' ').toSet()
    private val SQL = ("select from where insert into values update set delete create table alter drop join left right inner outer on group by order having " +
        "limit as and or not null primary key index union distinct case when then else end").split(' ').toSet()

    private const val TEXTS = "\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'"
    private const val REST = "|(?<n>\\b\\d[\\w.]*)|(?<w>\\b[A-Za-z_]\\w*)"
    private val SLASHES = Regex("(?<c>//[^\\n]*|/\\*[\\s\\S]*?(?:\\*/|$))|(?<t>$TEXTS|`(?:\\\\.|[^`\\\\])*`)$REST")
    private val HASHES = Regex("(?<c>(?<![^\\s])#[^\\n]*)|(?<t>\"\"\"[\\s\\S]*?(?:\"\"\"|$)|$TEXTS)$REST")
    private val DASHES = Regex("(?<c>--[^\\n]*|/\\*[\\s\\S]*?(?:\\*/|$))|(?<t>$TEXTS)$REST")

    /** Longer than this is not read: it would hold the screen up at each piece of an answer. */
    private const val LIMIT = 12_000

    /** A file is coloured when it is opened and as it is written, so more of it is read. */
    const val FILE_LIMIT = 30_000

    /** The language of a file, by the end of its name or by the whole of it. */
    fun language(file: String): String {
        val name = file.lowercase()
        return when (val end = name.substringAfterLast('.')) {
            "mjs", "cjs" -> "js"
            "mts", "cts" -> "ts"
            "kts" -> "kt"
            "hpp", "cc", "hh" -> "cpp"
            "less" -> "css"
            "bashrc", "zshrc", "profile", "bash_profile", "bash_aliases" -> "sh"
            "env", "conf", "cfg", "properties", "service", "gitignore", "dockerignore", "gitconfig", "editorconfig", "npmrc" -> "ini"
            else -> if (name.startsWith("dockerfile")) "dockerfile" else if (name.startsWith(".env")) "ini" else end
        }
    }

    fun marks(text: String, language: String, limit: Int = LIMIT): List<Mark> {
        val name = language.trim().substringBefore(' ').lowercase()
        if (text.length > limit) return emptyList()
        if (name == "diff" || name == "patch") return diff(text)
        val rule = when (name) {
            in C_LIKE -> SLASHES
            in HASH -> HASHES
            "sql" -> DASHES
            else -> return emptyList()
        }
        return rule.findAll(text).mapNotNull { m ->
            val kind = when {
                m.groups[1] != null -> Kind.Comment
                m.groups[2] != null -> Kind.Text
                m.groups[3] != null -> Kind.Number
                name == "sql" -> if (m.value.lowercase() in SQL) Kind.Word else return@mapNotNull null
                else -> if (m.value in WORDS) Kind.Word else return@mapNotNull null
            }
            Mark(m.range.first, m.range.last + 1, kind)
        }.toList()
    }

    private fun diff(text: String): List<Mark> {
        var at = 0
        return text.split('\n').mapNotNull { line ->
            val from = at
            at += line.length + 1
            val kind = when {
                line.startsWith("+++") || line.startsWith("---") || line.startsWith("@@") -> Kind.Comment
                line.startsWith("+") -> Kind.Added
                line.startsWith("-") -> Kind.Removed
                else -> null
            }
            kind?.let { Mark(from, from + line.length, it) }
        }
    }
}
