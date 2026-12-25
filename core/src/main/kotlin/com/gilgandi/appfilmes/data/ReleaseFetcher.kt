package com.gilgandi.appfilmes.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.currentCoroutineContext
import java.time.LocalDate

/** O que o coletor publica. */
data class Update(val cache: DailyCache, val news: List<NewsEvent>)

/** Baixa do JustWatch os dias que faltam e junta ao que já se tinha. Só o coletor (GitHub Actions) usa. */
class ReleaseFetcher(private val jw: JustWatchApi) {
    /** [arrivals] = datas de chegada já conhecidas (id -> yyyy-MM-dd), mesmo de títulos que saíram da lista. */
    suspend fun update(cached: DailyCache?, today: LocalDate, arrivals: Map<String, String> = emptyMap(), news: List<NewsEvent> = emptyList()): Update {
        val days = ReleaseFeed.daysToFetch(cached, today)
        val sem = Semaphore(3) // com mais que isso, o JustWatch chega a recusar pedidos (HTTP 429)
        val isFull = days.size == ReleaseFeed.DAYS
        val recent = today.minusDays(RECENT_DAYS - 1L)
        val isBig = days.any { it < recent }
        // Cada dia é independente: um dia que falhar não derruba os outros.
        val pages = coroutineScope {
            days.map { day -> async { sem.withPermit { runCatching { fetchDay(day.toString(), drops = day >= recent) } } } }.awaitAll()
        }
        currentCoroutineContext().ensureActive()
        if (pages.all { it.isFailure }) throw pages.first().exceptionOrNull()!!
        // Com dias faltando, fica com o que veio e pede só os que faltaram na próxima vez.
        val failed = days.filterIndexed { i, _ -> pages[i].isFailure }
        val fetched = pages.mapNotNull { it.getOrNull() }
        var items = ReleaseFeed.merge(cached?.items.orEmpty(), fetched.flatMap { it.titles }, today, arrivals)
        // Uma vez por dia, confere notas, áudio e ofertas da lista inteira. Nunca junto com dias antigos, para
        // não passar do limite do JustWatch: fica para a execução seguinte.
        val stale = !isBig && (cached?.refreshedAt != today.toString() || cached.titleRules != TITLE_RULES)
        var refreshed = false
        if (stale) {
            val batches = coroutineScope {
                items.chunked(20).map { part -> async { sem.withPermit { runCatching { jw.titles(part.map { it.jwId }) } } } }.awaitAll()
            }
            currentCoroutineContext().ensureActive()
            refreshed = batches.all { it.isSuccess }
            items = ReleaseFeed.refresh(items, batches.flatMap { it.getOrDefault(emptyList()) }, cached?.items.orEmpty().map { it.jwId }.toSet(), today)
        }
        val cache = DailyCache(
            day = if (failed.isEmpty()) today.toString() else "",
            loadedAt = System.currentTimeMillis(),
            items = items,
            version = CACHE_VERSION,
            syncedThrough = (failed.lastOrNull { it >= recent }?.minusDays(1) ?: today).toString(),
            fullAt = if (isFull) today.toString() else cached?.fullAt,
            listRules = if (isFull) ReleaseFeed.LIST_RULES else cached?.listRules ?: 0,
            pending = failed.map { it.toString() },
            refreshedAt = if (refreshed) today.toString() else cached?.refreshedAt,
            titleRules = if (refreshed) TITLE_RULES else cached?.titleRules ?: 0,
        )
        return Update(cache, ReleaseFeed.mergeNews(news, fetched.flatMap { it.events }, items, today))
    }

    /**
     * Streaming e aluguel/compra são pedidos separados: o feed traz uma oferta por título, e a de alguns
     * streamings (ex.: Claro tv+) só aparece ali. Num pedido só, o aluguel poderia esconder o streaming.
     */
    private suspend fun fetchDay(date: String, drops: Boolean): Day {
        val titles = fetchDay(date, STREAMING_TYPES) + fetchDay(date, PAID_TYPES)
        // Sem as quedas de preço a lista continua valendo.
        val cheaper = if (drops) runCatching { fetchDay(date, PAID_TYPES, priceDrops = true) }.getOrDefault(emptyList()) else emptyList()
        return Day(titles, titles.mapNotNull { ReleaseFeed.event(it, date) } + cheaper.mapNotNull { ReleaseFeed.priceEvent(it, date) })
    }

    private class Day(val titles: List<Title>, val events: List<NewsEvent>)

    private suspend fun fetchDay(date: String, types: Set<String>, priceDrops: Boolean = false): List<Title> {
        val out = mutableListOf<Title>()
        var after: String? = null
        var n = 0
        do {
            val p = jw.newTitles(date, types, after, priceDrops)
            out += p.titles
            after = p.endCursor
            n++
        } while (p.hasNext && after != null && n < 10)
        return out
    }

    companion object {
        /** Muda quando as regras mudam: listas de outra versão são descartadas. */
        const val CACHE_VERSION = 10

        /** Muda quando muda a escolha do nome do título (JustWatchApi.localTitle). */
        const val TITLE_RULES = 1

        /** Quedas de preço só interessam nestes dias, e deles depende o aviso diário. */
        private const val RECENT_DAYS = 3
    }
}
