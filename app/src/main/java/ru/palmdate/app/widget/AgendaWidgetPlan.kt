package ru.palmdate.app.widget

import java.time.format.TextStyle
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import ru.palmdate.app.Lang
import ru.palmdate.app.R
import ru.palmdate.app.model.EventType
import ru.palmdate.app.model.MailKind
import ru.palmdate.app.model.Outcome
import ru.palmdate.app.model.PalmEvent
import ru.palmdate.app.str
import ru.palmdate.app.time.HM
import ru.palmdate.app.time.format
import ru.palmdate.app.time.isAfter
import ru.palmdate.app.time.plusDays
import ru.palmdate.app.time.toLocalDate
import ru.palmdate.app.ui.NameStyle
import ru.palmdate.app.ui.dayMonth
import ru.palmdate.app.ui.dayOfWeekName
import ru.palmdate.app.ui.eventEndText
import kotlin.math.roundToInt

/** Высота синей шапки виджета (совпадает с widget_agenda.xml и фоном-картинкой). */
internal const val WIDGET_HEADER_DP = 44

/** Отступы списка сверху и снизу внутри виджета. */
internal const val WIDGET_CONTENT_PAD_DP = 10

/** Строка виджета: раздел, событие или пустая подсказка. */
internal sealed interface AgendaItem {
    data class Section(val text: String, val weekend: Boolean = false) : AgendaItem
    data class Empty(val text: String) : AgendaItem
    data class Event(
        val time: String,
        val title: String,
        val subtitle: String,
        val color: Int,
        val dimmed: Boolean,
        val eventId: Long,
        val instanceStart: Long,
        val eventDate: LocalDate,
        val anchorDate: LocalDate,
    ) : AgendaItem
}

/** Длинная дата: «17 декабря» / «December 17». */
internal fun widgetLongDayMonth(d: LocalDate): String {
    val locale = Lang.locale
    val month = java.time.Month.of(d.monthNumber).getDisplayName(TextStyle.FULL, locale)
    return if (locale.language == "ru") "${d.dayOfMonth} $month" else "$month ${d.dayOfMonth}"
}

/** Шапка виджета: «Сегодня, 17 декабря». */
internal fun widgetTodayHeader(today: LocalDate): String =
    str(R.string.widget_today_header, widgetLongDayMonth(today))

/** Заголовок дня в списке событий: «Завтра, 18 декабря» или «Вт, 22 декабря». */
internal fun widgetDaySection(today: LocalDate, day: LocalDate): String = when (day) {
    today.plusDays(1) -> str(R.string.widget_tomorrow_header, widgetLongDayMonth(day))
    else -> {
        val weekday = dayOfWeekName(day.dayOfWeek, NameStyle.SHORT).replaceFirstChar { it.uppercase() }
        "$weekday, ${widgetLongDayMonth(day)}"
    }
}

/**
 * Что показать в виджете: сверху события «на весь день», ниже — сегодняшние по времени
 * (прошедшие скрыты). Дальше подряд идут ближайшие события по дням, как в «Списке»:
 * если завтра пусто, следующая шапка будет у дня, когда события действительно есть
 * (например, через 5 дней). Показываем столько, сколько влезает по высоте.
 * [availableHeightDp] — высота под список (без шапки и отступов).
 */
internal fun planAgenda(
    today: LocalDate,
    now: LocalDateTime,
    events: List<PalmEvent>,
    availableHeightDp: Int,
    fontScale: Float,
    emptyToday: String,
): List<AgendaItem> {
    val rowDp = maxOf(38, (38 * fontScale).roundToInt())
    val sectionDp = maxOf(24, (24 * fontScale).roundToInt())
    val emptyDp = maxOf(28, (28 * fontScale).roundToInt())

    var left = availableHeightDp.coerceAtLeast(0)
    val out = ArrayList<AgendaItem>()

    val todayEvents = events
        .filter { today in it.days() }
        .filter { e -> e.allDay || e.end.isAfter(now) }
        .sortedWith(compareBy<PalmEvent>({ !it.allDay }, { it.start }, { it.title }))
    val todayRows = todayEvents.map { eventItem(it, today) }
    if (todayRows.isEmpty()) {
        out += AgendaItem.Empty(emptyToday)
        left -= emptyDp
    } else {
        for (row in todayRows) {
            if (left < rowDp) break
            out += row
            left -= rowDp
        }
    }

    // Ближайшие будущие дни с событиями подряд; дни без событий пропускаем
    val futureByDay = events
        .filter { e -> e.start.toLocalDate() > today }
        .groupBy { it.start.toLocalDate() }
        .toSortedMap()
    for ((day, dayEvents) in futureByDay) {
        if (left < sectionDp + rowDp) break
        out += AgendaItem.Section(widgetDaySection(today, day), weekend = day.dayOfWeek.ordinal >= 5)
        left -= sectionDp
        val rows = dayEvents
            .sortedWith(compareBy<PalmEvent>({ !it.allDay }, { it.start }, { it.title }))
            .map { eventItem(it, day) }
        for (row in rows) {
            if (left < rowDp) break
            out += row
            left -= rowDp
        }
        if (left < rowDp) break
    }
    return out
}

private fun eventItem(e: PalmEvent, anchor: LocalDate): AgendaItem.Event {
    val time = when {
        e.allDay -> "•"
        e.start.toLocalDate() < anchor -> "→"
        else -> e.start.format(HM)
    }
    val dimmed = e.outcome == Outcome.CANCELLED || (e.type == EventType.TASK && e.outcome == Outcome.DONE)
    return AgendaItem.Event(
        time = time,
        title = widgetTitle(e),
        subtitle = widgetSubtitle(e),
        color = e.color,
        dimmed = dimmed,
        eventId = e.eventId,
        instanceStart = e.instanceStart,
        eventDate = e.start.toLocalDate(),
        anchorDate = anchor,
    )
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
