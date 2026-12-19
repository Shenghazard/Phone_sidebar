package app.cockpit.phone

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Small JSON-backed store: pinned apps, shortcuts, the clip shelf and battery history. */
class Prefs(private val ctx: Context) {
    private val sp = ctx.getSharedPreferences("cockpit", Context.MODE_PRIVATE)

    var pins: List<String>
        get() = sp.getString("pins", null)?.split(',')?.filter { it.isNotBlank() } ?: emptyList()
        set(v) = sp.edit().putString("pins", v.distinct().take(MAX_PINS).joinToString(",")).apply()

    var tabY: Float
        get() = sp.getFloat("tabY", 0.35f)
        set(v) = sp.edit().putFloat("tabY", v.coerceIn(0.08f, 0.85f)).apply()

    var tabLeft: Boolean
        get() = sp.getBoolean("tabLeft", false)
        set(v) = sp.edit().putBoolean("tabLeft", v).apply()

    var dockWhenUnfolded: Boolean
        get() = sp.getBoolean("dock", true)
        set(v) = sp.edit().putBoolean("dock", v).apply()

    var hideInLandscape: Boolean
        get() = sp.getBoolean("hideLand", true)
        set(v) = sp.edit().putBoolean("hideLand", v).apply()

    var snoozeUntil: Long
        get() = sp.getLong("snooze", 0)
        set(v) = sp.edit().putLong("snooze", v).apply()

    var enabled: Boolean
        get() = sp.getBoolean("enabled", true)
        set(v) = sp.edit().putBoolean("enabled", v).apply()

    /** Panel page shown last (0 Glance, 1 Shelf, 2 Apps); the panel reopens there. */
    var lastPage: Int
        get() = sp.getInt("page", 0)
        set(v) = sp.edit().putInt("page", v).apply()

    /** True once we've seen ColorOS block the floating panel window; then the overlay panel is used. */
    var overlayPanel: Boolean
        get() = sp.getBoolean("overlayPanel", false)
        set(v) = sp.edit().putBoolean("overlayPanel", v).apply()

    /** How each app opens from the panel when "Always" was ticked; absent = ask. */
    fun openMode(pkg: String): OpenMode? =
        runCatching { JSONObject(sp.getString("openModes", "{}")).optString(pkg) }.getOrNull()
            ?.let { n -> OpenMode.entries.firstOrNull { it.name == n } }

    fun setOpenMode(pkg: String, mode: OpenMode?) {
        val o = runCatching { JSONObject(sp.getString("openModes", "{}")) }.getOrDefault(JSONObject())
        if (mode == null) o.remove(pkg) else o.put(pkg, mode.name)
        sp.edit().putString("openModes", o.toString()).apply()
    }

    fun raw(key: String, def: String): String = sp.getString(key, def) ?: def
    fun putRaw(key: String, v: String) = sp.edit().putString(key, v).apply()

    var nudge80: Boolean
        get() = sp.getBoolean("nudge80", true)
        set(v) = sp.edit().putBoolean("nudge80", v).apply()

    // ---- Since last charge ----
    var unplugAt: Long
        get() = sp.getLong("unplugAt", 0)
        set(v) = sp.edit().putLong("unplugAt", v).apply()
    var unplugPct: Int
        get() = sp.getInt("unplugPct", -1)
        set(v) = sp.edit().putInt("unplugPct", v).apply()
    var unlocks: Int
        get() = sp.getInt("unlocks", 0)
        set(v) = sp.edit().putInt("unlocks", v).apply()

    /** Battery level samples (time, %) for the last 24 h, one per level change. */
    fun samples(): List<kotlin.Pair<Long, Int>> {
        val cutoff = System.currentTimeMillis() - 86_400_000L
        return (sp.getString("samples", "") ?: "").split(';').mapNotNull {
            val p = it.split(':'); if (p.size != 2) null else (p[0].toLongOrNull() ?: return@mapNotNull null) to (p[1].toIntOrNull() ?: return@mapNotNull null)
        }.filter { it.first > cutoff }
    }

    fun addSample(pct: Int) {
        val s = samples()
        if (s.lastOrNull()?.second == pct) return
        val out = (s + (System.currentTimeMillis() to pct)).takeLast(300)
        sp.edit().putString("samples", out.joinToString(";") { "${it.first}:${it.second}" }).apply()
    }

    /** Small "once" flags, e.g. the 80% nudge once per charge, alarm-eve pill once per night. */
    fun once(key: String, scope: String): Boolean {
        if (sp.getString("once_$key", null) == scope) return false
        sp.edit().putString("once_$key", scope).apply()
        return true
    }

    // ---- Shortcuts into apps (from the apps' own "create shortcut" screens) ----
    data class Shortcut(val name: String, val intentUri: String, val pkg: String, val iconPng: String?)

    var shortcuts: List<Shortcut>
        get() = runCatching {
            val arr = JSONArray(sp.getString("shortcuts", "[]"))
            (0 until arr.length()).map { arr.getJSONObject(it).let { o -> Shortcut(o.getString("n"), o.getString("u"), o.optString("p"), o.optString("i").ifEmpty { null }) } }
        }.getOrDefault(emptyList())
        set(v) {
            val arr = JSONArray()
            v.take(MAX_SHORTCUTS).forEach { arr.put(JSONObject().put("n", it.name).put("u", it.intentUri).put("p", it.pkg).put("i", it.iconPng ?: "")) }
            sp.edit().putString("shortcuts", arr.toString()).apply()
        }

    // ---- Shelf (clips). Unpinned items clear after one day; pinned ones are kept, also after restart. ----
    data class Clip(val text: String?, val image: String?, val time: Long, val pinned: Boolean)

    private val shelfFile get() = File(ctx.filesDir, "shelf.json")

    fun shelf(): List<Clip> {
        val raw = runCatching { shelfFile.readText() }.getOrNull() ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val cutoff = System.currentTimeMillis() - 86_400_000L
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            Clip(o.optString("t").ifEmpty { null }, o.optString("i").ifEmpty { null }, o.optLong("at"), o.optBoolean("p"))
        }.filter { it.pinned || it.time > cutoff }.sortedByDescending { if (it.pinned) Long.MAX_VALUE else it.time }
    }

    fun saveShelf(items: List<Clip>) {
        val pinned = items.filter { it.pinned }
        val rest = items.filterNot { it.pinned }
        val arr = JSONArray()
        (pinned + rest).take(MAX_SHELF + pinned.size.coerceAtMost(MAX_PINNED_CLIPS)).forEach {
            arr.put(JSONObject().put("t", it.text ?: "").put("i", it.image ?: "").put("at", it.time).put("p", it.pinned))
        }
        val tmp = File(ctx.filesDir, "shelf.json.tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(shelfFile) // atomic replace so a crash never leaves a half-written shelf
    }

    /** Returns true if it was new. */
    fun addClip(text: String?, image: String?): Boolean {
        if (text.isNullOrBlank() && image.isNullOrBlank()) return false
        val cur = shelf()
        val existing = cur.firstOrNull { (text != null && it.text == text) || (image != null && it.image == image) }
        if (existing?.pinned == true) return false
        saveShelf(listOf(Clip(text, image, System.currentTimeMillis(), false)) + cur.filterNot { it == existing })
        return existing == null
    }

    fun togglePin(c: Clip) = saveShelf(shelf().map { if (it == c) it.copy(pinned = !it.pinned) else it })
    fun remove(c: Clip) = saveShelf(shelf().filterNot { it == c })

    companion object {
        const val MAX_PINS = 8
        const val MAX_SHELF = 8
        const val MAX_PINNED_CLIPS = 12
        const val MAX_SHORTCUTS = 6
    }
}
