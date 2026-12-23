package com.gilgandi.appfilmes.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.gilgandi.appfilmes.data.Kind
import com.gilgandi.appfilmes.data.SavedItem
import com.gilgandi.appfilmes.data.Title

@Composable
fun SavedTab(state: UiState, vm: MainViewModel, listState: LazyListState) {
    val toWatch = state.saved.filter { !it.watched }
    val watched = state.saved.filter { it.watched }
    var picking by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(4.dp))
        ChipRow {
            FilterChip(selected = state.savedView == SavedView.TO_WATCH, onClick = { vm.setSavedView(SavedView.TO_WATCH) }, label = { Text("Para ver · ${toWatch.size}") })
            FilterChip(selected = state.savedView == SavedView.WATCHED, onClick = { vm.setSavedView(SavedView.WATCHED) }, label = { Text("Assistidos · ${watched.size}") })
            FilterChip(selected = state.savedView == SavedView.FOR_YOU, onClick = { vm.setSavedView(SavedView.FOR_YOU) }, label = { Text("Para você") })
        }
        if (state.savedView == SavedView.FOR_YOU) return@Column ForYou(state, vm)
        val list = if (state.savedView == SavedView.WATCHED) watched else toWatch
        if (list.isEmpty()) {
            Centered {
                Text(
                    when {
                        state.saved.isEmpty() -> "Nada salvo ainda. Toque no coração de um filme ou série."
                        state.savedView == SavedView.WATCHED -> "Nenhum assistido ainda."
                        else -> "Tudo assistido!"
                    },
                )
            }
            return@Column
        }
        LazyColumn(state = listState, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.savedView == SavedView.TO_WATCH && toWatch.size > 1) item(key = "sorteio") {
                FilledTonalButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth()) { Text("O que ver hoje?") }
            }
            items(list, key = { it.title.jwId }) { s ->
                Column {
                    TitleCard(s.title, showAdded = false, extra = progressText(s)) { vm.open(s.title) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        s.next?.let { (season, episode) ->
                            TextButton(onClick = { vm.setSeen(s.title, season, episode) }) { Text("Vi o T$season E$episode") }
                        }
                        TextButton(onClick = { vm.toggleWatched(s.title.jwId) }) { Text(if (s.watched) "Quero rever" else "Já vi") }
                        TextButton(onClick = { vm.removeSaved(s.title.jwId) }) { Text("Remover") }
                    }
                }
            }
        }
    }
    if (picking) PickDialog(vm, onDismiss = { picking = false }) { picking = false; vm.open(it) }
}

private fun progressText(s: SavedItem): String? = s.next?.let { (season, episode) ->
    "Próximo: T$season E$episode · " + if (s.left == 1) "falta 1 episódio" else "faltam ${s.left} episódios"
}

@Composable
private fun ForYou(state: UiState, vm: MainViewModel) {
    LaunchedEffect(state.saved.size) { vm.loadForYou() }
    val savedIds = state.saved.map { it.title.jwId }.toSet()
    val list = state.forYou?.filter { it.jwId !in savedIds }
    when {
        state.saved.isEmpty() -> Centered { Text("Salve alguns títulos para receber sugestões parecidas.") }
        state.forYouLoading && list.isNullOrEmpty() -> Centered { CircularProgressIndicator() }
        list == null -> Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Não consegui buscar as sugestões.", color = MaterialTheme.colorScheme.error)
            TextButton(onClick = vm::loadForYou) { Text("Tentar de novo") }
        }
        list.isEmpty() -> Centered { Text("Nenhuma sugestão por enquanto.") }
        else -> LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "por-que") { Text("Parecidos com o que você salvou por último.", style = MaterialTheme.typography.bodySmall) }
            items(list, key = { it.jwId }) { t -> TitleCard(t, showAdded = false, onToggleSave = { vm.toggleSave(t) }) { vm.open(t) } }
        }
    }
}

/** "O que ver hoje?": sorteia um salvo que já está em algum streaming. */
@Composable
private fun PickDialog(vm: MainViewModel, onDismiss: () -> Unit, onOpen: (Title) -> Unit) {
    var minutes by rememberSaveable { mutableStateOf<Int?>(null) }
    var genre by rememberSaveable { mutableStateOf<String?>(null) }
    val options = vm.watchable(minutes, genre)
    var pickedId by rememberSaveable { mutableStateOf(options.randomOrNull()?.jwId) }
    val picked = options.find { it.jwId == pickedId }
    // Mudou o tempo ou o gênero: o sorteado pode não servir mais.
    LaunchedEffect(minutes, genre) { if (options.none { it.jwId == pickedId }) pickedId = options.randomOrNull()?.jwId }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("O que ver hoje?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Quanto tempo você tem?", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(null to "Tanto faz", 60 to "Até 1h", 100 to "Até 1h40", 130 to "Até 2h10").forEach { (m, label) ->
                        FilterChip(selected = minutes == m, onClick = { minutes = m }, label = { Text(label) })
                    }
                }
                val genres = vm.watchable(null, null).flatMap { it.genres }.distinct().sorted()
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    genres.forEach { g -> FilterChip(selected = genre == g, onClick = { genre = if (genre == g) null else g }, label = { Text(g) }) }
                }
                Spacer(Modifier.height(4.dp))
                if (picked == null) Text("Nenhum salvo que já esteja no streaming serve. Mude o tempo ou o gênero.")
                else MovieRow(
                    posterUrl = picked.posterUrl,
                    title = picked.title,
                    tags = emptyList(),
                    lines = listOfNotNull(
                        listOfNotNull(
                            if (picked.kind == Kind.MOVIE) "Filme" else "Série",
                            picked.runtime?.let { formatRuntime(it) },
                        ).joinToString(" · "),
                        picked.scoresShort().ifBlank { null },
                    ),
                    overview = null,
                    platforms = picked.platforms,
                    onClick = { onOpen(picked) },
                )
            }
        },
        confirmButton = { TextButton(onClick = { picked?.let(onOpen) }, enabled = picked != null) { Text("Abrir") } },
        dismissButton = {
            TextButton(onClick = { pickedId = options.filter { it.jwId != pickedId }.randomOrNull()?.jwId ?: pickedId }, enabled = options.size > 1) { Text("Sortear outro") }
        },
    )
}
