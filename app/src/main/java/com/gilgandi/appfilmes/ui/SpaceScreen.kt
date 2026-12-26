package com.gilgandi.appfilmes.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.WindowCompat
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import com.gilgandi.appfilmes.data.ArtColors
import com.gilgandi.appfilmes.data.ArtPalette
import com.gilgandi.appfilmes.data.KidsRules
import com.gilgandi.appfilmes.data.Kind
import com.gilgandi.appfilmes.data.ReleaseFeed
import com.gilgandi.appfilmes.data.SearchType
import com.gilgandi.appfilmes.data.Title
import com.gilgandi.appfilmes.games.Game
import com.gilgandi.appfilmes.games.GameRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Um título ou um jogo nas telas de gênero e na infantil. */
private class SpaceItem(
    val id: String,
    val title: String,
    val poster: String?,
    val art: String?, // imagem do destaque
    val age: String?, // "Livre", "10 anos"
    val language: Tag?,
    val line: String?,
    val onClick: () -> Unit,
)

private class SpaceShelf(val name: String, val items: List<SpaceItem>)

/** Onde a pessoa estava, para voltar ao mesmo ponto depois de abrir um título. */
class SpacePosition(val list: LazyListState) {
    internal val shelves = mutableMapOf<String, LazyListState>()
    internal var highlight: String? = null
}

/** Uma posição por tela, e a última abertura que já teve a animação. */
class SpacePositions {
    private val all = mutableMapOf<String, SpacePosition>()
    internal var played = 0

    fun of(key: String): SpacePosition = all.getOrPut(key) { SpacePosition(LazyListState()) }
}

// ---------------- Filmes e séries ----------------

@Composable
fun KidsTitlesScreen(state: UiState, vm: MainViewModel, positions: SpacePositions) {
    val today = LocalDate.now()
    val movies = state.spaceTitles?.movies.orEmpty()
    val shows = state.spaceTitles?.shows.orEmpty()
    TitlesScreen(
        null, state, vm, positions, KIDS,
        highlights = remember(movies, shows, today) { KidsRules.highlights(movies, shows, today) },
        belongs = { it.forKids },
        popular = listOf("Filmes mais populares" to movies, "Séries mais populares" to shows),
    )
}

/** Um gênero, com filmes ou com séries. */
@Composable
fun GenreTitlesScreen(code: String, state: UiState, vm: MainViewModel, positions: SpacePositions) {
    val theme = GenreThemes.find(GenreThemes.titles, code) ?: return
    val today = LocalDate.now()
    val movies = state.spaceType == SearchType.MOVIE
    val list = state.spaceTitles?.let { if (movies) it.movies else it.shows }.orEmpty()
    TitlesScreen(
        theme, state, vm, positions, "$code-${state.spaceType}",
        highlights = remember(list, today) { KidsRules.highlights(KidsRules.typical(list), emptyList(), today) },
        belongs = { code in it.genreCodes && (it.kind == Kind.MOVIE) == movies },
        popular = listOf(
            "Mais populares" to list,
            "Melhores notas no IMDb" to list.filter { (it.imdbScore ?: 0.0) >= 7 && (it.imdbVotes ?: 0) >= 1000 }.sortedByDescending { it.imdbScore },
        ),
    )
}

@Composable
private fun TitlesScreen(
    theme: GenreTheme?,
    state: UiState,
    vm: MainViewModel,
    positions: SpacePositions,
    key: String,
    highlights: List<Title>,
    belongs: (Title) -> Boolean,
    popular: List<Pair<String, List<Title>>>,
) {
    val today = LocalDate.now()
    val arrived = remember(state.all, key, today) { ReleaseFeed.since(state.all, ReleaseFeed.DAYS, today).filter(belongs).sortedWith(ReleaseFeed.arrivalOrder) }
    val soon = remember(state.upcoming, key, today) { state.upcoming.filter { belongs(it.title) && it.day >= today.toString() } }
    val only = state.spacePortuguese

    fun item(t: Title, line: String?, language: Tag? = t.audioTag()) =
        SpaceItem(t.jwId, t.title, t.posterUrl, t.backdropUrl, t.ageLabel, language, line) { vm.open(t) }
    fun where(t: Title) = t.platforms.firstOrNull()?.name ?: if (t.paidOnly) "Aluguel ou compra" else null
    fun List<Title>.shown() = filter { !only || it.portugueseAudio }

    val hidden = if (!only) 0 else
        ((arrived + popular.flatMap { it.second }).filter { !it.portugueseAudio }.map { it.detailsId } + soon.filter { !it.portugueseAudio }.map { it.title.detailsId }).toSet().size
    SpaceScreen(
        theme = theme,
        visit = state.spaceVisit,
        fallback = Area.MOVIES.color,
        highlights = highlights.map { item(it, listOfNotNull(if (it.kind == Kind.MOVIE) "Filme" else "Série", where(it)).joinToString(" · ")) },
        shelves = listOf(
            SpaceShelf("Chegaram nos últimos ${ReleaseFeed.DAYS} dias", arrived.shown().map { t ->
                item(t, listOfNotNull(t.newsAt?.let { shortDay(it, today) }, where(t)).joinToString(" · "))
            }),
            SpaceShelf("Em breve", soon.filter { !only || it.portugueseAudio }.map { u ->
                val tag = if (u.title.national) u.title.audioTag() else if (u.dubbed) Tag("Deve ter dublagem", TagColors.maybeDubbed) else null
                item(u.title, shortDay(u.day, today) + " · " + (u.where.firstOrNull()?.name ?: "Cinemas"), tag)
            }),
        ) + popular.map { (name, list) -> SpaceShelf(name, list.shown().map { item(it, where(it)) }) },
        note = when (hidden) {
            0 -> null
            1 -> "1 título ficou de fora: sem áudio em português informado."
            else -> "$hidden títulos ficaram de fora: sem áudio em português informado."
        },
        portuguese = only,
        onPortuguese = vm::toggleSpacePortuguese,
        type = if (theme == null) null else state.spaceType,
        onType = vm::selectSpaceType,
        loading = state.spaceLoading,
        error = state.spaceError,
        onRefresh = { vm.loadSpace(force = true) },
        onBack = vm::closeSpace,
        positions = positions,
        position = positions.of(key),
    )
}

// ---------------- Jogos ----------------

/** [theme] nulo = Espaço infantil. */
@Composable
fun SpaceGamesScreen(theme: GenreTheme?, state: GamesState, vm: GamesViewModel, positions: SpacePositions) {
    val today = LocalDate.now()
    val only = state.spacePortuguese

    fun item(g: Game, line: String?) = SpaceItem(
        g.id, g.title, g.posterAt(240), g.posterAt(720), g.age?.let { if (it == "L") "Livre" else "$it anos" },
        // O rótulo inteiro não cabe no cartão estreito.
        g.languageTag().takeIf { !g.languageUnknown }?.let { if (it.color == TagColors.menus) it.copy(text = "Só menus") else it }, line,
    ) { vm.open(g) }
    fun price(g: Game) = when {
        g.passes.isNotEmpty() -> "Game Pass ${g.passes.first().label}"
        g.free -> "Grátis"
        else -> g.price?.let(::formatPrice)
    }

    class Lists(val highlights: List<Game>, val shelves: List<Pair<String, List<Pair<Game, String?>>>>, val hidden: Int)
    val lists = computed(state.games, only, theme, today) {
        val all = state.games.filter { if (theme == null) it.forKids else theme.code in it.genres }
        val shown = all.filter { !only || it.inPortuguese }
        val out = shown.filter { !it.upcoming }
        val byVotes = out.sortedByDescending { it.votes }
        fun List<Game>.top(line: (Game) -> String?) = GameRules.group(this).take(SHELF).map { it.main to line(it.main) }
        Lists(
            KidsRules.highlights(GameRules.group(all).map { it.main }, today, sports = theme != null),
            listOf(
                "Lançados nos últimos ${GameRules.DAYS} dias" to GameRules.releasedSince(shown, GameRules.DAYS, today).sortedByDescending { it.released }
                    .top { g -> listOfNotNull(g.released?.let { shortDay(it, today) }, price(g)).joinToString(" · ") },
                "Em breve" to GameRules.upcoming(shown, today).sortedBy { it.released ?: "9" }.top { g -> g.released?.let { shortDay(it, today) } ?: "Sem data" },
                "No Game Pass" to byVotes.filter { it.passes.isNotEmpty() }.top(::price),
                "Em promoção" to byVotes.filter { it.onSale(today) }.top { g -> g.price?.let { "${formatPrice(it)} · -${g.discount}%" } },
                "Mais avaliados" to byVotes.top(::price),
            ),
            all.size - shown.size,
        )
    }
    SpaceScreen(
        theme = theme,
        visit = state.spaceVisit,
        fallback = Area.GAMES.color,
        highlights = lists?.highlights.orEmpty().map { item(it, price(it)) },
        shelves = lists?.shelves.orEmpty().map { (name, games) -> SpaceShelf(name, games.map { (g, line) -> item(g, line) }) },
        note = when (val n = lists?.hidden ?: 0) {
            0 -> null
            1 -> "1 jogo ficou de fora: sem português informado."
            else -> "$n jogos ficaram de fora: sem português informado."
        },
        portuguese = only,
        onPortuguese = vm::toggleSpacePortuguese,
        loading = state.loading || lists == null,
        error = state.error,
        onRefresh = { vm.load(force = true) },
        onBack = vm::closeSpace,
        positions = positions,
        position = positions.of(theme?.code ?: KIDS),
    )
}

private const val SHELF = 20
private val HIGHLIGHT_HEIGHT = 300.dp

/** "Hoje", "Amanhã" ou "19/12": cabe no cartão estreito. */
private fun shortDay(iso: String, today: LocalDate): String = dayLabel(iso, today).let { if (", " in it) formatIsoDate(iso)!!.take(5) else it }

// ---------------- Tela ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpaceScreen(
    theme: GenreTheme?, // nulo = infantil: as cores vêm do destaque
    visit: Int,
    fallback: Color,
    highlights: List<SpaceItem>,
    shelves: List<SpaceShelf>,
    note: String?,
    portuguese: Boolean,
    onPortuguese: () -> Unit,
    type: SearchType? = null, // filmes ou séries; nulo = não há o que escolher
    onType: (SearchType) -> Unit = {},
    loading: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    positions: SpacePositions,
    position: SpacePosition,
) {
    // Só na abertura: voltar dos detalhes não repete a animação.
    val opening = remember(visit) { (theme != null && positions.played != visit).also { positions.played = visit } }
    // Outros destaques: o carrossel recomeça, no mesmo desenho se ele ainda estiver na lista.
    val pager = key(highlights.map { it.id }) {
        androidx.compose.foundation.pager.rememberPagerState(highlights.indexOfFirst { it.id == position.highlight }.coerceAtLeast(0)) { highlights.size }
    }
    val current = highlights.getOrNull(pager.currentPage)
    SideEffect { current?.let { position.highlight = it.id } }
    val plain = ArtColors(fallback.toArgb(), fallback.toArgb())
    val art = theme?.let { ArtColors(it.main.toArgb(), it.second.toArgb()) } ?: artColors(current?.art, plain)
    val dark = theme?.night == true || isSystemInDarkTheme()
    StatusBarIcons(dark)
    MaterialTheme(colorScheme = spaceColors(art, dark)) {
        val colors = MaterialTheme.colorScheme
        Scaffold(
            containerColor = colors.background,
            topBar = {
                TopAppBar(
                    title = { Text(theme?.name ?: "Espaço infantil", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } },
                    actions = { IconButton(onClick = onRefresh, enabled = !loading) { Icon(Icons.Filled.Refresh, "Atualizar agora") } },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = colors.primaryContainer,
                        scrolledContainerColor = colors.primaryContainer,
                        titleContentColor = colors.onPrimaryContainer,
                        navigationIconContentColor = colors.onPrimaryContainer,
                        actionIconContentColor = colors.onPrimaryContainer,
                    ),
                )
            },
        ) { padding ->
            PullToRefreshBox(isRefreshing = loading, onRefresh = onRefresh, modifier = Modifier.padding(padding).fillMaxSize().drawBehind { if (theme == null) bubbles(colors) else genrePattern(theme, colors.secondaryContainer) }) {
                LazyColumn(Modifier.fillMaxSize(), state = position.list, contentPadding = PaddingValues(top = if (theme == null) 16.dp else 0.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    // O lugar fica reservado desde o início: se entrasse depois, a lista já estaria rolada para baixo dele.
                    if (highlights.isNotEmpty() || loading) item(key = "destaque") {
                        val text = rememberTextMeasurer()
                        val pop by popIn(opening)
                        Column(if (theme == null) Modifier else Modifier.drawBehind { genreScene(theme, text, pop) }.padding(top = SCENE_HEIGHT)) {
                            if (highlights.isNotEmpty()) Highlights(highlights, pager, theme == null)
                            else Box(Modifier.padding(horizontal = 24.dp).fillMaxWidth().height(HIGHLIGHT_HEIGHT).clip(RoundedCornerShape(28.dp)).background(colors.primaryContainer))
                        }
                    }
                    item(key = "filtro") {
                        Column(Modifier.padding(horizontal = 16.dp)) {
                            type?.let { selected ->
                                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                    listOf(SearchType.MOVIE, SearchType.SHOW).forEachIndexed { i, t ->
                                        SegmentedButton(
                                            selected = selected == t,
                                            onClick = { onType(t) },
                                            shape = SegmentedButtonDefaults.itemShape(index = i, count = 2),
                                            colors = SegmentedButtonDefaults.colors(
                                                activeContainerColor = colors.primary, activeContentColor = colors.onPrimary,
                                                inactiveContainerColor = colors.surface, inactiveContentColor = colors.onSurface,
                                            ),
                                        ) { Text(t.label, maxLines = 1) }
                                    }
                                }
                            }
                            FilterChip(
                                selected = portuguese,
                                onClick = onPortuguese,
                                label = { Text("Só em português") },
                                leadingIcon = if (portuguese) { { Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) } } else null,
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = colors.surface,
                                    selectedContainerColor = colors.primary,
                                    selectedLabelColor = colors.onPrimary,
                                    selectedLeadingIconColor = colors.onPrimary,
                                ),
                            )
                            note?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant) }
                            error?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error)
                                TextButton(onClick = onRefresh, enabled = !loading) { Text("Tentar de novo") }
                            }
                        }
                    }
                    val filled = shelves.filter { it.items.isNotEmpty() }
                    if (filled.isEmpty() && error == null) item(key = "vazio") { Centered { Text(if (loading) "Carregando…" else "Nada para mostrar com esse filtro.") } }
                    items(filled, key = { it.name }) { Shelf(it, position.shelves.getOrPut(it.name) { LazyListState() }, theme == null) }
                }
            }
            if (opening) key(visit) { Opening(theme!!) }
        }
    }
}

/** Relógio e bateria claros sobre uma tela escura, mesmo com o Android no tema claro. Ao sair, voltam como estavam. */
@Composable
private fun StatusBarIcons(dark: Boolean) {
    val view = LocalView.current
    DisposableEffect(dark) {
        val window = generateSequence(view.context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        val before = bars?.isAppearanceLightStatusBars
        bars?.isAppearanceLightStatusBars = !dark
        onDispose { if (before != null) bars.isAppearanceLightStatusBars = before }
    }
}

/** Bolhas no fundo, nas duas cores do desenho. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.bubbles(colors: ColorScheme) {
    val w = size.width
    drawCircle(colors.secondaryContainer, w * 0.55f, Offset(w * 0.95f, size.height * 0.12f))
    drawCircle(colors.primaryContainer, w * 0.42f, Offset(w * 0.02f, size.height * 0.55f))
    drawCircle(colors.secondaryContainer, w * 0.3f, Offset(w * 0.9f, size.height * 0.88f))
}

@Composable
private fun Highlights(list: List<SpaceItem>, pager: PagerState, kids: Boolean) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    HorizontalPager(pager, contentPadding = PaddingValues(horizontal = 24.dp), pageSpacing = 12.dp, key = { list[it].id }) { i ->
        val item = list[i]
        Box(
            Modifier.fillMaxWidth().height(HIGHLIGHT_HEIGHT).clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.primaryContainer).clickable(onClick = item.onClick),
        ) {
            // A capa de um jogo é alta: mostra mais a parte de baixo, porque o nome costuma ficar no alto.
            AsyncImage(model = item.art, contentDescription = null, contentScale = ContentScale.Crop, alignment = BiasAlignment(0f, 0.5f), modifier = Modifier.fillMaxSize())
            Column(
                Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000), Color(0xE6000000))))
                    .padding(start = 20.dp, end = 20.dp, top = 56.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(item.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AgeBadge(item.age, kids)
                    item.language?.let { TagChip(it) }
                    item.line?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
    Row(Modifier.padding(top = 10.dp).clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        list.indices.forEach { i ->
            val on = i == pager.currentPage
            Box(Modifier.size(width = if (on) 22.dp else 8.dp, height = 8.dp).clip(CircleShape).background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline))
        }
    }
}

@Composable
private fun Shelf(shelf: SpaceShelf, row: LazyListState, kids: Boolean) = Column {
    Text(
        shelf.name,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() },
    )
    Spacer(Modifier.height(8.dp))
    LazyRow(state = row, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(shelf.items, key = { it.id }) { item ->
            Column(Modifier.width(132.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface).clickable(onClick = item.onClick)) {
                Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(MaterialTheme.colorScheme.primaryContainer)) {
                    AsyncImage(model = item.poster, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    Box(Modifier.align(Alignment.TopStart).padding(8.dp)) { AgeBadge(item.age, kids) }
                    item.language?.let { Box(Modifier.align(Alignment.BottomStart).padding(8.dp)) { TagChip(it, small = true) } }
                }
                Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                    // Duas linhas sempre: os cartões da fila ficam da mesma altura.
                    Text(item.title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(item.line.orEmpty(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Selo da classificação indicativa, nas cores oficiais. Sem classificação, só o infantil diz que não tem. */
@Composable
private fun AgeBadge(age: String?, kids: Boolean) {
    if (age == null && !kids) return
    if (age == null) return TagChip(Tag("Sem classificação", TagColors.menus), small = true)
    val free = age == "Livre"
    val number = if (free) "L" else age.substringBefore(' ')
    val color = when (number) {
        "L" -> Color(0xFF00853E)
        "12" -> Color(0xFFFFCC00)
        "14" -> Color(0xFFF58220)
        "16" -> Color(0xFFD5202A)
        "18" -> Color(0xFF111111)
        else -> Color(0xFF0077B8)
    }
    Text(
        number,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Black,
        color = if (number == "12" || number == "14") Color.Black else Color.White,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color)
            .padding(horizontal = 9.dp, vertical = 3.dp)
            .semantics { contentDescription = if (free) "Classificação livre" else "Classificação $age" },
    )
}

// ---------------- Cores do desenho ----------------

/** Cores já lidas, para voltar a um destaque sem piscar. */
private val known = java.util.concurrent.ConcurrentHashMap<String, ArtColors>()

/** As cores da imagem [url]. Enquanto ela carrega, ficam as de antes; sem imagem ou sem cor nela, [plain]. */
@Composable
private fun artColors(url: String?, plain: ArtColors): ArtColors {
    val context = LocalContext.current
    var colors by remember { mutableStateOf(known[url.orEmpty()] ?: plain) }
    LaunchedEffect(url) {
        if (url != null) colors = known[url] ?: readColors(context, url)?.also { known[url] = it } ?: plain
    }
    return colors
}

private suspend fun readColors(context: Context, url: String): ArtColors? = withContext(Dispatchers.Default) {
    try {
        // Pequena, e fora da memória do vídeo, para dar para ler os pontos.
        val request = ImageRequest.Builder(context).data(url).size(96).allowHardware(false).build()
        val bitmap = context.imageLoader.execute(request).drawable?.toBitmap(96, 96) ?: return@withContext null
        ArtPalette.colors(IntArray(96 * 96).also { bitmap.getPixels(it, 0, 96, 0, 0, 96, 96) })
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}

/** O tema da tela nas cores do desenho. Os tons são fixos, e só a cor muda: o texto dá para ler com qualquer uma. */
@Composable
private fun spaceColors(art: ArtColors, dark: Boolean): ColorScheme {
    @Composable
    fun tone(color: Int, light: Double, night: Double, saturation: Double = 0.9): Color =
        animateColorAsState(Color(ArtPalette.tone(color, if (dark) night else light, saturation)), tween(500), label = "cor").value

    val (main, second) = art
    val text = tone(main, 0.012, 0.86, 0.5)
    val soft = tone(main, 0.06, 0.60, 0.4)
    val page = tone(main, 0.80, 0.014)
    val card = tone(main, 0.95, 0.035, 0.6)
    return (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = tone(main, 0.09, 0.50),
        onPrimary = tone(main, 1.0, 0.01),
        primaryContainer = tone(main, 0.58, 0.05),
        onPrimaryContainer = text,
        secondaryContainer = tone(second, 0.66, 0.035),
        onSecondaryContainer = text,
        background = page,
        onBackground = text,
        surface = card,
        onSurface = text,
        onSurfaceVariant = soft,
        surfaceContainerHigh = card,
        outline = tone(main, 0.30, 0.18, 0.4),
    )
}
