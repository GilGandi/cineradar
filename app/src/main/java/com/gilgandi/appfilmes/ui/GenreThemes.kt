package com.gilgandi.appfilmes.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gilgandi.appfilmes.R
import com.gilgandi.appfilmes.data.ArtPalette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** O desenho grande atrás do destaque. */
enum class Scene { BURST, CONFETTI, STARS, DRIPS, RAYS, CHECKER, BARS }

/**
 * O tema de um gênero. [code]: o código do JustWatch ou, nos jogos, o nome que a loja usa. [art] são três desenhos, o primeiro
 * no meio; [words], os sons do gênero, como em história em quadrinhos. [night]: tela escura mesmo no tema claro.
 */
class GenreTheme(val code: String, val name: String, main: Long, second: Long, val scene: Scene, val art: List<String>, val words: List<String> = emptyList(), val night: Boolean = false) {
    val main = Color(main)
    val second = Color(second)
    internal val paths: List<Path> by lazy { art.map { PathParser().parsePathString(it).toPath() } }
}

/** Código do Espaço infantil, que usa o mesmo leiaute com as cores do desenho em destaque. */
const val KIDS = "infantil"

object GenreThemes {
    val titles: List<GenreTheme> = with(GenreArt) {
        listOf(
            GenreTheme("act", "Ação e aventura", 0xFFE5391A, 0xFFFFC21A, Scene.BURST, listOf(BOMB, FIRE, FLASH), listOf("BUM!", "POW!")),
            GenreTheme("cmy", "Comédia", 0xFFFFC400, 0xFFFF5FA2, Scene.CONFETTI, listOf(EMOTICON_LOL, EMOTICON_EXCITED, EMOTICON_TONGUE), listOf("HA HA!", "KKKK")),
            GenreTheme("hrr", "Terror", 0xFFA3121F, 0xFF5B3A8C, Scene.DRIPS, listOf(GHOST, SPIDER, SKULL), listOf("BUU!", "AAAH!"), night = true),
            GenreTheme("rma", "Romance", 0xFFE8336D, 0xFFFFA6C1, Scene.CONFETTI, listOf(HEART_MULTIPLE, HEART, FLOWER)),
            GenreTheme("scf", "Ficção científica", 0xFF2447D8, 0xFF25D0E8, Scene.STARS, listOf(ROCKET_LAUNCH, UFO, ROBOT), night = true),
            GenreTheme("ani", "Animação", 0xFF10A5E5, 0xFFFFCB3D, Scene.CONFETTI, listOf(PALETTE, STAR_SHOOTING, EMOTICON_HAPPY)),
            GenreTheme("trl", "Suspense", 0xFF31566B, 0xFFE0523F, Scene.RAYS, listOf(EYE, CLOCK_ALERT, KNIFE), listOf("TIC", "TAC"), night = true),
            GenreTheme("fnt", "Fantasia", 0xFF7444D6, 0xFF45D6B5, Scene.STARS, listOf(WIZARD_HAT, AUTO_FIX, CASTLE)),
            GenreTheme("drm", "Drama", 0xFF8A3B76, 0xFFE0A24A, Scene.RAYS, listOf(DRAMA_MASKS, WATER, HEART_BROKEN)),
            GenreTheme("crm", "Crime", 0xFF3E5280, 0xFFF2C230, Scene.RAYS, listOf(FINGERPRINT, MAGNIFY, HANDCUFFS), night = true),
            GenreTheme("fml", "Família", 0xFFFF7A45, 0xFF52C7B8, Scene.CONFETTI, listOf(HOME_HEART, BALLOON, HUMAN_MALE_FEMALE_CHILD)),
            GenreTheme("doc", "Documentário", 0xFF1F8A63, 0xFFE3B04B, Scene.RAYS, listOf(EARTH, CAMERA, BOOK_OPEN_VARIANT)),
            GenreTheme("msc", "Música e musical", 0xFFD0249C, 0xFF5A7BFF, Scene.BARS, listOf(MUSIC_NOTE, MICROPHONE, GUITAR_ELECTRIC), listOf("LÁ LÁ", "LÁ!")),
            GenreTheme("hst", "História", 0xFFA8702A, 0xFFE8CF8E, Scene.RAYS, listOf(BANK, CROWN, SCRIPT_TEXT)),
            GenreTheme("war", "Guerra", 0xFF6B7A35, 0xFFE0833A, Scene.BURST, listOf(TANK, SHIELD, MEDAL)),
            GenreTheme("spt", "Esporte", 0xFF1F9A48, 0xFFFFD23F, Scene.RAYS, listOf(TROPHY, SOCCER, BASKETBALL), listOf("GOOOL!", "ÊÊÊ!")),
            GenreTheme("wsn", "Faroeste", 0xFFCB6420, 0xFFF6CB5C, Scene.RAYS, listOf(HAT_FEDORA, CACTUS, HORSESHOE), listOf("BANG!", "IÁÁ!")),
            GenreTheme("rly", "Reality", 0xFFF0387F, 0xFF8C5BFF, Scene.CONFETTI, listOf(TELEVISION, STAR, VIDEO)),
        )
    }

    /** "Outros", "Ferramentas", "Cassino" e o infantil, que tem a tela dele, ficam de fora. */
    val games: List<GenreTheme> = with(GenreArt) {
        listOf(
            GenreTheme("Ação e aventura", "Ação e aventura", 0xFFE5391A, 0xFFFFC21A, Scene.BURST, listOf(BOMB, FIRE, FLASH), listOf("BUM!", "POW!")),
            GenreTheme("Corrida e voo", "Corrida e voo", 0xFFE02B2B, 0xFF3BA7F0, Scene.CHECKER, listOf(CAR_SPORTS, FLAG_CHECKERED, AIRPLANE), listOf("VRUM!", "ZUM!")),
            GenreTheme("RPG", "RPG", 0xFF7444D6, 0xFF45D6B5, Scene.STARS, listOf(SWORD_CROSS, DICE_D20, SHIELD)),
            GenreTheme("Jogos de tiros", "Tiros", 0xFFF07A13, 0xFFFFD84A, Scene.BURST, listOf(TARGET, PISTOL, CROSSHAIRS), listOf("BANG!", "PEI!")),
            GenreTheme("Luta", "Luta", 0xFFCF1F3D, 0xFFFFB52E, Scene.BURST, listOf(BOXING_GLOVE, KARATE, FLASH), listOf("SOC!", "POW!")),
            GenreTheme("Plataforma", "Plataforma", 0xFF2FA83B, 0xFFFFCB3D, Scene.CONFETTI, listOf(MUSHROOM, RUN_FAST, HAND_COIN), listOf("PULA!", "PLIM!")),
            GenreTheme("Esportes", "Esportes", 0xFF1F9A48, 0xFFFFD23F, Scene.RAYS, listOf(TROPHY, SOCCER, BASKETBALL), listOf("GOOOL!", "ÊÊÊ!")),
            GenreTheme("Simulação", "Simulação", 0xFF2A88C8, 0xFF9BD65A, Scene.RAYS, listOf(CITY, TRACTOR, WRENCH)),
            GenreTheme("Estratégia", "Estratégia", 0xFF3E5280, 0xFFF2C230, Scene.CHECKER, listOf(CHESS_KNIGHT, MAP, FLAG)),
            GenreTheme("Desafios", "Desafios", 0xFF12A79A, 0xFFFF8F4A, Scene.CONFETTI, listOf(PUZZLE, LIGHTBULB_ON, HELP), listOf("HMM…", "AHÁ!")),
            GenreTheme("Clássicos", "Clássicos", 0xFF8A3FE0, 0xFF3BE07A, Scene.STARS, listOf(SPACE_INVADERS, GAMEPAD_SQUARE, GHOST), listOf("PIU!", "BIP!"), night = true),
            GenreTheme("Cartas e tabuleiro", "Cartas e tabuleiro", 0xFF0F8A5F, 0xFFE8483F, Scene.CHECKER, listOf(CARDS_PLAYING, DICE_5, CHESS_KNIGHT)),
            GenreTheme("Música", "Música", 0xFFD0249C, 0xFF5A7BFF, Scene.BARS, listOf(MUSIC_NOTE, MICROPHONE, GUITAR_ELECTRIC), listOf("LÁ LÁ", "LÁ!")),
            GenreTheme("Educativo", "Educativo", 0xFF2E7BE0, 0xFFFFC94A, Scene.CONFETTI, listOf(SCHOOL, PENCIL, ABACUS)),
            GenreTheme("Palavras", "Palavras", 0xFFEF6A2E, 0xFF4FB8E8, Scene.CONFETTI, listOf(ALPHA_A_BOX, ALPHABETICAL_VARIANT, PENCIL), listOf("A B C", "X Y Z")),
        )
    }

    fun find(list: List<GenreTheme>, code: String?): GenreTheme? = list.find { it.code == code }
}

// ---------------- Entrada, no alto das Estreias ----------------

/** O Espaço infantil e um quadro por gênero, cada um na sua cor. */
@Composable
fun SpaceTiles(themes: List<GenreTheme>, row: LazyListState, onOpen: (String) -> Unit) {
    LazyRow(
        state = row,
        modifier = Modifier.padding(top = 12.dp),
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = KIDS) {
            Tile("Espaço infantil", Brush.linearGradient(listOf(Color(0xFFB3266B), Color(0xFFB4470A))), Color.White, { onOpen(KIDS) }) {
                Icon(painterResource(R.drawable.ic_kids), null, Modifier.size(34.dp), tint = Color.White)
            }
        }
        items(themes, key = { it.code }) { t ->
            // Fundo claro e texto escuro da mesma cor: dá para ler do amarelo ao azul.
            val ink = Color(ArtPalette.tone(t.main.toArgb(), 0.012))
            val colors = listOf(ArtPalette.tone(t.main.toArgb(), 0.42), ArtPalette.tone(t.second.toArgb(), 0.52)).map { Color(it) }
            Tile(t.name, Brush.linearGradient(colors), ink, { onOpen(t.code) }) {
                Canvas(Modifier.size(34.dp)) { art(t.paths[0], center, size.width, ink) }
            }
        }
    }
}

@Composable
private fun Tile(name: String, brush: Brush, ink: Color, onClick: () -> Unit, icon: @Composable () -> Unit) = Column(
    Modifier.size(width = 108.dp, height = 92.dp).clip(RoundedCornerShape(20.dp)).background(brush).clickable(onClick = onClick).padding(10.dp),
    verticalArrangement = Arrangement.SpaceBetween,
) {
    icon()
    // Não cresce com a letra grande do Android: não caberia no quadro.
    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
    val style = MaterialTheme.typography.labelMedium
    Text(
        name, style = style.copy(fontSize = style.fontSize / scale, lineHeight = style.fontSize * 1.15f / scale),
        fontWeight = FontWeight.Bold, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
}

// ---------------- Desenhos ----------------

/** Um desenho com o meio em [at] e [size] de lado. [outline] = contorno de adesivo. */
private fun DrawScope.art(path: Path, at: Offset, size: Float, color: Color, degrees: Float = 0f, outline: Color? = null, alpha: Float = 1f) {
    val scale = size / 24f
    withTransform({
        translate(at.x - size / 2, at.y - size / 2)
        rotate(degrees, Offset(size / 2, size / 2))
        scale(scale, scale, Offset.Zero)
    }) {
        if (outline != null) drawPath(path, outline, alpha, Stroke(3f, join = StrokeJoin.Round))
        drawPath(path, color, alpha, Fill)
    }
}

/** Um som de história em quadrinhos, com contorno. */
private fun DrawScope.word(text: TextMeasurer, word: String, at: Offset, height: Float, color: Color, outline: Color, degrees: Float, alpha: Float = 1f) {
    val style = TextStyle(fontSize = height.toSp(), fontWeight = FontWeight.Black)
    val layout = text.measure(word, style, softWrap = false, maxLines = 1)
    val topLeft = Offset(at.x - layout.size.width / 2f, at.y - layout.size.height / 2f)
    withTransform({ rotate(degrees, at) }) {
        drawText(layout, outline, topLeft, alpha, drawStyle = Stroke(height * 0.28f, join = StrokeJoin.Round))
        drawText(layout, color, topLeft, alpha, drawStyle = Fill)
    }
}

/** Estrela de explosão, com pontas desiguais. */
private fun burst(center: Offset, outer: Float, inner: Float, spikes: Int, seed: Int): Path {
    val random = Random(seed)
    return Path().apply {
        for (i in 0 until spikes * 2) {
            val r = if (i % 2 == 0) outer * (0.82f + random.nextFloat() * 0.3f) else inner
            val a = PI * i / spikes - PI / 2
            val p = Offset(center.x + r * cos(a).toFloat(), center.y + r * sin(a).toFloat())
            if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
        }
        close()
    }
}

/** Os desenhos do gênero espalhados no fundo da tela, quase da cor dele. */
internal fun DrawScope.genrePattern(theme: GenreTheme, color: Color) {
    val step = 104.dp.toPx()
    val random = Random(theme.code.hashCode())
    var n = 0
    var y = step * 0.4f
    while (y < size.height + step / 2) {
        var x = if ((y / step).toInt() % 2 == 0) step * 0.3f else step * 0.8f
        while (x < size.width + step / 2) {
            art(theme.paths[n++ % theme.paths.size], Offset(x, y), 46.dp.toPx(), color, random.nextInt(-25, 25).toFloat())
            x += step
        }
        y += step
    }
}

/** Altura do desenho acima do destaque. O resto dele aparece por trás. */
internal val SCENE_HEIGHT = 104.dp

/** A cena do gênero: a forma grande, três desenhos e os sons. [pop] vai de 0 a 1, passando um pouco, quando a tela abre. */
internal fun DrawScope.genreScene(theme: GenreTheme, text: TextMeasurer, pop: Float) {
    val h = SCENE_HEIGHT.toPx()
    val w = size.width
    val middle = Offset(w / 2, h / 2)
    val (main, second) = theme.main to theme.second
    val ink = Color(ArtPalette.tone(main.toArgb(), 0.015))
    val random = Random(theme.code.hashCode())
    when (theme.scene) {
        Scene.BURST -> {
            val c = Offset(w / 2, h * 0.9f)
            val r = min(w * 0.72f, 300.dp.toPx())
            drawPath(burst(c, r * pop, r * 0.68f * pop, 15, 7), main)
            drawPath(burst(c, r * 0.72f * pop, r * 0.5f * pop, 13, 3), second)
        }
        Scene.CONFETTI -> repeat(46) { i ->
            val at = Offset(random.nextFloat() * w, random.nextFloat() * size.height)
            val s = (4 + random.nextInt(9)).dp.toPx() * pop
            val color = if (i % 2 == 0) main else second
            if (i % 3 == 0) drawCircle(color, s, at)
            else withTransform({ rotate(random.nextInt(180).toFloat(), at) }) { drawRoundRect(color, Offset(at.x - s, at.y - s / 2.5f), Size(s * 2, s * 0.8f), androidx.compose.ui.geometry.CornerRadius(s / 3)) }
        }
        Scene.STARS -> {
            drawRect(Brush.verticalGradient(listOf(ink, main), 0f, size.height * 0.8f), size = Size(w, size.height * 0.62f))
            repeat(40) { i ->
                val at = Offset(random.nextFloat() * w, random.nextFloat() * size.height * 0.6f)
                val r = (2 + random.nextInt(6)).dp.toPx() * pop
                drawPath(burst(at, r, r * 0.3f, 4, i), if (i % 3 == 0) second else Color.White)
            }
        }
        Scene.DRIPS -> {
            // Escorre do alto: cada gota desce um tanto.
            val n = 9
            val drop = w / n
            val path = Path().apply {
                moveTo(0f, 0f)
                for (i in 0 until n) {
                    val x = i * drop
                    val len = h * (0.35f + random.nextFloat() * 1.0f) * pop
                    lineTo(x, h * 0.18f)
                    cubicTo(x + drop * 0.2f, h * 0.18f, x + drop * 0.15f, len, x + drop * 0.5f, len)
                    cubicTo(x + drop * 0.85f, len, x + drop * 0.8f, h * 0.18f, x + drop, h * 0.18f)
                }
                lineTo(w, 0f)
                close()
            }
            drawPath(path, main)
        }
        Scene.RAYS -> {
            val c = Offset(w / 2, h * 0.6f)
            // Somem antes do fim do destaque: abaixo dele há texto pequeno.
            val r = (size.height - c.y) * pop
            if (r <= 0f) return
            val fade = Brush.radialGradient(0f to second.copy(alpha = 0.6f), 0.6f to second.copy(alpha = 0.45f), 1f to Color.Transparent, center = c, radius = r)
            for (i in 0 until 12) {
                val a = PI * 2 * i / 12
                val b = a + PI / 12
                drawPath(Path().apply {
                    moveTo(c.x, c.y)
                    lineTo(c.x + r * cos(a).toFloat(), c.y + r * sin(a).toFloat())
                    lineTo(c.x + r * cos(b).toFloat(), c.y + r * sin(b).toFloat())
                    close()
                }, fade)
            }
            drawCircle(main, h * 0.62f * pop, c)
        }
        Scene.CHECKER -> {
            val s = 22.dp.toPx()
            for (row in 0 until 2) for (col in 0..(w / s).toInt()) {
                drawRect(if ((row + col) % 2 == 0) ink else Color.White, Offset(col * s, row * s), Size(s, s), alpha = pop.coerceIn(0f, 1f))
            }
            drawCircle(second, h * 0.5f * pop, middle)
        }
        Scene.BARS -> {
            val n = 18
            for (i in 0 until n) {
                val len = size.height * (0.2f + random.nextFloat() * 0.55f) * pop
                drawRoundRect(if (i % 2 == 0) main else second, Offset(i * w / n + 3.dp.toPx(), size.height * 0.75f - len), Size(w / n - 6.dp.toPx(), len), androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()))
            }
        }
    }
    if (pop <= 0f) return
    val (a, b, c) = theme.paths
    art(b, Offset(w * 0.12f, h * 0.55f), 50.dp.toPx() * pop, ink, -14f, Color.White)
    art(c, Offset(w * 0.88f, h * 0.55f), 50.dp.toPx() * pop, ink, 14f, Color.White)
    art(a, Offset(w * 0.5f, h * 0.52f), 80.dp.toPx() * pop, ink, 0f, Color.White)
    val high = 23.dp.toPx() * pop
    theme.words.getOrNull(0)?.let { word(text, it, Offset(w * 0.295f, h * 0.3f), high, ink, Color.White, -12f) }
    theme.words.getOrNull(1)?.let { word(text, it, Offset(w * 0.705f, h * 0.3f), high, ink, Color.White, 12f) }
}

/** Quanto da cena já apareceu: abre com um pulo, uma vez. */
@Composable
internal fun popIn(play: Boolean): State<Float> {
    val pop = remember { Animatable(if (play) 0f else 1f) }
    LaunchedEffect(Unit) { if (play) pop.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessLow)) }
    return pop.asState()
}

/** Ao abrir o gênero, os desenhos e os sons voam do meio para fora da tela. Não segura os toques. */
@Composable
internal fun Opening(theme: GenreTheme) {
    val time = remember { Animatable(0f) }
    LaunchedEffect(Unit) { time.animateTo(1f, tween(900, easing = LinearEasing)) }
    if (time.value >= 1f) return
    val text = rememberTextMeasurer()
    val ink = Color(ArtPalette.tone(theme.main.toArgb(), 0.015))
    Canvas(Modifier.fillMaxSize()) {
        val t = time.value
        val out = 1 - (1 - t) * (1 - t) // rápido no começo
        val fade = ((1 - t) * 2).coerceIn(0f, 1f)
        val far = size.maxDimension * 0.75f
        if (theme.scene == Scene.BURST) {
            drawPath(burst(center, far * 1.3f * out, far * 0.9f * out, 17, 7), theme.main, fade)
            drawPath(burst(center, far * out, far * 0.66f * out, 13, 3), theme.second, fade)
        }
        val random = Random(theme.code.hashCode())
        repeat(24) { i ->
            val a = 2 * PI * i / 24 + random.nextFloat() * 0.3
            val r = far * out * (0.35f + random.nextFloat() * 0.75f)
            val at = Offset(center.x + r * cos(a).toFloat(), center.y + r * sin(a).toFloat())
            val spin = random.nextInt(-90, 90) * out
            val s = (34 + random.nextInt(34)).dp.toPx()
            if (i % 4 == 0 && theme.words.isNotEmpty()) word(text, theme.words[i / 4 % theme.words.size], at, s * 0.7f, ink, Color.White, spin / 4, fade)
            else art(theme.paths[i % theme.paths.size], at, s, if (i % 2 == 0) theme.main else theme.second, spin, Color.White, fade)
        }
    }
}
