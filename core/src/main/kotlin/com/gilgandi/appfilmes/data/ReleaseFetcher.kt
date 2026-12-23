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
        // Cada dia é independente: um dia que falhar não derruba os outros.
        val pages = coroutineScope {
            days.map { day -> async { sem.withPermit { runCatching { fetchDay(day.toString()) } } } }.awaitAll()
        }
        currentCoroutineContext().ensureActive()
        if (pages.all { it.isFailure }) throw pages.first().exceptionOrNull()!!
        // Com dias faltando, fica com o que veio e recomeça do primeiro que falhou na próxima vez.
        val firstFailed = days.filterIndexed { i, _ -> pages[i].isFailure }.minOrNull()
        val complete = firstFailed == null
        val isFull = days.size == ReleaseFeed.DAYS
        val fetched = pages.mapNotNull { it.getOrNull() }
        var items = ReleaseFeed.merge(cached?.items.orEmpty(), fetched.flatMap { it.titles }, today, arrivals)
        // Uma vez por dia, confere notas, áudio e ofertas da lista inteira.
        val stale = cached?.refreshedAt != today.toString()
        var refreshed = true
        if (stale) {
            val batches = coroutineScope {
                items.chunked(20).map { part -> async { sem.withPermit { runCatching { jw.titles(part.map { it.jwId }) } } } }.awaitAll()
            }
            currentCoroutineContext().ensureActive()
            refreshed = batches.all { it.isSuccess }
            items = ReleaseFeed.refresh(items, batches.flatMap { it.getOrDefault(emptyList()) }, cached?.items.orEmpty().map { it.jwId }.toSet(), today)
        }
        val cache = DailyCache(
            day = if (complete) today.toString() else "",
            loadedAt = System.currentTimeMillis(),
            items = items,
            version = CACHE_VERSION,
            syncedThrough = (firstFailed?.minusDays(1) ?: today).toString(),
            fullAt = if (isFull && complete) today.toString() else cached?.fullAt,
            refreshedAt = if (refreshed) today.toString() else cached?.refreshedAt,
        )
        return Update(cache, ReleaseFeed.mergeNews(news, fetched.flatMap { it.events }, items, today))
    }

    /**
     * Streaming e aluguel/compra são pedidos separados: o feed traz uma oferta por título, e a de alguns
     * streamings (ex.: Claro tv+) só aparece ali. Num pedido só, o aluguel poderia esconder o streaming.
     */
    private suspend fun fetchDay(date: String): Day {
        val titles = fetchDay(date, STREAMING_TYPES) + fetchDay(date, PAID_TYPES)
        // Sem as quedas de preço a lista continua valendo.
        val drops = runCatching { fetchDay(date, PAID_TYPES, priceDrops = true) }.getOrDefault(emptyList())
        return Day(titles, titles.mapNotNull { ReleaseFeed.event(it, date) } + drops.mapNotNull { ReleaseFeed.priceEvent(it, date) })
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
    }
}
