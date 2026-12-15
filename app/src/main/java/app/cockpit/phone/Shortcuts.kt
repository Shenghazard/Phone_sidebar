package app.cockpit.phone

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Base64
import java.io.ByteArrayOutputStream

/**
 * Shortcuts into apps, using the "create shortcut" screens apps already offer to home screens
 * (e.g. a WhatsApp chat, Maps directions, a contact). No special permission needed.
 * Some apps don't offer any; those simply aren't listed.
 */
object Shortcuts {
    const val REQ = 4711

    fun pickApp(act: Activity) {
        val pm = act.packageManager
        val makers = pm.queryIntentActivities(Intent(Intent.ACTION_CREATE_SHORTCUT), 0)
            .filter { it.activityInfo.exported }
            .sortedBy { it.loadLabel(pm).toString().lowercase() }
        if (makers.isEmpty()) { Actions.toast(act, "No apps on this phone offer shortcuts"); return }
        val labels = makers.map { r ->
            val app = Actions.label(act, r.activityInfo.packageName)
            val what = r.loadLabel(pm).toString()
            if (what.equals(app, true)) app else "$app · $what"
        }
        AlertDialog.Builder(act, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Add a shortcut from")
            .setItems(labels.toTypedArray()) { _, i ->
                val ai = makers[i].activityInfo
                val req = Intent(Intent.ACTION_CREATE_SHORTCUT).setClassName(ai.packageName, ai.name)
                runCatching { (act as? PanelActivity)?.awaitingResult = true; act.startActivityForResult(req, REQ) }.onFailure { Actions.toast(act, "That app wouldn't open its shortcut picker") }
            }
            .show()
    }

    /** Call from Activity.onActivityResult. Returns true if a shortcut was saved. */
    @Suppress("DEPRECATION")
    fun onResult(act: Activity, prefs: Prefs, requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQ) return false
        if (resultCode != Activity.RESULT_OK || data == null) return false
        val target: Intent? = data.getParcelableExtra(Intent.EXTRA_SHORTCUT_INTENT)
        if (target == null) {
            Actions.toast(act, "That app only makes home screen shortcuts, which Cockpit can't read")
            return false
        }
        val name = data.getStringExtra(Intent.EXTRA_SHORTCUT_NAME) ?: "Shortcut"
        val pkg = target.component?.packageName ?: target.`package` ?: ""
        val icon: Bitmap? = data.getParcelableExtra(Intent.EXTRA_SHORTCUT_ICON)
            ?: (data.getParcelableExtra<Intent.ShortcutIconResource>(Intent.EXTRA_SHORTCUT_ICON_RESOURCE))?.let { res ->
                runCatching {
                    val r = act.packageManager.getResourcesForApplication(res.packageName)
                    val d = r.getDrawable(r.getIdentifier(res.resourceName, null, null), null)
                    Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).also { b -> d.setBounds(0, 0, 96, 96); d.draw(Canvas(b)) }
                }.getOrNull()
            }
        val png = icon?.let {
            val small = Bitmap.createScaledBitmap(it, 96, 96, true)
            val out = ByteArrayOutputStream(); small.compress(Bitmap.CompressFormat.PNG, 100, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }
        prefs.shortcuts = prefs.shortcuts + Prefs.Shortcut(name, target.toUri(Intent.URI_INTENT_SCHEME), pkg, png)
        Actions.toast(act, "Added “$name”")
        return true
    }
}
