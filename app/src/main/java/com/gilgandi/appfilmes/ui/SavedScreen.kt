package com.gilgandi.appfilmes.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.gilgandi.appfilmes.data.Title

@Composable
fun SavedTab(state: UiState, vm: MainViewModel, listState: LazyGridState) {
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
                        state.saved.isEmpty() -> "Nada salvo ainda. Abra um filme ou série e toque em Salvar."
                        state.savedView == SavedView.WATCHED -> "Nenhum assistido ainda."
                        else -> "Tudo assistido!"
                    },
                )
            }
            return@Column
        }
        CoverGrid(listState) {
            if (state.savedView == SavedView.TO_WATCH && toWatch.size > 1) wide("sorteio") {
                FilledTonalButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) { Text("O que ver hoje?") }
            }
            items(list, key = { it.title.jwId }) { s ->
                TitleCover(s.title, lead = s.next?.let { (season, episode) -> Tag("Ver T$season E$episode", TagColors.rank) }) { vm.open(s.title) }
            }
        }
    }
    if (picking) PickDialog(vm, onDismiss = { picking = false }) { picking = false; vm.open(it) }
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
        else -> CoverGrid(rememberLazyGridState()) {
            wide("por-que") { Text("Parecidos com o que você salvou por último.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp)) }
            items(list, key = { it.jwId }) { t -> TitleCover(t) { vm.open(t) } }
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
                else Box(Modifier.width(150.dp).align(Alignment.CenterHorizontally)) { TitleCover(picked) { onOpen(picked) } }
            }
        },
        confirmButton = { TextButton(onClick = { picked?.let(onOpen) }, enabled = picked != null) { Text("Abrir") } },
        dismissButton = {
            TextButton(onClick = { pickedId = options.filter { it.jwId != pickedId }.randomOrNull()?.jwId ?: pickedId }, enabled = options.size > 1) { Text("Sortear outro") }
        },
    )
}
