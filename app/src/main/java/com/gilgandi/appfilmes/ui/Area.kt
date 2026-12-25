package com.gilgandi.appfilmes.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gilgandi.appfilmes.R

/** As duas partes do app. Cada uma tem a sua cor, para não parecerem um filtro da mesma lista. */
enum class Area(val label: String, @DrawableRes val icon: Int, val color: Color) {
    MOVIES("Filmes e séries", R.drawable.ic_area_movies, Color(0xFF55389A)), // roxo
    GAMES("Jogos", R.drawable.ic_area_games, Color(0xFF0E6B0E)), // verde do Xbox, mais escuro
}

/** As cores da tela inteira na área: botões, filtros, barra de baixo e detalhes. */
@Composable
fun AreaTheme(area: Area, content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val colors = when (area) {
        Area.MOVIES -> if (dark) darkColorScheme() else lightColorScheme()
        Area.GAMES -> if (dark) GamesDark else GamesLight
    }
    MaterialTheme(colorScheme = colors, content = content)
}

/** O alto das duas áreas: uma aba de pasta para cada uma, e a escolhida se junta à faixa com o nome da tela. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AreaTopBar(area: Area, title: String, onArea: (Area) -> Unit, actions: @Composable RowScope.() -> Unit) {
    Column(
        Modifier
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .windowInsetsPadding(TopAppBarDefaults.windowInsets),
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp).selectableGroup()) {
            Area.entries.forEach { a -> AreaTab(a, selected = a == area, Modifier.weight(1f)) { onArea(a) } }
        }
        TopAppBar(
            title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            actions = actions,
            expandedHeight = 56.dp,
            windowInsets = WindowInsets(0),
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = area.color,
                titleContentColor = Color.White,
                actionIconContentColor = Color.White,
            ),
        )
    }
}

@Composable
private fun AreaTab(area: Area, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val content = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
    // O nome não cresce com a letra grande do Android: não caberia ao lado do ícone.
    val scale = LocalDensity.current.fontScale
    val style = MaterialTheme.typography.titleMedium
    Row(
        modifier
            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .background(if (selected) area.color else Color.Transparent)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .height(48.dp)
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(area.icon), null, Modifier.size(24.dp), tint = content)
        Text(
            area.label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = content,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            style = if (scale > 1f) style.copy(fontSize = style.fontSize / scale) else style,
        )
    }
}

private val GamesLight = lightColorScheme(
    primary = Color(0xFF0E6B0E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB4F0A8),
    onPrimaryContainer = Color(0xFF002201),
    inversePrimary = Color(0xFF8EDB82),
    secondary = Color(0xFF53634E),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6E8CD),
    onSecondaryContainer = Color(0xFF111F0F),
    tertiary = Color(0xFF386568),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFBCEBEE),
    onTertiaryContainer = Color(0xFF002022),
    background = Color(0xFFF7FBF1),
    onBackground = Color(0xFF191D17),
    surface = Color(0xFFF7FBF1),
    onSurface = Color(0xFF191D17),
    surfaceVariant = Color(0xFFDFE4D8),
    onSurfaceVariant = Color(0xFF43483F),
    surfaceTint = Color(0xFF0E6B0E),
    inverseSurface = Color(0xFF2D322B),
    inverseOnSurface = Color(0xFFEFF2E8),
    outline = Color(0xFF73796E),
    outlineVariant = Color(0xFFC3C8BC),
    surfaceBright = Color(0xFFF7FBF1),
    surfaceDim = Color(0xFFD8DBD2),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF2F5EB),
    surfaceContainer = Color(0xFFECEFE6),
    surfaceContainerHigh = Color(0xFFE6E9E0),
    surfaceContainerHighest = Color(0xFFE0E4DA),
)

private val GamesDark = darkColorScheme(
    primary = Color(0xFF8EDB82),
    onPrimary = Color(0xFF003A03),
    primaryContainer = Color(0xFF075307),
    onPrimaryContainer = Color(0xFFB4F0A8),
    inversePrimary = Color(0xFF0E6B0E),
    secondary = Color(0xFFBACCB2),
    onSecondary = Color(0xFF263423),
    secondaryContainer = Color(0xFF3C4B38),
    onSecondaryContainer = Color(0xFFD6E8CD),
    tertiary = Color(0xFFA0CFD2),
    onTertiary = Color(0xFF003739),
    tertiaryContainer = Color(0xFF1E4D50),
    onTertiaryContainer = Color(0xFFBCEBEE),
    background = Color(0xFF11140F),
    onBackground = Color(0xFFE0E4DA),
    surface = Color(0xFF11140F),
    onSurface = Color(0xFFE0E4DA),
    surfaceVariant = Color(0xFF43483F),
    onSurfaceVariant = Color(0xFFC3C8BC),
    surfaceTint = Color(0xFF8EDB82),
    inverseSurface = Color(0xFFE0E4DA),
    inverseOnSurface = Color(0xFF2D322B),
    outline = Color(0xFF8D9387),
    outlineVariant = Color(0xFF43483F),
    surfaceBright = Color(0xFF363A34),
    surfaceDim = Color(0xFF11140F),
    surfaceContainerLowest = Color(0xFF0B0F0A),
    surfaceContainerLow = Color(0xFF191D17),
    surfaceContainer = Color(0xFF1D211B),
    surfaceContainerHigh = Color(0xFF272B25),
    surfaceContainerHighest = Color(0xFF323630),
)
