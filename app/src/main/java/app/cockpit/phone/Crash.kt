package app.cockpit.phone

import android.content.Context
import java.io.File

/** Keeps the last crash on the phone so the setup screen can show it (there's no other way to see it when sideloaded). */
object Crash {
    @Volatile private var installed = false

    fun install(ctx: Context) {
        if (installed) return
        installed = true
        val app = ctx.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                File(app.filesDir, "last-crash.txt").writeText(
                    "Cockpit ${runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull()} · " +
                        java.util.Date() + "\n" + e.stackTraceToString().take(6_000)
                )
            }
            prev?.uncaughtException(t, e)
        }
    }

    fun last(ctx: Context): String? = runCatching { File(ctx.filesDir, "last-crash.txt").readText() }.getOrNull()
    fun clear(ctx: Context) { File(ctx.filesDir, "last-crash.txt").delete() }

    fun note(ctx: Context, msg: String) = runCatching { File(ctx.filesDir, "last-crash.txt").writeText(msg) }
}
