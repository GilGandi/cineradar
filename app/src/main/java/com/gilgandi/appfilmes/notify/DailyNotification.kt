package com.gilgandi.appfilmes.notify

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.gilgandi.appfilmes.MainActivity
import com.gilgandi.appfilmes.R
import com.gilgandi.appfilmes.data.AudioRepository
import com.gilgandi.appfilmes.data.GamesRepository
import com.gilgandi.appfilmes.data.Kind
import com.gilgandi.appfilmes.data.NewsEvent
import com.gilgandi.appfilmes.data.NewsKind
import com.gilgandi.appfilmes.data.PAID_TYPES
import com.gilgandi.appfilmes.data.Prefs
import com.gilgandi.appfilmes.data.ReleaseFeed
import com.gilgandi.appfilmes.data.ReleasesRepository
import com.gilgandi.appfilmes.data.SavedRepository
import com.gilgandi.appfilmes.data.Title
import com.gilgandi.appfilmes.data.brands
import com.gilgandi.appfilmes.games.Game
import com.gilgandi.appfilmes.games.GameGroup
import com.gilgandi.appfilmes.games.GameRules
import com.gilgandi.appfilmes.games.Portuguese
import com.gilgandi.appfilmes.notify.DailyNotification.Option
import com.gilgandi.appfilmes.ui.formatIsoDate
import com.gilgandi.appfilmes.ui.formatPrice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Notificação diária com as novidades do dia. */
object DailyNotification {
    private const val WORK = "novidades-do-dia"
    private const val CHANNEL = "novidades"
    private const val CHANNEL_SAVED = "salvos"
    private const val ID = 1
    private const val ID_PASS = 2
    private const val MAX_LINES = 15

    fun allowed(context: Context): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    /** O que pode ser ligado e desligado em Configurações. */
    enum class Option(val label: String, val detail: String, val default: Boolean) {
        ALL("Receber notificações", "Uma vez por dia, só quando houver novidade", true),
        MOVIES("Filmes novos", "Dublados que estrearam nos últimos 6 meses", true),
        SHOWS("Séries novas", "Dubladas, primeira temporada", true),
        GAME_PASS("Game Pass", "Jogos que entraram no catálogo", true),
        SAVED("Títulos salvos", "Chegou ao streaming, ganhou dublagem ou temporada", true),
        PRICES("Preço dos salvos", "Aluguel ou compra ficou mais barato", true),
        NATIONAL("Incluir nacionais", "Filmes, séries e especiais brasileiros novos", false),
        ANY_AUDIO("Incluir legendados", "Nos filmes e séries novos. Os salvos avisam sempre", false),
    }

    fun isOn(context: Context, o: Option): Boolean = NotifiedStore(context).isOn(o)

    fun set(context: Context, o: Option, on: Boolean) {
        NotifiedStore(context).set(o, on)
        if (o != Option.ALL) return
        if (!on) WorkManager.getInstance(context).cancelUniqueWork(WORK) else if (allowed(context)) schedule(context)
    }

    fun time(context: Context): LocalTime = NotifiedStore(context).time

    /** Troca a hora e reagenda. Se ela já passou hoje, a próxima é amanhã. Devolve o texto para mostrar à pessoa. */
    fun setTime(context: Context, time: LocalTime): String {
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val isToday = time > now.toLocalTime()
        NotifiedStore(context).setTime(time, nextDay = if (isToday) today else today.plusDays(1))
        val hour = "%02d:%02d".format(time.hour, time.minute)
        if (!allowed(context)) return "Hora salva: $hour. Falta permitir as notificações."
        if (!isOn(context, Option.ALL)) return "Hora salva: $hour. As notificações estão desligadas."
        schedule(context)
        return "Próxima notificação: ${if (isToday) "hoje" else "amanhã"} às $hour"
    }

    /** Agenda a próxima no dia e hora guardados, ou já, se a hora passou sem ela sair. */
    fun schedule(context: Context) {
        val store = NotifiedStore(context)
        if (!store.isOn(Option.ALL)) return
        val next = maxOf(store.nextDay, LocalDate.now()).atTime(store.time)
        val at = maxOf(next, LocalDateTime.now()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val work = PeriodicWorkRequestBuilder<DailyWorker>(1, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setNextScheduleTimeOverride(at) // sem isso o horário vai atrasando um pouco a cada dia
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, work)
    }

    /** Abre o app nos títulos anunciados, ou direto em um deles. */
    private fun open(context: Context, code: Int, fill: Intent.() -> Unit): PendingIntent = PendingIntent.getActivity(
        context, code,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).apply(fill),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun openTitle(context: Context, code: Int, id: String, title: String) = open(context, code) {
        putExtra(MainActivity.EXTRA_ID, id)
        putExtra(MainActivity.EXTRA_TITLE, title)
    }

    private fun createChannels(context: Context) = NotificationManagerCompat.from(context).createNotificationChannels(
        listOf(
            NotificationChannel(CHANNEL, "Novidades do dia", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(CHANNEL_SAVED, "Títulos salvos e lembretes", NotificationManager.IMPORTANCE_DEFAULT),
        ),
    )

    /** Um aviso por título salvo ou lembrete: tocar abre o título. */
    @SuppressLint("MissingPermission") // conferido em allowed()
    fun showTitle(context: Context, id: String, title: String, text: String) {
        createChannels(context)
        NotificationManagerCompat.from(context).notify(
            id, ID,
            NotificationCompat.Builder(context, CHANNEL_SAVED)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(openTitle(context, id.hashCode(), id, title))
                .setAutoCancel(true)
                .build(),
        )
    }

    fun describe(e: NewsEvent): String {
        val offers = e.offers.filter { if (e.kind == NewsKind.RENT) it.monetization in PAID_TYPES else it.isStreaming }
        val where = brands(offers.ifEmpty { e.offers }).take(2).joinToString(" e ") { it.name }
        val at = if (where.isEmpty()) "" else ": $where"
        return when (e.kind) {
            NewsKind.STREAMING -> "Chegou ao streaming$at"
            NewsKind.RENT -> "Já dá para alugar ou comprar$at"
            NewsKind.SEASON -> "Temporada ${e.season ?: "nova"} chegou$at"
            NewsKind.DUBBED -> "Ganhou dublagem em português$at"
            NewsKind.PRICE -> "Ficou mais barato, de ${formatPrice(e.oldPrice ?: 0.0)} por ${formatPrice(e.price ?: 0.0)}$at"
        }
    }

    @SuppressLint("MissingPermission") // conferido em allowed()
    fun show(context: Context, items: List<Title>) {
        createChannels(context)
        val open = items.singleOrNull()?.let { openTitle(context, 0, it.detailsId, it.title) }
            ?: open(context, 0) { putExtra(MainActivity.EXTRA_IDS, items.map { it.jwId }.toTypedArray()) }
        val ordered = items.sortedBy { if (it.kind == Kind.MOVIE) 2 else if (it.season == 1) 1 else 0 }
        val lines = ordered.take(MAX_LINES).map(::line) +
            listOfNotNull((ordered.size - MAX_LINES).takeIf { it > 0 }?.let { "e mais $it no app" })
        NotificationManagerCompat.from(context).notify(
            ID,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(summary(items))
                .setContentText(ordered.joinToString { it.title })
                .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    /** Os jogos que entraram no Game Pass, num aviso separado do de filmes e séries. */
    @SuppressLint("MissingPermission") // conferido em allowed()
    fun showPass(context: Context, groups: List<GameGroup>) {
        createChannels(context)
        val only = groups.singleOrNull()?.main
        val open = if (only != null) openTitle(context, ID_PASS, MainActivity.GAME + only.id, only.title)
        else open(context, ID_PASS) { putExtra(MainActivity.EXTRA_PASS, true) }
        val lines = groups.take(MAX_LINES).map { passLine(it.main) } +
            listOfNotNull((groups.size - MAX_LINES).takeIf { it > 0 }?.let { "e mais $it no app" })
        NotificationManagerCompat.from(context).notify(
            ID_PASS,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(if (only != null) "1 jogo entrou no Game Pass" else "${groups.size} jogos entraram no Game Pass")
                .setContentText(groups.joinToString { it.main.title })
                .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    /** "The Precinct (Premium, Ultimate), legendado". Sem informação de idioma, não diz nada. */
    private fun passLine(g: Game): String {
        val language = when {
            g.dubbed -> ", dublado"
            g.portuguese == Portuguese.SUBTITLES -> ", legendado"
            g.portuguese == Portuguese.MENUS -> ", menus em português"
            else -> ""
        }
        return "${g.title} (${g.passes.joinToString { it.label }})$language"
    }

    private fun summary(items: List<Title>): String {
        fun count(n: Int, one: String, many: String) = if (n == 0) null else "$n ${if (n == 1) one else many}"
        return listOfNotNull(
            count(items.count { it.kind != Kind.MOVIE && it.season != 1 }, "temporada nova", "temporadas novas"),
            count(items.count { it.kind != Kind.MOVIE && it.season == 1 }, "série nova", "séries novas"),
            count(items.count { it.kind == Kind.MOVIE }, "filme novo", "filmes novos"),
        ).joinToString(", ")
    }

    private fun line(t: Title): String {
        val what = when {
            t.kind == Kind.MOVIE -> "Filme"
            t.season == 1 -> "Série nova"
            else -> "Temporada ${t.season ?: "nova"}"
        }
        val where = if (t.paidOnly) "aluguel ou compra" else t.platforms.take(2).joinToString { it.name }
        return "$what: ${t.title}" + if (where.isEmpty()) "" else " ($where)"
    }
}

/** O que já foi avisado, para nada se repetir de um dia para o outro. */
class NotifiedStore(context: Context) {
    private val prefs = context.getSharedPreferences("notificacoes", Context.MODE_PRIVATE)

    private val lastDay: LocalDate? get() = prefs.getString("dia", null)?.let(LocalDate::parse)

    fun isOn(o: Option): Boolean = prefs.getBoolean("op_${o.name}", o.default)
    fun set(o: Option, on: Boolean) = prefs.edit().putBoolean("op_${o.name}", on).apply()

    /** Hora escolhida nas configurações. */
    val time: LocalTime get() = LocalTime.ofSecondOfDay(prefs.getInt("hora", DEFAULT_MINUTES) * 60L)

    /** Dia da próxima notificação. */
    val nextDay: LocalDate
        get() = prefs.getString("proxima", null)?.let(LocalDate::parse) ?: lastDay?.plusDays(1) ?: LocalDate.now()

    fun setTime(time: LocalTime, nextDay: LocalDate) {
        prefs.edit().putInt("hora", time.hour * 60 + time.minute).putString("proxima", nextDay.toString()).apply()
    }

    /** Até que dia iam os dados do último aviso. */
    val dataUntil: LocalDate? get() = prefs.getString("dados_ate", null)?.let(LocalDate::parse) ?: lastDay

    private val entries: Set<String> get() = prefs.getStringSet("avisados", null).orEmpty() // "yyyy-MM-dd|id"
    val ids: Set<String> get() = entries.map { it.substringAfter('|') }.toSet()

    fun done(day: LocalDate, dataUntil: LocalDate, keys: List<String>) {
        val keepFrom = day.minusDays(60).toString()
        prefs.edit()
            .putString("dia", day.toString())
            .putString("proxima", day.plusDays(1).toString())
            .putString("dados_ate", dataUntil.toString())
            .putStringSet("avisados", entries.filter { it >= keepFrom }.toSet() + keys.map { "$day|$it" })
            .apply()
    }

    /** Marca avisos que não dependem da lista de filmes e séries, sem mexer na próxima notificação. */
    fun remember(day: LocalDate, keys: List<String>) {
        prefs.edit().putStringSet("avisados", entries + keys.map { "$day|$it" }).apply()
    }

    private companion object {
        const val DEFAULT_MINUTES = 19 * 60
    }
}

class DailyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        val store = NotifiedStore(context)
        // Sem permissão não marca nada como avisado; o app agenda de novo quando ela for dada.
        if (!DailyNotification.allowed(context) || !store.isOn(Option.ALL)) return Result.success()
        val today = LocalDate.now()
        remind(context, today)
        games(context, store, today)
        val data = try {
            ReleasesRepository(context).load(force = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.retry()
        }
        val dataUntil = data.releases.syncedThrough?.let(LocalDate::parse) ?: return Result.retry()
        if (dataUntil < today.minusDays(1)) return Result.retry() // a lista do repositório atrasou
        // Desde os últimos dados avisados: pega o que entrou depois do último aviso, dias com o celular
        // desligado e dias em que a lista do repositório atrasou.
        val since = maxOf(store.dataUntil ?: today, today.minusDays(7)).toString()
        val saved = SavedRepository(context).load().associateBy { it.title.jwId }

        val news = ReleaseFeed.savedNews(data.news, saved.keys, since, store.ids).filter { e ->
            val item = saved.getValue(e.id)
            when (e.kind) {
                NewsKind.PRICE -> store.isOn(Option.PRICES) && !item.watched && item.title.platforms.isEmpty()
                NewsKind.SEASON -> store.isOn(Option.SAVED)
                else -> store.isOn(Option.SAVED) && !item.watched
            }
        }
        // Tudo do mesmo título cabe num aviso só.
        news.groupBy { it.id }.values.forEach { list ->
            val text = list.map(DailyNotification::describe).distinct().joinToString("\n")
            DailyNotification.showTitle(context, list.first().id, list.first().title, text)
        }

        val audio = AudioRepository(context)
        audio.readSite(data.releases.items)
        audio.update(data.releases.items.filter { (it.newsAt ?: "") >= since }) // o áudio decide o que é avisado
        val items = ReleaseFeed.toNotify(data.releases.items.map(audio::apply), saved.keys, since, store.ids, store.isOn(Option.ANY_AUDIO), store.isOn(Option.NATIONAL))
            .filter { store.isOn(if (it.kind == Kind.MOVIE) Option.MOVIES else Option.SHOWS) }
        if (items.isNotEmpty()) DailyNotification.show(context, items)

        store.done(today, dataUntil, items.map { it.jwId } + news.map { it.key })
        // Adianta a leitura dos lançamentos anteriores, com o aviso já dado. O que não couber fica para depois.
        withTimeoutOrNull(RECENT_MS) { audio.readRecent(data.releases.items) }
        DailyNotification.schedule(context)
        return Result.success()
    }

    private companion object {
        const val RECENT_MS = 2 * 60 * 1000L
    }

    /** Avisos de jogos. A lista é relida antes, porque as datas mudam; se falhar, os lembretes usam a guardada e o Game Pass espera. */
    private suspend fun games(context: Context, store: NotifiedStore, today: LocalDate) {
        val pass = store.isOn(Option.GAME_PASS)
        if (!pass && Prefs(context).gameReminders.isEmpty()) return
        val file = try {
            GamesRepository(context).load(force = true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        remindGames(context, today)
        if (!pass || file == null) return
        val groups = GameRules.passToNotify(file.games, today, store.ids)
        if (groups.isEmpty()) return
        DailyNotification.showPass(context, groups)
        store.remember(today, groups.flatMap { it.all }.map(GameRules::passKey))
    }

    /** Jogos com lembrete que já saíram. */
    private fun remindGames(context: Context, today: LocalDate) {
        val prefs = Prefs(context)
        val all = prefs.gameReminders
        val due = all.filterValues { !it.upcoming || it.released?.let { day -> day <= today.toString() } == true }
        due.values.forEach { g ->
            val day = if (g.released == null || g.released == today.toString()) "Sai hoje" else "Saiu em ${formatIsoDate(g.released)}"
            val where = if (g.passes.isNotEmpty() || g.passSoon) "no Game Pass" else g.price?.let { if (g.free) "grátis" else formatPrice(it) }
            DailyNotification.showTitle(context, MainActivity.GAME + g.id, g.title, listOfNotNull(day, where).joinToString(": "))
        }
        if (due.isNotEmpty()) prefs.gameReminders = all - due.keys
    }

    /** Lembretes de "Em breve" cujo dia chegou. Vêm antes da lista: não dependem dela. */
    private fun remind(context: Context, today: LocalDate) {
        val prefs = Prefs(context)
        val all = prefs.reminders
        val due = all.filterValues { it.day <= today.toString() }
        due.values.forEach { u ->
            val season = u.title.season?.let { "Temporada $it" } ?: "Estreia"
            val day = if (u.day == today.toString()) "hoje" else "em ${formatIsoDate(u.day)}"
            val where = brands(u.where).joinToString(" e ") { it.name }.ifEmpty { "nos cinemas" }
            DailyNotification.showTitle(context, u.title.detailsId, u.title.title, "$season $day: $where")
        }
        if (due.isNotEmpty()) prefs.reminders = all - due.keys
    }
}
