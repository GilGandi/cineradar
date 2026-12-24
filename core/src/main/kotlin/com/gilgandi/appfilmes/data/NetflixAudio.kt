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
import java.time.OffsetDateTime
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Idiomas de um título ou de uma temporada, em códigos de 2 letras. */
@Serializable
data class Languages(val audio: List<String> = emptyList(), val subtitles: List<String> = emptyList())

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
) {
    val isEmpty: Boolean get() = all.audio.isEmpty() && seasons.isEmpty()

    /** Os idiomas de [t]. Nulo = não se sabe (por exemplo, temporada que ela ainda não listou). */
    fun of(t: Title): Languages? =
        (if (t.kind == Kind.SEASON && seasons.isNotEmpty()) seasons[t.season] else all)?.takeIf { it.audio.isNotEmpty() }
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
     * O áudio de [t], pelo código do IMDb. Sem o código, ou se ele não levar à Netflix, procura pelo nome quando
     * [search] é verdadeiro e só aceita o que aponta para a mesma página da Netflix.
     */
    suspend fun audio(t: Title, search: Boolean = true): AudioEntry {
        val now = System.currentTimeMillis()
        var missing = Missing.UNKNOWN
        val imdb = t.imdbId?.takeIf { it.startsWith("tt") }
        if (imdb != null) {
            val entry = byId(imdb)
            if (entry != null && !entry.isEmpty) return entry
            missing = entry?.missing ?: missing
            if (!search) return AudioEntry(now, searched = true, missing = missing)
        }
        // Sem a página da Netflix (antes da estreia) não há como conferir o que a busca trouxer.
        if (t.offers.none { it.isNetflix }) return AudioEntry(now, searched = true, missing = missing)
        for (name in listOfNotNull(t.originalTitle, t.title).distinct()) {
            val found = (get(
                "shows/search/title", "country" to COUNTRY, "series_granularity" to "season",
                "title" to name, "show_type" to if (t.kind == Kind.MOVIE) "movie" else "series",
            ) as? JsonArray).orEmpty().mapNotNull { it.obj() }.firstOrNull { AudioRules.sameNetflixPage(it, t) }
            if (found != null) return AudioRules.parse(found, now).let { if (it.isEmpty) it.copy(searched = true) else it }
        }
        return AudioEntry(now, searched = true, missing = missing)
    }

    private suspend fun byId(id: String): AudioEntry? =
        get("shows/$id", "country" to COUNTRY, "series_granularity" to "season")?.obj()?.let { AudioRules.parse(it, System.currentTimeMillis()) }

    /**
     * Procura [titles] entre as novidades do último mês na Netflix do Brasil, pela página da Netflix. Cada página da
     * lista traz 25 novidades e gasta uma requisição. [canAsk] é conferido antes de cada uma. [since] = só o que chegou
     * depois disso.
     */
    suspend fun fromNews(titles: List<Title>, since: Long?, canAsk: () -> Boolean, onFound: (Title, AudioEntry) -> Unit) {
        val missing = titles.toMutableList()
        for (item in listOf("show", "season")) {
            var cursor: String? = null
            for (page in 1..NEWS_PAGES) {
                if (item == "season") missing.removeAll { it.kind == Kind.MOVIE }
                if (missing.isEmpty() || !canAsk()) return
                val query = listOfNotNull(
                    "country" to COUNTRY, "catalogs" to "netflix", "change_type" to "new", "item_type" to item,
                    "order_direction" to "desc", since?.let { "from" to (it / 1000).toString() }, cursor?.let { "cursor" to it },
                )
                val answer = get("changes", *query.toTypedArray())?.obj() ?: break
                for (show in answer.o("shows")?.values.orEmpty().mapNotNull { it.obj() }) {
                    val same = missing.filter { AudioRules.sameNetflixPage(show, it) }
                    if (same.isEmpty()) continue
                    // A lista não separa as temporadas: para séries, pede a ficha completa.
                    val id = show.s("id")
                    val entry = if (same.any { it.kind != Kind.MOVIE } && id != null) {
                        if (!canAsk()) return
                        byId(id)
                    } else AudioRules.parse(show, System.currentTimeMillis())
                    if (entry == null || entry.isEmpty) continue
                    same.forEach { onFound(it, entry) }
                    missing.removeAll(same)
                }
                cursor = answer.s("nextCursor")?.takeIf { it.isNotEmpty() } ?: break
            }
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

    private fun languagesOf(show: JsonObject, now: Long): AudioEntry = AudioEntry(
        at = now,
        all = languages(show),
        seasons = show.a("seasons").mapNotNull { it.obj() }.mapIndexed { i, s ->
            (s.s("title")?.let { Regex("\\d+").find(it) }?.value?.toIntOrNull() ?: (i + 1)) to languages(s)
        }.filter { it.second.audio.isNotEmpty() }.toMap(),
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

    internal fun sameNetflixPage(show: JsonObject, t: Title): Boolean {
        val id = t.offers.firstOrNull { it.isNetflix }?.let { netflixId(it.url) } ?: return false
        return netflix(show).any { netflixId(it.s("link")) == id }
    }

    /** Coloca o áudio nas ofertas da Netflix que vieram sem ele. O resto do app não precisa saber de onde veio. */
    fun apply(t: Title, entry: AudioEntry?): Title {
        val known = entry?.of(t) ?: return t
        if (t.offers.none { it.isNetflix && it.audio.isEmpty() }) return t
        return t.copy(offers = t.offers.map {
            if (it.isNetflix && it.audio.isEmpty()) it.copy(audio = known.audio, subtitles = known.subtitles) else it
        })
    }

    /** Em breve: temporada nova de uma série que a Netflix já tem dublada. */
    fun apply(u: Upcoming, entry: AudioEntry?): Upcoming =
        if (!u.dubbed && isNextSeason(u) && "pt" in entry?.all?.audio.orEmpty()) u.copy(dubbed = true) else u

    /** Antes da estreia só a série de uma temporada nova tem o que consultar. */
    fun isNextSeason(u: Upcoming): Boolean = u.where.any { it.isNetflix } && (u.title.season ?: 1) > 1

    /**
     * Vale gastar uma requisição com [t]? Dublagem achada não muda mais. Sem ela, confere de novo de vez em quando:
     * a cada semana no que chegou há pouco, porque a dublagem às vezes atrasa, e a cada mês no resto. Se a pessoa abriu
     * o título ([asked]) e ele está sem resposta, basta que a última tenha algumas horas.
     */
    fun needs(t: Title, entry: AudioEntry?, now: Long, asked: Boolean = false): Boolean {
        if (t.national || !t.offers.any { it.isNetflix }) return false
        if (t.offers.any { "pt" in it.audio }) return false // já se sabe que é dublado, por outra plataforma
        if (asked && entry?.isEmpty == true) return now - entry.at > OPENED
        return isStale(t, entry, now)
    }

    fun needs(u: Upcoming, entry: AudioEntry?, now: Long): Boolean =
        !u.portugueseAudio && isNextSeason(u) && u.title.imdbId != null && (entry == null || now - entry.at > MONTH)

    private fun isStale(t: Title, entry: AudioEntry?, now: Long): Boolean {
        if (entry == null) return true
        if (entry.isEmpty && (!entry.searched || entry.missing == null)) return true // de uma versão que procurava menos
        if ("pt" in entry.of(t)?.audio.orEmpty()) return false
        val wait = when {
            t.newsAt == null -> MONTH
            entry.of(t) == null && !entry.isEmpty -> 2 * DAY // temporada que o serviço ainda não listou
            else -> WEEK
        }
        return now - entry.at > wait
    }

    /** Procurar [t] na lista de novidades? Só as estreias que nem o código nem o nome acharam. */
    fun inNews(t: Title, entry: AudioEntry?): Boolean =
        entry != null && entry.isEmpty && !t.national && t.newsAt != null && t.offers.any { it.isNetflix } && t.offers.none { "pt" in it.audio }

    /** De quanto em quanto tempo a lista de novidades é consultada de novo. */
    const val NEWS_EVERY = 20 * 60 * 60 * 1000L

    /** A lista é relida desde alguns dias antes da última vez: o serviço pode demorar a completar os idiomas. */
    const val NEWS_OVERLAP = 3 * 24 * 60 * 60 * 1000L

    private const val OPENED = 6 * 60 * 60 * 1000L

    private const val DAY = 24 * 60 * 60 * 1000L
    private const val WEEK = 7 * DAY
    private const val MONTH = 30 * DAY

    /** Requisições que a atualização automática deixa para quando a pessoa abrir um título. */
    const val RESERVE = 100L
}
