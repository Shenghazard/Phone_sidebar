package app.cockpit.phone

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/** Game detection, session history and the Games page data. Uses usage access only. */
object Games {

    private val gameCache = HashMap<String, Boolean>()

    /** Android's own label: apps declare themselves games (category or the older isGame flag). */
    @Suppress("DEPRECATION")
    fun isGame(ctx: Context, pkg: String): Boolean = gameCache.getOrPut(pkg) {
        runCatching {
            val ai = ctx.packageManager.getApplicationInfo(pkg, 0)
            ai.category == ApplicationInfo.CATEGORY_GAME || (ai.flags and ApplicationInfo.FLAG_IS_GAME) != 0
        }.getOrDefault(false)
    }

    /** Installed launchable games. */
    fun installed(ctx: Context): List<String> =
        ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName }.distinct().filter { isGame(ctx, it) }

    /** Foreground time today per game, in ms. */
    fun todayPlay(ctx: Context): Map<String, Long> {
        if (!Stats.hasUsageAccess(ctx)) return emptyMap()
        val start = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val usm = ctx.getSystemService(UsageStatsManager::class.java)
        return usm.queryAndAggregateUsageStats(start, System.currentTimeMillis())
            .filter { (pkg, s) -> s.totalTimeInForeground > 0 && isGame(ctx, pkg) }
            .mapValues { it.value.totalTimeInForeground }
    }

    /** Tracks the foreground app from usage events; cheap to call every few seconds. */
    class Foreground(private val ctx: Context) {
        private var since = System.currentTimeMillis() - 60_000
        var pkg: String? = null; private set

        fun poll(): String? {
            if (!Stats.hasUsageAccess(ctx)) return null
            val now = System.currentTimeMillis()
            val ev = ctx.getSystemService(UsageStatsManager::class.java).queryEvents(since, now)
            val e = UsageEvents.Event()
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e)
                if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED && e.packageName != ctx.packageName &&
                    e.packageName != "com.android.systemui") pkg = e.packageName
            }
            since = now
            return pkg
        }
    }

    // ---- Session history (last 30) ----
    data class Session(val pkg: String, val start: Long, val ms: Long, val usedPct: Int, val charged: Boolean, val heat: Heat)

    fun history(prefs: Prefs): List<Session> = runCatching {
        val arr = JSONArray(prefs.raw("games", "[]"))
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Session(o.getString("p"), o.getLong("s"), o.getLong("ms"), o.getInt("u"), o.optBoolean("c"), Heat.entries[o.optInt("h").coerceIn(0, 2)])
        }
    }.getOrDefault(emptyList())

    fun record(prefs: Prefs, s: Session) {
        val arr = JSONArray()
        (listOf(s) + history(prefs)).take(30).forEach {
            arr.put(JSONObject().put("p", it.pkg).put("s", it.start).put("ms", it.ms).put("u", it.usedPct).put("c", it.charged).put("h", it.heat.ordinal))
        }
        prefs.putRaw("games", arr.toString())
    }

    /** Opens ColorOS's own Game Assistant / Games app (package name differs between ColorOS versions). */
    fun openGameAssistant(ctx: Context): Boolean {
        for (p in listOf("com.oplus.games", "com.coloros.gamespaceui", "com.nearme.gamecenter", "com.heytap.gamecenter")) {
            if (Actions.launch(ctx, p)) return true
        }
        Actions.toast(ctx, "Couldn't find Game Assistant on this phone")
        return false
    }
}
