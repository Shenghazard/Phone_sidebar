package app.cockpit.phone

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast

/** Everything the panel can do. Each action is a plain Android intent or API; nothing runs in the background. */
object Actions {

    private const val CLAUDE_PKG = "com.anthropic.claude"

    fun label(ctx: Context, pkg: String): String = runCatching {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg.substringAfterLast('.'))

    fun icon(ctx: Context, pkg: String): Drawable? = runCatching { ctx.packageManager.getApplicationIcon(pkg) }.getOrNull()

    fun launch(ctx: Context, pkg: String, adjacent: Boolean = false): Boolean {
        val i = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (adjacent) i.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        return runCatching { ctx.startActivity(i); true }.getOrDefault(false)
    }

    /** Open two apps side by side. Android 12L+ puts the second one in the other half of the screen. */
    fun openPair(ctx: Context, a: String, b: String) {
        if (!launch(ctx, a)) { toast(ctx, "${label(ctx, a)} is not installed"); return }
        Handler(Looper.getMainLooper()).postDelayed({ launch(ctx, b, adjacent = true) }, 450)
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
