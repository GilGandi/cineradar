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
import com.gilgandi.appfilmes.data.JustWatchApi
import com.gilgandi.appfilmes.data.Kind
import com.gilgandi.appfilmes.data.ReleaseFeed
import com.gilgandi.appfilmes.data.ReleasesRepository
import com.gilgandi.appfilmes.data.SavedRepository
import com.gilgandi.appfilmes.data.Title
import kotlinx.coroutines.CancellationException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Notificação diária com as novidades do dia. */
object DailyNotification {
    private const val WORK = "novidades-do-dia"
    private const val CHANNEL = "novidades"
    private const val ID = 1
    private const val MAX_LINES = 15
    private val TIME: LocalTime = LocalTime.of(19, 0)

    fun allowed(context: Context): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    /** Agenda a próxima: hoje às 19h (ou já, se passou da hora e a de hoje não saiu); senão, amanhã. */
    fun schedule(context: Context) {
        val today = LocalDate.now()
        val doneToday = NotifiedStore(context).lastDay == today
        val next = (if (doneToday) today.plusDays(1) else today).atTime(TIME)
        val at = maxOf(next, LocalDateTime.now()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val work = PeriodicWorkRequestBuilder<DailyWorker>(1, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setNextScheduleTimeOverride(at) // sem isso o horário vai atrasando um pouco a cada dia
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, work)
    }

    @SuppressLint("MissingPermission") // conferido em allowed()
    fun show(context: Context, items: List<Title>) {
        val manager = NotificationManagerCompat.from(context)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Novidades do dia", NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val ordered = items.sortedBy { if (it.kind == Kind.MOVIE) 2 else if (it.season == 1) 1 else 0 }
        val lines = ordered.take(MAX_LINES).map(::line) +
            listOfNotNull((ordered.size - MAX_LINES).takeIf { it > 0 }?.let { "e mais $it no app" })
        manager.notify(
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

    private fun summary(items: List<Title>): String {
        fun count(n: Int, one: String, many: String) = if (n == 0) null else "$n ${if (n == 1) one else many}"
        return listOfNotNull(
            count(items.count { it.kind != Kind.MOVIE && it.season != 1 }, "temporada nova", "temporadas novas"),
            count(items.count { it.kind != Kind.MOVIE && it.season == 1 }, "série nova", "séries novas"),
            count(items.count { it.kind == Kind.MOVIE }, "filme dublado", "filmes dublados"),
        ).joinToString(", ")
    }

    private fun line(t: Title): String {
        val what = when {
            t.kind == Kind.MOVIE -> "Filme"
            t.season == 1 -> "Série nova"
            else -> "Temporada ${t.season ?: "nova"}"
        }
        val where = t.platforms.take(2).joinToString { it.name }.ifEmpty { t.paidOnly.orEmpty() }
        return "$what: ${t.title}" + if (where.isEmpty()) "" else " ($where)"
    }
}

/** O que já foi avisado, para nada se repetir de um dia para o outro. */
class NotifiedStore(context: Context) {
    private val prefs = context.getSharedPreferences("notificacoes", Context.MODE_PRIVATE)

    val lastDay: LocalDate? get() = prefs.getString("dia", null)?.let(LocalDate::parse)

    /** Até que dia iam os dados do último aviso. */
    val dataUntil: LocalDate? get() = prefs.getString("dados_ate", null)?.let(LocalDate::parse) ?: lastDay

    private val entries: Set<String> get() = prefs.getStringSet("avisados", null).orEmpty() // "yyyy-MM-dd|id"
    val ids: Set<String> get() = entries.map { it.substringAfter('|') }.toSet()

    fun done(day: LocalDate, dataUntil: LocalDate, items: List<Title>) {
        val keepFrom = day.minusDays(60).toString()
        prefs.edit()
            .putString("dia", day.toString())
            .putString("dados_ate", dataUntil.toString())
            .putStringSet("avisados", entries.filter { it >= keepFrom }.toSet() + items.map { "$day|${it.jwId}" })
            .apply()
    }
}

class DailyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        // Sem permissão não marca nada como avisado; o app agenda de novo quando ela for dada.
        if (!DailyNotification.allowed(context)) return Result.success()
        val today = LocalDate.now()
        val cache = try {
            ReleasesRepository(context, JustWatchApi()).load(force = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.retry()
        }
        val dataUntil = cache.syncedThrough?.let(LocalDate::parse) ?: return Result.retry()
        if (dataUntil < today.minusDays(1)) return Result.retry() // faltou baixar algum dia
        val store = NotifiedStore(context)
        // Desde os últimos dados avisados: pega o que entrou depois das 19h, dias com o celular
        // desligado e dias em que a lista do repositório atrasou.
        val since = maxOf(store.dataUntil ?: today, today.minusDays(7))
        val saved = SavedRepository(context).load().map { it.title.detailsId }.toSet()
        val items = ReleaseFeed.toNotify(cache.items, saved, since.toString(), store.ids)
        if (items.isNotEmpty()) DailyNotification.show(context, items)
        store.done(today, dataUntil, items)
        DailyNotification.schedule(context)
        return Result.success()
    }
}
