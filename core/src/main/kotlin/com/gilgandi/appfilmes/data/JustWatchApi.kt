package com.gilgandi.appfilmes.data

import kotlinx.coroutines.Dispatchers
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
import java.util.concurrent.TimeUnit

class ApiException(message: String) : Exception(message)

/** Erro devolvido pelo GraphQL (ex.: campo que o JustWatch mudou). */
class GraphQlException(message: String) : Exception(message)

// ---------- helpers para ler JSON sem modelo rígido ----------
internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject
internal fun JsonObject?.o(k: String): JsonObject? = this?.get(k) as? JsonObject
internal fun JsonObject?.a(k: String): List<JsonElement> = (this?.get(k) as? JsonArray).orEmpty()
internal fun JsonObject?.s(k: String): String? = (this?.get(k) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.takeIf { it.isNotBlank() }
internal fun JsonObject?.i(k: String): Int? = (this?.get(k) as? JsonPrimitive)?.intOrNull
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
) {
    private val json = Json { ignoreUnknownKeys = true }

    // ---------------- Lançamentos ----------------

    data class NewPage(val titles: List<Title>, val endCursor: String?, val hasNext: Boolean)

    /** Títulos que entraram no Brasil no dia [date] (yyyy-MM-dd) com ofertas dos tipos [types]. */
    suspend fun newTitles(date: String, types: Set<String>, after: String?): NewPage = withFallback { rich ->
        val vars = buildJsonObject {
            put("country", COUNTRY)
            put("language", LANGUAGE)
            put("date", date)
            put("first", 100)
            put("pageType", "NEW")
            put("priceDrops", false)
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
            parseTitle(node, offers.distinctBy { it.packageId + it.monetization }, addedAt = null)
                ?.let { ReleaseFeed.fromFeed(it, offers, newOffer.i("newElementCount"), newOffer.i("elementCount"), date) }
        }
        val pi = nt.o("pageInfo")
        NewPage(titles, pi.s("endCursor"), pi.b("hasNextPage") == true)
    }

    // ---------------- Busca ----------------

    data class SearchPage(val titles: List<Title>, val hasMore: Boolean)

    /**
     * Busca com filtros feitos no servidor do JustWatch. [objectTypes] vazio = filmes e séries.
     * [sortBy]: POPULAR, RELEASE_YEAR ou IMDB_SCORE.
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
            parseTitle(node, node.a("offers").mapNotNull { it.obj()?.let(::parseOffer) }, addedAt = null)
        }
        SearchPage(titles, edges.size >= pageSize)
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
            parseTitle(node, node.a("offers").mapNotNull { it.obj()?.let(::parseOffer) }, addedAt = null)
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
        val seasons: List<Pair<Int, String?>>, // número e data de estreia
        val fullPath: String?,
    ) {
        val justWatchUrl: String? get() = fullPath?.let { "https://www.justwatch.com$it" }
        val imdbUrl: String? get() = title.imdbId?.let { "https://www.imdb.com/title/$it/" }
        val directors: List<String> get() = credits.filter { it.role == "DIRECTOR" }.map { it.name }
        val cast: List<Credit> get() = credits.filter { it.role == "ACTOR" }
    }

    suspend fun details(jwId: String): Details = withFallback { rich ->
        val vars = buildJsonObject {
            put("nodeId", jwId)
            put("country", COUNTRY)
            put("language", LANGUAGE)
        }
        val data = post("GetTitleNode", detailsQuery(rich), vars)
        val node = data.o("node") ?: throw ApiException("Título não encontrado.")
        val title = parseTitle(node, node.a("offers").mapNotNull { it.obj()?.let(::parseOffer) }, addedAt = null)
            ?: throw ApiException("Título não encontrado.")
        val content = node.o("content")
        val clips = content.a("clips").mapNotNull { it.obj() }
        val yt = clips.firstOrNull { it.s("provider")?.uppercase() == "YOUTUBE" && it.s("externalId") != null }
        Details(
            title = title,
            backdropUrl = content.a("backdrops").firstOrNull()?.obj().s("backdropUrl")?.let(::image),
            runtime = content.i("runtime")?.takeIf { it > 0 },
            ageCertification = content.s("ageCertification"),
            credits = content.a("credits").mapNotNull { c ->
                val o = c.obj() ?: return@mapNotNull null
                Credit(o.s("name") ?: return@mapNotNull null, o.s("role"), o.s("characterName"))
            },
            trailerUrl = yt?.let { "https://www.youtube.com/watch?v=${it.s("externalId")}" },
            seasons = node.a("seasons").mapNotNull { s ->
                val c = s.obj().o("content") ?: return@mapNotNull null
                (c.i("seasonNumber") ?: return@mapNotNull null) to c.s("originalReleaseDate")
            }.sortedBy { it.first },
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

    private fun parseOffer(o: JsonObject): Offer? {
        val pkg = o.o("package") ?: return null
        return Offer(
            packageId = pkg.s("shortName") ?: pkg.s("clearName") ?: return null,
            name = pkg.s("clearName") ?: pkg.s("shortName") ?: "?",
            icon = pkg.s("icon")?.let { IMAGES + it.replace("{profile}", "s100").replace("{format}", "png") },
            url = o.s("standardWebURL"),
            monetization = o.s("monetizationType"),
            audio = langs(o, "audioLanguages"),
            subtitles = langs(o, "subtitleLanguages"),
            dateCreated = o.s("dateCreated"),
        )
    }

    private fun parseGenres(content: JsonObject?): Pair<List<String>, List<String>> {
        val list = content.a("genres").mapNotNull { it.obj() }
        val codes = list.mapNotNull { it.s("shortName") }
        val names = list.mapNotNull { g -> g.s("translation") ?: g.s("shortName")?.let { GENRES[it] ?: it } }
        return codes to names
    }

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
        return Title(
            jwId = id,
            showJwId = if (kind == Kind.SEASON) show.s("id") else null,
            kind = kind,
            title = main.s("title") ?: content.s("title") ?: "(sem título)",
            // O JustWatch às vezes manda "Episode 1" como título original: ignora.
            originalTitle = main.s("originalTitle")?.takeUnless { Regex("^(episode|episódio|epis[oó]dio)\\s*\\d+$", RegexOption.IGNORE_CASE).matches(it.trim()) },
            overview = content.s("shortDescription") ?: showContent.s("shortDescription"),
            posterUrl = (content.s("posterUrl") ?: showContent.s("posterUrl"))?.let(::image),
            year = content.i("originalReleaseYear"),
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
            offers = offers,
            addedAt = addedAt,
        )
    }

    // ---------------- HTTP ----------------

    /** Tenta a consulta completa; se o GraphQL recusar algum campo, tenta a mínima. */
    private suspend fun <T> withFallback(block: suspend (rich: Boolean) -> T): T =
        try {
            block(true)
        } catch (e: GraphQlException) {
            block(false)
        }

    private suspend fun post(operation: String, query: String, variables: JsonObject): JsonObject =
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
        const val LANGUAGE = "pt"

        // Campos usados por bibliotecas abertas há bastante tempo: sempre pedidos.
        // Só o que é mais incerto (ordenação, elenco, trailer) fica na consulta "rica".
        private fun offerFragment(@Suppress("UNUSED_PARAMETER") rich: Boolean) = """
            fragment Off on Offer {
              standardWebURL
              monetizationType
              dateCreated
              audioLanguages
              subtitleLanguages
              package { shortName clearName icon(profile: S100, format: PNG) }
            }
        """.trimIndent()

        private const val GENRES_FIELD = "genres { shortName translation(language: \$language) }"

        private fun contentFields(rich: Boolean) = """
            title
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

        fun newTitlesQuery(rich: Boolean) = """
            query GetNewTitles(${'$'}country: Country!, ${'$'}date: Date!, ${'$'}language: Language!, ${'$'}filter: TitleFilter, ${'$'}after: String, ${'$'}first: Int!, ${'$'}pageType: NewPageType!, ${'$'}priceDrops: Boolean!, ${'$'}platform: Platform!) {
              newTitles(country: ${'$'}country, date: ${'$'}date, filter: ${'$'}filter, after: ${'$'}after, first: ${'$'}first, priceDrops: ${'$'}priceDrops, pageType: ${'$'}pageType) {
                edges {
                  newOffer(platform: ${'$'}platform) { ...Off ${if (rich) "newElementCount elementCount" else ""} }
                  node {
                    __typename
                    ... on MovieOrSeason {
                      id
                      objectType
                      content(country: ${'$'}country, language: ${'$'}language) {
                        ${contentFields(rich)}
                        ... on SeasonContent { seasonNumber }
                      }
                      offers(country: ${'$'}country, platform: ${'$'}platform) { ...Off }
                    }
                    ... on Season {
                      show {
                        id
                        totalSeasonCount
                        content(country: ${'$'}country, language: ${'$'}language) {
                          ${contentFields(rich)}
                        }
                      }
                    }
                  }
                }
                pageInfo { endCursor hasNextPage }
              }
            }
        """.trimIndent() + "\n" + offerFragment(rich)

        fun searchQuery(rich: Boolean) = """
            query GetSearchTitles(${'$'}country: Country!, ${'$'}language: Language!, ${'$'}first: Int!, ${'$'}offset: Int, ${'$'}filter: TitleFilter${if (rich) ", \$sortBy: PopularTitlesSorting!" else ""}) {
              popularTitles(country: ${'$'}country, filter: ${'$'}filter, first: ${'$'}first, offset: ${'$'}offset, sortBy: ${if (rich) "\$sortBy" else "POPULAR"}, sortRandomSeed: 0) {
                edges {
                  node {
                    id
                    objectType
                    content(country: ${'$'}country, language: ${'$'}language) {
                      ${contentFields(rich)}
                    }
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
                    runtime
                    backdrops(profile: S1920, format: JPG) { backdropUrl }
                    ... on MovieOrShowContent { ageCertification }
                    ${if (rich) "credits { role name characterName }\n clips { provider externalId }" else ""}
                  }
                  offers(country: ${'$'}country, platform: WEB) { ...Off }
                }
                ... on Show {
                  totalSeasonCount
                  seasons(sortDirection: ASC) { content(country: ${'$'}country, language: ${'$'}language) { seasonNumber originalReleaseDate } }
                }
              }
            }
        """.trimIndent() + "\n" + offerFragment(rich)
    }
}
