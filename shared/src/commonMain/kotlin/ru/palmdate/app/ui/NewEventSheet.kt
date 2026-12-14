package ru.palmdate.app.ui

import ru.palmdate.app.str
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ru.palmdate.app.model.CalendarInfo
import ru.palmdate.app.model.ContactRef
import ru.palmdate.app.model.EventType
import ru.palmdate.app.model.icon
import ru.palmdate.app.model.color
import ru.palmdate.app.model.NewEvent
import ru.palmdate.app.model.Outcome
import ru.palmdate.app.model.PalmEvent
import ru.palmdate.app.model.allDayLastDate
import ru.palmdate.app.model.PhoneNumber
import ru.palmdate.app.model.reminderOptions
import ru.palmdate.app.model.minutesToTime
import ru.palmdate.app.model.reminderLabel
import ru.palmdate.app.model.ALLDAY_REMINDER_OPTIONS
import ru.palmdate.app.model.allDayReminderLabel
import ru.palmdate.app.model.repeatOptions
import ru.palmdate.app.model.matchRepeat
import ru.palmdate.app.model.repeatLabel
import ru.palmdate.app.ui.theme.Palm
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.daysUntil
import ru.palmdate.app.time.*

typealias PhonesFor = suspend (String) -> Pair<List<PhoneNumber>, String?>

/**
 * Какой номер взять для контакта: если номер один — его; если для контакта уже выбирали — тот же;
 * иначе null — тогда надо спросить. Возвращает список номеров и выбранный номер.
 */
private suspend fun pickPhone(contact: ContactRef, phonesFor: PhonesFor): Pair<List<PhoneNumber>, String?> {
    val (phones, remembered) = phonesFor(contact.lookupKey)
    val chosen = when {
        phones.size == 1 -> phones.first().number
        remembered != null && phones.any { it.number == remembered } -> remembered
        else -> null
    }
    return phones to chosen
}

private enum class Step { TYPE, WHO, PHONE, MAIL_KIND, MAIL_FIND, MAIL_TO, CALENDAR, WHEN }

/**
 * str("new_event"): тип → кто → (номер) → (календарь) → когда.
 * Писать текст не обязательно — заголовок соберётся сам: "Звонок: Сергей".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewEventSheet(
    initialStart: LocalDateTime,
    searchContacts: suspend (String) -> List<ContactRef>,
    phonesFor: PhonesFor,
    loadCalendars: suspend () -> List<CalendarInfo>,
    lastCalendarId: Long?,
    onDismiss: () -> Unit,
    onCreate: (NewEvent) -> Unit,
    presetType: EventType? = null,       // из статистики: тип и человек уже выбраны
    presetContact: ContactRef? = null,
    searchEmails: suspend (String) -> List<ru.palmdate.app.model.EmailContact> = { emptyList() },
    contactByEmail: suspend (String) -> ContactRef? = { null },
) {
    var mail by remember { mutableStateOf<ru.palmdate.app.model.MailInfo?>(null) }
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf(Step.TYPE) }
    var presetPending by remember { mutableStateOf(presetType != null) }
    var type by remember { mutableStateOf<EventType?>(null) }
    var contact by remember { mutableStateOf<ContactRef?>(null) }
    var phones by remember { mutableStateOf<List<PhoneNumber>>(emptyList()) }
    var title by remember { mutableStateOf("") }
    var start by remember { mutableStateOf(initialStart) }
    var end by remember { mutableStateOf(initialStart.plusMinutes(60)) }
    var allDay by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var place by remember { mutableStateOf("") }
    var newFiles by remember { mutableStateOf<List<ru.palmdate.app.model.NewFile>>(emptyList()) }
    var reminders by remember { mutableStateOf<List<Int>>(emptyList()) }
    var rrule by remember { mutableStateOf<String?>(null) }

    var calendars by remember { mutableStateOf<List<CalendarInfo>>(emptyList()) }
    var calendarId by remember { mutableStateOf<Long?>(null) }
    var calLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        calendars = loadCalendars()
        calendarId = when {
            calendars.any { it.id == lastCalendarId && it.writable } -> lastCalendarId // последний использованный
            calendars.count { it.usable } == 1 -> calendars.first { it.usable }.id      // выбирать не из чего
            else -> null                                               // первый раз — спросим
        }
        calLoaded = true
    }

    // После "кто"/"номер": если календарь ещё не выбран — сначала спрашиваем его
    val toCalendarOrWhen = { step = if (calendarId == null) Step.CALENDAR else Step.WHEN }

    // Контакт выбран: для звонка разбираемся с номером
    val onContact: (ContactRef) -> Unit = { c ->
        contact = c
        if (type == EventType.CALL) {
            scope.launch {
                val (list, chosen) = pickPhone(c, phonesFor)
                phones = list
                if (chosen != null || list.isEmpty()) {
                    contact = c.copy(phone = chosen)
                    toCalendarOrWhen()
                } else {
                    step = Step.PHONE
                }
            }
        } else {
            toCalendarOrWhen()
        }
    }

    // Тип выбран: длительность по умолчанию из настроек (0 — весь день)
    val applyTypeDefaults: (EventType) -> Unit = { t ->
        val st = ru.palmdate.app.data.CurrentSettings.current
        val mins = st.duration(t)
        if (mins == 0) {
            val d = start.toLocalDate()
            allDay = true
            start = d.atStartOfDay()
            end = d.plusDays(1).atStartOfDay()
            reminders = st.allDayReminders
        } else {
            allDay = false
            end = start.plusMinutes(mins.toLong())
            reminders = st.remindersFor(t)
        }
    }

    // Тип и человек заданы заранее — сразу к номеру / календарю / времени
    LaunchedEffect(calLoaded) {
        if (!presetPending || !calLoaded) return@LaunchedEffect
        val t = presetType ?: return@LaunchedEffect
        type = t
        applyTypeDefaults(t)
        if (presetContact != null) onContact(presetContact) else step = Step.WHO
    }
    // Ушли с первого шага — заготовка отработала
    LaunchedEffect(step) { if (step != Step.TYPE) presetPending = false }

    PalmSheet(onDismissRequest = onDismiss, fixedHeight = false) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            val done: () -> Unit = {
                val cal = calendarId
                if (cal == null) step = Step.CALENDAR
                else onCreate(NewEvent(
                    type = type!!, contact = contact, title = title, start = start, end = end, allDay = allDay,
                    note = note, calendarId = cal, reminders = reminders, rrule = rrule, mail = mail,
                    place = place.takeIf { type == EventType.TRIP && it.isNotBlank() },
                    files = newFiles,
                ))
            }
            SheetTitle(
                action = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SheetCloseButton(onDismiss)
                        if (step == Step.WHEN && !presetPending) PalmButton(str("done"), filled = true, onClick = done)
                    }
                },
                type = type ?: presetType,
                who = 
                mail?.let { m -> m.kind.verb + ": " + ((if (m.kind == ru.palmdate.app.model.MailKind.REPLY) m.subject else null) ?: m.peer ?: "") }
                    ?: contact?.name ?: presetContact?.name ?: title.takeIf { it.isNotBlank() },
            )
            Spacer(Modifier.height(12.dp))

            if (presetPending) {
                Text("…", style = Palm.body, color = Palm.inkSoft)
            } else when (step) {
                Step.TYPE -> TypeGrid { t ->
                    type = t
                    applyTypeDefaults(t)
                    step = if (t == EventType.MAIL) Step.MAIL_KIND else Step.WHO
                }

                // Письмо: ответить на пришедшее или написать новое
                Step.MAIL_KIND -> MailKindPicker(
                    // Через почтовую программу писем не видно — запоминаем, от кого и что искать
                    onReply = { step = Step.MAIL_FIND },
                    onNew = { step = Step.MAIL_TO },
                )

                Step.MAIL_FIND -> ReplyFinder(searchEmails) { name, addr, key, words ->
                    mail = ru.palmdate.app.model.MailInfo(
                        ru.palmdate.app.model.MailKind.REPLY, subject = words, peerName = name, peerAddr = addr,
                    )
                    scope.launch {
                        contact = key?.let { ContactRef(it, name ?: addr ?: "") } ?: addr?.let { contactByEmail(it) }
                        toCalendarOrWhen()
                    }
                }

                Step.MAIL_TO -> RecipientPicker(searchEmails) { name, addr, key ->
                    mail = ru.palmdate.app.model.MailInfo(ru.palmdate.app.model.MailKind.NEW, peerName = name, peerAddr = addr)
                    scope.launch {
                        contact = key?.let { ContactRef(it, name ?: addr) } ?: contactByEmail(addr)
                        toCalendarOrWhen()
                    }
                }

                Step.WHO -> {
                    val t = type!!
                    if (t.needsContact) {
                        ContactPicker(search = searchContacts, onPick = onContact, onSkip = toCalendarOrWhen)
                    } else {
                        OutlinedTextField(
                            value = title, onValueChange = { title = it.capFirst() }, keyboardOptions = SentenceCaps,
                            label = { Text(str("new_title_optional")) },
                            singleLine = true, modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(12.dp))
                        if (t == EventType.TRIP) {
                            OutlinedTextField(
                                value = place, onValueChange = { place = it.capFirst() }, keyboardOptions = SentenceCaps,
                                label = { Text(str("new_address_optional")) },
                                singleLine = true, modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(12.dp))
                        }
                        Row { Spacer(Modifier.weight(1f)); PalmButton(str("next"), filled = true, onClick = toCalendarOrWhen) }
                    }
                }

                Step.PHONE -> PhonePicker(phones, selected = contact?.phone) { number ->
                    contact = contact?.copy(phone = number)
                    toCalendarOrWhen()
                }

                Step.CALENDAR -> CalendarPicker(calendars, selected = calendarId) {
                    calendarId = it
                    step = Step.WHEN
                }

                // Прокрутка "по необходимости": без клавиатуры всё помещается и окно выглядит как раньше,
                // с клавиатурой поле заметки уезжает над ней
                Step.WHEN -> Column(Modifier.verticalScroll(rememberScrollState())) { WhenPicker(
                    type = type!!,
                    phone = contact?.phone?.takeIf { type == EventType.CALL },
                    onChangePhone = if (type == EventType.CALL && contact != null) {
                        {
                            scope.launch {
                                phones = phonesFor(contact!!.lookupKey).first
                                step = Step.PHONE
                            }
                        }
                    } else null,
                    calendar = calendars.firstOrNull { it.id == calendarId },
                    showAccount = calendars.filter { it.usable }.map { it.accountName }.distinct().size > 1,
                    onChangeCalendar = { step = Step.CALENDAR },
                    start = start, end = end, allDay = allDay,
                    onStart = { ns ->
                        val (s, e) = startMoved(start, end, allDay, ns)
                        start = s; end = e
                    },
                    onEnd = { ne -> end = endMoved(start, end, allDay, ne) },
                    onDuration = { m ->
                        val st = ru.palmdate.app.data.CurrentSettings.current
                        if (m == 0) {
                            if (!allDay) {
                                val d = start.toLocalDate()
                                allDay = true
                                start = d.atStartOfDay()
                                end = d.plusDays(1).atStartOfDay()
                                reminders = st.allDayReminders
                            }
                        } else {
                            var base = start
                            if (allDay) {
                                if (base.hour == 0 && base.minute == 0) base = base.toLocalDate().atTime(9, 0)
                                start = base
                                allDay = false
                                reminders = st.remindersFor(type!!)
                            }
                            end = base.plusMinutes(m.toLong())
                        }
                    },
                    reminders = reminders, onReminders = { reminders = it },
                    rrule = rrule, onRrule = { rrule = it },
                    note = note, onNote = { note = it },
                    files = newFiles, onFiles = { newFiles = it },
                    onDone = done,
                ) }
            }
        }
    }
}

@Composable
private fun SheetTitle(
    type: EventType?, who: String?, label: String? = null, onClick: (() -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.then(if (onClick != null) Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            type?.icon ?: Icons.Outlined.Event, null,
            tint = type?.color ?: Palm.navy, modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            listOfNotNull(label ?: type?.label ?: str("new_event"), who).joinToString(" · "),
            style = Palm.title, color = Palm.ink,
            modifier = Modifier.weight(1f, fill = action != null),
        )
        if (onClick != null) {
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Outlined.Edit, str("edit"), tint = Palm.inkSoft, modifier = Modifier.size(16.dp))
        }
        if (action != null) {
            Spacer(Modifier.width(8.dp))
            action()
        }
    }
    Spacer(Modifier.height(6.dp))
    Box(Modifier.fillMaxWidth().height(2.dp).background(Palm.navy))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TypeGrid(onNone: (() -> Unit)? = null, exclude: Set<EventType> = emptySet(), onPick: (EventType) -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        maxItemsInEachRow = 3,
    ) {
        EventType.pickable.filter { it !in exclude }.forEach { t ->
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, Palm.rule, RoundedCornerShape(10.dp))
                    .clickable { onPick(t) }
                    .padding(vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(t.icon, null, tint = t.color, modifier = Modifier.size(30.dp))
                Spacer(Modifier.height(6.dp))
                Text(t.label, style = Palm.small, color = Palm.ink, textAlign = TextAlign.Center)
            }
        }
    }
    if (onNone != null) {
        Spacer(Modifier.height(10.dp))
        Row { Spacer(Modifier.weight(1f)); PalmButton(str("no_type"), onClick = onNone) }
    }
}

/** «Письмо»: два пути — ответить на пришедшее или написать новое. */
@Composable
private fun MailKindPicker(onReply: () -> Unit, onNew: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        MailKindCard(str("mail_verb_reply"), str("mailkind_reply_sub"), Modifier.weight(1f), onReply)
        MailKindCard(str("mail_verb_new"), str("mailkind_new_sub"), Modifier.weight(1f), onNew)
    }
}

@Composable
private fun MailKindCard(title: String, sub: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, Palm.rule, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 16.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(EventType.MAIL.icon, null, tint = EventType.MAIL.color, modifier = Modifier.size(30.dp))
        Spacer(Modifier.height(6.dp))
        Text(title, style = Palm.button, color = Palm.ink)
        Text(sub, style = Palm.small, color = Palm.inkSoft, textAlign = TextAlign.Center)
    }
}

/**
 * «Ответить» через почтовую программу: от кого письмо (человек из контактов или адрес — можно пропустить)
 * и слова для поиска. По ним письмо потом ищется в почте.
 */
@Composable
private fun ReplyFinder(
    search: suspend (String) -> List<ru.palmdate.app.model.EmailContact>,
    onDone: (name: String?, addr: String?, lookupKey: String?, words: String?) -> Unit,
) {
    var who by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf<ru.palmdate.app.model.EmailContact?>(null) }
    var words by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<ru.palmdate.app.model.EmailContact>>(emptyList()) }
    LaunchedEffect(who) { delay(150); results = if (who.isBlank()) emptyList() else search(who) }
    val typed = who.trim()
    val typedAddr = typed.takeIf { Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$").matches(it) }

    val c = chosen
    if (c != null) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Column(Modifier.weight(1f)) {
                Text(str("mail_from_label", c.name), style = Palm.body, color = Palm.ink)
                Text(c.email, style = Palm.small, color = Palm.inkSoft)
            }
            TextButton(onClick = { chosen = null }) { Text(str("other_lc")) }
        }
    } else {
        OutlinedTextField(
            value = who, onValueChange = { who = it },
            label = { Text(str("mail_reply_from_hint")) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        if (results.isNotEmpty()) EmailList(results, Modifier.heightIn(max = 200.dp)) { chosen = it; who = "" }
    }
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = words, onValueChange = { words = it },
        label = { Text(str("mail_reply_search_hint")) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
    Text(
        str("mail_reply_search_note"),
        style = Palm.small, color = Palm.inkSoft, modifier = Modifier.padding(top = 4.dp),
    )
    Spacer(Modifier.height(10.dp))
    val ready = c != null || typedAddr != null || words.isNotBlank()
    Row {
        Spacer(Modifier.weight(1f))
        PalmButton(str("next"), filled = ready) {
            if (!ready) return@PalmButton
            onDone(c?.name ?: typed.takeIf { typedAddr == null && it.isNotEmpty() }, c?.email ?: typedAddr, c?.lookupKey,
                words.trim().takeIf { it.isNotEmpty() })
        }
    }
}

/** Кому написать: человек с почтой из контактов или просто адрес. */
@Composable
private fun RecipientPicker(
    search: suspend (String) -> List<ru.palmdate.app.model.EmailContact>,
    onPick: (name: String?, addr: String, lookupKey: String?) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<ru.palmdate.app.model.EmailContact>>(emptyList()) }
    LaunchedEffect(query) { delay(150); results = search(query) }
    val typed = query.trim()
    val isAddress = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$").matches(typed)
    OutlinedTextField(
        value = query, onValueChange = { query = it },
        label = { Text(str("mail_to_hint")) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
    if (isAddress) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(typed, style = Palm.body, color = Palm.ink, modifier = Modifier.weight(1f), maxLines = 1)
            PalmButton(str("next"), filled = true) { onPick(null, typed, null) }
        }
    }
    Spacer(Modifier.height(6.dp))
    EmailList(results, Modifier.heightIn(max = 340.dp)) { p -> onPick(p.name, p.email, p.lookupKey) }
}

@Composable
private fun ContactPicker(
    search: suspend (String) -> List<ContactRef>,
    onPick: (ContactRef) -> Unit,
    onSkip: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<ContactRef>>(emptyList()) }
    LaunchedEffect(query) {
        delay(150)
        results = search(query)
    }
    OutlinedTextField(
        value = query, onValueChange = { query = it },
        label = { Text(str("who")) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp)) {
        items(results, key = { it.lookupKey }) { c ->
            Row(
                Modifier.fillMaxWidth().height(46.dp).clickable { onPick(c) }.dottedRule(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(Palm.navyLight),
                    contentAlignment = Alignment.Center,
                ) { Text(c.name.take(1).uppercase(), style = Palm.button, color = Palm.navy) }
                Spacer(Modifier.width(10.dp))
                Text(c.name, style = Palm.body, color = Palm.ink)
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    Row { Spacer(Modifier.weight(1f)); PalmButton(str("no_contact"), onClick = onSkip) }
}

/** Выбор номера из всех номеров контакта. Выбор запоминается для этого контакта. */
@Composable
private fun PhonePicker(phones: List<PhoneNumber>, selected: String?, onPick: (String) -> Unit) {
    Text(str("which_number"), style = Palm.body, color = Palm.ink)
    Spacer(Modifier.height(8.dp))
    if (phones.isEmpty()) {
        Text(str("no_numbers"), style = Palm.small, color = Palm.inkSoft)
        return
    }
    phones.forEach { p ->
        Row(
            Modifier.fillMaxWidth().height(50.dp).clickable { onPick(p.number) }.dottedRule(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(p.number, style = Palm.body, color = Palm.ink)
                Text(p.label, style = Palm.small, color = Palm.inkSoft)
            }
            if (p.number == selected) Text("✓", style = Palm.title, color = Palm.navy)
        }
    }
}

/** Как показывать название календаря: основной календарь аккаунта называется его адресом. */
fun CalendarInfo.displayName(): String = when {
    name == accountName && isPrimary -> str("my_calendar")
    name == accountName && local -> str("main_calendar")
    else -> name
}

/**
 * Выбор календаря. Если аккаунтов несколько — календари сгруппированы по аккаунтам.
 * Показываются все календари телефона; непригодные — серым внизу группы с пометкой почему.
 * В календари "только чтение" записать нельзя — они не нажимаются.
 */
@Composable
private fun CalendarPicker(calendars: List<CalendarInfo>, selected: Long?, onPick: (Long) -> Unit) {
    Text(str("where_to_save"), style = Palm.body, color = Palm.ink)
    Spacer(Modifier.height(8.dp))
    if (calendars.none { it.writable }) {
        Text(
            str("no_writable_calendars"),
            style = Palm.small, color = Palm.inkSoft,
        )
        return
    }
    val byAccount = calendars.groupBy { it.accountName }
    val multi = byAccount.size > 1
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
        byAccount.forEach { (account, cals) ->
            if (multi) {
                item(key = "acc:$account") {
                    Text(
                        account, style = Palm.button, color = Palm.navy,
                        modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
                    )
                }
            }
            items(cals, key = { it.id }) { c ->
                val problem = c.problem
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 46.dp)
                        .then(if (c.writable) Modifier.clickable { onPick(c.id) } else Modifier)
                        .dottedRule()
                        .padding(start = if (multi) 8.dp else 0.dp, top = 4.dp, bottom = 4.dp)
                        .alpha(if (problem == null) 1f else 0.5f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(12.dp).clip(CircleShape).background(Color(c.color)))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.displayName(), style = Palm.body, color = Palm.ink)
                        if (problem != null) Text(problem, style = Palm.small, color = Palm.inkSoft)
                    }
                    if (c.id == selected) Text("✓", style = Palm.title, color = Palm.navy)
                }
            }
        }
        if (calendars.any { it.writable && !it.synced }) {
            item(key = "hint") {
                Text(
                    str("calendar_sync_off_hint"),
                    style = Palm.small, color = Palm.inkSoft, modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
    }
}

/** Окно правки текста: название или заметка. */
@Composable
private fun TextEditDialog(title: String, initial: String, singleLine: Boolean, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palm.paper,
        title = { Text(title, style = Palm.title, color = Palm.ink) },
        text = {
            OutlinedTextField(
                value = text, onValueChange = { text = it.capFirst() }, keyboardOptions = SentenceCaps,
                singleLine = singleLine, maxLines = if (singleLine) 1 else 6,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(onClick = { onSave(text.trim()) }) { Text(str("save")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(str("cancel")) } },
    )
}

private fun allDayDaysBetween(start: LocalDate, endExclusive: LocalDate): Int {
    val n = start.daysUntil(endExclusive)
    return if (n < 1) 1 else n.toInt()
}

/** Начало сдвинули — конец едет следом, длительность сохраняется. */
private fun startMoved(
    start: LocalDateTime, end: LocalDateTime, allDay: Boolean, newStart: LocalDateTime,
): Pair<LocalDateTime, LocalDateTime> {
    if (allDay) {
        val days = allDayDaysBetween(start.toLocalDate(), end.toLocalDate())
        val first = newStart.toLocalDate()
        return first.atStartOfDay() to first.plusDays(days.toLong()).atStartOfDay()
    }
    val duration = minutesBetween(start, end).coerceAtLeast(5)
    return newStart to newStart.plusMinutes(duration)
}

/** Конец выбрали — для «весь день» end — начало дня после последнего, минимум один день. */
private fun endMoved(
    start: LocalDateTime, end: LocalDateTime, allDay: Boolean, newEnd: LocalDateTime,
): LocalDateTime {
    if (allDay) {
        val last = allDayLastDate(start, newEnd)
        return last.plusDays(1).atStartOfDay()
    }
    return if (newEnd.isAfter(start)) newEnd else start.plusMinutes(5)
}

/** Полей времени недостаточно: начало и конец — дата + время, у «весь день» — даты (конец включительно). */
@Composable
private fun TimeRangeFields(
    start: LocalDateTime,
    end: LocalDateTime,
    allDay: Boolean,
    onStart: (LocalDateTime) -> Unit,
    onEnd: (LocalDateTime) -> Unit,
) {
    var pickStartDate by remember { mutableStateOf(false) }
    var pickStartTime by remember { mutableStateOf(false) }
    var pickEndDate by remember { mutableStateOf(false) }
    var pickEndTime by remember { mutableStateOf(false) }
    val step = timeStep()
    val firstDate = start.toLocalDate()
    val lastDate = allDayLastDate(start, end)
    val endDate = if (allDay) lastDate else end.toLocalDate()
    val label = Modifier.width(72.dp)

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(str("time_start"), style = Palm.small, color = Palm.inkSoft, modifier = label)
        StepIcon(Icons.AutoMirrored.Filled.KeyboardArrowLeft) { onStart(start.minusDays(1)) }
        Text(
            start.toLocalDate().pretty(), style = Palm.title, color = Palm.ink,
            modifier = Modifier.weight(1f).tappable { pickStartDate = true }, textAlign = TextAlign.Center,
        )
        StepIcon(Icons.AutoMirrored.Filled.KeyboardArrowRight) { onStart(start.plusDays(1)) }
    }
    if (!allDay) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(label)
            StepIcon(Icons.Filled.Remove) { onStart(start.minusMinutes(step)) }
            Text(
                start.format(HM), style = Palm.title, color = Palm.navy,
                modifier = Modifier.weight(1f).tappable { pickStartTime = true }, textAlign = TextAlign.Center,
            )
            StepIcon(Icons.Filled.Add) { onStart(start.plusMinutes(step)) }
        }
        Spacer(Modifier.height(4.dp))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(str("time_end"), style = Palm.small, color = Palm.inkSoft, modifier = label)
        StepIcon(Icons.AutoMirrored.Filled.KeyboardArrowLeft) {
            if (allDay) {
                val prev = lastDate.minusDays(1)
                val newLast = if (prev < firstDate) firstDate else prev
                onEnd(newLast.plusDays(1).atStartOfDay())
            } else {
                val c = end.minusDays(1)
                onEnd(if (c.isAfter(start)) c else start.plusMinutes(5))
            }
        }
        Text(
            endDate.pretty(), style = Palm.title, color = Palm.ink,
            modifier = Modifier.weight(1f).tappable { pickEndDate = true }, textAlign = TextAlign.Center,
        )
        StepIcon(Icons.AutoMirrored.Filled.KeyboardArrowRight) {
            if (allDay) onEnd(lastDate.plusDays(2).atStartOfDay())
            else onEnd(end.plusDays(1))
        }
    }
    if (!allDay) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(label)
            StepIcon(Icons.Filled.Remove) {
                val c = end.minusMinutes(step)
                onEnd(if (c.isAfter(start)) c else start.plusMinutes(5))
            }
            Text(
                end.format(HM), style = Palm.title, color = Palm.navy,
                modifier = Modifier.weight(1f).tappable { pickEndTime = true }, textAlign = TextAlign.Center,
            )
            StepIcon(Icons.Filled.Add) { onEnd(end.plusMinutes(step)) }
        }
    }

    if (pickStartDate) DatePickDialog(firstDate, { pickStartDate = false }) { d ->
        onStart(d.atTime(start.toLocalTime()))
    }
    if (pickStartTime) TimePickDialog(start.toLocalTime(), { pickStartTime = false }) { t ->
        onStart(start.toLocalDate().atTime(t))
    }
    if (pickEndDate) DatePickDialog(endDate, { pickEndDate = false }) { d ->
        if (allDay) onEnd(d.plusDays(1).atStartOfDay())
        else onEnd(d.atTime(end.toLocalTime()))
    }
    if (pickEndTime) TimePickDialog(end.toLocalTime(), { pickEndTime = false }) { t ->
        var c = end.toLocalDate().atTime(t)
        if (!c.isAfter(start)) c = c.plusDays(1)
        onEnd(c)
    }
}

/** Окно правки времени: начало и конец датами/временем, длительность, весь день. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimeEditDialog(
    event: PalmEvent,
    onDismiss: () -> Unit,
    onSave: (LocalDateTime, LocalDateTime, Boolean) -> Unit,
) {
    var allDay by remember { mutableStateOf(event.allDay) }
    var start by remember {
        mutableStateOf(if (event.allDay) event.start.toLocalDate().atStartOfDay() else event.start)
    }
    var end by remember {
        mutableStateOf(
            if (event.allDay) allDayLastDate(event.start, event.end).plusDays(1).atStartOfDay()
            else event.start.plusMinutes(minutesBetween(event.start, event.end).coerceAtLeast(5)),
        )
    }
    val currentMinutes = if (allDay) 0 else minutesBetween(start, end).toInt().coerceAtLeast(5)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palm.paper,
        title = { Text(str("when_label"), style = Palm.title, color = Palm.ink) },
        text = {
            Column {
                TimeRangeFields(
                    start = start, end = end, allDay = allDay,
                    onStart = { ns -> val (s, e) = startMoved(start, end, allDay, ns); start = s; end = e },
                    onEnd = { ne -> end = endMoved(start, end, allDay, ne) },
                )
                Spacer(Modifier.height(10.dp))
                Text(str("settings_duration"), style = Palm.small, color = Palm.inkSoft)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    (durationShortOptions() + (0 to str("dur_all_day"))).forEach { (m, label) ->
                        Chip(label, selected = currentMinutes == m) {
                            if (m == 0) {
                                if (!allDay) {
                                    val d = start.toLocalDate()
                                    allDay = true
                                    start = d.atStartOfDay()
                                    end = d.plusDays(1).atStartOfDay()
                                }
                            } else {
                                var base = start
                                if (allDay) {
                                    if (base.hour == 0 && base.minute == 0) base = base.toLocalDate().atTime(9, 0)
                                    start = base
                                    allDay = false
                                }
                                end = base.plusMinutes(m.toLong())
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(start, end, allDay) }) { Text(str("save")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(str("cancel")) } },
    )
}

/** Строка адреса: тап по адресу — карты; стрелка справа — выбор из адресов контакта. */
@Composable
private fun AddressRow(address: String, onOpen: () -> Unit, onChoose: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(str("address_label"), style = Palm.small, color = Palm.inkSoft, modifier = Modifier.width(80.dp))
        Text(
            address, style = Palm.body, color = Palm.navy,
            modifier = Modifier.weight(1f).clip(RoundedCornerShape(6.dp)).clickable(onClick = onOpen).padding(vertical = 6.dp),
        )
        if (onChoose != null) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onChoose),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, str("other_address"), tint = Palm.inkSoft) }
        }
    }
}

/** Выбор адреса из всех адресов контакта. Запоминается для контакта. */
@Composable
private fun AddressPicker(
    addresses: List<PhoneNumber>, selected: String?,
    ownAddress: String? = null, ownActive: Boolean = false,
    onPickOwn: (() -> Unit)? = null, onEditOwn: (() -> Unit)? = null,
    onPick: (String) -> Unit,
) {
    Text(str("which_address"), style = Palm.body, color = Palm.ink)
    Spacer(Modifier.height(8.dp))
    // Свой адрес события (если вводили) — первым; галочка, если он сейчас действует
    ownAddress?.let { own ->
        Row(
            Modifier.fillMaxWidth().heightIn(min = 50.dp).clickable { onPickOwn?.invoke() }.dottedRule()
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(own, style = Palm.body, color = Palm.ink)
                Text(str("address_own"), style = Palm.small, color = Palm.inkSoft)
            }
            if (ownActive) Text("✓", style = Palm.title, color = Palm.navy)
        }
    }
    addresses.forEach { a ->
        Row(
            Modifier.fillMaxWidth().heightIn(min = 50.dp).clickable { onPick(a.number) }.dottedRule()
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(a.number, style = Palm.body, color = Palm.ink)
                Text(a.label, style = Palm.small, color = Palm.inkSoft)
            }
            if (a.number == selected) Text("✓", style = Palm.title, color = Palm.navy)
        }
    }
    onEditOwn?.let { edit ->
        Spacer(Modifier.height(8.dp))
        PalmButton(str(if (ownAddress == null) "address_add_own" else "address_change_own"), onClick = edit)
    }
}

/** Повтор: не повторяется, каждый день, по будням, каждую неделю/месяц/год. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RepeatChips(
    rrule: String?, anchor: LocalDate, allDay: Boolean,
    title: String = str("repeat_title"), onChange: (String?) -> Unit,
) {
    val current = matchRepeat(rrule)
    var custom by remember { mutableStateOf(false) }
    Text(title, style = Palm.small, color = Palm.inkSoft)
    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        repeatOptions().forEach { (rule, label) ->
            Chip(label, selected = current == rule) { if (current != rule) onChange(rule) }
        }
        // Своё правило (из Google или заданное здесь) — словами; тап открывает окно настройки
        if (current == "") Chip(repeatLabel(rrule), selected = true) { custom = true }
        else Chip(str("rep_custom_btn")) { custom = true }
    }
    if (custom) {
        LocalPlatform.current.RepeatDialog(rrule, anchor, allDay, onDismiss = { custom = false }) { rule ->
            custom = false; if (rule != rrule) onChange(rule)
        }
    }
}

/** Напоминания: можно выбрать несколько, str("settings_without") — снять все. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReminderChips(selected: List<Int>, allDay: Boolean = false, onChange: (List<Int>) -> Unit) {
    Text(str("reminder_title"), style = Palm.small, color = Palm.inkSoft)
    Spacer(Modifier.height(6.dp))
    // У событий на весь день — "в этот день в 9:00", "накануне в 18:00"; у остальных — "за N минут"
    val options: List<Pair<Int, String>> = if (allDay) {
        val st = ru.palmdate.app.data.CurrentSettings.current
        (ALLDAY_REMINDER_OPTIONS + st.allDayReminders + selected).distinct().sortedBy { -it }
            .map { m ->
                m to when {
                    m <= 0 -> str("rem_allday_same_short", minutesToTime(-m))
                    m <= 1440 -> str("rem_allday_before_short", minutesToTime(1440 - m))
                    else -> allDayReminderLabel(m)
                }
            }
    } else {
        (reminderOptions() + selected.filter { m -> reminderOptions().none { it.first == m } }.map { it to reminderLabel(it) })
            .sortedBy { it.first }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip(str("settings_without"), selected = selected.isEmpty()) { onChange(emptyList()) }
        options.forEach { (m, label) ->
            val on = m in selected
            Chip(label, selected = on) {
                onChange(if (on) selected - m else (selected + m).sorted().take(5))
            }
        }
    }
}

@Composable
fun SettingRow(label: String, value: String, sub: String? = null, dot: Color? = null, onClick: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = Palm.small, color = Palm.inkSoft, modifier = Modifier.width(80.dp))
        if (dot != null) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(value, style = Palm.body, color = if (onClick != null && value.endsWith("…")) Palm.navy else Palm.ink, maxLines = 1)
            if (sub != null) Text(sub, style = Palm.small, color = Palm.inkSoft, maxLines = 1)
        }
        if (onClick != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Palm.inkSoft)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WhenPicker(
    type: EventType,
    phone: String?,
    onChangePhone: (() -> Unit)?,
    calendar: CalendarInfo?,
    showAccount: Boolean,
    onChangeCalendar: () -> Unit,
    start: LocalDateTime, end: LocalDateTime, allDay: Boolean,
    onStart: (LocalDateTime) -> Unit,
    onEnd: (LocalDateTime) -> Unit,
    onDuration: (Int) -> Unit,
    reminders: List<Int>, onReminders: (List<Int>) -> Unit,
    rrule: String?, onRrule: (String?) -> Unit,
    note: String, onNote: (String) -> Unit,
    files: List<ru.palmdate.app.model.NewFile>, onFiles: (List<ru.palmdate.app.model.NewFile>) -> Unit,
    onDone: () -> Unit,
) {
    val platform = LocalPlatform.current
    TimeRangeFields(start, end, allDay, onStart, onEnd)
    Spacer(Modifier.height(10.dp))

    // Быстрый выбор
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val now = LocalDateTime.now().withSecond(0).withNano(0)
        Chip(str("chip_in_hour")) { onStart(now.plusHours(1).withMinute((now.minute / 15) * 15)) }
        Chip(str("chip_tomorrow_10")) { onStart(now.toLocalDate().plusDays(1).atTime(10, 0)) }
        Chip(str("chip_monday_10")) {
            var d = now.toLocalDate().plusDays(1)
            while (d.dayOfWeek.value != 1) d = d.plusDays(1)
            onStart(d.atTime(10, 0))
        }
    }
    Spacer(Modifier.height(12.dp))

    // Длительность
    val durationMinutes = if (allDay) 0 else minutesBetween(start, end).toInt().coerceAtLeast(5)
    Text(str("settings_duration"), style = Palm.small, color = Palm.inkSoft)
    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        (durationShortOptions() + (0 to str("dur_all_day"))).forEach { (m, label) ->
            Chip(label, selected = durationMinutes == m) { onDuration(m) }
        }
    }
    Spacer(Modifier.height(12.dp))

    RepeatChips(rrule, start.toLocalDate(), allDay, onChange = onRrule)
    Spacer(Modifier.height(12.dp))

    ReminderChips(reminders, allDay = allDay, onChange = onReminders)
    Spacer(Modifier.height(12.dp))

    OutlinedTextField(
        value = note, onValueChange = { onNote(it.capFirst()) }, keyboardOptions = SentenceCaps,
        label = { Text(if (type == EventType.CALL) str("new_about_optional") else str("new_note_optional")) },
        modifier = Modifier.fillMaxWidth().keepAboveKeyboard(), maxLines = 3,
    )
    Spacer(Modifier.height(6.dp))

    // Документы можно прикрепить сразу, до создания события
    TripFilesSection(
        files = files.mapIndexed { i, f -> TripDoc(id = i.toLong(), eventId = 0, label = f.label, name = platform.fileName(f.uri), path = f.uri) },
        withLabels = type == EventType.TRIP,
        onAdd = { label, uris -> onFiles(files + uris.map { ru.palmdate.app.model.NewFile(it, label) }) },
        onOpen = {},
        onDelete = { d -> onFiles(files.filterIndexed { i, _ -> i.toLong() != d.id }) },
    )
    Spacer(Modifier.height(6.dp))

    if (onChangePhone != null) {
        SettingRow(str("number_label"), phone ?: str("choose_ellipsis"), onClick = onChangePhone)
    }
    SettingRow(
        str("cal_label"),
        calendar?.displayName() ?: str("choose_ellipsis"),
        sub = listOfNotNull(
            calendar?.accountName?.takeIf { showAccount && it != calendar.displayName() },
            calendar?.problem,
        ).joinToString(" · ").ifEmpty { null },
        dot = calendar?.let { Color(it.color) },
        onClick = onChangeCalendar,
    )

    Spacer(Modifier.height(10.dp))
    // «Готово» — вверху окна, в строке заголовка
}

@Composable
fun StepIcon(icon: ImageVector, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).border(1.dp, Palm.navy, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = Palm.navy) }
}

@Composable
fun Chip(text: String, selected: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier
            .clip(shape)
            .background(if (selected) Palm.fill else Color.Transparent)
            .border(1.dp, if (selected) Palm.navy else Palm.rule, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) { Text(text, style = Palm.button, color = if (selected) Palm.onFill else Palm.ink) }
}

/* ---------- Подробности события ---------- */

private enum class DetailMode { VIEW, TYPE, CONTACT, PHONE, CALENDAR, ADDRESS, PLACE_CONTACT, PLACE_ADDR }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EventDetailsSheet(
    event: PalmEvent,
    searchContacts: suspend (String) -> List<ContactRef>,
    phonesFor: PhonesFor,
    loadReminders: suspend (Long) -> List<Int>,
    loadCalendars: suspend () -> List<CalendarInfo>,
    onMove: (Long) -> Unit,
    onSetReminders: (List<Int>) -> Unit,
    onSetLink: (EventType?, ContactRef?) -> Unit,
    onDismiss: () -> Unit,
    onAction: () -> Unit,
    onOpen: () -> Unit,
    onDelete: (ru.palmdate.app.model.DeleteScope) -> Unit,
    onHistory: (() -> Unit)? = null,
    onOutcome: (Outcome?, String?) -> Unit = { _, _ -> },
    onFollowUp: (LocalDateTime) -> Unit = {},
    onRepeat: (String?) -> Unit = {},
    addressesFor: suspend (String) -> List<PhoneNumber> = { emptyList() },
    onPickAddress: (String) -> Unit = {},
    onEditTitle: (String) -> Unit = {},
    onEditTime: (LocalDateTime, LocalDateTime, Boolean, ru.palmdate.app.model.DeleteScope) -> Unit = { _, _, _, _ -> },
    onEditNote: (String?) -> Unit = {},
    loadPlace: suspend (Long) -> String? = { null },
    onSetPlace: (String?) -> Unit = {},
    loadFiles: suspend (Long) -> List<TripDoc> = { emptyList() },
    onAddFile: suspend (Long, String, String) -> Unit = { _, _, _ -> },
    onDeleteFile: suspend (TripDoc) -> Unit = {},
    asPane: Boolean = false, // на широком экране — колонка справа, а не панель снизу
) {
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(DetailMode.VIEW) }
    var pendingType by remember { mutableStateOf<EventType?>(null) }
    var pendingContact by remember { mutableStateOf<ContactRef?>(null) }
    var phones by remember { mutableStateOf<List<PhoneNumber>>(emptyList()) }
    var addresses by remember { mutableStateOf<List<PhoneNumber>>(emptyList()) }
    val platform = LocalPlatform.current
    var reminders by remember { mutableStateOf<List<Int>?>(null) }
    var calendars by remember { mutableStateOf<List<CalendarInfo>>(emptyList()) }
    var moveTo by remember { mutableStateOf<CalendarInfo?>(null) }
    // Выезд: адрес и документы
    var place by remember(event.eventId) { mutableStateOf<String?>(null) }
    var files by remember(event.eventId) { mutableStateOf<List<TripDoc>>(emptyList()) }
    var fileError by remember(event.eventId) { mutableStateOf<String?>(null) }
    var editPlace by remember { mutableStateOf(false) }
    // Свой адрес встречи хранится отдельно от «Места»: не теряется, когда выбран адрес контакта
    val ownStore = platform.ownAddresses
    var ownSaved by remember(event.eventId) { mutableStateOf<String?>(null) }
    LaunchedEffect(event.eventId) {
        reminders = loadReminders(event.eventId)
        calendars = loadCalendars()
        if (!event.fromContacts && event.type != EventType.CALL && event.type != EventType.MAIL) place = loadPlace(event.eventId)
        if (event.type == EventType.MEETING) {
            // Адрес, введённый раньше (до отдельного хранения), считаем своим
            if (ownStore.get(event.eventId) == null && place != null) ownStore.set(event.eventId, place)
            ownSaved = ownStore.get(event.eventId)
        }
        if (!event.fromContacts) files = loadFiles(event.eventId)
    }
    // Перенести можно, только если календарь события доступен для записи и есть куда переносить
    // Править название, время и заметку можно, если календарь события доступен для записи
    val editable = !event.fromContacts && calendars.any { it.id == event.calendarId && it.writable }
    var askDelete by remember { mutableStateOf(false) }
    if (askDelete) {
        DeleteDialog(event, onDismiss = { askDelete = false }) { scope -> askDelete = false; onDelete(scope) }
    }
    var editTitle by remember { mutableStateOf(false) }
    var editTime by remember { mutableStateOf(false) }
    var editNote by remember { mutableStateOf(false) }
    if (editTitle) {
        TextEditDialog(str("title_label"), event.shortTitle, singleLine = true, onDismiss = { editTitle = false }) {
            onEditTitle(it); editTitle = false
        }
    }
    if (editNote) {
        TextEditDialog(str("note_label"), event.note ?: "", singleLine = false, onDismiss = { editNote = false }) {
            onEditNote(it); editNote = false
        }
    }
    if (editPlace) {
        val meeting = event.type == EventType.MEETING
        TextEditDialog(str("address_label"), (if (meeting) ownSaved else place) ?: "", singleLine = true, onDismiss = { editPlace = false }) { v ->
            val new = v.takeIf { it.isNotBlank() }
            if (meeting) { ownStore.set(event.eventId, new); ownSaved = new }
            onSetPlace(new); place = new; editPlace = false
        }
    }
    // Новое время ждёт выбора, что менять (у повторяющегося): этот раз, этот и следующие, вся серия
    var pendingTime by remember { mutableStateOf<Triple<LocalDateTime, LocalDateTime, Boolean>?>(null) }
    if (editTime) {
        TimeEditDialog(event, onDismiss = { editTime = false }) { start, end, allDay ->
            editTime = false
            if (event.recurring) pendingTime = Triple(start, end, allDay)
            else onEditTime(start, end, allDay, ru.palmdate.app.model.DeleteScope.ALL)
        }
    }
    pendingTime?.let { (start, end, allDay) ->
        RecurringScopeDialog(
            event, title = str("change_recurring"), confirm = str("change_apply"), confirmColor = Palm.ink, showSeriesNote = false,
            onDismiss = { pendingTime = null },
        ) { scope -> pendingTime = null; onEditTime(start, end, allDay, scope) }
    }
    val canMove = !event.fromContacts && calendars.count { it.writable } > 1 &&
        calendars.any { it.id == event.calendarId && it.writable }

    moveTo?.let { target ->
        AlertDialog(
            onDismissRequest = { moveTo = null },
            title = { Text(str("move_to_title", target.name)) },
            text = {
                Text(
                    if (event.recurring) str("move_series_note")
                    else str("move_single_note"),
                )
            },
            confirmButton = { TextButton(onClick = { onMove(target.id); moveTo = null }) { Text(str("move")) } },
            dismissButton = { TextButton(onClick = { moveTo = null }) { Text(str("cancel")) } },
        )
    }

    /** Контакт выбран (при назначении типа): для звонка — разобраться с номером. */
    fun applyContact(type: EventType, c: ContactRef?) {
        if (c == null || type != EventType.CALL) {
            onSetLink(type, c); mode = DetailMode.VIEW; return
        }
        scope.launch {
            val (list, chosen) = pickPhone(c, phonesFor)
            phones = list
            if (chosen != null || list.isEmpty()) {
                onSetLink(type, c.copy(phone = chosen)); mode = DetailMode.VIEW
            } else {
                pendingType = type; pendingContact = c; mode = DetailMode.PHONE
            }
        }
    }

    val body: @Composable () -> Unit = {
        // Всегда на всю высоту экрана: когда в итоге появляются поля и кнопки, окно не прыгает
        Column(Modifier.fillMaxWidth().fillMaxHeight().padding(horizontal = 16.dp).padding(bottom = 20.dp)) {
            // Тип · название (у событий с контактом — имя). Тап: правка названия или выбор контакта
            val isMail = event.type == EventType.MAIL
            SheetTitle(
                event.type,
                if (isMail) event.shortTitle.takeIf { it.isNotBlank() }
                else event.contact?.name ?: event.shortTitle.takeIf { it.isNotBlank() },
                if (isMail) event.mail?.kind?.verb ?: str("type_mail") else event.typeLabel ?: str("type_other"),
                action = { PalmButton(str("close"), filled = true, onClick = onDismiss) },
                onClick = if (!editable) null else ({
                    if (!isMail && event.contact != null && event.type != null) {
                        pendingType = event.type; mode = DetailMode.CONTACT
                    } else editTitle = true
                }),
            )
            Spacer(Modifier.height(12.dp))

            when (mode) {
                // Письмом существующее событие не сделать — письмо выбирается при создании
                DetailMode.TYPE -> TypeGrid(
                    onNone = { onSetLink(null, null); mode = DetailMode.VIEW },
                    exclude = setOf(EventType.MAIL),
                ) { t ->
                    pendingType = t
                    if (t.needsContact) mode = DetailMode.CONTACT else applyContact(t, null)
                }

                DetailMode.CONTACT -> ContactPicker(
                    search = searchContacts,
                    onPick = { applyContact(pendingType!!, it) },
                    onSkip = { applyContact(pendingType!!, null) },
                )

                DetailMode.PHONE -> PhonePicker(phones, selected = (pendingContact ?: event.contact)?.phone) { number ->
                    val c = (pendingContact ?: event.contact)!!.copy(phone = number)
                    onSetLink(pendingType ?: event.type, c)
                    pendingContact = null; pendingType = null
                    mode = DetailMode.VIEW
                }

                DetailMode.ADDRESS -> AddressPicker(
                    addresses,
                    selected = if (event.type == EventType.MEETING && place != null) null else event.contact?.address,
                    ownAddress = ownSaved.takeIf { event.type == EventType.MEETING },
                    ownActive = place != null,
                    onPickOwn = { ownSaved?.let { o -> onSetPlace(o); place = o }; mode = DetailMode.VIEW },
                    onEditOwn = if (event.type == EventType.MEETING && editable) ({ mode = DetailMode.VIEW; editPlace = true }) else null,
                ) { addr ->
                    // Адрес контакта: запоминаем для контакта; свой адрес встречи остаётся сохранённым, но не действует
                    onPickAddress(addr)
                    if (event.type == EventType.MEETING && place != null) { onSetPlace(null); place = null }
                    mode = DetailMode.VIEW
                }

                // Выезд: человек → его адрес → в «Место»
                DetailMode.PLACE_CONTACT -> ContactPicker(
                    search = searchContacts,
                    onPick = { c ->
                        scope.launch {
                            addresses = addressesFor(c.lookupKey)
                            mode = if (addresses.isEmpty()) DetailMode.VIEW else DetailMode.PLACE_ADDR
                        }
                    },
                    onSkip = { mode = DetailMode.VIEW },
                )

                DetailMode.PLACE_ADDR -> AddressPicker(addresses, selected = place) { addr ->
                    onSetPlace(addr); place = addr
                    mode = DetailMode.VIEW
                }

                DetailMode.CALENDAR -> CalendarPicker(calendars, selected = event.calendarId) { id ->
                    mode = DetailMode.VIEW
                    if (id != event.calendarId) moveTo = calendars.firstOrNull { it.id == id }
                }

                DetailMode.VIEW -> Column(Modifier.verticalScroll(rememberScrollState())) {
                    val whenText = eventWhenText(event.start, event.end, event.allDay)
                    if (editable) SettingRow(str("when_label"), whenText, onClick = { editTime = true })
                    else DetailLine(str("when_label"), whenText)
                    if (event.calendarName.isNotEmpty()) {
                        SettingRow(
                            str("cal_label"),
                            if (event.calendarName == event.accountName) str("my_calendar") else event.calendarName,
                            sub = event.accountName.takeIf { it.isNotEmpty() && it != event.calendarName },
                            dot = Color(event.color),
                            onClick = if (canMove) ({ mode = DetailMode.CALENDAR }) else null,
                        )
                    }
                    // Письмо: какое (ответить) или кому (написать); тап — открыть
                    event.mail?.takeIf { isMail }?.let { m ->
                        if (m.kind == ru.palmdate.app.model.MailKind.REPLY) {
                            SettingRow(
                                str("type_mail"), m.subject ?: str("mail_no_subject"),
                                sub = listOfNotNull(m.peer?.let { str("mail_from", it) }, m.date?.let { longDate(it) }).joinToString(" · ").takeIf { it.isNotEmpty() },
                                onClick = onAction,
                            )
                        } else {
                            SettingRow(str("mail_to_label"), m.peer ?: "—", sub = m.peerAddr?.takeIf { it != m.peer }, onClick = onAction)
                        }
                    }
                    event.contact?.takeIf { !isMail }?.let { c ->
                        // Номер можно сменить из списка номеров контакта
                        SettingRow(str("call_phone"), c.phone ?: str("no_number"), onClick = {
                            scope.launch {
                                phones = phonesFor(c.lookupKey).first
                                pendingType = event.type; pendingContact = null
                                mode = DetailMode.PHONE
                            }
                        })
                        // Запомненный способ связи ("всегда так для этого человека") — можно сбросить
                        val callPrefs = platform.callPrefs
                        var callVia by remember(c.lookupKey) { mutableStateOf<String?>(null) }
                        LaunchedEffect(c.lookupKey) {
                            callVia = kotlinx.coroutines.withContext(ru.palmdate.app.ioDispatcher) {
                                callPrefs.rememberedLabel(c.lookupKey)
                            }
                        }
                        callVia?.let { label ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(str("contact_via"), style = Palm.small, color = Palm.inkSoft, modifier = Modifier.width(80.dp))
                                Text(label, style = Palm.body, color = Palm.ink, modifier = Modifier.weight(1f), maxLines = 2)
                                TextButton(onClick = { callPrefs.remember(c.lookupKey, null); callVia = null }) { Text(str("settings_reset")) }
                            }
                        }
                        // Адрес: тап — открыть в картах; стрелка справа — выбрать другой адрес контакта
                        var addrCount by remember(c.lookupKey) { mutableStateOf(0) }
                        LaunchedEffect(c.lookupKey) { addrCount = addressesFor(c.lookupKey).size }
                        c.address?.takeIf { event.type != EventType.MEETING }?.let { addr ->
                            AddressRow(
                                address = addr,
                                onOpen = { platform.openMap(addr) },
                                onChoose = if (addrCount > 1) ({
                                    scope.launch { addresses = addressesFor(c.lookupKey); mode = DetailMode.ADDRESS }
                                }) else null,
                            )
                        }
                    }
                    if (editable) SettingRow(str("note_label"), event.note ?: str("add_ellipsis"), onClick = { editNote = true })
                    else event.note?.let { DetailLine(str("note_label"), it) }

                    // Встреча: адрес из контакта или свой (поле «Место»); строка есть всегда
                    if (event.type == EventType.MEETING && !event.fromContacts) {
                        val c = event.contact
                        val addr = place ?: c?.address
                        if (addr != null) {
                            AddressRow(
                                address = addr,
                                onOpen = { platform.openMap(addr) },
                                onChoose = if (!editable) null else ({
                                    if (c == null) editPlace = true
                                    else scope.launch { addresses = addressesFor(c.lookupKey); mode = DetailMode.ADDRESS }
                                }),
                            )
                        } else if (editable) {
                            SettingRow(str("address_label"), str("add_address"), onClick = { editPlace = true })
                        }
                    }

                    // Задача и обычное событие: просто свой адрес (без выбора из контакта)
                    if ((event.type == EventType.TASK || event.type == EventType.OTHER || event.type == null) && !event.fromContacts) {
                        val addr = place
                        if (addr != null) {
                            AddressRow(
                                address = addr,
                                onOpen = { platform.openMap(addr) },
                                onChoose = if (editable) ({ editPlace = true }) else null,
                            )
                        } else if (editable) {
                            SettingRow(str("address_label"), str("add_address"), onClick = { editPlace = true })
                        }
                    }

                    // Выезд: адрес (можно построить маршрут) и документы
                    if (event.type == EventType.TRIP && !event.fromContacts) {
                        val placeText = place
                        if (editable) SettingRow(str("place_label"), placeText ?: str("add_address"), onClick = { editPlace = true })
                        else placeText?.let { DetailLine(str("place_label"), it) }
                        if (editable) SettingRow(str("address_from_contact"), str("choose_person"), onClick = { mode = DetailMode.PLACE_CONTACT })
                    }

                    // Главные действия — сразу после строк события, до документов
                    // Кнопки не заливаем; «Маршрут» один — если в карточке есть адрес
                    val routeText = str("action_route")
                    val action = primaryActionLabel(event)?.takeIf { it != routeText }
                    val routeAddr = if (event.fromContacts || isMail) null else place ?: event.contact?.address
                    if (action != null || routeAddr != null || onHistory != null || (event.type == EventType.MEETING && !event.contact?.phone.isNullOrBlank())) {
                        Spacer(Modifier.height(10.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            action?.let { PalmButton(it, onClick = onAction) }
                            routeAddr?.let { a -> PalmButton(routeText, onClick = { platform.openMap(a) }) }
                            // У встречи с человеком — «Позвонить» (выбор способа связи — как у звонка)
                            val meetingCall = LocalCaller.current
                            event.contact?.takeIf { event.type == EventType.MEETING && !it.phone.isNullOrBlank() }?.let { c ->
                                PalmButton(str("action_call")) { meetingCall(c) }
                            }
                            onHistory?.let { PalmButton(str("history_title"), onClick = it) }
                        }
                    }

                    // Документы: у любого события; у выезда — с подписями (билет, бронь…)
                    if (!event.fromContacts) {
                        TripFilesSection(
                            files = files,
                            withLabels = event.type == EventType.TRIP,
                            error = fileError,
                            onAdd = { label, uris ->
                                scope.launch {
                                    fileError = null
                                    try {
                                        uris.forEach { onAddFile(event.eventId, it, label) }
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (e: Throwable) {
                                        fileError = str("err_add_file") + (e.message?.let { ": $it" } ?: "")
                                    }
                                    files = loadFiles(event.eventId)
                                }
                            },
                            onOpen = { f ->
                                runCatching { platform.openDocument(f) }
                            },
                            onDelete = { f ->
                                scope.launch {
                                    onDeleteFile(f)
                                    files = loadFiles(event.eventId)
                                }
                            },
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    OutcomeSection(event, onOutcome, onFollowUp)

                    // Повтор — только если календарь события доступен для записи
                    var repeat by remember(event.eventId) { mutableStateOf(event.rrule) }
                    if (!event.fromContacts && calendars.any { it.id == event.calendarId && it.writable }) {
                        Spacer(Modifier.height(10.dp))
                        RepeatChips(repeat, event.start.toLocalDate(), event.allDay, title = if (event.recurring) str("repeat_from_this") else str("repeat_title")) { rule ->
                            repeat = rule
                            onRepeat(rule)
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    if (!event.fromContacts) reminders?.let { r ->
                        ReminderChips(r, allDay = event.allDay) { new ->
                            reminders = new
                            onSetReminders(new)
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // День рождения из карточки контакта — не событие календаря: менять и удалять нечего
                        if (!event.fromContacts) {
                            PalmButton(if (event.type == null) str("assign_type") else str("type_and_contact")) { mode = DetailMode.TYPE }
                            PalmButton(str("in_calendar"), onClick = onOpen)
                            Box(
                                Modifier.size(36.dp).clip(CircleShape).clickable { askDelete = true },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Outlined.Delete, str("delete"), tint = Palm.nowLine) }
                        }
                    }
                }
            }
        }
    }
    if (asPane) {
        PlatformBackHandler(onBack = onDismiss)
        Column(
            Modifier.fillMaxSize().background(Palm.paper)
                .statusBarsPadding().navigationBarsPadding().imePadding().padding(top = 14.dp),
        ) { body() }
    } else {
        PalmSheet(onDismissRequest = onDismiss, fixedHeight = true) { body() }
    }
}

/**
 * Подтверждение удаления. Обычное событие — «Удалить?»; повторяющееся — как в Google:
 * только этот раз, этот и все следующие, вся серия.
 */
@Composable
private fun DeleteDialog(event: PalmEvent, onDismiss: () -> Unit, onDelete: (ru.palmdate.app.model.DeleteScope) -> Unit) {
    val name = event.title.ifBlank { str("type_other") }
    if (!event.recurring) {
        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = Palm.paper,
            title = { Text(str("delete_event_q"), style = Palm.title, color = Palm.ink) },
            text = { Text(str("delete_event_msg", name), style = Palm.body, color = Palm.ink) },
            confirmButton = {
                TextButton(onClick = { onDelete(ru.palmdate.app.model.DeleteScope.ALL) }) { Text(str("delete"), color = Palm.nowLine) }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text(str("cancel")) } },
        )
        return
    }
    RecurringScopeDialog(event, title = str("delete_recurring"), confirm = str("delete"), confirmColor = Palm.nowLine, showSeriesNote = true, onDismiss = onDismiss, onChoose = onDelete)
}

/** Выбор для повторяющегося события: только этот раз, этот и все следующие, вся серия. Для удаления и для смены времени. */
@Composable
private fun RecurringScopeDialog(
    event: PalmEvent, title: String, confirm: String, confirmColor: androidx.compose.ui.graphics.Color, showSeriesNote: Boolean,
    onDismiss: () -> Unit, onChoose: (ru.palmdate.app.model.DeleteScope) -> Unit,
) {
    val name = event.title.ifBlank { str("type_other") }
    var choice by remember { mutableStateOf(ru.palmdate.app.model.DeleteScope.ONE) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palm.paper,
        title = { Text(title, style = Palm.title, color = Palm.ink) },
        text = {
            Column {
                Text("«$name»", style = Palm.body, color = Palm.ink)
                Spacer(Modifier.height(8.dp))
                listOf(
                    ru.palmdate.app.model.DeleteScope.ONE to str("delete_only_this"),
                    ru.palmdate.app.model.DeleteScope.FOLLOWING to str("delete_this_following"),
                    ru.palmdate.app.model.DeleteScope.ALL to str("delete_whole_series"),
                ).forEach { (v, label) ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { choice = v }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.RadioButton(selected = choice == v, onClick = { choice = v })
                        Text(label, style = Palm.body, color = Palm.ink)
                    }
                }
                if (showSeriesNote && choice == ru.palmdate.app.model.DeleteScope.ALL) {
                    Text(
                        str("delete_series_note"),
                        style = Palm.small, color = Palm.nowLine, modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onChoose(choice) }) { Text(confirm, color = confirmColor) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(str("cancel")) } },
    )
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).dottedRule().padding(bottom = 8.dp)) {
        Text(label, style = Palm.small, color = Palm.inkSoft, modifier = Modifier.width(80.dp))
        Text(value, style = Palm.body, color = Palm.ink, modifier = Modifier.weight(1f))
    }
}

/* ---------- Итог события ---------- */

/**
 * Итог: что произошло на самом деле. Повторный тап по выбранному варианту снимает итог.
 * После "не дозвонился" — быстрые кнопки перезвонить, после "перенесено" — выбор нового времени.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OutcomeSection(
    event: PalmEvent,
    onOutcome: (Outcome?, String?) -> Unit,
    onFollowUp: (LocalDateTime) -> Unit,
) {
    var note by remember(event.eventId, event.instanceStart) { mutableStateOf(event.outcomeNote ?: "") }
    var created by remember(event.eventId, event.instanceStart) { mutableStateOf<LocalDateTime?>(null) }
    val current = event.outcome

    Text(str("outcome_title"), style = Palm.small, color = Palm.inkSoft)
    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Outcome.optionsFor(event.type).forEach { o ->
            Chip(o.label(event.type), selected = current == o) {
                created = null
                onOutcome(if (current == o) null else o, note)
            }
        }
    }

    if (current != null) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = note, onValueChange = { note = it.capFirst() }, keyboardOptions = SentenceCaps,
                label = { Text(str("outcome_note_hint")) },
                modifier = Modifier.weight(1f).keepAboveKeyboard(), maxLines = 3,
            )
            if (note != (event.outcomeNote ?: "")) {
                Spacer(Modifier.width(8.dp))
                PalmButton("OK", filled = true) { onOutcome(current, note) }
            }
        }
    }

    // Следующий шаг: перезвонить / новое время
    val now = LocalDateTime.now().withSecond(0).withNano(0)
    val nextHour = now.plusHours(1).withMinute((now.minute / 15) * 15)
    val tomorrow10 = now.toLocalDate().plusDays(1).atTime(10, 0)
    when {
        created != null -> {
            Spacer(Modifier.height(8.dp))
            Text(
                str("created_at", created!!.toLocalDate().pretty() + ", " + created!!.format(HM)),
                style = Palm.small, color = Palm.navy,
            )
        }
        current == Outcome.NO_ANSWER && event.type == EventType.CALL -> {
            Spacer(Modifier.height(8.dp))
            Text(str("call_back"), style = Palm.small, color = Palm.inkSoft)
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(str("chip_in_hour")) { onFollowUp(nextHour); created = nextHour }
                Chip(str("chip_tomorrow_10")) { onFollowUp(tomorrow10); created = tomorrow10 }
            }
        }
        current == Outcome.RESCHEDULED -> {
            // Новое время: по умолчанию тот же час на следующий день
            var start by remember(event.eventId, event.instanceStart) {
                mutableStateOf(maxOf(event.start.plusDays(1), now.plusHours(1)).withSecond(0).withNano(0))
            }
            Spacer(Modifier.height(8.dp))
            Text(str("new_time"), style = Palm.small, color = Palm.inkSoft)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                StepIcon(Icons.AutoMirrored.Filled.KeyboardArrowLeft) { start = start.minusDays(1) }
                Text(start.toLocalDate().pretty(), style = Palm.body, color = Palm.ink,
                    modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                StepIcon(Icons.AutoMirrored.Filled.KeyboardArrowRight) { start = start.plusDays(1) }
            }
            if (!event.allDay) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StepIcon(Icons.Filled.Remove) { start = start.minusMinutes(timeStep()) }
                    Text(start.format(HM), style = Palm.title, color = Palm.navy,
                        modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                    StepIcon(Icons.Filled.Add) { start = start.plusMinutes(timeStep()) }
                }
            }
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(str("chip_tomorrow_10")) { start = tomorrow10 }
                Chip(str("chip_in_week")) { start = event.start.plusWeeks(1) }
                PalmButton(str("create_for_time"), filled = true) { onFollowUp(start); created = start }
            }
        }
    }
}

/** Быстрые варианты длительности: 15 мин, 30 мин, 1 ч, 2 ч. */
private fun durationShortOptions(): List<Pair<Int, String>> = listOf(
    15 to str("rem_min", 15), 30 to str("rem_min", 30),
    60 to str("rem_hour", 1), 120 to str("rem_hour", 2),
)

/** Шаг времени в окнах — из настроек (15 или 30 минут). */
private fun timeStep(): Long = ru.palmdate.app.data.CurrentSettings.current.timeStep.toLong()

/** Подписи документов выезда: билет, посадочный, бронь… */
private val TRIP_LABEL_KEYS = listOf("trip_label_ticket", "trip_label_boarding", "trip_label_booking", "trip_label_document")

private fun tripLabels(): List<String> = TRIP_LABEL_KEYS.map { str(it) }

/** Подпись документа на выбранном языке (она могла быть сохранена на другом). */
private fun tripLabelShown(stored: String): String =
    TRIP_LABEL_KEYS.firstOrNull { id -> ru.palmdate.app.model.L10n.tags.any { ru.palmdate.app.model.L10n.strIn(it, id) == stored } }
        ?.let { str(it) } ?: stored

/** Документы выезда: список, выбор подписи и добавление файлов. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TripFilesSection(
    files: List<TripDoc>,
    withLabels: Boolean,
    error: String? = null,
    onAdd: (String, List<String>) -> Unit,
    onOpen: (TripDoc) -> Unit,
    onDelete: (TripDoc) -> Unit,
) {
    var label by remember { mutableStateOf(tripLabels().first()) }
    val picker = rememberDocumentPicker { uris -> onAdd(if (withLabels) label else "", uris) }

    Text(str("documents"), style = Palm.small, color = Palm.inkSoft, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
    if (files.isEmpty() && withLabels) {
        Text(str("documents_empty"), style = Palm.small, color = Palm.inkSoft)
    }
    files.forEach { f ->
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (withLabels) Text(
                tripLabelShown(f.label), style = Palm.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                color = Palm.navy, modifier = Modifier.width(96.dp),
            )
            Text(
                f.name, style = Palm.body, color = Palm.ink, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).clickable { onOpen(f) },
            )
            TextButton(onClick = { onDelete(f) }) { Text(str("delete_lc")) }
        }
    }
    Spacer(Modifier.height(8.dp))
    if (withLabels) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        tripLabels().forEach { l ->
            val sel = l == label
            Text(
                l,
                style = Palm.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                color = if (sel) Palm.onFill else Palm.navy,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (sel) Palm.fill else Color.Transparent)
                    .clickable { label = l }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    PalmButton(str("add_file"), onClick = { picker() })
    error?.let { Text(it, style = Palm.small, color = Palm.nowLine, modifier = Modifier.padding(top = 6.dp)) }
}

