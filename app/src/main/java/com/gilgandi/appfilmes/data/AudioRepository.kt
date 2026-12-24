package com.gilgandi.appfilmes.data

import android.content.Context
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Áudio da Netflix, que o JustWatch não informa: vem da Streaming Availability, com a chave que a pessoa colocou em
 * Configurações. A chave e as respostas ficam nos dados do app, que as atualizações preservam.
 */
class AudioRepository(context: Context) {
    private val file = File(context.filesDir, "audio-netflix.json")
    private val prefs = Prefs(context)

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

    /** Quantos títulos já têm o áudio guardado e quantos o serviço respondeu sem ele. */
    val known: Pair<Int, Int> get() = entries().values.partition { !it.isEmpty }.let { (a, b) -> a.size to b.size }

    /** Quantos ficaram sem áudio, por motivo. */
    val missing: Map<Missing, Int> get() = entries().values.mapNotNull { it.missing }.groupingBy { it }.eachCount()

    fun apply(t: Title): Title = AudioRules.apply(t, entries()[t.detailsId])
    fun apply(u: Upcoming): Upcoming = AudioRules.apply(u, entries()[u.title.detailsId])

    /**
     * Consulta o que ainda não se sabe. [onProgress] é chamado a cada punhado de respostas. Devolve o erro que a fez
     * parar, se houve: o que faltou fica para a próxima vez. [asked] = a pessoa abriu o título: pode usar a reserva.
     * [news] = [titles] é a lista completa: procura também nas novidades da Netflix.
     */
    suspend fun update(titles: List<Title>, upcoming: List<Upcoming> = emptyList(), asked: Boolean = false, news: Boolean = false, onProgress: () -> Unit = {}): ApiException? {
        val key = key
        if (key.isEmpty()) return null
        val api = api(key)
        fun pending(now: Long) = titles.filter { AudioRules.needs(it, entries()[it.detailsId], now, asked) } +
            upcoming.filter { AudioRules.needs(it, entries()[it.title.detailsId], now) }.map { it.title }
        var asks = 0
        var failure: UnstableException? = null
        var failures = 0
        try {
            for (t in pending(System.currentTimeMillis()).distinctBy { it.detailsId }) {
                // Uma consulta por vez, mas um título aberto não espera a lista inteira.
                try {
                    lock.withLock {
                        val before = entries()[t.detailsId]
                        if (before != null && System.currentTimeMillis() - before.at < FRESH_MS) return@withLock // outra tela acabou de pedir
                        if (!allowed(asked)) throw QuotaException()
                        val answer = api.audio(t, search = before?.searched != true)
                        // Uma busca que não achou não apaga o que já se sabia.
                        store(t.detailsId, if (answer.isEmpty && before != null && !before.isEmpty) before.copy(at = answer.at) else answer)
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
            if (news) updateFromNews(api, titles)
        } catch (e: ApiException) {
            return e
        }
        return failure
    }

    /** O que continua sem resposta pode estar na lista de novidades da Netflix, com outro código. */
    private suspend fun updateFromNews(api: StreamingApi, titles: List<Title>) = lock.withLock {
        val now = System.currentTimeMillis()
        val missing = titles.filter { AudioRules.inNews(it, entries()[it.detailsId]) }.distinctBy { it.detailsId }
        val last = prefs.get(NEWS_AT, "").toLongOrNull()
        if (missing.isEmpty() || now - (last ?: 0) < AudioRules.NEWS_EVERY || !allowed(false)) return@withLock
        // Só o último mês pode ser pedido: mais que isso é a lista inteira.
        val since = last?.minus(AudioRules.NEWS_OVERLAP)?.takeIf { now - it < 30 * DAY }
        api.fromNews(missing, since, canAsk = { allowed(false) }) { t, entry -> store(t.detailsId, entry) }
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

    private fun store(id: String, entry: AudioEntry) = synchronized(LOCK) {
        val all = entries() + (id to entry)
        memory = all
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(type, all))
            tmp.renameTo(file)
        }
        Unit
    }

    private companion object {
        const val KEY = "streaming_chave"
        const val QUOTA = "streaming_uso"
        const val NEWS_AT = "streaming_novidades"
        const val MAX_FAILURES = 3 // seguidas
        const val BATCH = 10
        const val PAUSE_MS = 250L
        const val FRESH_MS = 60_000L
        const val DAY = 24 * 60 * 60 * 1000L
        val json = Json { ignoreUnknownKeys = true }
        val type = MapSerializer(String.serializer(), AudioEntry.serializer())
        val LOCK = Any()
        val lock = Mutex()

        /** O app, o widget e a notificação usam as mesmas respostas. */
        @Volatile var memory: Map<String, AudioEntry>? = null
    }
}
