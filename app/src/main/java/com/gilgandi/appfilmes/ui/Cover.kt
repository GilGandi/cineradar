package com.gilgandi.appfilmes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.gilgandi.appfilmes.data.Kind
import com.gilgandi.appfilmes.data.Title
import java.time.LocalDate

/** O cartão de todo o app: capa com os rótulos em cima dela e, embaixo, poucas linhas de texto. O resto fica nos detalhes. */
@Composable
fun CoverCard(
    poster: String?,
    title: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    top: @Composable ColumnScope.() -> Unit = {},
    bottom: @Composable ColumnScope.() -> Unit = {},
    onClick: () -> Unit,
    lines: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.clip(RoundedCornerShape(20.dp)).background(color).clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(MaterialTheme.colorScheme.primaryContainer)) {
            AsyncImage(model = poster, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Column(Modifier.align(Alignment.TopStart).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = top)
            Column(Modifier.align(Alignment.BottomStart).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = bottom)
        }
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            // Duas linhas sempre: os cartões lado a lado ficam da mesma altura.
            Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            lines()
        }
    }
}

@Composable
fun CoverLine(text: String, lines: Int = 1) = Text(
    text,
    style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    minLines = lines,
    maxLines = lines,
    overflow = TextOverflow.Ellipsis,
)

/** Título, foto, gênero e data. */
@Composable
private fun SimpleCard(poster: String?, title: String, genres: List<String>, date: String?, top: List<Tag>, bottom: List<Tag>, onClick: () -> Unit) =
    CoverCard(poster, title, top = { top.forEach { TagChip(it, small = true) } }, bottom = { bottom.forEach { TagChip(it, small = true) } }, onClick = onClick) {
        CoverLine(date.orEmpty())
        CoverLine(genres.take(2).joinToString(), lines = 2)
    }

/** [lead] vem antes do tipo; [kind] e [language] trocam o rótulo do tipo e o do áudio. */
@Composable
fun TitleCover(t: Title, date: String? = t.coverDate(), lead: Tag? = null, kind: Tag = t.kindTag(), language: Tag? = t.audioTag(), onClick: () -> Unit) = SimpleCard(
    t.posterUrl, t.title, t.genres, date,
    top = listOfNotNull(lead, kind),
    bottom = listOfNotNull(if (t.paidOnly) Tag("Aluguel", TagColors.paid) else null, language),
    onClick = onClick,
)

/** O tipo, curto o bastante para a capa. */
private fun Title.kindTag(): Tag = when (kind) {
    Kind.MOVIE -> Tag("Filme", TagColors.movie)
    Kind.SHOW -> Tag("Série", TagColors.show)
    Kind.SEASON -> {
        val new = newEpisodes ?: 1
        if (episodeAt != null) Tag(if (new > 1) "$new episódios" else "Episódio novo", TagColors.newEpisode)
        else if ((season ?: 1) == 1) Tag("Série nova", TagColors.newShow)
        else Tag("Temporada $season", TagColors.newSeason)
    }
}

/** A data de lançamento ou, sem ela, o ano. */
private fun Title.coverDate(): String? = formatIsoDate(releaseDate) ?: year?.toString()

/** "Hoje", "Ontem", "Amanhã", "19/12" ou, de outro ano, "19/12/2025". */
fun shortDate(iso: String, today: LocalDate): String =
    dayLabel(iso, today).let { if (", " in it) formatIsoDate(iso)!!.let { d -> if (iso.take(4) == today.year.toString()) d.take(5) else d } else it }

@Composable
fun GameCover(poster: String?, title: String, genres: List<String>, date: String?, top: List<Tag>, language: Tag?, onClick: () -> Unit) =
    SimpleCard(poster, title, genres, date, top, listOfNotNull(language), onClick)

// ---------------- Grade ----------------

private val EDGE = 12.dp

/** Três capas por linha no celular; com letra grande ou tela maior, o que couber. */
@Composable
fun CoverGrid(state: LazyGridState, modifier: Modifier = Modifier, enabled: Boolean = true, content: LazyGridScope.() -> Unit) = LazyVerticalGrid(
    columns = GridCells.Adaptive(104.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.3f)),
    modifier = modifier.fillMaxSize(),
    state = state,
    contentPadding = PaddingValues(start = EDGE, end = EDGE, bottom = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    userScrollEnabled = enabled,
    content = content,
)

/** Um item da largura da tela, até as bordas: filtros, avisos e títulos de seção. */
fun LazyGridScope.wide(key: Any, content: @Composable () -> Unit) = item(key = key, span = { GridItemSpan(maxLineSpan) }) {
    Box(
        Modifier.layout { measurable, constraints ->
            val edge = EDGE.roundToPx()
            val width = constraints.maxWidth + 2 * edge
            val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
            layout(constraints.maxWidth, placeable.height) { placeable.place(-edge, 0) }
        },
    ) { content() }
}

/** Título de um dia na grade. */
@Composable
fun DayTitle(text: String) = Text(
    text,
    style = MaterialTheme.typography.titleLarge,
    fontWeight = FontWeight.Bold,
    modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() },
)
