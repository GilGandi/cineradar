package com.gilgandi.appfilmes.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Idiomas de um título ou de uma temporada, em códigos de 2 letras. */
@Serializable
data class Languages(val audio: List<String> = emptyList(), val subtitles: List<String> = emptyList()) {
    /**
     * Lista pela metade: tem legendas, mas nada em português. No Brasil a Netflix sempre tem ao menos a legenda, então
     * faltam idiomas, e não dá para dizer que o título não é dublado.
     */
    val partial: Boolean get() = subtitles.isNotEmpty() && "pt" !in audio && "pt" !in subtitles
}

/** Por que um título ficou sem áudio. */
@Serializable
enum class Missing { UNKNOWN, NOT_ON_NETFLIX, NO_LANGUAGES }

/** O que a Streaming Availability respondeu sobre um filme ou série na Netflix do Brasil. Vazio = ela não tem o título. */
@Serializable
data class AudioEntry(
    val at: Long,
    val all: Languages = Languages(),
    val seasons: Map<Int, Languages> = emptyMap(),
    /** Já foi procurado também pelo nome. As respostas da 1.8.1 e anteriores não foram. */
    val searched: Boolean = false,
    /** Só quando [isEmpty]. Nulo = resposta da 1.8.3 ou anterior. */
    val missing: Missing? = null,
    /** A Netflix dos outros países também já foi conferida. */
    val abroad: Boolean = false,
    /** Só no que veio da lista de novidades: código no serviço e quantas temporadas a série tem. */
    val showId: String? = null,
    val seasonCount: Int? = null,
    /** Nome no Brasil, só no que veio da página da Netflix. Vazio = a página não o mostrou. Nulo = não foi lido. */
    val title: String? = null,
    /** Leitura da página da Netflix que esperou a lista terminar de carregar: sem português nela, o título não tem mesmo. */
    val settled: Boolean = false,
) {
    val isEmpty: Boolean get() = all.audio.isEmpty() && seasons.isEmpty()

    /** Os idiomas de [t]. Nulo = não se sabe (por exemplo, temporada que ela ainda não listou). */
    fun of(t: Title): Languages? = listed(t)?.takeIf { it.audio.isNotEmpty() && (settled || !it.partial) }

    /** Não diz nada de útil sobre [t]: está vazia ou veio pela metade. */
    fun blank(t: Title): Boolean = isEmpty || !settled && listed(t)?.partial == true

    private fun listed(t: Title): Languages? = if (t.kind == Kind.SEASON && seasons.isNotEmpty()) seasons[t.season] else all
}

/** Uso do plano, como o próprio serviço informa em cada resposta. O app nunca conta por conta própria. */
@Serializable
data class Quota(val remaining: Long, val limit: Long? = null, val resetAt: Long? = null, val seenAt: Long) {
    val used: Long? get() = limit?.let { (it - remaining).coerceAtLeast(0) }
}

class InvalidKeyException : ApiException("O serviço recusou a chave. Confira se ela foi copiada inteira e, na RapidAPI, se o plano grátis foi assinado.")
class QuotaException : ApiException("As requisições do plano acabaram.")

/** Pedidos rápidos demais (HTTP 429 com requisições sobrando no plano). */
class TooFastException : ApiException("A Streaming Availability pediu para ir mais devagar. O app continua mais tarde.")

/** Falha passageira da internet ou do serviço: vale insistir. */
class UnstableException(message: String) : ApiException(message)

/** Cliente da Streaming Availability, com a chave da pessoa. */
class StreamingApi(
    private val key: String,
    private val onQuota: (Quota) -> Unit,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
    private val retryPauses: List<Long> = listOf(2_000, 10_000),
) {
    private val rapid = AudioRules.isRapidKey(key)

    /** Confere a chave com o pedido mais leve que existe. Também gasta uma requisição. */
    suspend fun check() {
        get("genres")
    }

    /**
     * O áudio de [t], pelo código do serviço ([showId], se a lista de novidades já o trouxe) ou do IMDb. Sem código, ou
     * se ele não levar à Netflix, procura pelo nome e só aceita o que aponta para a mesma página da Netflix.
     * [before] = a última resposta: evita repetir o que já não deu certo.
     */
    suspend fun audio(t: Title, before: AudioEntry? = null, showId: String? = null): AudioEntry {
        val now = System.currentTimeMillis()
        var missing = Missing.UNKNOWN
        var abroad = false
        val id = showId ?: t.imdbId?.takeIf { it.startsWith("tt") }
        if (id != null) {
            // Quem já ficou sem áudio no Brasil é pedido de uma vez com todos os países, que inclui o Brasil.
            val known = before?.missing == Missing.NOT_ON_NETFLIX || before?.missing == Missing.NO_LANGUAGES
            var entry = if (known) null else byId(id)
            if (known || entry?.missing != null) {
                entry = byIdAnywhere(id) ?: entry
                abroad = true
            }
            if (entry != null && !entry.isEmpty) return entry
            missing = entry?.missing ?: missing
        }
        // Sem a página da Netflix (antes da estreia) não há como conferir o que a busca trouxer.
        val search = before?.searched != true || id == null
        if (search && missing == Missing.UNKNOWN && t.offers.any { it.isNetflix }) {
            for (name in listOfNotNull(t.originalTitle, t.title).distinct()) {
                val found = (get(
                    "shows/search/title", "country" to COUNTRY, "series_granularity" to "season",
                    "title" to name, "show_type" to if (t.kind == Kind.MOVIE) "movie" else "series",
                ) as? JsonArray).orEmpty().mapNotNull { it.obj() }.firstOrNull { AudioRules.sameNetflixPage(it, t) } ?: continue
                val entry = AudioRules.parse(found, now)
                if (!entry.isEmpty) return entry
                missing = entry.missing ?: missing
                abroad = true
                found.s("id")?.let { byIdAnywhere(it) }?.takeIf { !it.isEmpty }?.let { return it }
                break
            }
        }
        return AudioEntry(now, searched = true, missing = missing, abroad = abroad)
    }

    private suspend fun byId(id: String): AudioEntry? =
        get("shows/$id", "country" to COUNTRY, "series_granularity" to "season")?.obj()?.let { AudioRules.parse(it, System.currentTimeMillis()) }

    /** Todos os países custam a mesma requisição. */
    private suspend fun byIdAnywhere(id: String): AudioEntry? =
        get("shows/$id", "series_granularity" to "season")?.obj()?.let { AudioRules.parseAnywhere(it, System.currentTimeMillis()) }

    /**
     * O que chegou à Netflix do Brasil desde [since] (nulo = no último mês), com o áudio: 25 títulos por requisição.
     * [onPage] recebe, a cada página, o número da página da Netflix de cada título e o que se sabe dele. [canAsk] é
     * conferido antes de cada requisição.
     */
    suspend fun news(since: Long?, canAsk: () -> Boolean, onPage: (Map<String, AudioEntry>) -> Unit) {
        var cursor: String? = null
        repeat(NEWS_PAGES) {
            if (!canAsk()) return
            val query = listOfNotNull(
                "country" to COUNTRY, "catalogs" to "netflix", "change_type" to "new", "item_type" to "show",
                "order_direction" to "desc", since?.let { "from" to (it / 1000).toString() }, cursor?.let { "cursor" to it },
            )
            val answer = get("changes", *query.toTypedArray())?.obj() ?: return
            val now = System.currentTimeMillis()
            onPage(answer.o("shows")?.values.orEmpty().mapNotNull { it.obj() }.flatMap { AudioRules.listed(it, now) }.toMap())
            cursor = answer.s("nextCursor")?.takeIf { it.isNotEmpty() } ?: return
        }
    }

    /** Se o serviço pedir para ir mais devagar ou a conexão falhar, espera e insiste um pouco. */
    private suspend fun get(path: String, vararg query: Pair<String, String>): JsonElement? {
        for (pause in retryPauses) {
            try {
                return getOnce(path, *query)
            } catch (e: TooFastException) {
                delay(pause)
            } catch (e: UnstableException) {
                delay(pause)
            }
        }
        return getOnce(path, *query)
    }

    /** Nulo = o serviço não conhece o título (HTTP 404). */
    private suspend fun getOnce(path: String, vararg query: Pair<String, String>): JsonElement? = withContext(Dispatchers.IO) {
        val url = ((if (rapid) RAPID else DIRECT) + path).toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        val req = Request.Builder().url(url).header("Accept", "application/json")
            .header(if (rapid) "X-RapidAPI-Key" else "X-API-Key", key).build()
        try {
            client.newCall(req).execute().use { resp ->
                val quota = AudioRules.quota(resp.headers.toMap(), System.currentTimeMillis())
                quota?.let(onQuota)
                when {
                    resp.code == 404 -> null
                    resp.code == 401 || resp.code == 403 -> throw InvalidKeyException()
                    resp.code == 429 -> throw if (quota != null && quota.remaining > 0) TooFastException() else QuotaException()
                    resp.code >= 500 -> throw UnstableException("A Streaming Availability está instável (HTTP ${resp.code}). O app continua mais tarde.")
                    !resp.isSuccessful -> throw ApiException("A Streaming Availability respondeu HTTP ${resp.code}. Tente de novo mais tarde.")
                    else -> Json.parseToJsonElement(resp.body?.string().orEmpty())
                }
            }
        } catch (e: java.io.IOException) {
            throw UnstableException("A conexão com a Streaming Availability falhou. O app continua de onde parou quando for aberto de novo.")
        } catch (e: kotlinx.serialization.SerializationException) {
            throw ApiException("Resposta inesperada da Streaming Availability.")
        }
    }

    companion object {
        const val SITE = "https://developers.movieofthenight.com/"
        private const val DIRECT = "https://api.movieofthenight.com/v4/"
        private const val RAPID = "https://streaming-availability.p.rapidapi.com/"
        private const val COUNTRY = "br"

        /** Limite de páginas de novidades por busca, para não gastar o plano se a lista crescer. */
        private const val NEWS_PAGES = 10
    }
}

/** Regras do áudio da Netflix, sem rede nem Android. */
object AudioRules {
    /** A mesma API é vendida em dois lugares, com endereços diferentes. As chaves da RapidAPI têm este formato. */
    fun isRapidKey(key: String): Boolean = key.length == 50 && "msh" in key && "jsn" in key

    private val NAME = Regex("x-ratelimit-(.+-)?(limit|remaining|reset)")

    /**
     * Lê os cabeçalhos de uso. O site deles manda "x-quota-used", "x-quota-granted" e "x-quota-reset" (uma data).
     * A RapidAPI manda "x-ratelimit-api-request-remaining" (o do plano) ou, sem ele, os de mesmo formato.
     * Nulo = a resposta não trouxe o uso.
     */
    fun quota(headers: Map<String, String>, now: Long): Quota? {
        val own = headers.mapKeys { it.key.lowercase() }
        val granted = own["x-quota-granted"]?.trim()?.toLongOrNull()
        val used = own["x-quota-used"]?.trim()?.toLongOrNull()
        if (granted != null && used != null) return Quota(
            remaining = (granted - used).coerceAtLeast(0),
            limit = granted,
            resetAt = own["x-quota-reset"]?.let { runCatching { OffsetDateTime.parse(it.trim()).toInstant().toEpochMilli() }.getOrNull() },
            seenAt = now,
        )
        val groups = headers.entries.mapNotNull { (k, v) ->
            val m = NAME.matchEntire(k.lowercase()) ?: return@mapNotNull null
            Triple(m.groupValues[1], m.groupValues[2], v.trim().toLongOrNull() ?: return@mapNotNull null)
        }.groupBy({ it.first }, { it.second to it.third }).mapValues { it.value.toMap() }.filterValues { "remaining" in it }
        // "20 por segundo" também vem em cabeçalhos assim, e não é o uso do plano.
        val plans = groups.filterValues { g -> (g["limit"] ?: PLAN_MIN) >= PLAN_MIN }
        val best = PREFERRED.firstNotNullOfOrNull { plans[it] } ?: plans.values.singleOrNull() ?: return null
        return Quota(
            remaining = best.getValue("remaining"),
            limit = best["limit"],
            // Segundos até renovar ou, em alguns serviços, a data em segundos.
            resetAt = best["reset"]?.takeIf { it > 0 }?.let { if (it > 1_000_000_000) it * 1000 else now + it * 1000 },
            seenAt = now,
        )
    }

    /** O menor plano tem 1.000 por mês: um limite muito menor é de velocidade. */
    const val PLAN_MIN = 500L

    private val PREFERRED = listOf("api-request-", "api-requests-", "requests-", "")

    fun parse(show: JsonObject, now: Long): AudioEntry = languagesOf(show, now).let {
        if (it.isEmpty) it.copy(missing = if (netflix(show).isEmpty()) Missing.NOT_ON_NETFLIX else Missing.NO_LANGUAGES) else it
    }

    /** O Brasil e, se ele não tiver os idiomas, a dublagem brasileira na Netflix de qualquer outro país. */
    fun parseAnywhere(show: JsonObject, now: Long): AudioEntry {
        val here = parse(show, now)
        if (!here.isEmpty) return here
        fun dubbed(item: JsonObject) = item.o("streamingOptions")?.values.orEmpty().filterIsInstance<JsonArray>().flatten().mapNotNull { it.obj() }
            .filter { it.o("service").s("id") == "netflix" }
            .any { o -> o.a("audios").any { it.obj().s("language") == "por" && it.obj().s("region") == "BRA" } }
        val pt = Languages(listOf("pt"))
        val seasons = seasonsOf(show).filter { dubbed(it.second) }.associate { it.first to pt }
        return if (dubbed(show) || seasons.isNotEmpty()) AudioEntry(now, pt, seasons, abroad = true) else here
    }

    /** Um título da lista de novidades, pelo número da página dele na Netflix. */
    internal fun listed(show: JsonObject, now: Long): List<Pair<String, AudioEntry>> {
        val entry = parse(show, now).copy(showId = show.s("id"), seasonCount = show.i("seasonCount"))
        return netflix(show).mapNotNull { netflixId(it.s("link")) }.distinct().map { it to entry }
    }

    /** A lista não separa as temporadas: para uma temporada, só vale se a série tiver uma. */
    fun covers(listed: AudioEntry, t: Title): Boolean = !listed.isEmpty && (t.kind != Kind.SEASON || listed.seasonCount == 1)

    private fun seasonsOf(show: JsonObject): List<Pair<Int, JsonObject>> = show.a("seasons").mapNotNull { it.obj() }
        .mapIndexed { i, s -> (s.s("title")?.let { Regex("\\d+").find(it) }?.value?.toIntOrNull() ?: (i + 1)) to s }

    private fun languagesOf(show: JsonObject, now: Long): AudioEntry = AudioEntry(
        at = now,
        all = languages(show),
        seasons = seasonsOf(show).map { (n, s) -> n to languages(s) }.filter { it.second.audio.isNotEmpty() }.toMap(),
    )

    private fun netflix(item: JsonObject): List<JsonObject> =
        item.o("streamingOptions").a("br").mapNotNull { it.obj() }.filter { it.o("service").s("id") == "netflix" }

    private fun languages(item: JsonObject): Languages {
        val options = netflix(item)
        return Languages(
            audio = options.flatMap { it.a("audios") }.mapNotNull { code(it.obj()) }.distinct(),
            subtitles = options.flatMap { it.a("subtitles") }.mapNotNull { code(it.obj().o("locale")) }.distinct(),
        )
    }

    /** "por" vira "pt". Português de Portugal não conta como dublagem brasileira. */
    private fun code(locale: JsonObject?): String? {
        val language = locale.s("language")?.lowercase() ?: return null
        if (language == "por" && locale.s("region") == "PRT") return null
        return if (language.length == 2) language else CODES[language] ?: language
    }

    private val CODES: Map<String, String> = Locale.getISOLanguages()
        .associateBy { runCatching { Locale(it).isO3Language }.getOrDefault(it) } + mapOf("chi" to "zh", "cmn" to "zh", "fre" to "fr", "ger" to "de")

    private fun netflixId(url: String?): String? = url?.let { Regex("netflix\\.com/(?:[a-z-]+/)?title/(\\d+)").find(it) }?.groupValues?.get(1)

    /** Número da página de [t] na Netflix. */
    fun netflixId(t: Title): String? = t.offers.firstOrNull { it.isNetflix }?.let { netflixId(it.url) }

    internal fun sameNetflixPage(show: JsonObject, t: Title): Boolean {
        val id = netflixId(t) ?: return false
        return netflix(show).any { netflixId(it.s("link")) == id }
    }

    /**
     * Em que acreditar sobre [t]: na página dele na Netflix ([site]), na resposta dele no serviço ([own]) ou na lista de
     * novidades ([news]). Vale a mais nova, mas uma lista pela metade não esconde uma inteira, e o português que a página
     * de um filme mostra vale mais que o serviço.
     */
    fun best(t: Title, site: AudioEntry?, own: AudioEntry?, news: AudioEntry?): AudioEntry? {
        if (site != null && !site.blank(t) &&
            (own == null || own.blank(t) || site.at > own.at || t.kind == Kind.MOVIE && "pt" in site.all.audio)
        ) return site
        val listed = news?.takeIf { covers(it, t) } ?: return own
        return when {
            own == null || own.isEmpty -> listed
            own.blank(t) != listed.blank(t) -> if (own.blank(t)) listed else own
            else -> if (listed.at > own.at) listed else own
        }
    }

    /** Coloca o áudio nas ofertas da Netflix que vieram sem ele. O resto do app não precisa saber de onde veio. */
    fun apply(t: Title, entry: AudioEntry?): Title {
        val known = entry?.of(t) ?: return t
        if (t.offers.none { it.isNetflix && it.audio.isEmpty() }) return t
        return t.copy(offers = t.offers.map {
            if (it.isNetflix && it.audio.isEmpty()) it.copy(audio = known.audio, subtitles = known.subtitles) else it
        })
    }

    /** Põe o nome que a Netflix usa no Brasil ([page] = a leitura da página dela) no título que o JustWatch não traduziu. */
    fun named(t: Title, page: AudioEntry?): Title =
        if (t.worldTitle == null || page?.title.isNullOrBlank()) t else t.copy(title = page!!.title!!, worldTitle = null)

    /** Sem resposta do serviço, vale a página da Dublagem Wiki ([page]). */
    fun applyWiki(t: Title, page: String?): Title {
        if (page == null || t.national || t.offers.none { it.isNetflix && it.audio.isEmpty() }) return t
        return t.copy(wikiPage = page, offers = t.offers.map { if (it.isNetflix && it.audio.isEmpty()) it.copy(audio = listOf("pt")) else it })
    }

    /** Em breve: temporada nova de uma série que a Netflix já tem dublada. */
    fun apply(u: Upcoming, entry: AudioEntry?): Upcoming =
        if (!u.dubbed && isNextSeason(u) && "pt" in entry?.all?.audio.orEmpty()) u.copy(dubbed = true) else u

    /** Antes da estreia só a série de uma temporada nova tem o que consultar. */
    fun isNextSeason(u: Upcoming): Boolean = u.where.any { it.isNetflix } && (u.title.season ?: 1) > 1

    /**
     * Vale gastar uma requisição só com [t]? Só se ele nunca foi pedido ou, se for lançamento, se a resposta ainda pode
     * mudar ([mayChange]). Fora dos lançamentos ninguém é pedido duas vezes, a não ser que a pessoa abra o título
     * ([asked]) e ele esteja sem resposta há uma semana.
     */
    fun needs(t: Title, entry: AudioEntry?, now: Long, asked: Boolean = false): Boolean {
        if (t.national || !t.offers.any { it.isNetflix }) return false
        if (t.offers.any { "pt" in it.audio }) return false // já se sabe que é dublado, pela wiki ou por outra plataforma
        if (entry == null) return asked || !awaitsNews(t, now)
        if (asked && entry.isEmpty) return now - entry.at > WEEK
        return t.newsAt != null && mayChange(t, entry, now)
    }

    /** Antes da estreia, uma vez por série. */
    fun needs(u: Upcoming, entry: AudioEntry?): Boolean = !u.portugueseAudio && isNextSeason(u) && u.title.imdbId != null && entry == null

    /**
     * Quem acabou de chegar aparece na lista de novidades em um ou dois dias, junto com outros 24 na mesma requisição.
     * Temporada nova de série antiga não aparece nela.
     */
    private fun awaitsNews(t: Title, now: Long): Boolean {
        if (t.kind == Kind.SEASON && (t.season ?: 1) > 1) return false
        val arrived = t.reachedStreamingAt ?: t.addedAt ?: return false
        return arrived >= Instant.ofEpochMilli(now - NEWS_DELAY).atZone(ZoneOffset.UTC).toLocalDate().toString()
    }

    private fun mayChange(t: Title, entry: AudioEntry, now: Long): Boolean {
        if ("pt" in entry.of(t)?.audio.orEmpty()) return false
        val wait = when {
            entry.missing == Missing.UNKNOWN -> return false // se ele aparecer, vem na lista de novidades
            entry.of(t) == null && !entry.isEmpty -> WEEK // temporada que o serviço ainda não listou
            else -> 2 * WEEK // a dublagem às vezes chega depois
        }
        return now - entry.at > wait
    }

    /** Falta saber algo do lançamento [t] que a lista de novidades poderia dizer? */
    fun wants(t: Title, entry: AudioEntry?): Boolean =
        t.newsAt != null && t.onNetflix && !t.national && t.offers.none { "pt" in it.audio } && (entry == null || entry.isEmpty)

    /** De quanto em quanto tempo a lista de novidades é consultada de novo. */
    const val NEWS_EVERY = 20 * 60 * 60 * 1000L

    /** A lista é relida desde alguns dias antes da última vez: o serviço pode demorar a completar os idiomas. */
    const val NEWS_OVERLAP = 2 * 24 * 60 * 60 * 1000L

    private const val DAY = 24 * 60 * 60 * 1000L
    private const val WEEK = 7 * DAY
    private const val NEWS_DELAY = 2 * DAY

    /** Requisições que a atualização automática deixa para quando a pessoa abrir um título. */
    const val RESERVE = 100L
}
