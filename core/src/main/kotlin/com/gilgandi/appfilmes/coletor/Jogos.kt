package com.gilgandi.appfilmes.coletor

import com.gilgandi.appfilmes.games.GameCollector
import com.gilgandi.appfilmes.games.GameDetails
import com.gilgandi.appfilmes.games.GameMemory
import com.gilgandi.appfilmes.games.GameRules
import com.gilgandi.appfilmes.games.GamesFile
import com.gilgandi.appfilmes.games.XboxStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * Atualiza, na pasta recebida, os arquivos do ramo "dados-jogos":
 * - jogos.json: a lista que o app mostra;
 * - detalhes/N.json: descrição, imagens e recursos de cada jogo, em vários arquivos para o app baixar só um;
 * - jogos-memoria.json: idioma, dublagem e menor preço, guardados mesmo quando o jogo sai da lista.
 */
object Jogos {
    @JvmStatic
    fun main(args: Array<String>) = runBlocking {
        val dir = File(args.firstOrNull() ?: error("Informe a pasta dos dados.")).apply { mkdirs() }
        val json = Json { ignoreUnknownKeys = true }
        val pretty = Json { prettyPrint = true; prettyPrintIndent = " " } // uma linha por campo: o git guarda só o que mudou
        val listFile = File(dir, "jogos.json")
        val memoryFile = File(dir, "jogos-memoria.json")
        val detailsDir = File(dir, "detalhes").apply { mkdirs() }
        val memoryType = MapSerializer(String.serializer(), GameMemory.serializer())
        val detailsType = MapSerializer(String.serializer(), GameDetails.serializer())

        val today = LocalDate.now(ZoneId.of("America/Sao_Paulo"))
        // Arquivo estragado deve parar aqui, e não apagar o que já foi descoberto.
        val memory = if (memoryFile.exists()) json.decodeFromString(memoryType, memoryFile.readText()) else emptyMap()
        val old = if (listFile.exists()) json.decodeFromString(GamesFile.serializer(), listFile.readText()).takeIf { it.version == GamesFile.VERSION } else null
        val details = detailsDir.listFiles { f -> f.extension == "json" }.orEmpty().fold(emptyMap<String, GameDetails>()) { all, f -> all + json.decodeFromString(detailsType, f.readText()) }

        val result = GameCollector(XboxStore(), log = ::println, warn = { println("::warning::$it") }).update(old, memory, details, today)

        listFile.writeText(json.encodeToString(GamesFile.serializer(), result.file))
        memoryFile.writeText(pretty.encodeToString(memoryType, result.memory))
        val shards = result.details.entries.groupBy { GameRules.shard(it.key) }
        repeat(GameRules.SHARDS) { n ->
            File(detailsDir, "$n.json").writeText(pretty.encodeToString(detailsType, shards[n].orEmpty().associate { it.key to it.value }.toSortedMap()))
        }
    }
}
