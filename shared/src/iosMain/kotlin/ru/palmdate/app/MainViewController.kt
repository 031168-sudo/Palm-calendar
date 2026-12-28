package ru.palmdate.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import platform.UIKit.UIViewController
import ru.palmdate.app.time.atTime
import ru.palmdate.app.time.now
import ru.palmdate.app.time.plusDays
import ru.palmdate.app.time.plusMinutes
import ru.palmdate.app.data.AppSettings
import ru.palmdate.app.data.ColorTheme
import ru.palmdate.app.data.CurrentSettings
import ru.palmdate.app.data.ThemeMode
import ru.palmdate.app.model.L10n
import ru.palmdate.app.ui.DayScreen
import ru.palmdate.app.ui.IosPlatform
import ru.palmdate.app.ui.IosSettings
import ru.palmdate.app.ui.LocalPlatform
import ru.palmdate.app.ui.theme.PalmTheme

private var settings by mutableStateOf(AppSettings())
private var settingsLoaded = false

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
/** Главный экран iPhone-приложения: его показывает SwiftUI (iosApp). */
fun MainViewController(): UIViewController {
    val env = platform.Foundation.NSProcessInfo.processInfo.environment
    (env["DATEBOOK_LANG"] as? String)?.let { IosLang.setMode(it.uppercase()) }
    L10n.provider = IosStrings
    if (!settingsLoaded) {
        var loaded = IosStore.loadSettings()
        // Только для скриншотов магазина: временно показать выбранную тему, не сохраняя её
        (env["DATEBOOK_THEME"] as? String)?.let { n ->
            runCatching { ColorTheme.valueOf(n.uppercase()) }.getOrNull()?.let { loaded = loaded.copy(colorTheme = it) }
        }
        (env["DATEBOOK_MODE"] as? String)?.let { n ->
            runCatching { ThemeMode.valueOf(n.uppercase()) }.getOrNull()?.let { loaded = loaded.copy(themeMode = it) }
        }
        settings = loaded; settingsLoaded = true
    }
    CurrentSettings.provider = { settings }
    CurrentSettings.updater = { block -> settings = block(settings); IosStore.saveSettings(settings) }
    (env["DATEBOOK_OPEN_NEW"] as? String)?.toIntOrNull()?.let { ru.palmdate.app.ui.DebugFlags.openNew = it }
    (env["DATEBOOK_DETAILS"] as? String)?.let { ru.palmdate.app.ui.DebugFlags.openDetailsType = it }
    (env["DATEBOOK_SEARCH"] as? String)?.let { ru.palmdate.app.ui.DebugFlags.searchQuery = it }
    when (env["DATEBOOK_SHOW"] as? String) {
        "stats" -> ru.palmdate.app.ui.DebugFlags.showStats = true
        "search" -> ru.palmdate.app.ui.DebugFlags.showSearch = true
        "settings" -> ru.palmdate.app.ui.DebugFlags.showSettings = true
    }
    val backend = EventKitBackend()
    val model = DayModel(CoroutineScope(SupervisorJob() + Dispatchers.Main + kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
        runCatching { IosStore.putString("last_error", e.stackTraceToString().take(3000)) }
    }), backend)
    model.start()
    (env["DATEBOOK_VIEW"] as? String)?.let { v ->
        runCatching { ViewMode.valueOf(v) }.getOrNull()?.let { model.setMode(it) }
    }
    ru.palmdate.app.ui.IosBirthdays.start(backend)
    IosWidgetBridge.attach(backend, model)
    if (env["DATEBOOK_SEED"] != null) seedDemo(backend)
    return ComposeUIViewController(configure = { onFocusBehavior = androidx.compose.ui.uikit.OnFocusBehavior.DoNothing }) {
        // Строка состояния и системные окна (выбор даты, меню) — под выбранный режим: светлая / тёмная / как в телефоне
        PalmTheme(onMode = { mode, _ ->
            val style = when (mode) {
                ru.palmdate.app.data.ThemeMode.SYSTEM -> platform.UIKit.UIUserInterfaceStyle.UIUserInterfaceStyleUnspecified
                ru.palmdate.app.data.ThemeMode.LIGHT -> platform.UIKit.UIUserInterfaceStyle.UIUserInterfaceStyleLight
                ru.palmdate.app.data.ThemeMode.DARK -> platform.UIKit.UIUserInterfaceStyle.UIUserInterfaceStyleDark
            }
            platform.UIKit.UIApplication.sharedApplication.windows.filterIsInstance<platform.UIKit.UIWindow>()
                .forEach { it.overrideUserInterfaceStyle = style }
        }) {
            CompositionLocalProvider(LocalPlatform provides IosPlatform) {
                ru.palmdate.app.ui.IosMailHost(model) { ru.palmdate.app.ui.IosCallerHost { ru.palmdate.app.ui.IosMapHost { DayScreen(model, IosSettings) } } }
            }
        }
    }
}

/** Только для проверки на симуляторе и скриншотов для магазина (запуск с DATEBOOK_SEED). */
private fun seedDemo(backend: EventKitBackend) {
    kotlinx.coroutines.GlobalScope.launch(Dispatchers.Main) {
        kotlinx.coroutines.delay(2500)
        val today = kotlinx.datetime.LocalDate.now()
        if (backend.eventsBetween(today, today.plusDays(1)).isNotEmpty()) return@launch
        val cal = backend.allCalendars().firstOrNull { it.writable }?.id ?: return@launch

        val en = IosLang.language == "en"
        fun t(ru: String, english: String) = if (en) english else ru
        fun contact(key: String, name: String, phone: String?) =
            ru.palmdate.app.model.ContactRef(key, name, phone)

        val sergeyName = t("Сергей Иванов", "Sergey Ivanov")
        val olgaName = t("Ольга Смирнова", "Olga Smirnova")
        val ivanName = t("Иван Петров", "Ivan Petrov")
        val annaName = t("Анна Козлова", "Anna Kozlova")
        val dmitryName = t("Дмитрий Соколов", "Dmitry Sokolov")
        val mikhailName = t("Михаил Орлов", "Mikhail Orlov")
        val sergey = contact("demo-sergey", sergeyName, "+7 916 123-45-67")
        val olga = contact("demo-olga", olgaName, "+7 925 765-43-21")
        val ivan = contact("demo-ivan", ivanName, "+7 903 555-11-22")
        val anna = contact("demo-anna", annaName, "+7 926 222-33-44")
        val dmitry = contact("demo-dmitry", dmitryName, "+7 915 888-99-00")
        val mikhail = contact("demo-mikhail", mikhailName, "+7 909 111-22-33")

        suspend fun add(
            type: ru.palmdate.app.model.EventType,
            title: String,
            who: ru.palmdate.app.model.ContactRef?,
            dayOffset: Int,
            hour: Int,
            minute: Int,
            duration: Int,
            note: String? = null,
            place: String? = null,
            outcome: ru.palmdate.app.model.Outcome? = null,
        ) {
            val day = today.plusDays(dayOffset)
            val start = day.atTime(hour, minute)
            val id = backend.create(
                ru.palmdate.app.model.NewEvent(
                    type = type, contact = who, title = title, start = start,
                    end = start.plusMinutes(duration), allDay = false,
                    note = note, calendarId = cal, reminders = type.defaultReminders, place = place,
                ),
            )
            if (outcome != null) {
                backend.eventsBetween(day, day.plusDays(1)).firstOrNull { it.eventId == id }
                    ?.let { backend.setOutcome(it, outcome, null) }
            }
        }

        val CALL = ru.palmdate.app.model.EventType.CALL
        val MEETING = ru.palmdate.app.model.EventType.MEETING
        val TASK = ru.palmdate.app.model.EventType.TASK
        val TRIP = ru.palmdate.app.model.EventType.TRIP
        val OTHER = ru.palmdate.app.model.EventType.OTHER
        val DONE = ru.palmdate.app.model.Outcome.DONE

        // Сегодня
        add(CALL, sergeyName, sergey, 0, 9, 30, 15, note = t("Уточнить время встречи", "Confirm the meeting time"))
        add(MEETING, olgaName, olga, 0, 11, 0, 60, note = t("Обсудить запуск", "Discuss the launch"), place = t("Москва, Тверская ул., 7", "Moscow, Tverskaya St, 7"))
        add(TASK, t("Оплатить интернет", "Pay the internet bill"), null, 0, 13, 30, 30, note = t("До конца дня", "Due today"))
        add(TRIP, t("Театр «Современник»", "Sovremennik Theatre"), null, 0, 15, 0, 120, note = t("Билеты в папке", "Tickets in the folder"), place = t("Москва, Чистопрудный бульвар, 19", "Moscow, Chistoprudny Blvd, 19"))
        add(OTHER, t("Теннис", "Tennis"), null, 0, 19, 0, 60, note = t("Корт №3", "Court 3"))

        // Ближайшие дни — для «Списка», «Недели» и «Месяца»
        add(CALL, ivanName, ivan, 1, 10, 0, 20)
        add(MEETING, annaName, anna, 1, 12, 30, 60, place = t("Москва, Арбат, 12", "Moscow, Arbat St, 12"))
        add(TASK, t("Подготовить договор", "Prepare the contract"), null, 1, 16, 0, 45)
        add(CALL, dmitryName, dmitry, 2, 9, 0, 15)
        add(TRIP, t("Аэропорт", "Airport"), null, 2, 14, 0, 120, place = t("Шереметьево, терминал B", "Sheremetyevo, Terminal B"))
        add(MEETING, mikhailName, mikhail, 3, 11, 0, 60)
        add(TASK, t("Проверить отчёт", "Review the report"), null, 3, 17, 0, 30)
        add(CALL, olgaName, olga, 5, 10, 30, 20)
        add(MEETING, sergeyName, sergey, 5, 15, 0, 60)
        add(MEETING, t("Совет директоров", "Board meeting"), null, 9, 10, 0, 90)
        add(CALL, ivanName, ivan, 9, 16, 0, 20)
        add(TRIP, t("Командировка", "Business trip"), null, 12, 8, 0, 180, place = t("Санкт-Петербург", "Saint Petersburg"))

        // Прошедшие события с итогом — для «Статистики»
        add(CALL, sergeyName, sergey, -1, 10, 0, 15, outcome = DONE)
        add(MEETING, olgaName, olga, -1, 14, 0, 60, outcome = DONE)
        add(CALL, sergeyName, sergey, -2, 9, 30, 15, outcome = DONE)
        add(CALL, ivanName, ivan, -2, 16, 0, 20, outcome = DONE)
        add(MEETING, olgaName, olga, -4, 11, 0, 60, outcome = DONE)
        add(MEETING, annaName, anna, -4, 15, 0, 45, outcome = DONE)
        add(CALL, dmitryName, dmitry, -6, 12, 0, 15, outcome = DONE)
    }
}
