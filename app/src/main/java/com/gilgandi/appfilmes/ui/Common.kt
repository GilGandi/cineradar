package com.gilgandi.appfilmes.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
        style = if (small) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = Color.White,
        maxLines = 1,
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

/** Logos das plataformas e o nome delas. */
@Composable
fun PlatformLine(brands: List<Brand>, modifier: Modifier = Modifier) {
    if (brands.isEmpty()) return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        brands.take(3).forEach { PlatformIcon(it, 20.dp) }
        Text(
            brands.joinToString { it.name },
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 2.dp),
        )
    }
}

@Composable
fun PlatformIcon(b: Brand, size: Dp) {
    AsyncImage(model = b.main.icon, contentDescription = null, modifier = Modifier.size(size).clip(RoundedCornerShape(size / 5)))
}

/** Coração dos cartões: salva sem abrir o título. */
@Composable
fun SaveHeart(title: String, saved: Boolean, onToggle: () -> Unit) {
    IconButton(onClick = onToggle) {
        Icon(
            if (saved) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
            contentDescription = if (saved) "Tirar $title dos salvos" else "Salvar $title",
            tint = if (saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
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

/** Notas resumidas: IMDb e Rotten Tomatoes. */
fun Title.scoresShort(): String = listOfNotNull(
    imdbScore?.let { "IMDb " + formatScore(it) },
    tomatoMeter?.let { "Rotten $it%" },
).joinToString(" · ")

/** Para decidir sem abrir: duração, classificação e países ("1h52 · 14 anos · Coreia do Sul"). O que não foi informado não aparece. */
fun Title.facts(): String = listOfNotNull(
    lengthText(),
    ageLabel,
    // O rótulo "Nacional" já diz o país.
    productionCountries.takeIf { !national }?.take(2)
        ?.joinToString { Locale("", it).getDisplayCountry(PT_BR) }?.ifBlank { null },
).joinToString(" · ")

/** Duração do filme, ou quantos episódios a temporada tem e a duração de cada um. */
private fun Title.lengthText(): String? {
    val time = runtime?.takeIf { it > 0 }?.let(::formatRuntime)
    if (kind == Kind.MOVIE) return time
    val count = episodes?.let { if (it == 1) "1 episódio" else "$it episódios" }
    return if (count != null && time != null) "$count de $time" else count ?: time?.let { "$it por episódio" }
}

@Composable
fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { content() }
}

@Composable
fun MovieRow(
    posterUrl: String?,
    title: String,
    tags: List<Tag>,
    lines: List<String>,
    overview: String? = null, // jogos
    platforms: List<Brand> = emptyList(),
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
    price: (@Composable () -> Unit)? = null, // jogos
    onClick: () -> Unit,
) {
    // onClick no próprio Card: o efeito do toque respeita os cantos arredondados.
    Card(onClick = onClick, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = if (action == null) 12.dp else 0.dp)) {
            AsyncImage(
                model = posterUrl,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.width(80.dp).height(120.dp).clip(RoundedCornerShape(8.dp)),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                if (tags.isNotEmpty()) { TagRow(tags); Spacer(Modifier.height(6.dp)) }
                Text(title, style = MaterialTheme.typography.titleMedium)
                price?.invoke()
                PlatformLine(platforms, Modifier.padding(vertical = 3.dp))
                lines.forEach {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                overview?.takeIf { it.isNotBlank() }?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            action?.invoke()
        }
    }
}

/** Cartão de pôster para a grade da busca. */
@Composable
fun PosterCard(t: Title, onClick: () -> Unit) {
    // Sem clip na coluna: os cantos arredondados cortavam o começo da última linha (o ano).
    Column(Modifier.clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            AsyncImage(
                model = t.posterUrl,
                contentDescription = t.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            t.audioTag()?.let { tag ->
                Box(Modifier.align(Alignment.TopStart).padding(6.dp)) { TagChip(tag, small = true) }
            }
            // Até dois logos: com três, eles encostam na nota.
            Row(Modifier.align(Alignment.BottomStart).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                t.platforms.take(2).forEach { PlatformIcon(it, 20.dp) }
            }
            t.imdbScore?.let { s ->
                Text(
                    "★ " + formatScore(s),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xCC000000))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(t.title, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        t.originalTitle?.takeIf { !it.equals(t.title, ignoreCase = true) }?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            listOfNotNull(
                t.year?.toString(),
                if (t.kind == Kind.MOVIE) "Filme" else t.totalSeasons?.let { "$it temp." } ?: "Série",
            ).joinToString(" · "),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val status = when {
            t.platforms.isNotEmpty() -> t.platforms.first().name + if (t.platforms.size > 1) " +${t.platforms.size - 1}" else ""
            t.paidOnly -> "Aluguel ou compra"
            t.cinemaOnly -> "Nos cinemas"
            else -> "Indisponível"
        }
        Text(status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
