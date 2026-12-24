package com.gilgandi.appfilmes.data

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetflixPageTest {
    private fun page(audio: List<String>, subtitles: List<String> = emptyList()) = NetflixPageRules.parse(Json.encodeToString(listOf(audio, subtitles, listOf("resumo"))))

    @Test fun `le a lista de audio e para no titulo seguinte`() {
        val l = page(
            listOf("Alemão, Inglês - Audiodescrição, Inglês [original], Francês, Italiano, Português\nLegendas\nAlemão\nCoreano"),
            listOf("Alemão, Inglês, Português\nElenco\nBrad Pitt"),
        )!!
        assertEquals(listOf("de", "en", "fr", "it", "pt"), l.audio)
        assertEquals(listOf("de", "en", "pt"), l.subtitles)
    }

    @Test fun `cada idioma pode vir num texto separado`() {
        assertEquals(listOf("ja", "pt"), page(listOf("Japonês\n[original]\n,\nPortuguês (Brasil)\nLegendas"))?.audio)
    }

    @Test fun `idioma desconhecido nao esconde o portugues`() {
        assertEquals(
            listOf("en", "es", "hi", "pt", "ta", "te"),
            page(listOf("Inglês, Dialeto Novo, Espanhol (América Latina), Hindi - Audiodescrição, Hindi [original], Português, Tâmil, Telugo\nLegendas\nAlemão"))?.audio,
        )
        assertEquals(listOf("zh"), page(listOf("Mandarim (putonghua) [original]\nLegendas\nPortuguês"))?.audio)
    }

    @Test fun `portugues de Portugal nao conta`() {
        assertEquals(listOf("en"), page(listOf("Inglês, Português (Portugal)\nLegendas"))?.audio)
    }

    @Test fun `sem lista nao se sabe`() {
        assertNull(page(emptyList()))
        assertNull(page(listOf("Aproveite o melhor som\nPlanos"))) // "Áudio" em outro lugar da página
        assertNull(NetflixPageRules.parse(""))
        assertEquals(listOf("en"), page(listOf("Aproveite\nPlanos", "Inglês\nLegendas"))?.audio)
    }

    @Test fun `sozinho le so os lancamentos do dia`() {
        val today = "2026-12-24"
        val t = Title(jwId = "tm1", kind = Kind.MOVIE, title = "Filme", addedAt = today, offers = listOf(Offer(packageId = "nfx", name = "Netflix", url = "https://www.netflix.com/title/1")))
        val hour = 60 * 60 * 1000L
        fun needs(t: Title, last: AudioEntry? = null, now: Long = 100 * hour, asked: Boolean = false) = NetflixPageRules.needs(t, last, today, now, asked)
        assertTrue(needs(t))
        assertFalse(needs(t.copy(addedAt = "2026-12-23")))
        assertTrue(needs(t.copy(addedAt = "2026-12-23"), asked = true))
        assertFalse(needs(AudioRules.applyWiki(t, "Filme")))
        assertFalse(needs(t, AudioEntry(98 * hour), asked = true))
        assertTrue(needs(t, AudioEntry(90 * hour)))
    }
}
