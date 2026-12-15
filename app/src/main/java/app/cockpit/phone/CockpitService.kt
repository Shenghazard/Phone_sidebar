package app.cockpit.phone

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.session.MediaSessionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import app.cockpit.phone.Ui.dp
import kotlin.math.abs

/**
 * Owns the overlay windows:
 *  - folded (cover screen): a thin glowing edge tab; swipe or tap it to open the panel
 *  - unfolded (inner screen): a slim docked column of lenses, like the laptop bar
 *  - a short-lived live pill at the top when the song changes or charging starts
 * It refreshes nothing while the screen is off or nothing is visible.
 */
class CockpitService : Service() {

    private lateinit var wm: WindowManager
    private lateinit var prefs: Prefs
    private val main = Handler(Looper.getMainLooper())

    private var tab: View? = null
    private var dock: View? = null
    private var panel: View? = null
    private var pill: View? = null
    private var panelUi: PanelUi? = null
    private var dockUi: DockUi? = null
    private var mediaListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var lastTrack: String? = null
    private var wasCharging: Boolean? = null
    private var screenOn = true

    private val unfolded get() = resources.configuration.smallestScreenWidthDp >= 600
    private val landscape get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> { screenOn = false; closePanel() }
                Intent.ACTION_SCREEN_ON -> { screenOn = true; refreshVisible() }
                Intent.ACTION_BATTERY_CHANGED -> onBattery()
            }
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            refreshVisible()
            main.postDelayed(this, if (panel != null) 5_000 else 30_000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WindowManager::class.java)
        prefs = Prefs(this)
        startForegroundNotice()
        registerReceiver(receiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_BATTERY_CHANGED)
        })
        mediaListener = Media.listen(this) { main.post { onMedia() } }
        layoutForScreen()
        main.postDelayed(ticker, 30_000)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_OPEN -> openPanel()
            ACTION_RELAYOUT -> { closePanel(); layoutForScreen() }
            ACTION_STOP -> { prefs.enabled = false; stopSelf() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(receiver) }
        Media.stop(this, mediaListener)
        listOf(tab, dock, panel, pill).forEach { v -> v?.let { runCatching { wm.removeView(it) } } }
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Fold/unfold and rotation both land here.
        closePanel()
        layoutForScreen()
    }

    // ------------------------------------------------------------------ notification

    private fun startForegroundNotice() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Cockpit tab", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Keeps the edge tab running. Android needs this; you can hide it in notification settings."
            setShowBadge(false)
        })
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val hide = PendingIntent.getService(this, 1, Intent(this, CockpitService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Cockpit tab is on")
            .setContentText("Tap for settings")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Turn off", hide).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
    }

    // ------------------------------------------------------------------ layout

    private fun overlayParams(w: Int, h: Int, focusable: Boolean = false) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        (if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }

    private fun remove(v: View?) { v?.let { runCatching { wm.removeView(it) } } }

    private fun layoutForScreen() {
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        remove(tab); tab = null
        remove(dock); dock = null; dockUi = null
        if (System.currentTimeMillis() < prefs.snoozeUntil) {
            main.postDelayed({ layoutForScreen() }, prefs.snoozeUntil - System.currentTimeMillis() + 500)
            return
        }
        if (unfolded && prefs.dockWhenUnfolded) showDock()
        else if (!(landscape && prefs.hideInLandscape)) showTab()
    }

    // ------------------------------------------------------------------ edge tab

    @SuppressLint("ClickableViewAccessibility")
    private fun showTab() {
        val left = prefs.tabLeft
        val touchW = dp(22); val h = dp(72)
        val frame = FrameLayout(this)
        val bar = View(this).apply {
            background = Ui.lens(this@CockpitService, 3, Ui.CYAN, Color.TRANSPARENT)
            elevation = dp(6).toFloat()
            outlineAmbientShadowColor = Ui.CYAN; outlineSpotShadowColor = Ui.CYAN
        }
        frame.addView(bar, FrameLayout.LayoutParams(dp(5), dp(64), (if (left) Gravity.START else Gravity.END) or Gravity.CENTER_VERTICAL).apply {
            marginStart = dp(3); marginEnd = dp(3)
        })
        frame.contentDescription = "Open Cockpit"
        val lp = overlayParams(touchW, h).apply {
            gravity = Gravity.TOP or if (left) Gravity.START else Gravity.END
            y = (resources.displayMetrics.heightPixels * prefs.tabY).toInt()
        }

        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f; var downY = 0f; var startY = 0; var moved = false; var dragging = false
        val longPress = Runnable {
            frame.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            dragging = true // long-press then drag moves the tab up/down
        }
        frame.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startY = lp.y; moved = false; dragging = false
                    main.postDelayed(longPress, 450)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (dragging) {
                        lp.y = (startY + dy).toInt(); runCatching { wm.updateViewLayout(frame, lp) }
                    } else if (abs(dx) > slop || abs(dy) > slop) {
                        main.removeCallbacks(longPress); moved = true
                        val inward = if (left) dx > dp(24) else dx < -dp(24)
                        if (inward && abs(dx) > abs(dy)) { openPanel(); moved = true; downX = Float.MAX_VALUE / 2 }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(longPress)
                    if (dragging) prefs.tabY = lp.y.toFloat() / resources.displayMetrics.heightPixels
                    else if (!moved) openPanel()
                }
                MotionEvent.ACTION_CANCEL -> main.removeCallbacks(longPress)
            }
            true
        }
        runCatching { wm.addView(frame, lp) }
        tab = frame
        tint()
    }

    /** Tab colour reflects what's going on: cyan normally, amber when hot, rose when low. */
    private fun tint() {
        val b = Stats.battery(this)
        val c = when {
            b.pct <= 15 && !b.charging -> Ui.ROSE
            b.tempC >= 42f -> Ui.AMBER
            else -> Ui.CYAN
        }
        ((tab as? FrameLayout)?.getChildAt(0))?.let { v ->
            v.background = Ui.lens(this, 3, c, Color.TRANSPARENT)
            v.outlineAmbientShadowColor = c; v.outlineSpotShadowColor = c
        }
    }

    // ------------------------------------------------------------------ docked column (unfolded)

    private fun showDock() {
        val ui = DockUi(this, prefs,
            onOpenPanel = { openPanel() },
            onCollapse = {
                prefs.dockWhenUnfolded = false
                layoutForScreen()
                Actions.toast(this, "Docked bar off. Turn it back on in the Cockpit app.")
            })
        val lp = overlayParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_VERTICAL or if (prefs.tabLeft) Gravity.START else Gravity.END
            x = dp(6)
        }
        runCatching { wm.addView(ui.root, lp) }
        dock = ui.root; dockUi = ui
        ui.refresh()
    }

    // ------------------------------------------------------------------ panel

    @SuppressLint("ClickableViewAccessibility")
    fun openPanel() {
        if (panel != null) { closePanel(); return }
        tryGrabClipboard()
        val ui = PanelUi(this, prefs, unfolded, onClose = { closePanel() }, onDragStart = { panel?.alpha = 0.35f })
        val root = object : FrameLayout(this) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) { closePanel(); return true }
                return super.dispatchKeyEvent(event)
            }
        }
        root.addView(ui.root, FrameLayout.LayoutParams(dp(if (unfolded) 300 else 292), FrameLayout.LayoutParams.WRAP_CONTENT))
        root.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) closePanel(); false }
        val left = prefs.tabLeft
        val lp = overlayParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, focusable = true).apply {
            gravity = (if (left) Gravity.START else Gravity.END) or Gravity.CENTER_VERTICAL
            x = if (unfolded && dock != null) dp(64) else dp(10)
            dimAmount = 0f
            if (wm.isCrossWindowBlurEnabled) {
                flags = flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                blurBehindRadius = dp(18)
            }
        }
        runCatching { wm.addView(root, lp) }
        panel = root; panelUi = ui
        ui.refresh()
        // Spring in from the edge, like the laptop panel.
        ui.root.translationX = (if (left) -1 else 1) * dp(40).toFloat()
        ui.root.alpha = 0f
        ui.root.animate().translationX(0f).alpha(1f).setDuration(260).setInterpolator(OvershootInterpolator(1.1f)).start()
        main.removeCallbacks(ticker); main.postDelayed(ticker, 5_000)
    }

    fun closePanel() {
        val p = panel ?: return
        panel = null; panelUi = null
        remove(p)
    }

    /** Android only lets the focused app read the clipboard; the panel window is focused right now, so try. */
    private fun tryGrabClipboard() {
        main.postDelayed({
            runCatching {
                val cm = getSystemService(ClipboardManager::class.java)
                val clip: ClipData = cm.primaryClip ?: return@runCatching
                val t = clip.getItemAt(0)?.coerceToText(this)?.toString()
                if (!t.isNullOrBlank() && t.length < 5_000) { prefs.addClip(t.trim(), null); panelUi?.refreshShelf() }
            }
        }, 150)
    }

    // ------------------------------------------------------------------ live pill

    private fun showPill(text: String, sub: String, color: Int) {
        if (!screenOn) return
        remove(pill)
        val ui = Ui.row(this, 8).apply {
            background = Ui.lens(this@CockpitService, 14, Color.BLACK, (color and 0x00FFFFFF) or 0x80000000.toInt())
            setPadding(dp(10), dp(6), dp(12), dp(6))
            addView(View(context).apply { background = Ui.circle(context, color, Color.TRANSPARENT) }, LinearLayout.LayoutParams(dp(7), dp(7)))
            addView(Ui.text(context, text, 12f).apply { maxLines = 1; maxWidth = dp(190); ellipsize = android.text.TextUtils.TruncateAt.END })
            if (sub.isNotEmpty()) addView(Ui.cap(context, sub, color))
            setOnClickListener { remove(pill); pill = null; openPanel() }
        }
        val lp = overlayParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(40)
        }
        runCatching { wm.addView(ui, lp) }
        pill = ui
        ui.scaleX = 0.6f; ui.alpha = 0f
        ui.animate().scaleX(1f).alpha(1f).setDuration(240).setInterpolator(OvershootInterpolator()).start()
        main.postDelayed({
            ui.animate().alpha(0f).scaleX(0.7f).setDuration(200).withEndAction { if (pill === ui) { remove(ui); pill = null } }.start()
        }, 4_000)
    }

    private fun onMedia() {
        val now = Media.current(this)
        val key = now?.takeIf { it.playing }?.let { it.title + it.artist }
        if (key != null && key != lastTrack && !landscape) showPill(now.title, now.artist.take(18), Ui.CYAN)
        lastTrack = key
        panelUi?.refreshMedia(); dockUi?.refresh()
    }

    private fun onBattery() {
        val b = Stats.battery(this)
        if (wasCharging == false && b.charging && !landscape) showPill("Charging ${b.pct}%", if (b.watts > 0) "${b.watts} W" else "", Ui.CYAN)
        wasCharging = b.charging
        tint()
        RingsWidget.updateAll(this)
        if (screenOn) { panelUi?.refreshStats(); dockUi?.refresh() }
    }

    private fun refreshVisible() {
        if (!screenOn) return
        panelUi?.refreshStats(); dockUi?.refresh()
    }

    companion object {
        const val CH = "cockpit"
        const val ACTION_OPEN = "app.cockpit.phone.OPEN"
        const val ACTION_RELAYOUT = "app.cockpit.phone.RELAYOUT"
        const val ACTION_STOP = "app.cockpit.phone.STOP"

        fun start(ctx: Context, action: String? = null) {
            if (!Settings.canDrawOverlays(ctx)) return
            ctx.startForegroundService(Intent(ctx, CockpitService::class.java).setAction(action))
        }
    }
}
