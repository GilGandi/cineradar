package com.gilgandi.appfilmes.data

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JustWatchApiTest {
    private var calls = 0

    /** Servidor de mentira que recusa os primeiros [refusals] pedidos por excesso. */
    private fun client(refusals: Int) = OkHttpClient.Builder().addInterceptor { chain ->
        val busy = ++calls <= refusals
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(if (busy) 429 else 200).message("")
            .body((if (busy) "" else """{"data":{"newTitles":{"edges":[],"pageInfo":{"hasNextPage":false}}}}""").toResponseBody("application/json".toMediaType()))
            .build()
    }.build()

    @Test fun `coletor espera e tenta de novo quando o JustWatch recusa por excesso`() = runBlocking {
        assertEquals(emptyList<Upcoming>(), JustWatchApi(client(2), patience = 10_000, firstWait = 1).upcoming("2026-12-22"))
        assertEquals(3, calls)
    }

    @Test fun `sem espera, a recusa vira erro na hora`() = runBlocking {
        val result = runCatching { JustWatchApi(client(1)).upcoming("2026-12-22") }
        assertTrue(result.exceptionOrNull() is ApiException)
        assertEquals(1, calls)
    }
}
