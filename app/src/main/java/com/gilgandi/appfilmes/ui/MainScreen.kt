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
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gilgandi.appfilmes.BuildConfig
import com.gilgandi.appfilmes.data.Title
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(vm: MainViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    var showAbout by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Guardados aqui para a lista voltar no mesmo lugar depois de fechar os detalhes.
    val newListState = rememberLazyListState()
    val searchGridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val snackbar = remember { SnackbarHostState() }
    // Rolagem de cada página de detalhes, para voltar no mesmo ponto ao sair de um "parecido".
    val detailScroll = remember { mutableMapOf<String, androidx.compose.foundation.ScrollState>() }

    // Filtro mudou: a lista volta ao topo (antes ficava no meio da lista nova).
    LaunchedEffect(state.period, state.genre, state.showMovies, state.showSeries, state.dubbedOnly) {
        if (newListState.firstVisibleItemIndex > 0) newListState.scrollToItem(0)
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
                onToggleSave = { vm.toggleSave(details) },
                onToggleWatched = { vm.toggleWatched(details.jwId) },
                onRetry = vm::retryDetails,
                scroll = detailScroll.getOrPut(details.jwId) { androidx.compose.foundation.ScrollState(0) },
            )
        }
        return
    }

    // Voltar nas abas Buscar/Salvos leva para Lançamentos em vez de fechar o app.
    BackHandler(enabled = state.tab != Tab.NEW) { vm.selectTab(Tab.NEW) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (state.tab) {
                            Tab.NEW -> "Lançamentos"
                            Tab.SEARCH -> "Buscar"
                            Tab.SAVED -> "Salvos"
                        },
                    )
                },
                actions = {
                    if (state.tab == Tab.NEW) {
                        IconButton(onClick = { vm.load(force = true) }, enabled = !state.loading) {
                            Icon(Icons.Filled.Refresh, "Atualizar agora")
                        }
                    }
                    IconButton(onClick = { showSettings = true }) { Icon(Icons.Filled.Settings, "Configurações") }
                    IconButton(onClick = { showAbout = true }) { Icon(Icons.Filled.Info, "Sobre") }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = state.tab == Tab.NEW,
                    onClick = { vm.selectTab(Tab.NEW) },
                    icon = { Icon(Icons.Filled.Star, null) },
                    label = { Text("Lançamentos") },
                )
                NavigationBarItem(
                    selected = state.tab == Tab.SEARCH,
                    onClick = { vm.selectTab(Tab.SEARCH) },
                    icon = { Icon(Icons.Filled.Search, null) },
                    label = { Text("Buscar") },
                )
                NavigationBarItem(
                    selected = state.tab == Tab.SAVED,
                    onClick = { vm.selectTab(Tab.SAVED) },
                    icon = { Icon(Icons.Filled.Favorite, null) },
                    label = { Text("Salvos") },
                )
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (state.tab) {
                Tab.NEW -> NewTab(state, vm, newListState)
                Tab.SEARCH -> SearchTab(state, vm, searchGridState)
                Tab.SAVED -> SavedTab(state, vm)
            }
        }
    }

    if (showSettings) {
        SettingsDialog(onDismiss = { showSettings = false }, onSaved = { msg -> scope.launch { snackbar.showSnackbar(msg) } })
    }

    if (showAbout) {
        AlertDialog(
            onDismissRequest = { showAbout = false },
            title = { Text("CineRadar ${BuildConfig.VERSION_NAME}") },
            text = {
                Text(
                    "Dados do JustWatch (Brasil). Os lançamentos são atualizados várias vezes por dia no repositório " +
                        "do app; os filtros funcionam sem internet. A hora da notificação diária " +
                        "fica em Configurações.",
                )
            },
            confirmButton = { TextButton(onClick = { showAbout = false }) { Text("OK") } },
            dismissButton = {
                TextButton(onClick = { vm.clearCache(); showAbout = false }) { Text("Recarregar tudo") }
            },
        )
    }
}

@Composable
private fun ChipRow(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun NewTab(state: UiState, vm: MainViewModel, listState: LazyListState) {
    val visible = state.visible
    val genres = state.genres
    Column(Modifier.fillMaxSize()) {
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
            Period.entries.forEachIndexed { i, p ->
                SegmentedButton(
                    selected = state.period == p,
                    onClick = { vm.selectPeriod(p) },
                    shape = SegmentedButtonDefaults.itemShape(index = i, count = Period.entries.size),
                ) { Text(p.label) }
            }
        }
        ChipRow {
            FilterChip(
                selected = state.showMovies,
                onClick = vm::toggleMovies,
                label = { Text("Filmes") },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primaryContainer),
            )
            FilterChip(
                selected = state.showSeries,
                onClick = vm::toggleSeries,
                label = { Text("Séries") },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primaryContainer),
            )
            FilterChip(
                selected = state.dubbedOnly,
                onClick = vm::toggleDubbedOnly,
                label = { Text("Só dublados") },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primaryContainer),
            )
        }
        if (genres.isNotEmpty()) {
            ChipRow {
                genres.forEach { g ->
                    FilterChip(
                        selected = state.genre == g,
                        onClick = { vm.selectGenre(g) },
                        label = { Text(g) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer),
                    )
                }
            }
        }
        val updated = state.loadedAt?.let { SimpleDateFormat("dd/MM 'às' HH:mm", PT_BR).format(Date(it)) }
        Text(
            listOfNotNull("${visible.size} ${if (visible.size == 1) "novidade" else "novidades"} ${state.period.text}", updated?.let { "atualizado $it" }).joinToString(" · "),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        state.error?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
        }
        when {
            visible.isEmpty() && state.loading -> Centered { Text("Carregando os lançamentos…") }
            visible.isEmpty() && state.all.isNotEmpty() -> Centered {
                Text(if (state.period == Period.MONTH) "Nada com esses filtros." else "Nada ${state.period.text} com esses filtros. Veja um período maior.")
            }
            visible.isEmpty() -> Centered { Text("Nenhum lançamento encontrado.") }
            else -> LazyColumn(state = listState, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(visible, key = { it.jwId }) { t -> TitleCard(t, showAdded = true) { vm.open(t) } }
            }
        }
    }
}

@Composable
fun TitleCard(t: Title, showAdded: Boolean, onClick: () -> Unit) {
    val original = t.originalTitle?.takeIf { !it.equals(t.title, ignoreCase = true) }
    MovieRow(
        posterUrl = t.posterUrl,
        title = t.title + (t.year?.let { " ($it)" } ?: ""),
        tags = t.tags(),
        lines = listOfNotNull(
            original?.let { "Original: $it" },
            listOfNotNull(
                t.scoresShort().ifBlank { null },
                if (showAdded) formatIsoDate(t.newsAt)?.let { (if (t.episodeAt != null) "episódio em " else "chegou ") + it.take(5) } else null,
            ).joinToString(" · ").ifBlank { null },
            t.genres.take(3).takeIf { it.isNotEmpty() }?.joinToString(),
        ),
        overview = t.overview,
        onClick = onClick,
    )
}

@Composable
private fun SavedTab(state: UiState, vm: MainViewModel) {
    val toWatch = state.saved.filter { !it.watched }
    val watched = state.saved.filter { it.watched }
    val list = if (state.showWatched) watched else toWatch
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(4.dp))
        ChipRow {
            FilterChip(selected = !state.showWatched, onClick = { vm.setShowWatched(false) }, label = { Text("Para ver · ${toWatch.size}") })
            FilterChip(selected = state.showWatched, onClick = { vm.setShowWatched(true) }, label = { Text("Assistidos · ${watched.size}") })
        }
        if (list.isEmpty()) {
            Centered {
                Text(
                    if (state.saved.isEmpty()) "Nada salvo ainda. Abra um filme ou série e toque em Salvar."
                    else if (state.showWatched) "Nenhum assistido ainda." else "Tudo assistido!",
                )
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(list, key = { it.title.jwId }) { s ->
                    Column {
                        TitleCard(s.title, showAdded = false) { vm.open(s.title) }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { vm.toggleWatched(s.title.jwId) }) {
                                Text(if (s.watched) "Voltar para \"Para ver\"" else "Marcar assistido")
                            }
                            TextButton(onClick = { vm.removeSaved(s.title.jwId) }) { Text("Remover") }
                        }
                    }
                }
            }
        }
    }
}
