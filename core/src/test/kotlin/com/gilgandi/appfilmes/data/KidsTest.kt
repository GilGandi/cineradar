package com.gilgandi.appfilmes.data

import com.gilgandi.appfilmes.games.Game
import com.gilgandi.appfilmes.games.Portuguese
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class KidsTest {
    private val day = LocalDate.of(2026, 12, 26)

    private fun title(id: String, cert: String? = "L", genres: List<String> = listOf("ani", "fml"), audio: String = "pt") = Title(
        jwId = id, kind = Kind.MOVIE, title = id, ageCertification = cert, genreCodes = genres, backdropUrl = "https://x/$id",
        offers = listOf(Offer("dnp", "Disney Plus", monetization = "FLATRATE", audio = listOf(audio))),
    )

    @Test fun `so desenho de familia ate 10 anos`() {
        listOf("L", "AL", "Livre", "6", "A6", "10", "A10").forEach { assertTrue(it, title("a", it).forKids) }
        listOf("12", "A12", "14", "16", "18").forEach { assertFalse(it, title("a", it).forKids) }
        assertTrue("sem classificacao", title("a", null).forKids)
        assertFalse("anime sem o genero familia", title("a", "10", listOf("ani", "act")).forKids)
        assertFalse("com atores", title("a", "L", listOf("fml", "cmy")).forKids)
    }

    @Test fun `jogo infantil precisa do genero e da classificacao`() {
        val g = Game("1", "Jogo", genres = listOf("Família e crianças"), age = "L")
        assertTrue(g.forKids)
        assertTrue(g.copy(age = "10").forKids)
        assertFalse(g.copy(age = "12").forKids)
        assertFalse(g.copy(age = null).forKids)
        assertFalse(g.copy(genres = listOf("Corrida")).forKids)
    }

    @Test fun `destaques alternam filme e serie, so com audio em portugues`() {
        val movies = listOf(title("m1", audio = "en"), title("m2"), title("m3"))
        val shows = listOf(title("s1"), title("s2").copy(backdropUrl = null))
        assertEquals(setOf("m2", "s1", "m3"), KidsRules.highlights(movies, shows, day).map { it.jwId }.toSet())
    }

    @Test fun `titulo com muitos generos vai para o fim`() {
        val list = listOf(title("a", genres = listOf("cmy", "scf", "drm", "act")), title("b", genres = listOf("cmy")), title("c", genres = listOf("cmy", "rma")))
        assertEquals(listOf("b", "c", "a"), KidsRules.typical(list).map { it.jwId })
    }

    @Test fun `destaque muda a cada dia`() {
        val list = (1..7).toList()
        assertEquals(7, (0L..6L).map { KidsRules.rotate(list, day.plusDays(it)).first() }.toSet().size)
        assertEquals(emptyList<Int>(), KidsRules.rotate(emptyList<Int>(), day))
    }

    @Test fun `jogos dublados primeiro nos destaques`() {
        val a = Game("a", "A", poster = "p", votes = 900, portuguese = Portuguese.MENUS)
        val b = Game("b", "B", poster = "p", votes = 5, portuguese = Portuguese.AUDIO)
        val c = Game("c", "C", poster = "p", votes = 5000, portuguese = Portuguese.NONE)
        val first = LocalDate.ofEpochDay(0)
        assertEquals(listOf("b", "a"), KidsRules.highlights(listOf(a, b, c, b.copy(id = "f1", genres = listOf("Esportes"))), first).map { it.id })
    }

    @Test fun `cores da imagem`() {
        val blue = 0xFF1040E0.toInt()
        val yellow = 0xFFF0D010.toInt()
        val c = ArtPalette.colors(IntArray(100) { if (it < 60) blue else if (it < 80) yellow else 0xFF808080.toInt() })!!
        assertEquals(blue, c.main)
        assertEquals(yellow, c.second)
        assertNull(ArtPalette.colors(IntArray(100) { 0xFF777777.toInt() }))
        assertEquals(ArtColors(blue, blue), ArtPalette.colors(IntArray(100) { blue }))
    }

    @Test fun `da para ler com qualquer cor`() {
        for (h in listOf(0xFFFF0000, 0xFFFFFF00, 0xFF00FF00, 0xFF00FFFF, 0xFF0000FF, 0xFFFF00FF, 0xFF909090)) {
            val dark = ArtPalette.tone(h.toInt(), 0.10)
            val light = ArtPalette.tone(h.toInt(), 0.80)
            assertTrue(ArtPalette.contrast(dark, light) >= 4.5)
        }
    }
}
