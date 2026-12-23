package com.gilgandi.appfilmes.ui

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.gilgandi.appfilmes.data.Kind
import com.gilgandi.appfilmes.data.Offer

private val LANG_PT = mapOf(
    "pt" to "português", "en" to "inglês", "es" to "espanhol", "fr" to "francês", "de" to "alemão",
    "it" to "italiano", "ja" to "japonês", "ko" to "coreano", "zh" to "chinês", "hi" to "hindi",
)

private fun langList(codes: List<String>): String =
    codes.sortedByDescending { it == "pt" }.joinToString { LANG_PT[it] ?: it }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DetailsScreen(
    ds: DetailsState,
    onBack: () -> Unit,
    onOpen: (com.gilgandi.appfilmes.data.Title) -> Unit,
    saved: Boolean = false,
    watched: Boolean = false,
    onToggleSave: () -> Unit = {},
    onToggleWatched: () -> Unit = {},
    onRetry: () -> Unit = {},
    scroll: androidx.compose.foundation.ScrollState = rememberScrollState(),
) {
    val context = LocalContext.current
    val d = ds.details
    val t = d?.title ?: ds.preview
    val preview = ds.preview
    val name = t?.title ?: ""
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(scroll).padding(bottom = 32.dp)) {
            if (ds.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            // Erro no topo, com botão para tentar de novo (antes ficava escondido no fim da página).
            ds.error?.let {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Não consegui carregar tudo: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                    TextButton(onClick = onRetry, enabled = !ds.loading) { Text("Tentar de novo") }
                }
            }
            d?.backdropUrl?.let { url ->
                AsyncImage(
                    model = url,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                )
            }
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Row {
                    t?.posterUrl?.let { poster ->
                        AsyncImage(
                            model = poster,
                            contentDescription = name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.width(100.dp).height(150.dp).clip(RoundedCornerShape(8.dp)),
                        )
                        Spacer(Modifier.width(14.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        val tags = (preview ?: t)?.let { p ->
                            // Temporadas e dublagem vêm do título completo quando já carregou.
                            val fromFull = setOf(TagColors.seasons, TagColors.dubbed, TagColors.subtitled, TagColors.national, TagColors.paid)
                            p.tags().filter { it.color !in fromFull } + (t ?: p).tags().filter { it.color in fromFull }
                        }.orEmpty()
                        if (tags.isNotEmpty()) { TagRow(tags); Spacer(Modifier.height(6.dp)) }
                        Text(name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                        t?.originalTitle?.takeIf { !it.equals(name, ignoreCase = true) }?.let {
                            Text("Original: $it", style = MaterialTheme.typography.bodyMedium)
                        }
                        Spacer(Modifier.height(6.dp))
                        val info = listOfNotNull(
                            t?.year?.toString(),
                            d?.runtime?.let { if (it >= 60) "${it / 60}h${"%02d".format(it % 60)}" else "$it min" },
                            d?.ageCertification?.let { "Classificação $it" },
                        ).joinToString(" · ")
                        if (info.isNotBlank()) Text(info, style = MaterialTheme.typography.labelLarge)
                    }
                }

                // Notas de vários sites
                t?.let { title ->
                    val scores = listOfNotNull(
                        title.imdbScore?.let { Triple("IMDb", formatScore(it), title.imdbVotes?.let { v -> "${compact(v)} votos" }) },
                        title.tomatoMeter?.let { Triple("Rotten", "$it%", if (title.certifiedFresh) "Fresh" else "críticos") },
                        title.tmdbScore?.let { Triple("TMDB", formatScore(it), "público") },
                        title.jwRating?.let { Triple("JustWatch", "${(it * 100).toInt()}%", "público") },
                    )
                    if (scores.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            scores.forEach { (site, value, sub) -> ScoreBox(site, value, sub, Modifier.weight(1f)) }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                formatIsoDate(t?.releaseDate)?.let { Text("Lançamento: $it", style = MaterialTheme.typography.bodyMedium) }
                if (preview?.kind == Kind.SEASON) {
                    val s = d?.seasons?.find { it.first == preview.season }
                    Text(
                        listOfNotNull(
                            "Temporada ${preview.season ?: "?"}",
                            formatIsoDate(s?.second ?: preview.releaseDate)?.let { "estreou $it" },
                            formatIsoDate(preview.addedAt)?.let { "chegou em $it" },
                            formatIsoDate(preview.episodeAt)?.let { "episódio novo em $it" },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                val genres = t?.genres.orEmpty()
                if (genres.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        genres.forEach { Badge(it) }
                    }
                }

                // Ações
                Spacer(Modifier.height(14.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val trailer = d?.trailerUrl
                        ?: "https://www.youtube.com/results?search_query=" + Uri.encode("$name ${t?.year ?: ""} trailer")
                    FilledTonalButton(onClick = onToggleSave) {
                        Icon(if (saved) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, null)
                        Spacer(Modifier.width(4.dp))
                        Text(if (saved) "Salvo" else "Salvar")
                    }
                    if (saved) {
                        FilledTonalButton(onClick = onToggleWatched) {
                            if (watched) { Icon(Icons.Filled.Check, null); Spacer(Modifier.width(4.dp)) }
                            Text(if (watched) "Assistido" else "Marcar assistido")
                        }
                    }
                    Button(onClick = { context.openUrl(trailer) }) {
                        Icon(Icons.Filled.PlayArrow, null)
                        Spacer(Modifier.width(4.dp))
                        Text("Trailer")
                    }
                    d?.imdbUrl?.let { url -> OutlinedButton(onClick = { context.openUrl(url) }) { Text("IMDb") } }
                    d?.justWatchUrl?.let { url -> OutlinedButton(onClick = { context.openUrl(url) }) { Text("JustWatch") } }
                }

                t?.overview?.let {
                    Spacer(Modifier.height(12.dp))
                    Text(it, style = MaterialTheme.typography.bodyMedium)
                }

                d?.directors?.takeIf { it.isNotEmpty() }?.let {
                    Spacer(Modifier.height(12.dp))
                    Text("Direção", style = MaterialTheme.typography.labelLarge)
                    Text(it.joinToString(), style = MaterialTheme.typography.bodySmall)
                }
                d?.cast?.takeIf { it.isNotEmpty() }?.let { cast ->
                    Spacer(Modifier.height(8.dp))
                    Text("Elenco", style = MaterialTheme.typography.labelLarge)
                    Text(
                        cast.take(12).joinToString { c -> c.name + (c.character?.let { " ($it)" } ?: "") },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                // Comentários e críticas em português
                Spacer(Modifier.height(16.dp))
                Text("Comentários em português", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                val qPt = Uri.encode(name)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilledTonalButton(onClick = { context.openUrl("https://filmow.com/buscar/?q=$qPt") }) { Text("Filmow") }
                    FilledTonalButton(onClick = { context.openUrl("https://www.adorocinema.com/pesquisar/?q=$qPt") }) { Text("AdoroCinema") }
                }

                // Onde assistir, com áudio e legendas
                Spacer(Modifier.height(16.dp))
                Text("Onde assistir no Brasil", style = MaterialTheme.typography.titleMedium)
                val offers = t?.offers.orEmpty()
                if (offers.isEmpty() && !ds.loading) {
                    Text("Não está em nenhuma plataforma no Brasil agora.", style = MaterialTheme.typography.bodySmall)
                }
                listOf(
                    "Assinatura ou grátis" to offers.filter { it.isStreaming },
                    "Aluguel" to offers.filter { it.monetization == "RENT" },
                    "Compra" to offers.filter { it.monetization == "BUY" },
                ).forEach { (label, list) ->
                    val unique = list.distinctBy { it.packageId }
                    if (unique.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(label, style = MaterialTheme.typography.labelLarge)
                        unique.forEach { o -> OfferRow(o, national = t?.national == true) { context.openUrl(o.url) } }
                    }
                }

                // Parecidos (recomendações do JustWatch)
                if (ds.similar.isNotEmpty()) {
                    Spacer(Modifier.height(20.dp))
                    Text("Parecidos", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(ds.similar.size) { i ->
                            val s = ds.similar[i]
                            Box(Modifier.width(112.dp)) { PosterCard(s) { onOpen(s) } }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text("Dados: JustWatch.", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun OfferRow(o: Offer, national: Boolean, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth().padding(top = 6.dp), enabled = o.url != null) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                model = o.icon,
                contentDescription = o.name,
                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(o.name, style = MaterialTheme.typography.titleSmall)
                val dub = if (national) "Nacional" else if ("pt" in o.audio) "Dublado" else if (o.audio.isNotEmpty()) "Sem dublagem" else null
                val sub = if ("pt" in o.subtitles) "legendado" else if (o.subtitles.isNotEmpty()) "sem legenda em pt" else null
                listOfNotNull(dub, sub).joinToString(" · ").takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                if (o.audio.isNotEmpty()) Text("Áudio: " + langList(o.audio), style = MaterialTheme.typography.bodySmall)
                if (o.subtitles.isNotEmpty()) Text("Legendas: " + langList(o.subtitles), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun compact(n: Int): String = when {
    n >= 1_000_000 -> String.format(PT_BR, "%.1f mi", n / 1_000_000.0)
    n >= 1_000 -> String.format(PT_BR, "%.0f mil", n / 1_000.0)
    else -> n.toString()
}

/** Quadro de nota: todos com o mesmo tamanho, texto numa linha só. */
@Composable
private fun ScoreBox(site: String, value: String, sub: String?, modifier: Modifier) {
    Card(modifier.height(84.dp)) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(site, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
            Text(sub ?: "", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
