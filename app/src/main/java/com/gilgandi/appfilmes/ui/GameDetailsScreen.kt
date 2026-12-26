package com.gilgandi.appfilmes.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.gilgandi.appfilmes.data.DubWikiRules
import com.gilgandi.appfilmes.games.Game
import com.gilgandi.appfilmes.games.GameRules
import com.gilgandi.appfilmes.games.Portuguese

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GameDetailsScreen(open: OpenGame, state: GamesState, vm: GamesViewModel, onRemind: () -> Unit, snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val g = open.game
    val d = open.details
    val item = state.saved.find { it.game.id == g.id }
    // As imagens que ampliam ao toque: a capa e, depois dela, as do jogo.
    val cover = g.posterAt(300)?.let { Picture(it, g.posterAt(1080)!!, "Capa de ${g.title}") }
    val shots = d?.screenshots.orEmpty().map { Picture("$it?w=720&h=405", "$it?w=1920&h=1080", "Imagem do jogo") }
    val pictures = listOfNotNull(cover) + shots
    var zoom by rememberSaveable { mutableStateOf<Int?>(null) }
    zoom?.takeIf { it in pictures.indices }?.let { ImageViewer(pictures, it) { zoom = null } }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(g.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = vm::close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
                actions = { IconButton(onClick = { context.shareGame(g) }) { Icon(Icons.Filled.Share, "Compartilhar") } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            if (open.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            open.error?.let {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Não consegui carregar tudo: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                    TextButton(onClick = vm::retryDetails, enabled = !open.loading) { Text("Tentar de novo") }
                }
            }
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Row {
                    cover?.let { p ->
                        AsyncImage(p.small, p.label, Modifier.width(100.dp).height(150.dp).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Ampliar") { zoom = 0 }, contentScale = ContentScale.Crop)
                        Spacer(Modifier.width(14.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        TagRow(g.gameTags())
                        Spacer(Modifier.height(6.dp))
                        Text(g.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                        listOfNotNull(
                            listOfNotNull(g.developer, d?.publisher?.takeIf { !it.equals(g.developer, true) }).joinToString(" · ").ifEmpty { null },
                            formatIsoDate(g.released)?.let { (if (g.upcoming) "Sai em " else "Lançamento: ") + it } ?: if (g.upcoming) "Sem data de lançamento" else null,
                            g.age?.let { "Classificação: " + if (it == "L") "livre" else "$it anos" },
                        ).forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    }
                }

                // Preço e Game Pass
                Spacer(Modifier.height(14.dp))
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        if (g.price == null && g.memberPrice == null) Text(if (g.upcoming) "Ainda sem preço na loja" else "Sem preço na loja do Brasil", style = MaterialTheme.typography.titleMedium)
                        else PriceLine(g, large = true)
                        // Igual ao de agora não diz nada: pode ser só o primeiro preço que o app viu.
                        g.lowest?.takeIf { low -> !g.upcoming && g.price?.let { it > low } == true }?.let {
                            Small("Menor preço desde que o app acompanha: ${formatPrice(it)}" + (g.lowestAt?.let { d -> ", em ${formatIsoDate(d)}" } ?: "") + ".")
                        }
                        when {
                            g.passes.isNotEmpty() -> {
                                Spacer(Modifier.height(8.dp))
                                Text("No Game Pass: " + g.passes.joinToString { it.label }, style = MaterialTheme.typography.titleSmall)
                                g.passSince?.let { Small("Desde ${formatIsoDate(it)}.") }
                                if (g.leaving) Text(
                                    g.leavesOn?.let { "Último dia: ${formatIsoDate(it)}." } ?: "Vai sair em breve. A loja não informa o dia.",
                                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                                )
                            }
                            g.passSoon -> { Spacer(Modifier.height(8.dp)); Text("Anunciado para o Game Pass", style = MaterialTheme.typography.titleSmall) }
                            else -> Small("Fora do Game Pass.")
                        }
                    }
                }

                // Ações
                Spacer(Modifier.height(12.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Action(if (item != null) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, if (item != null) "Salvo" else "Salvar") { vm.toggleSave(g) }
                    if (g.upcoming) {
                        val on = g.id in state.reminders
                        Action(if (on) Icons.Filled.Notifications else Icons.Outlined.Notifications, if (on) "Lembrete ligado" else "Lembrar", onRemind)
                    }
                    if (item != null && !g.upcoming) Action(Icons.Filled.Check, if (item.played) "Já joguei" else "Marcar como jogado") { vm.togglePlayed(g.id) }
                    Action(Icons.Filled.PlayArrow, "Trailer") { context.openUrl("https://www.youtube.com/results?search_query=" + Uri.encode("${GameRules.baseName(g.title)} Xbox trailer")) }
                    Action(Icons.Filled.ShoppingCart, "Abrir na loja") { context.openUrl(g.storeUrl) }
                }

                g.rating?.takeIf { g.votes > 0 }?.let {
                    Spacer(Modifier.height(12.dp))
                    ScoreBox("Jogadores do Xbox", "★ ${formatScore(it)} de 5", "${compact(g.votes)} " + if (g.votes == 1) "avaliação" else "avaliações", Modifier.fillMaxWidth())
                }

                if (open.editions.isNotEmpty()) {
                    Heading("Outras edições")
                    open.editions.forEach { e ->
                        Card(onClick = { vm.open(e) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                                Text(e.title, style = MaterialTheme.typography.titleSmall)
                                PriceLine(e)
                            }
                        }
                    }
                }

                Heading("Português")
                Text(
                    when {
                        g.dubbed -> "Dublado em português do Brasil."
                        g.portuguese == Portuguese.SUBTITLES -> "Legendas em português do Brasil. A loja não lista áudio em português."
                        g.portuguese == Portuguese.MENUS -> "Só menus em português do Brasil. A loja não lista áudio nem legendas."
                        g.portuguese == Portuguese.NONE -> "A loja não lista português do Brasil."
                        else -> if (open.loading) "Consultando a loja…" else if (d?.read == true) "A loja não informou." else "Não foi possível consultar a loja agora."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )

                if (g.genres.isNotEmpty()) {
                    Heading("Gêneros")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { g.genres.forEach { Badge(it) } }
                }

                Heading("Consoles e recursos")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Badge("Xbox Series X|S")
                    if (g.xboxOne) Badge("Xbox One")
                    d?.features.orEmpty().forEach { Badge(it) }
                    d?.size?.takeIf { it > 0 }?.let { Badge("Tamanho: ${formatSize(it)}") }
                }

                (d?.description ?: g.overview)?.let { text ->
                    Heading("Sobre o jogo")
                    var all by rememberSaveable { mutableStateOf(false) }
                    Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = if (all) Int.MAX_VALUE else 8, overflow = TextOverflow.Ellipsis)
                    if (text.length > 350 || text.count { it == '\n' } > 6) TextButton(onClick = { all = !all }, contentPadding = PaddingValues(0.dp)) { Text(if (all) "Mostrar menos" else "Ler tudo") }
                }
            }

            if (shots.isNotEmpty()) {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(shots) { p ->
                        AsyncImage(
                            p.small, p.label,
                            Modifier.width(280.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Ampliar") { zoom = pictures.indexOf(p) },
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
            }

            // Parecidos (sugestões da loja)
            if (open.similar.isNotEmpty()) {
                Column(Modifier.padding(horizontal = 20.dp)) { Heading(if (open.byGenre) "Do mesmo gênero" else "Parecidos") }
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(open.similar, key = { it.id }) { s ->
                        Box(Modifier.width(132.dp)) { GameCard(s, s.coverDate()) { vm.open(s) } }
                    }
                }
            }
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Text("Dados: loja do Xbox no Brasil. O preço final é o da loja.", style = MaterialTheme.typography.labelSmall)
                g.wikiPage?.let { page ->
                    TextButton(onClick = { context.openUrl(DubWikiRules.pageUrl(page)) }, contentPadding = PaddingValues(0.dp)) {
                        Text("Dublagem: Dublagem Wiki (CC BY-SA)", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun Heading(text: String) {
    Spacer(Modifier.height(16.dp))
    Text(text, style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun Small(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Action(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) = FilledTonalButton(onClick = onClick) {
    Icon(icon, null)
    Spacer(Modifier.width(4.dp))
    Text(label)
}

private fun formatSize(bytes: Long): String =
    if (bytes >= 1_000_000_000) String.format(PT_BR, "%.1f GB", bytes / 1e9) else "${(bytes / 1_000_000).coerceAtLeast(1)} MB"

private fun Context.shareGame(g: Game) {
    val price = g.price?.let { if (g.free) "Grátis" else formatPrice(it) + if (g.discount > 0) " (-${g.discount}%)" else "" }
    val pass = if (g.passes.isNotEmpty()) "Está no Game Pass" else null
    val text = listOfNotNull(g.title, listOfNotNull(price, pass).joinToString(" · ").ifEmpty { null }, g.storeUrl).joinToString("\n")
    runCatching { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Compartilhar")) }
}
