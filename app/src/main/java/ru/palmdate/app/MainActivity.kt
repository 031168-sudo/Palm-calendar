package ru.palmdate.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.LocalDate
import ru.palmdate.app.widget.AgendaWidgetUpdater
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlinx.coroutines.launch
import ru.palmdate.app.ui.DayScreen
import ru.palmdate.app.ui.PalmButton
import ru.palmdate.app.ui.theme.Palm
import ru.palmdate.app.ui.theme.PalmTheme

private val PERMISSIONS = arrayOf(
    Manifest.permission.READ_CALENDAR,
    Manifest.permission.WRITE_CALENDAR,
    Manifest.permission.READ_CONTACTS,
)

class MainActivity : ComponentActivity() {
    private val vm: DayViewModel by viewModels()
    private val widgetOpen = MutableStateFlow<WidgetOpen?>(null)

    /** Язык приложения (Авто / Русский / English) действует и на системные окна — выбор даты и т.п. */
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(newBase)
        Lang.init(newBase)
        applyOverrideConfiguration(Lang.overrideConfiguration())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWidgetIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        AgendaWidgetUpdater.requestRefresh(this)
    }

    override fun onStop() {
        super.onStop()
        AgendaWidgetUpdater.requestRefresh(this)
    }

    private fun handleWidgetIntent(intent: Intent?) {
        when (intent?.action) {
            ACTION_WIDGET_OPEN_TODAY -> widgetOpen.value = WidgetOpen.Today
            ACTION_WIDGET_OPEN_SETTINGS -> widgetOpen.value = WidgetOpen.Settings
            ACTION_WIDGET_OPEN_EVENT -> {
                val id = intent.getLongExtra(EXTRA_EVENT_ID, Long.MIN_VALUE)
                if (id == Long.MIN_VALUE) return
                val eventDate = parseIsoDate(intent.getStringExtra(EXTRA_EVENT_DATE)) ?: return
                val anchorDate = parseIsoDate(intent.getStringExtra(EXTRA_ANCHOR_DATE)) ?: eventDate
                widgetOpen.value = WidgetOpen.Event(
                    eventId = id,
                    instanceStart = intent.getLongExtra(EXTRA_INSTANCE_START, 0L),
                    eventDate = eventDate,
                    anchorDate = anchorDate,
                )
            }
        }
    }

    private fun parseIsoDate(s: String?): LocalDate? {
        val p = s?.split("-") ?: return null
        if (p.size != 3) return null
        return runCatching { LocalDate(p[0].toInt(), p[1].toInt(), p[2].toInt()) }.getOrNull()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Прозрачные системные панели с правильным цветом значков:
        // светлая тема — тёмные значки, тёмная — светлые (как у Google Календаря).
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        ru.palmdate.app.data.SettingsStore.init(this)
        BirthdayReminder.schedule(this)
        handleWidgetIntent(intent)
        // Сгиб складного телефона: где он и как сложен телефон
        val hinge = mutableStateOf<ru.palmdate.app.ui.Hinge?>(null)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                WindowInfoTracker.getOrCreate(this@MainActivity).windowLayoutInfo(this@MainActivity).collect { info ->
                    hinge.value = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()?.let { f ->
                        ru.palmdate.app.ui.Hinge(
                            tabletop = f.state == FoldingFeature.State.HALF_OPENED &&
                                f.orientation == FoldingFeature.Orientation.HORIZONTAL,
                            vertical = f.orientation == FoldingFeature.Orientation.VERTICAL,
                            bounds = f.bounds.let { ru.palmdate.app.ui.HingeBounds(it.left, it.top, it.right, it.bottom) },
                        )
                    }
                }
            }
        }
        setContent {
            // Значки системных панелей (часы, батарея) — под выбранный режим, а не только под телефон
            PalmTheme(onMode = { mode, dark ->
                val bar = when (mode) {
                    ru.palmdate.app.data.ThemeMode.SYSTEM -> SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
                    else -> if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = bar, navigationBarStyle = bar)
            }) {
              androidx.compose.runtime.CompositionLocalProvider(
                  ru.palmdate.app.ui.LocalHinge provides hinge.value,
                  ru.palmdate.app.ui.LocalPlatform provides remember { ru.palmdate.app.ui.AndroidPlatform(this@MainActivity) },
              ) {
                var granted by remember { mutableStateOf(hasAll()) }
                val launcher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions(),
                ) { granted = hasAll() }

                if (granted) {
                    LaunchedEffect(Unit) { vm.model.start() }
                    val open by widgetOpen.collectAsState()
                    LaunchedEffect(open) {
                        when (val o = open) {
                            is WidgetOpen.Today -> vm.model.today()
                            is WidgetOpen.Event -> vm.model.openEvent(o.eventId, o.instanceStart, o.anchorDate, o.eventDate)
                            is WidgetOpen.Settings -> vm.model.openWidgetSettings()
                            null -> {}
                        }
                        if (open != null) widgetOpen.value = null
                    }
                    ru.palmdate.app.ui.CallerHost { ru.palmdate.app.ui.MailHost(vm) { DayScreen(vm.model, remember { ru.palmdate.app.ui.AndroidSettingsPlatform(this@MainActivity, vm) }) } }
                } else {
                    PermissionScreen { launcher.launch(PERMISSIONS) }
                }
              }
            }
        }
    }

    private fun hasAll() = PERMISSIONS.all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    companion object {
        const val ACTION_WIDGET_OPEN_TODAY = "ru.palmdate.app.action.WIDGET_OPEN_TODAY"
        const val ACTION_WIDGET_OPEN_SETTINGS = "ru.palmdate.app.action.WIDGET_OPEN_SETTINGS"
        const val ACTION_WIDGET_OPEN_EVENT = "ru.palmdate.app.action.WIDGET_OPEN_EVENT"
        const val EXTRA_EVENT_ID = "widget_event_id"
        const val EXTRA_INSTANCE_START = "widget_instance_start"
        const val EXTRA_EVENT_DATE = "widget_event_date"
        const val EXTRA_ANCHOR_DATE = "widget_anchor_date"
    }
}

private sealed interface WidgetOpen {
    object Today : WidgetOpen
    object Settings : WidgetOpen
    data class Event(
        val eventId: Long,
        val instanceStart: Long,
        val eventDate: LocalDate,
        val anchorDate: LocalDate,
    ) : WidgetOpen
}

@Composable
private fun PermissionScreen(onRequest: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Palm.paper).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("DateBook", style = Palm.title, color = Palm.navy)
        Spacer(Modifier.height(12.dp))
        Text(
            str(R.string.permission_text),
            style = Palm.body, color = Palm.inkSoft, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        PalmButton(str(R.string.permission_allow), filled = true, onClick = onRequest)
    }
}
