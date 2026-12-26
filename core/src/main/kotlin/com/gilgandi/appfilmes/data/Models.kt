package com.gilgandi.appfilmes.data

import kotlinx.serialization.Serializable

/** Uma oferta de um título numa plataforma no Brasil (JustWatch). */
@Serializable
data class Offer(
    val packageId: String, // shortName do JustWatch, ex.: "nfx"
    val name: String, // ex.: "Netflix"
    val icon: String? = null,
    val url: String? = null,
    val monetization: String? = null, // FLATRATE, FREE, ADS, RENT, BUY, CINEMA
    val audio: List<String> = emptyList(), // códigos de 2 letras, ex.: "pt", "en"
    val subtitles: List<String> = emptyList(),
    val dateCreated: String? = null, // quando a oferta apareceu
    val price: Double? = null, // aluguel ou compra, em reais
    val oldPrice: Double? = null, // preço anterior
) {
    val isStreaming: Boolean get() = monetization in STREAMING_TYPES
    val isKnownType: Boolean get() = monetization in ALL_TYPES
    val isNetflix: Boolean get() = packageId in NETFLIX
}

/** Netflix e o plano com anúncios. */
private val NETFLIX = setOf("nfx", "nfa")

val STREAMING_TYPES = setOf("FLATRATE", "FREE", "ADS")
val PAID_TYPES = setOf("RENT", "BUY")
val ALL_TYPES = STREAMING_TYPES + PAID_TYPES

enum class Kind { MOVIE, SHOW, SEASON }

@Serializable
data class Title(
    val jwId: String, // id do JustWatch: tm123 (filme), ts123 (série), tss123 (temporada)
    val showJwId: String? = null, // para temporadas: a série
    val kind: Kind,
    val title: String,
    val originalTitle: String? = null,
    val worldTitle: String? = null, // nome internacional, só quando o JustWatch não tem o brasileiro
    val overview: String? = null,
    val posterUrl: String? = null,
    val year: Int? = null,
    val releaseDate: String? = null, // estreia do filme / da temporada (yyyy-MM-dd)
    val season: Int? = null,
    val totalSeasons: Int? = null,
    val genres: List<String> = emptyList(), // nomes em português
    val genreCodes: List<String> = emptyList(), // códigos do JustWatch, ex.: "cmy"
    val imdbScore: Double? = null,
    val imdbVotes: Int? = null,
    val tmdbScore: Double? = null,
    val tomatoMeter: Int? = null, // Rotten Tomatoes, 0-100
    val certifiedFresh: Boolean = false,
    val jwRating: Double? = null, // JustWatch, 0-1
    val imdbId: String? = null,
    val productionCountries: List<String> = emptyList(), // ex.: ["BR", "US"]
    val ageCertification: String? = null, // classificação indicativa no Brasil: L, 10, 12, 14, 16, 18
    val offers: List<Offer> = emptyList(),
    val addedAt: String? = null, // dia em que chegou à primeira plataforma, contando aluguel e compra (lançamentos)
    val streamingAt: String? = null, // filme: primeiro dia conhecido num streaming, mesmo que já desse para alugar antes
    val episodeAt: String? = null, // temporada que já estava no streaming: dia do último episódio novo
    val newEpisodes: Int? = null, // quantos episódios entraram em [episodeAt]
    val runtime: Int? = null, // minutos
    val episodes: Int? = null, // temporada: total de episódios previstos
    val dubbedAt: String? = null, // chegou sem dublagem e ganhou depois: dia em que o app percebeu
    val wikiPage: String? = null, // página da Dublagem Wiki de onde veio o áudio da Netflix
    val backdropUrl: String? = null, // imagem larga, sem o nome escrito: só nos populares do Espaço infantil
) {
    private val streaming: List<Offer> get() = offers.filter { it.isStreaming }

    /**
     * Infantil = desenho infantil: animação com classificação Livre, 6 ou 10 anos.
     * Filme de família com atores, anime e animação adulta continuam aparecendo.
     * Sem classificação, conta como infantil se for animação e família ao mesmo tempo.
     */
    val isKids: Boolean
        get() {
            if ("ani" !in genreCodes) return false
            return (rating ?: return "fml" in genreCodes) in KIDS_RATINGS
        }

    /**
     * Entra no Espaço infantil: desenho infantil que também é do gênero família. Sem isso, viriam animes de luta que o
     * JustWatch marca como Livre.
     */
    val forKids: Boolean get() = isKids && "fml" in genreCodes

    /** A classificação sem o "A" da autoclassificação. */
    private val rating: String? get() = ageCertification?.uppercase()?.trim()?.let { RATED.matchEntire(it)?.groupValues?.get(1) ?: it }

    /** Classificação para mostrar: "Livre" ou "14 anos". O JustWatch também manda "A14", "AL" e códigos de outros países. */
    val ageLabel: String?
        get() = when (val cert = rating) {
            "L", "LIVRE" -> "Livre"
            "6", "10", "12", "14", "16", "18" -> "$cert anos"
            else -> null
        }

    /**
     * A Netflix escolhe um nome para o Brasil e outro para Portugal. Sem o brasileiro, o internacional é mais seguro que o
     * de Portugal, até o app ler o nome na página dela.
     */
    internal fun worldNamed(): Title = worldTitle?.let { copy(title = it) } ?: this

    /** Produção brasileira: o áudio original já é em português. */
    val national: Boolean get() = isNational(productionCountries, originalTitle)

    val onNetflix: Boolean get() = offers.any { it.isNetflix }

    /** Dublado em português em alguma plataforma (cada streaming informa o áudio de um jeito). */
    val dubbed: Boolean get() = !national && offers.any { "pt" in it.audio }

    /** Tem áudio em português: nacional ou dublado (usado pelo filtro "Dublados"). */
    val portugueseAudio: Boolean get() = national || dubbed

    /**
     * Legendado: alguma plataforma informou legenda em português, e não há dublagem.
     * Sem essa legenda, ou sem informação de idioma, fica sem rótulo.
     */
    val subtitled: Boolean get() = !national && !dubbed && languagesKnown && offers.any { "pt" in it.subtitles }

    /** Todas as plataformas informaram o áudio, e nenhuma tem o português. */
    val undubbed: Boolean get() = !national && offers.isNotEmpty() && offers.all { it.audio.isNotEmpty() && "pt" !in it.audio }

    /** Nem dublagem nem legenda: todas as plataformas informaram também as legendas, e nenhuma tem o português. */
    val noPortuguese: Boolean get() = undubbed && offers.all { it.subtitles.isNotEmpty() && "pt" !in it.subtitles }

    /** Alguma plataforma informou os idiomas, e a Netflix não pode ter uma dublagem que as outras não têm. */
    val languagesKnown: Boolean
        get() = offers.any { it.audio.isNotEmpty() || it.subtitles.isNotEmpty() } && offers.none { it.isNetflix && it.audio.isEmpty() }

    /** Plataformas de streaming, com os canais e planos de cada uma juntos. */
    val platforms: List<Brand> get() = brands(streaming)

    /** Primeira vez que apareceu num streaming no Brasil. */
    val firstOnStreaming: String? get() = streaming.mapNotNull { it.dateCreated?.take(10) }.minOrNull()

    /** Só dá para alugar ou comprar: ainda não está em nenhum streaming. */
    val paidOnly: Boolean get() = streaming.isEmpty() && offers.any { it.isKnownType }

    /** Só está nos cinemas. */
    val cinemaOnly: Boolean get() = offers.isNotEmpty() && offers.all { it.monetization == "CINEMA" }

    /** Dá para assistir em casa no Brasil: streaming, aluguel ou compra. */
    val available: Boolean get() = offers.any { it.isKnownType }

    /** Filme que primeiro só dava para alugar ou comprar: dia em que chegou a um streaming. */
    val reachedStreamingAt: String? get() = streamingAt?.takeIf { kind == Kind.MOVIE && addedAt != null && it > addedAt && !paidOnly }

    /** Dia da última novidade: episódio novo, chegada ao streaming depois do aluguel ou, sem eles, a chegada. */
    val newsAt: String? get() = episodeAt ?: reachedStreamingAt ?: addedAt

    /** Id a abrir nos detalhes: para temporada, abre a série. */
    val detailsId: String get() = showJwId ?: jwId
}

/** Autoclassificação da plataforma ("A14", "AL") e textos que o JustWatch às vezes manda no lugar do número. */
private val KIDS_RATINGS = setOf("L", "LIVRE", "6", "10", "ER")
private val RATED = Regex("(?:A|E |NOT RECOMMENDED FOR AGES UNDER )(L|\\d+)")

@Serializable
data class DailyCache(
    val day: String, // yyyy-MM-dd
    val loadedAt: Long,
    val items: List<Title>,
    val version: Int = 6,
    val syncedThrough: String? = null, // tudo até este dia já foi baixado, fora os dias em [pending]
    val fullAt: String? = null, // última vez que os 30 dias foram pedidos
    val pending: List<String> = emptyList(), // dias recusados pelo JustWatch, para a próxima execução
    val refreshedAt: String? = null, // último dia em que notas, áudio e ofertas da lista foram conferidos
    val titleRules: Int = 0, // regra usada nos títulos: quando muda, a lista inteira é conferida de novo
    val listRules: Int = 0, // regra do que entra na lista: quando muda, os 30 dias são pedidos de novo
)

/** Gêneros do JustWatch com o nome em português. */
val GENRES = linkedMapOf(
    "act" to "Ação e aventura",
    "ani" to "Animação",
    "cmy" to "Comédia",
    "crm" to "Crime",
    "doc" to "Documentário",
    "drm" to "Drama",
    "fnt" to "Fantasia",
    "hst" to "História",
    "hrr" to "Terror",
    "fml" to "Família",
    "msc" to "Música e musical",
    "trl" to "Suspense",
    "rma" to "Romance",
    "scf" to "Ficção científica",
    "spt" to "Esporte",
    "war" to "Guerra",
    "wsn" to "Faroeste",
    "rly" to "Reality",
)

// ---------------- Plataformas ----------------

/** Uma plataforma com todas as suas ofertas: planos, canal no Prime Video e canal na Apple TV. */
data class Brand(val name: String, val offers: List<Offer>) {
    /** A oferta da própria plataforma, quando existe. */
    val main: Offer get() = offers.first()
    val audio: List<String> get() = offers.flatMap { it.audio }.distinct()
    val subtitles: List<String> get() = offers.flatMap { it.subtitles }.distinct()
}

private val PLAN_SUFFIX = Regex("\\s+(amazon channel|apple tv channel|standard with ads|with ads|premium)$", RegexOption.IGNORE_CASE)

/** Nome da plataforma sem o plano ou canal: "Paramount Plus Premium" é "Paramount Plus". */
fun brandName(name: String): String = PLAN_SUFFIX.replace(name.trim(), "")

/** O JustWatch escreve "Paramount+" num canal e "Paramount Plus" em outro. */
internal fun brandKey(name: String): String = brandName(name).lowercase().replace(" plus", "+")

/** O que a oferta tem de diferente da plataforma, para mostrar na tela. Nulo = a própria. */
fun planLabel(name: String): String? = when (PLAN_SUFFIX.find(name.trim())?.groupValues?.get(1)?.lowercase()) {
    "amazon channel" -> "Canal no Prime Video"
    "apple tv channel" -> "Canal na Apple TV"
    "standard with ads", "with ads" -> "Plano com anúncios"
    "premium" -> "Plano Premium"
    else -> null
}

/** Plano com anúncios de uma plataforma que também tem um sem eles. */
internal fun hasAds(name: String): Boolean = planLabel(name) == "Plano com anúncios"

fun brands(offers: List<Offer>): List<Brand> = offers.distinctBy { it.packageId }
    .groupBy { brandKey(it.name) }.values
    .map { list -> list.sortedBy { if (planLabel(it.name) == null) 0 else 1 } }
    .map { list -> Brand(brandName(list.first().name), list) }

/**
 * O JustWatch lista todos os países de uma coprodução, sem dizer qual é o principal nem o idioma original. Com o Brasil junto
 * de outros países, um título original em outra língua ("The Take", "Miraculous: Les aventures…") não é nacional.
 * Com três países ou mais, o título precisa parecer português: "Ad Astra" e "Paper Tiger" também têm o Brasil na lista.
 */
fun isNational(countries: List<String>, originalTitle: String?): Boolean {
    if ("BR" !in countries) return false
    val total = countries.distinct().size
    if (total == 1) return true
    val title = originalTitle.orEmpty().lowercase()
    val words = title.split(NOT_LETTER)
    return words.none { it in FOREIGN_WORDS } && (total == 2 || PORTUGUESE.containsMatchIn(title) || words.any { it in PORTUGUESE_WORDS })
}

private val NOT_LETTER = Regex("[^\\p{L}]+")

/** Palavras comuns em títulos em inglês, francês, espanhol e alemão que não existem em português. */
private val FOREIGN_WORDS = setOf(
    "the", "of", "and", "in", "is", "my", "you", "your", "with", "from", "to", "for", "live", "one", "love",
    "le", "les", "la", "et", "du", "des", "el", "los", "las", "del", "y", "der", "die", "und",
)

private val PORTUGUESE_WORDS = setOf(
    "o", "a", "os", "as", "de", "do", "da", "dos", "das", "e", "em", "um", "uma", "na", "nos", "nas", "ao", "com", "brasil",
)

/** Letras e sons que quase só o português tem. */
private val PORTUGUESE = Regex("[ãõç]|nh|lh")

// ---------------- Avisos e estreias futuras ----------------

enum class NewsKind { STREAMING, RENT, SEASON, DUBBED, PRICE }

/**
 * Algo que aconteceu com um título, de qualquer ano. O coletor publica todos (avisos.json) e o
 * aparelho escolhe os que são de títulos salvos.
 */
@Serializable
data class NewsEvent(
    val id: String, // id do filme ou da série
    val kind: NewsKind,
    val day: String, // yyyy-MM-dd
    val title: String,
    val season: Int? = null,
    val offers: List<Offer> = emptyList(),
    val price: Double? = null,
    val oldPrice: Double? = null,
) {
    /** O mesmo acontecimento não se repete; preço novo é outro acontecimento. */
    val key: String get() = listOf(id, kind, season ?: "", price ?: "").joinToString("|")
}

@Serializable
data class NewsFile(val version: Int, val loadedAt: Long, val events: List<NewsEvent>)

/**
 * Estreia com dia marcado. [where] vazio = cinemas. O áudio só é informado depois da estreia; [dubbed] = já existe
 * áudio em português no título ou, para temporada nova, em outra temporada da série, ou a Dublagem Wiki já tem a página.
 * É uma previsão: a tela não pode dizer que a estreia é dublada.
 */
@Serializable
data class Upcoming(val title: Title, val day: String, val where: List<Offer> = emptyList(), val dubbed: Boolean = false) {
    val portugueseAudio: Boolean get() = title.national || dubbed
}

@Serializable
data class UpcomingFile(val version: Int, val loadedAt: Long, val items: List<Upcoming>)

// ---------------- Populares ----------------

/** Lugar de um título no ranking do JustWatch no Brasil. */
@Serializable
data class ChartEntry(
    val title: Title,
    val rank: Int,
    val change: Int = 0, // posições que subiu (positivo) ou caiu (negativo)
    val new: Boolean = false, // não estava no ranking antes
)

/** Ranking de filmes ou de séries. [updatedAt] = quando o JustWatch o calculou (ms). */
@Serializable
data class Chart(val entries: List<ChartEntry>, val updatedAt: Long? = null)
