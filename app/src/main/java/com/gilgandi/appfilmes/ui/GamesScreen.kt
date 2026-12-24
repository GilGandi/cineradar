package com.gilgandi.appfilmes.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Notifications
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
import com.gilgandi.appfilmes.games.Pass
import com.gilgandi.appfilmes.games.Portuguese
import com.gilgandi.appfilmes.notify.DailyNotification
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date

/** Troca entre filmes e séries e jogos. Fica no alto das duas áreas. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AreaSwitch(games: Boolean, onChange: (Boolean) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 4.dp)) {
        listOf(false to "Filmes e séries", true to "Jogos").forEachIndexed { i, (value, label) ->
            SegmentedButton(
                selected = games == value,
                onClick = { onChange(value) },
                shape = SegmentedButtonDefaults.itemShape(index = i, count = 2),
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = MaterialTheme.colorScheme.primary,
                    activeContentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) { Text(label, maxLines = 1) }
        }
    }
}

/** A área de jogos de Xbox. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GamesScreen(vm: GamesViewModel, onMovies: () -> Unit, onSettings: () -> Unit, onAbout: () -> Unit, snackbar: SnackbarHostState) {
    val state by vm.state.collectAsStateWithLifecycle()
    val lists = GameTab.entries.associateWith { rememberLazyListState() }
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
    ToTopOnChange(lists.getValue(GameTab.NEW), listOf(state.section, state.period, state.language, state.known))
    ToTopOnChange(lists.getValue(GameTab.SOON), listOf(state.soonPass, state.soonLanguage))
    ToTopOnChange(lists.getValue(GameTab.SALES), state.sales)
    ToTopOnChange(lists.getValue(GameTab.SEARCH), state.search)

    state.open?.let { open ->
        BackHandler(onBack = vm::close)
        key(open.game.id) {
            GameDetailsScreen(open, state, vm, onRemind = { remind(open.game) }, snackbar = snackbar)
        }
        return
    }
    BackHandler(enabled = state.tab != GameTab.NEW) { vm.selectTab(GameTab.NEW) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(state.tab.title) },
                    actions = {
                        IconButton(onClick = { vm.load(force = true) }, enabled = !state.loading) { Icon(Icons.Filled.Refresh, "Atualizar agora") }
                        IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Configurações") }
                        IconButton(onClick = onAbout) { Icon(Icons.Filled.Info, "Sobre") }
                    },
                )
                AreaSwitch(games = true) { if (!it) onMovies() }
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
                GameTab.SOON -> SoonGames(state, vm, list, remind)
                GameTab.SALES -> SaleGames(state, vm, list)
                GameTab.SEARCH -> SearchGames(state, vm, list)
                GameTab.SAVED -> SavedGames(state, vm, list) { item, index ->
                    scope.launch {
                        snackbar.currentSnackbarData?.dismiss()
                        if (snackbar.showSnackbar("\"${item.game.title}\" removido", actionLabel = "Desfazer", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) vm.restore(item, index)
                    }
                }
            }
        }
    }
}

@Composable
private fun ToTopOnChange(list: LazyListState, value: Any) {
    var last by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (value != last && list.firstVisibleItemIndex > 0) list.scrollToItem(0)
        last = value
    }
}

/** Calcula fora da tela: são cerca de 2 mil jogos. Nulo só até a primeira resposta. */
@Composable
private fun <T> computed(vararg keys: Any?, block: () -> T): T? {
    val result by produceState<T?>(null, *keys) { value = withContext(Dispatchers.Default) { block() } }
    return result
}

// ---------------- Abas ----------------

@Composable
private fun NewGames(state: GamesState, vm: GamesViewModel, list: LazyListState) {
    val today = LocalDate.now()
    val counts = computed(state.games, state.period, today) { GameSection.entries.associateWith { state.inSection(it, today).size } }
    val shown = computed(state.games, state.section, state.period, state.language, state.known, today) { state.releases(today) } ?: return
    GameList(list) {
        item(key = "topo") {
            Column {
                if (state.section != GameSection.LEAVING) PeriodPicker(state.period, vm::selectPeriod, today)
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
        item(key = "estado") {
            Status(state) {
                Unknown(shown.unknownLanguage)
                if (shown.hidden > 0) Note(
                    (if (shown.hidden == 1) "1 jogo escondido" else "${shown.hidden} jogos escondidos") + ": menos de $MIN_VOTES avaliações e fora do Game Pass.",
                )
            }
        }
        if (shown.groups.isEmpty()) item(key = "vazio") {
            Empty(state, if (state.section == GameSection.LEAVING) "Nenhum jogo anunciado para sair do Game Pass." else "Nada ${state.period.text} com esses filtros.")
        }
        val day: (Game) -> String? = when (state.section) {
            GameSection.RELEASES -> { g -> g.released }
            GameSection.PASS -> { g -> g.passSince }
            GameSection.LEAVING -> { g -> g.leavesOn }
        }
        shown.groups.groupBy { day(it.main) }.forEach { (d, groups) ->
            val label = d?.let { dayLabel(it, today) }
            if (state.section == GameSection.LEAVING) item(key = "dia-$d") { DayTitle(if (label == null) "Sem dia informado" else "Último dia: ${label.lowercase()}") }
            else if (state.period != Period.DAY && label != null) item(key = "dia-$d") { DayTitle(label) }
            games(groups, state, vm)
        }
    }
}

private enum class SoonGameFilter(val label: String) { ALL("Tudo"), PASS("Vai para o Game Pass"), REMINDERS("Lembretes") }

@Composable
private fun SoonGames(state: GamesState, vm: GamesViewModel, list: LazyListState, onRemind: (Game) -> Unit) {
    val today = LocalDate.now()
    var reminders by rememberSaveable { mutableStateOf(false) }
    val filter = if (reminders) SoonGameFilter.REMINDERS else if (state.soonPass) SoonGameFilter.PASS else SoonGameFilter.ALL
    val shown = computed(state.games, state.soonPass, state.soonLanguage, today) { state.soon(today) } ?: return
    val groups = if (reminders) state.reminders.values.sortedBy { it.released ?: "9" }.map { GameGroup(it, emptyList()) } else shown.groups
    GameList(list) {
        item(key = "topo") {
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
        item(key = "estado") { Status(state) { if (!reminders) Unknown(shown.unknownLanguage) } }
        if (groups.isEmpty()) item(key = "vazio") {
            Empty(state, if (reminders) "Nenhum lembrete. Toque no sino de um jogo para ser avisado no dia." else "Nenhum jogo anunciado com esse filtro.")
        }
        groups.groupBy { it.main.released }.forEach { (d, same) ->
            item(key = "dia-$d") { DayTitle(d?.let { dayLabel(it, today) } ?: "Sem data") }
            items(same, key = { it.main.id }) { g ->
                GameCard(g, action = { Bell(g.main, g.main.id in state.reminders) { onRemind(g.main) } }) { vm.open(g.main) }
            }
        }
    }
}

@Composable
private fun SaleGames(state: GamesState, vm: GamesViewModel, list: LazyListState) {
    val today = LocalDate.now()
    val shown = computed(state.games, state.sales, today) { state.onSale(today) } ?: return
    val genres = remember(state.games) { state.genres }
    GameList(list) {
        item(key = "topo") { Filters(state.sales, genres, listOf(GameSort.VOTES, GameSort.DISCOUNT, GameSort.CHEAP, GameSort.ENDING, GameSort.RATING), passes = false, vm::updateSales) }
        item(key = "estado") {
            Status(state) {
                if (shown.groups.isNotEmpty()) Note(count(shown.groups.size) + " em promoção. Entram os mais procurados de cada gênero e faixa de preço.")
                Unknown(shown.unknownLanguage)
            }
        }
        if (shown.groups.isEmpty()) item(key = "vazio") {
            Empty(state, "Nenhuma promoção com esses filtros.", clear = if (state.sales.active) { { vm.updateSales { GameFilters(sort = it.sort) } } } else null)
        }
        games(shown.groups, state, vm)
    }
}

@Composable
private fun SearchGames(state: GamesState, vm: GamesViewModel, list: LazyListState) {
    val f = state.search
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    val shown = computed(state.games, f) { state.found() }
    val store = state.store
    val more = computed(state.games, f, store) { state.foundInStore() }
    val genres = remember(state.games) { state.genres }
    Column(Modifier.fillMaxSize()) {
        TextField(
            value = f.query,
            onValueChange = { q -> vm.updateSearch { it.copy(query = q) } },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (f.query.isNotEmpty()) IconButton(onClick = { vm.updateSearch { it.copy(query = "") } }) { Icon(Icons.Filled.Clear, "Limpar") } },
            placeholder = { Text("Buscar jogos de Xbox") },
            colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        )
        if (shown == null) return@Column
        GameList(list) {
            item(key = "topo") { Filters(f, genres, listOf(GameSort.VOTES, GameSort.RATING, GameSort.NEWEST, GameSort.DISCOUNT, GameSort.CHEAP), passes = true, vm::updateSearch) }
            item(key = "estado") {
                Status(state) {
                    if (shown.groups.isNotEmpty()) Note(count(shown.groups.size) + if (f.query.isBlank() && !f.active) " acompanhados: novos, em breve, em promoção, do Game Pass e os mais procurados. Digite um nome para buscar na loja inteira." else " na lista do app.")
                    Unknown(shown.unknownLanguage)
                }
            }
            if (shown.groups.isEmpty() && (store == null || state.games.isEmpty())) item(key = "vazio") {
                Empty(state, "Nenhum jogo com essa busca.", clear = if (f.active) { { vm.updateSearch { GameFilters(query = it.query, sort = it.sort) } } } else null)
            }
            games(shown.groups, state, vm)
            // O resto da loja, consultado na hora.
            if (store != null) {
                item(key = "loja") {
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
                    GameCard(g, asked = g.main.id in store.read, action = { SaveHeart(g.main.title, state.isSaved(g.main.id)) { vm.toggleSave(g.main) } }) { vm.open(g.main) }
                }
                item(key = "site") {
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
private fun SavedGames(state: GamesState, vm: GamesViewModel, list: LazyListState, onRemoved: (com.gilgandi.appfilmes.data.SavedGame, Int) -> Unit) {
    var played by rememberSaveable { mutableStateOf(false) }
    val (done, want) = state.saved.partition { it.played }
    val shown = if (played) done else want
    GameList(list) {
        item(key = "topo") {
            ChipRow {
                FilterChip(selected = !played, onClick = { played = false }, label = { Text("Quero jogar · ${want.size}") })
                FilterChip(selected = played, onClick = { played = true }, label = { Text("Já joguei · ${done.size}") })
            }
        }
        if (shown.isEmpty()) item(key = "vazio") {
            Centered { Text(if (state.saved.isEmpty()) "Nada salvo ainda. Toque no coração de um jogo." else if (played) "Nenhum jogo aqui ainda." else "Você já jogou todos os salvos!") }
        }
        items(shown, key = { it.game.id }) { s ->
            Column {
                GameCard(GameGroup(s.game, emptyList()), action = null) { vm.open(s.game) }
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { vm.togglePlayed(s.game.id) }) { Text(if (s.played) "Quero jogar de novo" else "Já joguei") }
                    TextButton(onClick = {
                        val index = state.saved.indexOf(s)
                        vm.toggleSave(s.game)
                        onRemoved(s, index)
                    }) { Text("Remover") }
                }
            }
        }
    }
}

// ---------------- Peças ----------------

@Composable
private fun GameList(list: LazyListState, content: LazyListScope.() -> Unit) = LazyColumn(
    Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
)

private fun LazyListScope.games(groups: List<GameGroup>, state: GamesState, vm: GamesViewModel) = items(groups, key = { it.main.id }) { g ->
    val saved = state.isSaved(g.main.id)
    GameCard(g, action = { SaveHeart(g.main.title, saved) { vm.toggleSave(g.main) } }) { vm.open(g.main) }
}

private fun count(n: Int) = if (n == 1) "1 jogo" else String.format(PT_BR, "%,d jogos", n)

@Composable
private fun DayTitle(text: String) = Text(
    text,
    style = MaterialTheme.typography.titleSmall,
    fontWeight = FontWeight.SemiBold,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() },
)

@Composable
private fun Note(text: String, error: Boolean = false) = Text(
    text,
    style = MaterialTheme.typography.labelMedium,
    color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
)

/** Quantos o filtro de idioma deixou de fora sem saber o idioma. */
@Composable
private fun Unknown(n: Int) {
    if (n > 0) Note((if (n == 1) "1 jogo ficou de fora" else "$n jogos ficaram de fora") + ": idioma não informado.")
}

@Composable
private fun Status(state: GamesState, more: @Composable () -> Unit = {}) = Column(Modifier.padding(horizontal = 16.dp)) {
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
private fun Empty(state: GamesState, text: String, clear: (() -> Unit)? = null) = Column(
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
private fun Filters(f: GameFilters, genres: List<String>, sorts: List<GameSort>, passes: Boolean, update: ((GameFilters) -> GameFilters) -> Unit) = Column {
    ChipRow {
        MenuChip("Ordem: ${f.sort.label.lowercase()}", active = false, sorts.map { it to it.label }) { s -> update { it.copy(sort = s) } }
        MenuChip(f.maxPrice?.let { "Até R$ $it" } ?: "Preço", f.maxPrice != null, listOf<Pair<Int?, String>>(null to "Qualquer preço") + PRICES.map { it to "Até R$ $it" }) { p -> update { it.copy(maxPrice = p) } }
        MenuChip(f.genre ?: "Gênero", f.genre != null, listOf<Pair<String?, String>>(null to "Todos os gêneros") + genres.map { it to it }) { g -> update { it.copy(genre = g) } }
    }
    ChipRow {
        LanguageChips(f.language) { l -> update { it.copy(language = l) } }
        if (passes) MenuChip(f.pass?.let { "Game Pass ${it.label}" } ?: "Game Pass", f.pass != null, listOf<Pair<Pass?, String>>(null to "Tanto faz") + Pass.entries.map { it to "No ${it.label}" }) { p -> update { it.copy(pass = p) } }
        CheckChip("Nota 4 ou mais", f.wellRated) { update { it.copy(wellRated = !it.wellRated) } }
        CheckChip("Roda no Xbox One", f.xboxOne) { update { it.copy(xboxOne = !it.xboxOne) } }
    }
}

private val PRICES = listOf(10, 25, 50, 100, 200)

@Composable
private fun Bell(g: Game, on: Boolean, onToggle: () -> Unit) = IconButton(onClick = onToggle) {
    Icon(
        if (on) Icons.Filled.Notifications else Icons.Outlined.Notifications,
        contentDescription = if (on) "Desligar o lembrete de ${g.title}" else "Lembrar de ${g.title}",
        tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

// ---------------- Cartão ----------------

/** Rótulos do jogo: Game Pass e idioma. Sem informação, diz que não sabe; se ainda não [asked] à loja, não diz nada. */
fun Game.gameTags(asked: Boolean = true): List<Tag> = listOfNotNull(
    when {
        leaving -> Tag(leavesOn?.let { "Game Pass até ${formatIsoDate(it)?.take(5)}" } ?: "Sai do Game Pass", TagColors.leaving)
        passes.isNotEmpty() -> Tag("Game Pass ${passes.first().label}", TagColors.pass)
        passSoon -> Tag("Vai para o Game Pass", TagColors.pass)
        else -> null
    },
    languageTag().takeIf { asked || !languageUnknown },
)

fun Game.languageTag(): Tag? = when {
    dubbed -> Tag("Dublado", TagColors.dubbed)
    portuguese == Portuguese.SUBTITLES -> Tag("Legendado", TagColors.subtitled)
    portuguese == Portuguese.MENUS -> Tag("Menus em português", TagColors.menus)
    portuguese == Portuguese.NONE -> null
    else -> Tag("Idioma não informado", TagColors.maybeDubbed)
}

@Composable
private fun GameCard(g: GameGroup, asked: Boolean = true, action: (@Composable () -> Unit)?, onClick: () -> Unit) {
    val m = g.main
    MovieRow(
        posterUrl = m.posterAt(240),
        title = m.title,
        tags = m.gameTags(asked),
        lines = listOfNotNull(
            m.rating?.takeIf { m.votes > 0 }?.let { "★ ${formatScore(it)} · ${compact(m.votes)} " + if (m.votes == 1) "avaliação" else "avaliações" },
            if (m.portuguese == Portuguese.NONE && !m.dubbed) "Sem português" else null,
            m.genres.take(3).takeIf { it.isNotEmpty() }?.joinToString(),
            when (g.others.size) {
                0 -> null
                1 -> "Mais 1 edição"
                else -> "Mais ${g.others.size} edições"
            },
        ),
        overview = m.overview,
        modifier = Modifier.padding(horizontal = 12.dp),
        action = action,
        price = { PriceLine(m) },
        onClick = onClick,
    )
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
