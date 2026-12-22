package com.gilgandi.appfilmes.data

import kotlinx.serialization.Serializable

/** Uma oferta de um título numa plataforma no Brasil (JustWatch). */
@Serializable
data class Offer(
    val packageId: String, // shortName do JustWatch, ex.: "nfx"
    val name: String, // ex.: "Netflix"
    val icon: String? = null,
    val url: String? = null,
    val monetization: String? = null, // FLATRATE, FREE, ADS, RENT, BUY
    val audio: List<String> = emptyList(), // códigos de 2 letras, ex.: "pt", "en"
    val subtitles: List<String> = emptyList(),
    val dateCreated: String? = null, // quando a oferta apareceu
) {
    val isStreaming: Boolean get() = monetization in STREAMING_TYPES
    val isKnownType: Boolean get() = monetization in ALL_TYPES
}

val STREAMING_TYPES = setOf("FLATRATE", "FREE", "ADS")
val ALL_TYPES = STREAMING_TYPES + setOf("RENT", "BUY")

enum class Kind { MOVIE, SHOW, SEASON }

@Serializable
data class Title(
    val jwId: String, // id do JustWatch: tm123 (filme), ts123 (série), tss123 (temporada)
    val showJwId: String? = null, // para temporadas: a série
    val kind: Kind,
    val title: String,
    val originalTitle: String? = null,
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
    val episodeAt: String? = null, // temporada que já estava no streaming: dia do último episódio novo
    val newEpisodes: Int? = null, // quantos episódios entraram em [episodeAt]
    val dubbedAt: String? = null, // chegou sem dublagem e ganhou depois: dia em que o app percebeu
) {
    private val streaming: List<Offer> get() = offers.filter { it.isStreaming }

    /**
     * Infantil = desenho infantil: animação com classificação Livre ou 10 anos.
     * Filme de família com atores, anime e animação adulta continuam aparecendo.
     * Sem classificação, conta como infantil se for animação e família ao mesmo tempo.
     */
    val isKids: Boolean
        get() {
            if ("ani" !in genreCodes) return false
            val cert = ageCertification?.uppercase()?.trim() ?: return "fml" in genreCodes
            return cert in setOf("L", "AL", "LIVRE", "10", "ER")
        }

    /** Produção brasileira: o áudio original já é em português. */
    val national: Boolean get() = "BR" in productionCountries

    /** Dublado em português em alguma plataforma (cada streaming informa o áudio de um jeito). */
    val dubbed: Boolean get() = !national && offers.any { "pt" in it.audio }

    /** Tem áudio em português: nacional ou dublado (usado pelo filtro "Dublados"). */
    val portugueseAudio: Boolean get() = national || dubbed

    /**
     * Legendado: alguma plataforma informou áudio ou legendas, e não há dublagem.
     * Sem nenhuma informação de idioma, fica sem rótulo.
     */
    val subtitled: Boolean
        get() = !national && !dubbed && offers.any { it.audio.isNotEmpty() || it.subtitles.isNotEmpty() }

    /** Plataformas de streaming (sem repetir). */
    val platforms: List<Offer> get() = streaming.distinctBy { it.packageId }

    /** Primeira vez que apareceu num streaming no Brasil. */
    val firstOnStreaming: String? get() = streaming.mapNotNull { it.dateCreated?.take(10) }.minOrNull()

    /** Ainda sem streaming: "aluguel" ou "compra". Nulo se já está em algum streaming. */
    val paidOnly: String?
        get() = when {
            streaming.isNotEmpty() -> null
            offers.any { it.monetization == "RENT" } -> "aluguel"
            offers.any { it.monetization == "BUY" } -> "compra"
            else -> null
        }

    /** Dia da última novidade: episódio novo ou, sem ele, a chegada. */
    val newsAt: String? get() = episodeAt ?: addedAt

    /** Id a abrir nos detalhes: para temporada, abre a série. */
    val detailsId: String get() = showJwId ?: jwId
}

@Serializable
data class DailyCache(
    val day: String, // yyyy-MM-dd
    val loadedAt: Long,
    val items: List<Title>,
    val version: Int = 6,
    val syncedThrough: String? = null, // tudo até este dia já foi baixado
    val fullAt: String? = null, // última vez que os 30 dias foram baixados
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

/** Gêneros escondidos pela opção "ocultar infantis". */
val KIDS_GENRES = setOf("ani", "fml")
