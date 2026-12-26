package com.gilgandi.appfilmes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gilgandi.appfilmes.R
import com.gilgandi.appfilmes.games.GameRules
import java.time.LocalDate

/** Entrada da lista inteira do Game Pass, no alto das Estreias. */
@Composable
fun PassBanner(state: GamesState, onClick: () -> Unit) {
    val today = LocalDate.now()
    val total = computed(state.games, today) { GameRules.group(GameRules.inPass(state.games, today)).size } ?: 0
    val color = MaterialTheme.colorScheme.onPrimaryContainer
    Row(
        Modifier
            .padding(start = 12.dp, end = 12.dp, top = 8.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.primaryContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_area_games), null, Modifier.size(36.dp), tint = color)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text("Tudo do Game Pass", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = color)
            Text(if (total > 0) "${count(total)}, com busca e filtros" else "O catálogo inteiro, com busca e filtros", style = MaterialTheme.typography.bodySmall, color = color)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = color)
    }
}

/** O catálogo inteiro do Game Pass, e não só o que entrou há pouco. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GamePassScreen(state: GamesState, vm: GamesViewModel, list: LazyGridState) {
    val today = LocalDate.now()
    val f = state.pass
    val shown = computed(state.games, f, today) { state.inPass(today) }
    val genres = remember(state.games) { state.passGenres }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Tudo do Game Pass", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = vm::closePass) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
                actions = { IconButton(onClick = { vm.load(force = true) }, enabled = !state.loading) { Icon(Icons.Filled.Refresh, "Atualizar agora") } },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Area.GAMES.color,
                    navigationIconContentColor = Color.White,
                    titleContentColor = Color.White,
                    actionIconContentColor = Color.White,
                ),
            )
        },
    ) { padding ->
        PullToRefreshBox(isRefreshing = state.loading, onRefresh = { vm.load(force = true) }, modifier = Modifier.padding(padding).fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                SearchField(f.query, "Buscar no Game Pass") { q -> vm.updatePass { it.copy(query = q) } }
                if (shown == null) return@Column
                CoverGrid(list) {
                    wide("topo") {
                        Filters(f, genres, listOf(GameSort.VOTES, GameSort.RATING, GameSort.JOINED, GameSort.NEWEST, GameSort.NAME), passes = true, prices = false, update = vm::updatePass)
                    }
                    wide("estado") {
                        Status(state) {
                            if (shown.groups.isNotEmpty()) Note(count(shown.groups.size) + if (f.query.isBlank() && !f.active) " para Xbox. A capa mostra o plano mais barato que tem o jogo." else " no Game Pass.")
                            Unknown(shown.unknownLanguage)
                        }
                    }
                    if (shown.groups.isEmpty()) wide("vazio") {
                        Empty(state, "Nenhum jogo do Game Pass com essa busca.", clear = if (f.active) { { vm.updatePass { GameFilters(query = it.query, sort = it.sort) } } } else null)
                    }
                    games(shown.groups, vm, plan = true) { g ->
                        if (f.sort == GameSort.JOINED) formatIsoDate(g.passSince)?.let { "Desde $it" }.orEmpty() else g.coverDate()
                    }
                }
            }
        }
    }
}
