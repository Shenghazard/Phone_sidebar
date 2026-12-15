package app.cockpit.phone

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.widget.RemoteViews

/** Home screen widget: the three glass rings (battery, temperature, storage). Tap opens the panel. */
class RingsWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = updateAll(ctx)

    companion object {
        fun updateAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, RingsWidget::class.java))
            if (ids.isEmpty()) return
            val rv = RemoteViews(ctx.packageName, R.layout.widget)
            rv.setImageViewBitmap(R.id.rings, render(ctx))
            val open = Intent(ctx, PanelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            rv.setOnClickPendingIntent(R.id.root, PendingIntent.getActivity(ctx, 7, open, PendingIntent.FLAG_IMMUTABLE))
            mgr.updateAppWidget(ids, rv)
        }

        private fun render(ctx: Context): Bitmap {
            val d = ctx.resources.displayMetrics.density
            val w = (250 * d).toInt(); val h = (80 * d).toInt()
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.GLASS }
            val st = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Ui.STROKE; strokeWidth = d }
            val r = RectF(d, d, w - d, h - d)
            c.drawRoundRect(r, 20 * d, 20 * d, bg); c.drawRoundRect(r, 20 * d, 20 * d, st)
            val b = Stats.battery(ctx)
            val (sp, _) = Stats.storage()
            val m = Stats.screenMinutes(ctx)
            val rings = listOf(
                Triple(b.pct.toFloat(), Stats.heat(ctx, b.tempC).color, "${b.pct}%"),
                Triple(sp.toFloat(), Ui.NEUTRAL, "$sp%"),
                Triple((m ?: 0) / 360f * 100f, Ui.NEUTRAL, when { m == null -> "–"; m >= 60 -> "${m / 60}h"; else -> "${m}m" }),
            )
            val size = 52 * d; val gap = 10 * d
            var x = 14 * d
            rings.forEach { (p, col, label) ->
                val v = RingView(ctx, 52, col).apply { percent = p; this.label = label }
                v.measure(0, 0); v.layout(0, 0, size.toInt(), size.toInt())
                c.save(); c.translate(x, (h - size) / 2); v.draw(c); c.restore()
                x += size + gap
            }
            val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.TEXT; textSize = 13 * d }
            val s = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.MUTED; textSize = 9 * d; typeface = android.graphics.Typeface.MONOSPACE }
            c.drawText("Cockpit", x, h / 2f - 2 * d, t)
            s.color = if (b.charging) Color.parseColor("#5EF2FF") else Ui.MUTED
            c.drawText(if (b.charging) "CHARGING" else "PHONE", x, h / 2f + 12 * d, s)
            return bmp
        }
    }
}
