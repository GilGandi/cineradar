package com.gilgandi.appfilmes.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.random.Random

open class ApiException(message: String) : Exception(message)

/** O JustWatch recusou por excesso de pedidos ou está fora do ar por um momento. */
private class BusyException(code: Int) : ApiException("JustWatch respondeu HTTP $code. Tente de novo mais tarde.")

/** Erro devolvido pelo GraphQL (ex.: campo que o JustWatch mudou). */
class GraphQlException(message: String) : Exception(message)

// ---------- helpers para ler JSON sem modelo rígido ----------
internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject
internal fun JsonObject?.o(k: String): JsonObject? = this?.get(k) as? JsonObject
internal fun JsonObject?.a(k: String): List<JsonElement> = (this?.get(k) as? JsonArray).orEmpty()
internal fun JsonObject?.s(k: String): String? = (this?.get(k) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.takeIf { it.isNotBlank() }
internal fun JsonObject?.i(k: String): Int? = (this?.get(k) as? JsonPrimitive)?.let { it.intOrNull ?: it.doubleOrNull?.toInt() } // às vezes vem "2301886.0"
internal fun JsonObject?.d(k: String): Double? = (this?.get(k) as? JsonPrimitive)?.doubleOrNull
internal fun JsonObject?.b(k: String): Boolean? = (this?.get(k) as? JsonPrimitive)?.booleanOrNull

/**
 * Cliente da API GraphQL que o próprio site justwatch.com usa.
 * Não é oficial: se o JustWatch mudar algum campo, o app tenta de novo com uma consulta mínima.
 */
class JustWatchApi(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
    /** Por quanto tempo (ms), somando tudo, insistir em pedidos recusados. No app é zero: a pessoa decide se tenta de novo. */
    patience: Long = 0,
    private val firstWait: Long = 5_000,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val giveUpAt = System.currentTimeMillis() + patience

    // ---------------- Lançamentos ----------------

    data class NewPage(val titles: List<Title>, val endCursor: String?, val hasNext: Boolean)

    /** Títulos que entraram no Brasil no dia [date] (yyyy-MM-dd) com ofertas dos tipos [types]. */
    suspend fun newTitles(date: String, types: Set<String>, after: String?, priceDrops: Boolean = false): NewPage = withFallback { rich ->
        val vars = buildJsonObject {
            put("country", COUNTRY)
            put("language", LANGUAGE)
            put("date", date)
            put("first", 100)
            put("pageType", "NEW")
            put("priceDrops", priceDrops)
            put("platform", "WEB")
            if (after != null) put("after", after)
            put("filter", buildJsonObject {
                put("monetizationTypes", JsonArray(types.map { JsonPrimitive(it) }))
            })
        }
        val data = post("GetNewTitles", newTitlesQuery(rich), vars)
        val nt = data.o("newTitles")
        val titles = nt.a("edges").mapNotNull { e ->
            val edge = e.obj() ?: return@mapNotNull null
            val node = edge.o("node") ?: return@mapNotNull null
            val newOffer = edge.o("newOffer")
            // Sem a oferta não dá para saber se é temporada nova ou só episódio.
            if (newOffer == null && node.s("objectType") == "SHOW_SEASON") return@mapNotNull null
            val offers = listOfNotNull(newOffer?.let { parseOffer(it) }) + node.a("offers").mapNotNull { it.obj()?.let(::parseOffer) }
            parseTitle(node, cheapest(offers), addedAt = null)
                ?.let { ReleaseFeed.fromFeed(it, offers, newOffer.i("newElementCount"), newOffer.i("elementCount"), date) }
        }
        val pi = nt.o("pageInfo")
        NewPage(titles, pi.s("endCursor"), pi.b("hasNextPage") == true)
    }

    /** Estreias com dia marcado. Datas vagas ("2027", "verão") e de sites que não exibem nada ficam de fora. */
    suspend fun upcoming(today: String): List<Upcoming> {
        val out = mutableListOf<Upcoming>()
        var after: String? = null
        for (n in 0 until 10) {
            val vars = buildJsonObject {
                put("country", COUNTRY)
                put("language", LANGUAGE)
                put("date", today)
                if (after != null) put("after", after)
            }
            val page = post("GetUpcomingTitles", upcomingQuery(), vars).o("newTitles")
            page.a("edges").forEach { e -> e.obj().o("node")?.let { parseUpcoming(it, today) }?.let(out::add) }
            after = page.o("pageInfo").s("endCursor")
            if (page.o("pageInfo").b("hasNextPage") != true || after == null) break
        }
        return out.distinctBy { it.title.jwId }.sortedBy { it.day }
    }

    internal fun parseUpcoming(node: JsonObject, today: String): Upcoming? {
        val releases = node.o("content").a("upcomingReleases").mapNotNull { r ->
            val o = r.obj() ?: return@mapNotNull null
            val day = o.s("releaseDate")?.take(10)?.takeIf { it >= today } ?: return@mapNotNull null
            if (o.s("label") !in EXACT_DAY) return@mapNotNull null
            val pkg = o.o("package") ?: return@mapNotNull null
            val types = pkg.a("monetizationTypes").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            val home = types.firstOrNull { it in ALL_TYPES }
            when {
                home != null -> day to parsePackage(pkg)?.copy(monetization = home)
                "CINEMA" in types || pkg.s("shortName") in CINEMA_SITES -> day to null
                else -> null
            }
        }
        val day = releases.minOfOrNull { it.first } ?: return null
        val title = parseTitle(node, emptyList(), addedAt = null) ?: return null
        val dubbed = (node.a("audio") + node.o("show").a("audio")).any { "pt" in langs(it.obj() ?: return@any false, "audioLanguages") }
        val where = releases.filter { it.first == day }.mapNotNull { it.second }.distinctBy { it.packageId }
        return Upcoming(if (where.any { it.isNetflix }) title.worldNamed() else title, day, where, dubbed)
    }

    /** Dados atuais de vários títulos de uma vez (usado pelo coletor). */
    suspend fun titles(ids: List<String>): List<Title> = withFallback { rich ->
        val vars = buildJsonObject {
            put("country", COUNTRY)
            put("language", LANGUAGE)
        }
        val data = post("GetTitles", titlesQuery(ids, rich), vars)
        ids.indices.mapNotNull { i ->
            val node = data.o("t$i") ?: return@mapNotNull null
            parseTitle(node, cheapest(node.a("offers").mapNotNull { it.obj()?.let(::parseOffer) }), addedAt = null)
        }
    }

    // ---------------- Assinaturas ----------------

    /** Plano mensal mais barato sem anúncios, em reais, de cada plataforma que informa o preço. */
    suspend fun plans(): List<Plan> {
        val vars = buildJsonObject {
            put("country", COUNTRY)
            put("language", LANGUAGE)
        }
        return post("GetPlans", PLANS_QUERY, vars).a("packages").mapNotNull { p ->
            val pkg = p.obj() ?: return@mapNotNull null
            val name = pkg.s("clearName")?.takeUnless(::hasAds) ?: return@mapNotNull null
            val price = pkg.a("planOffers").mapNotNull { it.obj() }
                .filterNot { ADS_PLAN.containsMatchIn(it.s("title").orEmpty()) }
                .filter { it.b("isTrial") != true && it.s("currency") == "BRL" && it.i("durationDays") in 28..31 }
                .mapNotNull { planPrice(it.s("retailPrice")) }.minOrNull() ?: return@mapNotNull null
            Plan(pkg.s("shortName") ?: return@mapNotNull null, name, price)
        }
    }

    /** Lê "1.019,90 R$": o campo numérico às vezes vem com um centavo a menos. */
    private fun planPrice(text: String?): Double? =
        text?.filter { it.isDigit() || it == ',' }?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it > 0 }

    // ---------------- Busca ----------------

    data class SearchPage(val titles: List<Title>, val hasMore: Boolean)

    /**
     * Busca com filtros feitos no servidor do JustWatch. [objectTypes] vazio = filmes e séries.
     * [sortBy]: POPULAR ou IMDB_SCORE.
     */
    suspend fun search(
        query: String?,
        objectTypes: List<String>,
        genres: List<String>,
        excludeGenres: List<String>,
        yearMin: Int?,
        yearMax: Int?,
        imdbMin: Double?,
        sortBy: String,
        offset: Int,
        pageSize: Int = 40,
    ): SearchPage = withFallback { rich ->
        val vars = buildJsonObject {
            put("country", COUNTRY)
            put("language", LANGUAGE)
            put("first", pageSize)
            put("offset", offset)
            if (rich) put("sortBy", sortBy)
            put("filter", buildJsonObject {
                if (!query.isNullOrBlank()) put("searchQuery", query.trim())
                put("objectTypes", JsonArray(objectTypes.map { JsonPrimitive(it) }))
                put("genres", JsonArray(genres.map { JsonPrimitive(it) }))
                put("excludeGenres", JsonArray(excludeGenres.map { JsonPrimitive(it) }))
                put("includeTitlesWithoutUrl", true)
                put("releaseYear", buildJsonObject {
                    yearMin?.let { put("min", it) }
                    yearMax?.let { put("max", it) }
                })
                if (imdbMin != null) put("imdbScore", buildJsonObject { put("min", imdbMin) })
            })
        }
        val data = post("GetSearchTitles", searchQuery(rich), vars)
        val edges = data.o("popularTitles").a("edges")
        val titles = edges.mapNotNull { e ->
            val node = e.obj().o("node") ?: return@mapNotNull null
            parseTitle(node, cheapest(node.a("offers").mapNotNull { it.obj()?.let(::parseOffer) }), addedAt = null)
        }
        SearchPage(titles, edges.size >= pageSize)
    }

    // ---------------- Espaço infantil e gêneros ----------------

    /** Os desenhos infantis mais populares no Brasil. [objectType]: MOVIE ou SHOW. */
    suspend fun kids(objectType: String): List<Title> = popular(objectType, "ani", KIDS_CERTIFICATIONS).filter { it.forKids }

    /** Os 100 mais populares de um gênero que dá para ver em casa, com a imagem larga. */
    suspend fun popular(objectType: String, genre: String, certifications: List<String> = emptyList()): List<Title> = withFallback { rich ->
        val vars = buildJsonObject {
            put("country", COUNTRY)
            put("language", LANGUAGE)
            put("first", 100)
            put("offset", 0)
            if (rich) put("sortBy", "POPULAR")
            put("filter", buildJsonObject {
                put("objectTypes", JsonArray(listOf(JsonPrimitive(objectType))))
                put("genres", JsonArray(listOf(JsonPrimitive(genre))))
                if (certifications.isNotEmpty()) put("ageCertifications", JsonArray(certifications.map { JsonPrimitive(it) }))
            })
        }
        post("GetSearchTitles", searchQuery(rich, BACKDROP), vars).o("popularTitles").a("edges").mapNotNull { e ->
            val node = e.obj().o("node") ?: return@mapNotNull null
            parseTitle(node, cheapest(node.a("offers").mapNotNull { it.obj()?.let(::parseOffer) }), addedAt = null)
        }.filter { it.available }
    }

    // ---------------- Populares ----------------

    /**
     * Os [CHART_SIZE] mais populares no Brasil, pela ordem do JustWatch.
     * [objectType]: MOVIE ou SHOW, que têm rankings separados. [span]: DAILY, WEEKLY ou MONTHLY.
     */
    suspend fun chart(objectType: String, span: String): Chart = withFallback { rich ->
        val vars = buildJsonObject {
            put("country", COUNTRY)
            put("language", LANGUAGE)
            put("first", CHART_SIZE)
            put("filter", buildJsonObject {
                put("objectType", objectType)
                put("category", span + "_POPULARITY_SAME_CONTENT_TYPE")
            })
        }
        parseChart(post("GetStreamingCharts", chartQuery(rich), vars))
    }

    internal fun parseChart(data: JsonObject): Chart {
        val edges = data.o("streamingCharts").a("edges").mapNotNull { it.obj() }
        val entries = edges.mapNotNull { e ->
            val info = e.o("streamingChartInfo")
            val rank = info.i("rank") ?: return@mapNotNull null
            val node = e.o("node") ?: return@mapNotNull null
            val title = parseTitle(node, cheapest(node.a("offers").mapNotNull { it.obj()?.let(::parseOffer) }), addedAt = null)
                ?: return@mapNotNull null
            val change = info.i("trendDifference") ?: 0
            // Quem vem de muito longe "subiu 4.616 posições": o que interessa é que entrou agora.
            val new = info.s("trend") == "NEW" || rank + change > CHART_SIZE
            ChartEntry(title, rank, if (new) 0 else change, new)
        }
        val updated = edges.firstOrNull().o("streamingChartInfo").s("updatedAt")
        return Chart(entries, updated?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() })
    }

    // ---------------- Parecidos ----------------

    /** Recomendações do próprio JustWatch para o título (não é só pelo gênero). */
    suspend fun similar(jwId: String): List<Title> = withFallback { rich ->
        val vars = buildJsonObject {
            put("nodeId", jwId)
            put("country", COUNTRY)
            put("language", LANGUAGE)
        }
        val data = post("GetSimilarTitles", similarQuery(rich), vars)
        data.o("node").o("similarTitlesV2").a("edges").mapNotNull { e ->
            val node = e.obj().o("node") ?: return@mapNotNull null
            parseTitle(node, cheapest(node.a("offers").mapNotNull { it.obj()?.let(::parseOffer) }), addedAt = null)
        }
    }

    // ---------------- Detalhes ----------------

    data class Credit(val name: String, val role: String?, val character: String?)

    data class Details(
        val title: Title,
        val backdropUrl: String?,
        val runtime: Int?,
        val ageCertification: String?,
        val credits: List<Credit>,
        val trailerUrl: String?,
        val seasons: List<SeasonInfo>,
        val fullPath: String?,
    ) {
        val justWatchUrl: String? get() = fullPath?.let { "https://www.justwatch.com$it" }
        val directors: List<String> get() = credits.filter { it.role == "DIRECTOR" }.map { it.name }
        val cast: List<Credit> get() = credits.filter { it.role == "ACTOR" }
    }

    data class SeasonInfo(val number: Int, val date: String?, val episodes: Int?)

    suspend fun details(jwId: String): Details = withFallback { rich ->
        val vars = buildJsonObject {
            put("nodeId", jwId)
            put("country", COUNTRY)
            put("language", LANGUAGE)
        }
        val data = post("GetTitleNode", detailsQuery(rich), vars)
        val node = data.o("node") ?: throw ApiException("Título não encontrado.")
        val title = parseTitle(node, cheapest(node.a("offers").mapNotNull { it.obj()?.let(::parseOffer) }), addedAt = null)
            ?: throw ApiException("Título não encontrado.")
        val content = node.o("content")
        val clips = content.a("clips").mapNotNull { it.obj() }
        val yt = clips.firstOrNull { it.s("provider")?.uppercase() == "YOUTUBE" && it.s("externalId") != null }
        Details(
            title = title,
            backdropUrl = content.a("backdrops").firstOrNull()?.obj().s("backdropUrl")?.let(::image),
            runtime = title.runtime,
            ageCertification = content.s("ageCertification"),
            credits = content.a("credits").mapNotNull { c ->
                val o = c.obj() ?: return@mapNotNull null
                Credit(o.s("name") ?: return@mapNotNull null, o.s("role"), o.s("characterName"))
            },
            trailerUrl = yt?.let { "https://www.youtube.com/watch?v=${it.s("externalId")}" },
            seasons = node.a("seasons").mapNotNull { s ->
                val c = s.obj().o("content") ?: return@mapNotNull null
                SeasonInfo(c.i("seasonNumber") ?: return@mapNotNull null, c.s("originalReleaseDate"), s.obj().i("totalEpisodeCount")?.takeIf { it > 0 })
            }.sortedBy { it.number },
            fullPath = content.s("fullPath"),
        )
    }

    // ---------------- Parse ----------------

    private fun image(path: String): String {
        val p = path.replace("{profile}", "s332").replace("{format}", "jpg")
        return if (p.startsWith("http")) p else IMAGES + p
    }

    private fun langs(o: JsonObject, k: String): List<String> =
        o.a(k).mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.take(2)?.lowercase() }.distinct()

    /** SD, HD e 4K vêm como ofertas separadas: fica uma por plataforma e tipo, com o menor preço. */
    private fun cheapest(offers: List<Offer>): List<Offer> = offers.groupBy { it.packageId + it.monetization }.values.map { same ->
        same.filter { it.price != null }.minByOrNull { it.price!! } ?: same.first()
    }

    private fun parsePackage(pkg: JsonObject): Offer? {
        val id = pkg.s("shortName") ?: pkg.s("clearName") ?: return null
        return Offer(
            packageId = id,
            name = pkg.s("clearName") ?: id,
            icon = pkg.s("icon")?.let { IMAGES + it.replace("{profile}", "s100").replace("{format}", "png") },
        )
    }

    private fun parseOffer(o: JsonObject): Offer? {
        val base = parsePackage(o.o("package") ?: return null) ?: return null
        return base.copy(
            url = o.s("standardWebURL"),
            monetization = o.s("monetizationType"),
            audio = langs(o, "audioLanguages"),
            subtitles = langs(o, "subtitleLanguages"),
            dateCreated = o.s("dateCreated"),
            price = o.d("retailPriceValue")?.takeIf { it > 0 },
            oldPrice = o.d("lastChangeRetailPriceValue")?.takeIf { it > 0 },
        )
    }

    private fun parseGenres(content: JsonObject?): Pair<List<String>, List<String>> {
        val list = content.a("genres").mapNotNull { it.obj() }
        val codes = list.mapNotNull { it.s("shortName") }
        // Os nomes são os do app: em "pt-BR" o JustWatch manda a tradução vazia.
        val names = codes.map { GENRES[it] ?: it }
        return codes to names
    }

    private fun isEpisodeName(s: String) = Regex("^(episode|epis[oó]dio)\\s*\\d+$", RegexOption.IGNORE_CASE).matches(s.trim())

    /** Às vezes o título em "pt" é só o original em japonês ou outro alfabeto. */
    private fun isLatin(s: String) = s.all { !it.isLetter() || Character.UnicodeScript.of(it.code) == Character.UnicodeScript.LATIN }

    /** Quando falta a sinopse brasileira, o JustWatch manda a inglesa no lugar. */
    private fun untranslated(node: JsonObject?): Boolean {
        val br = node.o("content").s("shortDescription")
        return br == null || br == node.o("english").s("shortDescription")
    }

    /** Sinopse em português do Brasil ou, na falta dela, a de Portugal. */
    private fun overview(node: JsonObject?): String? =
        node.o("portugal").s("shortDescription")?.takeIf { untranslated(node) } ?: node.o("content").s("shortDescription")

    /**
     * Título no Brasil. O inglês pode ser o nome usado aqui ("Friends", que em Portugal é "Amigos") ou só falta de
     * tradução. Se a sinopse brasileira também falta, é falta de tradução: aí vale o título em "pt". O mesmo quando ele é o
     * original: "La Casa de Papel", e não "Money Heist".
     */
    private fun localTitle(node: JsonObject?): String? {
        val br = node.o("content").s("title")?.trim()
        val pt = node.o("portugal").s("title")?.trim()?.takeUnless { isEpisodeName(it) || !isLatin(it) } ?: return br
        val missing = br == null || isEpisodeName(br) ||
            (br == node.o("english").s("title")?.trim() && (untranslated(node) || pt.equals(node.originalTitle(), ignoreCase = true)))
        return if (missing && !pt.equals(br, ignoreCase = true)) pt else br
    }

    private fun JsonObject?.originalTitle(): String? = o("content").s("originalTitle")?.trim()

    internal fun parseTitle(node: JsonObject, offers: List<Offer>, addedAt: String?): Title? {
        val id = node.s("id") ?: return null
        val type = node.s("objectType") ?: node.s("__typename")?.uppercase()
        val content = node.o("content")
        val kind = when (type) {
            "MOVIE" -> Kind.MOVIE
            "SHOW" -> Kind.SHOW
            "SHOW_SEASON", "SEASON" -> Kind.SEASON
            else -> return null
        }
        val show = node.o("show")
        val showContent = show.o("content")
        val main = if (kind == Kind.SEASON) showContent ?: content else content
        val (codes, names) = parseGenres(main)
        val named = if (main === showContent) show else node
        val brazilian = BRAZILIAN_TITLES[if (kind == Kind.SEASON) show.s("id") else id]
        val local = localTitle(named)
        val national = isNational(main.a("productionCountries").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }, main.s("originalTitle"))
        return Title(
            jwId = id,
            showJwId = if (kind == Kind.SEASON) show.s("id") else null,
            kind = kind,
            // Em produção brasileira o nome certo é o original: o JustWatch às vezes só tem o "pt-BR" em inglês.
            title = brazilian ?: main.s("originalTitle")?.takeIf { national && !isEpisodeName(it) } ?: local ?: content.s("title") ?: "(sem título)",
            worldTitle = named.o("content").s("title")?.trim()?.takeIf { !national && brazilian == null && local != null && it != local && !isEpisodeName(it) && !local.equals(named.originalTitle(), ignoreCase = true) },
            // O JustWatch às vezes manda "Episode 1" como título original: ignora.
            originalTitle = main.s("originalTitle")?.takeUnless(::isEpisodeName),
            overview = overview(node) ?: overview(show),
            posterUrl = (content.s("posterUrl") ?: showContent.s("posterUrl"))?.let(::image),
            year = content.i("originalReleaseYear")?.takeIf { it > 0 },
            releaseDate = content.s("originalReleaseDate"),
            season = content.i("seasonNumber"),
            totalSeasons = node.i("totalSeasonCount") ?: show.i("totalSeasonCount"),
            genres = names,
            genreCodes = codes,
            imdbScore = main.o("scoring").d("imdbScore")?.takeIf { it > 0 },
            imdbVotes = main.o("scoring").i("imdbVotes"),
            tmdbScore = main.o("scoring").d("tmdbScore")?.takeIf { it > 0 },
            tomatoMeter = main.o("scoring").i("tomatoMeter"),
            certifiedFresh = main.o("scoring").b("certifiedFresh") == true,
            jwRating = main.o("scoring").d("jwRating"),
            imdbId = main.o("externalIds").s("imdbId"),
            ageCertification = main.s("ageCertification"),
            productionCountries = main.a("productionCountries").mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.uppercase() },
            runtime = content.i("runtime")?.takeIf { it > 0 },
            episodes = node.i("totalEpisodeCount")?.takeIf { it > 0 },
            offers = offers,
            addedAt = addedAt,
            backdropUrl = content.a("backdrops").firstOrNull()?.obj().s("backdropUrl")?.let(::image),
        ).let { if (it.onNetflix) it.worldNamed() else it }
    }

    // ---------------- HTTP ----------------

    /** Tenta a consulta completa; se o GraphQL recusar algum campo, tenta a mínima. */
    private suspend fun <T> withFallback(block: suspend (rich: Boolean) -> T): T =
        try {
            block(true)
        } catch (e: GraphQlException) {
            block(false)
        }

    /** Repete o pedido quando o JustWatch está ocupado, até acabar a paciência. */
    private suspend fun post(operation: String, query: String, variables: JsonObject): JsonObject {
        var wait = firstWait
        while (true) {
            try {
                return postOnce(operation, query, variables)
            } catch (e: BusyException) {
                val pause = wait + Random.nextLong(wait / 2 + 1) // cada pedido volta num momento diferente
                if (System.currentTimeMillis() + pause > giveUpAt) throw e
                delay(pause)
                wait = minOf(wait * 2, 60_000)
            }
        }
    }

    private suspend fun postOnce(operation: String, query: String, variables: JsonObject): JsonObject =
        withContext(Dispatchers.IO) {
            val body = buildJsonObject {
                put("operationName", operation)
                put("query", query)
                put("variables", variables)
            }.toString().toRequestBody("application/json".toMediaType())
            val req = Request.Builder()
                .url(ENDPOINT)
                .post(body)
                .header("Accept", "application/json")
                .header("User-Agent", "CineRadar/Android")
                .build()
            val text = try {
                client.newCall(req).execute().use { resp ->
                    if (resp.code in BUSY) throw BusyException(resp.code)
                    val t = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful && !t.trimStart().startsWith("{")) {
                        throw ApiException("JustWatch respondeu HTTP ${resp.code}. Tente de novo mais tarde.")
                    }
                    t
                }
            } catch (e: java.io.IOException) {
                throw ApiException("Sem conexão com o JustWatch. Verifique a internet.")
            }
            val root = runCatching { json.parseToJsonElement(text).obj() }.getOrNull()
                ?: throw ApiException("Resposta inesperada do JustWatch.")
            val errors = root.a("errors")
            val data = root.o("data")
            if (errors.isNotEmpty() && (data == null || data.values.all { it is JsonNull })) {
                throw GraphQlException(errors.first().obj().s("message") ?: "Erro no JustWatch")
            }
            data ?: throw ApiException("Resposta vazia do JustWatch.")
        }

    companion object {
        const val ENDPOINT = "https://apis.justwatch.com/graphql"
        const val IMAGES = "https://images.justwatch.com"
        const val COUNTRY = "BR"
        const val LANGUAGE = "pt-BR" // só "pt" traz títulos e sinopses de Portugal
        const val CHART_SIZE = 100

        /**
         * Nome no Brasil conferido à mão, para quem não lê a página da Netflix. O normal é o app achar sozinho
         * (AudioRules.named). Ao mudar, aumente ReleaseFetcher.TITLE_RULES, para a lista ser conferida de novo.
         */
        private val BRAZILIAN_TITLES = mapOf(
            "tm3048252" to "Missão Cruzada 2", // Mission: Cross 2
            "tm3048460" to "Dando o Troco", // Zemsta
        )
        private val BUSY = setOf(429, 502, 503, 504)
        private val EXACT_DAY = setOf("DATE", "TODAY", "TOMORROW")
        private val CINEMA_SITES = setOf("adc") // AdoroCinema: datas dos cinemas do Brasil

        // Campos usados por bibliotecas abertas há bastante tempo: sempre pedidos.
        // Só o que é mais incerto (ordenação, elenco, trailer) fica na consulta "rica".
        private fun offerFragment(rich: Boolean) = """
            fragment Off on Offer {
              standardWebURL
              monetizationType
              dateCreated
              audioLanguages
              subtitleLanguages
              ${if (rich) "retailPriceValue lastChangeRetailPriceValue" else ""}
              package { shortName clearName icon(profile: S100, format: PNG) }
            }
        """.trimIndent()

        private const val GENRES_FIELD = "genres { shortName }"

        private fun contentFields(rich: Boolean) = """
            title
            ${if (rich) "runtime" else ""}
            ${if (rich) "... on MovieOrShowContent { originalTitle productionCountries ageCertification }" else ""}
            shortDescription
            originalReleaseYear
            originalReleaseDate
            posterUrl(profile: S332, format: JPG)
            fullPath
            $GENRES_FIELD
            externalIds { imdbId }
            scoring { imdbScore imdbVotes tmdbScore tomatoMeter certifiedFresh jwRating }
        """.trimIndent()

        /** Títulos e sinopses que servem de reserva quando faltam os brasileiros. */
        private fun otherLanguages(rich: Boolean) = if (!rich) "" else """
            portugal: content(country: ${'$'}country, language: "pt") { title shortDescription }
            english: content(country: ${'$'}country, language: "en") { title shortDescription }
        """

        fun newTitlesQuery(rich: Boolean) = """
            query GetNewTitles(${'$'}country: Country!, ${'$'}date: Date!, ${'$'}language: Language!, ${'$'}filter: TitleFilter, ${'$'}after: String, ${'$'}first: Int!, ${'$'}pageType: NewPageType!, ${'$'}priceDrops: Boolean!, ${'$'}platform: Platform!) {
              newTitles(country: ${'$'}country, date: ${'$'}date, filter: ${'$'}filter, after: ${'$'}after, first: ${'$'}first, priceDrops: ${'$'}priceDrops, pageType: ${'$'}pageType) {
                edges {
                  newOffer(platform: ${'$'}platform) { ...Off ${if (rich) "newElementCount elementCount" else ""} }
                  node {
                    ${nodeFields(rich)}
                  }
                }
                pageInfo { endCursor hasNextPage }
              }
            }
        """.trimIndent() + "\n" + offerFragment(rich)

        private val ADS_PLAN = Regex("an[uú]ncio|\\bads?\\b", RegexOption.IGNORE_CASE)

        private const val PLANS_QUERY = "query GetPlans(\$country: Country!, \$language: Language!) { " +
            "packages(country: \$country, platform: WEB, includeAddons: true) { shortName clearName " +
            "planOffers(country: \$country, platform: WEB) { title retailPrice(language: \$language) currency durationDays isTrial } } }"

        fun upcomingQuery() = """
            query GetUpcomingTitles(${'$'}country: Country!, ${'$'}date: Date!, ${'$'}language: Language!, ${'$'}after: String) {
              newTitles(country: ${'$'}country, date: ${'$'}date, after: ${'$'}after, first: 100, priceDrops: false, pageType: UPCOMING) {
                edges { node { ${nodeFields(rich = true, extra = UPCOMING_FIELDS, offers = false)} $UPCOMING_AUDIO } }
                pageInfo { endCursor hasNextPage }
              }
            }
        """.trimIndent()

        /** Áudio do que já está disponível: o próprio título ou as outras temporadas da série. */
        private const val UPCOMING_AUDIO =
            "... on MovieOrSeason { audio: offers(country: \$country, platform: WEB) { audioLanguages } } " +
                "... on Season { show { audio: offers(country: \$country, platform: WEB) { audioLanguages } } }"

        private const val UPCOMING_FIELDS =
            "upcomingReleases { releaseDate label package { shortName clearName icon(profile: S100, format: PNG) monetizationTypes } }"

        /** Filme ou temporada (com a série dela), como nos lançamentos. */
        private fun nodeFields(rich: Boolean, extra: String = "", offers: Boolean = true) = """
            __typename
            ... on MovieOrSeason {
              id
              objectType
              content(country: ${'$'}country, language: ${'$'}language) {
                ${contentFields(rich)}
                $extra
                ... on SeasonContent { seasonNumber }
              }
              ${otherLanguages(rich)}
              ${if (offers) "offers(country: ${'$'}country, platform: WEB) { ...Off }" else ""}
            }
            ... on Season {
              ${if (rich) "totalEpisodeCount" else ""}
              show {
                id
                totalSeasonCount
                content(country: ${'$'}country, language: ${'$'}language) { ${contentFields(rich)} }
                ${otherLanguages(rich)}
              }
            }
        """

        fun titlesQuery(ids: List<String>, rich: Boolean) =
            "query GetTitles(${'$'}country: Country!, ${'$'}language: Language!) {\n" +
                ids.mapIndexed { i, id -> "t$i: node(id: \"$id\") { ${nodeFields(rich)} }" }.joinToString("\n") + "\n}\n" + offerFragment(rich)

        /** Todas as formas em que o JustWatch escreve Livre, 6 e 10 anos. */
        private val KIDS_CERTIFICATIONS = listOf("L", "AL", "Livre", "6", "A6", "10", "A10")
        private const val BACKDROP = "backdrops(profile: S1440, format: JPG) { backdropUrl }"

        fun searchQuery(rich: Boolean, extra: String = "") = """
            query GetSearchTitles(${'$'}country: Country!, ${'$'}language: Language!, ${'$'}first: Int!, ${'$'}offset: Int, ${'$'}filter: TitleFilter${if (rich) ", \$sortBy: PopularTitlesSorting!" else ""}) {
              popularTitles(country: ${'$'}country, filter: ${'$'}filter, first: ${'$'}first, offset: ${'$'}offset, sortBy: ${if (rich) "\$sortBy" else "POPULAR"}, sortRandomSeed: 0) {
                edges {
                  node {
                    id
                    objectType
                    content(country: ${'$'}country, language: ${'$'}language) {
                      ${contentFields(rich)}
                      $extra
                    }
                    ... on MovieOrShow { ${otherLanguages(rich)} }
                    ... on Show { totalSeasonCount }
                    offers(country: ${'$'}country, platform: WEB) { ...Off }
                  }
                }
              }
            }
        """.trimIndent() + "\n" + offerFragment(rich)

        fun chartQuery(rich: Boolean) = """
            query GetStreamingCharts(${'$'}country: Country!, ${'$'}language: Language!, ${'$'}first: Int!, ${'$'}filter: StreamingChartsFilter) {
              streamingCharts(country: ${'$'}country, first: ${'$'}first, filter: ${'$'}filter) {
                edges {
                  streamingChartInfo { rank trend trendDifference updatedAt }
                  node {
                    id
                    objectType
                    content(country: ${'$'}country, language: ${'$'}language) {
                      ${contentFields(rich)}
                    }
                    ... on MovieOrShow { ${otherLanguages(rich)} }
                    ... on Show { totalSeasonCount }
                    offers(country: ${'$'}country, platform: WEB) { ...Off }
                  }
                }
              }
            }
        """.trimIndent() + "\n" + offerFragment(rich)

        fun similarQuery(rich: Boolean) = """
            query GetSimilarTitles(${'$'}nodeId: ID!, ${'$'}country: Country!, ${'$'}language: Language!) {
              node(id: ${'$'}nodeId) {
                ... on MovieOrShow {
                  similarTitlesV2(country: ${'$'}country, first: 20) {
                    edges {
                      node {
                        id
                        objectType
                        content(country: ${'$'}country, language: ${'$'}language) {
                          ${contentFields(rich)}
                        }
                        ... on MovieOrShow { ${otherLanguages(rich)} }
                        ... on Show { totalSeasonCount }
                        offers(country: ${'$'}country, platform: WEB) { ...Off }
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent() + "\n" + offerFragment(rich)

        fun detailsQuery(rich: Boolean) = """
            query GetTitleNode(${'$'}nodeId: ID!, ${'$'}country: Country!, ${'$'}language: Language!) {
              node(id: ${'$'}nodeId) {
                ... on MovieOrShowOrSeason {
                  id
                  objectType
                  content(country: ${'$'}country, language: ${'$'}language) {
                    ${contentFields(rich)}
                    backdrops(profile: S1920, format: JPG) { backdropUrl }
                    ... on MovieOrShowContent { ageCertification }
                    ${if (rich) "... on MovieOrShowContent { credits { role name characterName } }\n clips { provider externalId }" else ""}
                  }
                  ${otherLanguages(rich)}
                  offers(country: ${'$'}country, platform: WEB) { ...Off }
                }
                ... on Show {
                  totalSeasonCount
                  seasons(sortDirection: ASC) { ${if (rich) "totalEpisodeCount" else ""} content(country: ${'$'}country, language: ${'$'}language) { seasonNumber originalReleaseDate } }
                }
              }
            }
        """.trimIndent() + "\n" + offerFragment(rich)
    }
}
