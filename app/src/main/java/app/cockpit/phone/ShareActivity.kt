package app.cockpit.phone

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast

/** "Share > Cockpit shelf" from any app: text goes on the shelf; images are kept as a link (not copied). */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Prefs(this)
        when {
            intent?.type?.startsWith("text/") == true ->
                intent.getStringExtra(Intent.EXTRA_TEXT)?.let { prefs.addClip(it.trim().take(5_000), null) }
            intent?.type?.startsWith("image/") == true -> {
                @Suppress("DEPRECATION")
                val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if (uri != null) prefs.addClip(null, uri.toString())
            }
        }
        Toast.makeText(this, "Saved to shelf", Toast.LENGTH_SHORT).show()
        finish()
    }
}
