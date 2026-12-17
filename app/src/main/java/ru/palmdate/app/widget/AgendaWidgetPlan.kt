package ru.palmdate.app.widget

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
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
import ru.palmdate.app.ui.dayMonth
import ru.palmdate.app.ui.eventEndText
import kotlin.math.roundToInt

/** Высота синей шапки виджета (совпадает с widget_agenda.xml и фоном-картинкой). */
internal const val WIDGET_HEADER_DP = 44

/** Отступы списка сверху и снизу внутри виджета. */
internal const val WIDGET_CONTENT_PAD_DP = 10

/** Строка виджета: раздел, событие или пустая подсказка. */
internal sealed interface AgendaItem {
    data class Section(val text: String) : AgendaItem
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

/**
 * Что показать в виджете: сверху события «на весь день», ниже — сегодняшние по времени
 * (прошедшие скрыты). Если остаётся место — раздел «Завтра» со столько событиями, сколько влезло.
 * [availableHeightDp] — высота под список (без шапки и отступов).
 */
internal fun planAgenda(
    today: LocalDate,
    now: LocalDateTime,
    events: List<PalmEvent>,
    availableHeightDp: Int,
    fontScale: Float,
    tomorrowTitle: String,
    emptyToday: String,
): List<AgendaItem> {
    val tomorrow = today.plusDays(1)
    val todayEvents = events
        .filter { today in it.days() }
        .filter { e -> e.allDay || e.end.isAfter(now) }
        .sortedWith(compareBy<PalmEvent>({ !it.allDay }, { it.start }, { it.title }))
    val tomorrowEvents = events
        .filter { tomorrow in it.days() }
        .sortedWith(compareBy<PalmEvent>({ !it.allDay }, { it.start }, { it.title }))

    val rowDp = maxOf(36, (36 * fontScale).roundToInt())
    val sectionDp = maxOf(24, (24 * fontScale).roundToInt())
    val emptyDp = maxOf(28, (28 * fontScale).roundToInt())

    var left = availableHeightDp.coerceAtLeast(0)
    val out = ArrayList<AgendaItem>()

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

    val tomorrowRows = tomorrowEvents.map { eventItem(it, tomorrow) }
    if (tomorrowRows.isNotEmpty() && left >= sectionDp + rowDp) {
        out += AgendaItem.Section(tomorrowTitle)
        left -= sectionDp
        for (row in tomorrowRows) {
            if (left < rowDp) break
            out += row
            left -= rowDp
        }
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
