package com.gilgandi.appfilmes.games

import com.gilgandi.appfilmes.data.ApiException
import com.gilgandi.appfilmes.data.DubWikiRules
import com.gilgandi.appfilmes.data.WikiPage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GamesTest {
    private val today = LocalDate.parse("2026-12-24")
    private fun obj(text: String) = Json.parseToJsonElement(text) as JsonObject

    private fun summary(extra: String = "", prices: String = "", page: Boolean = false) = XboxParser.summary(
        obj("""{"productId":"A1","title":"Jogo™","availableOn":["XboxSeriesX","PC"],"releaseDate":"2026-12-11T00:00:00.0000000Z",
            "contentRating":{"boardName":"DJCTQ","rating":"16 anos"},"averageRating":4.1,"ratingCount":10,
            "specificPrices":{"purchaseable":[$prices]}$extra}"""),
        page,
    )!!.game

    private fun price(list: Double, msrp: Double, who: String = "None", plan: String = "", end: String = "01/07/2027 09:59:59") =
        """{"listPrice":$list,"msrp":$msrp,"currency":"BRL","endDateUtc":"$end","eligibilityInfo":{"eligibility":"$who","productId":"$plan"}}"""

    private fun languages(vararg on: String) = ""","languagesSupported":{
        "pt-BR":{"isAudioSupported":${"audio" in on},"areSubtitlesSupported":${"legenda" in on},"isInterfaceSupported":${"menus" in on}},
        "en-US":{"isAudioSupported":${"ingles" in on},"areSubtitlesSupported":false,"isInterfaceSupported":false}}"""

    @Test
    fun promocaoMostraOUltimoDiaInteiro() {
        // Acaba às 6h59 do dia 7: quem ler "até 07/01" e deixar para a tarde perde o preço.
        val g = summary(prices = price(99.6, 249.0))
        assertEquals(60, g.discount)
        assertEquals("2027-01-06", g.until)
        assertTrue(g.onSale(LocalDate.parse("2027-01-06")))
        val after = g.at(LocalDate.parse("2027-01-07"))
        assertEquals(249.0, after.price!!, 0.0)
        assertEquals(0, after.discount)
    }

    @Test
    fun descontoDeAssinanteNaoContaComoPromocao() {
        val g = summary(prices = price(249.0, 249.0, end = "12/30/9998 00:00:00") + "," + price(199.2, 249.0, "Remediation", "CFQ7TTC0K6L8"))
        assertEquals(0, g.discount)
        assertEquals(249.0, g.price!!, 0.0)
        assertEquals(199.2, g.memberPrice!!, 0.0)
        assertNull(g.until)
    }

    @Test
    fun jogoGratisNaoViraJogoDoGamePass() {
        val g = summary(""","includedWithPassesProductIds":["CFQ7TTC0KHS0"]""", price(0.0, 0.0))
        assertTrue(g.free)
        assertTrue(g.passes.isEmpty())
    }

    @Test
    fun idiomaSoComInformacaoDaLoja() {
        assertEquals(Portuguese.AUDIO, summary(languages("audio", "legenda", "ingles"), page = true).portuguese)
        assertEquals(Portuguese.SUBTITLES, summary(languages("legenda", "menus"), page = true).portuguese)
        assertEquals(Portuguese.MENUS, summary(languages("menus"), page = true).portuguese)
        assertEquals(Portuguese.NONE, summary(languages("ingles"), page = true).portuguese)
        // A loja lista as línguas com tudo desligado quando ninguém preencheu.
        assertNull(summary(languages(), page = true).portuguese)
        assertNull(summary(""","languagesSupported":{}""", page = true).portuguese)
        // As listas não trazem o idioma: não quer dizer que não tenha.
        assertNull(summary(languages("ingles")).portuguese)
    }

    @Test
    fun datasDaLoja() {
        assertEquals("2026-12-11", XboxParser.day("2026-12-11T00:00:00.0000000Z")) // só o dia
        assertEquals("2026-09-25", XboxParser.day("2026-09-25T03:00:00.0000000Z")) // meia-noite no Brasil
        assertEquals("2026-12-10", XboxParser.day("2026-12-11T02:00:00.0000000Z")) // 23h do dia anterior
        assertNull(XboxParser.day("9998-12-30T00:00:00.0000000Z"))
        assertEquals("2026-12-31", XboxParser.lastDay("2027-01-01T09:59:59.0000000Z"))
        assertNull(XboxParser.lastDay("12/30/9998 00:00:00"))
    }

    @Test
    fun edicoesDoMesmoJogoFicamJuntas() {
        val same = listOf(
            "Tropico 7", "Tropico 7 - Deluxe Edition", "Tropico 7 Deluxe Edition", "Tropico 7: Ultimate Edition", "Tropico 7 (Xbox One)",
            "Pré-venda de Tropico 7", "Edição Standard do Tropico 7 para XBOX One & XBOX Series X|S", "Tropico 7 Edição Definitiva", "Tropico™ 7 - Edição Digital Deluxe",
        )
        same.forEach { assertEquals(it, "tropico 7", GameRules.baseTitle(it)) }
        listOf("Tropico 6", "Halo: Campaign Evolved", "Ori: The Collection", "Gold", "Forza Horizon 5").forEach { assertEquals(it.lowercase(), GameRules.baseTitle(it)) }
        mapOf(
            "Mega Man: Dual Override Deluxe Edition" to "mega man: dual override", // o que vem depois dos dois-pontos é o nome
            "Dying Light: The Beast Definitive Edition" to "dying light: the beast",
            "DRAGON QUEST MONSTERS: The Withered World — EDIÇÃO DIGITAL DELUXE" to "dragon quest monsters: the withered world",
            "Monster Hunter Wilds — Edição Gold" to "monster hunter wilds",
            "Sonic Frontiers Edição Digital Deluxe" to "sonic frontiers",
            "Tony Hawk's™ Pro Skater™ 3 + 4 - Edição Cross-Gen" to "tony hawk's pro skater 3 + 4",
            "Goat Simulator 3: Xbox One Edition" to "goat simulator 3",
            "Cities - Hamburg Edition" to "cities",
            "Foo: The Complete Edition" to "foo",
            "Century: Age of Ashes - Rimeblood Premium Edition" to "century: age of ashes",
            "The Elder Scrolls V: Skyrim Anniversary Edition" to "the elder scrolls v: skyrim",
            "LEGO® Star Wars™: A Saga Skywalker Edição Galáctica" to "lego star wars: a saga skywalker",
            "Rune Factory 4 Special" to "rune factory 4 special", // outro jogo, não uma edição
        ).forEach { (title, base) -> assertEquals(title, base, GameRules.baseTitle(title)) }
        val groups = GameRules.group(same.take(4).mapIndexed { i, t -> Game("$i", t, price = 100.0 - i) }.reversed() + Game("x", "Tropico 6"))
        assertEquals(listOf("0", "x"), groups.map { it.main.id })
        assertEquals(3, groups.first().others.size)
    }

    @Test
    fun promocaoDeOutraEdicaoApareceNoGrupo() {
        val base = Game("a", "Mortal Kombat 11", price = 199.99, fullPrice = 199.99)
        val ultimate = Game("b", "Mortal Kombat 11 Ultimate", price = 41.85, fullPrice = 279.0)
        val group = GameRules.group(listOf(ultimate, base)).single()
        assertEquals("a", group.main.id)
        assertEquals(85, group.editionDiscount)
        // Com o próprio jogo em promoção, vale o desconto dele.
        assertEquals(0, GameGroup(base.copy(price = 99.99), listOf(ultimate)).editionDiscount)
        assertEquals(0, GameGroup(base, emptyList()).editionDiscount)
    }

    @Test
    fun listasPorPeriodo() {
        val games = listOf(
            Game("hoje", "a", released = "2026-12-24"), Game("semana", "b", released = "2026-12-18"), Game("antes", "c", released = "2026-12-17"),
            Game("amanha", "d", released = "2026-12-25", upcoming = true), Game("semdata", "e", upcoming = true),
            Game("saiu", "f", released = "2026-12-24", upcoming = true), // lista de ontem: hoje já não é "em breve"
        )
        assertEquals(listOf("hoje"), GameRules.releasedSince(games, 1, today).map { it.id })
        assertEquals(listOf("hoje", "semana"), GameRules.releasedSince(games, 7, today).map { it.id })
        assertEquals(listOf("amanha", "semdata"), GameRules.upcoming(games, today).map { it.id })
    }

    @Test
    fun catalogoDoGamePassTemTudoMenosQuemJaSaiu() {
        val pass = listOf(Pass.ULTIMATE)
        val games = listOf(
            Game("antigo", "Sem data de entrada", passes = pass),
            Game("fora", "Fora do Game Pass"),
            Game("vem", "Só anunciado", passSoon = true),
            Game("hoje", "Último dia é hoje", passes = pass, leaving = true, leavesOn = "2026-12-26"),
            Game("ontem", "Saiu ontem", passes = pass, leaving = true, leavesOn = "2026-12-25"),
            Game("sai", "Sai sem dia", passes = pass, leaving = true),
        )
        assertEquals(listOf("antigo", "hoje", "sai"), GameRules.inPass(games, LocalDate.parse("2026-12-26")).map { it.id })
    }

    @Test
    fun avisaUmaVezOQueEntrouNoGamePass() {
        fun g(id: String, title: String, since: String?, vararg p: Pass, votes: Int = 0) = Game(id, title, passSince = since, passes = p.toList(), votes = votes)
        val games = listOf(
            g("a", "Jogo A", "2026-12-24", Pass.ULTIMATE), g("a2", "Jogo A - Deluxe Edition", "2026-12-24", Pass.ULTIMATE),
            g("b", "Jogo B", "2026-12-18", Pass.ULTIMATE, votes = 9), // a loja informou com atraso
            g("velho", "Jogo C", "2026-12-17", Pass.ULTIMATE), g("saiu", "Jogo D", "2026-12-24"), g("semdata", "Jogo E", null, Pass.ULTIMATE),
        )
        val out = GameRules.passToNotify(games, today, emptySet())
        assertEquals(listOf("b", "a"), out.map { it.main.id })
        assertEquals(listOf("a2"), out.last().others.map { it.id })
        val told = out.flatMap { it.all }.map(GameRules::passKey).toSet()
        assertTrue(GameRules.passToNotify(games, today.plusDays(1), told).isEmpty())
    }

    @Test
    fun wikiPrecisaSerDoJogoEDoAno() {
        val text = "|estúdio_de_dublagem=Keywords\n|ano=2005\n[[Categoria:Jogos Eletrônicos]]"
        assertTrue(DubWikiRules.confirmsGame(WikiPage("Resident Evil 4", text), 2005))
        assertFalse(DubWikiRules.confirmsGame(WikiPage("Resident Evil 4", text), 2023)) // a refilmagem é outra dublagem
        assertFalse(DubWikiRules.confirmsGame(WikiPage("Resident Evil 4", text), null))
        assertTrue(DubWikiRules.confirmsGame(WikiPage("Resident Evil 4", text), 2023, edition = true)) // relançado anos depois
        assertFalse(DubWikiRules.confirmsGame(WikiPage("Resident Evil 4", text), 2001, edition = true))
        assertFalse(DubWikiRules.confirmsGame(WikiPage("Halo", text.replace("Jogos Eletrônicos", "Séries")), 2005))
        assertFalse(DubWikiRules.confirmsGame(WikiPage("Siege", text.replace("Keywords", "")), 2005))
    }

    @Test
    fun guardaOMenorPreco() {
        val first = GameCollector.remember(null, Game("a", "a", price = 50.0), "2026-12-24")
        val up = GameCollector.remember(first, Game("a", "a", price = 80.0), "2026-12-25")
        assertEquals(50.0, up.lowest!!, 0.0)
        assertEquals("2026-12-24", up.lowestAt)
        assertEquals("2026-12-25", up.seen)
        assertEquals(30.0, GameCollector.remember(up, Game("a", "a", price = 30.0), "2026-12-26").lowest!!, 0.0)
        assertNull(GameCollector.remember(null, Game("a", "a", price = 0.0), "2026-12-24").lowest)
    }

    @Test
    fun passeDeTemporadaNaoEJogo() {
        assertTrue(XboxParser.catalog(CATALOG).single().isGame)
        assertFalse(XboxParser.catalog(CATALOG.replaceFirst("\"ProductId\"", "\"ProductKind\":\"Durable\",\"ProductId\"")).single().isGame)
    }

    @Test
    fun valeANotaDeQuemTemMaisAvaliacoes() {
        val store = Game("a", "Gears 5", rating = 4.6, votes = 25_317)
        val catalog = Game("a", "Gears 5", rating = 4.4, votes = 369_821)
        assertEquals(catalog, GameCollector.bestRated(listOf(store, catalog)))
        assertEquals(store, GameCollector.bestRated(listOf(store, catalog.copy(rating = null, votes = 0))))
        assertNull(GameCollector.bestRated(emptyList()))
    }

    @Test
    fun catalogoLeAsOfertas() {
        val g = XboxParser.catalog(CATALOG).single().game
        assertEquals(74.85, g.price!!, 0.0)
        assertEquals(249.5, g.fullPrice!!, 0.0)
        assertEquals(listOf(Pass.PREMIUM, Pass.ULTIMATE), g.passes)
        assertEquals("2026-12-31", g.leavesOn)
        assertEquals(listOf("RPG"), g.genres)
        assertEquals("12", g.age)
        assertEquals("https://img/p", g.poster)
    }

    @Test
    fun paginaDeOutroPaisOuSemDadosEErro() {
        fun html(market: String) = """<script>window.__PRELOADED_STATE__ = {"appContext":{"marketInfo":{"market":"$market"}},"core2":{"channels":{"channelData":
            {"X":{"data":{"totalItems":40,"products":[{"productId":"B"},{"productId":"A"}]}}}},"products":{"productSummaries":{
            "A":{"productId":"A","title":"a } \" {"},"B":{"productId":"B","title":"b"}}},"filters":{"Browse":{"data":{"Genre":{"choices":[{"id":"Word"}]}}}}}};</script>"""
        val page = XboxParser.browse(html("BR"))
        assertEquals(listOf("B", "A"), page.games.map { it.game.id })
        assertEquals(40, page.total)
        assertEquals(listOf("Word"), page.filters["Genre"])
        listOf(html("US"), "<html></html>").forEach { bad -> assertTrue(runCatching { XboxParser.browse(bad) }.exceptionOrNull() is ApiException) }
    }

    @Test
    fun paginaTrazOsParecidos() {
        fun p(id: String, on: String = "XboxSeriesX", kind: String = "Game") = """"$id":{"productId":"$id","title":"Jogo $id","availableOn":["$on"],"productKind":"$kind"}"""
        val html = """__PRELOADED_STATE__ = {"appContext":{"marketInfo":{"market":"BR"}},"core2":{"channels":{"channelData":{
            "PRODUCTADDONS_A":{"data":{"products":[{"productId":"C"}]}},
            "MORELIKE_A":{"data":{"products":[{"productId":"D"},{"productId":"PC"},{"productId":"DLC"},{"productId":"sumiu"},{"productId":"B"}]}}}},
            "products":{"productSummaries":{${listOf(p("A"), p("B"), p("C"), p("D"), p("PC", on = "PC"), p("DLC", kind = "Durable")).joinToString()}}}}};"""
        assertEquals(listOf("D", "B"), XboxParser.page(html, "A").similar.map { it.id })
        assertTrue(XboxParser.page(html, "B").similar.isEmpty())
    }

    @Test
    fun parecidosSemRepetirOJogo() {
        val known = Game("c", "Avowed", portuguese = Portuguese.SUBTITLES)
        val found = listOf(
            Game("b", "Hogwarts Legacy - Deluxe Edition"), Game("d", "Fable", released = "2027-02-18"),
            Game("c", "Avowed"), Game("c2", "Avowed - Premium Edition"), Game("e", "Oblivion - Deluxe Edition Upgrade"),
        )
        val out = GameRules.similar(Game("a", "Hogwarts Legacy"), found, listOf(known), today)
        assertEquals(listOf("d", "c"), out.map { it.id })
        assertTrue(out.first().upcoming)
        assertEquals(known, out.last())
    }

    @Test
    fun semSugestaoValemOsDoMesmoGenero() {
        val g = Game("a", "Persona 6", genres = listOf("RPG"), developer = "ATLUS", upcoming = true)
        val known = listOf(
            g, Game("a2", "Persona 6 - Deluxe Edition", genres = listOf("RPG"), developer = "ATLUS"),
            Game("misto", "Misto", genres = listOf("RPG", "Luta"), votes = 900), Game("rpg", "Puro", genres = listOf("RPG"), votes = 10),
            Game("atlus", "Metaphor", genres = listOf("RPG", "Estratégia"), developer = "Atlus"), Game("luta", "Arena", genres = listOf("Luta"), developer = "ATLUS"),
            Game("futuro", "Outro", genres = listOf("RPG"), upcoming = true),
        )
        assertEquals(listOf("atlus", "rpg", "misto"), GameRules.sameGenre(g, known).map { it.id })
        assertTrue(GameRules.sameGenre(Game("x", "X"), known).isEmpty())
        // Um jogo infantil não leva a um de adulto.
        val family = listOf("Família e crianças")
        val kids = listOf(Game("livre", "Livre", genres = family, age = "L"), Game("adulto", "Adulto", genres = family, age = "18"))
        assertEquals(listOf("livre"), GameRules.sameGenre(Game("k", "Kids", genres = family, age = "L"), kids).map { it.id })
    }

    private companion object {
        fun offer(price: Double, plan: String?) = """{"Actions":["Purchase"],"Conditions":{"EndDate":"2027-01-01T09:59:59.0000000Z"},
            "OrderManagementData":{"Price":{"ListPrice":$price,"MSRP":${if (price > 0) 249.5 else 0.0}}},"Remediations":[${plan?.let { "{\"BigId\":\"$it\"}" }.orEmpty()}]}"""
        val CATALOG = """{"Products":[{"ProductId":"A","LocalizedProperties":[{"ProductTitle":"TRIALS of MANA","Images":[{"ImagePurpose":"Poster","Uri":"//img/p"}]}],
            "MarketProperties":[{"OriginalReleaseDate":"2024-09-26T13:00:00Z","ContentRatings":[{"RatingSystem":"DJCTQ","RatingId":"DJCTQ:12"}]}],
            "Properties":{"Categories":["Role playing"]},"DisplaySkuAvailabilities":[{"Sku":{"SkuType":"full"},"Availabilities":[
            ${offer(74.85, null)},${offer(0.0, "CFQ7TTC0K6L8")},${offer(0.0, "CFQ7TTC0P85B")}]}]}]}"""
    }
}
