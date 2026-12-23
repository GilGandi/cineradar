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
                movie("e", offer("nfx"), offer("plu", "ADS")),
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

    @Test fun `lista vazia custa zero`() = assertEquals(0.0, CostCalculator.costs(emptyList(), plans).total, 0.0)

    @Test fun `plano e o mensal mais barato em reais, sem teste gratis nem anual`() = runBlocking {
        fun plan(price: String, days: Int = 30, trial: Boolean = false, currency: String = "BRL") =
            """{"retailPrice":"$price","currency":"$currency","durationDays":$days,"isTrial":$trial}"""
        val offers = listOf(plan("44,90 R$"), plan("19,90 R$"), plan("1,00 R$", trial = true), plan("9,00 R$", days = 365), plan("5,00 US$", currency = "USD"))
        val body = """{"data":{"packages":[{"shortName":"x","clearName":"X","planOffers":[${offers.joinToString()}]},{"shortName":"y","clearName":"Y","planOffers":[]}]}}"""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        assertEquals(listOf(Plan("x", "X", 19.9)), JustWatchApi(client).plans())
    }
}
