package com.gilgandi.appfilmes.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gilgandi.appfilmes.data.Missing
import com.gilgandi.appfilmes.data.ApiException
import com.gilgandi.appfilmes.data.AudioRepository
import com.gilgandi.appfilmes.data.Chart
import com.gilgandi.appfilmes.data.ChartEntry
import com.gilgandi.appfilmes.data.ChartsRepository
import com.gilgandi.appfilmes.data.CostCalculator
import com.gilgandi.appfilmes.data.Costs
import com.gilgandi.appfilmes.data.JustWatchApi
import com.gilgandi.appfilmes.data.SpaceTitles
import com.gilgandi.appfilmes.data.SpacesRepository
import com.gilgandi.appfilmes.data.Kind
import com.gilgandi.appfilmes.data.Plan
import com.gilgandi.appfilmes.data.PlansFile
import com.gilgandi.appfilmes.data.Prefs
import com.gilgandi.appfilmes.data.Published
import com.gilgandi.appfilmes.data.Quota
import com.gilgandi.appfilmes.data.ReleaseFeed
import com.gilgandi.appfilmes.data.ReleasesRepository
import com.gilgandi.appfilmes.data.SavedItem
import com.gilgandi.appfilmes.data.SavedRepository
import com.gilgandi.appfilmes.data.SearchEngine
import com.gilgandi.appfilmes.data.SearchFilters
import com.gilgandi.appfilmes.data.SearchType
import com.gilgandi.appfilmes.data.Title
import com.gilgandi.appfilmes.data.Upcoming
import com.gilgandi.appfilmes.data.withEpisodes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

enum class Tab { NEW, SOON, POPULAR, SEARCH, SAVED }

/** O que a aba Lançamentos mostra: uma escolha por vez. */
enum class Section(val label: String) {
    ARRIVALS("Estreias"), MOVIES("Filmes"), SHOWS("Séries"), EPISODES("Episódios");

    fun has(t: Title): Boolean = when (this) {
        ARRIVALS -> t.episodeAt == null
        MOVIES -> t.kind == Kind.MOVIE
        SHOWS -> t.kind != Kind.MOVIE && t.episodeAt == null
        EPISODES -> t.episodeAt != null
    }
}

/** O que a aba Salvos mostra. */
enum class SavedView { TO_WATCH, WATCHED, FOR_YOU }

/** Período mostrado nos lançamentos, contando hoje. */
enum class Period(val label: String, val days: Int, val text: String, val chartSpan: String) {
    DAY("Hoje", 1, "hoje", "DAILY"),
    WEEK("7 dias", 7, "nos últimos 7 dias", "WEEKLY"),
    MONTH("${ReleaseFeed.DAYS} dias", ReleaseFeed.DAYS, "nos últimos ${ReleaseFeed.DAYS} dias", "MONTHLY");

    /** As datas que o período cobre: "Últimos 30 dias, de 24/11 a 23/12". */
    fun range(today: LocalDate): String {
        fun short(d: LocalDate) = formatIsoDate(d.toString())!!.take(5)
        return if (this == DAY) "Só hoje, ${short(today)}" else "Últimos $days dias, de ${short(today.minusDays(days - 1L))} a ${short(today)}"
    }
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
    val section: Section = Section.ARRIVALS,
    val dubbedOnly: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    val highlighted: Set<String> = emptySet(), // títulos da notificação tocada: a lista mostra só eles
    val upcoming: List<Upcoming> = emptyList(),
    val reminders: Map<String, Upcoming> = emptyMap(),
    val soonPortuguese: Boolean = true, // "Em breve" só com o que deve ter áudio em português
    val prices: PlansFile? = null, // preço das assinaturas
    val pricesLoading: Boolean = false,
    val pricesError: String? = null,
    // Populares no Brasil
    val chart: Chart? = null, // nulo = ainda não carregou
    val chartType: SearchType = SearchType.MOVIE,
    val chartPeriod: Period = Period.WEEK,
    val chartPortuguese: Boolean = false,
    val chartLoading: Boolean = false,
    val chartError: String? = null,
    // Espaço infantil e telas de gênero
    val space: String? = null, // a que está aberta: o código do gênero ou KIDS
    val spaceVisit: Int = 0, // muda a cada vez que uma abre, para a animação de entrada
    val spaceTitles: SpaceTitles? = null, // nulo = ainda não carregou
    val spaceType: SearchType = SearchType.MOVIE,
    val spacePortuguese: Boolean = true,
    val spaceLoading: Boolean = false,
    val spaceError: String? = null,
    // Busca avançada
    val filters: SearchFilters = SearchFilters(),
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
    val savedView: SavedView = SavedView.TO_WATCH,
    val forYou: List<Title>? = null, // nulo = ainda não buscou
    val forYouLoading: Boolean = false,
    val lastRemoved: Pair<Int, SavedItem>? = null, // para "Desfazer"
    // Áudio da Netflix (Streaming Availability)
    val audioKey: String = "",
    val audioQuota: Quota? = null, // o uso que o serviço informou por último
    val audioKnown: Int = 0, // estreias da Netflix com áudio conhecido
    val siteCount: Pair<Int, Int> = 0 to 0, // páginas da Netflix lidas: com e sem a lista de áudio
    val siteSeen: String = "", // o que mostrava a última página sem áudio
    val wikiCount: Int = 0, // dublados da Netflix segundo a Dublagem Wiki
    val audioMissing: Map<Missing?, Int> = emptyMap(), // as outras, por motivo (nulo = ainda não consultadas)
    val audioLoading: Boolean = false,
    val audioError: String? = null,
) {
    private val released: List<Title> get() = ReleaseFeed.since(all, period.days, LocalDate.now())

    /** Do período, antes de separar por seção e gênero. */
    private val inPeriod: List<Title> get() = released.filter { !dubbedOnly || it.portugueseAudio }

    private fun wanted(t: Title) = section.has(t) && (genre == null || genre in t.genres)

    fun count(s: Section): Int = inPeriod.count(s::has)

    /** Gêneros da seção, dos mais comuns aos mais raros. O escolhido continua ali mesmo sem títulos. */
    val genres: List<String>
        get() = inPeriod.filter(section::has)
            .flatMap { it.genres }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }
            .let { if (genre != null && genre !in it) listOf(genre) + it else it }

    val visible: List<Title>
        get() = (if (highlighted.isNotEmpty()) all.filter { it.jwId in highlighted } else inPeriod.filter(::wanted))
            .sortedWith(ReleaseFeed.arrivalOrder)

    val plans: List<Plan> get() = prices?.plans.orEmpty()

    /** Quanto custa ter tudo o que os filtros mostram. */
    val costs: Costs get() = CostCalculator.costs(visible, plans)

    /** Quantos o "Só dublados" escondeu porque a plataforma não informa o áudio. */
    val unknownAudio: Int
        get() = if (!dubbedOnly) 0 else released.count { wanted(it) && !it.portugueseAudio && !it.languagesKnown }

    /** Último dia com algo na seção, para quando o período escolhido está vazio. */
    val lastDay: Pair<String, Int>?
        get() = all.filter { wanted(it) && (!dubbedOnly || it.portugueseAudio) }
            .groupBy { it.newsAt ?: "" }.maxByOrNull { it.key }?.let { it.key to it.value.size }

    /** O ranking com o filtro de áudio. Cada título mantém o lugar que tem na lista inteira. */
    val popular: List<ChartEntry> get() = chart?.entries.orEmpty().filter { !chartPortuguese || it.title.portugueseAudio }

    val filtered: Boolean get() = dubbedOnly || genre != null

    fun isSaved(id: String): Boolean = saved.any { it.title.jwId == id }
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val jw = JustWatchApi()
    private val repo = ReleasesRepository(app)
    private val prefs = Prefs(app)
    private val engine = SearchEngine(jw, app) { audio.apply(it) }
    private val charts = ChartsRepository(jw, app)
    private val spaces = SpacesRepository(jw, app)
    private val savedRepo = SavedRepository(app)
    private val audio = AudioRepository(app)
    // Detalhes e parecidos já abertos nesta sessão voltam na hora.
    private val detailsCache = object : LinkedHashMap<String, JustWatchApi.Details>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, JustWatchApi.Details>?) = size > 60
    }
    private val similarCache = object : LinkedHashMap<String, List<Title>>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, List<Title>>?) = size > 60
    }
    private var searchJob: Job? = null
    private var loadJob: Job? = null
    private var chartJob: Job? = null
    private var spaceJob: Job? = null

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        fun <T : Enum<T>> List<T>.saved(key: String): T = find { it.name == prefs.get(key, "") } ?: first()
        _state.update {
            it.copy(
                saved = savedRepo.load(),
                period = Period.entries.saved("periodo"),
                section = Section.entries.saved("secao"),
                genre = prefs.get("genero", "").ifEmpty { null },
                dubbedOnly = prefs.get("dublados", "") == "sim",
                filters = SearchFilters(hideKids = prefs.get("infantis", "ocultar") == "ocultar"),
                reminders = currentReminders(),
                soonPortuguese = prefs.get("breve_portugues", "sim") == "sim",
                chartType = if (prefs.get("populares_tipo", "") == SearchType.SHOW.name) SearchType.SHOW else SearchType.MOVIE,
                chartPeriod = Period.entries.find { p -> p.name == prefs.get("populares_periodo", "") } ?: Period.WEEK,
                chartPortuguese = prefs.get("populares_portugues", "") == "sim",
                spacePortuguese = prefs.get("infantil_portugues", "sim") == "sim",
                spaceType = if (prefs.get("genero_tipo", "") == SearchType.SHOW.name) SearchType.SHOW else SearchType.MOVIE,
            )
        }
        repo.readCache()?.let(::show)
        search() // sem filtros: mostra os mais populares
    }

    fun selectTab(tab: Tab) {
        _state.update { it.copy(tab = tab) }
        if (tab == Tab.POPULAR) loadChart()
    }

    fun selectPeriod(p: Period) {
        _state.update { it.copy(period = p, highlighted = emptySet()) }
        prefs.put("periodo", p.name)
    }

    fun selectSection(s: Section) {
        _state.update { it.copy(section = s, highlighted = emptySet()) }
        prefs.put("secao", s.name)
    }

    fun selectGenre(g: String?) {
        _state.update { it.copy(genre = if (it.genre == g) null else g) }
        prefs.put("genero", _state.value.genre.orEmpty())
    }

    fun toggleDubbedOnly() {
        _state.update { it.copy(dubbedOnly = !it.dubbedOnly) }
        prefs.put("dublados", if (_state.value.dubbedOnly) "sim" else "")
    }

    fun toggleSoonPortuguese() {
        _state.update { it.copy(soonPortuguese = !it.soonPortuguese) }
        prefs.put("breve_portugues", if (_state.value.soonPortuguese) "sim" else "nao")
    }

    fun clearNewFilters() {
        if (_state.value.dubbedOnly) toggleDubbedOnly()
        selectGenre(null)
    }

    private fun show(p: Published) = _state.update {
        it.copy(all = p.releases.items, loadedAt = p.releases.loadedAt, upcoming = p.upcoming, prices = p.prices).withAudio()
    }

    /** Botão "Atualizar preços": consulta agora, sem esperar a consulta mensal. */
    fun refreshPrices() {
        if (_state.value.pricesLoading) return
        _state.update { it.copy(pricesLoading = true, pricesError = null) }
        viewModelScope.launch {
            try {
                val prices = repo.refreshPrices(jw)
                _state.update { it.copy(prices = prices, pricesLoading = false) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _state.update { it.copy(pricesLoading = false, pricesError = e.message ?: e.toString()) }
            }
        }
    }

    // ---------------- Áudio da Netflix ----------------

    private var audioJob: Job? = null
    private var recentJob: Job? = null

    /** Põe o áudio já conhecido da Netflix em tudo o que está na tela. */
    private fun UiState.withAudio(): UiState {
        fun List<Title>.known() = map(audio::apply)
        fun DetailsState.known() = copy(
            preview = preview?.let(audio::apply),
            details = details?.let { it.copy(title = audio.apply(it.title)) },
            similar = similar.known(),
        )
        val (known, missing) = audio.summary(all)
        return copy(
            all = all.known(),
            upcoming = upcoming.map(audio::apply),
            chart = chart?.let { c -> c.copy(entries = c.entries.map { it.copy(title = audio.apply(it.title)) }) },
            spaceTitles = spaceTitles?.let { SpaceTitles(it.movies.known(), it.shows.known()) },
            results = results.known(),
            details = details?.known(),
            detailsStack = detailsStack.map { it.known() },
            saved = saved.map { it.copy(title = audio.apply(it.title)) },
            forYou = forYou?.known(),
            audioKey = audio.key,
            audioQuota = audio.quota,
            audioKnown = known,
            audioMissing = missing,
            wikiCount = audio.wikiCount,
            siteCount = audio.siteCount,
            siteSeen = audio.siteSeen,
        )
    }

    /** Busca o áudio que falta nas estreias, no Em breve e no ranking aberto. */
    private fun updateAudio() {
        if (audioJob?.isActive == true) return
        audioJob = viewModelScope.launch {
            _state.update { it.copy(audioLoading = true) }
            val site = audio.readSite(_state.value.all) { _state.update { it.withAudio() } }
            var done: Set<String>
            var failure: ApiException?
            do { // o ranking pode ter mudado enquanto buscava
                val s = _state.value
                val titles = s.all.sortedByDescending { it.newsAt ?: "" } + s.chart?.entries.orEmpty().map { it.title }
                done = titles.map { it.jwId }.toSet()
                failure = audio.update(titles, s.upcoming) { _state.update { it.withAudio() } }
            } while (failure == null && _state.value.chart?.entries.orEmpty().any { it.title.jwId !in done })
            _state.update { it.withAudio().copy(audioLoading = false, audioError = (site ?: failure)?.message) }
            readRecent()
        }
    }

    /** Por último, e sem segurar as outras buscas, as páginas da Netflix dos lançamentos dos últimos dias. */
    private fun readRecent() {
        if (recentJob?.isActive == true) return
        recentJob = viewModelScope.launch {
            val failure = audio.readRecent(_state.value.all) { _state.update { it.withAudio() } } ?: return@launch
            _state.update { it.copy(audioError = failure.message) }
        }
    }

    /** Título aberto: consulta na hora, mesmo que esteja só na busca. */
    private fun updateAudio(t: Title) {
        viewModelScope.launch {
            val site = audio.readSite(listOf(t), asked = true)
            val failure = audio.update(listOf(t), asked = true) ?: site
            _state.update { s -> s.withAudio().let { if (failure != null) it.copy(audioError = failure.message) else it } }
        }
    }

    /** Confere e guarda a chave (vazia = apaga). [onDone] recebe o erro, ou nulo se deu certo. */
    fun saveAudioKey(key: String, onDone: (String?) -> Unit) {
        viewModelScope.launch {
            val error = try {
                audio.saveKey(key)
                null
            } catch (e: ApiException) {
                e.message
            }
            _state.update { it.withAudio().copy(audioError = null) }
            onDone(error)
            if (error == null) updateAudio()
        }
    }

    // ---------------- Notificações e lembretes ----------------

    /** Notificação tocada: mostra os títulos que ela anunciou. */
    fun highlight(ids: Set<String>) = _state.update {
        it.copy(tab = Tab.NEW, space = null, highlighted = ids, details = null, detailsStack = emptyList())
    }

    fun clearHighlight() = _state.update { it.copy(highlighted = emptySet()) }

    /** Abre um título de que só se sabe o id e o nome (notificação ou widget). */
    fun openById(id: String, title: String) {
        val s = _state.value
        val known = s.saved.find { it.title.jwId == id }?.title ?: s.all.find { it.detailsId == id }
        _state.update { it.copy(details = null, detailsStack = emptyList()) }
        open(known ?: Title(jwId = id, kind = if (id.startsWith("tm")) Kind.MOVIE else Kind.SHOW, title = title))
    }

    private fun currentReminders(): Map<String, Upcoming> = prefs.reminders.filterValues { it.day >= LocalDate.now().toString() }

    /** Liga ou desliga o lembrete. Devolve se ficou ligado. */
    fun toggleReminder(u: Upcoming): Boolean {
        val id = u.title.jwId
        val now = prefs.reminders
        val on = id !in now
        prefs.reminders = if (on) now + (id to u) else now - id
        _state.update { it.copy(reminders = currentReminders()) }
        return on
    }

    /** Chamado a cada vez que o app volta à tela. [force] = botão de atualizar: ignora o cache do dia. */
    fun load(force: Boolean) {
        if (!force && loadJob?.isActive == true) return
        loadJob?.cancel()
        _state.update { it.copy(loading = true, error = null) }
        loadJob = viewModelScope.launch {
            try {
                val c = repo.load(force)
                show(c)
                // A carga também atualiza os salvos no disco.
                _state.update { it.copy(loading = false, saved = savedRepo.load(), reminders = currentReminders()).withAudio() }
                updateAudio()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _state.update { it.copy(loading = false, error = e.message ?: e.toString()) }
            }
        }
    }

    // ---------------- Populares ----------------

    fun selectChartType(t: SearchType) {
        if (t == _state.value.chartType) return
        _state.update { it.copy(chartType = t, chart = null) }
        prefs.put("populares_tipo", t.name)
        loadChart()
    }

    fun selectChartPeriod(p: Period) {
        if (p == _state.value.chartPeriod) return
        _state.update { it.copy(chartPeriod = p, chart = null) }
        prefs.put("populares_periodo", p.name)
        loadChart()
    }

    fun toggleChartPortuguese() {
        _state.update { it.copy(chartPortuguese = !it.chartPortuguese) }
        prefs.put("populares_portugues", if (_state.value.chartPortuguese) "sim" else "")
    }

    /** Mostra a cópia do aparelho na hora e pede outra se ela for antiga ou com [force]. */
    fun loadChart(force: Boolean = false) {
        val type = _state.value.chartType
        val span = _state.value.chartPeriod.chartSpan
        chartJob?.cancel()
        _state.update { it.copy(chartLoading = true, chartError = null) }
        chartJob = viewModelScope.launch {
            try {
                val old = _state.value.chart ?: charts.cached(type, span)
                _state.update { it.copy(chart = old).withAudio() }
                if (force || old == null || !charts.isFresh(type, span)) {
                    val new = charts.load(type, span)
                    _state.update { it.copy(chart = new).withAudio() }
                }
                _state.update { it.copy(chartLoading = false) }
                updateAudio()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _state.update { it.copy(chartLoading = false, chartError = e.message ?: e.toString()) }
            }
        }
    }

    // ---------------- Espaço infantil e gêneros ----------------

    /** [code]: o gênero do JustWatch, ou [KIDS]. */
    fun openSpace(code: String) {
        _state.update { it.copy(space = code, spaceVisit = it.spaceVisit + 1, spaceTitles = null) }
        loadSpace()
    }

    fun closeSpace() {
        spaceJob?.cancel()
        _state.update { it.copy(space = null, spaceTitles = null, spaceLoading = false, spaceError = null) }
    }

    fun toggleSpacePortuguese() {
        _state.update { it.copy(spacePortuguese = !it.spacePortuguese) }
        prefs.put("infantil_portugues", if (_state.value.spacePortuguese) "sim" else "nao")
    }

    /** Filmes ou séries, nas telas de gênero. */
    fun selectSpaceType(t: SearchType) {
        _state.update { it.copy(spaceType = t) }
        prefs.put("genero_tipo", t.name)
    }

    /** Mostra a cópia do aparelho na hora e pede outra se ela for antiga ou com [force]. */
    fun loadSpace(force: Boolean = false) {
        val genre = (_state.value.space ?: return).takeIf { it != KIDS }
        spaceJob?.cancel()
        _state.update { it.copy(spaceLoading = true, spaceError = null) }
        spaceJob = viewModelScope.launch {
            try {
                val old = _state.value.spaceTitles ?: spaces.cached(genre)
                _state.update { it.copy(spaceTitles = old).withAudio() }
                if (force || old == null || !spaces.isFresh(genre)) {
                    val new = spaces.load(genre)
                    _state.update { it.copy(spaceTitles = new).withAudio() }
                }
                _state.update { it.copy(spaceLoading = false) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _state.update { it.copy(spaceLoading = false, spaceError = e.message ?: e.toString()) }
            }
        }
    }

    // ---------------- Busca ----------------

    /** Qualquer mudança de filtro já busca (com uma pequena pausa). */
    fun updateFilters(change: (SearchFilters) -> SearchFilters) {
        val nf = change(_state.value.filters)
        prefs.put("infantis", if (nf.hideKids) "ocultar" else "mostrar")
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
        if (cachedDetails != null) updateDetails(id) { it.copy(loading = false, details = cachedDetails.copy(title = audio.apply(cachedDetails.title))) }
        else viewModelScope.launch {
            val r = runCatching { jw.details(id) }.map { d ->
                d.copy(title = audio.apply(ReleaseFeed.withListed(d.title, _state.value.all.filter { it.detailsId == id })))
            }
            r.getOrNull()?.let { d ->
                synchronized(detailsCache) { detailsCache[id] = d }
                refreshSaved(id, d)
            }
            updateDetails(id) { it.copy(loading = false, details = r.getOrNull(), error = r.exceptionOrNull()?.message) }
            r.getOrNull()?.let { updateAudio(it.title) }
        }
        val cachedSimilar = synchronized(similarCache) { similarCache[id] }
        if (cachedSimilar != null) updateDetails(id) { it.copy(similar = cachedSimilar.map(audio::apply)) }
        else viewModelScope.launch {
            val sim = runCatching { similarTo(id) }.getOrDefault(emptyList())
            updateDetails(id) { it.copy(similar = sim.map(audio::apply)) }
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

    private fun updateSaved(change: (List<SavedItem>) -> List<SavedItem>) {
        val list = savedRepo.update(change)
        _state.update { it.copy(saved = list).withAudio() }
    }

    private fun updateItem(id: String, change: (SavedItem) -> SavedItem) =
        updateSaved { list -> list.map { if (it.title.jwId == id) change(it) else it } }

    /** Detalhes abertos trazem dados mais novos que os guardados. */
    private fun refreshSaved(id: String, d: JustWatchApi.Details) =
        updateItem(id) { it.copy(title = d.title).withEpisodes(d.episodeCounts()) }

    private fun JustWatchApi.Details.episodeCounts(): Map<Int, Int> =
        seasons.mapNotNull { s -> s.episodes?.let { s.number to it } }.toMap()

    /** Salva ou tira dos salvos. Temporadas são salvas como a série. */
    fun toggleSave(t: Title) {
        if (_state.value.isSaved(t.detailsId)) removeSaved(t.detailsId) else save(t)
    }

    private fun save(t: Title) {
        val id = t.detailsId
        val d = synchronized(detailsCache) { detailsCache[id] }
        val base = d?.title
            ?: if (t.jwId == id) t
            else t.copy(jwId = id, showJwId = null, kind = Kind.SHOW, season = null, addedAt = null, episodeAt = null)
        val item = SavedItem(base, System.currentTimeMillis(), episodes = d?.episodeCounts().orEmpty())
        updateSaved { list -> if (list.any { it.title.jwId == id }) list else listOf(item) + list }
    }

    /** Marca até que episódio da temporada a pessoa já viu. Quem marca passa a acompanhar a série. */
    fun setSeen(t: Title, season: Int, count: Int) {
        save(t)
        updateItem(t.detailsId) {
            val n = count.coerceIn(0, it.episodes[season] ?: count)
            val new = it.copy(seen = if (n == 0) it.seen - season else it.seen + (season to n))
            new.copy(watched = new.seenCount > 0 && new.left == 0)
        }
    }

    fun toggleWatched(id: String) = updateItem(id) {
        // Quem acompanha por episódio e marca a série inteira viu todos.
        val on = !it.watched
        it.copy(watched = on, seen = if (on && it.seen.isNotEmpty()) it.episodes else it.seen)
    }

    fun removeSaved(id: String) {
        val list = _state.value.saved
        val idx = list.indexOfFirst { it.title.jwId == id }.takeIf { it >= 0 } ?: return
        updateSaved { l -> l.filterNot { it.title.jwId == id } }
        _state.update { it.copy(lastRemoved = idx to list[idx]) }
    }

    /** Desfaz o último "Remover": volta para o mesmo lugar, com o que estava marcado. */
    fun undoRemove() {
        val (idx, item) = _state.value.lastRemoved ?: return
        updateSaved { list ->
            if (list.any { it.title.jwId == item.title.jwId }) list
            else list.toMutableList().apply { add(idx.coerceAtMost(size), item) }
        }
        _state.update { it.copy(lastRemoved = null) }
    }

    /** Salvos ainda não vistos que já dá para ver em algum streaming ("O que ver hoje"). */
    fun watchable(maxMinutes: Int?, genre: String?): List<Title> = _state.value.saved
        .filter { !it.watched && it.title.platforms.isNotEmpty() }.map { it.title }
        .filter { (maxMinutes == null || (it.runtime ?: Int.MAX_VALUE) <= maxMinutes) && (genre == null || genre in it.genres) }

    private var forYouSeeds: List<String>? = null

    /** Sugestões: os parecidos que mais se repetem entre os salvos mais recentes. */
    fun loadForYou() {
        val s = _state.value
        val seeds = s.saved.take(8).map { it.title.jwId }
        if (s.forYouLoading || seeds.isEmpty() || seeds == forYouSeeds) return
        _state.update { it.copy(forYouLoading = true) }
        viewModelScope.launch {
            val lists = seeds.map { id -> async { runCatching { similarTo(id) }.getOrNull() } }.awaitAll()
            forYouSeeds = seeds.takeIf { lists.all { it != null } } // com falha, tenta de novo na próxima
            val ranked = lists.filterNotNull().flatten().filter { it.available }.groupBy { it.jwId }.values
                .sortedWith(compareByDescending<List<Title>> { it.size }.thenByDescending { it.first().imdbScore ?: 0.0 })
                .map { it.first() }.take(40)
            _state.update { it.copy(forYouLoading = false, forYou = ranked.takeIf { lists.any { l -> l != null } }).withAudio() }
        }
    }

    private suspend fun similarTo(id: String): List<Title> =
        synchronized(similarCache) { similarCache[id] } ?: jw.similar(id).filter { it.jwId != id }
            .also { sim -> if (sim.isNotEmpty()) synchronized(similarCache) { similarCache[id] = sim } }

    fun clearLastRemoved() = _state.update { it.copy(lastRemoved = null) }

    fun setSavedView(v: SavedView) {
        _state.update { it.copy(savedView = v) }
        if (v == SavedView.FOR_YOU) loadForYou()
    }

    /** Baixa tudo de novo. A lista guardada só é trocada quando a nova chega. */
    fun clearCache() {
        engine.clear()
        synchronized(detailsCache) { detailsCache.clear() }
        synchronized(similarCache) { similarCache.clear() }
        load(force = true)
        search()
    }
}
