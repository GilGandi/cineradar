package com.gilgandi.appfilmes.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gilgandi.appfilmes.games.Game
import com.gilgandi.appfilmes.games.GameGroup
import com.gilgandi.appfilmes.games.GameRules
import com.gilgandi.appfilmes.games.Pass
import com.gilgandi.appfilmes.games.Portuguese
import com.gilgandi.appfilmes.notify.DailyNotification
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date

/** A área de jogos de Xbox. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GamesScreen(vm: GamesViewModel, onMovies: () -> Unit, onSettings: () -> Unit, onAbout: () -> Unit, snackbar: SnackbarHostState) {
    val state by vm.state.collectAsStateWithLifecycle()
    val lists = GameTab.entries.associateWith { rememberLazyGridState() }
    val passList = rememberLazyGridState()
    val kidsPosition = rememberKidsPosition()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val message: (String) -> Unit = { msg -> scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(msg) } }
    val remind: (Game) -> Unit = { g ->
        val on = vm.toggleReminder(g)
        message(
            when {
                !on -> "Lembrete desligado"
                !DailyNotification.allowed(context) || !DailyNotification.isOn(context, DailyNotification.Option.ALL) ->
                    "Lembrete salvo. Ative as notificações em Configurações."
                g.released == null -> "O aviso chega no dia em que o jogo sair"
                else -> "Aviso em ${formatIsoDate(g.released)?.take(5)}, às ${DailyNotification.time(context)}"
            },
        )
    }

    // Filtro mudou: a lista volta ao topo. Voltar dos detalhes não conta.
    ToTopOnChange(lists.getValue(GameTab.NEW), listOf(state.section, state.language, state.known))
    ToTopOnChange(lists.getValue(GameTab.SOON), listOf(state.soonPass, state.soonLanguage))
    ToTopOnChange(lists.getValue(GameTab.SALES), state.sales)
    ToTopOnChange(lists.getValue(GameTab.SEARCH), state.search)
    ToTopOnChange(passList, state.pass)

    state.open?.let { open ->
        BackHandler(onBack = vm::close)
        key(open.game.id) {
            GameDetailsScreen(open, state, vm, onRemind = { remind(open.game) }, snackbar = snackbar)
        }
        return
    }
    if (state.kidsOpen) {
        BackHandler(onBack = vm::closeKids)
        KidsGamesScreen(state, vm, kidsPosition)
        return
    }
    if (state.passOpen) {
        BackHandler(onBack = vm::closePass)
        GamePassScreen(state, vm, passList)
        return
    }
    BackHandler(enabled = state.tab != GameTab.NEW) { vm.selectTab(GameTab.NEW) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            AreaTopBar(Area.GAMES, state.tab.title, onArea = { if (it == Area.MOVIES) onMovies() }) {
                IconButton(onClick = { vm.load(force = true) }, enabled = !state.loading) { Icon(Icons.Filled.Refresh, "Atualizar agora") }
                IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Configurações") }
                IconButton(onClick = onAbout) { Icon(Icons.Filled.Info, "Sobre") }
            }
        },
        bottomBar = {
            NavigationBar {
                GameTab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = state.tab == t,
                        onClick = { vm.selectTab(t) },
                        icon = {
                            Icon(
                                when (t) {
                                    GameTab.NEW -> Icons.Filled.Star
                                    GameTab.SOON -> Icons.Filled.DateRange
                                    GameTab.SALES -> Icons.Filled.ShoppingCart
                                    GameTab.SEARCH -> Icons.Filled.Search
                                    GameTab.SAVED -> Icons.Filled.Favorite
                                },
                                null,
                            )
                        },
                        label = { NavLabel(t.label) },
                    )
                }
            }
        },
    ) { padding ->
        PullToRefreshBox(isRefreshing = state.loading, onRefresh = { vm.load(force = true) }, modifier = Modifier.padding(padding).fillMaxSize()) {
            val list = lists.getValue(state.tab)
            when (state.tab) {
                GameTab.NEW -> NewGames(state, vm, list)
                GameTab.SOON -> SoonGames(state, vm, list)
                GameTab.SALES -> SaleGames(state, vm, list)
                GameTab.SEARCH -> SearchGames(state, vm, list)
                GameTab.SAVED -> SavedGames(state, vm, list)
            }
        }
    }
}

@Composable
private fun ToTopOnChange(list: LazyGridState, value: Any) {
    var last by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (value != last && list.firstVisibleItemIndex > 0) list.scrollToItem(0)
        last = value
    }
}

/** Calcula fora da tela: são cerca de 2 mil jogos. Nulo só até a primeira resposta. */
@Composable
internal fun <T> computed(vararg keys: Any?, block: () -> T): T? {
    val result by produceState<T?>(null, *keys) { value = withContext(Dispatchers.Default) { block() } }
    return result
}

// ---------------- Abas ----------------

@Composable
private fun NewGames(state: GamesState, vm: GamesViewModel, list: LazyGridState) {
    val today = LocalDate.now()
    val counts = computed(state.games, today) { GameSection.entries.associateWith { state.inSection(it, today).size } }
    val shown = computed(state.games, state.section, state.language, state.known, today) { state.releases(today) } ?: return
    CoverGrid(list) {
        wide("infantil") { KidsBanner("Jogos para crianças, com classificação e idioma", vm::openKids) }
        wide("gamepass") { PassBanner(state, vm::openPass) }
        wide("topo") {
            Column {
                ChipRow {
                    GameSection.entries.forEach { s ->
                        FilterChip(selected = state.section == s, onClick = { vm.selectSection(s) }, label = { Text(s.label + (counts?.get(s)?.let { " · $it" } ?: "")) })
                    }
                }
                ChipRow {
                    LanguageChips(state.language, vm::selectLanguage)
                    if (state.section == GameSection.RELEASES) CheckChip("Mais avaliados ou Game Pass", state.known, vm::toggleKnown)
                }
            }
        }
        wide("estado") {
            Status(state) {
                Unknown(shown.unknownLanguage)
                if (shown.hidden > 0) Note(
                    (if (shown.hidden == 1) "1 jogo escondido" else "${shown.hidden} jogos escondidos") + ": menos de $MIN_VOTES avaliações e fora do Game Pass.",
                )
            }
        }
        if (shown.groups.isEmpty()) wide("vazio") {
            Empty(state, if (state.section == GameSection.LEAVING) "Nenhum jogo anunciado para sair do Game Pass." else "Nada nos últimos ${GameRules.DAYS} dias com esses filtros.")
        }
        val day: (Game) -> String? = when (state.section) {
            GameSection.RELEASES -> { g -> g.released }
            GameSection.PASS -> { g -> g.passSince }
            GameSection.LEAVING -> { g -> g.leavesOn }
        }
        shown.groups.groupBy { day(it.main) }.forEach { (d, groups) ->
            val label = d?.let { dayLabel(it, today) }
            if (state.section == GameSection.LEAVING) wide("dia-$d") { DayTitle(if (label == null) "Sem dia informado" else "Último dia: ${label.lowercase()}") }
            else if (label != null) wide("dia-$d") { DayTitle(label) }
            games(groups, vm) { null }
        }
    }
}

private enum class SoonGameFilter(val label: String) { ALL("Tudo"), PASS("Vai para o Game Pass"), REMINDERS("Lembretes") }

@Composable
private fun SoonGames(state: GamesState, vm: GamesViewModel, list: LazyGridState) {
    val today = LocalDate.now()
    var reminders by rememberSaveable { mutableStateOf(false) }
    val filter = if (reminders) SoonGameFilter.REMINDERS else if (state.soonPass) SoonGameFilter.PASS else SoonGameFilter.ALL
    val shown = computed(state.games, state.soonPass, state.soonLanguage, today) { state.soon(today) } ?: return
    val groups = if (reminders) state.reminders.values.sortedBy { it.released ?: "9" }.map { GameGroup(it, emptyList()) } else shown.groups
    CoverGrid(list) {
        wide("topo") {
            Column {
                ChipRow {
                    SoonGameFilter.entries.forEach { f ->
                        val n = if (f == SoonGameFilter.REMINDERS && state.reminders.isNotEmpty()) " · ${state.reminders.size}" else ""
                        FilterChip(
                            selected = filter == f,
                            onClick = {
                                reminders = f == SoonGameFilter.REMINDERS
                                if (!reminders && state.soonPass != (f == SoonGameFilter.PASS)) vm.toggleSoonPass()
                            },
                            label = { Text(f.label + n) },
                        )
                    }
                }
                if (!reminders) ChipRow { LanguageChips(state.soonLanguage, vm::selectSoonLanguage) } // o lembrete foi escolha da pessoa
            }
        }
        wide("estado") { Status(state) { if (!reminders) Unknown(shown.unknownLanguage) } }
        if (groups.isEmpty()) wide("vazio") {
            Empty(state, if (reminders) "Nenhum lembrete. Abra um jogo e toque em Lembrar para ser avisado no dia." else "Nenhum jogo anunciado com esse filtro.")
        }
        groups.groupBy { it.main.released }.forEach { (d, same) ->
            wide("dia-$d") { DayTitle(d?.let { dayLabel(it, today) } ?: "Sem data") }
            games(same, vm) { null }
        }
    }
}

@Composable
private fun SaleGames(state: GamesState, vm: GamesViewModel, list: LazyGridState) {
    val today = LocalDate.now()
    val shown = computed(state.games, state.sales, today) { state.onSale(today) } ?: return
    val genres = remember(state.games) { state.genres }
    CoverGrid(list) {
        wide("topo") { Filters(state.sales, genres, listOf(GameSort.VOTES, GameSort.DISCOUNT, GameSort.CHEAP, GameSort.ENDING, GameSort.RATING), passes = false, update = vm::updateSales) }
        wide("estado") {
            Status(state) {
                if (shown.groups.isNotEmpty()) Note(count(shown.groups.size) + " em promoção. Entram os mais procurados de cada gênero e faixa de preço.")
                Unknown(shown.unknownLanguage)
            }
        }
        if (shown.groups.isEmpty()) wide("vazio") {
            Empty(state, "Nenhuma promoção com esses filtros.", clear = if (state.sales.active) { { vm.updateSales { GameFilters(sort = it.sort) } } } else null)
        }
        games(shown.groups, vm, price = true) { g -> g.until?.let { "Até " + formatIsoDate(it)!!.take(5) }.orEmpty() }
    }
}

@Composable
private fun SearchGames(state: GamesState, vm: GamesViewModel, list: LazyGridState) {
    val f = state.search
    val byPrice = f.maxPrice != null || f.sort == GameSort.CHEAP || f.sort == GameSort.DISCOUNT
    val context = LocalContext.current
    val shown = computed(state.games, f) { state.found() }
    val store = state.store
    val more = computed(state.games, f, store) { state.foundInStore() }
    val genres = remember(state.games) { state.genres }
    Column(Modifier.fillMaxSize()) {
        SearchField(f.query, "Buscar jogos de Xbox") { q -> vm.updateSearch { it.copy(query = q) } }
        if (shown == null) return@Column
        CoverGrid(list) {
            wide("topo") { Filters(f, genres, listOf(GameSort.VOTES, GameSort.RATING, GameSort.NEWEST, GameSort.DISCOUNT, GameSort.CHEAP), passes = true, update = vm::updateSearch) }
            wide("estado") {
                Status(state) {
                    if (shown.groups.isNotEmpty()) Note(count(shown.groups.size) + if (f.query.isBlank() && !f.active) " acompanhados: novos, em breve, em promoção, do Game Pass e os mais procurados. Digite um nome para buscar na loja inteira." else " na lista do app.")
                    Unknown(shown.unknownLanguage)
                }
            }
            if (shown.groups.isEmpty() && (store == null || state.games.isEmpty())) wide("vazio") {
                Empty(state, "Nenhum jogo com essa busca.", clear = if (f.active) { { vm.updateSearch { GameFilters(query = it.query, sort = it.sort) } } } else null)
            }
            items(shown.groups, key = { it.main.id }) { g -> FoundCard(g, byPrice) { vm.open(g.main) } }
            // O resto da loja, consultado na hora.
            if (store != null) {
                wide("loja") {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        Text("Na loja do Xbox", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                        when {
                            store.loading -> Note("Procurando…")
                            store.reading -> Note("Consultando o idioma dos jogos…")
                            store.error != null -> {
                                Note(store.error, error = true)
                                TextButton(onClick = vm::retryStore, contentPadding = PaddingValues(0.dp)) { Text("Tentar de novo") }
                            }
                            more != null && more.unknownLanguage > 0 -> {
                                Unknown(more.unknownLanguage)
                                TextButton(onClick = { vm.updateSearch { it.copy(language = GameLanguage.ANY) } }, contentPadding = PaddingValues(0.dp)) { Text("Mostrar esses jogos") }
                            }
                            more?.groups?.isEmpty() == true -> Note("Nenhum outro jogo encontrado" + if (f.active) " com esses filtros." else ".")
                            else -> Note("Abra um jogo para ver o idioma dele.")
                        }
                    }
                }
                if (!store.loading) items(more?.groups.orEmpty(), key = { "loja-" + it.main.id }) { g ->
                    FoundCard(g, byPrice) { vm.open(g.main) }
                }
                wide("site") {
                    TextButton(
                        onClick = { context.openUrl("https://www.xbox.com/pt-BR/search/results/games?q=" + android.net.Uri.encode(store.query)) },
                        modifier = Modifier.padding(horizontal = 12.dp),
                    ) { Text("Ver a busca no site do Xbox") }
                }
            }
        }
    }
}

@Composable
private fun SavedGames(state: GamesState, vm: GamesViewModel, list: LazyGridState) {
    var played by rememberSaveable { mutableStateOf(false) }
    val (done, want) = state.saved.partition { it.played }
    val shown = if (played) done else want
    CoverGrid(list) {
        wide("topo") {
            ChipRow {
                FilterChip(selected = !played, onClick = { played = false }, label = { Text("Quero jogar · ${want.size}") })
                FilterChip(selected = played, onClick = { played = true }, label = { Text("Já joguei · ${done.size}") })
            }
        }
        if (shown.isEmpty()) wide("vazio") {
            Centered { Text(if (state.saved.isEmpty()) "Nada salvo ainda. Abra um jogo e toque em Salvar." else if (played) "Nenhum jogo aqui ainda." else "Você já jogou todos os salvos!") }
        }
        items(shown, key = { it.game.id }) { s -> GameCard(s.game, s.game.coverDate()) { vm.open(s.game) } }
    }
}

// ---------------- Peças ----------------

@Composable
internal fun SearchField(query: String, placeholder: String, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    TextField(
        value = query,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        leadingIcon = { Icon(Icons.Filled.Search, null) },
        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Filled.Clear, "Limpar") } },
        placeholder = { Text(placeholder) },
        colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
    )
}

/** [price] mostra o preço na capa: é o que se procura nas promoções. [plan] troca "Game Pass" pelo plano mais barato que tem o jogo. */
internal fun LazyGridScope.games(groups: List<GameGroup>, vm: GamesViewModel, price: Boolean = false, plan: Boolean = false, date: (Game) -> String? = Game::coverDate) =
    items(groups, key = { it.main.id }) { g -> GameCard(g.main, date(g.main), price, plan = plan) { vm.open(g.main) } }

internal fun Game.coverDate(): String = formatIsoDate(released) ?: if (upcoming) "Sem data" else ""

internal fun count(n: Int) = if (n == 1) "1 jogo" else String.format(PT_BR, "%,d jogos", n)

@Composable
internal fun Note(text: String, error: Boolean = false) = Text(
    text,
    style = MaterialTheme.typography.labelMedium,
    color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
)

/** Quantos o filtro de idioma deixou de fora sem saber o idioma. */
@Composable
internal fun Unknown(n: Int) {
    if (n > 0) Note((if (n == 1) "1 jogo ficou de fora" else "$n jogos ficaram de fora") + ": idioma não informado.")
}

@Composable
internal fun Status(state: GamesState, more: @Composable () -> Unit = {}) = Column(Modifier.padding(horizontal = 16.dp)) {
    state.loadedAt?.let {
        val late = System.currentTimeMillis() - it > LATE_MS
        Note("Lista atualizada em " + SimpleDateFormat("dd/MM 'às' HH:mm", PT_BR).format(Date(it)) + if (late) ". O GitHub está atrasado." else "", error = late)
    }
    if (state.problems.isNotEmpty()) Note("Parte da lista é de uma atualização anterior: " + state.problems.joinToString("; ") + ".", error = true)
    state.error?.let { Note(it, error = true) }
    more()
}

private const val LATE_MS = 36 * 60 * 60 * 1000L // uma lista nova por dia

@Composable
internal fun Empty(state: GamesState, text: String, clear: (() -> Unit)? = null) = Column(
    Modifier.fillMaxWidth().padding(24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    if (state.games.isEmpty()) Text(if (state.loading) "Carregando os jogos…" else "Nenhuma lista guardada. Puxe para baixo para tentar de novo.")
    else {
        Text(text)
        clear?.let { TextButton(onClick = it) { Text("Tirar filtros") } }
    }
}

@Composable
private fun CheckChip(label: String, selected: Boolean, onClick: () -> Unit) = FilterChip(
    selected = selected,
    onClick = onClick,
    label = { Text(label) },
    leadingIcon = if (selected) { { Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) } } else null,
)

/** "Dublado" e "Em português": um de cada vez, e tocar no marcado desliga. */
@Composable
private fun LanguageChips(selected: GameLanguage, onPick: (GameLanguage) -> Unit) =
    listOf(GameLanguage.DUBBED, GameLanguage.PORTUGUESE).forEach { l ->
        CheckChip(l.label, selected == l) { onPick(if (selected == l) GameLanguage.ANY else l) }
    }

/** Chip que abre uma lista de opções. Nulo tira o filtro. */
@Composable
private fun <T> MenuChip(label: String, active: Boolean, options: List<Pair<T, String>>, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(selected = active, onClick = { open = true }, label = { Text(label) }, trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(18.dp)) })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (value, text) -> DropdownMenuItem(text = { Text(text) }, onClick = { open = false; onPick(value) }) }
        }
    }
}

@Composable
internal fun Filters(f: GameFilters, genres: List<String>, sorts: List<GameSort>, passes: Boolean, prices: Boolean = true, update: ((GameFilters) -> GameFilters) -> Unit) = Column {
    ChipRow {
        MenuChip("Ordem: ${f.sort.label.lowercase()}", active = false, sorts.map { it to it.label }) { s -> update { it.copy(sort = s) } }
        if (prices) MenuChip(f.maxPrice?.let { "Até R$ $it" } ?: "Preço", f.maxPrice != null, listOf<Pair<Int?, String>>(null to "Qualquer preço") + PRICES.map { it to "Até R$ $it" }) { p -> update { it.copy(maxPrice = p) } }
        MenuChip(f.genre ?: "Gênero", f.genre != null, listOf<Pair<String?, String>>(null to "Todos os gêneros") + genres.map { it to it }) { g -> update { it.copy(genre = g) } }
    }
    ChipRow {
        LanguageChips(f.language) { l -> update { it.copy(language = l) } }
        if (passes) MenuChip(f.pass?.let { "Game Pass ${it.label}" } ?: "Plano do Game Pass", f.pass != null, listOf<Pair<Pass?, String>>(null to "Tanto faz") + Pass.entries.map { it to "No ${it.label}" }) { p -> update { it.copy(pass = p) } }
        CheckChip("Nota 4 ou mais", f.wellRated) { update { it.copy(wellRated = !it.wellRated) } }
        CheckChip("Roda no Xbox One", f.xboxOne) { update { it.copy(xboxOne = !it.xboxOne) } }
    }
}

private val PRICES = listOf(10, 25, 50, 100, 200)

// ---------------- Cartão ----------------

/** Rótulos do jogo: Game Pass e idioma. Sem informação, diz que não sabe. */
fun Game.gameTags(): List<Tag> = listOfNotNull(
    when {
        leaving -> Tag(leavesOn?.let { "Game Pass até ${formatIsoDate(it)?.take(5)}" } ?: "Sai do Game Pass", TagColors.leaving)
        passes.isNotEmpty() -> Tag("Game Pass ${passes.first().label}", TagColors.pass)
        passSoon -> Tag("Vai para o Game Pass", TagColors.pass)
        else -> null
    },
    languageTag(),
)

fun Game.languageTag(): Tag? = when {
    dubbed -> Tag("Dublado", TagColors.dubbed)
    portuguese == Portuguese.SUBTITLES -> Tag("Legendado", TagColors.subtitled)
    portuguese == Portuguese.MENUS -> Tag("Menus em português", TagColors.menus)
    portuguese == Portuguese.NONE -> null
    else -> Tag("Idioma não informado", TagColors.maybeDubbed)
}

/** Na busca, a promoção sempre aparece, mesmo que seja só de outra edição do jogo. [price] mostra também o preço cheio. */
@Composable
private fun FoundCard(g: GameGroup, price: Boolean, onClick: () -> Unit) =
    GameCard(g.main, g.main.coverDate(), price || g.main.discount > 0, g.editionDiscount, onClick = onClick)

@Composable
internal fun GameCard(g: Game, date: String?, price: Boolean = false, editionDiscount: Int = 0, plan: Boolean = false, onClick: () -> Unit) = GameCover(
    g.posterAt(320), g.title, g.genres, date,
    top = listOfNotNull(
        when {
            g.leaving -> Tag("Sai do Game Pass", TagColors.leaving)
            g.passes.isNotEmpty() -> Tag(if (plan) g.passes.first().label else "Game Pass", TagColors.pass)
            g.passSoon -> Tag("Vai ao Game Pass", TagColors.pass)
            else -> null
        },
        if (price) g.price?.let { now ->
            if (g.discount > 0) Tag("${formatPrice(now)} -${g.discount}%", TagColors.sale) else Tag(if (g.free) "Grátis" else formatPrice(now), TagColors.rank)
        } else null,
        if (editionDiscount > 0) Tag("Edição -$editionDiscount%", TagColors.sale) else null,
    ),
    language = g.coverLanguage(),
    onClick = onClick,
)

/** O idioma, curto o bastante para a capa. Sem informação, não diz nada. */
fun Game.coverLanguage(): Tag? = when {
    languageUnknown -> null
    dubbed || portuguese == Portuguese.SUBTITLES -> languageTag()
    portuguese == Portuguese.MENUS -> Tag("Só menus", TagColors.menus)
    else -> Tag("Sem português", TagColors.foreign)
}

/** Preço de agora, o antigo riscado, o desconto e até quando. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PriceLine(g: Game, large: Boolean = false) = Column(Modifier.padding(vertical = 3.dp)) {
    val price = g.price
    val style = if (large) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall
    if (price != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            when {
                g.free -> "Grátis"
                g.upcoming -> "Pré-venda ${formatPrice(price)}"
                else -> formatPrice(price)
            },
            style = style, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.CenterVertically),
        )
        if (g.discount > 0) {
            Text(
                formatPrice(g.fullPrice!!), style = MaterialTheme.typography.labelMedium, textDecoration = TextDecoration.LineThrough,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterVertically),
            )
            Box(Modifier.align(Alignment.CenterVertically)) { TagChip(Tag("-${g.discount}%", TagColors.sale), small = true) }
        }
    }
    val end = g.until?.takeIf { g.discount > 0 }?.let { "Promoção até ${formatIsoDate(it)?.take(5)}" }
    val member = g.memberPrice?.let { "${formatPrice(it)} para quem assina o Game Pass" }
    listOfNotNull(end, member).forEach { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
}

/** As imagens da loja vêm no tamanho pedido. */
fun Game.posterAt(width: Int): String? = poster?.let { "$it?w=$width&h=${width * 3 / 2}" }
