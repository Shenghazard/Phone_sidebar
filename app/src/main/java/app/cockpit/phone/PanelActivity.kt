package app.cockpit.phone

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import app.cockpit.phone.Ui.dp
import java.lang.ref.WeakReference
import kotlin.math.abs

/**
 * Hosts the panel in a small floating window. Being a real window (not an overlay) means:
 *  - Android's own background blur frosts only what's behind the panel, and costs nothing once it closes
 *  - the panel is the focused app, so it may read the clipboard and save it to the shelf
 * In battery saver, or if the phone has blur turned off, it falls back to a solid dark plate.
 */
class PanelActivity : Activity(), PanelHost {

    private lateinit var prefs: Prefs
    private lateinit var ui: PanelUi
    private val main = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable { override fun run() { ui.refresh(); main.postDelayed(this, 5_000) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Crash.install(this)
        current = WeakReference(this)
        prefs = Prefs(this)
        val left = prefs.tabLeft
        val offset = intent.getIntExtra(EXTRA_OFFSET_DP, 10)

        window.apply {
            setLayout(dp(if (resources.configuration.smallestScreenWidthDp >= 600) 330 else 304), WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity((if (left) Gravity.START else Gravity.END) or Gravity.CENTER_VERTICAL)
            attributes = attributes.apply { x = dp(offset); dimAmount = 0f }
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }
        setFinishOnTouchOutside(true)

        ui = PanelUi(this, prefs)
        setContentView(ui.root)
        // Blur needs the window's decor view, which exists only after setContentView.
        applyGlass()
        ui.root.translationX = (if (left) -1 else 1) * dp(40).toFloat()
        ui.root.alpha = 0f
        ui.root.animate().translationX(0f).alpha(1f).setDuration(260).setInterpolator(OvershootInterpolator(1.1f)).start()
    }

    private fun applyGlass() {
        val blur = windowManager.isCrossWindowBlurEnabled && !getSystemService(PowerManager::class.java).isPowerSaveMode
        runCatching {
            if (blur) {
                window.setBackgroundDrawable(Ui.rimGlass(this, Color.parseColor("#99080B12")))
                window.setBackgroundBlurRadius(dp(30))
            } else {
                window.setBackgroundDrawable(Ui.rimGlass(this, Color.parseColor("#F2080B12")))
            }
        }.onFailure { window.setBackgroundDrawable(Ui.rimGlass(this, Color.parseColor("#F2080B12"))) }
    }

    override val ctx: Context get() = this
    override fun close() = finish()
    override fun fade(alpha: Float) { window.decorView.animate().alpha(alpha).setDuration(150).start() }
    override fun pickShortcut() = Shortcuts.pickApp(this)
    override fun withFocus(block: () -> Unit) = block()

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Android lets the focused app read the clipboard: quietly add what you copied to the shelf.
        if (hasFocus && ui.saveClipboard(quiet = true) && prefs.lastPage == 1) ui.show(1, 0)
    }

    override fun onResume() { super.onResume(); lastShownAt = System.currentTimeMillis(); main.post(ticker) }
    override fun onPause() { main.removeCallbacks(ticker); super.onPause() }
    /** Set while an app's shortcut picker is open, so the panel waits for its answer instead of closing. */
    var awaitingResult = false

    override fun onStop() { super.onStop(); if (!isChangingConfigurations && !awaitingResult) finish() }
    override fun onDestroy() { if (current?.get() === this) current = null; super.onDestroy() }

    @Deprecated("Activity result API is overkill for one call")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        awaitingResult = false
        if (Shortcuts.onResult(this, prefs, requestCode, resultCode, data)) ui.show(2, 0)
    }

    // ---- Horizontal swipe anywhere on the panel turns the page ----
    private var downX = 0f; private var downY = 0f; private var swiping = false

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; swiping = false }
            MotionEvent.ACTION_MOVE -> if (!swiping) {
                val dx = e.rawX - downX; val dy = e.rawY - downY
                if (abs(dx) > dp(28) && abs(dx) > abs(dy) * 1.5f) {
                    swiping = true
                    super.dispatchTouchEvent(MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL })
                }
            }
            MotionEvent.ACTION_UP -> if (swiping) { ui.swipe(if (e.rawX < downX) 1 else -1); swiping = false; return true }
        }
        return if (swiping) true else super.dispatchTouchEvent(e)
    }

    companion object {
        const val EXTRA_OFFSET_DP = "offset"
        private var current: WeakReference<PanelActivity>? = null
        /** When the panel window last actually appeared; the service uses it to detect ColorOS blocking it. */
        @Volatile var lastShownAt = 0L
        val isOpen get() = current?.get()?.isFinishing == false

        fun toggle(ctx: Context, offsetDp: Int) {
            current?.get()?.takeIf { !it.isFinishing }?.let { it.finish(); return }
            val i = Intent(ctx, PanelActivity::class.java).putExtra(EXTRA_OFFSET_DP, offsetDp)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            // Start through a PendingIntent that explicitly allows a start from the background (we hold
            // "display over other apps", which Android accepts for this); plain startActivity as a fallback.
            val sent = runCatching {
                val pi = android.app.PendingIntent.getActivity(ctx, 11, i, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
                val opts = android.app.ActivityOptions.makeBasic().apply {
                    if (android.os.Build.VERSION.SDK_INT >= 34) setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                }
                pi.send(ctx, 0, null, null, null, null, opts.toBundle())
            }.isSuccess
            if (!sent) runCatching { ctx.startActivity(i) }
        }

        fun close() { current?.get()?.finish() }
    }
}
