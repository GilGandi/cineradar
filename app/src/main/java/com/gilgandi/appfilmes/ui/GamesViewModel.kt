package com.gilgandi.appfilmes.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gilgandi.appfilmes.data.GamesRepository
import com.gilgandi.appfilmes.data.Prefs
import com.gilgandi.appfilmes.data.SavedGame
import com.gilgandi.appfilmes.games.Game
import com.gilgandi.appfilmes.games.GameDetails
import com.gilgandi.appfilmes.games.GameGroup
import com.gilgandi.appfilmes.games.GameRules
import com.gilgandi.appfilmes.games.GamesFile
import com.gilgandi.appfilmes.games.Pass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Normalizer
import java.time.LocalDate

enum class GameTab(val title: String, val label: String) {
    NEW("Jogos novos", "Estreias"),
    SOON("Jogos em breve", "Em breve"),
    SALES("Promoções", "Promoções"),
    SEARCH("Buscar jogos", "Buscar"),
    SAVED("Jogos salvos", "Salvos"),
}

/** O que a aba Estreias dos jogos mostra. */
enum class GameSection(val label: String) { RELEASES("Lançamentos"), PASS("Entrou no Game Pass"), LEAVING("Sai do Game Pass") }

enum class GameSort(val label: String) {
    VOTES("Mais avaliados"), DISCOUNT("Maior desconto"), CHEAP("Menor preço"), ENDING("Acaba antes"), RATING("Melhor nota"), NEWEST("Mais recentes"),
    JOINED("Entrou por último"), NAME("Nome");

    val order: Comparator<Game>
        get() = when (this) {
            VOTES -> compareByDescending { it.votes }
            DISCOUNT -> compareByDescending<Game> { it.discount }.thenByDescending { it.votes }
            CHEAP -> compareBy<Game> { it.price ?: Double.MAX_VALUE }.thenByDescending { it.votes }
            ENDING -> compareBy<Game> { it.until ?: "9" }.thenByDescending { it.votes }
            // Nota alta com meia dúzia de avaliações não quer dizer muito.
            RATING -> compareByDescending<Game> { it.votes >= MIN_VOTES }.thenByDescending { it.rating ?: 0.0 }.thenByDescending { it.votes }
            NEWEST -> compareByDescending { it.released ?: "" }
            JOINED -> compareByDescending<Game> { it.passSince ?: "" }.thenByDescending { it.votes } // sem data, no fim
            NAME -> compareBy { plain(it.title) }
        }
}

/** Filtro de idioma. "Em português" inclui os dublados. */
enum class GameLanguage(val label: String) {
    ANY("Qualquer idioma"), DUBBED("Dublado"), PORTUGUESE("Em português");

    fun matches(g: Game): Boolean = when (this) {
        ANY -> true
        DUBBED -> g.dubbed
        PORTUGUESE -> g.inPortuguese
    }

    /** Quantos este filtro esconde sem saber o idioma. */
    fun unknownIn(list: List<Game>): Int = if (this == ANY) 0 else list.count { it.languageUnknown }
}

/** Filtros das abas Promoções e Buscar e da tela do Game Pass. */
data class GameFilters(
    val query: String = "",
    val sort: GameSort = GameSort.VOTES,
    val genre: String? = null,
    val maxPrice: Int? = null,
    val pass: Pass? = null, // só Buscar e Game Pass
    val language: GameLanguage = GameLanguage.ANY,
    val wellRated: Boolean = false, // nota 4 ou mais
    val xboxOne: Boolean = false,
) {
    val active: Boolean get() = genre != null || maxPrice != null || pass != null || language != GameLanguage.ANY || wellRated || xboxOne

    fun matches(g: Game): Boolean = (genre == null || genre in g.genres) &&
        (maxPrice == null || g.price?.let { it <= maxPrice } == true) &&
        (pass == null || pass in g.passes) &&
        language.matches(g) &&
        (!wellRated || ((g.rating ?: 0.0) >= 4 && g.votes >= MIN_VOTES)) &&
        (!xboxOne || g.xboxOne)
}

const val MIN_VOTES = 20

/** [similar] vem da loja; se ela não sugere nada, são os do mesmo gênero que o app acompanha ([byGenre]). */
data class OpenGame(
    val game: Game,
    val editions: List<Game> = emptyList(),
    val details: GameDetails? = null,
    val loading: Boolean = true,
    val error: String? = null,
    val similar: List<Game> = emptyList(),
    val byGenre: Boolean = false,
)

/** Resultado da busca na loja inteira, para o texto [query]. [read] = jogos cujo idioma já foi consultado. */
data class StoreResults(val query: String, val games: List<Game> = emptyList(), val loading: Boolean = true, val error: String? = null, val read: Set<String> = emptySet(), val reading: Boolean = false)

data class GamesState(
    val tab: GameTab = GameTab.NEW,
    val games: List<Game> = emptyList(),
    val loadedAt: Long? = null,
    val problems: List<String> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val section: GameSection = GameSection.RELEASES,
    val language: GameLanguage = GameLanguage.ANY, // Estreias
    val known: Boolean = false, // Estreias: só com avaliações ou no Game Pass
    val soonPass: Boolean = false, // Em breve: só o que vai para o Game Pass
    val soonLanguage: GameLanguage = GameLanguage.ANY,
    val sales: GameFilters = GameFilters(),
    val search: GameFilters = GameFilters(),
    val passOpen: Boolean = false, // Tudo do Game Pass
    val pass: GameFilters = GameFilters(),
    val kidsOpen: Boolean = false, // Espaço infantil
    val kidsPortuguese: Boolean = true,
    val store: StoreResults? = null, // Buscar: o que veio da loja
    val saved: List<SavedGame> = emptyList(),
    val reminders: Map<String, Game> = emptyMap(),
    val stack: List<OpenGame> = emptyList(), // jogo aberto; o último é o que aparece
) {
    val open: OpenGame? get() = stack.lastOrNull()
    fun isSaved(id: String) = saved.any { it.game.id == id }

    /** A lista e quantos ficaram de fora porque ninguém informa o idioma. */
    data class Shown(val groups: List<GameGroup>, val unknownLanguage: Int = 0, val hidden: Int = 0)

    fun inSection(s: GameSection, today: LocalDate): List<Game> = when (s) {
        GameSection.RELEASES -> GameRules.releasedSince(games, GameRules.DAYS, today).sortedWith(compareByDescending<Game> { it.released }.thenByDescending { it.votes })
        GameSection.PASS -> GameRules.joinedPassSince(games, GameRules.DAYS, today).sortedWith(compareByDescending<Game> { it.passSince }.thenByDescending { it.votes })
        GameSection.LEAVING -> games.filter { it.leaving && (it.leavesOn == null || it.leavesOn!! >= today.toString()) }.sortedWith(compareBy<Game> { it.leavesOn ?: "9" }.thenByDescending { it.votes })
    }

    fun releases(today: LocalDate): Shown {
        val all = inSection(section, today)
        val known = if (known && section == GameSection.RELEASES) all.filter { it.votes >= MIN_VOTES || it.passes.isNotEmpty() } else all
        return Shown(GameRules.group(known.filter(language::matches)), language.unknownIn(known), all.size - known.size)
    }

    fun soon(today: LocalDate): Shown {
        val all = GameRules.upcoming(games, today).filter { !soonPass || it.passSoon }.sortedWith(compareBy<Game> { it.released ?: "9" }.thenByDescending { it.votes })
        return Shown(GameRules.group(all.filter(soonLanguage::matches)), soonLanguage.unknownIn(all))
    }

    fun onSale(today: LocalDate): Shown = filtered(games.filter { it.onSale(today) && !it.upcoming }, sales)

    fun found(): Shown = filtered(named(games, search.query), search)

    /** O catálogo inteiro do Game Pass, com os filtros da tela dele. */
    fun inPass(today: LocalDate): Shown = filtered(named(GameRules.inPass(games, today), pass.query), pass)

    private fun named(list: List<Game>, query: String): List<Game> {
        val words = plain(query).split(' ').filter { it.isNotEmpty() }
        return if (words.isEmpty()) list else list.filter { g -> plain(g.title).let { t -> words.all { it in t } } }
    }

    /** O que a loja achou e o app não acompanha, na ordem dela. */
    fun foundInStore(): Shown {
        val known = games.mapTo(HashSet()) { it.id }
        val list = store?.games.orEmpty().filter { it.id !in known }
        val any = list.filter(search.copy(language = GameLanguage.ANY)::matches)
        return Shown(GameRules.group(any.filter(search.language::matches)), search.language.unknownIn(any))
    }

    private fun filtered(list: List<Game>, f: GameFilters): Shown {
        val unknown = f.language.unknownIn(list.filter(f.copy(language = GameLanguage.ANY)::matches))
        return Shown(GameRules.group(list.filter(f::matches).sortedWith(f.sort.order)), unknown)
    }

    val genres: List<String> by lazy { genresOf(games) }
    val passGenres: List<String> by lazy { genresOf(games.filter { it.passes.isNotEmpty() }) }

    private fun genresOf(list: List<Game>) = list.flatMap { it.genres }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
}

private val ACCENTS = Regex("\\p{M}+")
private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")

/** Sem acentos nem pontuação, para a busca. */
private fun plain(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(ACCENTS, "").replace("'", "").replace("’", "").replace(NOT_WORD, " ").trim()

class GamesViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = GamesRepository(app)
    private val prefs = Prefs(app)
    private val _state = MutableStateFlow(GamesState())
    val state: StateFlow<GamesState> = _state.asStateFlow()

    /** Se a pessoa está na área de jogos (e não na de filmes e séries). */
    private val _active = MutableStateFlow(prefs.get(AREA, "") == "jogos")
    val active: StateFlow<Boolean> = _active.asStateFlow()
    private var loadJob: Job? = null
    private var storeJob: Job? = null

    /** O que a loja sugeriu para cada jogo já aberto nesta sessão. Só é usado na linha principal. */
    private val suggested = object : LinkedHashMap<String, List<Game>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, List<Game>>) = size > 64
    }

    init {
        _state.update {
            it.copy(
                saved = repo.saved(),
                reminders = prefs.gameReminders,
                section = GameSection.entries.find { s -> s.name == prefs.get("jogos_secao", "") } ?: GameSection.RELEASES,
                language = prefs.get("jogos_idioma", "").let { v ->
                    // Até a 1.11 só havia "Em português".
                    GameLanguage.entries.find { l -> l.name == v } ?: if (prefs.get("jogos_portugues", "") == "sim") GameLanguage.PORTUGUESE else GameLanguage.ANY
                },
                known = prefs.get("jogos_conhecidos", "") == "sim",
                kidsPortuguese = prefs.get("jogos_infantil_portugues", "sim") == "sim",
            )
        }
    }

    /** Os jogos só são baixados por quem abre a área deles. */
    fun setActive(on: Boolean) {
        if (on == _active.value) return
        _active.value = on
        prefs.put(AREA, if (on) "jogos" else "filmes")
        if (on) load(force = false)
    }

    private suspend fun show(f: GamesFile) {
        val today = LocalDate.now()
        val (games, saved) = withContext(Dispatchers.IO) { f.games.map { it.at(today) } to repo.saved() }
        val byId = games.associateBy { it.id }
        _state.update { s ->
            s.copy(
                games = games,
                loadedAt = f.loadedAt,
                problems = f.problems,
                saved = saved.map { it.copy(game = it.game.at(today)) },
                reminders = prefs.gameReminders,
                stack = s.stack.map { o ->
                    val open = byId[o.game.id]?.let { o.copy(game = it, editions = editions(it, games)) } ?: o
                    open.copy(similar = open.similar.map { byId[it.id] ?: it })
                },
            )
        }
    }

    /** As outras edições do mesmo jogo. */
    private fun editions(g: Game, games: List<Game>): List<Game> {
        val base = GameRules.baseTitle(g.title)
        return games.filter { it.id != g.id && GameRules.baseTitle(it.title) == base && (it.developer == null || g.developer == null || it.developer.equals(g.developer, true)) }
            .sortedBy { it.price ?: Double.MAX_VALUE }
    }

    fun load(force: Boolean) {
        if (!_active.value || (!force && loadJob?.isActive == true)) return
        loadJob?.cancel()
        _state.update { it.copy(loading = true, error = null) }
        loadJob = viewModelScope.launch {
            try {
                if (_state.value.games.isEmpty()) withContext(Dispatchers.IO) { repo.readCache() }?.let { show(it) }
                show(repo.load(force))
                _state.update { it.copy(loading = false) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _state.update { it.copy(loading = false, error = e.message ?: e.toString()) }
            }
        }
    }

    fun selectTab(t: GameTab) = _state.update { it.copy(tab = t) }

    fun selectSection(s: GameSection) {
        _state.update { it.copy(section = s) }
        prefs.put("jogos_secao", s.name)
    }

    fun selectLanguage(l: GameLanguage) {
        _state.update { it.copy(language = l) }
        prefs.put("jogos_idioma", l.name)
    }

    fun toggleKnown() {
        _state.update { it.copy(known = !it.known) }
        prefs.put("jogos_conhecidos", if (_state.value.known) "sim" else "")
    }

    fun openKids() = _state.update { it.copy(kidsOpen = true) }
    fun closeKids() = _state.update { it.copy(kidsOpen = false) }

    fun openPass() = _state.update { it.copy(passOpen = true) }
    fun closePass() = _state.update { it.copy(passOpen = false) }
    fun updatePass(change: (GameFilters) -> GameFilters) = _state.update { it.copy(pass = change(it.pass)) }

    fun toggleKidsPortuguese() {
        _state.update { it.copy(kidsPortuguese = !it.kidsPortuguese) }
        prefs.put("jogos_infantil_portugues", if (_state.value.kidsPortuguese) "sim" else "nao")
    }

    fun selectSoonLanguage(l: GameLanguage) = _state.update { it.copy(soonLanguage = l) }
    fun toggleSoonPass() = _state.update { it.copy(soonPass = !it.soonPass) }
    fun updateSales(change: (GameFilters) -> GameFilters) = _state.update { it.copy(sales = change(it.sales)) }
    fun updateSearch(change: (GameFilters) -> GameFilters) {
        _state.update { it.copy(search = change(it.search)) }
        val text = _state.value.search.query.trim()
        if (text != _state.value.store?.query) searchStore(text) else readLanguages()
    }

    /** Procura na loja depois que a pessoa para de digitar. */
    private fun searchStore(text: String) {
        storeJob?.cancel()
        _state.update { it.copy(store = if (text.length < 2) null else StoreResults(text)) }
        if (text.length < 2) return
        storeJob = viewModelScope.launch {
            delay(600)
            val result = try {
                StoreResults(text, withContext(Dispatchers.IO) { repo.search(text) }, loading = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                StoreResults(text, loading = false, error = e.message ?: e.toString())
            }
            _state.update { if (it.store?.query == text) it.copy(store = result) else it }
            readLanguages()
        }
    }

    /** A busca da loja não diz o idioma. Com o filtro ligado, lê a página de cada resultado que o app não acompanha. */
    private fun readLanguages() {
        val s = _state.value
        val store = s.store ?: return
        if (s.search.language == GameLanguage.ANY || store.loading || store.reading) return
        val known = s.games.mapTo(HashSet()) { it.id }
        val ids = store.games.map { it.id }.filter { it !in known && it !in store.read }
        if (ids.isEmpty()) return
        fun change(f: (StoreResults) -> StoreResults) = _state.update { if (it.store?.query == store.query) it.copy(store = f(it.store)) else it }
        change { it.copy(reading = true) }
        storeJob = viewModelScope.launch {
            ids.map { id ->
                launch {
                    val page = try {
                        repo.page(id).game
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        return@launch // fica como não informado
                    }
                    change { r -> r.copy(games = r.games.map { if (it.id == id) it.copy(portuguese = page.portuguese) else it }, read = r.read + id) }
                }
            }.joinAll()
            change { it.copy(reading = false) }
        }
    }

    fun retryStore() = searchStore(_state.value.search.query.trim())

    // ---------------- Jogo aberto ----------------

    fun open(g: Game) {
        _state.update { it.copy(stack = it.stack + OpenGame(g, editions(g, it.games))) }
        fetchDetails(g.id)
    }

    /** De uma notificação: só se sabe o código e o nome. */
    fun openById(id: String, title: String) {
        setActive(true)
        val s = _state.value
        val g = s.games.find { it.id == id } ?: s.saved.find { it.game.id == id }?.game ?: s.reminders[id] ?: Game(id, title)
        _state.update { it.copy(stack = emptyList()) }
        open(g)
    }

    /** Da notificação do Game Pass: abre a lista do que entrou, sem mudar os filtros guardados. */
    fun showPass() {
        setActive(true)
        _state.update { it.copy(tab = GameTab.NEW, kidsOpen = false, passOpen = false, section = GameSection.PASS, language = GameLanguage.ANY, stack = emptyList()) }
    }

    fun retryDetails() {
        val id = _state.value.open?.game?.id ?: return
        updateOpen(id) { it.copy(loading = true, error = null) }
        fetchDetails(id)
    }

    private fun fetchDetails(id: String) {
        viewModelScope.launch {
            try {
                val listed = _state.value.games.any { it.id == id }
                val d = if (listed) repo.details(id) else null
                if (d?.read == true) {
                    updateOpen(id) { it.copy(details = d, loading = false) }
                    return@launch showSimilar(id, suggested[id] ?: suggestions(id))
                }
                updateOpen(id) { it.copy(details = d) }
                // Fora da lista, ou ainda na fila do coletor: lê a página do jogo agora.
                val page = repo.page(id)
                updateOpen(id) { o ->
                    val fresh = page.game
                    // Só a wiki sabe de alguns dublados, e só o coletor sabe o menor preço e quem está saindo.
                    val game = if (listed) o.game.copy(portuguese = fresh.portuguese, passSince = o.game.passSince ?: fresh.passSince.takeIf { o.game.passes.isNotEmpty() })
                    else fresh.copy(wikiPage = o.game.wikiPage, lowest = o.game.lowest, lowestAt = o.game.lowestAt, upcoming = fresh.released?.let { it > LocalDate.now().toString() } == true)
                    o.copy(game = game, details = page.details, loading = false)
                }
                val game = _state.value.stack.find { it.game.id == id }?.game ?: return@launch
                val saved = repo.updateSaved { all -> all.map { if (it.game.id == id) it.copy(game = game) else it } }
                _state.update { it.copy(saved = saved) }
                suggested[id] = page.similar
                showSimilar(id, page.similar)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                updateOpen(id) { it.copy(loading = false, error = e.message ?: e.toString()) }
                showSimilar(id, emptyList())
            }
        }
    }

    /** O que a página do jogo sugere. Sem resposta da loja, nada: a tela continua completa sem isto. */
    private suspend fun suggestions(id: String): List<Game> = try {
        repo.page(id).similar.also { suggested[id] = it }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }

    private suspend fun showSimilar(id: String, fromStore: List<Game>) {
        val s = _state.value
        val g = s.stack.find { it.game.id == id }?.game ?: return
        val (list, byGenre) = withContext(Dispatchers.Default) {
            val similar = GameRules.similar(g, fromStore, s.games, LocalDate.now())
            if (similar.isNotEmpty()) similar to false else GameRules.sameGenre(g, s.games) to true
        }
        updateOpen(id) { it.copy(similar = list, byGenre = byGenre) }
    }

    private fun updateOpen(id: String, change: (OpenGame) -> OpenGame) = _state.update { s -> s.copy(stack = s.stack.map { if (it.game.id == id) change(it) else it }) }

    fun close() = _state.update { it.copy(stack = it.stack.dropLast(1)) }

    // ---------------- Salvos e lembretes ----------------

    fun toggleSave(g: Game) {
        val list = repo.updateSaved { all -> if (all.any { it.game.id == g.id }) all.filterNot { it.game.id == g.id } else listOf(SavedGame(g, System.currentTimeMillis())) + all }
        _state.update { it.copy(saved = list) }
    }

    fun togglePlayed(id: String) {
        val list = repo.updateSaved { all -> all.map { if (it.game.id == id) it.copy(played = !it.played) else it } }
        _state.update { it.copy(saved = list) }
    }

    /** Liga ou desliga o lembrete. Devolve se ficou ligado. */
    fun toggleReminder(g: Game): Boolean {
        val now = prefs.gameReminders
        val on = g.id !in now
        prefs.gameReminders = if (on) now + (g.id to g) else now - g.id
        _state.update { it.copy(reminders = prefs.gameReminders) }
        return on
    }

    private companion object {
        const val AREA = "area"
    }
}
