package app.cockpit.phone

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Environment
import android.os.Process
import android.os.StatFs
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/** Reads phone-only stats. Everything here is cheap and only called while the panel/widget is visible. */
object Stats {

    data class Battery(val pct: Int, val tempC: Float, val charging: Boolean, val watts: Int, val fullInMs: Long)

    fun battery(ctx: Context): Battery {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else 0
        val temp = (i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val bm = ctx.getSystemService(BatteryManager::class.java)
        // Current (µA, sign varies by vendor) x voltage (mV) gives an approximate charging wattage.
        val microAmps = kotlin.math.abs(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW).toLong())
        val milliVolts = (i?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0).toLong()
        val ua = if (microAmps in 1..99_999) microAmps * 1000 else microAmps // some vendors report mA
        val watts = if (charging) ((ua / 1000.0) * milliVolts / 1_000_000.0).toInt() else 0
        val full = if (charging) bm.computeChargeTimeRemaining() else -1
        return Battery(pct, temp, charging, watts, full)
    }

    /** Used storage percent and a human string like "184 / 256 GB". */
    fun storage(): Pair<Int, String> {
        val st = StatFs(Environment.getDataDirectory().path)
        val total = st.totalBytes.toDouble()
        val used = total - st.availableBytes
        val gb = 1_000_000_000.0
        return ((used / total) * 100).toInt() to "%.0f / %.0f GB".format(used / gb, total / gb)
    }

    fun ram(ctx: Context): String {
        val mi = ActivityManager.MemoryInfo()
        ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(mi)
        val gb = 1_073_741_824.0
        return "%.1f/%.0f GB".format((mi.totalMem - mi.availMem) / gb, mi.totalMem / gb)
    }

    fun nextAlarm(ctx: Context): String {
        val next = ctx.getSystemService(AlarmManager::class.java).nextAlarmClock ?: return "None"
        val d = Date(next.triggerTime)
        val now = Calendar.getInstance()
        val at = Calendar.getInstance().apply { time = d }
        val t = DateFormat.getTimeInstance(DateFormat.SHORT).format(d)
        return if (at.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)) t
        else if (at.timeInMillis - now.timeInMillis < 86_400_000L * 2) t
        else DateFormat.getDateInstance(DateFormat.SHORT).format(d)
    }

    fun hasUsageAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName) ==
            AppOpsManager.MODE_ALLOWED
    }

    private fun startOfDay(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /** Screen time today, counted from foreground events like Digital Wellbeing does. */
    fun screenTime(ctx: Context): String {
        if (!hasUsageAccess(ctx)) return "Allow"
        val usm = ctx.getSystemService(UsageStatsManager::class.java)
        val start = startOfDay()
        val now = System.currentTimeMillis()
        val ev = usm.queryEvents(start, now)
        val e = UsageEvents.Event()
        val open = HashMap<String, Long>()
        var total = 0L
        val launcher = launcherPackages(ctx)
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            if (e.packageName in launcher) continue
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> open[e.packageName + e.className] = e.timeStamp
                UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> {
                    val k = e.packageName + e.className
                    open.remove(k)?.let { total += e.timeStamp - it }
                }
            }
        }
        // Whatever is still open counts up to now (at most one item, to avoid double counting split screen).
        open.values.maxOrNull()?.let { total += now - it }
        val m = total / 60_000
        return if (m >= 60) "${m / 60} h ${m % 60} m" else "$m m"
    }

    private fun launcherPackages(ctx: Context): Set<String> {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return ctx.packageManager.queryIntentActivities(i, 0).map { it.activityInfo.packageName }.toSet() + ctx.packageName
    }

    /** The two most recent foreground apps (for "Save current pair"). */
    fun recentTwoApps(ctx: Context): List<String> {
        if (!hasUsageAccess(ctx)) return emptyList()
        val usm = ctx.getSystemService(UsageStatsManager::class.java)
        val now = System.currentTimeMillis()
        val ev = usm.queryEvents(now - 30 * 60_000, now)
        val e = UsageEvents.Event()
        val order = ArrayList<String>()
        val skip = launcherPackages(ctx) + "com.android.systemui"
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED && e.packageName !in skip) {
                order.remove(e.packageName); order.add(e.packageName)
            }
        }
        return order.takeLast(2).reversed()
    }

    /**
     * Connected Bluetooth audio device battery, e.g. "Buds 70%".
     * BluetoothDevice#getBatteryLevel is not public SDK, so this is best effort and returns null when unavailable.
     */
    fun earbuds(ctx: Context): String? {
        if (ctx.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return null
        val bt = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
        if (!bt.isEnabled) return null
        return try {
            val devices = bt.bondedDevices.filter { d ->
                val connected = runCatching { d.javaClass.getMethod("isConnected").invoke(d) as Boolean }.getOrDefault(false)
                connected && (d.bluetoothClass?.majorDeviceClass == android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO)
            }
            val d: BluetoothDevice = devices.firstOrNull() ?: return null
            val lvl = runCatching { d.javaClass.getMethod("getBatteryLevel").invoke(d) as Int }.getOrDefault(-1)
            val name = (d.alias ?: d.name ?: "Buds").take(12)
            if (lvl in 0..100) "$name $lvl%" else name
        } catch (_: SecurityException) { null }
    }

    @Suppress("unused")
    private val keepProfile = BluetoothProfile.HEADSET
}
