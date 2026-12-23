package app.phonedropwarning

import android.content.Context
import android.media.AudioManager
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler

/** One short-lived control session for this player's audible alarm. No global key listener. */
internal class AlarmVolumeKeys(private val context: Context, private val main: Handler) {
    private var session: MediaSession? = null

    fun start(acknowledge: () -> Unit) {
        if (session != null) return
        try {
            val current = MediaSession(context, "PhoneDropWarning")
            session = current
            // MediaSession routes volume requests via its callback handler. The AudioTrack
            // still plays locally on the selected media/alarm stream.
            current.setCallback(object : MediaSession.Callback() {}, main)
            // A neutral relative control with one step in either direction. Neither
            // the system stream volume nor the user's gain is exposed to controllers.
            current.setPlaybackToRemote(object : VolumeProvider(VolumeProvider.VOLUME_CONTROL_RELATIVE, 2, 1) {
                override fun onAdjustVolume(direction: Int) {
                    // Android may also send ADJUST_SAME on release. It must not stop an alarm.
                    if (direction != AudioManager.ADJUST_RAISE && direction != AudioManager.ADJUST_LOWER) return
                    main.post {
                        if (session === current) acknowledge()
                    }
                }
            })
            current.setPlaybackState(PlaybackState.Builder()
                .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .build())
            current.isActive = true
        } catch (_: RuntimeException) {
            // The phone may not support session volume control. Keep the alarm playing.
            stop()
        }
    }

    fun stop() {
        val current = session ?: return
        session = null
        runCatching { current.isActive = false }
        runCatching { current.setCallback(null) }
        runCatching { current.release() }
    }
}
