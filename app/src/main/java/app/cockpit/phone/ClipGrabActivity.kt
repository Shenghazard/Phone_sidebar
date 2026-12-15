package app.cockpit.phone

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast

/**
 * Invisible, momentarily focused window. Android 10+ only lets the focused app read the clipboard,
 * so "Save clip" opens this for a split second, reads it, and closes.
 */
class ClipGrabActivity : Activity() {
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        val t = runCatching {
            getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
        }.getOrNull()
        if (!t.isNullOrBlank()) {
            Prefs(this).addClip(t.trim().take(5_000), null)
            Toast.makeText(this, "Clip saved to shelf", Toast.LENGTH_SHORT).show()
        } else Toast.makeText(this, "Clipboard is empty", Toast.LENGTH_SHORT).show()
        finish()
        overridePendingTransition(0, 0)
    }

    companion object {
        fun grab(ctx: Context) = ctx.startActivity(
            Intent(ctx, ClipGrabActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        )
    }
}
