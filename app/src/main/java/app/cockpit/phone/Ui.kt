package app.cockpit.phone

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Colours and small view helpers shared by the panel, tab, dock and setup screen. */
object Ui {
    val CYAN = Color.parseColor("#5EF2FF")
    val AMBER = Color.parseColor("#FFB35C")
    val ROSE = Color.parseColor("#FF5C8A")
    val TEXT = Color.parseColor("#EEF3F8")
    val MUTED = Color.parseColor("#AAB6C4")
    val GLASS = Color.parseColor("#D9080B12")
    val LENS = Color.parseColor("#0DFFFFFF")
    val STROKE = Color.parseColor("#24FFFFFF")
    val TRACK = Color.parseColor("#21FFFFFF")
    val NEUTRAL = Color.parseColor("#C9D3DE")
    val GREEN = Color.parseColor("#5CF2A0")
    val VIOLET = Color.parseColor("#A78BFA")

    fun alpha(c: Int, a: Int) = (c and 0x00FFFFFF) or (a shl 24)

    /** Glass plate with a 1 px rim light along the top edge. */
    fun rimGlass(ctx: Context, fill: Int, radiusDp: Int = 26): android.graphics.drawable.Drawable {
        val r = ctx.dp(radiusDp).toFloat()
        val base = GradientDrawable().apply { cornerRadius = r; setColor(fill); setStroke(ctx.dp(1), Color.parseColor("#26FFFFFF")) }
        val rim = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.parseColor("#59FFFFFF"), Color.TRANSPARENT)).apply {
            cornerRadius = r
        }
        val ld = android.graphics.drawable.LayerDrawable(arrayOf(base, rim))
        // The rim layer is a thin band at the very top (2 dp tall, fades out).
        ld.setLayerHeight(1, ctx.dp(2)); ld.setLayerInset(1, ctx.dp(18), 0, ctx.dp(18), 0)
        return ld
    }

    fun Context.dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    fun Context.dp(v: Int): Int = dp(v.toFloat())

    fun glass(ctx: Context, radiusDp: Int = 24): GradientDrawable = GradientDrawable().apply {
        cornerRadius = ctx.dp(radiusDp).toFloat()
        setColor(GLASS)
        setStroke(ctx.dp(1), STROKE)
    }

    fun lens(ctx: Context, radiusDp: Int = 16, fill: Int = LENS, stroke: Int = Color.parseColor("#1AFFFFFF")) =
        GradientDrawable().apply {
            cornerRadius = ctx.dp(radiusDp).toFloat()
            setColor(fill)
            setStroke(ctx.dp(1), stroke)
        }

    fun circle(ctx: Context, fill: Int, stroke: Int = Color.parseColor("#26FFFFFF")) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill)
        setStroke(ctx.dp(1), stroke)
    }

    fun text(ctx: Context, s: CharSequence, sizeSp: Float = 13f, color: Int = TEXT, mono: Boolean = false, light: Boolean = false) =
        TextView(ctx).apply {
            text = s
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            setTextColor(color)
            typeface = when {
                mono -> Typeface.MONOSPACE
                light -> Typeface.create("sans-serif-light", Typeface.NORMAL)
                else -> Typeface.create("sans-serif", Typeface.NORMAL)
            }
            if (mono) letterSpacing = 0.05f
            includeFontPadding = false
        }

    fun cap(ctx: Context, s: String, color: Int = MUTED) = text(ctx, s.uppercase(), 9.5f, color, mono = true)

    fun row(ctx: Context, gapDp: Int = 8, center: Boolean = true) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        if (center) gravity = Gravity.CENTER_VERTICAL
        dividerDrawable = GradientDrawable().apply { setSize(ctx.dp(gapDp), 1) }
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
    }

    fun col(ctx: Context, gapDp: Int = 8) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        dividerDrawable = GradientDrawable().apply { setSize(1, ctx.dp(gapDp)) }
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
    }

    fun weighted() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
}

/** The glowing status ring used everywhere (same look as the laptop bar). */
class RingView(ctx: Context, private val sizeDp: Int, initialColor: Int) : View(ctx) {
    var color = initialColor
        set(v) { field = v; invalidate() }
    var percent = 0f
        set(v) { field = v.coerceIn(0f, 100f); invalidate() }
    var label = ""
        set(v) { field = v; invalidate() }
    var sub = ""
        set(v) { field = v; invalidate() }

    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Ui.TRACK; strokeCap = Paint.Cap.ROUND }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.TEXT; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-light", Typeface.NORMAL) }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.MUTED; textAlign = Paint.Align.CENTER; typeface = Typeface.MONOSPACE }
    private val box = RectF()

    override fun onMeasure(w: Int, h: Int) {
        val px = (sizeDp * resources.displayMetrics.density).toInt()
        setMeasuredDimension(px, px)
    }

    override fun onDraw(c: Canvas) {
        val s = width.toFloat()
        val stroke = s * 0.075f
        track.strokeWidth = stroke
        arc.strokeWidth = stroke
        arc.color = color
        glow.strokeWidth = stroke * 2.2f
        glow.color = (color and 0x00FFFFFF) or 0x33000000
        box.set(stroke * 1.2f, stroke * 1.2f, s - stroke * 1.2f, s - stroke * 1.2f)
        c.drawArc(box, 0f, 360f, false, track)
        val sweep = 360f * percent / 100f
        if (sweep > 0) {
            c.drawArc(box, -90f, sweep, false, glow)
            c.drawArc(box, -90f, sweep, false, arc)
        }
        big.textSize = s * if (sub.isEmpty()) 0.28f else 0.24f
        small.textSize = s * 0.11f
        val cy = s / 2 + big.textSize * 0.35f - if (sub.isEmpty()) 0f else small.textSize * 0.6f
        c.drawText(label, s / 2, cy, big)
        if (sub.isNotEmpty()) c.drawText(sub.uppercase(), s / 2, cy + small.textSize * 1.6f, small)
    }
}

/** Tiny battery-today line chart for the since-last-charge card. */
class ChartView(ctx: Context) : View(ctx) {
    var points: List<kotlin.Pair<Long, Int>> = emptyList()
        set(v) { field = v; invalidate() }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Ui.CYAN; strokeWidth = 2.2f * ctx.resources.displayMetrics.density; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.parseColor("#1A5EF2FF") }

    override fun onDraw(c: Canvas) {
        if (points.size < 2) return
        val w = width.toFloat(); val h = height.toFloat()
        val t0 = points.first().first; val t1 = points.last().first.coerceAtLeast(t0 + 1)
        fun x(t: Long) = (t - t0).toFloat() / (t1 - t0) * w
        fun y(p: Int) = h - p / 100f * h
        val path = android.graphics.Path()
        points.forEachIndexed { i, (t, p) -> if (i == 0) path.moveTo(x(t), y(p)) else path.lineTo(x(t), y(p)) }
        val area = android.graphics.Path(path).apply { lineTo(w, h); lineTo(0f, h); close() }
        c.drawPath(area, fill)
        c.drawPath(path, line)
    }
}
