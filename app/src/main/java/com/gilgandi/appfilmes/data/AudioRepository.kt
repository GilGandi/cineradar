package com.gilgandi.appfilmes.data

import android.content.Context
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate

/**
 * Áudio da Netflix, que o JustWatch não informa: vem da Dublagem Wiki, pelo coletor, da
 * página da Netflix, nos lançamentos do dia e dos últimos dias, e da Streaming Availability, com a
 * chave que a pessoa colocou em Configurações. A chave e as respostas ficam nos dados do app, que as atualizações preservam.
 */
class AudioRepository(context: Context) {
    private val file = File(context.filesDir, "audio-netflix.json")
    private val wikiFile = File(context.filesDir, ReleasesRepository.DUBS)
    private val prefs = Prefs(context)
    private val page = NetflixPage(context)

    /** Chave da Streaming Availability. Vazia = o app não consulta. */
    val key: String get() = prefs.get(KEY, "")

    /** O último uso que o serviço informou. */
    val quota: Quota? get() = runCatching { json.decodeFromString(Quota.serializer(), prefs.get(QUOTA, "")) }.getOrNull()
        ?.takeIf { (it.limit ?: AudioRules.PLAN_MIN) >= AudioRules.PLAN_MIN } // a 1.8.0 podia guardar um limite de velocidade

    private fun api(key: String) = StreamingApi(key, onQuota = { prefs.put(QUOTA, json.encodeToString(Quota.serializer(), it)) })

    /** Confere a chave no serviço e só então a guarda. Vazia = apaga. */
    suspend fun saveKey(new: String) {
        val clean = new.trim()
        if (clean.any { it !in '!'..'~' }) throw InvalidKeyException() // espaço ou acento no meio: não é uma chave
        if (clean == key && clean.isNotEmpty()) return api(clean).check()
        val before = prefs.get(QUOTA, "")
        prefs.put(QUOTA, "") // o uso é de cada conta
        try {
            if (clean.isNotEmpty()) api(clean).check()
        } catch (e: QuotaException) {
            // A chave vale, só não tem mais requisições agora.
        } catch (e: Exception) {
            prefs.put(QUOTA, before)
            throw e
        }
        prefs.put(KEY, clean)
    }

    /** Quantos de [titles] têm o áudio da Netflix e por que os outros não têm. Nulo = ainda não consultados. */
    fun summary(titles: List<Title>): Pair<Int, Map<Missing?, Int>> {
        val netflix = titles.filter { it.onNetflix && !it.national }.distinctBy { it.detailsId }.map(::apply)
        val (known, rest) = netflix.partition { t -> t.offers.any { it.isNetflix && it.audio.isNotEmpty() } }
        return known.size to rest.groupingBy { entry(it)?.missing }.eachCount()
    }

    /** Quantos títulos da Netflix a Dublagem Wiki confirma como dublados, entre os publicados pelo coletor. */
    val wikiCount: Int get() = wiki().size

    private fun listed(t: Title): AudioEntry? = AudioRules.netflixId(t)?.let { entries()[LISTED + it] }

    private fun site(t: Title): AudioEntry? = AudioRules.netflixId(t)?.let { entries()[SITE + it] }

    /** O que se sabe de [t]: a página dele na Netflix, a resposta dele no serviço ou, se for mais nova, a da lista de novidades. */
    private fun entry(t: Title): AudioEntry? {
        val own = entries()[t.detailsId]
        site(t)?.takeIf { !it.isEmpty && (own == null || own.isEmpty || it.at > own.at) }?.let { return it }
        val listed = listed(t)?.takeIf { AudioRules.covers(it, t) } ?: return own
        return if (own == null || own.isEmpty || listed.at > own.at) listed else own
    }

    fun apply(t: Title): Title = AudioRules.applyWiki(AudioRules.apply(AudioRules.named(t, site(t)), entry(t)), wiki()[t.detailsId])
    fun apply(u: Upcoming): Upcoming = AudioRules.apply(u, entries()[u.title.detailsId])

    /** Páginas da Netflix lidas nos últimos dias: com a lista de áudio e sem ela. */
    val siteCount: Pair<Int, Int> get() = entries().filterKeys { it.startsWith(SITE) }.values.partition { !it.isEmpty }.let { (a, b) -> a.size to b.size }

    /** O que mostrava a última página em que não se achou o áudio. */
    val siteSeen: String get() = prefs.get(SEEN, "")

    /** Depois que a Netflix recusa uma leitura, o app só volta no dia seguinte. */
    private var refusedOn: String
        get() = prefs.get(REFUSED, "")
        set(day) = prefs.put(REFUSED, day)

    /**
     * Lê na página da Netflix o áudio dos lançamentos do dia que ninguém mais informou ou, se [asked], do título que a
     * pessoa abriu. Uma página por vez, com pausa. Não precisa de chave nem gasta requisição.
     */
    suspend fun readSite(titles: List<Title>, asked: Boolean = false, onProgress: () -> Unit = {}): ApiException? {
        val today = LocalDate.now().toString()
        return readPages(today, onProgress) {
            titles.map(::apply).filter { NetflixPageRules.needs(it, site(it), today, System.currentTimeMillis(), asked) }
                .mapNotNull(AudioRules::netflixId).distinct().take(MAX_PAGES)
        }
    }

    /** O mesmo com os lançamentos dos últimos dias, dos mais novos aos mais antigos, até [MAX_RECENT] páginas por dia. */
    suspend fun readRecent(titles: List<Title>, onProgress: () -> Unit = {}): ApiException? {
        val today = LocalDate.now().toString()
        return readPages(today, onProgress, skips = 1, onRead = { recentRead = today to readOn(today) + 1 }) {
            titles.sortedByDescending { it.newsAt ?: "" }.map(::apply).filter { NetflixPageRules.needsRecent(it, site(it), today) }
                .mapNotNull(AudioRules::netflixId).distinct().take((MAX_RECENT - readOn(today)).coerceAtLeast(0))
        }
    }

    /** Dia e quantas páginas de lançamentos anteriores foram pedidas nele. */
    private var recentRead: Pair<String, Int>
        get() = prefs.get(RECENT, "").split('|').let { it[0] to (it.getOrNull(1)?.toIntOrNull() ?: 0) }
        set(v) = prefs.put(RECENT, "${v.first}|${v.second}")

    private fun readOn(day: String): Int = recentRead.let { (last, n) -> if (last == day) n else 0 }

    /**
     * Lê as páginas de [pending], conferido de novo a cada uma. [onRead] é chamado antes de cada pedido à Netflix.
     * [skips] = quantas páginas que não abriram podem ser puladas antes de desistir.
     */
    private suspend fun readPages(
        today: String, onProgress: () -> Unit, skips: Int = 0, onRead: () -> Unit = {}, pending: () -> List<String>,
    ): ApiException? {
        val failed = mutableSetOf<String>()
        fun next() = if (refusedOn == today) null else pending().firstOrNull { it !in failed }
        repeat(MAX_PAGES) { i ->
            if (next() == null) return null
            if (i > 0) delay(SITE_PAUSE_MS)
            // Uma página por vez, mas um título aberto não espera a lista inteira.
            siteLock.withLock {
                val id = next() ?: return null // outra tela pode ter acabado de ler
                onRead()
                try {
                    val languages = page.read(id)
                    if (languages == null) prefs.put(SEEN, "$id: ${page.seen}")
                    store(mapOf(SITE + id to AudioEntry(System.currentTimeMillis(), languages ?: Languages(), title = page.name)))
                } catch (e: NetflixRefusedException) {
                    refusedOn = today
                    return e
                } catch (e: ApiException) {
                    failed += id
                    if (failed.size > skips) return e
                }
            }
            onProgress()
        }
        return null
    }

    /**
     * Consulta no serviço o que ainda não se sabe. Primeiro a lista de novidades, em que cada requisição traz 25 títulos; depois, um
     * por um, só os que faltarem. [onProgress] é chamado a cada punhado de respostas. Devolve o erro que a fez parar, se
     * houve: o que faltou fica para a próxima vez. [asked] = a pessoa abriu o título: pode usar a reserva.
     */
    suspend fun update(titles: List<Title>, upcoming: List<Upcoming> = emptyList(), asked: Boolean = false, onProgress: () -> Unit = {}): ApiException? {
        val key = key
        if (key.isEmpty()) return null
        val api = api(key)
        fun pending(now: Long) = titles.map(::apply).filter { AudioRules.needs(it, entry(it), now, asked) }
        var asks = 0
        var failure: UnstableException? = null
        var failures = 0
        try {
            if (!asked && titles.any { AudioRules.wants(apply(it), entry(it)) }) {
                try {
                    updateNews(api)
                } catch (e: UnstableException) {
                    failure = e
                }
                onProgress()
            }
            val now = System.currentTimeMillis()
            val soon = upcoming.filter { AudioRules.needs(it, entries()[it.title.detailsId]) }.map { it.title }
            for (t in (pending(now) + soon).distinctBy { it.detailsId }) {
                // Uma consulta por vez, mas um título aberto não espera a lista inteira.
                try {
                    lock.withLock {
                        val before = entries()[t.detailsId]
                        if (before != null && System.currentTimeMillis() - before.at < FRESH_MS) return@withLock // outra tela acabou de pedir
                        if (!allowed(asked)) throw QuotaException()
                        val answer = api.audio(t, before, listed(t)?.showId)
                        // Uma busca que não achou não apaga o que já se sabia.
                        store(mapOf(t.detailsId to if (answer.isEmpty && before != null && !before.isEmpty) before.copy(at = answer.at) else answer))
                        asks++
                        failures = 0
                    }
                } catch (e: UnstableException) {
                    // Uma falha não para a lista inteira: este título fica para a próxima vez.
                    failure = e
                    if (++failures == MAX_FAILURES) return e
                }
                if (asks % BATCH == 0) onProgress()
                delay(PAUSE_MS)
            }
        } catch (e: ApiException) {
            return e
        }
        return failure
    }

    /** Lê a lista de novidades da Netflix, uma vez por dia. Ela serve também para o que o JustWatch só mostrar depois. */
    private suspend fun updateNews(api: StreamingApi) = lock.withLock {
        val now = System.currentTimeMillis()
        val last = prefs.get(NEWS_AT, "").toLongOrNull()
        if (now - (last ?: 0) < AudioRules.NEWS_EVERY || !allowed(false)) return@withLock
        // Só o último mês pode ser pedido: mais que isso é a lista inteira.
        val since = last?.minus(AudioRules.NEWS_OVERLAP)?.takeIf { now - it < 30 * DAY }
        api.news(since, canAsk = { allowed(false) }) { page -> store(page.mapKeys { LISTED + it.key }) }
        prefs.put(NEWS_AT, now.toString())
    }

    /** Pelo último uso informado, ainda dá para consultar? Depois da renovação (ou de um dia, se ela é desconhecida), tenta de novo. */
    private fun allowed(asked: Boolean): Boolean {
        val q = quota ?: return true
        return q.remaining > (if (asked) 0 else AudioRules.RESERVE) || System.currentTimeMillis() > (q.resetAt ?: (q.seenAt + DAY))
    }

    private fun entries(): Map<String, AudioEntry> = memory ?: synchronized(LOCK) {
        memory ?: runCatching { json.decodeFromString(type, file.readText()) }.getOrDefault(emptyMap()).also { memory = it }
    }

    private fun store(new: Map<String, AudioEntry>) = synchronized(LOCK) {
        val old = System.currentTimeMillis() - KEEP_LISTED
        val all = entries().filterNot { (id, e) -> (id.startsWith(LISTED) || id.startsWith(SITE)) && e.at < old } + new
        memory = all
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(type, all))
            tmp.renameTo(file)
        }
        Unit
    }

    /** Id do filme ou da série -> página da Dublagem Wiki, do arquivo que o coletor publica. */
    private fun wiki(): Map<String, String> {
        val at = wikiFile.lastModified()
        wikiMemory?.takeIf { it.first == at }?.let { return it.second }
        val pages = runCatching { json.decodeFromString(DubsFile.serializer(), wikiFile.readText()).pages }.getOrDefault(emptyMap())
        wikiMemory = at to pages
        return pages
    }

    private companion object {
        const val KEY = "streaming_chave"
        const val QUOTA = "streaming_uso"
        const val NEWS_AT = "streaming_novidades"
        const val LISTED = "netflix:" // chave do que veio da lista de novidades, pelo número da página na Netflix
        const val SITE = "pagina2:" // chave do que foi lido na página da Netflix, pelo número dela
        const val SEEN = "netflix_pagina"
        const val REFUSED = "netflix_recusou"
        const val MAX_PAGES = 25 // por vez
        const val RECENT = "netflix_recentes"
        const val MAX_RECENT = 10 // por dia, fora os lançamentos do dia
        const val SITE_PAUSE_MS = 3_000L
        const val MAX_FAILURES = 3 // seguidas
        const val BATCH = 10
        const val PAUSE_MS = 250L
        const val FRESH_MS = 60_000L
        const val DAY = 24 * 60 * 60 * 1000L
        const val KEEP_LISTED = 45 * DAY
        val json = Json { ignoreUnknownKeys = true }
        val type = MapSerializer(String.serializer(), AudioEntry.serializer())
        val LOCK = Any()
        val siteLock = Mutex()
        val lock = Mutex()

        /** O app, o widget e a notificação usam as mesmas respostas. */
        @Volatile var memory: Map<String, AudioEntry>? = null
        @Volatile var wikiMemory: Pair<Long, Map<String, String>>? = null
    }
}
