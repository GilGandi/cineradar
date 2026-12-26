package com.gilgandi.appfilmes.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.gilgandi.appfilmes.data.Brand
import com.gilgandi.appfilmes.data.Kind
import com.gilgandi.appfilmes.data.Title
import java.time.LocalDate
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

val PT_BR: Locale = Locale("pt", "BR")

fun Context.openUrl(url: String?) {
    if (url.isNullOrBlank()) return
    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

fun formatIsoDate(iso: String?): String? = iso?.takeIf { it.length >= 10 }?.let {
    "${it.substring(8, 10)}/${it.substring(5, 7)}/${it.substring(0, 4)}"
}

fun formatScore(v: Double): String = String.format(PT_BR, "%.1f", v)

fun formatRuntime(min: Int): String = if (min >= 60) "${min / 60}h${"%02d".format(min % 60)}" else "$min min"

fun formatPrice(v: Double): String = String.format(PT_BR, "R$ %,.2f", v)

/** "Hoje", "Ontem", "Amanhã" ou "sexta, 19/12" (com o ano se for outro). */
fun dayLabel(iso: String, today: LocalDate): String {
    val day = LocalDate.parse(iso)
    return when (ChronoUnit.DAYS.between(today, day)) {
        0L -> "Hoje"
        -1L -> "Ontem"
        1L -> "Amanhã"
        else -> {
            val week = day.dayOfWeek.getDisplayName(TextStyle.FULL, PT_BR).substringBefore('-').replaceFirstChar { it.uppercase() }
            "$week, " + formatIsoDate(iso)!!.let { if (day.year == today.year) it.take(5) else it }
        }
    }
}

/** Mensagem para compartilhar. O link do JustWatch mostra o pôster no WhatsApp. */
fun shareText(t: Title, link: String?): String {
    val where = when {
        t.platforms.isNotEmpty() -> t.platforms.joinToString { it.name }
        t.paidOnly -> "aluguel ou compra"
        t.cinemaOnly -> "nos cinemas"
        else -> null
    }
    return listOfNotNull(
        t.title + (t.year?.let { " ($it)" } ?: "") + (t.imdbScore?.let { " · IMDb " + formatScore(it) } ?: ""),
        where?.let { "Onde assistir: $it" },
        link,
    ).joinToString("\n")
}

fun Context.shareTitle(t: Title, link: String?) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shareText(t, link))
    runCatching { startActivity(Intent.createChooser(send, "Compartilhar")) }
}

// ---------------- Rótulos coloridos ----------------

/** Um rótulo: texto e cor de fundo (o texto é sempre branco). */
data class Tag(val text: String, val color: Color)

object TagColors {
    val movie = Color(0xFF6A3FB5) // roxo
    val show = Color(0xFFB83280) // rosa
    val newShow = Color(0xFFB8480B) // laranja
    val newSeason = Color(0xFF0E7C86) // azul-petróleo
    val newEpisode = Color(0xFF4A5568) // cinza-azulado
    val dubbed = Color(0xFF2E7D32) // verde
    val maybeDubbed = Color(0xFF55665A) // cinza-esverdeado: previsão
    val subtitled = Color(0xFF9A6700) // âmbar
    val foreign = Color(0xFF6B4E57) // vinho acinzentado
    val national = Color(0xFF00883A) // verde-bandeira
    val seasons = Color(0xFF1E5FB3) // azul
    val paid = Color(0xFF8D3B2F) // tijolo
    val streaming = Color(0xFF0E7C86) // azul-petróleo
    val rank = Color(0xFF1F2937) // grafite
    val pass = Color(0xFF107C10) // verde do Xbox
    val leaving = Color(0xFFB3261E) // vermelho
    val sale = Color(0xFFB8480B) // laranja
    val menus = Color(0xFF55606E) // cinza-azulado
}

/** Rótulos do título: tipo, temporadas, dublado e se só dá para alugar ou comprar. */
fun Title.tags(): List<Tag> = listOfNotNull(
    when (kind) {
        Kind.MOVIE -> Tag("Filme", TagColors.movie)
        Kind.SHOW -> Tag("Série", TagColors.show)
        Kind.SEASON -> if (episodeAt != null) Tag(
            (if ((newEpisodes ?: 1) > 1) "$newEpisodes episódios novos" else "Episódio novo") + (season?.let { " · T$it" } ?: ""),
            TagColors.newEpisode,
        )
        else if (season == 1) Tag("Série nova", TagColors.newShow)
        else Tag("Nova temporada" + (season?.let { " $it" } ?: ""), TagColors.newSeason)
    },
    totalSeasons?.takeIf { kind != Kind.MOVIE }?.let { Tag("$it temporada" + if (it > 1) "s" else "", TagColors.seasons) },
    audioTag(),
    if (paidOnly) Tag("Aluguel ou compra", TagColors.paid) else null,
)

/** Nacional (produção brasileira), Dublado, Legendado ou, quando se sabe que falta, sem dublagem e sem legenda. */
fun Title.audioTag(): Tag? = when {
    national -> Tag("Nacional", TagColors.national)
    dubbed -> Tag("Dublado", TagColors.dubbed)
    subtitled -> Tag("Legendado", TagColors.subtitled)
    noPortuguese -> Tag("Sem português", TagColors.foreign)
    undubbed -> Tag("Sem dublagem", TagColors.foreign)
    else -> null
}

@Composable
fun TagChip(tag: Tag, small: Boolean = false) {
    Text(
        tag.text,
        style = if (small) MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp) else MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = Color.White,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(tag.color)
            .padding(horizontal = if (small) 5.dp else 7.dp, vertical = 2.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagRow(tags: List<Tag>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        tags.forEach { TagChip(it) }
    }
}

@Composable
fun PlatformIcon(b: Brand, size: Dp) {
    AsyncImage(model = b.main.icon, contentDescription = null, modifier = Modifier.size(size).clip(RoundedCornerShape(size / 5)))
}

/** Rótulo neutro (gêneros). */
@Composable
fun Badge(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { content() }
}

