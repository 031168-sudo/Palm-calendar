package ru.palmdate.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ru.palmdate.app.data.ColorTheme
import ru.palmdate.app.model.ContactRef
import ru.palmdate.app.model.EventType
import ru.palmdate.app.model.Outcome
import ru.palmdate.app.model.PalmEvent
import ru.palmdate.app.time.atStartOfDay
import ru.palmdate.app.time.atTime
import ru.palmdate.app.time.plusDays
import ru.palmdate.app.time.plusMinutes
import ru.palmdate.app.ui.theme.paletteFor
import ru.palmdate.app.widget.AgendaItem
import ru.palmdate.app.widget.WIDGET_CONTENT_PAD_DP
import ru.palmdate.app.widget.WIDGET_HEADER_DP
import ru.palmdate.app.widget.planAgenda
import ru.palmdate.app.widget.renderAgendaWidget
import ru.palmdate.app.widget.widgetTodayHeader

/** Логика и вид виджета «Расписание»: что показывать, сколько влезает, скриншоты. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h851dp-xxhdpi")
class WidgetTest {
    private val today = LocalDate(2026, 12, 17)

    @Before fun setUp() {
        Lang.init(ApplicationProvider.getApplicationContext())
        Lang.setMode(LangMode.RU, persist = false)
    }

    private fun ev(
        id: Long,
        title: String,
        start: LocalDateTime,
        minutes: Long,
        allDay: Boolean = false,
        type: EventType? = null,
        contact: ContactRef? = null,
        color: Int = 0xFF4FC3F7.toInt(),
        outcome: Outcome? = null,
        note: String? = null,
    ) = PalmEvent(
        eventId = id,
        title = title,
        start = start,
        end = if (allDay) start.plusDays(1) else start.plusMinutes(minutes),
        allDay = allDay,
        type = type,
        contact = contact,
        note = note,
        color = color,
        outcome = outcome,
        instanceStart = id * 1000,
    )

    @Test fun showsTodayThenTomorrowAndHidesPast() {
        val events = listOf(
            ev(1, "Звонок: Прошлый", today.atTime(9, 0), 30, type = EventType.CALL, contact = ContactRef("k0", "Прошлый")),
            ev(
                2, "День рождения", today.atStartOfDay(), 0, allDay = true, type = EventType.BIRTHDAY,
                contact = ContactRef("b", "Ольга"), color = 0xFFD35400.toInt(), note = "исполняется 40",
            ).copy(fromContacts = true),
            ev(
                3, "Звонок: Иван Петров", today.atTime(11, 30), 60, type = EventType.CALL,
                contact = ContactRef("k1", "Иван Петров"),
            ),
            ev(
                4, "Встреча: Ольга Смирнова", today.plusDays(1).atTime(14, 0), 60, type = EventType.MEETING,
                contact = ContactRef("k2", "Ольга Смирнова"),
            ),
        )
        val plan = planAgenda(
            today = today,
            now = today.atTime(12, 0),
            events = events,
            availableHeightDp = 196,
            fontScale = 1f,
            emptyToday = "На сегодня событий нет",
        )
        val rows = plan.filterIsInstance<AgendaItem.Event>()
        // Прошедший звонок скрыт; «весь день» — первым
        assertEquals(listOf(2L, 3L, 4L), rows.map { it.eventId })
        assertEquals("•", rows[0].time)
        assertEquals("Ольга", rows[0].title)
        assertEquals("День рождения · исполняется 40", rows[0].subtitle)
        assertEquals("11:30", rows[1].time)
        assertEquals("Иван Петров", rows[1].title)
        assertEquals("Звонок · до 12:30", rows[1].subtitle)
        // Заголовок «Завтра» стоит между сегодняшними и завтрашними событиями
        val sectionIndex = plan.indexOfFirst { it is AgendaItem.Section }
        assertEquals(2, sectionIndex)
        assertEquals("Завтра, 18 декабря", (plan[sectionIndex] as AgendaItem.Section).text)
        assertEquals("14:00", rows[2].time)
        assertEquals("Ольга Смирнова", rows[2].title)
    }

    @Test fun tomorrowSectionOnlyWhenThereIsRoom() {
        val manyToday = (1..4).map { i ->
            ev(i.toLong(), "Событие $i", today.atTime(10 + i, 0), 30)
        }
        val tomorrow = ev(99, "Завтрашнее", today.plusDays(1).atTime(10, 0), 30)

        val tight = planAgenda(today, today.atTime(9, 0), manyToday + tomorrow, 196, 1f, "Пусто")
        assertEquals(4, tight.count { it is AgendaItem.Event })
        assertTrue(tight.none { it is AgendaItem.Section })

        val roomy = planAgenda(today, today.atTime(9, 0), manyToday.take(3) + tomorrow, 196, 1f, "Пусто")
        assertTrue(roomy.any { it is AgendaItem.Section })
        assertEquals(4, roomy.count { it is AgendaItem.Event })
        assertEquals(99L, roomy.filterIsInstance<AgendaItem.Event>().last().eventId)
    }

    @Test fun eventsAfterGapAreShownUnderTheirDay() {
        val events = listOf(
            ev(1, "Сегодняшнее", today.atTime(15, 0), 30),
            ev(2, "Через пять дней", today.plusDays(5).atTime(10, 0), 30),
        )
        val plan = planAgenda(today, today.atTime(12, 0), events, 196, 1f, "На сегодня событий нет")
        // Сегодня, затем шапка дня через 5 дней (дни без событий пропущены) и его событие
        assertEquals(3, plan.size)
        assertEquals(1L, (plan[0] as AgendaItem.Event).eventId)
        val section = plan[1] as AgendaItem.Section
        assertEquals("Вт, 22 декабря", section.text)
        assertTrue(!section.weekend)
        assertEquals(2L, (plan[2] as AgendaItem.Event).eventId)
        assertEquals("10:00", (plan[2] as AgendaItem.Event).time)
        assertEquals("Через пять дней", (plan[2] as AgendaItem.Event).title)
    }

    @Test fun weekendSectionIsMarked() {
        // 19 декабря 2026 — суббота
        val saturday = today.plusDays(2)
        val events = listOf(ev(1, "Субботнее", saturday.atTime(10, 0), 30))
        val plan = planAgenda(today, today.atTime(9, 0), events, 196, 1f, "Нет")
        val section = plan.filterIsInstance<AgendaItem.Section>().single()
        assertEquals("Сб, 19 декабря", section.text)
        assertTrue(section.weekend)

        val friday = planAgenda(
            today, today.atTime(9, 0),
            listOf(ev(2, "Пятничное", today.plusDays(1).atTime(10, 0), 30)),
            196, 1f, "Нет",
        ).filterIsInstance<AgendaItem.Section>().single()
        assertTrue(!friday.weekend)
    }

    @Test fun emptyTodayThenTomorrowWhenRoom() {
        val plan = planAgenda(today, today.atTime(9, 0), emptyList(), 196, 1f, "На сегодня событий нет")
        assertEquals(1, plan.size)
        assertEquals("На сегодня событий нет", (plan.single() as AgendaItem.Empty).text)

        val tomorrow = ev(5, "Завтрашнее", today.plusDays(1).atTime(10, 0), 30)
        val withTomorrow = planAgenda(today, today.atTime(9, 0), listOf(tomorrow), 196, 1f, "На сегодня событий нет")
        assertTrue(withTomorrow.first() is AgendaItem.Empty)
        assertTrue(withTomorrow.any { it is AgendaItem.Section })
        assertEquals(1, withTomorrow.count { it is AgendaItem.Event })
    }

    @Test fun screenshotLightAndDark() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val events = listOf(
            ev(
                1, "День рождения", today.atStartOfDay(), 0, allDay = true, type = EventType.BIRTHDAY,
                contact = ContactRef("b", "Ольга Смирнова"), color = 0xFFD35400.toInt(), note = "исполняется 40",
            ).copy(fromContacts = true),
            ev(
                2, "Встреча: Иван Петров", today.atTime(13, 0), 60, type = EventType.MEETING,
                contact = ContactRef("k1", "Иван Петров"), color = 0xFF33B679.toInt(), note = "обсудить проект",
            ),
            ev(3, "Выезд: Большой театр", today.plusDays(2).atTime(8, 0), 180, type = EventType.TRIP, color = 0xFF4FC3F7.toInt()),
            ev(
                4, "Звонок: Сергей Кузнецов", today.plusDays(2).atTime(14, 0), 15, type = EventType.CALL,
                contact = ContactRef("k2", "Сергей Кузнецов"), color = 0xFFE67C73.toInt(),
            ),
        )
        val plan = planAgenda(
            today = today,
            now = today.atTime(12, 0),
            events = events,
            availableHeightDp = 250 - WIDGET_HEADER_DP - WIDGET_CONTENT_PAD_DP,
            fontScale = 1f,
            emptyToday = "На сегодня событий нет",
        )
        assertEquals(4, plan.count { it is AgendaItem.Event })
        // Субботний раздел — красным (выходной)
        assertTrue(plan.filterIsInstance<AgendaItem.Section>().single().weekend)
        val header = widgetTodayHeader(today)
        assertEquals("Сегодня, 17 декабря", header)
        capture(ctx, "widget_agenda_light", plan, header, paletteFor(ColorTheme.CLASSIC, false), dark = false)
        capture(ctx, "widget_agenda_dark", plan, header, paletteFor(ColorTheme.CLASSIC, true), dark = true)
        capture(
            ctx, "widget_agenda_transparent", plan, header,
            paletteFor(ColorTheme.CLASSIC, false), dark = false, transparency = 60,
        )
    }

    private fun capture(
        ctx: Context,
        name: String,
        plan: List<AgendaItem>,
        header: String,
        colors: ru.palmdate.app.ui.theme.PalmColors,
        dark: Boolean,
        transparency: Int = 0,
    ) {
        val rv = renderAgendaWidget(ctx, plan, colors, header, dark, transparency)
        val root = FrameLayout(ctx)
        val view = rv.apply(ctx, root)
        val px = 750 // 250dp при xxhdpi
        view.measure(
            View.MeasureSpec.makeMeasureSpec(px, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(px, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, px, px)
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(0xFFCED5E0.toInt())
        view.draw(canvas)
        val dir = File("screenshots/widget").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
