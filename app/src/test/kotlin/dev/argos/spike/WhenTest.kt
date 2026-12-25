package dev.argos.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class WhenTest {
    /** A Wednesday, at 14:20. */
    private val now = LocalDateTime.of(2026, 12, 23, 14, 20)

    private fun says(text: String, at: String, left: String, repeat: When.Repeat = When.Repeat.None) {
        val found = When.read(text, now)
        assertEquals(text, LocalDateTime.parse(at), found?.at)
        assertEquals(text, left, found?.text)
        assertEquals(text, repeat, found?.repeat)
    }

    @Test
    fun readsPortuguese() {
        says("ligar ao João amanhã às 9h30", "2026-12-24T09:30", "ligar ao João")
        says("Amanhã rever o PR", "2026-12-24T09:00", "rever o PR")
        says("daqui a 20 minutos ver o deploy", "2026-12-23T14:40", "ver o deploy")
        says("ver o build daqui a uma hora", "2026-12-23T15:20", "ver o build")
        says("reunião na sexta às 15h", "2026-12-25T15:00", "reunião")
        says("backup quarta-feira", "2026-12-30T09:00", "backup")
        says("pagar o servidor 5/1", "2027-01-05T09:00", "pagar o servidor")
        says("fechar às 18:00", "2026-12-23T18:00", "fechar")
        says("fechar às 9", "2026-12-24T09:00", "fechar")
        says("depois de amanhã à tarde testar", "2026-12-25T15:00", "testar")
        says("jantar hoje às 8 da noite", "2026-12-23T20:00", "jantar")
        says("ver os logs todos os dias às 9h", "2026-12-24T09:00", "ver os logs", When.Repeat.Daily)
        says("todas as segundas às 10h relatório", "2026-12-28T10:00", "relatório", When.Repeat.Weekly)
        says("almoço ao meio-dia", "2026-12-24T12:00", "almoço")
    }

    @Test
    fun readsEnglish() {
        says("deploy on friday at 5pm", "2026-12-25T17:00", "deploy")
        says("in 2 hours check the build", "2026-12-23T16:20", "check the build")
        says("tomorrow morning call Ana", "2026-12-24T09:00", "call Ana")
        says("stand-up every weekday at 9:15 am", "2026-12-24T09:15", "stand-up", When.Repeat.Weekdays)
        says("tonight update the phone", "2026-12-23T21:00", "update the phone")
        says("tomorrow", "2026-12-24T09:00", "tomorrow")
    }

    @Test
    fun leavesWhatSaysNoTimeAlone() {
        listOf(
            "corrigir o bug 404", "subir a versão 0.6.1", "fix issue 12 in 3 files", "porta 8080 no servidor", "ler 3 artigos", "a manha do gato",
        ).forEach { assertNull(it, When.read(it, now)) }
        assertNull(When.read("rever 45/13", now))
    }

    @Test
    fun repeatsFromLongAgo() {
        val old = LocalDateTime.of(2025, 1, 6, 9, 0)
        assertEquals(LocalDateTime.of(2026, 12, 24, 9, 0), When.following(old, When.Repeat.Daily, now))
        assertEquals(LocalDateTime.of(2026, 12, 28, 9, 0), When.following(old, When.Repeat.Weekly, now))
        assertEquals(LocalDateTime.of(2026, 12, 28, 9, 0), When.following(old, When.Repeat.Weekdays, LocalDateTime.of(2026, 12, 25, 9, 0)))
    }
}
