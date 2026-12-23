package app.phonedropwarning

import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** Only handle a fresh press delivered to a focused alarm window. */
abstract class AlarmKeyActivity : ComponentActivity() {
    protected open val displayedAlarmId get() = MonitorService.status.value.alarmId
    private var handledKey = 0

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.repeatCount == 0) {
                handledKey = 0
                val alarm = displayedAlarmId
                if (alarm != 0 && hasWindowFocus() && MonitorService.status.value.alarmId == alarm) {
                    handledKey = keyCode
                    MonitorService.silence(this, alarm)
                }
            }
            if (keyCode == handledKey) return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (handledKey != 0 && keyCode == handledKey) {
            handledKey = 0
            return true
        }
        return super.onKeyUp(keyCode, event)
    }
}

/** The only window allowed above the keyguard. Never host the home or test UI here. */
class AlarmActivity : AlarmKeyActivity() {
    override val displayedAlarmId get() = intent.getIntExtra(MonitorService.EXTRA_ALARM, 0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val alarm = displayedAlarmId
        val initial = MonitorService.status.value
        if (!initial.ringing || initial.alarmId != alarm) {
            finish()
            return
        }
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        enableEdgeToEdge()
        var message by mutableStateOf(initial.message)
        lifecycleScope.launch {
            MonitorService.status.collect {
                if (it.alarmId != alarm) finish() else message = it.message
            }
        }
        setContent {
            MaterialTheme(colorScheme = SnowScheme) {
                AlarmPage((application as DropApp).options.tone, message) {
                    MonitorService.silence(this, alarm)
                }
            }
        }
    }
}
