package com.gilgandi.appfilmes.data

import kotlinx.serialization.json.Json
import java.net.URLDecoder
import java.text.Normalizer
import java.time.LocalDate
import java.util.Locale

/** A página pública de um título na Netflix (sem login) lista o áudio e as legendas em "Mais detalhes". Regras sem rede nem Android. */
object NetflixPageRules {
    fun url(netflixId: String) = "https://www.netflix.com/br/title/$netflixId"

    /**
     * O "site para computador" dos navegadores de celular: tira do nome do navegador ([phone]) o que diz Android, porque a
     * Netflix manda o Android para o aplicativo dela em vez de abrir a página. Leva também o nome deste app.
     */
    fun desktop(phone: String, app: String): String =
        phone.replaceFirst(Regex("\\([^)]*\\)"), "(X11; Linux x86_64)").replace(Regex(" (Mobile|Version/[\\d.]+)(?= )"), "") + " " + app

    /**
     * Para onde seguir quando a página desvia para [url]: páginas da Netflix, sempre por https. Um endereço de aplicativo
     * (intent://…) pode trazer a página que serve de alternativa. Nulo = não seguir.
     */
    fun follow(url: String): String? {
        val target = if (url.startsWith("intent:")) {
            Regex("S\\.browser_fallback_url=([^;]+)").find(url)?.let { URLDecoder.decode(it.groupValues[1], "UTF-8") } ?: return null
        } else url
        return PAGE.find(target)?.let { "https://" + target.substring(it.range.last + 1 - it.groupValues[1].length) }
    }

    private val PAGE = Regex("^https?://((?:[a-z0-9-]+\\.)*netflix\\.com(?=[/?#]|$))", RegexOption.IGNORE_CASE)

    /**
     * Devolve, em JSON, os textos que vêm depois de cada título "Áudio" e "Legendas" da página: [[áudio...], [legendas...], [resumo, nome no Brasil]].
     * Procura pelo texto, não pelos nomes internos da página, que mudam. Lê a página aberta e também o HTML como a Netflix o
     * enviou, porque a versão de celular pode esconder "Mais detalhes" depois de carregar. O resumo diz o que a página mostrava.
     */
    val SCRIPT = """
        (function () {
          function texts(doc) {
            var walker = doc.createTreeWalker(doc.body, NodeFilter.SHOW_TEXT), node, out = [];
            while ((node = walker.nextNode())) {
              var tag = node.parentElement ? node.parentElement.tagName : '';
              if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'NOSCRIPT') continue;
              var text = node.textContent.normalize('NFC').trim();
              if (text) out.push(text);
            }
            return out;
          }
          function after(nodes, name) {
            var out = [];
            nodes.forEach(function (text, i) {
              if (text.toLowerCase().indexOf(name) !== 0) return;
              var next = nodes.slice(i + 1, i + 80).join('\n');
              out.push(text.slice(name.length).replace(/^\s*:/, '') + '\n' + next);
              out.push(next);
            });
            return out;
          }
          if (!document.body) return '';
          if (!window.cineradar && document.readyState === 'complete') {
            window.cineradar = { nodes: [], state: 'lendo' };
            fetch(location.href, { cache: 'force-cache' }).then(function (r) {
              window.cineradar.state = 'HTTP ' + r.status;
              return r.text();
            }).then(function (html) {
              window.cineradar.nodes = texts(new DOMParser().parseFromString(html, 'text/html'));
            }).catch(function (e) { window.cineradar.state = String(e); });
          }
          var sent = window.cineradar || { nodes: [], state: 'carregando' }, open = texts(document);
          var heads = Array.prototype.map.call(document.querySelectorAll('h1,h2,h3'), function (h) { return h.textContent.trim(); });
          var seen = location.pathname + ' | ' + document.title + ' | ' + open.length + ' e ' + sent.nodes.length + ' textos (' + sent.state + ') | ' +
            (heads.length ? heads : open).slice(0, 15).join('; ');
          var h1 = document.querySelector('h1'), name = h1 ? h1.textContent.replace(/\s+/g, ' ').trim() : '';
          // Só na página do Brasil, e só se o nome da aba ("Confira X | Site oficial da Netflix") disser o mesmo.
          if (location.pathname.indexOf('/br/title/') !== 0 || document.title.replace(/\s+/g, ' ').indexOf(name + ' |') < 0) name = '';
          return JSON.stringify([
            after(open, 'áudio').concat(after(sent.nodes, 'áudio')),
            after(open, 'legendas').concat(after(sent.nodes, 'legendas')),
            [seen.slice(0, 500), name]
          ]);
        })()
    """.trimIndent()

    private fun decode(result: String) = runCatching { Json.decodeFromString<List<List<String>>>(result) }.getOrNull()?.takeIf { it.size == 3 }

    /** O que a página mostrava, para explicar por que não se achou o áudio. */
    fun seen(result: String): String? = decode(result)?.last()?.firstOrNull()

    /** Nome do título no Brasil. */
    fun name(result: String): String? = decode(result)?.last()?.getOrNull(1)?.takeIf { it.isNotBlank() && it != "Netflix" }

    /**
     * Lê o que [SCRIPT] devolveu. Nulo = a página não tem a lista de áudio (por exemplo, antes da estreia). Se a lista
     * aparece mais de uma vez, junta todas: uma delas pode estar pela metade.
     */
    fun parse(result: String): Languages? {
        val (audio, subtitles) = decode(result) ?: return null
        val spoken = audio.flatMap(::languages).distinct().ifEmpty { return null }
        return Languages(spoken, subtitles.flatMap(::languages).distinct())
    }

    /**
     * Idiomas do começo de [text], até o título seguinte. O primeiro tem de ser um idioma, senão o texto é outra coisa.
     * Um idioma que o app não conhece é pulado: a lista é alfabética, e parar nele esconderia o português.
     */
    private fun languages(text: String): List<String> {
        val names = text.split(',', '\n').map { plain(it.trim()) }.takeWhile { it !in HEADINGS }
            .filter { it.any(Char::isLetter) }.filterNot { it in NOTES || NOTE.replace(it, "").isBlank() }
        if (names.isEmpty() || code(names.first()) == null) return emptyList()
        // Português de Portugal não é dublagem brasileira.
        return names.filterNot { "portugal" in it || "europeu" in it }.mapNotNull(::code).distinct()
    }

    private fun code(name: String): String? = NAMES[NOTE.replace(name, "").trim()]

    private val HEADINGS = setOf("audio", "legendas", "elenco", "generos", "assista offline", "talvez voce tambem goste")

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
            "hebraico" to "he", "vietnamita" to "vi", "malaio" to "ms", "filipino" to "tl", "tagalo" to "tl", "tamil" to "ta", "telugu" to "te", "telugo" to "te",
            "bengali" to "bn", "marathi" to "mr", "malaiala" to "ml", "canarim" to "kn", "catalao" to "ca", "basco" to "eu", "galego" to "gl",
            "croata" to "hr", "islandes" to "is", "zulu" to "zu", "africaner" to "af",
        )

    /**
     * Ler a página de [t]? Sozinho, o app só lê as dos lançamentos do dia ([today]), uma vez cada. Quando a pessoa abre um
     * título sem áudio ou sem o nome brasileiro ([asked]), lê a dele, no máximo a cada algumas horas. Um filme que o serviço diz não ser dublado também é conferido
     * na página ao ser aberto, uma vez por semana. [last] = a última leitura.
     */
    fun needs(t: Title, last: AudioEntry?, today: String, now: Long, asked: Boolean): Boolean {
        if (asked && undubbed(t) && (last == null || last.outdated(t) || now - last.at > WEEK)) return true
        if (!unknown(t) && !unnamed(t)) return false
        if (!asked && t.newsAt != today) return false
        return last == null || last.outdated(t) || unnamed(t) && last.title == null || now - last.at > AGAIN
    }

    /**
     * Ler a página de um lançamento dos últimos [RECENT_DAYS] dias, antes de [today]? Só se ela nunca foi lida: a de quem
     * continua sem áudio só é relida quando a pessoa abre o título. Para achar o nome brasileiro vale a lista inteira.
     */
    fun needsRecent(t: Title, last: AudioEntry?, today: String): Boolean {
        val news = t.newsAt ?: return false
        if (news < today && unnamed(t) && last?.title == null) return true
        return (last == null || last.outdated(t)) && unknown(t) && news < today && news >= LocalDate.parse(today).minusDays(RECENT_DAYS).toString()
    }

    /** Está na Netflix e ninguém informou o áudio. */
    private fun unknown(t: Title): Boolean =
        !t.national && t.offers.any { it.isNetflix && it.audio.isEmpty() } && t.offers.none { "pt" in it.audio }

    /** Filme com o áudio da Netflix conhecido, sem o português. A página de uma série não separa as temporadas. */
    private fun undubbed(t: Title): Boolean =
        t.kind == Kind.MOVIE && !t.national && t.onNetflix && !unknown(t) && t.offers.none { "pt" in it.audio }

    /** Leitura sem resposta de uma versão antiga, que descartava as listas sem português: vale ler de novo. */
    private fun AudioEntry.outdated(t: Title): Boolean = !settled && blank(t)

    /** Está na Netflix, e o JustWatch não sabe o nome dela no Brasil. */
    private fun unnamed(t: Title): Boolean = t.worldTitle != null && t.onNetflix

    private const val RECENT_DAYS = 7L
    private const val AGAIN = 6 * 60 * 60 * 1000L
    private const val WEEK = 7 * 24 * 60 * 60 * 1000L
}
