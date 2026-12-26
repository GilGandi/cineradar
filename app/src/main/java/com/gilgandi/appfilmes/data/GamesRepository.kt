package com.gilgandi.appfilmes.data

import android.content.Context
import com.gilgandi.appfilmes.games.Game
import com.gilgandi.appfilmes.games.GameDetails
import com.gilgandi.appfilmes.games.GameRules
import com.gilgandi.appfilmes.games.GamesFile
import com.gilgandi.appfilmes.games.StoreGame
import com.gilgandi.appfilmes.games.XboxStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.time.LocalDate
import java.util.concurrent.TimeUnit

@Serializable
data class SavedGame(val game: Game, val savedAt: Long, val played: Boolean = false, val checkedAt: String? = null)

/**
 * Jogos de Xbox: só vêm do ramo "dados-jogos" do repositório, atualizado pelo GitHub Actions (jogos.yml).
 * A loja só é consultada na hora para a busca por nome, para os parecidos do jogo aberto, para abrir um jogo que não está na
 * lista ou que o coletor ainda não leu, e para o preço dos salvos que saíram da lista, uma vez por dia, todos juntos.
 */
class GamesRepository(private val context: Context) {
    private val dir = File(context.filesDir, "jogos").apply { mkdirs() }
    private val list = File(dir, "jogos.json")

    fun readCache(): GamesFile? = runCatching { list.takeIf { it.exists() }?.let { decode(it.readText()) } }.getOrNull()

    private fun decode(text: String): GamesFile? = json.decodeFromString(GamesFile.serializer(), text).takeIf { it.version == GamesFile.VERSION }

    suspend fun load(force: Boolean): GamesFile = withContext(Dispatchers.IO) {
        lock.withLock {
            val cached = readCache()
            if (!force && cached != null && System.currentTimeMillis() - list.lastModified() < RECHECK_MS) return@withLock cached
            val text = download("jogos.json")
            ensureActive()
            val file = runCatching { decode(text) }.getOrNull()
                ?: throw ApiException(PREPARING)
            write(list, text)
            if (file.loadedAt != cached?.loadedAt) File(dir, "detalhes").deleteRecursively()
            refreshSaved(file.games)
            val byId = file.games.associateBy { it.id }
            val prefs = Prefs(context)
            // A data de um lançamento muda, ou só aparece depois do lembrete.
            prefs.gameReminders.let { old ->
                val new = old.mapValues { (id, g) -> byId[id] ?: g }
                if (new != old) prefs.gameReminders = new
            }
            file
        }
    }

    /** O que só a tela do jogo mostra. Vem num arquivo com cerca de 60 jogos, guardado até a próxima lista. */
    suspend fun details(id: String): GameDetails? = withContext(Dispatchers.IO) {
        val name = "detalhes/${GameRules.shard(id)}.json"
        val file = File(dir, name)
        val text = if (file.exists()) file.readText() else download(name).also { write(file, it) }
        json.decodeFromString(detailsType, text)[id]
    }

    /** Busca por nome na loja inteira. */
    suspend fun search(text: String): List<Game> = store.search(text).map { it.game }

    /** A página do jogo na loja: idioma, recursos, planos de agora e parecidos. */
    suspend fun page(id: String): StoreGame = store.page(id)

    // ---------------- Salvos ----------------

    private val savedFile = File(context.filesDir, "salvos-jogos.json")

    fun saved(): List<SavedGame> = synchronized(SAVED) {
        runCatching { if (savedFile.exists()) json.decodeFromString(savedType, savedFile.readText()) else emptyList() }.getOrDefault(emptyList())
    }

    fun updateSaved(change: (List<SavedGame>) -> List<SavedGame>): List<SavedGame> = synchronized(SAVED) {
        val old = saved()
        change(old).also { if (it != old) write(savedFile, json.encodeToString(savedType, it)) }
    }

    private suspend fun refreshSaved(games: List<Game>) {
        val byId = games.associateBy { it.id }
        val today = LocalDate.now().toString()
        val missing = updateSaved { all -> all.map { s -> byId[s.game.id]?.let { s.copy(game = it, checkedAt = today) } ?: s } }
            .filter { it.game.id !in byId && it.checkedAt != today }.map { it.game.id }
        if (missing.isEmpty()) return
        val fresh = runCatching { store.catalog(missing) }.getOrNull()?.associateBy { it.game.id } ?: return
        updateSaved { all ->
            all.map { s ->
                if (s.game.id !in missing) return@map s
                val new = fresh[s.game.id]?.game
                // Saiu da lista: não está mais no Game Pass nem para sair dele.
                val base = s.game.copy(passes = emptyList(), passSince = null, passSoon = false, leaving = false, leavesOn = null)
                s.copy(
                    checkedAt = today,
                    game = if (new == null) base else base.copy(price = new.price, fullPrice = new.fullPrice, until = new.until, memberPrice = null, rating = new.rating ?: base.rating, votes = maxOf(new.votes, base.votes)),
                )
            }
        }
    }

    private fun write(file: File, text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        tmp.renameTo(file)
    }

    private fun download(name: String): String = try {
        client.newCall(Request.Builder().url(BASE + name).build()).execute().use { resp ->
            if (resp.code == 404) throw ApiException(PREPARING)
            if (!resp.isSuccessful) throw ApiException("O GitHub respondeu HTTP ${resp.code}. Tente de novo mais tarde.")
            resp.body?.string().orEmpty()
        }
    } catch (e: java.io.IOException) {
        throw ApiException("Sem conexão com o GitHub. Verifique a internet.")
    }

    private companion object {
        const val BASE = "https://raw.githubusercontent.com/GilGandi/cineradar/dados-jogos/"
        const val PREPARING = "A lista de jogos ainda está sendo preparada. Tente em alguns minutos."
        const val RECHECK_MS = 60 * 60 * 1000L
        val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        val store = XboxStore()
        val json = Json { ignoreUnknownKeys = true }
        val savedType = ListSerializer(SavedGame.serializer())
        val detailsType = MapSerializer(String.serializer(), GameDetails.serializer())
        val lock = Mutex()
        val SAVED = Any()
    }
}
