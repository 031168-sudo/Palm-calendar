package ru.palmdate.app.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import ru.palmdate.app.MainActivity
import ru.palmdate.app.R
import ru.palmdate.app.ui.theme.PalmColors
import kotlin.math.roundToInt

/** Собирает RemoteViews виджета: карточка в цветах темы, шапка с датой, строки событий. */
internal fun renderAgendaWidget(
    context: Context,
    plan: List<AgendaItem>,
    colors: PalmColors,
    header: String,
    dark: Boolean,
    transparency: Int = 0,
): RemoteViews {
    val pkg = context.packageName
    val rv = RemoteViews(pkg, R.layout.widget_agenda)
    // Фон, шапка, рамка и плашки — обычные shape-drawable в ImageView, раскрашенные
    // цветовым фильтром: края и скругления рисует система, поэтому они чёткие на любом экране.
    rv.setInt(R.id.widget_bg, "setColorFilter", colors.paper.toArgb())
    rv.setInt(R.id.widget_header_bg, "setColorFilter", colors.fill.toArgb())
    rv.setInt(R.id.widget_border, "setColorFilter", colors.rule.toArgb())
    // Прозрачность меняет только фон карточки и шапки; текст, полоски и плашки остаются
    val bgAlpha = ((100 - transparency.coerceIn(0, 100)) * 255f / 100f).roundToInt().coerceIn(0, 255)
    rv.setInt(R.id.widget_bg, "setImageAlpha", bgAlpha)
    rv.setInt(R.id.widget_header_bg, "setImageAlpha", bgAlpha)
    rv.setInt(R.id.widget_settings, "setColorFilter", colors.onFill.toArgb())
    rv.setTextViewText(R.id.widget_header, header)
    rv.setTextColor(R.id.widget_header, colors.onFill.toArgb())
    rv.setOnClickPendingIntent(R.id.widget_root, openTodayIntent(context))
    rv.setOnClickPendingIntent(R.id.widget_settings, openSettingsIntent(context))
    rv.removeAllViews(R.id.widget_events)

    val paper = colors.paper.toArgb()
    for (item in plan) {
        when (item) {
            is AgendaItem.Section -> {
                val sec = RemoteViews(pkg, R.layout.widget_section)
                sec.setTextViewText(R.id.section_title, item.text)
                sec.setTextColor(R.id.section_title, (if (item.weekend) colors.nowLine else colors.navy).toArgb())
                sec.setInt(R.id.section_line, "setBackgroundColor", colors.rule.toArgb())
                rv.addView(R.id.widget_events, sec)
            }
            is AgendaItem.Empty -> {
                val empty = RemoteViews(pkg, R.layout.widget_empty)
                empty.setTextViewText(R.id.empty_text, item.text)
                empty.setTextColor(R.id.empty_text, colors.inkSoft.toArgb())
                rv.addView(R.id.widget_events, empty)
            }
            is AgendaItem.Event -> {
                val row = RemoteViews(pkg, R.layout.widget_event_row)
                val barColor = if (item.color != 0) item.color else colors.navy.toArgb()
                row.setTextViewText(R.id.row_time, item.time)
                row.setTextColor(R.id.row_time, colors.navy.toArgb())
                row.setInt(
                    R.id.row_tint, "setColorFilter",
                    eventTint(barColor, paper, dark, if (item.dimmed) 0.6f else 1f),
                )
                row.setInt(R.id.row_bar, "setBackgroundColor", barColor)
                row.setTextViewText(R.id.row_title, item.title)
                row.setTextColor(
                    R.id.row_title,
                    (if (item.dimmed) colors.inkSoft else colors.ink).toArgb(),
                )
                row.setTextColor(R.id.row_sub, colors.inkSoft.toArgb())
                if (item.subtitle.isNotEmpty()) {
                    row.setTextViewText(R.id.row_sub, item.subtitle)
                    row.setViewVisibility(R.id.row_sub, View.VISIBLE)
                } else {
                    row.setViewVisibility(R.id.row_sub, View.GONE)
                }
                row.setOnClickPendingIntent(R.id.row_root, openEventIntent(context, item))
                rv.addView(R.id.widget_events, row)
            }
        }
    }
    return rv
}

/**
 * Цвет плашки события: цвет календаря, подмешанный к бумаге (как полупрозрачная подсветка строки
 * в «Списке»). В тёмной теме доля цвета выше, чтобы он не тонул; результат непрозрачный —
 * так shape-drawable красится фильтром одинаково на всех версиях Android.
 */
private fun eventTint(color: Int, paper: Int, dark: Boolean, alphaScale: Float = 1f): Int {
    val mix = (if (dark) 0.22f else 0.11f) * alphaScale
    fun ch(c: Int, shift: Int) = (c shr shift) and 0xFF
    fun blend(shift: Int) = (ch(paper, shift) * (1f - mix) + ch(color, shift) * mix).roundToInt().coerceIn(0, 255)
    return android.graphics.Color.argb(255, blend(16), blend(8), blend(0))
}

private fun openTodayIntent(context: Context): PendingIntent {
    val intent = Intent(context, MainActivity::class.java).apply {
        action = MainActivity.ACTION_WIDGET_OPEN_TODAY
        data = Uri.parse("datebook://widget/today")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
    return PendingIntent.getActivity(
        context, 1001, intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

private fun openSettingsIntent(context: Context): PendingIntent {
    val intent = Intent(context, MainActivity::class.java).apply {
        action = MainActivity.ACTION_WIDGET_OPEN_SETTINGS
        data = Uri.parse("datebook://widget/settings")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
    return PendingIntent.getActivity(
        context, 1002, intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

private fun openEventIntent(context: Context, item: AgendaItem.Event): PendingIntent {
    val intent = Intent(context, MainActivity::class.java).apply {
        action = MainActivity.ACTION_WIDGET_OPEN_EVENT
        putExtra(MainActivity.EXTRA_EVENT_ID, item.eventId)
        putExtra(MainActivity.EXTRA_INSTANCE_START, item.instanceStart)
        putExtra(MainActivity.EXTRA_EVENT_DATE, item.eventDate.toString())
        putExtra(MainActivity.EXTRA_ANCHOR_DATE, item.anchorDate.toString())
        data = Uri.parse("datebook://widget/event/${item.eventId}/${item.instanceStart}")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
    val requestCode = ((item.eventId and 0x7fffffffL) xor (item.instanceStart ushr 16)).toInt()
    return PendingIntent.getActivity(
        context, requestCode, intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
