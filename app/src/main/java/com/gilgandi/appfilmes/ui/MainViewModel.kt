package com.gilgandi.appfilmes.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gilgandi.appfilmes.data.JustWatchApi
import com.gilgandi.appfilmes.data.Kind
import com.gilgandi.appfilmes.data.ReleaseFeed
import com.gilgandi.appfilmes.data.ReleasesRepository
import com.gilgandi.appfilmes.data.SavedItem
import com.gilgandi.appfilmes.data.SavedRepository
import com.gilgandi.appfilmes.data.SearchEngine
import com.gilgandi.appfilmes.data.SearchFilters
import com.gilgandi.appfilmes.data.Title
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

enum class Tab { NEW, SEARCH, SAVED }

/** Período mostrado nos lançamentos, contando hoje. */
enum class Period(val label: String, val days: Int, val text: String) {
    DAY("Hoje", 1, "hoje"),
    WEEK("Semana", 7, "nos últimos 7 dias"),
    MONTH("Mês", ReleaseFeed.DAYS, "nos últimos 30 dias"),
}

data class DetailsState(
    val jwId: String,
    val preview: Title? = null, // o que já se sabe enquanto carrega
    val loading: Boolean = true,
    val details: JustWatchApi.Details? = null,
    val error: String? = null,
    val similar: List<Title> = emptyList(),
)

data class UiState(
    val tab: Tab = Tab.NEW,
    // Lançamentos (cache diário) e filtros locais
    val all: List<Title> = emptyList(),
    val loadedAt: Long? = null,
    val period: Period = Period.DAY,
    val genre: String? = null,
    val showMovies: Boolean = true,
    val showSeries: Boolean = true,
    val dubbedOnly: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    // Busca avançada
    val filters: SearchFilters = SearchFilters(),
    val filtersOpen: Boolean = true,
    val searching: Boolean = false,
    val refreshing: Boolean = false, // nova busca (não "carregar mais"): a lista atual está desatualizada
    val results: List<Title> = emptyList(),
    val searched: Boolean = false,
    val nextOffset: Int = 0,
    val hasMore: Boolean = false,
    val searchError: String? = null,
    val searchErrorOnMore: Boolean = false, // falhou só o "carregar mais": a lista continua valendo
    val resultsVersion: Int = 0, // muda a cada lista nova (para voltar a grade ao topo)
    // Página de detalhes (com pilha para voltar ao anterior ao abrir um "parecido")
    val details: DetailsState? = null,
    val detailsStack: List<DetailsState> = emptyList(),
    // Salvos
    val saved: List<SavedItem> = emptyList(),
    val showWatched: Boolean = false,
    val lastRemoved: Pair<Int, SavedItem>? = null, // para "Desfazer"
) {
    private val byKind: List<Title>
        get() = ReleaseFeed.since(all, period.days, LocalDate.now()).filter { if (it.kind == Kind.MOVIE) showMovies else showSeries }

    val genres: List<String>
        get() = byKind
            .flatMap { it.genres }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }

    val visible: List<Title>
        get() = byKind.filter { t ->
            (genre == null || genre in t.genres) &&
                (!dubbedOnly || t.portugueseAudio)
        }
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val jw = JustWatchApi()
    private val repo = ReleasesRepository(app, jw)
    private val engine = SearchEngine(jw, app)
    private val savedRepo = SavedRepository(app)
    // Detalhes e parecidos já abertos nesta sessão voltam na hora.
    private val detailsCache = object : LinkedHashMap<String, JustWatchApi.Details>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, JustWatchApi.Details>?) = size > 60
    }
    private val similarCache = object : LinkedHashMap<String, List<Title>>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, List<Title>>?) = size > 60
    }
    private var searchJob: Job? = null
    private var loadJob: Job? = null

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        repo.readCache()?.let { c -> _state.update { it.copy(all = c.items, loadedAt = c.loadedAt) } }
        _state.update { it.copy(saved = savedRepo.load()) }
        search() // sem filtros: mostra os mais populares
    }

    fun selectTab(tab: Tab) = _state.update { it.copy(tab = tab) }
    fun selectPeriod(p: Period) = _state.update { it.copy(period = p, genre = null) }
    fun selectGenre(g: String?) = _state.update { it.copy(genre = if (it.genre == g) null else g) }
    /** Liga/desliga filmes ou séries; pelo menos um fica ligado. */
    fun toggleMovies() = _state.update { if (it.showMovies && !it.showSeries) it else it.copy(showMovies = !it.showMovies, genre = null) }
    fun toggleSeries() = _state.update { if (it.showSeries && !it.showMovies) it else it.copy(showSeries = !it.showSeries, genre = null) }
    fun toggleDubbedOnly() = _state.update { it.copy(dubbedOnly = !it.dubbedOnly) }

    /** Chamado a cada vez que o app volta à tela. [force] = botão de atualizar: ignora o cache do dia. */
    fun load(force: Boolean) {
        if (!force && loadJob?.isActive == true) return
        loadJob?.cancel()
        _state.update { it.copy(loading = true, error = null) }
        loadJob = viewModelScope.launch {
            try {
                val c = repo.load(force)
                _state.update { it.copy(loading = false, all = c.items, loadedAt = c.loadedAt) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _state.update { it.copy(loading = false, error = e.message ?: e.toString()) }
            }
        }
    }

    // ---------------- Busca ----------------

    /** Qualquer mudança de filtro já busca (com uma pequena pausa). */
    fun updateFilters(change: (SearchFilters) -> SearchFilters) {
        val nf = change(_state.value.filters)
        searchJob?.cancel()
        // Busca já feita há pouco: mostra na hora, sem internet.
        engine.cached(nf, 0)?.let { r ->
            _state.update {
                it.copy(filters = nf, results = r.items, nextOffset = r.nextOffset, hasMore = r.hasMore,
                    searched = true, searching = false, refreshing = false, searchError = null,
                    resultsVersion = it.resultsVersion + 1)
            }
            return
        }
        // Já mostra "buscando" durante a pausa, antes da chamada sair.
        _state.update { it.copy(filters = nf, searching = true, refreshing = true, searchError = null) }
        searchJob = viewModelScope.launch {
            delay(350)
            runSearch(reset = true)
        }
    }

    fun onQueryChange(q: String) = updateFilters { it.copy(query = q) }

    fun search() {
        searchJob?.cancel()
        searchJob = viewModelScope.launch { runSearch(reset = true) }
    }

    fun loadMore() {
        val s = _state.value
        if (s.searching || !s.hasMore || s.searchError != null) return
        searchJob = viewModelScope.launch { runSearch(reset = false) }
    }

    /** Botão "Tentar de novo" da busca. */
    fun retrySearch() {
        val s = _state.value
        _state.update { it.copy(searchError = null) }
        if (s.searchErrorOnMore) loadMore() else search()
    }

    fun toggleFilters() = _state.update { it.copy(filtersOpen = !it.filtersOpen) }

    private suspend fun runSearch(reset: Boolean) {
        val s = _state.value
        _state.update { it.copy(searching = true, refreshing = reset, searchError = null, searchErrorOnMore = false) }
        try {
            val r = engine.search(s.filters, if (reset) 0 else s.nextOffset)
            _state.update {
                it.copy(
                    searching = false,
                    refreshing = false,
                    searched = true,
                    results = if (reset) r.items else (it.results + r.items).distinctBy { t -> t.jwId },
                    nextOffset = r.nextOffset,
                    hasMore = r.hasMore,
                    resultsVersion = if (reset) it.resultsVersion + 1 else it.resultsVersion,
                )
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            _state.update { it.copy(searching = false, refreshing = false, searchError = e.message ?: e.toString(), searchErrorOnMore = !reset) }
        }
    }

    // ---------------- Detalhes ----------------

    fun open(t: Title) {
        val id = t.detailsId
        _state.update {
            it.copy(
                details = DetailsState(jwId = id, preview = t),
                detailsStack = it.details?.let { cur -> it.detailsStack + cur } ?: it.detailsStack,
            )
        }
        fetchDetails(id)
    }

    /** Botão "Tentar de novo" nos detalhes. */
    fun retryDetails() {
        val id = _state.value.details?.jwId ?: return
        updateDetails(id) { it.copy(loading = true, error = null) }
        fetchDetails(id)
    }

    private fun fetchDetails(id: String) {
        val cachedDetails = synchronized(detailsCache) { detailsCache[id] }
        if (cachedDetails != null) updateDetails(id) { it.copy(loading = false, details = cachedDetails) }
        else viewModelScope.launch {
            val r = runCatching { jw.details(id) }
            r.getOrNull()?.let { d -> synchronized(detailsCache) { detailsCache[id] = d } }
            updateDetails(id) { it.copy(loading = false, details = r.getOrNull(), error = r.exceptionOrNull()?.message) }
        }
        val cachedSimilar = synchronized(similarCache) { similarCache[id] }
        if (cachedSimilar != null) updateDetails(id) { it.copy(similar = cachedSimilar) }
        else viewModelScope.launch {
            val sim = runCatching { jw.similar(id) }.getOrDefault(emptyList()).filter { s -> s.jwId != id }
            if (sim.isNotEmpty()) synchronized(similarCache) { similarCache[id] = sim }
            updateDetails(id) { it.copy(similar = sim) }
        }
    }

    private fun updateDetails(id: String, change: (DetailsState) -> DetailsState) = _state.update { s ->
        val cur = s.details
        if (cur == null || cur.jwId != id) s else s.copy(details = change(cur))
    }

    /** Voltar: para o título anterior, ou para a lista. */
    fun closeDetails() {
        _state.update { it.copy(details = it.detailsStack.lastOrNull(), detailsStack = it.detailsStack.dropLast(1)) }
        // O anterior pode ter ficado carregando quando saímos dele: busca de novo (quase sempre do cache).
        _state.value.details?.takeIf { it.loading || it.details == null || it.similar.isEmpty() }?.let { fetchDetails(it.jwId) }
    }

    // ---------------- Salvos ----------------

    fun isSaved(id: String) = _state.value.saved.any { it.title.jwId == id }

    /** Salva ou tira dos salvos. Temporadas são salvas como a série. */
    fun toggleSave(ds: DetailsState) {
        val id = ds.jwId
        val list = _state.value.saved
        val newList = if (list.any { it.title.jwId == id }) list.filterNot { it.title.jwId == id }
        else {
            val base = ds.details?.title ?: ds.preview ?: return
            val t = if (base.jwId != id) base.copy(jwId = id, showJwId = null, kind = com.gilgandi.appfilmes.data.Kind.SHOW, season = null, addedAt = null) else base
            listOf(SavedItem(t, System.currentTimeMillis())) + list
        }
        savedRepo.save(newList)
        _state.update { it.copy(saved = newList) }
    }

    fun toggleWatched(id: String) {
        val newList = _state.value.saved.map { if (it.title.jwId == id) it.copy(watched = !it.watched) else it }
        savedRepo.save(newList)
        _state.update { it.copy(saved = newList) }
    }

    fun removeSaved(id: String) {
        val list = _state.value.saved
        val idx = list.indexOfFirst { it.title.jwId == id }.takeIf { it >= 0 } ?: return
        val newList = list.filterNot { it.title.jwId == id }
        savedRepo.save(newList)
        _state.update { it.copy(saved = newList, lastRemoved = idx to list[idx]) }
    }

    /** Desfaz o último "Remover" dos salvos. */
    fun undoRemove() {
        val (idx, item) = _state.value.lastRemoved ?: return
        val list = _state.value.saved
        if (list.any { it.title.jwId == item.title.jwId }) return
        val newList = list.toMutableList().apply { add(idx.coerceAtMost(size), item) }
        savedRepo.save(newList)
        _state.update { it.copy(saved = newList, lastRemoved = null) }
    }

    fun clearLastRemoved() = _state.update { it.copy(lastRemoved = null) }

    fun setShowWatched(v: Boolean) = _state.update { it.copy(showWatched = v) }

    fun clearCache() {
        getApplication<Application>().filesDir.listFiles()?.filter { it.name.startsWith("lancamentos") }?.forEach { it.delete() }
        engine.clear()
        synchronized(detailsCache) { detailsCache.clear() }
        synchronized(similarCache) { similarCache.clear() }
        load(force = true)
        search()
    }
}
