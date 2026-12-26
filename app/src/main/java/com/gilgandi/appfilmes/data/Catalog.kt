package com.gilgandi.appfilmes.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.time.LocalDate
import com.gilgandi.appfilmes.widget.NewsWidget
import java.util.concurrent.TimeUnit

/** Se [at] é de antes de esta versão do app ser instalada. Uma versão nova pode mudar os títulos, então não vale o que foi guardado antes. */
private fun Context.beforeUpdate(at: Long): Boolean =
    runCatching { at < packageManager.getPackageInfo(packageName, 0).lastUpdateTime }.getOrDefault(false)

/** Tudo o que o coletor publica. */
data class Published(val releases: DailyCache, val news: List<NewsEvent>, val upcoming: List<Upcoming>, val prices: PlansFile?)

/**
 * Lançamentos, avisos dos salvos e estreias futuras: só vêm do ramo "dados" do repositório, atualizado
 * pelo GitHub Actions (lancamentos.yml). O aparelho guarda uma cópia para abrir rápido e sem internet
 * e nunca monta a lista por conta própria.
 */
class ReleasesRepository(private val context: Context) {
    private val dir = context.filesDir
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun readCache(): Published? {
        val releases = read(RELEASES, ::decodeReleases) ?: return null
        return Published(releases, read(NEWS, ::decodeNews).orEmpty(), read(UPCOMING, ::decodeUpcoming).orEmpty(), read(PLANS, ::decodePlans))
    }

    private fun decodeReleases(text: String): DailyCache? = json.decodeFromString(DailyCache.serializer(), text).takeIf { it.version == VERSION }
    private fun decodeNews(text: String): List<NewsEvent>? = json.decodeFromString(NewsFile.serializer(), text).takeIf { it.version == VERSION }?.events
    private fun decodeUpcoming(text: String): List<Upcoming>? = json.decodeFromString(UpcomingFile.serializer(), text).takeIf { it.version == VERSION }?.items

    private fun decodePlans(text: String): PlansFile? = json.decodeFromString(PlansFile.serializer(), text).takeIf { it.version == VERSION }

    private fun <T> read(name: String, decode: (String) -> T?): T? =
        runCatching { File(dir, name).takeIf { it.exists() }?.let { decode(it.readText()) } }.getOrNull()

    private fun write(name: String, text: String) {
        val tmp = File(dir, "$name.tmp")
        tmp.writeText(text)
        tmp.renameTo(File(dir, name))
    }

    /** [force] = busca de novo mesmo que a cópia do aparelho ainda seja recente. Sem resposta, a cópia continua valendo. */
    suspend fun load(force: Boolean): Published = withContext(Dispatchers.IO) {
        lock.withLock { // o app, o widget e a notificação diária usam os mesmos arquivos
            val cached = readCache()
            val savedAt = File(dir, RELEASES).lastModified()
            val recent = System.currentTimeMillis() - savedAt < RECHECK_MS && !context.beforeUpdate(savedAt)
            // Sem os preços das assinaturas ou as dublagens (cópia de uma versão antiga), a lista sairia incompleta.
            if (!force && cached != null && cached.prices != null && File(dir, DUBS).exists() && recent) return@withLock cached
            val text = try {
                download(RELEASES)
            } catch (e: java.io.IOException) {
                throw ApiException("Sem conexão com o GitHub. Verifique a internet.")
            }
            ensureActive()
            val releases = runCatching { decodeReleases(text) }.getOrNull()
                ?: throw ApiException("A lista ainda está sendo preparada para esta versão do app. Tente em alguns minutos.")
            // Os outros são complementos: se um falhar, fica o que já se tinha.
            val news = extra(NEWS, ::decodeNews) ?: cached?.news.orEmpty()
            val upcoming = extra(UPCOMING, ::decodeUpcoming) ?: cached?.upcoming.orEmpty()
            val prices = publishedPrices(cached?.prices)
            extra(DUBS) { json.decodeFromString(DubsFile.serializer(), it) } // quem lê é o AudioRepository
            write(RELEASES, text)
            SavedRepository(context).refresh(releases.items, news)
            NewsWidget.refresh(context)
            Published(releases, news, upcoming, prices)
        }
    }

    /** Os preços publicados, a não ser que a pessoa tenha consultado outros depois. */
    private fun publishedPrices(local: PlansFile?): PlansFile? {
        val published = runCatching { decodePlans(download(PLANS)) }.getOrNull()
        return PlanPrices.newer(local, published)?.also { if (it != local) write(PLANS, json.encodeToString(PlansFile.serializer(), it)) }
    }

    /** Consulta os preços agora, sem esperar a consulta mensal. */
    suspend fun refreshPrices(jw: JustWatchApi): PlansFile = withContext(Dispatchers.IO) {
        lock.withLock {
            val known = publishedPrices(read(PLANS, ::decodePlans))?.takeIf { it.checkedAt.isNotEmpty() }
                ?: throw ApiException("Sem conexão com o GitHub. Verifique a internet.")
            val checked = CheckedPrices(known.checkedAt, known.plans.filter { it.checkedAt != null })
            PlanPrices(jw).fetch(checked, VERSION, LocalDate.now()).also { write(PLANS, json.encodeToString(PlansFile.serializer(), it)) }
        }
    }

    private fun <T> extra(name: String, decode: (String) -> T?): T? = runCatching {
        val text = download(name)
        decode(text)?.also { write(name, text) }
    }.getOrNull()

    private fun download(name: String): String =
        client.newCall(Request.Builder().url(BASE + name).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw ApiException("O GitHub respondeu HTTP ${resp.code}. Tente de novo mais tarde.")
            resp.body?.string().orEmpty()
        }

    companion object {
        const val DUBS = "dublagens.json"
        private const val VERSION = ReleaseFetcher.CACHE_VERSION
        private const val BASE = "https://raw.githubusercontent.com/GilGandi/cineradar/dados/"
        private const val RELEASES = "lancamentos.json"
        private const val NEWS = "avisos.json"
        private const val UPCOMING = "embreve.json"
        private const val PLANS = "planos.json"
        private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        private const val RECHECK_MS = 60 * 60 * 1000L
        private val lock = Mutex()
    }
}

// ---------------- Populares ----------------

/**
 * Ranking dos mais populares no Brasil, pedido ao JustWatch quando a aba abre. A última cópia fica no
 * aparelho e continua valendo sem internet.
 */
class ChartsRepository(private val jw: JustWatchApi, private val context: Context) {
    private val dir = File(context.filesDir, "populares").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun file(type: SearchType, span: String) = File(dir, "${type.name}-$span.json")

    suspend fun cached(type: SearchType, span: String): Chart? = withContext(Dispatchers.IO) {
        runCatching { json.decodeFromString(Chart.serializer(), file(type, span).readText()) }.getOrNull()
    }

    fun isFresh(type: SearchType, span: String): Boolean =
        file(type, span).lastModified().let { System.currentTimeMillis() - it < TTL_MS && !context.beforeUpdate(it) }

    suspend fun load(type: SearchType, span: String): Chart {
        val chart = jw.chart(type.objectTypes.single(), span)
        if (chart.entries.isEmpty()) throw ApiException("O JustWatch não mandou o ranking. Tente de novo mais tarde.")
        withContext(Dispatchers.IO) {
            runCatching {
                val tmp = File(dir, "${type.name}-$span.tmp")
                tmp.writeText(json.encodeToString(Chart.serializer(), chart))
                tmp.renameTo(file(type, span))
            }
        }
        return chart
    }

    private companion object {
        const val TTL_MS = 3 * 60 * 60 * 1000L
    }
}

// ---------------- Espaço infantil e gêneros ----------------

/** Os mais populares de um gênero, ou os desenhos infantis. */
@kotlinx.serialization.Serializable
data class SpaceTitles(val movies: List<Title>, val shows: List<Title>)

/** A última cópia de cada tela fica no aparelho e continua valendo sem internet. [genre] nulo = infantil. */
class SpacesRepository(private val jw: JustWatchApi, private val context: Context) {
    private fun file(genre: String?) = File(context.filesDir, if (genre == null) "infantil.json" else "genero-$genre.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun cached(genre: String?): SpaceTitles? = withContext(Dispatchers.IO) {
        runCatching { json.decodeFromString(SpaceTitles.serializer(), file(genre).readText()) }.getOrNull()
    }

    fun isFresh(genre: String?): Boolean = file(genre).lastModified().let { System.currentTimeMillis() - it < TTL_MS && !context.beforeUpdate(it) }

    suspend fun load(genre: String?): SpaceTitles = coroutineScope {
        val (movies, shows) = listOf("MOVIE", "SHOW").map { async { if (genre == null) jw.kids(it) else jw.popular(it, genre) } }.awaitAll()
        if (movies.isEmpty() && shows.isEmpty()) throw ApiException("O JustWatch não mandou os títulos. Tente de novo mais tarde.")
        SpaceTitles(movies, shows).also {
            withContext(Dispatchers.IO) {
                runCatching {
                    val tmp = File(file(genre).path + ".tmp")
                    tmp.writeText(json.encodeToString(SpaceTitles.serializer(), it))
                    tmp.renameTo(file(genre))
                }
            }
        }
    }

    private companion object {
        const val TTL_MS = 12 * 60 * 60 * 1000L
    }
}

// ---------------- Busca avançada ----------------

enum class SearchType(val label: String, val objectTypes: List<String>) {
    BOTH("Filmes e séries", emptyList()),
    MOVIE("Filmes", listOf("MOVIE")),
    SHOW("Séries", listOf("SHOW")),
}

/**
 * [pooled] = o app pega os mais populares que passam nos filtros e ordena no aparelho
 * (a ordem do JustWatch traz títulos obscuros, e "recentes" começa em 2099).
 */
enum class SortBy(val label: String, val heading: String, val pooled: Boolean) {
    POPULAR("Populares", "Populares no Brasil", false),
    RATING("Melhor nota IMDb", "Melhores notas no IMDb", true),
    NEWEST("Mais recentes", "Estreias mais recentes", true),
    SEASONS("Mais temporadas", "Séries com mais temporadas", true),
}

data class SearchFilters(
    val query: String = "",
    val type: SearchType = SearchType.BOTH,
    val genres: Set<String> = emptySet(), // códigos do JustWatch
    val matchAll: Boolean = true, // todos os gêneros juntos (true) ou qualquer um (false)
    val hideKids: Boolean = true,
    val dubbed: Boolean = false,
    // Todos os filtros numéricos são "a partir de" (maior ou igual).
    val yearFrom: Int? = null,
    val seasonsMin: Int? = null,
    val minImdb: Double? = null,
    val sort: SortBy = SortBy.POPULAR,
) {
    val isEmpty: Boolean
        get() = query.isBlank() && genres.isEmpty() && yearFrom == null &&
            !seasonsActive && minImdb == null && !dubbed && type == SearchType.BOTH

    /** Quem digita um nome já sabe o que quer: "Ocultar infantis" só vale para explorar. */
    val hidingKids: Boolean get() = hideKids && query.isBlank() && "ani" !in genres

    /** Filtro de temporadas só vale quando séries estão ligadas. */
    val seasonsActive: Boolean get() = seasonsMin != null && type != SearchType.MOVIE

    /** Filtros que o JustWatch não faz: aplicados no aparelho. */
    fun matchesLocally(t: Title): Boolean {
        if (matchAll && genres.size > 1 && !genres.all { it in t.genreCodes }) return false
        if (hidingKids && t.isKids) return false
        if (dubbed && !t.portugueseAudio) return false
        if (seasonsActive) {
            if (t.kind == Kind.MOVIE) return false // "3 temporadas ou mais" não inclui filmes
            val n = t.totalSeasons ?: return false
            if (n < seasonsMin!!) return false
        }
        if (minImdb != null && (t.imdbScore ?: 0.0) < minImdb) return false
        if (sort == SortBy.SEASONS && t.kind == Kind.MOVIE) return false
        return true
    }
}

/**
 * Busca com cache no aparelho: a mesma busca (mesmos filtros e página) nas últimas
 * [TTL_MS] horas volta na hora, sem internet. Páginas são pedidas em paralelo.
 */
class SearchEngine(private val jw: JustWatchApi, context: Context, private val withAudio: (Title) -> Title) {
    @kotlinx.serialization.Serializable
    data class Result(val items: List<Title>, val nextOffset: Int, val hasMore: Boolean)

    @kotlinx.serialization.Serializable
    private data class Cached(val at: Long, val result: Result)

    private val dir = File(context.cacheDir, "busca").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val memory = java.util.concurrent.ConcurrentHashMap<String, Cached>()

    private fun key(f: SearchFilters, offset: Int): String = listOf(
        f.query.trim().lowercase(), f.type, f.genres.sorted(), f.matchAll, f.hideKids, f.dubbed,
        f.yearFrom, f.seasonsMin.takeIf { f.seasonsActive }, f.minImdb, f.sort, offset, CACHE_VERSION,
    ).joinToString("|")

    /** Resultado guardado, se ainda estiver válido. */
    fun cached(f: SearchFilters, offset: Int): Result? {
        val k = key(f, offset)
        val now = System.currentTimeMillis()
        memory[k]?.takeIf { now - it.at < TTL_MS }?.let { return it.result.known() }
        val file = File(dir, k.hashCode().toUInt().toString(16) + ".json")
        val c = runCatching { json.decodeFromString(Cached.serializer(), file.readText()) }.getOrNull()
            ?.takeIf { now - it.at < TTL_MS } ?: return null
        memory[k] = c
        return c.result.known()
    }

    /** O áudio da Netflix pode ter chegado depois de a busca ser guardada. */
    private fun Result.known() = copy(items = items.map(withAudio))

    private fun store(f: SearchFilters, offset: Int, r: Result) {
        val k = key(f, offset)
        val c = Cached(System.currentTimeMillis(), r)
        memory[k] = c
        runCatching { File(dir, k.hashCode().toUInt().toString(16) + ".json").writeText(json.encodeToString(Cached.serializer(), c)) }
    }

    suspend fun search(f: SearchFilters, offset: Int, want: Int = 20): Result {
        cached(f, offset)?.let { return it }
        val (r, complete) = fetch(f, offset, want)
        if (complete) store(f, offset, r) // resultado com página faltando não fica 12 h no cache
        return r
    }

    /** "Recarregar tudo": esquece as buscas guardadas. */
    fun clear() {
        memory.clear()
        dir.listFiles()?.forEach { it.delete() }
    }

    init {
        // Apaga do disco buscas vencidas para a pasta não crescer para sempre.
        val now = System.currentTimeMillis()
        dir.listFiles()?.filter { now - it.lastModified() > TTL_MS }?.forEach { it.delete() }
    }

    private suspend fun fetch(f: SearchFilters, offset: Int, want: Int): Pair<Result, Boolean> = coroutineScope {
        val typed = f.query.isNotBlank()
        val today = LocalDate.now()
        val objectTypes = if (f.sort == SortBy.SEASONS || f.seasonsActive) listOf("SHOW") else f.type.objectTypes
        // Ordenação local: junta um "bolo" dos populares e ordena aqui, sem paginação.
        val pooled = f.sort.pooled
        if (pooled && offset > 0) return@coroutineScope Result(emptyList(), offset, false) to true
        // Explorando pela nota, pula o que é fraco. Com nome digitado, só ordena.
        val imdbMin = f.minImdb ?: if (f.sort == SortBy.RATING && !typed) 7.0 else null
        val recent = f.sort == SortBy.NEWEST

        suspend fun page(off: Int) = jw.search(
            query = f.query,
            objectTypes = objectTypes,
            genres = f.genres.toList(),
            excludeGenres = emptyList(),
            yearMin = f.yearFrom ?: if (recent && !typed) today.year - 1 else null,
            yearMax = if (recent) today.year else null,
            imdbMin = imdbMin,
            sortBy = "POPULAR",
            offset = off,
        )
        fun keep(list: List<Title>) = list.map(withAudio).filter { t ->
            f.matchesLocally(t) && when (f.sort) {
                SortBy.RATING -> typed || (t.imdbVotes ?: 0) >= MIN_VOTES
                SortBy.NEWEST -> t.available && t.releaseDate != null && t.releaseDate!! <= today.toString()
                else -> true
            }
        }
        // Uma falha passageira não pode sumir com 40 títulos: tenta duas vezes.
        suspend fun tryPage(off: Int) = runCatching { page(off) }.recoverCatching { e ->
            if (e is kotlinx.coroutines.CancellationException) throw e
            page(off)
        }

        val out = mutableListOf<Title>()
        var off = offset
        var more = true
        var failure: Throwable? = null
        // Primeira leva em paralelo: 8 páginas no modo "bolo", 2 no normal. Para na primeira que falhar,
        // e "carregar mais" recomeça dela.
        val first = if (pooled) 8 else 2
        val pages = (0 until first).map { i -> async { tryPage(offset + i * 40) } }.awaitAll()
        ensureActive()
        for (r in pages) {
            val p = r.getOrElse { failure = it; null } ?: break
            out += keep(p.titles)
            more = p.hasMore
            off += 40
        }
        if (off == offset) throw failure!!
        // Normal: se os filtros locais cortaram muito, busca mais algumas páginas.
        var tries = 0
        while (!pooled && failure == null && out.size < want && more && tries < 8) {
            val p = tryPage(off).getOrElse { failure = it; null } ?: break
            out += keep(p.titles)
            more = p.hasMore
            off += 40
            tries++
        }
        ensureActive()
        val unique = out.distinctBy { it.jwId }
        val result = when (f.sort) {
            SortBy.RATING -> Result(unique.sortedByDescending { it.imdbScore ?: 0.0 }, off, false)
            SortBy.SEASONS -> Result(unique.sortedByDescending { it.totalSeasons ?: 0 }, off, false)
            SortBy.NEWEST -> Result(unique.sortedByDescending { it.releaseDate }, off, false)
            SortBy.POPULAR -> Result(unique, off, more)
        }
        result to (failure == null)
    }

    companion object {
        const val TTL_MS = 12 * 60 * 60 * 1000L
        const val CACHE_VERSION = 8
        private const val MIN_VOTES = 1000
    }
}

// ---------------- Salvos ----------------

/**
 * [episodes] = episódios de cada temporada e [seen] = até qual a pessoa já viu, para séries.
 */
@kotlinx.serialization.Serializable
data class SavedItem(
    val title: Title,
    val savedAt: Long,
    val watched: Boolean = false,
    val episodes: Map<Int, Int> = emptyMap(),
    val seen: Map<Int, Int> = emptyMap(),
) {
    val seenCount: Int get() = seen.values.sum()
    val left: Int get() = episodes.entries.sumOf { (s, n) -> (n - (seen[s] ?: 0)).coerceAtLeast(0) }

    /** Próximo episódio a ver: temporada e número. Nulo = nada marcado ou tudo visto. */
    val next: Pair<Int, Int>?
        get() = if (seenCount == 0) null
        else episodes.toSortedMap().entries.firstOrNull { (s, n) -> (seen[s] ?: 0) < n }?.let { it.key to (seen[it.key] ?: 0) + 1 }
}

/** Troca a contagem de episódios. Uma série já toda vista volta para "Para ver" se ganhou episódios. */
fun SavedItem.withEpisodes(counts: Map<Int, Int>): SavedItem {
    val new = copy(episodes = counts)
    return if (watched && seen.isNotEmpty() && new.left > 0) new.copy(watched = false) else new
}

/** Títulos salvos pela pessoa, guardados no aparelho. */
class SavedRepository(context: Context) {
    private val file = File(context.filesDir, "salvos.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val type = kotlinx.serialization.builtins.ListSerializer(SavedItem.serializer())

    fun load(): List<SavedItem> = synchronized(LOCK) {
        runCatching { if (file.exists()) json.decodeFromString(type, file.readText()) else emptyList() }.getOrDefault(emptyList())
    }

    /** Lê, muda e grava de uma vez: o app e a notificação podem mexer ao mesmo tempo. */
    fun update(change: (List<SavedItem>) -> List<SavedItem>): List<SavedItem> = synchronized(LOCK) {
        val old = load()
        val new = change(old)
        if (new != old) {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(type, new))
            tmp.renameTo(file)
        }
        new
    }

    /** Atualiza notas, áudio e plataformas dos salvos com o que o repositório publicou. */
    fun refresh(releases: List<Title>, news: List<NewsEvent>) = update { list -> list.map { it.refreshed(releases, news) } }

    private companion object {
        val LOCK = Any()
    }
}

/** O salvo com os dados novos que aparecerem para ele nos lançamentos e nos avisos. */
fun SavedItem.refreshed(releases: List<Title>, news: List<NewsEvent>): SavedItem {
    val fresh = releases.filter { it.detailsId == title.jwId }.maxByOrNull { it.season ?: 0 }
    var t = title
    if (fresh != null) t = t.copy(
        title = fresh.title,
        originalTitle = fresh.originalTitle ?: t.originalTitle,
        genres = fresh.genres,
        genreCodes = fresh.genreCodes,
        totalSeasons = maxOf(fresh.totalSeasons ?: 0, t.totalSeasons ?: 0).takeIf { it > 0 },
        imdbScore = fresh.imdbScore ?: t.imdbScore,
        imdbVotes = fresh.imdbVotes ?: t.imdbVotes,
        tomatoMeter = fresh.tomatoMeter ?: t.tomatoMeter,
        offers = fresh.offers,
    )
    // Avisos trazem as ofertas de títulos antigos, que não entram na lista de lançamentos.
    else news.firstOrNull { it.id == title.jwId && it.kind != NewsKind.PRICE && it.offers.isNotEmpty() }?.let { t = t.copy(offers = it.offers) }
    // Temporada nova de uma série acompanhada entra na conta do que falta ver.
    val season = fresh?.season
    val total = fresh?.episodes
    if (episodes.isEmpty() || season == null || total == null) return copy(title = t)
    return copy(title = t).withEpisodes(episodes + (season to total))
}

// ---------------- Preferências ----------------

/** Escolhas que valem na próxima vez que o app abrir. */
class Prefs(context: Context) {
    private val p = context.getSharedPreferences("preferencias", Context.MODE_PRIVATE)

    fun get(key: String, default: String): String = p.getString(key, null) ?: default
    fun put(key: String, value: String) = p.edit().putString(key, value).apply()

    /** Lembretes de "Em breve": id do título -> estreia. */
    var reminders: Map<String, Upcoming>
        get() = runCatching { json.decodeFromString(type, get(REMINDERS, "{}")) }.getOrDefault(emptyMap())
        set(v) = put(REMINDERS, json.encodeToString(type, v))

    /** Lembretes de jogos: código do jogo -> como ele estava na lista. */
    var gameReminders: Map<String, com.gilgandi.appfilmes.games.Game>
        get() = runCatching { json.decodeFromString(gamesType, get(GAME_REMINDERS, "{}")) }.getOrDefault(emptyMap())
        set(v) = put(GAME_REMINDERS, json.encodeToString(gamesType, v))

    private companion object {
        const val REMINDERS = "lembretes"
        const val GAME_REMINDERS = "lembretes_jogos"
        val gamesType = kotlinx.serialization.builtins.MapSerializer(kotlinx.serialization.serializer<String>(), com.gilgandi.appfilmes.games.Game.serializer())
        val json = Json { ignoreUnknownKeys = true }
        val type = kotlinx.serialization.builtins.MapSerializer(kotlinx.serialization.serializer<String>(), Upcoming.serializer())
    }
}
