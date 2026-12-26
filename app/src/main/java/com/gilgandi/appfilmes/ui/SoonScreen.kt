package com.gilgandi.appfilmes.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.gilgandi.appfilmes.data.Kind
import java.time.LocalDate

private enum class SoonFilter(val label: String) { ALL("Tudo"), MOVIES("Filmes"), SHOWS("Séries"), REMINDERS("Lembretes") }

/** "Em breve": estreias com dia marcado, por dia. O lembrete fica nos detalhes. */
@Composable
fun SoonTab(state: UiState, vm: MainViewModel, listState: LazyGridState) {
    val today = LocalDate.now()
    var filter by rememberSaveable { mutableStateOf(SoonFilter.ALL) }
    val onlyPortuguese = state.soonPortuguese && filter != SoonFilter.REMINDERS // o lembrete foi escolha da pessoa
    val dated = when (filter) {
        SoonFilter.REMINDERS -> state.reminders.values.sortedBy { it.day }
        else -> state.upcoming.filter {
            it.day >= today.toString() && when (filter) {
                SoonFilter.MOVIES -> it.title.kind == Kind.MOVIE
                SoonFilter.SHOWS -> it.title.kind != Kind.MOVIE
                else -> true
            }
        }
    }
    val all = if (onlyPortuguese) dated.filter { it.portugueseAudio } else dated
    val hidden = dated.size - all.size
    Column(Modifier.fillMaxSize()) {
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        ChipRow {
            if (filter != SoonFilter.REMINDERS) FilterChip(
                selected = state.soonPortuguese,
                onClick = vm::toggleSoonPortuguese,
                label = { Text("Em português") },
                leadingIcon = if (state.soonPortuguese) { { Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) } } else null,
            )
            SoonFilter.entries.forEach { f ->
                val n = if (f == SoonFilter.REMINDERS && state.reminders.isNotEmpty()) " · ${state.reminders.size}" else ""
                FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label + n) })
            }
        }
        if (hidden > 0) Text(
            (if (hidden == 1) "1 estreia ficou de fora" else "$hidden estreias ficaram de fora") + ": sem sinal de áudio em português até agora.",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        )
        if (all.isEmpty()) {
            Centered {
                Text(
                    when {
                        filter == SoonFilter.REMINDERS -> "Nenhum lembrete. Abra uma estreia e toque em Lembrar para ser avisado no dia."
                        state.loading -> "Carregando as estreias…"
                        hidden > 0 -> "Nenhuma estreia deve ter áudio em português. Desligue \"Em português\" para ver todas."
                        else -> "Nenhuma estreia com data marcada."
                    },
                )
            }
        } else CoverGrid(listState) {
            all.groupBy { it.day }.forEach { (day, list) ->
                wide(day) { DayTitle(dayLabel(day, today)) }
                items(list, key = { it.title.jwId }) { u ->
                    TitleCover(
                        u.title,
                        date = shortDate(u.day, today),
                        lead = if (u.where.isEmpty()) Tag("Nos cinemas", TagColors.paid) else null,
                        language = when {
                            u.title.national -> Tag("Nacional", TagColors.national)
                            // Ninguém informa a dublagem antes da estreia: é uma previsão, e a cor não é a de "Dublado".
                            u.dubbed -> Tag("Talvez dublado", TagColors.maybeDubbed)
                            else -> null
                        },
                    ) { vm.open(u.title) }
                }
            }
        }
    }
}
