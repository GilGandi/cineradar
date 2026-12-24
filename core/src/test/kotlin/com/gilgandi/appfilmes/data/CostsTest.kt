package com.gilgandi.appfilmes.data

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

class CostsTest {
    private val plans = listOf(Plan("nfx", "Netflix", 40.0), Plan("prv", "Prime", 20.0), Plan("mxx", "HBO Max", 30.0), Plan("aho", "HBO Max Amazon Channel", 15.0), Plan("nfa", "Netflix Standard with Ads", 10.0))

    private fun offer(pkg: String, type: String = "FLATRATE", price: Double? = null) =
        Offer(pkg, plans.find { it.packageId == pkg }?.name ?: pkg, monetization = type, price = price)

    private fun movie(id: String, vararg offers: Offer) = Title(id, kind = Kind.MOVIE, title = id, offers = offers.toList())

    private fun ids(c: Costs) = c.subscriptions.map { it.plan.packageId }.toSet()

    @Test fun `cada titulo conta uma vez, e a assinatura uma vez por mes`() {
        val c = CostCalculator.costs(
            listOf(
                movie("a", offer("nfx"), offer("itu", "BUY", 50.0)),
                movie("b", offer("nfx")),
                movie("c", offer("itu", "BUY", 30.0), offer("amz", "BUY", 25.0), offer("itu", "RENT", 10.0)),
                movie("d", offer("itu", "RENT", 12.0)),
                movie("e", offer("nfx"), offer("plu", "FREE")),
                movie("f", offer("now")),
            ),
            plans,
        )
        assertEquals(listOf(Subscription(plans[0], 2)), c.subscriptions)
        assertEquals(2, c.store)
        assertEquals(37.0, c.storeBuy, 0.001)
        assertEquals(22.0, c.storeRent, 0.001)
        assertEquals(77.0, c.total, 0.001)
        assertEquals(1, c.free)
        assertEquals(1, c.unpriced)
        assertEquals(2, c.forSale)
        assertEquals(75.0, c.forSaleTotal, 0.001)
    }

    @Test fun `canal do Prime soma o Prime, a menos que ele ja seja necessario`() {
        val hbo = movie("a", offer("mxx"), offer("aho"))
        assertEquals(setOf("mxx"), ids(CostCalculator.costs(listOf(hbo), plans)))
        assertEquals(setOf("prv", "aho"), ids(CostCalculator.costs(listOf(hbo, movie("b", offer("prv"))), plans)))
    }

    @Test fun `uma assinatura que tem tudo vence duas mais baratas`() {
        val list = listOf(movie("a", offer("nfx"), offer("prv")), movie("b", offer("nfx"), offer("mxx")))
        assertEquals(setOf("nfx"), ids(CostCalculator.costs(list, plans)))
    }

    @Test fun `nao soma dois planos da mesma plataforma`() {
        val list = listOf(movie("a", offer("nfa")), movie("b", offer("nfx")))
        assertEquals(setOf("nfa"), ids(CostCalculator.costs(list.take(1), plans)))
        assertEquals(listOf(Subscription(plans[0], 2)), CostCalculator.costs(list, plans).subscriptions)
    }

    @Test fun `plataforma conferida usa um plano so, sem anuncios, ate para canal e plano com anuncios`() {
        val checked = PlanPrices.combine(listOf(Plan("nfx", "Netflix", 51.9, "Padrão", "2026-12-24"), Plan("mxx", "HBO Max", 51.9, "Standard", "2026-12-24")), plans)
        assertEquals(setOf("nfx", "mxx", "prv"), checked.map { it.packageId }.toSet())
        val c = CostCalculator.costs(listOf(movie("a", offer("nfa")), movie("b", offer("aho")), movie("c", offer("nfx"), offer("plu", "ADS")), movie("d", offer("plu", "ADS"))), checked)
        assertEquals(setOf("nfx", "mxx"), ids(c))
        assertEquals(103.8, c.monthly, 0.001)
        assertEquals(1, c.free)
        assertEquals(1, c.freeWithAds)
    }

    @Test fun `le o preco da App Store`() {
        val html = """<li><span>Antes Standard Mensal</span> <span>R$ 44,90</span></li><li><span>Standard Mensal</span><span>R$&nbsp;55,90</span></li>"""
        assertEquals(55.9, PlanPrices.storePrice(html, "Standard Mensal")!!, 0.0)
        assertEquals(55.9, PlanPrices.storePrice("""[["Standard Mensal","R$ 55,90"],["Outro","R$ 1,00"]]""", "Standard Mensal")!!, 0.0)
        assertEquals(null, PlanPrices.storePrice(html, "Platinum Mensal"))
    }

    @Test fun `le o preco no texto das paginas`() {
        val netflix = """<script>Padrão R$ 1,00</script><td>Padrão com anúncios</td><td>R$ 25,90</td><td>Padrão</td><td>R$&nbsp;51,90</td><p>o <b>Padrão</b>, <b>R$ 51,90</b></p>"""
        assertEquals(51.9, PlanPrices.SOURCES.getValue("nfx").price(netflix)!!, 0.0)
        assertEquals(null, PlanPrices.SOURCES.getValue("nfx").price("$netflix Padrão: R$ 44,90"))
        val prime = "<li><b>Plano mensal</b>: R$ 19,90 por mês;</li><p>opção de pagar mais R$ 10 por mês.</p>"
        assertEquals(29.9, PlanPrices.SOURCES.getValue("prv").price(prime)!!, 0.001)
        val globoplay = "<td>Premium</td><td>R$ 39,90</td><td>R$ 24,90 por mês</td><td>Premium + Premiere</td><td>R$ 78,90</td><td>R$ 39,90 por mês</td> Anual <td>Premium</td><td>R$ 478,80</td><td>R$ 298,80</td><td>R$ 180</td>"
        assertEquals(39.9, PlanPrices.SOURCES.getValue("gop").price(globoplay)!!, 0.0)
        val apple = "<p>A assinatura mensal custa apenas R$\u202f34,90 por mês após o período de teste.</p><p>R$ 12,90 por mês</p>"
        assertEquals(34.9, PlanPrices.SOURCES.getValue("atp").price(apple)!!, 0.0)
    }

    @Test fun `pagina nao oficial so corrige para cima`() {
        val plan = Plan("nfx", "Netflix", 51.9, checkedAt = "2026-12-24")
        val today = java.time.LocalDate.parse("2027-01-23")
        assertEquals(plan.copy(price = 55.9, checkedAt = "2027-01-23"), PlanPrices.merge(plan, 55.9, false, today))
        assertEquals(plan, PlanPrices.merge(plan, 44.9, false, today))
        assertEquals(44.9, PlanPrices.merge(plan, 44.9, true, today).price, 0.0)
        assertEquals(plan, PlanPrices.merge(plan, 419.9, true, today))
    }

    @Test fun `parte dos ultimos precos lidos`() {
        val checked = CheckedPrices("2026-12-24", listOf(Plan("nfx", "Netflix", 51.9)))
        val old = PlansFile(10, 0, listOf(Plan("nfx", "Netflix", 55.9, checkedAt = "2027-01-23"), Plan("lok", "Looke", 16.9)), "2026-12-24")
        assertEquals(listOf(55.9), PlanPrices.known(old, checked).plans.map { it.price })
        assertEquals(checked, PlanPrices.known(old, checked.copy(checkedAt = "2027-02-01")).copy(checkedAt = "2026-12-24"))
    }

    @Test fun `consulta uma vez por mes ou quando a conferencia muda`() {
        val day = 24 * 60 * 60 * 1000L
        val old = PlansFile(10, 0, emptyList(), "2026-12-24")
        assertEquals(false, PlanPrices.isDue(old, CheckedPrices("2026-12-24", emptyList()), 29 * day))
        assertEquals(true, PlanPrices.isDue(old, CheckedPrices("2026-12-24", emptyList()), 30 * day))
        assertEquals(true, PlanPrices.isDue(old, CheckedPrices("2027-01-01", emptyList()), day))
        val forced = old.copy(loadedAt = day)
        assertEquals(forced, PlanPrices.newer(forced, old))
        assertEquals("2027-01-01", PlanPrices.newer(forced, old.copy(checkedAt = "2027-01-01"))?.checkedAt)
    }

    @Test fun `lista vazia custa zero`() = assertEquals(0.0, CostCalculator.costs(emptyList(), plans).total, 0.0)

    @Test fun `plano e o mensal mais barato em reais, sem teste gratis nem anual`() = runBlocking {
        fun plan(price: String, days: Int = 30, trial: Boolean = false, currency: String = "BRL") =
            """{"retailPrice":"$price","currency":"$currency","durationDays":$days,"isTrial":$trial}"""
        val offers = listOf("""{"title":"básico com anúncios","retailPrice":"9,90 R$","currency":"BRL","durationDays":30,"isTrial":false}""", plan("44,90 R$"), plan("19,90 R$"), plan("1,00 R$", trial = true), plan("9,00 R$", days = 365), plan("5,00 US$", currency = "USD"))
        val body = """{"data":{"packages":[{"shortName":"x","clearName":"X","planOffers":[${offers.joinToString()}]},{"shortName":"y","clearName":"Y","planOffers":[]}]}}"""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        assertEquals(listOf(Plan("x", "X", 19.9)), JustWatchApi(client).plans())
    }
}
