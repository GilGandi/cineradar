package com.gilgandi.appfilmes.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.gilgandi.appfilmes.data.GENRES
import com.gilgandi.appfilmes.data.SearchFilters
import com.gilgandi.appfilmes.data.SearchType
import com.gilgandi.appfilmes.data.SortBy
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchTab(state: UiState, vm: MainViewModel, gridState: LazyGridState) {
    val f = state.filters
    val focus = LocalFocusManager.current
    var showFilters by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }

    // Rolagem infinita: perto do fim, carrega mais.
    val nearEnd by remember {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= gridState.layoutInfo.totalItemsCount - 6
        }
    }
    LaunchedEffect(nearEnd, state.results.size) {
        if (nearEnd && state.results.isNotEmpty()) vm.loadMore()
    }

    Column(Modifier.fillMaxSize()) {
        // Barra de busca
        TextField(
            value = f.query,
            onValueChange = vm::onQueryChange,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = {
                if (f.query.isNotEmpty()) IconButton(onClick = { vm.onQueryChange("") }) { Icon(Icons.Filled.Clear, "Limpar") }
            },
            placeholder = { Text("Buscar filmes e séries") },
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        )

        // Chips rápidos
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SortChip(f.sort) { s ->
                // "Mais temporadas" só faz sentido para séries.
                vm.updateFilters { it.copy(sort = s, type = if (s == SortBy.SEASONS) SearchType.SHOW else it.type) }
            }
            val active = activeFilterCount(f)
            FilterChip(
                selected = active > 0,
                onClick = { showFilters = true },
                leadingIcon = { Icon(Icons.Filled.List, null, Modifier.size(18.dp)) },
                label = { Text(if (active > 0) "Filtros · $active" else "Filtros") },
            )
            listOf(SearchType.BOTH to "Tudo", SearchType.MOVIE to "Filmes", SearchType.SHOW to "Séries").forEach { (type, label) ->
                FilterChip(
                    selected = f.type == type,
                    onClick = {
                        vm.updateFilters {
                            it.copy(type = type, sort = if (it.sort == SortBy.SEASONS && type != SearchType.SHOW) SortBy.POPULAR else it.sort)
                        }
                    },
                    label = { Text(label) },
                )
            }
            FilterChip(
                selected = f.dubbed,
                onClick = { vm.updateFilters { it.copy(dubbed = !it.dubbed) } },
                leadingIcon = if (f.dubbed) { { Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) } } else null,
                label = { Text("Em português") },
            )
            // Filtro que vem ligado: fica à vista, e um toque desliga.
            if (f.hidingKids) FilterChip(
                selected = true,
                onClick = { vm.updateFilters { it.copy(hideKids = false) } },
                label = { Text("Sem infantis") },
                trailingIcon = { Icon(Icons.Filled.Clear, "Mostrar infantis", Modifier.size(18.dp)) },
            )
        }

        // Indicador de busca sempre visível enquanto carrega uma nova lista.
        if (state.refreshing) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Buscando…", style = MaterialTheme.typography.labelLarge)
            }
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        val heading = if (f.isEmpty) f.sort.heading else null
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Adaptive(minSize = 108.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            // Lista antiga fica apagada enquanto a nova carrega.
            modifier = Modifier.fillMaxSize().alpha(if (state.refreshing) 0.35f else 1f),
            userScrollEnabled = !state.refreshing,
        ) {
            heading?.let {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(it, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
            }
            when {
                // Erro numa busca nova (ou sem nada na tela): mensagem no lugar da lista.
                state.searchError != null && (!state.searchErrorOnMore || state.results.isEmpty()) -> item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(state.searchError, color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = vm::retrySearch) { Text("Tentar de novo") }
                    }
                }
                state.results.isEmpty() && state.searched && !state.searching -> item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.hasMore) {
                            Text("Nada entre os ${state.nextOffset} títulos mais populares.")
                            Button(onClick = vm::loadMore) { Text("Procurar mais") }
                        } else Text("Nada encontrado." + if (f.isEmpty || activeFilterCount(f) == 0 && !f.dubbed && f.type == SearchType.BOTH) "" else " Tente tirar algum filtro.")
                    }
                }
                else -> {
                    items(state.results, key = { it.jwId }) { t -> PosterCard(t) { vm.open(t) } }
                    if (state.searching && !state.refreshing) item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    }
                    // Falhou só o "carregar mais": a lista fica, com aviso no fim.
                    if (state.searchError != null && state.searchErrorOnMore) item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(Modifier.fillMaxWidth().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Não consegui carregar mais.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = vm::retrySearch) { Text("Tentar de novo") }
                        }
                    }
                }
            }
        }
    }

    if (showFilters) {
        FiltersSheet(f, vm, resultsCount = state.results.size, onClose = { showFilters = false })
    }
}

private fun activeFilterCount(f: SearchFilters): Int = listOf(
    f.genres.isNotEmpty(),
    f.yearFrom != null,
    f.seasonsActive,
    f.minImdb != null,
).count { it }

@Composable
private fun SortChip(current: SortBy, onPick: (SortBy) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = false,
            onClick = { open = true },
            label = { Text(current.label) },
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(18.dp)) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            SortBy.entries.forEach { s ->
                DropdownMenuItem(
                    text = { Text(s.label, fontWeight = if (s == current) FontWeight.SemiBold else null) },
                    leadingIcon = { if (s == current) Icon(Icons.Filled.Check, null) else Spacer(Modifier.size(24.dp)) },
                    onClick = { onPick(s); open = false },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FiltersSheet(f: SearchFilters, vm: MainViewModel, resultsCount: Int, onClose: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onClose, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Filtros", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.updateFilters { SearchFilters(query = it.query, type = it.type, dubbed = it.dubbed, sort = it.sort, hideKids = it.hideKids) } }) {
                    Text("Limpar")
                }
            }

            Group("Gêneros") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GENRES.forEach { (code, label) ->
                        val sel = code in f.genres
                        FilterChip(
                            selected = sel,
                            onClick = { vm.updateFilters { it.copy(genres = if (sel) it.genres - code else it.genres + code) } },
                            label = { Text(label) },
                        )
                    }
                }
                if (f.genres.size > 1) {
                    Spacer(Modifier.height(4.dp))
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = f.matchAll,
                            onClick = { vm.updateFilters { it.copy(matchAll = true) } },
                            shape = SegmentedButtonDefaults.itemShape(0, 2),
                        ) { Text("Todos juntos") }
                        SegmentedButton(
                            selected = !f.matchAll,
                            onClick = { vm.updateFilters { it.copy(matchAll = false) } },
                            shape = SegmentedButtonDefaults.itemShape(1, 2),
                        ) { Text("Qualquer um") }
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Ocultar infantis", style = MaterialTheme.typography.titleSmall)
                    Text("Só ao explorar: buscas pelo nome mostram tudo. Vale para animação Livre ou 10 anos", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = f.hideKids, onCheckedChange = { c -> vm.updateFilters { it.copy(hideKids = c) } })
            }

            val year = LocalDate.now().year
            Group("Lançado a partir de") {
                ChoiceChips(
                    options = listOf(null, year - 1, year - 5, 2010, 2000, 1990),
                    selected = f.yearFrom,
                    label = { it?.toString() ?: "Qualquer ano" },
                    extra = {
                        NumberChip(
                            value = f.yearFrom,
                            presets = listOf(year - 1, year - 5, 2010, 2000, 1990),
                            placeholder = "Outro ano",
                            maxDigits = 4,
                            valid = { it in 1900..year + 1 },
                        ) { v -> vm.updateFilters { it.copy(yearFrom = v) } }
                    },
                ) { v -> vm.updateFilters { it.copy(yearFrom = v) } }
            }

            if (f.type != SearchType.MOVIE) {
                Group("Temporadas (séries)") {
                    ChoiceChips(
                        options = listOf(null, 2, 3, 5, 8),
                        selected = f.seasonsMin,
                        label = { it?.let { n -> "$n ou mais" } ?: "Qualquer" },
                        extra = {
                            NumberChip(
                                value = f.seasonsMin,
                                presets = listOf(2, 3, 5, 8),
                                placeholder = "Outro",
                                suffix = " ou mais",
                                width = 116.dp,
                                maxDigits = 2,
                                valid = { it in 1..99 },
                            ) { v -> vm.updateFilters { it.copy(seasonsMin = v) } }
                        },
                    ) { v -> vm.updateFilters { it.copy(seasonsMin = v) } }
                }
            }

            Group("Nota IMDb") {
                ChoiceChips(
                    options = listOf<Double?>(null, 6.0, 7.0, 7.5, 8.0),
                    selected = f.minImdb,
                    label = { it?.let { v -> formatScore(v) + " ou mais" } ?: "Qualquer" },
                ) { v -> vm.updateFilters { it.copy(minImdb = v) } }
            }

            Button(onClick = onClose, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Text(if (resultsCount > 0) "Ver resultados" else "Fechar")
            }
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceChips(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    extra: (@Composable () -> Unit)? = null,
    onPick: (T) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
        options.forEach { o ->
            FilterChip(selected = o == selected, onClick = { onPick(o) }, label = { Text(label(o)) })
        }
        extra?.let { Box(Modifier.align(Alignment.CenterVertically)) { it() } }
    }
}

/**
 * Botão do tamanho dos outros chips onde dá para digitar um número "a partir de".
 * Só aplica quando o número é válido; apagar tira o filtro. Fica marcado quando o
 * valor digitado não é um dos atalhos.
 */
@Composable
private fun NumberChip(
    value: Int?,
    presets: List<Int>,
    placeholder: String,
    maxDigits: Int,
    valid: (Int) -> Boolean,
    suffix: String = "",
    width: androidx.compose.ui.unit.Dp = 112.dp,
    onValue: (Int?) -> Unit,
) {
    val focus = LocalFocusManager.current
    val custom = value?.takeIf { it !in presets }
    var text by remember(custom) { mutableStateOf(custom?.toString() ?: "") }
    var focused by remember { mutableStateOf(false) }
    val selected = custom != null
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(8.dp)
    val textStyle = MaterialTheme.typography.labelLarge.copy(
        color = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
    )
    androidx.compose.foundation.text.BasicTextField(
        value = text,
        onValueChange = { raw ->
            val digits = raw.filter { it.isDigit() }.take(maxDigits)
            text = digits
            val v = digits.toIntOrNull()
            when {
                digits.isEmpty() -> if (custom != null) onValue(null)
                v != null && valid(v) && (maxDigits != 4 || digits.length == 4) && v != value -> onValue(v)
            }
        },
        singleLine = true,
        textStyle = textStyle,
        cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        modifier = Modifier
            .height(32.dp)
            .width(width)
            .onFocusChanged { focused = it.isFocused },
        decorationBox = { inner ->
            Row(
                Modifier
                    .fillMaxHeight()
                    .clip(shape)
                    .background(if (selected) colors.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                    .border(1.dp, if (focused) colors.primary else if (selected) androidx.compose.ui.graphics.Color.Transparent else colors.outline, shape)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(contentAlignment = Alignment.CenterStart) {
                    if (text.isEmpty()) Text(placeholder, style = textStyle, maxLines = 1, softWrap = false, color = colors.onSurfaceVariant)
                    inner()
                }
                if (text.isNotEmpty() && suffix.isNotEmpty()) Text(suffix, style = textStyle, maxLines = 1, softWrap = false)
            }
        },
    )
}
