package com.gilgandi.appfilmes.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.currentCoroutineContext
import java.time.LocalDate

/** Baixa do JustWatch os dias que faltam e junta ao que já se tinha. */
class ReleaseFetcher(private val jw: JustWatchApi) {
    /** [arrivals] = datas de chegada já conhecidas (id -> yyyy-MM-dd), mesmo de títulos que saíram da lista. */
    suspend fun update(cached: DailyCache?, today: LocalDate, arrivals: Map<String, String> = emptyMap()): DailyCache {
        val days = ReleaseFeed.daysToFetch(cached, today)
        val sem = Semaphore(8) // vários dias baixando ao mesmo tempo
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
        return DailyCache(
            day = if (complete) today.toString() else "",
            loadedAt = System.currentTimeMillis(),
            items = ReleaseFeed.merge(cached?.items.orEmpty(), pages.mapNotNull { it.getOrNull() }.flatten(), today, arrivals),
            version = CACHE_VERSION,
            syncedThrough = (firstFailed?.minusDays(1) ?: today).toString(),
            fullAt = if (isFull && complete) today.toString() else cached?.fullAt,
        )
    }

    /**
     * Streaming e aluguel/compra são pedidos separados: o feed traz uma oferta por título, e a de alguns
     * streamings (ex.: Claro tv+) só aparece ali. Num pedido só, o aluguel poderia esconder o streaming.
     */
    private suspend fun fetchDay(date: String): List<Title> = fetchDay(date, STREAMING_TYPES) + fetchDay(date, PAID_TYPES)

    private suspend fun fetchDay(date: String, types: Set<String>): List<Title> {
        val out = mutableListOf<Title>()
        var after: String? = null
        var n = 0
        do {
            val p = jw.newTitles(date, types, after)
            out += p.titles
            after = p.endCursor
            n++
        } while (p.hasNext && after != null && n < 10)
        return out
    }

    companion object {
        /** Muda quando as regras mudam: listas de outra versão são descartadas. */
        const val CACHE_VERSION = 9
    }
}
