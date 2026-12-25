package dev.argos.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TagsTest {
    private fun chat(vararg tags: String) = ChatRecord("i", "t", "claude", "a", "p", 0, tags = tags.toList())

    @Test
    fun readsWhatIsTyped() {
        assertEquals(listOf("Trabalho", "casa nova"), Tags.read(" #Trabalho, casa nova,, trabalho ,#"))
        assertEquals(8, Tags.read((1..20).joinToString(",")).size)
        assertEquals(24, Tags.read("x".repeat(90)).single().length)
    }

    @Test
    fun listsTheMostUsedFirst() {
        assertEquals(listOf("b", "Água", "c"), Tags.all(listOf(chat("Água", "b"), chat("b", "c"))))
        assertTrue(Tags.has(chat("Água"), "agua"))
    }
}
