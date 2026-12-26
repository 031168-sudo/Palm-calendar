@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ru.palmdate.app

import androidx.compose.ui.graphics.Color
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSURL
import platform.Foundation.NSUserDefaults
import platform.Foundation.dateWithTimeIntervalSince1970
import ru.palmdate.app.data.AppSettings
import ru.palmdate.app.data.CurrentSettings
import ru.palmdate.app.model.EventType
import ru.palmdate.app.model.L10n
import ru.palmdate.app.model.MailKind
import ru.palmdate.app.model.Outcome
import ru.palmdate.app.model.PalmEvent
import ru.palmdate.app.time.HM
import ru.palmdate.app.time.atStartOfDay
import ru.palmdate.app.time.format
import ru.palmdate.app.time.isAfter
import ru.palmdate.app.time.now
import ru.palmdate.app.time.plusDays
import ru.palmdate.app.time.toLocalDate
import ru.palmdate.app.ui.NameStyle
import ru.palmdate.app.ui.dayMonth
import ru.palmdate.app.ui.dayOfWeekName
import ru.palmdate.app.ui.eventEndText
import ru.palmdate.app.ui.theme.PalmColors
import ru.palmdate.app.ui.theme.paletteFor
import kotlin.math.roundToInt

/**
 * Мост между приложением и виджетом iPhone (WidgetKit):
 * пишет снимок расписания в общий контейнер App Group и разбирает ссылки из виджета.
 */
object IosWidgetBridge {
    private const val APP_GROUP = "group.ru.palmdate.app"
    private const val SNAPSHOT_KEY = "agenda_snapshot"
    const val RELOAD_NOTIFICATION = "DateBookWidgetNeedsReload"

    private var backend: EventKitBackend? = null
    private var model: DayModel? = null
    private var pendingUrl: String? = null

    /** Вызывается из MainViewController после start(): запоминаем календарь и модель, пишем первый снимок. */
    fun attach(backend: EventKitBackend, model: DayModel) {
        this.backend = backend
        this.model = model
        backend.observeExternalChanges {
            platform.darwin.dispatch_async(platform.darwin.dispatch_get_main_queue()) { updateSnapshot() }
        }
        updateSnapshot()
        pendingUrl?.let { u ->
            pendingUrl = null
            handleUrl(u)
        }
    }

    /** Пересобрать снимок для виджета (вызывается из Swift при входе/выходе приложения и при смене темы/прозрачности). */
    fun updateSnapshot() {
        val b = backend ?: return
        L10n.provider = IosStrings
        val settings = CurrentSettings.current
        val today = LocalDate.now()
        val events = runCatching { b.eventsNow(today, today.plusDays(31)) }.getOrDefault(emptyList())
        val json = buildSnapshotJson(today, events, settings, b.hasCalendarAccess)
        val prefs = NSUserDefaults(suiteName = APP_GROUP)
        prefs?.setObject(json, SNAPSHOT_KEY)
        prefs?.synchronize()
        NSNotificationCenter.defaultCenter.postNotificationName(RELOAD_NOTIFICATION, null)
    }

    /** Ссылки из виджета: datebook://today, datebook://widget/settings, datebook://event/<id>/<instance>?date=…&anchor=… */
    fun handleUrl(url: String) {
        val m = model
        if (m == null) {
            pendingUrl = url
            return
        }
        val u = NSURL.URLWithString(url) ?: return
        if (u.scheme != "datebook") return
        when (u.host) {
            "today" -> m.today()
            "widget" -> if ((u.path ?: "").trim('/') == "settings") m.openWidgetSettings()
            "event" -> {
                val parts = (u.path ?: "").split("/").filter { it.isNotEmpty() }
                val id = parts.getOrNull(0)?.toLongOrNull() ?: return
                val inst = parts.getOrNull(1)?.toLongOrNull() ?: 0L
                val query = (u.query ?: "").split("&").mapNotNull { p ->
                    val i = p.indexOf('=')
                    if (i > 0) p.substring(0, i) to p.substring(i + 1) else null
                }.toMap()
                val date = parseIsoDate(query["date"]) ?: return
                val anchor = parseIsoDate(query["anchor"]) ?: date
                m.openEvent(id, inst, anchor, date)
            }
        }
    }

    private fun parseIsoDate(s: String?): LocalDate? {
        val p = s?.split("-") ?: return null
        if (p.size != 3) return null
        return runCatching { LocalDate(p[0].toInt(), p[1].toInt(), p[2].toInt()) }.getOrNull()
    }

    private fun buildSnapshotJson(
        today: LocalDate,
        events: List<PalmEvent>,
        settings: AppSettings,
        hasAccess: Boolean,
    ): String {
        val now = LocalDateTime.now()
        val language = IosLang.language
        val light = paletteFor(settings.colorTheme, false, settings.customColor)
        val dark = paletteFor(settings.colorTheme, true, settings.customColor)
        val paperLight = argbOf(light.paper)
        val paperDark = argbOf(dark.paper)
        val empty = if (hasAccess) str("widget_today_empty") else str("widget_no_permission")

        val sb = StringBuilder()
        sb.append("{\"generatedAt\":").append(epochSec(now, TimeZone.currentSystemDefault()))
        sb.append(",\"themeMode\":").append(q(settings.themeMode.name))
        sb.append(",\"transparency\":").append(settings.widgetTransparency.coerceIn(0, 100))
        sb.append(",\"templates\":{\"today\":").append(q(str("widget_today_header")))
        sb.append(",\"tomorrow\":").append(q(str("widget_tomorrow_header")))
        sb.append(",\"emptyToday\":").append(q(empty)).append("}")

        sb.append(",\"days\":{")
        for (i in 0..32) {
            val d = today.plusDays(i)
            if (i > 0) sb.append(',')
            val weekday = dayOfWeekName(d.dayOfWeek, NameStyle.SHORT).replaceFirstChar { it.uppercase() }
            sb.append(q(d.toString())).append(":{\"label\":").append(q(longDayMonth(d, language)))
            sb.append(",\"weekday\":").append(q(weekday))
            sb.append(",\"weekend\":").append(if (d.dayOfWeek.ordinal >= 5) "true" else "false").append("}")
        }
        sb.append("}")

        sb.append(",\"palettes\":{\"light\":").append(paletteJson(light))
        sb.append(",\"dark\":").append(paletteJson(dark)).append("}")

        sb.append(",\"events\":[")
        events.forEachIndexed { index, e ->
            if (index > 0) sb.append(',')
            val dimmed = e.outcome == Outcome.CANCELLED || (e.type == EventType.TASK && e.outcome == Outcome.DONE)
            val color = e.color
            val startDate = e.start.toLocalDate()
            sb.append("{\"id\":").append(e.eventId)
            sb.append(",\"instanceStart\":").append(e.instanceStart)
            sb.append(",\"start\":").append(epochSec(e.start, TimeZone.currentSystemDefault()))
            sb.append(",\"end\":").append(epochSec(e.end, TimeZone.currentSystemDefault()))
            sb.append(",\"allDay\":").append(if (e.allDay) "true" else "false")
            sb.append(",\"startDate\":").append(q(startDate.toString()))
            sb.append(",\"startTime\":").append(q(e.start.format(HM)))
            sb.append(",\"title\":").append(q(widgetTitle(e)))
            sb.append(",\"subtitle\":").append(q(widgetSubtitle(e)))
            sb.append(",\"color\":").append(q(hex(color)))
            sb.append(",\"plaqueLight\":").append(q(hex(plaqueColor(color, paperLight, false, dimmed))))
            sb.append(",\"plaqueDark\":").append(q(hex(plaqueColor(color, paperDark, true, dimmed))))
            sb.append(",\"dimmed\":").append(if (dimmed) "true" else "false")
            sb.append("}")
        }
        sb.append("]}")
        return sb.toString()
    }

    private fun paletteJson(p: PalmColors): String = buildString {
        append('{')
        append("\"paper\":").append(q(hex(argbOf(p.paper)))).append(',')
        append("\"ink\":").append(q(hex(argbOf(p.ink)))).append(',')
        append("\"inkSoft\":").append(q(hex(argbOf(p.inkSoft)))).append(',')
        append("\"navy\":").append(q(hex(argbOf(p.navy)))).append(',')
        append("\"nowLine\":").append(q(hex(argbOf(p.nowLine)))).append(',')
        append("\"fill\":").append(q(hex(argbOf(p.fill)))).append(',')
        append("\"onFill\":").append(q(hex(argbOf(p.onFill)))).append(',')
        append("\"rule\":").append(q(hex(argbOf(p.rule))))
        append('}')
    }

    private fun widgetTitle(e: PalmEvent): String =
        if (e.type == EventType.MAIL) e.displayTitle
        else e.contact?.name ?: e.displayTitle

    private fun widgetSubtitle(e: PalmEvent): String = buildList {
        e.outcome?.let { o -> add(o.label(e.type) + (e.outcomeNote?.let { " — $it" } ?: "")) }
        if (e.outcome == null) {
            val mail = e.mail
            val peer = mail?.peer
            if (e.type == EventType.MAIL && peer != null) {
                add(str(if (mail?.kind == MailKind.REPLY) "mail_from" else "mail_to_peer", peer))
            } else {
                e.typeLabel?.let { add(it) }
            }
        }
        if (e.allDay) {
            val last = e.lastDay()
            if (last > e.start.toLocalDate()) add(str("until_time", last.dayMonth()))
        } else if (e.end.isAfter(e.start)) {
            add(str("until_time", eventEndText(e.start, e.end)))
        }
        if (e.outcome == null) e.note?.let { add(it.lineSequence().first()) }
    }.joinToString(" · ")

    private fun longDayMonth(d: LocalDate, language: String): String {
        val f = NSDateFormatter()
        f.locale = NSLocale(localeIdentifier = language)
        f.dateFormat = if (language == "ru") "d MMMM" else "MMMM d"
        val seconds = d.atStartOfDay().toInstant(TimeZone.currentSystemDefault()).epochSeconds.toDouble()
        return f.stringFromDate(NSDate.dateWithTimeIntervalSince1970(seconds))
    }

    private fun epochSec(dt: LocalDateTime, zone: TimeZone): Long =
        dt.toInstant(zone).epochSeconds

    private fun argbOf(c: Color): Int {
        fun ch(v: Float) = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return (ch(c.alpha) shl 24) or (ch(c.red) shl 16) or (ch(c.green) shl 8) or ch(c.blue)
    }

    private fun plaqueColor(calendar: Int, paper: Int, dark: Boolean, dimmed: Boolean): Int {
        val mix = (if (dark) 0.22f else 0.11f) * (if (dimmed) 0.6f else 1f)
        fun ch(c: Int, shift: Int) = (c shr shift) and 0xFF
        fun blend(shift: Int) =
            (ch(paper, shift) * (1f - mix) + ch(calendar, shift) * mix).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (blend(16) shl 16) or (blend(8) shl 8) or blend(0)
    }

    private fun hex(color: Int): String {
        val v = color and 0xFFFFFF
        val digits = "0123456789ABCDEF"
        val sb = StringBuilder("#")
        var shift = 20
        while (shift >= 0) {
            sb.append(digits[(v shr shift) and 0xF])
            shift -= 4
        }
        return sb.toString()
    }

    private fun q(s: String): String = buildString {
        append('"')
        for (ch in s) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) append("\\u").append(ch.code.toString(16).padStart(4, '0')) else append(ch)
            }
        }
        append('"')
    }
}
