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

    @Test fun `filme que entra em outro streaming mantem a data de chegada`() {
        val nfx = offer("nfx", "2026-12-19")
        val prv = offer("prv", "2026-12-22")
        val cached = ReleaseFeed.merge(emptyList(), listOf(feed(movie("a", nfx), "2026-12-19")), today.minusDays(1))
        val out = ReleaseFeed.merge(cached, listOf(feed(movie("a", prv, nfx), "2026-12-22")), today)
        assertEquals("2026-12-19", out.single().addedAt)
        assertEquals(setOf("nfx", "prv"), out.single().platforms.map { it.packageId }.toSet())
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

    @Test fun `data guardada vence a que o JustWatch mudou depois`() {
        val again = feed(movie("a", offer("prv", "2026-12-22")), "2026-12-22")
        val ep = feed(season("s", 2, offer("dnp", "2026-12-22")), "2026-12-22", new = 1, total = 5)
        val known = mapOf("a" to "2026-12-10", "s-2" to "2026-11-01")
        val out = ReleaseFeed.merge(emptyList(), listOf(again, ep), today, known).associateBy { it.jwId }
        assertEquals("2026-12-10", out["a"]?.addedAt)
        assertEquals("2026-11-01", out["s-2"]?.addedAt)
        assertEquals("2026-12-22", out["s-2"]?.newsAt)
        assertEquals(known, ReleaseFeed.rememberArrivals(known, out.values.toList(), today))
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
        val yesterday = DailyCache("2026-12-21", 0, emptyList(), syncedThrough = "2026-12-21", fullAt = "2026-12-20")
        assertEquals(listOf("2026-12-22", "2026-12-21", "2026-12-20"), ReleaseFeed.daysToFetch(yesterday, today).map { it.toString() })
        assertEquals(30, ReleaseFeed.daysToFetch(null, today).size)
        assertEquals(30, ReleaseFeed.daysToFetch(yesterday.copy(fullAt = "2026-12-15"), today).size)
    }

    @Test fun `notifica dublados, series novas e temporadas so das salvas`() {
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
        assertEquals(listOf("dublado", "nova-1", "salva-3"), out.map { it.jwId })
        assertEquals(listOf("nova-1", "salva-3"), ReleaseFeed.toNotify(items, setOf("salva"), "2026-12-22", setOf("dublado")).map { it.jwId })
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
}
