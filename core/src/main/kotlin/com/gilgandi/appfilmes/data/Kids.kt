package com.gilgandi.appfilmes.data

import com.gilgandi.appfilmes.games.Game
import java.time.LocalDate

/** Regras do Espaço infantil e das telas de gênero, sem rede. */
object KidsRules {
    /** Um destaque por dia da semana: a cada dia a tela abre em outro. */
    const val HIGHLIGHTS = 7

    /** Jogos com atletas de verdade, como os de Fórmula 1, continuam nas filas, mas não são um desenho para destacar no infantil. */
    private const val SPORTS = "Esportes"

    /** Um filme, uma série, um filme…, só com imagem grande e áudio em português: quem ainda não lê precisa dele. */
    fun highlights(movies: List<Title>, shows: List<Title>, today: LocalDate): List<Title> {
        fun List<Title>.good() = filter { it.backdropUrl != null && it.available && it.portugueseAudio }.take(HIGHLIGHTS)
        val (m, s) = movies.good() to shows.good()
        return rotate((0 until HIGHLIGHTS).flatMap { listOfNotNull(m.getOrNull(it), s.getOrNull(it)) }.take(HIGHLIGHTS), today)
    }

    /** Os mais fiéis ao gênero na frente: o JustWatch dá quatro ou mais a muitos títulos, e a comédia vira detalhe. */
    fun typical(list: List<Title>): List<Title> = list.partition { it.genreCodes.size <= 3 }.let { (few, many) -> few + many }

    /** Dublados primeiro, depois os mais avaliados. */
    fun highlights(games: List<Game>, today: LocalDate, sports: Boolean = false): List<Game> = rotate(
        games.filter { it.poster != null && !it.upcoming && it.inPortuguese && (sports || SPORTS !in it.genres) }
            .sortedWith(compareByDescending<Game> { it.dubbed }.thenByDescending { it.votes }).take(HIGHLIGHTS),
        today,
    )

    /** A mesma ordem, começando em outro lugar a cada dia. */
    fun <T> rotate(list: List<T>, today: LocalDate): List<T> {
        if (list.isEmpty()) return list
        val start = Math.floorMod(today.toEpochDay(), list.size.toLong()).toInt()
        return list.drop(start) + list.take(start)
    }
}

/** As duas cores que mais marcam uma imagem, em ARGB. [second] é a própria [main] quando não há outra. */
data class ArtColors(val main: Int, val second: Int)

/** Cores tiradas de uma imagem. */
object ArtPalette {
    private const val BINS = 24
    private const val APART = 4 // 60 graus

    /** Nulo quando a imagem é quase toda cinza, preta ou branca. */
    fun colors(pixels: IntArray): ArtColors? {
        val weight = DoubleArray(BINS)
        val sums = Array(BINS) { DoubleArray(3) }
        for (p in pixels) {
            val (h, s, v) = hsv(p)
            if (s < 0.25 || v < 0.2) continue
            val w = s * s * v
            val b = (h / 360 * BINS).toInt().coerceIn(0, BINS - 1)
            weight[b] += w
            sums[b][0] += w * (p shr 16 and 0xFF)
            sums[b][1] += w * (p shr 8 and 0xFF)
            sums[b][2] += w * (p and 0xFF)
        }
        val total = weight.sum()
        if (total < pixels.size * 0.01) return null
        fun color(b: Int): Int = sums[b].fold(0xFF) { acc, sum -> acc shl 8 or (sum / weight[b]).toInt().coerceIn(0, 255) }
        val first = weight.indices.maxBy { weight[it] }
        val second = weight.indices.filter { b -> Math.abs(b - first).let { minOf(it, BINS - it) } >= APART }.maxBy { weight[it] }
        return ArtColors(color(first), if (weight[second] >= total * 0.05) color(second) else color(first))
    }

    /**
     * A mesma cor, mais clara ou mais escura, até a luminância [luminance] (0 a 1, a do contraste do WCAG). Como o texto e o
     * fundo têm luminâncias fixas, dá para ler com a cor de qualquer desenho.
     */
    fun tone(color: Int, luminance: Double, maxSaturation: Double = 1.0): Int {
        val (h, s, _) = hsv(color)
        // A saturação do HSV cai com o branco; a do HSL não, e é ela que mantém a cor viva nos tons claros.
        val sat = (s * 1.1).coerceAtMost(maxSaturation)
        var low = 0.0
        var high = 1.0
        repeat(20) {
            val mid = (low + high) / 2
            if (luminance(hsl(h, sat, mid)) < luminance) low = mid else high = mid
        }
        return hsl(h, sat, (low + high) / 2)
    }

    fun luminance(color: Int): Double {
        fun linear(c: Int): Double = (c / 255.0).let { if (it <= 0.04045) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
        return 0.2126 * linear(color shr 16 and 0xFF) + 0.7152 * linear(color shr 8 and 0xFF) + 0.0722 * linear(color and 0xFF)
    }

    fun contrast(a: Int, b: Int): Double {
        val (x, y) = luminance(a) to luminance(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    private fun hsv(p: Int): Triple<Double, Double, Double> {
        val r = (p shr 16 and 0xFF) / 255.0
        val g = (p shr 8 and 0xFF) / 255.0
        val b = (p and 0xFF) / 255.0
        val max = maxOf(r, g, b)
        val d = max - minOf(r, g, b)
        val h = when {
            d == 0.0 -> 0.0
            max == r -> 60 * ((g - b) / d)
            max == g -> 60 * ((b - r) / d + 2)
            else -> 60 * ((r - g) / d + 4)
        }
        return Triple((h + 360) % 360, if (max == 0.0) 0.0 else d / max, max)
    }

    private fun hsl(h: Double, s: Double, l: Double): Int {
        val a = s * minOf(l, 1 - l)
        fun channel(n: Int): Int {
            val k = (n + h / 30) % 12
            return Math.round((l - a * maxOf(-1.0, minOf(k - 3, 9 - k, 1.0))) * 255).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (channel(0) shl 16) or (channel(8) shl 8) or channel(4)
    }
}
