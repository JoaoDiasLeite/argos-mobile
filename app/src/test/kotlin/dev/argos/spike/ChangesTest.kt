package dev.argos.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Against the git of the machine that runs the tests, whose words are the ones to read. */
class ChangesTest {
    private fun sh(folder: File, command: String): String {
        val process = ProcessBuilder("sh", "-c", command).directory(folder).start()
        val text = process.inputStream.bufferedReader().readText()
        process.waitFor()
        return text
    }

    @Test
    fun readsWhatGitSays() {
        val root = Files.createTempDirectory("changes").toFile()
        try {
            val git = "git -c user.name=t -c user.email=t@example.com"
            sh(root, "git init -q -b main . && printf 'one\\ntwo\\n' > 'a b.txt' && echo x > gone && seq 40 > old && mkdir sub")
            // Before the first commit there is nothing to compare with.
            var report = Changes.read(sh(root, Changes.statusCommand(root.path)))
            assertEquals("main", report.branch)
            assertEquals(listOf("a b.txt", "gone", "old"), report.files.map { it.path })
            sh(root, "$git add -A && $git commit -qm first && printf 'one\\n2\\n' > 'a b.txt' && rm gone && git mv old 'sub/new name' && echo é > 'sub/é.txt'")

            // From a folder inside the repository, as a project may be.
            val folder = File(root, "sub").path
            report = Changes.read(sh(root, Changes.statusCommand(folder)))
            val by = report.files.associateBy { it.path }
            assertEquals(Changes.Kind.Changed, by["a b.txt"]?.kind)
            assertEquals(Changes.Kind.Deleted, by["gone"]?.kind)
            assertEquals(Changes.Entry("sub/new name", Changes.Kind.Renamed, "old"), by["sub/new name"])
            assertEquals(Changes.Kind.New, by["sub/é.txt"]?.kind)
            assertEquals(4, report.files.size)

            fun diff(path: String) = Changes.body(sh(root, Changes.diffCommand(folder, by[path]!!)))
            assertEquals(listOf("@@ -1,2 +1,2 @@", " one", "-two", "+2"), diff("a b.txt"))
            assertEquals(listOf("@@ -0,0 +1 @@", "+é"), diff("sub/é.txt"))
            assertTrue(diff("sub/new name").any { it == "rename from old" })
            assertTrue("-x" in diff("gone"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun countsWhatHomeShows() {
        val root = Files.createTempDirectory("counts").toFile()
        try {
            val git = "git -c user.name=t -c user.email=t@example.com"
            val shop = File(root, "root/shop").apply { mkdirs() }
            fun work(folder: File) = Uncommitted.read(sh(root, Uncommitted.command(folder.path)), Uncommitted.repository(root, "root/shop/sub")!!)

            assertEquals(null, Uncommitted.repository(root, "root/shop"))
            sh(shop, "git init -q -b main . && printf 'one\\ntwo\\n' > 'a b' && seq 40 > old && mkdir sub && echo x > sub/in && git add old")
            assertEquals(shop, Uncommitted.repository(root, "root/shop"))
            // Before the first commit: what git was told of, and what it was not.
            assertEquals(Uncommitted.Work("main", 3, 43 to 0), work(shop))

            sh(shop, "$git add -A && $git commit -qm first")
            assertEquals(Uncommitted.Work("main", 0, 0 to 0), work(shop))

            sh(shop, "printf 'one\\n2\\n3\\n' > 'a b' && git mv old 'new name' && echo 41 >> 'new name' && printf 'x\\ny' > new && printf 'a\\0b\\n' > image && ln -s /etc/passwd link")
            // From a folder inside it, the whole repository: 2 + 1 + 2 lines more and 1 less, in five files.
            assertEquals(Uncommitted.Work("main", 5, 5 to 1), work(File(shop, "sub")))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun readsHowFarTheBranchIs() {
        val report = Changes.read("# branch.oid abc\u0000# branch.head x\u0000# branch.upstream origin/x\u0000# branch.ab +2 -3\u0000u UU N... 1 1 1 1 a b c my file\u0000")
        assertEquals(2 to 3, report.ahead to report.behind)
        assertEquals(listOf(Changes.Entry("my file", Changes.Kind.Conflict)), report.files)
    }
}
