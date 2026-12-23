package app.phonedropwarning

import android.Manifest
import android.app.Application
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

class DropApp : Application() {
    val lab by lazy { TestSession(this) }
    val options by lazy { Options(this) }

    override fun onCreate() {
        super.onCreate()
        AlarmNotifications.prepare(this)
    }
}

val toneNames = listOf("山谷回声", "双音信号", "高山哨声")
val levelNames = listOf("保守", "均衡", "灵敏")

class MainActivity : AlarmKeyActivity() {
    private val preview by lazy { AlertSound(this) }
    private val app get() = application as DropApp
    private var access by mutableStateOf(AlarmAccess())
    private var pendingStart = false
    private val createExport = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = if (result.resultCode == RESULT_OK) result.data?.data else null
        app.lab.finishExport(uri, launchFailed = result.resultCode == RESULT_OK && uri == null)
    }

    private fun exportRecords(ids: List<Int>) {
        if (!app.lab.beginExport(ids)) return
        try {
            createExport.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                putExtra(Intent.EXTRA_TITLE, "PhoneDropWarning.jsonl")
            })
        } catch (_: RuntimeException) {
            app.lab.finishExport(null, launchFailed = true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { PhoneApp() }
    }

    private fun refreshNotifications() {
        access = AlarmAccess.read(this)
    }

    override fun onResume() {
        super.onResume()
        refreshNotifications()
    }

    override fun onStop() {
        preview.stop()
        super.onStop()
    }

    @Composable
    private fun PhoneApp() {
        val state by MonitorService.status.collectAsState()
        val options = app.options
        val lab = app.lab
        var tab by remember { mutableIntStateOf(if (lab.choosingFile) 1 else 0) }
        var recordNext by remember { mutableStateOf(false) }
        var tonePicker by remember { mutableStateOf(false) }
        val inLab = tab == 1 && !state.ringing
        LaunchedEffect(state.ringing) {
            if (state.ringing && state.recordAlarms && !lab.choosingFile) tab = 0
        }
        val dark = !state.ringing && (inLab || options.style == 2)
        val start = {
            if (!lab.capturing && tab == 0 && !isFinishing) {
                preview.stop()
                MonitorService.start(this, options.level, options.tone, options.sound, recordNext)
                recordNext = false
            }
        }
        val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            refreshNotifications()
            if (pendingStart) {
                pendingStart = false
                start()
            }
        }
        val toggle: () -> Unit = {
            when {
                state.running -> MonitorService.stop(this)
                Build.VERSION.SDK_INT >= 33 && !access.notifications -> {
                    pendingStart = true
                    request.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                else -> start()
            }
        }
        SideEffect {
            val bars = WindowCompat.getInsetsController(window, window.decorView)
            bars.isAppearanceLightStatusBars = state.ringing || if (tab == 0) !options.darkSky else !dark
            bars.isAppearanceLightNavigationBars = !dark
        }
        if (inLab) {
            DisposableEffect(lab) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_START -> lab.enter()
                        Lifecycle.Event.ON_PAUSE -> if (lab.capturing) lab.cancel("录制中断，本次未保存")
                        Lifecycle.Event.ON_STOP -> lab.leave()
                        else -> Unit
                    }
                }
                lifecycle.addObserver(observer)
                onDispose {
                    lifecycle.removeObserver(observer)
                    lab.leave()
                }
            }
        }
        BackHandler(enabled = !state.ringing && (state.testingKeys || tab != 0)) {
            when {
                state.testingKeys -> MonitorService.stop(this)
                inLab && lab.capturing -> lab.cancel()
                inLab && lab.step != TestStep.PLAN -> lab.back()
                else -> tab = 0
            }
        }
        MaterialTheme(colorScheme = if (dark) NightScheme else SnowScheme) {
            if (state.ringing) {
                val alarm = state.alarmId
                AlarmPage(options.tone, state.message, state.testingKeys) { MonitorService.silence(this, alarm) }
                return@MaterialTheme
            }
            if (state.testingKeys) {
                KeyTestCountdown(state.startedAtMs) { MonitorService.stop(this) }
                return@MaterialTheme
            }
            state.keyTestResult?.let { result ->
                AlertDialog(onDismissRequest = MonitorService::dismissTestResult,
                    title = { Text("后台停响测试") },
                    text = { Text(result) },
                    confirmButton = { TextButton(MonitorService::dismissTestResult) { Text("知道了") } })
            }
            Surface(Modifier.fillMaxSize(), color = colors.background, contentColor = colors.onBackground) {
                Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .navigationBarsPadding().imePadding()) {
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        when (tab) {
                            0 -> HomePage(state, options, access, toggle, { tonePicker = true },
                                lab, recordNext, { recordNext = it }) { id ->
                                lab.requestAlarmEdit(id)
                                tab = 1
                            }
                            1 -> TestPage(lab, state.running, ::exportRecords) { tab = 0 }
                            2 -> SettingsPage(options, state.running, preview, access) { tonePicker = true }
                        }
                    }
                    if (!inLab || !lab.capturing) Navigation(tab) { tab = it }
                }
            }
            if (tonePicker && !state.running) {
                ToneDialog(options, preview) { tonePicker = false }
            }
        }
    }
}

@Composable
private fun Navigation(tab: Int, select: (Int) -> Unit) {
    HorizontalDivider(color = colors.outlineVariant)
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        val icons = listOf(Symbol.HOME, Symbol.TEST, Symbol.SETTINGS)
        listOf("监测", "测试校正", "设置").forEachIndexed { index, name ->
            val chosen = tab == index
            val tint = if (chosen) colors.primary else colors.secondary
            Column(Modifier.weight(1f).semantics { selected = chosen }
                .clickable(role = Role.Tab) { select(index) }.padding(vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(54.dp, 30.dp).background(
                    if (chosen) colors.primaryContainer else Color.Transparent, CircleShape),
                    contentAlignment = Alignment.Center) { Mark(icons[index], tint, 21) }
                Text(name, color = tint, fontSize = 12.sp, fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}
