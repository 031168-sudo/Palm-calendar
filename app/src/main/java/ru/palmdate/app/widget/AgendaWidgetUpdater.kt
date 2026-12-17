package ru.palmdate.app.widget

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import ru.palmdate.app.Lang
import ru.palmdate.app.R
import ru.palmdate.app.data.AppDb
import ru.palmdate.app.data.CalendarRepository
import ru.palmdate.app.data.ContactsRepository
import ru.palmdate.app.data.SettingsStore
import ru.palmdate.app.data.ThemeMode
import ru.palmdate.app.data.toJava
import ru.palmdate.app.model.PalmEvent
import ru.palmdate.app.str
import ru.palmdate.app.time.atStartOfDay
import ru.palmdate.app.time.isAfter
import ru.palmdate.app.time.isBefore
import ru.palmdate.app.time.now
import ru.palmdate.app.time.plusDays
import ru.palmdate.app.time.toLocalDate
import ru.palmdate.app.ui.theme.paletteFor
import java.time.ZoneId
import java.time.format.TextStyle

/** Загрузка событий и обновление всех экземпляров виджета, будильник на полночь/конец события. */
internal object AgendaWidgetUpdater {
    const val ACTION_REFRESH = "ru.palmdate.app.widget.REFRESH"

    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var pendingRefresh: Runnable? = null

    /** Попросить виджет обновиться (с небольшим схлопыванием частых вызовов). */
    fun requestRefresh(context: Context) {
        val app = context.applicationContext
        val run = Runnable {
            synchronized(AgendaWidgetUpdater) { pendingRefresh = null }
            if (hasWidgets(app)) {
                app.sendBroadcast(
                    Intent(app, AgendaWidgetProvider::class.java).setAction(ACTION_REFRESH),
                )
            }
        }
        synchronized(AgendaWidgetUpdater) {
            pendingRefresh?.let { handler.removeCallbacks(it) }
            pendingRefresh = run
            handler.postDelayed(run, 350)
        }
    }

    private fun hasWidgets(context: Context): Boolean =
        AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, AgendaWidgetProvider::class.java)).isNotEmpty()

    /** Перечитать календарь и обновить виджеты (вызывается из BroadcastReceiver). */
    suspend fun update(context: Context, onlyIds: IntArray? = null) {
        val app = context.applicationContext
        Lang.init(app)
        SettingsStore.init(app)
        val manager = AppWidgetManager.getInstance(app)
        val ids = if (onlyIds == null) {
            manager.getAppWidgetIds(ComponentName(app, AgendaWidgetProvider::class.java))
        } else {
            onlyIds.filter { it != AppWidgetManager.INVALID_APPWIDGET_ID }.toIntArray()
        }
        if (ids.isEmpty()) {
            cancelAlarm(app)
            return
        }

        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val settings = SettingsStore.current
        val dark = when (settings.themeMode) {
            ThemeMode.LIGHT -> false
            ThemeMode.DARK -> true
            ThemeMode.SYSTEM ->
                (app.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
        }
        val colors = paletteFor(settings.colorTheme, dark, settings.customColor)
        val hasCalendar = ContextCompat.checkSelfPermission(app, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED

        var events: List<PalmEvent> = emptyList()
        if (hasCalendar) {
            events = runCatching {
                val links = AppDb.get(app).links()
                val contacts = ContactsRepository(app)
                val repo = CalendarRepository(app, links, contacts)
                repo.hiddenCalendars = app.getSharedPreferences("palmdate", Context.MODE_PRIVATE)
                    .getStringSet("hidden_calendars", emptySet()).orEmpty()
                    .mapNotNull { it.toLongOrNull() }.toSet()
                repo.eventsBetween(today, today.plusDays(2))
            }.getOrDefault(emptyList())
        }

        val fontScale = app.resources.configuration.fontScale
        val header = str(R.string.widget_today_header, longDayMonth(today))
        val tomorrowTitle = str(R.string.widget_tomorrow_header, longDayMonth(today.plusDays(1)))
        val emptyText = if (hasCalendar) str(R.string.widget_today_empty) else str(R.string.widget_no_permission)
        val landscape = app.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        for (id in ids) {
            val options = manager.getAppWidgetOptions(id)
            val widthDp = widgetWidthDp(options, landscape)
            val heightDp = widgetHeightDp(options, landscape)
            val plan = if (hasCalendar) {
                planAgenda(
                    today = today,
                    now = now,
                    events = events,
                    availableHeightDp = heightDp - WIDGET_HEADER_DP - WIDGET_CONTENT_PAD_DP,
                    fontScale = fontScale,
                    tomorrowTitle = tomorrowTitle,
                    emptyToday = emptyText,
                )
            } else {
                listOf(AgendaItem.Empty(emptyText))
            }
            val views = renderAgendaWidget(app, plan, colors, header, widthDp, heightDp)
            manager.updateAppWidget(id, views)
        }
        scheduleNext(app, now, events)
    }

    private fun longDayMonth(d: LocalDate): String {
        val locale = Lang.locale
        val month = java.time.Month.of(d.monthNumber).getDisplayName(TextStyle.FULL, locale)
        return if (locale.language == "ru") "${d.dayOfMonth} $month" else "$month ${d.dayOfMonth}"
    }

    private fun widgetWidthDp(options: Bundle, landscape: Boolean): Int {
        val min = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
        val max = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH)
        val v = if (landscape) max.takeIf { it > 0 } ?: min else min.takeIf { it > 0 } ?: max
        return (v.takeIf { it > 0 } ?: 250).coerceIn(120, 700)
    }

    private fun widgetHeightDp(options: Bundle, landscape: Boolean): Int {
        val min = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
        val max = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
        val v = if (landscape) min.takeIf { it > 0 } ?: max else max.takeIf { it > 0 } ?: min
        return (v.takeIf { it > 0 } ?: 250).coerceIn(120, 800)
    }

    /** Следующее обновление — в полночь или когда закончится ближайшее сегодняшнее событие. */
    private fun scheduleNext(context: Context, now: LocalDateTime, events: List<PalmEvent>) {
        val today = now.toLocalDate()
        var next = today.plusDays(1).atStartOfDay()
        for (e in events) {
            if (e.allDay || today !in e.days()) continue
            if (e.end.isAfter(now) && e.end.toLocalDate() == today && e.end.isBefore(next)) next = e.end
        }
        val millis = next.toJava().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val at = maxOf(millis, System.currentTimeMillis() + 1000L)
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = refreshPendingIntent(context)
        am.cancel(pi)
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    fun cancelAlarm(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(refreshPendingIntent(context))
    }

    private fun refreshPendingIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context.applicationContext,
            2002,
            Intent(context.applicationContext, AgendaWidgetProvider::class.java)
                .setAction(ACTION_REFRESH),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}
