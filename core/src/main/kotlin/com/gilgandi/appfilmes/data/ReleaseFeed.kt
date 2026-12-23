package com.gilgandi.appfilmes.data

import java.time.LocalDate

/** Regras dos lançamentos, sem rede nem Android, para poderem ser testadas. */
object ReleaseFeed {
    const val DAYS = 30

    /** O JustWatch usa 2000-07-14 quando não sabe a data da oferta. */
    private const val OLDEST_REAL_DATE = "2010-01-01"

    /** Mesmo com atualização diária parcial, os 30 dias são conferidos de novo a cada 7 dias. */
    const val FULL_EVERY_DAYS = 7L

    /**
     * Dias que faltam baixar. Sem cache (ou uma vez por semana) são os 30; no dia a dia, só de um dia
     * antes da última atualização até hoje, porque o último dia baixado ainda não tinha terminado.
     */
    fun daysToFetch(cached: DailyCache?, today: LocalDate): List<LocalDate> {
        val oldest = today.minusDays(DAYS - 1L)
        val synced = cached?.syncedThrough?.let(LocalDate::parse)
        val lastFull = cached?.fullAt?.let(LocalDate::parse)
        val needsFull = synced == null || lastFull == null || lastFull.plusDays(FULL_EVERY_DAYS) <= today
        val from = if (needsFull) oldest else maxOf(oldest, minOf(synced!!, today).minusDays(1))
        return generateSequence(today) { it.minusDays(1) }.takeWhile { it >= from }.toList()
    }

    /**
     * Interpreta uma entrada do feed do dia [date]. O feed repete um título quando ele entra em mais uma
     * plataforma e, para séries, a cada episódio:
     * - a chegada é a oferta mais antiga entre todas as plataformas, incluindo aluguel e compra, não a que acabou de aparecer;
     * - se entraram menos episódios ([newEpisodes]) do que a plataforma já tem ([totalEpisodes]), a
     *   temporada já estava lá e a novidade é o episódio. Nesse caso a data das ofertas é a do episódio,
     *   então a chegada fica desconhecida (a menos que o aparelho já a tenha guardado).
     */
    fun fromFeed(title: Title, offers: List<Offer>, newEpisodes: Int?, totalEpisodes: Int?, date: String): Title {
        val isEpisode = title.kind == Kind.SEASON && newEpisodes != null && totalEpisodes != null &&
            newEpisodes in 1 until totalEpisodes
        if (isEpisode) return title.copy(addedAt = null, episodeAt = date, newEpisodes = newEpisodes)
        val first = offers.filter { it.isKnownType }.mapNotNull { it.dateCreated?.take(10) }
            .filter { it >= OLDEST_REAL_DATE }.minOrNull()
        return title.copy(addedAt = minOf(first ?: date, date))
    }

    /** O mesmo título em vários dias ou plataformas vira um só. [fresh] vence [old] nos dados. */
    private fun combine(old: Title, fresh: Title, dubbedToday: String?): Title {
        val lastEpisode = listOf(fresh, old).filter { it.episodeAt != null }.maxByOrNull { it.episodeAt!! }
        val offers = (fresh.offers + old.offers).distinctBy { it.packageId + it.monetization }
        // Se já saía episódio antes (ou no mesmo dia), a "chegada" é só mais um streaming da mesma temporada.
        val firstEpisode = listOfNotNull(old.episodeAt, fresh.episodeAt).minOrNull()
        val arrival = listOfNotNull(old.addedAt, fresh.addedAt).minOrNull()
            ?.takeIf { firstEpisode == null || it < firstEpisode }
        val merged = fresh.copy(
            offers = offers,
            addedAt = arrival,
            episodeAt = lastEpisode?.episodeAt,
            newEpisodes = lastEpisode?.newEpisodes,
            dubbedAt = old.dubbedAt ?: fresh.dubbedAt,
        )
        val gotDubbed = dubbedToday != null && !old.portugueseAudio && merged.portugueseAudio
        return if (gotDubbed) merged.copy(dubbedAt = dubbedToday) else merged
    }

    /** Junta o que foi baixado agora (do dia mais novo para o mais antigo) ao que já estava salvo. */
    fun merge(
        cached: List<Title>,
        fresh: List<Title>,
        today: LocalDate,
        arrivals: Map<String, String> = emptyMap(),
    ): List<Title> {
        val now = LinkedHashMap<String, Title>()
        for (t in fresh) now[t.jwId] = now[t.jwId]?.let { newer -> combine(old = t, fresh = newer, dubbedToday = null) } ?: t
        val all = LinkedHashMap<String, Title>()
        cached.forEach { all[it.jwId] = it }
        for ((id, t) in now) all[id] = all[id]?.let { combine(old = it, fresh = t, dubbedToday = today.toString()) } ?: t
        // A data guardada antes vale mais: o JustWatch pode trocar a dele depois.
        val dated = all.values.map { t ->
            val known = arrivals[t.jwId]
            if (known != null && known < (t.addedAt ?: today.plusDays(1).toString())) t.copy(addedAt = known) else t
        }
        return recent(dated, today)
    }

    /** Guarda a primeira chegada de cada título, por pouco mais que os 12 meses em que ele pode ser lançamento. */
    fun rememberArrivals(known: Map<String, String>, items: List<Title>, today: LocalDate): Map<String, String> {
        val oldest = today.minusDays(400).toString()
        val out = java.util.TreeMap(known.filterValues { it >= oldest })
        for (t in items) t.addedAt?.let { d -> out[t.jwId] = minOf(out[t.jwId] ?: d, d) }
        return out
    }

    /** Fica o que teve novidade nos últimos 30 dias e estreou nos últimos 12 meses. */
    private fun recent(items: List<Title>, today: LocalDate): List<Title> {
        val oldest = today.minusDays(DAYS - 1L).toString()
        val cutoff = today.minusDays(365).toString()
        val minYear = today.year - 1
        return items.filter { t ->
            (t.newsAt ?: "") >= oldest &&
                if (t.releaseDate != null) t.releaseDate >= cutoff else (t.year ?: minYear) >= minYear
        }.sortedWith(compareByDescending<Title> { it.newsAt ?: "" }.thenByDescending { it.imdbScore ?: 0.0 })
    }

    /** O que teve novidade nos últimos [days] dias, contando hoje. */
    fun since(items: List<Title>, days: Int, today: LocalDate): List<Title> {
        val from = today.minusDays(days - 1L).toString()
        return items.filter { (it.newsAt ?: "") >= from }
    }

    /**
     * O que entra na notificação diária: filmes e séries novas e, só para as séries salvas, temporadas
     * novas. Tudo só com áudio em português (dublado ou nacional). Episódios ficam de fora.
     */
    fun toNotify(items: List<Title>, savedIds: Set<String>, since: String, alreadyNotified: Set<String>): List<Title> =
        items.filter { t ->
            val wanted = when (t.kind) {
                Kind.MOVIE -> true
                // Sem data de chegada, a temporada já estava em andamento.
                Kind.SEASON -> t.addedAt != null && (t.season == 1 || t.detailsId in savedIds)
                Kind.SHOW -> false
            }
            wanted && t.portugueseAudio && t.jwId !in alreadyNotified && (t.dubbedAt ?: t.addedAt ?: "") >= since
        }.distinctBy { it.detailsId }
}
