package com.gilgandi.appfilmes.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ReleaseFeedTest {
    private val today = LocalDate.parse("2026-12-22")

    private fun offer(pkg: String, date: String, audio: List<String> = listOf("pt")) =
        Offer(packageId = pkg, name = pkg, monetization = "FLATRATE", audio = audio, dateCreated = date)

    private fun movie(id: String, vararg offers: Offer) =
        Title(jwId = id, kind = Kind.MOVIE, title = id, releaseDate = "2026-10-01", offers = offers.toList())

    private fun season(id: String, n: Int, vararg offers: Offer) =
        Title(jwId = "$id-$n", showJwId = id, kind = Kind.SEASON, season = n, title = id, releaseDate = "2026-10-01", offers = offers.toList())

    private fun feed(t: Title, date: String, new: Int? = null, total: Int? = null) =
        ReleaseFeed.fromFeed(t, t.offers, new, total, date)

    @Test fun `plataforma que saiu do JustWatch sai da lista`() {
        val old = movie("a", offer("aho", "2026-12-20"), offer("mxx", "2026-12-20"), offer("now", "2026-12-20")).copy(addedAt = "2026-12-20")
        fun after(vararg offers: Offer) = ReleaseFeed.refresh(listOf(old), listOf(movie("a", *offers)), emptySet(), today).single()
        assertEquals("a Claro só aparece no feed", listOf("mxx", "now"), after(offer("mxx", "2026-12-20")).offers.map { it.packageId })
        assertEquals("sem oferta nenhuma, pode ser falha", 3, after().offers.size)
        assertEquals("2026-12-20", after(offer("mxx", "2026-12-20")).addedAt)
    }

    @Test fun `temporada sem data com outra depois dela nao e lancamento`() {
        fun undated(id: String, n: Int, total: Int?) = season(id, n, offer("prv", "2026-12-20")).copy(releaseDate = null, totalSeasons = total, addedAt = "2026-12-20")
        val out = ReleaseFeed.merge(emptyList(), listOf(undated("velha", 3, 23), undated("nova", 8, 8), undated("sem total", 2, null), undated("com ano", 3, 4).copy(year = 2026)), today)
        assertEquals(setOf("nova-8", "sem total-2", "com ano-3"), out.map { it.jwId }.toSet())
    }

    @Test fun `filme que entra em outro streaming mantem a data de chegada`() {
        val nfx = offer("nfx", "2026-12-19")
        val prv = offer("prv", "2026-12-22")
        val cached = ReleaseFeed.merge(emptyList(), listOf(feed(movie("a", nfx), "2026-12-19")), today.minusDays(1))
        val out = ReleaseFeed.merge(cached, listOf(feed(movie("a", prv, nfx), "2026-12-22")), today)
        assertEquals("2026-12-19", out.single().addedAt)
        assertEquals(setOf("nfx", "prv"), out.single().platforms.map { it.main.packageId }.toSet())
    }

    @Test fun `mesma regra quando so as ofertas novas vierem no feed`() {
        val nfx = offer("nfx", "2026-12-19")
        val prv = offer("prv", "2026-12-22")
        val out = ReleaseFeed.merge(
            emptyList(),
            listOf(feed(movie("a", prv), "2026-12-22"), feed(movie("a", nfx), "2026-12-19")), today,
        )
        assertEquals("2026-12-19", out.single().addedAt)
    }

    @Test fun `filme que ja estava em streaming ha meses nao vira lancamento`() {
        val prv = offer("prv", "2026-12-22")
        val t = feed(movie("a", prv, offer("nfx", "2026-10-02")), "2026-12-22")
        assertEquals(emptyList<Title>(), ReleaseFeed.merge(emptyList(), listOf(t), today))
    }

    @Test fun `aluguel e compra contam como chegada`() {
        val rent = offer("itu", "2026-12-05").copy(monetization = "RENT")
        val t = feed(movie("a", offer("prv", "2026-12-22"), rent), "2026-12-22")
        assertEquals("2026-12-05", t.addedAt)
        assertFalse(t.paidOnly)
        assertTrue(feed(movie("b", rent), "2026-12-05").paidOnly)
    }

    private fun rent(date: String) = offer("itu", date).copy(monetization = "RENT")

    @Test fun `filme alugado ha meses volta a lista ao chegar ao primeiro streaming`() {
        val hbo = offer("mxx", "2026-12-18")
        val t = feed(movie("a", hbo, rent("2026-10-06")), "2026-12-18")
        val out = ReleaseFeed.merge(emptyList(), listOf(t), today).single()
        assertEquals("2026-10-06", out.addedAt)
        assertEquals("2026-12-18", out.newsAt)
        assertEquals("2026-12-18", out.reachedStreamingAt)
        // Entrar em outro streaming depois, ou o JustWatch trocar a data, não muda o dia.
        val known = ReleaseFeed.rememberArrivals(emptyMap(), listOf(out), today)
        val later = feed(movie("a", offer("prv", "2026-12-22"), hbo.copy(dateCreated = "2026-12-21"), rent("2026-10-06")), "2026-12-22")
        assertEquals("2026-12-18", ReleaseFeed.merge(listOf(out), listOf(later), today).single().newsAt)
        assertEquals("2026-12-18", ReleaseFeed.merge(emptyList(), listOf(later), today, known).single().newsAt)
        assertEquals("2026-12-18", ReleaseFeed.refresh(listOf(out), listOf(movie("a", hbo.copy(dateCreated = "2026-12-22"))), emptySet(), today).single().newsAt)
    }

    @Test fun `quem estreou direto no streaming nao volta quando a data muda ou ganha aluguel`() {
        val first = ReleaseFeed.merge(emptyList(), listOf(feed(movie("a", offer("nfx", "2026-12-10")), "2026-12-10")), today)
        val known = ReleaseFeed.rememberArrivals(emptyMap(), first, today)
        val again = feed(movie("a", offer("nfx", "2026-12-22"), rent("2026-12-20")), "2026-12-22")
        for (out in listOf(ReleaseFeed.merge(first, listOf(again), today), ReleaseFeed.merge(emptyList(), listOf(again), today, known))) {
            assertNull(out.single().reachedStreamingAt)
            assertEquals("2026-12-10", out.single().newsAt)
        }
    }

    @Test fun `Claro e data desconhecida nao viram chegada ao streaming`() {
        fun out(vararg o: Offer) = ReleaseFeed.merge(emptyList(), listOf(feed(movie("a", *o), "2026-12-22")), today)
        assertEquals(emptyList<Title>(), out(offer("now", "2026-12-22"), rent("2026-10-06"))) // na Claro também é aluguel
        assertNull(out(offer("nfx", "2026-12-22"), offer("now", "2026-12-10")).single().reachedStreamingAt)
        assertEquals(emptyList<Title>(), out(offer("nfx", "2026-12-22"), offer("prv", "2000-07-14"), rent("2026-10-06")))
    }

    @Test fun `Claro com loja e aluguel, e so com streaming continua assinatura`() {
        val claro = offer("now", "2026-12-22")
        val store = offer("itu", "2026-12-22").copy(monetization = "BUY", price = 29.9)
        val rented = feed(movie("a", claro, store), "2026-12-22")
        assertTrue(rented.paidOnly)
        assertEquals(NewsKind.RENT, ReleaseFeed.event(rented, "2026-12-22")?.kind)
        assertFalse(feed(movie("b", claro), "2026-12-22").paidOnly)
        // A lista já publicada, com a marcação antiga, também é corrigida.
        val old = movie("a", claro, store).copy(addedAt = "2026-12-22")
        val fixed = ReleaseFeed.merge(listOf(old), listOf(rented), today).single()
        assertTrue(fixed.paidOnly)
        assertEquals(2, fixed.offers.size)
    }

    @Test fun `detalhes ganham so as plataformas que a consulta nao traz`() {
        val listed = movie("a", offer("now", "2026-12-22"), offer("nfx", "2026-12-22"))
        assertEquals(listOf("prv", "now"), ReleaseFeed.withListed(movie("a", offer("prv", "2026-12-22")), listOf(listed)).offers.map { it.packageId })
    }

    @Test fun `data guardada vence a que o JustWatch mudou depois`() {
        val again = feed(movie("a", offer("prv", "2026-12-22")), "2026-12-22")
        val ep = feed(season("s", 2, offer("dnp", "2026-12-22")), "2026-12-22", new = 1, total = 5)
        val known = mapOf("a" to "2026-12-10", "s-2" to "2026-11-01")
        val out = ReleaseFeed.merge(emptyList(), listOf(again, ep), today, known).associateBy { it.jwId }
        assertEquals("2026-12-10", out["a"]?.addedAt)
        assertEquals("2026-11-01", out["s-2"]?.addedAt)
        assertEquals("2026-12-22", out["s-2"]?.newsAt)
        assertEquals(known + ("a/streaming" to "2026-12-10"), ReleaseFeed.rememberArrivals(known, out.values.toList(), today))
    }

    @Test fun `data desconhecida do JustWatch nao conta como chegada`() {
        val t = feed(movie("a", offer("nfx", "2026-12-22"), offer("prv", "2000-07-14")), "2026-12-22")
        assertEquals("2026-12-22", t.addedAt)
    }

    @Test fun `episodio novo e diferente de temporada nova`() {
        // O JustWatch muda a data da oferta a cada episódio: o que diferencia é a contagem.
        val ep = feed(season("s", 2, offer("dnp", "2026-12-22")), "2026-12-22", new = 1, total = 5)
        assertEquals("2026-12-22", ep.episodeAt)
        assertNull(ep.addedAt)
        val whole = feed(season("s", 2, offer("dnp", "2026-12-22")), "2026-12-22", new = 5, total = 5)
        assertNull(whole.episodeAt)
        assertEquals("2026-12-22", whole.addedAt)
    }

    @Test fun `serie que chegou e depois ganhou episodio guarda as duas datas`() {
        val start = feed(season("s", 1, offer("pmp", "2026-12-15")), "2026-12-15", new = 2, total = 2)
        val cached = ReleaseFeed.merge(emptyList(), listOf(start), today.minusDays(1))
        val ep = feed(season("s", 1, offer("pmp", "2026-12-22")), "2026-12-22", new = 1, total = 3)
        val out = ReleaseFeed.merge(cached, listOf(ep), today).single()
        assertEquals("2026-12-15", out.addedAt)
        assertEquals("2026-12-22", out.newsAt)
        assertEquals(emptyList<Title>(), ReleaseFeed.toNotify(listOf(out), setOf("s"), "2026-12-22", emptySet()))
    }

    @Test fun `temporada em andamento que entra em outro streaming nao vira serie nova`() {
        val ep = feed(season("s", 1, offer("cru", "2026-12-18")), "2026-12-18", new = 1, total = 10)
        val cached = ReleaseFeed.merge(emptyList(), listOf(ep), today.minusDays(1))
        val other = feed(season("s", 1, offer("nfx", "2026-12-22")), "2026-12-22", new = 10, total = 10)
        val out = ReleaseFeed.merge(cached, listOf(other), today)
        assertEquals("2026-12-18", out.single().newsAt)
        assertEquals(emptyList<Title>(), ReleaseFeed.toNotify(out, emptySet(), "2026-12-22", emptySet()))
    }

    @Test fun `no dia a dia baixa tres dias e uma vez por semana os trinta`() {
        val yesterday = DailyCache("2026-12-21", 0, emptyList(), syncedThrough = "2026-12-21", fullAt = "2026-12-20", listRules = ReleaseFeed.LIST_RULES)
        assertEquals(listOf("2026-12-22", "2026-12-21", "2026-12-20"), ReleaseFeed.daysToFetch(yesterday, today).map { it.toString() })
        assertEquals(30, ReleaseFeed.daysToFetch(null, today).size)
        assertEquals(30, ReleaseFeed.daysToFetch(yesterday.copy(fullAt = "2026-12-15"), today).size)
        assertEquals(30, ReleaseFeed.daysToFetch(yesterday.copy(listRules = 0), today).size)
    }

    @Test fun `notifica dublados e series novas, e deixa os salvos para os avisos deles`() {
        val o = offer("nfx", "2026-12-22")
        val en = offer("nfx", "2026-12-22", audio = listOf("en"))
        val items = listOf(
            feed(movie("dublado", o), "2026-12-22"),
            feed(movie("legendado", en), "2026-12-22"),
            feed(season("nova", 1, o), "2026-12-22"),
            feed(season("nova-legendada", 1, en), "2026-12-22"),
            feed(season("salva-legendada", 2, en), "2026-12-22"),
            feed(season("salva", 3, o), "2026-12-22"),
            feed(season("outra", 3, o), "2026-12-22"),
            feed(season("salva-episodio", 1, o), "2026-12-22", new = 1, total = 4),
        )
        val out = ReleaseFeed.toNotify(items, setOf("salva", "salva-episodio", "salva-legendada"), "2026-12-22", emptySet())
        assertEquals(listOf("dublado", "nova-1"), out.map { it.jwId })
        assertEquals(listOf("nova-1"), ReleaseFeed.toNotify(items, setOf("salva"), "2026-12-22", setOf("dublado")).map { it.jwId })
        assertEquals(4, ReleaseFeed.toNotify(items, emptySet(), "2026-12-22", emptySet(), anyAudio = true).size)
    }

    @Test fun `notificacao deixa de fora nacionais e o que estreou ha muito tempo`() {
        val o = offer("nfx", "2026-12-22")
        val national = movie("nacional", o).copy(productionCountries = listOf("BR"))
        val items = listOf(
            movie("limite", o).copy(releaseDate = "2026-06-25"),
            movie("antigo", o).copy(releaseDate = "2026-06-24"),
            movie("sem-data", o).copy(releaseDate = null),
            national,
        ).map { feed(it, "2026-12-22") }
        fun ids(anyAudio: Boolean, national: Boolean) = ReleaseFeed.toNotify(items, emptySet(), "2026-12-22", emptySet(), anyAudio, national).map { it.jwId }
        assertEquals(listOf("limite"), ids(anyAudio = false, national = false))
        assertEquals(listOf("limite"), ids(anyAudio = true, national = false))
        assertEquals(listOf("limite", "nacional"), ids(anyAudio = false, national = true))
    }

    @Test fun `filtro de hoje, semana e mes conta o dia atual`() {
        val items = listOf("2026-12-22", "2026-12-21", "2026-12-16", "2026-12-15", "2026-11-23")
            .map { feed(movie(it, offer("nfx", it)), it) }
        assertEquals(1, ReleaseFeed.since(items, 1, today).size)
        assertEquals(3, ReleaseFeed.since(items, 7, today).size)
        assertEquals(5, ReleaseFeed.since(items, 30, today).size)
    }

    @Test fun `filme que ganha dublagem depois entra na notificacao sem mudar a chegada`() {
        val en = offer("nfx", "2026-12-10", audio = listOf("en"))
        val pt = en.copy(audio = listOf("en", "pt"))
        val cached = ReleaseFeed.merge(emptyList(), listOf(feed(movie("a", en), "2026-12-10")), today.minusDays(1))
        val out = ReleaseFeed.merge(cached, listOf(feed(movie("a", pt), "2026-12-22")), today)
        assertEquals("2026-12-10", out.single().addedAt)
        assertEquals(listOf("a"), ReleaseFeed.toNotify(out, emptySet(), "2026-12-22", emptySet()).map { it.jwId })
    }

    @Test fun `filme antigo que chega ao streaming gera aviso, e entrar em outro nao`() {
        val rent = offer("itu", "2020-05-01").copy(monetization = "RENT")
        val old = movie("a", offer("nfx", "2026-12-22"), rent).copy(releaseDate = "1999-05-01")
        assertEquals(NewsKind.STREAMING, ReleaseFeed.event(old, "2026-12-22")?.kind)
        assertNull(ReleaseFeed.event(movie("b", offer("nfx", "2026-12-22"), offer("prv", "2024-01-01")), "2026-12-22"))
        assertEquals(NewsKind.RENT, ReleaseFeed.event(movie("c", rent.copy(dateCreated = "2026-12-22")), "2026-12-22")?.kind)
        // 2000-07-14 = o JustWatch não sabe desde quando: não é novidade.
        assertNull(ReleaseFeed.event(movie("d", offer("nfx", "2026-12-22"), offer("prv", "2000-07-14")), "2026-12-22"))
    }

    @Test fun `temporada nova gera aviso com o id da serie, episodio nao`() {
        val o = offer("nfx", "2026-12-22")
        val e = ReleaseFeed.event(feed(season("s", 3, o), "2026-12-22", new = 8, total = 8), "2026-12-22")
        assertEquals("s" to 3, e?.id to e?.season)
        assertNull(ReleaseFeed.event(feed(season("s", 3, o), "2026-12-22", new = 1, total = 8), "2026-12-22"))
    }

    @Test fun `preco so avisa quando cai`() {
        fun at(price: Double, old: Double?) = movie("a", offer("itu", "2024-01-01").copy(monetization = "RENT", price = price, oldPrice = old))
        assertEquals(6.9, ReleaseFeed.priceEvent(at(6.9, 14.9), "2026-12-22")?.price)
        assertNull(ReleaseFeed.priceEvent(at(14.9, 6.9), "2026-12-22"))
        assertNull(ReleaseFeed.priceEvent(at(14.9, null), "2026-12-22"))
    }

    @Test fun `avisos guardam o primeiro dia, somem depois de 14 e so os salvos notificam`() {
        val e = NewsEvent("a", NewsKind.STREAMING, "2026-12-20", "a")
        val out = ReleaseFeed.mergeNews(listOf(e, e.copy(id = "velho", day = "2026-12-01")), listOf(e.copy(day = "2026-12-22")), emptyList(), today)
        assertEquals(listOf(e), out)
        assertEquals(listOf(e), ReleaseFeed.savedNews(out, setOf("a"), "2026-12-19", emptySet()))
        assertEquals(emptyList<NewsEvent>(), ReleaseFeed.savedNews(out, setOf("a"), "2026-12-19", setOf(e.key)))
        assertEquals(emptyList<NewsEvent>(), ReleaseFeed.savedNews(out, setOf("b"), "2026-12-19", emptySet()))
    }

    @Test fun `conferir a lista percebe dublagem nova e mantem a chegada`() {
        val en = feed(movie("a", offer("nfx", "2026-12-10", listOf("en"))), "2026-12-10")
        val pt = listOf(movie("a", offer("nfx", "2026-12-10")))
        assertNull(ReleaseFeed.refresh(listOf(en), pt, emptySet(), today).single().dubbedAt)
        val out = ReleaseFeed.refresh(listOf(en), pt, setOf("a"), today).single()
        assertEquals("2026-12-10" to "2026-12-22", out.addedAt to out.dubbedAt)
        assertEquals(NewsKind.DUBBED, ReleaseFeed.mergeNews(emptyList(), emptyList(), listOf(out), today).single().kind)
    }

    @Test fun `estreia sem nota vem antes de filme antigo com nota`() {
        val o = offer("nfx", "2026-12-22")
        val new = feed(movie("estreia", o).copy(releaseDate = "2026-12-22"), "2026-12-22")
        val old = feed(movie("antigo", o).copy(releaseDate = "2026-02-01", imdbScore = 9.0), "2026-12-22")
        assertEquals(listOf("estreia", "antigo"), listOf(old, new).sortedWith(ReleaseFeed.arrivalOrder).map { it.jwId })
    }

    @Test fun `planos e canais da mesma plataforma viram uma so`() {
        fun o(id: String, name: String) = Offer(id, name, monetization = "FLATRATE")
        val out = brands(listOf(
            o("app", "Paramount+ Amazon Channel"), o("pmp", "Paramount Plus"), o("ppa", "Paramount Plus Apple TV channel"),
            o("ppp", "Paramount Plus Premium"), o("nfa", "Netflix Standard with Ads"), o("nfx", "Netflix"), o("itu", "Apple TV Store"), o("atp", "Apple TV"),
        ))
        assertEquals(listOf("Paramount Plus", "Netflix", "Apple TV Store", "Apple TV"), out.map { it.name })
        assertEquals("pmp", out[0].main.packageId)
        assertEquals(4, out[0].offers.size)
    }
}
