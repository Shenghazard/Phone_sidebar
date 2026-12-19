package app.cockpit.phone

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.hardware.display.DisplayManager
import android.net.Uri
import android.provider.Settings
import android.view.Display
import android.widget.Toast
import org.lsposed.hiddenapibypass.HiddenApiBypass

/** Everything the panel can do. Each action is a plain Android intent or API; nothing runs in the background. */
enum class OpenMode(val label: String, val hint: String, val glyph: String) {
    FLOAT("Float", "small window over this app", "▣"),
    SPLIT("Split", "half screen beside this app", "◧"),
    FULL("Full screen", "like before", "▢"),
}

object Actions {

    private const val CLAUDE_PKG = "com.anthropic.claude"

    fun label(ctx: Context, pkg: String): String = runCatching {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg.substringAfterLast('.'))

    fun icon(ctx: Context, pkg: String): Drawable? = runCatching { ctx.packageManager.getApplicationIcon(pkg) }.getOrNull()

    fun launch(ctx: Context, pkg: String): Boolean {
        val i = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { ctx.startActivity(i); true }.getOrDefault(false)
    }

    /**
     * Opens [pkg] as a floating window, half-screen beside the current app, or full screen.
     * Float and Split ask Android for a freeform window with set bounds. That call is hidden from apps, so it goes
     * through HiddenApiBypass. ColorOS may ignore it; then the app simply opens full screen.
     */
    fun open(ctx: Context, pkg: String, mode: OpenMode, tabLeft: Boolean): Boolean {
        if (mode == OpenMode.FULL) return launch(ctx, pkg)
        val i = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opts = ActivityOptions.makeBasic().setLaunchBounds(bounds(ctx, mode, tabLeft))
        runCatching { HiddenApiBypass.invoke(ActivityOptions::class.java, opts, "setLaunchWindowingMode", WINDOWING_MODE_FREEFORM) }
            .onFailure { Crash.note(ctx, "Freeform mode refused: $it") }
        return runCatching { ctx.startActivity(i, opts.toBundle()); true }
            .recoverCatching { e -> Crash.note(ctx, "${mode.label} launch refused: $e"); ctx.startActivity(i); true }
            .getOrDefault(false)
    }

    private const val WINDOWING_MODE_FREEFORM = 5

    /** Float: a phone-sized window away from the tab. Split: the half of the screen on the tab's side. */
    private fun bounds(ctx: Context, mode: OpenMode, tabLeft: Boolean): Rect {
        val d = ctx.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val m = android.util.DisplayMetrics().also { @Suppress("DEPRECATION") d.getRealMetrics(it) }
        val w = m.widthPixels; val h = m.heightPixels
        val top = (32 * m.density).toInt()
        return if (mode == OpenMode.SPLIT) {
            if (tabLeft) Rect(0, top, w / 2, h) else Rect(w / 2, top, w, h)
        } else {
            val unfolded = w > h * 0.75f
            val fw = (w * if (unfolded) 0.46f else 0.78f).toInt()
            val fh = (h * if (unfolded) 0.62f else 0.5f).toInt()
            val gap = (24 * m.density).toInt()
            val left = if (tabLeft) w - fw - gap else gap
            Rect(left, h / 6, left + fw, h / 6 + fh)
        }
    }

    fun askClaude(ctx: Context, text: String? = null) {
        val pm = ctx.packageManager
        val app = pm.getLaunchIntentForPackage(CLAUDE_PKG)
        val i = when {
            text != null && app != null -> Intent(Intent.ACTION_SEND).setPackage(CLAUDE_PKG).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            app != null -> app
            else -> Intent(Intent.ACTION_VIEW, Uri.parse("https://claude.ai/new"))
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(i) }.onFailure {
            // Share target missing in this Claude version: open the app and leave the text on the clipboard.
            app?.let { a -> ctx.startActivity(a.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    fun shareImageToClaude(ctx: Context, uri: Uri) {
        val i = Intent(Intent.ACTION_SEND).setType("image/*").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (ctx.packageManager.getLaunchIntentForPackage(CLAUDE_PKG) != null) i.setPackage(CLAUDE_PKG)
        runCatching { ctx.startActivity(if (i.`package` == null) Intent.createChooser(i, "Send to").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else i) }
    }

    fun bluetooth(ctx: Context) = start(ctx, Intent(Settings.ACTION_BLUETOOTH_SETTINGS))

    // ---- Settings shortcuts used by setup ----
    fun overlaySettings(ctx: Context) = start(ctx, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
    fun usageSettings(ctx: Context) = start(ctx, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
    fun appDetails(ctx: Context) = start(ctx, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))

    @Suppress("BatteryLife")
    fun askIgnoreBatteryOptimisation(ctx: Context) =
        start(ctx, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))

    /** ColorOS keeps its auto-launch list in different places across versions; try each, fall back to app info. */
    fun colorOsAutoLaunch(ctx: Context) {
        val candidates = listOf(
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.oplus.safecenter", "com.oplus.safecenter.startupapp.view.StartupAppListActivity"),
            ComponentName("com.coloros.oppoguardelf", "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity"),
        )
        for (c in candidates) {
            val i = Intent().setComponent(c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { ctx.startActivity(i); true }.getOrDefault(false)) return
        }
        appDetails(ctx)
    }

    fun start(ctx: Context, i: Intent) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(i, ActivityOptions.makeBasic().toBundle()) }
            .onFailure { toast(ctx, "Couldn't open that setting on this phone") }
    }

    fun toast(ctx: Context, s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()
}
