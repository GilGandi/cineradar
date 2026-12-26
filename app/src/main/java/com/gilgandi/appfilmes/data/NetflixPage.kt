package com.gilgandi.appfilmes.data

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.gilgandi.appfilmes.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlin.coroutines.resume

/** A Netflix recusou ou limitou o acesso: o app para e só tenta de novo no dia seguinte. */
class NetflixRefusedException(code: Int) : ApiException("O site da Netflix recusou a leitura (HTTP $code). O app tenta de novo amanhã.")

/** Abre a página pública de um título no navegador do próprio Android, sem conta e sem imagens, e lê a lista de áudio. */
class NetflixPage(private val context: Context) {
    /** O que a última página mostrava, quando não se achou o áudio. */
    var seen = ""
        private set

    /** O nome do título no Brasil, segundo a última página. Vazio = ela não mostrou. */
    var name = ""
        private set

    /** Nulo = a página abriu, mas não informa o áudio. */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun read(netflixId: String): Languages? = withContext(Dispatchers.Main) {
        seen = ""
        name = ""
        var refused: Int? = null
        var failure: String? = null
        var detour: String? = null
        var detours = 0
        val web = try {
            WebView(context.applicationContext)
        } catch (e: Exception) { // aparelho sem o componente WebView, ou no meio de uma atualização dele
            throw ApiException("O navegador interno do Android não está disponível.")
        }
        try {
            web.settings.javaScriptEnabled = true
            web.settings.userAgentString = NetflixPageRules.desktop(web.settings.userAgentString, "CineRadar/${BuildConfig.VERSION_NAME}")
            web.settings.useWideViewPort = true
            web.settings.domStorageEnabled = true
            web.settings.blockNetworkImage = true
            web.settings.mediaPlaybackRequiresUserGesture = true
            CookieManager.getInstance().setAcceptThirdPartyCookies(web, false)
            web.webViewClient = object : WebViewClient() {
                // Só segue páginas da Netflix. Um endereço de aplicativo (nflx://, intent://…) trocaria a página por um erro.
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (!request.isForMainFrame) return false
                    val url = request.url.toString()
                    val target = NetflixPageRules.follow(url)
                    if (target == url) return false
                    detour = url
                    if (target != null && ++detours <= MAX_DETOURS) view.post { view.loadUrl(target) }
                    return true
                }

                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                    if (request.isForMainFrame && response.statusCode != 404) refused = response.statusCode
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame && error.errorCode != ERROR_UNSUPPORTED_SCHEME) failure = "${error.description} (${error.errorCode})"
                }
            }
            // Fora da tela o navegador teria tamanho zero, e a página pode só montar o que cabe na tela.
            web.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY))
            web.layout(0, 0, WIDTH, HEIGHT)
            web.onResume()
            web.loadUrl(NetflixPageRules.url(netflixId))
            var last: Languages? = null
            var same = 0
            repeat(TRIES) {
                delay(STEP_MS)
                refused?.let { throw NetflixRefusedException(it) }
                failure?.let { throw UnstableException("A página da Netflix não abriu: $it.") }
                val result = web.run(NetflixPageRules.SCRIPT)
                NetflixPageRules.name(result)?.let { name = it }
                val languages = NetflixPageRules.parse(result)
                if (languages != null && !languages.partial) return@withContext languages
                // Sem português: a página pode ainda estar carregando. Se a lista não muda mais, é porque ele não existe.
                same = if (languages != null && languages == last) same + 1 else 0
                last = languages ?: last
                if (same >= SETTLED) return@withContext last
                NetflixPageRules.seen(result)?.let { seen = it }
            }
            last?.let { return@withContext it }
            // Em branco não quer dizer "sem áudio": a página nem abriu.
            if (seen.isEmpty() || seen.startsWith("blank")) {
                throw UnstableException("A página da Netflix ficou em branco" + (detour?.let { ": desviou para ${it.take(200)}" } ?: "") + ".")
            }
            null
        } finally {
            web.stopLoading()
            web.destroy()
        }
    }

    /** O WebView devolve o resultado como um texto JSON dentro de outro. */
    private suspend fun WebView.run(script: String): String = suspendCancellableCoroutine { c ->
        evaluateJavascript(script) { r -> if (c.isActive) c.resume(runCatching { Json.decodeFromString<String>(r) }.getOrDefault("")) }
    }

    private companion object {
        const val MAX_DETOURS = 3
        const val WIDTH = 1280
        const val HEIGHT = 8000
        const val STEP_MS = 700L
        const val TRIES = 25
        const val SETTLED = 7 // leituras iguais seguidas, uns 5 segundos
    }
}
