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

    @Test fun `junta as listas quando uma esta pela metade`() {
        val l = page(
            listOf("Espanhol, Tâmil, Télugo\nLegendas", "Alemão, Inglês [original], Português\nLegendas"),
            listOf("Árabe, Catalão\nElenco", "Alemão, Português\nElenco"),
        )!!
        assertEquals(listOf("es", "ta", "te", "de", "en", "pt"), l.audio)
        assertFalse(l.partial)
        assertTrue(page(listOf("Espanhol, Tâmil\nLegendas"), listOf("Árabe, Catalão\nElenco"))!!.partial)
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

    @Test fun `pede o site para computador e diz que app e`() {
        assertEquals(
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 CineRadar/1",
            NetflixPageRules.desktop(
                "Mozilla/5.0 (Linux; Android 16; SM-S911B Build/BP2A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/143.0.0.0 Mobile Safari/537.36",
                "CineRadar/1",
            ),
        )
    }

    @Test fun `so segue paginas da Netflix`() {
        val page = "https://www.netflix.com/br/title/1?x=2"
        assertEquals(page, NetflixPageRules.follow(page))
        assertEquals(page, NetflixPageRules.follow("http://www.netflix.com/br/title/1?x=2"))
        assertEquals(page, NetflixPageRules.follow("intent://www.netflix.com/title/1#Intent;scheme=nflx;S.browser_fallback_url=https%3A%2F%2Fwww.netflix.com%2Fbr%2Ftitle%2F1%3Fx%3D2;end"))
        assertNull(NetflixPageRules.follow("nflx://www.netflix.com/title/1"))
        assertNull(NetflixPageRules.follow("intent://www.netflix.com/title/1#Intent;scheme=nflx;end"))
        assertNull(NetflixPageRules.follow("https://play.google.com/store/apps/details?id=com.netflix.mediaclient"))
        assertNull(NetflixPageRules.follow("https://www.netflix.com.exemplo.com/"))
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
        assertFalse(needs(t, AudioEntry(98 * hour, settled = true), asked = true))
        assertTrue(needs(t, AudioEntry(98 * hour), asked = true)) // versão antiga
        assertTrue(needs(t, AudioEntry(90 * hour)))
        assertTrue(needs(t, AudioEntry(99 * hour, Languages(listOf("es"), listOf("ar"))), asked = true)) // guardada pela metade
        // Sem dublagem, segundo o serviço: confere na página só quando a pessoa abre o filme.
        val sub = t.copy(offers = t.offers.map { it.copy(audio = listOf("en"), subtitles = listOf("pt")) })
        assertFalse(needs(sub))
        assertTrue(needs(sub, asked = true))
        assertFalse(needs(sub, AudioEntry(50 * hour, settled = true), asked = true))
        assertFalse(needs(sub.copy(kind = Kind.SEASON), asked = true))
    }

    @Test fun `lancamentos da ultima semana sao lidos uma vez so`() {
        val t = Title(jwId = "tm1", kind = Kind.MOVIE, title = "Filme", addedAt = "2026-12-23", offers = listOf(Offer(packageId = "nfx", name = "Netflix", url = "https://www.netflix.com/title/1")))
        fun needs(t: Title, last: AudioEntry? = null) = NetflixPageRules.needsRecent(t, last, "2026-12-24")
        assertTrue(needs(t))
        assertTrue(needs(t.copy(addedAt = "2026-12-17")))
        assertFalse(needs(t.copy(addedAt = "2026-12-16")))
        assertFalse(needs(t.copy(addedAt = "2026-12-24"))) // os do dia têm regra própria
        assertFalse(needs(t.copy(addedAt = null)))
        assertFalse(needs(t, AudioEntry(0, settled = true)))
        assertTrue(needs(t, AudioEntry(0))) // versão antiga
        assertFalse(needs(AudioRules.applyWiki(t, "Filme")))
        assertFalse(needs(t.copy(offers = t.offers.map { it.copy(audio = listOf("en")) })))
    }

    @Test fun `nome brasileiro vem da pagina da Netflix`() {
        val t = Title("tm1", kind = Kind.MOVIE, title = "Revenge", worldTitle = "Revenge", releaseDate = "2026-12-01", addedAt = "2026-12-01",
            offers = listOf(Offer("nfx", "Netflix", url = "https://www.netflix.com/title/1", monetization = "FLATRATE", audio = listOf("pt"))))
        val name = NetflixPageRules.name(Json.encodeToString(listOf(emptyList(), emptyList(), listOf("resumo", "Dando o Troco"))))
        assertEquals("Dando o Troco", name)
        assertNull(NetflixPageRules.name(Json.encodeToString(listOf(emptyList(), emptyList(), listOf("resumo", "")))))
        val read = AudioEntry(1, title = name)
        assertEquals("Dando o Troco", AudioRules.named(t, read).title)
        assertEquals("Revenge", AudioRules.named(t, AudioEntry(1, title = "")).title)
        assertEquals("Outro", AudioRules.named(t.copy(title = "Outro", worldTitle = null), read).title) // o JustWatch já sabe o nome
        // Lê mesmo com o áudio conhecido, uma vez só; uma leitura antiga, sem o nome, não conta.
        assertTrue(NetflixPageRules.needsRecent(t, null, "2026-12-25"))
        assertTrue(NetflixPageRules.needsRecent(t, AudioEntry(1), "2026-12-25"))
        assertFalse(NetflixPageRules.needsRecent(t, AudioEntry(1, title = ""), "2026-12-25"))
        assertFalse(NetflixPageRules.needsRecent(AudioRules.named(t, read), read, "2026-12-25"))
        assertTrue(NetflixPageRules.needs(t, null, "2026-12-25", 2, asked = true))
        assertFalse(NetflixPageRules.needs(t, null, "2026-12-25", 2, asked = false))
    }
}
