package app.cockpit.phone

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/**
 * Opens two apps side by side. Android only honours "launch adjacent" when the request comes from a
 * visible activity, so this blank, resizeable screen shows for a moment:
 *   1. it launches app B adjacent to itself  ->  [this | B]
 *   2. it launches app A in its own half     ->  [A | B]
 *   3. it closes itself.
 */
class PairActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val a = intent.getStringExtra(EXTRA_A) ?: return finish()
        val b = intent.getStringExtra(EXTRA_B) ?: return finish()
        val pm = packageManager
        val ia = pm.getLaunchIntentForPackage(a)
        val ib = pm.getLaunchIntentForPackage(b)
        if (ia == null || ib == null) {
            Toast.makeText(this, "One of those apps isn't installed", Toast.LENGTH_SHORT).show()
            return finish()
        }
        main.postDelayed({
            runCatching {
                startActivity(ib.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK))
            }
            main.postDelayed({
                runCatching { startActivity(ia.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                main.postDelayed({ finishAndRemoveTask() }, 250)
            }, 500)
        }, 120)
    }

    override fun onDestroy() { main.removeCallbacksAndMessages(null); super.onDestroy() }

    companion object {
        const val EXTRA_A = "a"
        const val EXTRA_B = "b"
        fun open(ctx: Context, a: String, b: String) = ctx.startActivity(
            Intent(ctx, PairActivity::class.java).putExtra(EXTRA_A, a).putExtra(EXTRA_B, b)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        )
    }
}
