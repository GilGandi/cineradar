package com.gilgandi.appfilmes.data

import kotlinx.serialization.Serializable

/** Plano mensal mais barato sem anúncios de uma plataforma no Brasil, em reais. */
@Serializable
data class Plan(
    val packageId: String,
    val name: String,
    val price: Double,
    val tier: String? = null, // nome do plano, ex.: "Padrão"
    val checkedAt: String? = null, // dia em que o preço foi conferido; nulo = veio do JustWatch, que pode estar atrasado
)

/** [loadedAt] = última consulta; [checkedAt] = última conferência à mão das principais plataformas. */
@Serializable
data class PlansFile(val version: Int, val loadedAt: Long, val plans: List<Plan>, val checkedAt: String = "")

/** Uma assinatura necessária e quantos títulos da lista ela tem. */
data class Subscription(val plan: Plan, val titles: Int)

/**
 * Quanto custa ter todos os títulos de uma lista. Cada título conta uma vez: de graça, por assinatura ou,
 * se não estiver em nenhuma com preço conhecido, na loja.
 */
data class Costs(
    val subscriptions: List<Subscription>,
    val subscribed: Int, // títulos cobertos pelas assinaturas
    val store: Int, // títulos que só têm preço na loja
    val storeBuy: Double, // comprando esses títulos (alugando os que não são vendidos)
    val rentOnly: Int, // destes, os que não são vendidos
    val storeRent: Double, // alugando esses títulos (comprando os que não são alugados)
    val free: Int,
    val freeWithAds: Int, // destes, os que só são de graça com anúncios
    val unpriced: Int, // ninguém informa o preço: ficam fora da soma
    val forSale: Int, // todos os que são vendidos, mesmo os que já estão em alguma assinatura
    val forSaleTotal: Double,
) {
    /** Um mês de cada assinatura. */
    val monthly: Double get() = subscriptions.sumOf { it.plan.price }
    val total: Double get() = monthly + storeBuy
}

object CostCalculator {
    private const val PRIME = "prv"

    /** Limite de combinações testadas, para a tela nunca travar. Na prática bastam poucas centenas. */
    private const val MAX_STEPS = 50_000

    fun costs(items: List<Title>, plans: List<Plan>): Costs {
        val byId = plans.associateBy { it.packageId }
        val needs = mutableListOf<Set<Set<String>>>()
        val store = mutableListOf<Title>()
        var free = 0
        var freeWithAds = 0
        var unpriced = 0
        for (t in items) {
            val options = options(t, byId)
            when {
                t.offers.any { it.monetization == "FREE" } -> free++
                options.isNotEmpty() -> needs += options // sem anúncios vale mais que de graça com eles
                t.offers.any { it.monetization == "ADS" } -> { free++; freeWithAds++ }
                t.lowest("BUY") != null || t.lowest("RENT") != null -> store += t
                else -> unpriced++
            }
        }
        val chosen = cheapestSet(needs.distinct()) { id -> byId.getValue(id).price }
        val forSale = items.mapNotNull { it.lowest("BUY") }
        return Costs(
            subscriptions = chosen.map { id -> Subscription(byId.getValue(id), needs.count { o -> o.any { id in it && chosen.containsAll(it) } }) }
                .sortedWith(compareByDescending<Subscription> { it.titles }.thenBy { it.plan.name }),
            subscribed = needs.size,
            store = store.size,
            storeBuy = store.sumOf { it.lowest("BUY") ?: it.lowest("RENT")!! },
            rentOnly = store.count { it.lowest("BUY") == null },
            storeRent = store.sumOf { it.lowest("RENT") ?: it.lowest("BUY")!! },
            free = free,
            freeWithAds = freeWithAds,
            unpriced = unpriced,
            forSale = forSale.size,
            forSaleTotal = forSale.sum(),
        )
    }

    private fun Title.lowest(type: String): Double? = offers.filter { it.monetization == type }.mapNotNull { it.price }.minOrNull()

    /**
     * Jeitos de ver o título assinando. Plataforma com preço conferido tem um plano só, que vale para tudo dela,
     * inclusive o que aparece no plano com anúncios ou num canal. Nas outras, o plano mais caro também tem o que
     * está no mais barato, para não somar dois da mesma. Canal do Prime Video exige também o Prime.
     */
    private fun options(t: Title, plans: Map<String, Plan>): Set<Set<String>> = t.offers
        .filter { it.monetization == "FLATRATE" }
        .flatMap { offer ->
            val brand = plans.values.filter { brandKey(it.name) == brandKey(offer.name) }
            val own = plans[offer.packageId]
            brand.filter { it.checkedAt != null }.ifEmpty {
                when {
                    own != null -> brand.filter { it.price >= own.price }
                    hasAds(offer.name) -> brand
                    else -> emptyList()
                }
            }
        }
        .map { if (it.name.endsWith("amazon channel", ignoreCase = true)) setOf(it.packageId, PRIME) else setOf(it.packageId) }
        .filter { plans.keys.containsAll(it) }
        .toSet()

    /** A combinação mais barata que atende a todos os [needs] (cada um aceita qualquer uma das suas opções). */
    private fun cheapestSet(needs: List<Set<Set<String>>>, price: (String) -> Double): Set<String> {
        var best = emptySet<String>()
        var bestPrice = Double.MAX_VALUE
        var steps = 0
        fun search(chosen: Set<String>, spent: Double, left: List<Set<Set<String>>>) {
            if (spent >= bestPrice || (steps++ > MAX_STEPS && bestPrice < Double.MAX_VALUE)) return
            val open = left.filter { options -> options.none(chosen::containsAll) }
            if (open.isEmpty()) {
                best = chosen
                bestPrice = spent
                return
            }
            // Quem tem menos opções decide primeiro: corta mais combinações.
            open.minBy { it.size }.map { it - chosen }.sortedBy { it.sumOf(price) }
                .forEach { extra -> search(chosen + extra, spent + extra.sumOf(price), open) }
        }
        search(emptySet(), 0.0, needs)
        return best
    }
}
