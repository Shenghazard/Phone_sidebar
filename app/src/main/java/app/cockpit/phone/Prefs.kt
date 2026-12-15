package app.cockpit.phone

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Small JSON-backed store: pinned apps, app pairs and the clip shelf. */
class Prefs(private val ctx: Context) {
    private val sp = ctx.getSharedPreferences("cockpit", Context.MODE_PRIVATE)

    var pins: List<String>
        get() = sp.getString("pins", null)?.split(',')?.filter { it.isNotBlank() } ?: emptyList()
        set(v) = sp.edit().putString("pins", v.distinct().take(MAX_PINS).joinToString(",")).apply()

    data class Pair(val a: String, val b: String, val name: String)

    var pairs: List<Pair>
        get() = runCatching {
            val arr = JSONArray(sp.getString("pairs", "[]"))
            (0 until arr.length()).map { arr.getJSONObject(it).let { o -> Pair(o.getString("a"), o.getString("b"), o.optString("n")) } }
        }.getOrDefault(emptyList())
        set(v) {
            val arr = JSONArray()
            v.take(6).forEach { arr.put(JSONObject().put("a", it.a).put("b", it.b).put("n", it.name)) }
            sp.edit().putString("pairs", arr.toString()).apply()
        }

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

    // ---- Shelf (clips). Unpinned items clear after one day, like the laptop shelf. ----
    data class Clip(val text: String?, val image: String?, val time: Long, val pinned: Boolean)

    private val shelfFile get() = File(ctx.filesDir, "shelf.json")

    fun shelf(): List<Clip> {
        val raw = runCatching { shelfFile.readText() }.getOrNull() ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val cutoff = System.currentTimeMillis() - 86_400_000L
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            Clip(o.optString("t").ifEmpty { null }, o.optString("i").ifEmpty { null }, o.optLong("at"), o.optBoolean("p"))
        }.filter { it.pinned || it.time > cutoff }
    }

    fun saveShelf(items: List<Clip>) {
        val arr = JSONArray()
        items.take(MAX_SHELF).forEach {
            arr.put(JSONObject().put("t", it.text ?: "").put("i", it.image ?: "").put("at", it.time).put("p", it.pinned))
        }
        val tmp = File(ctx.filesDir, "shelf.json.tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(shelfFile) // atomic replace so a crash never leaves a half-written shelf
    }

    fun addClip(text: String?, image: String?) {
        if (text.isNullOrBlank() && image.isNullOrBlank()) return
        val cur = shelf().filterNot { (text != null && it.text == text) || (image != null && it.image == image) }
        val pinned = cur.filter { it.pinned }
        val rest = cur.filterNot { it.pinned }
        saveShelf(listOf(Clip(text, image, System.currentTimeMillis(), false)) + pinned + rest)
    }

    fun togglePin(c: Clip) = saveShelf(shelf().map { if (it == c) it.copy(pinned = !it.pinned) else it })
    fun remove(c: Clip) = saveShelf(shelf().filterNot { it == c })

    companion object {
        const val MAX_PINS = 8
        const val MAX_SHELF = 8
    }
}
