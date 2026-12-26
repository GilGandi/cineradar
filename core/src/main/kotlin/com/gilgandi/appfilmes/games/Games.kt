package com.gilgandi.appfilmes.games

import kotlinx.serialization.Serializable
import java.time.LocalDate

/** Planos do Game Pass, do menor ao maior. Quem está num plano menor também está no maior. */
enum class Pass(val label: String, val productIds: Set<String>) {
    ESSENTIAL("Essential", setOf("CFQ7TTC0K5DJ")),
    PREMIUM("Premium", setOf("CFQ7TTC0P85B")),
    ULTIMATE("Ultimate", setOf("CFQ7TTC0KHS0", "CFQ7TTC0K6L8")), // o segundo é o antigo "Console"
    ;

    companion object {
        fun of(productIds: Collection<String>): List<Pass> = entries.filter { p -> productIds.any { it in p.productIds } }
    }
}

/** Português do Brasil num jogo, do mais completo ao que não tem nada. */
enum class Portuguese { AUDIO, SUBTITLES, MENUS, NONE }

/** Um jogo de Xbox na loja do Brasil. Preços em reais; datas em yyyy-MM-dd. */
@Serializable
data class Game(
    val id: String, // código do produto na loja, ex.: "9NKX70BBCDRN"
    val title: String,
    val poster: String? = null,
    val released: String? = null, // lançamento; nulo = a loja não tem uma data de verdade
    val upcoming: Boolean = false, // ainda não saiu
    val genres: List<String> = emptyList(),
    val developer: String? = null,
    val overview: String? = null,
    val rating: Double? = null, // nota dos jogadores, 0 a 5
    val votes: Int = 0,
    val age: String? = null, // classificação indicativa: L, 10, 12, 14, 16, 18
    val xboxOne: Boolean = false, // todos rodam no Series X|S; estes, também no One
    val price: Double? = null, // à venda para qualquer pessoa
    val fullPrice: Double? = null, // sem o desconto
    val until: String? = null, // último dia da promoção
    val memberPrice: Double? = null, // com desconto só para assinante do Game Pass
    val passes: List<Pass> = emptyList(),
    val passSince: String? = null, // entrou no Game Pass
    val passSoon: Boolean = false, // anunciado para o Game Pass
    val leaving: Boolean = false, // na lista "saindo em breve"
    val leavesOn: String? = null, // último dia no Game Pass
    val portuguese: Portuguese? = null, // nulo = ninguém informou
    val wikiPage: String? = null, // página da Dublagem Wiki que confirma a dublagem
    val lowest: Double? = null, // menor preço desde que o app acompanha
    val lowestAt: String? = null,
) {
    val free: Boolean get() = price == 0.0 && (fullPrice ?: 0.0) == 0.0

    /** Desconto para qualquer pessoa, em %. Zero = sem promoção. */
    val discount: Int
        get() {
            val full = fullPrice ?: return 0
            val now = price ?: return 0
            return if (full > 0 && now < full) Math.round((1 - now / full) * 100).toInt().coerceAtLeast(1) else 0
        }

    fun onSale(today: LocalDate): Boolean = discount > 0 && (until == null || until >= today.toString())

    /** A promoção acabou e a lista é de antes disso: vale o preço cheio. */
    fun at(today: LocalDate): Game = if (discount > 0 && !onSale(today)) copy(price = fullPrice, until = null) else this

    val dubbed: Boolean get() = portuguese == Portuguese.AUDIO || wikiPage != null
    val inPortuguese: Boolean get() = dubbed || portuguese == Portuguese.SUBTITLES || portuguese == Portuguese.MENUS
    /** Entra no Espaço infantil. Sem classificação, fica de fora. */
    val forKids: Boolean get() = "Família e crianças" in genres && age in setOf("L", "6", "10")
    val languageUnknown: Boolean get() = portuguese == null && wikiPage == null

    val storeUrl: String get() = "https://www.xbox.com/pt-BR/games/store/x/$id"
}

/** O que só a tela do jogo mostra; fica em arquivos separados para a lista continuar leve. */
@Serializable
data class GameDetails(
    val description: String? = null,
    val publisher: String? = null,
    val screenshots: List<String> = emptyList(),
    val features: List<String> = emptyList(), // "Cooperativo online (2-6)", "4K"…
    val size: Long? = null, // bytes
    val read: Boolean = false, // a página do jogo já foi lida: idioma e recursos vêm dela
)

/** jogos.json */
@Serializable
data class GamesFile(
    val version: Int,
    val day: String, // dia da última coleta completa
    val loadedAt: Long,
    val games: List<Game>,
    val problems: List<String> = emptyList(), // partes que não puderam ser atualizadas
    val fullAt: String? = null, // última vez que os 30 dias de lançamentos foram pedidos
    val rules: Int = 0, // muda quando o coletor passa a guardar outros jogos, para não esperar o dia seguinte
) {
    companion object {
        const val VERSION = 1
        const val RULES = 2
    }
}

/** O que o coletor precisa lembrar de cada jogo, mesmo depois de ele sair das listas (jogos-memoria.json). */
@Serializable
data class GameMemory(
    val portuguese: Portuguese? = null,
    val readAt: String? = null, // dia em que a página do jogo foi lida
    val wikiPage: String? = null,
    val wikiAt: String? = null,
    val lowest: Double? = null,
    val lowestAt: String? = null,
    val seen: String, // último dia em que apareceu
)

/** Um jogo com as outras edições dele que estão na mesma lista. */
data class GameGroup(val main: Game, val others: List<Game>) {
    val all: List<Game> get() = listOf(main) + others

    /** O maior desconto entre as outras edições, quando o jogo da capa não está em promoção. Zero = nenhum. */
    val editionDiscount: Int get() = if (main.discount > 0) 0 else others.maxOfOrNull { it.discount } ?: 0
}

/** Regras sem rede. */
object GameRules {
    const val DAYS = 30
    const val SHARDS = 32

    /** Arquivo de detalhes em que o jogo está. */
    fun shard(id: String): Int = Math.floorMod(id.hashCode(), SHARDS)

    fun releasedSince(games: List<Game>, days: Int, today: LocalDate): List<Game> {
        val from = today.minusDays(days - 1L).toString()
        return games.filter { !it.upcoming && it.released != null && it.released in from..today.toString() }
    }

    fun joinedPassSince(games: List<Game>, days: Int, today: LocalDate): List<Game> {
        val from = today.minusDays(days - 1L).toString()
        return games.filter { it.passes.isNotEmpty() && it.passSince != null && it.passSince in from..today.toString() }
    }

    /** O catálogo inteiro do Game Pass. A lista pode ser de ontem: quem já passou do último dia não conta. */
    fun inPass(games: List<Game>, today: LocalDate): List<Game> =
        games.filter { it.passes.isNotEmpty() && !(it.leaving && it.leavesOn != null && it.leavesOn < today.toString()) }

    /** Por quantos dias a entrada no Game Pass ainda pode ser avisada: a loja às vezes informa o dia com atraso. */
    const val PASS_NOTICE_DAYS = 7

    /** O que entrou no Game Pass e ainda não foi avisado, com as edições do mesmo jogo juntas e os mais avaliados primeiro. */
    fun passToNotify(games: List<Game>, today: LocalDate, alreadyNotified: Set<String>): List<GameGroup> =
        group(joinedPassSince(games, PASS_NOTICE_DAYS, today).filter { passKey(it) !in alreadyNotified }.sortedByDescending { it.votes })

    /** Identifica o aviso da entrada. A data não faz parte: ela pode ser corrigida depois. */
    fun passKey(g: Game): String = "gamepass:${g.id}"

    /** Ainda não saiu. A lista pode ser de ontem: o que tem data até hoje já não conta. */
    fun upcoming(games: List<Game>, today: LocalDate): List<Game> =
        games.filter { it.upcoming && (it.released == null || it.released > today.toString()) }

    /** Junta as edições do mesmo jogo, na ordem em que o primeiro de cada grupo aparece. */
    fun group(games: List<Game>): List<GameGroup> = games.groupBy { baseTitle(it.title) + "|" + it.developer.orEmpty().lowercase() }.values.map { same ->
        val main = same.minWith(compareBy({ isEdition(it.title) }, { it.price ?: Double.MAX_VALUE }, { it.title.length }))
        GameGroup(main, same.filter { it.id != main.id }.sortedBy { it.price ?: Double.MAX_VALUE })
    }

    /**
     * O que a loja sugere para quem gosta de [g], na ordem dela, sem outras edições dele, o mesmo jogo duas vezes nem pacotes de "Upgrade".
     * De quem está em [known], valem os dados do app, que são mais completos.
     */
    fun similar(g: Game, suggested: List<Game>, known: List<Game>, today: LocalDate): List<Game> {
        val byId = known.associateBy { it.id }
        val day = today.toString()
        val all = suggested.map { s -> byId[s.id] ?: s.copy(upcoming = s.released?.let { it > day } == true) }
        return group(all.filter { it.id != g.id && baseTitle(it.title) != baseTitle(g.title) && !UPGRADE.containsMatchIn(it.title) }).map { it.main }
    }

    private val UPGRADE = Regex("\\bupgrade$", RegexOption.IGNORE_CASE)
    private const val SAME_GENRE = 20
    private const val SAME_DEVELOPER = 5

    /**
     * Para quem a loja não sugere nada: jogos de [known] com gêneros em comum. Primeiro os do mesmo estúdio, depois os de
     * gêneros mais iguais, com os mais avaliados antes. Para um jogo do Espaço infantil, só outros dele.
     */
    fun sameGenre(g: Game, known: List<Game>): List<Game> {
        if (g.genres.isEmpty()) return emptyList()
        val base = baseTitle(g.title)
        fun likeness(o: Game) = o.genres.count { it in g.genres }.toDouble() / (o.genres + g.genres).distinct().size
        val order = compareByDescending<Game> { likeness(it) }.thenByDescending { it.votes }
        val all = known.filter { o -> o.id != g.id && !o.upcoming && o.genres.any { it in g.genres } && (!g.forKids || o.forKids) }.sortedWith(order)
        val studio = group(all.filter { g.developer != null && it.developer.equals(g.developer, true) })
        // As edições só são juntadas entre os primeiros: olhar o nome de milhares de jogos demora no aparelho.
        return (studio.take(SAME_DEVELOPER) + group(all.take(SAME_GENRE * 4))).map { it.main }
            .filter { baseTitle(it.title) != base }.distinctBy { it.id }.take(SAME_GENRE)
    }

    fun isEdition(title: String): Boolean = baseTitle(title) != clean(title).lowercase()

    fun baseTitle(title: String): String = baseName(title).lowercase()

    /** O nome sem a edição e sem o console: "Tropico 7 - Deluxe Edition" é "Tropico 7". */
    fun baseName(title: String): String {
        var s = clean(title)
        PREFIX.find(s)?.let { s = s.removeRange(it.range) }
        while (true) {
            val m = SUFFIXES.firstNotNullOfOrNull { it.find(s) }?.takeIf { it.range.first > 0 } ?: return s
            s = s.substring(0, m.range.first).trim(*SEPARATORS)
        }
    }

    /** Sem marcas registradas nem espaços repetidos. */
    private fun clean(title: String): String = title.replace(MARKS, "").replace(SPACES, " ").trim()

    private val MARKS = Regex("[™®©℠]")
    private val SPACES = Regex("\\s+")
    private val SEPARATORS = charArrayOf(' ', '-', '–', '—', ':', '|')
    private const val NAMES = "deluxe|premium|ultimate|gold|standard|complete|definitive|definitiva|legendary|padrão|platinum|suprema"

    /** Traço ou dois-pontos entre o nome e a edição. O hífen só conta depois de um espaço: "Cross-Gen" é uma palavra. */
    private const val SEPARATOR = "(?:\\s+-|\\s*[–—:])\\s*"
    private const val EDITION = "(?:edition|edição|version|pre-order|pré-venda)"

    /** O resto do nome, até o próximo separador. */
    private const val REST = "(?:(?!\\s-|[–—:]).)*"
    private val PREFIX = Regex("^(?:edição (?:$NAMES|de luxo|completa|digital(?: deluxe)?) d[eoa] |pré-venda d[eoa] )", RegexOption.IGNORE_CASE)
    private val SUFFIXES = listOf(
        // O console no fim do nome.
        Regex("\\s*(?:[-–|]\\s*|para (?:o )?|for |versão )?\\(?xbox (?:one|series)[^()]*\\)?$", RegexOption.IGNORE_CASE),
        // Depois de traço ou dois-pontos, só palavras de edição: ": Edição Digital Deluxe", ": The Complete Edition".
        Regex("$SEPARATOR(?:the )?(?:\\b(?:$NAMES|digital|edition|edição|version|de luxo)\\b\\s*)+$", RegexOption.IGNORE_CASE),
        // Depois de um traço solto, com nome próprio: "- Hamburg Edition".
        Regex("\\s[-–—]\\s+$REST\\b$EDITION\\b$REST$", RegexOption.IGNORE_CASE),
        // Sem separador, só as edições de nome conhecido. Antes da regra dos dois-pontos: em "Mega Man: Dual Override
        // Deluxe Edition", o que vem depois deles ainda é o nome do jogo.
        Regex("\\s+(?:edição )?(?:digital )?(?:$NAMES)(?: digital)?(?: edition| edição| version)?$", RegexOption.IGNORE_CASE),
        Regex("\\s+(?:special|(?<!\\d(?:st|nd|rd|th)\\s|-year\\s)anniversary) edition$", RegexOption.IGNORE_CASE), // "Rune Factory 4 Special" é outro jogo
        Regex("\\s+edição (?:$NAMES|de luxo|completa|digital)(?: deluxe)?$", RegexOption.IGNORE_CASE),
        Regex("\\s+edição(?: [^\\s–—:()]+){1,6}$", RegexOption.IGNORE_CASE), // "Edição Galáctica"
        // Depois de dois-pontos, com nome próprio: ": Season Edition".
        Regex("\\s*:\\s*$REST\\b$EDITION\\b$REST$", RegexOption.IGNORE_CASE),
    )
}
