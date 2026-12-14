package ru.palmdate.app.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.daysUntil
import ru.palmdate.app.time.*

// События, как их показывают экраны, и то, что собирает окно «Новое»: общий код для Android и iOS.

/** Событие, как его показывают экраны. */
data class PalmEvent(
    val eventId: Long,
    val title: String,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val allDay: Boolean,
    val type: EventType?,      // null — обычное событие, созданное не в приложении
    val contact: ContactRef?,
    val note: String?,
    val color: Int,            // цвет, который показывает Google (цвет события или календаря)
    val calendarName: String = "",
    val accountName: String = "",
    val calendarId: Long = -1,
    val recurring: Boolean = false,
    val instanceStart: Long = 0,      // начало именно этого раза (для повторяющихся — у каждого своё)
    val outcome: Outcome? = null,      // итог: состоялось, не дозвонился…
    val outcomeNote: String? = null,
    val fromContacts: Boolean = false, // день рождения из карточки контакта, а не событие календаря
    val rrule: String? = null,         // правило повтора серии
    val mail: MailInfo? = null,        // письмо, к которому относится событие «Письмо»
    val place: String? = null,         // адрес выезда (поле «Место» календаря); только у выездов
    val hasFiles: Boolean = false,     // есть прикреплённые документы выезда — значок во второй строке
    val hasAlarm: Boolean? = null,     // есть ли напоминание (любое); null — у дней рождения из контактов не показываем
    // Раз серии, изменённый отдельно (в Google — «исключение»): своя запись, но относится к серии seriesId,
    // исходное время раза — seriesInstance. Такой раз показываем повторяющимся, «этот и следующие / вся серия» меняют серию.
    val seriesId: Long? = null,
    val seriesInstance: Long? = null,
) {
    /** Название без приставки типа: "Задача: тест" → "тест". Пусто, если названия нет. */
    val shortTitle: String
        get() {
            val t = type ?: return title
            // Заголовок мог быть записан на другом языке — узнаём приставку на любом
            val prefixes = if (t == EventType.MAIL) (mail?.kind ?: MailKind.REPLY).allVerbs + t.allLabels else t.allLabels
            if (title in prefixes) return ""
            prefixes.firstOrNull { title.startsWith("$it: ") }?.let { return title.removePrefix("$it: ") }
            return title
        }

    /**
     * Заголовок для списков: приставка типа («Звонок: …») — на выбранном языке,
     * даже если событие записано в календарь на другом.
     */
    val displayTitle: String
        get() {
            val t = type ?: return title
            if (fromContacts) return title
            val prefixes = if (t == EventType.MAIL) (mail?.kind ?: MailKind.REPLY).allVerbs + t.allLabels else t.allLabels
            val known = title in prefixes || prefixes.any { title.startsWith("$it: ") }
            if (!known) return title
            val prefix = if (t == EventType.MAIL) (mail?.kind ?: MailKind.REPLY).verb else t.label
            return shortTitle.let { if (it.isEmpty()) prefix else "$prefix: $it" }
        }

    /** Подпись типа: у дней рождения из контактов своя, остальные — по типу. */
    val typeLabel: String?
        get() = if (fromContacts) L10n.str("type_birthday") else type?.label

    /**
     * Тап по иконке отмечает «выполнено» (и повторный — снимает): задачи, наши «События»
     * и события из чужих календарей (без нашего типа). Остальные типы выполняют своё действие.
     */
    val iconTogglesDone: Boolean
        get() = !fromContacts && (type == null || type == EventType.TASK || type == EventType.OTHER)

    /** Последний день, который занимает событие (у «весь день» конец — начало следующего дня). */
    fun lastDay(): LocalDate {
        val first = start.toLocalDate()
        val endExclusive = end.minusNanos(1)
        return if (endExclusive.isBefore(start)) first else endExclusive.toLocalDate()
    }

    /** Дни, которые занимает событие (для недели, месяца, года). */
    fun days(): List<LocalDate> {
        val last = lastDay()
        return generateSequence(start.toLocalDate()) { it.plusDays(1) }.takeWhile { !it.isAfter(last) }.toList()
    }

    /** Сколько дней занимает событие «весь день» (конец — начало следующего дня за последним). */
    fun allDayDays(): Int {
        val n = start.toLocalDate().daysUntil(end.toLocalDate())
        return if (n < 1) 1 else n.toInt()
    }
}

/** То, что собирает окно "Новое". */
/** Файл, прикреплённый при создании события: ссылка из выбора файла и подпись (Билет, Бронь…). */
data class NewFile(val uri: String, val label: String)

/** Последний день события «весь день» по началу и концу (конец — начало дня после последнего). */
fun allDayLastDate(start: LocalDateTime, endExclusive: LocalDateTime): LocalDate {
    val first = start.toLocalDate()
    val last = endExclusive.toLocalDate().minusDays(1)
    return if (last < first) first else last
}

data class NewEvent(
    val type: EventType,
    val contact: ContactRef?,
    val title: String?,
    val start: LocalDateTime,
    val end: LocalDateTime,      // для «весь день» — начало дня после последнего
    val allDay: Boolean,
    val note: String?,
    val calendarId: Long,
    val reminders: List<Int>,
    val rrule: String? = null,
    val mail: MailInfo? = null,
    val place: String? = null,   // адрес выезда: пишется в поле «Место» календаря
    val files: List<NewFile> = emptyList(), // документы, прикреплённые сразу при создании
)
