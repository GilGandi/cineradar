package com.gilgandi.appfilmes.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DubWikiTest {
    private val netflix = Offer(packageId = "nfx", name = "Netflix", monetization = "FLATRATE")

    private fun title(name: String, original: String, year: Int, country: String, kind: Kind = Kind.MOVIE, season: Int? = null) =
        Title(jwId = "x1", kind = kind, title = name, originalTitle = original, year = year, season = season, productionCountries = listOf(country), offers = listOf(netflix))

    private fun page(name: String, original: String?, year: String?, country: String, category: String, studio: String = "[[MGE Studios]]") = WikiPage(
        name,
        listOfNotNull(
            "{{Infobox de produção", original?.let { "|título_original=$it" }, "|estúdio_de_dublagem=$studio", year?.let { "|ano=$it" },
            "|país_de_origem=$country", "}}", "[[Categoria:$category]]", "[[Categoria:Filmes e séries disponíveis na Netflix]]",
        ).joinToString("\n"),
    )

    @Test fun `confirma o filme com o mesmo ano e titulo original`() {
        assertTrue(DubWikiRules.confirms(page("Dia Ruim", "Bad Day", "2026", "Estados Unidos", "Filmes"), title("Dia Ruim", "Bad Day", 2026, "US")))
    }

    @Test fun `recusa outro titulo com o mesmo nome`() {
        // O filme de 1940 não é a série de 2026.
        val old = page("Orgulho e Preconceito", "''Pride and Prejudice''", "1940", "Estados Unidos", "Filmes")
        assertFalse(DubWikiRules.confirms(old, title("Orgulho e Preconceito", "Pride and Prejudice", 2026, "GB", Kind.SEASON, 1)))
        assertFalse(DubWikiRules.confirms(old, title("Orgulho e Preconceito", "Pride and Prejudice", 2026, "GB")))
        // "Presente" japonesa e coreana, do mesmo ano.
        val gift = page("Presente", "ギフト<br>GIFT", "2026", "Japão", "Séries")
        assertFalse(DubWikiRules.confirms(gift, title("Presente", "선물", 2026, "KR", Kind.SEASON, 1)))
    }

    @Test fun `temporada nova vale com a pagina da serie`() {
        val show = page("O Jogo do Diabo", "데블스 플랜", "2023", "Coreia do Sul", "Séries")
        assertTrue(DubWikiRules.confirms(show, title("O Jogo do Diabo", "데블스 플랜", 2026, "KR", Kind.SEASON, 3)))
        assertFalse(DubWikiRules.confirms(show, title("O Jogo do Diabo", "데블스 플랜", 2026, "KR", Kind.SEASON, 1)))
    }

    @Test fun `sem ano na pagina exige o titulo original`() {
        val bb = page("Breaking Bad", null, null, "Estados Unidos", "Séries")
        assertTrue(DubWikiRules.confirms(bb, title("Breaking Bad: A Química do Mal", "Breaking Bad", 2008, "US", Kind.SHOW)))
        assertFalse(DubWikiRules.confirms(bb, title("Breaking Bad", "Metástasis", 2014, "US", Kind.SHOW)))
    }

    @Test fun `pagina sem dublagem nao confirma`() {
        assertFalse(DubWikiRules.confirms(page("Dia Ruim", "Bad Day", "2026", "Estados Unidos", "Filmes", studio = ""), title("Dia Ruim", "Bad Day", 2026, "US")))
        assertFalse(DubWikiRules.confirms(page("Dia Ruim", "Bad Day", "2026", "Estados Unidos", "Filmes", studio = "?"), title("Dia Ruim", "Bad Day", 2026, "US")))
    }

    @Test fun `segue nomes normalizados e redirecionados`() {
        val root = Json.parseToJsonElement(
            """{"query":{"normalized":[{"from":"dia ruim","to":"Dia ruim"}],"redirects":[{"from":"Dia ruim","to":"Dia Ruim"}],
            "pages":[{"title":"Dia Ruim","revisions":[{"slots":{"main":{"content":"texto"}}}]},{"title":"Nada","missing":true}]}}""",
        ).obj()!!
        val pages = DubWikiRules.parse(root, listOf("dia ruim", "Nada"))
        assertEquals("Dia Ruim", pages["dia ruim"]?.name)
        assertNull(pages["Nada"])
    }

    @Test fun `a wiki so completa a Netflix sem audio`() {
        val t = title("Dia Ruim", "Bad Day", 2026, "US")
        val dub = AudioRules.applyWiki(t, "Dia Ruim")
        assertTrue(dub.dubbed)
        assertEquals("Dia Ruim", dub.wikiPage)
        assertFalse(AudioRules.needs(dub, null, 0)) // não gasta requisição
        assertFalse(AudioRules.applyWiki(t, null).dubbed)
        // O áudio que o serviço informou vale mais, e fora da Netflix vale o JustWatch.
        assertFalse(AudioRules.applyWiki(t.copy(offers = listOf(netflix.copy(audio = listOf("en")))), "Dia Ruim").dubbed)
        val prime = Offer(packageId = "prv", name = "Amazon Prime Video", monetization = "FLATRATE", audio = listOf("en"), subtitles = listOf("pt"))
        assertTrue(AudioRules.applyWiki(t.copy(offers = listOf(prime)), "Dia Ruim").subtitled)
    }
}
