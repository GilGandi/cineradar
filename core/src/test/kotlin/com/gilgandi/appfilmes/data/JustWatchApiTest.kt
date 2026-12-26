package com.gilgandi.appfilmes.data

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class JustWatchApiTest {
    private var calls = 0

    /** Servidor de mentira que recusa os primeiros [refusals] pedidos por excesso. */
    private fun client(refusals: Int) = OkHttpClient.Builder().addInterceptor { chain ->
        val busy = ++calls <= refusals
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(if (busy) 429 else 200).message("")
            .body((if (busy) "" else """{"data":{"newTitles":{"edges":[],"pageInfo":{"hasNextPage":false}}}}""").toResponseBody("application/json".toMediaType()))
            .build()
    }.build()

    @Test fun `coletor espera e tenta de novo quando o JustWatch recusa por excesso`() = runBlocking {
        assertEquals(emptyList<Upcoming>(), JustWatchApi(client(2), patience = 10_000, firstWait = 1).upcoming("2026-12-22"))
        assertEquals(3, calls)
    }

    @Test fun `sem espera, a recusa vira erro na hora`() = runBlocking {
        val result = runCatching { JustWatchApi(client(1)).upcoming("2026-12-22") }
        assertTrue(result.exceptionOrNull() is ApiException)
        assertEquals(1, calls)
    }

    /** Servidor de mentira que aceita só [limit] pedidos. */
    private fun limited(limit: Int) = OkHttpClient.Builder().addInterceptor { chain ->
        val busy = ++calls > limit
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(if (busy) 429 else 200).message("")
            .body((if (busy) "" else """{"data":{"newTitles":{"edges":[],"pageInfo":{"hasNextPage":false}}}}""").toResponseBody("application/json".toMediaType()))
            .build()
    }.build()

    @Test fun `coleta interrompida continua so dos dias que faltaram`() = runBlocking {
        val today = LocalDate.parse("2026-12-22")
        val first = ReleaseFetcher(JustWatchApi(limited(40))).update(null, today).cache
        assertTrue(first.pending.size in 1..29)
        assertEquals("os dias recentes vieram, então o aviso diário funciona", "2026-12-22", first.syncedThrough)
        assertEquals("2026-12-22", first.fullAt)

        val next = ReleaseFeed.daysToFetch(first, today).map { it.toString() }
        assertEquals((listOf("2026-12-22", "2026-12-21") + first.pending), next)

        calls = 0
        val second = ReleaseFetcher(JustWatchApi(limited(1000))).update(first, today).cache
        assertEquals(emptyList<String>(), second.pending)
        assertEquals("2026-12-22", second.day)
    }

    @Test fun `estreia futura e em portugues quando a serie ja e dublada`() {
        fun season(audio: String) = JustWatchApi().parseUpcoming(
            kotlinx.serialization.json.Json.parseToJsonElement(
                """{"id":"tss1","objectType":"SHOW_SEASON","audio":[],"content":{"seasonNumber":2,"upcomingReleases":[
                {"releaseDate":"2027-01-07","label":"DATE","package":{"shortName":"mxx","clearName":"HBO Max","monetizationTypes":["FLATRATE"]}}]},
                "show":{"id":"ts1","content":{"title":"Série"},"audio":[{"audioLanguages":[$audio]}]}}""",
            ).obj()!!,
            "2026-12-23",
        )!!
        assertTrue(season("\"en\",\"pt\"").portugueseAudio)
        assertEquals(false, season("\"en\"").portugueseAudio)
    }

    @Test fun `ranking mostra quem subiu, quem caiu e quem entrou`() {
        fun edge(id: String, rank: Int, trend: String, diff: Int) =
            """{"streamingChartInfo":{"rank":$rank,"trend":"$trend","trendDifference":$diff,"updatedAt":"2026-12-23T21:39:41.443Z"},
            "node":{"id":"$id","objectType":"MOVIE","content":{"title":"$id"},"offers":[]}}"""
        val data = """{"streamingCharts":{"edges":[${edge("tm1", 1, "UP", 48)},${edge("tm2", 2, "DOWN", -1)},
            ${edge("tm3", 3, "UP", 4616)},${edge("tm4", 6, "NEW", 0)}]}}"""
        val chart = JustWatchApi().parseChart(kotlinx.serialization.json.Json.parseToJsonElement(data).obj()!!)
        assertEquals(listOf(1, 2, 3, 6), chart.entries.map { it.rank })
        assertEquals(listOf(48, -1, 0, 0), chart.entries.map { it.change })
        assertEquals(listOf(false, false, true, true), chart.entries.map { it.new })
        assertEquals(java.time.Instant.parse("2026-12-23T21:39:41.443Z").toEpochMilli(), chart.updatedAt)
    }

    private fun title(node: String) =
        JustWatchApi().parseTitle(kotlinx.serialization.json.Json.parseToJsonElement(node).obj()!!, emptyList(), null)!!.title

    private fun movie(br: String, brText: String, pt: String, en: String, original: String = en, country: String = "US") = title(
        """{"id":"tm1","objectType":"MOVIE","content":{"title":"$br","originalTitle":"$original","shortDescription":"$brText","productionCountries":["$country"]},
        "portugal":{"title":"$pt","shortDescription":"Sinopse de Portugal"},"english":{"title":"$en","shortDescription":"English text"}}""",
    )

    @Test fun `sem traducao brasileira, vale o titulo em portugues`() {
        assertEquals("Vingança", movie("Revenge", "English text", "Vingança", "Revenge", original = "Zemsta", country = "PL"))
        assertEquals("sem nome em português, fica o que há", "Revenge", movie("Revenge", "English text", "Revenge", "Revenge"))
    }

    @Test fun `nome brasileiro conferido a mao vence o de Portugal`() {
        assertEquals("Missão Cruzada 2", title(
            """{"id":"tm3048252","objectType":"MOVIE","content":{"title":"Mission: Cross 2","shortDescription":"English text"},
            "portugal":{"title":"Um Agente de Trazer Por Casa 2"},"english":{"title":"Mission: Cross 2","shortDescription":"English text"}}""",
        ))
    }

    @Test fun `titulo em portugues igual ao original vale mais que o ingles`() {
        assertEquals("La Casa de Papel", movie("Money Heist", "Sinopse brasileira", "La Casa de Papel", "Money Heist", original = "La casa de papel", country = "ES"))
    }

    @Test fun `nome que o Brasil usa em ingles nao vira o de Portugal`() {
        assertEquals("Friends", movie("Friends", "Sinopse brasileira", "Amigos", "Friends"))
        assertEquals("sem alfabeto latino não serve", "Bye Bye, Earth", movie("Bye Bye, Earth", "English text", "ばいばい、アース", "Bye Bye, Earth"))
    }

    @Test fun `mudar a regra dos titulos confere a lista de novo no mesmo dia`() = runBlocking {
        val today = LocalDate.parse("2026-12-22")
        val fetched = ReleaseFetcher(JustWatchApi(limited(1000))).update(null, today).cache
        val daily = ReleaseFetcher(JustWatchApi(limited(1000))).update(fetched, today).cache
        assertEquals("2026-12-22", daily.refreshedAt)
        assertEquals(ReleaseFetcher.TITLE_RULES, daily.titleRules)
        val again = ReleaseFetcher(JustWatchApi(limited(1000))).update(daily.copy(titleRules = 0), today).cache
        assertEquals(ReleaseFetcher.TITLE_RULES, again.titleRules)
    }

    @Test fun `titulo ja traduzido ou nacional nao muda`() {
        assertEquals("Tempestade", movie("Tempestade", "English text", "Storm", "Storm"))
        assertEquals("Produção Nacional", movie("National", "English text", "Outro", "National", original = "Produção Nacional", country = "BR"))
    }

    @Test fun `temporada usa o titulo em portugues da serie`() {
        assertEquals("O Jogo do Diabo", title(
            """{"id":"tss1","objectType":"SHOW_SEASON","content":{"title":"Season 1","seasonNumber":1},
            "portugal":{"title":"Temporada 1"},"english":{"title":"Season 1"},
            "show":{"id":"ts1","content":{"title":"The Devil's Plan B","shortDescription":"English text"},
            "portugal":{"title":"O Jogo do Diabo"},"english":{"title":"The Devil's Plan B","shortDescription":"English text"}}}""",
        ))
    }
}
