package app.cockpit.phone

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import app.cockpit.phone.Ui.dp

/**
 * Setup screen: walks through the switches ColorOS needs so the tab survives,
 * plus pinned apps and a few preferences. Re-checks everything each time you come back.
 */
class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var list: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Crash.install(this)
        prefs = Prefs(this)
        if (intent?.getBooleanExtra(EXTRA_PICK_SHORTCUT, false) == true) Shortcuts.pickApp(this)
        list = Ui.col(this, 12).apply { setPadding(dp(20), dp(28), dp(20), dp(40)) }
        setContentView(ScrollView(this).apply { addView(list); isFillViewport = true })
    }

    override fun onResume() {
        super.onResume()
        build()
        if (prefs.enabled) CockpitService.start(this)
    }

    private fun build() {
        list.removeAllViews()
        list.addView(Ui.cap(this, "Cockpit · Find N6", Ui.CYAN))
        list.addView(Ui.text(this, "Set up your edge tab", 26f, light = true))

        val pm = getSystemService(PowerManager::class.java)
        val steps = listOf(
            Step("Show over other apps", "Needed for the edge tab and panel.", Settings.canDrawOverlays(this)) { Actions.overlaySettings(this) },
            Step("Notifications", "Android needs one quiet notification to keep the tab alive.",
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            },
            Step("Don't optimise battery", "Stops ColorOS putting the tab to sleep.", pm.isIgnoringBatteryOptimizations(packageName)) {
                Actions.askIgnoreBatteryOptimisation(this)
            },
            Step("Allow auto launch", "ColorOS: turn Cockpit on in Auto launch, then in App info > Battery pick “Allow background activity”. Can't be checked automatically.", null) {
                Actions.colorOsAutoLaunch(this)
            },
            Step("Screen time", "Usage access, used only on this phone.", Stats.hasUsageAccess(this)) { Actions.usageSettings(this) },
            Step("Screenshots on the shelf", "Photo access, to show today's screenshots.",
                checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.READ_MEDIA_IMAGES), 2)
            },
            Step("Earbud battery", "Nearby devices access, to read your earbuds' battery.",
                checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 3)
            },
        )
        steps.forEach { list.addView(stepRow(it)) }
        list.addView(Ui.text(this, "Tip: in Recents, pull down on Cockpit (or tap its menu) and choose Lock, so clearing Recents doesn't close it.", 12f, Ui.MUTED))

        list.addView(Ui.cap(this, "Tab"))
        list.addView(switchRow("Edge tab on", prefs.enabled) {
            prefs.enabled = it
            if (it) CockpitService.start(this) else stopService(Intent(this, CockpitService::class.java))
        })
        list.addView(switchRow("Tab on the left edge", prefs.tabLeft) { prefs.tabLeft = it; relayout() })
        list.addView(switchRow("Docked bar when unfolded", prefs.dockWhenUnfolded) { prefs.dockWhenUnfolded = it; relayout() })
        list.addView(switchRow("Gentle glow at 80% while charging", prefs.nudge80) { prefs.nudge80 = it })
        list.addView(switchRow("Hide tab in landscape (videos, games)", prefs.hideInLandscape) { prefs.hideInLandscape = it; relayout() })
        list.addView(button("Hide the tab for 1 hour") {
            prefs.snoozeUntil = System.currentTimeMillis() + 3_600_000; relayout(); Actions.toast(this, "Back in an hour")
        })
        list.addView(Ui.text(this, "Swipe or tap the tab to open the panel. Long-press it, then drag, to move it.", 12f, Ui.MUTED))

        list.addView(Ui.cap(this, "Pinned apps (${prefs.pins.size}/${Prefs.MAX_PINS})"))
        list.addView(pinsEditor())

        list.addView(Ui.cap(this, "Panel style"))
        list.addView(switchRow("Frosted glass panel (turn off if the panel won't open)", !prefs.overlayPanel) { prefs.overlayPanel = !it })
        list.addView(button("Open the panel now") { CockpitService.start(this, CockpitService.ACTION_OPEN) })

        Crash.last(this)?.let { err ->
            list.addView(Ui.cap(this, "Last problem", Ui.AMBER))
            list.addView(Ui.text(this, err.take(1_200), 11f, Ui.MUTED, mono = true).apply {
                background = Ui.lens(this@MainActivity, 12)
                setPadding(dp(10), dp(10), dp(10), dp(10))
                setTextIsSelectable(true)
            })
            list.addView(Ui.row(this, 10).apply {
                addView(button("Copy") {
                    getSystemService(android.content.ClipboardManager::class.java)
                        .setPrimaryClip(android.content.ClipData.newPlainText("Cockpit error", err))
                    Actions.toast(this@MainActivity, "Copied. Paste it to Claude.")
                })
                addView(button("Clear") { Crash.clear(this@MainActivity); build() })
            })
        }
    }

    @Deprecated("one call")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        Shortcuts.onResult(this, prefs, requestCode, resultCode, data)
    }

    companion object { const val EXTRA_PICK_SHORTCUT = "pickShortcut" }

    private fun relayout() = CockpitService.start(this, CockpitService.ACTION_RELAYOUT)

    private data class Step(val title: String, val why: String, val done: Boolean?, val fix: () -> Unit)

    private fun stepRow(s: Step) = Ui.row(this, 12).apply {
        background = Ui.lens(this@MainActivity, 16)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        val color = when (s.done) { true -> Ui.CYAN; false -> Ui.AMBER; null -> Ui.MUTED }
        addView(View(context).apply { background = Ui.circle(context, color, Color.TRANSPARENT) }, LinearLayout.LayoutParams(dp(9), dp(9)))
        addView(Ui.col(context, 3).apply {
            addView(Ui.text(context, s.title, 15f))
            addView(Ui.text(context, s.why, 12f, Ui.MUTED))
        }, Ui.weighted())
        addView(Ui.cap(context, if (s.done == true) "Done" else "Open", if (s.done == true) Ui.CYAN else Ui.TEXT))
        setOnClickListener { s.fix() }
    }

    private fun switchRow(label: String, on: Boolean, change: (Boolean) -> Unit) = Ui.row(this, 12).apply {
        setPadding(dp(4), dp(4), dp(4), dp(4))
        addView(Ui.text(context, label, 14f), Ui.weighted())
        addView(Switch(context).apply { isChecked = on; setOnCheckedChangeListener { _, v -> change(v) } })
    }

    private fun button(label: String, click: () -> Unit) = Ui.text(this, label, 14f).apply {
        background = Ui.lens(this@MainActivity, 20)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        setOnClickListener { click() }
    }

    private fun pinsEditor(): View = Ui.col(this, 8).apply {
        prefs.pins.forEach { pkg ->
            addView(Ui.row(context, 12).apply {
                addView(ImageView(context).apply { setImageDrawable(Actions.icon(context, pkg)) }, LinearLayout.LayoutParams(dp(30), dp(30)))
                addView(Ui.text(context, Actions.label(context, pkg), 14f), Ui.weighted())
                addView(Ui.cap(context, "Remove", Ui.ROSE).apply {
                    setOnClickListener { prefs.pins = prefs.pins - pkg; build(); relayout() }
                })
            })
        }
        if (prefs.pins.size < Prefs.MAX_PINS) addView(button("+ Pin an app") { pickApp() })
    }

    private fun pickApp() {
        val pm = packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName }.distinct()
            .filter { it != packageName && it !in prefs.pins }
            .map { it to Actions.label(this, it) }
            .sortedBy { it.second.lowercase() }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Pin an app")
            .setItems(apps.map { it.second }.toTypedArray()) { _, i ->
                prefs.pins = prefs.pins + apps[i].first; build(); relayout()
            }
            .show()
    }

    @Suppress("unused")
    private val gravity = Gravity.CENTER
}
