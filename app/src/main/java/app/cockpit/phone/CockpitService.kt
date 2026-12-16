package app.cockpit.phone

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import app.cockpit.phone.Ui.dp
import java.util.Calendar
import kotlin.math.abs

/**
 * Owns the overlay windows:
 *  - folded (cover screen): a thin glowing edge tab; swipe or tap it to open the panel
 *  - unfolded (inner screen): a slim docked column of lenses, like the laptop bar
 *  - the tab grows into a short pill for ~4 s on real events (charger in, earbuds, heat, alarm eve, 80%/20%)
 * Everything is event-driven; nothing polls while the screen is off.
 */
class CockpitService : Service() {

    private lateinit var wm: WindowManager
    private lateinit var prefs: Prefs
    private val main = Handler(Looper.getMainLooper())

    private var tab: FrameLayout? = null
    private var tabLp: WindowManager.LayoutParams? = null
    private var dock: View? = null
    private var pill: View? = null
    private var dockUi: DockUi? = null
    private var wasCharging: Boolean? = null
    private var lastPct = -1
    private var screenOn = true
    private var heat = Heat.COOL
    private var pulse: ValueAnimator? = null
    private var nudgeColor = 0
    private var nudgeUntil = 0L
    private var overlayPanel: View? = null

    // ---- Game sessions ----
    private lateinit var fg: Games.Foreground
    private var game: String? = null
    private var gameStart = 0L
    private var gameStartPct = 0
    private var gameCharged = false
    private var gameHeat = Heat.COOL
    private var screenOffAt = 0L
    private var heatDot: View? = null
    private val inGame get() = game != null
    private val gameTick = object : Runnable {
        override fun run() { pollGame(); if (screenOn) main.postDelayed(this, 5_000) }
    }
    private var overlayUi: PanelUi? = null

    private val unfolded get() = resources.configuration.smallestScreenWidthDp >= 600
    private val landscape get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false; screenOffAt = System.currentTimeMillis()
                    PanelActivity.close(); closeOverlayPanel(); stopPulse(); main.removeCallbacks(gameTick)
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenOn = true; tint(); dockUi?.refresh(); alarmEve()
                    // A game left behind a long screen-off is over; close its session quietly.
                    if (inGame && System.currentTimeMillis() - screenOffAt > 5 * 60_000) endGame(screenOffAt, announce = false)
                    main.removeCallbacks(gameTick); main.post(gameTick)
                }
                Intent.ACTION_USER_PRESENT -> { prefs.unlocks = prefs.unlocks + 1; alarmEve() }
                Intent.ACTION_BATTERY_CHANGED -> onBattery()
                Intent.ACTION_POWER_CONNECTED -> main.postDelayed({ chargerPill() }, 2_500)
                Intent.ACTION_POWER_DISCONNECTED -> onUnplug()
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    @Suppress("DEPRECATION")
                    val d: BluetoothDevice? = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    val audio = runCatching { d?.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO }.getOrDefault(false)
                    if (audio) main.postDelayed({ earbudsPill() }, 3_000)
                }
            }
        }
    }

    private val thermal = PowerManager.OnThermalStatusChangedListener { onHeat() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Crash.install(this)
        wm = getSystemService(WindowManager::class.java)
        prefs = Prefs(this)
        startForegroundNotice()
        registerReceiver(receiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_BATTERY_CHANGED); addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
        })
        getSystemService(PowerManager::class.java).addThermalStatusListener(mainExecutor, thermal)
        heat = Stats.heat(this)
        fg = Games.Foreground(this)
        main.post(gameTick)
        val b = Stats.battery(this)
        if (prefs.unplugAt == 0L && !b.charging) { prefs.unplugAt = System.currentTimeMillis(); prefs.unplugPct = b.pct }
        layoutForScreen()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_OPEN -> openPanel()
            ACTION_RELAYOUT -> layoutForScreen()
            ACTION_STOP -> { prefs.enabled = false; stopSelf() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        stopPulse()
        runCatching { unregisterReceiver(receiver) }
        runCatching { getSystemService(PowerManager::class.java).removeThermalStatusListener(thermal) }
        listOf(tab, dock, pill, overlayPanel, heatDot).forEach { remove(it) }
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        PanelActivity.close(); closeOverlayPanel() // fold/unfold and rotation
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

    private fun overlayParams(w: Int, h: Int, touchable: Boolean = true) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT,
    ).apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }

    private fun remove(v: View?) { v?.let { runCatching { wm.removeView(it) } } }

    private fun layoutForScreen() {
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        remove(tab); tab = null; tabLp = null
        remove(dock); dock = null; dockUi = null
        remove(pill); pill = null
        if (System.currentTimeMillis() < prefs.snoozeUntil) {
            main.postDelayed({ layoutForScreen() }, prefs.snoozeUntil - System.currentTimeMillis() + 500)
            return
        }
        if (unfolded && prefs.dockWhenUnfolded) showDock()
        else if (!(landscape && prefs.hideInLandscape)) showTab()
    }

    /**
     * Opens the panel as an overlay. It never takes focus, so the app behind keeps running
     * (videos and games don't pause). It only grabs focus for a moment when you tap "Save clipboard".
     */
    private fun openPanel() {
        if (overlayPanel != null) { closeOverlayPanel(); return }
        PanelActivity.close()
        showOverlayPanel()
    }

    private fun offsetDp() = if (dock != null) 64 else 12

    @SuppressLint("ClickableViewAccessibility")
    private fun showOverlayPanel() {
        val left = prefs.tabLeft
        lateinit var root: FrameLayout
        lateinit var lp: WindowManager.LayoutParams
        val host = object : PanelHost {
            override fun withFocus(block: () -> Unit) {
                lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                runCatching { wm.updateViewLayout(root, lp) }
                main.postDelayed({
                    block()
                    if (overlayPanel === root) {
                        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        runCatching { wm.updateViewLayout(root, lp) }
                    }
                }, 250)
            }
            override val ctx: Context get() = this@CockpitService
            override fun close() = closeOverlayPanel()
            override fun fade(alpha: Float) { root.animate().alpha(alpha).setDuration(150).start() }
            override fun pickShortcut() {
                closeOverlayPanel()
                startActivity(Intent(this@CockpitService, MainActivity::class.java).putExtra(MainActivity.EXTRA_PICK_SHORTCUT, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        val ui = PanelUi(host, prefs)
        root = object : FrameLayout(this) {
            private var downX = 0f; private var downY = 0f; private var swiping = false
            override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
                if (event.keyCode == android.view.KeyEvent.KEYCODE_BACK && event.action == android.view.KeyEvent.ACTION_UP) { closeOverlayPanel(); return true }
                return super.dispatchKeyEvent(event)
            }
            override fun dispatchTouchEvent(e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_OUTSIDE -> { closeOverlayPanel(); return true }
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
        }
        ui.root.background = Ui.rimGlass(this, Color.parseColor("#EB080B12"))
        root.addView(ui.root, FrameLayout.LayoutParams(dp(if (unfolded) 330 else 304), FrameLayout.LayoutParams.WRAP_CONTENT))
        lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = (if (left) Gravity.START else Gravity.END) or Gravity.CENTER_VERTICAL
            x = dp(offsetDp())
        }
        runCatching { wm.addView(root, lp) }.onFailure { Crash.note(this, "Overlay panel failed: $it"); return }
        overlayPanel = root; overlayUi = ui
        ui.root.translationX = (if (left) -1 else 1) * dp(40).toFloat(); ui.root.alpha = 0f
        ui.root.animate().translationX(0f).alpha(1f).setDuration(260).setInterpolator(OvershootInterpolator(1.1f)).start()
        val tick = object : Runnable { override fun run() { if (overlayUi === ui) { ui.refresh(); main.postDelayed(this, 5_000) } } }
        main.postDelayed(tick, 5_000)
    }

    private fun closeOverlayPanel() {
        val v = overlayPanel ?: return
        overlayPanel = null; overlayUi = null
        remove(v)
    }

    // ------------------------------------------------------------------ edge tab

    @SuppressLint("ClickableViewAccessibility")
    private fun showTab() {
        val left = prefs.tabLeft
        val frame = FrameLayout(this)
        val bar = View(this).apply { elevation = dp(6).toFloat() }
        frame.addView(bar, FrameLayout.LayoutParams(dp(5), dp(64), (if (left) Gravity.START else Gravity.END) or Gravity.CENTER_VERTICAL).apply {
            marginStart = dp(3); marginEnd = dp(3)
        })
        frame.contentDescription = "Open Cockpit"
        val lp = overlayParams(dp(22), dp(72)).apply {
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
                        if (inward && abs(dx) > abs(dy)) { openPanel(); downX = Float.MAX_VALUE / 2 }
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
        tab = frame; tabLp = lp
        tint()
    }

    /**
     * Heat shows as colour: the tab is cyan when cool, amber when the phone may slow down,
     * rose with a gentle pulse when it's throttling. Short-lived nudges (80% green, 20% amber)
     * and the alarm-eve violet only show when the phone is cool.
     */
    private fun tint() {
        val now = System.currentTimeMillis()
        val c = when {
            heat == Heat.HOT -> Ui.ROSE
            heat == Heat.WARM -> Ui.AMBER
            now < nudgeUntil -> nudgeColor
            isAlarmEve() -> Ui.VIOLET
            else -> Ui.CYAN
        }
        (tab?.getChildAt(0))?.let { v ->
            v.background = Ui.lens(this, 3, c, Color.TRANSPARENT)
            v.outlineAmbientShadowColor = c; v.outlineSpotShadowColor = c
            if (heat == Heat.HOT && screenOn) startPulse(v) else stopPulse()
        }
        if (now < nudgeUntil) main.postDelayed({ tint() }, nudgeUntil - now + 100)
    }

    private fun startPulse(v: View) {
        if (pulse != null) return
        pulse = ValueAnimator.ofFloat(1f, 0.45f).apply {
            duration = 1_400; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE
            addUpdateListener { v.alpha = it.animatedValue as Float }
            start()
        }
    }

    private fun stopPulse() { pulse?.cancel(); pulse = null; tab?.getChildAt(0)?.alpha = 1f }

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

    // ------------------------------------------------------------------ the tab grows into a pill

    private fun showPill(icon: String, text: String, sub: String, color: Int, evenInGame: Boolean = false) {
        if (inGame && !evenInGame) return
        if (!screenOn || PanelActivity.isOpen || overlayPanel != null) return
        remove(pill)
        val left = prefs.tabLeft
        val ui = Ui.row(this, 8).apply {
            background = Ui.lens(this@CockpitService, 16, Color.parseColor("#EB05060A"), Ui.alpha(color, 0x8C))
            setPadding(dp(12), dp(7), dp(12), dp(7))
            elevation = dp(8).toFloat()
            outlineSpotShadowColor = color
            if (icon.isNotEmpty()) addView(Ui.text(context, icon, 13f, color))
            addView(Ui.text(context, text, 12.5f).apply { maxLines = 1; maxWidth = dp(220); ellipsize = android.text.TextUtils.TruncateAt.END })
            if (sub.isNotEmpty()) addView(Ui.cap(context, sub, color))
            setOnClickListener { remove(pill); pill = null; openPanel() }
        }
        val lp = overlayParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT).apply {
            if (tab != null) {
                gravity = Gravity.TOP or if (left) Gravity.START else Gravity.END
                x = dp(16)
                y = (tabLp?.y ?: 0) + dp(36) - dp(17)
            } else if (dock != null) {
                gravity = Gravity.TOP or if (left) Gravity.START else Gravity.END
                x = dp(60); y = dp(90)
            } else {
                gravity = Gravity.CENTER_VERTICAL or if (left) Gravity.START else Gravity.END
                x = dp(16)
            }
        }
        runCatching { wm.addView(ui, lp) }
        pill = ui
        // Grow out of the tab: scale from the edge it's attached to.
        ui.post {
            ui.pivotX = if (left) 0f else ui.width.toFloat()
            ui.scaleX = 0.08f; ui.alpha = 0f
            ui.animate().scaleX(1f).alpha(1f).setDuration(320).setInterpolator(OvershootInterpolator(1.4f)).start()
        }
        main.postDelayed({
            ui.animate().scaleX(0.08f).alpha(0f).setDuration(220).withEndAction { if (pill === ui) { remove(ui); pill = null } }.start()
        }, 4_000)
    }

    private fun chargerPill() {
        val b = Stats.battery(this)
        if (!b.charging) return
        val main = (if (b.watts > 0) "${b.watts} W · " else "") + "${b.pct}%"
        val sub = if (b.fullInMs > 0) "FULL " + Stats.clock(System.currentTimeMillis() + b.fullInMs) else ""
        showPill("⚡", main, sub, Ui.CYAN)
    }

    private fun earbudsPill() {
        val (name, lvl) = Stats.earbudsInfo(this) ?: return
        showPill("🎧", name, lvl?.let { "$it%" } ?: "CONNECTED", Ui.CYAN)
    }

    private fun onHeat() {
        val h = Stats.heat(this)
        if (h == heat) return
        val rising = h.ordinal > heat.ordinal
        heat = h
        tint(); dockUi?.refresh()
        if (inGame && h.ordinal > gameHeat.ordinal) gameHeat = h
        if (rising && h != Heat.COOL) { if (inGame) showHeatDot(h.color) else showPill("●", h.label, h.note.uppercase(), h.color) }
    }

    // ------------------------------------------------------------------ games

    private fun pollGame() {
        val pkg = fg.poll()
        val isGame = pkg != null && Games.isGame(this, pkg)
        when {
            isGame && game == null -> startGame(pkg!!)
            isGame && pkg != game -> { endGame(System.currentTimeMillis(), announce = false); startGame(pkg!!) }
            !isGame && game != null && pkg != null -> endGame(System.currentTimeMillis(), announce = true)
        }
        if (inGame) Stats.battery(this).let { if (it.charging) gameCharged = true }
    }

    private fun startGame(pkg: String) {
        game = pkg; gameStart = System.currentTimeMillis()
        val b = Stats.battery(this)
        gameStartPct = b.pct; gameCharged = b.charging; gameHeat = Stats.heat(this, b.tempC)
        remove(pill); pill = null
    }

    /** Ends the session; when [announce], the tab shows a short summary: time played, battery used, heat. */
    private fun endGame(at: Long, announce: Boolean) {
        val pkg = game ?: return
        game = null
        val ms = at - gameStart
        if (ms < 2 * 60_000) return
        val b = Stats.battery(this)
        val used = (gameStartPct - b.pct).coerceAtLeast(0)
        Games.record(prefs, Games.Session(pkg, gameStart, ms, used, gameCharged, gameHeat))
        if (!announce) return
        val heatWord = when (gameHeat) { Heat.COOL -> "STAYED COOL"; Heat.WARM -> "GOT WARM"; Heat.HOT -> "GOT HOT" }
        val batt = if (gameCharged) "CHARGING" else "$used%"
        main.postDelayed({
            showPill("🎮", "${Actions.label(this, pkg).take(16)} · ${Stats.dur(ms)}", "$batt · $heatWord", gameHeat.color)
        }, 600)
    }

    /** Mid-game heat warning: a small glowing dot at the edge for 3 s. No text, no touch, nothing to dismiss. */
    private fun showHeatDot(color: Int) {
        if (!screenOn) return
        remove(heatDot)
        val v = View(this).apply {
            background = Ui.circle(context, color, Color.TRANSPARENT)
            elevation = dp(8).toFloat(); outlineSpotShadowColor = color; outlineAmbientShadowColor = color
        }
        val lp = overlayParams(dp(12), dp(12), touchable = false).apply {
            gravity = Gravity.CENTER_VERTICAL or if (prefs.tabLeft) Gravity.START else Gravity.END
            x = dp(6)
        }
        runCatching { wm.addView(v, lp) }
        heatDot = v
        val anim = ValueAnimator.ofFloat(1f, 0.35f).apply {
            duration = 600; repeatMode = ValueAnimator.REVERSE; repeatCount = 4
            addUpdateListener { v.alpha = it.animatedValue as Float }
            start()
        }
        main.postDelayed({ anim.cancel(); if (heatDot === v) { remove(v); heatDot = null } }, 3_200)
    }

    private fun isAlarmEve(): Boolean {
        val at = Stats.nextAlarmAt(this) ?: return false
        val inMs = at - System.currentTimeMillis()
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return inMs in 0..12 * 3_600_000L && (hour >= 19 || hour < 4)
    }

    /** The night before an alarm: once per alarm, the tab shows the wake time and how long until it. */
    private fun alarmEve() {
        if (!isAlarmEve()) return
        val at = Stats.nextAlarmAt(this) ?: return
        tint()
        if (!prefs.once("eve", at.toString())) return
        val left = at - System.currentTimeMillis()
        showPill("☾", Stats.clock(at), "IN ${left / 3_600_000}H ${(left / 60_000) % 60}M", Ui.VIOLET)
    }

    private fun onUnplug() {
        val b = Stats.battery(this)
        prefs.unplugAt = System.currentTimeMillis(); prefs.unplugPct = b.pct; prefs.unlocks = 0
    }

    private fun nudge(color: Int) { nudgeColor = color; nudgeUntil = System.currentTimeMillis() + 90_000; tint() }

    private fun onBattery() {
        val b = Stats.battery(this)
        if (b.pct != lastPct) prefs.addSample(b.pct)
        if (wasCharging == true && !b.charging) onUnplug()
        // Gentle 80% nudge, once per charge: soft green glow and a short pill, no notification.
        if (b.charging && prefs.nudge80 && b.pct >= 80 && lastPct in 0..79 && prefs.once("n80", prefs.unplugAt.toString())) {
            nudge(Ui.GREEN); showPill("●", "80%", "UNPLUG TO PROTECT BATTERY", Ui.GREEN)
        }
        if (!b.charging && b.pct <= 20 && lastPct > 20 && prefs.once("n20", prefs.unplugAt.toString())) {
            nudge(Ui.AMBER); showPill("●", "${b.pct}%", "PLUG IN SOON", Ui.AMBER)
        }
        wasCharging = b.charging; lastPct = b.pct
        val h = Stats.heat(this, b.tempC)
        if (h != heat) onHeat()
        RingsWidget.updateAll(this)
        if (screenOn) dockUi?.refresh()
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
