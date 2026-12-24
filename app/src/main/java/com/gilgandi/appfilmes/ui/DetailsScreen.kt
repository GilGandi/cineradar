package com.gilgandi.appfilmes.ui

import android.net.Uri
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.gilgandi.appfilmes.data.Brand
import com.gilgandi.appfilmes.data.JustWatchApi
import com.gilgandi.appfilmes.data.DubWikiRules
import com.gilgandi.appfilmes.data.Kind
import com.gilgandi.appfilmes.data.Offer
import com.gilgandi.appfilmes.data.SavedItem
import com.gilgandi.appfilmes.data.brands
import com.gilgandi.appfilmes.data.planLabel
import java.util.Locale

/** Português e inglês primeiro; a Netflix informa mais de 30 línguas, então o resto vira uma contagem. */
private fun langList(codes: List<String>): String {
    val names = codes.sortedBy { listOf("pt", "en").indexOf(it).takeIf { i -> i >= 0 } ?: 2 }.map { Locale(it).getDisplayLanguage(PT_BR) }
    return if (names.size <= 5) names.joinToString() else names.take(4).joinToString() + " e mais ${names.size - 4}"
}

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
    progress: SavedItem? = null,
    onSeen: (season: Int, count: Int) -> Unit = { _, _ -> },
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    scroll: androidx.compose.foundation.ScrollState = rememberScrollState(),
) {
    val context = LocalContext.current
    val d = ds.details
    val t = d?.title ?: ds.preview
    val preview = ds.preview
    val name = t?.title ?: ""
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
                actions = {
                    t?.let { title -> IconButton(onClick = { context.shareTitle(title, d?.justWatchUrl) }) { Icon(Icons.Filled.Share, "Compartilhar") } }
                },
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
                            // O título completo é mais novo que o da lista. Mas, vindo de uma temporada, ele é a série
                            // inteira: áudio e aluguel continuam sendo os da temporada, como no cartão.
                            val fromFull = if (p.kind == Kind.SEASON) setOf(TagColors.seasons) else setOf(TagColors.seasons, TagColors.dubbed, TagColors.subtitled, TagColors.national, TagColors.paid)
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
                            d?.runtime?.let(::formatRuntime),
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
                        // Letra grande: dois por linha, para nada ficar cortado.
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            maxItemsInEachRow = if (LocalDensity.current.fontScale > 1.1f) 2 else 4,
                        ) {
                            scores.forEach { (site, value, sub) -> ScoreBox(site, value, sub, Modifier.weight(1f)) }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                formatIsoDate(t?.releaseDate)?.let { Text("Lançamento: $it", style = MaterialTheme.typography.bodyMedium) }
                if (preview?.kind == Kind.SEASON) {
                    val s = d?.seasons?.find { it.number == preview.season }
                    Text(
                        listOfNotNull(
                            "Temporada ${preview.season ?: "?"}",
                            formatIsoDate(s?.date ?: preview.releaseDate)?.let { "estreou $it" },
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
                            Text(if (watched) "Assistido" else "Já vi")
                        }
                    }
                    Button(onClick = { context.openUrl(trailer) }) {
                        Icon(Icons.Filled.PlayArrow, null)
                        Spacer(Modifier.width(4.dp))
                        Text("Trailer")
                    }
                }

                // Onde assistir, com áudio e legendas
                Spacer(Modifier.height(16.dp))
                Text("Onde assistir no Brasil", style = MaterialTheme.typography.titleMedium)
                val offers = t?.offers.orEmpty()
                if (offers.any { it.monetization == "CINEMA" }) {
                    Text("Em cartaz nos cinemas.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
                } else if (t?.available != true && !ds.loading) {
                    Text("Não está em nenhuma plataforma no Brasil agora.", style = MaterialTheme.typography.bodySmall)
                }
                listOf(
                    "Assinatura ou grátis" to brands(offers.filter { it.isStreaming }),
                    "Aluguel" to brands(offers.filter { it.monetization == "RENT" }).sortedBy { it.main.price ?: Double.MAX_VALUE },
                    "Compra" to brands(offers.filter { it.monetization == "BUY" }).sortedBy { it.main.price ?: Double.MAX_VALUE },
                ).forEach { (label, list) ->
                    if (list.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(label, style = MaterialTheme.typography.labelLarge)
                        list.forEach { b -> BrandRow(b, national = t?.national == true, wiki = b.main.isNetflix && t?.wikiPage != null) { context.openUrl(it.url) } }
                    }
                }

                if (d != null && d.seasons.isNotEmpty()) Seasons(d.seasons, progress, preview?.season, onSeen)

                t?.overview?.let {
                    Spacer(Modifier.height(16.dp))
                    Text("Sinopse", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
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

                // Outros sites
                Spacer(Modifier.height(16.dp))
                Text("Ver em outros sites", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                val qPt = Uri.encode(name)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilledTonalButton(onClick = { context.openUrl("https://filmow.com/buscar/?q=$qPt") }) { Text("Filmow") }
                    FilledTonalButton(onClick = { context.openUrl("https://www.adorocinema.com/pesquisar/?q=$qPt") }) { Text("AdoroCinema") }
                    d?.imdbUrl?.let { url -> OutlinedButton(onClick = { context.openUrl(url) }) { Text("IMDb") } }
                    d?.justWatchUrl?.let { url -> OutlinedButton(onClick = { context.openUrl(url) }) { Text("JustWatch") } }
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
                Text(
                    "Dados: JustWatch." + if (t?.wikiPage == null && offers.any { it.isNetflix && it.audio.isNotEmpty() }) " Áudio da Netflix: Streaming Availability API by Movie of the Night." else "",
                    style = MaterialTheme.typography.labelSmall,
                )
                t?.wikiPage?.let { page ->
                    TextButton(onClick = { context.openUrl(DubWikiRules.pageUrl(page)) }, contentPadding = PaddingValues(0.dp)) {
                        Text("Dublagem na Netflix: Dublagem Wiki (CC BY-SA)", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

/** Uma plataforma. Planos e canais dela ficam na mesma linha, cada um com seu link. */
@Composable
private fun BrandRow(b: Brand, national: Boolean, wiki: Boolean, onOpen: (Offer) -> Unit) {
    val o = b.main
    Card(onClick = { onOpen(o) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp), enabled = o.url != null) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            PlatformIcon(b, 40.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(b.name, style = MaterialTheme.typography.titleSmall)
                planLabel(o.name)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                val dub = if (national) "Nacional" else if (wiki) "Dublado, segundo a Dublagem Wiki" else if ("pt" in b.audio) "Dublado" else if (b.audio.isNotEmpty()) "Sem dublagem" else if (b.main.isNetflix) "Áudio não informado" else null
                val sub = if ("pt" in b.subtitles) "legendado" else if (b.subtitles.isNotEmpty()) "sem legenda em português" else null
                listOfNotNull(dub, sub).joinToString(" · ").takeIf { it.isNotBlank() }?.let {
                    Text(it.replaceFirstChar { c -> c.uppercase() }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                // Da wiki ou da Netflix de outro país, só se sabe da dublagem.
                if (b.audio.isNotEmpty() && !(b.main.isNetflix && !national && b.audio == listOf("pt"))) Text("Áudio: " + langList(b.audio), style = MaterialTheme.typography.bodySmall)
                if (b.subtitles.isNotEmpty()) Text("Legendas: " + langList(b.subtitles), style = MaterialTheme.typography.bodySmall)
                val others = b.offers.drop(1).filter { it.url != null }
                if (others.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    others.forEach { v -> AssistChip(onClick = { onOpen(v) }, label = { Text(planLabel(v.name) ?: v.name) }) }
                }
            }
            o.price?.let { price ->
                Column(horizontalAlignment = Alignment.End) {
                    Text(formatPrice(price), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    o.oldPrice?.takeIf { it > price }?.let {
                        Text("era ${formatPrice(it)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** Temporadas, com até que episódio a pessoa já viu. */
@Composable
private fun Seasons(seasons: List<JustWatchApi.SeasonInfo>, item: SavedItem?, current: Int?, onSeen: (Int, Int) -> Unit) {
    Spacer(Modifier.height(16.dp))
    Text("Temporadas", style = MaterialTheme.typography.titleMedium)
    val next = item?.next
    Text(
        when {
            item == null || item.seenCount == 0 -> "Marque os episódios que já viu para acompanhar a série."
            next == null -> "Você viu tudo."
            else -> "Próximo: temporada ${next.first}, episódio ${next.second}."
        },
        style = MaterialTheme.typography.bodySmall,
    )
    // Séries longas: só a temporada em curso e as vizinhas, até pedir todas.
    var all by rememberSaveable { mutableStateOf(false) }
    val focus = next?.first ?: current ?: seasons.first().number
    val near = seasons.sortedBy { kotlin.math.abs(it.number - focus) }.take(4).map { it.number }.toSet()
    seasons.filter { all || seasons.size <= 5 || it.number in near }.forEach { s ->
        val total = s.episodes
        val seen = item?.seen?.get(s.number) ?: 0
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (s.number == 0) "Especiais" else "Temporada ${s.number}", style = MaterialTheme.typography.bodyLarge)
                Text(
                    listOfNotNull(s.date?.take(4), total?.let { if (seen > 0) "$seen de $it vistos" else "$it episódios" }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (total != null) {
                TextButton(onClick = { onSeen(s.number, seen - 1) }, enabled = seen > 0, modifier = Modifier.semantics { contentDescription = "Menos um episódio visto da temporada ${s.number}" }) { Text("−1") }
                TextButton(onClick = { onSeen(s.number, seen + 1) }, enabled = seen < total, modifier = Modifier.semantics { contentDescription = "Mais um episódio visto da temporada ${s.number}" }) { Text("+1") }
                Checkbox(
                    checked = seen >= total,
                    onCheckedChange = { onSeen(s.number, if (it) total else 0) },
                    modifier = Modifier.semantics { contentDescription = "Vi a temporada ${s.number} inteira" },
                )
            }
        }
    }
    if (!all && seasons.size > 5) TextButton(onClick = { all = true }) { Text("Ver as ${seasons.size} temporadas") }
}

private fun compact(n: Int): String = when {
    n >= 1_000_000 -> String.format(PT_BR, "%.1f mi", n / 1_000_000.0)
    n >= 1_000 -> String.format(PT_BR, "%.0f mil", n / 1_000.0)
    else -> n.toString()
}

/** Quadro de nota: texto numa linha só. */
@Composable
private fun ScoreBox(site: String, value: String, sub: String?, modifier: Modifier) {
    Card(modifier.heightIn(min = 84.dp)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(site, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
            Text(sub ?: "", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
