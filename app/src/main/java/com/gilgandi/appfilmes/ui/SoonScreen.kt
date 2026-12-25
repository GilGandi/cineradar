package com.gilgandi.appfilmes.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gilgandi.appfilmes.data.Kind
import com.gilgandi.appfilmes.data.Upcoming
import com.gilgandi.appfilmes.data.brands
import com.gilgandi.appfilmes.notify.DailyNotification
import java.time.LocalDate

private enum class SoonFilter(val label: String) { ALL("Tudo"), MOVIES("Filmes"), SHOWS("Séries"), REMINDERS("Lembretes") }

/** "Em breve": estreias com dia marcado, por dia, com lembrete. */
@Composable
fun SoonTab(state: UiState, vm: MainViewModel, listState: LazyListState, onMessage: (String) -> Unit) {
    val context = LocalContext.current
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
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        if (all.isEmpty()) {
            Centered {
                Text(
                    when {
                        filter == SoonFilter.REMINDERS -> "Nenhum lembrete. Toque no sino de uma estreia para ser avisado no dia."
                        state.loading -> "Carregando as estreias…"
                        hidden > 0 -> "Nenhuma estreia deve ter áudio em português. Desligue \"Em português\" para ver todas."
                        else -> "Nenhuma estreia com data marcada."
                    },
                )
            }
        } else LazyColumn(state = listState, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            all.groupBy { it.day }.forEach { (day, list) ->
                item(key = day) {
                    Text(
                        dayLabel(day, today),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 4.dp).semantics { heading() },
                    )
                }
                items(list, key = { it.title.jwId }) { u ->
                    SoonCard(u, reminder = u.title.jwId in state.reminders, onOpen = { vm.open(u.title) }) {
                        val on = vm.toggleReminder(u)
                        onMessage(
                            when {
                                !on -> "Lembrete desligado"
                                !DailyNotification.allowed(context) || !DailyNotification.isOn(context, DailyNotification.Option.ALL) ->
                                    "Lembrete salvo. Ative as notificações em Configurações."
                                else -> "Aviso em ${formatIsoDate(u.day)?.take(5)}, às ${DailyNotification.time(context)}"
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SoonCard(u: Upcoming, reminder: Boolean, onOpen: () -> Unit, onToggle: () -> Unit) {
    val t = u.title
    val tag = when {
        t.kind == Kind.MOVIE -> Tag("Filme", TagColors.movie)
        (t.season ?: 1) == 1 -> Tag("Série nova", TagColors.newShow)
        else -> Tag("Temporada ${t.season}", TagColors.newSeason)
    }
    MovieRow(
        posterUrl = t.posterUrl,
        title = t.title,
        tags = listOfNotNull(
            tag,
            when {
                t.national -> Tag("Nacional", TagColors.national)
                !u.dubbed -> null
                // Ninguém informa a dublagem antes da estreia: é uma previsão, e a cor não é a de "Dublado".
                else -> Tag("Deve ter dublagem", TagColors.maybeDubbed)
            },
            if (u.where.isEmpty()) Tag("Nos cinemas", TagColors.paid) else null,
        ),
        lines = listOfNotNull(
            t.genres.take(3).joinToString().ifEmpty { null },
            t.facts().ifBlank { null },
            if (u.dubbed && !t.national && (t.season ?: 1) > 1) "Outras temporadas têm dublagem" else null,
        ),
        platforms = brands(u.where),
        action = {
            IconButton(onClick = onToggle) {
                Icon(
                    if (reminder) Icons.Filled.Notifications else Icons.Outlined.Notifications,
                    contentDescription = if (reminder) "Desligar o lembrete de ${t.title}" else "Lembrar da estreia de ${t.title}",
                    tint = if (reminder) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        onClick = onOpen,
    )
}
