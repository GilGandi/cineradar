package com.gilgandi.appfilmes.coletor

import com.gilgandi.appfilmes.data.CheckedPrices
import com.gilgandi.appfilmes.data.DailyCache
import com.gilgandi.appfilmes.data.DubWiki
import com.gilgandi.appfilmes.data.DubsFile
import com.gilgandi.appfilmes.data.JustWatchApi
import com.gilgandi.appfilmes.data.NewsFile
import com.gilgandi.appfilmes.data.PlanPrices
import com.gilgandi.appfilmes.data.PlansFile
import com.gilgandi.appfilmes.data.ReleaseFeed
import com.gilgandi.appfilmes.data.ReleaseFetcher
import com.gilgandi.appfilmes.data.UpcomingFile
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * Atualiza, na pasta recebida, os arquivos do ramo "dados":
 * - lancamentos.json: a lista que o app mostra;
 * - avisos.json: chegadas, dublagens e preços de títulos de qualquer ano, para os salvos;
 * - embreve.json: estreias com dia marcado;
 * - planos.json: preço mensal sem anúncios de cada plataforma, para o custo dos lançamentos, uma vez por mês;
 * - dublagens.json: títulos da Netflix que a Dublagem Wiki confirma como dublados;
 * - chegadas.json: a primeira data de chegada de cada título, guardada por mais de um ano.
 */
fun main(args: Array<String>) = runBlocking {
    val dir = File(args.firstOrNull() ?: error("Informe a pasta dos dados.")).apply { mkdirs() }
    val listFile = File(dir, "lancamentos.json")
    val arrivalsFile = File(dir, "chegadas.json")
    val json = Json { ignoreUnknownKeys = true }
    val newsFile = File(dir, "avisos.json")
    val upcomingFile = File(dir, "embreve.json")
    val plansFile = File(dir, "planos.json")
    val dubsFile = File(dir, "dublagens.json")
    val version = ReleaseFetcher.CACHE_VERSION
    val pretty = Json { prettyPrint = true }
    val arrivalsType = MapSerializer(String.serializer(), String.serializer())

    val today = LocalDate.now(ZoneId.of("America/Sao_Paulo"))
    // Arquivo estragado deve parar aqui, e não apagar as datas já guardadas.
    val arrivals = if (arrivalsFile.exists()) json.decodeFromString(arrivalsType, arrivalsFile.readText()) else emptyMap()
    val previous = if (listFile.exists()) json.decodeFromString(DailyCache.serializer(), listFile.readText())
        .takeIf { it.version == version } else null
    val news = if (newsFile.exists()) json.decodeFromString(NewsFile.serializer(), newsFile.readText())
        .takeIf { it.version == version }?.events.orEmpty() else emptyList()

    val jw = JustWatchApi(patience = 2 * 60_000) // depois disso, publica o que veio e continua na próxima execução
    // Primeiro, porque são poucos pedidos. Se falharem, ficam as estreias publicadas antes.
    val upcoming = runCatching { jw.upcoming(today.toString()) }
    // Uma vez por mês, ou quando a conferência à mão (precos.json) mudar.
    val checked = json.decodeFromString(CheckedPrices.serializer(), CheckedPrices::class.java.getResource("/precos.json")!!.readText())
    val oldPlans = runCatching { json.decodeFromString(PlansFile.serializer(), plansFile.readText()) }.getOrNull()?.takeIf { it.version == version }
    val plans = if (!PlanPrices.isDue(oldPlans, checked, System.currentTimeMillis())) null
    else runCatching { PlanPrices(jw).fetch(checked, version, today, log = ::println, warn = { println("::warning::Preço não conferido na App Store. $it") }) }
    val (updated, events) = ReleaseFetcher(jw).update(previous, today, arrivals, news)
    // Dublagem na Netflix. Se a wiki ou os populares falharem, vale o que já se sabia.
    val oldDubs = runCatching { json.decodeFromString(DubsFile.serializer(), dubsFile.readText()) }.getOrDefault(DubsFile())
    val charts = if (oldDubs.chartsAt == today.toString()) null else runCatching {
        listOf("MOVIE", "SHOW").flatMap { type -> listOf("DAILY", "WEEKLY", "MONTHLY").flatMap { span -> jw.chart(type, span).entries.map { it.title } } }
    }.onFailure { println("::warning::Populares não conferidos na Dublagem Wiki: ${it.message}") }.getOrNull()
    // Antes da estreia o título ainda não tem oferta: vale a plataforma anunciada.
    val soon = upcoming.getOrDefault(emptyList()).map { it.title.copy(offers = it.where) }
    // É um complemento: nada aqui pode impedir a lista de sair.
    val dubs = runCatching { DubWiki().update(oldDubs, updated.items + soon + charts.orEmpty(), today) {
        println("::warning::Dublagens da Netflix não atualizadas: ${it.message}")
    } }.getOrElse { println("::warning::Dublagens da Netflix não atualizadas: $it"); oldDubs }
        .let { if (charts != null) it.copy(chartsAt = today.toString()) else it }
    dubsFile.writeText(pretty.encodeToString(DubsFile.serializer(), dubs))
    println("${dubs.pages.size} de ${dubs.checked.size} títulos da Netflix confirmados pela Dublagem Wiki.")

    val known = ReleaseFeed.rememberArrivals(arrivals, updated.items, today)
    listFile.writeText(json.encodeToString(DailyCache.serializer(), updated))
    arrivalsFile.writeText(pretty.encodeToString(arrivalsType, known))
    newsFile.writeText(json.encodeToString(NewsFile.serializer(), NewsFile(version, updated.loadedAt, events)))
    upcoming
        .onSuccess { upcomingFile.writeText(json.encodeToString(UpcomingFile.serializer(), UpcomingFile(version, updated.loadedAt, it.map { u -> u.copy(dubbed = u.dubbed || u.where.any { o -> o.isNetflix } && u.title.detailsId in dubs.pages) }))) }
        .onFailure { println("::warning::Estreias futuras não atualizadas: ${it.message}") }
    plans
        ?.onSuccess { file ->
            plansFile.writeText(json.encodeToString(PlansFile.serializer(), file))
            println("Assinaturas: " + file.plans.filter { it.checkedAt != null }.joinToString { "${it.name} ${it.price} (${it.checkedAt})" })
        }
        ?.onFailure { println("::warning::Preços das assinaturas não atualizados: ${it.message}") }
    println("${events.size} avisos. " + "${updated.items.size} lançamentos, ${known.size} datas de chegada" + if (updated.day.isEmpty()) " (faltaram ${updated.pending.size} dias)" else "")
}
