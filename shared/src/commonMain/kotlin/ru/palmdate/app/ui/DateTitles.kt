package ru.palmdate.app.ui

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import ru.palmdate.app.model.L10n
import ru.palmdate.app.model.allDayLastDate
import ru.palmdate.app.str
import ru.palmdate.app.time.*

private val ru get() = L10n.language == "ru"

fun LocalDate.shortMonth() = monthName(month, NameStyle.SHORT).trimEnd('.')

fun LocalDate.pretty(): String {
    val dow = dayOfWeekName(dayOfWeek, NameStyle.SHORT).replaceFirstChar { it.uppercase() }
    // По-русски «Сб, 10 окт», по-английски «Sat, Oct 10»
    return if (ru) "$dow, $dayOfMonth ${shortMonth()}" else "$dow, ${shortMonth()} $dayOfMonth"
}

/** День и месяц: «10 окт» / «Oct 10». */
fun LocalDate.dayMonth(): String =
    if (ru) "$dayOfMonth ${shortMonth()}" else "${shortMonth()} $dayOfMonth"

fun LocalDate.monthTitle() =
    monthName(month, NameStyle.FULL).replaceFirstChar { it.uppercase() }

/** Полная запись «Когда» для карточки события и окна времени: один день или диапазон. */
fun eventWhenText(start: LocalDateTime, end: LocalDateTime, allDay: Boolean): String {
    if (allDay) {
        val first = start.toLocalDate()
        val last = allDayLastDate(start, end)
        return if (last == first) str("date_all_day", first.pretty())
        else str("date_all_day_range", first.pretty(), last.pretty())
    }
    val startDay = start.toLocalDate()
    val endDay = end.toLocalDate()
    return if (startDay == endDay) {
        startDay.pretty() + ", " + start.format(HM) + "–" + end.format(HM)
    } else {
        startDay.pretty() + ", " + start.format(HM) + " – " + endDay.pretty() + ", " + end.format(HM)
    }
}

/** Конец события для второй строки списка: «10:30» в тот же день, «17 дек, 14:00» в другой. */
fun eventEndText(start: LocalDateTime, end: LocalDateTime): String =
    if (start.toLocalDate() == end.toLocalDate()) end.format(HM)
    else end.toLocalDate().dayMonth() + ", " + end.format(HM)
