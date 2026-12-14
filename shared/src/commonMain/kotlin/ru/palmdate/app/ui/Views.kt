package ru.palmdate.app.ui

import ru.palmdate.app.str
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.palmdate.app.model.EventType
import ru.palmdate.app.model.icon
import ru.palmdate.app.model.color
import ru.palmdate.app.model.PalmEvent
import ru.palmdate.app.monthGridStart
import ru.palmdate.app.ui.theme.Palm
import ru.palmdate.app.weekStart
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.daysUntil
import ru.palmdate.app.time.*

private fun dayLetter(d: LocalDate) = dayOfWeekName(d.dayOfWeek, NameStyle.NARROW).uppercase()

private fun List<PalmEvent>.on(d: LocalDate) = filter { d in it.days() }

/* ======================= Повестка ======================= */

/** Семь дней списком: заголовок дня, под ним события. Тап по заголовку — открыть день. */
@Composable
fun AgendaView(
    from: LocalDate,
    events: List<PalmEvent>,
    onDay: (LocalDate) -> Unit,
    onIcon: (PalmEvent) -> Unit,
    onEvent: (PalmEvent) -> Unit,
) {
    val today = LocalDate.now()
    LazyColumn(Modifier.fillMaxSize()) {
        for (i in 0L..6L) {
            val d = from.plusDays(i)
            val dayEvents = events.on(d).sortedWith(compareBy({ !it.allDay }, { it.start }))
            item(key = "h$d") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onDay(d) }
                        .padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        d.pretty(), style = Palm.button,
                        color = if (d.dayOfWeek.value >= 6) Palm.nowLine else Palm.navy,
                    )
                    if (d == today) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            str("today"), style = Palm.small, color = Palm.onFill,
                            modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(Palm.fill)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f).height(1.dp).background(Palm.navy.copy(alpha = 0.35f)))
                }
            }
            if (dayEvents.isEmpty()) {
                item(key = "e$d") {
                    Text(
                        str("views_no_events"), style = Palm.small, color = Palm.rule,
                        modifier = Modifier.padding(start = timeLabelWidth(), top = 4.dp, bottom = 4.dp),
                    )
                }
            } else {
                dayEvents.forEach { e ->
                    item(key = "$d-${e.eventId}-${e.start}") {
                        val label = when {
                            e.allDay -> "•"
                            e.start.toLocalDate() < d -> "→"
                            else -> e.start.format(HM)
                        }
                        EventLine(e, label, highlight = false, onIcon, onEvent)
                    }
                }
            }
        }
    }
}

/* ======================= Неделя ======================= */

private val HOUR_H = 40.dp

private data class TimedSeg(val e: PalmEvent, val s: LocalDateTime, val en: LocalDateTime)
private data class AllDaySpan(val e: PalmEvent, val from: Int, val to: Int, val lane: Int)

/** Раскладка пересекающихся событий по дорожкам внутри дня. */
private fun lanes(segs: List<TimedSeg>): List<Pair<TimedSeg, Pair<Int, Int>>> {
    val sorted = segs.sortedBy { it.s }
    val laneEnds = ArrayList<LocalDateTime>()
    val placed = sorted.map { seg ->
        val lane = laneEnds.indexOfFirst { !it.isAfter(seg.s) }.let {
            if (it < 0) laneEnds.size.also { laneEnds += seg.en } else it.also { laneEnds[it] = seg.en }
        }
        seg to lane
    }
    val total = laneEnds.size.coerceAtLeast(1)
    return placed.map { (seg, lane) -> seg to (lane to total) }
}

/**
 * Неделя, как на Palm: семь колонок, события — полосками по времени.
 * Тап по полоске показывает событие наверху, второй тап — подробности.
 */
@Composable
fun WeekView(
    date: LocalDate,
    events: List<PalmEvent>,
    onDay: (LocalDate) -> Unit,
    onEvent: (PalmEvent) -> Unit,
) {
    val monday = weekStart(date)
    val days = (0L..6L).map { monday.plusDays(it) }
    val today = LocalDate.now()
    var selected by remember(monday) { mutableStateOf<PalmEvent?>(null) }

    val timed = events.filter { !it.allDay }
    val settings = ru.palmdate.app.data.CurrentSettings.current
    // Все 24 часа; нерабочие (вне рабочих часов из настроек) — бледно-зелёным пунктиром
    val firstHour = 0
    val lastHour = 23
    val hours = firstHour..lastHour

    Column(Modifier.fillMaxSize()) {
        // Строка выбранного события — как подсказка вверху недели на Palm
        Row(
            Modifier.fillMaxWidth().height(40.dp)
                .clickable(enabled = selected != null) { selected?.let(onEvent) }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val s = selected
            if (s == null) {
                Text(str("views_tap_event"), style = Palm.small, color = Palm.inkSoft)
            } else {
                s.type?.let { Icon(it.icon, null, tint = it.color, modifier = Modifier.size(18.dp)) }
                    ?: Box(Modifier.size(9.dp).clip(CircleShape).background(Color(s.color)))
                Spacer(Modifier.width(8.dp))
                Text(
                    (if (s.type == EventType.MAIL) s.displayTitle else s.contact?.name ?: s.displayTitle) + "  " +
                        eventWhenText(s.start, s.end, s.allDay),
                    style = Palm.body, color = Palm.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palm.rule))

        // Шапка с днями
        Row(Modifier.fillMaxWidth().padding(end = 6.dp)) {
            Spacer(Modifier.width(40.dp))
            days.forEach { d ->
                Column(
                    Modifier.weight(1f).clickable { onDay(d) }.padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(dayLetter(d), style = Palm.small, color = if (d.dayOfWeek.value >= 6) Palm.nowLine else Palm.inkSoft)
                    Box(
                        Modifier.size(26.dp).clip(CircleShape).background(if (d == today) Palm.fill else Color.Transparent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("${d.dayOfMonth}", style = Palm.time, color = if (d == today) Palm.onFill else Palm.ink)
                    }
                }
            }
        }

        // Ряд событий на весь день: одна полоса тянется через все занятые дни (как баннер в Palm)
        val allDay = events.filter { it.allDay }
        val allDaySpans: List<AllDaySpan> = if (allDay.isEmpty()) emptyList() else {
            val firstWeekDay = days.first()
            val lastWeekDay = days.last()
            val laneEnds = ArrayList<Int>()
            allDay.mapNotNull { e ->
                val fromDate = if (e.start.toLocalDate() < firstWeekDay) firstWeekDay else e.start.toLocalDate()
                val lastDay = e.lastDay()
                val toDate = if (lastDay > lastWeekDay) lastWeekDay else lastDay
                if (toDate < fromDate) return@mapNotNull null
                val from = days.indexOf(fromDate)
                val to = days.indexOf(toDate)
                if (from < 0 || to < 0) null else AllDaySpan(e, from, to, 0)
            }.sortedWith(compareBy({ it.from }, { -(it.to - it.from) })).map { raw ->
                val lane = laneEnds.indexOfFirst { it < raw.from }.let { i ->
                    if (i < 0) laneEnds.size.also { laneEnds += raw.to } else i.also { laneEnds[it] = raw.to }
                }
                raw.copy(lane = lane)
            }.filter { it.lane < 2 }
        }
        if (allDaySpans.isNotEmpty()) {
            val rowH = 16.dp
            val lanesCount = allDaySpans.maxOf { it.lane } + 1
            BoxWithConstraints(Modifier.fillMaxWidth().padding(end = 6.dp, bottom = 2.dp).height(rowH * lanesCount)) {
                val labelW = 40.dp
                val colW = (maxWidth - labelW) / 7
                allDaySpans.forEach { sp ->
                    val isSel = selected == sp.e
                    Box(
                        Modifier
                            .offset(x = labelW + colW * sp.from, y = rowH * sp.lane)
                            .width(colW * (sp.to - sp.from + 1))
                            .height(rowH)
                            .padding(horizontal = 1.dp, vertical = 1.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color(sp.e.color).copy(alpha = if (isSel) 1f else 0.82f))
                            .then(if (isSel) Modifier.border(BorderStroke(2.dp, Palm.ink), RoundedCornerShape(3.dp)) else Modifier)
                            .clickable { if (isSel) onEvent(sp.e) else selected = sp.e }
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            sp.e.displayTitle, style = Palm.small.copy(fontSize = 10.sp), color = Color.White,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // Сетка часов
        val scroll = rememberScrollState()
        val density = LocalDensity.current
        LaunchedEffect(monday) {
            val target = (if (monday == weekStart(today)) LocalTime.now().hour - 1 else settings.dayFrom) - firstHour
            scroll.scrollTo(with(density) { (HOUR_H * target.coerceAtLeast(0)).roundToPx() })
        }
        Row(Modifier.fillMaxWidth().verticalScroll(scroll).padding(end = 6.dp)) {
            Column(Modifier.width(40.dp)) {
                hours.forEach { h ->
                    Text(
                        "$h", style = Palm.small, color = Palm.inkSoft, textAlign = TextAlign.End,
                        modifier = Modifier.width(40.dp).height(HOUR_H).padding(end = 6.dp),
                    )
                }
            }
            days.forEach { d ->
                BoxWithConstraints(
                    Modifier.weight(1f).height(HOUR_H * hours.count())
                        .background(if (d == today) Palm.navyLight.copy(alpha = 0.35f) else Color.Transparent),
                ) {
                    // Пунктир часов
                    Column {
                        hours.forEach { h ->
                            val work = h in settings.dayFrom..settings.dayTo
                            Box(
                                Modifier.fillMaxWidth().height(HOUR_H)
                                    .dottedRule(if (work) Palm.rule else Palm.offRule),
                            )
                        }
                    }
                    val colW = maxWidth
                    val dayStart = d.atTime(firstHour, 0)
                    val dayEnd = d.plusDays(1).atStartOfDay()
                    val segs = timed.on(d).mapNotNull { e ->
                        val s = if (e.start.isAfter(dayStart)) e.start else dayStart
                        val en = if (e.end.isBefore(dayEnd)) e.end else dayEnd
                        if (en.isAfter(s)) TimedSeg(e, s, en) else null
                    }
                    lanes(segs).forEach { (seg, laneInfo) ->
                        val e = seg.e
                        val (lane, total) = laneInfo
                        val startMin = minutesBetween(dayStart, seg.s).coerceAtLeast(0)
                        val endMin = minutesBetween(dayStart, seg.en)
                            .coerceAtMost(hours.count() * 60L)
                        val top = HOUR_H * (startMin / 60f)
                        val h = (HOUR_H * ((endMin - startMin).coerceAtLeast(20) / 60f))
                        val w = colW / total
                        val isSel = selected == e
                        Box(
                            Modifier
                                .offset(x = w * lane, y = top)
                                .width(w)
                                .height(h)
                                .padding(horizontal = 1.dp, vertical = 1.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color(e.color).copy(alpha = if (isSel) 1f else 0.8f))
                                .then(if (isSel) Modifier.border(BorderStroke(2.dp, Palm.ink), RoundedCornerShape(3.dp)) else Modifier)
                                .clickable { if (isSel) onEvent(e) else selected = e },
                        ) {
                            e.type?.let {
                                Icon(it.icon, null, tint = Color.White, modifier = Modifier.padding(2.dp).size(12.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

/* ======================= Месяц ======================= */

/** Сетка месяца: в клетке число и до трёх полосок событий в цвете календаря. Тап — открыть день. */
@Composable
fun MonthView(date: LocalDate, events: List<PalmEvent>, onDay: (LocalDate) -> Unit) {
    val start = monthGridStart(date)
    val today = LocalDate.now()
    Column(Modifier.fillMaxSize().padding(horizontal = 6.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            (0L..6L).forEach { i ->
                val d = start.plusDays(i)
                Text(
                    dayLetter(d), style = Palm.small,
                    color = if (d.dayOfWeek.value >= 6) Palm.nowLine else Palm.inkSoft,
                    textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                )
            }
        }
        for (week in 0 until 6) {
            Row(Modifier.fillMaxWidth().weight(1f)) {
                for (i in 0 until 7) {
                    val d = start.plusDays((week * 7 + i).toLong())
                    val inMonth = d.month == date.month
                    val dayEvents = events.on(d).sortedWith(compareBy({ !it.allDay }, { it.start }))
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .dottedRule()
                            .clickable { onDay(d) }
                            .padding(2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.size(24.dp).clip(CircleShape)
                                .background(if (d == today) Palm.fill else Color.Transparent),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "${d.dayOfMonth}",
                                style = Palm.time.copy(fontWeight = if (dayEvents.isNotEmpty()) FontWeight.Bold else FontWeight.Normal),
                                color = when {
                                    d == today -> Palm.onFill
                                    !inMonth -> Palm.rule
                                    d.dayOfWeek.value >= 6 -> Palm.nowLine
                                    else -> Palm.ink
                                },
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        dayEvents.take(3).forEach { e ->
                            Box(
                                Modifier.fillMaxWidth().padding(vertical = 1.dp).height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(Color(e.color).copy(alpha = if (inMonth) 1f else 0.35f)),
                            )
                        }
                        if (dayEvents.size > 3) {
                            Text("+${dayEvents.size - 3}", fontSize = 9.sp, color = Palm.inkSoft)
                        }
                    }
                }
            }
        }
    }
}

/* ======================= Год ======================= */

/** Мелкий шрифт дней без внутренних отступов шрифта — иначе цифры съезжают и обрезаются. */
private val MiniDay = androidx.compose.ui.text.TextStyle(
    fontSize = 10.sp,
    lineHeight = 10.sp,
    textAlign = TextAlign.Center,
    lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
        alignment = androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
        trim = androidx.compose.ui.text.style.LineHeightStyle.Trim.Both,
    ),
)

/** Двенадцать маленьких месяцев. Дни с событиями выделены. Тап по дню — день, по названию — месяц. */
@Composable
fun YearView(
    date: LocalDate,
    daysWithEvents: Set<LocalDate>,
    onDay: (LocalDate) -> Unit,
    onMonth: (LocalDate) -> Unit,
) {
    val year = date.year
    val today = LocalDate.now()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (row in 0 until 4) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (col in 0 until 3) {
                    val first = LocalDate.of(year, row * 3 + col + 1, 1)
                    MiniMonth(first, today, daysWithEvents, onDay, onMonth, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun MiniMonth(
    first: LocalDate,
    today: LocalDate,
    marked: Set<LocalDate>,
    onDay: (LocalDate) -> Unit,
    onMonth: (LocalDate) -> Unit,
    modifier: Modifier,
) {
    val start = weekStart(first)
    Column(modifier) {
        Text(
            first.monthTitle(), style = Palm.button,
            color = if (first.month == today.month && first.year == today.year) Palm.nowLine else Palm.navy,
            modifier = Modifier.clickable { onMonth(first) }.padding(vertical = 2.dp),
        )
        val last = first.plusMonths(1).minusDays(1)
        val weeks = ((start.daysUntil(last).toLong()) / 7 + 1).toInt()
        for (week in 0 until weeks) {
            val weekStartDay = start.plusDays(week * 7L)
            Row(Modifier.fillMaxWidth().height(18.dp)) {
                for (i in 0 until 7) {
                    val d = weekStartDay.plusDays(i.toLong())
                    val inMonth = d.month == first.month
                    val has = inMonth && d in marked
                    val isToday = inMonth && d == today
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .then(if (inMonth) Modifier.clickable { onDay(d) } else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        // Кружок только у сегодняшнего дня; дни с событиями — жирные синие
                        if (isToday) Box(Modifier.size(17.dp).clip(CircleShape).background(Palm.fill))
                        if (inMonth) {
                            Text(
                                "${d.dayOfMonth}",
                                style = MiniDay.copy(fontWeight = if (has || isToday) FontWeight.Bold else FontWeight.Normal),
                                color = when {
                                    isToday -> Palm.onFill
                                    has -> Palm.navy
                                    d.dayOfWeek.value >= 6 -> Palm.nowLine.copy(alpha = 0.7f)
                                    else -> Palm.inkSoft.copy(alpha = 0.7f)
                                },
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}
