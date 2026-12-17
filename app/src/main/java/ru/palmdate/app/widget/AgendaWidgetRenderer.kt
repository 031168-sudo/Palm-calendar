package ru.palmdate.app.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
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
    widthDp: Int,
    heightDp: Int,
    dark: Boolean,
): RemoteViews {
    val pkg = context.packageName
    val rv = RemoteViews(pkg, R.layout.widget_agenda)
    rv.setTextViewText(R.id.widget_header, header)
    rv.setTextColor(R.id.widget_header, colors.onFill.toArgb())
    rv.setImageViewBitmap(R.id.widget_bg, widgetBackgroundBitmap(widthDp, heightDp, colors))
    rv.setOnClickPendingIntent(R.id.widget_root, openTodayIntent(context))
    rv.removeAllViews(R.id.widget_events)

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
                row.setImageViewBitmap(
                    R.id.row_tint,
                    widgetPlaqueBitmap(barColor, dark, widthDp, if (item.dimmed) 0.6f else 1f),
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
 * Бледная «плашечка» события цветом календаря (как подсветка строки в «Списке»):
 * полупрозрачный скруглённый прямоугольник, левые углы прямые (там полоска календаря),
 * правые — 6 dp. В тёмной теме непрозрачность выше, чтобы цвет не тонул.
 */
internal fun widgetPlaqueBitmap(color: Int, dark: Boolean, widgetWidthDp: Int, alphaScale: Float = 1f): Bitmap {
    val plaqueWidthDp = (widgetWidthDp - 70).coerceAtLeast(40).toFloat()
    val plaqueHeightDp = 34f
    val w = 96
    val h = (w * plaqueHeightDp / plaqueWidthDp).roundToInt().coerceIn(8, 96)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val baseAlpha = if (dark) 0.22f else 0.11f
    val a = (255f * baseAlpha * alphaScale).roundToInt().coerceIn(0, 255)
    paint.color = android.graphics.Color.argb(a, (color shr 16) and 0xFF, (color shr 8) and 0xFF, color and 0xFF)
    val rx = 6f * w / plaqueWidthDp
    val ry = 6f * h / plaqueHeightDp
    val radii = floatArrayOf(0f, 0f, rx, ry, rx, ry, 0f, 0f)
    val path = Path().apply {
        addRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), radii, Path.Direction.CW)
    }
    canvas.drawPath(path, paint)
    return bmp
}

/**
 * Фон карточки: скруглённый прямоугольник цвета бумаги, сверху цветная полоса-шапка,
 * по краю тонкая рамка. Небольшая картинка растягивается на весь виджет (fitXY),
 * поэтому не упирается в лимит размера RemoteViews.
 */
internal fun widgetBackgroundBitmap(widthDp: Int, heightDp: Int, colors: PalmColors): Bitmap {
    val wDp = widthDp.coerceIn(100, 600)
    val hDp = heightDp.coerceIn(100, 700)
    val w = 180
    val h = (w * hDp.toFloat() / wDp).roundToInt().coerceIn(110, 420)
    val scaleX = w.toFloat() / wDp
    val scaleY = h.toFloat() / hDp
    val radius = 18f * scaleX

    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
    val path = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }

    canvas.save()
    canvas.clipPath(path)
    paint.color = colors.paper.toArgb()
    canvas.drawRect(rect, paint)
    paint.color = colors.fill.toArgb()
    canvas.drawRect(0f, 0f, w.toFloat(), WIDGET_HEADER_DP * scaleY, paint)
    canvas.restore()

    paint.style = Paint.Style.STROKE
    paint.strokeWidth = maxOf(1f, 1.2f * scaleX)
    paint.color = colors.rule.toArgb()
    val inset = paint.strokeWidth / 2f
    val border = RectF(inset, inset, w - inset, h - inset)
    canvas.drawRoundRect(border, (radius - inset).coerceAtLeast(0f), (radius - inset).coerceAtLeast(0f), paint)
    return bmp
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
