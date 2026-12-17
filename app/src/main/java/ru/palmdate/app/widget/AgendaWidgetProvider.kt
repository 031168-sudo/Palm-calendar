package ru.palmdate.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Виджет 4×4 «Расписание»: сегодня и, если остаётся место, завтра. */
class AgendaWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            AppWidgetManager.ACTION_APPWIDGET_UPDATE -> {
                refreshAsync(context, intent.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS))
            }
            AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED -> {
                val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                refreshAsync(context, if (id != AppWidgetManager.INVALID_APPWIDGET_ID) intArrayOf(id) else null)
            }
            AppWidgetManager.ACTION_APPWIDGET_DISABLED -> {
                AgendaWidgetUpdater.cancelAlarm(context)
                super.onReceive(context, intent)
            }
            AgendaWidgetUpdater.ACTION_REFRESH,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_LOCALE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> refreshAsync(context, null)
            else -> super.onReceive(context, intent)
        }
    }

    private fun refreshAsync(context: Context, ids: IntArray?) {
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                AgendaWidgetUpdater.update(app, ids)
            } catch (_: Exception) {
                // Виджет не должен ронять приложение из-за ошибки календаря или базы
            } finally {
                pending.finish()
            }
        }
    }
}
