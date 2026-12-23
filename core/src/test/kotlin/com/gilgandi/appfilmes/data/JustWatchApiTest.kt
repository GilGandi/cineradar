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
}
