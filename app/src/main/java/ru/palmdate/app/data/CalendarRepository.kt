package ru.palmdate.app.data

import ru.palmdate.app.R
import ru.palmdate.app.str
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import android.provider.CalendarContract.Reminders
import ru.palmdate.app.model.CalendarInfo
import ru.palmdate.app.model.ContactRef
import ru.palmdate.app.model.ContactStat
import ru.palmdate.app.model.DeleteScope
import ru.palmdate.app.model.EventType
import ru.palmdate.app.model.icon
import ru.palmdate.app.model.color
import ru.palmdate.app.model.MailInfo
import ru.palmdate.app.model.MailKind
import ru.palmdate.app.model.NewEvent
import ru.palmdate.app.model.Outcome
import ru.palmdate.app.model.PalmEvent
import java.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.daysUntil
import ru.palmdate.app.time.*
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone

/**
 * События — в системном календаре Android (CalendarContract), поэтому они
 * синхронизируются с Google и видны в любом другом календаре.
 * Тип, контакт и номер — в своей базе (Room) + дублируются меткой в описании события,
 * чтобы их можно было восстановить, если база потеряется.
 */
class CalendarRepository(
    context: Context,
    private val links: LinkDao,
    private val contacts: ContactsRepository,
) {
    private val resolver = context.contentResolver
    private val zone: ZoneId get() = ZoneId.systemDefault()

    private fun LocalDate.millis() = toJava().atStartOfDay(zone).toInstant().toEpochMilli()

    /** Календари, которые пользователь скрыл галочками. "Невидимость" по мнению Android не учитываем. */
    @Volatile var hiddenCalendars: Set<Long> = emptySet()

    private fun shownFilter(): String =
        hiddenCalendars.takeIf { it.isNotEmpty() }
            ?.let { "${Instances.CALENDAR_ID} NOT IN (${it.joinToString(",")})" } ?: "1"

    private fun instancesUri(from: Long, to: Long): Uri =
        Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from)
            ContentUris.appendId(it, to)
        }.build()

    suspend fun eventsFor(day: LocalDate) = eventsBetween(day, day.plusDays(1))

    /**
     * История контакта: все разы всех событий, привязанных к нему, за 3 года назад и год вперёд.
     * Повторяющиеся события разворачиваются в отдельные разы.
     */
    suspend fun historyFor(lookupKey: String): List<PalmEvent> {
        // Связи по ключу контакта, а если ключ изменился (новый телефон) — ещё и по его номерам
        val byKey = links.byContact(lookupKey)
        val byPhone = contacts.phones(lookupKey).map { it.number }.distinct().flatMap { links.byPhone(it) }
        val ids = (byKey + byPhone).map { it.eventId }.distinct()
        val today = LocalDate.now()
        val from = today.minusYears(3)
        val to = today.plusYears(1)
        val events = ids.chunked(500).flatMap { chunk -> eventsBetween(from, to, onlyIds = chunk) }
        val bdays = birthdayEvents(from, to, onlyKey = lookupKey)
        return (events + bdays).sortedBy { it.start }
    }

    /**
     * Статистика по людям: сколько состоявшихся звонков и встреч и отправленных писем с каждым с даты [from] по сейчас.
     * Считаются только прошедшие разы с итогом «Состоялось» (для письма — «Отправлено»).
     */
    suspend fun contactStats(from: LocalDate): List<ContactStat> {
        val wanted = setOf(EventType.CALL.name, EventType.MEETING.name, EventType.MAIL.name)
        val ids = links.allLinks().filter { it.type in wanted && it.lookupKey != null }.map { it.eventId }.distinct()
        if (ids.isEmpty()) return emptyList()
        val now = LocalDateTime.now()
        val events = ids.chunked(500).flatMap { eventsBetween(from, LocalDate.now().plusDays(1), onlyIds = it) }
            .filter { !it.start.isAfter(now) && it.outcome == Outcome.DONE && it.contact != null }
        return events.groupBy { it.contact!!.lookupKey }.map { (_, list) ->
            ContactStat(
                contact = list.last().contact!!,
                calls = list.count { it.type == EventType.CALL },
                meetings = list.count { it.type == EventType.MEETING },
                mails = list.count { it.type == EventType.MAIL },
            )
        }.filter { it.total > 0 }
    }

    /** Адрес события (поле «Место» календаря). Пусто — null. */
    suspend fun location(eventId: Long): String? = runCatching {
        resolver.query(ContentUris.withAppendedId(Events.CONTENT_URI, eventId), arrayOf(Events.EVENT_LOCATION), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Задать адрес события (null или пусто — убрать). */
    suspend fun setLocation(eventId: Long, place: String?) {
        resolver.update(
            ContentUris.withAppendedId(Events.CONTENT_URI, eventId),
            ContentValues().apply { put(Events.EVENT_LOCATION, place?.trim().orEmpty()) }, null, null,
        )
    }

    /** Письмо события (с черновиком) — для экранов почты. */
    suspend fun mailLink(eventId: Long): MailLink? = links.mail(eventId)

    /** Сохранить черновик письма события (или убрать: draft == null). */
    suspend fun setMailDraft(eventId: Long, draft: String?, draftId: String?) {
        val m = links.mail(eventId) ?: return
        links.upsertMail(m.copy(draft = draft, draftId = draftId))
    }

    /** Все события в диапазоне дней [from, toExclusive), с типом, контактом и цветом. */
    suspend fun eventsBetween(
        from: LocalDate,
        toExclusive: LocalDate,
        onlyIds: List<Long>? = null,
    ): List<PalmEvent> {
        data class Raw(
            val id: Long, val title: String, val begin: Long, val end: Long,
            val allDay: Boolean, val desc: String?, val color: Int,
            val calName: String, val calId: Long, val rrule: String?,
        ) { val recurring get() = !rrule.isNullOrEmpty() }

        val raws = ArrayList<Raw>()
        resolver.query(
            instancesUri(from.millis(), toExclusive.millis()),
            arrayOf(
                Instances.EVENT_ID, Instances.TITLE, Instances.BEGIN, Instances.END,
                Instances.ALL_DAY, Instances.DESCRIPTION, Instances.DISPLAY_COLOR,
                Instances.CALENDAR_DISPLAY_NAME, Instances.CALENDAR_ID, Instances.RRULE,
            ),
            shownFilter() +
                (onlyIds?.let { " AND ${Instances.EVENT_ID} IN (${it.joinToString(",")})" } ?: ""),
            null,
            "${Instances.BEGIN} ASC, ${Instances.ALL_DAY} DESC",
        )?.use { c ->
            while (c.moveToNext()) {
                raws += Raw(
                    c.getLong(0), c.getString(1) ?: "", c.getLong(2), c.getLong(3),
                    c.getInt(4) == 1, c.getString(5), c.getInt(6),
                    c.getString(7) ?: "", c.getLong(8), c.getString(9),
                )
            }
        }

        // Починка: у повторяющегося события таблица разов (Instances) осталась с одним разом нулевой длины
        // (так было у «Теннис»/«Показания»: Google показывает серию, у нас один раз). Перезаписываем начало и длительность —
        // Android заново считает разы. Каждое событие чиним один раз за запуск.
        val broken = raws.filter { it.recurring && !it.allDay && it.end <= it.begin }.map { it.id }.distinct().filter { repaired.add(it) }
        if (broken.isNotEmpty() && broken.count { touchSeries(it) } > 0) return eventsBetween(from, toExclusive, onlyIds)

        val ids = raws.map { it.id }.distinct()
        val linkById = links.byIds(ids).associateBy { it.eventId }.toMutableMap()
        val outcomeByKey = links.outcomes(ids).associateBy { it.eventId to it.instanceStart }
        val mailById = links.mailByIds(ids).associateBy { it.eventId }.toMutableMap()
        val accountByCal = calendarAccounts()
        // Есть ли у событий документы выезда — для значка в строке списка
        val withFiles = HashSet<Long>()
        ids.chunked(500).forEach { withFiles += links.eventIdsWithFiles(it) }
        // Адреса событий (поле «Место» календаря): нужны для «Маршрут» по тапу на иконку
        val placeById = HashMap<Long, String>()
        ids.chunked(500).forEach { chunk ->
            resolver.query(
                Events.CONTENT_URI, arrayOf("_id", Events.EVENT_LOCATION),
                "_id IN (${chunk.joinToString(",")})", null, null,
            )?.use { c ->
                while (c.moveToNext()) c.getString(1)?.takeIf { it.isNotBlank() }?.let { placeById[c.getLong(0)] = it }
            }
        }

        // Длительность из самого события: таблица Instances у некоторых событий хранит конец = началу (12:00–12:00),
        // хотя в событии длительность верная (Google показывает её правильно)
        val lengthById = HashMap<Long, Long>()
        ids.chunked(500).forEach { chunk ->
            resolver.query(
                Events.CONTENT_URI, arrayOf("_id", Events.DTSTART, Events.DTEND, Events.DURATION),
                "_id IN (${chunk.joinToString(",")})", null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val st = c.getLong(1)
                    val en = if (c.isNull(2)) 0L else c.getLong(2)
                    val len = if (en > st) en - st else c.getString(3)?.let { parseDuration(it) } ?: 0L
                    if (len > 0) lengthById[c.getLong(0)] = len
                }
            }
        }

        // Разы серии, изменённые отдельно (исключения Google): у них нет своего правила повтора —
        // берём серию (ORIGINAL_ID), её правило и исходное время раза, чтобы показывать их повторяющимися
        val exceptionOf = HashMap<Long, Pair<Long, Long>>() // id раза → (id серии, исходное время раза)
        raws.filter { !it.recurring }.map { it.id }.distinct().chunked(500).forEach { chunk ->
            resolver.query(
                Events.CONTENT_URI, arrayOf("_id", Events.ORIGINAL_ID, Events.ORIGINAL_INSTANCE_TIME),
                "_id IN (${chunk.joinToString(",")}) AND ${Events.ORIGINAL_ID} IS NOT NULL", null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val orig = c.getString(1)?.toLongOrNull() ?: continue
                    exceptionOf[c.getLong(0)] = orig to (if (c.isNull(2)) 0L else c.getLong(2))
                }
            }
        }
        val seriesRule = HashMap<Long, String>()
        exceptionOf.values.map { it.first }.distinct().chunked(500).forEach { chunk ->
            resolver.query(
                Events.CONTENT_URI, arrayOf("_id", Events.RRULE),
                "_id IN (${chunk.joinToString(",")})", null, null,
            )?.use { c -> while (c.moveToNext()) c.getString(1)?.takeIf { it.isNotEmpty() }?.let { seriesRule[c.getLong(0)] = it } }
        }

        // Есть ли у события напоминание (любое) — колокольчик во второй строке
        val alarmIds = HashSet<Long>()
        ids.chunked(500).forEach { chunk ->
            resolver.query(
                Events.CONTENT_URI, arrayOf("_id", Events.HAS_ALARM),
                "_id IN (${chunk.joinToString(",")})", null, null,
            )?.use { c -> while (c.moveToNext()) if (c.getInt(1) != 0) alarmIds += c.getLong(0) }
        }

        val calendarEvents = raws.map { r ->
            // Итог: из базы, а для обычных (не повторяющихся) событий — восстанавливаем из строки в описании
            var outcome = outcomeByKey[r.id to r.begin]
            if (outcome == null && !r.recurring) {
                OutcomeLine.parse(r.desc)?.let { (o, n) ->
                    outcome = OutcomeRow(r.id, r.begin, o.name, n).also { row -> links.setOutcome(row) }
                }
            }
            val link = linkById[r.id] ?: Marker.parse(r.desc)?.let {
                // восстановили связь из метки в описании
                EventLink(r.id, it.type.name, it.lookupKey, it.phone).also { l -> links.upsert(l); linkById[r.id] = l }
            }
            // Письмо: из базы, иначе восстанавливаем из метки
            val type = EventType.parse(link?.type)
            val mail = if (type != EventType.MAIL) null else (mailById[r.id] ?: mailFromMarker(Marker.parse(r.desc)?.mail)?.let { ml ->
                ml.copy(eventId = r.id, subject = if (ml.kind == MailKind.REPLY.name) r.title.substringAfter(": ", "") .takeIf { it.isNotEmpty() } else null)
                    .also { links.upsertMail(it); mailById[r.id] = it }
            })?.toInfo()
            val contact = link?.lookupKey?.let { key ->
                val phone = link.phone ?: links.rememberedPhone(key)
                // Ключ контакта мог измениться (новый телефон): тогда ищем по номеру
                contacts.byLookupKey(key, phone) ?: phone?.let { contacts.byPhone(it) }
            }
            // all-day события хранятся в UTC, обычные — в локальной зоне
            val tz = if (r.allDay) ZoneOffset.UTC else zone
            PalmEvent(
                eventId = r.id,
                title = r.title,
                start = java.time.LocalDateTime.ofInstant(Instant.ofEpochMilli(r.begin), tz).toKx(),
                end = java.time.LocalDateTime.ofInstant(Instant.ofEpochMilli(if (!r.allDay && r.end <= r.begin) r.begin + (lengthById[r.id] ?: 0L) else r.end), tz).toKx(),
                allDay = r.allDay,
                type = type,
                contact = contact,
                note = OutcomeLine.strip(Marker.strip(r.desc))?.takeIf { it.isNotBlank() },
                color = r.color,
                calendarName = r.calName,
                accountName = accountByCal[r.calId] ?: "",
                calendarId = r.calId,
                recurring = r.recurring || exceptionOf[r.id]?.let { it.first in seriesRule } == true,
                rrule = r.rrule ?: exceptionOf[r.id]?.let { seriesRule[it.first] },
                instanceStart = r.begin,
                seriesId = exceptionOf[r.id]?.first?.takeIf { it in seriesRule },
                seriesInstance = exceptionOf[r.id]?.takeIf { it.first in seriesRule }?.second,
                outcome = Outcome.parse(outcome?.status),
                outcomeNote = outcome?.note,
                mail = mail,
                place = placeById[r.id],
                hasFiles = r.id in withFiles,
                hasAlarm = r.id in alarmIds,
            )
        }
        if (onlyIds != null) return calendarEvents

        // Дни рождения из контактов — без дублей с календарём "Дни рождения"
        val bdays = birthdayEvents(from, toExclusive).filterNot { b ->
            val name = b.contact?.name?.lowercase() ?: return@filterNot false
            calendarEvents.any { it.allDay && it.start.toLocalDate() == b.start.toLocalDate() && it.title.lowercase().contains(name) }
        }
        return (calendarEvents + bdays).sortedWith(compareBy({ it.start }, { !it.allDay }))
    }

    /**
     * Дни рождения из карточек контактов как события на весь день.
     * У каждого свой постоянный отрицательный id, чтобы не путать с событиями календаря.
     */
    private suspend fun birthdayEvents(from: LocalDate, toExclusive: LocalDate, onlyKey: String? = null): List<PalmEvent> {
        if (!SettingsStore.current.birthdaysShown) return emptyList()
        val list = contacts.birthdays().filter { onlyKey == null || it.lookupKey == onlyKey }
        if (list.isEmpty()) return emptyList()
        val ids = list.map { birthdayId(it.lookupKey) }
        val outcomeByKey = links.outcomes(ids).associateBy { it.eventId to it.instanceStart }
        val result = ArrayList<PalmEvent>()
        for (b in list) {
            for (year in from.year..toExclusive.year) {
                val date = runCatching {
                    // 29 февраля в невисокосный год — 28-го
                    java.time.LocalDate.of(year, b.month, minOf(b.day, java.time.YearMonth.of(year, b.month).lengthOfMonth())).toKx()
                }.getOrNull() ?: continue
                if (date < from || date >= toExclusive) continue
                val id = birthdayId(b.lookupKey)
                val instance = date.startOfDayUtcMillis()
                val age = b.year?.let { year - it }?.takeIf { it in 1..129 }
                val o = outcomeByKey[id to instance]
                result += PalmEvent(
                    eventId = id,
                    title = str(R.string.type_birthday),
                    start = date.atStartOfDay(),
                    end = date.plusDays(1).atStartOfDay(),
                    allDay = true,
                    type = EventType.BIRTHDAY,
                    contact = contacts.byLookupKey(b.lookupKey, links.rememberedPhone(b.lookupKey)),
                    note = age?.let { str(R.string.birthday_turns, it) },
                    color = 0xFFD35400.toInt(),
                    calendarName = str(R.string.contacts_calendar),
                    recurring = true,          // итог хранится только в приложении
                    instanceStart = instance,
                    outcome = Outcome.parse(o?.status),
                    outcomeNote = o?.note,
                    fromContacts = true,
                )
            }
        }
        return result
    }

    private fun birthdayId(lookupKey: String): Long = -(1L + (lookupKey.hashCode().toLong() and 0x7fffffffL))

    /**
     * Поставить или снять итог (outcome == null) у конкретного раза события.
     * У обычного события итог дописывается строкой "Итог: …" в описание — его видно в Google Календаре.
     * У повторяющегося описание общее на всю серию, поэтому итог хранится только в приложении.
     */
    suspend fun setOutcome(e0: PalmEvent, outcome: Outcome?, note: String?) {
        val e = silenceAlarms(e0, outcome)
        if (outcome == null) links.clearOutcome(e.eventId, e.instanceStart)
        else links.setOutcome(OutcomeRow(e.eventId, e.instanceStart, outcome.name, note?.trim()?.takeIf { it.isNotEmpty() }))

        // У серии описание общее — итог только в приложении; у отдельно изменённого раза описание своё
        if (e.recurring && e.seriesId == null) return
        runCatching {
            val uri = ContentUris.withAppendedId(Events.CONTENT_URI, e.eventId)
            val desc = resolver.query(uri, arrayOf(Events.DESCRIPTION), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
            val newDesc = OutcomeLine.replace(desc, outcome?.let { OutcomeLine.make(it, e.type, note) })
            resolver.update(uri, ContentValues().apply { put(Events.DESCRIPTION, newDesc) }, null, null)
        }
    }

    /** Напоминания, снятые отметкой «сделано/отменено/перенесено»: id события → минуты («15,60»). */
    private val savedAlarms = context.getSharedPreferences("saved_alarms", Context.MODE_PRIVATE)

    /**
     * Отметили «сделано/отменено/перенесено» — снимаем напоминания (запомнив их), вернули «не сделано» — восстанавливаем.
     * У повторяющегося напоминания общие на серию, поэтому этот раз сначала выделяем отдельным событием
     * (как при смене времени «только этот раз»): у остальных разов напоминания остаются.
     * Возвращает событие, к которому дальше писать итог (у выделенного раза — новый id).
     */
    private suspend fun silenceAlarms(e: PalmEvent, outcome: Outcome?): PalmEvent {
        val was = e.outcome?.silencesAlarms == true
        val now = outcome?.silencesAlarms == true
        if (now && !was) {
            val current = reminders(e.eventId)
            if (current.isEmpty()) return e
            // Отдельно изменённый раз — уже своя запись со своими напоминаниями, выделять не нужно
            val target = if (e.recurring && e.seriesId == null) detachInstance(e) else e
            savedAlarms.edit().putString(target.eventId.toString(), current.joinToString(",")).apply()
            setReminders(target.eventId, emptyList())
            return target
        }
        if (!now && was) {
            val saved = savedAlarms.getString(e.eventId.toString(), null) ?: return e
            savedAlarms.edit().remove(e.eventId.toString()).apply()
            val minutes = saved.split(",").mapNotNull { it.trim().toIntOrNull() }
            // Если напоминания успели поставить вручную — не трогаем
            if (reminders(e.eventId).isEmpty()) setReminders(e.eventId, minutes)
        }
        return e
    }

    /** Выделить один раз серии отдельным событием (в серии он пропадает). Итог и связи переходят к нему. */
    private suspend fun detachInstance(e: PalmEvent): PalmEvent {
        // Как в Google: раз остаётся в серии (исключение) — у него свои напоминания, а повтор виден как раньше
        val newId = makeException(e, null, null, null)
        return e.copy(eventId = newId, seriesId = e.eventId, seriesInstance = e.instanceStart)
    }

    /**
     * Исключение для одного раза серии — так делает сам Google Календарь, когда меняют «только этот раз»:
     * отдельная запись, привязанная к серии (ORIGINAL_ID), с исходным временем раза. Раз остаётся частью серии.
     * [start]/[lengthMs]/[allDay] — новое время (null — время не меняется). Напоминания — как у серии.
     * Связи, письмо и итог этого раза переходят к записи исключения. Возвращает её id.
     */
    private suspend fun makeException(e: PalmEvent, start: Long?, lengthMs: Long?, allDay: Boolean?): Long {
        val alarms = reminders(e.eventId)
        val v = ContentValues().apply {
            put(Events.ORIGINAL_INSTANCE_TIME, e.instanceStart)
            put(Events.STATUS, Events.STATUS_CONFIRMED)
            if (start != null && lengthMs != null && allDay != null) {
                put(Events.DTSTART, start)
                // Исключению нельзя передавать DTEND — провайдер отвечает
                // «Exceptions can't overwrite dtend». Длительность — только DURATION,
                // конец провайдер считает сам (DTSTART + DURATION).
                put(Events.DURATION, if (allDay) "P${maxOf(1L, lengthMs / 86_400_000L)}D" else secDuration(lengthMs))
                put(Events.ALL_DAY, if (allDay) 1 else 0)
                put(Events.EVENT_TIMEZONE, if (allDay) "UTC" else TimeZone.getDefault().id)
            }
        }
        val newId = resolver.insert(ContentUris.withAppendedId(Events.CONTENT_EXCEPTION_URI, e.eventId), v)
            ?.let { ContentUris.parseId(it) } ?: error(str(R.string.err_change_time))
        // Напоминания исключения — как у серии (Android может их не скопировать)
        if (reminders(newId).sorted() != alarms.sorted()) setReminders(newId, alarms)
        links.byIds(listOf(e.eventId)).firstOrNull()?.let { links.upsert(it.copy(eventId = newId)) }
        links.mail(e.eventId)?.let { links.upsertMail(it.copy(eventId = newId)) }
        val newBegin = start ?: e.instanceStart
        links.outcomes(listOf(e.eventId)).filter { it.instanceStart == e.instanceStart }.forEach { o ->
            links.setOutcome(o.copy(eventId = newId, instanceStart = newBegin))
            links.clearOutcome(e.eventId, o.instanceStart)
        }
        return newId
    }

    /** Строка итога в описании события: "Итог: Не дозвонился — перезвонить после обеда". */
    private object OutcomeLine {
        private val re = Regex("""(?m)^(?:Итог|Result): ([^\n—]+?)(?: — ([^\n]*))?\s*$""")

        fun make(o: Outcome, type: EventType?, note: String?) =
            str(R.string.outcome_line_prefix) + o.label(type) + (note?.trim()?.takeIf { it.isNotEmpty() }?.let { " — $it" } ?: "")

        fun parse(desc: String?): Pair<Outcome, String?>? {
            val m = desc?.let { re.find(it) } ?: return null
            val o = Outcome.fromLabel(m.groupValues[1]) ?: return null
            return o to m.groupValues[2].takeIf { it.isNotBlank() }
        }

        fun strip(desc: String?) = desc?.replace(re, "")?.trim()

        fun find(desc: String): String? = re.find(desc)?.value?.trim()

        /** Заменить строку итога (или убрать, если line == null), сохранив остальное описание и метку. */
        fun replace(desc: String?, line: String?): String {
            val rest = desc?.replace(re, "")?.trim()?.takeIf { it.isNotEmpty() }
            return listOfNotNull(line, rest).joinToString("\n")
        }
    }

    /** id календаря → аккаунт (для подписи в подробностях). */
    private fun calendarAccounts(): Map<Long, String> {
        val map = HashMap<Long, String>()
        resolver.query(Calendars.CONTENT_URI, arrayOf(Calendars._ID, Calendars.ACCOUNT_NAME), null, null, null)
            ?.use { c -> while (c.moveToNext()) map[c.getLong(0)] = c.getString(1) ?: "" }
        return map
    }

    /**
     * Перенести событие в другой календарь. Android не умеет "перемещать", поэтому:
     * копия в новом календаре (время, текст, повтор, место, напоминания, тип и контакт) + удаление оригинала.
     * Повторяющееся событие переносится всей серией. Нельзя: одно повторение из серии и встречи с гостями.
     * Возвращает id нового события.
     */
    suspend fun move(eventId: Long, targetCalendarId: Long): Long {
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, eventId)
        val cols = arrayOf(
            Events.TITLE, Events.DESCRIPTION, Events.DTSTART, Events.DTEND, Events.DURATION,
            Events.ALL_DAY, Events.EVENT_TIMEZONE, Events.EVENT_END_TIMEZONE, Events.RRULE, Events.RDATE,
            Events.EXRULE, Events.EXDATE, Events.EVENT_LOCATION, Events.AVAILABILITY, Events.ACCESS_LEVEL,
            Events.ORIGINAL_ID, Events.CALENDAR_ID,
        )
        val values = ContentValues()
        var sourceCal = -1L
        resolver.query(uri, cols, null, null, null)?.use { c ->
            if (!c.moveToFirst()) error(str(R.string.err_event_not_found))
            if (!c.isNull(15)) error(str(R.string.err_move_occurrence))
            sourceCal = c.getLong(16)
            for (i in 0 until 15) {
                if (c.isNull(i)) continue
                when (c.getType(i)) {
                    android.database.Cursor.FIELD_TYPE_INTEGER -> values.put(cols[i], c.getLong(i))
                    else -> values.put(cols[i], c.getString(i))
                }
            }
        } ?: error(str(R.string.err_event_not_found))
        if (sourceCal == targetCalendarId) return eventId

        // Встречи с гостями: при удалении оригинала гости получат отмену — так не переносим
        val guests = resolver.query(
            CalendarContract.Attendees.CONTENT_URI, arrayOf(CalendarContract.Attendees.ATTENDEE_EMAIL),
            "${CalendarContract.Attendees.EVENT_ID} = ?", arrayOf(eventId.toString()), null,
        )?.use { it.count } ?: 0
        if (guests > 1) error(str(R.string.err_move_guests))

        // У повторяющихся событий вместо DTEND должна быть DURATION
        if (values.containsKey(Events.RRULE)) {
            if (!values.containsKey(Events.DURATION)) {
                val start = values.getAsLong(Events.DTSTART)
                val end = values.getAsLong(Events.DTEND)
                if (start != null && end != null) values.put(Events.DURATION, secDuration(end - start))
            }
            values.remove(Events.DTEND)
        } else {
            values.remove(Events.DURATION)
        }
        values.put(Events.CALENDAR_ID, targetCalendarId)

        val reminders = reminders(eventId)
        val newId = resolver.insert(Events.CONTENT_URI, values)?.let { ContentUris.parseId(it) }
            ?: error(str(R.string.err_create_in_new_calendar))
        insertReminders(newId, reminders)

        // Тип, контакт и номер переезжают вместе с событием
        links.byIds(listOf(eventId)).firstOrNull()?.let { links.upsert(it.copy(eventId = newId)) }
        links.mail(eventId)?.let { links.upsertMail(it.copy(eventId = newId)); links.deleteMail(eventId) }
        links.outcomes(listOf(eventId)).forEach { links.setOutcome(it.copy(eventId = newId)) }
        links.clearOutcomes(eventId)

        resolver.delete(uri, null, null)
        links.delete(eventId)
        return newId
    }

    /** Дни года, в которые есть хоть одно событие — для вида "Год". Лёгкий запрос без контактов. */
    fun daysWithEvents(from: LocalDate, toExclusive: LocalDate): Set<LocalDate> {
        val days = HashSet<LocalDate>()
        resolver.query(
            instancesUri(from.millis(), toExclusive.millis()),
            arrayOf(Instances.BEGIN, Instances.END, Instances.ALL_DAY),
            shownFilter(), null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val tz = if (c.getInt(2) == 1) ZoneOffset.UTC else zone
                var d = Instant.ofEpochMilli(c.getLong(0)).atZone(tz).toLocalDate().toKx()
                val last = Instant.ofEpochMilli(maxOf(c.getLong(0), c.getLong(1) - 1)).atZone(tz).toLocalDate().toKx()
                while (!d.isAfter(last) && d.isBefore(toExclusive)) {
                    if (!d.isBefore(from)) days += d
                    d = d.plusDays(1)
                }
            }
        }
        if (SettingsStore.current.birthdaysShown) contacts.birthdays().forEach { b ->
            for (year in from.year..toExclusive.year) {
                runCatching {
                    java.time.LocalDate.of(year, b.month, minOf(b.day, java.time.YearMonth.of(year, b.month).lengthOfMonth())).toKx()
                }.getOrNull()?.takeIf { it >= from && it < toExclusive }?.let { days += it }
            }
        }
        return days
    }

    suspend fun create(e: NewEvent): Long {
        val name = e.contact?.name ?: e.title?.takeIf { it.isNotBlank() }
        val title = when {
            // Письмо: "Ответить: тема" / "Написать: Иван Петров"
            e.type == EventType.MAIL && e.mail != null -> {
                val m: MailInfo = e.mail!!   // выше проверено: не null
                val what = e.title?.takeIf { it.isNotBlank() }
                    ?: if (m.kind == MailKind.REPLY) m.subject?.takeIf { it.isNotBlank() } ?: m.peer else e.contact?.name ?: m.peer
                if (what != null) "${m.kind.verb}: $what" else m.kind.verb
            }
            name != null -> "${e.type.label}: $name"
            else -> e.type.label
        }
        val desc = withMarker(e.note, e.type, e.contact?.lookupKey, e.contact?.phone, mailMarker(e.mail))
        val allDay = e.allDay
        val firstDate = e.start.toLocalDate()
        val allDayCount = if (allDay) allDayDays(firstDate, e.end.toLocalDate()) else 0
        val lastDateExclusive = firstDate.plusDays(allDayCount.toLong())
        val startMs = if (allDay) firstDate.startOfDayUtcMillis()
        else e.start.toJava().atZone(zone).toInstant().toEpochMilli()
        val lengthMs = if (allDay) allDayCount * 86_400_000L else timedLengthMs(e.start, e.end)

        val values = ContentValues().apply {
            put(Events.CALENDAR_ID, e.calendarId)
            put(Events.TITLE, title)
            put(Events.DESCRIPTION, desc)
            if (allDay) { // событие на весь день (например, день рождения)
                put(Events.ALL_DAY, 1)
                put(Events.EVENT_TIMEZONE, "UTC")
                put(Events.DTSTART, startMs)
                put(Events.DTEND, lastDateExclusive.startOfDayUtcMillis())
            } else {
                put(Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
                put(Events.DTSTART, startMs)
                put(Events.DTEND, startMs + lengthMs)
            }
            // Повтор: у повторяющегося события вместо конца — длительность
            e.rrule?.let { rule ->
                remove(Events.DTEND)
                put(Events.RRULE, rule)
                put(Events.DURATION, if (allDay) "P${allDayCount}D" else secDuration(lengthMs))
            }
            put(Events.HAS_ALARM, if (e.reminders.isEmpty()) 0 else 1)
            // Адрес выезда — в поле «Место» календаря: видно в Google и переживает переустановку
            e.place?.takeIf { it.isNotBlank() }?.let { put(Events.EVENT_LOCATION, it.trim()) }
        }
        val eventId = resolver.insert(Events.CONTENT_URI, values)?.let { ContentUris.parseId(it) }
            ?: error(str(R.string.err_calendar_refused))

        insertReminders(eventId, e.reminders)
        links.upsert(EventLink(eventId, e.type.name, e.contact?.lookupKey, e.contact?.phone))
        e.mail?.let { m ->
            links.upsertMail(MailLink(eventId, m.kind.name, m.messageId, m.folder, m.subject, m.peerName, m.peerAddr, m.date))
        }
        e.contact?.let { c -> c.phone?.let { links.rememberPhone(ContactPhone(c.lookupKey, it)) } }
        return eventId
    }

    /**
     * Назначить (или сменить) событию тип, контакт и номер. Работает и для событий,
     * созданных не в приложении. type == null — снять тип.
     */
    suspend fun setLink(eventId: Long, type: EventType?, contact: ContactRef?) {
        if (type == null) links.delete(eventId)
        else links.upsert(EventLink(eventId, type.name, contact?.lookupKey, contact?.phone))
        contact?.phone?.let { links.rememberPhone(ContactPhone(contact.lookupKey, it)) }

        // Переписываем метку в описании, чтобы связь пережила переустановку.
        // В чужих календарях (только чтение) это не получится — тогда связь живёт только в базе.
        runCatching {
            val uri = ContentUris.withAppendedId(Events.CONTENT_URI, eventId)
            val desc = resolver.query(uri, arrayOf(Events.DESCRIPTION), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
            val keepMail = Marker.parse(desc)?.mail?.takeIf { type == EventType.MAIL }
            val newDesc = if (type == null) Marker.strip(desc) ?: ""
            else withMarker(Marker.strip(desc), type, contact?.lookupKey, contact?.phone, keepMail)
            resolver.update(uri, ContentValues().apply { put(Events.DESCRIPTION, newDesc) }, null, null)
        }
    }

    /**
     * Сменить повтор серии (rrule == null — сделать событие одиночным).
     * Android требует: у повторяющегося события DURATION вместо DTEND, у одиночного — наоборот.
     */
    /**
     * Сменить повтор «с этого раза»: прошлые разы (и их итоги) остаются как были,
     * с открытого раза — новое правило или одиночное событие. Если открыт первый раз — меняется вся серия.
     */
    suspend fun setRepeat(e0: PalmEvent, rrule: String?) {
        val e = e0.asSeries()
        if (!e.recurring) return setRepeatWhole(e.eventId, rrule)
        val s = series(e.eventId)
        if (e.instanceStart <= s.start) return setRepeatWhole(e.eventId, rrule)
        endSeriesBefore(e.eventId, s, e.instanceStart)
        newSeriesFrom(e.eventId, s, e.instanceStart, s.allDay, s.lengthMs, rrule, e.instanceStart)
    }

    private fun setRepeatWhole(eventId: Long, rrule: String?) {
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, eventId)
        var start = 0L
        var end = 0L
        var duration: String? = null
        var allDay = false
        var tz: String? = null
        resolver.query(uri, arrayOf(Events.DTSTART, Events.DTEND, Events.DURATION, Events.ALL_DAY, Events.EVENT_TIMEZONE), null, null, null)
            ?.use { c ->
                if (!c.moveToFirst()) error(str(R.string.err_event_not_found))
                start = c.getLong(0); end = c.getLong(1); duration = c.getString(2); allDay = c.getInt(3) == 1
                tz = c.getString(4)
            } ?: error(str(R.string.err_event_not_found))
        val lengthMs = when {
            end > start -> end - start
            duration != null -> parseDuration(duration!!) ?: 3_600_000L
            allDay -> 86_400_000L
            else -> 3_600_000L
        }
        // Android пересчитывает разы события, только если в изменении есть начало — передаём его всегда
        val values = ContentValues()
        values.put(Events.DTSTART, start)
        values.put(Events.ALL_DAY, if (allDay) 1 else 0)
        values.put(Events.EVENT_TIMEZONE, tz ?: if (allDay) "UTC" else TimeZone.getDefault().id)
        if (rrule == null) {
            values.putNull(Events.RRULE)
            values.putNull(Events.DURATION)
            values.put(Events.DTEND, start + lengthMs)
        } else {
            values.put(Events.RRULE, rrule)
            values.putNull(Events.DTEND)
            values.put(Events.DURATION, if (allDay) "P${maxOf(1L, lengthMs / 86_400_000L)}D" else secDuration(lengthMs))
        }
        if (resolver.update(uri, values, null, null) <= 0) error(str(R.string.err_change_repeat))
    }

    /** P3600S, PT1H, P1D, P1W → миллисекунды. */
    private fun parseDuration(d: String): Long? {
        val m = Regex("P(?:(\\d+)W)?(?:(\\d+)D)?(?:T?(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?)?").matchEntire(d.trim()) ?: return null
        fun g(i: Int) = m.groupValues[i].toLongOrNull() ?: 0L
        return ((g(1) * 7 + g(2)) * 86_400L + g(3) * 3600L + g(4) * 60L + g(5)) * 1000L
    }

    /* ---------- Правка события из подробностей ---------- */

    fun setTitle(eventId: Long, title: String) {
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, eventId)
        resolver.update(uri, ContentValues().apply { put(Events.TITLE, title) }, null, null)
    }

    /**
     * Новая заметка. Метка DateBook и строка итога в описании сохраняются.
     */
    fun setNote(eventId: Long, note: String?) {
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, eventId)
        val desc = resolver.query(uri, arrayOf(Events.DESCRIPTION), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        val outcomeLine = desc?.let { OutcomeLine.find(it) }
        val marker = desc?.let { Marker.find(it) }
        val newDesc = listOfNotNull(outcomeLine, note?.trim()?.takeIf { it.isNotEmpty() }, marker).joinToString("\n")
        resolver.update(uri, ContentValues().apply { put(Events.DESCRIPTION, newDesc) }, null, null)
    }

    /** Сколько дней занимает событие «весь день»: конец — начало дня после последнего (минимум 1 день). */
    private fun allDayDays(start: LocalDate, endExclusive: LocalDate): Int {
        val n = start.daysUntil(endExclusive)
        return if (n < 1) 1 else n.toInt()
    }

    /** Длительность обычного события в миллисекундах (минимум минута). */
    private fun timedLengthMs(start: LocalDateTime, end: LocalDateTime): Long =
        (minutesBetween(start, end) * 60_000L).coerceAtLeast(60_000L)

    /**
     * Новое время: начало и конец; allDay == true — событие на весь день (конец — начало дня после последнего).
     * У повторяющегося события [scope] решает, что менять: только этот раз (он становится отдельным событием),
     * этот и следующие (новая часть серии) или всю серию (сдвиг на ту же разницу, что и этот раз).
     */
    suspend fun setTime(e: PalmEvent, start: LocalDateTime, end: LocalDateTime, allDay: Boolean, scope: DeleteScope = DeleteScope.FOLLOWING) {
        try {
            setTimeRaw(e, start, end, allDay, scope)
        } catch (t: Exception) {
            throw IllegalStateException("${t.message} [${eventDump(e.eventId)}]", t)
        }
    }

    private val repaired = HashSet<Long>()

    /** Переписывает начало/длительность/правило серии теми же значениями, чтобы провайдер заново построил разы. */
    private fun touchSeries(id: Long): Boolean = runCatching {
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, id)
        val v = resolver.query(
            uri, arrayOf(Events.DTSTART, Events.DTEND, Events.DURATION, Events.RRULE, Events.EVENT_TIMEZONE), null, null, null,
        )?.use { c ->
            if (!c.moveToFirst()) return@use null
            val st = c.getLong(0)
            val en = if (c.isNull(1)) 0L else c.getLong(1)
            val len = if (en > st) en - st else c.getString(2)?.let { parseDuration(it) } ?: 0L
            ContentValues().apply {
                put(Events.DTSTART, st)
                putNull(Events.DTEND)
                put(Events.DURATION, secDuration(len))
                put(Events.RRULE, c.getString(3))
                c.getString(4)?.let { put(Events.EVENT_TIMEZONE, it) }
            }
        }
        v != null && resolver.update(uri, v, null, null) > 0
    }.getOrDefault(false)

    /** Сырые поля события — чтобы по тексту ошибки было видно, что хранит календарь. */
    private fun eventDump(id: Long): String = runCatching {
        resolver.query(
            ContentUris.withAppendedId(Events.CONTENT_URI, id),
            arrayOf(Events.DTSTART, Events.DTEND, Events.DURATION, Events.RRULE, Events.ALL_DAY, Events.EVENT_TIMEZONE, Events.DIRTY, Events.ORIGINAL_ID, Events.CALENDAR_ID),
            null, null, null,
        )?.use { c ->
            if (!c.moveToFirst()) "нет события"
            else "id=$id s=${c.getLong(0)} e=${c.getString(1)} dur=${c.getString(2)} rr=${c.getString(3)} ad=${c.getInt(4)} tz=${c.getString(5)} dirty=${c.getInt(6)} orig=${c.getString(7)} cal=${c.getLong(8)}"
        } ?: "нет данных"
    }.getOrElse { "dump: ${it.message}" }

    private suspend fun setTimeRaw(e0: PalmEvent, start: LocalDateTime, end: LocalDateTime, allDay: Boolean, scope: DeleteScope) {
        // Отдельно изменённый раз серии: «только этот» — правим сам раз как одиночное событие, иначе — серию
        val e = when {
            e0.seriesId == null -> e0
            scope == DeleteScope.ONE -> e0.copy(recurring = false, rrule = null, seriesId = null, seriesInstance = null)
            else -> e0.asSeries()
        }
        val firstDate = start.toLocalDate()
        val days = if (allDay) allDayDays(firstDate, end.toLocalDate()) else 0
        val lastDateExclusive = firstDate.plusDays(days.toLong())
        val length = if (allDay) days * 86_400_000L else timedLengthMs(start, end)
        val newStart = if (allDay) firstDate.startOfDayUtcMillis()
        else start.toJava().atZone(zone).toInstant().toEpochMilli()
        if (e.recurring) {
            val s = series(e.eventId)
            if (scope == DeleteScope.ONE) {
                // Только этот раз — как в Google: раз остаётся в серии (исключение) со своим временем
                makeException(e, newStart, length, allDay)
                return
            }
            // Этот и следующие, открыт не первый раз: прошлое не трогаем, с этого раза — новое время
            if (scope == DeleteScope.FOLLOWING && e.instanceStart > s.start) {
                endSeriesBefore(e.eventId, s, e.instanceStart)
                newSeriesFrom(
                    e.eventId, s, newStart, allDay, length,
                    s.rrule?.let { ruleWith(it, keepUntil = true) }, e.instanceStart,
                )
                return
            }
            // Вся серия (или «этот и следующие» с первого раза) — ниже сдвигаем серию целиком
        }
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, e.eventId)
        val values = ContentValues()
        values.put(Events.ALL_DAY, if (allDay) 1 else 0)
        values.put(Events.EVENT_TIMEZONE, if (allDay) "UTC" else TimeZone.getDefault().id)
        if (!e.recurring) {
            // У одиночного — DTEND без DURATION (у отдельно изменённых разов Google DURATION бывает заполнена)
            values.putNull(Events.DURATION)
            if (allDay) {
                values.put(Events.DTSTART, newStart)
                values.put(Events.DTEND, lastDateExclusive.startOfDayUtcMillis())
            } else {
                values.put(Events.DTSTART, newStart)
                values.put(Events.DTEND, newStart + length)
            }
        } else {
            var rule: String? = null
            val seriesStart = resolver.query(uri, arrayOf(Events.DTSTART, Events.RRULE), null, null, null)
                ?.use { if (it.moveToFirst()) { rule = it.getString(1); it.getLong(0) } else null } ?: error(str(R.string.err_event_not_found))
            // Правило передаём вместе с началом: без него Android строит разы как у одиночного события, и серия «пропадает»
            rule?.let { values.put(Events.RRULE, it) }
            if (allDay) {
                val dayShift = e.start.toLocalDate().daysUntil(firstDate)
                val seriesDate = Instant.ofEpochMilli(seriesStart).atZone(if (e.allDay) ZoneOffset.UTC else zone).toLocalDate().toKx()
                values.put(Events.DTSTART, seriesDate.plusDays(dayShift).startOfDayUtcMillis())
                values.put(Events.DURATION, "P${days}D")
            } else {
                val oldInstance = e.start.toJava().atZone(if (e.allDay) ZoneOffset.UTC else zone).toInstant().toEpochMilli()
                val delta = newStart - oldInstance
                values.put(Events.DTSTART, seriesStart + delta)
                values.put(Events.DURATION, secDuration(length))
            }
            values.putNull(Events.DTEND)
        }
        if (resolver.update(uri, values, null, null) <= 0) error(str(R.string.err_change_time))
    }

    fun reminders(eventId: Long): List<Int> {
        val list = ArrayList<Int>()
        resolver.query(
            Reminders.CONTENT_URI, arrayOf(Reminders.MINUTES),
            "${Reminders.EVENT_ID} = ?", arrayOf(eventId.toString()), "${Reminders.MINUTES} ASC",
        )?.use { c -> while (c.moveToNext()) list += c.getInt(0) }
        return list.distinct()
    }

    fun setReminders(eventId: Long, minutes: List<Int>) {
        resolver.delete(Reminders.CONTENT_URI, "${Reminders.EVENT_ID} = ?", arrayOf(eventId.toString()))
        insertReminders(eventId, minutes)
        resolver.update(
            ContentUris.withAppendedId(Events.CONTENT_URI, eventId),
            ContentValues().apply { put(Events.HAS_ALARM, if (minutes.isEmpty()) 0 else 1) }, null, null,
        )
    }

    private fun insertReminders(eventId: Long, minutes: List<Int>) {
        // Google принимает до 5 напоминаний на событие
        minutes.distinct().sorted().take(5).forEach { m ->
            resolver.insert(Reminders.CONTENT_URI, ContentValues().apply {
                put(Reminders.EVENT_ID, eventId)
                put(Reminders.METHOD, Reminders.METHOD_ALERT)
                put(Reminders.MINUTES, m)
            })
        }
    }

    /** Удалить только этот раз повторяющегося события (в Google он тоже пропадёт). */
    suspend fun deleteOne(e: PalmEvent) {
        if (e.seriesId != null) {
            // Отдельно изменённый раз: не стираем запись (тогда Google вернёт исходный раз), а отменяем её
            resolver.update(
                ContentUris.withAppendedId(Events.CONTENT_URI, e.eventId),
                ContentValues().apply { put(Events.STATUS, Events.STATUS_CANCELED) }, null, null,
            ).takeIf { it > 0 } ?: error(str(R.string.err_delete_occurrence))
            links.clearOutcome(e.eventId, e.instanceStart)
            return
        }
        if (!e.recurring) return delete(e.eventId)
        cancelInstance(e)
        links.clearOutcome(e.eventId, e.instanceStart)
    }

    /** Отдельно изменённый раз → серия и исходное время раза (для «этот и следующие / вся серия»). */
    private fun PalmEvent.asSeries(): PalmEvent {
        val sid = seriesId ?: return this
        return copy(eventId = sid, instanceStart = seriesInstance ?: instanceStart, seriesId = null, seriesInstance = null)
    }

    /** Убрать один раз из серии (исключение со STATUS_CANCELED). */
    private fun cancelInstance(e: PalmEvent) {
        val v = ContentValues().apply {
            put(Events.ORIGINAL_INSTANCE_TIME, e.instanceStart)
            put(Events.STATUS, Events.STATUS_CANCELED)
        }
        resolver.insert(ContentUris.withAppendedId(Events.CONTENT_EXCEPTION_URI, e.eventId), v)
            ?: error(str(R.string.err_delete_occurrence))
    }

    /** Удалить этот раз и все следующие; прошлые остаются. С первого раза — вся серия. */
    suspend fun deleteFollowing(e0: PalmEvent) {
        val e = e0.asSeries()
        if (!e.recurring) return delete(e.eventId)
        val s = series(e.eventId)
        if (e.instanceStart <= s.start) return delete(e.eventId)
        endSeriesBefore(e.eventId, s, e.instanceStart)
        links.outcomes(listOf(e.eventId)).filter { it.instanceStart >= e.instanceStart }
            .forEach { links.clearOutcome(it.eventId, it.instanceStart) }
    }

    /* ---------- Повторяющиеся события: изменения «с этого раза» ---------- */

    /** Серия: начало, правило, весь день ли, длительность раза и поля для копии. */
    /** DURATION в секундах; ноль Android не принимает (событие 12:00–12:00) — минимум 1 секунда. */
    private fun secDuration(ms: Long) = "P${maxOf(1L, ms / 1000)}S"

    private class Series(val start: Long, val rrule: String?, val allDay: Boolean, val lengthMs: Long, val values: ContentValues)

    private fun series(eventId: Long): Series {
        val copy = arrayOf(
            Events.TITLE, Events.DESCRIPTION, Events.EVENT_LOCATION, Events.AVAILABILITY,
            Events.ACCESS_LEVEL, Events.CALENDAR_ID, Events.EVENT_TIMEZONE,
        )
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, eventId)
        resolver.query(uri, arrayOf(Events.DTSTART, Events.DTEND, Events.DURATION, Events.ALL_DAY, Events.RRULE) + copy, null, null, null)
            ?.use { c ->
                if (!c.moveToFirst()) error(str(R.string.err_event_not_found))
                val start = c.getLong(0)
                val end = if (c.isNull(1)) 0L else c.getLong(1)
                val allDay = c.getInt(3) == 1
                val length = when {
                    end > start -> end - start
                    !c.isNull(2) -> parseDuration(c.getString(2)) ?: 3_600_000L
                    allDay -> 86_400_000L
                    else -> 3_600_000L
                }
                val values = ContentValues()
                copy.forEachIndexed { i, col ->
                    val idx = i + 5
                    if (c.isNull(idx)) return@forEachIndexed
                    when (c.getType(idx)) {
                        android.database.Cursor.FIELD_TYPE_INTEGER -> values.put(col, c.getLong(idx))
                        else -> values.put(col, c.getString(idx))
                    }
                }
                return Series(start, c.getString(4)?.takeIf { it.isNotBlank() }, allDay, length, values)
            }
        error(str(R.string.err_event_not_found))
    }

    /** Закончить серию перед этим разом; её отдельно изменённые будущие разы убрать. */
    private fun endSeriesBefore(eventId: Long, s: Series, instanceStart: Long) {
        val rule = s.rrule ?: return
        val uri = ContentUris.withAppendedId(Events.CONTENT_URI, eventId)
        val v = ContentValues().apply {
            put(Events.RRULE, ruleWith(rule, untilBefore(instanceStart, s.allDay)))
            // начало, длительность и пояс — чтобы Android пересчитал разы серии
            put(Events.DTSTART, s.start)
            putNull(Events.DTEND)
            put(Events.DURATION, if (s.allDay) "P${maxOf(1L, s.lengthMs / 86_400_000L)}D" else secDuration(s.lengthMs))
            put(Events.ALL_DAY, if (s.allDay) 1 else 0)
            s.values.getAsString(Events.EVENT_TIMEZONE)?.let { put(Events.EVENT_TIMEZONE, it) }
        }
        if (resolver.update(uri, v, null, null) <= 0) error(str(R.string.err_change_series))
        runCatching {
            resolver.delete(
                Events.CONTENT_URI,
                "${Events.ORIGINAL_ID} = ? AND ${Events.ORIGINAL_INSTANCE_TIME} >= ?",
                arrayOf(eventId.toString(), instanceStart.toString()),
            )
        }
    }

    /**
     * Новая часть серии (или одиночное событие, rrule == null) с этого раза: те же название, заметка,
     * календарь, напоминания, тип, человек и письмо. Итоги будущих разов переезжают.
     */
    private suspend fun newSeriesFrom(
        oldId: Long, s: Series, start: Long, allDay: Boolean, lengthMs: Long, rrule: String?, fromInstance: Long,
        onlyThis: Boolean = false,
    ): Long {
        val values = ContentValues(s.values).apply {
            put(Events.DTSTART, start)
            put(Events.ALL_DAY, if (allDay) 1 else 0)
            put(Events.EVENT_TIMEZONE, if (allDay) "UTC" else TimeZone.getDefault().id)
            if (rrule == null) {
                put(Events.DTEND, start + lengthMs)
            } else {
                put(Events.RRULE, rrule)
                put(Events.DURATION, if (allDay) "P${maxOf(1L, lengthMs / 86_400_000L)}D" else secDuration(lengthMs))
            }
        }
        val reminders = reminders(oldId)
        values.put(Events.HAS_ALARM, if (reminders.isEmpty()) 0 else 1)
        val newId = resolver.insert(Events.CONTENT_URI, values)?.let { ContentUris.parseId(it) }
            ?: error(str(R.string.err_new_series_part))
        insertReminders(newId, reminders)
        links.byIds(listOf(oldId)).firstOrNull()?.let { links.upsert(it.copy(eventId = newId)) }
        links.mail(oldId)?.let { links.upsertMail(it.copy(eventId = newId)) }
        links.outcomes(listOf(oldId)).filter { if (onlyThis) it.instanceStart == fromInstance else it.instanceStart >= fromInstance }.forEach { o ->
            links.setOutcome(o.copy(eventId = newId, instanceStart = if (o.instanceStart == fromInstance) start else o.instanceStart))
            links.clearOutcome(oldId, o.instanceStart)
        }
        return newId
    }

    suspend fun delete(eventId: Long) {
        resolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, eventId), null, null)
        links.delete(eventId)
        links.clearOutcomes(eventId)
        links.deleteMail(eventId)
        // Документы выезда: и файлы с диска, и записи
        links.filesFor(eventId).forEach { java.io.File(it.path).delete() }
        links.deleteFilesFor(eventId)
    }

    /**
     * Все календари телефона с пометками: можно ли записывать, синхронизируется ли, локальный ли.
     * По аккаунтам; внутри аккаунта — пригодные первыми, основной впереди.
     */
    fun allCalendars(): List<CalendarInfo> {
        val list = ArrayList<CalendarInfo>()
        resolver.query(
            Calendars.CONTENT_URI,
            arrayOf(
                Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME,
                Calendars.ACCOUNT_TYPE, Calendars.CALENDAR_COLOR, Calendars.IS_PRIMARY,
                Calendars.CALENDAR_ACCESS_LEVEL, Calendars.SYNC_EVENTS,
            ),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val accountType = c.getString(3) ?: ""
                val accountName = c.getString(2) ?: ""
                val local = accountType == CalendarContract.ACCOUNT_TYPE_LOCAL ||
                    accountType.contains("local", ignoreCase = true) ||
                    accountName.contains("local", ignoreCase = true)
                list += CalendarInfo(
                    id = c.getLong(0),
                    name = c.getString(1) ?: accountName.ifEmpty { str(R.string.cal_label) },
                    accountName = accountName,
                    accountType = accountType,
                    color = c.getInt(4),
                    isPrimary = c.getInt(5) == 1,
                    writable = c.getInt(6) >= Calendars.CAL_ACCESS_CONTRIBUTOR,
                    synced = local || c.getInt(7) == 1,
                    local = local,
                )
            }
        }
        return list.sortedWith(
            compareBy<CalendarInfo>({ it.local }, { it.accountName.lowercase() }, { !it.usable }, { !it.isPrimary }, { it.name.lowercase() }),
        )
    }

    private fun withMarker(note: String?, type: EventType, lookupKey: String?, phone: String?, mail: String? = null) =
        listOfNotNull(note?.takeIf { it.isNotBlank() }, Marker.make(type, lookupKey, phone, mail)).joinToString("\n")

    /** Письмо в метке: "R|<Message-ID>" — ответить, "N|<адрес>" — написать. */
    private fun mailMarker(m: MailInfo?): String? = when (m?.kind) {
        null -> null
        MailKind.REPLY -> m.messageId?.let { "R|$it" }
        MailKind.NEW -> m.peerAddr?.let { "N|$it" }
    }

    private fun mailFromMarker(s: String?): MailLink? {
        if (s == null || s.length < 3 || s[1] != '|') return null
        val v = s.substring(2)
        return when (s[0]) {
            'R' -> MailLink(0, MailKind.REPLY.name, messageId = v)
            'N' -> MailLink(0, MailKind.NEW.name, peerAddr = v)
            else -> null
        }
    }

    /**
     * Метка в описании события: [palm:t=CALL;c=<lookupKey>;p=<номер>]
     * Видна в Google Calendar одной строкой, но позволяет восстановить тип, контакт и номер.
     */
    internal object Marker {
        private val re = Regex("""\[palm:t=(\w+)(?:;c=([^;\]]*))?(?:;p=([^;\]]*))?(?:;m=([^;\]]*))?]""")

        data class Parsed(val type: EventType, val lookupKey: String?, val phone: String?, val mail: String? = null)

        fun make(type: EventType, lookupKey: String?, phone: String?, mail: String? = null) =
            "[palm:t=${type.name}" +
                (lookupKey?.let { ";c=" + Uri.encode(it) } ?: "") +
                (phone?.let { ";p=" + Uri.encode(it) } ?: "") +
                (mail?.let { ";m=" + Uri.encode(it) } ?: "") + "]"

        fun parse(desc: String?): Parsed? {
            val m = desc?.let { re.find(it) } ?: return null
            val type = EventType.parse(m.groupValues[1]) ?: return null
            fun g(i: Int) = m.groupValues[i].takeIf { it.isNotEmpty() }?.let { Uri.decode(it) }
            return Parsed(type, g(2), g(3), g(4))
        }

        fun strip(desc: String?) = desc?.replace(re, "")?.trim()

        fun find(desc: String): String? = re.find(desc)?.value
    }

    companion object {
        /** Правило без COUNT/UNTIL (keepUntil — UNTIL оставить), с новым UNTIL, если задан. */
        internal fun ruleWith(rule: String, until: String? = null, keepUntil: Boolean = false): String =
            (rule.split(";").filter {
                it.isNotBlank() && !it.startsWith("COUNT=", true) && (keepUntil || !it.startsWith("UNTIL=", true))
            } + listOfNotNull(until?.let { "UNTIL=$it" })).joinToString(";")

        /** UNTIL для серии, которая должна закончиться перед этим разом. */
        internal fun untilBefore(instanceStart: Long, allDay: Boolean): String =
            if (allDay) {
                Instant.ofEpochMilli(instanceStart).atZone(ZoneOffset.UTC).toLocalDate().minusDays(1)
                    .format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
            } else {
                java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
                    .format(Instant.ofEpochMilli(instanceStart - 1000).atZone(ZoneOffset.UTC))
            }

        /** Открыть событие в системном календаре. */
        fun eventUri(eventId: Long): Uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
    }
}

/** Строка базы → то, что показывают экраны. */
fun MailLink.toInfo() = MailInfo(
    kind = runCatching { MailKind.valueOf(kind) }.getOrDefault(MailKind.REPLY),
    messageId = messageId, folder = folder, subject = subject,
    peerName = peerName, peerAddr = peerAddr, date = date,
    hasDraft = draft != null,
)
