package com.gilgandi.appfilmes.coletor

import com.gilgandi.appfilmes.data.DailyCache
import com.gilgandi.appfilmes.data.JustWatchApi
import com.gilgandi.appfilmes.data.ReleaseFeed
import com.gilgandi.appfilmes.data.ReleaseFetcher
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * Atualiza, na pasta recebida, os dois arquivos do ramo "dados":
 * - lancamentos.json: a lista que o app mostra;
 * - chegadas.json: a primeira data de chegada de cada título, guardada por mais de um ano.
 */
fun main(args: Array<String>) = runBlocking {
    val dir = File(args.firstOrNull() ?: error("Informe a pasta dos dados.")).apply { mkdirs() }
    val listFile = File(dir, "lancamentos.json")
    val arrivalsFile = File(dir, "chegadas.json")
    val json = Json { ignoreUnknownKeys = true }
    val pretty = Json { prettyPrint = true }
    val arrivalsType = MapSerializer(String.serializer(), String.serializer())

    val today = LocalDate.now(ZoneId.of("America/Sao_Paulo"))
    // Arquivo estragado deve parar aqui, e não apagar as datas já guardadas.
    val arrivals = if (arrivalsFile.exists()) json.decodeFromString(arrivalsType, arrivalsFile.readText()) else emptyMap()
    val previous = if (listFile.exists()) json.decodeFromString(DailyCache.serializer(), listFile.readText())
        .takeIf { it.version == ReleaseFetcher.CACHE_VERSION } else null

    val updated = ReleaseFetcher(JustWatchApi()).update(previous, today, arrivals)
    val known = ReleaseFeed.rememberArrivals(arrivals, updated.items, today)
    listFile.writeText(json.encodeToString(DailyCache.serializer(), updated))
    arrivalsFile.writeText(pretty.encodeToString(arrivalsType, known))
    println("${updated.items.size} lançamentos, ${known.size} datas de chegada" + if (updated.day.isEmpty()) " (faltaram dias)" else "")
}
