package app.phonedropwarning

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast

private fun NotificationManager.allowsAlarmPage(): Boolean {
    if (Build.VERSION.SDK_INT < 34) return true
    return try {
        canUseFullScreenIntent()
    } catch (_: RuntimeException) {
        false
    }
}

/** Live status for the controls only. Never included in settings, records or exports. */
data class AlarmAccess(
    val notifications: Boolean = false,
    val alarmImportance: Int = NotificationManager.IMPORTANCE_NONE,
    val monitoring: Boolean = false,
    val fullScreen: Boolean = false,
) {
    val warning get() = when {
        !notifications -> "应用通知已关闭"
        alarmImportance == NotificationManager.IMPORTANCE_NONE -> "「掉落报警」通知已关闭"
        alarmImportance < NotificationManager.IMPORTANCE_HIGH -> "「掉落报警」通知重要性较低，可能无法弹出"
        !fullScreen -> "未允许全屏通知，仍可尝试按键或点通知停响"
        !monitoring -> "「掉落监测」常驻通知已关闭"
        else -> null
    }

    companion object {
        fun read(context: Context): AlarmAccess {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return AlarmAccess()
            return AlarmAccess(
                notifications = manager.areNotificationsEnabled(),
                alarmImportance = manager.getNotificationChannel(AlarmNotifications.CHANNEL)?.importance
                    ?: NotificationManager.IMPORTANCE_NONE,
                monitoring = manager.getNotificationChannel(MonitorService.CHANNEL)?.importance !=
                    NotificationManager.IMPORTANCE_NONE,
                fullScreen = manager.allowsAlarmPage(),
            )
        }
    }
}

internal object AlarmNotifications {
    const val CHANNEL = "drop_alarm"
    const val ID = 2

    fun prepare(context: Context) {
        // A killed process cannot keep playing the alarm. Remove any orphaned notification.
        cancel(context)
        val channel = NotificationChannel(CHANNEL, "掉落报警", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null) // The existing player is the sole source of alarm audio.
            enableVibration(false)
            setShowBadge(false)
        }
        try {
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        } catch (_: RuntimeException) {
            // The foreground service and its normal controls can still operate.
        }
    }

    fun page(context: Context, id: Int): PendingIntent =
        PendingIntent.getActivity(context, id, Intent(context, AlarmActivity::class.java)
            .putExtra(MonitorService.EXTRA_ALARM, id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE)

    fun stopButton(context: Context, silence: PendingIntent): Notification.Action =
        Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_notification),
            "停止响铃", silence).build()

    fun post(context: Context, alert: MonitorStatus, silence: PendingIntent) {
        try {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return
            if (!manager.areNotificationsEnabled()) return
            val builder = Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setCategory(Notification.CATEGORY_ALARM)
                .setContentTitle(if (alert.testingKeys) "后台停响测试" else "手机可能掉落")
                .setContentText("短按音量加、减键或点此停止响铃")
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setShowWhen(false)
                .setContentIntent(silence)
                .addAction(stopButton(context, silence))
            if (!alert.testingKeys && manager.allowsAlarmPage()) {
                builder.setFullScreenIntent(page(context, alert.alarmId), true)
            }
            manager.notify(ID, builder.build())
        } catch (_: RuntimeException) {
            // Denied or unavailable alerts must never stop playback or monitoring.
        }
    }

    fun cancel(context: Context) {
        try {
            context.getSystemService(NotificationManager::class.java)?.cancel(ID)
        } catch (_: RuntimeException) {
            // Old pending intents also check the live alarm ID.
        }
    }

    fun openSettings(context: Context, fullScreen: Boolean) {
        val uri = Uri.fromParts("package", context.packageName, null)
        val target = if (fullScreen && Build.VERSION.SDK_INT >= 34)
            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, uri)
        else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        for (intent in listOf(target, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))) {
            try {
                context.startActivity(intent)
                return
            } catch (_: RuntimeException) {
                // Some vendors do not expose the standard settings screens.
            }
        }
        Toast.makeText(context, "请在系统设置中查看「掉落提醒」的通知权限", Toast.LENGTH_LONG).show()
    }
}
