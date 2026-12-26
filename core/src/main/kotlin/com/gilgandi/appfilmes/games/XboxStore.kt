package com.gilgandi.appfilmes.games

import com.gilgandi.appfilmes.data.ApiException
import com.gilgandi.appfilmes.data.a
import com.gilgandi.appfilmes.data.b
import com.gilgandi.appfilmes.data.d
import com.gilgandi.appfilmes.data.i
import com.gilgandi.appfilmes.data.o
import com.gilgandi.appfilmes.data.obj
import com.gilgandi.appfilmes.data.s
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Uma consulta à loja: até 25 jogos, com o total que existe e os filtros que ela aceita. */
data class StorePage(val games: List<StoreGame>, val total: Int, val filters: Map<String, List<String>>)

/** Um jogo como a loja o devolveu. [similar] só vem da página dele. */
data class StoreGame(val game: Game, val details: GameDetails, val onConsole: Boolean = true, val isGame: Boolean = true, val similar: List<Game> = emptyList())

/**
 * Loja Xbox do Brasil. Nada aqui é um serviço oficial para aplicativos: são os dados que as próprias páginas
 * de xbox.com carregam e os catálogos públicos da Microsoft. Não precisa de chave.
 */
class XboxStore(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .build(),
    parallel: Int = 4,
    private val retryMs: Long = 2_000,
) {
    private val gate = Semaphore(parallel)
    private val count = AtomicInteger()

    /** Quantas consultas já foram feitas. */
    val requests: Int get() = count.get()

    /** Lista da loja, do primeiro ao 25º. Ela não tem segunda página: quem precisa de mais divide pelos filtros. */
    suspend fun browse(order: String, filters: List<Pair<String, String>>): StorePage {
        val url = "https://www.xbox.com/pt-BR/games/browse".toHttpUrl().newBuilder().addQueryParameter("orderby", order)
        (listOf("PlayWith" to "XboxSeriesX|S") + filters).forEach { (k, v) -> url.addQueryParameter(k, v) }
        return fetch(url.build().toString()) { XboxParser.browse(it) }
    }

    /** Busca por nome na loja inteira, na ordem dela, até 25 jogos. */
    suspend fun search(text: String): List<StoreGame> {
        val url = "https://www.xbox.com/pt-BR/search/results/games".toHttpUrl().newBuilder().addQueryParameter("q", text).build()
        return fetch(url.toString()) { XboxParser.browse(it).games }.filter { it.onConsole }
    }

    /** A página de um jogo: a única que diz o idioma do áudio, das legendas e dos menus. */
    suspend fun page(id: String): StoreGame =
        fetch("https://www.xbox.com/pt-BR/games/store/x/$id") { XboxParser.page(it, id) }

    /** Códigos dos jogos de uma lista do Game Pass. */
    suspend fun passList(list: PassList): List<String> =
        fetch("https://catalog.gamepass.com/sigls/v2?id=${list.id}&language=pt-br&market=BR") { XboxParser.passList(it) }

    /** Dados atuais de jogos já conhecidos, 20 por consulta. Quem saiu da loja não volta na resposta. */
    suspend fun catalog(ids: Collection<String>): List<StoreGame> = coroutineScope {
        ids.distinct().chunked(20).map { part ->
            async {
                fetch("https://displaycatalog.mp.microsoft.com/v7.0/products?bigIds=${part.joinToString(",")}&market=BR&languages=pt-BR&MS-CV=x.1") {
                    XboxParser.catalog(it)
                }
            }
        }.awaitAll().flatten()
    }

    /** Baixa e lê, tentando até 3 vezes: a loja às vezes devolve uma página sem os dados. */
    private suspend fun <T> fetch(url: String, read: (String) -> T): T = gate.withPermit {
        var failure: Exception? = null
        repeat(3) { attempt ->
            if (attempt > 0) delay(retryMs * attempt)
            count.incrementAndGet()
            try {
                return@withPermit withContext(Dispatchers.IO) { read(get(url)) }
            } catch (e: java.io.IOException) {
                failure = ApiException("Sem conexão com a loja Xbox.")
            } catch (e: ApiException) {
                failure = e
            }
        }
        throw failure!!
    }

    private fun get(url: String): String {
        val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (compatible; PlayRadar)").header("Accept-Language", "pt-BR").build()
        return client.newCall(req).execute().use {
            if (it.isSuccessful) it.body?.string().orEmpty() else throw ApiException("A loja Xbox respondeu HTTP ${it.code}.")
        }
    }
}

enum class PassList(val id: String) {
    ALL("f6f1f99f-9b49-4ccd-b3bf-4d9767a77f5e"), // consoles; inclui o EA Play, que vem no Ultimate
    SOON("095bda36-f5cd-43f2-9ee1-0a72f371fb96"),
    LEAVING("393f05bf-e596-4ef6-9487-6d4fa0eab987"),
}

/** Leitura das respostas da loja, sem rede. */
object XboxParser {
    private val json = Json { ignoreUnknownKeys = true }
    private const val STATE = "__PRELOADED_STATE__ = "
    private val BRAZIL = ZoneId.of("America/Sao_Paulo")

    fun browse(html: String): StorePage {
        val state = state(html)
        val core = state.o("core2")
        val channel = core.o("channels").o("channelData")?.values?.firstOrNull().obj().o("data") ?: throw changed("lista")
        val all = core.o("products").o("productSummaries").orEmpty()
        // A ordem está no canal; o mapa de produtos não a garante.
        val games = channel.a("products").mapNotNull { it.obj().s("productId") }.mapNotNull { all[it].obj()?.let(::summary) }
        val filters = core.o("filters").o("Browse").o("data").orEmpty()
            .mapValues { (_, v) -> v.obj().a("choices").mapNotNull { (it.obj()?.get("id") as? JsonPrimitive)?.content } }
        return StorePage(games, channel.i("totalItems") ?: games.size, filters)
    }

    fun page(html: String, id: String): StoreGame {
        val core = state(html).o("core2")
        val all = core.o("products").o("productSummaries").orEmpty()
        val game = all[id].obj()?.let { summary(it, page = true) } ?: throw changed("página do jogo")
        // "As pessoas também gostam". Muitos dos que ainda não saíram, ou acabaram de sair, não têm.
        val similar = core.o("channels").o("channelData").o("MORELIKE_$id").o("data").a("products").mapNotNull { it.obj().s("productId") }
            .mapNotNull { all[it].obj()?.let(::summary) }.filter { it.onConsole && it.isGame }.map { it.game }
        return game.copy(similar = similar)
    }

    fun passList(text: String): List<String> = runCatching { json.parseToJsonElement(text) as List<*> }.getOrNull()
        ?.mapNotNull { (it as? JsonObject).s("id") } ?: throw changed("lista do Game Pass")

    /** O estado que a página traz pronto dentro de um <script>. */
    private fun state(html: String): JsonObject {
        val from = html.indexOf(STATE).takeIf { it >= 0 } ?: throw changed("página")
        val end = objectEnd(html, from + STATE.length)
        val state = runCatching { json.parseToJsonElement(html.substring(from + STATE.length, end)).obj() }.getOrNull() ?: throw changed("página")
        // Fora do Brasil os preços seriam outros.
        val market = state.o("appContext").o("marketInfo").s("market")
        if (market != "BR") throw ApiException("A loja Xbox respondeu com o país $market.")
        return state
    }

    /** Fim do objeto JSON que começa em [start]. */
    private fun objectEnd(text: String, start: Int): Int {
        var depth = 0
        var inString = false
        var i = start
        while (i < text.length) {
            when (text[i]) {
                '\\' -> i++
                '"' -> inString = !inString
                '{' -> if (!inString) depth++
                '}' -> if (!inString && --depth == 0) return i + 1
            }
            i++
        }
        throw changed("página")
    }

    private fun changed(what: String) = ApiException("A loja Xbox mudou ou não mandou os dados ($what).")

    /** Um jogo como as listas e a página dele o descrevem. */
    internal fun summary(p: JsonObject, page: Boolean = false): StoreGame? {
        val id = p.s("productId") ?: return null
        val title = p.s("title") ?: return null
        val prices = p.o("specificPrices").a("purchaseable").mapNotNull { it.obj() }.filter { it.s("currency") == "BRL" }
        val public = prices.filter { it.o("eligibilityInfo").s("eligibility") == "None" }.minByOrNull { it.d("listPrice") ?: Double.MAX_VALUE }
        val price = public.d("listPrice")
        val member = prices.filter { it.o("eligibilityInfo").s("productId") in GAME_PASS }.mapNotNull { it.d("listPrice") }.filter { it > 0 }.minOrNull()
        val passes = Pass.of(p.a("includedWithPassesProductIds").mapNotNull { (it as? JsonPrimitive)?.content })
        val since = p.o("passMetadataByPassProductId").orEmpty().filterKeys { it in GAME_PASS }.values.mapNotNull { day(it.obj().s("entryDateUTC")) }.minOrNull()
        val images = p.o("images")
        val on = p.a("availableOn").mapNotNull { (it as? JsonPrimitive)?.content }
        val free = price == 0.0 && (public.d("msrp") ?: 0.0) == 0.0
        val game = Game(
            id = id,
            title = title.trim(),
            poster = (images.o("poster") ?: images.o("boxArt")).s("url"),
            released = realDate(day(p.s("releaseDate"))),
            genres = p.a("categories").mapNotNull { (it as? JsonPrimitive)?.content },
            developer = p.s("developerName") ?: p.s("publisherName"),
            overview = short(p.s("shortDescription") ?: p.s("description")),
            rating = p.d("averageRating")?.takeIf { it > 0 },
            votes = p.i("ratingCount") ?: 0,
            age = p.o("contentRating")?.takeIf { it.s("boardName") == "DJCTQ" }.s("rating")?.let(::age),
            xboxOne = "XboxOne" in on,
            price = price,
            fullPrice = public.d("msrp") ?: price,
            until = if (price != null && price < (public.d("msrp") ?: price)) lastDay(public.s("endDateUtc")) else null,
            memberPrice = member?.takeIf { price != null && it < price },
            passes = if (free) emptyList() else passes, // jogo grátis: o Game Pass só dá itens dentro dele
            passSince = since.takeIf { passes.isNotEmpty() && !free },
            portuguese = if (page) portuguese(p.o("languagesSupported")) else null,
        )
        val details = GameDetails(
            description = p.s("description")?.trim(),
            publisher = p.s("publisherName"),
            screenshots = images.a("screenshots").mapNotNull { it.obj().s("url") }.distinct().take(MAX_SCREENSHOTS),
            features = p.o("capabilities").orEmpty().filterKeys { it in FEATURES }.values.mapNotNull { (it as? JsonPrimitive)?.content?.replace(Regex("\\s+"), " ") },
            size = (p["maxInstallSize"] as? JsonPrimitive)?.content?.toLongOrNull()?.takeIf { it > 0 },
            read = page,
        )
        return StoreGame(game, details, onConsole = "XboxOne" in on || "XboxSeriesX" in on, isGame = isGame(p.s("productKind")))
    }

    /**
     * O que a loja diz do português do Brasil. Ela lista as 38 línguas mesmo quando a produtora não preencheu nada:
     * sem nenhuma marcada, não se sabe.
     */
    internal fun portuguese(languages: JsonObject?): Portuguese? {
        val all = languages.orEmpty().mapValues { it.value.obj() }
        fun JsonObject?.any() = b("isAudioSupported") == true || b("areSubtitlesSupported") == true || b("isInterfaceSupported") == true
        if (all.values.none { it.any() }) return null
        val br = all.entries.firstOrNull { it.key.equals("pt-BR", true) }?.value
        return when {
            br.b("isAudioSupported") == true -> Portuguese.AUDIO
            br.b("areSubtitlesSupported") == true -> Portuguese.SUBTITLES
            br.b("isInterfaceSupported") == true -> Portuguese.MENUS
            else -> Portuguese.NONE
        }
    }

    /** Catálogo da Microsoft. Serve para atualizar quem já é conhecido: não traz idioma nem todos os planos. */
    fun catalog(text: String): List<StoreGame> {
        val root = runCatching { json.parseToJsonElement(text).obj() }.getOrNull() ?: throw changed("catálogo")
        if (root["Products"] == null) throw changed("catálogo")
        return root.a("Products").mapNotNull { it.obj()?.let(::product) }
    }

    private fun product(p: JsonObject): StoreGame? {
        val id = p.s("ProductId") ?: return null
        val text = p.a("LocalizedProperties").firstOrNull().obj()
        val title = text.s("ProductTitle") ?: return null
        val market = p.a("MarketProperties").firstOrNull().obj()
        val props = p.o("Properties")
        val offers = p.a("DisplaySkuAvailabilities").mapNotNull { it.obj() }.filter { it.o("Sku").s("SkuType") == "full" }
            .flatMap { it.a("Availabilities") }.mapNotNull { it.obj() }
            .filter { a -> a.a("Actions").any { (it as? JsonPrimitive)?.content == "Purchase" } }
        fun JsonObject.price() = o("OrderManagementData").o("Price").d("ListPrice")
        fun JsonObject.plans() = a("Remediations").mapNotNull { it.obj().s("BigId") }
        val public = offers.filter { it.plans().isEmpty() }.minByOrNull { it.price() ?: Double.MAX_VALUE }
        val price = public?.price()
        val full = public.o("OrderManagementData").o("Price").d("MSRP") ?: price
        val withPass = offers.filter { o -> o.plans().any { it in GAME_PASS } }
        val included = withPass.filter { it.price() == 0.0 }
        val free = price == 0.0 && full == 0.0
        val gen = (props.a("XboxConsoleGenOptimized") + props.a("XboxConsoleGenCompatible")).mapNotNull { (it as? JsonPrimitive)?.content }
        val usage = market.a("UsageData").mapNotNull { it.obj() }.firstOrNull { it.s("AggregateTimeSpan") == "AllTime" }
        val images = text.a("Images").mapNotNull { it.obj() }
        fun image(vararg kinds: String) = kinds.firstNotNullOfOrNull { k -> images.firstOrNull { it.s("ImagePurpose") == k }.s("Uri") }?.let(::https)
        val game = Game(
            id = id,
            title = title.trim(),
            poster = image("Poster", "BoxArt"),
            released = realDate(day(market.s("OriginalReleaseDate"))),
            genres = props.a("Categories").mapNotNull { (it as? JsonPrimitive)?.content }.ifEmpty { listOfNotNull(props.s("Category")) }.mapNotNull { CATEGORIES[it] },
            developer = text.s("DeveloperName") ?: text.s("PublisherName"),
            overview = short(text.s("ShortDescription") ?: text.s("ProductDescription")),
            rating = usage.d("AverageRating")?.takeIf { it > 0 },
            votes = usage.i("RatingCount") ?: 0,
            age = market.a("ContentRatings").mapNotNull { it.obj() }.firstOrNull { it.s("RatingSystem") == "DJCTQ" }.s("RatingId")?.let(::age),
            xboxOne = "ConsoleGen8" in gen,
            price = price,
            fullPrice = full,
            until = if (price != null && full != null && price < full) lastDay(public.o("Conditions").s("EndDate")) else null,
            memberPrice = withPass.mapNotNull { it.price() }.filter { it > 0 }.minOrNull()?.takeIf { price != null && it < price },
            passes = if (free) emptyList() else Pass.of(included.flatMap { it.plans() }),
            leavesOn = included.mapNotNull { lastDay(it.o("Conditions").s("EndDate")) }.minOrNull(),
        )
        val details = GameDetails(
            description = text.s("ProductDescription")?.trim(),
            publisher = text.s("PublisherName"),
            screenshots = images.filter { it.s("ImagePurpose") == "Screenshot" }.mapNotNull { it.s("Uri")?.let(::https) }.distinct().take(MAX_SCREENSHOTS),
        )
        return StoreGame(game, details, isGame = isGame(p.s("ProductKind")))
    }

    /** Passe de temporada e expansão são "Durable"; as listas do Game Pass os trazem no meio dos jogos. */
    private fun isGame(kind: String?) = kind == null || kind.equals("Game", true)

    private fun https(uri: String) = if (uri.startsWith("//")) "https:$uri" else uri

    private fun short(text: String?): String? = text?.replace(Regex("\\s+"), " ")?.trim()?.ifEmpty { null }
        ?.let { if (it.length <= OVERVIEW) it else it.take(OVERVIEW).substringBeforeLast(' ') + "…" }

    /** "Livre", "10 anos" ou "DJCTQ:L" viram L, 10… */
    private fun age(text: String): String? = Regex("\\d+").find(text.substringAfter(':'))?.value
        ?: "L".takeIf { text.equals("Livre", true) || text.endsWith(":L") || text.endsWith(":AL") }

    /**
     * Dia no Brasil. Meia-noite UTC não é um horário de verdade: é a loja guardando só o dia, que não pode voltar um.
     */
    internal fun day(utc: String?): String? = utc?.let {
        runCatching {
            val at = OffsetDateTime.parse(it)
            if (at.toLocalTime().toSecondOfDay() == 0) at.toLocalDate() else at.atZoneSameInstant(BRAZIL).toLocalDate()
        }.getOrNull()?.takeIf { d -> d.year < 9000 }?.toString()
    }

    /**
     * Último dia inteiro no Brasil. As promoções acabam às 6h59 da manhã: dizer o dia do fim faria a pessoa perder o preço.
     * Aceita "2027-01-01T09:59:59Z" (catálogo) e "01/07/2027 09:59:59" (lojas: mês primeiro, UTC). O ano 9998 quer dizer "sem fim".
     */
    internal fun lastDay(utc: String?): String? = utc?.let {
        runCatching {
            val at = if ('T' in it) OffsetDateTime.parse(it) else LocalDateTime.parse(it, US_DATE).atOffset(ZoneOffset.UTC)
            at.atZoneSameInstant(BRAZIL).minusHours(12).toLocalDate()
        }.getOrNull()?.takeIf { d -> d.year < 9000 }?.toString()
    }

    /** Datas muito longe são só um lugar guardado na loja. */
    private fun realDate(day: String?): String? = day?.takeIf { it < LocalDate.now().plusYears(3).toString() && it > "1990" }

    private val US_DATE = DateTimeFormatter.ofPattern("MM/dd/yyyy HH:mm:ss")
    private val GAME_PASS = Pass.entries.flatMap { it.productIds }.toSet()
    private const val OVERVIEW = 180
    private const val MAX_SCREENSHOTS = 6

    /** Recursos que interessam a quem joga; o resto é técnico ou não vale para o Xbox. */
    private val FEATURES = setOf(
        "SinglePlayer", "XblLocalMultiPlayer", "XblOnlineMultiPlayer", "XblLocalCoop", "XblOnlineCoop", "SharedSplitScreen",
        "XblCrossPlatformMultiPlayer", "XblCrossPlatformCoop", "Capability4k", "CapabilityHDR", "60fps", "120fps", "RayTracing",
        "ConsoleGen9Optimized", "ConsoleCrossGen", "XPA", "DolbyAtmos", "CapabilityVRR",
    )

    /** O catálogo dá os gêneros em inglês; estes são os nomes que a loja usa em português. */
    private val CATEGORIES = mapOf(
        "Action & adventure" to "Ação e aventura", "Puzzle & trivia" to "Desafios", "Simulation" to "Simulação", "Role playing" to "RPG",
        "Family & kids" to "Família e crianças", "Strategy" to "Estratégia", "Other" to "Outros", "Classics" to "Clássicos",
        "Platformer" to "Plataforma", "Shooter" to "Jogos de tiros", "Card & board" to "Cartas e tabuleiro", "Sports" to "Esportes",
        "Racing & flying" to "Corrida e voo", "Fighting" to "Luta", "Music" to "Música", "Educational" to "Educativo", "Word" to "Palavras",
        "Tools" to "Ferramentas", "Casino" to "Cassino", "Multi-Player Online Battle Arena" to "Arena de batalha online para vários jogadores",
        "Multi-player Online Battle Arena" to "Arena de batalha online para vários jogadores",
    )
}
