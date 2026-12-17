package ru.palmdate.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import ru.palmdate.app.data.CurrentSettings
import ru.palmdate.app.str
import ru.palmdate.app.ui.theme.Palm

/** Настройки виджета (открываются шестерёнкой в его шапке). Пока одна настройка — прозрачность фона. */
@Composable
fun WidgetSettingsSheet(
    platform: SettingsPlatform,
    onDismiss: () -> Unit,
) {
    val value = CurrentSettings.current.widgetTransparency.coerceIn(0, 100)

    PalmSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Settings, null, tint = Palm.navy, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text(str("widget_settings_title"), style = Palm.title, color = Palm.ink, modifier = Modifier.weight(1f))
                SheetCloseButton(onDismiss)
            }
            Spacer(Modifier.height(6.dp))
            Box(Modifier.fillMaxWidth().height(2.dp).background(Palm.navy))
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 14.dp, bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(str("widget_transparency"), style = Palm.body, color = Palm.ink, modifier = Modifier.weight(1f))
                Text("$value%", style = Palm.time, color = Palm.navy)
            }
            Spacer(Modifier.height(6.dp))
            Slider(
                value = value.toFloat(),
                onValueChange = { raw ->
                    val next = raw.roundToInt().coerceIn(0, 100)
                    if (next != CurrentSettings.current.widgetTransparency) {
                        CurrentSettings.update { it.copy(widgetTransparency = next) }
                        platform.onWidgetSettingsChanged()
                    }
                },
                valueRange = 0f..100f,
                colors = SliderDefaults.colors(
                    thumbColor = Palm.navy,
                    activeTrackColor = Palm.navy,
                    inactiveTrackColor = Palm.rule,
                ),
            )
            Text(str("widget_transparency_hint"), style = Palm.small, color = Palm.inkSoft)
        }
    }
}
