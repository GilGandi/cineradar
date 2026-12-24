package com.gilgandi.appfilmes.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** Preços das principais plataformas (precos.json), porque o JustWatch demora meses para atualizá-los. São o ponto de partida. */
@Serializable
data class CheckedPrices(val checkedAt: String, val plans: List<Plan>)

/**
 * Preço mensal de cada plataforma no plano mais barato sem anúncios. As principais são lidas nas páginas de [SOURCES],
 * e o resto vem do JustWatch.
 */
class PlanPrices(
    private val jw: JustWatchApi,
    private val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build(),
) {
    /** [known] = últimos preços conhecidos; valem quando a página não responde. Sem o JustWatch, falha: a lista ficaria incompleta. */
    suspend fun fetch(known: CheckedPrices, version: Int, today: LocalDate, log: (String) -> Unit = {}, warn: (String) -> Unit = {}): PlansFile = coroutineScope {
        val others = jw.plans().ifEmpty { throw ApiException("O JustWatch não informou nenhum preço.") }
        val main = known.plans.map { plan ->
            async {
                val base = plan.copy(checkedAt = plan.checkedAt ?: known.checkedAt)
                val source = SOURCES[plan.packageId] ?: return@async base
                val price = try {
                    download(source.url).let { source.price(it) ?: throw ApiException("não achei o preço em ${source.url}. Trechos: ${excerpts(it)}") }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    warn("${plan.name}: ${e.message}")
                    // Reserva: o JustWatch, que só serve quando já mostra um aumento.
                    val jwPrice = others.find { it.packageId == plan.packageId }?.price
                    return@async if (jwPrice != null && jwPrice > base.price) merge(base, jwPrice, false, today) else base
                }
                log("${plan.name}: $price em ${source.url}")
                merge(base, price, source.official, today)
            }
        }.awaitAll()
        PlansFile(version, System.currentTimeMillis(), combine(main, others), known.checkedAt)
    }

    private suspend fun download(url: String): String = withContext(Dispatchers.IO) {
        client.newCall(Request.Builder().url(url).header("Accept-Language", "pt-BR").build()).execute().use {
            if (!it.isSuccessful) throw ApiException("HTTP ${it.code} em $url")
            it.body?.string().orEmpty()
        }
    }

    /** [official] = a página é de quem cobra. As outras podem estar atrasadas, e por isso só corrigem o preço para cima. */
    internal class Source(val url: String, val official: Boolean, val price: (String) -> Double?)

    companion object {
        /** Consulta automática uma vez por mês. */
        const val EVERY_DAYS = 30L

        private const val REAIS = "R\\$ ?(\\d+(?:,\\d{2})?)"
        private val PRICE = Regex(REAIS)

        private fun store(app: String, item: String) = Source("https://apps.apple.com/br/app/id$app", true) { storePrice(it, item) }

        /** Preço no texto da página; com mais de um trecho, a soma deles. */
        private fun page(url: String, official: Boolean, vararg patterns: String) =
            Source(url, official) { html -> patterns.map { pagePrice(html, Regex(it)) ?: return@Source null }.sum() }

        /** Os termos da Netflix e da Amazon não permitem leitura automática; para elas, sites que publicam os preços. */
        internal val SOURCES = mapOf(
            "nfx" to page("https://assistatudo.com.br/guias/planos-netflix/", false, "Padrão\\W{1,4}$REAIS"),
            "prv" to page("https://canaltech.com.br/entretenimento/quanto-custa-o-amazon-prime-video/", false, "Plano mensal\\W{1,4}$REAIS", "pagar mais $REAIS"),
            "gop" to page("https://assistatudo.com.br/guias/preco-globoplay/", false, "Premium\\W{1,4}$REAIS(?= por mês| R\\$ [\\d,]+ por mês)"),
            "atp" to page("https://www.apple.com/br/apple-tv/", true, "assinatura mensal custa apenas $REAIS"),
            "dnp" to store("1446075923", "Disney+ Padrão mensal"),
            "mxx" to store("1666653815", "Standard Mensal"),
            "pmp" to store("1340650234", "Padrão Mensal"),
            "cru" to store("329913454", "Assinatura Premium Mensal"),
        )

        fun isDue(old: PlansFile?, checked: CheckedPrices, now: Long): Boolean =
            old == null || old.checkedAt != checked.checkedAt || now - old.loadedAt >= EVERY_DAYS * 24 * 60 * 60 * 1000

        /** Os últimos preços lidos, a não ser que precos.json tenha mudado depois. */
        fun known(old: PlansFile?, checked: CheckedPrices): CheckedPrices =
            if (old?.checkedAt != checked.checkedAt) checked else CheckedPrices(checked.checkedAt, old.plans.filter { it.checkedAt != null })

        /** Entre a cópia do aparelho e a publicada, vale a de precos.json mais novo e, empatando, a consultada por último. */
        fun newer(a: PlansFile?, b: PlansFile?): PlansFile? =
            listOfNotNull(a, b).maxWithOrNull(compareBy<PlansFile> { it.checkedAt }.thenBy { it.loadedAt })

        private fun clean(html: String) = html.replace("\\u002F", "/").replace("&nbsp;", " ").replace("&#160;", " ").replace('\u00a0', ' ').replace("&#43;", "+")

        private fun reais(text: String): Double? = PRICE.matchEntire(text)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()

        /** Preço de uma compra dentro do app. Nulo se ela não aparece ou aparece com preços diferentes. */
        internal fun storePrice(html: String, item: String): Double? {
            val parts = clean(html).split(Regex("<[^>]*>|\"")).map { it.trim() }.filter { p -> p.any { it.isLetterOrDigit() } }
            return parts.zipWithNext().filter { (name, _) -> name.equals(item, ignoreCase = true) }
                .mapNotNull { (_, price) -> reais(price) }.distinct().singleOrNull()
        }

        private fun visible(html: String) =
            clean(html).replace(Regex("(?s)<(script|style)\\b.*?</\\1>|<!--.*?-->"), " ").replace(Regex("<[^>]*>"), " ").replace(Regex("[\\s\\p{Z}\\p{Cf}]+"), " ")

        /** Para o registro do coletor: onde a página fala de preço, quando ela muda e o preço não é achado. */
        private fun excerpts(html: String) = Regex(".{0,30}R\\$.{0,30}").findAll(visible(html)).take(25).joinToString(" | ") { it.value }

        /** Preço no texto visível da página. Nulo se não aparece ou aparece com valores diferentes. */
        internal fun pagePrice(html: String, pattern: Regex): Double? {
            return pattern.findAll(visible(html)).mapNotNull { it.groupValues[1].replace(',', '.').toDoubleOrNull() }.distinct().singleOrNull()
        }

        /** Descarta o que foge demais do preço conhecido e, de página não oficial, o que for menor. */
        internal fun merge(plan: Plan, price: Double, official: Boolean, today: LocalDate): Plan = when {
            price > plan.price * 2 || price < plan.price / 2 || (!official && price < plan.price) -> plan
            else -> plan.copy(price = price, checkedAt = today.toString())
        }

        /** Das principais, o JustWatch não entra nem com os canais: os preços deles também ficam velhos. */
        internal fun combine(main: List<Plan>, others: List<Plan>): List<Plan> {
            val brands = main.map { brandKey(it.name) }.toSet()
            return main + others.filter { brandKey(it.name) !in brands }
        }
    }
}
