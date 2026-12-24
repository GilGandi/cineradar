package com.gilgandi.appfilmes.data

import kotlinx.serialization.json.Json
import java.text.Normalizer
import java.util.Locale

/** A página pública de um título na Netflix (sem login) lista o áudio e as legendas em "Mais detalhes". Regras sem rede nem Android. */
object NetflixPageRules {
    fun url(netflixId: String) = "https://www.netflix.com/br/title/$netflixId"

    /**
     * Devolve, em JSON, os textos que vêm depois de cada título "Áudio" e "Legendas" da página: [[áudio...], [legendas...]].
     * Procura pelo texto, não pelos nomes internos da página, que mudam.
     */
    val SCRIPT = """
        (function () {
          function after(name) {
            var out = [], walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT), node, nodes = [];
            while ((node = walker.nextNode())) {
              var tag = node.parentElement ? node.parentElement.tagName : '';
              if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'NOSCRIPT') continue;
              var text = node.textContent.trim();
              if (text) nodes.push(text);
            }
            nodes.forEach(function (text, i) {
              if (text.replace(/:$/, '').toLowerCase() === name) out.push(nodes.slice(i + 1, i + 80).join('\n'));
            });
            return out;
          }
          return JSON.stringify([after('áudio'), after('legendas')]);
        })()
    """.trimIndent()

    /** Lê o que [SCRIPT] devolveu. Nulo = a página não tem a lista de áudio (por exemplo, antes da estreia). */
    fun parse(result: String): Languages? {
        val (audio, subtitles) = runCatching { Json.decodeFromString<List<List<String>>>(result) }.getOrNull()?.takeIf { it.size == 2 } ?: return null
        val spoken = audio.map(::languages).firstOrNull { it.isNotEmpty() } ?: return null
        return Languages(spoken, subtitles.map(::languages).firstOrNull { it.isNotEmpty() }.orEmpty())
    }

    /** Idiomas do começo de [text]; o primeiro texto que não é idioma encerra a lista (é o título seguinte). */
    private fun languages(text: String): List<String> = text.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() && it.any(Char::isLetter) }
        .map(::plain).filterNot { it in NOTES || NOTE.replace(it, "").isBlank() }
        .map { it to NAMES[NOTE.replace(it, "").trim()] }
        .takeWhile { (_, code) -> code != null }
        // Português de Portugal não é dublagem brasileira.
        .filterNot { (p, _) -> "portugal" in p || "europeu" in p }
        .mapNotNull { it.second }.distinct()

    private fun plain(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")

    /** "Inglês [original]", "Português (Brasil) - Audiodescrição": sobra o idioma. */
    private val NOTE = Regex("[\\[(].*|\\s[-–].*")

    /** Partes que a página às vezes põe num texto separado. */
    private val NOTES = setOf("[original]", "(original)", "original", "- audiodescricao", "audiodescricao")

    private val NAMES: Map<String, String> = Locale.getISOLanguages().associateBy { plain(Locale(it).getDisplayLanguage(Locale("pt", "BR"))) } +
        mapOf(
            "portugues" to "pt", "ingles" to "en", "espanhol" to "es", "frances" to "fr", "alemao" to "de", "italiano" to "it", "japones" to "ja",
            "coreano" to "ko", "chines" to "zh", "mandarim" to "zh", "cantones" to "zh", "polones" to "pl", "turco" to "tr", "holandes" to "nl",
            "hindi" to "hi", "arabe" to "ar", "tailandes" to "th", "indonesio" to "id", "tcheco" to "cs", "hungaro" to "hu", "romeno" to "ro",
            "ucraniano" to "uk", "russo" to "ru", "sueco" to "sv", "noruegues" to "no", "dinamarques" to "da", "finlandes" to "fi", "grego" to "el",
            "hebraico" to "he", "vietnamita" to "vi", "malaio" to "ms", "filipino" to "tl", "tagalo" to "tl", "tamil" to "ta", "telugu" to "te",
            "bengali" to "bn", "marathi" to "mr", "malaiala" to "ml", "canarim" to "kn", "catalao" to "ca", "basco" to "eu", "galego" to "gl",
            "croata" to "hr", "islandes" to "is", "zulu" to "zu", "africaner" to "af",
        )

    /**
     * Ler a página de [t]? Sozinho, o app só lê as dos lançamentos do dia ([today]), uma vez cada. Quando a pessoa abre um
     * título sem áudio ([asked]), lê a dele, no máximo a cada algumas horas. [last] = a última leitura.
     */
    fun needs(t: Title, last: AudioEntry?, today: String, now: Long, asked: Boolean): Boolean {
        if (t.national || t.offers.none { it.isNetflix && it.audio.isEmpty() } || t.offers.any { "pt" in it.audio }) return false
        if (!asked && t.newsAt != today) return false
        return last == null || now - last.at > AGAIN
    }

    private const val AGAIN = 6 * 60 * 60 * 1000L
}
