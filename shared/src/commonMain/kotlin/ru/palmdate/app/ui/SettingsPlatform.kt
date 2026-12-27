package ru.palmdate.app.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable

/** Ссылка на политику конфиденциальности (для карточки RuStore и раздела «О приложении»). */
const val PRIVACY_POLICY_URL = "https://031168-sudo.github.io/Palm-calendar/privacy.html"

/** То, что в настройках зависит от системы: язык, уведомления, почтовая программа, резервная копия, обновления. */
interface SettingsPlatform {
    /** "AUTO" / "RU" / "EN". */
    val langMode: String
    fun setLangMode(mode: String)

    /** Вызывается после любой правки настроек: перечитать календарь, переставить напоминания. */
    fun onSettingsChanged()

    /** Настройки виджета поменялись (на Android — перерисовать виджет). */
    fun onWidgetSettingsChanged() {}

    /** Переключатель «Напоминать о днях рождения» (на Android просит разрешение на уведомления). */
    @Composable
    fun BirthdayNotifySwitch(on: Boolean, onChange: (Boolean) -> Unit)

    /** Разделы «Почта», «Данные», «О приложении» — у каждой платформы свои. */
    @Composable
    fun ColumnScope.ExtraSections()
}
