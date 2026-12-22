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
import java.util.concurrent.TimeUnit

/**
 * Lançamentos: a lista fica no ramo "dados" do repositório, atualizada pelo GitHub Actions
 * (lancamentos.yml). O aparelho só guarda uma cópia para abrir rápido e sem internet.
 * Se ela tiver mais de 3 horas ou não responder, o app completa direto do JustWatch.
 */
class ReleasesRepository(context: Context, private val jw: JustWatchApi) {
    private val file = File(context.filesDir, "lancamentos.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun readCache(): DailyCache? = runCatching { if (file.exists()) decode(file.readText()) else null }.getOrNull()

    private fun decode(text: String): DailyCache? =
        json.decodeFromString(DailyCache.serializer(), text).takeIf { it.version == ReleaseFetcher.CACHE_VERSION }

    private fun writeCache(c: DailyCache) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(DailyCache.serializer(), c))
        tmp.renameTo(file)
    }

    /** [force] = busca de novo mesmo que a cópia do aparelho ainda seja recente. */
    suspend fun load(force: Boolean): DailyCache = withContext(Dispatchers.IO) {
        lock.withLock { // o app e a notificação diária usam o mesmo arquivo
            val today = LocalDate.now()
            val cached = readCache()
            val recent = System.currentTimeMillis() - file.lastModified() < RECHECK_MS
            if (!force && cached != null && cached.day == today.toString() && recent) return@withLock cached
            val remote = runCatching { decode(download()) }.getOrNull()
            ensureActive()
            if (remote != null && System.currentTimeMillis() - remote.loadedAt < STALE_MS) {
                writeCache(remote)
                return@withLock remote
            }
            // O agendamento do GitHub às vezes atrasa ou falha: completa o que falta direto do JustWatch.
            val base = listOfNotNull(remote, cached).maxByOrNull { it.loadedAt }
            try {
                ReleaseFetcher(jw).update(base, today).also(::writeCache)
            } catch (e: ApiException) {
                remote?.also(::writeCache) ?: throw e
            }
        }
    }

    private fun download(): String =
        client.newCall(Request.Builder().url(URL).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw ApiException("O repositório respondeu HTTP ${resp.code}.")
            resp.body?.string().orEmpty()
        }

    private companion object {
        const val URL = "https://raw.githubusercontent.com/GilGandi/cineradar/dados/lancamentos.json"
        val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        const val RECHECK_MS = 60 * 60 * 1000L
        const val STALE_MS = 3 * 60 * 60 * 1000L
        val lock = Mutex()
    }
}

// ---------------- Busca avançada ----------------

enum class SearchType(val label: String, val objectTypes: List<String>) {
    BOTH("Filmes e séries", emptyList()),
    MOVIE("Filmes", listOf("MOVIE")),
    SHOW("Séries", listOf("SHOW")),
}

/**
 * [api] = ordenação feita pelo JustWatch. Sem [api], o app pega os mais populares
 * que passam nos filtros e ordena no aparelho (evita títulos obscuros no topo).
 */
enum class SortBy(val label: String, val api: String?) {
    POPULAR("Populares", "POPULAR"),
    RATING("Melhor nota IMDb", null),
    NEWEST("Mais recentes", "RELEASE_YEAR"),
    SEASONS("Mais temporadas", null),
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

    /** Filtro de temporadas só vale quando séries estão ligadas. */
    val seasonsActive: Boolean get() = seasonsMin != null && type != SearchType.MOVIE

    /** Filtros que o JustWatch não faz: aplicados no aparelho. */
    fun matchesLocally(t: Title): Boolean {
        if (matchAll && genres.size > 1 && !genres.all { it in t.genreCodes }) return false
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
class SearchEngine(private val jw: JustWatchApi, context: Context) {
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
        memory[k]?.takeIf { now - it.at < TTL_MS }?.let { return it.result }
        val file = File(dir, k.hashCode().toUInt().toString(16) + ".json")
        val c = runCatching { json.decodeFromString(Cached.serializer(), file.readText()) }.getOrNull()
            ?.takeIf { now - it.at < TTL_MS } ?: return null
        memory[k] = c
        return c.result
    }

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
        // Infantis são filtrados aqui pela classificação indicativa (o JustWatch não sabe fazer isso).
        val hideKids = f.hideKids && "ani" !in f.genres
        val objectTypes = if (f.sort == SortBy.SEASONS || f.seasonsActive) listOf("SHOW") else f.type.objectTypes
        // Ordenação local: junta um "bolo" dos populares e ordena aqui, sem paginação.
        val pooled = f.sort.api == null
        if (pooled && offset > 0) return@coroutineScope Result(emptyList(), offset, false) to true
        // Para nota, exige um mínimo para não trazer títulos com poucos votos.
        val imdbMin = f.minImdb ?: if (f.sort == SortBy.RATING) 7.0 else null

        suspend fun page(off: Int) = jw.search(
            query = f.query,
            objectTypes = objectTypes,
            genres = f.genres.toList(),
            excludeGenres = emptyList(),
            yearMin = f.yearFrom,
            yearMax = null,
            imdbMin = imdbMin,
            sortBy = f.sort.api ?: "POPULAR",
            offset = off,
        )
        fun keep(list: List<Title>) = list.filter { f.matchesLocally(it) && !(hideKids && it.isKids) }

        val out = mutableListOf<Title>()
        var off = offset
        var more = true
        // Primeira leva em paralelo: 8 páginas no modo "bolo", 2 no normal.
        val first = if (pooled) 8 else 2
        val pages = (0 until first).map { i -> async { runCatching { page(offset + i * 40) } } }.awaitAll()
        pages.forEach { r -> r.getOrNull()?.let { p -> out += keep(p.titles); more = p.hasMore } }
        if (pages.all { it.isFailure }) throw pages.first().exceptionOrNull()!!
        off += first * 40
        // Normal: se os filtros locais cortaram muito, busca mais algumas páginas.
        var tries = 0
        var extraFailed = false
        while (!pooled && out.size < want && more && tries < 3) {
            val p = runCatching { page(off) }.getOrNull()
            if (p == null) { extraFailed = true; break }
            out += keep(p.titles)
            more = p.hasMore
            off += 40
            tries++
        }
        val unique = out.distinctBy { it.jwId }
        val result = when (f.sort) {
            SortBy.RATING -> Result(unique.sortedByDescending { it.imdbScore ?: 0.0 }, off, false)
            SortBy.SEASONS -> Result(unique.sortedByDescending { it.totalSeasons ?: 0 }, off, false)
            else -> Result(unique, off, more)
        }
        result to (pages.none { it.isFailure } && !extraFailed)
    }

    companion object {
        const val TTL_MS = 12 * 60 * 60 * 1000L
        const val CACHE_VERSION = 5
    }
}

// ---------------- Salvos ----------------

@kotlinx.serialization.Serializable
data class SavedItem(val title: Title, val savedAt: Long, val watched: Boolean = false)

/** Títulos salvos pela pessoa, guardados no aparelho. */
class SavedRepository(context: Context) {
    private val file = File(context.filesDir, "salvos.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun load(): List<SavedItem> = runCatching {
        if (file.exists()) json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(SavedItem.serializer()), file.readText()) else emptyList()
    }.getOrDefault(emptyList())

    fun save(items: List<SavedItem>) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(kotlinx.serialization.builtins.ListSerializer(SavedItem.serializer()), items))
        tmp.renameTo(file)
    }
}
