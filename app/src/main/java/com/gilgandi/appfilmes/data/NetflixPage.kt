package com.gilgandi.appfilmes.data

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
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
    /** Nulo = a página abriu, mas não informa o áudio. */
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun read(netflixId: String): Languages? = withContext(Dispatchers.Main) {
        var refused: Int? = null
        var failure: String? = null
        val web = try {
            WebView(context.applicationContext)
        } catch (e: Exception) { // aparelho sem o componente WebView, ou no meio de uma atualização dele
            throw ApiException("O navegador interno do Android não está disponível.")
        }
        try {
            web.settings.javaScriptEnabled = true
            web.settings.domStorageEnabled = true
            web.settings.blockNetworkImage = true
            web.settings.mediaPlaybackRequiresUserGesture = true
            CookieManager.getInstance().setAcceptThirdPartyCookies(web, false)
            web.webViewClient = object : WebViewClient() {
                // No celular a página tenta abrir o app da Netflix (nflx://, intent://www.netflix.com/…). Seguir esse endereço
                // troca a página por um erro, então só passa o que é página da Netflix mesmo.
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    request.url.scheme != "https" || request.url.host?.let { it == "netflix.com" || it.endsWith(".netflix.com") } != true

                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                    if (request.isForMainFrame && response.statusCode != 404) refused = response.statusCode
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame && error.errorCode != ERROR_UNSUPPORTED_SCHEME) failure = "${error.description} (${error.errorCode})"
                }
            }
            web.loadUrl(NetflixPageRules.url(netflixId))
            repeat(TRIES) {
                delay(STEP_MS)
                refused?.let { throw NetflixRefusedException(it) }
                failure?.let { throw UnstableException("A página da Netflix não abriu: $it.") }
                NetflixPageRules.parse(web.run(NetflixPageRules.SCRIPT))?.let { return@withContext it }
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
        const val STEP_MS = 700L
        const val TRIES = 25
    }
}
