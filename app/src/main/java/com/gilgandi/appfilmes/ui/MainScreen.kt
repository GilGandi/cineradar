package com.gilgandi.appfilmes.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gilgandi.appfilmes.BuildConfig
import com.gilgandi.appfilmes.data.Costs
import com.gilgandi.appfilmes.data.Prefs
import com.gilgandi.appfilmes.data.Title
import com.gilgandi.appfilmes.notify.DailyNotification
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date

@Composable
fun AppScreen(vm: MainViewModel, games: GamesViewModel, onAllowNotifications: () -> Unit = {}) {
    val inGames by games.active.collectAsStateWithLifecycle()
    var showAbout by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    AreaTheme(if (inGames) Area.GAMES else Area.MOVIES) {
        // Cada área volta como estava ao trocar.
        val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        holder.SaveableStateProvider(if (inGames) "jogos" else "filmes") {
            if (inGames) GamesScreen(games, onMovies = { games.setActive(false) }, onSettings = { showSettings = true }, onAbout = { showAbout = true }, snackbar = snackbar)
            else MainScreen(vm, onAllowNotifications, onGames = { games.setActive(true) }, onSettings = { showSettings = true }, onAbout = { showAbout = true }, snackbar = snackbar)
        }
        if (showSettings) {
            val state by vm.state.collectAsStateWithLifecycle()
            SettingsDialog(state, vm, onDismiss = { showSettings = false }, onAllow = onAllowNotifications, onSaved = { msg -> scope.launch { snackbar.showSnackbar(msg) } })
        }
        if (showAbout) AboutDialog(onDismiss = { showAbout = false }) { vm.clearCache(); showAbout = false }
    }
}

@Composable
private fun AboutDialog(onDismiss: () -> Unit, onReload: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("PlayRadar ${BuildConfig.VERSION_NAME}") },
    text = {
        Text(
            "Antes chamado CineRadar.\n\n" +
                "Filmes e séries: dados do JustWatch (Brasil). Lançamentos, estreias futuras e avisos vêm do repositório do app no GitHub, " +
                "atualizado várias vezes por dia, e continuam no aparelho sem internet. " +
                "Populares, busca e detalhes consultam o JustWatch na hora.\n\n" +
                "Jogos: dados da loja do Xbox no Brasil, lidos uma vez por dia no GitHub. App sem ligação com a Microsoft.",
        )
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
    dismissButton = { TextButton(onClick = onReload) { Text("Baixar tudo de novo") } },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen(
    vm: MainViewModel,
    onAllowNotifications: () -> Unit,
    onGames: () -> Unit,
    onSettings: () -> Unit,
    onAbout: () -> Unit,
    snackbar: SnackbarHostState,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    // Guardados aqui para a lista voltar no mesmo lugar depois de fechar os detalhes.
    val newListState = rememberLazyListState()
    val soonListState = rememberLazyListState()
    val popularListState = rememberLazyListState()
    val savedListState = rememberLazyListState()
    val spacePositions = remember { SpacePositions() }
    val tiles = rememberLazyListState()
    val searchGridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    // Rolagem de cada página de detalhes, para voltar no mesmo ponto ao sair de um "parecido".
    val detailScroll = remember { mutableMapOf<String, androidx.compose.foundation.ScrollState>() }

    // Filtro mudou: a lista volta ao topo (antes ficava no meio da lista nova).
    // Só quando muda de verdade: voltar dos detalhes não conta.
    val newKey = listOf(state.period, state.section, state.genre, state.dubbedOnly, state.highlighted)
    var lastNewKey by remember { mutableStateOf(newKey) }
    LaunchedEffect(newKey) {
        if (newKey != lastNewKey && newListState.firstVisibleItemIndex > 0) newListState.scrollToItem(0)
        lastNewKey = newKey
    }
    val popularKey = listOf(state.chartType, state.chartPeriod, state.chartPortuguese)
    var lastPopularKey by remember { mutableStateOf(popularKey) }
    LaunchedEffect(popularKey) {
        if (popularKey != lastPopularKey && popularListState.firstVisibleItemIndex > 0) popularListState.scrollToItem(0)
        lastPopularKey = popularKey
    }
    LaunchedEffect(state.resultsVersion) {
        if (searchGridState.firstVisibleItemIndex > 0) searchGridState.scrollToItem(0)
    }
    // "Desfazer" depois de remover dos salvos.
    LaunchedEffect(state.lastRemoved) {
        val removed = state.lastRemoved ?: return@LaunchedEffect
        val r = snackbar.showSnackbar("\"${removed.second.title.title}\" removido", actionLabel = "Desfazer", duration = SnackbarDuration.Short)
        if (r == SnackbarResult.ActionPerformed) vm.undoRemove() else vm.clearLastRemoved()
    }

    val details = state.details
    if (details != null) {
        BackHandler(onBack = vm::closeDetails)
        val alive = (state.detailsStack.map { it.jwId } + details.jwId).toSet()
        detailScroll.keys.retainAll(alive)
        // key: cada título com sua própria rolagem
        androidx.compose.runtime.key(details.jwId) {
            val item = state.saved.find { it.title.jwId == details.jwId }
            DetailsScreen(
                details,
                onBack = vm::closeDetails,
                onOpen = vm::open,
                saved = item != null,
                watched = item?.watched == true,
                onToggleSave = { (details.details?.title ?: details.preview)?.let(vm::toggleSave) },
                onToggleWatched = { vm.toggleWatched(details.jwId) },
                onRetry = vm::retryDetails,
                progress = item,
                onSeen = { season, n -> details.details?.title?.let { vm.setSeen(it, season, n) } },
                snackbar = snackbar,
                scroll = detailScroll.getOrPut(details.jwId) { androidx.compose.foundation.ScrollState(0) },
            )
        }
        return
    }

    state.space?.let { space ->
        BackHandler(onBack = vm::closeSpace)
        key(space) { if (space == KIDS) KidsTitlesScreen(state, vm, spacePositions) else GenreTitlesScreen(space, state, vm, spacePositions) }
        return
    }

    // Voltar nas outras abas leva para Lançamentos em vez de fechar o app.
    BackHandler(enabled = state.tab != Tab.NEW) { vm.selectTab(Tab.NEW) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            val title = when (state.tab) {
                Tab.NEW -> "Lançamentos"
                Tab.SOON -> "Em breve"
                Tab.POPULAR -> "Populares no Brasil"
                Tab.SEARCH -> "Buscar"
                Tab.SAVED -> "Salvos"
            }
            AreaTopBar(Area.MOVIES, title, onArea = { if (it == Area.GAMES) onGames() }) {
                if (state.tab == Tab.NEW || state.tab == Tab.SOON) {
                    IconButton(onClick = { vm.load(force = true) }, enabled = !state.loading) {
                        Icon(Icons.Filled.Refresh, "Atualizar agora")
                    }
                }
                if (state.tab == Tab.POPULAR) {
                    IconButton(onClick = { vm.loadChart(force = true) }, enabled = !state.chartLoading) {
                        Icon(Icons.Filled.Refresh, "Atualizar agora")
                    }
                }
                IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Configurações") }
                IconButton(onClick = onAbout) { Icon(Icons.Filled.Info, "Sobre") }
            }
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = state.tab == Tab.NEW,
                    onClick = { vm.selectTab(Tab.NEW) },
                    icon = { Icon(Icons.Filled.Star, null) },
                    label = { NavLabel("Estreias") },
                )
                NavigationBarItem(
                    selected = state.tab == Tab.SOON,
                    onClick = { vm.selectTab(Tab.SOON) },
                    icon = { Icon(Icons.Filled.DateRange, null) },
                    label = { NavLabel("Em breve") },
                )
                NavigationBarItem(
                    selected = state.tab == Tab.POPULAR,
                    onClick = { vm.selectTab(Tab.POPULAR) },
                    icon = { Icon(Icons.Filled.ThumbUp, null) },
                    label = { NavLabel("Populares") },
                )
                NavigationBarItem(
                    selected = state.tab == Tab.SEARCH,
                    onClick = { vm.selectTab(Tab.SEARCH) },
                    icon = { Icon(Icons.Filled.Search, null) },
                    label = { NavLabel("Buscar") },
                )
                NavigationBarItem(
                    selected = state.tab == Tab.SAVED,
                    onClick = { vm.selectTab(Tab.SAVED) },
                    icon = { Icon(Icons.Filled.Favorite, null) },
                    label = { NavLabel("Salvos") },
                )
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (state.tab) {
                Tab.NEW -> NewTab(state, vm, newListState, tiles, onAllowNotifications)
                Tab.SOON -> SoonTab(state, vm, soonListState) { msg -> scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(msg) } }
                Tab.POPULAR -> PopularTab(state, vm, popularListState)
                Tab.SEARCH -> SearchTab(state, vm, searchGridState)
                Tab.SAVED -> SavedTab(state, vm, savedListState)
            }
        }
    }
}

/** Nome de uma aba. Não cresce com a letra grande do Android: não caberia. */
@Composable
fun NavLabel(text: String) {
    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    val style = MaterialTheme.typography.labelMedium
    Text(text, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Visible, style = if (scale > 1f) style.copy(fontSize = style.fontSize / scale, letterSpacing = androidx.compose.ui.unit.TextUnit.Unspecified) else style)
}

@Composable
fun ChipRow(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

/** Hoje, 7 ou 30 dias, com as datas que a escolha cobre. */
@Composable
fun PeriodPicker(selected: Period, onSelect: (Period) -> Unit, today: LocalDate) = Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        Period.entries.forEachIndexed { i, p ->
            SegmentedButton(
                selected = selected == p,
                onClick = { onSelect(p) },
                shape = SegmentedButtonDefaults.itemShape(index = i, count = Period.entries.size),
            ) { Text(p.label, maxLines = 1) }
        }
    }
    Text(
        selected.range(today),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}

/** Período, custo, seção e gênero. Rola junto com a lista: deitado, fixo, ocuparia a tela toda. */
@Composable
private fun NewFilters(state: UiState, vm: MainViewModel, costs: Costs, today: LocalDate, onCosts: () -> Unit) {
    Column {
        PeriodPicker(state.period, vm::selectPeriod, today)
        val main = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primaryContainer)
        ChipRow {
            Section.entries.forEach { s ->
                FilterChip(
                    selected = state.section == s,
                    onClick = { vm.selectSection(s) },
                    label = { Text("${s.label} · ${state.count(s)}") },
                    colors = main,
                )
            }
        }
        ChipRow {
            AssistChip(
                onClick = onCosts,
                label = { Text(if (state.plans.isEmpty()) "Custo" else "Custo · " + formatPrice(costs.total)) },
                leadingIcon = { Icon(Icons.Filled.ShoppingCart, null, Modifier.size(18.dp)) },
            )
            FilterChip(
                selected = state.dubbedOnly,
                onClick = vm::toggleDubbedOnly,
                label = { Text("Em português") },
                leadingIcon = if (state.dubbedOnly) { { Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) } } else null,
                colors = main,
            )
            state.genres.forEach { g ->
                FilterChip(
                    selected = state.genre == g,
                    onClick = { vm.selectGenre(g) },
                    label = { Text(g) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewTab(state: UiState, vm: MainViewModel, listState: LazyListState, tiles: LazyListState, onAllowNotifications: () -> Unit) {
    val today = LocalDate.now()
    val visible = remember(state.all, state.period, state.section, state.genre, state.dubbedOnly, state.highlighted, today) { state.visible }
    val costs = remember(visible, state.prices) { state.costs }
    var showCosts by rememberSaveable { mutableStateOf(false) }
    if (showCosts) CostSheet(state, costs, today, onPeriod = vm::selectPeriod, onRefresh = vm::refreshPrices, onDismiss = { showCosts = false })
    val days = remember(visible) { visible.groupBy { it.newsAt ?: "" }.toList() }
    PullToRefreshBox(isRefreshing = state.loading, onRefresh = { vm.load(force = true) }, modifier = Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.highlighted.isEmpty()) item(key = "generos") { SpaceTiles(GenreThemes.titles, tiles, vm::openSpace) }
            item(key = "topo") {
                if (state.highlighted.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Da notificação · ${visible.size}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = vm::clearHighlight) { Text("Ver tudo") }
                    }
                } else NewFilters(state, vm, costs, today, onCosts = { showCosts = true })
            }
            item(key = "estado") { NewStatus(state) }
            if (state.highlighted.isEmpty()) item(key = "avisos") { NotificationCard(onAllowNotifications) }
            if (visible.isEmpty()) item(key = "vazio") { NewEmpty(state, vm, today) }
            days.forEach { (day, list) ->
                // Com "Hoje" escolhido, o título do dia só repetiria o botão.
                if (state.period != Period.DAY || state.highlighted.isNotEmpty()) item(key = "dia-$day") {
                    Text(
                        dayLabel(day, today),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() },
                    )
                }
                items(list, key = { it.jwId }) { t ->
                    TitleCard(
                        t, showAdded = false, saved = state.isSaved(t.detailsId), onToggleSave = { vm.toggleSave(t) },
                        lead = t.reachedStreamingAt?.let { Tag("Chegou ao streaming", TagColors.streaming) },
                        modifier = Modifier.padding(horizontal = 12.dp),
                    ) { vm.open(t) }
                }
            }
        }
    }
}

@Composable
private fun NewStatus(state: UiState) = Column(Modifier.padding(horizontal = 16.dp)) {
    val late = state.loadedAt?.let { System.currentTimeMillis() - it > LATE_MS } == true
    state.loadedAt?.let {
        Text(
            "Lista atualizada em " + SimpleDateFormat("dd/MM 'às' HH:mm", PT_BR).format(Date(it)) + if (late) ". O GitHub está atrasado." else "",
            style = MaterialTheme.typography.labelMedium,
            color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (state.unknownAudio > 0 && state.highlighted.isEmpty()) {
        val n = state.unknownAudio
        Text(
            if (n == 1) "1 título ficou de fora: a plataforma não informa o áudio." else "$n títulos ficaram de fora: a plataforma não informa o áudio.",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    state.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
}

private const val LATE_MS = 12 * 60 * 60 * 1000L

/** Convite para ativar as notificações, no lugar do pedido do Android logo na primeira abertura. */
@Composable
private fun NotificationCard(onAllow: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    var dismissed by remember { mutableStateOf(prefs.get("convite_notificacao", "") == "fechado") }
    var allowed by remember { mutableStateOf(DailyNotification.allowed(context)) }
    LifecycleResumeEffect(Unit) {
        allowed = DailyNotification.allowed(context)
        onPauseOrDispose {}
    }
    if (dismissed || allowed) return
    val close = { dismissed = true; prefs.put("convite_notificacao", "fechado") }
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp)) {
            Text("Quer um aviso por dia?", style = MaterialTheme.typography.titleSmall)
            Text(
                "Às ${DailyNotification.time(context)}, com as estreias e as novidades dos seus salvos. Dá para mudar em Configurações.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = close) { Text("Agora não") }
                TextButton(onClick = onAllow) { Text("Ativar") }
            }
        }
    }
}

@Composable
private fun NewEmpty(state: UiState, vm: MainViewModel, today: LocalDate) = Column(
    Modifier.fillMaxWidth().padding(24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    val last = state.lastDay
    when {
        state.all.isEmpty() -> Text(if (state.loading) "Carregando os lançamentos…" else "Nenhum lançamento guardado. Puxe para baixo para tentar de novo.")
        state.highlighted.isNotEmpty() -> Text("Esses títulos já saíram da lista.")
        else -> {
            val what = if (state.section == Section.EPISODES) "Nenhum episódio novo" else "Nenhuma estreia"
            Text("$what ${state.period.text}" + if (state.filtered) " com esses filtros." else if (state.period == Period.DAY) " até agora." else ".")
            if (last != null && state.period != Period.MONTH) {
                val (day, n) = last
                Text(
                    "Última novidade: ${dayLabel(day, today).lowercase()}, com $n ${if (n == 1) "título" else "títulos"}.",
                    style = MaterialTheme.typography.bodySmall,
                )
                val wider = if (day >= today.minusDays(6).toString()) Period.WEEK else Period.MONTH
                Button(onClick = { vm.selectPeriod(wider) }) { Text("Ver os ${wider.text.removePrefix("nos ")}") }
            }
            if (state.filtered) TextButton(onClick = vm::clearNewFilters) { Text("Tirar filtros") }
        }
    }
}

@Composable
fun TitleCard(
    t: Title,
    showAdded: Boolean,
    saved: Boolean = false,
    onToggleSave: (() -> Unit)? = null,
    extra: String? = null,
    lead: Tag? = null, // rótulo antes dos do título
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val original = t.originalTitle?.takeIf { !it.equals(t.title, ignoreCase = true) }
    MovieRow(
        posterUrl = t.posterUrl,
        title = t.title + (t.year?.let { " ($it)" } ?: ""),
        tags = listOfNotNull(lead) + t.tags(),
        lines = listOfNotNull(
            extra,
            original?.let { "Original: $it" },
            listOfNotNull(
                t.scoresShort().ifBlank { null },
                if (showAdded) formatIsoDate(t.newsAt)?.let { (if (t.episodeAt != null) "episódio em " else "chegou ") + it.take(5) } else null,
            ).joinToString(" · ").ifBlank { null },
            t.genres.take(3).takeIf { it.isNotEmpty() }?.joinToString(),
            t.facts().ifBlank { null },
        ),
        platforms = t.platforms,
        modifier = modifier,
        action = onToggleSave?.let { toggle -> { SaveHeart(t.title, saved, toggle) } },
        onClick = onClick,
    )
}
