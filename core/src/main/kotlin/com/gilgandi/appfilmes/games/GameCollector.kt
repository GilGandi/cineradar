package com.gilgandi.appfilmes.games

import com.gilgandi.appfilmes.data.DubWiki
import com.gilgandi.appfilmes.data.DubWikiRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.time.LocalDate

/**
 * Monta as listas de jogos. A loja só entrega 25 por consulta, então cada lista é pedida em fatias (preço, gênero,
 * classificação), e uma fatia só é dividida de novo quando não coube.
 */
class GameCollector(private val store: XboxStore, private val wiki: DubWiki = DubWiki(), private val log: (String) -> Unit = {}, private val warn: (String) -> Unit = {}) {
    data class Result(val file: GamesFile, val memory: Map<String, GameMemory>, val details: Map<String, GameDetails>)

    private data class Slices(val games: List<StoreGame>, val complete: Boolean)

    private var filters: Map<String, List<String>> = emptyMap()

    suspend fun update(old: GamesFile?, memory: Map<String, GameMemory>, details: Map<String, GameDetails>, today: LocalDate): Result {
        val collected = if (old?.day == today.toString() && old.problems.isEmpty() && old.rules == GamesFile.RULES) Triple(old, old.games, details) else collect(old, details, today)
        val (file, games, allDetails) = collected
        return enrich(file, games, memory, allDetails, today)
    }

    // ---------------- Listas ----------------

    private suspend fun collect(old: GamesFile?, oldDetails: Map<String, GameDetails>, today: LocalDate): Triple<GamesFile, List<Game>, Map<String, GameDetails>> {
        val problems = mutableListOf<String>()
        suspend fun <T> part(name: String, block: suspend () -> T): T? = try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problems += name
            warn("$name: ${e.message}")
            null
        }
        // Se nem isto responder, nada muda: a exceção para a execução e fica o que já estava publicado.
        filters = store.browse(POPULAR, emptyList()).filters
        require(listOf("Price", "Genre", "MaturityRating").all { filters[it].orEmpty().size > 1 }) { "A loja Xbox mudou os filtros." }

        // Uma vez por semana, os 30 dias; nos outros, desde a última coleta.
        val full = old == null || old.fullAt == null || old.fullAt <= today.minusDays(7).toString() || "Lançamentos" in old.problems
        val since = if (full) today.minusDays(GameRules.DAYS - 1L) else LocalDate.parse(old!!.day).minusDays(1)
        val releases = part("Lançamentos") { newerThan(since.toString(), listOf("Price", "Genre", "MaturityRating"), split = true) }
        val future = part("Próximos jogos") { newerThan(today.plusDays(1).toString(), listOf("Genre", "MaturityRating"), split = false) }
        val inPass = part("Game Pass") { store.passList(PassList.ALL).toSet().also { require(it.size > 100) { "a lista veio com ${it.size} jogos" } } }
        // O catálogo não diz quem está no plano mais barato; a loja, sim.
        val essential = part("Game Pass Essential") {
            slices(POPULAR, listOf("Genre", "MaturityRating"), listOf(SUBSCRIPTION to ESSENTIAL)) { p -> p.total > p.games.size }
        }
        val popular = part("Promoções e mais procurados") { popular() }
        val popularIds = popular?.map { it.game.id }?.toSet()
        val soon = part("Chegando ao Game Pass") { store.passList(PassList.SOON) }
        val leaving = part("Saindo do Game Pass") { store.passList(PassList.LEAVING) }
        listOf("Lançamentos" to releases, "Próximos jogos" to future, "Game Pass Essential" to essential).forEach { (name, s) ->
            if (s != null && !s.complete) warn("$name: alguma fatia não coube em 25 jogos e a lista pode ter falhas.")
        }

        val seen = LinkedHashMap<String, StoreGame>()
        listOfNotNull(releases?.games, future?.games, popular).flatten().filter { it.onConsole && it.isGame }.forEach { seen[it.game.id] = it }
        val before = old?.games.orEmpty().associateBy { it.id }

        // Quem já estava na lista e não apareceu hoje continua se ainda tiver motivo, com os dados conferidos no catálogo.
        val stay = before.values.filter { g ->
            g.id !in seen && (popularIds == null || GameRules.releasedSince(listOf(g), GameRules.DAYS, today).isNotEmpty() || g.onSale(today) ||
                (inPass == null && g.passes.isNotEmpty()) || (future == null && g.upcoming))
        }.map { it.id }
        val undated = future?.games.orEmpty().filter { it.game.released == null && it.game.price == null }.map { it.game.id }
        // Todos, e não só quem faltou: a loja e o catálogo contam as avaliações de jeitos diferentes, e a ordem precisa de uma conta só.
        val asked = (seen.keys + stay + inPass.orEmpty() + soon.orEmpty() + leaving.orEmpty() + undated).distinct()
        val checked = part("Catálogo") { store.catalog(asked) }.orEmpty().associateBy { it.game.id }

        val cheapest = essential?.games?.map { it.game.id }?.toSet()
        val games = (seen.keys + stay + inPass.orEmpty() + soon.orEmpty() + leaving.orEmpty()).distinct().mapNotNull { id ->
            val listed = seen[id]?.game
            val extra = checked[id]?.game
            val prev = before[id]
            if (checked[id]?.isGame == false) return@mapNotNull null // passe de temporada ou expansão
            // A lista da loja é mais completa que o catálogo; o que faltar vem do dia anterior.
            val g = listed ?: extra?.let { e -> prev?.let { merge(it, e) } ?: e } ?: prev ?: return@mapNotNull null
            val inSoon = if (soon == null) prev?.passSoon == true else id in soon
            val passes = when {
                inPass == null -> prev?.passes.orEmpty()
                id !in inPass || g.free -> emptyList()
                (if (cheapest == null) prev?.passes?.contains(Pass.ESSENTIAL) == true else id in cheapest) -> Pass.entries
                Pass.PREMIUM in g.passes + extra?.passes.orEmpty() -> listOf(Pass.PREMIUM, Pass.ULTIMATE)
                else -> listOf(Pass.ULTIMATE)
            }
            val isLeaving = if (leaving == null) prev?.leaving == true else id in leaving
            val released = g.released ?: extra?.released?.takeIf { it > today.toString() }
            val isUpcoming = when {
                released != null && released > today.toString() -> true
                g.price != null -> false
                inSoon && passes.isEmpty() -> true // anunciado e ainda sem preço: a data antiga é a do anúncio
                // Sem data nem preço: ou não saiu, ou foi tirado da loja há anos. O catálogo diz qual dos dois.
                released == null -> id in undated && extra != null && (extra.released == null || extra.released > today.minusYears(1).toString())
                else -> false
            }
            val rated = bestRated(listOfNotNull(extra, listed, prev))
            g.copy(
                rating = rated?.rating,
                votes = rated?.votes ?: 0,
                released = released.takeUnless { isUpcoming && it != null && it <= today.toString() },
                upcoming = isUpcoming,
                passes = passes,
                // Entrou de ontem para hoje. Dos outros, quem sabe o dia é a página do jogo.
                passSince = if (passes.isEmpty()) null else prev?.passSince ?: g.passSince ?: today.toString().takeIf { prev != null && prev.passes.isEmpty() },
                passSoon = inSoon,
                leaving = isLeaving,
                leavesOn = if (isLeaving) (extra?.leavesOn ?: prev?.leavesOn)?.takeIf { it <= today.plusDays(45).toString() } else null,
            )
        }.filter { popularIds == null || it.id in popularIds || wanted(it, today) }.let { all ->
            // Pacote antigo de um jogo que já está à venda: sem data nem preço, não é um lançamento.
            val out = all.filter { !it.upcoming }.map { GameRules.baseTitle(it.title) }.toSet()
            all.filterNot { it.upcoming && it.released == null && !it.passSoon && GameRules.baseTitle(it.title) in out }
        }

        val kept = games.associate { g ->
            val prev = oldDetails[g.id]
            val new = seen[g.id]?.details ?: checked[g.id]?.details
            g.id to (if (new == null) prev ?: GameDetails() else combine(prev, new))
        }
        log("Lançamentos ${GameRules.releasedSince(games, GameRules.DAYS, today).size}, próximos ${GameRules.upcoming(games, today).size}, Game Pass ${games.count { it.passes.isNotEmpty() }}, promoções ${games.count { it.onSale(today) }}, saindo ${games.count { it.leaving }}. ${store.requests} consultas.")
        val fullAt = if (full && releases != null) today.toString() else old?.fullAt
        return Triple(GamesFile(GamesFile.VERSION, today.toString(), System.currentTimeMillis(), games, problems, fullAt, GamesFile.RULES), games, kept)
    }

    private fun wanted(g: Game, today: LocalDate) = g.passes.isNotEmpty() || g.passSoon || g.leaving || g.upcoming || g.onSale(today) ||
        GameRules.releasedSince(listOf(g), GameRules.DAYS, today).isNotEmpty()

    /** Lançamentos a partir de [day], do mais novo ao mais antigo. */
    private suspend fun newerThan(day: String, dims: List<String>, split: Boolean) = slices("ReleaseDate desc", dims, emptyList(), split) { p ->
        // Quem não tem data vem antes; se nenhum tem, ainda não se sabe até onde a fatia foi.
        p.games.isNotEmpty() && p.total > p.games.size && (p.games.mapNotNull { it.game.released }.minOrNull() ?: day) >= day
    }

    /** Percorre as fatias, dividindo só as que [cut] diz que não couberam. [split] = já começa dividido. */
    private suspend fun slices(order: String, dims: List<String>, fixed: List<Pair<String, String>>, split: Boolean = false, cut: (StorePage) -> Boolean): Slices = coroutineScope {
        fun divide(slice: List<Pair<String, String>>, dim: String) = filters.getValue(dim).map { slice + (dim to it) }
        var level = if (split) divide(fixed, dims.first()) else listOf(fixed)
        var next = if (split) 1 else 0
        val out = mutableListOf<StoreGame>()
        var complete = true
        while (level.isNotEmpty()) {
            val pages = level.map { s -> async { s to store.browse(order, s) } }.awaitAll()
            pages.forEach { out += it.second.games }
            val short = pages.filter { (_, p) -> cut(p) }.map { it.first }
            if (next >= dims.size) {
                complete = short.isEmpty()
                break
            }
            level = short.flatMap { divide(it, dims[next]) }
            next++
        }
        Slices(out, complete)
    }

    /**
     * Os mais procurados de cada gênero e faixa de preço, em promoção ou não. A loja inteira passaria de mil consultas por dia.
     */
    private suspend fun popular(): List<StoreGame> = coroutineScope {
        val prices = filters.getValue("Price")
        prices.flatMap { p -> filters.getValue("Genre").map { g -> async { store.browse(POPULAR, listOf("Price" to p, "Genre" to g)).games } } }
            .awaitAll().flatten()
    }

    // ---------------- Idioma, dublagem e menor preço ----------------

    private suspend fun enrich(file: GamesFile, games: List<Game>, oldMemory: Map<String, GameMemory>, oldDetails: Map<String, GameDetails>, today: LocalDate): Result = coroutineScope {
        val day = today.toString()
        val memory = oldMemory.toMutableMap()
        val details = oldDetails.toMutableMap()
        val again = today.minusDays(7).toString()
        val toRead = games.filter { g ->
            val m = memory[g.id]
            m?.readAt == null || details[g.id]?.read != true || (m.readAt <= again &&
                ((m.portuguese == null && m.wikiPage == null) || (g.passes.isNotEmpty() && g.passSince == null)))
        }.sortedBy { priority(it, today) }.take(MAX_PAGES)
        val pages = toRead.map { g -> async { runCatching { store.page(g.id) }.onFailure { if (it is CancellationException) throw it }.getOrNull() } }.awaitAll()
        toRead.zip(pages).forEach { (g, page) ->
            if (page == null) return@forEach
            memory[g.id] = (memory[g.id] ?: GameMemory(seen = day)).copy(portuguese = page.game.portuguese, readAt = day)
            details[g.id] = combine(details[g.id], page.details)
        }
        val since = toRead.zip(pages).mapNotNull { (g, page) -> page?.game?.passSince?.let { g.id to it } }.toMap()
        pages.count { it == null }.takeIf { it > 0 }?.let { warn("$it páginas de jogos não responderam; ficam para a próxima execução.") }

        // A wiki só é procurada quando a loja não confirma o áudio.
        val unsure = games.filter { g -> memory[g.id].let { it?.readAt != null && it.portuguese != Portuguese.AUDIO && (it.wikiAt == null || it.wikiAt <= again) } }
        try {
            for (batch in unsure.chunked(25)) {
                val texts = wiki.fetch(batch.flatMap(::wikiNames).distinct())
                batch.forEach { g ->
                    val year = g.released?.take(4)?.toInt()
                    val page = wikiNames(g).firstNotNullOfOrNull { n -> texts[n]?.takeIf { DubWikiRules.confirmsGame(it, year, GameRules.isEdition(g.title)) }?.name }
                    memory[g.id] = memory.getValue(g.id).copy(wikiPage = page, wikiAt = day)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            warn("Dublagem Wiki: ${e.message}")
        }

        val ready = games.map { g ->
            val m = remember(memory[g.id], g, day)
            memory[g.id] = m
            g.copy(portuguese = m.portuguese, wikiPage = m.wikiPage, lowest = m.lowest, lowestAt = m.lowestAt,
                passSince = if (g.passes.isEmpty()) null else since[g.id] ?: g.passSince)
        }
        val oldest = today.minusDays(400).toString()
        log("Idioma: ${pages.count { it != null }} páginas lidas, ${ready.count { memory[it.id]?.readAt == null }} na fila, ${ready.count { it.dubbed }} dublados, ${ready.count { it.languageUnknown }} sem informação. ${store.requests} consultas.")
        Result(file.copy(loadedAt = System.currentTimeMillis(), games = ready), memory.filterValues { it.seen >= oldest }.toSortedMap(), details.filterKeys { id -> ready.any { it.id == id } })
    }

    /** O que a pessoa vê primeiro é lido primeiro. */
    private fun priority(g: Game, today: LocalDate): Int = when {
        g.passSoon || g.leaving || GameRules.joinedPassSince(listOf(g), GameRules.DAYS, today).isNotEmpty() -> 0
        g.votes >= 5_000 -> 1
        g.upcoming || GameRules.releasedSince(listOf(g), GameRules.DAYS, today).isNotEmpty() -> 2
        g.votes >= 500 -> 3
        g.passes.isNotEmpty() -> 4
        else -> 5
    }

    internal companion object {
        const val POPULAR = "MostPopular desc"
        const val SUBSCRIPTION = "IncludedInSubscription"
        const val ESSENTIAL = "CFQ7TTC0K5DJ"
        const val MAX_PAGES = 2_000

        fun wikiNames(g: Game): List<String> = GameRules.baseName(g.title)
            .takeIf { n -> n.isNotBlank() && n.none { it in "|#<>[]{}_" } }
            ?.let { listOf(it, "$it (jogo)") }.orEmpty()

        /** A nota de quem tem mais avaliações. Só o catálogo soma todas, mas ele separa os pacotes e às vezes vem vazio. */
        fun bestRated(sources: List<Game>): Game? = sources.maxByOrNull { it.votes }

        /** O catálogo atualiza preço e nota, e não sabe o resto tão bem quanto a loja. */
        fun merge(prev: Game, new: Game): Game = prev.copy(
            price = new.price, fullPrice = new.fullPrice, until = new.until, memberPrice = new.memberPrice,
            rating = new.rating ?: prev.rating, votes = maxOf(new.votes, prev.votes), released = new.released ?: prev.released,
            passes = new.passes,
        )

        /** As listas da loja vêm sem imagens nem recursos: o que a página já trouxe continua valendo. */
        fun combine(prev: GameDetails?, new: GameDetails): GameDetails = if (prev == null) new else GameDetails(
            description = new.description ?: prev.description,
            publisher = new.publisher ?: prev.publisher,
            screenshots = new.screenshots.ifEmpty { prev.screenshots },
            features = if (new.read) new.features else prev.features,
            size = new.size ?: prev.size,
            read = prev.read || new.read,
        )

        /** O menor preço que o app já viu, com o primeiro dia dele. */
        fun remember(old: GameMemory?, g: Game, day: String): GameMemory {
            val m = (old ?: GameMemory(seen = day)).copy(seen = day)
            val price = g.price?.takeIf { it > 0 && !g.upcoming } ?: return m
            return if (m.lowest == null || price < m.lowest) m.copy(lowest = price, lowestAt = day) else m
        }
    }
}
