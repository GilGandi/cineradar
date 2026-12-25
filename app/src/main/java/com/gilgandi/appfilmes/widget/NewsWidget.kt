package com.gilgandi.appfilmes.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.gilgandi.appfilmes.MainActivity
import com.gilgandi.appfilmes.R
import com.gilgandi.appfilmes.data.AudioRepository
import com.gilgandi.appfilmes.data.ReleaseFeed
import com.gilgandi.appfilmes.data.ReleasesRepository
import com.gilgandi.appfilmes.data.Title
import com.gilgandi.appfilmes.ui.dayLabel
import com.gilgandi.appfilmes.ui.formatScore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate

/** Estreias do último dia com novidade, na tela inicial. */
class NewsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending: PendingResult? = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                draw(context, manager, ids) // na hora, com a cópia do aparelho
                // Quem carrega a lista já redesenha o widget. O Android dá uns 10 segundos.
                withTimeoutOrNull(8_000) { runCatching { ReleasesRepository(context).load(force = false) } }
            } finally {
                pending?.finish()
            }
        }
    }

    companion object {
        private val ROWS = listOf(R.id.widget_row1, R.id.widget_row2, R.id.widget_row3, R.id.widget_row4, R.id.widget_row5)

        /** Redesenha todos, sem buscar nada. */
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, NewsWidget::class.java))
            if (ids.isNotEmpty()) draw(context, manager, ids)
        }

        /** O dia mais recente com estreias, na ordem do app. */
        private fun latest(items: List<Title>): Pair<String, List<Title>>? =
            items.filter { it.episodeAt == null && it.newsAt != null }.groupBy { it.newsAt!! }.maxByOrNull { it.key }
                ?.let { it.key to it.value.sortedWith(ReleaseFeed.arrivalOrder) }

        private fun draw(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val views = views(context, ReleasesRepository(context).readCache()?.releases?.items.orEmpty().map(AudioRepository(context)::apply))
            ids.forEach { manager.updateAppWidget(it, views) }
        }

        internal fun views(context: Context, items: List<Title>): RemoteViews {
            val latest = latest(items)
            val views = RemoteViews(context.packageName, R.layout.widget_news)
            views.setTextViewText(
                R.id.widget_title,
                latest?.let { (day, list) -> "Estreias · ${dayLabel(day, LocalDate.now())} · ${list.size}" } ?: "PlayRadar",
            )
            views.setOnClickPendingIntent(R.id.widget_root, open(context, 0, null))
            ROWS.forEachIndexed { i, row ->
                val t = latest?.second?.getOrNull(i)
                views.setViewVisibility(row, if (t == null) View.GONE else View.VISIBLE)
                if (t != null) {
                    views.setTextViewText(row, line(t))
                    views.setOnClickPendingIntent(row, open(context, i + 1, t))
                }
            }
            views.setViewVisibility(R.id.widget_empty, if (latest == null) View.VISIBLE else View.GONE)
            return views
        }

        private fun line(t: Title): String {
            val season = t.season?.takeIf { it > 1 }?.let { " T$it" }.orEmpty()
            val where = if (t.paidOnly) "aluguel ou compra" else t.platforms.firstOrNull()?.name
            return listOfNotNull(t.title + season, t.imdbScore?.let { "★ " + formatScore(it) }, where).joinToString(" · ")
        }

        private fun open(context: Context, code: Int, t: Title?): PendingIntent {
            val intent = Intent(context, MainActivity::class.java)
                .setAction("widget$code") // sem isso os toques das linhas se misturam com os das notificações
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (t != null) intent.putExtra(MainActivity.EXTRA_ID, t.detailsId).putExtra(MainActivity.EXTRA_TITLE, t.title)
            return PendingIntent.getActivity(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
    }
}
