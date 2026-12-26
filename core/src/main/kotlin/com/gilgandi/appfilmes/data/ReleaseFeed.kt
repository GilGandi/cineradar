package com.gilgandi.appfilmes.data

import java.time.LocalDate

/** Regras dos lançamentos, sem rede nem Android, para poderem ser testadas. */
object ReleaseFeed {
    const val DAYS = 30

    /** Por quantos dias um aviso fica publicado: cobre um celular que ficou desligado. */
    const val NEWS_DAYS = 14

    /** O JustWatch usa 2000-07-14 quando não sabe a data da oferta. */
    private const val OLDEST_REAL_DATE = "2010-01-01"

    /** Mesmo com atualização diária parcial, os 30 dias são conferidos de novo a cada 7 dias. */
    const val FULL_EVERY_DAYS = 7L

    /** Muda quando muda o que entra na lista: os 30 dias são pedidos de novo, sem perder o que já se sabe. */
    const val LIST_RULES = 1

    /**
     * Dias que faltam baixar. Sem cache (ou uma vez por semana) são os 30; no dia a dia, só de um dia
     * antes da última atualização até hoje, porque o último dia baixado ainda não tinha terminado, mais
     * os que falharam antes.
     */
    fun daysToFetch(cached: DailyCache?, today: LocalDate): List<LocalDate> {
        val oldest = today.minusDays(DAYS - 1L)
        val synced = cached?.syncedThrough?.let(LocalDate::parse)
        val lastFull = cached?.fullAt?.let(LocalDate::parse)
        val needsFull = synced == null || lastFull == null || cached.listRules != LIST_RULES || lastFull.plusDays(FULL_EVERY_DAYS) <= today
        val from = if (needsFull) oldest else maxOf(oldest, minOf(synced!!, today).minusDays(1))
        val pending = cached?.pending.orEmpty().toSet()
        return generateSequence(today) { it.minusDays(1) }.takeWhile { it >= oldest }.filter { it >= from || it.toString() in pending }.toList()
    }

    /** Claro tv+, que mistura assinatura e loja. */
    private const val CLARO = "now"

    /** Plataformas que só aparecem no feed: a consulta de um título não as traz. */
    private val FEED_ONLY = setOf(CLARO, "tcv")

    /**
     * O JustWatch marca tudo da Claro tv+ como assinatura, até o aluguel. Filme que outra loja aluga ou
     * vende também é aluguel na Claro (chega às duas quase sempre no mesmo dia), sem preço informado.
     */
    private fun fixClaro(t: Title): Title {
        if (t.kind != Kind.MOVIE || t.offers.none { it.monetization in PAID_TYPES && it.packageId != CLARO }) return t
        val offers = t.offers.map { if (it.packageId == CLARO && it.isStreaming) it.copy(monetization = "RENT") else it }
        return t.copy(offers = offers.distinctBy { it.packageId + it.monetization })
    }

    /** Dados completos de um título ([full]) com as plataformas que só a lista ([listed]) conhece. */
    fun withListed(full: Title, listed: List<Title>): Title {
        val extra = listed.flatMap { it.offers }.filter { it.packageId in FEED_ONLY }
        return full.copy(offers = (full.offers + extra).distinctBy { it.packageId + it.monetization })
    }

    /**
     * Interpreta uma entrada do feed do dia [date]. O feed repete um título quando ele entra em mais uma
     * plataforma e, para séries, a cada episódio:
     * - a chegada é a oferta mais antiga entre todas as plataformas, incluindo aluguel e compra, não a que acabou de aparecer;
     * - se entraram menos episódios ([newEpisodes]) do que a plataforma já tem ([totalEpisodes]), a
     *   temporada já estava lá e a novidade é o episódio. Nesse caso a data das ofertas é a do episódio,
     *   então a chegada fica desconhecida (a menos que o aparelho já a tenha guardado).
     */
    fun fromFeed(raw: Title, offers: List<Offer>, newEpisodes: Int?, totalEpisodes: Int?, date: String): Title {
        val title = fixClaro(raw)
        val isEpisode = title.kind == Kind.SEASON && newEpisodes != null && totalEpisodes != null &&
            newEpisodes in 1 until totalEpisodes
        if (isEpisode) return title.copy(addedAt = null, episodeAt = date, newEpisodes = newEpisodes)
        val first = offers.filter { it.isKnownType }.mapNotNull { it.dateCreated?.take(10) }
            .filter { it >= OLDEST_REAL_DATE }.minOrNull()
        return title.copy(addedAt = minOf(first ?: date, date))
    }

    /**
     * O que aconteceu com [t] (já passado por [fromFeed]) no feed do dia [date], de qualquer ano:
     * filme que chegou ao primeiro streaming, filme que só agora dá para alugar ou comprar, temporada nova.
     */
    fun event(t: Title, date: String): NewsEvent? {
        val since = LocalDate.parse(date).minusDays(1).toString() // o feed às vezes traz a oferta um dia depois
        fun first(types: Set<String>) = t.offers.filter { it.monetization in types }.mapNotNull { it.dateCreated?.take(10) }.minOrNull()
        val kind = when {
            t.kind == Kind.SEASON -> NewsKind.SEASON.takeIf { t.episodeAt == null && !t.paidOnly && (first(STREAMING_TYPES) ?: "") >= since }
            t.kind != Kind.MOVIE -> null
            t.platforms.isNotEmpty() -> NewsKind.STREAMING.takeIf { (first(STREAMING_TYPES) ?: "") >= since }
            else -> NewsKind.RENT.takeIf { (first(PAID_TYPES) ?: "") >= since }
        } ?: return null
        return NewsEvent(t.detailsId, kind, date, t.title, t.season, slim(t.offers))
    }

    /** Só o que a lista de salvos mostra, para o arquivo não ficar grande. */
    private fun slim(offers: List<Offer>) = offers.map { it.copy(url = null, subtitles = emptyList(), dateCreated = null) }

    /** Filme cujo aluguel ou compra ficou mais barato no dia [date]. */
    fun priceEvent(t: Title, date: String): NewsEvent? {
        if (t.kind != Kind.MOVIE) return null
        val o = t.offers.filter { it.price != null && it.oldPrice != null && it.price < it.oldPrice }.minByOrNull { it.price!! } ?: return null
        return NewsEvent(t.jwId, NewsKind.PRICE, date, t.title, offers = slim(listOf(o)), price = o.price, oldPrice = o.oldPrice)
    }

    /** Junta os avisos novos aos publicados. O dia que vale é o primeiro. */
    fun mergeNews(old: List<NewsEvent>, fresh: List<NewsEvent>, items: List<Title>, today: LocalDate): List<NewsEvent> {
        val oldest = today.minusDays(NEWS_DAYS - 1L).toString()
        val dubbed = items.filter { it.dubbedAt != null }.map { NewsEvent(it.detailsId, NewsKind.DUBBED, it.dubbedAt!!, it.title, it.season, slim(it.offers)) }
        return (old + fresh + dubbed).filter { it.day >= oldest }.groupBy { it.key }.values
            .map { same -> same.last().copy(day = same.minOf { it.day }) }
            .sortedByDescending { it.day }
    }

    /** Dados atuais ([fresh]) dos títulos da lista: notas, áudio e ofertas. Nos [known] (já publicados antes), percebe a dublagem nova. */
    fun refresh(items: List<Title>, fresh: List<Title>, known: Set<String>, today: LocalDate): List<Title> {
        val byId = fresh.associateBy { it.jwId }
        return items.map { t -> byId[t.jwId]?.let { current(t, it, today.toString().takeIf { _ -> t.jwId in known }) } ?: t }.map(::fixClaro)
    }

    /**
     * [fresh] é a consulta completa: plataforma que não está mais nela saiu, fora as que só o feed conhece.
     * Sem nenhuma oferta, pode ser só uma falha do JustWatch: ficam as de antes.
     */
    private fun current(old: Title, fresh: Title, dubbedToday: String?): Title {
        val merged = combine(old, fresh, dubbedToday)
        return if (fresh.offers.isEmpty()) merged else merged.copy(offers = withListed(fresh, listOf(old)).offers)
    }

    /** Primeiro dia de um filme num streaming. A Claro fica de fora: lá não dá para separar o aluguel da assinatura. */
    private fun streamingDay(t: Title): String? = if (t.kind != Kind.MOVIE) null else
        t.offers.filter { it.isStreaming && it.packageId != CLARO }.mapNotNull { it.dateCreated?.take(10) }.minOrNull()

    /** Chave de [Title.streamingAt] entre as chegadas guardadas. */
    private fun streamingKey(id: String) = "$id/streaming"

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
            streamingAt = listOfNotNull(old.streamingAt, fresh.streamingAt, streamingDay(old), streamingDay(fresh)).minOrNull(),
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
            val streaming = listOfNotNull(arrivals[streamingKey(t.jwId)], t.streamingAt, streamingDay(t)).minOrNull()
            val added = if (known != null && known < (t.addedAt ?: today.plusDays(1).toString())) known else t.addedAt
            // Sem aluguel ou compra antes, a chegada já tinha sido a um streaming, e a data é que mudou.
            val rented = t.offers.any { it.monetization in PAID_TYPES && (it.dateCreated ?: "9") < streaming.orEmpty() }
            t.copy(addedAt = added, streamingAt = if (rented) streaming else listOfNotNull(streaming, added.takeIf { streaming != null }).minOrNull())
        }
        return recent(dated.map(::fixClaro), today)
    }

    /** Guarda a primeira chegada de cada título e, dos filmes, a primeira a um streaming, por pouco mais que os 12 meses em que ele pode ser lançamento. */
    fun rememberArrivals(known: Map<String, String>, items: List<Title>, today: LocalDate): Map<String, String> {
        val oldest = today.minusDays(400).toString()
        val out = java.util.TreeMap(known.filterValues { it >= oldest })
        fun keep(key: String, day: String?) = day?.let { out[key] = minOf(out[key] ?: it, it) }
        for (t in items) {
            keep(t.jwId, t.addedAt)
            keep(streamingKey(t.jwId), t.streamingAt)
        }
        return out
    }

    /** Fica o que teve novidade nos últimos 30 dias e estreou nos últimos 12 meses. */
    private fun recent(items: List<Title>, today: LocalDate): List<Title> {
        val oldest = today.minusDays(DAYS - 1L).toString()
        val cutoff = today.minusDays(365).toString()
        val minYear = today.year - 1
        return items.filter { t ->
            (t.newsAt ?: "") >= oldest && !oldSeason(t) &&
                if (t.releaseDate != null) t.releaseDate >= cutoff else (t.year ?: minYear) >= minYear
        }.sortedWith(arrivalOrder)
    }

    /** Temporada sem data nenhuma, de uma série que já tem outra depois dela: é antiga e só mudou de plataforma. */
    private fun oldSeason(t: Title) = t.releaseDate == null && t.year == null && t.season != null && t.season < (t.totalSeasons ?: 0)

    /** O que teve novidade nos últimos [days] dias, contando hoje. */
    fun since(items: List<Title>, days: Int, today: LocalDate): List<Title> {
        val from = today.minusDays(days - 1L).toString()
        return items.filter { (it.newsAt ?: "") >= from }
    }

    /**
     * Ordem de um mesmo dia: primeiro o que acabou de estrear, mesmo ainda sem nota; depois o que
     * é mais antigo, pela nota.
     */
    val arrivalOrder: Comparator<Title> = compareByDescending<Title> { it.newsAt ?: "" }
        .thenByDescending { t ->
            val news = t.newsAt
            news != null && t.releaseDate != null && t.releaseDate >= LocalDate.parse(news).minusDays(30).toString()
        }
        .thenByDescending { it.imdbScore ?: 0.0 }

    /** O que os títulos salvos ([savedIds]) ganharam desde [since]. Vale com qualquer áudio: a pessoa escolheu esses títulos. */
    fun savedNews(events: List<NewsEvent>, savedIds: Set<String>, since: String, alreadyNotified: Set<String>): List<NewsEvent> =
        events.filter { it.id in savedIds && it.day >= since && it.key !in alreadyNotified }

    /** Até quantos dias depois da estreia um título ainda é novo para a notificação. */
    const val NEW_DAYS = 180L

    /** Estreou há pouco quando chegou ou ganhou dublagem no dia [day]. Sem data de estreia, não dá para saber: não conta. */
    private fun isNew(t: Title, day: String): Boolean =
        t.releaseDate != null && t.releaseDate >= LocalDate.parse(day).minusDays(NEW_DAYS).toString()

    /**
     * O que entra na notificação diária: filmes e séries que estrearam há pouco, dublados. Os nacionais só entram com
     * [national], e os sem dublagem, com [anyAudio]. Os títulos salvos têm avisos próprios ([savedNews]). Episódios ficam de fora.
     */
    fun toNotify(
        items: List<Title>, savedIds: Set<String>, since: String, alreadyNotified: Set<String>,
        anyAudio: Boolean = false, national: Boolean = false,
    ): List<Title> =
        items.filter { t ->
            val wanted = when (t.kind) {
                Kind.MOVIE -> true
                // Sem data de chegada, a temporada já estava em andamento.
                Kind.SEASON -> t.addedAt != null && t.season == 1
                Kind.SHOW -> false
            }
            val audio = if (t.national) national else anyAudio || t.dubbed
            val day = t.dubbedAt ?: t.addedAt
            wanted && audio && t.detailsId !in savedIds && t.jwId !in alreadyNotified && day != null && day >= since && isNew(t, day)
        }.distinctBy { it.detailsId }
}
