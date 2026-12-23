package com.gilgandi.appfilmes.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.gilgandi.appfilmes.data.ChartEntry
import com.gilgandi.appfilmes.data.SearchType
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date

/** "Populares no Brasil": o ranking do JustWatch, de filmes ou de séries. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PopularTab(state: UiState, vm: MainViewModel, listState: LazyListState) {
    val visible = state.popular
    val hidden = state.chart?.entries.orEmpty().size - visible.size
    PullToRefreshBox(isRefreshing = state.chartLoading, onRefresh = { vm.loadChart(force = true) }, modifier = Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "topo") {
                Column {
                    PeriodPicker(state.chartPeriod, vm::selectChartPeriod, LocalDate.now())
                    ChipRow {
                        listOf(SearchType.MOVIE, SearchType.SHOW).forEach { t ->
                            FilterChip(selected = state.chartType == t, onClick = { vm.selectChartType(t) }, label = { Text(t.label) })
                        }
                        FilterChip(
                            selected = state.chartPortuguese,
                            onClick = vm::toggleChartPortuguese,
                            label = { Text("Em português") },
                            leadingIcon = if (state.chartPortuguese) { { Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) } } else null,
                        )
                    }
                    PopularStatus(state, hidden)
                }
            }
            if (visible.isEmpty()) item(key = "vazio") { PopularEmpty(state, vm) }
            items(visible, key = { it.title.jwId }) { e ->
                val t = e.title
                TitleCard(
                    t,
                    showAdded = false,
                    saved = state.isSaved(t.detailsId),
                    onToggleSave = { vm.toggleSave(t) },
                    extra = e.trend(),
                    lead = Tag("${e.rank}º", TagColors.rank),
                    modifier = Modifier.padding(horizontal = 12.dp),
                ) { vm.open(t) }
            }
        }
    }
}

/** O que mudou desde o ranking anterior. */
private fun ChartEntry.trend(): String? {
    fun places(n: Int) = if (n == 1) "1 posição" else "$n posições"
    return when {
        new -> "Entrou no ranking"
        change > 0 -> "▲ Subiu ${places(change)}"
        change < 0 -> "▼ Caiu ${places(-change)}"
        else -> null
    }
}

@Composable
private fun PopularStatus(state: UiState, hidden: Int) = Column(Modifier.padding(horizontal = 16.dp)) {
    val style = MaterialTheme.typography.labelMedium
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    state.chart?.updatedAt?.let {
        Text("Ranking do JustWatch de " + SimpleDateFormat("dd/MM 'às' HH:mm", PT_BR).format(Date(it)), style = style, color = color)
    }
    if (hidden > 0) Text(
        (if (hidden == 1) "1 título ficou de fora" else "$hidden títulos ficaram de fora") + ": sem áudio em português informado.",
        style = style,
        color = color,
    )
    // Com a lista na tela, o erro é só um aviso: ela continua valendo.
    if (state.chart != null) state.chartError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
}

@Composable
private fun PopularEmpty(state: UiState, vm: MainViewModel) = Column(
    Modifier.fillMaxWidth().padding(24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    when {
        state.chart != null -> Text("Nenhum título do ranking tem áudio em português informado.")
        state.chartError != null -> {
            Text(state.chartError, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = { vm.loadChart(force = true) }) { Text("Tentar de novo") }
        }
        else -> Text("Carregando os mais populares…")
    }
}
