package app.cockpit.phone

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import app.cockpit.phone.Ui.dp

/** The slim column of round lenses shown on the unfolded inner screen (mirrors the laptop bar's shape). */
class DockUi(
    private val ctx: Context,
    private val prefs: Prefs,
    private val onOpenPanel: () -> Unit,
    private val onCollapse: () -> Unit,
) {
    val root: LinearLayout = Ui.col(ctx, 8).apply { gravity = Gravity.CENTER_HORIZONTAL }
    private val size = ctx.dp(42)
    private val battery = RingView(ctx, 42, Ui.CYAN)
    private val temp = RingView(ctx, 42, Ui.AMBER)
    private val storage = RingView(ctx, 42, Ui.ROSE)
    private val music = ImageView(ctx)

    init { build() }

    private fun lens(v: View, fill: Int = Color.parseColor("#9E06080E"), click: () -> Unit): FrameLayout = FrameLayout(ctx).apply {
        background = Ui.circle(ctx, fill)
        addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        setOnClickListener { click() }
    }

    private fun build() {
        root.removeAllViews()
        listOf(battery, temp, storage).forEach { r -> root.addView(lens(r) { onOpenPanel() }, LinearLayout.LayoutParams(size, size)) }
        music.scaleType = ImageView.ScaleType.CENTER_CROP
        root.addView(lens(music) { onOpenPanel() }, LinearLayout.LayoutParams(size, size))
        root.addView(lens(Ui.cap(ctx, "PAIRS", Ui.CYAN).apply { textSize = 7.5f }) { onOpenPanel() }, LinearLayout.LayoutParams(size, size))
        root.addView(lens(Ui.text(ctx, "✳", 17f, Color.parseColor("#05060A")), Ui.TEXT) { Actions.askClaude(ctx) }, LinearLayout.LayoutParams(size, size))
        prefs.pins.take(4).forEach { pkg ->
            root.addView(lens(ImageView(ctx).apply {
                setImageDrawable(Actions.icon(ctx, pkg))
                layoutParams = FrameLayout.LayoutParams(ctx.dp(24), ctx.dp(24), Gravity.CENTER)
            }) { Actions.launch(ctx, pkg) }, LinearLayout.LayoutParams(size, size))
        }
        root.addView(lens(Ui.text(ctx, "›", 16f, Ui.MUTED)) { onCollapse() }, LinearLayout.LayoutParams(size, ctx.dp(28)))
    }

    fun refresh() {
        val b = Stats.battery(ctx)
        battery.percent = b.pct.toFloat(); battery.label = "${b.pct}"
        temp.percent = (b.tempC - 25f) / 23f * 100f; temp.label = "%.0f°".format(b.tempC)
        val (sp, _) = Stats.storage()
        storage.percent = sp.toFloat(); storage.label = "$sp"
        val now = Media.current(ctx)
        (music.parent as? View)?.visibility = if (now == null) View.GONE else View.VISIBLE
        music.layoutParams = FrameLayout.LayoutParams(ctx.dp(22), ctx.dp(22), Gravity.CENTER)
        if (now?.art != null) music.setImageBitmap(now.art)
        else music.setImageDrawable(android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR, intArrayOf(Ui.ROSE, Color.parseColor("#5865F2"))).apply { cornerRadius = ctx.dp(6).toFloat() })
    }
}
