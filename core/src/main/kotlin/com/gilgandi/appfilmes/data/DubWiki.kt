package com.gilgandi.appfilmes.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * O que a Dublagem Wiki sabe dos títulos da Netflix (dublagens.json).
 * [pages] = id do filme ou da série -> página que confirma a dublagem; [checked] = último dia em que cada id foi procurado.
 */
@Serializable
data class DubsFile(
    val pages: Map<String, String> = emptyMap(),
    val checked: Map<String, String> = emptyMap(),
    val chartsAt: String? = null, // último dia em que os populares foram conferidos
)

/**
 * Dublagem Wiki (dublagem.fandom.com, CC BY-SA), escrita por fãs. Só o coletor consulta.
 * Página com dublagem confirma que o título é dublado; não achar nada não quer dizer que ele não seja.
 */
class DubWiki(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
) {
    /** Procura quem ainda não foi procurado hoje. Se a wiki falhar no meio, o que faltou fica para a próxima execução. */
    suspend fun update(old: DubsFile, titles: List<Title>, today: LocalDate, onFailure: (Exception) -> Unit): DubsFile {
        val day = today.toString()
        val pages = old.pages.toMutableMap()
        val checked = old.checked.toMutableMap()
        val pending = titles.filter { it.onNetflix && !it.national && checked[it.detailsId] != day }.groupBy { it.detailsId }
        try {
            for (batch in pending.entries.chunked(BATCH)) {
                val texts = fetch(batch.flatMap { (_, same) -> same.flatMap(DubWikiRules::pageNames) }.distinct())
                for ((id, same) in batch) {
                    val page = same.firstNotNullOfOrNull { t ->
                        DubWikiRules.pageNames(t).firstNotNullOfOrNull { n -> texts[n]?.takeIf { DubWikiRules.confirms(it, t) }?.name }
                    }
                    if (page != null) pages[id] = page else pages.remove(id)
                    checked[id] = day
                }
                delay(PAUSE_MS)
            }
        } catch (e: ApiException) {
            onFailure(e)
        }
        val oldest = today.minusDays(KEEP_DAYS).toString()
        val kept = checked.filterValues { it >= oldest }
        return old.copy(pages = pages.filterKeys { it in kept }.toSortedMap(), checked = kept.toSortedMap())
    }

    /** Páginas que existem, pelo nome pedido (a wiki pode redirecionar para outro). */
    suspend fun fetch(names: List<String>): Map<String, WikiPage> {
        val out = mutableMapOf<String, WikiPage>()
        for (part in names.chunked(MAX_TITLES)) out += DubWikiRules.parse(request(part), part)
        return out
    }

    private suspend fun request(names: List<String>): JsonObject = withContext(Dispatchers.IO) {
        val form = FormBody.Builder().add("action", "query").add("format", "json").add("formatversion", "2")
            .add("redirects", "1").add("prop", "revisions").add("rvprop", "content").add("rvslots", "main")
            .add("titles", names.joinToString("|")).build()
        val req = Request.Builder().url(API).post(form).header("User-Agent", "CineRadar").build()
        val text = try {
            client.newCall(req).execute().use { if (it.isSuccessful) it.body?.string().orEmpty() else throw ApiException("a Dublagem Wiki respondeu HTTP ${it.code}") }
        } catch (e: java.io.IOException) {
            throw ApiException("sem conexão com a Dublagem Wiki")
        }
        runCatching { Json.parseToJsonElement(text).obj() }.getOrNull()?.takeIf { it.o("query") != null }
            ?: throw ApiException("resposta inesperada da Dublagem Wiki")
    }

    private companion object {
        const val API = "https://dublagem.fandom.com/api.php"
        const val MAX_TITLES = 50 // limite da API por pedido
        const val BATCH = 12 // títulos por vez: cada um tem alguns nomes possíveis
        const val PAUSE_MS = 500L
        const val KEEP_DAYS = 60L
    }
}

data class WikiPage(val name: String, val text: String)

/** Como achar e conferir a página de um título, sem rede. */
object DubWikiRules {
    fun pageUrl(page: String): String =
        "https://dublagem.fandom.com/wiki/" + java.net.URLEncoder.encode(page.replace(' ', '_'), "UTF-8")

    /** Nomes que a página pode ter. */
    fun pageNames(t: Title): List<String> = listOfNotNull(t.title, t.originalTitle)
        .filter { n -> n.isNotBlank() && n.none { it in "|#<>[]{}_" } }
        .flatMap { n -> listOfNotNull(n, if (t.kind == Kind.MOVIE) "$n (filme)" else "$n (série)", t.year?.let { "$n ($it)" }) }
        .distinct()

    internal fun parse(root: JsonObject, asked: List<String>): Map<String, WikiPage> {
        val query = root.o("query")
        fun renames(key: String) = query.a(key).mapNotNull { it.obj() }.associate { (it.s("from") ?: "") to (it.s("to") ?: "") }
        val normalized = renames("normalized")
        val redirects = renames("redirects")
        val texts = query.a("pages").mapNotNull { it.obj() }.mapNotNull { p ->
            val name = p.s("title") ?: return@mapNotNull null
            val text = p.a("revisions").firstOrNull().obj().o("slots").o("main").s("content") ?: return@mapNotNull null
            name to WikiPage(name, text)
        }.toMap()
        return asked.mapNotNull { n ->
            val name = normalized[n] ?: n
            texts[redirects[name] ?: name]?.let { n to it }
        }.toMap()
    }

    /** A página é deste título (e não de outro com o mesmo nome) e registra uma dublagem brasileira? */
    fun confirms(page: WikiPage, t: Title): Boolean {
        val text = page.text
        if (!hasDub(text)) return false
        val categories = CATEGORY.findAll(text).map { it.groupValues[1].trim() }.toList()
        val isMovie = categories.any { it.startsWith("Filmes", true) && !it.startsWith("Filmes e séries", true) }
        if (isMovie != (t.kind == Kind.MOVIE)) return false
        val years = YEAR.findAll(field(text, "ano").orEmpty()).map { it.value.toInt() }.toList()
        val original = plain(t.originalTitle)
        val sameOriginal = original.isNotEmpty() && (original in plain(field(text, "título_original")) || original == plain(page.name))
        if (years.isEmpty()) return sameOriginal
        val year = t.year ?: return false
        // O ano de uma temporada é o dela, e o da página é o da estreia da série.
        val sameYear = if ((t.season ?: 1) > 1) years.min() <= year + 1 else years.any { it in year - 1..year + 1 }
        val origin = field(text, "país_de_origem").orEmpty() + field(text, "idioma_original").orEmpty()
        return sameYear && (sameOriginal || t.productionCountries.any { c -> COUNTRIES[c]?.any { it in origin } == true })
    }

    /**
     * O mesmo para um jogo. O ano precisa bater, porque refilmagens de jogos repetem o nome ("Resident Evil 4") e nem
     * toda versão tem a dublagem da outra. Uma edição ([edition]) pode sair anos depois do jogo, com a mesma dublagem.
     */
    fun confirmsGame(page: WikiPage, year: Int?, edition: Boolean = false): Boolean {
        val text = page.text
        val isGame = CATEGORY.findAll(text).any { it.groupValues[1].trim().startsWith("Jogos", true) } || text.contains("jogo eletrônico", true)
        val years = YEAR.findAll(field(text, "ano").orEmpty()).map { it.value.toInt() }
        return isGame && year != null && hasDub(text) && years.any { it in year - 1..year + 1 || (edition && it < year) }
    }

    private fun hasDub(text: String): Boolean = field(text, "estúdio_de_dublagem")?.any { it.isLetter() } == true || VOICES.containsMatchIn(text)

    /** Valor de um campo do quadro da página; há páginas com "campo_1", "campo_2". */
    private fun field(text: String, name: String): String? =
        Regex("\\|\\s*" + name.replace("_", "[ _]") + "(?:_?\\d+)?\\s*=([^\\n]*)").findAll(text)
            .map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { null }

    private fun plain(s: String?): String = s.orEmpty().lowercase().filter { it.isLetterOrDigit() }

    private val CATEGORY = Regex("\\[\\[Categoria:([^\\]|]+)")
    private val YEAR = Regex("\\b(?:19|20)\\d\\d\\b")

    /** Coluna "Dubladores" da tabela do elenco. */
    private val VOICES = Regex("^!.*Dublador", RegexOption.MULTILINE)

    private val COUNTRIES = mapOf(
        "US" to listOf("Estados Unidos", "EUA"), "GB" to listOf("Reino Unido", "Inglaterra"), "CA" to listOf("Canadá"),
        "JP" to listOf("Japão", "Japonês"), "KR" to listOf("Coreia do Sul", "Coreano"), "CN" to listOf("China", "Mandarim"),
        "ES" to listOf("Espanha"), "MX" to listOf("México"), "AR" to listOf("Argentina"), "CO" to listOf("Colômbia"),
        "FR" to listOf("França", "Francês"), "IT" to listOf("Itália", "Italiano"), "DE" to listOf("Alemanha", "Alemão"),
        "PL" to listOf("Polônia", "Polonês"), "SE" to listOf("Suécia", "Sueco"), "NO" to listOf("Noruega", "Norueguês"),
        "DK" to listOf("Dinamarca", "Dinamarquês"), "NL" to listOf("Holanda", "Países Baixos", "Holandês"),
        "TR" to listOf("Turquia", "Turco"), "IN" to listOf("Índia", "Hindi"), "TH" to listOf("Tailândia", "Tailandês"),
        "AU" to listOf("Austrália"), "ZA" to listOf("África do Sul"), "GR" to listOf("Grécia", "Grego"),
    )
}
