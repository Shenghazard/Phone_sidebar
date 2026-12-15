package app.cockpit.phone

import android.content.Context
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent

/**
 * Music controls without any special permission: play/pause/next/previous are sent as media keys,
 * the same as earbud buttons. (Reading the song title would need notification access, which
 * Google Play Protect blocks for sideloaded apps in Singapore, so we don't ask for it.)
 */
object Media {
    fun playing(ctx: Context) = ctx.getSystemService(AudioManager::class.java).isMusicActive

    fun key(ctx: Context, code: Int) {
        val am = ctx.getSystemService(AudioManager::class.java)
        val t = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
    }

    fun playPause(ctx: Context) = key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
    fun next(ctx: Context) = key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT)
    fun previous(ctx: Context) = key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS)

    fun listen(ctx: Context, onChange: () -> Unit): AudioManager.AudioPlaybackCallback {
        val cb = object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) = onChange()
        }
        ctx.getSystemService(AudioManager::class.java).registerAudioPlaybackCallback(cb, Handler(Looper.getMainLooper()))
        return cb
    }

    fun stop(ctx: Context, cb: AudioManager.AudioPlaybackCallback?) {
        cb ?: return
        runCatching { ctx.getSystemService(AudioManager::class.java).unregisterAudioPlaybackCallback(cb) }
    }
}
