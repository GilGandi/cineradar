package com.gilgandi.appfilmes.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** Preços conferidos à mão (precos.json), porque o JustWatch demora meses para atualizar os das grandes plataformas. */
@Serializable
data class CheckedPrices(val checkedAt: String, val plans: List<Plan>)

/**
 * Preço mensal de cada plataforma no plano mais barato sem anúncios:
 * - o conferido à mão, para as principais;
 * - se a App Store do Brasil já mostrar um preço maior, vale o dela;
 * - para o resto, o do JustWatch.
 */
class PlanPrices(
    private val jw: JustWatchApi,
    private val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build(),
) {
    /** [warn] recebe o que não deu para consultar na App Store. Sem o JustWatch, falha: a lista ficaria incompleta. */
    suspend fun fetch(checked: CheckedPrices, version: Int, today: LocalDate, log: (String) -> Unit = {}, warn: (String) -> Unit = {}): PlansFile {
        val others = jw.plans().ifEmpty { throw ApiException("O JustWatch não informou nenhum preço.") }
        val main = checked.plans.map { plan ->
            val base = plan.copy(checkedAt = plan.checkedAt ?: checked.checkedAt)
            val item = STORE[plan.packageId] ?: return@map base
            val price = try {
                storePrice(download(item.app), item.name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                warn("${plan.name}: ${e.message}")
                return@map base
            }
            if (price == null) warn("${plan.name}: \"${item.name}\" não está mais na App Store") else log("${plan.name}: $price na App Store")
            merge(base, price, today)
        }
        return PlansFile(version, System.currentTimeMillis(), combine(main, others), checked.checkedAt)
    }

    private suspend fun download(app: String): String = withContext(Dispatchers.IO) {
        client.newCall(Request.Builder().url("https://apps.apple.com/br/app/id$app").header("Accept-Language", "pt-BR").build()).execute().use {
            if (!it.isSuccessful) throw ApiException("a App Store respondeu HTTP ${it.code}")
            it.body?.string().orEmpty()
        }
    }

    private class StoreItem(val app: String, val name: String)

    companion object {
        /** Consulta automática uma vez por mês. */
        const val EVERY_DAYS = 30L

        /** Só os planos que a App Store lista com um nome sem ambiguidade. */
        private val STORE = mapOf(
            "dnp" to StoreItem("1446075923", "Disney+ Padrão mensal"),
            "mxx" to StoreItem("1666653815", "Standard Mensal"),
            "pmp" to StoreItem("1340650234", "Padrão Mensal"),
        )

        private val PRICE = Regex("R\\$\\s*([\\d.]+,\\d{2})")

        fun isDue(old: PlansFile?, checked: CheckedPrices, now: Long): Boolean =
            old == null || old.checkedAt != checked.checkedAt || now - old.loadedAt >= EVERY_DAYS * 24 * 60 * 60 * 1000

        /** Entre a cópia do aparelho e a publicada, vale a de conferência mais nova e, empatando, a consultada por último. */
        fun newer(a: PlansFile?, b: PlansFile?): PlansFile? =
            listOfNotNull(a, b).maxWithOrNull(compareBy<PlansFile> { it.checkedAt }.thenBy { it.loadedAt })

        /** Preço de uma compra dentro do app. Nulo se ela não aparece ou aparece com preços diferentes. */
        internal fun storePrice(html: String, item: String): Double? {
            val parts = html.replace("\\u002F", "/").replace("&nbsp;", " ").replace('\u00a0', ' ').replace("&#43;", "+")
                .split(Regex("<[^>]*>|\"")).map { it.trim() }.filter { p -> p.any { it.isLetterOrDigit() } }
            return parts.zipWithNext().filter { (name, _) -> name.equals(item, ignoreCase = true) }
                .mapNotNull { (_, price) -> PRICE.matchEntire(price)?.groupValues?.get(1)?.replace(".", "")?.replace(',', '.')?.toDoubleOrNull() }
                .distinct().singleOrNull()
        }

        /** A loja só corrige para cima, e até o dobro: ela pode demorar a mostrar um aumento já anunciado. */
        internal fun merge(plan: Plan, store: Double?, today: LocalDate): Plan = when {
            store == null || store < plan.price || store > plan.price * 2 -> plan
            else -> plan.copy(price = store, checkedAt = today.toString())
        }

        /** Das plataformas conferidas, o JustWatch não entra nem com os canais: os preços deles também ficam velhos. */
        internal fun combine(main: List<Plan>, others: List<Plan>): List<Plan> {
            val brands = main.map { brandKey(it.name) }.toSet()
            return main + others.filter { brandKey(it.name) !in brands }
        }
    }
}
