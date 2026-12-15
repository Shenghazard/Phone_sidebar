package app.cockpit.phone

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.graphics.Bitmap
import android.provider.Settings
import android.service.notification.NotificationListenerService

/**
 * Only exists so Android lets us see the active media session (music title + controls).
 * We do not read or store any notification content.
 */
class MediaListener : NotificationListenerService()

object Media {
    data class Now(val title: String, val artist: String, val app: String, val playing: Boolean, val art: Bitmap?, val controller: MediaController)

    fun allowed(ctx: Context): Boolean {
        val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
        return flat.contains(ctx.packageName)
    }

    fun current(ctx: Context): Now? {
        if (!allowed(ctx)) return null
        val msm = ctx.getSystemService(MediaSessionManager::class.java)
        val list = try {
            msm.getActiveSessions(ComponentName(ctx, MediaListener::class.java))
        } catch (_: SecurityException) { return null }
        val c = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull() ?: return null
        val md = c.metadata ?: return null
        val title = md.getString(MediaMetadata.METADATA_KEY_TITLE) ?: return null
        val artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
        val art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val label = runCatching {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(c.packageName, 0)).toString()
        }.getOrDefault("")
        return Now(title, artist, label, c.playbackState?.state == PlaybackState.STATE_PLAYING, art, c)
    }

    fun listen(ctx: Context, onChange: () -> Unit): MediaSessionManager.OnActiveSessionsChangedListener? {
        if (!allowed(ctx)) return null
        val msm = ctx.getSystemService(MediaSessionManager::class.java)
        val cb = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) = onChange()
            override fun onMetadataChanged(metadata: MediaMetadata?) = onChange()
        }
        val registered = HashSet<MediaController>()
        val l = MediaSessionManager.OnActiveSessionsChangedListener { list ->
            registered.forEach { runCatching { it.unregisterCallback(cb) } }
            registered.clear()
            list?.forEach { it.registerCallback(cb); registered.add(it) }
            onChange()
        }
        return try {
            val comp = ComponentName(ctx, MediaListener::class.java)
            msm.addOnActiveSessionsChangedListener(l, comp)
            msm.getActiveSessions(comp).forEach { it.registerCallback(cb); registered.add(it) }
            l
        } catch (_: SecurityException) { null }
    }

    fun stop(ctx: Context, l: MediaSessionManager.OnActiveSessionsChangedListener?) {
        l ?: return
        runCatching { ctx.getSystemService(MediaSessionManager::class.java).removeOnActiveSessionsChangedListener(l) }
    }
}
