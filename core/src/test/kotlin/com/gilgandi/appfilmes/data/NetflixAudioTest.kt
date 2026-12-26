package com.gilgandi.appfilmes.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetflixAudioTest {
    private val day = 24 * 60 * 60 * 1000L
    private val now = 1_800_000_000_000L

    private fun netflix(id: Int = 1) = Offer(packageId = "nfx", name = "Netflix", url = "https://www.netflix.com/title/$id", monetization = "FLATRATE")
    private fun movie(vararg offers: Offer = arrayOf(netflix())) =
        Title(jwId = "tm1", kind = Kind.MOVIE, title = "Filme", originalTitle = "Movie", imdbId = "tt1", offers = offers.toList())
    private fun season(n: Int) = Title(jwId = "tss$n", showJwId = "ts1", kind = Kind.SEASON, title = "Série", season = n, imdbId = "tt2", offers = listOf(netflix()))

    private fun option(vararg langs: String, id: Int = 1, service: String = "netflix") =
        """{"service":{"id":"$service"},"link":"https://www.netflix.com/title/$id/","audios":[${langs.joinToString { l -> val p = l.split("-"); """{"language":"${p[0]}"${p.getOrNull(1)?.let { ""","region":"$it"""" } ?: ""}}""" }}],
        "subtitles":[{"closedCaptions":false,"locale":{"language":"por","region":"BRA"}}]}"""

    private fun show(options: String, extra: String = "") = """{"title":"x","streamingOptions":{"br":[$options]}$extra}"""
    private fun parse(json: String) = AudioRules.parse(Json.parseToJsonElement(json) as JsonObject, now)

    @Test fun `le o audio da Netflix e ignora outras plataformas`() {
        val e = parse(show(option("eng", "por-BRA") + "," + option("spa", service = "prime")))
        assertEquals(listOf("en", "pt"), e.all.audio)
        assertTrue(AudioRules.apply(movie(), e).dubbed)
        assertFalse(AudioRules.apply(movie(), parse(show(option("por-BRA", service = "prime")))).dubbed)
    }

    @Test fun `portugues de Portugal nao e dublagem brasileira`() {
        val t = AudioRules.apply(movie(), parse(show(option("eng", "por-PRT"))))
        assertFalse(t.dubbed)
        assertTrue(t.subtitled)
    }

    @Test fun `cada temporada tem o seu audio`() {
        val seasons = ""","seasons":[{"title":"Season 1","streamingOptions":{"br":[${option("kor", "por")}]}},{"title":"Season 2","streamingOptions":{"br":[${option("kor")}]}}]"""
        val e = parse(show(option("kor", "por"), seasons))
        assertTrue(AudioRules.apply(season(1), e).dubbed)
        assertTrue(AudioRules.apply(season(2), e).subtitled)
        val third = AudioRules.apply(season(3), e) // ainda não listada: não dá para afirmar
        assertFalse(third.dubbed || third.subtitled)
    }

    @Test fun `sem resposta o titulo fica desconhecido, mesmo que outra plataforma seja so legendada`() {
        val prime = Offer(packageId = "prv", name = "Amazon Prime Video", monetization = "FLATRATE", audio = listOf("en"))
        val t = AudioRules.apply(movie(netflix(), prime), AudioEntry(now))
        assertFalse(t.dubbed || t.subtitled)
        assertTrue(movie(prime.copy(subtitles = listOf("pt"))).subtitled)
        assertFalse(movie(prime).subtitled) // sem legenda em português não é "Legendado"
        assertFalse(movie(prime.copy(subtitles = listOf("en", "es"))).subtitled)
    }

    @Test fun `so diz que falta portugues quando todas as plataformas informam`() {
        val prime = Offer(packageId = "prv", name = "Amazon Prime Video", monetization = "FLATRATE", audio = listOf("ko"), subtitles = listOf("en"))
        assertTrue(movie(prime).noPortuguese)
        val noSubs = movie(prime.copy(subtitles = emptyList()))
        assertTrue(noSubs.undubbed && !noSubs.noPortuguese)
        assertFalse(movie(prime, netflix()).undubbed) // a Netflix não informou
        assertFalse(movie(prime.copy(subtitles = listOf("pt"))).noPortuguese)
        assertFalse(movie(prime.copy(audio = listOf("pt"))).undubbed)
        assertFalse(movie(prime).copy(productionCountries = listOf("BR")).undubbed)
        assertFalse(movie().copy(offers = emptyList()).undubbed)
    }

    @Test fun `lista pela metade nao diz que falta dublagem`() {
        val cut = AudioEntry(now, Languages(listOf("es", "ta", "te"), listOf("ar", "ca", "cs", "da")))
        val page = AudioEntry(now - day, Languages(listOf("de", "en", "fr", "it", "pt"), listOf("de", "en", "fr", "it", "pt")))
        val t = AudioRules.apply(movie(), cut)
        assertTrue(t.offers.all { it.audio.isEmpty() })
        assertFalse(t.subtitled || t.languagesKnown)
        assertEquals(page, AudioRules.best(movie(), page, cut, null))
        assertEquals(page, AudioRules.best(movie(), page, null, cut))
        assertEquals(page.copy(at = now), AudioRules.best(movie(), null, page.copy(at = now), cut.copy(at = now + day)))
        // A mesma lista, lida até o fim na página da Netflix: não há mesmo português.
        val read = cut.copy(settled = true)
        val none = AudioRules.apply(movie(), AudioRules.best(movie(), read, cut.copy(at = now + day), null))
        assertEquals(listOf("es", "ta", "te"), none.offers.first { it.isNetflix }.audio)
        assertTrue(none.languagesKnown)
        assertFalse(none.dubbed || none.subtitled)
        // O serviço diz que só há legenda, e a página do filme mostra a dublagem.
        val sub = AudioEntry(now, Languages(listOf("en"), listOf("pt")))
        assertEquals(page, AudioRules.best(movie(), page, sub, null))
        assertEquals(sub, AudioRules.best(movie(), page.copy(all = Languages(listOf("en"), listOf("pt"))), sub, null))
    }

    @Test fun `so gasta requisicao com o que pode mudar`() {
        val dub = AudioEntry(now, Languages(listOf("en", "pt")))
        val sub = AudioEntry(now, Languages(listOf("en")))
        assertTrue(AudioRules.needs(movie(), null, now))
        assertFalse(AudioRules.needs(movie(), dub, now + 365 * day))
        assertFalse(AudioRules.needs(movie(), sub, now + 8 * day))
        assertFalse(AudioRules.needs(movie(), sub, now + 365 * day)) // fora dos lançamentos, uma vez só
        // Estreia: confere a cada duas semanas, mesmo com o áudio já aplicado na lista.
        assertTrue(AudioRules.needs(AudioRules.apply(movie().copy(addedAt = "2027-01-01"), sub), sub, now + 15 * day))
        assertFalse(AudioRules.needs(movie().copy(productionCountries = listOf("BR")), null, now))
        assertFalse(AudioRules.needs(movie(netflix().copy(packageId = "prv")), null, now))
    }

    @Test fun `em breve usa as temporadas anteriores`() {
        val u = Upcoming(season(4).copy(offers = emptyList()), "2027-02-01", listOf(netflix()))
        assertTrue(AudioRules.needs(u, null))
        assertTrue(AudioRules.apply(u, AudioEntry(now, Languages(listOf("en", "pt")))).portugueseAudio)
        assertFalse(AudioRules.needs(u.copy(title = u.title.copy(season = 1)), null))
    }

    @Test fun `uso vem dos cabecalhos do servico`() {
        val q = AudioRules.quota(
            mapOf(
                "X-RateLimit-API-Request-Limit" to "1000", "X-RateLimit-API-Request-Remaining" to "963", "X-RateLimit-API-Request-Reset" to "86400",
                "x-ratelimit-rapid-free-plans-hard-limit-remaining" to "499000",
            ),
            now,
        )!!
        assertEquals(37L, q.used)
        assertEquals(now + day, q.resetAt)
        assertEquals(5L, AudioRules.quota(mapOf("x-ratelimit-remaining" to "5"), now)?.remaining)
        // Limite de velocidade não é o plano: antes, "19 restantes" parava tudo.
        assertNull(AudioRules.quota(mapOf("x-ratelimit-limit" to "20", "x-ratelimit-remaining" to "19", "x-ratelimit-reset" to "1"), now))
        assertNull(AudioRules.quota(mapOf("content-type" to "application/json"), now))
    }

    // ---------------- Pedidos ----------------

    private val asked = mutableListOf<Request>()

    private fun api(key: String, code: Int, body: String, left: String = "900", onQuota: (Quota) -> Unit = {}) = StreamingApi(
        key, onQuota,
        OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            asked += chain.request()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .header("x-ratelimit-api-request-remaining", left).body(body.toResponseBody()).build()
        }).build(),
        retryPauses = listOf(1),
    )

    @Test fun `cada chave vai so para o site dela`() = runBlocking {
        api("abc", 200, show(option("por"))).audio(movie())
        val rapid = "a".repeat(10) + "msh" + "b".repeat(17) + "jsn" + "c".repeat(17)
        api(rapid, 200, show(option("por"))).audio(movie())
        assertEquals("https://api.movieofthenight.com/v4/shows/tt1?country=br&series_granularity=season", asked[0].url.toString())
        assertEquals("abc", asked[0].header("X-API-Key"))
        assertEquals("streaming-availability.p.rapidapi.com", asked[1].url.host)
        assertEquals(rapid, asked[1].header("X-RapidAPI-Key"))
        assertNull(asked[1].header("X-API-Key"))
    }

    @Test fun `sem IMDb procura pelo nome e confere a pagina da Netflix`() = runBlocking {
        val body = "[" + show(option("por", id = 99)) + "," + show(option("eng", id = 1)) + "]"
        assertEquals(listOf("en"), api("abc", 200, body).audio(movie().copy(imdbId = null)).all.audio)
        assertEquals("Movie", asked.single().url.queryParameter("title"))
    }

    @Test fun `erros do servico`() = runBlocking {
        var quota: Quota? = null
        assertTrue(api("abc", 404, "{}") { quota = it }.audio(movie()).all.audio.isEmpty())
        assertEquals(900L, quota?.remaining)
        assertTrue(runCatching { api("abc", 401, "{}").check() }.exceptionOrNull() is InvalidKeyException)
        assertTrue(runCatching { api("abc", 429, "{}", left = "0").check() }.exceptionOrNull() is QuotaException)
        asked.clear()
        assertTrue(runCatching { api("abc", 429, "{}").check() }.exceptionOrNull() is TooFastException)
        assertEquals(2, asked.size) // insistiu antes de desistir
    }

    /** Responde conforme o endereço pedido. */
    private fun fake(answer: (Request) -> Pair<Int, String>) = StreamingApi(
        "abc", {},
        OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            asked += chain.request()
            val (code, body) = answer(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x").body(body.toResponseBody()).build()
        }).build(),
        retryPauses = emptyList(),
    )

    @Test fun `codigo desconhecido cai na busca pelos dois nomes`() = runBlocking {
        val api = fake { r ->
            when {
                "search" !in r.url.encodedPath -> 404 to "{}"
                r.url.queryParameter("title") == "Filme" -> 200 to "[${show(option("por"))}]"
                else -> 200 to "[${show(option("eng", id = 7))}]"
            }
        }
        assertEquals(listOf("pt"), api.audio(movie()).all.audio)
        assertEquals(3, asked.size)
        asked.clear()
        assertTrue(api.audio(movie(), AudioEntry(now, searched = true, missing = Missing.UNKNOWN)).isEmpty) // a busca pelo nome só é feita uma vez
        assertEquals(1, asked.size)
    }

    @Test fun `a lista de novidades traz varios titulos por requisicao`() = runBlocking {
        val api = fake { r ->
            if (r.url.queryParameter("cursor") == "a:1") 200 to """{"shows":{"55":${show(option("kor", "por", id = 5), ""","id":"55","seasonCount":2""")}}}"""
            else 200 to """{"nextCursor":"a:1","shows":{"1":${show(option("por"), ""","id":"1"""")},"2":${show(option("eng", id = 9), ""","id":"2","seasonCount":1""")}}}"""
        }
        val listed = mutableMapOf<String, AudioEntry>()
        api.news(1_798_000_000_000, { true }) { listed += it }
        assertEquals(setOf("1", "5", "9"), listed.keys)
        assertEquals(2, asked.size)
        assertEquals("1798000000", asked.first().url.queryParameter("from"))
        assertEquals("1", AudioRules.netflixId(movie()))
        assertTrue(AudioRules.covers(listed.getValue("1"), movie()))
        assertTrue(AudioRules.covers(listed.getValue("9"), season(1)))
        assertFalse(AudioRules.covers(listed.getValue("5"), season(2))) // não se sabe de qual temporada é o áudio
        assertEquals("55", listed.getValue("5").showId)
        asked.clear()
        api.news(null, { false }) { }
        assertTrue(asked.isEmpty())
    }

    @Test fun `sem idiomas no Brasil vale a dublagem brasileira de outro pais`() = runBlocking {
        fun world(region: String) = """{"streamingOptions":{"br":[${option()}],"us":[${option("eng", "por-$region")}]}}"""
        val api = fake { r -> 200 to if (r.url.queryParameter("country") == "br") show(option()) else world("BRA") }
        val e = api.audio(movie())
        assertEquals(listOf("pt"), e.all.audio)
        assertEquals(2, asked.size)
        asked.clear()
        // Da próxima vez vai direto ao pedido com todos os países.
        val none = fake { 200 to world("PRT") }.audio(movie(), AudioEntry(now, searched = true, missing = Missing.NO_LANGUAGES))
        assertTrue(none.isEmpty && none.abroad)
        assertEquals(1, asked.size)
    }

    @Test fun `titulo sem resposta nao e pedido de novo`() {
        val old = movie()
        val release = movie().copy(addedAt = "2027-01-01")
        val unknown = AudioEntry(now, searched = true, missing = Missing.UNKNOWN)
        assertFalse(AudioRules.needs(old, unknown, now + 365 * day))
        assertFalse(AudioRules.needs(release, unknown, now + 20 * day)) // se aparecer, vem na lista de novidades
        assertTrue(AudioRules.wants(release, unknown))
        assertFalse(AudioRules.wants(old, unknown))
        // Lançamento que o serviço conhece, mas sem os idiomas: uma vez a cada duas semanas.
        val noLanguages = unknown.copy(missing = Missing.NO_LANGUAGES)
        assertFalse(AudioRules.needs(release, noLanguages, now + 13 * day))
        assertTrue(AudioRules.needs(release, noLanguages, now + 15 * day))
        assertFalse(AudioRules.needs(old, noLanguages, now + 15 * day))
        // A pessoa abriu o título.
        assertFalse(AudioRules.needs(old, unknown, now + 2 * day, asked = true))
        assertTrue(AudioRules.needs(old, unknown, now + 8 * day, asked = true))
    }

    @Test fun `quem acabou de chegar espera a lista de novidades`() {
        val today = java.time.Instant.ofEpochMilli(now).toString().take(10)
        assertFalse(AudioRules.needs(movie().copy(addedAt = today), null, now))
        assertTrue(AudioRules.needs(movie().copy(addedAt = today), null, now, asked = true))
        assertTrue(AudioRules.needs(movie().copy(addedAt = today), null, now + 4 * day))
        assertTrue(AudioRules.needs(season(2).copy(addedAt = today), null, now)) // não aparece nela
    }

    @Test fun `uso das chaves do site deles`() {
        val q = AudioRules.quota(
            mapOf("X-Quota-Used" to "212", "X-Quota-Granted" to "1000", "X-Quota-Reset" to "2027-01-01T00:00:00Z", "x-ratelimit-limit" to "20", "x-ratelimit-remaining" to "19"), now,
        )!!
        assertEquals(212L, q.used)
        assertEquals(788L, q.remaining)
        assertEquals(1_798_761_600_000L, q.resetAt)
        assertNull(AudioRules.quota(mapOf("x-quota-used" to "1", "x-quota-granted" to "1000", "x-quota-reset" to "?"), now)?.resetAt)
    }

    @Test fun `conexao que cai e tentada de novo`() = runBlocking {
        var calls = 0
        fun flaky(fails: Int) = StreamingApi("abc", {}, OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            if (++calls <= fails) throw java.io.IOException("reset")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("x").body(show(option("por")).toResponseBody()).build()
        }).build(), retryPauses = listOf(1, 1))
        assertEquals(listOf("pt"), flaky(2).audio(movie()).all.audio)
        calls = 0
        assertTrue(runCatching { flaky(9).audio(movie()) }.exceptionOrNull() is UnstableException)
        assertEquals(3, calls)
    }

    @Test fun `diz por que ficou sem audio`() = runBlocking {
        assertEquals(Missing.UNKNOWN, fake { 404 to "{}" }.audio(movie()).missing)
        assertEquals(Missing.NOT_ON_NETFLIX, fake { 200 to show(option("por", service = "prime")) }.audio(movie()).missing)
        assertEquals(Missing.NO_LANGUAGES, fake { 200 to show(option()) }.audio(movie()).missing)
        assertNull(fake { 200 to show(option("por")) }.audio(movie()).missing)
    }
}
